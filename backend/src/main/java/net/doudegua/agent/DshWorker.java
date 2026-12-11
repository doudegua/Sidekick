package net.doudegua.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * 一个长期存活的 DSH worker：一个子进程 + 多个并发会话。
 * <p>
 * 会话隔离靠 sessionId：DSH 通知里带 sessionId，这里路由到对应
 * {@link DshSessionState}。但底层是共享的：同一个 workspace、同一个持久 shell、
 * 同一组 MCP 客户端。所以池化只适合"任务部内、读多写少"的场景——
 * 涉及 bash 改文件的任务应该走后端开关切回一任务一进程。
 * <p>
 * 两个必须接受的限制：
 * <ul>
 *   <li>协议没有按会话取消。某个会话超时，只能杀整个进程，
 *       同进程其他会话一起失败（会返回 ERROR/TIMEOUT，由 MQ 重投或用户重试）；</li>
 *   <li>协议没有按会话关闭。会话会一直留在进程里，所以按处理数量回收重建。</li>
 * </ul>
 */
public final class DshWorker implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(DshWorker.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final String name;
    private final AgentDshProperties config;
    private final DshProcess process;
    private final Semaphore permits;
    private final int recycleAfterSessions;
    private final Duration acquireTimeout;
    private final Map<String, DshSessionState> sessions = new ConcurrentHashMap<>();
    private final AtomicInteger servedSessions = new AtomicInteger();
    private final AtomicBoolean retired = new AtomicBoolean(false);
    private final AtomicBoolean closed = new AtomicBoolean(false);

    private DshWorker(String name, AgentDshProperties config, DshProcess process,
                      int sessionsPerWorker, int recycleAfterSessions, Duration acquireTimeout) {
        this.name = name;
        this.config = config;
        this.process = process;
        this.permits = new Semaphore(sessionsPerWorker);
        this.recycleAfterSessions = recycleAfterSessions;
        this.acquireTimeout = acquireTimeout;
    }

    /** 启动并完成 initialize。初始化失败时关掉进程并抛异常。 */
    public static DshWorker start(String name, AgentDshProperties config, int sessionsPerWorker,
                                  int recycleAfterSessions, Duration acquireTimeout) throws IOException {
        DshProcess process = DshProcess.start(config);
        DshWorker worker = new DshWorker(name, config, process, sessionsPerWorker,
                recycleAfterSessions, acquireTimeout);
        process.onNotification(worker::dispatch);
        process.onClosed(() -> worker.failAll("dsh worker 进程退出"));
        ObjectNode params = MAPPER.createObjectNode();
        params.put("cwd", java.nio.file.Path.of(config.getWorkspace()).toAbsolutePath().normalize().toString());
        params.put("provider", config.getProvider());
        params.put("model", config.getModel());
        try {
            process.request("initialize", params, config.getStartupTimeout());
        } catch (RuntimeException | TimeoutException e) {
            process.close();
            throw new IOException("dsh worker initialize 失败: " + e.getMessage(), e);
        }
        log.info("dsh worker 已就绪: name={} 会话上限={}", name, sessionsPerWorker);
        return worker;
    }

    /**
     * 在共享进程里跑一轮会话。
     *
     * @return 本轮结果；worker 满/超时/进程死时返回对应错误状态，不抛异常
     */
    public AgentRunResult run(String sessionId, String prompt, Consumer<AgentEvent> observer) {
        if (closed.get() || retired.get()) {
            return AgentRunResult.error("worker 不可用（已回收）", 0);
        }
        boolean acquired = false;
        try {
            acquired = permits.tryAcquire(acquireTimeout.toMillis(), TimeUnit.MILLISECONDS);
            if (!acquired) {
                return AgentRunResult.error("worker 并发已满，稍后重试", 0);
            }
            DshSessionState state = new DshSessionState(sessionId, observer);
            sessions.put(sessionId, state);
            try {
                process.request("session/prompt", promptParams(sessionId, prompt), config.getStartupTimeout());
                AgentRunResult result = state.finished().get(config.getTaskTimeout().toMillis(), TimeUnit.MILLISECONDS);
                servedSessions.incrementAndGet();
                return result;
            } catch (TimeoutException e) {
                // 没有按会话取消：只能回收整个 worker，同进程其他会话一起失败
                log.warn("worker 会话超时，回收整个进程: worker={} session={}", name, sessionId);
                state.failTimeout();
                close();
                return AgentRunResult.timeout(0);
            } catch (ExecutionException e) {
                Throwable cause = e.getCause() == null ? e : e.getCause();
                return AgentRunResult.error(String.valueOf(cause.getMessage()), 0);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return AgentRunResult.error("等待任务结果时被中断", 0);
            } catch (DshRpcException e) {
                return AgentRunResult.error("dsh 通信失败: " + e.getMessage(), 0);
            } finally {
                sessions.remove(sessionId);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentRunResult.error("等待 worker 并发许可时被中断", 0);
        } finally {
            if (acquired) {
                permits.release();
            }
            maybeRetireWhenIdle();
        }
    }

    private void dispatch(JsonNode frame) {
        String method = frame.path("method").asText("");
        if (!"session.event".equals(method) && !"session.status".equals(method)) {
            return;
        }
        String sessionId = frame.path("params").path("sessionId").asText("");
        DshSessionState state = sessions.get(sessionId);
        if (state != null) {
            state.accept(frame);
        }
    }

    private void failAll(String message) {
        for (DshSessionState state : sessions.values()) {
            state.fail(message);
        }
        sessions.clear();
    }

    /** 处理满设定数量且当前空闲时，标记退休并关闭，让池子重建一个新的。 */
    private void maybeRetireWhenIdle() {
        if (servedSessions.get() < recycleAfterSessions) {
            return;
        }
        if (!sessions.isEmpty()) {
            return;
        }
        if (retired.compareAndSet(false, true)) {
            log.info("worker 达到会话上限，回收: name={} 已处理={}", name, servedSessions.get());
            close();
        }
    }

    public boolean isUsable() {
        return !closed.get() && !retired.get();
    }

    public int activeSessions() {
        return sessions.size();
    }

    public String name() {
        return name;
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        failAll("worker 关闭");
        process.close();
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
