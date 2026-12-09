package util.longdtta00178;

import controllers.minhpvth08530.AuthSession;
import dao.longdtta00178.OperatorDAO;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import models.longdtta00178.CurrentOperator;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;

/**
 * Người đang giữ quầy (PIN) + cấu hình PIN/khóa màn hình.
 * - Session: CURRENT_OPERATOR (null = đang khóa), LAST_ACTIVITY, LAST_OPERATOR_ID
 * - ThreadLocal: operator_id của request hiện tại; DBConnect gửi xuống DB qua biến app.operator_id
 *   để các cột operator_id tự điền (DEFAULT fn_current_operator() + trigger), không phải sửa DAO.
 */
public final class OperatorContext {

    public static final String CUR = "CURRENT_OPERATOR";
    public static final String LAST = "LAST_ACTIVITY";
    public static final String PREV = "LAST_OPERATOR_ID";
    /** Lý do đang khóa, để màn khóa giải thích: LOGIN (vừa đăng nhập) | IDLE (rảnh quá lâu) | MANUAL (bấm Khóa / Đổi người) */
    public static final String LOCK_REASON = "LOCK_REASON";

    private static final ThreadLocal<Integer> THREAD = new ThreadLocal<>();
    private static final long CACHE_MS = 60_000;
    private static volatile Map<String, String> settings = Map.of();
    private static volatile long loadedAt = 0;

    private OperatorContext() {}

    public static boolean isOwner(HttpSession s) {
        return s != null && "OWNER".equals(s.getAttribute(AuthSession.ROLE_CODE));
    }

    /** Người đang giữ quầy; tài khoản quầy rảnh quá thời gian thì tự khóa và trả null. */
    public static CurrentOperator checkIdle(HttpSession s) {
        CurrentOperator op = (CurrentOperator) s.getAttribute(CUR);
        if (op == null || isOwner(s)) return op;
        Long last = (Long) s.getAttribute(LAST);
        long idleMs = settingInt("pos.lock_idle_minutes", 15) * 60_000L;
        if (last == null || System.currentTimeMillis() - last > idleMs) {
            s.setAttribute(PREV, op.getOperatorId());
            s.setAttribute(LOCK_REASON, "IDLE");
            s.removeAttribute(CUR);
            return null;
        }
        return op;
    }

    /** Gọi ngay sau AuthSession.start: chủ tự gán người thao tác, tài khoản quầy vào là màn khóa. */
    public static void onLogin(HttpSession s) throws SQLException {
        if (isOwner(s)) {
            CurrentOperator op = new OperatorDAO().ensureOwner(
                    (Integer) s.getAttribute(AuthSession.USER_ID), (String) s.getAttribute(AuthSession.FULL_NAME));
            s.setAttribute(CUR, op);
            s.setAttribute(LAST, System.currentTimeMillis());
            s.setMaxInactiveInterval(settingInt("session.owner_timeout_minutes", 30) * 60);
        } else {
            s.removeAttribute(CUR);
            s.setAttribute(LOCK_REASON, "LOGIN");
            s.setMaxInactiveInterval(settingInt("session.counter_timeout_hours", 24) * 3600);
        }
    }

    /** operator_id bắt buộc (dùng khi cần chắc chắn có người thao tác). */
    public static int requireId(HttpServletRequest req) {
        HttpSession s = req.getSession(false);
        CurrentOperator op = s == null ? null : (CurrentOperator) s.getAttribute(CUR);
        if (op == null) throw new IllegalStateException("Chưa xác thực người thao tác, hãy nhập PIN");
        return op.getOperatorId();
    }

    // ---------------------------------------------------------------- ThreadLocal -> DB

    public static void bind(Integer operatorId) {
        if (operatorId == null) THREAD.remove(); else THREAD.set(operatorId);
    }

    public static void clear() {
        THREAD.remove();
    }

    /** Gửi operator của request hiện tại xuống kết nối DB (luôn đặt lại, kể cả rỗng). */
    public static void applyTo(Connection con) throws SQLException {
        Integer id = THREAD.get();
        try (PreparedStatement ps = con.prepareStatement("SELECT set_config('app.operator_id', ?, false)")) {
            ps.setString(1, id == null ? "" : id.toString());
            ps.execute();
        }
    }

    // ---------------------------------------------------------------- system_settings (cache 60 giây)

    public static String setting(String key) {
        if (System.currentTimeMillis() - loadedAt > CACHE_MS) reload();
        return settings.get(key);
    }

    /** Gọi sau khi chủ sửa cấu hình: lần đọc kế tiếp tải lại từ DB */
    public static void invalidateSettings() {
        loadedAt = 0;
    }

    public static int settingInt(String key, int defaultValue) {
        String v = setting(key);
        try {
            return v == null ? defaultValue : Integer.parseInt(v.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private static synchronized void reload() {
        if (System.currentTimeMillis() - loadedAt <= CACHE_MS) return;
        Map<String, String> map = new HashMap<>();
        try (Connection con = dao.minhpvth08530.DBContext.getConnection();
             PreparedStatement ps = con.prepareStatement("SELECT setting_key, setting_value FROM system_settings");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) map.put(rs.getString(1), rs.getString(2));
            settings = map;
            loadedAt = System.currentTimeMillis();
        } catch (SQLException e) {
            e.printStackTrace();          // giữ cấu hình cũ, lần sau thử lại
        }
    }
}