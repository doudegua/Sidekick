package net.doudegua.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

/**
 * "一任务一进程"的实现：起一个 dsh，跑一轮，关掉。
 * <p>
 * 池化（{@link DshWorkerPool}）是默认路径，这个类保留作 fallback：
 * agent.pool.enabled=false 时用它，也用来做对照测试。
 * 事件解析在 {@link DshSessionState} 里，和池化路径共用。
 */
public class DshAgentRunner {

    private static final Logger log = LoggerFactory.getLogger(DshAgentRunner.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AgentDshProperties config;

    public DshAgentRunner(AgentDshProperties config) {
        this.config = config;
    }

    public AgentRunResult run(String sessionId, String prompt) {
        return run(sessionId, prompt, event -> {
        });
    }

    /** 带事件观察者的版本，用于 SSE。 */
    public AgentRunResult run(String sessionId, String prompt, Consumer<AgentEvent> observer) {
        long start = System.nanoTime();
        DshSessionState state = new DshSessionState(sessionId, observer);
        try (DshProcess dsh = DshProcess.start(config)) {
            dsh.onClosed(() -> state.fail("dsh 子进程提前退出。stderr: " + dsh.stderrTail()));
            dsh.onNotification(state::accept);

            JsonNode init = dsh.request("initialize", initializeParams(), config.getStartupTimeout());
            log.info("dsh initialize 完成: {} session={}", init.path("serverInfo").path("name").asText(), sessionId);
            dsh.request("session/prompt", promptParams(sessionId, prompt), config.getStartupTimeout());
            return state.finished().get(config.getTaskTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 协议没有 cancel，超时等于放弃这一轮：关进程就是唯一手段（try-with-resources 负责）
            log.warn("dsh 任务超时，终止子进程: session={}", sessionId);
            return AgentRunResult.timeout((System.nanoTime() - start) / 1_000_000L);
        } catch (DshRpcException e) {
            log.error("dsh 协议/进程错误: session={} code={} message={}", sessionId, e.getCode(), e.getMessage());
            return AgentRunResult.error("dsh 通信失败: " + e.getMessage(), 0);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.error("dsh 任务失败: session={} cause={}", sessionId, cause.getMessage());
            return AgentRunResult.error(String.valueOf(cause.getMessage()), 0);
        } catch (IOException e) {
            log.error("dsh 子进程启动失败: session={}", sessionId, e);
            return AgentRunResult.error("启动 dsh 失败: " + e.getMessage(), 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentRunResult.error("等待任务结果时被中断", 0);
        }
    }

    private ObjectNode initializeParams() {
        ObjectNode params = MAPPER.createObjectNode();
        params.put("cwd", java.nio.file.Path.of(config.getWorkspace()).toAbsolutePath().normalize().toString());
        params.put("provider", config.getProvider());
        params.put("model", config.getModel());
        return params;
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
