package net.doudegua.agent;

/**
 * 一次模型调用的 token 用量。
 * <p>
 * 字段来自 DSH 的 assistant/message 事件里的 usage：
 * input/output 是本次请求的输入/输出，cacheRead/cacheWrite 是提示词缓存部分，
 * total 是厂商给出的合计。预算按 total 算（缓存读虽然便宜，但先按最保守口径限）。
 */
public record AgentTokenUsage(int inputTokens, int outputTokens,
                              int cacheReadTokens, int cacheWriteTokens, int totalTokens) {

    public static final AgentTokenUsage ZERO = new AgentTokenUsage(0, 0, 0, 0, 0);

    public AgentTokenUsage plus(AgentTokenUsage other) {
        if (other == null) {
            return this;
        }
        return new AgentTokenUsage(
                inputTokens + other.inputTokens,
                outputTokens + other.outputTokens,
                cacheReadTokens + other.cacheReadTokens,
                cacheWriteTokens + other.cacheWriteTokens,
                totalTokens + other.totalTokens);
    }
}
