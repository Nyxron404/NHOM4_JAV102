package service.longdtta00178;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Gửi OTP bằng SMS thật qua TextBee (textbee.dev): app TextBee trên 1 điện thoại Android của cửa hàng
 * nhận lệnh qua mạng và tự gửi SMS bằng SIM trong máy.
 * <p>Biến môi trường (không ghi vào code, repo public):</p>
 * <pre>
 *   TEXTBEE_API_KEY     khóa API tạo trong dashboard textbee.dev
 *   TEXTBEE_DEVICE_ID   mã điện thoại gửi (không bắt buộc, bỏ trống thì dùng máy mặc định)
 *   TEXTBEE_BASE_URL    không bắt buộc, mặc định https://api.textbee.dev/api/v1 (TextBee tự cài trên máy chủ riêng)
 * </pre>
 * <p>TextBee trả 200 khi đã nhận lệnh vào hàng đợi; điện thoại tắt mạng thì tin gửi trễ hoặc không đi.</p>
 */
public class TextBeeSmsSender implements OtpSender {

    public static final String CHANNEL = "SMS";
    private static final String DEFAULT_BASE = "https://api.textbee.dev/api/v1";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private static final Gson GSON = new Gson();

    @Override
    public String channel() {
        return CHANNEL;
    }

    @Override
    public String send(String phone, String code, String purpose, int ttlSeconds) throws Exception {
        String apiKey = env("TEXTBEE_API_KEY");
        if (apiKey.isEmpty()) throw new IllegalStateException("Chưa cấu hình TEXTBEE_API_KEY");

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("recipients", List.of("+84" + phone.substring(1)));
        body.put("message", message(code, purpose, ttlSeconds));
        String deviceId = env("TEXTBEE_DEVICE_ID");
        if (!deviceId.isEmpty()) body.put("deviceId", deviceId);

        String base = env("TEXTBEE_BASE_URL");
        if (base.isEmpty()) base = DEFAULT_BASE;
        HttpResponse<String> res = HTTP.send(HttpRequest.newBuilder(URI.create(base.replaceAll("/+$", "") + "/gateway/send-sms"))
                        .timeout(Duration.ofSeconds(10))
                        .header("x-api-key", apiKey)
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() / 100 != 2) {
            String detail = res.body() == null ? "" : res.body();
            throw new IllegalStateException("TextBee trả " + res.statusCode() + ": "
                    + (detail.length() > 300 ? detail.substring(0, 300) : detail));
        }
        try {
            JsonObject data = JsonParser.parseString(res.body()).getAsJsonObject().getAsJsonObject("data");
            JsonElement id = data == null ? null : data.get("smsBatchId");
            String s = id == null || id.isJsonNull() ? null : id.getAsString();
            return s == null ? null : (s.length() > 100 ? s.substring(0, 100) : s);
        } catch (RuntimeException e) {
            return null;   // đã gửi được, chỉ không đọc được mã lô tin
        }
    }

    /** Không dấu để 1 tin chứa được 160 ký tự (có dấu chỉ 70 ký tự, dễ bị tách 2 tin). */
    static String message(String code, String purpose, int ttlSeconds) {
        if (OtpService.RETURN.equals(purpose)) {
            return "Ma xac nhan doi/tra hang Ca Phe Dac San: " + code + ". Het han sau " + Math.max(1, ttlSeconds / 60)
                    + " phut. Chi doc ma nay cho nhan vien khi ban dang doi/tra tai cua hang.";
        }
        if (OtpService.COUNTER_REGISTER.equals(purpose)) {
            return "Ma tao tai khoan thanh vien Ca Phe Dac San: " + code + ". Het han sau " + Math.max(1, ttlSeconds / 60)
                    + " phut. Chi doc ma nay cho nhan vien khi ban dang o cua hang.";
        }
        String what = OtpService.RESET_PW.equals(purpose) ? "dat lai mat khau" : "tao tai khoan";
        return "Ma xac thuc " + what + " Ca Phe Dac San: " + code
                + ". Het han sau " + Math.max(1, ttlSeconds / 60) + " phut. Khong chia se ma nay cho ai.";
    }

    private static String env(String key) {
        String v = System.getProperty(key);
        if (v == null || v.isBlank()) v = System.getenv(key);
        return v == null ? "" : v.strip();
    }
}
