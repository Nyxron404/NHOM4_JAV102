package util.longdtta00178;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** PIN nhân viên: sinh ngẫu nhiên và băm HMAC-SHA256 với khóa bí mật PIN_PEPPER (biến môi trường). */
public final class PinUtil {
    private static final SecureRandom RND = new SecureRandom();

    private PinUtil() {}

    /** Đọc khi dùng (không đọc lúc nạp lớp) để thiếu cấu hình chỉ báo lỗi ở chức năng PIN, không làm hỏng cả app. */
    private static byte[] pepper() {
        String p = System.getenv("PIN_PEPPER");
        if (p == null) p = System.getProperty("PIN_PEPPER");
        if (p == null || p.length() < 32) {
            throw new IllegalStateException("Chưa cấu hình PIN_PEPPER (chuỗi bí mật >= 32 ký tự)");
        }
        return p.getBytes(StandardCharsets.UTF_8);
    }

    public static String generate(String charset, int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(charset.charAt(RND.nextInt(charset.length())));
        return sb.toString();
    }

    public static String hmac(String pin) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pepper(), "HmacSHA256"));
            byte[] h = mac.doFinal(pin.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : h) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean isValidFormat(String pin, String charset, int length) {
        if (pin == null || pin.length() != length) return false;
        for (char ch : pin.toCharArray()) if (charset.indexOf(ch) < 0) return false;
        return true;
    }
}