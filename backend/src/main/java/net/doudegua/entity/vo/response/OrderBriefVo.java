package net.doudegua.entity.vo.response;

import lombok.Data;
import net.doudegua.entity.dto.CustomerOrder;

import java.math.BigDecimal;
import java.util.Date;

@Data
public class OrderBriefVo {

    String orderNo;
    String productName;
    BigDecimal amount;
    String status;
    Date createdAt;

    public OrderBriefVo(CustomerOrder order) {
        this.orderNo = order.getOrderNo();
        this.productName = order.getProductName();
        this.amount = order.getAmount();
        this.status = order.getStatus();
        this.createdAt = order.getCreatedAt();
    }
}
