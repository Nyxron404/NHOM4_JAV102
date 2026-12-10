package util.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import uri.DBConnect;

/**
 * Đọc system_settings cho phần khách hàng (otp.*, customer.*, tier.*), nhớ tạm 60 giây.
 * Tách riêng, không dùng OperatorContext vì phần PIN / quầy đang được bỏ (10/12).
 */
public final class CustomerSettings {

    private static final Logger LOG = Logger.getLogger(CustomerSettings.class.getName());
    private static final long CACHE_MS = 60_000;
    private static volatile Map<String, String> settings = Map.of();
    private static volatile long loadedAt;

    private CustomerSettings() {}

    public static String get(String key) {
        if (System.currentTimeMillis() - loadedAt > CACHE_MS) reload();
        return settings.get(key);
    }

    public static String get(String key, String defaultValue) {
        String v = get(key);
        return v == null || v.isBlank() ? defaultValue : v.strip();
    }

    public static int getInt(String key, int defaultValue) {
        String v = get(key);
        try {
            return v == null ? defaultValue : Integer.parseInt(v.strip());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /** Gọi sau khi chủ sửa cấu hình để lần đọc sau lấy giá trị mới. */
    public static void invalidate() {
        loadedAt = 0;
    }

    private static synchronized void reload() {
        if (System.currentTimeMillis() - loadedAt <= CACHE_MS) return;
        Map<String, String> map = new HashMap<>();
        try (Connection con = DBConnect.getConnection();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT setting_key, setting_value FROM system_settings
                     WHERE setting_key LIKE 'otp.%' OR setting_key LIKE 'customer.%' OR setting_key LIKE 'tier.%'
                        OR setting_key LIKE 'voucher.%'
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) map.put(rs.getString(1), rs.getString(2));
            settings = map;
            loadedAt = System.currentTimeMillis();
        } catch (SQLException | NullPointerException e) {
            LOG.log(Level.WARNING, "Không đọc được system_settings, dùng giá trị mặc định", e);
        }
    }
}
