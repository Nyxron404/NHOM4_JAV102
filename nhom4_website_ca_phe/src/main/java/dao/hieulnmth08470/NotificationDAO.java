package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dao.hieulnmth08470.InventorySupport.exec;
// import static dao.hieulnmth08470.InventorySupport.list;
import static dao.hieulnmth08470.InventorySupport.one;
import static dao.hieulnmth08470.InventorySupport.open;

/**
 * Phát hiện cảnh báo kho và hỗ trợ thông báo QR — UC113, UC125..UC129.
 * <p>Ba hàm detect* chạy bằng job nền (InventoryJob) mỗi giờ và khi bấm "Quét ngay".
 * Không sinh trùng: hết hạn / cận hạn mỗi lô chỉ báo 1 lần, tồn thấp mỗi gói tối đa 1 lần/ngày
 * (unique index ux_notif_once_per_day).</p>
 */
// DAO thông báo cho chủ cửa hàng: bảng notifications + notification_reads
// [Giờ VN] mọi "hôm nay" trong SQL lớp này dùng (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date thay CURRENT_DATE
// (Supabase chạy giờ UTC: 0h-7h sáng VN, CURRENT_DATE còn là hôm qua -> lệch 1 ngày so với POS).
public class NotificationDAO {

    // Các loại hợp lệ của UC127, gồm báo cáo QR do phần sản phẩm tạo ra.
    private static final List<String> TYPES = List.of(
            "NEAR_EXPIRY", "EXPIRED", "LOW_STOCK", "OUT_OF_STOCK", "RETURN_REQ", "DEFECT_ITEM", "QR_REPORT",
            "LATE_PAYMENT");   // 08/12 bán hàng: tiền SePay về cho QR đã đóng   // [Tồn theo khối lượng] + OUT_OF_STOCK

    // ================================================================== UC113, UC125, UC126

    /** UC113-B2: thông báo EXPIRED cho lô đã hết hạn còn tồn (mỗi lô 1 lần). */
    // UC113-B2 Tạo thông báo cho lô đã hết hạn mà vẫn còn tồn
    public int detectExpired() throws SQLException {
        try (Connection connection = open()) {
            // SQL: chọn lô có hạn < hôm nay và tồn > 0 từ view v_lot_stock,
            // ghép câu báo "Lô ... đã hết hạn ngày ..., còn ...",
            // NOT EXISTS: lô đã từng được báo EXPIRED thì bỏ qua (mỗi lô chỉ báo 1 lần)
            return exec(connection, """
                    INSERT INTO notifications (notification_type, lot_id, message)
                    SELECT 'EXPIRED', s.lot_id,
                           'Lô ' || s.lot_code
                           || CASE WHEN s.expiry_date < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date THEN ' đã hết hạn ngày ' ELSE ' sắp hết hạn ngày ' END
                           || to_char(s.expiry_date, 'DD/MM/YYYY')
                           || ', còn ' || s.quantity_on_hand || ' - cần xuất hủy'
                    FROM v_lot_stock s
                    -- [Chờ xuất hủy] báo cả lô còn <= N ngày (mặc định 3), không đợi tới khi hết hạn
                    WHERE s.expiry_date <= {CUT} AND s.quantity_on_hand > 0
                      AND NOT EXISTS (SELECT 1 FROM notifications n
                                      WHERE n.lot_id = s.lot_id AND n.notification_type = 'EXPIRED')
                    ON CONFLICT DO NOTHING
                    """.replace("{CUT}", InventorySupport.DISPOSE_CUTOFF));
        }
    }

    /** UC125: thông báo NEAR_EXPIRY cho lô còn hạn nhưng trong số ngày cận hạn (mỗi lô 1 lần). */
    // UC125 Tạo thông báo cho lô sắp hết hạn
    public int detectNearExpiry() throws SQLException {
        try (Connection connection = open()) {
            // SQL: lấy số ngày cận hạn trong system_settings,
            // chọn lô còn tồn có hạn trong khoảng [hôm nay, hôm nay + số ngày],
            // lô đã từng được báo NEAR_EXPIRY thì bỏ qua
            return exec(connection, """
                    INSERT INTO notifications (notification_type, lot_id, message)
                    SELECT 'NEAR_EXPIRY', s.lot_id,
                           'Lô ' || s.lot_code || ' sắp hết hạn ngày ' || to_char(s.expiry_date, 'DD/MM/YYYY')
                           || ', còn ' || s.quantity_on_hand
                    FROM v_lot_stock s
                    CROSS JOIN (SELECT CAST(setting_value AS INT) AS days FROM system_settings
                                WHERE setting_key = 'inventory.near_expiry_days') st
                    WHERE s.quantity_on_hand > 0
                      AND s.expiry_date > {CUT}   -- [Chờ xuất hủy] lô tới mốc xuất hủy thì báo kiểu EXPIRED
                      AND s.expiry_date <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + st.days
                      AND NOT EXISTS (SELECT 1 FROM notifications n
                                      WHERE n.lot_id = s.lot_id AND n.notification_type = 'NEAR_EXPIRY')
                    ON CONFLICT DO NOTHING
                    """.replace("{CUT}", InventorySupport.DISPOSE_CUTOFF));
        }
    }

    /** UC126: thông báo LOW_STOCK cho gói đang bán có tồn <= ngưỡng (mỗi gói tối đa 1 lần/ngày). */
    // UC126 Tạo thông báo cho gói đang bán có tồn <= ngưỡng tồn thấp
    public int detectLowStock() throws SQLException {
        try (Connection connection = open()) {
            // [Tồn theo khối lượng] quét theo biến thể + khối lượng (view v_variant_weight_stock):
            //   hết hàng -> OUT_OF_STOCK, còn hàng nhưng <= tồn tối thiểu -> LOW_STOCK; ghi notifications.weight_g.
            // ON CONFLICT DO NOTHING + unique index ux_notif_once_per_day (có weight_g): mỗi loại túi tối đa 1 lần/ngày
            return exec(connection, """
                    INSERT INTO notifications (notification_type, variant_id, weight_g, message)
                    SELECT CASE WHEN s.is_out_of_stock OR s.quantity_on_hand <= 0 THEN 'OUT_OF_STOCK' ELSE 'LOW_STOCK' END,
                           p.variant_id, s.weight_g,
                           CASE WHEN s.is_out_of_stock OR s.quantity_on_hand <= 0
                                THEN 'Biến thể ' || p.variant_code || ' túi ' || s.weight_g || 'g đã hết hàng'
                                ELSE 'Biến thể ' || p.variant_code || ' túi ' || s.weight_g || 'g còn ' || s.quantity_on_hand
                                     || ' túi (ngưỡng ' || s.min_stock_level || ')' END
                    FROM v_variant_weight_stock s
                    JOIN product_variants p ON p.variant_id = s.variant_id
                    WHERE p.status = 'ACTIVE' AND (s.is_low_stock OR s.is_out_of_stock OR s.quantity_on_hand <= 0)
                    ON CONFLICT DO NOTHING
                    """);
        }
    }

    /** Chạy cả 3 bước phát hiện, trả số thông báo mới của từng loại. */
    // Chạy cả 3 bước, trả số thông báo mới mỗi loại (dùng cho job nền và nút Quét ngay)
    public Map<String, Object> detectAll() throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("expired", detectExpired());
        result.put("nearExpiry", detectNearExpiry());
        result.put("lowStock", detectLowStock());
        return result;
    }

    // ================================================================== UC127

    /**
     * UC127 danh sách thông báo mới nhất trước, có phân trang, kèm cờ đã đọc của người đang xem.
     * @return rows, total, unread, page, size
     */
    // UC127 Danh sách thông báo, mới nhất trước, có phân trang
    public Map<String, Object> list(int userId, String typeInput, boolean unreadOnly, Integer pageInput,
                                    Integer sizeInput) throws SQLException {
        // Loại thông báo đang lọc, viết hoa; rỗng = tất cả
        String type = typeInput == null || typeInput.isBlank() ? null : typeInput.strip().toUpperCase();
        // Chặn loại không có trong danh sách TYPES
        if (type != null && !TYPES.contains(type)) {
            throw new IllegalArgumentException("Loại thông báo không hợp lệ");
        }
        // Số dòng mỗi trang (1..100) và trang hiện tại
        int size = InventorySupport.pageSize(sizeInput);
        int page = InventorySupport.page(pageInput);
        // Điều kiện lọc dùng chung cho câu lấy dữ liệu và câu đếm: theo loại, chỉ chưa đọc
        String where = """
                WHERE (CAST(? AS TEXT) IS NULL OR n.notification_type = ?)
                  AND (NOT ? OR r.notification_id IS NULL)
                """;
        try (Connection connection = open()) {
            Map<String, Object> result = new LinkedHashMap<>();
            // Lấy 1 trang thông báo; LEFT JOIN notification_reads để biết người này đã đọc chưa,
            // LIMIT/OFFSET để phân trang
            result.put("rows", InventorySupport.list(connection, """
                    SELECT n.notification_id, n.notification_type, n.message, n.created_at, n.qr_report_id,
                           (r.notification_id IS NOT NULL) AS is_read
                    FROM notifications n
                    LEFT JOIN notification_reads r ON r.notification_id = n.notification_id AND r.user_id = ?
                    """ + where + """
                    ORDER BY n.created_at DESC, n.notification_id DESC
                    LIMIT ? OFFSET ?
                    """, userId, type, type, unreadOnly, size, (page - 1) * size));
            // Đếm tổng số thông báo khớp bộ lọc (để vẽ phân trang)
            Map<String, Object> count = one(connection, """
                    SELECT COUNT(*) AS total FROM notifications n
                    LEFT JOIN notification_reads r ON r.notification_id = n.notification_id AND r.user_id = ?
                    """ + where, userId, type, type, unreadOnly);
            result.put("total", count.get("total"));
            // Số chưa đọc cho chuông trên header
            result.put("unread", unreadCount(connection, userId));
            result.put("page", page);
            result.put("size", size);
            return result;
        }
    }

    /** Số thông báo chưa đọc (chuông trên header). */
    // Số thông báo người này chưa đọc (tự mở kết nối)
    public long unreadCount(int userId) throws SQLException {
        try (Connection connection = open()) {
            return unreadCount(connection, userId);
        }
    }

    // Đếm thông báo chưa có dòng đọc của người này
    private static long unreadCount(Connection connection, int userId) throws SQLException {
        Map<String, Object> row = one(connection, """
                SELECT COUNT(*) AS unread FROM notifications n
                WHERE NOT EXISTS (SELECT 1 FROM notification_reads r
                                  WHERE r.notification_id = n.notification_id AND r.user_id = ?)
                """, userId);
        return ((Number) row.get("unread")).longValue();
    }

    // ================================================================== UC128

    /** UC128 chi tiết thông báo + tình trạng hiện tại của lô / gói liên quan. */
    // UC128 Chi tiết 1 thông báo kèm tình trạng hiện tại
    public Map<String, Object> detail(long notificationId, int userId) throws SQLException {
        try (Connection connection = open()) {
            // SQL: LEFT JOIN để lấy thêm tồn hiện tại của lô / gói,
            // phiếu đổi/trả (với thông báo RETURN_REQ, DEFECT_ITEM)
            // và thời điểm người này đã đọc
            return one(connection, """
                    SELECT n.notification_id, n.notification_type, n.message, n.created_at,
                           n.lot_id, s.lot_code, s.expiry_date, s.quantity_on_hand AS lot_qty,
                           s.expiry_date - (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS days_left,
                           p.variant_id AS package_id, p.variant_code AS sku, n.weight_g,
                           COALESCE(ws.min_stock_level, p.min_stock_level) AS min_stock_level,
                           COALESCE(ws.quantity_on_hand, ps.quantity_on_hand) AS package_qty,   -- [Tồn theo khối lượng]
                           n.sales_return_id, sr.return_no, sr.status AS return_status,
                           n.qr_report_id, qr.scanned_token AS qr_scanned_token,
                           qr.reason AS qr_report_reason, qr.note AS qr_report_note,
                           qr.status AS qr_report_status, qr_product.product_name AS qr_product_name,
                           reporter.full_name AS qr_reporter_name,
                           n.payment_id, lp_si.invoice_no AS payment_invoice_no, lp.amount AS payment_amount,
                           r.read_at
                    FROM notifications n
                    LEFT JOIN payments lp          ON lp.payment_id = n.payment_id          -- LATE_PAYMENT (bán hàng)
                    LEFT JOIN sales_invoices lp_si ON lp_si.sales_invoice_id = lp.sales_invoice_id
                    LEFT JOIN sales_returns sr ON sr.sales_return_id = n.sales_return_id
                    LEFT JOIN qr_invalid_reports qr ON qr.report_id = n.qr_report_id
                    LEFT JOIN products qr_product ON qr_product.product_id = qr.product_id
                    LEFT JOIN users reporter ON reporter.user_id = qr.reported_by
                    LEFT JOIN v_lot_stock s ON s.lot_id = n.lot_id
                    -- [3 lớp] packages -> product_variants, v_package_stock -> v_variant_stock
                    LEFT JOIN product_variants p ON p.variant_id = COALESCE(n.variant_id, s.variant_id)
                    LEFT JOIN v_variant_stock ps ON ps.variant_id = p.variant_id
                    -- [Tồn theo khối lượng] thông báo tồn thấp / hết hàng: lấy tồn của đúng khối lượng túi
                    LEFT JOIN v_variant_weight_stock ws ON ws.variant_id = n.variant_id AND ws.weight_g = n.weight_g
                    LEFT JOIN notification_reads r ON r.notification_id = n.notification_id AND r.user_id = ?
                    WHERE n.notification_id = ?
                    """, userId, notificationId);
        }
    }

    // ================================================================== UC129

    /** UC129 đánh dấu đã đọc (đọc rồi thì thôi). @return true nếu vừa đánh dấu */
    // UC129 Đánh dấu 1 thông báo là đã đọc
    public boolean markRead(long notificationId, int userId) throws SQLException {
        try (Connection connection = open()) {
            // Thông báo không tồn tại -> báo lỗi
            if (one(connection, "SELECT 1 AS found FROM notifications WHERE notification_id = ?", notificationId) == null) {
                throw new IllegalArgumentException("Không tìm thấy thông báo");
            }
            // Thêm dòng đã đọc; đọc rồi thì ON CONFLICT bỏ qua. Trả true nếu vừa thêm
            return exec(connection, """
                    INSERT INTO notification_reads (notification_id, user_id)
                    VALUES (?, ?)
                    ON CONFLICT (notification_id, user_id) DO NOTHING
                    """, notificationId, userId) == 1;
        }
    }

    /** Đánh dấu tất cả đã đọc. @return số thông báo vừa đánh dấu */
    // Đánh dấu tất cả thông báo là đã đọc, trả số dòng vừa thêm
    public int markAllRead(int userId) throws SQLException {
        try (Connection connection = open()) {
            return exec(connection, """
                    INSERT INTO notification_reads (notification_id, user_id)
                    SELECT n.notification_id, ? FROM notifications n
                    ON CONFLICT (notification_id, user_id) DO NOTHING
                    """, userId);
        }
    }
}
