package util.longdtta00178;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * Token QR hóa đơn cho phần khách hàng: sinh ngẫu nhiên 256 bit, lưu SHA-256 (không cần khóa bí mật).
 */
public final class CustomerCrypto {

    private static final SecureRandom RND = new SecureRandom();

    private CustomerCrypto() {}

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
