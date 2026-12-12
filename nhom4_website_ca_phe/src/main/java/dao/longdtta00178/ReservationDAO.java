package dao.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uri.DBConnect;

/**
 * 12/12 Đặt giữ hàng: danh mục đang bán cho khách, thêm hàng vào đơn theo biến thể (tự chọn lô như POS),
 * khách tự đặt giữ ở trang thành viên, xem / hủy đơn giữ của mình.
 * Đơn giữ = đơn chờ có reserved_until (xem SalesOrderDAO.reserve).
 */
public class ReservationDAO {

    public static final int MAX_BAGS = 20;              // tổng túi tối đa 1 đơn đặt giữ
    public static final int MAX_OPEN_PER_CUSTOMER = 2;  // khách tự đặt: tối đa 2 đơn đang giữ

    private final SalesLotDAO lotDao = new SalesLotDAO();
    private final SalesOrderDAO orderDao = new SalesOrderDAO();

    /** Lô bán được (giống POS): có giá, có ngày rang, còn hạn bán, chưa quá độ tươi */
    private static final String SELLABLE_LOTS = """
            FROM v_lot_available a
            JOIN lots lo ON lo.lot_id = a.lot_id
            JOIN product_variants v ON v.variant_id = a.variant_id
            JOIN products pr ON pr.product_id = v.product_id
            JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
            LEFT JOIN v_lot_freshness f ON f.lot_id = lo.lot_id
            WHERE v.status = 'ACTIVE'
              AND lo.sale_price IS NOT NULL AND lo.roast_date IS NOT NULL
              AND lo.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(lo.lot_id)
              AND a.on_hand_qty > 0 AND a.available_qty > 0
            """;

    /** Danh mục còn hàng theo biến thể + khối lượng (giá thấp nhất trong các lô, số túi còn giữ được) */
    public List<Map<String, Object>> catalog() throws SQLException {
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT v.variant_id, lo.weight_g, pr.product_name, v.variant_name, g.grind_name,
                           g.is_whole_bean AS whole_bean,
                           MIN(fn_lot_sell_price(lo.lot_id)) AS price,
                           SUM(a.available_qty)::int AS qty
                    """ + SELLABLE_LOTS + """
                    GROUP BY v.variant_id, lo.weight_g, pr.product_name, v.variant_name, g.grind_name, g.is_whole_bean
                    ORDER BY pr.product_name, g.is_whole_bean DESC, g.grind_name, lo.weight_g
                    """);
        }
    }

    /** "12:250:2,15:500:1" -> [[12,250,2],[15,500,1]] (biến thể : khối lượng : số túi) */
    public static List<int[]> parseItems(String raw) {
        List<int[]> list = new ArrayList<>();
        if (raw == null || raw.isBlank()) throw new IllegalArgumentException("Chưa chọn hàng nào");
        int total = 0;
        for (String part : raw.split(",")) {
            String[] p = part.strip().split(":");
            if (p.length != 3) throw new IllegalArgumentException("Danh sách hàng không hợp lệ");
            int[] it = {Integer.parseInt(p[0].strip()), Integer.parseInt(p[1].strip()), Integer.parseInt(p[2].strip())};
            if (it[2] < 1) throw new IllegalArgumentException("Số túi phải từ 1");
            total += it[2];
            list.add(it);
        }
        if (total > MAX_BAGS) throw new IllegalArgumentException("Đặt giữ tối đa " + MAX_BAGS + " túi một lần");
        return list;
    }

    /**
     * Thêm hàng vào đơn chờ theo biến thể + khối lượng: tự chọn lô theo thứ tự POS (cận hạn / ngon nhất / HSD gần).
     * Không đủ hàng thì báo lỗi (nơi gọi quyết định hủy đơn hay không).
     */
    public void addItems(long invoiceId, List<int[]> items) throws SQLException {
        for (int[] it : items) {
            List<Map<String, Object>> lots;
            try (Connection con = connect()) {
                lots = rows(con, """
                        SELECT lo.lot_id, a.available_qty AS qty, pr.product_name, g.grind_name,
                               (f.freshness = 'FADING') AS fading, COALESCE(f.sell_rank, 5) AS sell_rank
                        """ + SELLABLE_LOTS + """
                          AND a.variant_id = ? AND lo.weight_g = ?
                        ORDER BY fading DESC, sell_rank, lo.expiry_date, lo.lot_id
                        """, it[0], it[1]);
            }
            int need = it[2];
            int have = lots.stream().mapToInt(l -> ((Number) l.get("qty")).intValue()).sum();
            if (have < need) {
                String name = lots.isEmpty() ? "Sản phẩm đã chọn"
                        : lots.get(0).get("productName") + " " + lots.get(0).get("grindName") + " " + it[1] + "g";
                throw new IllegalArgumentException(name + " chỉ còn " + have + " túi");
            }
            for (Map<String, Object> lot : lots) {
                int take = Math.min(need, ((Number) lot.get("qty")).intValue());
                for (int i = 0; i < take; i++) {
                    lotDao.addLot(invoiceId, ((Number) lot.get("lotId")).longValue(), null, false, false);
                }
                need -= take;
                if (need == 0) break;
            }
        }
    }

    /** Khách tự đặt giữ ở trang thành viên. Trả invoiceNo, reservedUntil. */
    public Map<String, Object> createForCustomer(long customerId, List<int[]> items, String untilLocal, String note)
            throws SQLException {
        int ownerId;
        long invoiceId;
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> c = one(con, """
                        SELECT c.phone, c.display_name, c.status,
                               (SELECT COUNT(*) FROM sales_invoices si WHERE si.customer_id = c.customer_id
                                  AND si.order_status = 'DRAFT' AND si.reserved_until IS NOT NULL) AS open_count,
                               (SELECT u.user_id FROM users u JOIN roles r ON r.role_id = u.role_id
                                 WHERE r.role_code = 'OWNER' ORDER BY u.user_id LIMIT 1) AS owner_id
                        FROM customers c WHERE c.customer_id = ? FOR UPDATE OF c
                        """, customerId);
                if (c == null || !"ACTIVE".equals(c.get("status"))) throw new IllegalArgumentException("Tài khoản không dùng được");
                if (((Number) c.get("openCount")).intValue() >= MAX_OPEN_PER_CUSTOMER) {
                    throw new IllegalArgumentException("Bạn đang có " + MAX_OPEN_PER_CUSTOMER
                            + " đơn đặt giữ. Hãy lấy hàng hoặc hủy bớt trước khi đặt thêm");
                }
                if (c.get("ownerId") == null) throw new IllegalStateException("Cửa hàng chưa có tài khoản chủ");
                ownerId = ((Number) c.get("ownerId")).intValue();
                invoiceId = SalesOrderDAO.insertDraft(con, ownerId, true);
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE sales_invoices SET customer_id = ?, customer_linked_at = now(), customer_link_method = 'COUNTER', "
                                + "reserved_until = now() + interval '10 minutes', reserve_source = 'MEMBER' WHERE sales_invoice_id = ?")) {
                    ps.setLong(1, customerId);
                    ps.setLong(2, invoiceId);
                    ps.executeUpdate();
                }
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
        // Đơn đã ẩn khỏi tab POS (đang giữ tạm 10 phút) -> thêm hàng -> đặt giờ giữ thật
        try {
            addItems(invoiceId, items);
            orderDao.reserve(invoiceId, null, null, untilLocal, note, "MEMBER", null);
        } catch (SQLException | RuntimeException e) {
            try {
                orderDao.cancelPendingOrder(invoiceId, ownerId, "Khách đặt giữ không thành công");
            } catch (Exception ignored) {
                // job tự hủy khi quá giờ giữ tạm
            }
            throw e;
        }
        try (Connection con = connect()) {
            return one(con, "SELECT invoice_no, reserved_until FROM sales_invoices WHERE sales_invoice_id = ?", invoiceId);
        }
    }

    /** Đơn đặt giữ của khách: đang giữ + 10 đơn đã xong / đã hủy gần nhất */
    public List<Map<String, Object>> customerReservations(long customerId) throws SQLException {
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT si.sales_invoice_id, si.invoice_no, si.order_status, si.reserved_until, si.created_at,
                           si.reserve_note, si.cancel_reason,
                           (SELECT COALESCE(SUM(l.quantity * l.unit_price), 0) FROM sales_invoice_lines l
                            WHERE l.sales_invoice_id = si.sales_invoice_id) - COALESCE(si.discount_amount, 0) AS amount,
                           (SELECT string_agg(pr.product_name || ' ' || g.grind_name || ' ' || lo.weight_g || 'g x' || a.quantity,
                                              ', ' ORDER BY a.allocation_id)
                            FROM sales_invoice_lines l
                            JOIN sales_line_allocations a ON a.sales_line_id = l.sales_line_id
                            JOIN lots lo ON lo.lot_id = a.lot_id
                            JOIN product_variants v ON v.variant_id = l.variant_id
                            JOIN products pr ON pr.product_id = v.product_id
                            JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
                            WHERE l.sales_invoice_id = si.sales_invoice_id) AS items
                    FROM sales_invoices si
                    WHERE si.customer_id = ? AND si.reserve_source IS NOT NULL
                    ORDER BY (si.order_status = 'DRAFT' AND si.reserved_until IS NOT NULL) DESC, si.created_at DESC
                    LIMIT 12
                    """, customerId);
        }
    }

    /** Khách hủy đơn đặt giữ của mình (chỉ khi đang giữ) */
    public void cancelByCustomer(long customerId, long invoiceId) throws SQLException {
        int ownerId;
        try (Connection con = connect()) {
            Map<String, Object> r = one(con, """
                    SELECT si.customer_id, si.order_status, si.reserved_until IS NOT NULL AS reserved,
                           (SELECT u.user_id FROM users u JOIN roles ro ON ro.role_id = u.role_id
                             WHERE ro.role_code = 'OWNER' ORDER BY u.user_id LIMIT 1) AS owner_id
                    FROM sales_invoices si WHERE si.sales_invoice_id = ?
                    """, invoiceId);
            if (r == null || r.get("customerId") == null || ((Number) r.get("customerId")).longValue() != customerId) {
                throw new IllegalArgumentException("Không tìm thấy đơn đặt giữ");
            }
            if (!"DRAFT".equals(r.get("orderStatus")) || !Boolean.TRUE.equals(r.get("reserved"))) {
                throw new IllegalArgumentException("Đơn không còn giữ hàng, không hủy được");
            }
            ownerId = ((Number) r.get("ownerId")).intValue();
        }
        orderDao.cancelPendingOrder(invoiceId, ownerId, "Khách hủy đặt giữ");
    }

    /* ---------------------------------------------------------------- JDBC */

    private static Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database");
        return con;
    }

    private static Map<String, Object> one(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> list = rows(con, sql, params);
        return list.isEmpty() ? null : list.get(0);
    }

    private static List<Map<String, Object>> rows(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int c = 1; c <= md.getColumnCount(); c++) {
                        Object v = rs.getObject(c);
                        if (v instanceof java.sql.Timestamp t) v = t.toInstant().toString();
                        else if (v instanceof java.sql.Date d) v = d.toString();
                        m.put(camel(md.getColumnLabel(c)), v);
                    }
                    list.add(m);
                }
            }
        }
        return list;
    }

    private static String camel(String s) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char ch : s.toCharArray()) {
            if (ch == '_') { up = true; continue; }
            sb.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return sb.toString();
    }
}
