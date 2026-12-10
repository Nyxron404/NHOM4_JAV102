package util.longdtta00178;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.PublicKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Xác thực số điện thoại bằng Firebase Authentication (thay OTP tự gửi qua Zalo ZNS / kênh DEV).
 * <p>Trình duyệt dùng Firebase JS SDK gửi SMS + nhập mã, xong lấy idToken gửi lên server.
 * Server tự kiểm idToken theo hướng dẫn của Firebase (không cần thư viện firebase-admin, không cần service account):
 * chữ ký RS256 bằng khóa công khai của Google, aud = project id, iss = securetoken.google.com/&lt;project id&gt;,
 * còn hạn, đăng nhập bằng "phone" và vừa xác thực trong {@link #MAX_AGE_SECONDS} giây.</p>
 * <p>Biến môi trường (lấy trong Firebase console, mục Project settings → Your apps → Web app). Đây là cấu hình
 * công khai của web app, không phải khóa bí mật:</p>
 * <pre>
 *   FIREBASE_PROJECT_ID    vd web-ca-phe-12345
 *   FIREBASE_API_KEY       vd AIza...
 *   FIREBASE_AUTH_DOMAIN   vd web-ca-phe-12345.firebaseapp.com
 *   FIREBASE_APP_ID        vd 1:1234567890:web:abcdef
 * </pre>
 */
public final class FirebasePhoneAuth {

    /** Mã phải vừa nhập xong: idToken cũ hơn 10 phút (tính từ lúc xác thực SMS) thì không nhận. */
    public static final long MAX_AGE_SECONDS = 600;
    private static final long CLOCK_SKEW_SECONDS = 60;

    private static final String CERT_URL =
            "https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com";
    private static final Pattern MAX_AGE = Pattern.compile("max-age=(\\d+)");
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();

    private static volatile Map<String, PublicKey> keys = Map.of();
    private static volatile long keysExpireAt = 0;

    /** SĐT đã xác thực (dạng 0xxxxxxxxx) và uid Firebase. */
    public record VerifiedPhone(String phone, String uid) {}

    /** idToken không dùng được; message là câu báo cho khách. */
    public static class InvalidTokenException extends Exception {
        public InvalidTokenException(String message) { super(message); }
    }

    private FirebasePhoneAuth() {}

    public static boolean isConfigured() {
        return !env("FIREBASE_PROJECT_ID").isEmpty() && !env("FIREBASE_API_KEY").isEmpty()
                && !env("FIREBASE_AUTH_DOMAIN").isEmpty() && !env("FIREBASE_APP_ID").isEmpty();
    }

    /** Cấu hình web app gửi cho trình duyệt để khởi tạo Firebase JS SDK. */
    public static Map<String, Object> webConfig() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("apiKey", env("FIREBASE_API_KEY"));
        m.put("authDomain", env("FIREBASE_AUTH_DOMAIN"));
        m.put("projectId", env("FIREBASE_PROJECT_ID"));
        m.put("appId", env("FIREBASE_APP_ID"));
        return m;
    }

    /** Kiểm idToken; đúng thì trả SĐT đã chuẩn hóa. */
    public static VerifiedPhone verify(String idToken) throws InvalidTokenException {
        String projectId = env("FIREBASE_PROJECT_ID");
        if (projectId.isEmpty()) throw new IllegalStateException("Chưa cấu hình FIREBASE_PROJECT_ID");
        String bad = "Xác thực số điện thoại không hợp lệ, hãy thử lại";
        if (idToken == null || idToken.length() > 4096) throw new InvalidTokenException(bad);
        String[] parts = idToken.strip().split("\\.");
        if (parts.length != 3) throw new InvalidTokenException(bad);

        JsonObject header;
        JsonObject claims;
        try {
            header = JsonParser.parseString(decode(parts[0])).getAsJsonObject();
            claims = JsonParser.parseString(decode(parts[1])).getAsJsonObject();
        } catch (RuntimeException e) {
            throw new InvalidTokenException(bad);
        }

        // 1. Chữ ký
        if (!"RS256".equals(str(header, "alg"))) throw new InvalidTokenException(bad);
        PublicKey key = publicKey(str(header, "kid"));
        if (key == null) throw new InvalidTokenException(bad);
        try {
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(key);
            sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!sig.verify(Base64.getUrlDecoder().decode(parts[2]))) throw new InvalidTokenException(bad);
        } catch (InvalidTokenException e) {
            throw e;
        } catch (Exception e) {
            throw new InvalidTokenException(bad);
        }

        // 2. Nội dung
        long now = System.currentTimeMillis() / 1000;
        long exp = num(claims, "exp");
        long iat = num(claims, "iat");
        long authTime = num(claims, "auth_time");
        if (!projectId.equals(str(claims, "aud"))
                || !("https://securetoken.google.com/" + projectId).equals(str(claims, "iss"))
                || exp <= now - CLOCK_SKEW_SECONDS
                || iat <= 0 || iat > now + CLOCK_SKEW_SECONDS
                || authTime > now + CLOCK_SKEW_SECONDS) {
            throw new InvalidTokenException(bad);
        }
        if (now - authTime > MAX_AGE_SECONDS) {
            throw new InvalidTokenException("Xác thực số điện thoại đã quá lâu, hãy gửi lại mã");
        }
        String uid = str(claims, "sub");
        if (uid == null || uid.isEmpty() || uid.length() > 128) throw new InvalidTokenException(bad);

        JsonElement fb = claims.get("firebase");
        String provider = fb != null && fb.isJsonObject() ? str(fb.getAsJsonObject(), "sign_in_provider") : null;
        if (!"phone".equals(provider)) throw new InvalidTokenException(bad);

        String phone = PhoneUtil.normalize(str(claims, "phone_number"));
        if (phone == null) throw new InvalidTokenException("Chỉ nhận số điện thoại Việt Nam");
        return new VerifiedPhone(phone, uid);
    }

    /* ---------------------------------------------------------------- khóa công khai của Google */
    private static PublicKey publicKey(String kid) {
        if (kid == null) return null;
        long now = System.currentTimeMillis();
        PublicKey k = now < keysExpireAt ? keys.get(kid) : null;
        if (k != null) return k;
        synchronized (FirebasePhoneAuth.class) {
            // Tải lại khi hết hạn hoặc gặp kid lạ (Google xoay khóa); tối đa 1 lần / 60 giây khi kid lạ.
            if (now >= keysExpireAt || (!keys.containsKey(kid) && now - lastFetch > 60_000)) fetchKeys();
            return keys.get(kid);
        }
    }

    private static long lastFetch = 0;

    private static void fetchKeys() {
        lastFetch = System.currentTimeMillis();
        try {
            HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(URI.create(CERT_URL))
                    .timeout(Duration.ofSeconds(8)).GET().build(), HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) return;
            JsonObject json = JsonParser.parseString(res.body()).getAsJsonObject();
            CertificateFactory cf = CertificateFactory.getInstance("X.509");
            Map<String, PublicKey> fresh = new HashMap<>();
            for (Map.Entry<String, JsonElement> e : json.entrySet()) {
                X509Certificate cert = (X509Certificate) cf.generateCertificate(
                        new ByteArrayInputStream(e.getValue().getAsString().getBytes(StandardCharsets.US_ASCII)));
                fresh.put(e.getKey(), cert.getPublicKey());
            }
            long ttl = 3600;
            Matcher m = MAX_AGE.matcher(res.headers().firstValue("cache-control").orElse(""));
            if (m.find()) ttl = Long.parseLong(m.group(1));
            keys = Map.copyOf(fresh);
            keysExpireAt = System.currentTimeMillis() + ttl * 1000;
        } catch (Exception e) {
            System.err.println("[FirebasePhoneAuth] Không tải được khóa công khai: " + e.getMessage());
        }
    }

    /* ---------------------------------------------------------------- tiện ích */
    private static String decode(String part) {
        return new String(Base64.getUrlDecoder().decode(part), StandardCharsets.UTF_8);
    }

    private static String str(JsonObject o, String key) {
        JsonElement e = o.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : null;
    }

    private static long num(JsonObject o, String key) {
        JsonElement e = o.get(key);
        try {
            return e != null && e.isJsonPrimitive() ? e.getAsLong() : Long.MIN_VALUE / 2;
        } catch (NumberFormatException ex) {
            return Long.MIN_VALUE / 2;
        }
    }

    private static String env(String key) {
        String v = System.getProperty(key);
        if (v == null || v.isBlank()) v = System.getenv(key);
        return v == null ? "" : v.strip();
    }
}
