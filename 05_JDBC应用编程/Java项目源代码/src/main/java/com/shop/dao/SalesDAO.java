package com.shop.dao;

import com.shop.model.SalesRow;
import java.sql.*;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public class SalesDAO {
    public List<SalesRow> reportProductSales(Connection connection, LocalDateTime from,
                                             LocalDateTime to) throws SQLException {
        String sql = "SELECT p.product_id,p.name,SUM(oi.quantity) AS sold_qty,"
                + "SUM(oi.quantity*oi.unit_price) AS sales_amount FROM orders o "
                + "JOIN order_items oi ON oi.order_id=o.order_id JOIN products p ON p.product_id=oi.product_id "
                + "WHERE o.status='COMPLETED' AND o.completed_at>=? AND o.completed_at<? "
                + "GROUP BY p.product_id,p.name ORDER BY sales_amount DESC,p.product_id";
        List<SalesRow> rows = new ArrayList<>();
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setObject(1, from); ps.setObject(2, to);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) rows.add(new SalesRow(rs.getLong("product_id"), rs.getString("name"),
                        rs.getLong("sold_qty"), rs.getBigDecimal("sales_amount")));
            }
        }
        return rows;
    }
}