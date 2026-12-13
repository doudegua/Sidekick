package net.doudegua.entity.vo.response;

import net.doudegua.entity.dto.ServiceTicket;
import lombok.Data;

import java.util.Date;

@Data
public class TicketQueueVo {

    Long id;
    Long customerId;
    String customerName;
    String city;
    Integer priority;
    String type;
    String status;
    String content;
    String assignee;
    Date createdAt;
    Date updatedAt;

    public TicketQueueVo(ServiceTicket ticket, String customerName, String city) {
        this.id = ticket.getId();
        this.customerId = ticket.getCustomerId();
        this.customerName = customerName;
        this.city = city;
        this.priority = ticket.getPriority();
        this.type = ticket.getType();
        this.status = ticket.getStatus();
        this.content = ticket.getContent();
        this.assignee = ticket.getAssignee();
        this.createdAt = ticket.getCreatedAt();
        this.updatedAt = ticket.getUpdatedAt();
    }
}
