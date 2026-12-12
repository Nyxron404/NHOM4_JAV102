package dao.longdtta00178;

import service.longdtta00178.TierService;

import java.math.BigDecimal;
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

/**
 * Trang cấu hình bán hàng (longdtta001784), chỉ chủ cửa hàng (quyền SALES_CONFIG).
 * 159 lưu / 164 xem thông tin hóa đơn · 163 bật tắt phương thức thanh toán · 162 thanh toán ngoại lệ.
 */
public class SalesConfigDAO {

    /** Các khóa được sửa trên trang (system_settings, tiền tố invoice.) -> nhãn hiển thị */
    public static final Map<String, String> INVOICE_KEYS = new LinkedHashMap<>();
    static {
        INVOICE_KEYS.put("store_name", "Tên cửa hàng");
        INVOICE_KEYS.put("address", "Địa chỉ");
        INVOICE_KEYS.put("phone", "Số điện thoại");
        INVOICE_KEYS.put("footer_note", "Dòng cuối hóa đơn");
    }

    /** Tham số hệ thống chủ được sửa: khóa -> {nhãn, min, max} (mục 9 nghiệp vụ) */
    public static final Map<String, Object[]> SYSTEM_KEYS = new LinkedHashMap<>();
    /** Chỉ hiển thị, không sửa qua API */
    // 10/12: bỏ PIN (mỗi nhân viên 1 tài khoản) -> không còn khóa pin.* chỉ xem
    public static final List<String> SYSTEM_READONLY = List.of();
    static {
        SYSTEM_KEYS.put("return.counter_minutes", new Object[]{"Số phút đổi trả nhanh, tính từ lúc xác nhận đơn", 5, 120});
        SYSTEM_KEYS.put("pos.draft_expire_minutes", new Object[]{"Đơn chờ tự hủy sau (phút)", 5, 60});
        SYSTEM_KEYS.put("return.max_days", new Object[]{"Số ngày nhận đổi / trả, tính từ đơn gốc", 1, 30});
        SYSTEM_KEYS.put("return.pickup_days", new Object[]{"Giữ túi bị từ chối chờ khách lấy lại (ngày)", 1, 60});
        SYSTEM_KEYS.put("pos.lock_idle_minutes", new Object[]{"Khóa màn hình khi rảnh (phút)", 1, 120});
        SYSTEM_KEYS.put("session.owner_timeout_minutes", new Object[]{"Phiên chủ cửa hàng (phút)", 5, 480});
        SYSTEM_KEYS.put("session.counter_timeout_hours", new Object[]{"Phiên tài khoản quầy (giờ)", 1, 72});
        // 12/12: mốc độ tươi tính từ ngày rang (xay sẵn: ngày xay), view v_lot_freshness đọc các khóa này
        SYSTEM_KEYS.put("fresh.whole.rest_days", new Object[]{"Nguyên hạt: nghỉ sau rang trước khi bán (ngày)", 0, 30});
        SYSTEM_KEYS.put("fresh.whole.peak_days", new Object[]{"Nguyên hạt: ngon nhất đến ngày thứ", 1, 180});
        SYSTEM_KEYS.put("fresh.whole.fade_days", new Object[]{"Nguyên hạt: giảm hương từ ngày thứ", 2, 365});
        SYSTEM_KEYS.put("fresh.whole.stop_days", new Object[]{"Nguyên hạt: ngừng bán, chờ xuất hủy từ ngày thứ", 3, 730});
        SYSTEM_KEYS.put("fresh.ground.rest_days", new Object[]{"Xay sẵn: nghỉ sau rang / xay trước khi bán (ngày)", 0, 30});
        SYSTEM_KEYS.put("fresh.ground.peak_days", new Object[]{"Xay sẵn: ngon nhất đến ngày thứ", 1, 180});
        SYSTEM_KEYS.put("fresh.ground.fade_days", new Object[]{"Xay sẵn: giảm hương từ ngày thứ", 2, 365});
        SYSTEM_KEYS.put("fresh.ground.stop_days", new Object[]{"Xay sẵn: ngừng bán, chờ xuất hủy từ ngày thứ", 3, 730});
        // 12/12 giá xả tự động cho lô giảm hương, 0 = tắt
        SYSTEM_KEYS.put("fresh.fading_discount_pct", new Object[]{"Lô giảm hương tự giảm giá", 0, 90});
        // 12/12 danh sách khách quen sắp hết cà phê (view v_customer_reorder)
        SYSTEM_KEYS.put("reorder.grams_per_day", new Object[]{"Khách mới mua 1 lần: ước lượng dùng mỗi ngày", 5, 150});
        SYSTEM_KEYS.put("reorder.notice_days", new Object[]{"Đưa vào danh sách trước ngày dự kiến hết", 0, 14});
        // 12/12 đơn giữ hàng cho khách
        SYSTEM_KEYS.put("reserve.hold_hours", new Object[]{"Giữ hàng cho khách tối đa", 1, 168});
        SYSTEM_KEYS.put("reserve.max_open", new Object[]{"Số đơn giữ hàng cùng lúc tối đa", 1, 100});
    }

    /** 4 mốc độ tươi của 1 nhóm phải tăng dần: nghỉ <= ngon nhất < giảm hương < ngừng bán */
    private static final String[] FRESH_STEPS = {"rest_days", "peak_days", "fade_days", "stop_days"};

    private static void checkFreshOrder(Connection con, Map<String, Integer> clean) throws SQLException {
        for (String group : new String[]{"whole", "ground"}) {
            String prefix = "fresh." + group + ".";
            if (clean.keySet().stream().noneMatch(k -> k.startsWith(prefix))) continue;
            int[] v = new int[4];
            for (int i = 0; i < 4; i++) {
                String key = prefix + FRESH_STEPS[i];
                Integer value = clean.get(key);
                if (value == null) {
                    try (PreparedStatement ps = con.prepareStatement("SELECT fn_fresh_days(?, ?)")) {
                        ps.setString(1, key);
                        ps.setInt(2, ("whole".equals(group) ? new int[]{3, 21, 35, 60} : new int[]{0, 10, 14, 30})[i]);   // 12/12 mốc mới
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            value = rs.getInt(1);
                        }
                    }
                }
                v[i] = value;
            }
            if (!(v[0] <= v[1] && v[1] < v[2] && v[2] < v[3])) {
                throw new IllegalArgumentException((group.equals("whole") ? "Nguyên hạt" : "Xay sẵn")
                        + ": các mốc phải tăng dần, nghỉ ≤ ngon nhất < giảm hương < ngừng bán (đang là "
                        + v[0] + " / " + v[1] + " / " + v[2] + " / " + v[3] + ")");
            }
        }
    }

    /* =========================================================
       THAM SỐ HỆ THỐNG: các khóa sửa được (có min/max)
       ========================================================= */
    public List<Map<String, Object>> findSystemSettings() throws SQLException {
        Map<String, Map<String, Object>> found = new LinkedHashMap<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT s.setting_key, s.setting_value, u.full_name AS updated_by_name, s.updated_at
                     FROM system_settings s
                     LEFT JOIN users u ON u.user_id = s.updated_by
                     WHERE s.setting_key = ANY (?)
                     """)) {
            List<String> keys = new ArrayList<>(SYSTEM_KEYS.keySet());
            keys.addAll(SYSTEM_READONLY);
            ps.setArray(1, con.createArrayOf("text", keys.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("value", rs.getString("setting_value"));
                    m.put("updatedByName", rs.getString("updated_by_name"));
                    m.put("updatedAt", rs.getObject("updated_at", OffsetDateTime.class));
                    found.put(rs.getString("setting_key"), m);
                }
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, Object[]> e : SYSTEM_KEYS.entrySet()) {
            Map<String, Object> row = systemRow(e.getKey(), found);
            row.put("label", e.getValue()[0]);
            row.put("min", e.getValue()[1]);
            row.put("max", e.getValue()[2]);
            row.put("editable", true);
            list.add(row);
        }
        for (String key : SYSTEM_READONLY) {
            Map<String, Object> row = systemRow(key, found);
            row.put("label", switch (key) {
                case "pin.length" -> "Độ dài PIN";
                case "pin.charset" -> "Bộ ký tự PIN";
                default -> "Thời gian khóa PIN theo lần (giây)";
            });
            row.put("editable", false);
            list.add(row);
        }
        return list;
    }

    private static Map<String, Object> systemRow(String key, Map<String, Map<String, Object>> found) {
        Map<String, Object> db = found.getOrDefault(key, Map.of());
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("key", key);
        row.put("value", db.getOrDefault("value", ""));
        row.put("updatedByName", db.get("updatedByName"));
        row.put("updatedAt", db.get("updatedAt"));
        return row;
    }

    /**
     * Lưu tham số hệ thống (chỉ khóa có gửi lên và đổi giá trị), 1 transaction, mỗi khóa đổi 1 dòng nhật ký.
     * Giá trị phải là số nguyên trong [min, max]. Trả về số khóa đã đổi.
     */
    public int saveSystemSettings(Map<String, String> values, int userId) throws SQLException {
        Map<String, Integer> clean = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (SYSTEM_READONLY.contains(e.getKey())) {
                throw new IllegalArgumentException("Không được sửa " + e.getKey());
            }
            Object[] meta = SYSTEM_KEYS.get(e.getKey());
            if (meta == null) throw new IllegalArgumentException("Khóa không hợp lệ: " + e.getKey());
            if (e.getValue() == null || e.getValue().isBlank()) continue;
            int min = (int) meta[1], max = (int) meta[2];
            int v;
            try {
                v = Integer.parseInt(e.getValue().trim());
            } catch (NumberFormatException ex) {
                throw new IllegalArgumentException(meta[0] + " phải là số nguyên");
            }
            if (v < min || v > max) throw new IllegalArgumentException(meta[0] + " phải từ " + min + " đến " + max);
            clean.put(e.getKey(), v);
        }
        int changed = 0;
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            checkFreshOrder(con, clean);
            try (PreparedStatement old = con.prepareStatement(
                         "SELECT setting_value FROM system_settings WHERE setting_key = ? FOR UPDATE");
                 PreparedStatement up = con.prepareStatement("""
                         INSERT INTO system_settings (setting_key, setting_value, description, updated_by, updated_at)
                         VALUES (?, ?, ?, ?, now())
                         ON CONFLICT (setting_key) DO UPDATE
                         SET setting_value = EXCLUDED.setting_value, updated_by = EXCLUDED.updated_by, updated_at = now()
                         """);
                 PreparedStatement log = con.prepareStatement("""
                         INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                         VALUES (?, 'UPDATE_SETTING', 'system_settings', NULL,
                                 jsonb_build_object('key', CAST(? AS TEXT), 'old', CAST(? AS TEXT), 'new', CAST(? AS TEXT)))
                         """)) {
                for (Map.Entry<String, Integer> e : clean.entrySet()) {
                    String before = null;
                    old.setString(1, e.getKey());
                    try (ResultSet rs = old.executeQuery()) {
                        if (rs.next()) before = rs.getString(1);
                    }
                    String after = e.getValue().toString();
                    if (after.equals(before == null ? null : before.trim())) continue;
                    up.setString(1, e.getKey());
                    up.setString(2, after);
                    up.setString(3, (String) SYSTEM_KEYS.get(e.getKey())[0]);
                    up.setInt(4, userId);
                    up.executeUpdate();
                    log.setInt(1, userId);
                    log.setString(2, e.getKey());
                    log.setString(3, before);
                    log.setString(4, after);
                    log.executeUpdate();
                    changed++;
                }
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
        if (changed > 0) util.longdtta00178.OperatorContext.invalidateSettings();
        return changed;
    }

    /* =========================================================
       [164] XEM CẤU HÌNH THÔNG TIN HÓA ĐƠN
       Trả về đủ các khóa INVOICE_KEYS (khóa chưa có trong DB thì value rỗng)
       ========================================================= */
    public List<Map<String, Object>> findInvoiceSettings() throws SQLException {
        Map<String, Map<String, Object>> found = new LinkedHashMap<>();
        String sql = """
                SELECT s.setting_key, s.setting_value, u.full_name AS updated_by_name, s.updated_at
                FROM system_settings s
                LEFT JOIN users u ON u.user_id = s.updated_by
                WHERE s.setting_key LIKE 'invoice.%'
                """;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("value", rs.getString("setting_value"));
                m.put("updatedByName", rs.getString("updated_by_name"));
                m.put("updatedAt", rs.getObject("updated_at", OffsetDateTime.class));
                found.put(rs.getString("setting_key").substring("invoice.".length()), m);
            }
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Map.Entry<String, String> e : INVOICE_KEYS.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            Map<String, Object> db = found.getOrDefault(e.getKey(), Map.of());
            row.put("key", e.getKey());
            row.put("label", e.getValue());
            row.put("value", db.getOrDefault("value", ""));
            row.put("updatedByName", db.get("updatedByName"));
            row.put("updatedAt", db.get("updatedAt"));
            list.add(row);
        }
        return list;
    }

    /* =========================================================
       [159] LƯU CẤU HÌNH THÔNG TIN HÓA ĐƠN (chỉ khóa đổi giá trị mới ghi), 1 transaction
       values: store_name -> "Nhóm 4 Coffee" ...
       Trả về số khóa đã đổi
       ========================================================= */
    public int saveInvoiceSettings(Map<String, String> values, int userId) throws SQLException {
        // Kiểm tra dữ liệu
        String storeName = values.get("store_name");
        if (storeName == null || storeName.isBlank()) throw new IllegalArgumentException("Nhập tên cửa hàng");
        for (Map.Entry<String, String> e : values.entrySet()) {
            if (!INVOICE_KEYS.containsKey(e.getKey())) throw new IllegalArgumentException("Khóa không hợp lệ: " + e.getKey());
            if (e.getValue() != null && e.getValue().length() > 200) {
                throw new IllegalArgumentException(INVOICE_KEYS.get(e.getKey()) + " tối đa 200 ký tự");
            }
        }

        String sql = """
                INSERT INTO system_settings (setting_key, setting_value, description, updated_by, updated_at)
                VALUES (?, ?, ?, ?, now())
                ON CONFLICT (setting_key) DO UPDATE
                SET setting_value = EXCLUDED.setting_value, updated_by = EXCLUDED.updated_by, updated_at = now()
                WHERE system_settings.setting_value IS DISTINCT FROM EXCLUDED.setting_value
                """;
        int changed = 0;
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                for (Map.Entry<String, String> e : values.entrySet()) {
                    ps.setString(1, "invoice." + e.getKey());
                    ps.setString(2, e.getValue() == null ? "" : e.getValue().trim());
                    ps.setString(3, INVOICE_KEYS.get(e.getKey()));
                    ps.setInt(4, userId);
                    changed += ps.executeUpdate();
                }
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
        return changed;
    }

    /* =========================================================
       [163] PHƯƠNG THỨC THANH TOÁN: danh sách + bật / tắt
       Tiền mặt luôn bật (cần để thu tiền và hoàn tiền cho khách).
       ========================================================= */
    public List<Map<String, Object>> findPaymentMethods() throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT payment_method_id, method_code, method_name, is_online, is_active
                     FROM payment_methods ORDER BY payment_method_id
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", rs.getInt("payment_method_id"));
                m.put("code", rs.getString("method_code"));
                m.put("name", rs.getString("method_name"));
                m.put("online", rs.getBoolean("is_online"));
                m.put("active", rs.getBoolean("is_active"));
                list.add(m);
            }
        }
        return list;
    }

    public void setPaymentMethodActive(int methodId, boolean active, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                String code;
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT method_code FROM payment_methods WHERE payment_method_id = ? FOR UPDATE")) {
                    ps.setInt(1, methodId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy phương thức");
                        code = rs.getString(1);
                    }
                }
                if ("CASH".equals(code) && !active) {
                    throw new IllegalArgumentException("Không tắt được Tiền mặt (dùng để thu tiền và hoàn tiền)");
                }                if ("BANK_TRANSFER_MANUAL".equals(code) && !active) {
                    throw new IllegalArgumentException("Không tắt được Chuyển khoản thủ công (dùng để hoàn tiền)");
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE payment_methods SET is_active = ? WHERE payment_method_id = ?")) {
                    ps.setBoolean(1, active);
                    ps.setInt(2, methodId);
                    ps.executeUpdate();
                }
                audit(con, userId, active ? "ENABLE_PAYMENT_METHOD" : "DISABLE_PAYMENT_METHOD",
                        "payment_methods", methodId, code);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
            
        }
    }

    /* =========================================================
       [162] THANH TOÁN NGOẠI LỆ
       kind:
         PAID_NOT_CONFIRMED  đã nhận tiền nhưng đơn còn chờ (trả thiếu, hết tồn lúc tự xác nhận)
                             -> mở đơn ở màn bán hàng để thu thêm / chỉnh rồi xác nhận
         EXPIRED_QR          QR còn chờ quá pos.draft_expire_minutes (cùng hạn đơn chờ) -> đóng giao dịch (FAILED)
         PAID_BUT_CLOSED     SePay báo trả thành công nhưng giao dịch đã bị hủy (khách quét QR cũ)
                             -> đơn còn chờ: ghi nhận đã thu; đơn đã đóng: hoàn tiền cho khách
       ========================================================= */
    public List<Map<String, Object>> findPaymentExceptions() throws SQLException {
        String sql = """
                SELECT p.payment_id, si.sales_invoice_id, si.invoice_no, si.order_status AS invoice_status,
                       pm.method_name, p.amount, p.status AS payment_status, g.txn_ref, g.pay_date AS bank_paid_at,
                       p.created_at, p.paid_at,
                                              CASE WHEN g.pay_date IS NOT NULL AND p.status <> 'SUCCESS' THEN 'PAID_BUT_CLOSED'
                            WHEN p.status = 'SUCCESS' THEN 'PAID_NOT_CONFIRMED'
                            WHEN p.created_at >= now() - make_interval(mins => COALESCE((SELECT setting_value::int
                                     FROM system_settings WHERE setting_key = 'pos.draft_expire_minutes'), 10)) THEN 'OPEN_QR'
                            ELSE 'EXPIRED_QR' END AS kind
                FROM payments p
                JOIN sales_invoices si  ON si.sales_invoice_id = p.sales_invoice_id
                JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                LEFT JOIN payment_gateway_transactions g ON g.payment_id = p.payment_id
                WHERE p.payment_kind = 'CHARGE' AND (
                      (p.status = 'SUCCESS' AND si.order_status = 'DRAFT')
                                      OR p.status = 'PENDING'
                   OR (g.pay_date IS NOT NULL AND p.status <> 'SUCCESS'))
                ORDER BY p.created_at DESC
                """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("paymentId", rs.getLong("payment_id"));
                m.put("salesInvoiceId", rs.getLong("sales_invoice_id"));
                m.put("invoiceNo", rs.getString("invoice_no"));
                m.put("invoiceStatus", rs.getString("invoice_status"));
                m.put("methodName", rs.getString("method_name"));
                m.put("amount", rs.getBigDecimal("amount"));
                m.put("paymentStatus", rs.getString("payment_status"));
                m.put("txnRef", rs.getString("txn_ref"));
                m.put("bankPaidAt", rs.getObject("bank_paid_at", OffsetDateTime.class));
                m.put("createdAt", rs.getObject("created_at", OffsetDateTime.class));
                m.put("paidAt", rs.getObject("paid_at", OffsetDateTime.class));
                m.put("kind", rs.getString("kind"));
                list.add(m);
            }
        }
        return list;
    }

    /** [162.2] Đóng giao dịch QR quá hạn / lỗi */
    public void closePayment(long paymentId, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                int n;
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE payments SET status = 'FAILED' WHERE payment_id = ? AND status = 'PENDING'")) {
                    ps.setLong(1, paymentId);
                    n = ps.executeUpdate();
                }
                if (n == 0) throw new IllegalArgumentException("Giao dịch không còn ở trạng thái chờ");
                audit(con, userId, "CLOSE_PAYMENT", "payments", paymentId, null);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * [162.3] Ghi nhận tiền SePay đã về cho giao dịch đã bị hủy (khách quét QR cũ).
     * Chỉ khi cổng báo thành công (response 00) và đơn còn chờ. Sau đó mở đơn ở màn bán hàng để xác nhận.
     */
    public void acceptPaidPayment(long paymentId, int userId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT p.status, g.pay_date AS bank_paid_at, si.order_status AS invoice_status
                        FROM payments p
                        JOIN sales_invoices si ON si.sales_invoice_id = p.sales_invoice_id
                        LEFT JOIN payment_gateway_transactions g ON g.payment_id = p.payment_id
                        WHERE p.payment_id = ?
                        FOR UPDATE OF p
                        """)) {
                    ps.setLong(1, paymentId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy giao dịch");
                        if (rs.getObject("bank_paid_at") == null || "SUCCESS".equals(rs.getString("status"))) {
                            throw new IllegalArgumentException("Giao dịch này không cần ghi nhận");
                        }
                        if (!"DRAFT".equals(rs.getString("invoice_status"))) {
                            throw new IllegalArgumentException("Đơn đã đóng, không ghi thêm tiền. Hoàn tiền cho khách ngoài hệ thống.");
                        }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE payments p SET status = 'SUCCESS',
                               paid_at = COALESCE((SELECT g.pay_date FROM payment_gateway_transactions g
                                                   WHERE g.payment_id = p.payment_id), now())
                        WHERE p.payment_id = ?
                        """)) {
                    ps.setLong(1, paymentId);
                    ps.executeUpdate();
                }
                audit(con, userId, "ACCEPT_LATE_PAYMENT", "payments", paymentId, null);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

        /** [177.4] Đơn đã xác nhận nhưng thu dư (khách chuyển dư / chuyển trùng) */
    public List<Map<String, Object>> findOverpaidInvoices() throws SQLException {
        String sql = """
                SELECT si.sales_invoice_id, si.invoice_no, t.net_amount AS total_amount, p.paid_amount,
                       p.paid_amount - t.net_amount AS over_amount
                FROM sales_invoices si
                JOIN v_sales_invoice_totals t ON t.sales_invoice_id = si.sales_invoice_id
                JOIN (SELECT sales_invoice_id,
                             SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END) AS paid_amount
                      FROM payments WHERE status = 'SUCCESS'
                      GROUP BY sales_invoice_id) p ON p.sales_invoice_id = si.sales_invoice_id
                WHERE si.order_status = 'COMPLETED' AND p.paid_amount > t.net_amount
                ORDER BY si.created_at DESC
                """;
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("salesInvoiceId", rs.getLong("sales_invoice_id"));
                m.put("invoiceNo", rs.getString("invoice_no"));
                m.put("totalAmount", rs.getBigDecimal("total_amount"));
                m.put("paidAmount", rs.getBigDecimal("paid_amount"));
                m.put("overAmount", rs.getBigDecimal("over_amount"));
                list.add(m);
            }
        }
        return list;
    }

    /** [177.5] Hoàn phần thu dư. methodCode: CASH | BANK_TRANSFER_MANUAL */
    public void refundOverpaid(long invoiceId, String methodCode, int userId, RefundProofDAO.Proof proof)
            throws SQLException {
        if (!"CASH".equals(methodCode) && !"BANK_TRANSFER_MANUAL".equals(methodCode)) {
            throw new IllegalArgumentException("Phương thức hoàn không hợp lệ");
        }
        RefundProofDAO.validate(proof, methodCode, null, null);      // 08/12: bắt buộc chứng từ
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                BigDecimal over;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
                                FROM payments WHERE sales_invoice_id = si.sales_invoice_id AND status = 'SUCCESS')
                             - (SELECT COALESCE(SUM(quantity * unit_price), 0)
                                FROM sales_invoice_lines WHERE sales_invoice_id = si.sales_invoice_id)
                             + si.discount_amount - si.discount_reclaim AS over_amount
                        FROM sales_invoices si
                        WHERE si.sales_invoice_id = ? AND si.order_status = 'COMPLETED'
                        FOR UPDATE
                        """)) {
                    ps.setLong(1, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Đơn không tồn tại hoặc chưa xác nhận");
                        over = rs.getBigDecimal(1);
                    }
                }
                if (over.signum() <= 0) throw new IllegalArgumentException("Đơn không còn tiền thu dư");

                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status,
                                              payment_kind, confirmed_by, paid_at)
                        VALUES (?, (SELECT payment_method_id FROM payment_methods WHERE method_code = ?),
                                ?, 'SUCCESS', 'REFUND', ?, now())
                        RETURNING payment_id
                        """)) {
                    ps.setLong(1, invoiceId);
                    ps.setString(2, methodCode);
                    ps.setBigDecimal(3, over);
                    ps.setInt(4, userId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        RefundProofDAO.insert(con, rs.getLong(1), proof, userId);
                    }
                }
                audit(con, userId, "REFUND_OVERPAID", "sales_invoices", invoiceId, methodCode);
                con.commit();
                TierService.afterInvoice(invoiceId);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /* ---------- Hàm phụ ---------- */

    private void audit(Connection con, int userId, String action, String entityType, long entityId, String code)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                VALUES (?, ?, ?, ?, CASE WHEN CAST(? AS TEXT) IS NULL THEN NULL
                                         ELSE jsonb_build_object('code', CAST(? AS TEXT)) END)
                """)) {
            ps.setInt(1, userId);
            ps.setString(2, action);
            ps.setString(3, entityType);
            ps.setLong(4, entityId);
            ps.setString(5, code);
            ps.setString(6, code);
            ps.executeUpdate();
        }
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}