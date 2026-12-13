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
            "LATE_PAYMENT", "ACTIVITY", "FADING", "STALE");   // 12/12 FADING / STALE: lô giảm hương / ngừng bán đặc sản   // [10/12] ACTIVITY = thông báo hoạt động (trigger DB)   // 08/12 bán hàng: tiền SePay về cho QR đã đóng   // [Tồn theo khối lượng] + OUT_OF_STOCK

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
                    -- 13/12 tính trên số BÁN ĐƯỢC (lô có giá, còn hạn bán, chưa quá độ tươi), không phải tổng còn trong kho
                    SELECT CASE WHEN s.is_out_of_stock THEN 'OUT_OF_STOCK' ELSE 'LOW_STOCK' END,
                           p.variant_id, s.weight_g,
                           CASE WHEN s.is_out_of_stock
                                THEN 'Biến thể ' || p.variant_code || ' túi ' || s.weight_g || 'g đã hết hàng bán được'
                                     || CASE WHEN s.pending_qty > 0 THEN ' (còn ' || s.pending_qty || ' túi chờ xử lý)' ELSE '' END
                                ELSE 'Biến thể ' || p.variant_code || ' túi ' || s.weight_g || 'g còn ' || s.sellable_qty
                                     || ' túi bán được (mức báo ' || s.min_stock_level || ')' END
                    FROM v_variant_weight_stock s
                    JOIN product_variants p ON p.variant_id = s.variant_id
                    WHERE p.status = 'ACTIVE' AND (s.is_low_stock OR s.is_out_of_stock)
                    ON CONFLICT DO NOTHING
                    """);
        }
    }

    /**
     * 12/12 Độ tươi cà phê: lô còn tồn, đang bán được (đủ thông tin, chưa tới mốc xuất hủy)
     * vừa sang "Giảm hương" (FADING, coi là cận hạn) hoặc "Ngừng bán" (STALE, quầy chặn bán, sang chờ xuất hủy). Mỗi lô báo 1 lần cho mỗi mức.
     * Nguyên hạt tính từ ngày rang, xay sẵn từ ngày xay (view v_lot_freshness).
     */
    public int detectFreshness() throws SQLException {
        try (Connection connection = open()) {
            return exec(connection, """
                    INSERT INTO notifications (notification_type, lot_id, message)
                    SELECT f.freshness, s.lot_id,
                           'Lô ' || s.lot_code || ' (' || CASE WHEN f.is_whole_bean THEN 'nguyên hạt' ELSE 'xay sẵn' END || ') '
                           || CASE WHEN f.freshness = 'FADING'
                                   THEN 'đã giảm hương, ' || f.age_days || ' ngày sau '
                                        || CASE WHEN f.is_whole_bean THEN 'rang' ELSE 'xay' END
                                        || ', còn ' || s.quantity_on_hand || ' túi, bán đến ' || to_char(f.sell_by_date, 'DD/MM')
                                        || ': ưu tiên bán hoặc giảm giá'
                                   ELSE 'đã quá ' || f.stop_days || ' ngày sau '
                                        || CASE WHEN f.is_whole_bean THEN 'rang' ELSE 'xay' END
                                        || ', còn ' || s.quantity_on_hand || ' túi: đã ngừng bán, chờ xuất hủy' END
                    FROM v_lot_stock s
                    JOIN lots l ON l.lot_id = s.lot_id
                    JOIN v_lot_freshness f ON f.lot_id = s.lot_id
                    WHERE s.quantity_on_hand > 0
                      AND f.freshness IN ('FADING', 'STALE')
                      AND l.roast_date IS NOT NULL AND l.sale_price IS NOT NULL
                      AND s.expiry_date > {CUT}   -- tới mốc xuất hủy thì đã có thông báo EXPIRED
                      AND NOT EXISTS (SELECT 1 FROM notifications n
                                      WHERE n.lot_id = s.lot_id AND n.notification_type = f.freshness)
                    ON CONFLICT DO NOTHING
                    """.replace("{CUT}", InventorySupport.DISPOSE_CUTOFF));
        }
    }

    /** Chạy cả 4 bước phát hiện, trả số thông báo mới của từng loại. */
    // Chạy cả 3 bước, trả số thông báo mới mỗi loại (dùng cho job nền và nút Quét ngay)
    public Map<String, Object> detectAll() throws SQLException {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("expired", detectExpired());
        result.put("nearExpiry", detectNearExpiry());
        result.put("lowStock", detectLowStock());
        result.put("freshness", detectFreshness());     // 12/12
        return result;
    }

    // ================================================================== UC127

    // [Thông báo mọi hoạt động - 10/12] Nhóm thông báo:
    //   ALERT    = việc cần xử lý (hết hạn, tồn thấp, đổi trả, QR, tiền về QR đã đóng) do code tạo
    //   ACTIVITY = mọi thao tác trong web (bán, hủy đơn, nhập hàng, đổi giá, tài khoản...) do trigger DB ghi
    //              (SQL minh-buoc6-thong-bao-hoat-dong.sql)
    public static final List<String> CATEGORIES = List.of(
            "BAN_HANG", "DOI_TRA", "THANH_TOAN", "NHAP_HANG", "KHO", "SAN_PHAM", "GIA",
            "TAI_KHOAN", "DANG_NHAP", "KHACH_HANG", "VOUCHER", "NCC", "CAU_HINH");

    /** Bộ lọc của trang Thông báo; trường null = không lọc. */
    public record Filter(String group, String type, String category, Integer actorId,
                         java.time.LocalDate from, java.time.LocalDate to, String keyword, boolean unreadOnly) {}

    // Điều kiện "chưa đọc" với người đang xem: chưa có dòng đọc, chỉ tính thông báo từ lúc tài khoản được tạo.
    // [11/12] Kai chốt: việc của chính mình (VD tự đăng nhập) cũng tính là thông báo chưa đọc.
    private static final String UNREAD = """
            (r.notification_id IS NULL AND n.created_at >= me.created_at)""";

    // Dữ liệu của người đang xem, ghép vào mọi câu (1 dòng)
    private static final String ME = "CROSS JOIN (SELECT user_id, created_at FROM users WHERE user_id = ?) me";

    /**
     * UC127 danh sách thông báo mới nhất trước, có phân trang, kèm cờ đã đọc của người đang xem.
     * @return rows, total, unread, unreadAlerts, unreadActivities, page, size
     */
    // UC127 Danh sách thông báo, mới nhất trước, có phân trang
    public Map<String, Object> list(int userId, Filter filter, Integer pageInput, Integer sizeInput) throws SQLException {
        // Loại thông báo đang lọc, viết hoa; rỗng = tất cả
        String type = blankToNull(filter.type());
        if (type != null && !TYPES.contains(type)) {
            throw new IllegalArgumentException("Loại thông báo không hợp lệ");
        }
        String category = blankToNull(filter.category());
        if (category != null && !CATEGORIES.contains(category)) {
            throw new IllegalArgumentException("Nhóm hoạt động không hợp lệ");
        }
        String group = blankToNull(filter.group());
        if (group != null && !group.equals("ALERT") && !group.equals("ACTIVITY")) {
            group = null;
        }
        String keyword = filter.keyword() == null || filter.keyword().isBlank() ? null : filter.keyword().strip();
        // Số dòng mỗi trang (1..100) và trang hiện tại
        int size = InventorySupport.pageSize(sizeInput);
        int page = InventorySupport.page(pageInput);
        // Điều kiện lọc dùng chung cho câu lấy dữ liệu và câu đếm
        String where = """
                WHERE (CAST(? AS TEXT) IS NULL
                       OR (CAST(? AS TEXT) = 'ACTIVITY') = (n.notification_type = 'ACTIVITY'))
                  AND (CAST(? AS TEXT) IS NULL OR n.notification_type = ?)
                  AND (CAST(? AS TEXT) IS NULL OR n.category = ?)
                  AND (CAST(? AS INT) IS NULL OR n.actor_user_id = CAST(? AS INT))
                  AND (CAST(? AS DATE) IS NULL OR n.created_at >= (CAST(? AS DATE)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh'))
                  AND (CAST(? AS DATE) IS NULL OR n.created_at < ((CAST(? AS DATE) + 1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh'))
                  AND (CAST(? AS TEXT) IS NULL OR n.message ILIKE '%' || CAST(? AS TEXT) || '%')
                  AND (NOT ? OR """ + UNREAD + ")\n";
        Object[] whereParams = {group, group, type, type, category, category, filter.actorId(), filter.actorId(),
                filter.from(), filter.from(), filter.to(), filter.to(), keyword, keyword, filter.unreadOnly()};
        String from = """
                FROM notifications n
                """ + ME + """

                LEFT JOIN notification_reads r ON r.notification_id = n.notification_id AND r.user_id = me.user_id
                LEFT JOIN users actor ON actor.user_id = n.actor_user_id
                """;
        try (Connection connection = open()) {
            Map<String, Object> result = new LinkedHashMap<>();
            // Lấy 1 trang thông báo; LIMIT/OFFSET để phân trang
            result.put("rows", InventorySupport.list(connection, """
                    SELECT n.notification_id, n.notification_type, n.category, n.message, n.created_at,
                           n.qr_report_id, n.link_url, n.actor_user_id, actor.full_name AS actor_name,
                           NOT """ + UNREAD + """
                     AS is_read
                    """ + from + where + """
                    ORDER BY n.created_at DESC, n.notification_id DESC
                    LIMIT ? OFFSET ?
                    """, concat(new Object[]{userId}, whereParams, new Object[]{size, (page - 1) * size})));
            // Đếm tổng số thông báo khớp bộ lọc (để vẽ phân trang)
            Map<String, Object> count = one(connection, "SELECT COUNT(*) AS total " + from + where,
                    concat(new Object[]{userId}, whereParams));
            result.put("total", count.get("total"));
            // Số chưa đọc theo nhóm (chuông trên header + tab trên trang)
            result.putAll(unreadCounts(connection, userId));
            result.put("page", page);
            result.put("size", size);
            return result;
        }
    }

    /** Danh sách người đã có thao tác (ô lọc "Người thực hiện"). */
    public List<Map<String, Object>> actors() throws SQLException {
        try (Connection connection = open()) {
            return InventorySupport.list(connection, """
                    SELECT u.user_id, u.full_name, u.username FROM users u
                    WHERE EXISTS (SELECT 1 FROM notifications n WHERE n.actor_user_id = u.user_id)
                    ORDER BY u.full_name
                    """);
        }
    }

    /** Số thông báo chưa đọc (chuông trên header). */
    // Số thông báo người này chưa đọc (tự mở kết nối)
    public long unreadCount(int userId) throws SQLException {
        try (Connection connection = open()) {
            return ((Number) unreadCounts(connection, userId).get("unread")).longValue();
        }
    }

    /** Số chưa đọc: tổng, việc cần xử lý, hoạt động. */
    public Map<String, Object> unreadCountMap(int userId) throws SQLException {
        try (Connection connection = open()) {
            return unreadCounts(connection, userId);
        }
    }

    // Đếm thông báo chưa đọc của người này, tách theo nhóm
    private static Map<String, Object> unreadCounts(Connection connection, int userId) throws SQLException {
        Map<String, Object> row = one(connection, """
                SELECT COUNT(*) AS unread,
                       COUNT(*) FILTER (WHERE n.notification_type <> 'ACTIVITY') AS unread_alerts,
                       COUNT(*) FILTER (WHERE n.notification_type = 'ACTIVITY') AS unread_activities
                FROM notifications n
                """ + ME + """

                LEFT JOIN notification_reads r ON r.notification_id = n.notification_id AND r.user_id = me.user_id
                WHERE """ + UNREAD, userId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("unread", row == null ? 0L : ((Number) row.get("unread")).longValue());
        result.put("unreadAlerts", row == null ? 0L : ((Number) row.get("unreadAlerts")).longValue());
        result.put("unreadActivities", row == null ? 0L : ((Number) row.get("unreadActivities")).longValue());
        return result;
    }

    // Chuỗi rỗng -> null, còn lại viết hoa
    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip().toUpperCase();
    }

    // Nối các mảng tham số
    private static Object[] concat(Object[]... parts) {
        List<Object> all = new java.util.ArrayList<>();
        for (Object[] part : parts) {
            all.addAll(java.util.Arrays.asList(part));
        }
        return all.toArray();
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
                           COALESCE(ws.min_stock_level, ps.min_stock_level) AS min_stock_level,
                           COALESCE(ws.sellable_qty, ps.sellable_qty) AS package_qty,   -- 13/12 số bán được
                           n.sales_return_id, sr.return_no, sr.status AS return_status,
                           n.qr_report_id, qr.scanned_token AS qr_scanned_token,
                           qr.reason AS qr_report_reason, qr.note AS qr_report_note,
                           qr.status AS qr_report_status, qr_product.product_name AS qr_product_name,
                           reporter.full_name AS qr_reporter_name,
                           n.payment_id, lp_si.invoice_no AS payment_invoice_no, lp.amount AS payment_amount,
                           n.category, n.entity_type, n.entity_id, n.link_url,
                           n.actor_user_id, actor.full_name AS actor_name, actor.username AS actor_username,
                           r.read_at
                    FROM notifications n
                    LEFT JOIN users actor ON actor.user_id = n.actor_user_id   -- [10/12] người thực hiện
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

    /** Đánh dấu tất cả đã đọc (group: ALERT / ACTIVITY / null = mọi nhóm). @return số thông báo vừa đánh dấu */
    // Đánh dấu tất cả thông báo là đã đọc, trả số dòng vừa thêm
    public int markAllRead(int userId, String groupInput) throws SQLException {
        String group = blankToNull(groupInput);
        try (Connection connection = open()) {
            return exec(connection, """
                    INSERT INTO notification_reads (notification_id, user_id)
                    SELECT n.notification_id, ? FROM notifications n
                    WHERE (CAST(? AS TEXT) IS NULL OR (CAST(? AS TEXT) = 'ACTIVITY') = (n.notification_type = 'ACTIVITY'))
                    ON CONFLICT (notification_id, user_id) DO NOTHING
                    """, userId, group, group);
        }
    }

    // ================================================================== dọn thông báo hoạt động cũ

    /**
     * [10/12] Xóa thông báo hoạt động (ACTIVITY) cũ hơn notify.activity_keep_days ngày (mặc định 90)
     * để bảng không phình. Thông báo cần xử lý (cảnh báo kho, đổi trả...) giữ nguyên.
     * @return số thông báo đã xóa
     */
    public int purgeOldActivities() throws SQLException {
        try (Connection connection = open()) {
            return InventorySupport.inTransaction(connection, c -> {
                String old = """
                        SELECT notification_id FROM notifications
                        WHERE notification_type = 'ACTIVITY'
                          AND created_at < now() - make_interval(days => COALESCE(
                              (SELECT CAST(setting_value AS INT) FROM system_settings
                               WHERE setting_key = 'notify.activity_keep_days'), 90))
                        """;
                exec(c, "DELETE FROM notification_reads WHERE notification_id IN (" + old + ")");
                return exec(c, "DELETE FROM notifications WHERE notification_id IN (" + old + ")");
            });
        }
    }
}
