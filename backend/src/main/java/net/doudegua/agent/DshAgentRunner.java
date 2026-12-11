package net.doudegua.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 跑一次 agent 任务：起一个 dsh 子进程，initialize，发一条 prompt，
 * 从 session.event 里等到 turn/end，然后关进程。
 * <p>
 * 为什么一任务一进程：
 * <ul>
 *   <li>协议没有 cancel，也没有按会话关闭，要中断一轮只能杀进程；</li>
 *   <li>SDK 创建的 agent 活到进程退出，复用进程会让会话和内存一直涨；</li>
 *   <li>实测进程启动到 initialize 返回只要 0.3~0.4 秒，代价可以接受。</li>
 * </ul>
 * 协议里 session/prompt 只返回入队回执（messageId），不会给这一轮的最终结果。
 * "这一轮结束了"必须从通知里判断：turn/end 是权威信号，
 * session.status 变成 idle 只作为兜底。
 * <p>
 * 实例可以共享：一次任务的状态都是 run 内部的局部变量，不放在字段上。
 */
public class DshAgentRunner {

    private static final Logger log = LoggerFactory.getLogger(DshAgentRunner.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final AgentDshProperties config;

    public DshAgentRunner(AgentDshProperties config) {
        this.config = config;
    }

    /**
     * 同步跑一条 prompt。
     *
     * @param sessionId 业务侧的会话 id，直接当 DSH session id 用；
     *                  未知 id 会让 DSH 惰性创建会话，所以不需要预先建
     * @param prompt    用户消息文本
     */
    public AgentRunResult run(String sessionId, String prompt) {
        return run(sessionId, prompt, event -> {
        });
    }

    /**
     * 带事件观察者的版本：把执行过程（步骤、工具调用、助手文本、结束原因）
     * 实时交给调用方，用于 SSE 推送。观察者抛异常不影响任务本身。
     */
    public AgentRunResult run(String sessionId, String prompt, Consumer<AgentEvent> observer) {
        final long start = System.nanoTime();
        try (DshProcess dsh = DshProcess.start(config)) {
            CompletableFuture<AgentRunResult> finished = new CompletableFuture<>();
            AtomicReference<String> lastAssistantText = new AtomicReference<>("");
            AtomicReference<AgentTokenUsage> usage = new AtomicReference<>(AgentTokenUsage.ZERO);

            // 进程退出时立刻让等待方失败，而不是干等到任务超时
            dsh.onClosed(() -> finished.completeExceptionally(
                    new IOException("dsh 子进程提前退出。stderr: " + dsh.stderrTail())));
            dsh.onNotification(frame -> onNotification(frame, sessionId, finished, lastAssistantText,
                    usage, start, observer));

            JsonNode init = dsh.request("initialize", initializeParams(), config.getStartupTimeout());
            log.info("dsh initialize 完成: {} session={}", init.path("serverInfo").path("name").asText(), sessionId);

            JsonNode promptResult = dsh.request("session/prompt", promptParams(sessionId, prompt),
                    config.getStartupTimeout());
            log.info("dsh 已接收 prompt: session={} messageId={}", sessionId,
                    promptResult.path("messageId").asText());

            return finished.get(config.getTaskTimeout().toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 协议没有 cancel，超时等于放弃这一轮：关进程就是唯一手段
            log.warn("dsh 任务超时，准备终止子进程: session={}", sessionId);
            return AgentRunResult.timeout(elapsedMs(start));
        } catch (DshRpcException e) {
            log.error("dsh 协议/进程错误: session={} code={} message={}", sessionId, e.getCode(), e.getMessage());
            return AgentRunResult.error("dsh 通信失败: " + e.getMessage(), elapsedMs(start));
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            log.error("dsh 任务失败: session={} cause={}", sessionId, cause.getMessage());
            return AgentRunResult.error(String.valueOf(cause.getMessage()), elapsedMs(start));
        } catch (IOException e) {
            log.error("dsh 子进程启动失败: session={}", sessionId, e);
            return AgentRunResult.error("启动 dsh 失败: " + e.getMessage(), elapsedMs(start));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentRunResult.error("等待任务结果时被中断", elapsedMs(start));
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

    /**
     * 只处理这一次会话的通知。
     * <p>
     * assistant 文本在一条消息完成时整块到达；多步任务里可能有多条 assistant 消息，
     * 这里取最后一条非空的当最终答复（中间步骤通常是"我要调用工具"这类话）。
     */
    private void onNotification(JsonNode frame, String sessionId,
                                CompletableFuture<AgentRunResult> finished,
                                AtomicReference<String> lastAssistantText,
                                AtomicReference<AgentTokenUsage> usage,
                                long start,
                                Consumer<AgentEvent> observer) {
        String method = frame.path("method").asText("");
        JsonNode params = frame.path("params");

        if ("session.status".equals(method)) {
            boolean idle = "idle".equals(params.path("status").asText());
            boolean sameSession = sessionId.equals(params.path("sessionId").asText());
            if (idle && sameSession && !finished.isDone()) {
                // 兜底：理论上 turn/end 会先到；万一没到，idle 说明这一轮已经不再运行
                finished.complete(AgentRunResult.success(lastAssistantText.get(), elapsedMs(start), usage.get()));
            }
            return;
        }
        if (!"session.event".equals(method)) {
            return;
        }
        if (!sessionId.equals(params.path("sessionId").asText())) {
            return;
        }
        JsonNode event = params.path("event");
        String type = event.path("type").asText("");
        JsonNode data = event.path("data");
        switch (type) {
            case "step/start" -> emit(observer, "step/start", Map.of(
                    "turn", data.path("turn").asInt(),
                    "step", data.path("step").asInt()));
            case "tool/call" -> emit(observer, "tool/call", Map.of(
                    "turn", data.path("turn").asInt(),
                    "step", data.path("step").asInt(),
                    "callId", data.path("callId").asText(""),
                    "name", data.path("name").asText(""),
                    "arguments", truncate(data.path("arguments").asText(""), 600)));
            case "tool/result" -> emit(observer, "tool/result", Map.of(
                    "callId", data.path("message").path("toolCallId").asText(""),
                    "text", truncate(extractMessageText(data.path("message")), 800)));
            case "assistant/message" -> {
                String text = extractText(event);
                lastAssistantText.set(text);
                accumulateUsage(data.path("usage"), usage);
                emit(observer, "assistant/message", Map.of("text", text));
            }
            case "turn/end" -> {
                JsonNode reason = event.path("data").path("reason");
                String kind = reason.path("kind").asText("");
                emit(observer, "turn/end", Map.of("kind", kind));
                if ("completed".equals(kind)) {
                    finished.complete(AgentRunResult.success(lastAssistantText.get(), elapsedMs(start), usage.get()));
                } else {
                    JsonNode error = reason.path("error");
                    finished.complete(AgentRunResult.failed(
                            error.path("code").asText("TURN_" + kind.toUpperCase()),
                            error.path("message").asText("这一轮以 " + kind + " 结束"),
                            elapsedMs(start), usage.get()));
                }
            }
            default -> {
                // 其余事件（step/start、tool/call 等）这一版不消费，
                // 后面做 SSE 流式输出时在这里接
            }
        }
    }

    /** DSH 的 usage 字段累加到本轮总量；字段缺失就当 0 */
    private static void accumulateUsage(JsonNode usage, AtomicReference<AgentTokenUsage> total) {
        if (usage == null || !usage.isObject()) {
            return;
        }
        total.set(total.get().plus(new AgentTokenUsage(
                usage.path("inputTokens").asInt(0),
                usage.path("outputTokens").asInt(0),
                usage.path("cacheReadTokens").asInt(0),
                usage.path("cacheWriteTokens").asInt(0),
                usage.path("totalTokens").asInt(0))));
    }

    private static void emit(Consumer<AgentEvent> observer, String type, Map<String, Object> payload) {
        try {
            observer.accept(AgentEvent.of(type, payload));
        } catch (RuntimeException ignored) {
            // 观察者出错不能把读线程带走
        }
    }

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    /** 把一条消息里的 text block 拼起来；没有文本就返回空串。 */
    private String extractText(JsonNode event) {
        return extractMessageText(event.path("data").path("message"));
    }

    private static String extractMessageText(JsonNode message) {
        JsonNode content = message.path("content");
        if (!content.isArray()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (JsonNode block : content) {
            if ("text".equals(block.path("type").asText())) {
                sb.append(block.path("text").asText());
            }
        }
        return sb.toString();
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
