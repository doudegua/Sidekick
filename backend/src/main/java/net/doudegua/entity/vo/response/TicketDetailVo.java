package net.doudegua.entity.vo.response;

import net.doudegua.entity.dto.ServiceTicket;
import lombok.Data;

import java.util.List;

@Data
public class TicketDetailVo {

    ServiceTicket ticket;
    CustomerProfileVo customer;
    List<TicketActionVo> actions;

    public TicketDetailVo(ServiceTicket ticket, CustomerProfileVo customer, List<TicketActionVo> actions) {
        this.ticket = ticket;
        this.customer = customer;
        this.actions = actions;
    }
}
