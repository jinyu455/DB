package com.shop;

import com.shop.exception.BizException;
import com.shop.dao.CartDAO;
import com.shop.model.*;
import com.shop.service.*;
import com.shop.util.DBUtil;
import java.sql.*;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.*;

/** 显式运行的 MySQL 集成测试。仅写入自身创建的临时数据，finally 清理。 */
public final class CModuleIntegrationTest {
    private static final CartService cart = new CartService();
    private static final SalesService sales = new SalesService();
    private static final List<Long> orders = new ArrayList<>();
    private static final List<Long> products = new ArrayList<>();
    private static final List<Long> users = new ArrayList<>();
    private static long category, user, other, product, off, zero;
    private static int passed;
    private static final LocalDateTime FROM = LocalDateTime.of(2026,11,10,0,0);
    private static final LocalDateTime TO = FROM.plusDays(1);

    public static void main(String[] args) throws Exception {
        try (Connection setup = DBUtil.getConnection()) {
            // 防止误用仅连接 MySQL 实例的 URL。
            if (!"shopping".equals(setup.getCatalog())) throw new IllegalStateException("测试地址必须指向 shopping。");
            try {
                fixture(setup);
                runTests(setup);
                System.out.println("TOTAL PASS: " + passed);
            } finally { cleanup(setup); }
        }
    }

    private static void fixture(Connection c) throws SQLException {
        String tag = "c_test_" + UUID.randomUUID().toString().replace("-", "");
        category = insert(c,"INSERT INTO categories(name) VALUES(?)",tag);
        for (int i=0;i<2;i++) {
            long id=insert(c,"INSERT INTO users(account,password_hash,role) VALUES(?,?,'CUSTOMER')",tag+i,"test-only-no-login");
            users.add(id); insert(c,"INSERT INTO carts(user_id) VALUES(?)",id);
        }
        user=users.get(0); other=users.get(1);
        product=makeProduct(c,tag+"p","ON_SALE",100);
        off=makeProduct(c,tag+"off","OFF_SHELF",10);
        zero=makeProduct(c,tag+"zero","ON_SALE",0);
        order(c,"COMPLETED",2,"9.00",FROM);
        order(c,"COMPLETED",5,"7.00",TO);
        order(c,"CANCELLED",8,"12.00",null);
        order(c,"PENDING",7,"12.00",null);
    }
    private static long makeProduct(Connection c,String name,String status,int stock) throws SQLException {
        long id=insert(c,"INSERT INTO products(category_id,name,price,status) VALUES(?,?,99.00,?)",category,name,status);
        products.add(id);
        update(c,"INSERT INTO stocks(product_id,quantity) VALUES(?,?)",id,stock);
        return id;
    }
    private static void order(Connection c,String status,int qty,String price,LocalDateTime completed) throws SQLException {
        long id=insert(c,"INSERT INTO orders(user_id,status,total_amount,shipped_at,completed_at) VALUES(?,?,?,?,?)",
                user,status,new BigDecimal(price).multiply(BigDecimal.valueOf(qty)),
                completed==null?null:completed.minusHours(1),completed);
        orders.add(id);
        update(c,"INSERT INTO order_items(order_id,product_id,quantity,unit_price) VALUES(?,?,?,?)",id,product,qty,new BigDecimal(price));
    }
    private static void runTests(Connection c) throws Exception {
        check("C01 空购物车返回空列表",cart.getCart(user).items().isEmpty());
        cart.addItem(user,product,2);
        check("C02 加购成功",item(product).quantity()==2);
        cart.addItem(user,product,3);
        check("C03 重复加购合并",cart.getCart(user).items().size()==1 && item(product).quantity()==5);
        check("C04 加购不扣库存",stock(c,product)==100);
        reject("C05 数量为零",()->cart.addItem(user,product,0));
        reject("C06 数量为负",()->cart.addItem(user,product,-1));
        reject("C07 数量超过999",()->cart.addItem(user,product,1000));
        cart.updateQuantity(user,item(product).cartItemId(),999);
        reject("C08 累加超限",()->cart.addItem(user,product,1));
        check("C09 超限事务未改变原数量",item(product).quantity()==999);
        cart.updateQuantity(user,item(product).cartItemId(),999);
        check("C10 相同数量修改成功",item(product).quantity()==999);
        reject("C11 下架商品不可加购",()->cart.addItem(user,off,1));
        cart.addItem(user,zero,1);
        check("C12 零库存允许加购意向且不扣库存",item(zero).quantity()==1 && stock(c,zero)==0);
        long itemId=item(product).cartItemId();
        reject("C13 越权修改",()->cart.updateQuantity(other,itemId,1));
        reject("C14 越权删除",()->cart.removeItem(other,itemId));
        check("C15 越权失败后数量不变",item(product).quantity()==999);
        reject("C16 不存在的条目",()->cart.removeItem(user,Long.MAX_VALUE));
        reject("C17 非正用户编号",()->cart.getCart(0));
        reject("C18 不存在的用户",()->cart.getCart(Long.MAX_VALUE));
        reject("C19 不存在的商品",()->cart.addItem(user,Long.MAX_VALUE,1));
        cart.removeItem(user,itemId);
        check("C20 删除成功",cart.getCart(user).items().stream().noneMatch(x->x.productId()==product));
        reject("C21 重复删除",()->cart.removeItem(user,itemId));
        // 并发对同车同品各加600：只能一个成功，最终不能1200或丢失更新。
        ExecutorService pool=Executors.newFixedThreadPool(2);
        CountDownLatch ready=new CountDownLatch(2), go=new CountDownLatch(1);
        Callable<Boolean> add=()->{ready.countDown();go.await();try{cart.addItem(user,product,600);return true;}catch(BizException e){return false;}};
        try {
            Future<Boolean> a=pool.submit(add), b=pool.submit(add);
            if(!ready.await(10,TimeUnit.SECONDS)) throw new AssertionError("并发线程未就绪");
            go.countDown();
            boolean ar=a.get(20,TimeUnit.SECONDS),br=b.get(20,TimeUnit.SECONDS);
            check("C22 并发加购串行化且拒绝超限",ar!=br && item(product).quantity()==600);
        } finally { go.countDown();pool.shutdownNow();pool.awaitTermination(30,TimeUnit.SECONDS); }
        cart.removeItem(user,item(zero).cartItemId());
        CartService sqlFailure = new CartService(new CartDAO() {
            @Override public void insertItem(Connection conn,long cid,long pid,int qty) throws SQLException {
                super.insertItem(conn,cid,pid,qty);
                throw new SQLException("测试注入：INSERT 后失败", "HY000");
            }
        });
        reject("C23 INSERT 后数据库异常",()->sqlFailure.addItem(user,zero,1));
        check("C24 INSERT 已回滚",cart.getCart(user).items().stream().noneMatch(x->x.productId()==zero));
        CartService businessFailure = new CartService(new CartDAO() {
            @Override public void updateByProduct(Connection conn,long cid,long pid,int qty) throws SQLException {
                super.updateByProduct(conn,cid,pid,qty);
                throw new BizException("测试注入：UPDATE 后失败");
            }
        });
        reject("C25 UPDATE 后业务异常",()->businessFailure.addItem(user,product,1));
        check("C26 UPDATE 已回滚",item(product).quantity()==600);
        reject("S01 空起始时间",()->sales.reportProductSales(null,TO));
        reject("S02 反向时间",()->sales.reportProductSales(TO,FROM));
        reject("S03 相同时间",()->sales.reportProductSales(FROM,FROM));
        SalesRow row=sales.reportProductSales(FROM,TO).stream().filter(x->x.productId()==product).findFirst().orElseThrow();
        check("S04 左边界包含、右边界排除且仅已完成",row.soldQty()==2);
        check("S05 按成交价计算而非现价",row.salesAmount().compareTo(new BigDecimal("18.00"))==0);
        SalesRow right=sales.reportProductSales(TO,TO.plusDays(1)).stream().filter(x->x.productId()==product).findFirst().orElseThrow();
        check("S06 右端数据进入下一区间",right.soldQty()==5 && right.salesAmount().compareTo(new BigDecimal("35.00"))==0);
        check("S07 无销售商品不出现在统计",sales.reportProductSales(FROM,TO).stream().noneMatch(x->x.productId()==zero));
        check("S08 空区间返回空集合",sales.reportProductSales(LocalDateTime.of(1800,1,1,0,0),LocalDateTime.of(1800,1,2,0,0)).isEmpty());
    }
    private static CartItem item(long pid) { return cart.getCart(user).items().stream().filter(x->x.productId()==pid).findFirst().orElseThrow(); }
    private static int stock(Connection c,long pid) throws SQLException {
        try(PreparedStatement ps=c.prepareStatement("SELECT quantity FROM stocks WHERE product_id=?")) {
            ps.setLong(1,pid);try(ResultSet rs=ps.executeQuery()){rs.next();return rs.getInt(1);}
        }
    }
    private static void check(String name,boolean ok) { if(!ok)throw new AssertionError(name); passed++;System.out.println("PASS "+name); }
    private static void reject(String name,Runnable r) { try{r.run();}catch(BizException e){check(name,true);return;}throw new AssertionError(name+" 未拒绝"); }
    private static void bind(PreparedStatement ps,Object... args) throws SQLException { for(int i=0;i<args.length;i++)ps.setObject(i+1,args[i]); }
    private static long insert(Connection c,String sql,Object... args) throws SQLException {
        try(PreparedStatement ps=c.prepareStatement(sql,Statement.RETURN_GENERATED_KEYS)){bind(ps,args);ps.executeUpdate();try(ResultSet rs=ps.getGeneratedKeys()){rs.next();return rs.getLong(1);}}
    }
    private static void update(Connection c,String sql,Object... args) throws SQLException {
        try(PreparedStatement ps=c.prepareStatement(sql)){bind(ps,args);ps.executeUpdate();}
    }
    private static void cleanup(Connection c) throws SQLException {
        for(long id:orders){update(c,"DELETE FROM order_items WHERE order_id=?",id);update(c,"DELETE FROM orders WHERE order_id=?",id);}
        for(long id:users)update(c,"DELETE FROM users WHERE user_id=?",id);
        for(long id:products)update(c,"DELETE FROM products WHERE product_id=?",id);
        if(category!=0)update(c,"DELETE FROM categories WHERE category_id=?",category);
        System.out.println("临时测试记录已清理（自增序号可能留空，原有数据未修改）。");
    }
}