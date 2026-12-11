package net.doudegua.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import net.doudegua.entity.vo.response.CustomerProfileVo;
import net.doudegua.entity.vo.response.OrderBriefVo;
import net.doudegua.entity.vo.response.TicketBriefVo;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 一级缓存（Caffeine）。Redis 二级缓存在业务服务里，两者一起构成两级缓存。
 * <p>
 * 几个刻意的设计：
 * <ul>
 *   <li><b>容量上限</b>：不用无界 Map，防止热点把内存吃满；</li>
 *   <li><b>TTL 抖动</b>：同一批写入的 key 不会同时过期，避免缓存雪崩；</li>
 *   <li><b>读不续期</b>：读访问不延长 TTL，否则热点数据永不过期、一致性越来越差；</li>
 *   <li><b>Optional 包一层</b>：缓存空值，查不存在的客户不会每次穿透到 DB；</li>
 *   <li><b>Micrometer 绑定</b>：命中率/淘汰次数暴露到 Prometheus，压测时能看。</li>
 * </ul>
 */
@Configuration
public class BusinessCacheConfiguration {

    /** 客户画像变动少，L1 给 60 秒 */
    @Bean("customerL1")
    public Cache<String, Optional<CustomerProfileVo>> customerCache(MeterRegistry registry) {
        Cache<String, Optional<CustomerProfileVo>> cache = Caffeine.newBuilder()
                .maximumSize(20_000)
                .expireAfter(jittered(Duration.ofSeconds(60)))
                .recordStats()
                .build();
        CaffeineCacheMetrics.monitor(registry, cache, "customerL1");
        return cache;
    }

    /** 订单状态会变，L1 只给 15 秒；Redis 那层 30 秒 */
    @Bean("orderL1")
    public Cache<String, Optional<List<OrderBriefVo>>> orderCache(MeterRegistry registry) {
        Cache<String, Optional<List<OrderBriefVo>>> cache = Caffeine.newBuilder()
                .maximumSize(50_000)
                .expireAfter(jittered(Duration.ofSeconds(15)))
                .recordStats()
                .build();
        CaffeineCacheMetrics.monitor(registry, cache, "orderL1");
        return cache;
    }

    /** 工单变化更快（坐席会改状态），L1 只给 10 秒；Redis 那层 15 秒 */
    @Bean("ticketL1")
    public Cache<String, Optional<List<TicketBriefVo>>> ticketCache(MeterRegistry registry) {
        Cache<String, Optional<List<TicketBriefVo>>> cache = Caffeine.newBuilder()
                .maximumSize(50_000)
                .expireAfter(jittered(Duration.ofSeconds(10)))
                .recordStats()
                .build();
        CaffeineCacheMetrics.monitor(registry, cache, "ticketL1");
        return cache;
    }

    /** TTL 抖动：在 base 的 ±10% 之间随机，避免同批 key 同时过期 */
    private static <K, V> Expiry<K, V> jittered(Duration base) {
        return new Expiry<>() {
            @Override
            public long expireAfterCreate(K key, V value, long currentTime) {
                return jitterNanos(base);
            }

            @Override
            public long expireAfterUpdate(K key, V value, long currentTime, long currentDuration) {
                return jitterNanos(base);
            }

            @Override
            public long expireAfterRead(K key, V value, long currentTime, long currentDuration) {
                // 读不续期：热点 key 不该因为频繁访问就永不过期
                return currentDuration;
            }
        };
    }

    private static long jitterNanos(Duration base) {
        long baseMs = base.toMillis();
        long delta = Math.max(1, (long) (baseMs * 0.1));
        long ms = baseMs + ThreadLocalRandom.current().nextLong(-delta, delta + 1);
        return TimeUnit.MILLISECONDS.toNanos(Math.max(1_000, ms));
    }
}
