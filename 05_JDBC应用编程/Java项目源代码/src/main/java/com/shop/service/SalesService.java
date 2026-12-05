package com.shop.service;

import com.shop.dao.SalesDAO;
import com.shop.exception.BizException;
import com.shop.model.SalesRow;
import com.shop.util.DBUtil;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.List;

public class SalesService {
    /** 管理员身份由 CLI 已登录会话校验；本签名遵循组内约定，不接收任意角色参数。 */
    public List<SalesRow> reportProductSales(LocalDateTime from, LocalDateTime to) {
        if (from == null || to == null || !from.isBefore(to))
            throw new BizException("请输入有效时间范围，开始时间必须早于结束时间。");
        try (Connection connection = DBUtil.getConnection()) {
            return new SalesDAO().reportProductSales(connection, from, to);
        } catch (SQLException e) { throw new BizException("查询销售统计失败，请稍后重试。", e); }
    }
}