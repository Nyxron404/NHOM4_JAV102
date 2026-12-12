package dao.longdtta00178;

import service.longdtta00178.TierService;

import service.LotQrService;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uri.DBConnect;

/**
 * ĐỔI / TRẢ HÀNG (UC 169, 181–189).
 *
 *   169 Hoàn, đổi tại quầy        channel COUNTER     : nhân viên tự làm, <= return.counter_minutes sau xác nhận,
 *                                                       không kiểm bao bì, duyệt ngay, hoàn kho + hoàn tiền mặt trong cùng transaction
 *   181 Yêu cầu sau rời cửa hàng  channel AFTER_LEAVE : <= return.max_days ngày, bắt buộc checklist + ảnh + họ tên, SĐT,
 *                                                       PENDING chờ chủ duyệt (chưa cộng kho)
 *   183 Ghi nhận từ chối                              : REJECTED ngay, bắt buộc lý do + ảnh, gắn cờ cảnh báo lên đơn gốc
 *   186 Chủ duyệt / từ chối yêu cầu                   : duyệt -> hoàn kho về đúng lô (hàng lỗi giữ riêng)
 *   187 Chủ hoàn tiền yêu cầu đã duyệt                : tiền mặt hoặc chuyển khoản thủ công
 *   188 Xử lý hàng lỗi                                : xuất hủy (tính lỗ) hoặc trả lại tồn bán
 *   189 Thông báo                                     : RETURN_REQ khi có yêu cầu mới, DEFECT_ITEM khi có hàng lỗi về kho
 *
 * Kho:  hàng trả về luôn ghi SALE_RETURN về đúng lô đã bán (allocation).
 *       Hàng lỗi ghi thêm DEFECT_HOLD (âm) để không bán được; xử lý xong ghi DEFECT_RELEASE (dương),
 *       nếu xuất hủy thì tiếp DISPOSAL (âm) trên phiếu xuất hủy lý do CUSTOMER_RETURN_DEFECT.
 * Tiền: hoàn tiền = 1 dòng payments REFUND có sales_return_id; doanh thu = thu - hoàn theo ngày phát sinh.
 */
public class SalesReturnDAO {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    /**
     * 9 tiêu chí kiểm bao bì cho MỖI túi khách mang trả sau khi rời quầy, chia 2 nhóm theo cách các bên lớn
     * tách "khách làm hỏng" (customer damaged) với "lỗi sản phẩm" (defective):
     *   CUSTOMER - dấu hiệu đã mở / do người mua: 1 mục không đạt là KHÔNG nhận, chỉ ghi nhận từ chối
     *   PRODUCT  - lỗi sản phẩm (túi còn nguyên niêm phong): không đạt -> vẫn lập phiếu, túi thành hàng lỗi
     *              (chủ xử lý: xuất hủy / trả về bán / trả nhà cung cấp)
     * mode PHOTO: bắt buộc 1 ảnh riêng · TEXT: không chụp được, không đạt thì ghi điểm khác lạ
     * (06/12: bỏ "Còn hạn bán": hàng đã hết hạn mà túi còn nguyên vẫn được đổi / trả trong return.max_days)
     */
    public record Criterion(String key, String group, String label, String hint, String mode, String fault) {}

    /**
     * 12/12 Bộ tiêu chí theo lý do. Đổi ý / Sai cỡ xay / Hết hạn / Khác (bán lại được): 4 mục.
     * Đã gộp tem niêm phong + đường hàn + khóa zip thành 1 mục; bỏ "Nhãn đọc rõ" (trùng ảnh mã lô),
     * "Không mùi lạ" và "Đúng khối lượng" (túi còn niêm thì không ngửi, không cần cân).
     */
    public static final List<Criterion> CRITERIA = List.of(
            new Criterion("lotMatch", "Dấu hiệu đã mở", "Mã lô in trên túi trùng mã vừa quét",
                    "Chụp vùng in mã lô, HSD trên túi cùng miếng tem QR", "PHOTO", "CUSTOMER"),
            new Criterion("sealIntact", "Dấu hiệu đã mở", "Niêm phong, đường hàn, khóa zip còn nguyên",
                    "Chụp cận tem niêm phong và mép hàn", "PHOTO", "CUSTOMER"),
            new Criterion("bodyIntact", "Dấu hiệu đã mở", "Thân túi không rách, thủng, móp", "Chụp toàn thân túi", "PHOTO", "CUSTOMER"),
            new Criterion("valveIntact", "Lỗi sản phẩm", "Van một chiều nguyên vẹn, túi kín khí", "Chụp cận van, ép nhẹ chỉ xì ở van", "PHOTO", "PRODUCT"));

    /**
     * 08/12: kiểm nhanh khi đổi / trả TẠI QUẦY (khách còn đứng chờ). Chỉ 1 ảnh bắt buộc / túi (mã lô in trên túi
     * cùng tem QR, chống tráo tem giữa gói đắt và gói rẻ). Mode CHECK: chỉ bấm Đạt / Không đạt, KHÔNG ĐẠT thì
     * bắt buộc chụp ảnh. Túi xì hơi (PRODUCT) không hoàn ngay: phiếu chờ chủ duyệt vì không phân biệt được
     * van lỗi hay bị châm kim.
     */
    public static final List<Criterion> COUNTER_CRITERIA = List.of(
            CRITERIA.get(0),
            new Criterion("sealIntact", "Dấu hiệu đã mở", "Niêm phong, đường hàn, khóa zip còn nguyên",
                    "Không đạt: chụp chỗ bị mở", "CHECK", "CUSTOMER"),
            new Criterion("bodyIntact", "Dấu hiệu đã mở", "Thân túi không rách, thủng, móp",
                    "Không đạt: chụp chỗ rách, thủng", "CHECK", "CUSTOMER"),
            new Criterion("airTight", "Lỗi sản phẩm", "Túi căng, ép nhẹ chỉ xì ở van",
                    "Không đạt: chụp túi bị xì, phiếu chờ chủ duyệt", "CHECK", "PRODUCT"));

    /**
     * 12/12 Khách báo lỗi sản phẩm / Nghi trộn tạp chất (cả 2 kênh): ảnh mã lô, ảnh chỗ lỗi, cân nếu khách báo thiếu.
     * Niêm phong chỉ bấm Đạt / Không đạt: xay sẵn đã mở vẫn nhận vào hàng lỗi, nguyên hạt đã mở vẫn không nhận.
     */
    public static final List<Criterion> FAULT_CRITERIA = List.of(
            CRITERIA.get(0),
            new Criterion("sealIntact", "Dấu hiệu đã mở", "Niêm phong, đường hàn, khóa zip còn nguyên",
                    "Xay sẵn đã mở vẫn nhận vào hàng lỗi. Không đạt: chụp chỗ bị mở", "CHECK", "CUSTOMER"),
            new Criterion("defectSeen", "Lỗi sản phẩm", "Không thấy mốc, vón, vụn lạ, màu lạ",
                    "Chụp phần cà phê hoặc chỗ khách báo lỗi", "PHOTO", "PRODUCT"),
            new Criterion("weightOk", "Lỗi sản phẩm", "Đúng khối lượng",
                    "Khách báo thiếu thì cân. Không đạt: chụp màn hình cân", "CHECK", "PRODUCT"));

    /** Tiêu chí theo kênh (giữ cho code cũ) */
    public static List<Criterion> criteriaOf(String channel) {
        return criteriaOf(channel, null);
    }

    /** 12/12 Tiêu chí theo kênh và lý do */
    public static List<Criterion> criteriaOf(String channel, String reasonCode) {
        if (reasonCode != null && PRODUCT_FAULT_REASONS.contains(reasonCode)) return FAULT_CRITERIA;
        return "COUNTER".equals(channel) ? COUNTER_CRITERIA : CRITERIA;
    }

    /** Mọi khóa tiêu chí (2 kênh) để controller đọc dữ liệu túi */
    public static final List<Criterion> ALL_CRITERIA;
    static {
        List<Criterion> all = new ArrayList<>(CRITERIA);
        for (Criterion c : COUNTER_CRITERIA) if (all.stream().noneMatch(x -> x.key().equals(c.key()))) all.add(c);
        for (Criterion c : FAULT_CRITERIA) if (all.stream().noneMatch(x -> x.key().equals(c.key()))) all.add(c);
        ALL_CRITERIA = List.copyOf(all);
    }

    public static final List<String> REASON_CODES =
            List.of("CHANGE_MIND", "EXPIRED", "DEFECT", "WRONG_GRIND", "ADULTERATION", "OTHER");
    /** 12/12: lý do lỗi hàng - túi xay sẵn đã mở chỉ nhận với các lý do này (bột đã hở không bán lại được) */
    public static final List<String> PRODUCT_FAULT_REASONS = List.of("DEFECT", "ADULTERATION");
    /** Khách nhận tiền: WAIT chờ tại quầy | CASH_LATER về, quay lại lấy tiền mặt | TRANSFER về, nhận chuyển khoản */
    public static final List<String> REFUND_PREFS = List.of("WAIT", "CASH_LATER", "TRANSFER");

    /** Kết quả tạo phiếu: id phiếu + đơn đổi vừa lập (đổi hàng) */
    public record Created(long returnId, Long newInvoiceId, String newInvoiceNo, String status, String pendingNote) {}

    /** Ảnh đã upload (Cloudinary / local) */
    public record Image(String url, String publicId) {}

    /** Kết quả kiểm 1 túi: đạt / không đạt, ghi chú, ảnh theo từng tiêu chí */
    public static class Bag {
        public long allocationId;
        public String lotCode;            // mã lô nhân viên quét / gõ từ túi (bỏ khoảng trắng, phân biệt hoa thường)
        public String entry;              // SCAN (camera, QR có chữ ký) | TYPED (gõ tay -> phải chờ chủ duyệt)
        public String qr;                 // nội dung QR quét được (SCAN): server kiểm lại chữ ký
        public Map<String, Boolean> ok = new LinkedHashMap<>();
        public Map<String, String> note = new LinkedHashMap<>();
        public Map<String, Image> image = new LinkedHashMap<>();
    }

    /** Kênh theo thời gian khác kênh phiếu gửi lên (vừa hết 10 phút): controller trả 409 kèm kênh đúng */
    public static class ChannelChanged extends IllegalArgumentException {
        public final String channel;
        public ChannelChanged(String channel, String message) {
            super(message);
            this.channel = channel;
        }
    }

    /** Dữ liệu tạo phiếu */
    public static class CreateRequest {
        public long invoiceId;
        public String channel;            // COUNTER | AFTER_LEAVE
        public String requestType;        // RETURN | EXCHANGE
        public boolean reject;            // true = ghi nhận từ chối (183)
        public String reason;
        public String reasonCode;         // CHANGE_MIND | EXPIRED | DEFECT | WRONG_GRIND | ADULTERATION | OTHER
        public long customerId;           // khách đã xác thực OTP (controller lấy từ phiên), phải trùng khách của đơn
        public String refundPref;         // rời quầy: WAIT | CASH_LATER | TRANSFER (khách nhận tiền thế nào)
        public boolean owner;             // người lập có quyền duyệt (chủ): túi gõ tay mã lô không cần chờ duyệt
        public String manualReason;       // lý do gõ tay mã lô (tem hỏng, camera không đọc được)
        public List<Bag> bags = new ArrayList<>();      // mỗi phần tử = 1 túi khách mang trả
    }

    /* =========================================================
       10/12: ĐỔI / TRẢ CHỈ CHO KHÁCH CÓ TÀI KHOẢN, ĐƠN ĐÃ GẮN TÀI KHOẢN
       Nhân viên nhập SĐT -> OTP gửi về SĐT đó -> khách đọc mã -> mở chức năng đổi / trả cho tài khoản
       (controller giữ trong phiên nhân viên return.otp_unlock_minutes phút). Mở xong mới tra được đơn của khách.
       ========================================================= */

    /** Tài khoản theo SĐT (đã chuẩn hóa 0xxxxxxxxx): customerId, displayName, phone, status, tierName, tierColor; null nếu không có */
    public Map<String, Object> customerByPhone(String phone) throws SQLException {
        try (Connection con = connect()) {
            return one(con, """
                    SELECT c.customer_id, c.display_name, c.phone, c.status, t.tier_name, t.color_hex AS tier_color
                    FROM customers c
                    LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                    WHERE c.phone = ? AND c.anonymized_at IS NULL
                    """, phone);
        }
    }

    /** Khách vừa mở bằng OTP: thông tin tài khoản + các đơn đã gắn còn trong hạn return.max_days (tính từ đơn gốc) */
    public Map<String, Object> customerOrders(long customerId) throws SQLException {
        try (Connection con = connect()) {
            Map<String, Object> c = one(con, """
                    SELECT c.customer_id, c.display_name, c.phone, c.status, t.tier_name, t.color_hex AS tier_color
                    FROM customers c
                    LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                    WHERE c.customer_id = ?
                    """, customerId);
            if (c == null) throw new IllegalArgumentException("Không tìm thấy tài khoản khách");
            int maxDays = setting(con, "return.max_days", 7);
            c.put("maxDays", maxDays);
            c.put("orders", list(con, """
                    SELECT si.sales_invoice_id, si.invoice_no, COALESCE(si.confirmed_at, si.created_at) AS confirmed_at,
                           t.total_amount, si.return_status,
                           EXISTS (SELECT 1 FROM sales_returns r WHERE r.new_invoice_id = si.sales_invoice_id) AS from_exchange,
                           (SELECT COALESCE(SUM(a.quantity), 0) FROM sales_line_allocations a
                              JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                             WHERE l.sales_invoice_id = si.sales_invoice_id)::int AS bags,
                           fn_return_root_at(si.sales_invoice_id) + make_interval(days => ?) AS return_until
                    FROM sales_invoices si
                    JOIN v_sales_invoice_totals t ON t.sales_invoice_id = si.sales_invoice_id
                    WHERE si.customer_id = ? AND si.order_status = 'COMPLETED'
                      AND fn_return_root_at(si.sales_invoice_id) + make_interval(days => ?) > now()
                    ORDER BY COALESCE(si.confirmed_at, si.created_at) DESC
                    """, maxDays, customerId, maxDays));
            return c;
        }
    }

    /** Số phút mở đổi / trả sau khi khách xác thực OTP */
    public int unlockMinutes() throws SQLException {
        try (Connection con = connect()) {
            return setting(con, "return.otp_unlock_minutes", 30);
        }
    }

    /** Nhật ký mở đổi / trả bằng OTP (ai mở, cho khách nào) */
    public void auditUnlock(int userId, long customerId, long otpId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                     VALUES (?, 'RETURN_UNLOCK', 'customers', ?, CAST(? AS JSONB))
                     """)) {
            ps.setInt(1, userId);
            ps.setLong(2, customerId);
            ps.setString(3, "{\"otpId\":" + otpId + "}");
            ps.executeUpdate();
        }
    }

    /* =========================================================
       [184] TRA ĐƠN ĐỂ ĐỔI / TRẢ: đầu đơn, các lô đã bán (còn trả được bao nhiêu),
             lịch sử đổi/trả của đơn, cờ cảnh báo đã từng bị từ chối
       ========================================================= */
    public Map<String, Object> findInvoiceForReturn(Long invoiceId, String invoiceNo) throws SQLException {
        try (Connection con = connect()) {
            Map<String, Object> invoice = one(con, """
                    SELECT si.sales_invoice_id, si.invoice_no, si.order_status, si.created_at,
                           COALESCE(si.confirmed_at, si.created_at) AS confirmed_at,
                           FLOOR(EXTRACT(EPOCH FROM now() - COALESCE(si.confirmed_at, si.created_at)) / 60)::int
                               AS minutes_since,
                           FLOOR(EXTRACT(EPOCH FROM now() - COALESCE(si.confirmed_at, si.created_at)))::bigint
                               AS seconds_since,
                           fn_return_root_at(si.sales_invoice_id) AS root_at,
                           FLOOR(EXTRACT(EPOCH FROM now() - fn_return_root_at(si.sales_invoice_id)) / 60)::int
                               AS root_minutes,
                           t.total_amount, si.customer_id
                    FROM sales_invoices si
                    JOIN v_sales_invoice_totals t ON t.sales_invoice_id = si.sales_invoice_id
                    WHERE (CAST(? AS BIGINT) IS NOT NULL AND si.sales_invoice_id = CAST(? AS BIGINT))
                       OR (CAST(? AS BIGINT) IS NULL AND upper(si.invoice_no) = upper(?))
                    """, invoiceId, invoiceId, invoiceId, invoiceNo == null ? "" : invoiceNo.trim());
            if (invoice == null) throw new IllegalArgumentException("Không tìm thấy hóa đơn");
            long id = ((Number) invoice.get("salesInvoiceId")).longValue();

            int counterMinutes = setting(con, "return.counter_minutes", 10);
            int maxDays = setting(con, "return.max_days", 7);
            int minutes = ((Number) invoice.get("minutesSince")).intValue();
            boolean paid = "COMPLETED".equals(invoice.get("orderStatus"));
            invoice.put("counterMinutes", counterMinutes);
            invoice.put("maxDays", maxDays);
            // 08/12: kênh do thời gian quyết định, không hỏi "khách đang ở đâu":
            // < return.counter_minutes kể từ xác nhận đơn = Đổi trả nhanh (COUNTER), quá = Đổi trả có duyệt (AFTER_LEAVE)
            long seconds = ((Number) invoice.get("secondsSince")).longValue();
            long left = Math.max(0, counterMinutes * 60L - seconds);
            invoice.put("counterAllowed", paid && left > 0);
            invoice.put("counterSecondsLeft", paid ? left : 0);
            // Hạn 7 ngày tính từ đơn gốc đầu tiên: đơn đổi không được hạn mới (chặn đổi nối tiếp để kéo dài hạn)
            int rootMinutes = ((Number) invoice.get("rootMinutes")).intValue();
            invoice.put("afterLeaveAllowed", paid && rootMinutes <= maxDays * 24 * 60);
            invoice.put("fromExchange", rootMinutes != minutes);
            invoice.put("paidAmount", paidAmount(con, id));
            // Tiền của đơn để so sánh: đã thu ban đầu, đã cấn trừ sang đơn đổi, đã hoàn tiền (net = paidAmount)
            invoice.putAll(one(con, """
                    SELECT COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'CHARGE'), 0) AS charged_amount,
                           COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'REFUND'
                                                            AND pm.method_code = 'EXCHANGE_CREDIT'), 0) AS credited_amount,
                           COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'REFUND'
                                                            AND pm.method_code <> 'EXCHANGE_CREDIT'), 0) AS refunded_amount
                    FROM payments p
                    JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                    WHERE p.sales_invoice_id = ? AND p.status = 'SUCCESS'
                    """, id));

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("invoice", invoice);
            result.put("items", list(con, SQL_ITEMS, id));
            result.put("returns", list(con, """
                    SELECT r.sales_return_id, r.return_no, r.channel, r.request_type, r.status, r.reason,
                           r.review_note, r.created_at, u.full_name AS created_by_name,
                           ni.invoice_no AS new_invoice_no
                    FROM sales_returns r
                    JOIN users u ON u.user_id = r.created_by
                    LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                    WHERE r.sales_invoice_id = ?
                    ORDER BY r.created_at DESC
                    """, id));
            Map<String, Object> rejected = one(con, """
                    SELECT COUNT(*) AS n FROM sales_returns WHERE sales_invoice_id = ? AND status = 'REJECTED'
                    """, id);
            result.put("rejectedCount", ((Number) rejected.get("n")).intValue());
            result.put("criteria", criteriaList(CRITERIA));
            result.put("counterCriteria", criteriaList(COUNTER_CRITERIA));
            result.put("faultCriteria", criteriaList(FAULT_CRITERIA));     // 12/12 lý do lỗi hàng
            return result;
        }
    }

    /** Lô đã bán của đơn + số đã trả (đã duyệt) + đang chờ duyệt + còn trả được */
    private static final String SQL_ITEMS = """
            SELECT a.allocation_id, l.sales_line_id, v.variant_code, pr.product_name, v.variant_name, lo.weight_g,
                   g.grind_name, g.is_whole_bean AS whole_bean, lo.lot_id, lo.lot_code, lo.expiry_date, l.unit_price,
                   (lo.expiry_date - (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date) AS days_left,
                   lo.expiry_date <= fn_sell_cutoff() AS to_dispose,
                   a.quantity AS sold_qty,
                   COALESCE(SUM(rl.quantity) FILTER (WHERE r.status = 'APPROVED'), 0)::int AS returned_qty,
                   COALESCE(SUM(rl.quantity) FILTER (WHERE r.status = 'PENDING'), 0)::int  AS pending_qty,
                   -- 12/12 xay tại quầy: không nhận đổi trả
                   CASE WHEN l.counter_grind_size_id IS NOT NULL THEN 0
                        ELSE (a.quantity - COALESCE(SUM(rl.quantity) FILTER (WHERE r.status IN ('APPROVED','PENDING')), 0))::int
                   END AS returnable_qty,
                   (l.counter_grind_size_id IS NOT NULL) AS counter_ground
            FROM sales_line_allocations a
            JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
            JOIN product_variants v    ON v.variant_id = l.variant_id
            JOIN products pr           ON pr.product_id = v.product_id
            JOIN grind_sizes g         ON g.grind_size_id = v.grind_size_id
            JOIN lots lo               ON lo.lot_id = a.lot_id
            LEFT JOIN sales_return_lines rl ON rl.allocation_id = a.allocation_id
            LEFT JOIN sales_returns r       ON r.sales_return_id = rl.sales_return_id
            WHERE l.sales_invoice_id = ?
            GROUP BY a.allocation_id, l.sales_line_id, v.variant_code, pr.product_name, v.variant_name, lo.weight_g,
                     g.grind_name, g.is_whole_bean, lo.lot_id, lo.lot_code, lo.expiry_date, l.unit_price,
                     l.counter_grind_size_id
            ORDER BY l.sales_line_id, lo.expiry_date
            """;

    /* =========================================================
       [169] [181] [183] TẠO PHIẾU ĐỔI / TRẢ
       Trả về sales_return_id. Ảnh đã upload trước (controller), DAO chỉ lưu URL.
       ownerApprove = chủ tự tạo phiếu AFTER_LEAVE -> APPROVED ngay (hoàn kho trong cùng transaction),
       tiền hoàn chủ ghi nhận sau bằng refund() để chọn tiền mặt / chuyển khoản.
       ========================================================= */
    public Created create(CreateRequest r, int userId, boolean ownerApprove) throws SQLException {
        validateInput(r);
        boolean exchange = "EXCHANGE".equals(r.requestType) && !r.reject;
        if (exchange) new SalesOrderDAO().expireDrafts();       // dọn đơn chờ quá hạn trước khi đếm 5 đơn
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                // 1. Khóa đơn gốc: mọi phiếu của cùng 1 đơn chạy lần lượt -> không trả vượt số đã bán
                Map<String, Object> inv = one(con, """
                        SELECT invoice_no, order_status,
                               FLOOR(EXTRACT(EPOCH FROM now() - COALESCE(confirmed_at, created_at)) / 60)::int
                                   AS minutes_since,
                               FLOOR(EXTRACT(EPOCH FROM now() - COALESCE(confirmed_at, created_at)))::bigint
                                   AS seconds_since,
                               FLOOR(EXTRACT(EPOCH FROM now() - fn_return_root_at(sales_invoice_id)) / 60)::int
                                   AS root_minutes,
                               customer_id,
                               (SELECT c.status FROM customers c WHERE c.customer_id = sales_invoices.customer_id) AS customer_status
                        FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE
                        """, r.invoiceId);
                if (inv == null) throw new IllegalArgumentException("Không tìm thấy hóa đơn");
                if (!"COMPLETED".equals(inv.get("orderStatus"))) {
                    throw new IllegalArgumentException("Chỉ đổi / trả được đơn đã xác nhận");
                }
                // 10/12: chỉ đơn đã gắn tài khoản, tài khoản còn hoạt động, đúng khách vừa xác thực OTP
                if (inv.get("customerId") == null) {
                    throw new IllegalArgumentException("Đơn chưa gắn tài khoản thành viên, không đổi / trả được");
                }
                if (!"ACTIVE".equals(inv.get("customerStatus"))) {
                    throw new IllegalArgumentException("Tài khoản khách đang bị khóa hoặc đã xóa, không đổi / trả được");
                }
                if (((Number) inv.get("customerId")).longValue() != r.customerId) {
                    throw new IllegalArgumentException("Đơn không thuộc tài khoản khách vừa xác thực OTP");
                }
                String invoiceNo = (String) inv.get("invoiceNo");

                // 2. Thời hạn. Kênh do server tính theo thời gian (08/12), không tin giá trị trình duyệt gửi:
                // còn trong return.counter_minutes = Đổi trả nhanh, quá = Đổi trả có duyệt. Hai kênh khác bộ tiêu chí
                // nên phiếu lập theo kênh cũ (vừa hết giờ) bị trả lại để giao diện chuyển kênh, giữ phần đã làm
                long seconds = ((Number) inv.get("secondsSince")).longValue();
                int limit = setting(con, "return.counter_minutes", 10);
                String byTime = seconds < limit * 60L ? "COUNTER" : "AFTER_LEAVE";
                if (r.reject) {
                    r.channel = byTime;
                } else if (!byTime.equals(r.channel)) {
                    throw new ChannelChanged(byTime, "COUNTER".equals(byTime)
                            ? "Đơn còn trong " + limit + " phút: chuyển sang đổi trả nhanh"
                            : "Đã quá " + limit + " phút sau khi xác nhận đơn: chuyển sang đổi trả có duyệt, kiểm đủ "
                              + CRITERIA.size() + " mục");
                }
                if (!r.reject && "AFTER_LEAVE".equals(r.channel)) {
                    int days = setting(con, "return.max_days", 7);
                    // tính từ đơn gốc đầu tiên (đơn đổi kế thừa hạn)
                    if (((Number) inv.get("rootMinutes")).intValue() > days * 24 * 60) {
                        throw new IllegalArgumentException("Đơn đã quá " + days + " ngày, không nhận đổi / trả");
                    }
                }

                // 3. Đổi hàng: lập đơn đổi (DRAFT) gắn với phiếu, nhân viên mở ở màn bán hàng để chọn hàng mới
                Long newInvoiceId = exchange ? SalesOrderDAO.insertDraft(con, userId) : null;

                // 4. Kiểm từng túi: thuộc đơn gốc, mã lô quét / gõ từ túi khớp lô đã bán, không vượt số còn trả được,
                // đủ ảnh / ghi chú theo tiêu chí. 08/12: tại quầy cũng kiểm, theo bộ tiêu chí rút gọn COUNTER_CRITERIA
                List<Criterion> crits = criteriaOf(r.channel, r.reasonCode);
                int typedBags = 0;
                int openedBags = 0;      // 12/12: túi xay sẵn đã mở, nhận vì lỗi hàng
                boolean productFault = PRODUCT_FAULT_REASONS.contains(r.reasonCode);
                Map<Long, Map<String, Object>> sold = new LinkedHashMap<>();
                for (Map<String, Object> it : list(con, SQL_ITEMS, r.invoiceId)) {
                    sold.put(((Number) it.get("allocationId")).longValue(), it);
                }
                Map<Long, Integer> wanted = new LinkedHashMap<>();
                // nhóm (allocation, tình trạng) -> các túi; giữ thứ tự nhập
                Map<String, List<Bag>> groups = new LinkedHashMap<>();
                List<Image> looseImages = new ArrayList<>();     // phiếu từ chối: ảnh không gắn dòng
                List<Integer> looseBagNo = new ArrayList<>();
                List<String> looseKey = new ArrayList<>();
                for (int b = 0; b < r.bags.size(); b++) {
                    Bag bag = r.bags.get(b);
                    Map<String, Object> it = sold.get(bag.allocationId);
                    if (it == null) throw new IllegalArgumentException("Có túi không thuộc đơn " + invoiceNo);
                    String who = "Túi " + (b + 1) + " (" + it.get("variantName") + ", lô " + it.get("lotCode") + "): ";
                    if (!r.reject && Boolean.TRUE.equals(it.get("counterGround"))) {   // 12/12 xay tại quầy
                        throw new IllegalArgumentException(who + "đã xay tại quầy theo yêu cầu, không nhận đổi trả");
                    }
                    boolean wholeBean = Boolean.TRUE.equals(it.get("wholeBean"));
                    // 12/12 Sai cỡ xay: chỉ túi xay sẵn (nguyên hạt không có cỡ xay để sai)
                    if (!r.reject && "WRONG_GRIND".equals(r.reasonCode) && wholeBean) {
                        throw new IllegalArgumentException(who + "là nguyên hạt, không dùng lý do Sai cỡ xay");
                    }
                    // Xay sẵn đã mở: nhận khi khách báo lỗi hàng (mùi lạ, mốc, nghi trộn), túi vào kho hàng lỗi
                    boolean openedOk = !wholeBean && productFault;
                    boolean opened = false;
                    // Mã lô từ túi: bắt buộc khi nhận hàng (hàng / tiền đổi chủ), phiếu từ chối thì không bắt buộc
                    // (nhãn rách không đọc được vẫn ghi nhận từ chối được). SCAN: QR phải có chữ ký đúng của cửa hàng.
                    // TYPED: so khớp tuyệt đối (chỉ bỏ khoảng trắng), phiếu phải chờ chủ duyệt nếu người lập không phải chủ
                    String code;
                    if ("SCAN".equals(bag.entry)) {
                        code = LotQrService.verifiedCode(bag.qr);
                    } else {
                        code = bag.lotCode == null ? null : bag.lotCode.replaceAll("\\s+", "");
                        if (code != null && (code.isEmpty() || LotQrService.isQrLink(code))) code = null;
                    }
                    if (code == null) {
                        if (!r.reject) throw new IllegalArgumentException(who + "chưa quét / nhập mã lô trên túi");
                        bag.lotCode = null;
                        bag.entry = null;
                    } else if (!code.equals(it.get("lotCode"))) {
                        throw new IllegalArgumentException(who + "mã lô trên túi " + code + " không khớp lô đã bán");
                    } else {
                        bag.lotCode = code;
                        if (!"SCAN".equals(bag.entry)) {
                            bag.entry = "TYPED";
                            if (!r.reject) typedBags++;
                        }
                    }
                    for (Criterion c : crits) {
                        if (r.reject) break;
                        if ("PHOTO".equals(c.mode()) && bag.image.get(c.key()) == null) {
                            throw new IllegalArgumentException(who + "chưa chụp ảnh " + c.label());
                        }
                        if (!bag.ok.containsKey(c.key())) {
                            throw new IllegalArgumentException(who + "chưa đánh giá " + c.label());
                        }
                        if ("CHECK".equals(c.mode()) && !bag.ok.get(c.key()) && bag.image.get(c.key()) == null) {
                            throw new IllegalArgumentException(who + c.label() + " không đạt: chụp ảnh chỗ lỗi");
                        }
                        if ("TEXT".equals(c.mode()) && !bag.ok.get(c.key()) && trimToNull(bag.note.get(c.key())) == null) {
                            throw new IllegalArgumentException(who + "ghi điểm khác lạ của " + c.label());
                        }
                        if ("CUSTOMER".equals(c.fault()) && !bag.ok.get(c.key())) {
                            if (openedOk) { opened = true; continue; }
                            if (!wholeBean) {
                                throw new IllegalArgumentException(who + c.label() + " không đạt: túi xay sẵn đã mở chỉ nhận"
                                        + " khi khách báo lỗi hàng (chọn lý do Khách báo lỗi sản phẩm hoặc Nghi trộn tạp chất),"
                                        + " không thì dùng Ghi nhận từ chối");
                            }
                            throw new IllegalArgumentException(who + c.label() + " không đạt: túi có dấu hiệu đã mở,"
                                    + " không nhận đổi / trả. Dùng Ghi nhận từ chối");
                        }
                    }
                    if (r.reject) {
                        for (Map.Entry<String, Image> e : bag.image.entrySet()) {
                            looseImages.add(e.getValue());
                            looseBagNo.add(b + 1);
                            looseKey.add(e.getKey());
                        }
                        continue;
                    }
                    wanted.merge(bag.allocationId, 1, Integer::sum);
                    if (opened) openedBags++;
                    // Nghi trộn tạp chất: không bán lại dù bao bì đạt, giữ ở kho hàng lỗi chờ chủ xem
                    String cond = "ADULTERATION".equals(r.reasonCode) || defective(bag, crits) ? "DEFECTIVE" : "RESALABLE";
                    groups.computeIfAbsent(bag.allocationId + "|" + cond, k -> new ArrayList<>()).add(bag);
                }
                for (Map.Entry<Long, Integer> w : wanted.entrySet()) {
                    int left = ((Number) sold.get(w.getKey()).get("returnableQty")).intValue();
                    if (w.getValue() > left) {
                        throw new IllegalArgumentException("Số túi trả vượt số còn trả được của lô "
                                + sold.get(w.getKey()).get("lotCode") + " (còn " + left + " túi)");
                    }
                }
                if (r.reject && looseImages.isEmpty()) throw new IllegalArgumentException("Chụp ít nhất 1 ảnh bằng chứng");

                // 5. Phiếu
                int defectiveBags = 0;
                for (Map.Entry<String, List<Bag>> g : groups.entrySet()) {
                    if (g.getKey().endsWith("|DEFECTIVE")) defectiveBags += g.getValue().size();
                }
                r.manualReason = trimToNull(r.manualReason);
                if (typedBags > 0 && r.manualReason == null) {
                    throw new IllegalArgumentException("Có " + typedBags + " túi gõ tay mã lô: nhập lý do không quét được QR");
                }
                if (r.manualReason != null && r.manualReason.length() > 200) {
                    throw new IllegalArgumentException("Lý do gõ tay mã lô tối đa 200 ký tự");
                }
                // Gõ tay mã lô: nhân viên chỉ gửi phiếu chờ chủ duyệt (kể cả trong 10 phút tại quầy); chủ tự làm thì không
                boolean typedNeedOwner = typedBags > 0 && !r.owner;
                boolean autoApprove = ownerApprove && "AFTER_LEAVE".equals(r.channel) && !r.reject;
                // Tại quầy: túi đạt hết -> duyệt ngay. Có túi xì hơi (lỗi sản phẩm) hoặc túi gõ tay -> chờ chủ duyệt
                boolean counterNow = "COUNTER".equals(r.channel) && defectiveBags == 0 && !typedNeedOwner;
                String defectText = "ADULTERATION".equals(r.reasonCode) ? "nghi trộn tạp chất"
                        : openedBags > 0 ? "túi xay sẵn đã mở" : "túi xì hơi";
                String pendingNote = defectiveBags > 0 && typedNeedOwner ? defectText + ", gõ tay mã lô"
                        : defectiveBags > 0 ? defectText : typedNeedOwner ? "gõ tay mã lô" : null;
                String status = r.reject ? "REJECTED" : counterNow || autoApprove ? "APPROVED" : "PENDING";
                boolean reviewedNow = !"PENDING".equals(status);
                if ("COUNTER".equals(r.channel)) {
                    // Duyệt ngay: khách đang đứng chờ, hoàn tiền mặt. Chờ chủ duyệt: khách có thể không chờ được
                    // -> phải chọn Chờ tại quầy / Quay lại lấy tiền mặt / Nhận chuyển khoản (08/12)
                    if (!"PENDING".equals(status)) r.refundPref = null;
                    else if ("RETURN".equals(r.requestType) && r.refundPref == null) {
                        throw new IllegalArgumentException("Phiếu phải chờ chủ duyệt (" + pendingNote
                                + "): chọn cách khách nhận tiền");
                    }
                }
                String returnNo = nextReturnNo(con);
                String summary = "{\"version\":3,\"channel\":\"" + r.channel + "\",\"bags\":" + r.bags.size()
                        + ",\"defective\":" + defectiveBags + ",\"typed\":" + typedBags + ",\"opened\":" + openedBags
                        + (r.manualReason != null ? ",\"manualReason\":" + jsonText(r.manualReason) : "") + "}";
                long returnId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO sales_returns (return_no, sales_invoice_id, channel, request_type, status, reason,
                                                   checklist, customer_id, new_invoice_id,
                                                   created_by, reviewed_by, reviewed_at, reason_code, refund_pref)
                        VALUES (?, ?, ?, ?, ?, ?, CAST(? AS JSONB), ?, ?, ?, ?, CASE WHEN ? THEN now() END, ?, ?)
                        RETURNING sales_return_id
                        """)) {
                    ps.setString(1, returnNo);
                    ps.setLong(2, r.invoiceId);
                    ps.setString(3, r.channel);
                    ps.setString(4, r.requestType);
                    ps.setString(5, status);
                    ps.setString(6, r.reason);
                    ps.setString(7, summary);
                    ps.setLong(8, r.customerId);
                    ps.setObject(9, newInvoiceId, Types.BIGINT);
                    ps.setInt(10, userId);
                    ps.setObject(11, reviewedNow ? userId : null, Types.INTEGER);
                    ps.setBoolean(12, reviewedNow);
                    ps.setString(13, r.reasonCode);
                    ps.setString(14, r.refundPref);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        returnId = rs.getLong(1);
                    }
                }
                // Khách thành viên: phiếu trả + đơn đổi lấy khách theo đơn gốc (phần khách hàng)
                CustomerLinkDAO.copyFromOriginal(con, r.invoiceId, newInvoiceId, returnId);

                // 6. Dòng hàng: mỗi (lô bán, tình trạng) 1 dòng, checklist từng túi + ảnh theo túi, tiêu chí
                for (Map.Entry<String, List<Bag>> g : groups.entrySet()) {
                    List<Bag> bags = g.getValue();
                    boolean defect = g.getKey().endsWith("|DEFECTIVE");
                    long lineId;
                    try (PreparedStatement ps = con.prepareStatement("""
                            INSERT INTO sales_return_lines (sales_return_id, allocation_id, quantity, item_condition,
                                                            defect_note, defect_status, checklist)
                            VALUES (?, ?, ?, ?, ?, ?, CAST(? AS JSONB))
                            RETURNING return_line_id
                            """)) {
                        ps.setLong(1, returnId);
                        ps.setLong(2, bags.get(0).allocationId);
                        ps.setInt(3, bags.size());
                        ps.setString(4, defect ? "DEFECTIVE" : "RESALABLE");
                        ps.setString(5, defect ? defectNote(bags, crits) : null);
                        ps.setString(6, defect ? "HOLD" : null);
                        ps.setString(7, bagsJson(bags, crits));
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            lineId = rs.getLong(1);
                        }
                    }
                    for (int i = 0; i < bags.size(); i++) {
                        for (Map.Entry<String, Image> e : bags.get(i).image.entrySet()) {
                            insertImage(con, returnId, e.getValue(), lineId, i + 1, e.getKey());
                        }
                    }
                }

                // 6b. Voucher (chốt 10/12): phần giảm của từng túi trả, kiểm giỏ khách giữ lại, thu hồi / khôi phục mã
                if (!r.reject) service.voucher.VoucherService.computeReturn(con, returnId);

                // 7. Ảnh bằng chứng của phiếu từ chối (không có dòng hàng)
                for (int i = 0; i < looseImages.size(); i++) {
                    insertImage(con, returnId, looseImages.get(i), null, looseBagNo.get(i), looseKey.get(i));
                }

                // 8. Theo trạng thái
                BigDecimal refunded = BigDecimal.ZERO;
                if (autoApprove) {
                    // [186] chủ tự duyệt: hoàn kho ngay, hoàn tiền ghi nhận ở bước sau (chọn phương thức)
                    applyStock(con, returnId, r.invoiceId, userId, returnNo, invoiceNo);
                } else if ("APPROVED".equals(status) && exchange) {
                    // [169] đổi tại quầy: hoàn kho ngay, tiền hàng trả cấn trừ khi xác nhận đơn đổi
                    applyStock(con, returnId, r.invoiceId, userId, returnNo, invoiceNo);
                } else if ("APPROVED".equals(status)) {
                    // [169] tại quầy: hoàn kho ngay. Tiền mặt hoàn ở bước kế tiếp qua hộp hoàn tiền
                    // (in phiếu chi, khách ký, chụp ảnh) để có chứng từ - 08/12
                    applyStock(con, returnId, r.invoiceId, userId, returnNo, invoiceNo);
                } else if ("PENDING".equals(status)) {
                    // [189] báo chủ có yêu cầu mới
                    notify(con, "RETURN_REQ", returnId, ("WAIT".equals(r.refundPref)
                                    || ("COUNTER".equals(r.channel) && r.refundPref == null) ? "Khách đang chờ tại quầy: " : "")
                            + ("COUNTER".equals(r.channel) && pendingNote != null ? pendingNote + ", " : "")
                            + "Yêu cầu " + ("EXCHANGE".equals(r.requestType) ? "đổi" : "trả")
                            + " hàng " + returnNo + " · đơn " + invoiceNo + " đang chờ duyệt");
                }

                // 9. Nhật ký
                audit(con, userId, r.reject ? "REJECT_RETURN" : "CREATE_RETURN", returnId,
                        "{\"returnNo\":\"" + returnNo + "\",\"invoiceId\":" + r.invoiceId
                        + ",\"status\":\"" + status + "\",\"refund\":" + refunded.toPlainString() + "}");
                if (autoApprove) {
                    audit(con, userId, "APPROVE_RETURN", returnId, "{\"autoApproved\":true}");
                }

                String newInvoiceNo = null;
                if (newInvoiceId != null) {
                    newInvoiceNo = (String) one(con, "SELECT invoice_no FROM sales_invoices WHERE sales_invoice_id = ?",
                            newInvoiceId).get("invoiceNo");
                }
                con.commit();
                TierService.afterReturn(returnId);        // trả hàng: trừ chi tiêu, tụt hạng nếu vừa lên
                return new Created(returnId, newInvoiceId, newInvoiceNo, status, "PENDING".equals(status) ? pendingNote : null);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Kiểm tra dữ liệu nhập trước khi mở transaction */
    private static void validateInput(CreateRequest r) {
        if (!"COUNTER".equals(r.channel) && !"AFTER_LEAVE".equals(r.channel)) {
            throw new IllegalArgumentException("Kênh đổi / trả không hợp lệ");
        }
        if (!"RETURN".equals(r.requestType) && !"EXCHANGE".equals(r.requestType)) {
            throw new IllegalArgumentException("Loại yêu cầu không hợp lệ");
        }
        r.reason = trimToNull(r.reason);
        if (r.reason == null) throw new IllegalArgumentException("Nhập lý do");
        if (r.reason.length() > 500) throw new IllegalArgumentException("Lý do tối đa 500 ký tự");
        if (r.bags.size() > 50) throw new IllegalArgumentException("Tối đa 50 túi mỗi phiếu");
        r.reasonCode = trimToNull(r.reasonCode);
        if (r.reasonCode != null && !REASON_CODES.contains(r.reasonCode)) {
            throw new IllegalArgumentException("Lý do khách không hợp lệ");
        }
        if (!r.reject && r.reasonCode == null) throw new IllegalArgumentException("Chọn lý do khách đổi / trả");
        if (!r.reject && "WRONG_GRIND".equals(r.reasonCode) && !"EXCHANGE".equals(r.requestType)) {
            throw new IllegalArgumentException("Sai cỡ xay: chỉ đổi sang cỡ xay đúng hoặc nguyên hạt, không trả tiền");
        }
        if (!r.reject && "ADULTERATION".equals(r.reasonCode) && !r.reason.contains(":")) {
            throw new IllegalArgumentException("Nghi trộn tạp chất: ghi rõ dấu hiệu khách thấy");
        }
        // 12/12 Khách mô tả bắt buộc với Lỗi sản phẩm và Khác
        if (!r.reject && ("DEFECT".equals(r.reasonCode) || "OTHER".equals(r.reasonCode)) && !r.reason.contains(":")) {
            throw new IllegalArgumentException("DEFECT".equals(r.reasonCode) ? "Lỗi sản phẩm: ghi khách mô tả lỗi"
                    : "Lý do khác: ghi khách mô tả");
        }

        // Chỉ phiếu TRẢ hàng rời quầy mới hỏi cách nhận tiền. Đổi hàng: phần dư hoàn theo khách có mặt
        // lúc xác nhận đơn đổi (tiền mặt) hay đã về (chuyển khoản) - xem refundMode()
        // Đổi trả nhanh: chỉ hỏi khi phiếu phải chờ chủ duyệt (túi xì hơi / gõ tay mã lô) - kiểm tiếp ở create()
        if (r.reject || "EXCHANGE".equals(r.requestType)) r.refundPref = null;
        if ("COUNTER".equals(r.channel) && r.refundPref != null) {
            r.refundPref = trimToNull(r.refundPref);
            if (r.refundPref != null && !REFUND_PREFS.contains(r.refundPref)) {
                throw new IllegalArgumentException("Cách khách nhận tiền không hợp lệ");
            }
        }
        if (r.customerId <= 0) throw new IllegalArgumentException("Xác thực OTP của khách trước khi đổi / trả");
        if (r.reject) return;
        if (r.bags.isEmpty()) throw new IllegalArgumentException("Chọn ít nhất 1 túi khách trả");
        if ("AFTER_LEAVE".equals(r.channel) && "RETURN".equals(r.requestType)) {
            r.refundPref = trimToNull(r.refundPref);
            if (r.refundPref == null || !REFUND_PREFS.contains(r.refundPref)) {
                throw new IllegalArgumentException("Chọn cách khách nhận tiền");
            }
        }
        // 10/12: tên, SĐT khách lấy từ tài khoản gắn với đơn (sales_returns.customer_id), không nhập tay
    }

    /**
     * Tra 1 mã lô (so khớp tuyệt đối) để báo rõ khi túi khách đưa không thuộc đơn:
     * {lotCode, variantName, weightG, grindName} hoặc null nếu không có lô này.
     */
    public Map<String, Object> lotInfo(String code) throws SQLException {
        if (code == null || code.isBlank()) return null;
        try (Connection con = connect()) {
            return one(con, """
                    SELECT lo.lot_code, v.variant_name, lo.weight_g, g.grind_name
                    FROM lots lo
                    JOIN purchase_invoice_lines pl ON pl.purchase_line_id = lo.purchase_line_id
                    JOIN product_variants v        ON v.variant_id = pl.variant_id
                    JOIN grind_sizes g             ON g.grind_size_id = v.grind_size_id
                    WHERE lo.lot_code = ?
                    """, code);
        }
    }

    /**
     * Thống kê đổi / trả TẠI QUẦY theo người lập phiếu trong {@code days} ngày gần nhất (chỉ chủ xem):
     * số phiếu nhận hàng, số phiếu từ chối, số túi, túi lỗi, tiền đã hoàn (không tính cấn trừ đơn đổi).
     */
    public List<Map<String, Object>> counterStats(int days) throws SQLException {
        try (Connection con = connect()) {
            return list(con, """
                    SELECT COALESCE(oc.operator_code || ' · ' || oc.full_name, u.full_name) AS staff_name,
                           COUNT(*) FILTER (WHERE r.status <> 'REJECTED')::int AS slips,
                           COUNT(*) FILTER (WHERE r.status = 'REJECTED')::int  AS rejected,
                           COALESCE(SUM((SELECT SUM(rl.quantity) FROM sales_return_lines rl
                                         WHERE rl.sales_return_id = r.sales_return_id)), 0)::int AS bags,
                           COALESCE(SUM((SELECT SUM(rl.quantity) FROM sales_return_lines rl
                                         WHERE rl.sales_return_id = r.sales_return_id
                                           AND rl.item_condition = 'DEFECTIVE')), 0)::int AS defective,
                           COALESCE(SUM((SELECT SUM(p.amount) FROM payments p
                                         JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                                         WHERE p.sales_return_id = r.sales_return_id AND p.status = 'SUCCESS'
                                           AND p.payment_kind = 'REFUND' AND pm.method_code <> 'EXCHANGE_CREDIT')), 0)
                               AS refunded
                    FROM sales_returns r
                    JOIN users u           ON u.user_id = r.created_by
                    LEFT JOIN operators oc ON oc.operator_id = r.created_operator_id
                    WHERE r.channel = 'COUNTER' AND r.created_at >= now() - make_interval(days => ?)
                    GROUP BY 1
                    ORDER BY refunded DESC, slips DESC
                    """, days);
        }
    }

    /* =========================================================
       [185] DANH SÁCH PHIẾU ĐỔI / TRẢ (lọc trạng thái, kênh, từ khóa mã phiếu / mã đơn / SĐT)
       ========================================================= */
    public List<Map<String, Object>> list(String status, String channel, String keyword) throws SQLException {
        try (Connection con = connect()) {
            return list(con, """
                    SELECT r.sales_return_id, r.return_no, r.sales_invoice_id, si.invoice_no, r.channel, r.request_type,
                           r.status, r.reason, r.review_note, (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_phone, r.created_at, r.reviewed_at,
                           COALESCE(oc.operator_code || ' · ' || oc.full_name, u.full_name) AS created_by_name,
                           r.new_invoice_id, ni.invoice_no AS new_invoice_no, ni.order_status AS new_invoice_status,
                           COALESCE((SELECT SUM(rl.quantity * l.unit_price - rl.discount_share)   -- giá thực thu (voucher)
                                     FROM sales_return_lines rl
                                     JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                                     JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                                     WHERE rl.sales_return_id = r.sales_return_id), 0)
                             - CASE WHEN r.request_type = 'RETURN' THEN r.voucher_clawback ELSE 0 END AS return_value,
                           COALESCE((SELECT SUM(p.amount) FROM payments p
                                     JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                                     WHERE p.sales_return_id = r.sales_return_id AND p.status = 'SUCCESS'
                                       AND pm.method_code <> 'EXCHANGE_CREDIT'), 0) AS refunded_amount,
                           COALESCE((SELECT SUM(p.amount) FROM payments p
                                     JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                                     WHERE p.sales_return_id = r.sales_return_id AND p.status = 'SUCCESS'
                                       AND pm.method_code = 'EXCHANGE_CREDIT'), 0) AS credit_amount,
                           (SELECT string_agg(DISTINCT pm.method_name, ', ') FROM payments p
                              JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                             WHERE p.sales_return_id = r.sales_return_id AND p.status = 'SUCCESS'
                               AND p.payment_kind = 'REFUND' AND pm.method_code <> 'EXCHANGE_CREDIT') AS refund_methods,
                           (SELECT COUNT(*) FROM payments p
                              JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                             WHERE p.sales_return_id = r.sales_return_id AND p.status = 'SUCCESS'
                               AND p.payment_kind = 'REFUND' AND pm.method_code <> 'EXCHANGE_CREDIT'
                               AND NOT EXISTS (SELECT 1 FROM refund_proofs f WHERE f.payment_id = p.payment_id))::int
                               AS refunds_without_proof,
                           (SELECT COALESCE(SUM(quantity * unit_price), 0) FROM sales_invoice_lines
                             WHERE sales_invoice_id = r.new_invoice_id) AS new_invoice_total,
                           COALESCE((SELECT SUM(rl.quantity) FROM sales_return_lines rl
                                     WHERE rl.sales_return_id = r.sales_return_id AND rl.item_condition = 'RESALABLE'), 0)::int
                               AS resalable_qty,
                           COALESCE((SELECT SUM(rl.quantity) FROM sales_return_lines rl
                                     WHERE rl.sales_return_id = r.sales_return_id AND rl.item_condition = 'DEFECTIVE'), 0)::int
                               AS defective_qty,
                           (SELECT COUNT(*) FROM sales_return_images im WHERE im.sales_return_id = r.sales_return_id)::int
                               AS image_count,
                           (SELECT COUNT(*) FROM sales_return_lines rl
                            WHERE rl.sales_return_id = r.sales_return_id AND rl.defect_status = 'HOLD')::int
                               AS defect_hold_lines
                    FROM sales_returns r
                    JOIN sales_invoices si ON si.sales_invoice_id = r.sales_invoice_id
                    JOIN users u           ON u.user_id = r.created_by
                    LEFT JOIN operators oc ON oc.operator_id = r.created_operator_id
                    LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                    WHERE (CAST(? AS TEXT) IS NULL OR r.status = ?)
                      AND (CAST(? AS TEXT) IS NULL OR r.channel = ?)
                      AND (CAST(? AS TEXT) IS NULL
                           OR r.return_no ILIKE '%' || ? || '%' OR si.invoice_no ILIKE '%' || ? || '%'
                           OR (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) LIKE '%' || ? || '%')
                    ORDER BY (r.status = 'PENDING') DESC, r.created_at DESC
                    LIMIT 200
                    """, status, status, channel, channel, keyword, keyword, keyword, keyword);
        }
    }

    /* =========================================================
       [184] [186] CHI TIẾT PHIẾU: dòng hàng (kèm số lần lô đó bị báo lỗi), ảnh, khoản hoàn
       ========================================================= */
    public Map<String, Object> detail(long returnId) throws SQLException {
        try (Connection con = connect()) {
            Map<String, Object> head = one(con, """
                    SELECT r.*, cu.display_name AS customer_name, cu.phone AS customer_phone,
                           si.invoice_no, si.confirmed_at AS invoice_confirmed_at,
                           ni.invoice_no AS new_invoice_no, ni.order_status AS new_invoice_status,
                           (SELECT COALESCE(SUM(quantity * unit_price), 0) FROM sales_invoice_lines
                            WHERE sales_invoice_id = r.new_invoice_id) AS new_invoice_total,
                           COALESCE(oc.operator_code || ' · ' || oc.full_name, u.full_name) AS created_by_name,
                           COALESCE(orv.operator_code || ' · ' || orv.full_name, rv.full_name) AS reviewed_by_name
                    FROM sales_returns r
                    JOIN sales_invoices si ON si.sales_invoice_id = r.sales_invoice_id
                    JOIN users u           ON u.user_id = r.created_by
                    LEFT JOIN operators oc ON oc.operator_id = r.created_operator_id
                    LEFT JOIN users rv     ON rv.user_id = r.reviewed_by
                    LEFT JOIN operators orv ON orv.operator_id = r.reviewed_operator_id
                    LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                    LEFT JOIN customers cu ON cu.customer_id = r.customer_id
                    WHERE r.sales_return_id = ?
                    """, returnId);
            if (head == null) throw new IllegalArgumentException("Không tìm thấy phiếu đổi / trả");
            if (head.get("checklist") != null) head.put("checklist", head.get("checklist").toString());
            head.put("returnValue", returnValue(con, returnId));
            head.put("refundedAmount", refundedAmount(con, returnId));
            head.put("creditAmount", one(con, """
                    SELECT COALESCE(SUM(p.amount), 0) AS v FROM payments p
                    JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                    WHERE p.sales_return_id = ? AND p.status = 'SUCCESS' AND pm.method_code = 'EXCHANGE_CREDIT'
                    """, returnId).get("v"));
            head.put("refundableAmount", refundable(con, returnId,
                    ((Number) head.get("salesInvoiceId")).longValue()));
            head.put("hasCredit", ((Number) head.get("creditAmount")).doubleValue() > 0);
            head.put("refundMode", refundMode(head));

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("header", head);
            result.put("lines", list(con, """
                    SELECT rl.return_line_id, rl.quantity, rl.item_condition, rl.defect_note, rl.defect_status,
                           rl.disposal_id, rl.resolved_at, rl.checklist::text AS checklist, v.variant_code, v.variant_name, lo.weight_g, g.grind_name,
                           lo.lot_id, lo.lot_code, lo.expiry_date, l.unit_price,
                           lo.expiry_date <= fn_sell_cutoff() AS to_dispose,
                           rl.quantity * l.unit_price AS line_value,
                           (SELECT COUNT(DISTINCT r2.sales_return_id)
                            FROM sales_return_lines rl2
                            JOIN sales_line_allocations a2 ON a2.allocation_id = rl2.allocation_id
                            JOIN sales_returns r2          ON r2.sales_return_id = rl2.sales_return_id
                            WHERE a2.lot_id = a.lot_id AND rl2.item_condition = 'DEFECTIVE'
                              AND r2.status <> 'REJECTED' AND r2.sales_return_id <> rl.sales_return_id)::int
                               AS other_defect_reports
                    FROM sales_return_lines rl
                    JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                    JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                    JOIN product_variants v       ON v.variant_id = l.variant_id
                    JOIN grind_sizes g            ON g.grind_size_id = v.grind_size_id
                    JOIN lots lo                  ON lo.lot_id = a.lot_id
                    WHERE rl.sales_return_id = ?
                    ORDER BY rl.return_line_id
                    """, returnId));
            result.put("images", list(con, """
                    SELECT image_id, image_url, captured_at, return_line_id, bag_no, criterion_key
                    FROM sales_return_images
                    WHERE sales_return_id = ? ORDER BY return_line_id NULLS LAST, bag_no, image_id
                    """, returnId));
            result.put("refunds", list(con, """
                    SELECT p.payment_id, p.amount, p.paid_at, pm.method_code, pm.method_name,
                           COALESCE(op.operator_code || ' · ' || op.full_name, u.full_name) AS confirmed_by_name,
                           f.receiver_name, f.receiver_phone, f.receiver_note, f.bank_name, f.account_last4,
                           f.account_holder, f.bank_txn_ref, f.image_url AS proof_image, f.note AS proof_note,
                           f.is_auto, (f.payment_id IS NOT NULL) AS has_proof
                    FROM payments p
                    JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                    LEFT JOIN users u       ON u.user_id = p.confirmed_by
                    LEFT JOIN operators op  ON op.operator_id = p.operator_id
                    LEFT JOIN refund_proofs f ON f.payment_id = p.payment_id
                    WHERE p.sales_return_id = ? AND p.status = 'SUCCESS'
                    ORDER BY p.payment_id
                    """, returnId));
            // Phiếu đổi: hàng khách lấy theo đơn đổi (xem ngay trong phiếu, không phải mở đơn đổi)
            result.put("newLines", list(con, """
                    SELECT v.variant_name, g.grind_name, COALESCE(lo.weight_g, l.weight_g) AS weight_g,
                           lo.lot_code, lo.expiry_date, COALESCE(a.quantity, l.quantity) AS quantity, l.unit_price,
                           COALESCE(a.quantity, l.quantity) * l.unit_price AS line_value
                    FROM sales_returns r
                    JOIN sales_invoice_lines l    ON l.sales_invoice_id = r.new_invoice_id
                    JOIN product_variants v       ON v.variant_id = l.variant_id
                    JOIN grind_sizes g            ON g.grind_size_id = v.grind_size_id
                    LEFT JOIN sales_line_allocations a ON a.sales_line_id = l.sales_line_id
                    LEFT JOIN lots lo             ON lo.lot_id = a.lot_id
                    WHERE r.sales_return_id = ?
                    ORDER BY l.sales_line_id, lo.expiry_date
                    """, returnId));
            result.put("criteria", criteriaList(criteriaOf((String) head.get("channel"), (String) head.get("reasonCode"))));
            return result;
        }
    }

    /* =========================================================
       [186] CHỦ DUYỆT YÊU CẦU: PENDING -> APPROVED, hoàn kho về đúng lô (hàng lỗi giữ riêng)
       ========================================================= */
    public void approve(long returnId, int userId, String note) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> r = lockPending(con, returnId);
                long invoiceId = ((Number) r.get("salesInvoiceId")).longValue();
                Map<String, Object> inv = one(con,
                        "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE", invoiceId);
                if (!"COMPLETED".equals(inv.get("orderStatus"))) {
                    throw new IllegalArgumentException("Đơn gốc không còn ở trạng thái đã xác nhận");
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_returns SET status = 'APPROVED', reviewed_by = ?, reviewed_at = now(), review_note = ?
                        WHERE sales_return_id = ?
                        """)) {
                    ps.setInt(1, userId);
                    ps.setString(2, trimToNull(note));
                    ps.setLong(3, returnId);
                    ps.executeUpdate();
                }
                applyStock(con, returnId, invoiceId, userId, (String) r.get("returnNo"), (String) r.get("invoiceNo"));
                markNotificationsRead(con, returnId, "RETURN_REQ", userId);
                audit(con, userId, "APPROVE_RETURN", returnId, null);
                con.commit();
                TierService.afterReturn(returnId);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** [186] CHỦ TỪ CHỐI YÊU CẦU: PENDING -> REJECTED (kho, tiền không đổi; chủ liên hệ khách lấy lại hàng) */
    public void rejectRequest(long returnId, int userId, String note) throws SQLException {
        note = trimToNull(note);
        if (note == null) throw new IllegalArgumentException("Nhập lý do từ chối");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                lockPending(con, returnId);
                service.voucher.VoucherService.onReturnRejected(con, returnId);    // hoàn tác mã đã khôi phục / mã bù
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_returns SET status = 'REJECTED', reviewed_by = ?, reviewed_at = now(), review_note = ?,
                               pickup_status = 'WAITING'      -- túi vẫn của khách, giữ chờ khách lấy lại
                        WHERE sales_return_id = ?
                        """)) {
                    ps.setInt(1, userId);
                    ps.setString(2, note);
                    ps.setLong(3, returnId);
                    ps.executeUpdate();
                }
                markNotificationsRead(con, returnId, "RETURN_REQ", userId);
                audit(con, userId, "REJECT_RETURN_REQUEST", returnId, null);
                con.commit();
                TierService.afterReturn(returnId);        // từ chối: cộng lại chi tiêu
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * Cách hoàn tiền của phiếu (08/12): KHÁCH CÓ MẶT TẠI QUẦY -> TIỀN MẶT, KHÔNG QUAY LẠI -> CHUYỂN KHOẢN
     *   CASH     : trả tại quầy; trả rời quầy khách chờ (WAIT); đổi hàng đã cấn trừ (khách vừa nhận hàng mới ở quầy)
     *   TRANSFER : trả rời quầy khách chọn chuyển khoản; đổi hàng mà khách đã trả đủ đơn đổi rồi về
     *              (phiếu chưa duyệt lúc xác nhận đơn đổi, không cấn trừ được)
     *   CASH_OR_TRANSFER : khách hẹn quay lại lấy tiền mặt (CASH_LATER) nhưng có thể không quay lại;
     *              đổi hàng mà đơn đổi bị hủy -> chủ chọn
     * Cần các khóa: channel, requestType, refundPref, hasCredit, newStatus | newInvoiceStatus
     */
    public static String refundMode(Map<String, Object> r) {
        // Đổi trả nhanh duyệt ngay: khách đang ở quầy -> tiền mặt. Phiếu nhanh phải chờ duyệt thì theo cách khách chọn
        if ("COUNTER".equals(r.get("channel")) && r.get("refundPref") == null) return "CASH";
        if ("RETURN".equals(r.get("requestType"))) {
            Object pref = r.get("refundPref");
            return "WAIT".equals(pref) ? "CASH" : "TRANSFER".equals(pref) ? "TRANSFER" : "CASH_OR_TRANSFER";
        }
        if (Boolean.TRUE.equals(r.get("hasCredit"))) return "CASH";
        Object ns = r.containsKey("newStatus") ? r.get("newStatus") : r.get("newInvoiceStatus");
        return "COMPLETED".equals(ns) ? "TRANSFER" : "CASH_OR_TRANSFER";
    }

    /**
     * LẬP LẠI ĐƠN ĐỔI (08/12): đơn đổi của phiếu đã bị hủy (tự hủy quá hạn / hủy tay) mà tiền hàng trả chưa cấn trừ,
     * chưa hoàn -> tạo đơn chờ mới, gắn lại vào phiếu để khách chọn hàng đổi tiếp. Đơn cũ giữ nguyên trạng thái hủy.
     */
    public Created reopenExchange(long returnId, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> r = one(con, """
                        SELECT r.return_no, r.status, r.request_type, r.sales_invoice_id, r.new_invoice_id,
                               ni.order_status AS new_status, ni.invoice_no AS old_new_no,
                               (SELECT COUNT(*) FROM payments p WHERE p.sales_return_id = r.sales_return_id
                                  AND p.status = 'SUCCESS' AND p.payment_kind = 'REFUND')::int AS refunds
                        FROM sales_returns r
                        LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                        WHERE r.sales_return_id = ? FOR UPDATE OF r
                        """, returnId);
                if (r == null) throw new IllegalArgumentException("Không tìm thấy phiếu đổi / trả");
                if (!"EXCHANGE".equals(r.get("requestType"))) throw new IllegalArgumentException("Phiếu này không phải đổi hàng");
                if (!"APPROVED".equals(r.get("status"))) throw new IllegalArgumentException("Phiếu chưa được duyệt");
                if (!"CANCELLED".equals(r.get("newStatus"))) {
                    throw new IllegalArgumentException("DRAFT".equals(r.get("newStatus"))
                            ? "Đơn đổi " + r.get("oldNewNo") + " vẫn đang lập, mở ở màn bán hàng"
                            : "Đơn đổi đã xác nhận, không lập lại được");
                }
                if (((Number) r.get("refunds")).intValue() > 0) {
                    throw new IllegalArgumentException("Phiếu đã cấn trừ / hoàn tiền một phần, không lập lại đơn đổi được");
                }
                long invoiceId = ((Number) r.get("salesInvoiceId")).longValue();
                if (refundable(con, returnId, invoiceId).signum() <= 0) {
                    throw new IllegalArgumentException("Phiếu không còn tiền hàng trả để cấn trừ");
                }
                long newId = SalesOrderDAO.insertDraft(con, userId);
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE sales_returns SET new_invoice_id = ? WHERE sales_return_id = ?")) {
                    ps.setLong(1, newId);
                    ps.setLong(2, returnId);
                    ps.executeUpdate();
                }
                CustomerLinkDAO.copyFromOriginal(con, invoiceId, newId, returnId);   // đơn đổi mới giữ khách của đơn gốc
                String newNo = (String) one(con, "SELECT invoice_no FROM sales_invoices WHERE sales_invoice_id = ?",
                        newId).get("invoiceNo");
                audit(con, userId, "REOPEN_EXCHANGE", returnId,
                        "{\"oldInvoiceNo\":\"" + r.get("oldNewNo") + "\",\"newInvoiceNo\":\"" + newNo + "\"}");
                con.commit();
                return new Created(returnId, newId, newNo, "APPROVED", null);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* =========================================================
       [187] CHỦ HOÀN TIỀN YÊU CẦU ĐÃ DUYỆT (CASH | BANK_TRANSFER_MANUAL), mỗi phiếu hoàn 1 lần
       ========================================================= */
    public BigDecimal refund(long returnId, String methodCode, int userId, boolean owner,
                             RefundProofDAO.Proof proof) throws SQLException {
        if (!"CASH".equals(methodCode) && !"BANK_TRANSFER_MANUAL".equals(methodCode)) {
            throw new IllegalArgumentException("Phương thức hoàn không hợp lệ");
        }
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> r = one(con, """
                        SELECT r.sales_invoice_id, r.status, r.channel, r.request_type, r.refund_pref,
                               ni.order_status AS new_status, ni.invoice_no AS new_no, (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_phone,
                               EXISTS (SELECT 1 FROM payments pc JOIN payment_methods mc ON mc.payment_method_id = pc.payment_method_id
                                        WHERE pc.sales_return_id = r.sales_return_id AND pc.status = 'SUCCESS'
                                          AND mc.method_code = 'EXCHANGE_CREDIT') AS has_credit
                        FROM sales_returns r
                        LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                        WHERE r.sales_return_id = ? FOR UPDATE OF r
                        """, returnId);
                if (r == null) throw new IllegalArgumentException("Không tìm thấy phiếu đổi / trả");
                if (!"APPROVED".equals(r.get("status"))) throw new IllegalArgumentException("Phiếu chưa được duyệt");
                // Nhân viên: chỉ hoàn tiền mặt cho khách có mặt tại quầy
                // (phiếu tại quầy, hoặc phiếu rời quầy khách chờ / quay lại lấy tiền mặt). Chuyển khoản chỉ chủ.
                String mode = refundMode(r);
                if ("CASH".equals(mode) && !"CASH".equals(methodCode)) {
                    throw new IllegalArgumentException("Khách có mặt tại quầy: hoàn bằng tiền mặt");
                }
                if ("TRANSFER".equals(mode) && !"BANK_TRANSFER_MANUAL".equals(methodCode)) {
                    throw new IllegalArgumentException("Khách không quay lại quầy: hoàn bằng chuyển khoản");
                }
                if (!owner && "BANK_TRANSFER_MANUAL".equals(methodCode)) {
                    throw new IllegalArgumentException("Chỉ chủ cửa hàng hoàn tiền chuyển khoản");
                }
                if ("DRAFT".equals(r.get("newStatus"))) {
                    throw new IllegalArgumentException("Đơn đổi " + r.get("newNo")
                            + " đang lập: xác nhận hoặc hủy đơn đổi trước khi hoàn phần chưa đổi");
                }
                RefundProofDAO.validate(proof, methodCode, (String) r.get("customerName"), (String) r.get("customerPhone"));
                long invoiceId = ((Number) r.get("salesInvoiceId")).longValue();
                Refunded rf = insertRefund(con, returnId, invoiceId, methodCode, userId);
                BigDecimal amount = rf.amount();
                if (amount.signum() <= 0) throw new IllegalArgumentException("Không còn tiền để hoàn cho phiếu này");
                RefundProofDAO.insert(con, rf.paymentId(), proof, userId);
                audit(con, userId, "REFUND_RETURN", returnId,
                        "{\"method\":\"" + methodCode + "\",\"amount\":" + amount.toPlainString() + "}");
                con.commit();
                TierService.afterReturn(returnId);
                return amount;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* =========================================================
       CHỜ HOÀN TIỀN: phiếu đã duyệt còn tiền phải hoàn (đơn đổi đang lập thì chưa tính)
       staffOnly = true: chỉ phiếu nhân viên được hoàn tiền mặt (khách tại quầy / chờ / quay lại lấy tiền mặt)
       ========================================================= */
    public List<Map<String, Object>> findRefundQueue(boolean staffOnly) throws SQLException {
        try (Connection con = connect()) {
            return list(con, """
                    SELECT * FROM (
                      SELECT r.sales_return_id, r.return_no, r.channel, r.request_type, r.refund_pref,
                             (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_phone, r.reviewed_at, si.invoice_no, r.sales_invoice_id,
                             ni.invoice_no AS new_invoice_no, ni.order_status AS new_invoice_status,
                             EXISTS (SELECT 1 FROM payments pc JOIN payment_methods mc ON mc.payment_method_id = pc.payment_method_id
                                      WHERE pc.sales_return_id = r.sales_return_id AND pc.status = 'SUCCESS'
                                        AND mc.method_code = 'EXCHANGE_CREDIT') AS has_credit,
                             GREATEST(0, LEAST(
                               (SELECT COALESCE(SUM(rl.quantity * l.unit_price - rl.discount_share), 0) FROM sales_return_lines rl
                                  JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                                  JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                                 WHERE rl.sales_return_id = r.sales_return_id)
                               - CASE WHEN r.request_type = 'RETURN' THEN r.voucher_clawback ELSE 0 END
                               - (SELECT COALESCE(SUM(amount), 0) FROM payments
                                   WHERE sales_return_id = r.sales_return_id AND status = 'SUCCESS' AND payment_kind = 'REFUND'),
                               (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
                                  FROM payments WHERE sales_invoice_id = r.sales_invoice_id AND status = 'SUCCESS'))) AS refundable_amount
                      FROM sales_returns r
                      JOIN sales_invoices si ON si.sales_invoice_id = r.sales_invoice_id
                      LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
                      WHERE r.status = 'APPROVED' AND COALESCE(ni.order_status, '') <> 'DRAFT'
                    ) q
                    WHERE q.refundable_amount > 0
                    ORDER BY (q.channel = 'COUNTER' OR q.refund_pref = 'WAIT' OR q.has_credit) DESC, q.reviewed_at
                    """).stream()
                    .peek(row -> row.put("refundMode", refundMode(row)))
                    .filter(row -> !staffOnly || !"TRANSFER".equals(row.get("refundMode")))
                    .collect(java.util.stream.Collectors.toList());
        }
    }

    /* =========================================================
       TÚI CỦA PHIẾU BỊ CHỦ TỪ CHỐI: vẫn là của khách, chờ khách lấy lại trong return.pickup_days ngày
       ========================================================= */
    private static final String SQL_PICKUP = """
            SELECT r.sales_return_id, r.return_no, r.request_type, (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = r.customer_id) AS customer_phone,
                   r.review_note, r.reviewed_at, r.abandoned_at, r.pickup_status, si.invoice_no,
                   COALESCE((SELECT SUM(quantity) FROM sales_return_lines WHERE sales_return_id = r.sales_return_id), 0)::int AS bags,
                   (SELECT string_agg(v.variant_name || ' · lô ' || lo.lot_code || ' x' || rl.quantity, '; ' ORDER BY rl.return_line_id)
                      FROM sales_return_lines rl
                      JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                      JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                      JOIN product_variants v       ON v.variant_id = l.variant_id
                      JOIN lots lo                  ON lo.lot_id = a.lot_id
                     WHERE rl.sales_return_id = r.sales_return_id) AS items,
                   (COALESCE((SELECT setting_value::int FROM system_settings WHERE setting_key = 'return.pickup_days'), 7)
                     - (now()::date - r.reviewed_at::date))::int AS days_left
            FROM sales_returns r
            JOIN sales_invoices si ON si.sales_invoice_id = r.sales_invoice_id
            """;

    /** Túi chờ khách lấy lại (còn trong hạn), sắp hết hạn lên đầu */
    public List<Map<String, Object>> findPickupQueue() throws SQLException {
        try (Connection con = connect()) {
            return list(con, SQL_PICKUP + " WHERE r.pickup_status = 'WAITING' ORDER BY r.reviewed_at");
        }
    }

    /** Túi khách bỏ lại (quá hạn), hiện ở tab Hàng lỗi */
    public List<Map<String, Object>> findAbandoned() throws SQLException {
        try (Connection con = connect()) {
            return list(con, SQL_PICKUP + " WHERE r.pickup_status = 'ABANDONED' ORDER BY r.abandoned_at");
        }
    }

    /**
     * Khách đã lấy lại túi bị từ chối (còn hạn hoặc đến muộn khi đã chuyển Khách bỏ lại).
     * Không đụng kho, không đụng tiền: túi chưa từng vào kho của cửa hàng.
     */
    public void markPickedUp(long returnId, int userId, String note) throws SQLException {
        updatePickup(returnId, userId, trimToNull(note), "PICKED_UP", List.of("WAITING", "ABANDONED"), "RETURN_PICKED_UP");
    }

    /** Tiêu hủy túi khách bỏ lại: không trừ kho, không ghi lỗ (không phải vốn của cửa hàng), ghi chú bắt buộc */
    public void destroyAbandoned(long returnId, int userId, String note) throws SQLException {
        note = trimToNull(note);
        if (note == null) throw new IllegalArgumentException("Nhập ghi chú tiêu hủy");
        updatePickup(returnId, userId, note, "DESTROYED", List.of("ABANDONED"), "RETURN_ABANDONED_DESTROYED");
    }

    private void updatePickup(long returnId, int userId, String note, String to, List<String> from, String auditAction)
            throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> r = one(con, "SELECT pickup_status FROM sales_returns WHERE sales_return_id = ? FOR UPDATE",
                        returnId);
                if (r == null) throw new IllegalArgumentException("Không tìm thấy phiếu đổi / trả");
                if (!from.contains(String.valueOf(r.get("pickupStatus")))) {
                    throw new IllegalArgumentException("Túi của phiếu này không còn chờ xử lý");
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_returns SET pickup_status = ?, pickup_at = now(), pickup_by = ?,
                               pickup_operator_id = fn_current_operator(), pickup_note = ?
                        WHERE sales_return_id = ?
                        """)) {
                    ps.setString(1, to);
                    ps.setInt(2, userId);
                    ps.setString(3, note == null ? null : note.length() > 500 ? note.substring(0, 500) : note);
                    ps.setLong(4, returnId);
                    ps.executeUpdate();
                }
                markNotificationsRead(con, returnId, "DEFECT_ITEM", userId);
                audit(con, userId, auditAction, returnId, null);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Job nền: túi chờ quá return.pickup_days ngày -> Khách bỏ lại + báo chủ. Trả về số phiếu đã chuyển */
    public int expireRejectedPickups() throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                List<Map<String, Object>> rows = list(con, """
                        UPDATE sales_returns SET pickup_status = 'ABANDONED', abandoned_at = now()
                        WHERE pickup_status = 'WAITING'
                          AND reviewed_at + make_interval(days => COALESCE((SELECT setting_value::int FROM system_settings
                                                                            WHERE setting_key = 'return.pickup_days'), 7)) < now()
                        RETURNING sales_return_id, return_no
                        """);
                for (Map<String, Object> m : rows) {
                    notify(con, "DEFECT_ITEM", ((Number) m.get("salesReturnId")).longValue(),
                            "Khách không lấy lại túi của phiếu " + m.get("returnNo")
                            + " sau thời hạn: đã chuyển sang Khách bỏ lại ở tab Hàng lỗi");
                }
                con.commit();
                return rows.size();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* =========================================================
       [188] HÀNG LỖI ĐANG GIỮ + XỬ LÝ (DISPOSE: xuất hủy tính lỗ | RELEASE: trả lại tồn bán)
       ========================================================= */
    /** Hàng lỗi đang giữ: lâu nhất lên đầu, kèm giá nhập (lỗ nếu xuất hủy) và số ngày đã giữ */
    public List<Map<String, Object>> findDefects() throws SQLException {
        try (Connection con = connect()) {
            return list(con, SQL_DEFECT + """
                    WHERE rl.defect_status = 'HOLD' AND r.status = 'APPROVED'
                    ORDER BY r.reviewed_at, rl.return_line_id
                    """);
        }
    }

    /** Hàng lỗi đã xử lý (xuất hủy / trả về bán), mới nhất lên đầu */
    public List<Map<String, Object>> findDefectHistory() throws SQLException {
        try (Connection con = connect()) {
            return list(con, SQL_DEFECT + """
                    WHERE rl.defect_status IN ('DISPOSED', 'RELEASED', 'RETURNED') AND r.status = 'APPROVED'
                    ORDER BY rl.resolved_at DESC, rl.return_line_id DESC
                    LIMIT 200
                    """);
        }
    }

    /**
     * Trả nhà cung cấp 1 dòng hàng lỗi đang giữ: dùng nghiệp vụ trả NCC của phần kho
     * (SupplierReturnDAO.create: lập phiếu TN..., dòng gắn return_line_id, HOLD -> RETURNED, chờ NCC quyết toán).
     * Hàng lỗi đã trừ tồn lúc giữ (DEFECT_HOLD) nên không ghi sổ kho lần nữa.
     */
    public Map<String, Object> returnToSupplier(long returnLineId, String note, int userId) throws SQLException {
        note = trimToNull(note);
        if (note == null) throw new IllegalArgumentException("Nhập lý do trả nhà cung cấp");
        Map<String, Object> line;
        try (Connection con = connect()) {
            line = one(con, """
                    SELECT su.supplier_id, su.supplier_name, r.return_no, rl.defect_status
                    FROM sales_return_lines rl
                    JOIN sales_returns r                 ON r.sales_return_id = rl.sales_return_id
                    JOIN sales_line_allocations a        ON a.allocation_id = rl.allocation_id
                    JOIN lots lo                         ON lo.lot_id = a.lot_id
                    JOIN purchase_invoice_lines pil      ON pil.purchase_line_id = lo.purchase_line_id
                    JOIN purchase_invoices pi            ON pi.purchase_invoice_id = pil.purchase_invoice_id
                    JOIN suppliers su                    ON su.supplier_id = pi.supplier_id
                    WHERE rl.return_line_id = ? AND su.supplier_code <> 'TON-DAU-KY'
                    """, returnLineId);
        }
        if (line == null) throw new IllegalArgumentException("Lô này là tồn đầu kỳ, không có nhà cung cấp để trả");
        if (!"HOLD".equals(line.get("defectStatus"))) throw new IllegalArgumentException("Hàng lỗi này đã được xử lý");
        Map<String, Object> res;
        try {
            res = new dao.hieulnmth08470.SupplierReturnDAO().create(
                    ((Number) line.get("supplierId")).intValue(), List.of(), List.of(returnLineId),
                    "Hàng lỗi khách trả, phiếu " + line.get("returnNo") + ": " + note, userId);
        } catch (IllegalStateException e) {        // phần Kho báo dòng đã xử lý -> lỗi nghiệp vụ, không phải lỗi ảnh
            throw new IllegalArgumentException(e.getMessage());
        }
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "UPDATE sales_return_lines SET resolve_note = ? WHERE return_line_id = ?")) {
            ps.setString(1, note);
            ps.setLong(2, returnLineId);
            ps.executeUpdate();
        }
        return res;
    }

    private static final String SQL_DEFECT = """
            SELECT rl.return_line_id, rl.quantity, rl.defect_note, rl.defect_status, rl.resolve_note, rl.resolved_at,
                   rl.disposal_id, rl.checklist::text AS checklist,
                   r.sales_return_id, r.return_no, r.channel, si.invoice_no, r.reviewed_at,
                   GREATEST(0, (now()::date - r.reviewed_at::date))::int AS hold_days,
                   lo.lot_id, lo.lot_code, lo.expiry_date,
                   v.variant_code, v.variant_name, lo.weight_g, g.grind_name,
                   pil.unit_cost, rl.quantity * pil.unit_cost AS loss_amount,
                   COALESCE(op.operator_code || ' · ' || op.full_name, u.full_name) AS resolved_by_name,
                   su.supplier_id, su.supplier_name,
                   (SELECT sr.return_no FROM supplier_return_lines x
                    JOIN supplier_returns sr ON sr.supplier_return_id = x.supplier_return_id
                    WHERE x.return_line_id = rl.return_line_id LIMIT 1) AS supplier_return_no,
                   (SELECT sr.settlement FROM supplier_return_lines x
                    JOIN supplier_returns sr ON sr.supplier_return_id = x.supplier_return_id
                    WHERE x.return_line_id = rl.return_line_id LIMIT 1) AS supplier_settlement
            FROM sales_return_lines rl
            JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
            JOIN sales_invoices si        ON si.sales_invoice_id = r.sales_invoice_id
            JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
            JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
            JOIN product_variants v       ON v.variant_id = l.variant_id
            JOIN grind_sizes g            ON g.grind_size_id = v.grind_size_id
            JOIN lots lo                  ON lo.lot_id = a.lot_id
            LEFT JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
            LEFT JOIN purchase_invoices pi       ON pi.purchase_invoice_id = pil.purchase_invoice_id
            LEFT JOIN suppliers su               ON su.supplier_id = pi.supplier_id AND su.supplier_code <> 'TON-DAU-KY'
            LEFT JOIN users u             ON u.user_id = rl.resolved_by
            LEFT JOIN operators op        ON op.operator_id = rl.resolved_operator_id
            """;

    public void resolveDefect(long returnLineId, String decision, String note, int userId) throws SQLException {
        if (!"DISPOSE".equals(decision) && !"RELEASE".equals(decision)) {
            throw new IllegalArgumentException("Cách xử lý không hợp lệ");
        }
        note = trimToNull(note);
        if (note == null) {
            throw new IllegalArgumentException("DISPOSE".equals(decision) ? "Nhập ghi chú xuất hủy"
                    : "Nhập lý do trả về bán (kiểm tra lại thấy dùng được ở điểm nào)");
        }
        if (note.length() > 500) throw new IllegalArgumentException("Ghi chú tối đa 500 ký tự");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Map<String, Object> line = one(con, """
                        SELECT rl.quantity, rl.defect_status, r.status AS return_status, r.sales_return_id,
                               r.sales_invoice_id, r.return_no, a.lot_id
                        FROM sales_return_lines rl
                        JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
                        JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                        WHERE rl.return_line_id = ?
                        FOR UPDATE OF rl
                        """, returnLineId);
                if (line == null) throw new IllegalArgumentException("Không tìm thấy dòng hàng lỗi");
                if (!"HOLD".equals(line.get("defectStatus")) || !"APPROVED".equals(line.get("returnStatus"))) {
                    throw new IllegalArgumentException("Dòng hàng này không còn chờ xử lý");
                }
                int qty = ((Number) line.get("quantity")).intValue();
                long lotId = ((Number) line.get("lotId")).longValue();
                long returnId = ((Number) line.get("salesReturnId")).longValue();
                long invoiceId = ((Number) line.get("salesInvoiceId")).longValue();

                // Bỏ giữ hàng lỗi
                movement(con, lotId, "DEFECT_RELEASE", qty, invoiceId, returnId, userId);

                Long disposalId = null;
                if ("DISPOSE".equals(decision)) {
                    // Phiếu xuất hủy lý do "Khách trả – hàng lỗi" (tính lỗ theo giá nhập của lô)
                    try (PreparedStatement ps = con.prepareStatement("""
                            INSERT INTO disposals (created_by, disposal_reason_id, note)
                            VALUES (?, (SELECT disposal_reason_id FROM disposal_reasons
                                        WHERE reason_code = 'CUSTOMER_RETURN_DEFECT'), ?)
                            RETURNING disposal_id
                            """)) {
                        ps.setInt(1, userId);
                        String dn = "Hàng lỗi khách trả, phiếu " + line.get("returnNo") + ": " + note;
                        ps.setString(2, dn.length() > 500 ? note : dn);
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            disposalId = rs.getLong(1);
                        }
                    }
                    try (PreparedStatement ps = con.prepareStatement(
                            "INSERT INTO disposal_lines (disposal_id, lot_id, quantity) VALUES (?, ?, ?)")) {
                        ps.setLong(1, disposalId);
                        ps.setLong(2, lotId);
                        ps.setInt(3, qty);
                        ps.executeUpdate();
                    }
                    try (PreparedStatement ps = con.prepareStatement("""
                            INSERT INTO stock_movements (lot_id, movement_type, quantity_change, disposal_id, performed_by)
                            VALUES (?, 'DISPOSAL', ?, ?, ?)
                            """)) {
                        ps.setLong(1, lotId);
                        ps.setInt(2, -qty);
                        ps.setLong(3, disposalId);
                        ps.setInt(4, userId);
                        ps.executeUpdate();
                    }
                }

                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE sales_return_lines
                        SET defect_status = ?, disposal_id = ?, resolved_by = ?, resolved_at = now(), resolve_note = ?
                        WHERE return_line_id = ?
                        """)) {
                    ps.setString(1, "DISPOSE".equals(decision) ? "DISPOSED" : "RELEASED");
                    ps.setObject(2, disposalId, Types.BIGINT);
                    ps.setInt(3, userId);
                    ps.setString(4, note);
                    ps.setLong(5, returnLineId);
                    ps.executeUpdate();
                }
                audit(con, userId, "DISPOSE".equals(decision) ? "DISPOSE_RETURN_DEFECT" : "RELEASE_RETURN_DEFECT",
                        returnId, "{\"returnLineId\":" + returnLineId + ",\"quantity\":" + qty + "}");
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* =========================================================
       Hàm dùng chung
       ========================================================= */

    /** [172] Hoàn kho về đúng lô; hàng lỗi giữ riêng (DEFECT_HOLD) + thông báo chủ */
    private void applyStock(Connection con, long returnId, long invoiceId, int userId,
                            String returnNo, String invoiceNo) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO stock_movements (lot_id, movement_type, quantity_change, sales_invoice_id,
                                             sales_return_id, performed_by)
                SELECT a.lot_id, 'SALE_RETURN', rl.quantity, ?, ?, ?
                FROM sales_return_lines rl
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                WHERE rl.sales_return_id = ?
                """)) {
            ps.setLong(1, invoiceId);
            ps.setLong(2, returnId);
            ps.setInt(3, userId);
            ps.setLong(4, returnId);
            ps.executeUpdate();
        }
        int defectRows;
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO stock_movements (lot_id, movement_type, quantity_change, sales_invoice_id,
                                             sales_return_id, performed_by)
                SELECT a.lot_id, 'DEFECT_HOLD', -rl.quantity, ?, ?, ?
                FROM sales_return_lines rl
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                WHERE rl.sales_return_id = ? AND rl.item_condition = 'DEFECTIVE'
                """)) {
            ps.setLong(1, invoiceId);
            ps.setLong(2, returnId);
            ps.setInt(3, userId);
            ps.setLong(4, returnId);
            defectRows = ps.executeUpdate();
        }
        if (defectRows > 0) {
            notify(con, "DEFECT_ITEM", returnId, "Có " + defectRows + " dòng hàng lỗi khách trả (phiếu " + returnNo
                    + ", đơn " + invoiceNo + ") đang giữ riêng, chờ xử lý");
        }
    }

    /** Khoản hoàn vừa ghi: số tiền + payment_id (null nếu không còn gì để hoàn) */
    private record Refunded(BigDecimal amount, Long paymentId) {}

    /** Ghi 1 khoản REFUND = giá trị hàng trả (không vượt số còn đã thu của đơn). */
    private Refunded insertRefund(Connection con, long returnId, long invoiceId, String methodCode, int userId)
            throws SQLException {
        BigDecimal amount = refundable(con, returnId, invoiceId);
        if (amount.signum() <= 0) return new Refunded(BigDecimal.ZERO, null);
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind,
                                      confirmed_by, paid_at, sales_return_id)
                VALUES (?, (SELECT payment_method_id FROM payment_methods WHERE method_code = ?),
                        ?, 'SUCCESS', 'REFUND', ?, now(), ?)
                RETURNING payment_id
                """)) {
            ps.setLong(1, invoiceId);
            ps.setString(2, methodCode);
            ps.setBigDecimal(3, amount);
            ps.setInt(4, userId);
            ps.setLong(5, returnId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new Refunded(amount, rs.getLong(1));
            }
        }
    }

    private void movement(Connection con, long lotId, String type, int qty, long invoiceId, long returnId, int userId)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO stock_movements (lot_id, movement_type, quantity_change, sales_invoice_id,
                                             sales_return_id, performed_by)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            ps.setLong(1, lotId);
            ps.setString(2, type);
            ps.setInt(3, qty);
            ps.setLong(4, invoiceId);
            ps.setLong(5, returnId);
            ps.setInt(6, userId);
            ps.executeUpdate();
        }
    }

    private Map<String, Object> lockPending(Connection con, long returnId) throws SQLException {
        Map<String, Object> r = one(con, """
                SELECT r.sales_return_id, r.return_no, r.status, r.sales_invoice_id,
                       si.invoice_no, si.order_status AS invoice_status
                FROM sales_returns r
                JOIN sales_invoices si ON si.sales_invoice_id = r.sales_invoice_id
                WHERE r.sales_return_id = ?
                FOR UPDATE OF r
                """, returnId);
        if (r == null) throw new IllegalArgumentException("Không tìm thấy phiếu đổi / trả");
        if (!"PENDING".equals(r.get("status"))) throw new IllegalArgumentException("Phiếu không còn chờ duyệt");
        return r;
    }

    /**
     * Giá trị hàng trả = Σ số túi x (đơn giá lúc bán − phần giảm voucher của túi).
     * Phiếu trả rớt điều kiện voucher: trừ thêm tiền thu hồi ưu đãi (sales_returns.voucher_clawback), thấp nhất 0.
     */
    private BigDecimal returnValue(Connection con, long returnId) throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT GREATEST(0, COALESCE(SUM(rl.quantity * l.unit_price - rl.discount_share), 0)
                       - (SELECT CASE WHEN request_type = 'RETURN' THEN voucher_clawback ELSE 0 END
                            FROM sales_returns WHERE sales_return_id = ?)) AS v
                FROM sales_return_lines rl
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                WHERE rl.sales_return_id = ?
                """, returnId, returnId);
        return (BigDecimal) m.get("v");
    }

    /** Còn hoàn được = giá trị hàng trả - đã hoàn / cấn trừ, không vượt số thực thu còn lại của đơn gốc */
    private BigDecimal refundable(Connection con, long returnId, long invoiceId) throws SQLException {
        BigDecimal left = returnValue(con, returnId).subtract(refundedAmount(con, returnId))
                .min(paidAmount(con, invoiceId));
        return left.signum() > 0 ? left : BigDecimal.ZERO;
    }

    private BigDecimal refundedAmount(Connection con, long returnId) throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT COALESCE(SUM(amount), 0) AS v FROM payments
                WHERE sales_return_id = ? AND status = 'SUCCESS' AND payment_kind = 'REFUND'
                """, returnId);
        return (BigDecimal) m.get("v");
    }

    /** Đã thu thực tế của đơn = thu - hoàn */
    private BigDecimal paidAmount(Connection con, long invoiceId) throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0) AS v
                FROM payments WHERE sales_invoice_id = ? AND status = 'SUCCESS'
                """, invoiceId);
        return (BigDecimal) m.get("v");
    }

    /** Mã phiếu TH<yyMMdd>-<4 số>, khóa theo ngày để 2 quầy không trùng số */
    private String nextReturnNo(Connection con) throws SQLException {
        String prefix = "TH" + LocalDate.now(VIETNAM).format(DateTimeFormatter.ofPattern("yyMMdd")) + "-";
        one(con, "SELECT 1 AS locked FROM (SELECT pg_advisory_xact_lock(hashtext(?))) x", prefix);
        Map<String, Object> m = one(con, """
                SELECT COALESCE(MAX(CAST(substring(return_no FROM length(?) + 1) AS INT)), 0) + 1 AS n
                FROM sales_returns WHERE return_no LIKE ? || '%'
                """, prefix, prefix);
        return prefix + String.format("%04d", ((Number) m.get("n")).intValue());
    }

    private void insertImage(Connection con, long returnId, Image img, Long lineId, int bagNo, String key)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO sales_return_images (sales_return_id, image_url, public_id, return_line_id, bag_no, criterion_key)
                VALUES (?, ?, ?, ?, ?, ?)
                """)) {
            ps.setLong(1, returnId);
            ps.setString(2, img.url());
            ps.setString(3, img.publicId());
            ps.setObject(4, lineId, Types.BIGINT);
            ps.setInt(5, bagNo);
            ps.setString(6, key);
            ps.executeUpdate();
        }
    }

    private void notify(Connection con, String type, long returnId, String message) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO notifications (notification_type, sales_return_id, message)
                VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """)) {
            ps.setString(1, type);
            ps.setLong(2, returnId);
            ps.setString(3, message.length() > 500 ? message.substring(0, 500) : message);
            ps.executeUpdate();
        }
    }

    /** Đã xử lý yêu cầu thì đánh dấu thông báo của phiếu là đã đọc với người xử lý */
    private void markNotificationsRead(Connection con, long returnId, String type, int userId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO notification_reads (notification_id, user_id)
                SELECT notification_id, ? FROM notifications WHERE sales_return_id = ? AND notification_type = ?
                ON CONFLICT DO NOTHING
                """)) {
            ps.setInt(1, userId);
            ps.setLong(2, returnId);
            ps.setString(3, type);
            ps.executeUpdate();
        }
    }

    private void audit(Connection con, int userId, String action, long returnId, String detailJson)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                VALUES (?, ?, 'sales_returns', ?, CAST(? AS JSONB))
                """)) {
            ps.setInt(1, userId);
            ps.setString(2, action);
            ps.setLong(3, returnId);
            ps.setString(4, detailJson);
            ps.executeUpdate();
        }
    }

    private int setting(Connection con, String key, int fallback) throws SQLException {
        Map<String, Object> m = one(con, "SELECT setting_value FROM system_settings WHERE setting_key = ?", key);
        try {
            return m == null ? fallback : Integer.parseInt(m.get("settingValue").toString().trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static List<Map<String, Object>> criteriaList(List<Criterion> list) {
        List<Map<String, Object>> criteria = new ArrayList<>();
        for (Criterion c : list) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("key", c.key());
            m.put("group", c.group());
            m.put("label", c.label());
            m.put("hint", c.hint());
            m.put("mode", c.mode());
            m.put("fault", c.fault());
            criteria.add(m);
        }
        return criteria;
    }

    /** Túi có tiêu chí không đạt = hàng lỗi */
    private static boolean defective(Bag bag, List<Criterion> crits) {
        for (Criterion c : crits) if (!Boolean.TRUE.equals(bag.ok.get(c.key()))) return true;
        return false;
    }

    /** Ghi chú lỗi của dòng: "Túi 1: Van một chiều...; Không ẩm...: ẩm mốc" (tối đa 500 ký tự) */
    private static String defectNote(List<Bag> bags, List<Criterion> crits) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bags.size(); i++) {
            StringBuilder one = new StringBuilder();
            for (Criterion c : crits) {
                if (Boolean.TRUE.equals(bags.get(i).ok.get(c.key()))) continue;
                if (one.length() > 0) one.append("; ");
                one.append(c.label());
                String n = trimToNull(bags.get(i).note.get(c.key()));
                if (n != null) one.append(": ").append(n);
            }
            if (sb.length() > 0) sb.append(" | ");
            sb.append("Túi ").append(i + 1).append(": ").append(one);
        }
        String note = sb.toString().replaceAll("\\s+", " ").trim();
        return trimToNull(note.length() > 500 ? note.substring(0, 499).trim() + "…" : note);
    }

    /** [{"bag":1,"criteria":{"lotMatch":{"ok":true},"noOdor":{"ok":false,"note":"..."}}}] */
    private static String bagsJson(List<Bag> bags, List<Criterion> crits) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < bags.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"bag\":").append(i + 1);
            if (bags.get(i).lotCode != null) {        // mã lô đã xác minh từ túi + cách nhập (quét / gõ tay)
                sb.append(",\"lot\":").append(jsonText(bags.get(i).lotCode))
                  .append(",\"entry\":\"").append(bags.get(i).entry).append('"');
            }
            sb.append(",\"criteria\":{");
            boolean first = true;
            for (Criterion c : crits) {
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(c.key()).append("\":{\"ok\":").append(Boolean.TRUE.equals(bags.get(i).ok.get(c.key())));
                String n = trimToNull(bags.get(i).note.get(c.key()));
                if (n != null) sb.append(",\"note\":").append(jsonText(n));
                sb.append('}');
            }
            sb.append("}}");
        }
        return sb.append(']').toString();
    }

    private static String jsonText(String s) {
        StringBuilder sb = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.append('"').toString();
    }

    /** Bỏ khoảng trắng 2 đầu + chuẩn Unicode NFC (domain d_note / d_name của DB bắt buộc NFC) */
    private static String trimToNull(String s) {
        return s == null || s.isBlank() ? null : Normalizer.normalize(s.trim(), Normalizer.Form.NFC);
    }

    /* ---------- JDBC gọn: tham số theo thứ tự, kết quả Map với khóa camelCase ---------- */

    private static PreparedStatement prepare(Connection con, String sql, Object... params) throws SQLException {
        PreparedStatement ps = con.prepareStatement(sql);
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p == null) ps.setNull(i + 1, Types.VARCHAR);
            else ps.setObject(i + 1, p);
        }
        return ps;
    }

    private static List<Map<String, Object>> list(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        try (PreparedStatement ps = prepare(con, sql, params);
             ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int c = 1; c <= md.getColumnCount(); c++) {
                    Object v = md.getColumnType(c) == Types.TIMESTAMP_WITH_TIMEZONE
                            || "timestamptz".equals(md.getColumnTypeName(c))
                            ? rs.getObject(c, java.time.OffsetDateTime.class) : rs.getObject(c);
                    if (v instanceof java.sql.Date d) v = d.toLocalDate();
                    row.put(camel(md.getColumnLabel(c)), v);
                }
                rows.add(row);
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