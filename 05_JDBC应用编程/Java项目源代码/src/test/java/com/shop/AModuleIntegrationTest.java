package com.shop;

import com.shop.dao.CatalogDAO;
import com.shop.dao.UserDAO;
import com.shop.exception.BizException;
import com.shop.model.ProductDetails;
import com.shop.model.User;
import com.shop.service.CartService;
import com.shop.service.CatalogService;
import com.shop.service.SalesService;
import com.shop.service.UserService;
import com.shop.util.DBUtil;
import com.shop.util.PasswordUtil;
import java.io.BufferedReader;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class AModuleIntegrationTest {
    private static final long ADMIN = 1001;
    private static final BigDecimal PRICE = new BigDecimal("12.345");
    private static final String PASSWORD = "sample123";
    private static final String RESET_PASSWORD = "newSample456";
    private static final String PREFIX = "a_test_" + UUID.randomUUID().toString().substring(0, 8);
    private static final UserService USERS = new UserService();
    private static final CatalogService CATALOG = new CatalogService();
    private static final CartService CARTS = new CartService();
    private static final SalesService SALES = new SalesService();
    private static int passed;

    public static void main(String[] args) throws Exception {
        passwordChecks();
        if (args.length == 0 || !"--offline".equals(args[0])) {
            try (Connection connection = DBUtil.getConnection()) {
                check("shopping".equals(connection.getCatalog()), "测试连接指向 shopping");
            }
            try {
                jdbcChecks();
            } finally {
                cleanup();
            }
        }
        System.out.printf("TOTAL PASS: %d%n", passed);
    }

    private static void passwordChecks() throws Exception {
        String sample = "pbkdf2-sha256$600000$273c4f7adc40315ecb49c6ffd26617de$"
                + "73d33797dd3c5b5b97bca71d355913da0c7f987d91a92b5a4da5ef3658cc8128";
        check(PasswordUtil.matches("customer123".toCharArray(), sample), "匹配初始化 PBKDF2 哈希");
        char[] password = "测试password".toCharArray();
        try {
            String first = PasswordUtil.hash(password);
            String second = PasswordUtil.hash(password);
            check(first.length() == 118 && !first.equals(second)
                    && PasswordUtil.matches(password, first), "随机盐和 Unicode 密码");
            check(!PasswordUtil.matches("wrong".toCharArray(), first)
                    && !PasswordUtil.matches(password, first.replace("$600000$", "$1$"))
                    && !PasswordUtil.matches(password, first.substring(0, 117) + "!"),
                    "拒绝错误密码、迭代数及无效哈希");
        } finally {
            Arrays.fill(password, '\0');
        }
        String output = cli("x", "2", PREFIX + "_offline", PASSWORD, RESET_PASSWORD, "");
        check(output.contains("请输入菜单中的编号") && output.contains("两次密码不一致"),
                "CLI 无效菜单、密码确认及 EOF");
    }

    private static void jdbcChecks() throws Exception {
        check("ADMIN".equals(login("admin", "admin123").role())
                && "CUSTOMER".equals(login("ALICE", "customer123").role()), "演示账号与大小写登录");
        String failed = cli("1", "alice", "wrongPassword", "1", PREFIX + "_missing", PASSWORD, "0");
        check(failed.split("账号或密码错误", -1).length == 3, "登录失败提示一致");

        String account = PREFIX + "_user";
        String customer = cli("2", account, PASSWORD, RESET_PASSWORD, PASSWORD, PASSWORD,
                "1", account, PASSWORD, "2", "1", "0", "0", "0");
        User registered = login(account, PASSWORD);
        check(registered != null && customer.contains("注册成功") && customer.contains("顾客主菜单")
                && customer.contains("购物车为空"), "通过 CLI 注册、登录、查看空购物车并注销");
        check(count("SELECT COUNT(*) FROM carts WHERE user_id = ?", registered.userId()) == 1,
                "顾客注册创建唯一购物车");
        expectBiz("账号已存在", () -> register(PREFIX.toUpperCase(Locale.ROOT) + "_USER", PASSWORD));
        expectBiz("账号长度", () -> register("x".repeat(51), PASSWORD));
        expectBiz("密码长度", () -> register(PREFIX + "_short", "12345"));
        expectBiz("管理员权限", () -> USERS.listUsers(registered.userId()));
        expectBiz("管理员权限", () -> CATALOG.createCategory(registered.userId(), PREFIX + "_forbidden"));

        String resetAccount = PREFIX + "_renamed";
        String admin = cli("1", "admin", "admin123", "1", "3", Long.toString(registered.userId()),
                resetAccount, RESET_PASSWORD, RESET_PASSWORD, "1", Long.toString(registered.userId()),
                "0", "0", "0");
        check(admin.contains("管理员主菜单") && admin.contains("已更新顾客资料")
                && admin.contains(resetAccount) && login(account, PASSWORD) == null
                && login(resetAccount, PASSWORD) == null && login(resetAccount, RESET_PASSWORD) != null,
                "管理员 CLI 修改账号并重置密码");

        legacyAndRollbackChecks();

        long empty = CATALOG.createCategory(ADMIN, PREFIX + "_empty");
        CATALOG.updateCategory(ADMIN, empty, PREFIX + "_empty_renamed");
        check(CATALOG.listCategories().stream().anyMatch(c ->
                c.categoryId() == empty && c.name().endsWith("_empty_renamed")), "修改和查询临时分类");
        CATALOG.deleteCategory(ADMIN, empty);
        check(CATALOG.listCategories().stream().noneMatch(c -> c.categoryId() == empty), "删除空分类");
        long category = CATALOG.createCategory(ADMIN, PREFIX + "_category");
        expectBiz("已存在", () -> CATALOG.createCategory(ADMIN, PREFIX + "_category"));

        String product = PREFIX + "_product";
        long productId = CATALOG.createProduct(ADMIN, category, product, PRICE);
        ProductDetails details = CATALOG.getAvailableProduct(productId);
        check(details.stockQuantity() == 0 && details.product().price().equals(new BigDecimal("12.35"))
                && details.categoryName().equals(PREFIX + "_category"), "新增商品建零库存并联表读取");
        expectBiz("同名", () -> CATALOG.createProduct(ADMIN, category, product, PRICE));
        expectBiz("仍有商品", () -> CATALOG.deleteCategory(ADMIN, category));
        expectBiz("售价", () -> CATALOG.updateProduct(ADMIN, productId, category, product, BigDecimal.valueOf(-1)));
        expectBiz("售价", () -> CATALOG.updateProduct(ADMIN, productId, category, product, BigDecimal.valueOf(100000)));
        var filtered = CATALOG.listAvailableProducts(category);
        check(CATALOG.listAvailableProducts(null).stream().noneMatch(p -> p.productId() == 3009)
                && filtered.size() == 1 && filtered.get(0).productId() == productId
                && CATALOG.getAvailableProduct(3010).stockQuantity() == 0
                && CATALOG.getProduct(ADMIN, 3009).product().status().equals("OFF_SHELF"),
                "顾客在售列表、分类筛选、零库存与管理员下架商品详情");
        CATALOG.changeProductStatus(ADMIN, productId, "OFF_SHELF");
        expectBiz("已下架", () -> CATALOG.getAvailableProduct(productId));
        CATALOG.changeProductStatus(ADMIN, productId, "ON_SALE");
        expectBiz("管理员权限", () -> CATALOG.adjustStock(registered.userId(), productId, 1));

        String id = Long.toString(productId);
        String products = cli("1", resetAccount, RESET_PASSWORD, "1", "2", Long.toString(category), "3",
                id, "3", "3009", "0", "0", "0");
        check(products.contains("商品 " + productId) && products.contains("库存 0 件（缺货）")
                && products.contains("商品不存在或已下架"), "顾客 CLI 分类筛选、缺货详情和下架过滤");
        String catalogOutput = cli("1", "admin", "admin123", "2", "9", id, "4", "5", id, "0", "0", "0");
        check(catalogOutput.contains("已调整库存") && catalogOutput.contains("库存 4 件"),
                "管理员 CLI 补库存并查询商品");
        CATALOG.adjustStock(ADMIN, productId, -3);
        expectBiz("调整后的库存", () -> CATALOG.adjustStock(ADMIN, productId, -2));
        expectBiz("调整后的库存", () -> CATALOG.adjustStock(ADMIN, productId, 1_000_000));
        check(CATALOG.getAvailableProduct(productId).stockQuantity() == 1, "库存超界后保持原值");
        concurrentStockCheck(productId);

        String purchaseAccount = PREFIX + "_buy";
        register(purchaseAccount, PASSWORD);
        User buyer = login(purchaseAccount, PASSWORD);
        CATALOG.adjustStock(ADMIN, productId, 2);
        String productActions = cli("1", purchaseAccount, PASSWORD, "1", "4", id, "1", "5", id, "1",
                "0", "3", "1", "0", "0", "0");
        check(productActions.contains("4. 加入购物车") && productActions.contains("5. 直接购买")
                        && productActions.contains("已加入购物车") && productActions.contains("下单成功")
                        && CARTS.getCart(buyer.userId()).items().size() == 1
                        && count("SELECT COUNT(*) FROM orders WHERE user_id = ?", buyer.userId()) == 1,
                "顾客 CLI 在商品浏览中加购和直接购买");
        check(productActions.contains("1. 查看订单列表") && productActions.contains("4. 确认收货")
                        && !productActions.contains("直接下单"),
                "我的订单仅保留订单查询和状态操作");

        String cartOutput = cli("1", resetAccount, RESET_PASSWORD, "2", "2", id, "2", "1", "0", "0", "0");
        var item = CARTS.getCart(registered.userId()).items().get(0);
        check(cartOutput.contains("已加入购物车") && cartOutput.contains("明细 " + item.cartItemId())
                && cartOutput.contains("商品 " + productId), "顾客 CLI 加购和显示双编号");
        String cartItemId = Long.toString(item.cartItemId());
        String cartChanges = cli("1", resetAccount, RESET_PASSWORD, "2", "3", cartItemId, "3", "1",
                "4", cartItemId, "1", "0", "0", "0");
        check(cartChanges.contains("已更新购物车数量") && cartChanges.contains("数量 3")
                && cartChanges.contains("已移除购物车条目") && cartChanges.contains("购物车为空"),
                "顾客 CLI 修改及移除购物车明细");

        CARTS.addItem(registered.userId(), productId, 1);
        var cart = CARTS.getCart(registered.userId());
        USERS.deleteUser(ADMIN, registered.userId());
        check(count("SELECT COUNT(*) FROM carts WHERE cart_id = ?", cart.cartId()) == 0
                && count("SELECT COUNT(*) FROM cart_items WHERE cart_id = ?", cart.cartId()) == 0,
                "删除无历史订单的顾客并级联清理购物车");
        salesAndHistoryChecks(category, productId, product);
    }

    private static void legacyAndRollbackChecks() throws Exception {
        String legacy = PREFIX + "_legacy";
        String hash = "sha256:" + HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(PASSWORD.getBytes(StandardCharsets.UTF_8)));
        execute("INSERT INTO users (account, password_hash, role) VALUES (?, ?, 'CUSTOMER')", legacy, hash);
        check(login(legacy, "wrongPassword") == null
                && hash.equals(passwordHash(legacy)), "旧哈希在登录失败时保持原值");
        check(login(legacy, PASSWORD) != null
                && passwordHash(legacy).startsWith("pbkdf2-sha256$600000$"), "旧哈希登录后原位升级");

        var failingUser = new UserService(new UserDAO() {
            @Override
            public void createCustomerCart(Connection connection, long userId) throws SQLException {
                super.createCustomerCart(connection, userId);
                throw new SQLException("测试注入失败");
            }
        });
        var failingCatalog = new CatalogService(new CatalogDAO() {
            @Override
            public void insertStock(Connection connection, long productId) throws SQLException {
                super.insertStock(connection, productId);
                throw new SQLException("测试注入失败");
            }
        });
        long category = CATALOG.createCategory(ADMIN, PREFIX + "_rollback_category");
        expectBiz("创建顾客账号失败", () -> failingUser.registerCustomer(PREFIX + "_rollback", PASSWORD.toCharArray()));
        check(count("SELECT COUNT(*) FROM users WHERE account = ?", PREFIX + "_rollback") == 0,
                "建车后失败时用户与购物车事务回滚");
        expectBiz("新增商品失败", () -> failingCatalog.createProduct(ADMIN, category, PREFIX + "_rollback", PRICE));
        check(count("SELECT COUNT(*) FROM products WHERE category_id = ?", category) == 0,
                "建库存后失败时商品与库存事务回滚");
    }

    private static void concurrentStockCheck(long productId) throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        try {
            var start = new CountDownLatch(1);
            var first = executor.submit(() -> debitOne(start, productId));
            var second = executor.submit(() -> debitOne(start, productId));
            start.countDown();
            check(first.get(10, TimeUnit.SECONDS) != second.get(10, TimeUnit.SECONDS)
                    && CATALOG.getAvailableProduct(productId).stockQuantity() == 0,
                    "库存 1 件并发扣减时恰好一次成功");
        } finally {
            executor.shutdownNow();
        }
    }

    private static boolean debitOne(CountDownLatch start, long productId) throws InterruptedException {
        start.await();
        try {
            CATALOG.adjustStock(ADMIN, productId, -1);
            return true;
        } catch (BizException e) {
            if (!e.getMessage().contains("调整后的库存")) {
                throw e;
            }
            return false;
        }
    }

    private static void salesAndHistoryChecks(long category, long productId, String product) throws Exception {
        char[] password = PASSWORD.toCharArray();
        long userId;
        try {
            userId = USERS.createUser(ADMIN, PREFIX + "_history", password);
        } finally {
            Arrays.fill(password, '\0');
        }
        LocalDateTime from = LocalDateTime.parse("2031-01-01T00:00:00");
        LocalDateTime to = from.plusDays(1);
        long orderId = execute("""
                INSERT INTO orders (user_id, status, total_amount, created_at, shipped_at, completed_at)
                VALUES (?, 'COMPLETED', 10.00, ?, ?, ?)
                """, userId, from, from, from);
        execute("INSERT INTO order_items (order_id, product_id, quantity, unit_price) VALUES (?, ?, 2, 5.00)",
                orderId, productId);
        expectBiz("历史订单", () -> USERS.deleteUser(ADMIN, userId));
        check(count("SELECT COUNT(*) FROM orders WHERE order_id = ?", orderId) == 1
                && USERS.getUser(ADMIN, userId).userId() == userId, "有历史订单的顾客及订单仍保留");
        CATALOG.updateProduct(ADMIN, productId, category, product, new BigDecimal("99999.99"));
        check(SALES.reportProductSales(from, to).stream().anyMatch(row ->
                        row.productId() == productId && row.soldQty() == 2
                                && row.salesAmount().compareTo(new BigDecimal("10.00")) == 0)
                        && SALES.reportProductSales(from.minusDays(1), from).stream().noneMatch(row ->
                        row.productId() == productId),
                "改价后仍按成交价统计，且时间区间左闭右开");
        check(cli("1", "admin", "admin123", "4", "1", "2031-01-01 00:00", "2031-01-02 00:00",
                "0", "0", "0").contains("销售额 10.00 元"), "管理员 CLI 查询销售统计");
    }

    private static String cli(String... lines) throws Exception {
        StringWriter output = new StringWriter();
        new ShopCli(new BufferedReader(new StringReader(String.join("\n", lines) + "\n")),
                new PrintWriter(output, true), null, USERS, CATALOG, CARTS, SALES).run();
        return output.toString();
    }

    private static void register(String account, String raw) {
        char[] password = raw.toCharArray();
        try {
            USERS.registerCustomer(account, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static User login(String account, String raw) {
        char[] password = raw.toCharArray();
        try {
            return USERS.login(account, password);
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private static String passwordHash(String account) throws SQLException {
        try (Connection connection = DBUtil.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT password_hash FROM users WHERE account = ?")) {
            statement.setString(1, account);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    private static long count(String sql, Object value) throws SQLException {
        try (Connection connection = DBUtil.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, value);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }

    private static long execute(String sql, Object... values) throws SQLException {
        try (Connection connection = DBUtil.getConnection();
             PreparedStatement statement = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS)) {
            for (int i = 0; i < values.length; i++) {
                statement.setObject(i + 1, values[i]);
            }
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    private static void cleanup() throws SQLException {
        // 用唯一前缀界定本次测试数据，库中的演示数据可继续用于联调。
        String testPrefix = PREFIX.replace("_", "=_") + "=_%";
        execute("""
                DELETE oi FROM order_items oi JOIN orders o ON o.order_id = oi.order_id
                JOIN users u ON u.user_id = o.user_id WHERE u.account LIKE ? ESCAPE '='
                """, testPrefix);
        execute("""
                DELETE o FROM orders o JOIN users u ON u.user_id = o.user_id WHERE u.account LIKE ? ESCAPE '='
                """, testPrefix);
        execute("DELETE FROM users WHERE account LIKE ? ESCAPE '='", testPrefix);
        execute("DELETE FROM products WHERE name LIKE ? ESCAPE '='", testPrefix);
        execute("DELETE FROM categories WHERE name LIKE ? ESCAPE '='", testPrefix);
        System.out.println("已清理本轮临时记录。");
    }

    private static void expectBiz(String message, Runnable action) {
        try {
            action.run();
        } catch (BizException e) {
            check(e.getMessage().contains(message), "业务提示 " + message);
            return;
        }
        throw new AssertionError("预期业务异常：" + message);
    }

    private static void check(boolean condition, String label) {
        if (!condition) {
            throw new AssertionError(label);
        }
        System.out.println("PASS " + label);
        passed++;
    }
}
