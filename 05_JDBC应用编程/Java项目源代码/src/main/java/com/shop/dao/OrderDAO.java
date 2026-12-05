package com.shop.dao;

import com.shop.model.Order;
import com.shop.model.OrderItem;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 订单与订单明细的数据访问；连接和事务由 OrderService 管理。 */
public class OrderDAO {
    private static final String ORDER_COLUMNS =
            "order_id,user_id,status,total_amount,created_at,shipped_at,completed_at";

    public long insertOrder(Connection connection, long userId, BigDecimal totalAmount) throws SQLException {
        String sql = "INSERT INTO orders(user_id,status,total_amount) VALUES(?,'PENDING',?)";
        try (PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            ps.setLong(1, userId);
            ps.setBigDecimal(2, totalAmount);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("新增订单后未取得订单编号。");
                }
                return keys.getLong(1);
            }
        }
    }

    public void insertItems(Connection connection, long orderId, List<OrderItem> items) throws SQLException {
        String sql = "INSERT INTO order_items(order_id,product_id,quantity,unit_price) VALUES(?,?,?,?)";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            for (OrderItem item : items) {
                ps.setLong(1, orderId);
                ps.setLong(2, item.productId());
                ps.setInt(3, item.quantity());
                ps.setBigDecimal(4, item.unitPrice());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** withItems 为 true 时填充明细；不存在返回 null。 */
    public Order findOrder(Connection connection, long orderId, boolean withItems) throws SQLException {
        String sql = "SELECT " + ORDER_COLUMNS + " FROM orders WHERE order_id=?";
        Order order = null;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    order = readOrder(rs);
                }
            }
        }
        if (order == null || !withItems) {
            return order;
        }
        return new Order(order.orderId(), order.userId(), order.status(), order.totalAmount(),
                order.createdAt(), order.shippedAt(), order.completedAt(), listItems(connection, orderId));
    }

    public List<Order> listByUser(Connection connection, long userId) throws SQLException {
        return listOrders(connection, "WHERE user_id=?", userId);
    }

    public List<Order> listAll(Connection connection) throws SQLException {
        return listOrders(connection, "", null);
    }

    private List<Order> listOrders(Connection connection, String where, Long userId) throws SQLException {
        String sql = "SELECT " + ORDER_COLUMNS + " FROM orders " + where
                + " ORDER BY created_at DESC, order_id DESC";
        List<Order> orders = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            if (userId != null) {
                ps.setLong(1, userId);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    orders.add(readOrder(rs));
                }
            }
        }
        return orders;
    }

    public List<OrderItem> listItems(Connection connection, long orderId) throws SQLException {
        String sql = """
                SELECT oi.product_id, p.name, oi.quantity, oi.unit_price
                FROM order_items oi
                JOIN products p ON p.product_id = oi.product_id
                WHERE oi.order_id = ?
                ORDER BY oi.order_item_id
                """;
        List<OrderItem> items = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    items.add(new OrderItem(rs.getLong("product_id"), rs.getString("name"),
                            rs.getInt("quantity"), rs.getBigDecimal("unit_price")));
                }
            }
        }
        return items;
    }

    /** 下单时锁商品行，保证状态、售价与库存扣减基于同一份数据。 */
    public ProductSnapshot lockProduct(Connection connection, long productId) throws SQLException {
        String sql = "SELECT product_id,name,price,status FROM products WHERE product_id=? FOR UPDATE";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next()
                        ? new ProductSnapshot(rs.getLong("product_id"), rs.getString("name"),
                        rs.getBigDecimal("price"), rs.getString("status"))
                        : null;
            }
        }
    }

    /** 条件扣减，返回 0 表示库存不足或库存行不存在。 */
    public int deductStock(Connection connection, long productId, int quantity) throws SQLException {
        String sql = "UPDATE stocks SET quantity=quantity-? WHERE product_id=? AND quantity>=?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, quantity);
            ps.setLong(2, productId);
            ps.setInt(3, quantity);
            return ps.executeUpdate();
        }
    }

    /** 取消订单时恢复库存，返回 0 表示库存行缺失。 */
    public int restoreStock(Connection connection, long productId, int quantity) throws SQLException {
        String sql = "UPDATE stocks SET quantity=quantity+? WHERE product_id=?";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, quantity);
            ps.setLong(2, productId);
            return ps.executeUpdate();
        }
    }

    public int cancel(Connection connection, long orderId, long userId) throws SQLException {
        String sql = "UPDATE orders SET status='CANCELLED' WHERE order_id=? AND user_id=? AND status='PENDING'";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, orderId);
            ps.setLong(2, userId);
            return ps.executeUpdate();
        }
    }

    public int ship(Connection connection, long orderId) throws SQLException {
        String sql = "UPDATE orders SET status='SHIPPED',shipped_at=NOW() WHERE order_id=? AND status='PENDING'";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, orderId);
            return ps.executeUpdate();
        }
    }

    public int confirm(Connection connection, long orderId, long userId) throws SQLException {
        String sql = "UPDATE orders SET status='COMPLETED',completed_at=NOW() "
                + "WHERE order_id=? AND user_id=? AND status='SHIPPED'";
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setLong(1, orderId);
            ps.setLong(2, userId);
            return ps.executeUpdate();
        }
    }

    private static Order readOrder(ResultSet rs) throws SQLException {
        return new Order(rs.getLong("order_id"), rs.getLong("user_id"), rs.getString("status"),
                rs.getBigDecimal("total_amount"),
                rs.getObject("created_at", LocalDateTime.class),
                rs.getObject("shipped_at", LocalDateTime.class),
                rs.getObject("completed_at", LocalDateTime.class), List.of());
    }

    public record ProductSnapshot(long productId, String name, BigDecimal price, String status) {
    }
}
