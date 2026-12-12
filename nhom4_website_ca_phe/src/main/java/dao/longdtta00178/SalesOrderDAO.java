package dao.longdtta00178;

import service.longdtta00178.TierService;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import models.enums.PaymentKind;
import models.enums.PaymentStatus;
import models.longdtta00178.Payment;
import models.longdtta00178.SalesLineAllocation;
import models.enums.SalesInvoiceStatus;
import models.longdtta00178.SalesInvoice;
import models.longdtta00178.SalesInvoiceLine;
import uri.DBConnect;
import java.sql.Types;
import models.enums.InvoicePaymentStatus;
import models.enums.InvoiceReturnStatus;
import java.sql.Statement;
/**
 * Đơn đang lập ở màn bán hàng.
 * UC 130 tạo đơn, 132 thêm theo lô / đổi số lượng, 134 xóa dòng, 136 giới hạn theo tồn còn hạn.
 * Lỗi nghiệp vụ (đơn đã đóng, vượt tồn, chưa có giá...) ném IllegalArgumentException
 * -> controller trả mã 400 kèm câu báo lỗi cho nhân viên.
 */
public class SalesOrderDAO {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
        private final SalesLotDAO lotDao = new SalesLotDAO();

    /** Tồn bán được của 1 biến thể = tổng tồn các lô CÒN HẠN (câu 136) */
    private static final String SQL_SELLABLE_QTY = """
            SELECT COALESCE(SUM(m.quantity_change), 0) AS qty
            FROM lots lo
            JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
            JOIN stock_movements m          ON m.lot_id = lo.lot_id
            WHERE pil.variant_id = ?
              AND lo.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(lo.lot_id)             -- 3 ngày cuối: chờ xuất hủy, không bán
            """;

    /* =========================================================
       [130] TẠO ĐƠN
       ========================================================= */

    public static final int MAX_DRAFTS = 5;

    /** Tạo đơn DRAFT, mã HDyyMMdd-0001. Tối đa 5 đơn chờ cùng lúc (cả cửa hàng). */
    public long createInvoice(int userId) throws SQLException {
        expireDrafts();                                   // dọn đơn quá hạn trước khi đếm
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                long id = insertDraft(con, userId);
                con.commit();
                return id;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * Thêm 1 đơn DRAFT trong transaction do nơi gọi mở (dùng chung: tạo đơn ở POS, lập đơn đổi ở trang đổi / trả).
     * Khóa chung việc tạo đơn: 2 quầy bấm cùng lúc không vượt quá 5 đơn chờ.
     */
    public static long insertDraft(Connection con, int userId) throws SQLException {
        return insertDraft(con, userId, false);
    }

    /** reservation = true (12/12 khách tự đặt giữ): không tính vào giới hạn 5 đơn chờ ở quầy */
    public static long insertDraft(Connection con, int userId, boolean reservation) throws SQLException {
        String prefix = "HD" + LocalDate.now(VIETNAM).format(DateTimeFormatter.ofPattern("yyMMdd")) + "-";
        try (Statement st = con.createStatement()) {
            st.execute("SELECT pg_advisory_xact_lock(20261206)");
        }
        if (!reservation && countDrafts(con) >= MAX_DRAFTS) {
            throw new IllegalArgumentException("Đã có " + MAX_DRAFTS
                    + " đơn chờ. Thanh toán hoặc hủy bớt đơn trước khi tạo đơn mới");
        }
        int seq = countTodayInvoices(con) + 1;
        for (int attempt = 0; attempt < 5; attempt++, seq++) {
            Savepoint sp = con.setSavepoint();
            try (PreparedStatement ps = con.prepareStatement(
                    "INSERT INTO sales_invoices (invoice_no, created_by) VALUES (?, ?) RETURNING sales_invoice_id")) {
                ps.setString(1, prefix + String.format("%04d", seq));
                ps.setInt(2, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    long id = rs.getLong(1);
                    con.releaseSavepoint(sp);
                    return id;
                }
            } catch (SQLException e) {
                if (!"23505".equals(e.getSQLState())) throw e;   // trùng mã -> thử số tiếp theo
                con.rollback(sp);
            }
        }
        throw new SQLException("Không sinh được mã hóa đơn, hãy thử lại");
    }

    private static int countDrafts(Connection con) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT COUNT(*) FROM sales_invoices WHERE order_status = 'DRAFT' AND reserved_until IS NULL");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    /* =========================================================
       12/12 ĐƠN GIỮ HÀNG CHO KHÁCH
       Đơn chờ có reserved_until: lô vẫn giữ như đơn chờ, không chiếm tab POS, không tự hủy theo phút / cuối ngày,
       job hủy khi quá reserved_until. Khách đến lấy: unreserve -> thành đơn chờ thường rồi thu tiền.
       ========================================================= */
    public void reserve(long invoiceId, String name, String phoneRaw, String untilLocal, String note,
                        String source, Integer userId) throws SQLException {
        String phone = phoneRaw == null || phoneRaw.isBlank() ? null : util.longdtta00178.PhoneUtil.normalize(phoneRaw);
        if (phoneRaw != null && !phoneRaw.isBlank() && phone == null) {
            throw new IllegalArgumentException("Số điện thoại không đúng (10 số, bắt đầu bằng 0)");
        }
        String cleanName = name == null ? null : name.strip();
        if (cleanName != null && cleanName.length() > 100) throw new IllegalArgumentException("Tên khách tối đa 100 ký tự");
        String cleanNote = note == null || note.isBlank() ? null : note.strip();
        if (cleanNote != null && cleanNote.length() > 500) throw new IllegalArgumentException("Ghi chú tối đa 500 ký tự");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                String customerPhone = null;
                String customerName = null;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT si.order_status, si.payment_status, si.reserved_until,
                               (SELECT COUNT(*) FROM sales_invoice_lines l WHERE l.sales_invoice_id = si.sales_invoice_id) AS lines,
                               c.phone, c.display_name
                        FROM sales_invoices si LEFT JOIN customers c ON c.customer_id = si.customer_id
                        WHERE si.sales_invoice_id = ? FOR UPDATE OF si
                        """)) {
                    ps.setLong(1, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                        if (!"DRAFT".equals(rs.getString("order_status"))) {
                            throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy, không giữ hàng được");
                        }
                        if (!"UNPAID".equals(rs.getString("payment_status"))) {
                            throw new IllegalArgumentException("Đơn đã thu tiền một phần, hãy thu đủ hoặc hủy trước");
                        }
                        if (rs.getInt("lines") == 0) throw new IllegalArgumentException("Đơn chưa có hàng để giữ");
                        customerPhone = rs.getString("phone");
                        customerName = rs.getString("display_name");
                    }
                }
                if (phone == null) phone = customerPhone;                     // đơn đã gắn khách thành viên
                if (cleanName == null || cleanName.isEmpty()) cleanName = customerName;
                if (phone == null) throw new IllegalArgumentException("Nhập số điện thoại khách để liên hệ khi giữ hàng");
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT COUNT(*) FROM sales_invoices
                        WHERE order_status = 'DRAFT' AND reserved_until IS NOT NULL AND sales_invoice_id <> ?
                        """)) {
                    ps.setLong(1, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        int max = settingInt(con, "reserve.max_open", 20);
                        if (rs.getInt(1) >= max) {
                            throw new IllegalArgumentException("Đã giữ hàng cho " + max + " đơn, hãy xử lý bớt trước");
                        }
                    }
                }
                int hours = settingInt(con, "reserve.hold_hours", 24);
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_invoices
                        SET reserved_until = CASE WHEN CAST(? AS TEXT) IS NULL THEN now() + make_interval(hours => ?)
                                                  ELSE CAST(CAST(? AS TEXT) AS timestamp) AT TIME ZONE 'Asia/Ho_Chi_Minh' END,
                            reserve_name = ?, reserve_phone = ?, reserve_note = ?, reserve_source = ?,
                            last_activity_at = now()
                        WHERE sales_invoice_id = ?
                        RETURNING reserved_until <= now() AS past,
                                  reserved_until > now() + make_interval(hours => ?) + interval '1 minute' AS too_far
                        """)) {
                    String until = untilLocal == null || untilLocal.isBlank() ? null : untilLocal.strip();
                    ps.setString(1, until);
                    ps.setInt(2, hours);
                    ps.setString(3, until);
                    ps.setString(4, cleanName == null || cleanName.isEmpty() ? null : cleanName);
                    ps.setString(5, phone);
                    ps.setString(6, cleanNote);
                    ps.setString(7, source);
                    ps.setLong(8, invoiceId);
                    ps.setInt(9, hours);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        if (rs.getBoolean("past")) throw new IllegalArgumentException("Giờ giữ hàng phải sau bây giờ");
                        if (rs.getBoolean("too_far")) {
                            throw new IllegalArgumentException("Chỉ giữ hàng tối đa " + hours + " giờ");
                        }
                    }
                } catch (SQLException e) {
                    if ("22007".equals(e.getSQLState()) || "22008".equals(e.getSQLState())) {
                        throw new IllegalArgumentException("Giờ giữ hàng không hợp lệ");
                    }
                    throw e;
                }
                service.voucher.VoucherService.onDraftChanged(con, invoiceId);
                writeAudit(con, userId, "RESERVE_ORDER", invoiceId, PhoneUtilMask.mask(phone));
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Khách đến lấy: bỏ giữ, đơn thành đơn chờ thường (cần còn chỗ trong 5 tab) */
    public void unreserve(long invoiceId, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                try (Statement st = con.createStatement()) {
                    st.execute("SELECT pg_advisory_xact_lock(20261206)");
                }
                if (countDrafts(con) >= MAX_DRAFTS) {
                    throw new IllegalArgumentException("Đã có " + MAX_DRAFTS
                            + " đơn chờ. Thanh toán hoặc hủy bớt đơn trước khi mở đơn giữ hàng");
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_invoices SET reserved_until = NULL, last_activity_at = now()
                        WHERE sales_invoice_id = ? AND order_status = 'DRAFT' AND reserved_until IS NOT NULL
                        """)) {
                    ps.setLong(1, invoiceId);
                    if (ps.executeUpdate() == 0) {
                        throw new IllegalArgumentException("Đơn không còn giữ hàng (đã lấy, đã hủy hoặc hết hạn giữ)");
                    }
                }
                writeAudit(con, userId, "PICKUP_RESERVED", invoiceId, null);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Danh sách đơn đang giữ hàng, sắp hết hạn trước */
    public List<Map<String, Object>> listReservations() throws SQLException {
        String sql = """
                SELECT si.sales_invoice_id, si.invoice_no, si.reserved_until, si.reserve_name, si.reserve_phone,
                       si.reserve_note, si.reserve_source, si.created_at,
                       (SELECT COALESCE(SUM(l.quantity * l.unit_price), 0) FROM sales_invoice_lines l
                        WHERE l.sales_invoice_id = si.sales_invoice_id) - COALESCE(si.discount_amount, 0) AS amount,
                       (SELECT string_agg(v.variant_name || ' x' || l.quantity, ', ' ORDER BY l.sales_line_id)
                        FROM sales_invoice_lines l JOIN product_variants v ON v.variant_id = l.variant_id
                        WHERE l.sales_invoice_id = si.sales_invoice_id) AS items
                FROM sales_invoices si
                WHERE si.order_status = 'DRAFT' AND si.reserved_until IS NOT NULL
                ORDER BY si.reserved_until, si.sales_invoice_id
                """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("salesInvoiceId", rs.getLong("sales_invoice_id"));
                m.put("invoiceNo", rs.getString("invoice_no"));
                m.put("reservedUntil", rs.getObject("reserved_until", OffsetDateTime.class));
                m.put("reserveName", rs.getString("reserve_name"));
                m.put("reservePhone", rs.getString("reserve_phone"));
                m.put("reserveNote", rs.getString("reserve_note"));
                m.put("reserveSource", rs.getString("reserve_source"));
                m.put("createdAt", rs.getObject("created_at", OffsetDateTime.class));
                m.put("amount", rs.getBigDecimal("amount"));
                m.put("items", rs.getString("items"));
                list.add(m);
            }
        }
        return list;
    }

    private static int settingInt(Connection con, String key, int def) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT setting_value FROM system_settings WHERE setting_key = ?")) {
            ps.setString(1, key);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return def;
                try { return Integer.parseInt(rs.getString(1).strip()); } catch (RuntimeException e) { return def; }
            }
        }
    }

    /** Che SĐT khi ghi nhật ký */
    private static final class PhoneUtilMask {
        static String mask(String phone) { return util.longdtta00178.PhoneUtil.mask(phone); }
    }

    /* =========================================================
       TỰ HỦY ĐƠN CHỜ QUÁ HẠN (job mỗi phút + trước khi tạo đơn)
       - Không thao tác quá pos.draft_expire_minutes (10) phút, hoặc đơn của ngày trước.
       - Chỉ đơn chưa thu đồng nào (payment_status UNPAID); đã thu 1 phần thì để chủ xử lý.
       - Nhả lô đang giữ, hủy QR SePay còn chờ (tiền về sau -> ACCEPT_LATE_PAYMENT).
       ========================================================= */
    public int expireDrafts() throws SQLException {
        String sql = """
                WITH params AS (
                    SELECT COALESCE((SELECT setting_value::int FROM system_settings
                                     WHERE setting_key = 'pos.draft_expire_minutes'), 10) AS minutes,
                           ((now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::timestamp
                               AT TIME ZONE 'Asia/Ho_Chi_Minh' AS today_start
                )
                SELECT si.sales_invoice_id, si.created_by,
                       si.created_at < params.today_start AS old_day, params.minutes,
                       si.reserved_until IS NOT NULL AS reserved
                FROM sales_invoices si CROSS JOIN params
                WHERE si.order_status = 'DRAFT' AND si.payment_status = 'UNPAID'
                  AND ((si.reserved_until IS NULL
                        AND (si.last_activity_at < now() - make_interval(mins => params.minutes)
                             OR si.created_at < params.today_start))
                       OR si.reserved_until <= now())          -- 12/12 đơn giữ hàng: hủy khi quá giờ giữ
                ORDER BY si.sales_invoice_id
                FOR UPDATE OF si SKIP LOCKED
                """;
        int count = 0;
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                List<Object[]> stale = new ArrayList<>();      // {id, createdBy, reason}
                try (PreparedStatement ps = con.prepareStatement(sql);
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String reason = rs.getBoolean("reserved")
                                ? "Hết hạn giữ hàng, khách không đến lấy"
                                : rs.getBoolean("old_day")
                                ? "Tự hủy cuối ngày"
                                : "Tự hủy do quá " + rs.getInt("minutes") + " phút không thao tác";
                        stale.add(new Object[] {rs.getLong(1), rs.getInt(2), reason});
                    }
                }
                for (Object[] row : stale) {
                    long invoiceId = (Long) row[0];
                    lotDao.releaseLots(con, invoiceId);
                    service.voucher.VoucherService.onInvoiceCancelled(con, invoiceId);   // nhả mã đang giữ
                    try (PreparedStatement ps = con.prepareStatement(
                            "UPDATE payments SET status = 'CANCELLED' WHERE sales_invoice_id = ? AND status = 'PENDING'")) {
                        ps.setLong(1, invoiceId);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = con.prepareStatement("""
                            UPDATE sales_invoices
                            SET order_status = 'CANCELLED', cancelled_by = ?, cancelled_at = now(),
                                cancel_reason = ?, is_restocked = false
                            WHERE sales_invoice_id = ? AND order_status = 'DRAFT'
                            """)) {
                        ps.setInt(1, (Integer) row[1]);           // tài khoản lập đơn (ràng buộc cần cancelled_by)
                        ps.setString(2, (String) row[2]);
                        ps.setLong(3, invoiceId);
                        count += ps.executeUpdate();
                    }
                    writeAudit(con, null, "AUTO_CANCEL_DRAFT", invoiceId, (String) row[2]);
                }
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
        return count;
    }

    /** Số phút đơn chờ được giữ (QR SePay hết hạn theo) */
    public int draftExpireMinutes() throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT setting_value::int FROM system_settings WHERE setting_key = 'pos.draft_expire_minutes'");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : 10;
        }
    }

    /** Ghi nhận có thao tác trên đơn (thêm / sửa / xóa hàng, tạo QR) -> tính lại hạn tự hủy */
    public static void touch(Connection con, long invoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "UPDATE sales_invoices SET last_activity_at = now() WHERE sales_invoice_id = ?")) {
            ps.setLong(1, invoiceId);
            ps.executeUpdate();
        }
        // Voucher: giỏ đổi -> tính lại tiền giảm, không còn đạt thì tự gỡ mã (POS báo nhân viên)
        service.voucher.VoucherService.onDraftChanged(con, invoiceId);
    }

    private static int countTodayInvoices(Connection con) throws SQLException {
        String sql = """
                SELECT COUNT(*) FROM sales_invoices
                WHERE created_at >= ((now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::timestamp
                                    AT TIME ZONE 'Asia/Ho_Chi_Minh'
                """;
        try (PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    /* =========================================================
       ĐỌC ĐƠN: đầu đơn (C4 + tổng tiền C3 + đã thu) và dòng hàng (C5 + tồn tối đa)
       ========================================================= */

    /** null nếu không có đơn */
    public SalesInvoice findInvoice(long invoiceId) throws SQLException {
        String sql = """
                                    SELECT si.sales_invoice_id, si.invoice_no, si.order_status, si.payment_status, si.return_status,
                       si.refund_status, si.created_at, si.created_by,
                       u.full_name AS cashier_name,
                       op.operator_code AS created_operator_code, op.full_name AS created_operator_name,
                       (SELECT COALESCE(SUM(l.quantity * l.unit_price), 0)
                        FROM sales_invoice_lines l
                        WHERE l.sales_invoice_id = si.sales_invoice_id) AS total_amount,
                       si.discount_amount, si.discount_reclaim,
                       (SELECT v.code FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                         WHERE vr.sales_invoice_id = si.sales_invoice_id AND vr.status IN ('HELD','APPLIED')
                         LIMIT 1) AS voucher_code,
                                              (SELECT COALESCE(SUM(CASE WHEN p.payment_kind = 'CHARGE' THEN p.amount ELSE -p.amount END), 0)
                        FROM payments p
                        WHERE p.sales_invoice_id = si.sales_invoice_id AND p.status = 'SUCCESS') AS paid_amount,
                       st.minutes AS expire_minutes,
                       fn_exchange_credit(si.sales_invoice_id) AS exchange_credit,
                       ex.sales_return_id AS exchange_return_id, ex.return_no AS exchange_return_no,
                       ex.status AS exchange_status, ex.sales_invoice_id AS exchange_invoice_id,
                       oi.invoice_no AS exchange_invoice_no,
                       si.reserved_until, si.reserve_name, si.reserve_phone, si.reserve_note, si.reserve_source,
                       CASE WHEN si.order_status = 'DRAFT' AND si.reserved_until IS NULL
                            THEN GREATEST(0, CEIL(EXTRACT(EPOCH FROM si.last_activity_at
                                     + make_interval(mins => st.minutes) - now())))::int END AS expire_in
                FROM sales_invoices si
                CROSS JOIN (SELECT COALESCE((SELECT setting_value::int FROM system_settings
                                             WHERE setting_key = 'pos.draft_expire_minutes'), 10) AS minutes) st
                JOIN users u ON u.user_id = si.created_by
                LEFT JOIN operators op ON op.operator_id = si.created_operator_id
                LEFT JOIN sales_returns ex ON ex.new_invoice_id = si.sales_invoice_id
                LEFT JOIN sales_invoices oi ON oi.sales_invoice_id = ex.sales_invoice_id
                WHERE si.sales_invoice_id = ?
                """;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                SalesInvoice inv = new SalesInvoice();
                inv.setSalesInvoiceId(rs.getLong("sales_invoice_id"));
                inv.setInvoiceNo(rs.getString("invoice_no"));
                                inv.setOrderStatus(SalesInvoiceStatus.valueOf(rs.getString("order_status")));
                inv.setPaymentStatus(InvoicePaymentStatus.valueOf(rs.getString("payment_status")));
                inv.setReturnStatus(InvoiceReturnStatus.valueOf(rs.getString("return_status")));
                inv.setRefundStatus(InvoiceReturnStatus.valueOf(rs.getString("refund_status")));
                inv.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
                inv.setCreatedBy(rs.getInt("created_by"));
                inv.setCashierName(rs.getString("cashier_name"));
                inv.setCreatedOperatorCode(rs.getString("created_operator_code"));
                inv.setCreatedOperatorName(rs.getString("created_operator_name"));
                inv.setTotalAmount(rs.getBigDecimal("total_amount"));
                inv.setDiscountAmount(rs.getBigDecimal("discount_amount"));
                inv.setDiscountReclaim(rs.getBigDecimal("discount_reclaim"));
                inv.setVoucherCode(rs.getString("voucher_code"));
                inv.setPaidAmount(rs.getBigDecimal("paid_amount"));
                inv.setExpireMinutes(rs.getInt("expire_minutes"));
                inv.setExpireInSeconds((Integer) rs.getObject("expire_in"));
                inv.setReservedUntil(rs.getObject("reserved_until", OffsetDateTime.class));
                inv.setReserveName(rs.getString("reserve_name"));
                inv.setReservePhone(rs.getString("reserve_phone"));
                inv.setReserveNote(rs.getString("reserve_note"));
                inv.setReserveSource(rs.getString("reserve_source"));
                inv.setExchangeCredit(rs.getBigDecimal("exchange_credit"));
                inv.setExchangeReturnId((Long) rs.getObject("exchange_return_id"));
                inv.setExchangeReturnNo(rs.getString("exchange_return_no"));
                inv.setExchangeStatus(rs.getString("exchange_status"));
                inv.setExchangeInvoiceId((Long) rs.getObject("exchange_invoice_id"));
                inv.setExchangeInvoiceNo(rs.getString("exchange_invoice_no"));
                return inv;
            }
        }
    }

    public List<SalesInvoiceLine> findLines(long invoiceId) throws SQLException {
        String sql = """
                SELECT l.sales_line_id, l.sales_invoice_id, l.variant_id, l.quantity, l.unit_price, l.markdown_pct,
                       l.counter_grind_size_id, cg.grind_name AS counter_grind_name,
                       v.variant_code, l.weight_g, v.variant_name, g.is_whole_bean, g.grind_name,
                       (SELECT COALESCE(SUM(m.quantity_change), 0)
                        FROM lots lo
                        JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
                        JOIN stock_movements m          ON m.lot_id = lo.lot_id
                        WHERE pil.variant_id = l.variant_id
                          AND lo.weight_g IS NOT DISTINCT FROM l.weight_g          -- cùng khối lượng của dòng
                          AND lo.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(lo.lot_id)) AS max_qty
                FROM sales_invoice_lines l
                JOIN product_variants v ON v.variant_id = l.variant_id
                JOIN grind_sizes g      ON g.grind_size_id = v.grind_size_id
                LEFT JOIN grind_sizes cg ON cg.grind_size_id = l.counter_grind_size_id   -- 12/12 xay tại quầy
                WHERE l.sales_invoice_id = ?
                ORDER BY l.sales_line_id
                """;
        List<SalesInvoiceLine> lines = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    SalesInvoiceLine line = new SalesInvoiceLine();
                    line.setSalesLineId(rs.getLong("sales_line_id"));
                    line.setSalesInvoiceId(rs.getLong("sales_invoice_id"));
                    line.setVariantId(rs.getInt("variant_id"));
                    line.setQuantity(rs.getInt("quantity"));
                    line.setUnitPrice(rs.getBigDecimal("unit_price"));
                    line.setVariantCode(rs.getString("variant_code"));
                    line.setWeightG((Integer) rs.getObject("weight_g"));
                    line.setVariantName(rs.getString("variant_name"));
                    line.setWholeBean(rs.getBoolean("is_whole_bean"));
                    line.setGrindName(rs.getString("grind_name"));
                    line.setMaxQty(rs.getInt("max_qty"));
                    line.setMarkdownPct((Integer) rs.getObject("markdown_pct"));   // 12/12 giá xả
                    line.setCounterGrindSizeId((Integer) rs.getObject("counter_grind_size_id"));
                    line.setCounterGrindName(rs.getString("counter_grind_name"));
                    lines.add(line);
                }
            }
        }
        return lines;
    }

    /* =========================================================
       [132] THÊM VÀO ĐƠN KHÔNG QUA LÔ - đã thay bằng thêm theo lô (giá bán theo lô, 03/12)
       ========================================================= */
    public void addVariant(long invoiceId, int variantId, int quantity) throws SQLException {
        // Giá bán theo LÔ (mỗi lô nhập có giá riêng): phải chọn lô hoặc quét mã lô -> SalesLotDAO.addLot
        throw new IllegalArgumentException("Bán theo lô: chọn lô hoặc quét mã lô trên túi để thêm vào đơn");
    }

    /* =========================================================
       [132.2] ĐỔI SỐ LƯỢNG 1 DÒNG
       ========================================================= */
    public void updateQuantity(long invoiceId, long lineId, int quantity) throws SQLException {
        if (quantity < 1) throw new IllegalArgumentException("Số lượng phải từ 1 trở lên, muốn bỏ thì bấm ✕");

        try (Connection con = connect()) {
            requirePending(con, invoiceId);

            int variantId;
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT variant_id FROM sales_invoice_lines WHERE sales_line_id = ? AND sales_invoice_id = ?")) {
                ps.setLong(1, lineId);
                ps.setLong(2, invoiceId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy dòng hàng trong đơn");
                    variantId = rs.getInt(1);
                }
            }

            int sellable = sellableQty(con, variantId);
            if (quantity > sellable) throw new IllegalArgumentException("Chỉ còn " + sellable + " túi");

            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE sales_invoice_lines SET quantity = ? WHERE sales_line_id = ?")) {
                ps.setInt(1, quantity);
                ps.setLong(2, lineId);
                ps.executeUpdate();
            }
        }
    }

    /* =========================================================
       [134] XÓA DÒNG KHỎI ĐƠN
       ========================================================= */
    public void removeLine(long invoiceId, long lineId) throws SQLException {
        try (Connection con = connect()) {
            requirePending(con, invoiceId);
            try (PreparedStatement ps = con.prepareStatement(
                    "DELETE FROM sales_invoice_lines WHERE sales_line_id = ? AND sales_invoice_id = ?")) {
                ps.setLong(1, lineId);
                ps.setLong(2, invoiceId);
                if (ps.executeUpdate() == 0) throw new IllegalArgumentException("Không tìm thấy dòng hàng trong đơn");
            }
        }
    }

        /* =========================================================
       [C9] CÁC KHOẢN THU / HOÀN CỦA ĐƠN
       ========================================================= */
    public List<Payment> findPayments(long invoiceId) throws SQLException {
        String sql = """
                SELECT p.payment_id, p.amount, p.status, p.payment_kind, p.created_at, p.paid_at,
                       pm.method_code, pm.method_name
                FROM payments p
                JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                WHERE p.sales_invoice_id = ?
                ORDER BY p.created_at, p.payment_id
                """;
        List<Payment> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Payment p = new Payment();
                    p.setPaymentId(rs.getLong("payment_id"));
                    p.setSalesInvoiceId(invoiceId);
                    p.setAmount(rs.getBigDecimal("amount"));
                    p.setStatus(PaymentStatus.valueOf(rs.getString("status")));
                    p.setPaymentKind(PaymentKind.valueOf(rs.getString("payment_kind")));
                    p.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
                    p.setPaidAt(rs.getObject("paid_at", OffsetDateTime.class));
                    p.setMethodCode(rs.getString("method_code"));
                    p.setMethodName(rs.getString("method_name"));
                    list.add(p);
                }
            }
        }
        return list;
    }

    /* =========================================================
       [C7 / 143] LÔ ĐÃ TRỪ CỦA ĐƠN (sau khi xác nhận)
       ========================================================= */
    public List<SalesLineAllocation> findAllocations(long invoiceId) throws SQLException {
        String sql = """
                                SELECT a.allocation_id, a.sales_line_id, a.lot_id, a.quantity, a.scanned_qty,
                       (SELECT COALESCE(SUM(m.quantity_change), 0) FROM stock_movements m
                        WHERE m.lot_id = a.lot_id) AS lot_stock,
                       -- Số túi tối đa của lô trong đơn này (nút +/ô nhập giới hạn theo đây, giống kiểm tra ở SalesLotDAO):
                       -- còn bán cho đơn = tồn - đơn chờ KHÁC đang giữ; cộng thêm số túi đã quét (bán âm khi có hàng thật)
                       GREATEST(0, (SELECT COALESCE(SUM(m.quantity_change), 0) FROM stock_movements m WHERE m.lot_id = a.lot_id)
                                 - (SELECT COALESCE(SUM(o.quantity), 0) FROM sales_line_allocations o
                                      JOIN sales_invoice_lines ol ON ol.sales_line_id = o.sales_line_id
                                      JOIN sales_invoices os      ON os.sales_invoice_id = ol.sales_invoice_id
                                     WHERE o.lot_id = a.lot_id AND os.order_status = 'DRAFT'
                                       AND os.sales_invoice_id <> l.sales_invoice_id))
                           + a.scanned_qty AS max_qty,
                       v.variant_name, lo.weight_g, g.is_whole_bean, g.grind_name,
                       lo.lot_code, lo.expiry_date,
                       lo.expiry_date <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                           + COALESCE((SELECT setting_value::int FROM system_settings
                                       WHERE setting_key = 'inventory.near_expiry_days'), 30) AS near_expiry
                FROM sales_line_allocations a
                JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                JOIN lots lo               ON lo.lot_id = a.lot_id
                JOIN product_variants v    ON v.variant_id = l.variant_id
                JOIN grind_sizes g         ON g.grind_size_id = v.grind_size_id
                WHERE l.sales_invoice_id = ?
                ORDER BY l.sales_line_id, lo.expiry_date, lo.lot_id
                """;
        List<SalesLineAllocation> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    SalesLineAllocation a = new SalesLineAllocation();
                    a.setAllocationId(rs.getLong("allocation_id"));
                    a.setSalesLineId(rs.getLong("sales_line_id"));
                    a.setLotId(rs.getLong("lot_id"));
                    a.setQuantity(rs.getInt("quantity"));
                    a.setVariantName(rs.getString("variant_name"));
                    a.setWeightG((Integer) rs.getObject("weight_g"));
                    a.setWholeBean(rs.getBoolean("is_whole_bean"));
                    a.setGrindName(rs.getString("grind_name"));
                    a.setLotCode(rs.getString("lot_code"));
                    a.setExpiryDate(rs.getObject("expiry_date", LocalDate.class));
                    a.setNearExpiry(rs.getBoolean("near_expiry"));
                                        a.setScannedQty(rs.getInt("scanned_qty"));
                    a.setLotStock(rs.getInt("lot_stock"));
                    a.setMaxQty(Math.max(rs.getInt("max_qty"), rs.getInt("quantity")));
                    list.add(a);
                }
            }
        }
        return list;
    }

    /* =========================================================
       [138 + 140 + 142] THU TIỀN MẶT + XÁC NHẬN ĐƠN + TRỪ KHO FEFO
       Tất cả trong 1 transaction: lỗi ở bất kỳ bước nào thì không ghi gì cả.
       cashGiven = tiền khách đưa (null nếu đã thu đủ bằng cách khác, VD SePay).
       ========================================================= */
        public void confirmOrder(long invoiceId, int userId, BigDecimal cashGiven) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                confirmInTransaction(con, invoiceId, userId, cashGiven);
                con.commit();
                TierService.afterInvoice(invoiceId);      // khách thành viên: cộng chi tiêu, lên hạng ngay
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                // Trigger no_negative_stock báo "không đủ tồn" khi 2 quầy bán cùng lô cùng lúc
                if (e instanceof SQLException && e.getMessage() != null && e.getMessage().contains("không đủ tồn")) {
                    throw new IllegalArgumentException("Kho vừa thay đổi, không đủ tồn. Tải lại đơn rồi xác nhận lại.");
                }
                throw e;
            }
        }
    }

    /**
     * Các bước xác nhận đơn, chạy trong transaction do nơi gọi mở (không commit ở đây).
     * Dùng chung cho: nhân viên bấm Xác nhận (tiền mặt) và SePay báo thanh toán thành công.
     * userId = null khi hệ thống tự xác nhận (SePay).
     */
    public void confirmInTransaction(Connection con, long invoiceId, Integer userId, BigDecimal cashGiven)
            throws SQLException {
        // 1. Khóa đơn để 2 máy không xác nhận cùng lúc, kiểm tra còn PENDING
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE")) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                if (!"DRAFT".equals(rs.getString(1))) {
                    throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy");
                }
            }
        }

        // 2. Các dòng cần trừ (142.1)
        List<long[]> lines = new ArrayList<>();          // {sales_line_id, variant_id, quantity}
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT sales_line_id, variant_id, quantity FROM sales_invoice_lines "
                + "WHERE sales_invoice_id = ? ORDER BY variant_id")) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lines.add(new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3)});
                }
            }
        }
        if (lines.isEmpty()) throw new IllegalArgumentException("Đơn chưa có hàng nào");

        // 2a. Voucher: kiểm lại điều kiện, chốt tiền giảm, mã -> đã dùng (trước khi tính tiền phải thu)
        service.voucher.VoucherService.onInvoiceConfirmed(con, invoiceId);

        // 2b. Đơn đổi hàng: phiếu đổi đã duyệt lúc xác nhận -> cấn trừ tiền hàng trả
        applyExchangeCredit(con, invoiceId, userId);

        // 3. Thu tiền mặt phần còn thiếu (138). Ghi đúng số còn thiếu, phần dư là tiền thối.
        BigDecimal due = dueAmount(con, invoiceId);
        if (due.signum() > 0) {
            if (cashGiven == null || cashGiven.compareTo(due) < 0) {
                throw new IllegalArgumentException("Khách đưa chưa đủ, còn thiếu " + money(due));
            }
            if (userId == null) throw new IllegalArgumentException("Thu tiền mặt phải có nhân viên xác nhận");
            // (a) confirmInTransaction – bước 3, câu INSERT tiền mặt: lưu tiền khách đưa và tiền thối
            String sqlPay = """
                    INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status,
                                          payment_kind, confirmed_by, paid_at, cash_received, change_amount)
                    VALUES (?, (SELECT payment_method_id FROM payment_methods
                                WHERE method_code = 'CASH' AND is_active),
                            ?, 'SUCCESS', 'CHARGE', ?, now(), ?, ?)
                    """;
            try (PreparedStatement ps = con.prepareStatement(sqlPay)) {
                ps.setLong(1, invoiceId);
                ps.setBigDecimal(2, due);
                ps.setInt(3, userId);
                ps.setBigDecimal(4, cashGiven);                 // tiền khách đưa
                ps.setBigDecimal(5, cashGiven.subtract(due));   // tiền thối
                ps.executeUpdate();
            }
        } else if (due.signum() < 0) {
            // 3b. Khách chuyển khoản dư tại quầy: nhân viên thối tiền mặt phần dư ngay
            settleTransferOverpay(con, invoiceId, due.negate());
        }

                // 4. Trừ kho đúng các lô đã chọn / đã quét (142, bán theo mã lô)
        lotDao.deductLots(con, invoiceId, userId);

        // 5. Chuyển đơn sang đã xác nhận (140.1)
        try (PreparedStatement ps = con.prepareStatement(
                                "UPDATE sales_invoices SET order_status = 'COMPLETED', confirmed_at = now() WHERE sales_invoice_id = ? AND order_status = 'DRAFT'")) {

            ps.setLong(1, invoiceId);
            ps.executeUpdate();
        }
        
        // 6. QR SePay còn chờ của đơn (khách đổi sang trả tiền mặt) -> hủy, tránh treo giao dịch
        try (PreparedStatement ps = con.prepareStatement(
                "UPDATE payments SET status = 'CANCELLED' WHERE sales_invoice_id = ? AND status = 'PENDING'")) {
            ps.setLong(1, invoiceId);
            ps.executeUpdate();
        }
    }

    /**
     * Khách chuyển khoản (SePay) dư tại quầy -> nhân viên thối tiền mặt phần dư ngay lúc xác nhận, không qua chủ.
     * Ghi vào giao dịch chuyển khoản gần nhất giống cách ghi tiền mặt:
     *   amount = phần tính vào đơn, cash_received = số khách chuyển, change_amount = số thối.
     * (CHECK ck_payments_cash_calc: cash_received >= amount, change_amount = cash_received - amount)
     * Giao dịch đó nhỏ hơn hoặc bằng phần dư (VD chuyển trùng nguyên khoản) -> giữ nguyên, đơn vẫn "Thu dư", chủ hoàn ở trang Cấu hình.
     */
    private void settleTransferOverpay(Connection con, long invoiceId, BigDecimal over) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE payments SET cash_received = amount, change_amount = ?, amount = amount - ?
                WHERE payment_id = (
                    SELECT p.payment_id
                    FROM payments p
                    JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                    WHERE p.sales_invoice_id = ? AND p.status = 'SUCCESS' AND p.payment_kind = 'CHARGE'
                      AND pm.is_online AND p.cash_received IS NULL AND p.amount > ?
                    ORDER BY p.paid_at DESC, p.payment_id DESC
                    LIMIT 1)
                """)) {
            ps.setBigDecimal(1, over);
            ps.setBigDecimal(2, over);
            ps.setLong(3, invoiceId);
            ps.setBigDecimal(4, over);
            ps.executeUpdate();
        }
    }

    /* =========================================================
       [135] HỦY ĐƠN CHƯA XÁC NHẬN
       Chưa trừ kho nên không hoàn kho; QR SePay đang chờ bị hủy theo.
       ========================================================= */
    public void cancelPendingOrder(long invoiceId, int userId, String reason) throws SQLException {
        if (reason == null || reason.isBlank()) throw new IllegalArgumentException("Chọn lý do hủy");

        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE")) {
                    ps.setLong(1, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                        if (!"DRAFT".equals(rs.getString(1))) {
                            throw new IllegalArgumentException("Chỉ hủy được đơn chưa xác nhận");
                        }
                    }
                }

                // Đã thu tiền (VD khách chuyển khoản 1 phần) thì không hủy ở quầy: phải hoàn tiền, cần chủ
                BigDecimal paid = paidAmount(con, invoiceId);
                if (paid.signum() > 0) {
                    throw new IllegalArgumentException("Đơn đã thu " + money(paid)
                            + ", không hủy ở quầy được. Báo chủ cửa hàng xử lý hoàn tiền.");
                }
                                // Bỏ các lô đã chọn (chưa trừ kho)
                lotDao.releaseLots(con, invoiceId);
                service.voucher.VoucherService.onInvoiceCancelled(con, invoiceId);   // nhả mã giảm giá
                // 135.2 hủy QR SePay còn chờ
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE payments SET status = 'CANCELLED' WHERE sales_invoice_id = ? AND status = 'PENDING'")) {
                    ps.setLong(1, invoiceId);
                    ps.executeUpdate();
                }

                // 135.1 hủy đơn (chưa trừ kho -> is_restocked = false)
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_invoices
                        SET order_status = 'CANCELLED', cancelled_by = ?, cancelled_at = now(),
                            cancel_reason = ?, is_restocked = false
                        WHERE sales_invoice_id = ? AND order_status = 'DRAFT'
                        """)) {
                    ps.setInt(1, userId);
                    ps.setString(2, reason.trim());
                    ps.setLong(3, invoiceId);
                    ps.executeUpdate();
                }

                writeAudit(con, userId, "CANCEL_PENDING_INVOICE", invoiceId, reason.trim());
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* =========================================================
       [145] GHI NHẬN XUẤT HÓA ĐƠN (mỗi lần bấm In ở màn bán hàng)
       ========================================================= */
    public void logExportInvoice(long invoiceId, int userId) throws SQLException {
        try (Connection con = connect()) {
            writeAudit(con, userId, "EXPORT_INVOICE", invoiceId, null);
                        try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE sales_invoices SET print_count = print_count + 1 WHERE sales_invoice_id = ?")) {
                ps.setLong(1, invoiceId);
                ps.executeUpdate();
            }
        }
        
    }

    /* =========================================================
       CHỈ SỐ TRONG NGÀY + THÔNG TIN IN HÓA ĐƠN
       Nhân viên chỉ xem thu trong ngày: tiền thu - tiền hoàn của giao dịch SUCCESS hôm nay.
       ========================================================= */
    public Map<String, Object> findOverview() throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        String sqlIncome = """
                SELECT COALESCE(SUM(CASE WHEN p.payment_kind = 'CHARGE' THEN p.amount ELSE -p.amount END)
                                FILTER (WHERE pm.method_code = 'CASH'), 0)  AS cash_today,
                       COALESCE(SUM(CASE WHEN p.payment_kind = 'CHARGE' THEN p.amount ELSE -p.amount END)
                                FILTER (WHERE pm.method_code <> 'CASH'), 0) AS online_today,
                       COALESCE(SUM(CASE WHEN p.payment_kind = 'CHARGE' THEN p.amount ELSE -p.amount END), 0) AS income_today,
                       COUNT(DISTINCT p.sales_invoice_id) FILTER (WHERE si.order_status = 'COMPLETED') AS confirmed_today
                FROM payments p
                JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                JOIN sales_invoices si  ON si.sales_invoice_id = p.sales_invoice_id
                WHERE p.status = 'SUCCESS'
                  AND p.paid_at >= ((now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)::timestamp
                                   AT TIME ZONE 'Asia/Ho_Chi_Minh'
                """;
        try (Connection con = connect()) {
            try (PreparedStatement ps = con.prepareStatement(sqlIncome);
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                result.put("cashToday", rs.getBigDecimal("cash_today"));
                result.put("onlineToday", rs.getBigDecimal("online_today"));
                result.put("incomeToday", rs.getBigDecimal("income_today"));
                result.put("confirmedToday", rs.getInt("confirmed_today"));
            }
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT COUNT(*) FROM sales_invoices WHERE order_status = 'DRAFT'");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                result.put("pendingCount", rs.getInt(1));
            }
                        // SePay đang bật? (trang cấu hình 163) -> màn bán hàng khóa nút QR khi tắt
            try (PreparedStatement ps = con.prepareStatement(
                                        "SELECT COALESCE(bool_or(is_active), false) FROM payment_methods WHERE method_code = 'SEPAY'");
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                result.put("sepayActive", rs.getBoolean(1));
            }
            // Thông tin in trên hóa đơn (C6)
            try (PreparedStatement ps = con.prepareStatement(
                    "SELECT setting_key, setting_value FROM system_settings WHERE setting_key LIKE 'invoice.%'");
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    // invoice.store_name -> storeName ...
                    String key = rs.getString(1).substring("invoice.".length());
                    result.put(toCamel(key), rs.getString(2));
                }
            }
        }
        return result;
    }

    /* =========================================================
       NGƯỜI THAO TÁC (khi chưa có đăng nhập)
       ========================================================= */

    /** Tài khoản quầy (STAFF) đang hoạt động, không có thì lấy tài khoản đầu tiên. */
    public Integer findDefaultUserId() throws SQLException {
        String sql = """
                SELECT u.user_id
                FROM users u JOIN roles r ON r.role_id = u.role_id
                WHERE u.status = 'ACTIVE'
                ORDER BY (r.role_code = 'STAFF') DESC, u.user_id
                LIMIT 1
                """;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getInt(1) : null;
        }
    }

    /* =========================================================
       HÀM PHỤ
       ========================================================= */

    /** C2: đơn phải tồn tại và còn PENDING thì mới được sửa */
    private void requirePending(Connection con, long invoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ?")) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                if (!"DRAFT".equals(rs.getString(1))) {
                    throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy, không sửa được");
                }
            }
        }
    }

    private int sellableQty(Connection con, int variantId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(SQL_SELLABLE_QTY)) {
            ps.setInt(1, variantId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt("qty");
            }
        }
    }

    /** Đã thu thực tế = thu - hoàn (giao dịch SUCCESS) */
    private BigDecimal paidAmount(Connection con, long invoiceId) throws SQLException {
        String sql = """
                SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
                FROM payments WHERE sales_invoice_id = ? AND status = 'SUCCESS'
                """;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1);
            }
        }
    }

    /** Còn phải thu = tổng tiền - giảm giá + ưu đãi thu hồi - đã thu (C8) */
    private BigDecimal dueAmount(Connection con, long invoiceId) throws SQLException {
        BigDecimal total;
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT COALESCE((SELECT SUM(quantity * unit_price) FROM sales_invoice_lines WHERE sales_invoice_id = si.sales_invoice_id), 0)
                       - si.discount_amount + si.discount_reclaim
                FROM sales_invoices si WHERE si.sales_invoice_id = ?
                """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                total = rs.getBigDecimal(1);
            }
        }
        return total.subtract(paidAmount(con, invoiceId)).subtract(exchangeCredit(con, invoiceId));
    }

    /** Số cấn trừ được cho đơn đổi đang lập (0 nếu không phải đơn đổi / phiếu chưa duyệt) */
    public static BigDecimal exchangeCredit(Connection con, long invoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT fn_exchange_credit(?)")) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1);
            }
        }
    }

    /**
     * Cấn trừ đổi hàng khi xác nhận đơn đổi (chạy trong transaction xác nhận):
     *   phiếu đổi gắn đơn này đã APPROVED -> ghi CHARGE "Cấn trừ đổi hàng" trên đơn đổi
     *   và REFUND cùng số tiền trên đơn gốc (gắn sales_return_id), doanh thu 2 đơn bù trừ nhau.
     * Phiếu còn chờ duyệt: không cấn trừ, khách trả đủ đơn đổi, chủ duyệt xong hoàn tiền riêng.
     * Phần giá trị hàng trả chưa cấn trừ hết (đơn đổi rẻ hơn) hoàn ở phiếu: "Hoàn tiền phần chưa đổi".
     */
    private void applyExchangeCredit(Connection con, long invoiceId, Integer userId) throws SQLException {
        Long returnId = null, oldInvoiceId = null;
        Integer reviewer = null;
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT sales_return_id, sales_invoice_id, reviewed_by FROM sales_returns
                WHERE new_invoice_id = ? AND request_type = 'EXCHANGE' AND status = 'APPROVED'
                FOR UPDATE
                """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return;
                returnId = rs.getLong(1);
                oldInvoiceId = rs.getLong(2);
                reviewer = (Integer) rs.getObject(3);
            }
        }
        BigDecimal credit = exchangeCredit(con, invoiceId);
        if (credit.signum() <= 0) return;
        Integer by = userId != null ? userId : reviewer;      // SePay tự xác nhận: người duyệt phiếu
        String sql = """
                INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind,
                                      confirmed_by, paid_at, sales_return_id)
                VALUES (?, (SELECT payment_method_id FROM payment_methods WHERE method_code = 'EXCHANGE_CREDIT'),
                        ?, 'SUCCESS', ?, ?, now(), ?)
                """;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, invoiceId);                          // thu trên đơn đổi
            ps.setBigDecimal(2, credit);
            ps.setString(3, "CHARGE");
            ps.setObject(4, by, Types.INTEGER);
            ps.setNull(5, Types.BIGINT);
            ps.addBatch();
            ps.setLong(1, oldInvoiceId);                       // hoàn trên đơn gốc
            ps.setBigDecimal(2, credit);
            ps.setString(3, "REFUND");
            ps.setObject(4, by, Types.INTEGER);
            ps.setLong(5, returnId);
            ps.addBatch();
            ps.executeBatch();
        }
        writeAudit(con, by, "EXCHANGE_CREDIT", invoiceId, "Cấn trừ " + money(credit) + " từ phiếu đổi #" + returnId);

        // Đổi sang hàng rẻ hơn: phần hàng hoàn chưa cấn trừ hết KHÔNG tự ghi hoàn nữa (08/12).
        // Khách đang ở quầy -> màn bán hàng chuyển sang hộp hoàn tiền mặt: in phiếu chi, khách ký, chụp ảnh.
        // Bỏ dở thì khoản dư nằm ở tab Chờ hoàn tiền.
    }

    /** Phần giá trị hàng hoàn của phiếu chưa hoàn / cấn trừ, không vượt số thực thu còn lại của đơn gốc */
    private BigDecimal exchangeLeftover(Connection con, long returnId, long oldInvoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT GREATEST(0, LEAST(
                    (SELECT COALESCE(SUM(rl.quantity * l.unit_price - rl.discount_share), 0)   -- giá thực thu (voucher)
                       FROM sales_return_lines rl
                       JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                       JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                      WHERE rl.sales_return_id = ?)
                  - (SELECT COALESCE(SUM(amount), 0) FROM payments
                      WHERE sales_return_id = ? AND status = 'SUCCESS' AND payment_kind = 'REFUND'),
                    (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
                       FROM payments WHERE sales_invoice_id = ? AND status = 'SUCCESS')))
                """)) {
            ps.setLong(1, returnId);
            ps.setLong(2, returnId);
            ps.setLong(3, oldInvoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBigDecimal(1);
            }
        }
    }

    /**
     * Tiền hàng hoàn dư phải trả lại khách của đơn đổi (màn POS: dòng "Hoàn lại khách"):
     *   đơn đang lập: dự kiến = phần hàng hoàn còn lại - số sẽ cấn trừ vào đơn này
     *   đơn đã xác nhận: phần hàng hoàn còn chưa hoàn (0 khi đã làm phiếu chi)
     * Phiếu chưa duyệt / không phải đơn đổi -> 0.
     */
    public BigDecimal exchangeCashBack(long invoiceId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT r.sales_return_id, r.sales_invoice_id, r.status, si.order_status
                     FROM sales_returns r JOIN sales_invoices si ON si.sales_invoice_id = r.new_invoice_id
                     WHERE r.new_invoice_id = ? AND r.request_type = 'EXCHANGE'
                     """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next() || !"APPROVED".equals(rs.getString(3))) return BigDecimal.ZERO;
                long returnId = rs.getLong(1), oldInvoiceId = rs.getLong(2);
                if ("DRAFT".equals(rs.getString(4))) {
                    BigDecimal left = exchangeLeftover(con, returnId, oldInvoiceId).subtract(exchangeCredit(con, invoiceId));
                    return left.signum() > 0 ? left : BigDecimal.ZERO;
                }
                // Đơn đổi đã xác nhận: phần hàng hoàn còn chưa hoàn (khách có mặt -> hộp hoàn tiền mặt)
                return exchangeLeftover(con, returnId, oldInvoiceId);
            }
        }
    }

    private void writeAudit(Connection con, Integer userId, String action, long invoiceId, String reason) throws SQLException {
        String sql = """
                INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                VALUES (?, ?, 'sales_invoices', ?, CASE WHEN ? IS NULL THEN NULL ELSE jsonb_build_object('reason', ?) END)
                """;
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setObject(1, userId, Types.INTEGER);         // null = hệ thống tự làm
            ps.setString(2, action);
            ps.setLong(3, invoiceId);
            ps.setString(4, reason);
            ps.setString(5, reason);
            ps.executeUpdate();
        }
    }

    private static String money(BigDecimal value) {
        return String.format("%,.0fđ", value).replace(',', '.');
    }

    /** store_name -> storeName */
    private static String toCamel(String key) {
        StringBuilder sb = new StringBuilder();
        boolean upper = false;
        for (char c : key.toCharArray()) {
            if (c == '_') { upper = true; continue; }
            sb.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        return sb.toString();
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}