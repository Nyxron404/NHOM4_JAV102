package util.longdtta00178;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Phiên đăng nhập của KHÁCH (trang /thanh-vien), tách khỏi phiên nhân viên (AuthSession).
 * <p>Phiên khách không có thuộc tính "userId" nên AuthSession.current() luôn trả null:
 * khách không bao giờ vào được trang / API của nhân viên.</p>
 * <p>Vé SĐT (phoneTicket): sau khi Firebase xác thực SĐT và server kiểm idToken, lưu SĐT + mục đích vào phiên
 * để bước đăng ký / đặt lại mật khẩu dùng đúng SĐT vừa xác thực, không tin SĐT gửi lên lần 2.</p>
 */
public final class CustomerSession {

    public static final String CUSTOMER_ID = "customerId";
    public static final String LOGIN_AT = "customerLoginAt";
    public static final String PHONE_TICKET = "customerPhoneTicket";

    /** Vé SĐT đã xác thực; verifiedAt = System.currentTimeMillis() lúc kiểm idToken. */
    public record PhoneTicket(String phone, String purpose, long verifiedAt) implements java.io.Serializable {}

    /** Đặt lại mật khẩu: các phiên khách mở trước thời điểm này bị buộc đăng nhập lại. */
    private static final Map<Long, Long> REVOKED = new ConcurrentHashMap<>();

    private CustomerSession() {}

    /** Tạo phiên mới (đổi session id chống chiếm phiên). Phiên nhân viên cùng trình duyệt (nếu có) bị đăng xuất. */
    public static void start(HttpServletRequest request, long customerId) {
        HttpSession old = request.getSession(false);
        if (old != null) old.invalidate();
        HttpSession session = request.getSession(true);
        session.setAttribute(CUSTOMER_ID, customerId);
        session.setAttribute(LOGIN_AT, System.currentTimeMillis());
    }

    /** customer_id đang đăng nhập, hoặc null. */
    public static Long customerId(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(CUSTOMER_ID) instanceof Long id)) return null;
        Long revokedAt = REVOKED.get(id);
        if (revokedAt != null && session.getAttribute(LOGIN_AT) instanceof Long at && at < revokedAt) {
            session.invalidate();
            return null;
        }
        return id;
    }

    public static void logout(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
    }

    /** Buộc đăng nhập lại ở mọi máy (sau khi đặt lại mật khẩu, khóa hoặc xóa tài khoản). */
    public static void revoke(long customerId) {
        REVOKED.put(customerId, System.currentTimeMillis());
    }

    public static void putTicket(HttpServletRequest request, PhoneTicket ticket) {
        request.getSession(true).setAttribute(PHONE_TICKET, ticket);
    }

    /** Lấy vé đúng mục đích và chưa quá maxAgeMillis; không thì null. */
    public static PhoneTicket ticket(HttpServletRequest request, String purpose, long maxAgeMillis) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(PHONE_TICKET) instanceof PhoneTicket t)) return null;
        if (!t.purpose().equals(purpose)) return null;
        return System.currentTimeMillis() - t.verifiedAt() <= maxAgeMillis ? t : null;
    }

    public static void clearTicket(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.removeAttribute(PHONE_TICKET);
    }
}
