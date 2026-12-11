package net.doudegua.listener;

import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import net.doudegua.agent.AgentMqConst;
import net.doudegua.agent.AgentTaskMessage;
import net.doudegua.service.AgentTaskService;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.stereotype.Component;

/**
 * agent 任务消费者。
 * <p>
 * 只做一件事：把 taskId 转给 service。真正的"领任务 -> 跑 DSH -> 写终态"
 * 都在 {@code AgentTaskService.handle} 里，这样单元测试可以不经过 MQ 直接调。
 * <p>
 * ack 语义：方法正常返回 = 消息确认。异常（DB 连不上等基础设施问题）向上抛，
 * 由容器工厂的 retry 拦截器重试 3 次，耗尽后进死信队列。
 * 业务失败（模型报错、缺凭据、任务超时）不抛异常，写终态 FAILED/TIMEOUT 后正常返回，
 * 因为这类失败重试也不会变好。
 */
@Slf4j
@Component
public class AgentTaskListener {

    @Resource
    AgentTaskService agentTaskService;

    @RabbitListener(queues = AgentMqConst.TASK_QUEUE, containerFactory = "agentListenerContainerFactory")
    public void onTask(AgentTaskMessage message) {
        log.info("收到 agent 任务消息: taskId={}", message.taskId());
        agentTaskService.handle(message.taskId());
    }
}
