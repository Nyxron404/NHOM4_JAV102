package dao.longdtta00178;

import service.longdtta00178.TierService;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import uri.DBConnect;

/**
 * Thanh toán chuyển khoản SePay ở màn bán hàng.
 * 145 tạo giao dịch chờ (VietQR), 174 theo dõi trạng thái, 175 xử lý webhook SePay,
 * 152 ghi nhận chuyển khoản -> đủ tiền thì tự xác nhận đơn + trừ kho (153, 155).
 */
public class SepayDAO {

    private final SalesOrderDAO orderDao = new SalesOrderDAO();

    /* =========================================================
       [133] TẠO GIAO DỊCH CHỜ THANH TOÁN
       Số tiền = còn phải thu. QR cũ còn chờ của đơn bị hủy (133.2).
       Trả về: paymentId, txnRef, amount, invoiceNo
       ========================================================= */
    public Map<String, Object> createPayment(long invoiceId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                String invoiceNo;
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT invoice_no, order_status FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE")) {
                    ps.setLong(1, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                        if (!"DRAFT".equals(rs.getString("order_status"))) {
                            throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy");
                        }
                        invoiceNo = rs.getString("invoice_no");
                    }
                }

                BigDecimal due = dueAmount(con, invoiceId);
                if (due.signum() <= 0) throw new IllegalArgumentException("Đơn trống hoặc đã thu đủ tiền");

                // 133.2 hủy QR cũ còn chờ
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE payments SET status = 'CANCELLED' WHERE sales_invoice_id = ? AND status = 'PENDING'")) {
                    ps.setLong(1, invoiceId);
                    ps.executeUpdate();
                }

                // 133.3 tạo giao dịch chờ
                long paymentId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind)
                        VALUES (?, (SELECT payment_method_id FROM payment_methods
                                    WHERE method_code = 'SEPAY' AND is_active), ?, 'PENDING', 'CHARGE')
                        RETURNING payment_id
                        """)) {
                    ps.setLong(1, invoiceId);
                    ps.setBigDecimal(2, due);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        paymentId = rs.getLong(1);
                    }
                } catch (SQLException e) {
                    if ("23502".equals(e.getSQLState())) {   // payment_method_id NULL = SePay đang tắt
                        throw new IllegalArgumentException("Phương thức SePay đang tắt");
                    }
                    throw e;
                }

                // 145.4 mã giao dịch = nội dung chuyển khoản: chỉ chữ + số, không trùng. VD HD2611190002P15
                String txnRef = invoiceNo.replace("-", "") + "P" + paymentId;
                try (PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO payment_gateway_transactions (payment_id, txn_ref) VALUES (?, ?)")) {
                    ps.setLong(1, paymentId);
                    ps.setString(2, txnRef);
                    ps.executeUpdate();
                }

                SalesOrderDAO.touch(con, invoiceId);         // tạo QR = có thao tác: đơn (và QR) còn đủ 30 phút
                con.commit();
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("paymentId", paymentId);
                result.put("txnRef", txnRef);
                result.put("amount", due);
                result.put("invoiceNo", invoiceNo);
                return result;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

        /* =========================================================
       [174] TRẠNG THÁI THANH TOÁN (màn QR hỏi lại mỗi 3 giây)
       due > 0: còn thiếu | = 0: đủ | < 0: thu dư
       ========================================================= */
    public Map<String, Object> findPaymentStatus(long paymentId) throws SQLException {
        String sql = """
                SELECT p.payment_id, p.sales_invoice_id, p.status AS payment_status, p.amount,
                       g.pay_date, si.order_status AS invoice_status
                FROM payments p
                JOIN sales_invoices si ON si.sales_invoice_id = p.sales_invoice_id
                LEFT JOIN payment_gateway_transactions g ON g.payment_id = p.payment_id
                WHERE p.payment_id = ?
                """;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, paymentId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy giao dịch");
                long invoiceId = rs.getLong("sales_invoice_id");
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("paymentId", rs.getLong("payment_id"));
                result.put("salesInvoiceId", invoiceId);
                result.put("paymentStatus", rs.getString("payment_status"));   // PENDING | SUCCESS | FAILED | CANCELLED
                result.put("invoiceStatus", rs.getString("invoice_status"));   // PENDING | PAID | CANCELLED
                result.put("bankPaidAt", rs.getObject("pay_date", OffsetDateTime.class));
                result.put("amount", rs.getBigDecimal("amount"));
                result.put("due", dueAmount(con, invoiceId));
                // Khách chuyển dư tại quầy: số khách chuyển + số phải thối tiền mặt (ghi lúc tự xác nhận đơn)
                try (PreparedStatement ps2 = con.prepareStatement("""
                        SELECT COALESCE(SUM(p.cash_received), 0), COALESCE(SUM(p.change_amount), 0)
                        FROM payments p
                        JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                        WHERE p.sales_invoice_id = ? AND pm.is_online AND p.status = 'SUCCESS'
                          AND p.change_amount IS NOT NULL
                        """)) {
                    ps2.setLong(1, invoiceId);
                    try (ResultSet rs2 = ps2.executeQuery()) {
                        rs2.next();
                        result.put("transferred", rs2.getBigDecimal(1));
                        result.put("changeAmount", rs2.getBigDecimal(2));
                    }
                }
                return result;
            }
        }
    }

    /* =========================================================
       [175] XỬ LÝ WEBHOOK SEPAY, ghi nhận ĐÚNG số tiền thực nhận
       Trả về: OK | UNDERPAID | OVERPAID | EXTRA | PAID_BUT_CLOSED | DUPLICATE | NOT_FOUND
       ========================================================= */
    public String handleWebhook(String txnRef, BigDecimal received, String sepayId, String bankName,
                                String referenceCode, OffsetDateTime payDate, String payloadJson)
            throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                // 175.1 tìm giao dịch theo mã trong nội dung CK, khóa dòng payments
                Long paymentId = null;
                long invoiceId = 0;
                BigDecimal amount = null;
                String status = null;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT p.payment_id, p.sales_invoice_id, p.amount, p.status
                        FROM payment_gateway_transactions g
                        JOIN payments p ON p.payment_id = g.payment_id
                        WHERE g.txn_ref = ?
                        FOR UPDATE OF p
                        """)) {
                    ps.setString(1, txnRef);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            paymentId = rs.getLong("payment_id");
                            invoiceId = rs.getLong("sales_invoice_id");
                            amount = rs.getBigDecimal("amount");
                            status = rs.getString("status");
                        }
                    }
                }

                // 175.2 luôn lưu log thô để đối soát
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO payment_gateway_logs (payment_id, source, payload, signature_valid)
                        VALUES (?, 'WEBHOOK', CAST(? AS JSONB), true)
                        """)) {
                    ps.setObject(1, paymentId, java.sql.Types.BIGINT);
                    ps.setString(2, payloadJson);
                    ps.executeUpdate();
                }

                String result;
                if (paymentId == null) {
                    result = "NOT_FOUND";
                } else if (isProcessed(con, sepayId)) {
                    result = "DUPLICATE";                                   // SePay gửi lại cùng giao dịch
                } else if ("PENDING".equals(status)) {
                    // 175.3 lần chuyển đầu tiên: ghi đúng số tiền thực nhận
                    saveBankInfo(con, paymentId, sepayId, bankName, referenceCode, payDate);
                    try (PreparedStatement ps = con.prepareStatement("""
                            UPDATE payments SET amount = ?, status = 'SUCCESS', paid_at = COALESCE(?, now())
                            WHERE payment_id = ?
                            """)) {
                        ps.setBigDecimal(1, received);
                        ps.setObject(2, payDate);
                        ps.setLong(3, paymentId);
                        ps.executeUpdate();
                    }
                    int cmp = received.compareTo(amount);
                    result = cmp == 0 ? "OK" : cmp < 0 ? "UNDERPAID" : "OVERPAID";
                    tryConfirm(con, invoiceId);
                } else if ("SUCCESS".equals(status)) {
                    // 175.4 khách chuyển thêm lần nữa (bù thiếu / chuyển trùng) -> thêm 1 dòng thu
                    insertExtraPayment(con, invoiceId, txnRef, received, sepayId, bankName, referenceCode, payDate);
                    result = "EXTRA";
                    tryConfirm(con, invoiceId);
                } else {
                    // 175.5 QR đã hủy / hết hạn: lưu số thực nhận, chủ xử lý ở trang ngoại lệ (177)
                    saveBankInfo(con, paymentId, sepayId, bankName, referenceCode, payDate);
                    try (PreparedStatement ps = con.prepareStatement(
                            "UPDATE payments SET amount = ? WHERE payment_id = ?")) {
                        ps.setBigDecimal(1, received);
                        ps.setLong(2, paymentId);
                        ps.executeUpdate();
                    }
                    result = "PAID_BUT_CLOSED";
                    // Báo chủ: tiền về cho QR đã đóng, xử lý ở Cấu hình bán hàng > Thanh toán ngoại lệ (08/12)
                    try (PreparedStatement ps = con.prepareStatement("""
                            INSERT INTO notifications (notification_type, payment_id, message)
                            SELECT 'LATE_PAYMENT', ?, 'Tiền SePay về cho QR đã đóng: đơn ' || si.invoice_no || ' · '
                                   || to_char(?::numeric, 'FM999G999G999') || 'đ. Xử lý ở Cấu hình bán hàng, mục Thanh toán ngoại lệ'
                            FROM sales_invoices si WHERE si.sales_invoice_id = ?
                            """)) {
                        ps.setLong(1, paymentId);
                        ps.setBigDecimal(2, received);
                        ps.setLong(3, invoiceId);
                        ps.executeUpdate();
                    }
                }

                con.commit();
                TierService.afterInvoice(invoiceId);      // đơn vừa tự xác nhận qua SePay (nếu có khách)
                return result;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Giao dịch SePay (theo id) đã được ghi trước đó chưa */
    private boolean isProcessed(Connection con, String sepayId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT 1 FROM payment_gateway_transactions WHERE gateway_txn_no = ?")) {
            ps.setString(1, sepayId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private void saveBankInfo(Connection con, long paymentId, String sepayId, String bankName,
                              String referenceCode, OffsetDateTime payDate) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE payment_gateway_transactions
                SET gateway_txn_no = ?, bank_code = ?, reference_code = ?, pay_date = COALESCE(?, now())
                WHERE payment_id = ?
                """)) {
            ps.setString(1, sepayId);
            ps.setString(2, bankName);
            ps.setString(3, referenceCode);
            ps.setObject(4, payDate);
            ps.setLong(5, paymentId);
            ps.executeUpdate();
        }
    }

    /**
     * Thêm 1 khoản thu SePay cho lần chuyển sau. Trigger payment_rules bắt giao dịch online SUCCESS
     * phải có bản ghi cổng -> tạo PENDING, thêm bản ghi cổng, rồi mới chuyển SUCCESS.
     */
    private void insertExtraPayment(Connection con, long invoiceId, String txnRef, BigDecimal received,
                                    String sepayId, String bankName, String referenceCode,
                                    OffsetDateTime payDate) throws SQLException {
        long newId;
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind)
                VALUES (?, (SELECT payment_method_id FROM payment_methods WHERE method_code = 'SEPAY'),
                        ?, 'PENDING', 'CHARGE')
                RETURNING payment_id
                """)) {
            ps.setLong(1, invoiceId);
            ps.setBigDecimal(2, received);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                newId = rs.getLong(1);
            }
        }
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO payment_gateway_transactions (payment_id, txn_ref) VALUES (?, ?)")) {
            ps.setLong(1, newId);
            ps.setString(2, txnRef + "-" + sepayId);          // txn_ref UNIQUE -> thêm id SePay
            ps.executeUpdate();
        }
        saveBankInfo(con, newId, sepayId, bankName, referenceCode, payDate);
        try (PreparedStatement ps = con.prepareStatement(
                "UPDATE payments SET status = 'SUCCESS', paid_at = COALESCE(?, now()) WHERE payment_id = ?")) {
            ps.setObject(1, payDate);
            ps.setLong(2, newId);
            ps.executeUpdate();
        }
    }

    /** Đã thu đủ thì tự xác nhận đơn + trừ kho; còn thiếu hoặc lỗi (hết tồn) thì giữ đơn chờ cho nhân viên */
    private void tryConfirm(Connection con, long invoiceId) throws SQLException {
        if (dueAmount(con, invoiceId).signum() > 0) return;
        Savepoint beforeConfirm = con.setSavepoint();
        try {
            orderDao.confirmInTransaction(con, invoiceId, null, null);
        } catch (SQLException | RuntimeException e) {
            con.rollback(beforeConfirm);             // đơn đã xác nhận trước đó cũng rơi vào đây -> bỏ qua
            System.err.println("SePay: chưa xác nhận được đơn " + invoiceId + ": " + e.getMessage());
        }
    }


    private BigDecimal dueAmount(Connection con, long invoiceId) throws SQLException {
        String sql = """
                SELECT (SELECT COALESCE(SUM(quantity * unit_price), 0)
                        FROM sales_invoice_lines WHERE sales_invoice_id = ?)
                     - (SELECT discount_amount - discount_reclaim FROM sales_invoices WHERE sales_invoice_id = ?)   -- voucher
                     - (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
                        FROM payments WHERE sales_invoice_id = ? AND status = 'SUCCESS')
                     - fn_exchange_credit(?)
                """;
        // fn_exchange_credit: đơn đổi hàng có phiếu đã duyệt -> QR chỉ thu phần sau cấn trừ
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            ps.setLong(2, invoiceId);
            ps.setLong(3, invoiceId);
            ps.setLong(4, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1);
            }
        }
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}