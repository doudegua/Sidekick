package net.doudegua.entity.vo.response;

import lombok.Data;
import net.doudegua.entity.dto.ServiceTicket;

import java.util.Date;

@Data
public class TicketBriefVo {

    Long id;
    String type;
    String status;
    Integer priority;
    String content;
    Date createdAt;

    public TicketBriefVo(ServiceTicket ticket) {
        this.id = ticket.getId();
        this.type = ticket.getType();
        this.status = ticket.getStatus();
        this.priority = ticket.getPriority();
        this.content = ticket.getContent();
        this.createdAt = ticket.getCreatedAt();
    }
}
