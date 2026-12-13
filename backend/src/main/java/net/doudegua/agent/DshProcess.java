package net.doudegua.agent;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * 一个 dsh 子进程，加一层 newline-delimited JSON-RPC 2.0 的客户端。
 * <p>
 * 协议细节（实测 0.2.2-rc.5）：
 * <ul>
 *   <li>stdout 每行一个 JSON，没有 Content-Length 头；stdout 只放协议帧，日志在 stderr。</li>
 *   <li>带 id 和 method 的是请求，只有 id 的是响应，只有 method 的是通知。</li>
 *   <li>响应里的 error 只有 code/message（常见 -32603），没有 data。</li>
 *   <li>流式输出走 session.event 通知；模型文本在一条 assistant 消息完成时整块到达，
 *       没有 token 级增量。</li>
 * </ul>
 * 这个类的职责只到"把线连上、收发帧"，业务语义（怎么判断一轮结束）在
 * {@link DshAgentRunner} 里。
 */
public final class DshProcess implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DshProcess.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** stderr 只留最后这么多字符，够排错又不至于把内存吃满。 */
    private static final int STDERR_KEEP_CHARS = 8 * 1024;
    /** shutdown 之后等进程退出的上限，超时就强杀。实测 dsh 0.4 秒内退出。 */
    private static final Duration SHUTDOWN_GRACE = Duration.ofSeconds(3);

    private final Process process;
    private final BufferedWriter stdin;
    private final Map<String, CompletableFuture<JsonNode>> pending = new ConcurrentHashMap<>();
    private final List<Consumer<JsonNode>> notificationHandlers = new CopyOnWriteArrayList<>();
    private final List<Runnable> closeHandlers = new CopyOnWriteArrayList<>();
    private final AtomicLong idSeq = new AtomicLong(1);
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final StringBuilder stderrTail = new StringBuilder();

    private DshProcess(Process process) throws IOException {
        this.process = process;
        this.stdin = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
        startStdoutReader();
        startStderrDrain();
    }

    /**
     * 按配置启动子进程。
     * <p>
     * 显式传 node 路径而不是依赖 {@code node_modules/.bin/dsh}：
     * 那个 shebang 是 {@code #!/usr/bin/env node}，会拿到 PATH 里碰巧排在前面的 Node。
     */
    public static DshProcess start(AgentDshProperties cfg) throws IOException {
        Path workspace = Path.of(cfg.getWorkspace()).toAbsolutePath().normalize();
        Path home = Path.of(cfg.getHome()).toAbsolutePath().normalize();
        Files.createDirectories(workspace);
        Files.createDirectories(home);

        List<String> command = new java.util.ArrayList<>();
        command.add(cfg.getNodeBin());
        command.add(Path.of(cfg.getEntry()).toAbsolutePath().normalize().toString());
        command.add("--profile");
        command.add("sdk-minimal");
        Path patch = cfg.getPatch() == null ? null : Path.of(cfg.getPatch()).toAbsolutePath().normalize();
        if (patch != null && Files.isRegularFile(patch)) {
            command.add("--patch");
            command.add(patch.toString());
        }

        ProcessBuilder pb = new ProcessBuilder(command);
        pb.directory(workspace.toFile());
        pb.redirectErrorStream(false);

        Map<String, String> env = pb.environment();
        // 宿主环境可能带着 DSH_* 变量（例如从桌面版 shell 里启动时），
        // 子进程必须用自己的 DSH_HOME，不能继承到用户的全局目录。
        env.keySet().removeIf(k -> k.startsWith("DSH_"));
        env.put("DSH_HOME", home.toString());

        // MCP server 的启动参数通过环境变量传：dsh-mcp-client 会清洗环境后再按配置注入，
        // patch 文件里用 !!js process.env.* 读取这几个值（见 agent/cordis.patch.yml）
        String mcpCommand = cfg.getMcpCommand();
        if (mcpCommand != null && !mcpCommand.isBlank()) {
            env.put("AGENT_MCP_CMD", Path.of(mcpCommand).toAbsolutePath().normalize().toString());
        }
        env.put("AGENT_BACKEND_URL", cfg.getBackendUrl());
        env.put("AGENT_SERVICE_TOKEN", cfg.getServiceToken());
        env.put("AGENT_JAVA_BIN",
                Path.of(System.getProperty("java.home"), "bin", "java").toString());

        if (cfg.getApiKey() != null && !cfg.getApiKey().isBlank()) {
            env.put("DEEPSEEK_API_KEY", cfg.getApiKey().trim());
            log.debug("dsh 启动: key 来自配置(via env), 长度={}", cfg.getApiKey().trim().length());
        } else {
            String fromFile = readApiKeyFile(cfg.getApiKeyFile());
            if (fromFile != null) {
                env.put("DEEPSEEK_API_KEY", fromFile);
                log.debug("dsh 启动: key 来自文件 {} 长度={}", cfg.getApiKeyFile(), fromFile.length());
            } else {
                log.warn("dsh 启动: 没有可用 API key, apiKeyFile={}", cfg.getApiKeyFile());
                // 显式摘掉，避免"父进程碰巧有这个变量"导致测试结果不可控。
                env.remove("DEEPSEEK_API_KEY");
            }
        }

        Path promptFile = cfg.getSystemPromptFile() == null
                ? null : Path.of(cfg.getSystemPromptFile()).toAbsolutePath().normalize();
        if (promptFile != null && Files.isRegularFile(promptFile)) {
            String prompt = Files.readString(promptFile, StandardCharsets.UTF_8).trim();
            if (!prompt.isEmpty()) {
                env.put("DSH_SYSTEM_PROMPT", prompt);
            }
        }

        return new DshProcess(pb.start());
    }

    /** 用任意 ProcessBuilder 启动（沙箱模式由 docker run 提供进程）。 */
    public static DshProcess start(ProcessBuilder processBuilder) throws IOException {
        return new DshProcess(processBuilder.start());
    }

    /**
     * 从 .env 文件里取 DEEPSEEK_API_KEY。
     * <p>
     * 只认 {@code KEY=VALUE} 或直接一行的裸值；不引入 dotenv 依赖，格式够用就行。
     * 读不到就返回 null，让子进程自己报缺凭据。
     */
    private static String readApiKeyFile(String path) {
        if (path == null || path.isBlank()) {
            return null;
        }
        Path file = Path.of(path).toAbsolutePath().normalize();
        if (!Files.isRegularFile(file)) {
            return null;
        }
        try {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                String text = line.trim();
                if (text.isEmpty() || text.startsWith("#")) {
                    continue;
                }
                int eq = text.indexOf('=');
                String key = (eq < 0 ? text : text.substring(0, eq)).trim();
                String value = eq < 0 ? "" : text.substring(eq + 1).trim();
                if (("DEEPSEEK_API_KEY".equals(key) || "apiKey".equals(key) || "api-key".equals(key))
                        && !value.isEmpty()) {
                    return value;
                }
            }
        } catch (IOException e) {
            // 读失败等同于没有 key：子进程会给出明确错误
            return null;
        }
        return null;
    }

    /** 发一个请求并等响应；超时或进程已退出都会抛异常。 */
    public JsonNode request(String method, JsonNode params, Duration timeout)
            throws DshRpcException, TimeoutException {
        if (closed.get()) {
            throw new DshRpcException(-1, "dsh 子进程已关闭");
        }
        String id = Long.toString(idSeq.getAndIncrement());
        ObjectNode frame = MAPPER.createObjectNode();
        frame.put("jsonrpc", "2.0");
        frame.put("id", id);
        frame.put("method", method);
        if (params != null && !params.isNull()) {
            frame.set("params", params);
        }
        CompletableFuture<JsonNode> future = new CompletableFuture<>();
        pending.put(id, future);
        try {
            writeLine(MAPPER.writeValueAsString(frame));
            return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            pending.remove(id);
            throw e;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            pending.remove(id);
            throw new DshRpcException(-1, "等待响应时被中断", e);
        } catch (ExecutionException e) {
            pending.remove(id);
            Throwable cause = e.getCause();
            if (cause instanceof DshRpcException rpc) {
                throw rpc;
            }
            throw new DshRpcException(-1, "读取响应失败: " + cause.getMessage(), cause);
        } catch (IOException e) {
            pending.remove(id);
            throw new DshRpcException(-1, "写请求失败: " + e.getMessage(), e);
        }
    }

    /** 注册通知处理器：所有非响应帧都会回调一次。 */
    public void onNotification(Consumer<JsonNode> handler) {
        notificationHandlers.add(handler);
    }

    /** 注册"进程退出"回调，用来让等待方立刻失败而不是干等到超时。 */
    public void onClosed(Runnable handler) {
        closeHandlers.add(handler);
    }

    public String stderrTail() {
        synchronized (stderrTail) {
            return stderrTail.toString();
        }
    }

    /** 先礼貌 shutdown，进程不退再强杀。可重复调用。 */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        try {
            // 这里不能走 request()：它一看到 closed 就会拒绝，shutdown 根本发不出去。
            // 直接写协议帧，不需要等响应 —— 进程退出本身就是确认。
            ObjectNode frame = MAPPER.createObjectNode();
            frame.put("jsonrpc", "2.0");
            frame.put("id", Long.toString(idSeq.getAndIncrement()));
            frame.put("method", "shutdown");
            writeLine(MAPPER.writeValueAsString(frame));
        } catch (Exception ignored) {
            // 子进程可能已经死了，shutdown 失败不影响后面的清理
        }
        try {
            if (!process.waitFor(SHUTDOWN_GRACE.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            process.destroyForcibly();
        } finally {
            notifyClosed();
        }
    }

    private void writeLine(String line) throws IOException {
        stdin.write(line);
        stdin.write('\n');
        stdin.flush();
    }

    private void startStdoutReader() {
        Thread t = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) {
                        continue;
                    }
                    dispatch(line);
                }
            } catch (IOException ignored) {
                // 进程被杀时读流会抛，属于正常退出路径
            } finally {
                notifyClosed();
                failPending("dsh 子进程已退出");
            }
        }, "dsh-stdout-reader");
        t.setDaemon(true);
        t.start();
    }

    private void startStderrDrain() {
        Thread t = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    synchronized (stderrTail) {
                        stderrTail.append(line).append('\n');
                        if (stderrTail.length() > STDERR_KEEP_CHARS) {
                            stderrTail.delete(0, stderrTail.length() - STDERR_KEEP_CHARS);
                        }
                    }
                }
            } catch (IOException ignored) {
                // 同上
            }
        }, "dsh-stderr-drain");
        t.setDaemon(true);
        t.start();
    }

    private void dispatch(String line) {
        JsonNode frame;
        try {
            frame = MAPPER.readTree(line);
        } catch (IOException e) {
            // 畸形行忽略：协议里写明了客户端应跳过
            return;
        }
        boolean hasMethod = frame.hasNonNull("method");
        String id = frame.hasNonNull("id") ? frame.get("id").asText() : null;
        if (!hasMethod && id != null) {
            CompletableFuture<JsonNode> future = pending.remove(id);
            if (future == null) {
                return;
            }
            JsonNode error = frame.get("error");
            if (error != null && !error.isNull()) {
                future.completeExceptionally(new DshRpcException(
                        error.path("code").asInt(-1),
                        error.path("message").asText("未知错误")));
            } else {
                future.complete(frame.path("result"));
            }
            return;
        }
        if (hasMethod) {
            for (Consumer<JsonNode> handler : notificationHandlers) {
                try {
                    handler.accept(frame);
                } catch (RuntimeException ignored) {
                    // 单个处理器出错不能把读线程带走
                }
            }
        }
    }

    private void failPending(String message) {
        for (String id : pending.keySet()) {
            CompletableFuture<JsonNode> future = pending.remove(id);
            if (future != null) {
                future.completeExceptionally(new DshRpcException(-1, message));
            }
        }
    }

    private void notifyClosed() {
        for (Runnable handler : closeHandlers) {
            try {
                handler.run();
            } catch (RuntimeException ignored) {
                // 清理路径上的异常不外抛
            }
        }
    }
}
