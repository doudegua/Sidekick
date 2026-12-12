package net.doudegua.config;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Expiry;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;

/**
 * 经营看板的一级缓存。
 * <p>
 * 看板类查询是"同一天同一渠道被反复打开"，是缓存最典型的场景；
 * 数据按天变化，所以 TTL 取 30 秒（抖动 ±10%），Redis 那层 60 秒。
 */
@Configuration
public class SalesCacheConfiguration {

    @Bean("salesL1")
    public Cache<String, Optional<List<Map<String, Object>>>> salesCache(MeterRegistry registry) {
        Cache<String, Optional<List<Map<String, Object>>>> cache = Caffeine.newBuilder()
                .maximumSize(5_000)
                .expireAfter(jittered(Duration.ofSeconds(30)))
                .recordStats()
                .build();
        CaffeineCacheMetrics.monitor(registry, cache, "salesL1");
        return cache;
    }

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
