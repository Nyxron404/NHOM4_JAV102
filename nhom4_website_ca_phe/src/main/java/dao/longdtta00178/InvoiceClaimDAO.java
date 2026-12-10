package dao.longdtta00178;

import service.longdtta00178.TierService;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uri.DBConnect;
import util.longdtta00178.CustomerCrypto;
import util.longdtta00178.CustomerSettings;

/**
 * QR trên hóa đơn để khách tự nhận đơn vào tài khoản (bước 5 phần khách hàng).
 * <ul>
 *   <li>Token ngẫu nhiên in trong QR (/hd/&lt;token&gt;); DB chỉ lưu SHA-256 (claim_token_hash).</li>
 *   <li>Hạn nhận = confirmed_at + customer.claim_days (7) ngày, khớp hạn đổi / trả.</li>
 *   <li>In lại hóa đơn = sinh token mới, token cũ hết dùng.</li>
 *   <li>Nhận đơn bằng 1 câu UPDATE có điều kiện (customer_id IS NULL) nên 2 người quét cùng lúc chỉ 1 người được.</li>
 *   <li>Nhận xong vẫn giữ token để chủ tài khoản quét lại xem hóa đơn; người khác chỉ thấy "đã được nhận".</li>
 *   <li>Đơn đổi hàng / phiếu trả sinh từ đơn này (kể cả nhiều lần đổi nối nhau) được gắn theo.</li>
 * </ul>
 */
public class InvoiceClaimDAO {

    public enum ClaimStatus { CLAIMED, ALREADY_YOURS, TAKEN, EXPIRED, NOT_FOUND }

    public record Issued(String token, OffsetDateTime expiresAt) {}

    /* =========================================================
       SINH TOKEN KHI IN HÓA ĐƠN (nhân viên)
       null = không in QR: đơn đã có khách, chưa xác nhận, hoặc quá hạn nhận.
       ========================================================= */
    public Issued issue(long invoiceId) throws SQLException {
        int days = CustomerSettings.getInt("customer.claim_days", 7);
        String token = CustomerCrypto.randomToken();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     UPDATE sales_invoices
                     SET claim_token_hash = ?, claim_expires_at = confirmed_at + make_interval(days => ?)
                     WHERE sales_invoice_id = ? AND order_status = 'COMPLETED' AND customer_id IS NULL
                       AND confirmed_at + make_interval(days => ?) > now()
                     RETURNING claim_expires_at
                     """)) {
            ps.setString(1, CustomerCrypto.sha256Hex(token));
            ps.setInt(2, days);
            ps.setLong(3, invoiceId);
            ps.setInt(4, days);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new Issued(token, rs.getObject(1, OffsetDateTime.class)) : null;
            }
        }
    }

    /* =========================================================
       XEM TRƯỚC KHI QUÉT (không cần đăng nhập)
       viewerCustomerId = khách đang đăng nhập (null nếu chưa).
       Chi tiết đơn chỉ hiện khi: chưa ai nhận và còn hạn (người cầm hóa đơn), hoặc đúng chủ tài khoản đã nhận.
       ========================================================= */
    public Map<String, Object> preview(String token, Long viewerCustomerId) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        if (!validToken(token)) {
            m.put("state", "NOT_FOUND");
            return m;
        }
        try (Connection con = connect()) {
            long invoiceId;
            Long owner;
            boolean expired;
            try (PreparedStatement ps = con.prepareStatement("""
                    SELECT t.sales_invoice_id, t.invoice_no, t.confirmed_at, t.net_amount, t.customer_id,
                           si.claim_expires_at, si.claim_expires_at <= now() AS expired
                    FROM sales_invoices si
                    JOIN v_sales_invoice_totals t ON t.sales_invoice_id = si.sales_invoice_id
                    WHERE si.claim_token_hash = ? AND si.order_status = 'COMPLETED'
                    """)) {
                ps.setString(1, CustomerCrypto.sha256Hex(token));
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        m.put("state", "NOT_FOUND");
                        return m;
                    }
                    invoiceId = rs.getLong("sales_invoice_id");
                    long c = rs.getLong("customer_id");
                    owner = rs.wasNull() ? null : c;
                    expired = rs.getBoolean("expired");
                    m.put("invoiceNo", rs.getString("invoice_no"));
                    m.put("confirmedAt", rs.getObject("confirmed_at", OffsetDateTime.class));
                    m.put("netAmount", rs.getBigDecimal("net_amount"));
                    m.put("claimExpiresAt", rs.getObject("claim_expires_at", OffsetDateTime.class));
                }
            }
            // OPEN = chưa ai nhận, còn hạn | ALREADY_YOURS | TAKEN = người khác đã nhận | EXPIRED
            String state;
            if (owner != null) state = owner.equals(viewerCustomerId) ? "ALREADY_YOURS" : "TAKEN";
            else state = expired ? "EXPIRED" : "OPEN";
            m.put("state", state);
            if (!"OPEN".equals(state) && !"ALREADY_YOURS".equals(state)) {
                m.remove("netAmount");
                return m;
            }
            m.put("lines", lines(con, invoiceId));
            return m;
        }
    }

    /* =========================================================
       NHẬN ĐƠN (khách đã đăng nhập)
       ========================================================= */
    public ClaimStatus claim(String token, long customerId) throws SQLException {
        if (!validToken(token)) return ClaimStatus.NOT_FOUND;
        String hash = CustomerCrypto.sha256Hex(token);
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Long invoiceId = null;
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_invoices
                        SET customer_id = ?, customer_linked_at = now(), customer_link_method = 'QR_CLAIM'
                        WHERE claim_token_hash = ? AND claim_expires_at > now()
                          AND customer_id IS NULL AND order_status = 'COMPLETED'
                        RETURNING sales_invoice_id
                        """)) {
                    ps.setLong(1, customerId);
                    ps.setString(2, hash);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) invoiceId = rs.getLong(1);
                    }
                }
                if (invoiceId == null) {
                    con.rollback();
                    return whyNot(hash, customerId);
                }
                propagate(con, invoiceId, customerId);
                con.commit();
                TierService.afterCustomer(customerId);    // đơn vừa nhận được cộng chi tiêu ngay
                return ClaimStatus.CLAIMED;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Gắn khách cho các phiếu trả + đơn đổi sinh ra từ đơn vừa nhận (đệ quy theo chuỗi đổi hàng). */
    private static void propagate(Connection con, long invoiceId, long customerId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                WITH RECURSIVE chain AS (
                    SELECT r.sales_return_id, r.new_invoice_id FROM sales_returns r WHERE r.sales_invoice_id = ?
                    UNION
                    SELECT r.sales_return_id, r.new_invoice_id
                    FROM sales_returns r JOIN chain c ON r.sales_invoice_id = c.new_invoice_id
                ), upd_returns AS (
                    UPDATE sales_returns SET customer_id = ?
                    WHERE sales_return_id IN (SELECT sales_return_id FROM chain) AND customer_id IS NULL
                )
                UPDATE sales_invoices
                SET customer_id = ?, customer_linked_at = now(), customer_link_method = 'QR_CLAIM',
                    claim_token_hash = NULL, claim_expires_at = NULL
                WHERE sales_invoice_id IN (SELECT new_invoice_id FROM chain WHERE new_invoice_id IS NOT NULL)
                  AND customer_id IS NULL
                """)) {
            ps.setLong(1, invoiceId);
            ps.setLong(2, customerId);
            ps.setLong(3, customerId);
            ps.executeUpdate();
        }
    }

    private ClaimStatus whyNot(String hash, long customerId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT customer_id, claim_expires_at <= now() FROM sales_invoices
                     WHERE claim_token_hash = ? AND order_status = 'COMPLETED'
                     """)) {
            ps.setString(1, hash);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return ClaimStatus.NOT_FOUND;
                long owner = rs.getLong(1);
                if (!rs.wasNull()) return owner == customerId ? ClaimStatus.ALREADY_YOURS : ClaimStatus.TAKEN;
                return rs.getBoolean(2) ? ClaimStatus.EXPIRED : ClaimStatus.NOT_FOUND;
            }
        }
    }

    private static List<Map<String, Object>> lines(Connection con, long invoiceId) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT v.variant_name, l.weight_g, l.quantity, l.unit_price
                FROM sales_invoice_lines l
                JOIN product_variants v ON v.variant_id = l.variant_id
                WHERE l.sales_invoice_id = ?
                ORDER BY l.sales_line_id
                """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("variantName", rs.getString(1));
                    m.put("weightG", rs.getObject(2));
                    m.put("quantity", rs.getInt(3));
                    m.put("unitPrice", rs.getBigDecimal(4));
                    list.add(m);
                }
            }
        }
        return list;
    }

    /** Token do CustomerCrypto.randomToken sinh: 43 ký tự base64 url-safe. Chặn chuỗi lạ trước khi băm / truy vấn. */
    public static boolean validToken(String token) {
        return token != null && token.matches("[A-Za-z0-9_-]{43}");
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
