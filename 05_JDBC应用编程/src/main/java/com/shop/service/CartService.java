package com.shop.service;

import com.shop.dao.CartDAO;
import com.shop.exception.BizException;
import com.shop.model.Cart;
import com.shop.util.DBUtil;
import java.sql.Connection;
import java.sql.SQLException;

public class CartService {
    private final CartDAO dao;

    public CartService() { this(new CartDAO()); }

    /** 允许集成测试注入故障 DAO，验证写入之后的异常确实回滚。 */
    public CartService(CartDAO dao) { this.dao = java.util.Objects.requireNonNull(dao); }

    public Cart getCart(long userId) {
        positiveId(userId);
        try (Connection connection = DBUtil.getConnection()) {
            Cart cart = dao.findCart(connection, userId, false);
            return new Cart(cart.cartId(), cart.userId(), cart.createdAt(), dao.listItems(connection, cart.cartId()));
        } catch (SQLException e) { throw new BizException("查询购物车失败，请稍后重试。", e); }
    }

    public void addItem(long userId, long productId, int quantity) {
        positiveId(userId); positiveId(productId); checkQuantity(quantity);
        write(userId, (connection, cartId) -> {
            dao.requireOnSale(connection, productId);
            Integer old = dao.findQuantity(connection, cartId, productId);
            if (old == null) dao.insertItem(connection, cartId, productId, quantity);
            else {
                long merged = (long) old + quantity;
                if (merged > 999) throw new BizException("同一商品累计选购数量不能超过999。");
                dao.updateByProduct(connection, cartId, productId, (int) merged);
            }
        });
    }

    /** quantity 是目标数量，不是增量；下架条目仍可修改或移除，结算时重新校验。 */
    public void updateQuantity(long userId, long cartItemId, int quantity) {
        positiveId(userId); positiveId(cartItemId); checkQuantity(quantity);
        write(userId, (connection, cartId) -> {
            dao.requireOwnedItem(connection, cartId, cartItemId);
            dao.updateQuantity(connection, cartId, cartItemId, quantity);
        });
    }

    public void removeItem(long userId, long cartItemId) {
        positiveId(userId); positiveId(cartItemId);
        write(userId, (connection, cartId) -> dao.removeItem(connection, cartId, cartItemId));
    }

    private void write(long userId, CartWrite action) {
        // 同车写操作先锁购物车行，防止并发加购产生重复行或数量丢失。
        for (int attempt = 0; attempt < 2; attempt++) {
            try (Connection connection = DBUtil.getConnection()) {
                boolean originalAutoCommit = connection.getAutoCommit();
                connection.setAutoCommit(false);
                boolean finished = false;
                try {
                    Cart cart = dao.findCart(connection, userId, true);
                    action.run(connection, cart.cartId());
                    connection.commit();
                    finished = true;
                    return;
                } catch (SQLException | RuntimeException e) {
                    try { connection.rollback(); finished = true; }
                    catch (SQLException rollbackError) { e.addSuppressed(rollbackError); }
                    throw e;
                } finally {
                    // 回滚失败时直接关闭，避免切回自动提交意外提交残余操作。
                    if (finished) connection.setAutoCommit(originalAutoCommit);
                }
            } catch (SQLException e) {
                if ("40001".equals(e.getSQLState()) && attempt == 0) continue;
                throw new BizException("购物车操作失败，请稍后重试。", e);
            }
        }
    }

    private static void positiveId(long id) {
        if (id <= 0) throw new BizException("编号必须为正整数。");
    }
    private static void checkQuantity(int quantity) {
        if (quantity < 1 || quantity > 999) throw new BizException("选购数量必须为1至999的整数。");
    }
    @FunctionalInterface
    private interface CartWrite { void run(Connection connection, long cartId) throws SQLException; }
}