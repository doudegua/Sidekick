package net.doudegua.controller;

import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import net.doudegua.entity.RestBean;
import net.doudegua.entity.dto.ServiceTicket;
import net.doudegua.entity.vo.request.CreateTicketVo;
import net.doudegua.entity.vo.request.UpdateTicketStatusVo;
import net.doudegua.entity.vo.response.TicketDetailVo;
import net.doudegua.entity.vo.response.TicketQueueVo;
import net.doudegua.service.TicketService;
import net.doudegua.utils.Const;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 客服工作台的工单接口（用户 JWT）。
 * 写操作都会校验状态机并落审计。
 */
@RestController
@RequestMapping("/api/ticket")
public class TicketController {

    @Resource
    TicketService ticketService;

    @PostMapping
    public RestBean<ServiceTicket> create(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                          @RequestBody @Valid CreateTicketVo vo) {
        return RestBean.success(ticketService.create(userId, vo));
    }

    @GetMapping("/queue")
    public RestBean<List<TicketQueueVo>> queue(@RequestParam(value = "status", required = false) String status,
                                               @RequestParam(value = "priority", required = false) Integer priority) {
        return RestBean.success(ticketService.queue(status, priority));
    }

    @GetMapping("/{id}")
    public RestBean<TicketDetailVo> detail(@PathVariable long id) {
        TicketDetailVo detail = ticketService.detail(id);
        return detail == null ? RestBean.failure(404, "工单不存在") : RestBean.success(detail);
    }

    @PostMapping("/{id}/assign")
    public RestBean<ServiceTicket> assign(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                          @PathVariable long id,
                                          @RequestBody Map<String, String> body) {
        return RestBean.success(ticketService.assign(id, userId, body.get("assignee")));
    }

    @PostMapping("/{id}/status")
    public RestBean<ServiceTicket> status(@RequestAttribute(Const.ATTR_USER_ID) int userId,
                                          @PathVariable long id,
                                          @RequestBody @Valid UpdateTicketStatusVo vo) {
        return RestBean.success(ticketService.transition(id, userId, vo.getStatus(), vo.getNote()));
    }
}
