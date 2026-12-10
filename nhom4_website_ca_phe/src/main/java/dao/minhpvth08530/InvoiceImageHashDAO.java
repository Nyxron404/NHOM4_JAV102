package dao.minhpvth08530;

import uri.DBConnect;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HexFormat;

/**
 * Mã SHA-256 của ảnh hóa đơn nhập (purchase_invoices.invoice_image_sha256) - minhpvth08530, 10/12/2026.
 * Dùng để cảnh báo khi quét / nhập lại một ảnh hóa đơn đã dùng cho phiếu nhập khác.
 * Trang Nhập hàng (PurchaseController của Long) gọi trước khi lưu phiếu và sau khi lưu xong.
 */
public final class InvoiceImageHashDAO {

    /** Câu lỗi bắt đầu bằng chuỗi này thì trang Nhập hàng hỏi lại và gửi lại với force=1 */
    public static final String DUPLICATE_PREFIX = "Ảnh hóa đơn này đã dùng";

    private InvoiceImageHashDAO() {
    }

    /** SHA-256 (hex thường) của ảnh gốc: cùng 1 file ảnh thì cùng mã. */
    public static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Câu báo phiếu nhập (chưa hủy) gần nhất có cùng ảnh, hoặc null nếu chưa có.
     * Lỗi kết nối thì trả null: không chặn người dùng chỉ vì không kiểm tra được.
     */
    public static String duplicateMessage(String hash) {
        if (hash == null) {
            return null;
        }
        try (Connection conn = DBConnect.getConnection();
             PreparedStatement ps = conn.prepareStatement("""
                     SELECT pi.invoice_no, to_char(pi.invoice_date, 'DD/MM/YYYY') AS invoice_day, pi.status,
                            s.supplier_name,
                            to_char(pi.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY HH24:MI') AS created_text,
                            u.full_name
                     FROM purchase_invoices pi
                     JOIN suppliers s ON s.supplier_id = pi.supplier_id
                     LEFT JOIN users u ON u.user_id = pi.created_by
                     WHERE pi.invoice_image_sha256 = ? AND pi.status <> 'CANCELLED'
                     ORDER BY pi.created_at DESC
                     LIMIT 1
                     """)) {
            ps.setString(1, hash);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                String by = rs.getString("full_name");
                return DUPLICATE_PREFIX + " cho phiếu nhập " + rs.getString("invoice_no")
                        + " (" + rs.getString("supplier_name") + ", ngày HĐ " + rs.getString("invoice_day")
                        + ", " + ("CONFIRMED".equals(rs.getString("status")) ? "đã nhập kho" : "đang nháp")
                        + (by == null ? "" : ", " + by) + " lúc " + rs.getString("created_text") + ").";
            }
        } catch (SQLException e) {
            return null;
        }
    }

    /** Ghi mã ảnh cho phiếu vừa tạo. */
    public static void save(long invoiceId, String hash) throws SQLException {
        if (hash == null) {
            return;
        }
        try (Connection conn = DBConnect.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "UPDATE purchase_invoices SET invoice_image_sha256 = ? WHERE purchase_invoice_id = ?")) {
            ps.setString(1, hash);
            ps.setLong(2, invoiceId);
            ps.executeUpdate();
        }
    }
}
