package net.doudegua.agent;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * 一次 DSH 会话的状态：收集助手文本/token 用量、把过程事件转给观察者、判断本轮结束。
 * <p>
 * 从 DshAgentRunner 抽出来的原因：单任务一进程时"一个进程只有一个会话"，
 * 状态放在 run() 的局部变量里就够了；池化之后一个进程要同时跑多个会话，
 * 通知得按 sessionId 路由到各自的实例上，所以状态必须能独立存在。
 */
public final class DshSessionState {

    private final String sessionId;
    private final Consumer<AgentEvent> observer;
    private final long startNanos = System.nanoTime();
    private final CompletableFuture<AgentRunResult> finished = new CompletableFuture<>();
    private final AtomicReference<String> lastText = new AtomicReference<>("");
    private final AtomicReference<AgentTokenUsage> usage = new AtomicReference<>(AgentTokenUsage.ZERO);

    public DshSessionState(String sessionId, Consumer<AgentEvent> observer) {
        this.sessionId = sessionId;
        this.observer = observer == null ? event -> {
        } : observer;
    }

    public String sessionId() {
        return sessionId;
    }

    public CompletableFuture<AgentRunResult> finished() {
        return finished;
    }

    public boolean matches(JsonNode frame) {
        return sessionId.equals(frame.path("params").path("sessionId").asText());
    }

    /** 处理一条 session.event / session.status 通知。线程安全由调用方保证（读线程单线程分发）。 */
    public void accept(JsonNode frame) {
        if (finished.isDone()) {
            return;
        }
        String method = frame.path("method").asText("");
        JsonNode params = frame.path("params");
        if ("session.status".equals(method)) {
            boolean idle = "idle".equals(params.path("status").asText());
            if (idle && matches(frame)) {
                // 兜底：理论上 turn/end 先到；万一没到，idle 说明这一轮不再运行
                finished.complete(AgentRunResult.success(lastText.get(), elapsedMs(), usage.get()));
            }
            return;
        }
        if (!"session.event".equals(method) || !matches(frame)) {
            return;
        }
        JsonNode event = params.path("event");
        String type = event.path("type").asText("");
        JsonNode data = event.path("data");
        switch (type) {
            case "step/start" -> emit("step/start", Map.of(
                    "turn", data.path("turn").asInt(),
                    "step", data.path("step").asInt()));
            case "tool/call" -> emit("tool/call", Map.of(
                    "turn", data.path("turn").asInt(),
                    "step", data.path("step").asInt(),
                    "callId", data.path("callId").asText(""),
                    "name", data.path("name").asText(""),
                    "arguments", truncate(data.path("arguments").asText(""), 600)));
            case "tool/result" -> emit("tool/result", Map.of(
                    "callId", data.path("message").path("toolCallId").asText(""),
                    "text", truncate(extractMessageText(data.path("message")), 800)));
            case "assistant/message" -> {
                String text = extractMessageText(data.path("message"));
                lastText.set(text);
                accumulateUsage(data.path("usage"));
                emit("assistant/message", Map.of("text", text));
            }
            case "turn/end" -> {
                JsonNode reason = data.path("reason");
                String kind = reason.path("kind").asText("");
                emit("turn/end", Map.of("kind", kind));
                if ("completed".equals(kind)) {
                    finished.complete(AgentRunResult.success(lastText.get(), elapsedMs(), usage.get()));
                } else {
                    JsonNode error = reason.path("error");
                    finished.complete(AgentRunResult.failed(
                            error.path("code").asText("TURN_" + kind.toUpperCase()),
                            error.path("message").asText("这一轮以 " + kind + " 结束"),
                            elapsedMs(), usage.get()));
                }
            }
            default -> {
                // step/end、tool/approval 等这一版不消费
            }
        }
    }

    public void fail(String message) {
        finished.complete(AgentRunResult.error(message, elapsedMs()));
    }

    public void failTimeout() {
        finished.complete(AgentRunResult.timeout(elapsedMs()));
    }

    private void emit(String type, Map<String, Object> payload) {
        try {
            observer.accept(AgentEvent.of(type, payload));
        } catch (RuntimeException ignored) {
            // 观察者出错不能把读线程带走
        }
    }

    private void accumulateUsage(JsonNode usageNode) {
        if (usageNode == null || !usageNode.isObject()) {
            return;
        }
        usage.set(usage.get().plus(new AgentTokenUsage(
                usageNode.path("inputTokens").asInt(0),
                usageNode.path("outputTokens").asInt(0),
                usageNode.path("cacheReadTokens").asInt(0),
                usageNode.path("cacheWriteTokens").asInt(0),
                usageNode.path("totalTokens").asInt(0))));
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

    private static String truncate(String text, int max) {
        if (text == null) {
            return "";
        }
        return text.length() <= max ? text : text.substring(0, max) + "…";
    }

    private long elapsedMs() {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }
}
