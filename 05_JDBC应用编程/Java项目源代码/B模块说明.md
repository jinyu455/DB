# 成员 B 订单模块说明

本模块按 `doc/数据库设计约定.md` v1.3.1 实现，不修改建表脚本。范围包括订单值对象、`OrderDAO`、`OrderService`，以及 `ShopCli` 中顾客直接购买、顾客订单管理和管理员订单菜单的接线；购物车数据继续使用 C 的 `CartDAO`。

## 一、代码位置

| 层 | 文件 |
| --- | --- |
| 模型 | `model/Order.java`、`OrderItem.java`、`OrderLine.java` |
| DAO | `dao/OrderDAO.java` |
| Service | `service/OrderService.java` |
| CLI | `ShopCli.java` 的商品浏览直接购买、订单管理与购物车结算入口 |
| 测试 | `src/test/java/com/shop/BModuleIntegrationTest.java` |

## 二、接口

| 方法 | 说明 |
| --- | --- |
| `long placeOrder(long userId, List<OrderLine> lines)` | 直接下单，返回新订单号；同商品多行先合并 |
| `long checkoutCart(long userId, List<Long> cartItemIds)` | 只结算选中的购物车条目，返回新订单号 |
| `List<Order> listCustomerOrders(long userId)` | 顾客全部订单，按下单时间、订单号倒序 |
| `Order getCustomerOrder(long userId, long orderId)` | 顾客订单详情，非本人抛业务异常 |
| `List<Order> listAllOrders(long operatorUserId)` | 管理员订单列表，校验 ADMIN |
| `Order getOrderDetail(long operatorUserId, long orderId)` | 管理员订单详情，校验 ADMIN |
| `void cancelOrder(long orderId, long userId)` | 仅本人 PENDING 订单可取消，同事务恢复库存 |
| `void shipOrder(long orderId, long operatorUserId)` | 仅管理员将 PENDING 改为 SHIPPED，写 `shipped_at` |
| `void confirmReceipt(long orderId, long userId)` | 仅本人 SHIPPED 订单可确认，写 `completed_at` |

失败统一抛 `com.shop.exception.BizException`，消息可直接展示；查询无结果返回空集合。订单列表的 `Order.items()` 为空集合，详情必须带明细。

## 三、事务与锁顺序

- `placeOrder`：校验顾客、明细 1–100 行、数量 1–999；按 `product_id` 升序 `SELECT ... FOR UPDATE` 锁商品，校验在售并读取当前售价；再按同一顺序条件扣库存。任一条影响 0 行即抛业务异常并回滚。
- `checkoutCart`：先 `CartDAO.findCart(connection, userId, true)` 锁购物车行，再读明细；只处理选中条目，校验归属、数量和商品状态；订单写入成功后只删除选中条目。与 C 的加购/改数量通过购物车行锁串行化。
- `cancelOrder`：先条件更新 `PENDING → CANCELLED`，影响 1 行后按商品编号升序恢复库存；第二次取消影响 0 行，不会重复恢复。
- `shipOrder` / `confirmReceipt`：一条 UPDATE 同时改状态与时间列，条件包含原状态；影响行数不为 1 即拒绝。
- 所有 Service 方法通过 `JdbcService.write/read` 获取连接；DAO 首个参数为 `Connection`，不自行提交或回滚。

## 四、与 A、C 的接口

- **A**：`ShopCli` 在“商品浏览”提供单商品直接购买，“我的订单”只负责列表、详情、取消和确认收货；管理员入口仍在“订单管理”，购物车菜单第 5 项仍为结算。CLI 继续调用现有 `OrderService`，保留 7 参构造器及可注入 `OrderService` 的 8 参构造器。
- **C**：结算复用 `CartDAO.findCart`、`listItems`、`removeItem`，没有新增购物车 SQL；`checkoutCart` 在锁购物车行后读取，C 的购物车写操作也锁同一行。

## 五、测试

在 `05_JDBC应用编程/Java项目源代码` 目录、已初始化 `shopping` 库上执行：

```powershell
mvn test-compile exec:exec@b-test
```

测试使用随机前缀创建临时用户、分类、商品、订单和购物车，结束时只清理本轮编号；不修改固定编号数据，不执行 `DROP`/`TRUNCATE`。当前 31 项检查覆盖下单、合并、库存不足、结算部分选中、越权、取消恢复、发货、收货、改价快照、管理员查询和并发不超卖。

`BModuleIntegrationTest` 是显式运行的 main 方法，不依赖 JUnit；完整输出见 `06_测试与优化/B模块JDBC测试输出.txt`。CLI 实测截图已保存至 `程序运行截图/B_顾客订单列表.png`、`B_顾客订单详情.png`、`B_购物车结算.png`、`B_管理员订单发货.png`、`B_确认收货.png`、`B_测试通过.png`，对应流程见 `06_测试与优化/B模块功能测试报告.md`。全系统联调待 A 合并 `member-b` 后完成。
