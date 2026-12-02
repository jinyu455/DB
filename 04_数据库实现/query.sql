-- 网上购物系统 查询脚本
-- 目标数据库：MySQL 8.4 LTS
-- 执行方式：mysql -h 127.0.0.1 -P 3306 -u root -p --default-character-set=utf8mb4 shopping < query.sql
-- 说明：8 条查询对应任务四的 2 条单表条件、2 条多表关联、1 条分组统计、2 条嵌套、1 条复杂业务。

USE shopping;

-- Q1 单表条件查询：按分类、价格区间筛在售商品，按价格升序
-- 索引：idx_products_category_status_price 覆盖分类、状态与价格
SELECT product_id, name, price, status
FROM products
WHERE category_id = 2001
  AND status = 'ON_SALE'
  AND price BETWEEN 500 AND 6000
ORDER BY price;

-- Q2 单表条件查询：待发货订单按下单时间排序
-- 索引：idx_orders_status_created 中 status 为前导列；range 扫描 created_at
SELECT order_id, user_id, total_amount, created_at
FROM orders
WHERE status = 'PENDING'
ORDER BY created_at;

-- Q3 多表关联查询（INNER JOIN）：单笔订单的顾客、明细与商品
-- 涉及 orders、users、order_items、products 四张表；按主键定位订单，再走 uk_order_items_order_product 与商品主键
SELECT o.order_id,
       u.account,
       o.status,
       p.name            AS product_name,
       oi.quantity,
       oi.unit_price,
       oi.quantity * oi.unit_price AS line_amount
FROM orders o
JOIN users u       ON u.user_id = o.user_id
JOIN order_items oi ON oi.order_id = o.order_id
JOIN products p    ON p.product_id = oi.product_id
WHERE o.order_id = 4001
ORDER BY p.name;

-- Q4 多表关联查询（LEFT JOIN）：无有效订单的商品及其库存
-- 口径：已取消订单不算售出；Q5、Q8 只统计已完成，Q6 同样排除已取消
-- 索引：products 主键、stocks 主键按商品关联；idx_order_items_product 反向取明细
SELECT p.product_id, p.name, p.status, s.quantity
FROM products p
JOIN stocks s           ON s.product_id = p.product_id
LEFT JOIN order_items oi ON oi.product_id = p.product_id
LEFT JOIN orders o       ON o.order_id = oi.order_id AND o.status <> 'CANCELLED'
GROUP BY p.product_id, p.name, p.status, s.quantity
HAVING COUNT(o.order_id) = 0
ORDER BY p.product_id;

-- Q5 分组统计查询：已完成订单按商品汇总销量与销售额，销量不足 2 件的剔除
-- 索引：idx_orders_status_completed 过滤状态；uk_order_items_order_product 以 order_id 前导连接明细
SELECT p.product_id,
       p.name,
       SUM(oi.quantity)                    AS sold_qty,
       SUM(oi.quantity * oi.unit_price)    AS sales_amount
FROM orders o
JOIN order_items oi ON oi.order_id = o.order_id
JOIN products p     ON p.product_id = oi.product_id
WHERE o.status = 'COMPLETED'
GROUP BY p.product_id, p.name
HAVING SUM(oi.quantity) >= 2
ORDER BY sales_amount DESC;

-- Q6 嵌套查询（IN 子查询）：购买过指定分类商品的顾客
-- 口径：已取消订单不算购买，与 Q4 一致
-- 索引：idx_products_category_status_price 过滤分类；uk_order_items_order_product 以 order_id 连接明细
SELECT u.user_id, u.account
FROM users u
WHERE u.role = 'CUSTOMER'
  AND u.user_id IN (
      SELECT o.user_id
      FROM orders o
      JOIN order_items oi ON oi.order_id = o.order_id
      JOIN products p     ON p.product_id = oi.product_id
      WHERE p.category_id = 2003
        AND o.status <> 'CANCELLED'
  );

-- Q7 嵌套查询（EXISTS / NOT EXISTS）：建了购物车但从未下单的顾客
-- 索引：uk_carts_user 判 EXISTS；idx_orders_user_created 判 NOT EXISTS
SELECT u.user_id, u.account
FROM users u
WHERE u.role = 'CUSTOMER'
  AND EXISTS (SELECT 1 FROM carts c WHERE c.user_id = u.user_id)
  AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.user_id = u.user_id);

-- Q8 复杂业务查询：按月统计已完成订单的订单数、销量、销售额与客单价
-- 索引：idx_orders_status_completed 支持状态与完成时间的范围过滤
SELECT DATE_FORMAT(o.completed_at, '%Y-%m')                    AS stat_month,
       COUNT(DISTINCT o.order_id)                              AS order_count,
       SUM(oi.quantity)                                        AS item_qty,
       SUM(oi.quantity * oi.unit_price)                        AS sales_amount,
       ROUND(SUM(oi.quantity * oi.unit_price) / COUNT(DISTINCT o.order_id), 2) AS avg_order_amount
FROM orders o
JOIN order_items oi ON oi.order_id = o.order_id
WHERE o.status = 'COMPLETED'
  AND o.completed_at >= '2026-09-01 00:00:00'
  AND o.completed_at <  '2026-12-01 00:00:00'
GROUP BY DATE_FORMAT(o.completed_at, '%Y-%m')
ORDER BY stat_month;
