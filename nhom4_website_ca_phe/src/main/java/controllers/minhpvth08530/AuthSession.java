package controllers.minhpvth08530;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Phiên đăng nhập lưu trong HttpSession. Thuộc tính "userId" giữ đúng tên mà các phần khác
 * (bán hàng, sản phẩm) đang đọc để biết người thao tác.
 * <p>Mỗi nhân viên đăng nhập bằng tài khoản riêng (không còn tài khoản quầy dùng chung + PIN),
 * nên "userId" của phiên chính là người thao tác.</p>
 * <p>Quy tắc dùng chung cookie với phiên KHÁCH (util.longdtta00178.CustomerSession, thuộc tính "customerId"):
 * chỉ coi là phiên nhân viên khi phiên có "userId" kiểu Integer. Không đổi quy tắc này, nếu không
 * khách đăng nhập trang /thanh-vien sẽ bị coi như nhân viên.</p>
 */
public final class AuthSession {

    public static final String USER_ID = "userId";
    public static final String LOGIN_ID = "loginId";
    public static final String USERNAME = "username";
    public static final String FULL_NAME = "fullName";
    public static final String ROLE_CODE = "roleCode";
    public static final String ROLE_NAME = "roleName";
    public static final String PERMISSIONS = "permissions";
    public static final String LOGIN_AT = "loginAt";
    /** Đã đặt PIN cá nhân chưa (Boolean). Thiếu = phiên cũ trước khi có PIN, chưa biết. */
    public static final String PIN_SET = "pinSet";
    /** Màn hình đang khóa (Boolean): bấm "Khóa màn hình" hoặc quá {@link #idleMinutes()} phút không thao tác. */
    public static final String SCREEN_LOCKED = "screenLocked";
    /** Lần thao tác gần nhất (Long, ms): mở trang, gửi dữ liệu, hoặc ping khi người dùng bấm phím / chuột. */
    public static final String LAST_ACTIVITY = "lastActivity";

    /** Số phút không thao tác thì khóa màn hình khi chưa cấu hình pos.lock_idle_minutes. */
    public static final int LOCK_IDLE_MINUTES = 15;
    /** Nhập sai PIN liên tiếp bao nhiêu lần thì khóa tài khoản. */
    public static final int PIN_MAX_FAILED = 5;

    /**
     * Thời điểm tài khoản bị khóa / đổi vai trò / đặt lại mật khẩu. Phiên đăng nhập trước thời điểm này
     * bị buộc đăng nhập lại (bộ lọc AuthFilter kiểm tra mỗi lần gọi, không cần hỏi database).
     */
    private static final Map<Integer, Long> REVOKED = new ConcurrentHashMap<>();

    private AuthSession() {}

    /** Tạo phiên mới sau khi đăng nhập đúng (đổi session id để chống chiếm phiên). */
    public static void start(HttpServletRequest request, Map<String, Object> user) {
        HttpSession old = request.getSession(false);
        if (old != null) {
            old.invalidate();
        }
        HttpSession session = request.getSession(true);
        session.setAttribute(USER_ID, user.get("userId"));
        session.setAttribute(LOGIN_ID, user.get("loginId"));
        session.setAttribute(USERNAME, user.get("username"));
        session.setAttribute(FULL_NAME, user.get("fullName"));
        session.setAttribute(ROLE_CODE, user.get("roleCode"));
        session.setAttribute(ROLE_NAME, user.get("roleName"));
        @SuppressWarnings("unchecked")
        Collection<String> permissions = (Collection<String>) user.get("permissions");
        session.setAttribute(PERMISSIONS, Set.copyOf(permissions));
        session.setAttribute(LOGIN_AT, System.currentTimeMillis());
        session.setAttribute(LAST_ACTIVITY, System.currentTimeMillis());
        session.setAttribute(SCREEN_LOCKED, Boolean.FALSE);
        session.setAttribute(PIN_SET, Boolean.TRUE.equals(user.get("pinSet")));
    }

    // ================================================================== khóa màn hình bằng PIN

    /**
     * Phiên phải dùng PIN: mọi tài khoản không phải chủ cửa hàng. Chủ cửa hàng không dùng PIN
     * (không đặt / đổi PIN, không khóa màn hình, không tự khóa khi rảnh tay) — Kai chốt 10/12.
     */
    public static boolean pinRequired(HttpSession session) {
        return !"OWNER".equals(session.getAttribute(ROLE_CODE));
    }

    public static boolean pinSet(HttpSession session) {
        return Boolean.TRUE.equals(session.getAttribute(PIN_SET));
    }

    /** Nhân viên đăng nhập nhưng chưa đặt PIN: phải đặt trước khi làm việc. */
    public static boolean needsPin(HttpSession session) {
        return pinRequired(session) && Boolean.FALSE.equals(session.getAttribute(PIN_SET));
    }

    public static int idleMinutes() {
        int minutes = util.longdtta00178.OperatorContext.settingInt("pos.lock_idle_minutes", LOCK_IDLE_MINUTES);
        return Math.max(1, minutes);
    }

    /**
     * Màn hình có đang khóa không. Nhân viên đã đặt PIN mà quá {@link #idleMinutes()} phút không thao tác
     * thì chuyển sang khóa ngay tại đây (tính ở server, mở trang khác hay F5 cũng không thoát được).
     */
    public static boolean screenLocked(HttpSession session) {
        if (!pinRequired(session)) {
            return false;   // chủ cửa hàng không bao giờ bị khóa màn hình
        }
        if (Boolean.TRUE.equals(session.getAttribute(SCREEN_LOCKED))) {
            return true;
        }
        if (pinRequired(session) && pinSet(session)
                && session.getAttribute(LAST_ACTIVITY) instanceof Long last
                && System.currentTimeMillis() - last > idleMinutes() * 60_000L) {
            session.setAttribute(SCREEN_LOCKED, Boolean.TRUE);
            return true;
        }
        return false;
    }

    /** Ghi nhận người dùng vừa thao tác (chỉ khi màn hình không khóa). */
    public static void touch(HttpSession session) {
        if (!screenLocked(session)) {
            session.setAttribute(LAST_ACTIVITY, System.currentTimeMillis());
        }
    }

    public static void lockScreen(HttpSession session) {
        session.setAttribute(SCREEN_LOCKED, Boolean.TRUE);
    }

    public static void unlockScreen(HttpSession session) {
        session.setAttribute(SCREEN_LOCKED, Boolean.FALSE);
        session.setAttribute(LAST_ACTIVITY, System.currentTimeMillis());
    }

    /** Số giây còn lại trước khi tự khóa (null nếu phiên không tự khóa). */
    private static Long idleSecondsLeft(HttpSession session) {
        if (!pinRequired(session) || !pinSet(session) || !(session.getAttribute(LAST_ACTIVITY) instanceof Long last)) {
            return null;
        }
        return Math.max(0, (last + idleMinutes() * 60_000L - System.currentTimeMillis()) / 1000);
    }

    /** Phiên hợp lệ hiện tại, hoặc null nếu chưa đăng nhập / phiên đã bị thu hồi. */
    public static HttpSession current(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(USER_ID) instanceof Integer userId)) {
            return null;
        }
        Long revokedAt = REVOKED.get(userId);
        Object loginAt = session.getAttribute(LOGIN_AT);
        if (revokedAt != null && loginAt instanceof Long time && time < revokedAt) {
            session.invalidate();
            return null;
        }
        if (shiftExpired(session, loginAt)) {
            session.invalidate();
            return null;
        }
        return session;
    }

    /**
     * Nhân viên (không phải chủ): phiên tối đa {@code session.counter_timeout_hours} giờ tính từ lúc đăng nhập
     * (mặc định 8 = 1 ca), kể cả khi trang vẫn mở và tự gọi API. Rời quầy ngắn (đi WC, việc đột xuất) không bị
     * đăng xuất; hết ca thì phải đăng nhập lại, người ca sau không dùng nhầm tài khoản người ca trước.
     */
    private static boolean shiftExpired(HttpSession session, Object loginAt) {
        if ("OWNER".equals(session.getAttribute(ROLE_CODE)) || !(loginAt instanceof Long time)) {
            return false;
        }
        int hours = util.longdtta00178.OperatorContext.settingInt("session.counter_timeout_hours", SHIFT_HOURS);
        return System.currentTimeMillis() - time > Math.max(1, hours) * 3_600_000L;
    }

    /** Độ dài 1 ca làm việc của nhân viên (giờ) khi chưa cấu hình session.counter_timeout_hours. */
    public static final int SHIFT_HOURS = 8;

    public static Integer userId(HttpServletRequest request) {
        HttpSession session = current(request);
        return session == null ? null : (Integer) session.getAttribute(USER_ID);
    }

    public static boolean can(HttpSession session, String permission) {
        return session != null && session.getAttribute(PERMISSIONS) instanceof Set<?> set
                && set.contains(permission);
    }

    /** Buộc mọi phiên đang mở của tài khoản phải đăng nhập lại. */
    public static void revoke(int userId) {
        REVOKED.put(userId, System.currentTimeMillis());
    }

    /** Buộc các phiên KHÁC của tài khoản đăng nhập lại, giữ phiên hiện tại (VD sau khi tự đổi mật khẩu). */
    public static void revokeOthers(HttpSession current, int userId) {
        long now = System.currentTimeMillis();
        REVOKED.put(userId, now);
        if (current != null) {
            current.setAttribute(LOGIN_AT, now);   // không nhỏ hơn mốc thu hồi nên phiên này vẫn hợp lệ
        }
    }

    /** Thông tin phiên trả cho trang web (header, kiểm tra quyền). */
    public static Map<String, Object> describe(HttpSession session, String managePermission) {
        Map<String, Object> me = new LinkedHashMap<>();
        me.put("userId", session.getAttribute(USER_ID));
        me.put("username", session.getAttribute(USERNAME));
        me.put("fullName", session.getAttribute(FULL_NAME));
        me.put("roleCode", session.getAttribute(ROLE_CODE));
        me.put("roleName", session.getAttribute(ROLE_NAME));
        Object permissions = session.getAttribute(PERMISSIONS);
        me.put("permissions", permissions instanceof Set<?> set ? List.copyOf(set) : List.of());
        me.put("canManageAccounts", can(session, managePermission));
        // Khóa màn hình bằng PIN cá nhân
        me.put("pinRequired", pinRequired(session));
        me.put("pinSet", pinSet(session));
        me.put("screenLocked", screenLocked(session));
        me.put("lockIdleMinutes", idleMinutes());
        me.put("idleSecondsLeft", idleSecondsLeft(session));
        return me;
    }
}
