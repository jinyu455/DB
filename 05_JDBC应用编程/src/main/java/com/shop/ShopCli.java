package com.shop;

import com.shop.exception.BizException;
import com.shop.model.Cart;
import com.shop.model.CartItem;
import com.shop.model.Category;
import com.shop.model.Order;
import com.shop.model.OrderItem;
import com.shop.model.OrderLine;
import com.shop.model.Product;
import com.shop.model.ProductDetails;
import com.shop.model.SalesRow;
import com.shop.model.User;
import com.shop.service.CartService;
import com.shop.service.CatalogService;
import com.shop.service.OrderService;
import com.shop.service.SalesService;
import com.shop.service.UserService;
import java.io.BufferedReader;
import java.io.Console;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public final class ShopCli {
    private static final DateTimeFormatter SALES_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT);

    private final BufferedReader input;
    private final PrintWriter output;
    private final Console console;
    private final UserService users;
    private final CatalogService catalog;
    private final CartService carts;
    private final SalesService sales;
    private final OrderService orders;

    ShopCli(BufferedReader input, PrintWriter output, Console console, UserService users,
            CatalogService catalog, CartService carts, SalesService sales) {
        this(input, output, console, users, catalog, carts, sales, new OrderService());
    }

    ShopCli(BufferedReader input, PrintWriter output, Console console, UserService users,
            CatalogService catalog, CartService carts, SalesService sales, OrderService orders) {
        this.input = input;
        this.output = output;
        this.console = console;
        this.users = users;
        this.catalog = catalog;
        this.carts = carts;
        this.sales = sales;
        this.orders = orders;
    }

    public static void main(String[] args) throws IOException {
        Console console = System.console();
        PrintWriter output = console == null ? new PrintWriter(System.out, true) : console.writer();
        new ShopCli(new BufferedReader(new InputStreamReader(System.in)), output, console,
                new UserService(), new CatalogService(), new CartService(), new SalesService()).run();
    }

    void run() throws IOException {
        try {
            runMainMenu();
        } catch (EOFException endOfInput) {
            // 管道结束或终端关闭时，退出整个程序。
        }
    }

    private void runMainMenu() throws IOException {
        while (true) {
            int choice = choose("网上购物系统", List.of("登录", "注册"), "退出程序");
            switch (choice) {
                case 0 -> { return; }
                case 1 -> runAction(this::login);
                case 2 -> runAction(() -> createCustomer(null));
                default -> throw new IllegalStateException("入口菜单编号无效。");
            }
        }
    }

    private void login() throws IOException {
        String account = readLine("账号：").strip();
        char[] password = readPassword("密码：");
        User user;
        try {
            user = users.login(account, password);
        } finally {
            Arrays.fill(password, '\0');
        }
        if (user == null) {
            output.println("账号或密码错误。");
            return;
        }
        switch (user.role()) {
            case "ADMIN" -> showAdminMenu(user.userId());
            case "CUSTOMER" -> showCustomerMenu(user.userId());
            default -> throw new BizException("账号角色无效。");
        }
    }

    private void createCustomer(Long operatorUserId) throws IOException {
        String account = readName("账号", 50);
        char[] password = readConfirmedPassword(false);
        try {
            if (operatorUserId == null) {
                users.registerCustomer(account, password);
                output.println("注册成功，请登录。");
            } else {
                long userId = users.createUser(operatorUserId, account, password);
                output.printf("已创建顾客，用户编号 %d。%n", userId);
            }
        } finally {
            Arrays.fill(password, '\0');
        }
    }

    private void showCustomerMenu(long userId) throws IOException {
        showMenu("顾客主菜单", "退出登录",
                new MenuItem("商品浏览", this::showProductsMenu),
                new MenuItem("购物车", () -> showCartMenu(userId)),
                new MenuItem("我的订单", () -> showCustomerOrdersMenu(userId)));
    }

    private void showAdminMenu(long userId) throws IOException {
        showMenu("管理员主菜单", "退出登录",
                new MenuItem("用户管理", () -> showUsersMenu(userId)),
                new MenuItem("商品与库存管理", () -> showCatalogMenu(userId)),
                new MenuItem("订单管理", () -> showAdminOrdersMenu(userId)),
                new MenuItem("销售统计", () -> showMenu("销售统计", "返回上一级",
                        new MenuItem("按商品统计销量与销售额", this::showSales))));
    }

    private void showProductsMenu() throws IOException {
        showMenu("商品浏览", "返回上一级",
                new MenuItem("浏览在售商品", () -> printAvailableProducts(null)),
                new MenuItem("按分类查询", () -> {
                    printCategories();
                    printAvailableProducts(readId("分类编号："));
                }),
                new MenuItem("查看商品详情", () -> printProductDetails(
                        catalog.getAvailableProduct(readId("商品编号：")))));
    }

    private void showCartMenu(long userId) throws IOException {
        showMenu("购物车", "返回上一级",
                new MenuItem("查看购物车", () -> printCart(carts.getCart(userId))),
                new MenuItem("添加商品", () -> {
                    carts.addItem(userId, readId("商品编号："), readQuantity("添加数量（1–999）："));
                    output.println("已加入购物车。");
                }),
                new MenuItem("修改数量", () -> {
                    carts.updateQuantity(userId, readId("购物车明细编号："), readQuantity("新数量（1–999）："));
                    output.println("已更新购物车数量。");
                }),
                new MenuItem("移除商品", () -> {
                    carts.removeItem(userId, readId("购物车明细编号："));
                    output.println("已移除购物车条目。");
                }),
                new MenuItem("结算选中的商品", () -> checkoutCart(userId)));
    }

    private void showCustomerOrdersMenu(long userId) throws IOException {
        showMenu("我的订单", "返回上一级",
                new MenuItem("直接下单", () -> createOrder(userId)),
                new MenuItem("查看订单列表", () -> printOrders(orders.listCustomerOrders(userId))),
                new MenuItem("查看订单详情", () -> printOrder(
                        orders.getCustomerOrder(userId, readId("订单编号：")))),
                new MenuItem("取消订单", () -> {
                    long orderId = readId("订单编号：");
                    if (confirm("确认取消该订单？")) {
                        orders.cancelOrder(orderId, userId);
                        output.println("订单已取消，库存已恢复。");
                    }
                }),
                new MenuItem("确认收货", () -> {
                    long orderId = readId("订单编号：");
                    if (confirm("确认已收到该订单？")) {
                        orders.confirmReceipt(orderId, userId);
                        output.println("已确认收货，订单完成。");
                    }
                }));
    }

    private void showAdminOrdersMenu(long operatorUserId) throws IOException {
        showMenu("订单管理", "返回上一级",
                new MenuItem("查询订单", () -> printOrders(orders.listAllOrders(operatorUserId))),
                new MenuItem("查看订单详情", () -> printOrder(
                        orders.getOrderDetail(operatorUserId, readId("订单编号：")))),
                new MenuItem("发货", () -> {
                    long orderId = readId("订单编号：");
                    if (confirm("确认对该订单发货？")) {
                        orders.shipOrder(orderId, operatorUserId);
                        output.println("已发货。");
                    }
                }));
    }

    private void createOrder(long userId) throws IOException {
        List<OrderLine> lines = new ArrayList<>();
        while (true) {
            String text = readLine("商品编号（留空结束）：").strip();
            if (text.isEmpty()) {
                break;
            }
            lines.add(new OrderLine(parseId(text), readQuantity("购买数量（1–999）：")));
        }
        if (lines.isEmpty()) {
            throw new BizException("至少输入一种商品。");
        }
        long orderId = orders.placeOrder(userId, lines);
        output.printf("下单成功，订单编号 %d。%n", orderId);
    }

    private void checkoutCart(long userId) throws IOException {
        Cart cart = carts.getCart(userId);
        printCart(cart);
        if (cart.items().isEmpty()) {
            output.println("购物车为空，无法结算。");
            return;
        }
        String text = readLine("要结算的购物车明细编号（逗号分隔）：").strip();
        List<Long> ids = new ArrayList<>();
        for (String part : text.split(",")) {
            if (!part.isBlank()) {
                ids.add(parseId(part.strip()));
            }
        }
        if (ids.isEmpty()) {
            throw new BizException("请选择要结算的购物车条目。");
        }
        long orderId = orders.checkoutCart(userId, ids);
        output.printf("结算成功，订单编号 %d。%n", orderId);
    }

    private void printOrders(List<Order> orders) {
        if (orders.isEmpty()) {
            output.println("暂无订单。");
            return;
        }
        for (Order order : orders) {
            output.printf("订单 %d | 顾客 %d | %s | 总额 %s 元 | 下单 %s%n",
                    order.orderId(), order.userId(), orderStatus(order.status()),
                    order.totalAmount().toPlainString(), SALES_TIME.format(order.createdAt()));
        }
    }

    private void printOrder(Order order) {
        output.printf("订单 %d | 顾客 %d | %s | 总额 %s 元%n",
                order.orderId(), order.userId(), orderStatus(order.status()),
                order.totalAmount().toPlainString());
        output.printf("下单时间：%s%n", SALES_TIME.format(order.createdAt()));
        if (order.shippedAt() != null) {
            output.printf("发货时间：%s%n", SALES_TIME.format(order.shippedAt()));
        }
        if (order.completedAt() != null) {
            output.printf("完成时间：%s%n", SALES_TIME.format(order.completedAt()));
        }
        for (OrderItem item : order.items()) {
            output.printf("商品 %d %s | 数量 %d | 成交单价 %s 元 | 小计 %s 元%n",
                    item.productId(), item.productName(), item.quantity(),
                    item.unitPrice().toPlainString(), item.subtotal().toPlainString());
        }
    }

    private static String orderStatus(String status) {
        return switch (status) {
            case "PENDING" -> "待发货";
            case "SHIPPED" -> "已发货";
            case "COMPLETED" -> "已完成";
            case "CANCELLED" -> "已取消";
            default -> status;
        };
    }

    private void showUsersMenu(long operatorUserId) throws IOException {
        showMenu("用户管理", "返回上一级",
                new MenuItem("查询用户", () -> {
                    String inputId = readLine("用户编号（留空查询全部）：").strip();
                    if (inputId.isEmpty()) {
                        users.listUsers(operatorUserId).forEach(this::printUser);
                    } else {
                        printUser(users.getUser(operatorUserId, parseId(inputId)));
                    }
                }),
                new MenuItem("创建顾客账号", () -> createCustomer(operatorUserId)),
                new MenuItem("修改用户资料", () -> updateUser(operatorUserId)),
                new MenuItem("删除用户", () -> {
                    long userId = readId("顾客编号：");
                    if (confirm("确认删除该顾客及其购物车？")) {
                        users.deleteUser(operatorUserId, userId);
                        output.println("已删除顾客。");
                    }
                }));
    }

    private void updateUser(long operatorUserId) throws IOException {
        long userId = readId("顾客编号：");
        String account = readName("新账号", 50);
        char[] password = readConfirmedPassword(true);
        try {
            users.updateUser(operatorUserId, userId, account, password);
            output.println("已更新顾客资料。");
        } finally {
            if (password != null) {
                Arrays.fill(password, '\0');
            }
        }
    }

    private void showCatalogMenu(long operatorUserId) throws IOException {
        showMenu("商品与库存管理", "返回上一级",
                new MenuItem("查询分类", this::printCategories),
                new MenuItem("新增分类", () -> {
                    long id = catalog.createCategory(operatorUserId, readName("分类名称", 50));
                    output.printf("已新增分类，编号 %d。%n", id);
                }),
                new MenuItem("修改分类", () -> {
                    catalog.updateCategory(operatorUserId, readId("分类编号："), readName("新分类名称", 50));
                    output.println("已更新分类。");
                }),
                new MenuItem("删除分类", () -> {
                    long id = readId("分类编号：");
                    if (confirm("确认删除该分类？")) {
                        catalog.deleteCategory(operatorUserId, id);
                        output.println("已删除分类。");
                    }
                }),
                new MenuItem("查询商品", () -> queryAdminProducts(operatorUserId)),
                new MenuItem("新增商品", () -> saveProduct(operatorUserId, null)),
                new MenuItem("修改商品", () -> saveProduct(operatorUserId, readId("商品编号："))),
                new MenuItem("商品上下架", () -> changeProductStatus(operatorUserId)),
                new MenuItem("调整库存", () -> adjustStock(operatorUserId)));
    }

    private void queryAdminProducts(long userId) throws IOException {
        String inputId = readLine("商品编号（留空查询全部）：").strip();
        if (!inputId.isEmpty()) {
            printProductDetails(catalog.getProduct(userId, parseId(inputId)));
            return;
        }
        List<ProductDetails> products = catalog.listProducts(userId);
        if (products.isEmpty()) {
            output.println("暂无商品。");
        }
        products.forEach(this::printProductDetails);
    }

    private void saveProduct(long operatorUserId, Long productId) throws IOException {
        printCategories();
        long categoryId = readId("分类编号：");
        String name = readName("商品名称", 100);
        BigDecimal price = readPrice();
        if (productId == null) {
            long id = catalog.createProduct(operatorUserId, categoryId, name, price);
            output.printf("已新增商品，编号 %d，初始库存 0 件。%n", id);
        } else {
            catalog.updateProduct(operatorUserId, productId, categoryId, name, price);
            output.println("已更新商品。");
        }
    }

    private void changeProductStatus(long operatorUserId) throws IOException {
        long productId = readId("商品编号：");
        int choice = choose("选择商品状态", List.of("上架", "下架"), "返回上一级");
        if (choice != 0) {
            catalog.changeProductStatus(operatorUserId, productId, choice == 1 ? "ON_SALE" : "OFF_SHELF");
            output.println("已更新商品状态。");
        }
    }

    private void adjustStock(long operatorUserId) throws IOException {
        long productId = readId("商品编号：");
        int delta = readInt("库存增量（正数补库，负数减库）：");
        if (delta == 0) {
            throw new BizException("库存增量不能为 0。");
        }
        catalog.adjustStock(operatorUserId, productId, delta);
        output.println("已调整库存。");
    }

    private void showSales() throws IOException {
        LocalDateTime from = readDateTime("开始时间（yyyy-MM-dd HH:mm，含）：");
        LocalDateTime to = readDateTime("结束时间（yyyy-MM-dd HH:mm，不含）：");
        List<SalesRow> rows = sales.reportProductSales(from, to);
        if (rows.isEmpty()) {
            output.println("此时间范围内暂无销售记录。");
        }
        for (SalesRow row : rows) {
            output.printf("商品 %d | %s | 销量 %d 件 | 销售额 %s 元%n", row.productId(),
                    row.productName(), row.soldQty(), row.salesAmount().toPlainString());
        }
    }

    private void printCategories() {
        List<Category> categories = catalog.listCategories();
        if (categories.isEmpty()) {
            output.println("暂无分类。");
        }
        for (Category category : categories) {
            output.printf("分类 %d | %s%n", category.categoryId(), category.name());
        }
    }

    private void printAvailableProducts(Long categoryId) {
        List<Product> products = catalog.listAvailableProducts(categoryId);
        if (products.isEmpty()) {
            output.println("没有符合条件的在售商品。");
        }
        for (Product product : products) {
            output.printf("商品 %d | %s | 分类编号 %d | %s 元%n",
                    product.productId(), product.name(), product.categoryId(), product.price().toPlainString());
        }
    }

    private void printProductDetails(ProductDetails details) {
        Product product = details.product();
        String stock = details.stockQuantity() == 0 ? "0 件（缺货）" : details.stockQuantity() + " 件";
        output.printf("商品 %d | %s | 分类 %s (%d) | %s 元 | %s | 库存 %s%n",
                product.productId(), product.name(), details.categoryName(), product.categoryId(),
                product.price().toPlainString(), productStatus(product.status()), stock);
    }

    private void printUser(User user) {
        output.printf("用户 %d | %s | %s%n", user.userId(), user.account(),
                "ADMIN".equals(user.role()) ? "管理员" : "顾客");
    }

    private void printCart(Cart cart) {
        if (cart.items().isEmpty()) {
            output.println("购物车为空。");
            return;
        }
        for (CartItem item : cart.items()) {
            output.printf("明细 %d | 商品 %d %s | 数量 %d | 单价 %s 元 | 小计 %s 元 | %s | 库存 %d 件%n",
                    item.cartItemId(), item.productId(), item.productName(), item.quantity(),
                    item.price().toPlainString(), item.subtotal().toPlainString(),
                    productStatus(item.status()), item.stockQuantity());
        }
    }

    private static String productStatus(String status) {
        return "ON_SALE".equals(status) ? "在售" : "下架";
    }

    private void showMenu(String title, String backLabel, MenuItem... items) throws IOException {
        List<String> labels = Arrays.stream(items).map(MenuItem::label).toList();
        while (true) {
            int choice = choose(title, labels, backLabel);
            if (choice == 0) {
                return;
            }
            runAction(items[choice - 1].action());
        }
    }

    private void runAction(Action action) throws IOException {
        try {
            action.run();
        } catch (BizException | IllegalStateException e) {
            output.println(e.getMessage());
        }
    }

    private int choose(String title, List<String> options, String exitLabel) throws IOException {
        while (true) {
            output.println();
            output.println(title);
            for (int i = 0; i < options.size(); i++) {
                output.printf("%d. %s%n", i + 1, options.get(i));
            }
            output.printf("0. %s%n", exitLabel);

            String line = readLine("请选择：");
            try {
                int choice = Integer.parseInt(line.strip());
                if (choice >= 0 && choice <= options.size()) {
                    return choice;
                }
            } catch (NumberFormatException ignored) {
                // 无效输入统一提示。
            }
            output.println("请输入菜单中的编号。");
        }
    }

    private String readName(String label, int maxLength) throws IOException {
        String text = readLine(label + "：").strip();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > maxLength) {
            throw new BizException(label + "长度必须为 1–" + maxLength + " 个字符。");
        }
        return text;
    }

    private long readId(String prompt) throws IOException {
        return parseId(readLine(prompt).strip());
    }

    private static long parseId(String text) {
        try {
            long id = Long.parseLong(text);
            if (id > 0) {
                return id;
            }
        } catch (NumberFormatException ignored) {
            // 编号越界与非数字输入使用同一提示。
        }
        throw new BizException("编号必须为正整数。");
    }

    private int readInt(String prompt) throws IOException {
        try {
            return Integer.parseInt(readLine(prompt).strip());
        } catch (NumberFormatException e) {
            throw new BizException("请输入有效的整数。");
        }
    }

    private int readQuantity(String prompt) throws IOException {
        int quantity = readInt(prompt);
        if (quantity < 1 || quantity > 999) {
            throw new BizException("选购数量必须为 1–999 的整数。");
        }
        return quantity;
    }

    private BigDecimal readPrice() throws IOException {
        String text = readLine("售价（元）：").strip();
        if (!text.matches("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")) {
            throw new BizException("请输入有效的十进制金额。");
        }
        return new BigDecimal(text);
    }

    private LocalDateTime readDateTime(String prompt) throws IOException {
        try {
            return LocalDateTime.parse(readLine(prompt).strip(), SALES_TIME);
        } catch (DateTimeParseException e) {
            throw new BizException("日期时间格式应为 yyyy-MM-dd HH:mm。");
        }
    }

    private boolean confirm(String prompt) throws IOException {
        return "y".equalsIgnoreCase(readLine(prompt + " [y/N]：").strip());
    }

    private char[] readConfirmedPassword(boolean optional) throws IOException {
        while (true) {
            char[] password = readPassword(optional ? "新密码（留空保留原密码）：" : "密码：");
            boolean accepted = false;
            try {
                if (optional && password.length == 0) {
                    return null;
                }
                int length = Character.codePointCount(password, 0, password.length);
                if (length < 6 || length > 32) {
                    output.println("密码长度必须为 6–32 个字符，请重新输入。");
                    continue;
                }
                char[] confirmation = readPassword("确认密码：");
                try {
                    accepted = Arrays.equals(password, confirmation);
                } finally {
                    Arrays.fill(confirmation, '\0');
                }
                if (accepted) {
                    return password;
                }
                output.println("两次密码不一致，请重新输入。");
            } finally {
                if (!accepted) {
                    Arrays.fill(password, '\0');
                }
            }
        }
    }

    private String readLine(String prompt) throws IOException {
        String line;
        if (console != null) {
            line = console.readLine("%s", prompt);
        } else {
            output.print(prompt);
            output.flush();
            line = input.readLine();
        }
        if (line == null) {
            throw new EOFException();
        }
        return line;
    }

    private char[] readPassword(String prompt) throws IOException {
        if (console == null) {
            return readLine(prompt).toCharArray();
        }
        char[] password = console.readPassword("%s", prompt);
        if (password == null) {
            throw new EOFException();
        }
        return password;
    }

    private record MenuItem(String label, Action action) {
    }

    @FunctionalInterface
    private interface Action {
        void run() throws IOException;
    }
}
