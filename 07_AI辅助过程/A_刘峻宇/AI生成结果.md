# AI 生成结果（A：刘峻宇）

本文整理 AI 的分析建议、我确定的实现和仓库中的验证结果。末尾两个案例用简化方案复盘风险，代码以仓库版本为准。[Prompt 记录](Prompt记录.md)

## 一、需求、分工与 Java 框架

AI 从需求报告提取出两种角色、核心操作和数据边界，按连接、查询、事务、菜单拆分实现路径。我确定首版使用 Java 命令行，沿用 Maven 与 `DBUtil`，DAO 使用 `PreparedStatement` 执行 SQL，Service 管理连接、事务和权限，CLI 根据登录结果进入对应角色菜单。[需求分析报告](../../01_项目需求分析/需求分析报告.md) · [Java 项目 README](../../05_JDBC应用编程/README.md)

我按现有分工完成用户、商品与库存及菜单接线。B 的数据库设计和 SQL 是实现依据，C 的购物车和销售统计经现有 Service 调用。订单菜单保留入口，待 B 的订单服务合入后接线和验收。[数据库设计约定](../../doc/数据库设计约定.md) · [ShopCli.java](../../05_JDBC应用编程/src/main/java/com/shop/ShopCli.java)

## 二、AI 分析及落地结果

| 对应 Prompt | AI 分析 | 我确定的实现 |
| --- | --- | --- |
| P-02 用户与密码 | 统一认证入口，利用唯一键处理重名，补旧哈希升级与并发改密分支。 | 采用定稿的 PBKDF2-HMAC-SHA256，兼容旧 `sha256:`。成功验证旧哈希后按用户编号和原哈希有条件更新。界面只取得用户编号、账号和角色。[PasswordUtil.java](../../05_JDBC应用编程/src/main/java/com/shop/util/PasswordUtil.java) · [UserDAO.java](../../05_JDBC应用编程/src/main/java/com/shop/dao/UserDAO.java) |
| P-02 用户 CRUD | 从用户与购物车的关联、数据库外键和角色校验推导新增与删除规则。 | 管理员可查用户、建顾客、修改顾客账号或重置密码、删除无历史订单的顾客；写入时在 Service 校验权限。顾客注册与代建共用用户和购物车的事务。[UserService.java](../../05_JDBC应用编程/src/main/java/com/shop/service/UserService.java) |
| P-03 商品与库存 | 梳理联查字段、在售过滤、零库存展示和库存的并发更新条件。 | 商品列表与详情分别通过 JDBC 联查 `products`、`categories`、`stocks`。顾客侧过滤下架商品；管理员可查询全部状态。新增商品同步建零库存行，库存调整按上下限条件更新。[CatalogDAO.java](../../05_JDBC应用编程/src/main/java/com/shop/dao/CatalogDAO.java) · [CatalogService.java](../../05_JDBC应用编程/src/main/java/com/shop/service/CatalogService.java) |
| P-04 菜单集成 | 对照接口区分操作者编号、商品编号和购物车明细编号，并检查统计区间。 | 保留按角色分流的 CLI。购物车加购传商品编号，修改数量或移除时传明细编号。销售信息复用 C 的统计，按成交价和左闭右开时间区间查询。[ShopCli.java](../../05_JDBC应用编程/src/main/java/com/shop/ShopCli.java) |

## 三、两个代表性纠错案例

### 案例 1：两张关联表各自提交，失败后留下半成品

**风险方案（复盘）**　注册时由 `UserDAO` 写 `users` 并提交，再用另一个连接写 `carts`。新增商品也可以照此拆成商品和库存两次写入。

**AI 分析**　后一步写入失败时，前一步已经提交，外键可以防止购物车指向不存在的用户，却无法要求每个新用户都已经建车。新增商品与库存同理。

**我的选择与修改**　将业务操作定为一个事务，由 `JdbcService.write` 持有连接，先取用户或商品的生成编号，再在同一连接插入购物车或库存。两步成功后提交，出现异常就回滚。[JdbcService.java](../../05_JDBC应用编程/src/main/java/com/shop/service/JdbcService.java)

**验证**　实测在建车、建库存写入后分别抛出异常，调用返回业务错误。测试用独立连接复查，临时用户和商品均未留下；两项回滚用例均通过。[AModuleIntegrationTest.java](../../05_JDBC应用编程/src/test/java/com/shop/AModuleIntegrationTest.java) · [JDBC 实测输出](../../06_测试与优化/A模块JDBC测试输出.txt)

### 案例 2：先查库存再写绝对值，可能重复报告扣减成功

**风险方案（复盘）**　普通 `SELECT` 读数量，在 Java 中判断并算出新余额，再执行 `UPDATE stocks SET quantity = ? WHERE product_id = ?`。

**AI 分析**　库存为 1 时，两次并发请求都可能读到 1，分别算出 0 并尝试写入。若程序仅凭 SQL 无异常判断成功，两次扣减都可能被报告为成功，最终余额看起来仍合法。

**我的选择与修改**　将运算和上下限校验合入一条 SQL，以影响行数判定非零调整是否成功，再对影响行数为零的情况提示对应的业务错误。[CatalogDAO.java](../../05_JDBC应用编程/src/main/java/com/shop/dao/CatalogDAO.java)

```sql
UPDATE stocks SET quantity = quantity + ?
WHERE product_id = ? AND quantity + ? BETWEEN 0 AND 1000000
```

**验证**　先验证低于 0 和高于 1,000,000 的请求均被拒绝且原库存保持不变，再对库存为 1 的商品并发执行两次减 1。实测恰好一次成功，最终库存为 0。[AModuleIntegrationTest.java](../../05_JDBC应用编程/src/test/java/com/shop/AModuleIntegrationTest.java) · [JDBC 实测输出](../../06_测试与优化/A模块JDBC测试输出.txt)

## 四、实测结果

2026-12-02 的记录使用 Java 17、Connector/J 9.7.0 与独立的 MySQL 8.0.46 实例。`JdbcCheck` 连接成功。A 模块通过 45 项，涵盖角色登录、注册建车、管理员维护、商品联表查询、回滚和库存并发；C 的既有集成测试回归通过 34 项。临时测试记录已清理。[A 模块功能测试报告](../../06_测试与优化/A模块功能测试报告.md) · [JDBC 实测输出](../../06_测试与优化/A模块JDBC测试输出.txt) · [CLI 实测截图](../../05_JDBC应用编程/程序运行截图/A_CLI实测输出.png)
