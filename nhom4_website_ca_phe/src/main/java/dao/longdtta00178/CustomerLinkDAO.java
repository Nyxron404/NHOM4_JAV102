package dao.longdtta00178;

import service.longdtta00178.TierService;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import uri.DBConnect;
import util.longdtta00178.CustomerSettings;
import util.longdtta00178.PhoneUtil;

/**
 * Gắn khách thành viên vào hóa đơn tại quầy (bước 4 phần khách hàng).
 * <ul>
 *   <li>Nhân viên hỏi SĐT, tra ra tên + hạng để khách xác nhận, rồi gắn. Không tạo tài khoản hộ khách.</li>
 *   <li>Gắn / gỡ được khi đơn còn chờ (DRAFT) hoặc trong customer.counter_link_minutes (10) phút sau xác nhận.</li>
 *   <li>Đơn khách tự nhận bằng QR (QR_CLAIM) thì quầy không đổi được.</li>
 *   <li>Đơn đổi hàng lấy khách theo đơn gốc, không gắn tay.</li>
 *   <li>Gắn xong thì xóa token QR nhận đơn (đơn đã có chủ).</li>
 * </ul>
 * Mỗi lần gắn / gỡ ghi audit_logs (CUSTOMER_LINK / CUSTOMER_UNLINK).
 */
public class CustomerLinkDAO {

    /* =========================================================
       TRA CỨU THEO SĐT (nhân viên quầy, quyền CUSTOMER_LOOKUP)
       Chỉ trả đủ để khách xác nhận: tên, hạng. Không trả email, ngày sinh.
       ========================================================= */
    public Map<String, Object> lookup(String rawPhone) throws SQLException {
        String phone = PhoneUtil.normalize(rawPhone);
        if (phone == null) throw new IllegalArgumentException("Số điện thoại phải gồm 10 số, bắt đầu bằng 0");
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT c.customer_id, c.display_name, c.status, t.tier_name, t.color_hex
                     FROM customers c
                     LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                     WHERE c.phone = ?
                     """)) {
            ps.setString(1, phone);
            try (ResultSet rs = ps.executeQuery()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("phone", phone);
                if (!rs.next()) {
                    m.put("found", false);
                    return m;
                }
                m.put("found", true);
                m.put("customerId", rs.getLong("customer_id"));
                m.put("displayName", rs.getString("display_name"));
                m.put("status", rs.getString("status"));
                m.put("tierName", rs.getString("tier_name"));
                m.put("tierColor", rs.getString("color_hex"));
                return m;
            }
        }
    }

    /* =========================================================
       KHÁCH ĐANG GẮN VỚI ĐƠN (màn bán hàng vẽ ô khách + nút gắn / gỡ)
       ========================================================= */
    public Map<String, Object> ofInvoice(long invoiceId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT si.order_status, si.confirmed_at, si.customer_link_method, si.customer_linked_at,
                            c.customer_id, c.display_name, c.phone, t.tier_name, t.color_hex,
                            EXISTS (SELECT 1 FROM sales_returns r WHERE r.new_invoice_id = si.sales_invoice_id) AS is_exchange,
                            GREATEST(0, CEIL(EXTRACT(EPOCH FROM (si.confirmed_at + make_interval(mins => ?) - now()))))::int AS seconds_left
                     FROM sales_invoices si
                     LEFT JOIN customers c ON c.customer_id = si.customer_id
                     LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                     WHERE si.sales_invoice_id = ?
                     """)) {
            ps.setInt(1, CustomerSettings.getInt("customer.counter_link_minutes", 10));
            ps.setLong(2, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                Map<String, Object> m = new LinkedHashMap<>();
                String status = rs.getString("order_status");
                boolean exchange = rs.getBoolean("is_exchange");
                long cid = rs.getLong("customer_id");
                boolean linked = !rs.wasNull();
                m.put("invoiceId", invoiceId);
                m.put("linked", linked);
                if (linked) {
                    m.put("customerId", cid);
                    m.put("displayName", rs.getString("display_name"));
                    m.put("phone", PhoneUtil.mask(rs.getString("phone")));
                    m.put("tierName", rs.getString("tier_name"));
                    m.put("tierColor", rs.getString("color_hex"));
                    m.put("linkMethod", rs.getString("customer_link_method"));
                    m.put("linkedAt", rs.getObject("customer_linked_at", OffsetDateTime.class));
                }
                int secondsLeft = rs.getInt("seconds_left");
                boolean editable = !exchange && ("DRAFT".equals(status)
                        || ("COMPLETED".equals(status) && secondsLeft > 0));
                m.put("exchangeInvoice", exchange);
                m.put("canLink", editable && !linked);
                m.put("canUnlink", editable && linked && "COUNTER".equals(rs.getString("customer_link_method")));
                m.put("secondsLeft", "DRAFT".equals(status) ? null : secondsLeft);
                return m;
            }
        }
    }

    /* =========================================================
       GẮN KHÁCH
       ========================================================= */
    public void link(long invoiceId, long customerId, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                LinkState s = lockInvoice(con, invoiceId);
                s.checkEditable();
                if (s.customerId != null && s.customerId == customerId) {
                    con.rollback();
                    return;                                      // đã gắn đúng khách
                }
                if (s.customerId != null) {
                    throw new IllegalArgumentException("Đơn đang gắn khách khác, hãy gỡ trước rồi gắn lại");
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT status FROM customers WHERE customer_id = ? FOR SHARE")) {
                    ps.setLong(1, customerId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy khách hàng");
                        if (!"ACTIVE".equals(rs.getString(1))) {
                            throw new IllegalArgumentException("Tài khoản khách đang bị khóa hoặc đã xóa");
                        }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_invoices
                        SET customer_id = ?, customer_linked_at = now(), customer_link_method = 'COUNTER',
                            claim_token_hash = NULL, claim_expires_at = NULL
                        WHERE sales_invoice_id = ?
                        """)) {
                    ps.setLong(1, customerId);
                    ps.setLong(2, invoiceId);
                    ps.executeUpdate();
                }
                audit(con, userId, "CUSTOMER_LINK", "sales_invoices", invoiceId,
                        "{\"customerId\":" + customerId + "}");
                con.commit();
                TierService.afterCustomer(customerId);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* =========================================================
       GỠ KHÁCH (gắn nhầm). Đơn đang dùng voucher cá nhân của khách thì phải gỡ voucher trước.
       ========================================================= */
    public void unlink(long invoiceId, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                LinkState s = lockInvoice(con, invoiceId);
                s.checkEditable();
                if (s.customerId == null) {
                    con.rollback();
                    return;
                }
                if (!"COUNTER".equals(s.linkMethod)) {
                    throw new IllegalArgumentException("Khách đã tự nhận đơn bằng QR, quầy không gỡ được");
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT 1 FROM voucher_redemptions vr
                        JOIN vouchers v ON v.voucher_id = vr.voucher_id
                        WHERE vr.sales_invoice_id = ? AND vr.status IN ('HELD','APPLIED') AND v.customer_id IS NOT NULL
                        """)) {
                    ps.setLong(1, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            throw new IllegalArgumentException("Đơn đang dùng mã giảm giá riêng của khách, hãy gỡ mã trước");
                        }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_invoices
                        SET customer_id = NULL, customer_linked_at = NULL, customer_link_method = NULL
                        WHERE sales_invoice_id = ?
                        """)) {
                    ps.setLong(1, invoiceId);
                    ps.executeUpdate();
                }
                audit(con, userId, "CUSTOMER_UNLINK", "sales_invoices", invoiceId,
                        "{\"customerId\":" + s.customerId + "}");
                con.commit();
                TierService.afterCustomer(s.customerId);   // gỡ nhầm khách: trừ lại chi tiêu
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * Đơn đổi hàng / phiếu trả lấy khách theo đơn gốc. Gọi trong transaction của SalesReturnDAO
     * (lập phiếu, lập lại đơn đổi). newInvoiceId null = phiếu trả không đổi hàng.
     */
    public static void copyFromOriginal(Connection con, long originalInvoiceId, Long newInvoiceId, long returnId)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE sales_returns r SET customer_id = si.customer_id
                FROM sales_invoices si
                WHERE si.sales_invoice_id = ? AND r.sales_return_id = ? AND si.customer_id IS NOT NULL
                """)) {
            ps.setLong(1, originalInvoiceId);
            ps.setLong(2, returnId);
            ps.executeUpdate();
        }
        if (newInvoiceId == null) return;
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE sales_invoices n
                SET customer_id = o.customer_id, customer_linked_at = now(),
                    customer_link_method = o.customer_link_method
                FROM sales_invoices o
                WHERE o.sales_invoice_id = ? AND n.sales_invoice_id = ? AND o.customer_id IS NOT NULL
                """)) {
            ps.setLong(1, originalInvoiceId);
            ps.setLong(2, newInvoiceId);
            ps.executeUpdate();
        }
    }

    /* ========================================================= */
    /** Trạng thái đơn để quyết định gắn / gỡ (đã khóa FOR UPDATE). */
    private static final class LinkState {
        String orderStatus;
        OffsetDateTime confirmedAt;
        Long customerId;
        String linkMethod;
        boolean exchangeInvoice;
        int windowMinutes;

        void checkEditable() {
            if (exchangeInvoice) {
                throw new IllegalArgumentException("Đơn đổi hàng lấy khách theo đơn gốc, không gắn / gỡ ở đây");
            }
            if ("DRAFT".equals(orderStatus)) return;
            if (!"COMPLETED".equals(orderStatus) || confirmedAt == null) {
                throw new IllegalArgumentException("Đơn đã hủy, không gắn khách được");
            }
            if (confirmedAt.plusMinutes(windowMinutes).isBefore(OffsetDateTime.now())) {
                throw new IllegalArgumentException("Đã quá " + windowMinutes
                        + " phút sau khi xác nhận, khách hãy quét QR trên hóa đơn để tự nhận đơn");
            }
        }
    }

    private static LinkState lockInvoice(Connection con, long invoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT si.order_status, si.confirmed_at, si.customer_id, si.customer_link_method,
                       EXISTS (SELECT 1 FROM sales_returns r WHERE r.new_invoice_id = si.sales_invoice_id) AS is_exchange
                FROM sales_invoices si
                WHERE si.sales_invoice_id = ?
                FOR UPDATE OF si
                """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                LinkState s = new LinkState();
                s.orderStatus = rs.getString(1);
                s.confirmedAt = rs.getObject(2, OffsetDateTime.class);
                long cid = rs.getLong(3);
                s.customerId = rs.wasNull() ? null : cid;
                s.linkMethod = rs.getString(4);
                s.exchangeInvoice = rs.getBoolean(5);
                s.windowMinutes = CustomerSettings.getInt("customer.counter_link_minutes", 10);
                return s;
            }
        }
    }

    /** Nhật ký theo tài khoản nhân viên (user_id); không dùng operator / PIN nữa. */
    private static void audit(Connection con, int userId, String action, String entityType, long entityId,
                              String detailJson) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                VALUES (?, ?, ?, ?, CAST(? AS JSONB))
                """)) {
            ps.setInt(1, userId);
            ps.setString(2, action);
            ps.setString(3, entityType);
            ps.setLong(4, entityId);
            ps.setString(5, detailJson);
            ps.executeUpdate();
        }
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
