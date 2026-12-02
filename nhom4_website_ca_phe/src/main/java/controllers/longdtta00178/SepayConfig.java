package controllers.longdtta00178;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Cấu hình thanh toán chuyển khoản qua SePay (tiền vào thẳng tài khoản ngân hàng).
 * Biến môi trường (không ghi vào code, repo public):
 *   BANK_ACC       số tài khoản nhận tiền
 *   BANK_CODE      mã ngân hàng theo SePay, vd MBBank, Vietcombank
 *   SEPAY_API_KEY  khóa SePay gửi kèm header "Authorization: Apikey <key>" khi gọi webhook
 */
public final class SepayConfig {

    public static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    /** QR chờ thanh toán quá bao nhiêu phút thì coi là hết hạn */
    public static final int EXPIRE_MINUTES = 15;

    private static final String BANK_ACC = env("BANK_ACC");
    private static final String BANK_CODE = env("BANK_CODE");
    private static final String API_KEY = env("SEPAY_API_KEY");

    private SepayConfig() {}

    /** Đủ cấu hình để tạo QR và nhận webhook */
    public static boolean isConfigured() {
        return !BANK_ACC.isEmpty() && !BANK_CODE.isEmpty() && !API_KEY.isEmpty();
    }

    /** Ảnh VietQR có sẵn số tiền + nội dung chuyển khoản = mã giao dịch */
    public static String qrImage(BigDecimal amount, String txnRef) {
        return "https://qr.sepay.vn/img?acc=" + encode(BANK_ACC)
                + "&bank=" + encode(BANK_CODE)
                + "&amount=" + amount.toBigInteger()
                + "&des=" + encode(txnRef);
    }

    /** Webhook có đúng khóa SePay không */
    public static boolean checkAuth(String authorizationHeader) {
        return !API_KEY.isEmpty() && authorizationHeader != null
                && authorizationHeader.trim().equals("Apikey " + API_KEY);
    }

        /** http://localhost:8080/nhom4_website_ca_phe (link trong email đặt lại mật khẩu...) */
    public static String baseUrl(HttpServletRequest req) {
        String env = System.getenv("APP_BASE_URL");
        if (env != null && !env.isBlank()) return env.strip().replaceAll("/+$", "");
        // Sau proxy (Railway, Render...) Tomcat chỉ thấy http nội bộ -> đọc X-Forwarded-*
        String proto = req.getHeader("X-Forwarded-Proto");
        String scheme = proto != null && !proto.isBlank() ? proto.split(",")[0].trim() : req.getScheme();
        String fwdHost = req.getHeader("X-Forwarded-Host");
        String host = fwdHost != null && !fwdHost.isBlank() ? fwdHost.split(",")[0].trim() : req.getServerName();
        int port = req.getServerPort();
        boolean behindProxy = proto != null && !proto.isBlank();
        boolean defaultPort = behindProxy || host.contains(":")
                || ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + host + (defaultPort ? "" : ":" + port) + req.getContextPath();
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String env(String key) {
        String v = System.getenv(key);
        return v == null ? "" : v.trim();
    }
}