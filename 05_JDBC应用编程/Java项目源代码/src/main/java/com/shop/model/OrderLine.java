package com.shop.model;

/** 下单请求中的一行：商品与数量，价格由服务端在下单时读取。 */
public record OrderLine(long productId, int quantity) {
}
