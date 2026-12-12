package net.doudegua.controller;

import jakarta.annotation.Resource;
import net.doudegua.entity.RestBean;
import net.doudegua.service.SalesQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 经营看板接口（前端用，JWT 登录态）。
 * <p>
 * 和 /internal/agent/** 分开：那边给 MCP 工具用服务令牌，
 * 这边给坐席/运营的浏览器用用户 JWT，权限模型完全不同。
 */
@RestController
@RequestMapping("/api/sales")
public class SalesController {

    @Resource
    SalesQueryService salesQueryService;

    /** 按天趋势 + 汇总 */
    @GetMapping("/summary")
    public RestBean<Map<String, Object>> summary(@RequestParam(value = "days", defaultValue = "7") int days) {
        return RestBean.success(salesQueryService.summary(days));
    }

    /** 渠道对比 */
    @GetMapping("/channels")
    public RestBean<List<Map<String, Object>>> channels(@RequestParam(value = "days", defaultValue = "7") int days) {
        return RestBean.success(salesQueryService.channels(days));
    }

    /** 商品榜 */
    @GetMapping("/top-products")
    public RestBean<List<Map<String, Object>>> topProducts(
            @RequestParam(value = "days", defaultValue = "7") int days,
            @RequestParam(value = "limit", defaultValue = "8") int limit) {
        return RestBean.success(salesQueryService.topProducts(days, limit));
    }
}
