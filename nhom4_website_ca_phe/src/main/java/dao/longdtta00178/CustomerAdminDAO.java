package dao.longdtta00178;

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

/**
 * Quản lý khách thành viên cho chủ cửa hàng (quyền CUSTOMER_MANAGE).
 * Chủ chỉ xem / khóa / mở khóa; không sửa thông tin cá nhân thay khách, không tạo tài khoản hộ.
 */
public class CustomerAdminDAO {

    /* =========================================================
       12/12 KHÁCH QUEN SẮP HẾT CÀ PHÊ (công cụ cho chủ, không tự nhắn khách)
       Ngày dự kiến hết lấy từ view v_customer_reorder. Lấy khách sắp hết trong reorder.notice_days ngày
       tới và khách đã quá ngày tối đa 30 ngày (lâu hơn coi như đã bỏ, không nhắc).
       ========================================================= */
    public List<Map<String, Object>> reorder() throws SQLException {
        try (Connection con = connect()) {
            return rows(con, """
                    WITH t AS (SELECT (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS today,
                                      fn_fresh_days('reorder.notice_days', 3) AS notice)
                    SELECT c.customer_id, c.display_name, c.phone,
                           r.orders, r.last_date, r.last_grams, r.grams_per_day, r.cycle_days, r.due_date,
                           (r.due_date - t.today) AS days_left,
                           (SELECT si.invoice_no FROM sales_invoices si WHERE si.sales_invoice_id = r.last_invoice_id) AS last_invoice_no,
                           (SELECT string_agg(p.product_name || ' ' || g.grind_name || ' x' || l.quantity, ', '
                                              ORDER BY l.sales_line_id)
                            FROM sales_invoice_lines l
                            JOIN product_variants v ON v.variant_id = l.variant_id
                            JOIN products p ON p.product_id = v.product_id
                            JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
                            WHERE l.sales_invoice_id = r.last_invoice_id) AS last_items,
                           COALESCE((SELECT cc.granted FROM customer_consents cc
                                     WHERE cc.customer_id = c.customer_id AND cc.purpose = 'PROMOTION'
                                     ORDER BY cc.created_at DESC LIMIT 1), false) AS promotion_ok
                    FROM v_customer_reorder r
                    JOIN customers c ON c.customer_id = r.customer_id
                    CROSS JOIN t
                    WHERE c.status = 'ACTIVE'
                      AND r.due_date <= t.today + t.notice
                      AND r.due_date >= t.today - 30
                    ORDER BY r.due_date, c.customer_id
                    """);
        }
    }

    /* =========================================================
       DANH SÁCH + LỌC (SĐT / tên, hạng, trạng thái) + đếm theo hạng
       ========================================================= */
    public Map<String, Object> list(String keyword, String tierCode, String status, int page, int size) throws SQLException {
        String kw = keyword == null ? null : keyword.strip().replaceAll("[\\s.\\-]", "");
        String where = """
                WHERE c.status <> 'DELETED'
                  AND (CAST(? AS TEXT) IS NULL OR c.phone LIKE '%' || CAST(? AS TEXT) || '%'
                       OR lower(c.display_name) LIKE '%' || lower(CAST(? AS TEXT)) || '%')
                  AND (CAST(? AS TEXT) IS NULL OR t.tier_code = CAST(? AS TEXT))
                  AND (CAST(? AS TEXT) IS NULL OR c.status = CAST(? AS TEXT))
                """;
        Object[] p = {blank(kw), blank(kw), blank(keyword == null ? null : keyword.strip()),
                      blank(tierCode), blank(tierCode), blank(status), blank(status)};
        Map<String, Object> m = new LinkedHashMap<>();
        try (Connection con = connect()) {
            Object[] pl = new Object[p.length + 2];
            System.arraycopy(p, 0, pl, 0, p.length);
            pl[p.length] = size;
            pl[p.length + 1] = (long) page * size;
            m.put("items", rows(con, """
                    SELECT c.customer_id, c.display_name, c.phone, c.status, c.created_at, c.tier_until,
                           t.tier_code, t.tier_name, t.color_hex,
                           COALESCE(s.spend_12m, 0) AS spend_12m,
                           (SELECT COUNT(*) FROM sales_invoices si
                            WHERE si.customer_id = c.customer_id AND si.order_status = 'COMPLETED') AS invoice_count,
                           (SELECT MAX(si.confirmed_at) FROM sales_invoices si
                            WHERE si.customer_id = c.customer_id AND si.order_status = 'COMPLETED') AS last_order_at
                    FROM customers c
                    LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                    LEFT JOIN v_customer_spend s ON s.customer_id = c.customer_id
                    """ + where + """
                    ORDER BY last_order_at DESC NULLS LAST, c.customer_id DESC
                    LIMIT ? OFFSET ?
                    """, pl));
            m.put("total", ((Number) rows(con, "SELECT COUNT(*) AS n FROM customers c "
                    + "LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id " + where, p).get(0).get("n")).longValue());
            m.put("tiers", rows(con, """
                    SELECT t.tier_code, t.tier_name, t.color_hex,
                           COUNT(c.customer_id) FILTER (WHERE c.status <> 'DELETED') AS customers
                    FROM membership_tiers t LEFT JOIN customers c ON c.tier_id = t.tier_id
                    WHERE t.is_active
                    GROUP BY t.tier_id ORDER BY t.sort_order
                    """));
            m.put("summary", rows(con, """
                    SELECT COUNT(*) FILTER (WHERE status <> 'DELETED') AS total,
                           COUNT(*) FILTER (WHERE status = 'LOCKED') AS locked,
                           COUNT(*) FILTER (WHERE status <> 'DELETED' AND created_at > now() - interval '30 days') AS new_30d,
                           (SELECT setting_value FROM system_settings WHERE setting_key = 'tier.last_run_date') AS tier_last_run
                    FROM customers
                    """).get(0));
        }
        m.put("page", page);
        m.put("size", size);
        return m;
    }

    /* =========================================================
       CHI TIẾT 1 KHÁCH: hồ sơ, đơn gần đây, lịch sử hạng, lựa chọn nhận tin
       ========================================================= */
    public Map<String, Object> detail(long customerId) throws SQLException {
        try (Connection con = connect()) {
            List<Map<String, Object>> head = rows(con, """
                    SELECT c.customer_id, c.display_name, c.phone, c.email, c.birth_date, c.status, c.created_at,
                           c.tier_since, c.tier_until, t.tier_name, t.color_hex,
                           COALESCE(s.spend_12m, 0) AS spend_12m, a.last_login_at, a.locked_until,
                           (a.customer_id IS NOT NULL AND a.password_hash IS NULL) AS no_password,
                           cu.full_name AS created_by_name
                    FROM customers c
                    LEFT JOIN membership_tiers t   ON t.tier_id = c.tier_id
                    LEFT JOIN v_customer_spend s   ON s.customer_id = c.customer_id
                    LEFT JOIN customer_accounts a  ON a.customer_id = c.customer_id
                    LEFT JOIN users cu             ON cu.user_id = a.created_by_user_id
                    WHERE c.customer_id = ? AND c.status <> 'DELETED'
                    """, customerId);
            if (head.isEmpty()) return null;
            Map<String, Object> m = head.get(0);
            m.put("orders", rows(con, """
                    SELECT t.sales_invoice_id, t.invoice_no, t.confirmed_at, t.net_amount, t.return_status,
                           si.customer_link_method
                    FROM v_sales_invoice_totals t JOIN sales_invoices si ON si.sales_invoice_id = t.sales_invoice_id
                    WHERE t.customer_id = ? AND t.order_status = 'COMPLETED'
                    ORDER BY t.confirmed_at DESC LIMIT 20
                    """, customerId));
            m.put("tierHistory", rows(con, """
                    SELECT h.created_at, h.reason, h.spend_12m, f.tier_name AS from_name, tt.tier_name AS to_name,
                           u.full_name AS changed_by_name, h.note
                    FROM customer_tier_history h
                    LEFT JOIN membership_tiers f  ON f.tier_id = h.from_tier_id
                    LEFT JOIN membership_tiers tt ON tt.tier_id = h.to_tier_id
                    LEFT JOIN users u             ON u.user_id = h.changed_by
                    WHERE h.customer_id = ?
                    ORDER BY h.created_at DESC LIMIT 20
                    """, customerId));
            m.put("consents", rows(con, """
                    SELECT DISTINCT ON (purpose) purpose, granted, created_at
                    FROM customer_consents WHERE customer_id = ?
                    ORDER BY purpose, created_at DESC, consent_id DESC
                    """, customerId));
            return m;
        }
    }

    /* =========================================================
       KHÓA / MỞ KHÓA (khách gian lận, tranh chấp). Ghi audit_logs.
       ========================================================= */
    public void setStatus(long customerId, boolean lock, String note, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                int n;
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE customers SET status = ?, updated_at = now()
                        WHERE customer_id = ? AND status = ?
                        """)) {
                    ps.setString(1, lock ? "LOCKED" : "ACTIVE");
                    ps.setLong(2, customerId);
                    ps.setString(3, lock ? "ACTIVE" : "LOCKED");
                    n = ps.executeUpdate();
                }
                if (n == 0) throw new IllegalArgumentException(lock ? "Khách không ở trạng thái hoạt động" : "Khách không bị khóa");
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, ?, 'customers', ?, jsonb_build_object('note', CAST(? AS TEXT)))
                        """)) {
                    ps.setInt(1, userId);
                    ps.setString(2, lock ? "CUSTOMER_LOCK" : "CUSTOMER_UNLOCK");
                    ps.setLong(3, customerId);
                    ps.setString(4, note);
                    ps.executeUpdate();
                }
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* ========================================================= */
    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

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
