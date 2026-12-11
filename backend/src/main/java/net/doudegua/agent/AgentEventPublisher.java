package net.doudegua.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * 把任务执行过程中的事件发到 Redis 频道，SSE 接口订阅后转发给浏览器。
 * <p>
 * 为什么走 Redis 而不是 JVM 内存里存一个 Sink 列表：
 * worker 和 web 可能是两个实例（或将来拆分），事件必须跨进程。
 * 频道按任务 id 分：{@code agent:task:events:<taskId>}。
 * <p>
 * 用 Pub/Sub 不保证历史：晚订阅的客户端会漏掉已经发生的事件。
 * 所以 SSE 接口在订阅前先发一条 task/snapshot（从 DB 读当前状态），
 * 终态也可以直接从 GET 接口拿；实时过程丢一点可以接受，
 * 真要求完整回放就换成 Redis Stream，那是后续优化。
 */
@Slf4j
@Component
public class AgentEventPublisher {

    private static final String CHANNEL_PREFIX = "agent:task:events:";

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    public AgentEventPublisher(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    public static String channel(long taskId) {
        return CHANNEL_PREFIX + taskId;
    }

    public void publish(long taskId, AgentEvent event) {
        try {
            redisTemplate.convertAndSend(channel(taskId), objectMapper.writeValueAsString(event));
        } catch (Exception e) {
            // 推事件失败不该影响任务本身：结果最终会写进 DB
            log.warn("发布 agent 事件失败: taskId={} type={}", taskId, event.type(), e);
        }
    }
}
