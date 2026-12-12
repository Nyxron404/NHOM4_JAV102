package dao.longdtta00178;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uri.DBConnect;

/**
 * Trang hóa đơn (longdtta001782): tra cứu, chi tiết, in lại, hủy đơn đã xác nhận.
 * 147 in lại, 148–152 danh sách + lọc, 153 chi tiết (dùng lại SalesOrderDAO),
 * 154 hủy đơn đã xác nhận, 156/158 hoàn kho đúng lô, 157 trừ tiền (khoản REFUND tiền mặt).
 */
public class SalesInvoiceDAO {

    public static final int PAGE_SIZE = 15;

    /**
     * Phạm vi xem của tài khoản quầy (bí danh bảng: si): đơn chờ, đơn tạo hôm nay (giờ VN),
     * đơn đã xác nhận còn trong hạn đổi/trả (return.max_days). Chủ cửa hàng xem toàn bộ.
     */
    public static final String STAFF_SCOPE = """
            (si.order_status = 'DRAFT'
             OR (si.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date = (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
             OR (si.order_status = 'COMPLETED'
                 AND si.confirmed_at >= now() - make_interval(days => (
                     SELECT COALESCE(MAX(setting_value::int), 7) FROM system_settings
                     WHERE setting_key = 'return.max_days'))))
            """;

    /** Tài khoản quầy có được xem hóa đơn này không (chi tiết, in lại, đổi/trả) */
    public boolean isVisibleToStaff(long invoiceId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT 1 FROM sales_invoices si WHERE si.sales_invoice_id = ? AND " + STAFF_SCOPE)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /* =========================================================
       [148–152] DANH SÁCH ĐƠN + TÌM KIẾM + LỌC
       Tham số null = không lọc. fromDate / toDate dạng yyyy-MM-dd (giờ VN).
       Trả về: {total, page, pageSize, rows:[{...}]}
       ========================================================= */
    public Map<String, Object> search(String keyword, String fromDate, String toDate,
                                      Integer methodId, String status, int page, boolean viewAll) throws SQLException {
        return search(keyword, fromDate, toDate, methodId, status, page, PAGE_SIZE, viewAll);
    }

    /** size = số đơn / trang do màn hình tính theo chiều cao cửa sổ, giới hạn 5–50 */
    public Map<String, Object> search(String keyword, String fromDate, String toDate,
                                      Integer methodId, String status, int page, int size, boolean viewAll) throws SQLException {
        int pageSize = Math.min(50, Math.max(5, size));
        String sql = """
                SELECT si.sales_invoice_id, si.invoice_no, si.created_at, si.order_status, si.payment_status,
                       si.return_status, si.refund_status, si.has_exchange, si.has_defect,
                       si.has_rejected_return, si.is_restocked,
                       -- Thu ngân = người thu tiền (chưa thu thì người lập đơn): "mã NV · họ tên"
                       COALESCE(ocf.operator_code || ' · ' || ocf.full_name,
                                oc.operator_code || ' · ' || oc.full_name, u.full_name) AS cashier_name,
                       (SELECT COALESCE(SUM(l.quantity * l.unit_price), 0)
                        FROM sales_invoice_lines l
                        WHERE l.sales_invoice_id = si.sales_invoice_id) AS total_amount,
                       (SELECT string_agg(DISTINCT pm.method_name, ' + ')
                        FROM payments p JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                        WHERE p.sales_invoice_id = si.sales_invoice_id
                          AND p.status = 'SUCCESS' AND p.payment_kind = 'CHARGE') AS payment_methods,
                       EXISTS (SELECT 1 FROM payments p
                               WHERE p.sales_invoice_id = si.sales_invoice_id
                                 AND p.status = 'SUCCESS' AND p.payment_kind = 'REFUND') AS refunded,
                       -- còn hạn đổi/trả: đã xác nhận, chưa quá return.max_days
                       (si.order_status = 'COMPLETED' AND si.confirmed_at + make_interval(days => (
                            SELECT COALESCE(MAX(setting_value::int), 7) FROM system_settings
                            WHERE setting_key = 'return.max_days')) > now()) AS in_return_window,
                       COUNT(*) OVER () AS total_rows
                FROM sales_invoices si
                JOIN users u ON u.user_id = si.created_by
                LEFT JOIN operators ocf ON ocf.operator_id = si.confirmed_operator_id
                LEFT JOIN operators oc  ON oc.operator_id  = si.created_operator_id
                WHERE """ + BASE_FILTER + """
                  AND (CAST(? AS TEXT) IS NULL OR """ + STATUS_FILTER + """
                  )
                ORDER BY si.created_at DESC, si.sales_invoice_id DESC
                LIMIT ? OFFSET ?
                """;
        String method = methodId == null ? null : methodId.toString();
        List<Map<String, Object>> rows = new ArrayList<>();
        int total = 0;
        Map<String, Object> counts = new LinkedHashMap<>();
        try (Connection con = connect()) {
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                int i = setBaseFilter(ps, keyword, fromDate, toDate, method, viewAll);
                ps.setString(i++, status);
                ps.setString(i++, status);
                ps.setInt(i++, pageSize);
                ps.setInt(i, (page - 1) * pageSize);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        total = rs.getInt("total_rows");
                        Map<String, Object> row = new LinkedHashMap<>();
                        row.put("salesInvoiceId", rs.getLong("sales_invoice_id"));
                        row.put("invoiceNo", rs.getString("invoice_no"));
                        row.put("createdAt", rs.getObject("created_at", OffsetDateTime.class));
                        row.put("orderStatus", rs.getString("order_status"));        // DRAFT | COMPLETED | CANCELLED
                        row.put("paymentStatus", rs.getString("payment_status"));
                        row.put("returnStatus", rs.getString("return_status"));
                        row.put("refundStatus", rs.getString("refund_status"));
                        row.put("hasExchange", rs.getBoolean("has_exchange"));
                        row.put("hasDefect", rs.getBoolean("has_defect"));
                        row.put("hasRejectedReturn", rs.getBoolean("has_rejected_return"));
                        row.put("restocked", rs.getObject("is_restocked"));      // null | true | false
                        row.put("refunded", rs.getBoolean("refunded"));
                        row.put("inReturnWindow", rs.getBoolean("in_return_window"));
                        row.put("cashierName", rs.getString("cashier_name"));
                        row.put("totalAmount", rs.getBigDecimal("total_amount"));
                        row.put("paymentMethods", rs.getString("payment_methods"));
                        rows.add(row);
                    }
                }
            }
            // Số đơn trên các tab lọc nhanh: cùng bộ lọc mã / ngày / thanh toán, không tính ô trạng thái
            String sqlCounts = """
                    SELECT COUNT(*) AS all_count,
                           COUNT(*) FILTER (WHERE si.order_status = 'DRAFT' AND si.reserved_until IS NULL) AS draft,
                           COUNT(*) FILTER (WHERE si.order_status = 'DRAFT' AND si.reserved_until IS NOT NULL) AS reserved,
                           COUNT(*) FILTER (WHERE si.order_status = 'COMPLETED') AS completed,
                           COUNT(*) FILTER (WHERE si.return_status <> 'NONE' OR si.has_exchange) AS after_sale,
                           COUNT(*) FILTER (WHERE si.order_status = 'CANCELLED') AS cancelled
                    FROM sales_invoices si
                    WHERE """ + BASE_FILTER;
            try (PreparedStatement ps = con.prepareStatement(sqlCounts)) {
                setBaseFilter(ps, keyword, fromDate, toDate, method, viewAll);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    counts.put("ALL", rs.getInt("all_count"));
                    counts.put("DRAFT", rs.getInt("draft"));
                    counts.put("RESERVED", rs.getInt("reserved"));
                    counts.put("COMPLETED", rs.getInt("completed"));
                    counts.put("AFTER_SALE", rs.getInt("after_sale"));
                    counts.put("CANCELLED", rs.getInt("cancelled"));
                }
            }
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("total", total);
        result.put("page", page);
        result.put("pageSize", pageSize);
        result.put("counts", counts);
        result.put("rows", rows);
        return result;
    }

    /** Lọc mã HĐ hoặc SĐT khách thành viên (149, 10/12), khoảng ngày (150), phương thức (151), phạm vi xem của quầy. 9 tham số. */
    private static final String BASE_FILTER = """
            (CAST(? AS TEXT) IS NULL OR EXISTS (
                 SELECT 1 FROM (SELECT CAST(? AS TEXT) AS k) kw
                 WHERE si.invoice_no ILIKE '%' || kw.k || '%'
                    OR EXISTS (SELECT 1 FROM customers c
                               WHERE c.customer_id = si.customer_id AND c.phone LIKE '%' || kw.k || '%')))
              AND (CAST(? AS DATE) IS NULL
                   OR si.created_at >= CAST(? AS DATE)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
              AND (CAST(? AS DATE) IS NULL
                   OR si.created_at <  (CAST(? AS DATE) + 1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')
              AND (CAST(? AS INT) IS NULL OR EXISTS (
                     SELECT 1 FROM payments p
                     WHERE p.sales_invoice_id = si.sales_invoice_id AND p.status = 'SUCCESS'
                       AND p.payment_kind = 'CHARGE' AND p.payment_method_id = CAST(? AS INT)))
              AND (CAST(? AS BOOLEAN) OR """ + STAFF_SCOPE + """
              )
            """;

    /**
     * Ô trạng thái (152). Tab nhanh: DRAFT, COMPLETED, AFTER_SALE (có đổi / trả), CANCELLED.
     * Lọc chuyên sâu: PARTIALLY_PAID, EXCHANGED, RETURNED (trả hàng / hoàn tiền), DEFECT; mã cũ vẫn nhận.
     */
    // Bọc trong ngoặc: text block bỏ dấu cách cuối dòng, ghép "OR " + "CASE" sẽ thành "ORCASE"
    private static final String STATUS_FILTER = """
            (CASE CAST(? AS TEXT)
                 WHEN 'DRAFT'          THEN si.order_status = 'DRAFT' AND si.reserved_until IS NULL
                 WHEN 'RESERVED'       THEN si.order_status = 'DRAFT' AND si.reserved_until IS NOT NULL
                 WHEN 'COMPLETED'      THEN si.order_status = 'COMPLETED'
                 WHEN 'CANCELLED'      THEN si.order_status = 'CANCELLED'
                 WHEN 'AFTER_SALE'     THEN si.return_status <> 'NONE' OR si.has_exchange
                 WHEN 'PARTIALLY_PAID' THEN si.payment_status = 'PARTIALLY_PAID'
                 WHEN 'OVERPAID'       THEN si.payment_status = 'OVERPAID'
                 WHEN 'RETURNED'       THEN si.return_status <> 'NONE' OR si.refund_status <> 'NONE'
                 WHEN 'EXCHANGED'      THEN si.has_exchange
                 WHEN 'REFUNDED'       THEN si.refund_status <> 'NONE'
                 WHEN 'DEFECT'         THEN si.has_defect
                 WHEN 'REJECTED'       THEN si.has_rejected_return
                 ELSE false END)
            """;

    private static int setBaseFilter(PreparedStatement ps, String keyword, String fromDate, String toDate,
                                     String method, boolean viewAll) throws SQLException {
        ps.setString(1, keyword);
        ps.setString(2, keyword);
        ps.setString(3, fromDate);
        ps.setString(4, fromDate);
        ps.setString(5, toDate);
        ps.setString(6, toDate);
        ps.setString(7, method);
        ps.setString(8, method);
        ps.setBoolean(9, viewAll);                       // chủ: xem toàn bộ
        return 10;
    }

    /**
     * ĐỐI CHIẾU TIỀN MẶT CUỐI NGÀY theo người thao tác (08/12, chỉ xem). Ngày theo giờ VN, theo paid_at:
     *   cashIn      thu tiền mặt (amount = số phải thu, đã trừ tiền thối)
     *   cashRefund  hoàn tiền mặt (đổi / trả, hoàn thu dư)
     *   cashBack    thối tiền mặt khi khách chuyển khoản dư tại quầy (change_amount của giao dịch online)
     *   cashNet     tiền mặt phải có trong két = cashIn - cashRefund - cashBack (chưa gồm tiền đầu ca)
     *   transferIn / transferRefund  để tham khảo; cấn trừ đổi hàng (EXCHANGE_CREDIT) không tính
     */
    public List<Map<String, Object>> cashDay(java.time.LocalDate date) throws SQLException {
        String sql = """
                WITH d AS (SELECT (CAST(? AS date)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh') AS s)
                SELECT COALESCE(op.operator_code || ' · ' || op.full_name, u.full_name, 'Hệ thống') AS staff_name,
                       COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'CHARGE' AND pm.method_code = 'CASH'), 0) AS cash_in,
                       COUNT(*) FILTER (WHERE p.payment_kind = 'CHARGE' AND pm.method_code = 'CASH')::int AS cash_in_count,
                       COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'REFUND' AND pm.method_code = 'CASH'), 0) AS cash_refund,
                       COUNT(*) FILTER (WHERE p.payment_kind = 'REFUND' AND pm.method_code = 'CASH')::int AS cash_refund_count,
                       COALESCE(SUM(p.change_amount) FILTER (WHERE p.payment_kind = 'CHARGE' AND pm.is_online
                                                               AND p.cash_received IS NOT NULL), 0) AS cash_back,
                       COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'CHARGE' AND pm.is_online), 0) AS transfer_in,
                       COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'REFUND'
                                                        AND pm.method_code IN ('BANK_TRANSFER_MANUAL', 'SEPAY')), 0) AS transfer_refund
                FROM payments p CROSS JOIN d
                JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                LEFT JOIN operators op  ON op.operator_id = p.operator_id
                LEFT JOIN users u       ON u.user_id = p.confirmed_by
                WHERE p.status = 'SUCCESS' AND pm.method_code <> 'EXCHANGE_CREDIT'
                  AND p.paid_at >= d.s AND p.paid_at < d.s + INTERVAL '1 day'
                GROUP BY 1
                ORDER BY 1
                """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = connect(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setObject(1, date);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    BigDecimal in = rs.getBigDecimal("cash_in"), refund = rs.getBigDecimal("cash_refund"),
                            back = rs.getBigDecimal("cash_back");
                    m.put("staffName", rs.getString("staff_name"));
                    m.put("cashIn", in);
                    m.put("cashInCount", rs.getInt("cash_in_count"));
                    m.put("cashRefund", refund);
                    m.put("cashRefundCount", rs.getInt("cash_refund_count"));
                    m.put("cashBack", back);
                    m.put("cashNet", in.subtract(refund).subtract(back));
                    m.put("transferIn", rs.getBigDecimal("transfer_in"));
                    m.put("transferRefund", rs.getBigDecimal("transfer_refund"));
                    list.add(m);
                }
            }
        }
        return list;
    }

    /** Ô lọc "Thanh toán" (151) */
    public List<Map<String, Object>> findPaymentMethods() throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT payment_method_id, method_name FROM payment_methods ORDER BY payment_method_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt(1));
                m.put("name", rs.getString(2));
                list.add(m);
            }
        }
        return list;
    }

    /* =========================================================
       [153] THÔNG TIN HỦY + SỐ LẦN IN LẠI (phần còn lại của chi tiết dùng SalesOrderDAO)
       ========================================================= */
    public Map<String, Object> findExtra(long invoiceId) throws SQLException {
        String sql = """
                SELECT si.cancelled_at, si.cancel_reason, si.is_restocked, cu.full_name AS cancelled_by_name,
                       (SELECT COUNT(*) FROM audit_logs a
                        WHERE a.entity_type = 'sales_invoices' AND a.entity_id = si.sales_invoice_id
                          AND a.action = 'REPRINT_INVOICE') AS reprint_count,
                       (SELECT COALESCE(SUM(a.quantity), 0) FROM sales_line_allocations a
                        JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                        WHERE l.sales_invoice_id = si.sales_invoice_id) AS allocated_qty
                FROM sales_invoices si
                LEFT JOIN users cu ON cu.user_id = si.cancelled_by
                WHERE si.sales_invoice_id = ?
                """;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                Map<String, Object> m = new LinkedHashMap<>();
                if (!rs.next()) return m;
                m.put("cancelledAt", rs.getObject("cancelled_at", OffsetDateTime.class));
                m.put("cancelReason", rs.getString("cancel_reason"));
                m.put("restocked", rs.getObject("is_restocked"));
                m.put("cancelledByName", rs.getString("cancelled_by_name"));
                m.put("reprintCount", rs.getInt("reprint_count"));
                m.put("allocatedQty", rs.getInt("allocated_qty"));      // số túi sẽ hoàn kho nếu hủy
                return m;
            }
        }
    }

    /* =========================================================
       [147] IN LẠI HÓA ĐƠN: ghi nhật ký, trả về số lần đã in lại (kể cả lần này)
       ========================================================= */
    public int logReprint(long invoiceId, int userId) throws SQLException {
        try (Connection con = connect()) {
            try (PreparedStatement ps = con.prepareStatement(
                                        "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ?")) {
                ps.setLong(1, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                    if (!"COMPLETED".equals(rs.getString(1))) {
                        throw new IllegalArgumentException("Chỉ in lại được đơn đã xác nhận");
                    }
                }
            }
            writeAudit(con, userId, "REPRINT_INVOICE", invoiceId, null);
                        try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE sales_invoices SET print_count = print_count + 1 WHERE sales_invoice_id = ?")) {
                ps.setLong(1, invoiceId);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = con.prepareStatement("""
                    SELECT COUNT(*) FROM audit_logs
                    WHERE entity_type = 'sales_invoices' AND entity_id = ? AND action = 'REPRINT_INVOICE'
                    """)) {
                ps.setLong(1, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        }
    }

    private void writeAudit(Connection con, int userId, String action, long invoiceId, String reason)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                VALUES (?, ?, 'sales_invoices', ?,
                        CASE WHEN CAST(? AS TEXT) IS NULL THEN NULL ELSE jsonb_build_object('reason', CAST(? AS TEXT)) END)
                """)) {
            ps.setInt(1, userId);
            ps.setString(2, action);
            ps.setLong(3, invoiceId);
            ps.setString(4, reason);
            ps.setString(5, reason);
            ps.executeUpdate();
        }
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}