package net.doudegua.service.impl;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import net.doudegua.agent.AgentBudgetService;
import net.doudegua.agent.AgentEvent;
import net.doudegua.agent.AgentEventPublisher;
import net.doudegua.agent.AgentEventPublisher;
import net.doudegua.agent.AgentPoolProperties;
import net.doudegua.agent.AgentMqConst;
import net.doudegua.agent.AgentPreset;
import net.doudegua.agent.AgentSandboxProperties;
import net.doudegua.agent.AgentRunResult;
import net.doudegua.agent.AgentTaskMessage;
import net.doudegua.agent.DshAgentRunner;
import net.doudegua.agent.DshSandboxRunner;
import net.doudegua.agent.DshWorkerPool;
import net.doudegua.entity.dto.AgentTask;
import net.doudegua.entity.dto.AgentTaskStatus;
import net.doudegua.mapper.AgentTaskMapper;
import net.doudegua.service.AgentTaskService;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 任务编排：提交 -> MQ -> 消费者抢占 -> 跑 DSH -> 写终态。
 * <p>
 * 三段职责分开是有意的：
 * <ul>
 *   <li>{@link #submit} 只写库和投消息，不碰 DSH，所以接口能立刻返回；</li>
 *   <li>{@link #handle} 由消费者调用，先抢占再执行，重复消息靠 DB 条件更新挡掉；</li>
 *   <li>{@link #recoverOnStartup} 处理"进程半路被杀"留下的 PENDING/RUNNING。</li>
 * </ul>
 * 进程模型仍然是"一任务一 DSH 子进程"，池化留到下一轮，用压测数据决定。
 */
@Slf4j
@Service
public class AgentTaskServiceImpl implements AgentTaskService {

    /** RUNNING 超过这个时长视为僵尸任务，启动时放回 PENDING */
    private static final long STALE_RUNNING_THRESHOLD_MS = 30 * 60 * 1000L;

    @Resource
    AgentTaskMapper agentTaskMapper;

    @Resource
    DshAgentRunner dshAgentRunner;

    @Resource
    DshWorkerPool dshWorkerPool;

    @Resource
    AgentPoolProperties agentPoolProperties;

    @Resource
    AgentSandboxProperties agentSandboxProperties;

    @Resource
    DshSandboxRunner dshSandboxRunner;

    @Resource
    RabbitTemplate rabbitTemplate;

    @Resource
    AgentEventPublisher agentEventPublisher;

    @Resource
    AgentBudgetService agentBudgetService;

    @Override
    public AgentTask submit(int userId, String prompt, String presetId) {
        // 提交前先过成本闸门：频率 + 当日 token 预算。不满足直接 429，不花 token。
        agentBudgetService.assertCanSubmit(userId);

        AgentPreset preset = AgentPreset.from(presetId);
        AgentTask task = new AgentTask();
        task.setUserId(userId);
        // 库里存用户原话和预设 id，岗位指令在消费端拼——展示层看到的是用户问的，
        // 执行时再套上岗位提示词和输出契约
        task.setPreset(preset.id());
        // sessionId 在入库前就定下来，它同时是 DSH 那边的会话 id。
        // 必须全局唯一：同名 session 在 DSH 里已存在时，prompt 会被直接拒绝，
        // 要复用只能走 session/resume（见 DshProcess 的注释）。
        task.setSessionId("task-" + UUID.randomUUID());
        task.setPrompt(prompt);
        task.setStatus(AgentTaskStatus.PENDING);
        task.setCreatedAt(new Date());
        agentTaskMapper.insert(task);
        log.info("agent 任务已入库: id={} user={} session={}", task.getId(), userId, task.getSessionId());

        try {
            rabbitTemplate.convertAndSend(AgentMqConst.TASK_QUEUE, new AgentTaskMessage(task.getId()));
        } catch (AmqpException e) {
            // 投递失败时任务会永远停在 PENDING（启动恢复会兜底，但别让前端一直等）。
            // 直接标成 ERROR 更诚实：这不是 agent 的失败，是编排链路的失败。
            log.error("agent 任务投递 MQ 失败: id={}", task.getId(), e);
            AgentTask failed = new AgentTask();
            failed.setId(task.getId());
            failed.setStatus(AgentTaskStatus.ERROR);
            failed.setErrorCode("MQ_PUBLISH_FAILED");
            failed.setErrorMessage("任务投递失败: " + e.getMessage());
            failed.setFinishedAt(new Date());
            agentTaskMapper.updateById(failed);
        }
        return task;
    }

    @Override
    public void handle(long taskId) {
        if (agentTaskMapper.claimRunning(taskId) == 0) {
            // 重复消息、或者任务已经被别的消费者领走/已经终结。正常路径，不报错。
            log.info("任务不需要执行（已领走或已终结）: id={}", taskId);
            return;
        }
        AgentTask task = agentTaskMapper.selectById(taskId);
        if (task == null) {
            log.warn("消息里的任务不存在: id={}", taskId);
            return;
        }

        long start = System.currentTimeMillis();
        String effectivePrompt = AgentPreset.from(task.getPreset()).composePrompt(task.getPrompt());
        agentEventPublisher.publish(taskId, AgentEvent.of("task/start", Map.of(
                "taskId", taskId, "sessionId", task.getSessionId(), "preset", task.getPreset())));
        try {
            // 执行路径：容器沙箱 > worker 池 > 一任务一进程。
            // 沙箱隔离强但每任务起容器；池化省资源；单进程适合对照和排障。
            Consumer<AgentEvent> forward = event -> agentEventPublisher.publish(taskId, event);
            AgentRunResult result;
            if (agentSandboxProperties.isEnabled()) {
                result = dshSandboxRunner.run(task.getSessionId(), effectivePrompt, forward);
            } else if (agentPoolProperties.isEnabled()) {
                result = dshWorkerPool.run(task.getSessionId(), effectivePrompt, forward);
            } else {
                result = dshAgentRunner.run(task.getSessionId(), effectivePrompt, forward);
            }
            log.info("agent 任务结束: id={} status={} 耗时={}ms", taskId, result.status(),
                    System.currentTimeMillis() - start);
            writeTerminal(taskId, toTaskStatus(result.status()), result.text(),
                    result.errorCode(), result.error());
            agentBudgetService.record(task.getUserId(), result.usage());
            publishEnd(taskId, result);
        } catch (RuntimeException e) {
            // 不能让异常冒到监听器：消息会重试，但任务已经被 claim 成 RUNNING，
            // 重试时 claim 必然失败被跳过，任务会永远停在 RUNNING。
            // 未知异常记成 ERROR 终态，至少状态是诚实的、能被看到。
            log.error("任务执行抛出未预期异常，记为 ERROR: id={}", taskId, e);
            writeTerminal(taskId, AgentTaskStatus.ERROR, null, "DSH_ERROR", String.valueOf(e.getMessage()));
            Map<String, Object> end = new LinkedHashMap<>();
            end.put("status", AgentTaskStatus.ERROR.name());
            end.put("errorCode", "DSH_ERROR");
            end.put("errorMessage", String.valueOf(e.getMessage()));
            agentEventPublisher.publish(taskId, AgentEvent.of("task/end", end));
        }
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
     * 启动恢复。
     * <p>
     * 两类问题：PENDING 的任务可能因为"写库成功、投消息失败"而卡住；
     * RUNNING 的任务可能因为 worker 被杀而卡住。前者直接重投（重复投递由 claim 挡掉），
     * 后者超过阈值先放回 PENDING 再重投。
     * <p>
     * 多实例部署时每个实例都会做一遍，重复消息同样靠 claim 保证只执行一次。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void recoverOnStartup() {
        try {
            Date staleBefore = new Date(System.currentTimeMillis() - STALE_RUNNING_THRESHOLD_MS);
            int reset = agentTaskMapper.resetStaleRunning(staleBefore);

            List<AgentTask> pending = agentTaskMapper.selectList(
                    Wrappers.<AgentTask>lambdaQuery().eq(AgentTask::getStatus, AgentTaskStatus.PENDING));
            for (AgentTask task : pending) {
                rabbitTemplate.convertAndSend(AgentMqConst.TASK_QUEUE, new AgentTaskMessage(task.getId()));
            }
            if (reset > 0 || !pending.isEmpty()) {
                log.warn("启动恢复：僵尸 RUNNING 重置 {} 条，PENDING 重投 {} 条", reset, pending.size());
            }
        } catch (Exception e) {
            // 恢复失败不该阻止应用启动；新任务不受影响
            log.warn("启动恢复失败", e);
        }
    }

    /** 终态事件。前端收到它就可以关闭 SSE，不用等连接超时。 */
    private void publishEnd(long taskId, AgentRunResult result) {
        Map<String, Object> end = new LinkedHashMap<>();
        end.put("status", toTaskStatus(result.status()).name());
        end.put("text", result.text());
        end.put("errorCode", result.errorCode());
        end.put("errorMessage", result.error());
        end.put("durationMs", result.durationMs());
        agentEventPublisher.publish(taskId, AgentEvent.of("task/end", end));
    }

    private void writeTerminal(long taskId, AgentTaskStatus status, String result,
                               String errorCode, String errorMessage) {
        AgentTask finished = new AgentTask();
        finished.setId(taskId);
        finished.setStatus(status);
        finished.setResult(result);
        finished.setErrorCode(errorCode);
        finished.setErrorMessage(truncate(errorMessage));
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
