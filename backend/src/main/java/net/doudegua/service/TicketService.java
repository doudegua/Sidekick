package net.doudegua.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.Resource;
import net.doudegua.entity.dto.Account;
import net.doudegua.entity.dto.Customer;
import net.doudegua.entity.dto.ServiceTicket;
import net.doudegua.entity.dto.TicketAction;
import net.doudegua.entity.vo.request.CreateTicketVo;
import net.doudegua.entity.vo.response.CustomerProfileVo;
import net.doudegua.entity.vo.response.TicketActionVo;
import net.doudegua.entity.vo.response.TicketDetailVo;
import net.doudegua.entity.vo.response.TicketQueueVo;
import net.doudegua.mapper.AccountMapper;
import net.doudegua.mapper.CustomerMapper;
import net.doudegua.mapper.ServiceTicketMapper;
import net.doudegua.mapper.TicketActionMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 工单写路径：创建、指派、状态流转，全部落审计。
 * <p>
 * 状态机是显式白名单：OPEN -> PROCESSING/CLOSED；PROCESSING -> RESOLVED/OPEN/CLOSED；
 * RESOLVED -> CLOSED/PROCESSING。非法流转直接拒绝，避免前端/agent 把工单改成任意状态。
 * <p>
 * 每次写操作后失效该客户的工单缓存（customerQueryService.invalidateCustomer），
 * 保证 agent 工具和客服工作台立刻看到新状态。
 */
@Service
public class TicketService {

    private static final Set<String> TYPES = Set.of("咨询", "物流", "售后", "投诉");
    private static final Set<String> STATUSES = Set.of("OPEN", "PROCESSING", "RESOLVED", "CLOSED");
    private static final Map<String, Set<String>> TRANSITIONS = Map.of(
            "OPEN", Set.of("PROCESSING", "CLOSED"),
            "PROCESSING", Set.of("RESOLVED", "OPEN", "CLOSED"),
            "RESOLVED", Set.of("CLOSED", "PROCESSING"),
            "CLOSED", Set.of());

    @Resource
    ServiceTicketMapper ticketMapper;

    @Resource
    TicketActionMapper ticketActionMapper;

    @Resource
    CustomerMapper customerMapper;

    @Resource
    AccountMapper accountMapper;

    @Resource
    CustomerQueryService customerQueryService;

    @Transactional
    public ServiceTicket create(int operatorId, CreateTicketVo vo) {
        if (!TYPES.contains(vo.getType())) {
            throw new IllegalArgumentException("工单类型只能是 咨询/物流/售后/投诉");
        }
        if (customerMapper.selectById(vo.getCustomerId()) == null) {
            throw new IllegalArgumentException("客户不存在: " + vo.getCustomerId());
        }
        Date now = new Date();
        ServiceTicket ticket = new ServiceTicket();
        ticket.setCustomerId(vo.getCustomerId());
        ticket.setOrderId(vo.getOrderId());
        ticket.setType(vo.getType());
        ticket.setPriority(vo.getPriority() == null ? 1 : vo.getPriority());
        ticket.setStatus("OPEN");
        ticket.setContent(vo.getContent());
        ticket.setAssignee("");
        ticket.setCreatedAt(now);
        ticket.setUpdatedAt(now);
        ticketMapper.insert(ticket);
        audit(ticket.getId(), operatorId, "CREATE", null, "OPEN", vo.getContent());
        customerQueryService.invalidateCustomer(vo.getCustomerId());
        return ticket;
    }

    /** 客服队列：按优先级、创建时间倒序，最多 200 条（演示够用，不分页） */
    public List<TicketQueueVo> queue(String status, Integer priority) {
        List<ServiceTicket> tickets = ticketMapper.selectList(Wrappers.<ServiceTicket>lambdaQuery()
                .eq(StringUtils.hasText(status), ServiceTicket::getStatus, status)
                .eq(priority != null, ServiceTicket::getPriority, priority)
                .orderByDesc(ServiceTicket::getPriority)
                .orderByDesc(ServiceTicket::getCreatedAt)
                .last("LIMIT 200"));
        if (tickets.isEmpty()) {
            return List.of();
        }
        List<Long> customerIds = tickets.stream().map(ServiceTicket::getCustomerId).distinct().toList();
        Map<Long, Customer> customers = customerMapper.selectBatchIds(customerIds).stream()
                .collect(Collectors.toMap(Customer::getId, Function.identity()));
        return tickets.stream().map(ticket -> {
            Customer customer = customers.get(ticket.getCustomerId());
            return new TicketQueueVo(ticket,
                    customer == null ? null : customer.getName(),
                    customer == null ? null : customer.getCity());
        }).toList();
    }

    public TicketDetailVo detail(long ticketId) {
        ServiceTicket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            return null;
        }
        CustomerProfileVo customer = customerQueryService.getCustomerProfile(ticket.getCustomerId());
        List<TicketAction> actions = ticketActionMapper.selectList(Wrappers.<TicketAction>lambdaQuery()
                .eq(TicketAction::getTicketId, ticketId)
                .orderByAsc(TicketAction::getCreatedAt));
        Map<Integer, String> operatorNames = operatorNames(actions);
        List<TicketActionVo> actionVos = actions.stream()
                .map(action -> new TicketActionVo(action,
                        operatorNames.getOrDefault(action.getOperatorId(),
                                action.getOperatorId() == 0 ? "agent" : "用户" + action.getOperatorId())))
                .toList();
        return new TicketDetailVo(ticket, customer, actionVos);
    }

    @Transactional
    public ServiceTicket assign(long ticketId, int operatorId, String assignee) {
        ServiceTicket ticket = requireTicket(ticketId);
        if (!StringUtils.hasText(assignee)) {
            throw new IllegalArgumentException("指派对象不能为空");
        }
        ticket.setAssignee(assignee.trim());
        ticket.setUpdatedAt(new Date());
        ticketMapper.updateById(ticket);
        audit(ticketId, operatorId, "ASSIGN", ticket.getStatus(), ticket.getStatus(), "指派给 " + assignee);
        customerQueryService.invalidateCustomer(ticket.getCustomerId());
        return ticket;
    }

    @Transactional
    public ServiceTicket transition(long ticketId, int operatorId, String target, String note) {
        ServiceTicket ticket = requireTicket(ticketId);
        if (!STATUSES.contains(target)) {
            throw new IllegalArgumentException("未知状态: " + target);
        }
        String from = ticket.getStatus();
        if (!TRANSITIONS.getOrDefault(from, Set.of()).contains(target)) {
            throw new IllegalArgumentException("不允许从 " + from + " 流转到 " + target);
        }
        ticket.setStatus(target);
        ticket.setUpdatedAt(new Date());
        if ("PROCESSING".equals(target) && !StringUtils.hasText(ticket.getAssignee())) {
            Account operator = accountMapper.selectById(operatorId);
            ticket.setAssignee(operator == null ? "" : operator.getUsername());
        }
        ticketMapper.updateById(ticket);
        audit(ticketId, operatorId, "TRANSITION", from, target, note);
        customerQueryService.invalidateCustomer(ticket.getCustomerId());
        return ticket;
    }

    private ServiceTicket requireTicket(long ticketId) {
        ServiceTicket ticket = ticketMapper.selectById(ticketId);
        if (ticket == null) {
            throw new IllegalArgumentException("工单不存在: " + ticketId);
        }
        return ticket;
    }

    private void audit(long ticketId, int operatorId, String action, String from, String to, String note) {
        TicketAction record = new TicketAction();
        record.setTicketId(ticketId);
        record.setOperatorId(operatorId);
        record.setAction(action);
        record.setFromStatus(from);
        record.setToStatus(to);
        record.setNote(note);
        record.setCreatedAt(new Date());
        ticketActionMapper.insert(record);
    }

    private Map<Integer, String> operatorNames(List<TicketAction> actions) {
        List<Integer> ids = actions.stream()
                .map(TicketAction::getOperatorId)
                .filter(id -> id != null && id > 0)
                .distinct()
                .toList();
        if (ids.isEmpty()) {
            return Map.of();
        }
        return accountMapper.selectBatchIds(ids).stream()
                .collect(Collectors.toMap(Account::getId, Account::getUsername));
    }
}
