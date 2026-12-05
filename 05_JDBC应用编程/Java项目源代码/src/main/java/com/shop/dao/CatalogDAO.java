package com.shop.dao;

import com.shop.model.Category;
import com.shop.model.Product;
import com.shop.model.ProductDetails;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class CatalogDAO {
    private static final String PRODUCT_DETAILS = """
            SELECT p.product_id, p.category_id, p.name, p.price, p.status,
                   c.name AS category_name, s.quantity
            FROM products p
            JOIN categories c ON c.category_id = p.category_id
            JOIN stocks s ON s.product_id = p.product_id
            """;

    public List<Category> listCategories(Connection connection) throws SQLException {
        String sql = "SELECT category_id, name FROM categories ORDER BY category_id";
        List<Category> categories = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                categories.add(new Category(rows.getLong("category_id"), rows.getString("name")));
            }
        }
        return categories;
    }

    public long insertCategory(Connection connection, String name) throws SQLException {
        String sql = "INSERT INTO categories (name) VALUES (?)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, name);
            return insertAndReadKey(statement);
        }
    }

    public boolean updateCategory(Connection connection, long categoryId, String name) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE categories SET name = ? WHERE category_id = ?")) {
            statement.setString(1, name);
            statement.setLong(2, categoryId);
            if (statement.executeUpdate() == 1) {
                return true;
            }
        }
        return exists(connection, "SELECT 1 FROM categories WHERE category_id = ? FOR SHARE", categoryId);
    }

    public boolean deleteCategory(Connection connection, long categoryId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("DELETE FROM categories WHERE category_id = ?")) {
            statement.setLong(1, categoryId);
            return statement.executeUpdate() == 1;
        }
    }

    public List<ProductDetails> listProducts(Connection connection, Long categoryId, boolean availableOnly)
            throws SQLException {
        String availableFilter = availableOnly ? " AND p.status = 'ON_SALE'" : "";
        String categoryFilter = categoryId == null ? "" : " AND p.category_id = ?";
        String sql = PRODUCT_DETAILS + " WHERE 1 = 1" + availableFilter + categoryFilter + " ORDER BY p.product_id";
        List<ProductDetails> products = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            if (categoryId != null) {
                statement.setLong(1, categoryId);
            }
            try (ResultSet rows = statement.executeQuery()) {
                while (rows.next()) {
                    products.add(readDetails(rows));
                }
            }
        }
        return products;
    }

    public ProductDetails findProduct(Connection connection, long productId, boolean availableOnly) throws SQLException {
        String sql = PRODUCT_DETAILS + " WHERE p.product_id = ?"
                + (availableOnly ? " AND p.status = 'ON_SALE'" : "");
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, productId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? readDetails(rows) : null;
            }
        }
    }

    public long insertProduct(Connection connection, long categoryId, String name, BigDecimal price)
            throws SQLException {
        String sql = "INSERT INTO products (category_id, name, price) VALUES (?, ?, ?)";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setLong(1, categoryId);
            statement.setString(2, name);
            statement.setBigDecimal(3, price);
            return insertAndReadKey(statement);
        }
    }

    public void insertStock(Connection connection, long productId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "INSERT INTO stocks (product_id, quantity) VALUES (?, 0)")) {
            statement.setLong(1, productId);
            statement.executeUpdate();
        }
    }

    public boolean updateProduct(Connection connection, long productId, long categoryId, String name, BigDecimal price)
            throws SQLException {
        String sql = "UPDATE products SET category_id = ?, name = ?, price = ? WHERE product_id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, categoryId);
            statement.setString(2, name);
            statement.setBigDecimal(3, price);
            statement.setLong(4, productId);
            if (statement.executeUpdate() == 1) {
                return true;
            }
        }
        return productExists(connection, productId);
    }

    public boolean updateStatus(Connection connection, long productId, String status) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "UPDATE products SET status = ? WHERE product_id = ?")) {
            statement.setString(1, status);
            statement.setLong(2, productId);
            if (statement.executeUpdate() == 1) {
                return true;
            }
        }
        return productExists(connection, productId);
    }

    public boolean updateStock(Connection connection, long productId, int delta) throws SQLException {
        String sql = """
                UPDATE stocks SET quantity = quantity + ?
                WHERE product_id = ? AND quantity + ? BETWEEN 0 AND 1000000
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, delta);
            statement.setLong(2, productId);
            statement.setInt(3, delta);
            return statement.executeUpdate() == 1;
        }
    }

    public Integer findStock(Connection connection, long productId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT quantity FROM stocks WHERE product_id = ?")) {
            statement.setLong(1, productId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getInt(1) : null;
            }
        }
    }

    public boolean productExists(Connection connection, long productId) throws SQLException {
        return exists(connection, "SELECT 1 FROM products WHERE product_id = ?", productId);
    }

    private static boolean exists(Connection connection, String sql, long id) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, id);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next();
            }
        }
    }

    private static long insertAndReadKey(PreparedStatement statement) throws SQLException {
        statement.executeUpdate();
        try (ResultSet keys = statement.getGeneratedKeys()) {
            if (!keys.next()) {
                throw new SQLException("写入后未取得自增编号。");
            }
            return keys.getLong(1);
        }
    }

    private static ProductDetails readDetails(ResultSet rows) throws SQLException {
        Product product = new Product(rows.getLong("product_id"), rows.getLong("category_id"),
                rows.getString("name"), rows.getBigDecimal("price"), rows.getString("status"));
        return new ProductDetails(product, rows.getString("category_name"), rows.getInt("quantity"));
    }
}
