-- 网上购物系统 建表脚本
-- 目标数据库：MySQL 8.4 LTS，字符集 utf8mb4
-- 执行方式：mysql -u <用户> -p --default-character-set=utf8mb4 < create_tables.sql
-- 说明：只创建缺失的库和表，不删除已有表与数据，可重复执行。

CREATE DATABASE IF NOT EXISTS shopping
    DEFAULT CHARACTER SET utf8mb4
    DEFAULT COLLATE utf8mb4_0900_ai_ci;

USE shopping;

CREATE TABLE IF NOT EXISTS users (
    user_id       BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '用户编号',
    account       VARCHAR(50)     NOT NULL                COMMENT '登录账号',
    password_hash VARCHAR(255)    NOT NULL                COMMENT '密码哈希，PBKDF2 格式；兼容旧 sha256:<hex>',
    role          VARCHAR(10)     NOT NULL                COMMENT '角色：CUSTOMER / ADMIN',
    created_at    DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '注册时间',
    PRIMARY KEY (user_id),
    UNIQUE KEY uk_users_account (account),
    CONSTRAINT ck_users_role CHECK (role IN ('CUSTOMER', 'ADMIN'))
) ENGINE = InnoDB COMMENT = '用户';

CREATE TABLE IF NOT EXISTS categories (
    category_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '分类编号',
    name        VARCHAR(50)     NOT NULL                COMMENT '分类名称',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (category_id),
    UNIQUE KEY uk_categories_name (name)
) ENGINE = InnoDB COMMENT = '商品分类';

CREATE TABLE IF NOT EXISTS products (
    product_id  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '商品编号',
    category_id BIGINT UNSIGNED NOT NULL                COMMENT '所属分类',
    name        VARCHAR(100)    NOT NULL                COMMENT '商品名称',
    price       DECIMAL(10, 2)  NOT NULL                COMMENT '当前售价',
    status      VARCHAR(16)     NOT NULL DEFAULT 'ON_SALE' COMMENT '状态：ON_SALE / OFF_SHELF',
    created_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    updated_at  DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (product_id),
    UNIQUE KEY uk_products_category_name (category_id, name),
    KEY idx_products_category_status_price (category_id, status, price),
    CONSTRAINT fk_products_category FOREIGN KEY (category_id)
        REFERENCES categories (category_id) ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT ck_products_price CHECK (price >= 0),
    CONSTRAINT ck_products_status CHECK (status IN ('ON_SALE', 'OFF_SHELF'))
) ENGINE = InnoDB COMMENT = '商品';

CREATE TABLE IF NOT EXISTS stocks (
    product_id BIGINT UNSIGNED NOT NULL COMMENT '商品编号',
    quantity   INT             NOT NULL DEFAULT 0 COMMENT '可售数量',
    updated_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
    PRIMARY KEY (product_id),
    CONSTRAINT fk_stocks_product FOREIGN KEY (product_id)
        REFERENCES products (product_id) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT ck_stocks_quantity CHECK (quantity >= 0)
) ENGINE = InnoDB COMMENT = '库存';

CREATE TABLE IF NOT EXISTS carts (
    cart_id    BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '购物车编号',
    user_id    BIGINT UNSIGNED NOT NULL                COMMENT '所属顾客',
    created_at DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
    PRIMARY KEY (cart_id),
    UNIQUE KEY uk_carts_user (user_id),
    CONSTRAINT fk_carts_user FOREIGN KEY (user_id)
        REFERENCES users (user_id) ON DELETE CASCADE ON UPDATE CASCADE
) ENGINE = InnoDB COMMENT = '购物车';

CREATE TABLE IF NOT EXISTS cart_items (
    cart_item_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '明细编号',
    cart_id      BIGINT UNSIGNED NOT NULL                COMMENT '所属购物车',
    product_id   BIGINT UNSIGNED NOT NULL                COMMENT '商品编号',
    quantity     INT             NOT NULL                COMMENT '选购数量',
    added_at     DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '加入时间',
    PRIMARY KEY (cart_item_id),
    UNIQUE KEY uk_cart_items_cart_product (cart_id, product_id),
    KEY idx_cart_items_product (product_id),
    CONSTRAINT fk_cart_items_cart FOREIGN KEY (cart_id)
        REFERENCES carts (cart_id) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT fk_cart_items_product FOREIGN KEY (product_id)
        REFERENCES products (product_id) ON DELETE CASCADE ON UPDATE CASCADE,
    CONSTRAINT ck_cart_items_quantity CHECK (quantity > 0)
) ENGINE = InnoDB COMMENT = '购物车明细';

CREATE TABLE IF NOT EXISTS orders (
    order_id     BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '订单编号',
    user_id      BIGINT UNSIGNED NOT NULL                COMMENT '下单顾客',
    status       VARCHAR(16)     NOT NULL DEFAULT 'PENDING' COMMENT '状态：PENDING / SHIPPED / COMPLETED / CANCELLED',
    total_amount DECIMAL(12, 2)  NOT NULL                COMMENT '订单总额',
    created_at   DATETIME        NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '下单时间',
    shipped_at   DATETIME        NULL                    COMMENT '发货时间',
    completed_at DATETIME        NULL                    COMMENT '完成时间',
    PRIMARY KEY (order_id),
    KEY idx_orders_user_created (user_id, created_at),
    KEY idx_orders_status_created (status, created_at),
    KEY idx_orders_status_completed (status, completed_at),
    CONSTRAINT fk_orders_user FOREIGN KEY (user_id)
        REFERENCES users (user_id) ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT ck_orders_status CHECK (status IN ('PENDING', 'SHIPPED', 'COMPLETED', 'CANCELLED')),
    CONSTRAINT ck_orders_amount CHECK (total_amount >= 0),
    CONSTRAINT ck_orders_completed CHECK ((status = 'COMPLETED' AND completed_at IS NOT NULL)
        OR (status <> 'COMPLETED' AND completed_at IS NULL)),
    CONSTRAINT ck_orders_shipped CHECK ((status IN ('SHIPPED', 'COMPLETED') AND shipped_at IS NOT NULL)
        OR (status NOT IN ('SHIPPED', 'COMPLETED') AND shipped_at IS NULL))
) ENGINE = InnoDB COMMENT = '订单';

CREATE TABLE IF NOT EXISTS order_items (
    order_item_id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '明细编号',
    order_id      BIGINT UNSIGNED NOT NULL                COMMENT '所属订单',
    product_id    BIGINT UNSIGNED NOT NULL                COMMENT '商品编号',
    quantity      INT             NOT NULL                COMMENT '购买数量',
    unit_price    DECIMAL(10, 2)  NOT NULL                COMMENT '成交单价',
    PRIMARY KEY (order_item_id),
    UNIQUE KEY uk_order_items_order_product (order_id, product_id),
    KEY idx_order_items_product (product_id),
    CONSTRAINT fk_order_items_order FOREIGN KEY (order_id)
        REFERENCES orders (order_id) ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT fk_order_items_product FOREIGN KEY (product_id)
        REFERENCES products (product_id) ON DELETE RESTRICT ON UPDATE CASCADE,
    CONSTRAINT ck_order_items_quantity CHECK (quantity > 0),
    CONSTRAINT ck_order_items_price CHECK (unit_price >= 0)
) ENGINE = InnoDB COMMENT = '订单明细';
