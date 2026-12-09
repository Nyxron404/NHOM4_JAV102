package util.longdtta00178;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;

/**
 * Phiên đăng nhập của KHÁCH (trang /thanh-vien), tách khỏi phiên nhân viên (AuthSession).
 * <p>Phiên khách không có thuộc tính "userId" nên AuthSession.current() luôn trả null:
 * khách không bao giờ vào được trang / API của nhân viên.</p>
 * <p>Vé OTP (otpTicket): sau khi khách nhập đúng mã, lưu SĐT + mục đích vào phiên để bước đăng ký /
 * đặt lại mật khẩu dùng đúng SĐT vừa xác thực, không tin SĐT gửi lên lần 2.</p>
 */
public final class CustomerSession {

    public static final String CUSTOMER_ID = "customerId";
    public static final String LOGIN_AT = "customerLoginAt";
    public static final String OTP_TICKET = "customerOtpTicket";

    /** Vé OTP đã xác thực. */
    public record OtpTicket(long otpId, String phone, String purpose) implements java.io.Serializable {}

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

    public static void putTicket(HttpServletRequest request, OtpTicket ticket) {
        request.getSession(true).setAttribute(OTP_TICKET, ticket);
    }

    /** Lấy vé đúng mục đích; sai mục đích hoặc chưa có thì null. */
    public static OtpTicket ticket(HttpServletRequest request, String purpose) {
        HttpSession session = request.getSession(false);
        if (session == null || !(session.getAttribute(OTP_TICKET) instanceof OtpTicket t)) return null;
        return t.purpose().equals(purpose) ? t : null;
    }

    public static void clearTicket(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session != null) session.removeAttribute(OTP_TICKET);
    }
}
