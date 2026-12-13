package net.doudegua.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * 在 Docker 容器沙箱里跑一轮 DSH 任务。
 * <p>
 * 和池化路径的区别：
 * <ul>
 *   <li>一任务一容器（docker run --rm -i），隔离强、启动慢；</li>
 *   <li>只挂载宿主机 workspace/home 两个可写目录，仓库其它目录不进容器；</li>
 *   <li>限制 memory/cpus/pids，容器内是普通用户可运行的最小镜像；</li>
 *   <li>与容器内 DSH 的通信方式不变：stdio + newline-delimited JSON-RPC。</li>
 * </ul>
 * 代价是每任务多一次容器启动（通常 1~2 秒），且没有进程池复用。
 * 适合演示隔离效果，或者处理不可信输入；日常高频任务仍可切回池化。
 */
@Slf4j
@Component
public class DshSandboxRunner {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** 容器内固定路径：镜像 ENTRYPOINT 和挂载点约定好的 */
    private static final String CONTAINER_WORKSPACE = "/app/workspace";

    private final AgentDshProperties dshConfig;
    private final AgentSandboxProperties sandboxConfig;
    /** 宿主机 uid:gid，容器以它运行，挂载目录才有写权限 */
    private final String hostUser;

    public DshSandboxRunner(AgentDshProperties dshConfig, AgentSandboxProperties sandboxConfig) {
        this.dshConfig = dshConfig;
        this.sandboxConfig = sandboxConfig;
        this.hostUser = resolveHostUser();
    }

    private static String resolveHostUser() {
        try {
            String uid = readId("-u");
            String gid = readId("-g");
            if (uid != null && gid != null) {
                return uid + ":" + gid;
            }
        } catch (Exception ignored) {
            // 探测失败就不加 --user，退回镜像默认用户
        }
        return null;
    }

    private static String readId(String flag) throws IOException, InterruptedException {
        Process process = new ProcessBuilder("id", flag).redirectErrorStream(true).start();
        String line = new String(process.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
        if (!process.waitFor(5, TimeUnit.SECONDS) || line.isEmpty()) {
            process.destroyForcibly();
            return null;
        }
        return line;
    }

    public AgentRunResult run(String sessionId, String prompt, Consumer<AgentEvent> observer) {
        long start = System.nanoTime();
        String containerName = "dsh-sbx-" + UUID.randomUUID().toString().substring(0, 8);
        DshSessionState state = new DshSessionState(sessionId, observer);
        try (DshProcess dsh = DshProcess.start(buildProcess(containerName))) {
            dsh.onClosed(() -> state.fail("dsh 沙箱提前退出。stderr: " + dsh.stderrTail()));
            dsh.onNotification(state::accept);

            ObjectNode initParams = MAPPER.createObjectNode();
            initParams.put("cwd", CONTAINER_WORKSPACE);
            initParams.put("provider", dshConfig.getProvider());
            initParams.put("model", dshConfig.getModel());
            JsonNode init = dsh.request("initialize", initParams, dshConfig.getStartupTimeout());
            log.info("沙箱 dsh initialize 完成: {} container={} session={}",
                    init.path("serverInfo").path("name").asText(), containerName, sessionId);

            dsh.request("session/prompt", promptParams(sessionId, prompt), dshConfig.getStartupTimeout());
            return state.finished().get(dshConfig.getTaskTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            log.warn("沙箱任务超时，准备移除容器: container={} session={}", containerName, sessionId);
            return AgentRunResult.timeout((System.nanoTime() - start) / 1_000_000L);
        } catch (DshRpcException e) {
            log.error("沙箱 dsh 协议错误: container={} code={} message={}",
                    containerName, e.getCode(), e.getMessage());
            return AgentRunResult.error("沙箱 dsh 通信失败: " + e.getMessage(), 0);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return AgentRunResult.error(String.valueOf(cause.getMessage()), 0);
        } catch (IOException e) {
            log.error("启动沙箱失败: container={}", containerName, e);
            return AgentRunResult.error("启动沙箱失败: " + e.getMessage(), 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentRunResult.error("等待沙箱任务时被中断", 0);
        } finally {
            removeContainer(containerName);
        }
    }

    private ProcessBuilder buildProcess(String containerName) throws IOException {
        Path workspace = Path.of(sandboxConfig.getWorkspace()).toAbsolutePath().normalize();
        Path home = Path.of(sandboxConfig.getHome()).toAbsolutePath().normalize();
        Files.createDirectories(workspace);
        Files.createDirectories(home);

        List<String> command = new ArrayList<>();
        command.add(sandboxConfig.getDockerBin());
        command.add("run");
        command.add("--rm");
        command.add("-i");
        command.add("--name");
        command.add(containerName);
        command.add("--memory");
        command.add(sandboxConfig.getMemory());
        command.add("--cpus");
        command.add(sandboxConfig.getCpus());
        command.add("--pids-limit");
        command.add(String.valueOf(sandboxConfig.getPidsLimit()));
        // 安全加固：非 root、只读根文件系统、去掉所有 capabilities、禁止提权
        if (hostUser != null) {
            command.add("--user");
            command.add(hostUser);
        }
        command.add("--read-only");
        command.add("--cap-drop");
        command.add("ALL");
        command.add("--security-opt");
        command.add("no-new-privileges");
        // /tmp 必须显式 exec：Docker tmpfs 默认 noexec，而 DSH 加载器会把原生模块
        // 落到 /tmp 再 dlopen。这里给 exec 并限制大小，兼顾可用与安全。
        command.add("--tmpfs");
        command.add("/tmp:rw,exec,nosuid,nodev,size=128m");
        // 只挂两个可写目录；backend/frontend/.git 根本不挂进容器
        command.add("-v");
        command.add(workspace + ":" + CONTAINER_WORKSPACE);
        command.add("-v");
        command.add(home + ":/app/home");
        command.add("--add-host");
        command.add("host.docker.internal:host-gateway");
        command.add("-e");
        command.add("DSH_HOME=/app/home");
        command.add("-e");
        command.add("AGENT_MCP_CMD=/app/run-mcp.sh");
        command.add("-e");
        command.add("AGENT_JAVA_BIN=java");
        command.add("-e");
        command.add("AGENT_BACKEND_URL=" + sandboxConfig.getBackendUrl());
        command.add("-e");
        command.add("AGENT_SERVICE_TOKEN=" + dshConfig.getServiceToken());
        command.add("-e");
        command.add("HOME=/app/home");

        if (dshConfig.getApiKey() != null && !dshConfig.getApiKey().isBlank()) {
            command.add("-e");
            command.add("DEEPSEEK_API_KEY=" + dshConfig.getApiKey().trim());
        } else if (dshConfig.getApiKeyFile() != null
                && Files.isRegularFile(Path.of(dshConfig.getApiKeyFile()))) {
            // 走 env-file，密钥不出现在 docker 命令行里（ps 看不到）
            command.add("--env-file");
            command.add(Path.of(dshConfig.getApiKeyFile()).toAbsolutePath().normalize().toString());
        }

        command.add(sandboxConfig.getImage());
        log.info("启动 dsh 沙箱: container={} image={} workspace={}",
                containerName, sandboxConfig.getImage(), workspace);

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workspace.toFile());
        pb.redirectErrorStream(false);
        return pb;
    }

    private void removeContainer(String containerName) {
        try {
            Process process = new ProcessBuilder(sandboxConfig.getDockerBin(), "rm", "-f", containerName)
                    .redirectErrorStream(true)
                    .start();
            if (!process.waitFor(10, TimeUnit.SECONDS)) {
                process.destroyForcibly();
            }
        } catch (IOException e) {
            log.debug("清理沙箱容器失败（可能已自动删除）: {}", containerName);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private ObjectNode promptParams(String sessionId, String prompt) {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("sessionId", sessionId);
        ArrayNode blocks = params.putArray("contentBlocks");
        ObjectNode textBlock = blocks.addObject();
        textBlock.put("type", "text");
        textBlock.put("text", prompt);
        return params;
    }
}
