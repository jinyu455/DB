package com.shop.model;

import java.math.BigDecimal;

/** 订单明细，unitPrice 是下单时的成交价，不随商品现价变化。 */
public record OrderItem(long productId, String productName, int quantity, BigDecimal unitPrice) {
    public BigDecimal subtotal() {
        return unitPrice.multiply(BigDecimal.valueOf(quantity));
    }
}
