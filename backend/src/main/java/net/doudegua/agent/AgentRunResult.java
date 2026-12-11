package net.doudegua.agent;

/**
 * 一次 agent 任务的执行结果。
 *
 * @param status    终态
 * @param text      最后一条 assistant 消息的文本；失败时可能为空
 * @param errorCode 失败时的错误码（例如 MISSING_CREDENTIAL）；成功时为 null
 * @param error     失败原因，给日志和前端看
 * @param durationMs 从起进程到拿到终态的耗时
 * @param usage      本轮累计 token 用量；失败/超时可能为 0
 */
public record AgentRunResult(Status status, String text, String errorCode, String error,
                             long durationMs, AgentTokenUsage usage) {

    public enum Status {
        /** 一轮正常结束，拿到了回复 */
        SUCCESS,
        /** 模型/凭据/上下文等业务失败，turn/end 里带了原因 */
        FAILED,
        /** 等过了任务超时，进程已被杀 */
        TIMEOUT,
        /** 进程或协议层面出错 */
        ERROR
    }

    public static AgentRunResult success(String text, long durationMs, AgentTokenUsage usage) {
        return new AgentRunResult(Status.SUCCESS, text, null, null, durationMs,
                usage == null ? AgentTokenUsage.ZERO : usage);
    }

    public static AgentRunResult failed(String errorCode, String error, long durationMs, AgentTokenUsage usage) {
        return new AgentRunResult(Status.FAILED, null, errorCode, error, durationMs,
                usage == null ? AgentTokenUsage.ZERO : usage);
    }

    public static AgentRunResult timeout(long durationMs) {
        return new AgentRunResult(Status.TIMEOUT, null, "TASK_TIMEOUT",
                "任务超过等待上限，子进程已终止", durationMs, AgentTokenUsage.ZERO);
    }

    public static AgentRunResult error(String error, long durationMs) {
        return new AgentRunResult(Status.ERROR, null, "DSH_ERROR", error, durationMs, AgentTokenUsage.ZERO);
    }
}
