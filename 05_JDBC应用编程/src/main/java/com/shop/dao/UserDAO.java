package com.shop.dao;

import com.shop.exception.BizException;
import com.shop.model.User;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

public class UserDAO {
    private static final String USER_COLUMNS = "user_id, account, role";

    public Credential findByAccount(Connection connection, String account) throws SQLException {
        String sql = "SELECT " + USER_COLUMNS + ", password_hash FROM users WHERE account = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, account);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? new Credential(readUser(rows), rows.getString("password_hash")) : null;
            }
        }
    }

    public List<User> listUsers(Connection connection) throws SQLException {
        String sql = "SELECT " + USER_COLUMNS + " FROM users ORDER BY user_id";
        List<User> users = new ArrayList<>();
        try (PreparedStatement statement = connection.prepareStatement(sql);
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                users.add(readUser(rows));
            }
        }
        return users;
    }

    public User findUser(Connection connection, long userId) throws SQLException {
        String sql = "SELECT " + USER_COLUMNS + " FROM users WHERE user_id = ?";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? readUser(rows) : null;
            }
        }
    }

    public void requireAdmin(Connection connection, long userId) throws SQLException {
        String sql = "SELECT user_id FROM users WHERE user_id = ? AND role = 'ADMIN' FOR SHARE";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setLong(1, userId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new BizException("此操作需要管理员权限。");
                }
            }
        }
    }

    public long insertCustomer(Connection connection, String account, String hash) throws SQLException {
        String sql = "INSERT INTO users (account, password_hash, role) VALUES (?, ?, 'CUSTOMER')";
        try (PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, account);
            statement.setString(2, hash);
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (!keys.next()) {
                    throw new SQLException("新增顾客后未取得用户编号。");
                }
                return keys.getLong(1);
            }
        }
    }

    /** 顾客注册时初始化所属购物车，与新增用户共用事务。 */
    public void createCustomerCart(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("INSERT INTO carts (user_id) VALUES (?)")) {
            statement.setLong(1, userId);
            statement.executeUpdate();
        }
    }

    public void updateCustomer(Connection connection, long userId, String account, String hash) throws SQLException {
        String findSql = "SELECT user_id FROM users WHERE user_id = ? AND role = 'CUSTOMER' FOR UPDATE";
        try (PreparedStatement statement = connection.prepareStatement(findSql)) {
            statement.setLong(1, userId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    throw new BizException("顾客账号不存在。");
                }
            }
        }
        String updateSql = """
                UPDATE users SET account = ?, password_hash = COALESCE(?, password_hash)
                WHERE user_id = ? AND role = 'CUSTOMER'
                """;
        try (PreparedStatement statement = connection.prepareStatement(updateSql)) {
            statement.setString(1, account);
            statement.setString(2, hash);
            statement.setLong(3, userId);
            statement.executeUpdate();
        }
    }

    public boolean deleteCustomer(Connection connection, long userId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "DELETE FROM users WHERE user_id = ? AND role = 'CUSTOMER'")) {
            statement.setLong(1, userId);
            return statement.executeUpdate() == 1;
        }
    }

    public boolean upgradePassword(Connection connection, long userId, String oldHash, String newHash)
            throws SQLException {
        String sql = """
                UPDATE users SET password_hash = ?
                WHERE user_id = ? AND CAST(password_hash AS BINARY) = CAST(? AS BINARY)
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, newHash);
            statement.setLong(2, userId);
            statement.setString(3, oldHash);
            return statement.executeUpdate() == 1;
        }
    }

    private static User readUser(ResultSet rows) throws SQLException {
        return new User(rows.getLong("user_id"), rows.getString("account"), rows.getString("role"));
    }

    public record Credential(User user, String passwordHash) {
    }
}
