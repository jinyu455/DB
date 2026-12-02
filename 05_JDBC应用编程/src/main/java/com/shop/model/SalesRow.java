package com.shop.model;

import java.math.BigDecimal;

public record SalesRow(long productId, String productName, long soldQty, BigDecimal salesAmount) { }