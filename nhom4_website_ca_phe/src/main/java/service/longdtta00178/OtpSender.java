package service.longdtta00178;

/** Kênh gửi OTP. Hiện chỉ có SMS qua TextBee (TextBeeSmsSender). */
public interface OtpSender {

    /** Mã kênh, khớp cột customer_otps.channel. */
    String channel();

    /**
     * Gửi mã tới SĐT. Ném lỗi nếu nhà cung cấp từ chối.
     * @return mã tin nhắn của nhà cung cấp (null nếu không có)
     */
    String send(String phone, String code, String purpose, int ttlSeconds) throws Exception;
}
