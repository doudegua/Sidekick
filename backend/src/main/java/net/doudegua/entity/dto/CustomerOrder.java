package net.doudegua.entity.dto;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.math.BigDecimal;
import java.util.Date;

@Data
@TableName("db_customer_order")
public class CustomerOrder {

    @TableId(type = IdType.AUTO)
    Long id;

    Long customerId;

    String orderNo;

    String productName;

    BigDecimal amount;

    /** PAID/SHIPPED/REFUNDING/REFUNDED/CLOSED */
    String status;

    Date createdAt;
}
