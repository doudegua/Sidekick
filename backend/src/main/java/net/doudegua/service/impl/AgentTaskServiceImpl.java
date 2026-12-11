package net.doudegua.service.impl;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import net.doudegua.agent.AgentRunResult;
import net.doudegua.agent.DshAgentRunner;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.dto.AgentTaskStatus;
import net.doudegua.mapper.AgentTaskMapper;
import net.doudegua.service.AgentTaskService;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.UUID;
import java.util.concurrent.ExecutorService;

/**
 * 任务编排的最小版本：入库 → 线程池里跑 → 把终态写回。
 * <p>
 * 这一版故意不接 RabbitMQ：先把"任务状态机 + DSH 子进程 + 结果落库"这条链路跑通，
 * 后面换成 MQ 时，PENDING 之后的那段逻辑（{@link #execute}）原样搬进 consumer 即可。
 * 当前用线程池的代价也说清楚：进程重启会把 RUNNING 的任务留在库里，
 * 需要靠启动时的"僵尸任务回收"或 DLT 补偿，MQ 版本会正经处理这件事。
 */
@Slf4j
@Service
public class AgentTaskServiceImpl implements AgentTaskService {

    @Resource
    AgentTaskMapper agentTaskMapper;

    @Resource
    DshAgentRunner dshAgentRunner;

    @Resource(name = "agentTaskExecutor")
    ExecutorService agentTaskExecutor;

    @Override
    public AgentTask submit(int userId, String prompt) {
        AgentTask task = new AgentTask();
        task.setUserId(userId);
        // sessionId 在入库前就定下来，它同时是 DSH 那边的会话 id；
        // 用 UUID 而不是"task-{id}"，是为了不依赖自增 id 的时序
        task.setSessionId("task-" + UUID.randomUUID());
        task.setPrompt(prompt);
        task.setStatus(AgentTaskStatus.PENDING);
        task.setCreatedAt(new Date());
        agentTaskMapper.insert(task);
        log.info("agent 任务已入库: id={} user={} session={}", task.getId(), userId, task.getSessionId());

        agentTaskExecutor.execute(() -> execute(task.getId()));
        return task;
    }

    @Override
    public AgentTask find(int userId, long taskId) {
        AgentTask task = agentTaskMapper.selectById(taskId);
        if (task == null || !Integer.valueOf(userId).equals(task.getUserId())) {
            return null;
        }
        return task;
    }

    /**
     * 真正跑一次任务。只被线程池调用。
     * <p>
     * 这里不用 @Transactional：DSH 那次调用要几秒到几分钟，
     * 把长事务套在它外面会一直占着数据库连接，也没必要。
     * 两次状态写入各自是短事务（自动提交）。
     */
    private void execute(long taskId) {
        AgentTask task = agentTaskMapper.selectById(taskId);
        if (task == null || task.getStatus().isTerminal()) {
            return;
        }

        AgentTask running = new AgentTask();
        running.setId(taskId);
        running.setStatus(AgentTaskStatus.RUNNING);
        running.setStartedAt(new Date());
        agentTaskMapper.updateById(running);

        long start = System.currentTimeMillis();
        AgentRunResult result = dshAgentRunner.run(task.getSessionId(), task.getPrompt());
        log.info("agent 任务结束: id={} status={} 耗时={}ms", taskId, result.status(),
                System.currentTimeMillis() - start);

        AgentTask finished = new AgentTask();
        finished.setId(taskId);
        finished.setStatus(toTaskStatus(result.status()));
        finished.setResult(result.text());
        finished.setErrorCode(result.errorCode());
        finished.setErrorMessage(truncate(result.error()));
        finished.setFinishedAt(new Date());
        agentTaskMapper.updateById(finished);
    }

    private static AgentTaskStatus toTaskStatus(AgentRunResult.Status status) {
        return switch (status) {
            case SUCCESS -> AgentTaskStatus.SUCCESS;
            case FAILED -> AgentTaskStatus.FAILED;
            case TIMEOUT -> AgentTaskStatus.TIMEOUT;
            case ERROR -> AgentTaskStatus.ERROR;
        };
    }

    /** error_message 列只有 1024，异常链拼接后可能超长，截断而不是让 update 报错。 */
    private static String truncate(String message) {
        if (message == null) {
            return null;
        }
        return message.length() <= 1000 ? message : message.substring(0, 1000);
    }
}
