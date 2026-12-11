package net.doudegua.agent;

import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;

/**
 * agent 的成本闸门。
 * <p>
 * 两个计数都在 Redis：
 * <ul>
 *   <li>{@code agent:tokens:<uid>:<yyyyMMdd>}：当日累计 token，任务结束后累加；</li>
 *   <li>{@code agent:submit:rate:<uid>}：提交频率锁，SET NX EX 一条命令完成，避免先查后写的并发窗口。</li>
 * </ul>
 * 预算检查放在提交前（不花 token 就能拒绝），用量记录放在任务结束（按厂商返回的口径）。
 * Redis 挂掉时选择"放行 + 告警"还是"拒绝"：这里选放行，宁可少拦一次也不能整站不可用；
 * 用量记录失败只打日志，不影响任务结果。
 */
@Slf4j
@Component
public class AgentBudgetService {

    private static final String TOKEN_KEY_PREFIX = "agent:tokens:";
    private static final String RATE_KEY_PREFIX = "agent:submit:rate:";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyyMMdd");

    private final StringRedisTemplate redisTemplate;
    private final AgentBudgetProperties properties;

    public AgentBudgetService(StringRedisTemplate redisTemplate, AgentBudgetProperties properties) {
        this.redisTemplate = redisTemplate;
        this.properties = properties;
    }

    /**
     * 提交前检查：频率 + 当日预算。
     * 任何一项不满足都抛 {@link AgentQuotaExceededException}，控制器转 429。
     */
    public void assertCanSubmit(int userId) {
        String rateKey = RATE_KEY_PREFIX + userId;
        Boolean allowed;
        try {
            allowed = redisTemplate.opsForValue().setIfAbsent(rateKey, "1",
                    Duration.ofSeconds(Math.max(1, properties.getTaskMinIntervalSeconds())));
        } catch (RuntimeException e) {
            // Redis 不可用时放行：限流是保护措施，不是业务前提
            log.warn("提交频率检查失败，放行: userId={}", userId, e);
            return;
        }
        if (Boolean.FALSE.equals(allowed)) {
            throw new AgentQuotaExceededException(
                    "提交太频繁，请 " + properties.getTaskMinIntervalSeconds() + " 秒后再试");
        }

        long used = currentTokens(userId);
        if (used >= properties.getDailyTokens()) {
            throw new AgentQuotaExceededException(
                    "今日 token 预算已用完（" + used + "/" + properties.getDailyTokens() + "），请明天再试");
        }
    }

    /** 任务结束后累加用量。usage 为空或 0 时不写键，避免无意义写入。 */
    public void record(int userId, AgentTokenUsage usage) {
        if (usage == null || usage.totalTokens() <= 0) {
            return;
        }
        String key = tokenKey(userId);
        try {
            Long total = redisTemplate.opsForValue().increment(key, usage.totalTokens());
            if (total != null && total.equals((long) usage.totalTokens())) {
                // 第一次写入时补 TTL；后续 INCRBY 不重置
                redisTemplate.expire(key, Duration.ofDays(Math.max(1, properties.getCounterTtlDays())));
            }
            log.info("记录 token 用量: userId={} 本次={} 今日累计={}", userId, usage.totalTokens(), total);
        } catch (RuntimeException e) {
            log.warn("记录 token 用量失败: userId={}", userId, e);
        }
    }

    public long currentTokens(int userId) {
        try {
            String value = redisTemplate.opsForValue().get(tokenKey(userId));
            return value == null ? 0 : Long.parseLong(value);
        } catch (RuntimeException e) {
            log.warn("读取 token 用量失败，按 0 处理: userId={}", userId, e);
            return 0;
        }
    }

    private String tokenKey(int userId) {
        return TOKEN_KEY_PREFIX + userId + ":" + LocalDate.now().format(DAY);
    }
}
