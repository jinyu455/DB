package com.shop.service;

import com.shop.dao.UserDAO;
import com.shop.dao.UserDAO.Credential;
import com.shop.exception.BizException;
import com.shop.model.User;
import com.shop.util.PasswordUtil;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public class UserService {
    private final UserDAO users;

    public UserService() {
        this(new UserDAO());
    }

    public UserService(UserDAO users) {
        this.users = users;
    }

    /** 密码数组由调用方负责清零。 */
    public User login(String account, char[] password) {
        String normalized = account == null ? "" : account.strip();
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > 50
                || password == null || password.length == 0) {
            return null;
        }
        return JdbcService.read("登录失败，请稍后重试。", connection -> {
            Credential credential = users.findByAccount(connection, normalized);
            if (credential == null || !PasswordUtil.matches(password, credential.passwordHash())) {
                return null;
            }
            if (!PasswordUtil.isLegacy(credential.passwordHash())) {
                return credential.user();
            }
            long userId = credential.user().userId();
            if (users.upgradePassword(connection, userId, credential.passwordHash(), PasswordUtil.hash(password))) {
                return credential.user();
            }
            // 并发登录或密码重置后，以新凭据为准。
            Credential current = users.findByAccount(connection, normalized);
            if (current != null && current.user().userId() == userId
                    && PasswordUtil.matches(password, current.passwordHash())) {
                return current.user();
            }
            return null;
        });
    }

    public void registerCustomer(String account, char[] password) {
        createCustomer(null, account, password);
    }

    public long createUser(long operatorUserId, String account, char[] password) {
        return createCustomer(operatorUserId, account, password);
    }

    public List<User> listUsers(long operatorUserId) {
        return JdbcService.read("查询用户失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            return users.listUsers(connection);
        });
    }

    public User getUser(long operatorUserId, long userId) {
        return JdbcService.read("查询用户失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            User user = users.findUser(connection, userId);
            if (user == null) {
                throw new BizException("用户不存在。");
            }
            return user;
        });
    }

    /** password 为空引用时仅修改账号。 */
    public void updateUser(long operatorUserId, long userId, String account, char[] password) {
        String normalized = accountName(account);
        String hash = password == null ? null : hashNewPassword(password);
        JdbcService.write("修改顾客账号失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            try {
                users.updateCustomer(connection, userId, normalized, hash);
            } catch (SQLException e) {
                throw accountError(e);
            }
            return null;
        });
    }

    public void deleteUser(long operatorUserId, long userId) {
        JdbcService.write("删除顾客账号失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            try {
                if (!users.deleteCustomer(connection, userId)) {
                    throw new BizException("顾客账号不存在。");
                }
            } catch (SQLException e) {
                if (e.getErrorCode() == 1451) {
                    throw new BizException("该顾客有历史订单，无法删除。", e);
                }
                throw e;
            }
            return null;
        });
    }

    private long createCustomer(Long operatorUserId, String account, char[] password) {
        String normalized = accountName(account);
        String hash = hashNewPassword(password);
        return JdbcService.write("创建顾客账号失败，请稍后重试。", connection -> {
            if (operatorUserId != null) {
                users.requireAdmin(connection, operatorUserId);
            }
            long userId = insertCustomer(connection, normalized, hash);
            users.createCustomerCart(connection, userId);
            return userId;
        });
    }

    private long insertCustomer(Connection connection, String account, String hash) throws SQLException {
        try {
            return users.insertCustomer(connection, account, hash);
        } catch (SQLException e) {
            throw accountError(e);
        }
    }

    private static SQLException accountError(SQLException e) {
        if (e.getErrorCode() == 1062) {
            throw new BizException("账号已存在。", e);
        }
        return e;
    }

    private static String accountName(String account) {
        String normalized = account == null ? "" : account.strip();
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > 50) {
            throw new BizException("账号长度必须为 1–50 个字符。");
        }
        return normalized;
    }

    private static String hashNewPassword(char[] password) {
        int length = password == null ? 0 : Character.codePointCount(password, 0, password.length);
        if (length < 6 || length > 32) {
            throw new BizException("密码长度必须为 6–32 个字符。");
        }
        return PasswordUtil.hash(password);
    }
}
