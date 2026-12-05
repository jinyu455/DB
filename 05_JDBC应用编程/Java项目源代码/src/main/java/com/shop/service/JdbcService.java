package com.shop.service;

import com.shop.exception.BizException;
import com.shop.util.DBUtil;
import java.sql.Connection;
import java.sql.SQLException;

final class JdbcService {
    private JdbcService() {
    }

    static <T> T read(String failure, Operation<T> action) {
        try (Connection connection = DBUtil.getConnection()) {
            return action.run(connection);
        } catch (SQLException e) {
            throw new BizException(failure, e);
        }
    }

    static <T> T write(String failure, Operation<T> action) {
        for (int attempt = 0; ; attempt++) {
            boolean rolledBack = false;
            try (Connection connection = DBUtil.getConnection()) {
                boolean autoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                boolean finished = false;
                try {
                    T result = action.run(connection);
                    connection.commit();
                    finished = true;
                    return result;
                } catch (SQLException | RuntimeException e) {
                    try {
                        connection.rollback();
                        rolledBack = true;
                        finished = true;
                    } catch (SQLException rollbackError) {
                        e.addSuppressed(rollbackError);
                    }
                    throw e;
                } finally {
                    // 回滚失败时关闭连接，切回自动提交可能提交残留变更。
                    if (finished) {
                        connection.setAutoCommit(autoCommit);
                    }
                }
            } catch (SQLException e) {
                if (!rolledBack || !"40001".equals(e.getSQLState()) || attempt > 0) {
                    throw new BizException(failure, e);
                }
            }
        }
    }

    @FunctionalInterface
    interface Operation<T> {
        T run(Connection connection) throws SQLException;
    }
}
