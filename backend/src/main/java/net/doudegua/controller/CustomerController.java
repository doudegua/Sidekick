package net.doudegua.controller;

import jakarta.annotation.Resource;
import net.doudegua.entity.RestBean;
import net.doudegua.entity.vo.response.CustomerProfileVo;
import net.doudegua.service.CustomerQueryService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 客服工作台用的客户 360 接口（用户 JWT）。
 * 复用两级缓存读路径，agent 工具和坐席看到的是同一份数据。
 */
@RestController
@RequestMapping("/api/customer")
public class CustomerController {

    @Resource
    CustomerQueryService customerQueryService;

    @GetMapping("/{id}")
    public RestBean<Map<String, Object>> detail(@PathVariable long id) {
        CustomerProfileVo profile = customerQueryService.getCustomerProfile(id);
        if (profile == null) {
            return RestBean.failure(404, "客户不存在");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("profile", profile);
        result.put("recentOrders", customerQueryService.getRecentOrders(id));
        result.put("openTickets", customerQueryService.getOpenTickets(id));
        return RestBean.success(result);
    }
}
