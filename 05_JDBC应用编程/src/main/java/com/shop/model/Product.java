package com.shop.model;

import java.math.BigDecimal;

public record Product(long productId, long categoryId, String name, BigDecimal price, String status) {
}
