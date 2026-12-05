package com.shop.model;

import java.util.List;
import java.time.LocalDateTime;

public record Cart(long cartId, long userId, LocalDateTime createdAt, List<CartItem> items) {
    public Cart { items = List.copyOf(items); }
}