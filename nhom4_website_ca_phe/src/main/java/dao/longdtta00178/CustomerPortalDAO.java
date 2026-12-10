package dao.longdtta00178;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uri.DBConnect;
import util.longdtta00178.CustomerSettings;

/**
 * Dữ liệu cho trang thành viên (khách tự xem, bước 6). Mọi truy vấn đều lọc theo customer_id của phiên khách,
 * khách chỉ thấy đơn của chính mình.
 */
public class CustomerPortalDAO {

    /* =========================================================
       LỊCH SỬ ĐƠN (phân trang)
       ========================================================= */
    public Map<String, Object> orders(long customerId, int page, int size) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        try (Connection con = connect()) {
            m.put("items", rows(con, """
                    SELECT t.sales_invoice_id, t.invoice_no, t.confirmed_at, t.net_amount, t.discount_amount,
                           t.return_status,
                           (SELECT COALESCE(SUM(l.quantity), 0) FROM sales_invoice_lines l
                            WHERE l.sales_invoice_id = t.sales_invoice_id) AS bag_count,
                           EXISTS (SELECT 1 FROM sales_returns r WHERE r.new_invoice_id = t.sales_invoice_id) AS is_exchange
                    FROM v_sales_invoice_totals t
                    WHERE t.customer_id = ? AND t.order_status = 'COMPLETED'
                    ORDER BY t.confirmed_at DESC, t.sales_invoice_id DESC
                    LIMIT ? OFFSET ?
                    """, customerId, size, (long) page * size));
            m.put("total", ((Number) rows(con, """
                    SELECT COUNT(*) AS n FROM sales_invoices WHERE customer_id = ? AND order_status = 'COMPLETED'
                    """, customerId).get(0).get("n")).longValue());
        }
        m.put("page", page);
        m.put("size", size);
        return m;
    }

    /* =========================================================
       CHI TIẾT 1 HÓA ĐƠN (chỉ đơn của khách)
       ========================================================= */
    public Map<String, Object> invoice(long customerId, long invoiceId) throws SQLException {
        try (Connection con = connect()) {
            List<Map<String, Object>> head = rows(con, """
                    SELECT t.sales_invoice_id, t.invoice_no, t.confirmed_at, t.total_amount, t.discount_amount,
                           t.discount_reclaim, t.net_amount, t.payment_status, t.return_status
                    FROM v_sales_invoice_totals t
                    WHERE t.sales_invoice_id = ? AND t.customer_id = ? AND t.order_status = 'COMPLETED'
                    """, invoiceId, customerId);
            if (head.isEmpty()) return null;
            Map<String, Object> m = head.get(0);
            m.put("lines", rows(con, """
                    SELECT n.sales_line_id, v.variant_name, l.weight_g, n.quantity, n.unit_price,
                           n.gross_amount, n.discount_amount, n.gross_amount - n.discount_amount AS net_amount,
                           (SELECT string_agg(lo.lot_code || ' (HSD ' || to_char(lo.expiry_date, 'DD/MM/YYYY') || ')', ', '
                                              ORDER BY lo.expiry_date)
                            FROM sales_line_allocations a JOIN lots lo ON lo.lot_id = a.lot_id
                            WHERE a.sales_line_id = n.sales_line_id) AS lots
                    FROM v_sales_line_net n
                    JOIN sales_invoice_lines l ON l.sales_line_id = n.sales_line_id
                    JOIN product_variants v    ON v.variant_id = n.variant_id
                    WHERE n.sales_invoice_id = ?
                    ORDER BY n.sales_line_id
                    """, invoiceId));
            m.put("payments", rows(con, """
                    SELECT pm.method_name, p.payment_kind, p.amount, p.paid_at
                    FROM payments p JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                    WHERE p.sales_invoice_id = ? AND p.status = 'SUCCESS'
                    ORDER BY p.paid_at, p.payment_id
                    """, invoiceId));
            m.put("returns", rows(con, """
                    SELECT r.return_no, r.request_type, r.status, r.created_at, ni.invoice_no AS new_invoice_no
                    FROM sales_returns r LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                    WHERE r.sales_invoice_id = ?
                    ORDER BY r.created_at
                    """, invoiceId));
            return m;
        }
    }

    /* =========================================================
       TRUY XUẤT LÔ: các lô khách đã mua (để biết túi mình thuộc lô nào, hạn dùng)
       ========================================================= */
    public List<Map<String, Object>> lots(long customerId) throws SQLException {
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT p.lot_code, lo.roast_date, lo.expiry_date, v.variant_name, lo.weight_g,
                           SUM(p.quantity) AS quantity, MAX(p.confirmed_at) AS last_bought_at,
                           string_agg(DISTINCT p.invoice_no, ', ') AS invoice_nos
                    FROM v_customer_lot_purchases p
                    JOIN lots lo            ON lo.lot_id = p.lot_id
                    JOIN product_variants v ON v.variant_id = p.variant_id
                    WHERE p.customer_id = ?
                    GROUP BY p.lot_code, lo.roast_date, lo.expiry_date, v.variant_name, lo.weight_g
                    ORDER BY MAX(p.confirmed_at) DESC
                    """, customerId);
        }
    }

    /* =========================================================
       TIẾN ĐỘ HẠNG
       spend = chi tiêu 12 tháng, cộng ngay khi mua, trừ ngay khi trả (v_customer_spend).
       rewardFrom = lần lên hạng gần nhất còn trong thời gian đổi trả: ưu đãi hạng dùng được từ lúc này.
       ========================================================= */
    public Map<String, Object> tier(long customerId) throws SQLException {
        int delay = CustomerSettings.getInt("tier.reward_delay_days", 7);
        try (Connection con = connect()) {
            Map<String, Object> m = rows(con, """
                    SELECT c.tier_since, c.tier_until, t.tier_code, t.tier_name, t.color_hex, t.min_spend, t.sort_order,
                           COALESCE(s.spend_12m, 0) AS spend_12m, COALESCE(s.invoice_count, 0) AS invoice_count
                    FROM customers c
                    LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                    LEFT JOIN v_customer_spend s ON s.customer_id = c.customer_id
                    WHERE c.customer_id = ?
                    """, customerId).get(0);
            List<Map<String, Object>> up = rows(con, """
                    SELECT h.created_at + make_interval(days => ?) AS reward_from, t.tier_name
                    FROM customer_tier_history h JOIN membership_tiers t ON t.tier_id = h.to_tier_id
                    WHERE h.customer_id = ? AND h.reason = 'UP' AND h.reverted_at IS NULL
                      AND h.created_at > now() - make_interval(days => ?)
                    ORDER BY h.created_at DESC LIMIT 1
                    """, delay, customerId, delay);
            if (!up.isEmpty()) {
                m.put("rewardFrom", up.get(0).get("rewardFrom"));
                m.put("rewardTier", up.get(0).get("tierName"));
            }
            BigDecimal spend = (BigDecimal) m.get("spend12m");
            List<Map<String, Object>> next = rows(con, """
                    SELECT tier_code, tier_name, color_hex, min_spend FROM membership_tiers
                    WHERE is_active AND min_spend > ? ORDER BY min_spend LIMIT 1
                    """, spend);
            if (!next.isEmpty()) {
                Map<String, Object> n = next.get(0);
                n.put("remaining", ((BigDecimal) n.get("minSpend")).subtract(spend));
                m.put("next", n);
            }
            return m;
        }
    }

    /* =========================================================
       LỰA CHỌN NHẬN TIN HIỆN TẠI (dòng mới nhất mỗi mục đích)
       ========================================================= */
    public List<Map<String, Object>> consents(long customerId) throws SQLException {
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT DISTINCT ON (purpose) purpose, granted, policy_version, created_at
                    FROM customer_consents WHERE customer_id = ?
                    ORDER BY purpose, created_at DESC, consent_id DESC
                    """, customerId);
        }
    }

    /* =========================================================
       XÓA TÀI KHOẢN = ẨN DANH HÓA (Luật BVDLCN 2025)
       - Hóa đơn giữ lại (sổ sách) nhưng không còn gắn với người thật: customers bị xóa SĐT, tên, email, ngày sinh.
       - Xóa tài khoản đăng nhập, OTP theo SĐT; xóa IP / trình duyệt trong các dòng đồng ý; xóa tên / SĐT ghi trên phiếu trả.
       - Voucher cá nhân còn dùng được thì thu hồi.
       - Đang có phiếu đổi trả chờ xử lý thì chưa cho xóa.
       ========================================================= */
    public void anonymize(long customerId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                List<Map<String, Object>> c = rows(con,
                        "SELECT phone, status FROM customers WHERE customer_id = ? FOR UPDATE", customerId);
                if (c.isEmpty() || "DELETED".equals(c.get(0).get("status"))) {
                    throw new IllegalArgumentException("Tài khoản không tồn tại hoặc đã xóa");
                }
                String phone = (String) c.get(0).get("phone");
                if (!rows(con, "SELECT 1 FROM sales_returns WHERE customer_id = ? AND status = 'PENDING'", customerId).isEmpty()) {
                    throw new IllegalStateException("Bạn đang có phiếu đổi / trả chờ cửa hàng xử lý, hãy xóa tài khoản sau khi phiếu xong");
                }
                exec(con, "DELETE FROM customer_accounts WHERE customer_id = ?", customerId);
                exec(con, "DELETE FROM customer_otps WHERE phone = ?", phone);
                exec(con, "UPDATE customer_consents SET ip_address = NULL, user_agent = NULL WHERE customer_id = ?", customerId);
                exec(con, "UPDATE sales_returns SET customer_name = NULL, customer_phone = NULL WHERE customer_id = ?", customerId);
                exec(con, """
                        UPDATE vouchers SET status = 'REVOKED', revoked_at = now(), revoke_note = 'Khách xóa tài khoản'
                        WHERE customer_id = ? AND status = 'ACTIVE'
                        """, customerId);
                exec(con, """
                        UPDATE customers
                        SET status = 'DELETED', phone = NULL, display_name = NULL, email = NULL, birth_date = NULL,
                            anonymized_at = now(), updated_at = now()
                        WHERE customer_id = ?
                        """, customerId);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* ========================================================= */
    /** Chạy câu SELECT, trả danh sách Map với khóa camelCase (sales_invoice_id -> salesInvoiceId). */
    private static List<Map<String, Object>> rows(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> list = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int c = 1; c <= md.getColumnCount(); c++) {
                        Object v = switch (md.getColumnType(c)) {
                            case java.sql.Types.TIMESTAMP_WITH_TIMEZONE, java.sql.Types.TIMESTAMP ->
                                    rs.getObject(c, OffsetDateTime.class);
                            case java.sql.Types.DATE -> rs.getObject(c, LocalDate.class);
                            default -> rs.getObject(c);
                        };
                        m.put(camel(md.getColumnLabel(c)), v);
                    }
                    list.add(m);
                }
                return list;
            }
        }
    }

    private static void exec(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            ps.executeUpdate();
        }
    }

    private static String camel(String s) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char ch : s.toCharArray()) {
            if (ch == '_') { up = true; continue; }
            b.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return b.toString();
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
