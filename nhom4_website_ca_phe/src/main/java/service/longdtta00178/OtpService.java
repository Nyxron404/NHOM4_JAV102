package service.longdtta00178;

import java.security.SecureRandom;
import java.sql.SQLException;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import dao.longdtta00178.CustomerOtpDAO;
import dao.longdtta00178.CustomerOtpDAO.IssueResult;
import dao.longdtta00178.CustomerOtpDAO.VerifyResult;
import util.longdtta00178.CustomerSettings;
import util.longdtta00178.PhoneUtil;
import util.longdtta00178.CustomerCrypto;

/**
 * Gửi và kiểm tra OTP cho khách hàng.
 * <ul>
 *   <li>Mã 6 số, hạn otp.ttl_seconds (300s).</li>
 *   <li>Gửi lại sau otp.resend_seconds (60s); tối đa otp.daily_limit (5) mã / SĐT / ngày.</li>
 *   <li>Sai quá otp.max_attempts (5) lần thì mã bị bỏ, phải gửi mã mới.</li>
 *   <li>Băm HMAC-SHA256 (khóa OTP_PEPPER, xem CustomerCrypto) của "SĐT:mục đích:mã" nên mã của SĐT này không dùng được cho SĐT khác.</li>
 * </ul>
 * Kênh lấy từ otp.channel: SMS (TextBee, điện thoại Android của cửa hàng gửi bằng SIM) hoặc DEV (chỉ khi phát triển).
 * Tổng số SMS mỗi ngày không vượt otp.sms_daily_total (45) để nằm trong hạn mức gói miễn phí TextBee (50 tin/ngày).
 */
public class OtpService {

    private static final Logger LOG = Logger.getLogger(OtpService.class.getName());
    private static final SecureRandom RND = new SecureRandom();

    public static final String REGISTER = "REGISTER";
    public static final String RESET_PW = "RESET_PW";
    public static final String CHANGE_PHONE = "CHANGE_PHONE";
    private static final Set<String> PURPOSES = Set.of(REGISTER, RESET_PW, CHANGE_PHONE);

    public enum SendStatus { SENT, INVALID_PHONE, WAIT, DAILY_LIMIT, SHOP_LIMIT, SEND_FAILED }

    /**
     * @param waitSeconds  còn bao lâu mới được gửi lại (khi WAIT) hoặc thời gian chờ chuẩn (khi SENT)
     * @param devCode      chỉ có giá trị ở kênh DEV, để trang test hiện mã; kênh thật luôn null
     */
    public record SendResult(SendStatus status, String phone, int waitSeconds, int ttlSeconds, String devCode) {}

    private final CustomerOtpDAO dao;

    public OtpService() {
        this(new CustomerOtpDAO());
    }

    public OtpService(CustomerOtpDAO dao) {
        this.dao = dao;
    }

    public SendResult send(String rawPhone, String purpose, String ip) throws SQLException {
        checkPurpose(purpose);
        String phone = PhoneUtil.normalize(rawPhone);
        if (phone == null) return new SendResult(SendStatus.INVALID_PHONE, null, 0, 0, null);

        int ttl = CustomerSettings.getInt("otp.ttl_seconds", 300);
        int resend = CustomerSettings.getInt("otp.resend_seconds", 60);
        int daily = CustomerSettings.getInt("otp.daily_limit", 5);
        OtpSender sender = sender();
        if (TextBeeSmsSender.CHANNEL.equals(sender.channel())
                && dao.countSentToday(sender.channel()) >= CustomerSettings.getInt("otp.sms_daily_total", 45)) {
            return new SendResult(SendStatus.SHOP_LIMIT, phone, 0, ttl, null);
        }

        String code = String.format("%06d", RND.nextInt(1_000_000));
        IssueResult issued = dao.issue(phone, purpose, hash(phone, purpose, code), sender.channel(),
                ttl, resend, daily, ip);
        if (issued.dailyLimitReached()) return new SendResult(SendStatus.DAILY_LIMIT, phone, 0, ttl, null);
        if (!issued.ok()) return new SendResult(SendStatus.WAIT, phone, issued.waitSeconds(), ttl, null);

        try {
            String msgId = sender.send(phone, code, purpose, ttl);
            if (msgId != null) dao.setProviderMessageId(issued.otpId(), msgId);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Gửi OTP thất bại tới " + PhoneUtil.mask(phone), e);
            dao.expire(issued.otpId());
            return new SendResult(SendStatus.SEND_FAILED, phone, resend, ttl, null);
        }
        String devCode = "DEV".equals(sender.channel()) ? code : null;
        return new SendResult(SendStatus.SENT, phone, resend, ttl, devCode);
    }

    /** Kiểm tra mã khách nhập. SĐT sai định dạng hoặc mã không phải 6 số coi như không có mã. */
    public VerifyResult verify(String rawPhone, String purpose, String code) throws SQLException {
        checkPurpose(purpose);
        String phone = PhoneUtil.normalize(rawPhone);
        if (phone == null || code == null || !code.trim().matches("\\d{6}")) {
            return new VerifyResult(CustomerOtpDAO.VerifyStatus.NO_ACTIVE_CODE, 0, 0);
        }
        int max = CustomerSettings.getInt("otp.max_attempts", 5);
        return dao.verify(phone, purpose, hash(phone, purpose, code.trim()), max);
    }

    /** Bước 3 gọi trước khi tạo tài khoản / đặt mật khẩu: mã đã xác thực trong 10 phút. */
    public boolean isRecentlyVerified(long otpId, String phone, String purpose) throws SQLException {
        return otpId > 0 && dao.isRecentlyVerified(otpId, phone, purpose, 10);
    }

    static String hash(String phone, String purpose, String code) {
        return CustomerCrypto.hmacHex(phone + ":" + purpose + ":" + code);
    }

    private static void checkPurpose(String purpose) {
        if (!PURPOSES.contains(purpose)) throw new IllegalArgumentException("Mục đích OTP không hợp lệ: " + purpose);
    }

    /** Chọn kênh theo otp.channel (SMS | DEV). Giá trị lạ thì báo rõ, không âm thầm chuyển về DEV. */
    private static OtpSender sender() {
        String channel = CustomerSettings.get("otp.channel");
        channel = channel == null ? "" : channel.strip().toUpperCase();
        if (TextBeeSmsSender.CHANNEL.equals(channel)) return new TextBeeSmsSender();
        if ("DEV".equals(channel)) return new DevOtpSender();
        throw new IllegalStateException("otp.channel phải là SMS hoặc DEV, đang là: " + channel);
    }
}
