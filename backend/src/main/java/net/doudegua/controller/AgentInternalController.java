package net.doudegua.controller;

import jakarta.annotation.Resource;
import net.doudegua.entity.RestBean;
import net.doudegua.entity.dto.ServiceTicket;
import net.doudegua.entity.vo.request.CreateTicketVo;
import net.doudegua.entity.vo.request.UpdateTicketStatusVo;
import net.doudegua.entity.vo.response.CustomerProfileVo;
import net.doudegua.entity.vo.response.OrderBriefVo;
import net.doudegua.entity.vo.response.TicketBriefVo;
import net.doudegua.service.AgentInternalQueryService;
import net.doudegua.service.CustomerQueryService;
import net.doudegua.service.KnowledgeService;
import net.doudegua.service.SalesQueryService;
import net.doudegua.service.TicketService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 内部只读接口，给 MCP server 调。
 * <p>
 * 鉴权走服务令牌（X-Agent-Token，见 AgentInternalAuthFilter），不是用户 JWT：
 * agent 异步执行时没有用户身份，它在系统里的身份就是"后端自己"。
 * 用户归属通过 db_agent_task.user_id 审计，工具本身不接触用户凭据。
 * <p>
 * 这些接口不出公网：部署时 nginx 只转发 /api/**，/internal/** 到不了浏览器。
 */
@RestController
@RequestMapping("/internal/agent")
public class AgentInternalController {

    @Resource
    AgentInternalQueryService queryService;

    @Resource
    CustomerQueryService customerQueryService;

    @Resource
    SalesQueryService salesQueryService;

    @Resource
    TicketService ticketService;

    @Resource
    KnowledgeService knowledgeService;

    @GetMapping("/users")
    public RestBean<List<Map<String, Object>>> users(@RequestParam("keyword") String keyword,
                                                     @RequestParam(value = "limit", defaultValue = "10") int limit) {
        return RestBean.success(queryService.findUsers(keyword, limit));
    }

    @GetMapping("/tasks")
    public RestBean<List<Map<String, Object>>> tasks(@RequestParam(value = "status", required = false) String status,
                                                     @RequestParam(value = "limit", defaultValue = "10") int limit) {
        return RestBean.success(queryService.findTasks(status, limit));
    }

    /** 客户画像（两级缓存） */
    @GetMapping("/customer/{id}")
    public RestBean<CustomerProfileVo> customer(@PathVariable("id") long id) {
        CustomerProfileVo profile = customerQueryService.getCustomerProfile(id);
        if (profile == null) {
            return RestBean.failure(404, "客户不存在");
        }
        return RestBean.success(profile);
    }

    /** 最近订单：固定 5 条，缓存 key 不带分页参数，失效时能精确删除 */
    @GetMapping("/customer/{id}/orders")
    public RestBean<List<OrderBriefVo>> customerOrders(@PathVariable("id") long id) {
        return RestBean.success(customerQueryService.getRecentOrders(id));
    }

    /** 未结工单：固定 10 条，按创建时间倒序 */
    @GetMapping("/customer/{id}/tickets")
    public RestBean<List<TicketBriefVo>> customerTickets(@PathVariable("id") long id) {
        return RestBean.success(customerQueryService.getOpenTickets(id));
    }

    /** 经营看板：按天趋势 + 汇总 */
    @GetMapping("/sales/summary")
    public RestBean<Map<String, Object>> salesSummary(
            @RequestParam(value = "days", defaultValue = "7") int days) {
        return RestBean.success(salesQueryService.summary(days));
    }

    /** 经营看板：渠道对比 */
    @GetMapping("/sales/channels")
    public RestBean<List<Map<String, Object>>> salesChannels(
            @RequestParam(value = "days", defaultValue = "7") int days) {
        return RestBean.success(salesQueryService.channels(days));
    }

    /** 经营看板：商品榜 */
    @GetMapping("/sales/top-products")
    public RestBean<List<Map<String, Object>>> salesTopProducts(
            @RequestParam(value = "days", defaultValue = "7") int days,
            @RequestParam(value = "limit", defaultValue = "8") int limit) {
        return RestBean.success(salesQueryService.topProducts(days, limit));
    }

    /** agent 建单：operator 固定 0，审计里能看出是 agent 做的 */
    @PostMapping("/tickets")
    public RestBean<ServiceTicket> createTicket(@RequestBody CreateTicketVo vo) {
        return RestBean.success(ticketService.create(0, vo));
    }

    /** agent 改工单状态：同样走状态机校验，非法流转会 400 */
    @PostMapping("/tickets/{id}/status")
    public RestBean<ServiceTicket> updateTicketStatus(@PathVariable("id") long id,
                                                      @RequestBody UpdateTicketStatusVo vo) {
        return RestBean.success(ticketService.transition(id, 0, vo.getStatus(), vo.getNote()));
    }

    /** 知识库检索：客服回答政策类问题前先查 */
    @GetMapping("/knowledge/search")
    public RestBean<List<Map<String, Object>>> knowledge(
            @RequestParam("keyword") String keyword,
            @RequestParam(value = "limit", defaultValue = "5") int limit) {
        return RestBean.success(knowledgeService.search(keyword, limit));
    }

    @GetMapping("/account/{uid}")
    public RestBean<Map<String, Object>> account(@PathVariable("uid") int uid) {
        Map<String, Object> snapshot = queryService.findAccountSnapshot(uid);
        if (snapshot == null) {
            return RestBean.failure(404, "账号不存在");
        }
        return RestBean.success(snapshot);
    }
}
