package com.shop.service;

import com.shop.dao.CartDAO;
import com.shop.dao.OrderDAO;
import com.shop.dao.OrderDAO.ProductSnapshot;
import com.shop.dao.UserDAO;
import com.shop.exception.BizException;
import com.shop.model.Cart;
import com.shop.model.CartItem;
import com.shop.model.Order;
import com.shop.model.OrderItem;
import com.shop.model.OrderLine;
import com.shop.model.User;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** 订单业务：下单、购物车结算、查询、取消与状态流转。 */
public class OrderService {
    private static final int MAX_LINES = 100;
    private static final int MAX_QUANTITY = 999;
    private static final BigDecimal MAX_TOTAL = new BigDecimal("9999999999.99");

    private final OrderDAO orders;
    private final CartDAO carts;
    private final UserDAO users;

    public OrderService() {
        this(new OrderDAO(), new CartDAO(), new UserDAO());
    }

    public OrderService(OrderDAO orders, CartDAO carts, UserDAO users) {
        this.orders = orders;
        this.carts = carts;
        this.users = users;
    }

    public long placeOrder(long userId, List<OrderLine> lines) {
        List<OrderLine> normalized = normalize(lines);
        return JdbcService.write("下单失败，请稍后重试。", connection -> {
            requireCustomer(connection, userId);
            List<OrderLine> sorted = normalized.stream()
                    .sorted(Comparator.comparingLong(OrderLine::productId)).toList();
            Map<Long, ProductSnapshot> products = lockProducts(connection, sorted);
            BigDecimal total = total(sorted, products);
            deductStock(connection, sorted, products);
            long orderId = orders.insertOrder(connection, userId, total);
            orders.insertItems(connection, orderId, toItems(sorted, products));
            return orderId;
        });
    }

    public long checkoutCart(long userId, List<Long> cartItemIds) {
        if (cartItemIds == null || cartItemIds.isEmpty()) {
            throw new BizException("请选择要结算的购物车条目。");
        }
        LinkedHashSet<Long> selectedIds = new LinkedHashSet<>();
        for (Long id : cartItemIds) {
            if (id == null || id <= 0) {
                throw new BizException("购物车明细编号必须为正整数。");
            }
            selectedIds.add(id);
        }
        return JdbcService.write("结算失败，请稍后重试。", connection -> {
            requireCustomer(connection, userId);
            Cart cart = carts.findCart(connection, userId, true);
            Map<Long, CartItem> available = new LinkedHashMap<>();
            for (CartItem item : carts.listItems(connection, cart.cartId())) {
                available.put(item.cartItemId(), item);
            }

            List<CartItem> selected = new ArrayList<>();
            for (Long id : selectedIds) {
                CartItem item = available.get(id);
                if (item == null) {
                    throw new BizException("购物车条目不存在或不属于当前顾客。");
                }
                checkQuantity(item.quantity(), "购物车数量");
                selected.add(item);
            }
            selected.sort(Comparator.comparingLong(CartItem::productId));
            if (selected.size() > MAX_LINES) {
                throw new BizException("单笔订单明细不能超过100行。");
            }

            List<OrderLine> lines = selected.stream()
                    .map(item -> new OrderLine(item.productId(), item.quantity())).toList();
            Map<Long, ProductSnapshot> products = lockProducts(connection, lines);
            BigDecimal total = total(lines, products);
            deductStock(connection, lines, products);
            long orderId = orders.insertOrder(connection, userId, total);
            orders.insertItems(connection, orderId, toItems(lines, products));
            for (CartItem item : selected) {
                carts.removeItem(connection, cart.cartId(), item.cartItemId());
            }
            return orderId;
        });
    }

    public List<Order> listCustomerOrders(long userId) {
        return JdbcService.read("查询订单失败，请稍后重试。", connection -> {
            requireCustomer(connection, userId);
            return orders.listByUser(connection, userId);
        });
    }

    public Order getCustomerOrder(long userId, long orderId) {
        positiveId(orderId);
        return JdbcService.read("查询订单失败，请稍后重试。", connection -> {
            requireCustomer(connection, userId);
            Order order = orders.findOrder(connection, orderId, true);
            if (order == null || order.userId() != userId) {
                throw new BizException("订单不存在或不属于当前用户。");
            }
            return order;
        });
    }

    public List<Order> listAllOrders(long operatorUserId) {
        return JdbcService.read("查询订单失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            return orders.listAll(connection);
        });
    }

    public Order getOrderDetail(long operatorUserId, long orderId) {
        positiveId(orderId);
        return JdbcService.read("查询订单失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            Order order = orders.findOrder(connection, orderId, true);
            if (order == null) {
                throw new BizException("订单不存在。");
            }
            return order;
        });
    }

    public void cancelOrder(long orderId, long userId) {
        positiveId(orderId);
        positiveId(userId);
        JdbcService.write("取消订单失败，请稍后重试。", connection -> {
            requireCustomer(connection, userId);
            if (orders.cancel(connection, orderId, userId) != 1) {
                throw new BizException("订单不存在、非本人或当前状态不可取消。");
            }
            List<OrderItem> items = orders.listItems(connection, orderId).stream()
                    .sorted(Comparator.comparingLong(OrderItem::productId)).toList();
            for (OrderItem item : items) {
                if (orders.restoreStock(connection, item.productId(), item.quantity()) != 1) {
                    throw new BizException("商品库存记录缺失，取消失败。");
                }
            }
            return null;
        });
    }

    public void shipOrder(long orderId, long operatorUserId) {
        positiveId(orderId);
        positiveId(operatorUserId);
        JdbcService.write("发货失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            if (orders.ship(connection, orderId) != 1) {
                throw new BizException("订单不存在或当前状态不可发货。");
            }
            return null;
        });
    }

    public void confirmReceipt(long orderId, long userId) {
        positiveId(orderId);
        positiveId(userId);
        JdbcService.write("确认收货失败，请稍后重试。", connection -> {
            requireCustomer(connection, userId);
            if (orders.confirm(connection, orderId, userId) != 1) {
                throw new BizException("订单不存在、非本人或当前状态不可确认收货。");
            }
            return null;
        });
    }

    private static List<OrderLine> normalize(List<OrderLine> lines) {
        if (lines == null || lines.isEmpty()) {
            throw new BizException("订单至少需要一条商品明细。");
        }
        Map<Long, Integer> merged = new LinkedHashMap<>();
        for (OrderLine line : lines) {
            if (line == null) {
                throw new BizException("订单明细不能为空。");
            }
            positiveId(line.productId());
            checkQuantity(line.quantity(), "购买数量");
            int quantity = merged.getOrDefault(line.productId(), 0) + line.quantity();
            if (quantity > MAX_QUANTITY) {
                throw new BizException("同一商品累计购买数量不能超过999。");
            }
            merged.put(line.productId(), quantity);
        }
        if (merged.size() > MAX_LINES) {
            throw new BizException("单笔订单明细不能超过100行。");
        }
        return merged.entrySet().stream()
                .map(entry -> new OrderLine(entry.getKey(), entry.getValue())).toList();
    }

    private Map<Long, ProductSnapshot> lockProducts(Connection connection, List<OrderLine> lines)
            throws SQLException {
        Map<Long, ProductSnapshot> products = new LinkedHashMap<>();
        for (OrderLine line : lines) {
            ProductSnapshot product = orders.lockProduct(connection, line.productId());
            if (product == null) {
                throw new BizException("商品不存在。");
            }
            if (!"ON_SALE".equals(product.status())) {
                throw new BizException("商品「" + product.name() + "」已下架。");
            }
            products.put(product.productId(), product);
        }
        return products;
    }

    private static BigDecimal total(List<OrderLine> lines, Map<Long, ProductSnapshot> products) {
        BigDecimal total = BigDecimal.ZERO;
        for (OrderLine line : lines) {
            ProductSnapshot product = products.get(line.productId());
            total = total.add(product.price().multiply(BigDecimal.valueOf(line.quantity())));
        }
        if (total.compareTo(MAX_TOTAL) > 0) {
            throw new BizException("订单总额超过系统上限。");
        }
        return total;
    }

    private void deductStock(Connection connection, List<OrderLine> lines,
                             Map<Long, ProductSnapshot> products) throws SQLException {
        for (OrderLine line : lines) {
            if (orders.deductStock(connection, line.productId(), line.quantity()) != 1) {
                throw new BizException("商品「" + products.get(line.productId()).name() + "」库存不足。");
            }
        }
    }

    private static List<OrderItem> toItems(List<OrderLine> lines, Map<Long, ProductSnapshot> products) {
        List<OrderItem> items = new ArrayList<>();
        for (OrderLine line : lines) {
            ProductSnapshot product = products.get(line.productId());
            items.add(new OrderItem(product.productId(), product.name(), line.quantity(), product.price()));
        }
        return items;
    }

    private void requireCustomer(Connection connection, long userId) throws SQLException {
        User user = users.findUser(connection, userId);
        if (user == null || !"CUSTOMER".equals(user.role())) {
            throw new BizException("顾客不存在。");
        }
    }

    private static void positiveId(long id) {
        if (id <= 0) {
            throw new BizException("编号必须为正整数。");
        }
    }

    private static void checkQuantity(int quantity, String label) {
        if (quantity < 1 || quantity > MAX_QUANTITY) {
            throw new BizException(label + "必须为1至999的整数。");
        }
    }
}
