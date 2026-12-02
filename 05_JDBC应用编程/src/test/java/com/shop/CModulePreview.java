package com.shop;

import com.shop.model.CartItem;
import com.shop.model.SalesRow;
import com.shop.service.CartService;
import com.shop.service.SalesService;
import com.shop.util.DBUtil;
import java.sql.*;
import java.time.LocalDateTime;

/** 本机开发专用，只读预览，不代替 CLI 登录与权限检查。 */
public class CModulePreview {
    public static void main(String[] args) throws Exception {
        long userId = args.length == 0 ? 1002 : Long.parseLong(args[0]);
        System.out.println("购物车预览，顾客编号：" + userId);
        for (CartItem i : new CartService().getCart(userId).items()) {
            System.out.printf("条目=%d 商品=%d %s 数量=%d 现价=%s 状态=%s 库存=%d%n",
                    i.cartItemId(),i.productId(),i.productName(),i.quantity(),i.price(),i.status(),i.stockQuantity());
        }
        System.out.println("2026-09-01 至 2026-12-01（不含结束时刻）已完成订单销售统计");
        for (SalesRow r : new SalesService().reportProductSales(
                LocalDateTime.of(2026,9,1,0,0), LocalDateTime.of(2026,12,1,0,0))) {
            System.out.printf("商品=%d %s 销量=%d 销售额=%s%n",r.productId(),r.productName(),r.soldQty(),r.salesAmount());
        }
        try (Connection c = DBUtil.getConnection(); Statement s = c.createStatement()) {
            try(ResultSet rs=s.executeQuery("SELECT order_id,status FROM orders WHERE order_id IN (4004,4010) ORDER BY order_id")) {
                while(rs.next())System.out.printf("联调订单 %d 状态=%s%n",rs.getLong(1),rs.getString(2));
            }
            try(ResultSet rs=s.executeQuery("SELECT p.product_id,p.status,s.quantity FROM products p JOIN stocks s ON s.product_id=p.product_id WHERE p.product_id IN (3009,3010) ORDER BY p.product_id")) {
                while(rs.next())System.out.printf("联调商品 %d 状态=%s 库存=%d%n",rs.getLong(1),rs.getString(2),rs.getInt(3));
            }
        }
    }
}