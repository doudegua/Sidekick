package net.doudegua.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.benmanes.caffeine.cache.Cache;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import net.doudegua.entity.dto.Customer;
import net.doudegua.entity.dto.CustomerOrder;
import net.doudegua.entity.dto.ServiceTicket;
import net.doudegua.entity.vo.response.CustomerProfileVo;
import net.doudegua.entity.vo.response.OrderBriefVo;
import net.doudegua.entity.vo.response.TicketBriefVo;
import net.doudegua.mapper.CustomerMapper;
import net.doudegua.mapper.CustomerOrderMapper;
import net.doudegua.mapper.ServiceTicketMapper;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * 客户/订单/工单的读服务，两级缓存（Caffeine L1 + Redis L2）就实现在这里。
 * <p>
 * 读路径：L1 -> L2 -> DB，miss 时回填两层；查不到的结果也缓存（空值缓存，
 * 防止缓存穿透）。L2 miss 到 DB 之前用 Redis SETNX 抢锁，跨实例只有一个线程回源；
 * 锁释放用 Lua 做"比对 token 再删"，防止误删别人的锁。
 * <p>
 * 写路径还没接（工单状态修改在下一轮），先提供 {@link #invalidateCustomer}：
 * 写库后调用它删 L1/L2，避免 agent 和坐席看到旧数据。
 * <p>
 * 缓存 key 里不带分页参数：最近订单固定 5 条、未结工单固定 10 条，
 * 这样失效时能按客户 id 精确删，不用 SCAN 模糊匹配。
 */
@Slf4j
@Service
public class CustomerQueryService {

    private static final String KEY_PREFIX = "cache:cust:";
    private static final String NULL_SENTINEL = "__NULL__";
    private static final Duration CUSTOMER_L2_TTL = Duration.ofMinutes(5);
    private static final Duration ORDER_L2_TTL = Duration.ofSeconds(30);
    private static final Duration TICKET_L2_TTL = Duration.ofSeconds(15);
    private static final Duration LOCK_TTL = Duration.ofSeconds(3);
    private static final int RECENT_ORDER_LIMIT = 5;
    private static final int OPEN_TICKET_LIMIT = 10;

    /** 释放锁：值等于自己的 token 才删，避免删掉别人刚抢到的锁 */
    private static final DefaultRedisScript<Long> RELEASE_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('get', KEYS[1]) == ARGV[1] then return redis.call('del', KEYS[1]) else return 0 end",
            Long.class);

    @Resource
    CustomerMapper customerMapper;

    @Resource
    CustomerOrderMapper customerOrderMapper;

    @Resource
    ServiceTicketMapper serviceTicketMapper;

    @Resource
    StringRedisTemplate stringRedisTemplate;

    @Resource
    ObjectMapper objectMapper;

    @Resource
    MeterRegistry meterRegistry;

    @Resource
    @Qualifier("customerL1")
    Cache<String, Optional<CustomerProfileVo>> customerL1;

    @Resource
    @Qualifier("orderL1")
    Cache<String, Optional<List<OrderBriefVo>>> orderL1;

    @Resource
    @Qualifier("ticketL1")
    Cache<String, Optional<List<TicketBriefVo>>> ticketL1;

    public CustomerProfileVo getCustomerProfile(long customerId) {
        JavaType type = objectMapper.getTypeFactory().constructType(CustomerProfileVo.class);
        return readThrough("customer", customerL1, customerKey(customerId), CUSTOMER_L2_TTL, type,
                () -> Optional.ofNullable(customerMapper.selectById(customerId))
                        .map(CustomerProfileVo::new))
                .orElse(null);
    }

    public List<OrderBriefVo> getRecentOrders(long customerId) {
        JavaType type = objectMapper.getTypeFactory()
                .constructCollectionType(List.class, OrderBriefVo.class);
        return readThrough("order", orderL1, orderKey(customerId), ORDER_L2_TTL, type,
                () -> Optional.of(loadRecentOrders(customerId)))
                .orElse(List.of());
    }

    public List<TicketBriefVo> getOpenTickets(long customerId) {
        JavaType type = objectMapper.getTypeFactory()
                .constructCollectionType(List.class, TicketBriefVo.class);
        return readThrough("ticket", ticketL1, ticketKey(customerId), TICKET_L2_TTL, type,
                () -> Optional.of(loadOpenTickets(customerId)))
                .orElse(List.of());
    }

    /**
     * 压测专用：只走数据库，不读也不写缓存，代表"无缓存"基线。
     * 生产接口不会走这里；压测完看的是同一份数据在三种读路径下的差异。
     */
    public CustomerProfileVo benchDbOnly(long customerId) {
        return Optional.ofNullable(customerMapper.selectById(customerId))
                .map(CustomerProfileVo::new)
                .orElse(null);
    }

    /**
     * 压测专用：模拟 agent 一次任务常查的"画像 + 最近订单 + 未结工单"组合，
     * 三条 SQL 直查，不碰缓存。
     */
    public java.util.Map<String, Object> benchDbOnlyAll(long customerId) {
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("profile", benchDbOnly(customerId));
        result.put("orders", loadRecentOrders(customerId));
        result.put("tickets", loadOpenTickets(customerId));
        return result;
    }

    /**
     * 压测专用：只读 Redis L2，不回源 DB（调用前需要先预热）。
     */
    public CustomerProfileVo benchRedisOnly(long customerId) {
        JavaType type = objectMapper.getTypeFactory().constructType(CustomerProfileVo.class);
        Optional<CustomerProfileVo> cached = readRedis(customerKey(customerId), type);
        return cached == null ? null : cached.orElse(null);
    }

    /**
     * 压测专用：组合查询的 Redis L2 路径，三个 key 都只读不回源。
     */
    public java.util.Map<String, Object> benchRedisOnlyAll(long customerId) {
        JavaType profileType = objectMapper.getTypeFactory().constructType(CustomerProfileVo.class);
        JavaType orderType = objectMapper.getTypeFactory().constructCollectionType(List.class, OrderBriefVo.class);
        JavaType ticketType = objectMapper.getTypeFactory().constructCollectionType(List.class, TicketBriefVo.class);
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("profile", unwrap(readRedis(customerKey(customerId), profileType)));
        result.put("orders", unwrap(readRedis(orderKey(customerId), orderType)));
        result.put("tickets", unwrap(readRedis(ticketKey(customerId), ticketType)));
        return result;
    }

    /** 压测专用：正常业务路径（L1 + L2）的组合查询 */
    public java.util.Map<String, Object> benchAll(long customerId) {
        java.util.Map<String, Object> result = new java.util.LinkedHashMap<>();
        result.put("profile", getCustomerProfile(customerId));
        result.put("orders", getRecentOrders(customerId));
        result.put("tickets", getOpenTickets(customerId));
        return result;
    }

    private static Object unwrap(Optional<?> cached) {
        return cached == null || cached.isEmpty() ? null : cached.get();
    }

    /** 写路径统一调用：删掉这个客户相关的三个缓存 key（L1 + L2） */
    public void invalidateCustomer(long customerId) {
        customerL1.invalidate(customerKey(customerId));
        orderL1.invalidate(orderKey(customerId));
        ticketL1.invalidate(ticketKey(customerId));
        stringRedisTemplate.delete(List.of(customerKey(customerId), orderKey(customerId), ticketKey(customerId)));
        log.info("客户缓存已失效: customerId={}", customerId);
    }

    private List<OrderBriefVo> loadRecentOrders(long customerId) {
        List<CustomerOrder> orders = customerOrderMapper.selectList(Wrappers.<CustomerOrder>lambdaQuery()
                .eq(CustomerOrder::getCustomerId, customerId)
                .orderByDesc(CustomerOrder::getCreatedAt)
                .last("LIMIT " + RECENT_ORDER_LIMIT));
        return orders.stream().map(OrderBriefVo::new).toList();
    }

    private List<TicketBriefVo> loadOpenTickets(long customerId) {
        List<ServiceTicket> tickets = serviceTicketMapper.selectList(Wrappers.<ServiceTicket>lambdaQuery()
                .eq(ServiceTicket::getCustomerId, customerId)
                .in(ServiceTicket::getStatus, "OPEN", "PROCESSING")
                .orderByDesc(ServiceTicket::getCreatedAt)
                .last("LIMIT " + OPEN_TICKET_LIMIT));
        return tickets.stream().map(TicketBriefVo::new).toList();
    }

    /**
     * 两级缓存的读路径。
     * <p>
     * 返回 Optional：Optional.empty() 表示"确定不存在"，会被缓存；
     * 返回 null 在内部表示"这一层没命中"，继续往下一层找。
     */
    private <T> Optional<T> readThrough(String name, Cache<String, Optional<T>> l1, String key,
                                        Duration l2Ttl, JavaType type, Supplier<Optional<T>> loader) {
        Optional<T> local = l1.getIfPresent(key);
        if (local != null) {
            counter(name, "l1", "hit").increment();
            return local;
        }
        counter(name, "l1", "miss").increment();
        // Caffeine 的 get(key, mapping) 自带同 key 单飞：同一进程内只会有一个线程回源
        return l1.get(key, k -> {
            Optional<T> cached = readRedis(k, type);
            if (cached != null) {
                counter(name, "l2", "hit").increment();
                return cached;
            }
            counter(name, "l2", "miss").increment();
            return loadWithLock(name, k, l2Ttl, type, loader);
        });
    }

    /** 跨实例单飞：抢锁成功才回源 DB；没抢到的短暂等待别的实例回填 L2 */
    private <T> Optional<T> loadWithLock(String name, String key, Duration l2Ttl, JavaType type,
                                         Supplier<Optional<T>> loader) {
        String lockKey = "cache:lock:" + key;
        String token = UUID.randomUUID().toString();
        Boolean locked = stringRedisTemplate.opsForValue().setIfAbsent(lockKey, token, LOCK_TTL);
        if (Boolean.TRUE.equals(locked)) {
            try {
                Optional<T> doubleCheck = readRedis(key, type);
                if (doubleCheck != null) {
                    return doubleCheck;
                }
                counter(name, "db", "load").increment();
                Optional<T> loaded = loader.get();
                writeRedis(key, loaded, l2Ttl, type);
                return loaded;
            } finally {
                try {
                    stringRedisTemplate.execute(RELEASE_SCRIPT, List.of(lockKey), token);
                } catch (RuntimeException e) {
                    log.warn("释放缓存锁失败: key={}", lockKey, e);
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
            Optional<T> cached = readRedis(key, type);
            if (cached != null) {
                return cached;
            }
        }
        // 等不到就降级直查：宁可多打一次 DB，也不能让请求挂住
        counter(name, "db", "load_degraded").increment();
        return loader.get();
    }

    private <T> Optional<T> readRedis(String key, JavaType type) {
        String json = stringRedisTemplate.opsForValue().get(key);
        if (json == null) {
            return null;
        }
        if (NULL_SENTINEL.equals(json)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(objectMapper.readValue(json, type));
        } catch (Exception e) {
            // 反序列化失败（比如 DTO 结构变了）：删掉脏缓存，当作 miss
            log.warn("缓存反序列化失败，删除该 key: key={}", key, e);
            stringRedisTemplate.delete(key);
            return null;
        }
    }

    private void writeRedis(String key, Optional<?> value, Duration ttl, JavaType type) {
        try {
            if (value.isEmpty()) {
                // 空值缓存：TTL 给短一点，避免"后来有了数据却一直返回不存在"
                stringRedisTemplate.opsForValue().set(key, NULL_SENTINEL, Duration.ofSeconds(60));
                return;
            }
            stringRedisTemplate.opsForValue().set(key, objectMapper.writeValueAsString(value.get()), ttl);
        } catch (Exception e) {
            log.warn("写缓存失败: key={}", key, e);
        }
    }

    private Counter counter(String name, String layer, String result) {
        return meterRegistry.counter("cache.access", "name", name, "layer", layer, "result", result);
    }

    private static String customerKey(long customerId) {
        return KEY_PREFIX + customerId;
    }

    private static String orderKey(long customerId) {
        return KEY_PREFIX + customerId + ":orders";
    }

    private static String ticketKey(long customerId) {
        return KEY_PREFIX + customerId + ":tickets";
    }
}
