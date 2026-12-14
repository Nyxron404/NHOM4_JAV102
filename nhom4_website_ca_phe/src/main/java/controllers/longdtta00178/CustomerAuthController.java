package controllers.longdtta00178;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.CustomerDAO;
import dao.longdtta00178.CustomerOtpDAO.VerifyResult;
import dao.minhpvth08530.PasswordHasher;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.longdtta00178.Customer;
import models.longdtta00178.CustomerAccount;
import service.longdtta00178.OtpService;
import service.longdtta00178.OtpService.SendResult;
import util.longdtta00178.CustomerSession;
import util.longdtta00178.CustomerSession.OtpTicket;
import util.longdtta00178.CustomerSettings;
import util.longdtta00178.PhoneUtil;

/**
 * Tài khoản khách hàng: tự đăng ký bằng SĐT + OTP, đăng nhập, quên mật khẩu.
 * <pre>
 * GET  /api/thanh-vien/auth                       khách đang đăng nhập (401 nếu chưa)
 * POST /api/thanh-vien/auth action=
 *      sendOtp       phone, purpose (REGISTER | RESET_PW)
 *      verifyOtp     phone, purpose, code          -> lưu vé OTP vào phiên
 *      register      displayName, password, confirmPassword, agreeTerms=true, promotion, zalo [, claimToken]
 *      login         phone, password [, claimToken]
 *                    claimToken = token QR hóa đơn: đăng ký / đăng nhập xong tự nhận đơn đó (kết quả ở "claim")
 *      resetPassword password, confirmPassword
 *      logout
 * </pre>
 * 14/12: nhân viên tạo hộ được tại quầy (CustomerCounterController action=create), tài khoản đó chưa có mật khẩu:
 * khách đặt mật khẩu bằng "Quên mật khẩu" (RESET_PW), luồng ở dưới dùng chung. AuthFilter cho gọi /api/thanh-vien/* khi chưa đăng nhập nhân viên.
 */
@WebServlet("/api/thanh-vien/auth")
public class CustomerAuthController extends BaseController {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final int LOCK_MINUTES = 15;

    /** Chống 1 máy gửi OTP hàng loạt tới nhiều SĐT khác nhau: tối đa 10 lần / giờ / IP. */
    private static final int IP_OTP_PER_HOUR = 10;
    private static final Map<String, long[]> IP_OTP = new ConcurrentHashMap<>();

    /** Băm giả để thời gian trả lời khi SĐT không có tài khoản giống khi sai mật khẩu. */
    private static final String DUMMY_HASH = PasswordHasher.hash("khong-dung-mat-khau-nay-1");

    private final CustomerDAO customerDAO = new CustomerDAO();
    private final OtpService otpService = new OtpService();

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        return describe(requireCustomer(request));
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        return switch (action(request)) {
            case "sendOtp" -> sendOtp(request);
            case "verifyOtp" -> verifyOtp(request);
            case "register" -> register(request);
            case "login" -> login(request);
            case "resetPassword" -> resetPassword(request);
            case "logout" -> {
                CustomerSession.logout(request);
                yield ok("Đã đăng xuất");
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        };
    }

    /* ================================================================ OTP */
    private Object sendOtp(HttpServletRequest request) throws Exception {
        throttleIp(request);
        String purpose = purpose(request);
        String phone = requirePhone(request);
        Customer existing = customerDAO.findByPhone(phone);
        if (OtpService.REGISTER.equals(purpose) && existing != null) {
            throw new ApiException(409, "Số điện thoại này đã có tài khoản, hãy đăng nhập");
        }
        if (OtpService.RESET_PW.equals(purpose) && (existing == null || customerDAO.findAccount(existing.getCustomerId()) == null)) {
            throw new ApiException(404, "Số điện thoại này chưa có tài khoản");
        }

        SendResult r = otpService.send(phone, purpose, clientIp(request));
        return switch (r.status()) {
            case SENT -> {
                Map<String, Object> body = ok("Đã gửi mã xác thực tới " + PhoneUtil.mask(phone));
                body.put("resendSeconds", r.waitSeconds());
                body.put("ttlSeconds", r.ttlSeconds());
                yield body;
            }
            case WAIT -> throw new ApiException(429, "Vui lòng đợi " + r.waitSeconds() + " giây rồi gửi lại");
            case DAILY_LIMIT -> throw new ApiException(429, "Số điện thoại này đã nhận đủ số mã trong hôm nay, hãy thử lại vào ngày mai");
            case SHOP_LIMIT -> throw new ApiException(429, "Hôm nay cửa hàng đã hết lượt gửi tin nhắn, vui lòng thử lại vào ngày mai hoặc nhờ nhân viên hỗ trợ");
            case INVALID_PHONE -> throw new IllegalArgumentException("Số điện thoại không hợp lệ");
            case SEND_FAILED -> throw new ApiException(502, "Chưa gửi được mã, vui lòng thử lại sau ít phút");
        };
    }

    private Object verifyOtp(HttpServletRequest request) throws Exception {
        String purpose = purpose(request);
        String phone = requirePhone(request);
        VerifyResult r = otpService.verify(phone, purpose, request.getParameter("code"));
        return switch (r.status()) {
            case OK -> {
                CustomerSession.putTicket(request, new OtpTicket(r.otpId(), phone, purpose));
                yield ok("Xác thực số điện thoại thành công");
            }
            case WRONG -> throw new ApiException(400, "Mã không đúng, còn " + r.attemptsLeft() + " lần thử");
            case TOO_MANY_ATTEMPTS -> throw new ApiException(400, "Nhập sai quá số lần cho phép, hãy gửi mã mới");
            case NO_ACTIVE_CODE -> throw new ApiException(400, "Mã đã hết hạn hoặc chưa được gửi, hãy gửi mã mới");
        };
    }

    /* ================================================================ ĐĂNG KÝ */
    private Object register(HttpServletRequest request) throws Exception {
        OtpTicket ticket = requireTicket(request, OtpService.REGISTER);
        if (!"true".equals(request.getParameter("agreeTerms"))) {
            throw new IllegalArgumentException("Bạn cần đồng ý điều khoản xử lý dữ liệu cá nhân để tạo tài khoản");
        }
        String name = text(request, "displayName");
        if (name == null || name.strip().length() < 2) throw new IllegalArgumentException("Hãy nhập tên (ít nhất 2 ký tự)");
        name = name.strip();
        if (name.length() > 100) throw new IllegalArgumentException("Tên tối đa 100 ký tự");
        String password = request.getParameter("password");
        confirm(password, request.getParameter("confirmPassword"));

        long customerId;
        try {
            customerId = customerDAO.register(ticket.phone(), name, PasswordHasher.hash(password),
                    "true".equals(request.getParameter("promotion")),
                    "true".equals(request.getParameter("zalo")),
                    policyVersion(), clientIp(request), request.getHeader("User-Agent"));
        } catch (CustomerDAO.PhoneTakenException e) {
            CustomerSession.clearTicket(request);
            throw new ApiException(409, "Số điện thoại này đã có tài khoản, hãy đăng nhập");
        }
        CustomerSession.start(request, customerId);   // phiên mới, vé OTP cũ mất theo
        Map<String, Object> body = ok("Tạo tài khoản thành công");
        body.put("customer", describe(customerDAO.findById(customerId)));
        autoClaim(request, customerId, body);
        return body;
    }

    /* ================================================================ ĐĂNG NHẬP */
    private Object login(HttpServletRequest request) throws Exception {
        String phone = PhoneUtil.normalize(request.getParameter("phone"));
        String password = request.getParameter("password");
        String wrong = "Số điện thoại hoặc mật khẩu không đúng";
        if (phone == null || password == null || password.isEmpty()) throw new ApiException(401, wrong);

        Customer c = customerDAO.findByPhone(phone);
        CustomerAccount acc = c == null ? null : customerDAO.findAccount(c.getCustomerId());
        if (acc == null) {
            PasswordHasher.verify(password, DUMMY_HASH);
            throw new ApiException(401, wrong);
        }
        if (Customer.LOCKED.equals(c.getStatus())) {
            throw new ApiException(403, "Tài khoản đang bị cửa hàng tạm khóa, vui lòng liên hệ cửa hàng");
        }
        if (acc.isLockedNow()) {
            throw new ApiException(423, "Đăng nhập sai nhiều lần, thử lại sau " + HHMM.format(acc.getLockedUntil().atZoneSameInstant(VN)));
        }
        if (acc.getPasswordHash() == null) {
            throw new ApiException(409, "Tài khoản được tạo tại cửa hàng và chưa có mật khẩu. "
                    + "Bấm Quên mật khẩu để đặt mật khẩu bằng mã SMS");
        }
        if (!PasswordHasher.verify(password, acc.getPasswordHash())) {
            var lockedUntil = customerDAO.recordLoginFailure(c.getCustomerId(),
                    CustomerSettings.getInt("customer.max_failed_login", 5), LOCK_MINUTES);
            if (lockedUntil != null) {
                throw new ApiException(423, "Sai mật khẩu quá số lần cho phép, tài khoản tạm khóa đến "
                        + HHMM.format(lockedUntil.atZoneSameInstant(VN)));
            }
            throw new ApiException(401, wrong);
        }
        customerDAO.recordLoginSuccess(c.getCustomerId());
        CustomerSession.start(request, c.getCustomerId());
        Map<String, Object> body = ok("Đăng nhập thành công");
        body.put("customer", describe(c));
        autoClaim(request, c.getCustomerId(), body);
        return body;
    }

    /* ================================================================ QUÊN MẬT KHẨU */
    private Object resetPassword(HttpServletRequest request) throws Exception {
        OtpTicket ticket = requireTicket(request, OtpService.RESET_PW);
        String password = request.getParameter("password");
        confirm(password, request.getParameter("confirmPassword"));
        Customer c = customerDAO.findByPhone(ticket.phone());
        if (c == null || customerDAO.findAccount(c.getCustomerId()) == null) {
            CustomerSession.clearTicket(request);
            throw new ApiException(404, "Số điện thoại này chưa có tài khoản");
        }
        customerDAO.updatePassword(c.getCustomerId(), PasswordHasher.hash(password));
        CustomerSession.clearTicket(request);
        CustomerSession.revoke(c.getCustomerId());   // máy khác đang đăng nhập phải đăng nhập lại
        return ok("Đã đặt lại mật khẩu, hãy đăng nhập bằng mật khẩu mới");
    }

    /** Có claimToken thì nhận đơn luôn; lỗi nhận đơn không làm hỏng đăng nhập, chỉ báo trong "claim". */
    private static void autoClaim(HttpServletRequest request, long customerId, Map<String, Object> body) throws Exception {
        String token = text(request, "claimToken");
        if (token == null) return;
        dao.longdtta00178.InvoiceClaimDAO.ClaimStatus s = new dao.longdtta00178.InvoiceClaimDAO().claim(token, customerId);
        Map<String, Object> claim = new LinkedHashMap<>();
        claim.put("status", s.name());
        claim.put("message", switch (s) {
            case CLAIMED -> "Đã thêm hóa đơn vào tài khoản của bạn";
            case ALREADY_YOURS -> "Hóa đơn này đã có trong tài khoản của bạn";
            case TAKEN -> "Hóa đơn này đã được tài khoản khác nhận";
            case EXPIRED -> "Đã quá hạn nhận hóa đơn này";
            case NOT_FOUND -> "Mã QR không hợp lệ hoặc hóa đơn đã được in lại";
        });
        body.put("claim", claim);
    }

    /* ================================================================ HỖ TRỢ */
    /** Khách đang đăng nhập và tài khoản còn hoạt động; không thì 401. Bước 6 (trang thành viên) dùng lại. */
    static Customer requireCustomer(HttpServletRequest request) throws Exception {
        Long id = CustomerSession.customerId(request);
        Customer c = id == null ? null : new CustomerDAO().findById(id);
        if (c == null || !Customer.ACTIVE.equals(c.getStatus())) {
            if (id != null) CustomerSession.logout(request);
            throw new ApiException(401, "Bạn chưa đăng nhập hoặc phiên đã hết");
        }
        return c;
    }

    static Map<String, Object> describe(Customer c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("customerId", c.getCustomerId());
        m.put("phone", c.getPhone());
        m.put("displayName", c.getDisplayName());
        m.put("email", c.getEmail());
        m.put("birthDate", c.getBirthDate());
        m.put("tierCode", c.getTierCode());
        m.put("tierName", c.getTierName());
        m.put("tierColor", c.getTierColor());
        m.put("tierSince", c.getTierSince());
        m.put("tierUntil", c.getTierUntil());
        return m;
    }

    private OtpTicket requireTicket(HttpServletRequest request, String purpose) throws Exception {
        OtpTicket t = CustomerSession.ticket(request, purpose);
        if (t == null || !otpService.isRecentlyVerified(t.otpId(), t.phone(), purpose)) {
            CustomerSession.clearTicket(request);
            throw new ApiException(400, "Xác thực số điện thoại đã hết hạn, hãy gửi lại mã");
        }
        return t;
    }

    private static String purpose(HttpServletRequest request) {
        String p = text(request, "purpose");
        if (OtpService.REGISTER.equals(p) || OtpService.RESET_PW.equals(p)) return p;
        throw new IllegalArgumentException("Mục đích không hợp lệ");
    }

    private static String requirePhone(HttpServletRequest request) {
        String phone = PhoneUtil.normalize(request.getParameter("phone"));
        if (phone == null) throw new IllegalArgumentException("Số điện thoại phải gồm 10 số, bắt đầu bằng 0");
        return phone;
    }

    private static void confirm(String password, String confirm) {
        PasswordHasher.validate(password);
        if (!password.equals(confirm)) throw new IllegalArgumentException("Mật khẩu nhập lại không khớp");
    }

    private static String policyVersion() {
        String v = CustomerSettings.get("customer.policy_version");
        return v == null || v.isBlank() ? "2026-12-10" : v.strip();
    }

    private static void throttleIp(HttpServletRequest request) {
        long now = System.currentTimeMillis();
        String key = String.valueOf(clientIp(request));
        long[] slot = IP_OTP.compute(key, (k, v) -> {
            if (v == null || now - v[0] > 3_600_000L) return new long[]{now, 1};
            v[1]++;
            return v;
        });
        if (slot[1] > IP_OTP_PER_HOUR) {
            throw new ApiException(429, "Thiết bị này đã yêu cầu quá nhiều mã, vui lòng thử lại sau");
        }
        if (IP_OTP.size() > 5000) IP_OTP.entrySet().removeIf(e -> now - e.getValue()[0] > 3_600_000L);
    }

    /**
     * IP khách thật. Sau Cloudflare, getRemoteAddr là IP proxy (mọi khách chung 1 IP) nên đọc CF-Connecting-IP;
     * chỉ nhận chuỗi giống IP để không lọt giá trị lạ vào cột INET.
     */
    private static String clientIp(HttpServletRequest request) {
        String cf = request.getHeader("CF-Connecting-IP");
        if (cf != null && cf.strip().matches("[0-9A-Fa-f:.]{3,45}")) return cf.strip();
        String ip = request.getRemoteAddr();
        if (ip == null) return null;
        int zone = ip.indexOf('%');
        return zone >= 0 ? ip.substring(0, zone) : ip;
    }
}
