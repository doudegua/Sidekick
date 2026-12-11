package net.doudegua.agent;

/**
 * agent 任务队列里的消息。
 * <p>
 * 只放 taskId，不放 prompt：消息体是"去数据库里取这条任务"，把可变数据留在库里，
 * 消息本身越薄越好。这样重投、重放、改任务内容都不会出现"消息里是旧值"的问题。
 */
public record AgentTaskMessage(Long taskId) {
}
