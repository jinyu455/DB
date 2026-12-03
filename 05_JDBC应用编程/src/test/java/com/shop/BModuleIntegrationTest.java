package com.shop;

import com.shop.exception.BizException;
import com.shop.model.Cart;
import com.shop.model.CartItem;
import com.shop.model.Order;
import com.shop.model.OrderItem;
import com.shop.model.OrderLine;
import com.shop.service.CartService;
import com.shop.service.CatalogService;
import com.shop.service.OrderService;
import com.shop.util.DBUtil;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 显式运行的 MySQL 集成测试；只写临时数据，finally 清理，不动固定编号。 */
public final class BModuleIntegrationTest {
    private static final OrderService ORDER = new OrderService();
    private static final CartService CART = new CartService();
    private static final CatalogService CATALOG = new CatalogService();
    private static final List<Long> ORDERS = new ArrayList<>();
    private static final List<Long> USERS = new ArrayList<>();
    private static final List<Long> PRODUCTS = new ArrayList<>();
    private static long category;
    private static long user;
    private static long other;
    private static long p1;
    private static long p2;
    private static long lowStock;
    private static long lastStock;
    private static int passed;

    public static void main(String[] args) throws Exception {
        try (Connection setup = DBUtil.getConnection()) {
            if (!"shopping".equals(setup.getCatalog())) {
                throw new IllegalStateException("测试地址必须指向 shopping。");
            }
            try {
                fixture(setup);
                tests(setup);
                System.out.println("TOTAL PASS: " + passed);
            } finally {
                cleanup(setup);
            }
        }
    }

    private static void fixture(Connection c) throws SQLException {
        String tag = "b_test_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        category = insert(c, "INSERT INTO categories(name) VALUES(?)", tag + "_cat");
        user = customer(c, tag + "_u1");
        other = customer(c, tag + "_u2");
        p1 = product(c, tag + "_p1", "99.00", 100);
        p2 = product(c, tag + "_p2", "20.00", 50);
        lowStock = product(c, tag + "_p3", "10.00", 5);
        lastStock = product(c, tag + "_p4", "8.00", 1);
    }

    private static long customer(Connection c, String account) throws SQLException {
        long id = insert(c, "INSERT INTO users(account,password_hash,role) VALUES(?,?,'CUSTOMER')",
                account, "test-only-no-login");
        USERS.add(id);
        update(c, "INSERT INTO carts(user_id) VALUES(?)", id);
        return id;
    }

    private static long product(Connection c, String name, String price, int stock) throws SQLException {
        long id = insert(c, "INSERT INTO products(category_id,name,price,status) VALUES(?,?,?, 'ON_SALE')",
                category, name, new BigDecimal(price));
        PRODUCTS.add(id);
        update(c, "INSERT INTO stocks(product_id,quantity) VALUES(?,?)", id, stock);
        return id;
    }

    private static void tests(Connection c) throws Exception {
        long order1 = ORDER.placeOrder(user, List.of(new OrderLine(p1, 2), new OrderLine(p1, 3)));
        ORDERS.add(order1);
        Order detail = ORDER.getCustomerOrder(user, order1);
        check("B01 同商品多行合并为一条明细", detail.items().size() == 1
                && detail.items().get(0).quantity() == 5);
        check("B02 下单扣库存且总额正确",
                stock(c, p1) == 95 && detail.totalAmount().compareTo(new BigDecimal("495.00")) == 0);
        check("B03 订单初始为待发货且无发货/完成时间",
                "PENDING".equals(detail.status()) && detail.shippedAt() == null && detail.completedAt() == null);

        long order2 = ORDER.placeOrder(user, List.of(new OrderLine(p2, 1)));
        ORDERS.add(order2);
        check("B04 顾客订单列表按下单时间/编号倒序",
                ORDER.listCustomerOrders(user).size() == 2
                        && ORDER.listCustomerOrders(user).get(0).orderId() == order2);

        long before = count(c, "SELECT COUNT(*) FROM orders");
        reject("B05 库存不足拒绝下单", () -> ORDER.placeOrder(user, List.of(new OrderLine(lowStock, 6))));
        check("B06 库存不足无订单写入且库存不变",
                count(c, "SELECT COUNT(*) FROM orders") == before && stock(c, lowStock) == 5);

        reject("B07 管理员不能下单", () -> ORDER.placeOrder(1001, List.of(new OrderLine(p1, 1))));
        reject("B08 空明细拒绝", () -> ORDER.placeOrder(user, List.of()));
        reject("B09 购买数量超上限拒绝", () -> ORDER.placeOrder(user, List.of(new OrderLine(p1, 1000))));

        reject("B10 非本人不能查看订单", () -> ORDER.getCustomerOrder(other, order1));
        reject("B11 非本人不能取消订单", () -> ORDER.cancelOrder(order1, other));
        reject("B12 非管理员不能查全部订单", () -> ORDER.listAllOrders(user));
        reject("B13 非管理员不能发货", () -> ORDER.shipOrder(order2, user));

        CART.addItem(user, p1, 2);
        CART.addItem(user, p2, 1);
        long p1Item = cartItem(user, p1);
        long order3 = ORDER.checkoutCart(user, List.of(p1Item));
        ORDERS.add(order3);
        check("B14 结算只生成选中条目", ORDER.getCustomerOrder(user, order3).items().size() == 1
                && ORDER.getCustomerOrder(user, order3).items().get(0).productId() == p1);
        Cart remaining = CART.getCart(user);
        check("B15 结算只删除选中条目", remaining.items().size() == 1
                && remaining.items().get(0).productId() == p2);

        CART.addItem(other, p1, 1);
        long otherItem = cartItem(other, p1);
        reject("B16 不能结算他人购物车条目", () -> ORDER.checkoutCart(user, List.of(otherItem)));
        reject("B17 空选择拒绝结算", () -> ORDER.checkoutCart(user, List.of()));

        CART.addItem(user, lowStock, 6);
        long lowItem = cartItem(user, lowStock);
        reject("B18 结算库存不足整体回滚", () -> ORDER.checkoutCart(user, List.of(lowItem)));
        check("B19 结算失败保留购物车条目且库存不变",
                CART.getCart(user).items().stream().anyMatch(x -> x.cartItemId() == lowItem)
                        && stock(c, lowStock) == 5);

        int beforeCancel = stock(c, p1);
        ORDER.cancelOrder(order1, user);
        check("B20 取消订单恢复库存", stock(c, p1) == beforeCancel + 5);
        reject("B21 重复取消被拒绝", () -> ORDER.cancelOrder(order1, user));
        check("B22 重复取消不重复恢复库存", stock(c, p1) == beforeCancel + 5);

        ORDER.shipOrder(order2, 1001);
        Order shipped = ORDER.getOrderDetail(1001, order2);
        check("B23 发货写入状态与发货时间",
                "SHIPPED".equals(shipped.status()) && shipped.shippedAt() != null);
        reject("B24 重复发货被拒绝", () -> ORDER.shipOrder(order2, 1001));
        reject("B25 非本人不能确认收货", () -> ORDER.confirmReceipt(order2, other));
        ORDER.confirmReceipt(order2, user);
        Order completed = ORDER.getCustomerOrder(user, order2);
        check("B26 确认收货写入完成时间",
                "COMPLETED".equals(completed.status()) && completed.completedAt() != null);

        BigDecimal oldPrice = ORDER.getCustomerOrder(user, order1).items().get(0).unitPrice();
        CATALOG.updateProduct(1001, p1, category, "b_test_changed", new BigDecimal("120.00"));
        BigDecimal historical = ORDER.getCustomerOrder(user, order1).items().get(0).unitPrice();
        check("B27 商品改价不影响历史成交价", historical.compareTo(oldPrice) == 0);

        List<Order> all = ORDER.listAllOrders(1001);
        check("B28 管理员可查全部订单且详情含明细",
                all.stream().anyMatch(x -> x.orderId() == order1)
                        && ORDER.getOrderDetail(1001, order1).items().size() == 1);
        reject("B29 管理员详情拒绝普通顾客", () -> ORDER.getOrderDetail(user, order1));
        reject("B30 取消不存在订单", () -> ORDER.cancelOrder(Long.MAX_VALUE, user));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Long> concurrentOrders = Collections.synchronizedList(new ArrayList<>());
        Callable<Boolean> buy = () -> {
            ready.countDown();
            go.await();
            try {
                concurrentOrders.add(ORDER.placeOrder(user, List.of(new OrderLine(lastStock, 1))));
                return true;
            } catch (BizException e) {
                return false;
            }
        };
        try {
            Future<Boolean> first = pool.submit(buy);
            Future<Boolean> second = pool.submit(buy);
            if (!ready.await(10, TimeUnit.SECONDS)) {
                throw new AssertionError("并发线程未就绪");
            }
            go.countDown();
            boolean one = first.get(20, TimeUnit.SECONDS);
            boolean two = second.get(20, TimeUnit.SECONDS);
            ORDERS.addAll(concurrentOrders);
            check("B31 并发下单不超卖", one != two && stock(c, lastStock) == 0
                    && countByProduct(c, lastStock) == 1);
        } finally {
            go.countDown();
            pool.shutdownNow();
            pool.awaitTermination(30, TimeUnit.SECONDS);
        }
    }

    private static long cartItem(long userId, long productId) {
        return CART.getCart(userId).items().stream()
                .filter(x -> x.productId() == productId).findFirst().orElseThrow().cartItemId();
    }

    private static int stock(Connection c, long productId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT quantity FROM stocks WHERE product_id=?")) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static long count(Connection c, String sql) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static long countByProduct(Connection c, long productId) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT COUNT(*) FROM order_items WHERE product_id=?")) {
            ps.setLong(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError(name);
        passed++;
        System.out.println("PASS " + name);
    }

    private static void reject(String name, Runnable action) {
        try {
            action.run();
        } catch (BizException e) {
            check(name, true);
            return;
        }
        throw new AssertionError(name + " 未被拒绝");
    }

    private static long insert(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
            try (ResultSet rs = ps.getGeneratedKeys()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    private static void update(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < args.length; i++) ps.setObject(i + 1, args[i]);
            ps.executeUpdate();
        }
    }

    private static void cleanup(Connection c) throws SQLException {
        for (long id : ORDERS) {
            update(c, "DELETE FROM order_items WHERE order_id=?", id);
            update(c, "DELETE FROM orders WHERE order_id=?", id);
        }
        for (long id : USERS) update(c, "DELETE FROM users WHERE user_id=?", id);
        for (long id : PRODUCTS) update(c, "DELETE FROM products WHERE product_id=?", id);
        if (category != 0) update(c, "DELETE FROM categories WHERE category_id=?", category);
        System.out.println("临时测试记录已清理（自增序号可能留空，原有数据未修改）。");
    }
}
