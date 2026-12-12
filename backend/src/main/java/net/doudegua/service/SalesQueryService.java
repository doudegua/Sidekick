package net.doudegua.service;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import net.doudegua.mapper.CustomerOrderMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 经营看板的读服务：按天趋势、渠道对比、商品榜。
 * <p>
 * 三类查询共用一条两级缓存路径（L1 Caffeine + L2 Redis），key 里带 days/limit，
 * 相同查询在 TTL 内直接命中。订单数据是"天级变化"，所以 TTL 取短（L1 30 秒 / L2 60 秒），
 * 新订单进来最多 60 秒后自然过期，不需要写路径主动失效。
 */
@Slf4j
@Service
public class SalesQueryService {

    private static final String KEY_PREFIX = "cache:sales:";
    private static final Duration L2_TTL = Duration.ofSeconds(60);
    private static final Duration LOCK_TTL = Duration.ofSeconds(3);
    private static final int MAX_DAYS = 90;

    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    CustomerOrderMapper customerOrderMapper;

    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    ObjectMapper objectMapper;

    @Resource
    MeterRegistry meterRegistry;

    @Resource
    @Qualifier("salesL1")
    Cache<String, Optional<List<Map<String, Object>>>> salesL1;

    /** 日报：每天一行 + 汇总 */
    public Map<String, Object> summary(int days) {
        int window = clampDays(days);
        List<Map<String, Object>> points = readThrough("summary",
                KEY_PREFIX + "summary:" + window,
                () -> Optional.of(customerOrderMapper.dailySales(startOf(window))));

        long orders = 0;
        BigDecimal gmv = BigDecimal.ZERO;
        BigDecimal refund = BigDecimal.ZERO;
        for (Map<String, Object> point : points) {
            orders += asLong(point.get("orders"));
            gmv = gmv.add(asDecimal(point.get("gmv")));
            refund = refund.add(asDecimal(point.get("refundAmount")));
        }
        Map<String, Object> totals = new LinkedHashMap<>();
        totals.put("orders", orders);
        totals.put("gmv", gmv);
        totals.put("refundAmount", refund);
        totals.put("avgOrder", orders == 0 ? BigDecimal.ZERO
                : gmv.divide(BigDecimal.valueOf(orders), 2, RoundingMode.HALF_UP));

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("days", window);
        result.put("points", points);
        result.put("totals", totals);
        return result;
    }

    /** 渠道对比：每个渠道的订单数、GMV、客单价、退款金额 */
    public List<Map<String, Object>> channels(int days) {
        int window = clampDays(days);
        return readThrough("channels", KEY_PREFIX + "channels:" + window,
                () -> Optional.of(customerOrderMapper.channelSales(startOf(window))));
    }

    /** 商品榜：按 GMV 倒序 */
    public List<Map<String, Object>> topProducts(int days, int limit) {
        int window = clampDays(days);
        int top = Math.max(1, Math.min(limit, 20));
        return readThrough("topProducts", KEY_PREFIX + "top:" + window + ":" + top,
                () -> Optional.of(customerOrderMapper.topProducts(startOf(window), top)));
    }

    private List<Map<String, Object>> readThrough(String name, String key,
                                                  Supplier<Optional<List<Map<String, Object>>>> loader) {
        Optional<List<Map<String, Object>>> local = salesL1.getIfPresent(key);
        if (local != null) {
            counter(name, "l1", "hit").increment();
            return local.orElse(List.of());
        }
        counter(name, "l1", "miss").increment();
        Optional<List<Map<String, Object>>> cached = salesL1.get(key, k -> {
            Optional<List<Map<String, Object>>> fromRedis = readRedis(k);
            if (fromRedis != null) {
                counter(name, "l2", "hit").increment();
                return fromRedis;
            }
            counter(name, "l2", "miss").increment();
            return loadWithLock(name, k, loader);
        });
        return cached == null ? List.of() : cached.orElse(List.of());
    }

    private Optional<List<Map<String, Object>>> loadWithLock(
            String name, String key, Supplier<Optional<List<Map<String, Object>>>> loader) {
        String lockKey = "cache:lock:" + key;
        String token = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, token, LOCK_TTL);
        if (Boolean.TRUE.equals(locked)) {
            try {
                Optional<List<Map<String, Object>>> doubleCheck = readRedis(key);
                if (doubleCheck != null) {
                    return doubleCheck;
                }
                counter(name, "db", "load").increment();
                Optional<List<Map<String, Object>>> loaded = loader.get();
                writeRedis(key, loaded);
                return loaded;
            } finally {
                try {
                    stringRedisTemplate.execute(RELEASE_SCRIPT, List.of(lockKey), token);
                } catch (RuntimeException e) {
                    log.warn("释放销售缓存锁失败: key={}", lockKey, e);
                }
            }
        }
        for (int i = 0; i < 5; i++) {
            try {
                Thread.sleep(40);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
            Optional<List<Map<String, Object>>> cached = readRedis(key);
            if (cached != null) {
                return cached;
            }
        }
        counter(name, "db", "load_degraded").increment();
        return loader.get();
    }

    @SuppressWarnings("unchecked")
    private Optional<List<Map<String, Object>>> readRedis(String key) {
        String json = stringRedisTemplate.opsForValue().get(key);
        if (json == null) {
            return null;
        }
        JavaType type = objectMapper.getTypeFactory()
                .constructCollectionType(List.class, Map.class);
        try {
            return Optional.of((List<Map<String, Object>>) objectMapper.readValue(json, type));
        } catch (Exception e) {
            log.warn("销售缓存反序列化失败，删除该 key: key={}", key, e);
            stringRedisTemplate.delete(key);
            return null;
        }
    }

    private void writeRedis(String key, Optional<List<Map<String, Object>>> value) {
        try {
            stringRedisTemplate.opsForValue().set(key,
                    objectMapper.writeValueAsString(value.orElse(List.of())), L2_TTL);
        } catch (Exception e) {
            log.warn("写销售缓存失败: key={}", key, e);
        }
    }

    private Counter counter(String name, String layer, String result) {
        return meterRegistry.counter("cache.access", "name", name, "layer", layer, "result", result);
    }

    private static int clampDays(int days) {
        return Math.max(1, Math.min(days, MAX_DAYS));
    }

    private static Date startOf(int days) {
        LocalDate start = LocalDate.now().minusDays(days - 1L);
        return Date.from(start.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private static long asLong(Object value) {
        return value == null ? 0 : Long.parseLong(String.valueOf(value));
    }

    private static BigDecimal asDecimal(Object value) {
        if (value == null) {
            return BigDecimal.ZERO;
        }
        return value instanceof BigDecimal decimal ? decimal : new BigDecimal(String.valueOf(value));
    }
}
