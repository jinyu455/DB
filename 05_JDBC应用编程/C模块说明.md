# 成员 C 购物车与销售统计模块

本模块按数据库设计约定 v1.3.1 实现，不修改建表脚本。结算、扣库存、创建订单、清理已结算条目由 B 的 OrderService 完成；主菜单与登录身份由 A 负责接入。

## 提供给 A 的接口

```java
CartService cartService = new CartService();
Cart cart = cartService.getCart(signedInUser.userId());
cartService.addItem(signedInUser.userId(), productId, quantity);
cartService.updateQuantity(signedInUser.userId(), cartItemId, quantity);
cartService.removeItem(signedInUser.userId(), cartItemId);
List<SalesRow> rows = new SalesService().reportProductSales(from, to);
```

类位于 com.shop.service；Cart、CartItem、SalesRow 位于 com.shop.model，使用 Java 17 record，通过 userId()、items()、cartItemId()、productName() 等访问字段。BizException 位于 com.shop.exception，可捕获并向界面显示 getMessage()。A、B 合并时应复用这个公共异常类，避免创建不兼容的同名类型。

用户编号必须来自已登录会话，不能允许用户输入其他顾客编号冒充身份。销售统计的约定签名没有操作者参数，因此调用前由 CLI 校验当前用户为 ADMIN。示例中的变量由 CLI 提供。

## 业务规则

- 查看购物车会返回 Cart，其中 items 为空集合表示空车。用户不存在、不是 CUSTOMER 或缺少购物车时抛业务异常；购物车由 A 在注册事务中创建。
- 加购要求商品存在且在售。数量 1 至 999，重复加购按同车同商品合并，总数不能超过 999。加购是意向，允许零库存，不预占或扣减库存。
- updateQuantity 使用购物车明细编号，quantity 为目标数量。相同数量更新仍视为成功。下架条目仍可修改数量或移除，但不能继续加购，结算需由 B 再校验商品状态。
- 修改和移除必须属于当前顾客购物车。不存在、越权、重复移除统一提示。cartItemId 不等于 productId，CLI 应展示二者。
- Service 管理连接与事务，DAO 的首个参数均为 Connection，不自行开连接或提交。写操作先锁当前购物车行，同车并发写串行执行；数据库死锁 SQLState 40001 最多重试一次。
- 统计只纳入 COMPLETED，按 completed_at >= from AND completed_at < to 筛选。按商品分组，成交单价取 order_items.unit_price，金额使用 BigDecimal。按销售额降序、商品编号升序输出；没有销售的商品不输出，无结果返回空集合。from/to 必须非空且 from < to。

## 与 B 的边界

CLI 将 getCart 返回的 cartItemId 选中后传给 B 的 checkoutCart(userId, cartItemIds)。C 不在此提前扣库存、删除条目或创建订单。B 应重新校验条目归属、数量、商品状态及库存，并在一个事务内完成结算。购物车写操作会锁购物车行；订单代码加入后需复测并发结算与改数量的锁顺序及行为。

## 编译与集成测试

在 IDEA 右键 src/test/java/com/shop/CModuleIntegrationTest.java 运行 main 方法。该测试不是 JUnit，mvn test 不会自动执行这些断言。

为该运行配置设置与 JdbcCheck 相同的 DB_URL、DB_USER、DB_PASSWORD，DB_URL 必须指向 shopping。也可在项目目录使用本机 .env；不要提交密码或 .idea。

命令行在 Java 项目目录执行：

```powershell
mvn test-compile
mvn exec:java "-Dexec.mainClass=com.shop.CModuleIntegrationTest" "-Dexec.classpathScope=test"
```

测试会创建随机命名的用户、分类、商品、订单及购物车，仅清理本次生成的编号，不修改原有固定编号数据。数据库应为本机课程实验库。结束显示 TOTAL PASS: 34 及临时记录清理提示。自增序号出现间隔是正常现象；进程被强制终止时可能留下 c_test_ 前缀记录，不要批量删除其他数据。

运行 CModulePreview 可只读展示初始化数据中的购物车与销售统计，供菜单接入前调试；主程序用户入口仍是 A 的 ShopCli。

## 当前验证范围

已通过本机真实 MySQL 的 34 项 JDBC 集成检查，输出见 06_测试与优化/C模块JDBC测试输出.txt。订单结算、取消、发货、收货和全系统登录菜单未由这组测试验证，需待 A、B 的实现合并后联调。截图仍需保存真实客户端画面。