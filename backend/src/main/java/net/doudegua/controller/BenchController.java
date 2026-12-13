package net.doudegua.controller;

import jakarta.annotation.Resource;
import net.doudegua.entity.RestBean;
import java.util.Map;
import net.doudegua.service.CustomerQueryService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 压测专用接口（服务令牌保护）。
 * <p>
 * 同一份客户数据，三条读路径分别暴露，压测脚本用同一套 Zipf 热点流量打：
 * <ul>
 *   <li>db：直接查库，代表无缓存基线；</li>
 *   <li>redis：只读 Redis L2，预热后测 L2 命中；</li>
 *   <li>cache：正常业务读路径，L1 + L2。</li>
 * </ul>
 * 这不是业务接口，只在压测/演示时用。
 */
@RestController
@RequestMapping("/internal/bench")
public class BenchController {

    @Resource
    CustomerQueryService customerQueryService;

    /**
     * 模拟 agent 一次任务常查的组合：画像 + 最近订单 + 未结工单。
     * level=db 直查三张表，level=redis 只读 L2，level=cache 走正常 L1+L2。
     */
    @GetMapping("/customer/{customerId}")
    public RestBean<Map<String, Object>> customer(@PathVariable long customerId,
                                                  @RequestParam(defaultValue = "cache") String level) {
        Map<String, Object> result = switch (level) {
            case "db" -> customerQueryService.benchDbOnlyAll(customerId);
            case "redis" -> customerQueryService.benchRedisOnlyAll(customerId);
            default -> customerQueryService.benchAll(customerId);
        };
        return RestBean.success(result);
    }

    /** 删掉一个客户的 L1/L2 缓存，用来测"冷 key 并发回源"的单飞效果 */
    @DeleteMapping("/evict/{customerId}")
    public RestBean<Void> evict(@PathVariable long customerId) {
        customerQueryService.invalidateCustomer(customerId);
        return RestBean.success();
    }
}
