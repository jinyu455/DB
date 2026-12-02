package com.shop.service;

import com.shop.dao.CatalogDAO;
import com.shop.dao.UserDAO;
import com.shop.exception.BizException;
import com.shop.model.Category;
import com.shop.model.Product;
import com.shop.model.ProductDetails;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

public class CatalogService {
    private static final BigDecimal MAX_PRICE = new BigDecimal("99999.99");
    private final CatalogDAO catalog;
    private final UserDAO users = new UserDAO();

    public CatalogService() {
        this(new CatalogDAO());
    }

    public CatalogService(CatalogDAO catalog) {
        this.catalog = catalog;
    }

    public List<Category> listCategories() {
        return JdbcService.read("查询分类失败，请稍后重试。", catalog::listCategories);
    }

    public long createCategory(long operatorUserId, String name) {
        String normalized = name(name, "分类名称", 50);
        return JdbcService.write("新增分类失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            try {
                return catalog.insertCategory(connection, normalized);
            } catch (SQLException e) {
                throw categoryError(e);
            }
        });
    }

    public void updateCategory(long operatorUserId, long categoryId, String name) {
        positiveId(categoryId);
        String normalized = name(name, "分类名称", 50);
        JdbcService.write("修改分类失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            try {
                if (!catalog.updateCategory(connection, categoryId, normalized)) {
                    throw new BizException("分类不存在。");
                }
            } catch (SQLException e) {
                throw categoryError(e);
            }
            return null;
        });
    }

    public void deleteCategory(long operatorUserId, long categoryId) {
        positiveId(categoryId);
        JdbcService.write("删除分类失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            try {
                if (!catalog.deleteCategory(connection, categoryId)) {
                    throw new BizException("分类不存在。");
                }
            } catch (SQLException e) {
                throw categoryError(e);
            }
            return null;
        });
    }

    public List<Product> listAvailableProducts(Long categoryId) {
        if (categoryId != null) {
            positiveId(categoryId);
        }
        return JdbcService.read("查询在售商品失败，请稍后重试。", connection ->
                catalog.listProducts(connection, categoryId, true).stream().map(ProductDetails::product).toList());
    }

    public ProductDetails getAvailableProduct(long productId) {
        positiveId(productId);
        return JdbcService.read("查询商品详情失败，请稍后重试。", connection ->
                requireProductDetails(catalog.findProduct(connection, productId, true), "商品不存在或已下架。"));
    }

    public List<ProductDetails> listProducts(long operatorUserId) {
        return JdbcService.read("查询商品失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            return catalog.listProducts(connection, null, false);
        });
    }

    public ProductDetails getProduct(long operatorUserId, long productId) {
        positiveId(productId);
        return JdbcService.read("查询商品详情失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            return requireProductDetails(catalog.findProduct(connection, productId, false), "商品不存在或缺少库存记录。");
        });
    }

    public long createProduct(long operatorUserId, long categoryId, String name, BigDecimal price) {
        positiveId(categoryId);
        String normalized = name(name, "商品名称", 100);
        BigDecimal rounded = price(price);
        return JdbcService.write("新增商品失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            long productId;
            try {
                productId = catalog.insertProduct(connection, categoryId, normalized, rounded);
            } catch (SQLException e) {
                throw productError(e);
            }
            catalog.insertStock(connection, productId);
            return productId;
        });
    }

    public void updateProduct(long operatorUserId, long productId, long categoryId, String name, BigDecimal price) {
        positiveId(productId);
        positiveId(categoryId);
        String normalized = name(name, "商品名称", 100);
        BigDecimal rounded = price(price);
        JdbcService.write("修改商品失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            try {
                if (!catalog.updateProduct(connection, productId, categoryId, normalized, rounded)) {
                    throw new BizException("商品不存在。");
                }
            } catch (SQLException e) {
                throw productError(e);
            }
            return null;
        });
    }

    public void changeProductStatus(long operatorUserId, long productId, String status) {
        positiveId(productId);
        if (!"ON_SALE".equals(status) && !"OFF_SHELF".equals(status)) {
            throw new BizException("商品状态必须为在售或下架。");
        }
        JdbcService.write("更新商品状态失败，请稍后重试。", connection -> {
            users.requireAdmin(connection, operatorUserId);
            if (!catalog.updateStatus(connection, productId, status)) {
                throw new BizException("商品不存在。");
            }
            return null;
        });
    }

    /** 定稿约定的库存接口，供已完成授权的程序内部调用。 */
    public void adjustStock(long productId, int delta) {
        adjustStockWithOperator(null, productId, delta);
    }

    public void adjustStock(long operatorUserId, long productId, int delta) {
        adjustStockWithOperator(operatorUserId, productId, delta);
    }

    private void adjustStockWithOperator(Long operatorUserId, long productId, int delta) {
        positiveId(productId);
        JdbcService.write("调整库存失败，请稍后重试。", connection -> {
            if (operatorUserId != null) {
                users.requireAdmin(connection, operatorUserId);
            }
            adjustQuantity(connection, productId, delta);
            return null;
        });
    }

    private void adjustQuantity(Connection connection, long productId, int delta) throws SQLException {
        if (delta != 0 && catalog.updateStock(connection, productId, delta)) {
            return;
        }
        Integer quantity = catalog.findStock(connection, productId);
        if (quantity == null) {
            throw new BizException(catalog.productExists(connection, productId) ? "商品缺少库存记录。" : "商品不存在。");
        }
        if (delta != 0 || quantity < 0 || quantity > 1_000_000) {
            throw new BizException("调整后的库存必须在 0–1,000,000 件之间。");
        }
    }

    private static ProductDetails requireProductDetails(ProductDetails product, String message) {
        if (product == null) {
            throw new BizException(message);
        }
        return product;
    }

    private static void positiveId(long id) {
        if (id <= 0) {
            throw new BizException("编号必须为正整数。");
        }
    }

    private static String name(String name, String label, int maxLength) {
        String normalized = name == null ? "" : name.strip();
        if (normalized.isEmpty() || normalized.codePointCount(0, normalized.length()) > maxLength) {
            throw new BizException(label + "长度必须为 1–" + maxLength + " 个字符。");
        }
        return normalized;
    }

    private static BigDecimal price(BigDecimal price) {
        if (price == null || price.signum() < 0 || price.compareTo(MAX_PRICE) > 0) {
            throw new BizException("售价必须在 0–99,999.99 元之间。");
        }
        return price.setScale(2, RoundingMode.HALF_UP);
    }

    private static SQLException categoryError(SQLException e) {
        return switch (e.getErrorCode()) {
            case 1062 -> throw new BizException("分类名称已存在。", e);
            case 1451 -> throw new BizException("该分类下仍有商品，无法删除。", e);
            default -> e;
        };
    }

    private static SQLException productError(SQLException e) {
        return switch (e.getErrorCode()) {
            case 1062 -> throw new BizException("该分类下已有同名商品。", e);
            case 1452 -> throw new BizException("所选分类不存在。", e);
            default -> e;
        };
    }
}
