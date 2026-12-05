package com.shop.dao;

import com.shop.exception.BizException;
import com.shop.model.Cart;
import com.shop.model.CartItem;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.time.LocalDateTime;

/** 连接及事务归 Service 管理；所有写入以所属购物车为条件。 */
public class CartDAO {
    public Cart findCart(Connection connection, long userId, boolean lock) throws SQLException {
        String sql = "SELECT c.cart_id,c.created_at FROM carts c JOIN users u ON u.user_id=c.user_id "
                + "WHERE c.user_id=? AND u.role='CUSTOMER'" + (lock ? " FOR UPDATE" : "");
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, userId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new BizException("顾客不存在或购物车尚未创建。");
                return new Cart(rs.getLong("cart_id"), userId,
                        rs.getObject("created_at", LocalDateTime.class), List.of());
            }
        }
    }

    public List<CartItem> listItems(Connection connection, long cartId) throws SQLException {
        String sql = "SELECT ci.cart_item_id,ci.cart_id,ci.product_id,p.name,ci.quantity,p.price,p.status,"
                + "COALESCE(s.quantity,0) AS stock_quantity,ci.added_at FROM cart_items ci "
                + "JOIN products p ON p.product_id=ci.product_id LEFT JOIN stocks s ON s.product_id=p.product_id "
                + "WHERE ci.cart_id=? ORDER BY ci.cart_item_id";
        List<CartItem> rows = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, cartId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(new CartItem(rs.getLong("cart_item_id"), cartId,
                        rs.getLong("product_id"), rs.getString("name"), rs.getInt("quantity"),
                        rs.getBigDecimal("price"), rs.getString("status"), rs.getInt("stock_quantity"),
                        rs.getObject("added_at", LocalDateTime.class)));
            }
        }
        return rows;
    }

    public void requireOnSale(Connection connection, long productId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT status FROM products WHERE product_id=? FOR SHARE")) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new BizException("商品不存在。");
                if (!"ON_SALE".equals(rs.getString(1))) throw new BizException("商品已下架，不能加入购物车。");
            }
        }
    }

    public Integer findQuantity(Connection connection, long cartId, long productId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT quantity FROM cart_items WHERE cart_id=? AND product_id=? FOR UPDATE")) {
            ps.setLong(1, cartId); ps.setLong(2, productId);
            try (ResultSet rs = ps.executeQuery()) { return rs.next() ? rs.getInt(1) : null; }
        }
    }

    public void insertItem(Connection connection, long cartId, long productId, int quantity) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "INSERT INTO cart_items(cart_id,product_id,quantity) VALUES(?,?,?)")) {
            ps.setLong(1, cartId); ps.setLong(2, productId); ps.setInt(3, quantity);
            ps.executeUpdate();
        }
    }

    public void updateByProduct(Connection connection, long cartId, long productId, int quantity) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE cart_items SET quantity=? WHERE cart_id=? AND product_id=?")) {
            ps.setInt(1, quantity); ps.setLong(2, cartId); ps.setLong(3, productId);
            ps.executeUpdate();
        }
    }

    public void requireOwnedItem(Connection connection, long cartId, long cartItemId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT cart_item_id FROM cart_items WHERE cart_id=? AND cart_item_id=? FOR UPDATE")) {
            ps.setLong(1, cartId); ps.setLong(2, cartItemId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new BizException("购物车条目不存在或不属于当前顾客。");
            }
        }
    }

    public void updateQuantity(Connection connection, long cartId, long cartItemId, int quantity) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "UPDATE cart_items SET quantity=? WHERE cart_id=? AND cart_item_id=?")) {
            ps.setInt(1, quantity); ps.setLong(2, cartId); ps.setLong(3, cartItemId);
            ps.executeUpdate();
        }
    }

    public void removeItem(Connection connection, long cartId, long cartItemId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                "DELETE FROM cart_items WHERE cart_id=? AND cart_item_id=?")) {
            ps.setLong(1, cartId); ps.setLong(2, cartItemId);
            if (ps.executeUpdate() != 1) throw new BizException("购物车条目不存在或不属于当前顾客。");
        }
    }
}