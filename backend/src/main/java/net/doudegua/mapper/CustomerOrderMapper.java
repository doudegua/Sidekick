package net.doudegua.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import net.doudegua.entity.dto.CustomerOrder;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Date;
import java.util.List;
import java.util.Map;

@Mapper
public interface CustomerOrderMapper extends BaseMapper<CustomerOrder> {

    /** 按天汇总：订单数、GMV、退款金额（含退款中与已退款） */
    @Select("""
            SELECT DATE(created_at) AS day,
                   COUNT(*) AS orders,
                   COALESCE(SUM(amount), 0) AS gmv,
                   COALESCE(SUM(CASE WHEN status IN ('REFUNDING', 'REFUNDED') THEN amount ELSE 0 END), 0)
                       AS refundAmount
            FROM db_customer_order
            WHERE created_at >= #{start}
            GROUP BY DATE(created_at)
            ORDER BY day
            """)
    List<Map<String, Object>> dailySales(@Param("start") Date start);

    /** 按渠道汇总：订单数、GMV、客单价、退款金额 */
    @Select("""
            SELECT channel,
                   COUNT(*) AS orders,
                   COALESCE(SUM(amount), 0) AS gmv,
                   COALESCE(ROUND(AVG(amount), 2), 0) AS avgOrder,
                   COALESCE(SUM(CASE WHEN status IN ('REFUNDING', 'REFUNDED') THEN amount ELSE 0 END), 0)
                       AS refundAmount
            FROM db_customer_order
            WHERE created_at >= #{start}
            GROUP BY channel
            ORDER BY gmv DESC
            """)
    List<Map<String, Object>> channelSales(@Param("start") Date start);

    /** 商品榜：按 GMV 倒序，limit 在 SQL 里限制 */
    @Select("""
            SELECT product_name AS productName,
                   COUNT(*) AS orders,
                   COALESCE(SUM(amount), 0) AS gmv
            FROM db_customer_order
            WHERE created_at >= #{start}
            GROUP BY product_name
            ORDER BY gmv DESC
            LIMIT #{limit}
            """)
    List<Map<String, Object>> topProducts(@Param("start") Date start, @Param("limit") int limit);
}
