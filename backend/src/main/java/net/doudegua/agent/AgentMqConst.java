package net.doudegua.agent;

/**
 * agent 链路的 MQ 常量。
 * <p>
 * 单独放一个类，不塞进 {@code utils/Const}：那边是认证/限流/验证码的通用常量，
 * 而这里是 agent 功能自己的命名空间。队列改名时只动这一处。
 */
public final class AgentMqConst {

    private AgentMqConst() {
    }

    /** agent 任务队列：消息体是 {@link AgentTaskMessage} */
    public static final String TASK_QUEUE = "agent.task";

    /** 死信队列：重试耗尽或消费者反复抛异常时落这里，人工/定时任务再处理 */
    public static final String TASK_DLQ = "agent.task.dlq";
}
