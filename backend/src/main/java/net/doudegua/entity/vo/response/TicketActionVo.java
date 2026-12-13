package net.doudegua.entity.vo.response;

import net.doudegua.entity.dto.TicketAction;
import lombok.Data;

import java.util.Date;

@Data
public class TicketActionVo {

    Long id;
    Integer operatorId;
    String operatorName;
    String action;
    String fromStatus;
    String toStatus;
    String note;
    Date createdAt;

    public TicketActionVo(TicketAction action, String operatorName) {
        this.id = action.getId();
        this.operatorId = action.getOperatorId();
        this.operatorName = operatorName;
        this.action = action.getAction();
        this.fromStatus = action.getFromStatus();
        this.toStatus = action.getToStatus();
        this.note = action.getNote();
        this.createdAt = action.getCreatedAt();
    }
}
