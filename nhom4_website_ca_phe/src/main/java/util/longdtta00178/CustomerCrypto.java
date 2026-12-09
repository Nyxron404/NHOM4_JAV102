package util.longdtta00178;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Băm cho phần khách hàng, không phụ thuộc PIN nhân viên (đang bỏ 10/12).
 * <ul>
 *   <li>OTP: HMAC-SHA256 với khóa OTP_PEPPER (biến môi trường / -D, ≥ 32 ký tự).
 *       Chưa đặt OTP_PEPPER thì tạm dùng PIN_PEPPER cũ để máy đang chạy không hỏng.</li>
 *   <li>Token QR hóa đơn: SHA-256 thường (token ngẫu nhiên 256 bit, không cần khóa).</li>
 * </ul>
 */
public final class CustomerCrypto {

    private static final SecureRandom RND = new SecureRandom();

    private CustomerCrypto() {}

    private static byte[] pepper() {
        for (String key : new String[] {"OTP_PEPPER", "PIN_PEPPER"}) {
            String p = System.getProperty(key);
            if (p == null || p.isBlank()) p = System.getenv(key);
            if (p != null && p.strip().length() >= 32) return p.strip().getBytes(StandardCharsets.UTF_8);
        }
        throw new IllegalStateException("Chưa cấu hình OTP_PEPPER (chuỗi bí mật >= 32 ký tự)");
    }

    /** HMAC-SHA256 hex 64 ký tự (khớp cột customer_otps.code_hash CHAR(64)). */
    public static String hmacHex(String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(pepper(), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** SHA-256 hex 64 ký tự (khớp cột sales_invoices.claim_token_hash CHAR(64)). */
    public static String sha256Hex(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Token ngẫu nhiên 32 byte, base64 url-safe (43 ký tự), dùng trong đường dẫn /hd/&lt;token&gt;. */
    public static String randomToken() {
        byte[] b = new byte[32];
        RND.nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }
}
