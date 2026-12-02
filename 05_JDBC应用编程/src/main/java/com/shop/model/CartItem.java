package com.shop.model;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** 单价与库存均为查询时的值，不是成交快照，也不预占库存。 */
public record CartItem(long cartItemId, long cartId, long productId,
                       String productName, int quantity, BigDecimal price,
                       String status, int stockQuantity, LocalDateTime addedAt) {
    public BigDecimal subtotal() { return price.multiply(BigDecimal.valueOf(quantity)); }
}