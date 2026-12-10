package dao.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import uri.DBConnect;

/**
 * CHỨNG TỪ HOÀN TIỀN (08/12) - bảng refund_proofs, 1-1 với dòng REFUND trong payments.
 *   Hoàn tay (nút Hoàn tiền ở trang Đổi / trả):
 *     - Tiền mặt   : người nhận + ảnh phiếu chi đã có chữ ký người nhận
 *     - Chuyển khoản: người nhận + ngân hàng, 4 số cuối tài khoản, chủ tài khoản, mã giao dịch, ảnh giao dịch
 *   Tự thối tại quầy (lập phiếu trả tại quầy, xác nhận đơn đổi khi khách có mặt): chỉ lưu người nhận lấy từ phiếu.
 *   Người nhận khác người đứng tên phiếu: bắt buộc ghi lý do.
 *   Mã giao dịch và ảnh (sha256) không dùng lại được cho khoản hoàn khác.
 */
public class RefundProofDAO {

    public static final Pattern PHONE = Pattern.compile("^(\\+84|0)[0-9]{9,10}$");
    private static final Pattern LAST4 = Pattern.compile("^[0-9]{4}$");
    private static final Pattern TXN = Pattern.compile("^[A-Za-z0-9._/-]{4,60}$");

    /** Chứng từ người hoàn nhập trên form */
    public static class Proof {
        public String receiverName;
        public String receiverPhone;
        public String receiverNote;      // người nhận khác người đứng tên phiếu
        public String bankName;
        public String accountLast4;
        public String accountHolder;
        public String txnRef;
        public String note;
        public String imageUrl;
        public String imagePublicId;
        public String imageSha256;
    }

    /**
     * Kiểm tra chứng từ theo phương thức hoàn.
     * slipName / slipPhone: khách đứng tên phiếu đổi / trả (null với hoàn tiền thu dư của đơn).
     */
    public static void validate(Proof p, String methodCode, String slipName, String slipPhone) {
        if (p == null) throw new IllegalArgumentException("Thiếu thông tin người nhận tiền");
        p.receiverName = trim(p.receiverName);
        p.receiverPhone = trim(p.receiverPhone);
        p.receiverNote = trim(p.receiverNote);
        p.bankName = trim(p.bankName);
        p.accountLast4 = trim(p.accountLast4);
        p.accountHolder = trim(p.accountHolder);
        p.txnRef = trim(p.txnRef);
        p.note = trim(p.note);
        if (p.receiverName == null) throw new IllegalArgumentException("Nhập tên người nhận tiền");
        if (p.receiverName.length() > 100) throw new IllegalArgumentException("Tên người nhận tối đa 100 ký tự");
        if (p.receiverPhone == null || !PHONE.matcher(p.receiverPhone).matches()) {
            throw new IllegalArgumentException("Số điện thoại người nhận không hợp lệ (VD 0912345678)");
        }
        boolean other = slipPhone != null
                && (!slipPhone.equals(p.receiverPhone) || !sameName(slipName, p.receiverName));
        // 10/12: khách đã xác thực OTP lúc lập phiếu, người nhận hộ không bắt buộc ghi lý do (ghi thì lưu lại)
        if (!other) p.receiverNote = null;
        if (p.receiverNote != null && p.receiverNote.length() > 300) throw new IllegalArgumentException("Lý do tối đa 300 ký tự");
        if (p.note != null && p.note.length() > 500) throw new IllegalArgumentException("Ghi chú tối đa 500 ký tự");

        if ("BANK_TRANSFER_MANUAL".equals(methodCode)) {
            if (p.bankName == null) throw new IllegalArgumentException("Nhập ngân hàng nhận tiền");
            if (p.accountLast4 == null || !LAST4.matcher(p.accountLast4).matches()) {
                throw new IllegalArgumentException("Nhập đúng 4 số cuối tài khoản nhận");
            }
            if (p.accountHolder == null) throw new IllegalArgumentException("Nhập tên chủ tài khoản nhận");
            if (p.txnRef == null || !TXN.matcher(p.txnRef).matches()) {
                throw new IllegalArgumentException("Nhập mã giao dịch chuyển khoản (4-60 ký tự chữ, số)");
            }
            if (p.imageUrl == null) throw new IllegalArgumentException("Chụp ảnh màn hình giao dịch chuyển khoản");
        } else if ("CASH".equals(methodCode)) {
            p.bankName = null;
            p.accountLast4 = null;
            p.accountHolder = null;
            p.txnRef = null;
            if (p.imageUrl == null) throw new IllegalArgumentException("Chụp ảnh phiếu chi đã có chữ ký người nhận");
        } else {
            throw new IllegalArgumentException("Phương thức hoàn không hợp lệ");
        }
    }

    /** Ghi chứng từ cho khoản hoàn vừa tạo (cùng transaction). Trùng mã giao dịch / ảnh -> báo lỗi. */
    public static void insert(Connection con, long paymentId, Proof p, int userId) throws SQLException {
        if (p.txnRef != null && exists(con, "SELECT 1 FROM refund_proofs WHERE upper(bank_txn_ref) = upper(?)", p.txnRef)) {
            throw new IllegalArgumentException("Mã giao dịch " + p.txnRef + " đã dùng cho khoản hoàn khác");
        }
        if (p.imageSha256 != null && exists(con, "SELECT 1 FROM refund_proofs WHERE image_sha256 = ?", p.imageSha256)) {
            throw new IllegalArgumentException("Ảnh này đã làm chứng từ cho khoản hoàn khác, chụp ảnh mới");
        }
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO refund_proofs (payment_id, receiver_name, receiver_phone, receiver_note, bank_name,
                                           account_last4, account_holder, bank_txn_ref, image_url, image_public_id,
                                           image_sha256, note, created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """)) {
            ps.setLong(1, paymentId);
            ps.setString(2, p.receiverName);
            ps.setString(3, p.receiverPhone);
            ps.setString(4, p.receiverNote);
            ps.setString(5, p.bankName);
            ps.setString(6, p.accountLast4);
            ps.setString(7, p.accountHolder);
            ps.setString(8, p.txnRef);
            ps.setString(9, p.imageUrl);
            ps.setString(10, p.imagePublicId);
            ps.setString(11, p.imageSha256);
            ps.setString(12, p.note);
            ps.setInt(13, userId);
            ps.executeUpdate();
        }
    }

    /**
     * Tự thối tại quầy: người nhận = chủ tài khoản gắn với phiếu (khách đang có mặt, đã xác thực OTP).
     * Phiếu cũ không có tài khoản thì bỏ qua.
     */
    public static void insertAuto(Connection con, long paymentId, long returnId, Integer userId, String note)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO refund_proofs (payment_id, receiver_name, receiver_phone, note, is_auto, created_by)
                SELECT ?, cu.display_name, cu.phone, ?, true, ?
                FROM sales_returns r
                JOIN customers cu ON cu.customer_id = r.customer_id
                WHERE r.sales_return_id = ? AND cu.display_name IS NOT NULL
                  AND cu.phone ~ '^(\\+84|0)[0-9]{9,10}$'
                """)) {
            ps.setLong(1, paymentId);
            ps.setString(2, note);
            ps.setObject(3, userId, Types.INTEGER);
            ps.setLong(4, returnId);
            ps.executeUpdate();
        }
    }

    /** Ảnh đã từng làm chứng từ? (kiểm tra ngay lúc tải ảnh lên) */
    public boolean hashUsed(String sha256) throws SQLException {
        try (Connection con = connect()) {
            return exists(con, "SELECT 1 FROM refund_proofs WHERE image_sha256 = ?", sha256);
        }
    }

    /* =========================================================
       TRA CỨU: mọi khoản hoàn thật (không tính cấn trừ đổi hàng) kèm chứng từ
       ========================================================= */
    private static final String SQL_REFUNDS = """
            SELECT p.payment_id, p.amount, p.paid_at, pm.method_code, pm.method_name,
                   si.sales_invoice_id, si.invoice_no, r.sales_return_id, r.return_no,
                   (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = r.customer_id) AS slip_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) AS slip_phone,
                   f.receiver_name, f.receiver_phone, f.receiver_note, f.bank_name, f.account_last4, f.account_holder,
                   f.bank_txn_ref, f.image_url, f.note AS proof_note, f.is_auto, f.created_at AS proof_at,
                   (f.payment_id IS NOT NULL) AS has_proof,
                   COALESCE(op.operator_code || ' · ' || op.full_name, u.full_name) AS refunded_by_name
            FROM payments p
            JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
            JOIN sales_invoices si  ON si.sales_invoice_id = p.sales_invoice_id
            LEFT JOIN sales_returns r  ON r.sales_return_id = p.sales_return_id
            LEFT JOIN refund_proofs f  ON f.payment_id = p.payment_id
            LEFT JOIN users u          ON u.user_id = p.confirmed_by
            LEFT JOIN operators op     ON op.operator_id = p.operator_id
            WHERE p.payment_kind = 'REFUND' AND p.status = 'SUCCESS' AND pm.method_code <> 'EXCHANGE_CREDIT'
            """;

    /** Tìm theo SĐT (người nhận / tài khoản khách của phiếu), mã giao dịch, số hóa đơn, mã phiếu */
    public List<Map<String, Object>> search(String keyword) throws SQLException {
        String k = trim(keyword);
        if (k == null || k.length() < 3) throw new IllegalArgumentException("Nhập ít nhất 3 ký tự để tra cứu");
        try (Connection con = connect()) {
            return list(con, SQL_REFUNDS + """
                      AND (f.receiver_phone LIKE '%' || ? || '%' OR (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) LIKE '%' || ? || '%'
                           OR f.bank_txn_ref ILIKE '%' || ? || '%' OR si.invoice_no ILIKE '%' || ? || '%'
                           OR r.return_no ILIKE '%' || ? || '%' OR f.receiver_name ILIKE '%' || ? || '%')
                    ORDER BY p.paid_at DESC NULLS LAST
                    LIMIT 50
                    """, k, k, k, k, k, k);
        }
    }

    /** Khoản đã hoàn trước đây của đơn này hoặc của SĐT này (người nhận / tài khoản khách) (cảnh báo khi lập phiếu / hoàn tiền) */
    public List<Map<String, Object>> prior(Long invoiceId, String phone) throws SQLException {
        String ph = trim(phone);
        if (invoiceId == null && ph == null) return List.of();
        try (Connection con = connect()) {
            return list(con, SQL_REFUNDS + """
                      AND (si.sales_invoice_id = CAST(? AS BIGINT)
                           OR (CAST(? AS TEXT) IS NOT NULL AND (f.receiver_phone = ? OR (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) = ?)))
                    ORDER BY p.paid_at DESC NULLS LAST
                    LIMIT 20
                    """, invoiceId, ph, ph, ph);
        }
    }

    /**
     * Chủ bổ sung chứng từ cho khoản hoàn cũ chưa có (trước 08/12). Không sửa chứng từ đã có.
     */
    public void attach(long paymentId, Proof p, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> row = one(con, """
                        SELECT pm.method_code, (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_phone, si.invoice_no,
                               EXISTS (SELECT 1 FROM refund_proofs f WHERE f.payment_id = p.payment_id) AS has_proof
                        FROM payments p
                        JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                        JOIN sales_invoices si  ON si.sales_invoice_id = p.sales_invoice_id
                        LEFT JOIN sales_returns r ON r.sales_return_id = p.sales_return_id
                        WHERE p.payment_id = ? AND p.payment_kind = 'REFUND' AND p.status = 'SUCCESS'
                        FOR UPDATE OF p
                        """, paymentId);
                if (row == null) throw new IllegalArgumentException("Không tìm thấy khoản hoàn tiền");
                if (Boolean.TRUE.equals(row.get("hasProof"))) throw new IllegalArgumentException("Khoản hoàn này đã có chứng từ");
                String method = (String) row.get("methodCode");
                validate(p, method, (String) row.get("customerName"), (String) row.get("customerPhone"));
                insert(con, paymentId, p, userId);
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, 'ATTACH_REFUND_PROOF', 'payments', ?, jsonb_build_object('invoiceNo', CAST(? AS TEXT)))
                        """)) {
                    ps.setInt(1, userId);
                    ps.setLong(2, paymentId);
                    ps.setString(3, (String) row.get("invoiceNo"));
                    ps.executeUpdate();
                }
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* ---------- Hàm phụ ---------- */

    private static boolean sameName(String a, String b) {
        return norm(a).equals(norm(b));
    }

    private static String norm(String s) {
        if (s == null) return "";
        String n = Normalizer.normalize(s.trim().toLowerCase(), Normalizer.Form.NFC);
        return n.replaceAll("\\s+", " ");
    }

    private static String trim(String s) {
        if (s == null) return null;
        s = s.strip();
        return s.isEmpty() ? null : s;
    }

    private static boolean exists(Connection con, String sql, String value) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, value);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static List<Map<String, Object>> list(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                if (params[i] == null) ps.setNull(i + 1, Types.VARCHAR);
                else ps.setObject(i + 1, params[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int c = 1; c <= md.getColumnCount(); c++) {
                        Object v = "timestamptz".equals(md.getColumnTypeName(c))
                                ? rs.getObject(c, java.time.OffsetDateTime.class) : rs.getObject(c);
                        row.put(camel(md.getColumnLabel(c)), v);
                    }
                    rows.add(row);
                }
            }
        }
        return rows;
    }

    private static Map<String, Object> one(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> rows = list(con, sql, params);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String camel(String column) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char ch : column.toCharArray()) {
            if (ch == '_') { up = true; continue; }
            sb.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return sb.toString();
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
