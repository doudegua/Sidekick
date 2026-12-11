package net.doudegua.agent;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * worker 池：按负载把任务分给长期存活的 DSH 进程。
 * <p>
 * 路由策略是"最小活跃会话数 + 轮转打破平手"，不做 session 粘性——
 * 每个业务任务本来就是新 session（sessionId = task-uuid），不存在"第二次问要回同一个进程"。
 * 将来要做多轮对话时，需要在 task 表里记 worker 名并按它路由。
 * <p>
 * 池子大小固定为 agent.pool.workers；每个 worker 内部还有会话上限
 * agent.pool.sessions-per-worker，所以池的总并发 = workers × sessionsPerWorker。
 * 消费者线程数（RabbitMQ listener concurrency）应该不小于这个值，否则池子吃不饱。
 */
@Component
public class DshWorkerPool {

    private static final Logger log = LoggerFactory.getLogger(DshWorkerPool.class);

    private final AgentDshProperties dshConfig;
    private final AgentPoolProperties poolConfig;
    private final List<Slot> slots;
    private final AtomicInteger cursor = new AtomicInteger();

    public DshWorkerPool(AgentDshProperties dshConfig, AgentPoolProperties poolConfig) {
        this.dshConfig = dshConfig;
        this.poolConfig = poolConfig;
        int size = Math.max(1, poolConfig.getWorkers());
        List<Slot> list = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            list.add(new Slot("dsh-worker-" + i));
        }
        this.slots = List.copyOf(list);
        log.info("dsh worker 池已创建: workers={} sessionsPerWorker={} 总并发={}",
                size, poolConfig.getSessionsPerWorker(), size * poolConfig.getSessionsPerWorker());
    }

    /** 在池里跑一轮会话；进程启动失败或池满时返回 ERROR 状态。 */
    public AgentRunResult run(String sessionId, String prompt, Consumer<AgentEvent> observer) {
        Slot slot = pickSlot();
        DshWorker worker;
        try {
            worker = slot.ensureStarted();
        } catch (IOException e) {
            log.error("启动 dsh worker 失败: slot={}", slot.name, e);
            return AgentRunResult.error("启动 dsh worker 失败: " + e.getMessage(), 0);
        }
        try {
            return worker.run(sessionId, prompt, observer);
        } finally {
            slot.afterRun(worker);
        }
    }

    /** 运行状态快照，排查时用（也可以挂到 actuator 上，这里先只打日志/测试用） */
    public Map<String, Object> status() {
        Map<String, Object> status = new LinkedHashMap<>();
        for (Slot slot : slots) {
            status.put(slot.name, slot.status());
        }
        return status;
    }

    private Slot pickSlot() {
        int n = slots.size();
        int start = Math.floorMod(cursor.getAndIncrement(), n);
        Slot best = slots.get(start);
        int bestLoad = Integer.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            Slot slot = slots.get((start + i) % n);
            int load = slot.load();
            if (load < bestLoad) {
                best = slot;
                bestLoad = load;
            }
        }
        return best;
    }

    @PreDestroy
    public void shutdown() {
        for (Slot slot : slots) {
            slot.close();
        }
    }

    private final class Slot {
        private final String name;
        private DshWorker worker;

        private Slot(String name) {
            this.name = name;
        }

        /** 懒启动，回收后重建。synchronized 保证同一 slot 不会起两个进程。 */
        private synchronized DshWorker ensureStarted() throws IOException {
            if (worker == null || !worker.isUsable()) {
                if (worker != null) {
                    worker.close();
                }
                worker = DshWorker.start(name, dshConfig,
                        poolConfig.getSessionsPerWorker(),
                        poolConfig.getRecycleAfterSessions(),
                        poolConfig.getAcquireTimeout());
            }
            return worker;
        }

        private void afterRun(DshWorker used) {
            if (used.isUsable()) {
                return;
            }
            synchronized (this) {
                if (worker == used) {
                    worker = null;
                    log.info("worker 已回收，等待下次任务重建: slot={}", name);
                }
            }
        }

        private int load() {
            DshWorker current = worker;
            return current == null ? 0 : current.activeSessions();
        }

        private Map<String, Object> status() {
            DshWorker current = worker;
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("started", current != null);
            row.put("usable", current != null && current.isUsable());
            row.put("activeSessions", current == null ? 0 : current.activeSessions());
            return row;
        }

        private synchronized void close() {
            if (worker != null) {
                worker.close();
                worker = null;
            }
        }
    }
}
