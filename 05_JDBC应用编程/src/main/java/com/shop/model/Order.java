package com.shop.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/** 订单主表；列表查询的 items 为空集合，详情查询必须带明细。 */
public record Order(long orderId, long userId, String status, BigDecimal totalAmount,
                    LocalDateTime createdAt, LocalDateTime shippedAt, LocalDateTime completedAt,
                    List<OrderItem> items) {
    public Order {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
