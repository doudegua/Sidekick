package net.doudegua.agent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.amqp.ImmediateAcknowledgeAmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.rabbit.retry.MessageRecoverer;

/**
 * agent 任务消息的兜底恢复器。
 * <p>
 * 监听器重试耗尽后走到这里。做法是<b>显式把原消息投到死信队列</b>，然后抛
 * {@link ImmediateAcknowledgeAmqpException} 让容器 ack 原消息。
 * <p>
 * 为什么不依赖队列的 x-dead-letter-* 参数：实测在这个 Spring AMQP 版本 + 容器配置下，
 * 重试恢复后原消息被丢弃、没有进死信（队列参数本身是对的，用 TTL 队列验证过 broker
 * 的死信路由正常）。显式转投 + 显式 ack 的行为是确定的：死信队列里恰好一条，
 * 原队列不会残留，也不会因为 broker 那边再触发一次死信而写两条。
 * <p>
 * 代价：转投和 ack 不是原子的。极端情况下（转投成功、ack 前进程崩）会重复一条死信，
 * 死信本来就要人工处理，重复比丢失可接受。
 */
@Slf4j
public class AgentMessageRecoverer implements MessageRecoverer {

    private final RabbitTemplate rabbitTemplate;

    public AgentMessageRecoverer(RabbitTemplate rabbitTemplate) {
        this.rabbitTemplate = rabbitTemplate;
    }

    @Override
    public void recover(Message message, Throwable cause) {
        try {
            // 默认交换机 + 队列名当 routing key，和项目里其它队列的用法一致
            rabbitTemplate.send(AgentMqConst.TASK_DLQ, message);
            log.error("agent 任务消息处理失败，已转投死信队列: queue={} cause={}",
                    AgentMqConst.TASK_DLQ, cause == null ? "unknown" : cause.getMessage());
        } catch (Exception e) {
            // 连死信都投不进去：至少把错误留在日志里，原消息会被 ack 掉（丢弃）
            log.error("转投死信队列失败，消息将被丢弃", e);
        }
        throw new ImmediateAcknowledgeAmqpException("已转投死信队列", cause);
    }
}
