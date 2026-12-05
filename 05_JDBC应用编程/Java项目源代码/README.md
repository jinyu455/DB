# 网上购物系统 Java 项目

## 开发环境

- JDK 17 或更高版本，编译目标为 Java 17
- Maven 3.9，MySQL 8.4 LTS，MySQL Connector/J 9.7.0

通过 IntelliJ IDEA 打开本目录的 `pom.xml`，即可导入 Maven 项目。

## 启动命令行程序

在本目录的交互终端运行 `mvn compile exec:exec@cli`，也可在 IDEA 中运行 `com.shop.ShopCli`。

入口菜单提供登录、顾客注册和退出。注册后可登录并查看新建的空购物车。在已初始化的实验库中，原始演示账号为管理员 `admin` 和顾客 `alice`，密码见初始化脚本的注释。[初始化脚本](../../04_数据库实现/insert_data.sql)

顾客可以在商品浏览中加入购物车或直接购买，也可以维护购物车；“我的订单”用于查询详情、取消订单和确认收货。管理员可以维护顾客账号、分类、商品和库存，并执行订单发货和销售统计。密码在支持 Java 控制台的终端中隐藏输入，其他运行窗口可能回显。

## 配置和验证连接

首次配置时，从仓库根目录打开 PowerShell，将 [配置模板](.env.example) 复制为 Java 项目目录下的 `.env`。

```powershell
Set-Location -LiteralPath '05_JDBC应用编程/Java项目源代码'
Copy-Item -LiteralPath '.env.example' -Destination '.env'
```

模板里的 `DB_URL` 默认指向本机 3306 端口的 `shopping` 库。在 `.env` 中填写本机的数据库账号和密码，端口不同时调整 `DB_URL`。已有 `.env` 的成员可直接编辑其中的 `DB_URL`。

`.env` 使用 UTF-8，每行一个 `KEY=VALUE`，以 `#` 开头的行是注释。值需要保留首尾空格时，可以用单引号或双引号包起来。配置优先读取 `.env`，缺少的项再从同名环境变量读取。`.env` 已由 Git 忽略。

首次运行时，启动本机 MySQL，先执行 `create_tables.sql` 创建 `shopping` 库和业务表，再执行 `insert_data.sql` 导入演示数据。[SQL 执行说明](../../04_数据库实现/执行说明.md)

在 Java 项目目录运行连库检查。

```powershell
mvn compile exec:exec
```

成功时会显示 `JDBC connection OK (SELECT 1 returned 1).`。在 IDEA 中直接运行 `com.shop.JdbcCheck` 时，将运行配置的工作目录设为 `05_JDBC应用编程/Java项目源代码`。

## 运行 A 模块检查

在本目录、已初始化的课程实验库上执行以下命令。检查程序会创建带随机前缀的临时记录，并在结束时清理。

```powershell
mvn test-compile exec:exec@a-test
```

不连接数据库时，可在编译测试类后直接运行离线检查：

```powershell
mvn test-compile
java -cp "target/test-classes;target/classes" com.shop.AModuleIntegrationTest --offline
```

完整检查覆盖注册建车、商品建库存、并发库存调整、管理员权限、商品浏览中的加购和直接购买、购物车、订单入口及销售统计。

## 运行 B 模块检查

在已初始化的课程实验库上执行。检查会创建临时用户、商品和订单，结束时清理，不修改固定编号数据。

```powershell
mvn test-compile exec:exec@b-test
```

覆盖直接下单、购物车选中结算、库存不足回滚、取消恢复库存、发货、确认收货、越权、改价快照与并发不超卖。完整结果见 [B 模块测试报告](../../06_测试与优化/B模块功能测试报告.md)。

## 运行 C 模块检查

```powershell
mvn test-compile exec:exec@c-test
```

覆盖购物车归属、数量边界、并发加购、销售统计时间区间和成交价口径；完整结果见 [C 模块测试报告](../../06_测试与优化/C模块功能测试报告.md)。

## 分层

| Java 包 | 职责 |
| --- | --- |
| `com.shop.util` | `DBUtil.getConnection()` 创建 JDBC 连接，由调用方关闭。 |
| `com.shop.dao` | 各业务模块在这里实现 SQL 与数据读写。 |
| `com.shop.service` | 各业务模块在这里实现业务规则。跨多个 DAO 的操作由 Service 开启事务，并向 DAO 传入同一个连接，由 Service 统一提交或回滚。 |

`JdbcCheck` 是开发用的连库检查入口。
