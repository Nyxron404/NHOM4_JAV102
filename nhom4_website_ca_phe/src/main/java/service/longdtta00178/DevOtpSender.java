package service.longdtta00178;

import java.util.logging.Logger;

/**
 * Kênh DEV: không gửi tin thật, chỉ ghi mã ra log Tomcat để test khi không muốn tốn lượt SMS.
 * Kênh DEV còn trả mã về trình duyệt (devCode) để trang hiện ra.
 * KHÔNG bật trên máy chủ thật: ai đọc được log là có mã.
 */
public class DevOtpSender implements OtpSender {

    private static final Logger LOG = Logger.getLogger(DevOtpSender.class.getName());

    @Override
    public String channel() {
        return "DEV";
    }

    @Override
    public String send(String phone, String code, String purpose, int ttlSeconds) {
        LOG.info(() -> "[OTP DEV] " + purpose + " " + phone + " -> " + code + " (hết hạn sau " + ttlSeconds + "s)");
        return null;
    }
}
