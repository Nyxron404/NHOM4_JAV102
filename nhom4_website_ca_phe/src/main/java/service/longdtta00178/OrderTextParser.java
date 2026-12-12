package service.longdtta00178;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.logging.Level;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 12/12 Đọc tin nhắn đặt hàng của khách (Zalo, SMS, gõ ở trang thành viên) thành giỏ hàng NHÁP.
 * <p>
 * Giỏ nháp luôn để người (khách hoặc nhân viên) xem lại rồi mới đặt giữ, không tự tạo đơn.
 * Có 2 cách đọc:
 * <ol>
 *   <li>AI (Ollama, cùng cấu hình với Quét ảnh AI của Minh: OLLAMA_URL, OLLAMA_TEXT_MODEL hoặc OLLAMA_MODEL, OLLAMA_KEY)
 *       chỉ được chọn trong danh mục đang bán, kết quả được kiểm lại theo danh mục.</li>
 *   <li>Đối chiếu tên (luôn có, dùng khi chưa cấu hình AI hoặc AI lỗi): tìm tên sản phẩm trong tin,
 *       đoán dạng (nguyên hạt / xay mịn / vừa / thô), khối lượng và số túi.</li>
 * </ol>
 * Giờ lấy hàng, SĐT luôn đọc bằng quy tắc (chiều nay, sáng mai, 17h, 0912345678...).
 */
public final class OrderTextParser {

    private static final Logger LOG = Logger.getLogger(OrderTextParser.class.getName());
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final DateTimeFormatter LOCAL = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm");
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(10)).build();
    public static final int MAX_TEXT = 1000;

    private OrderTextParser() {}

    /**
     * @param catalog mỗi phần tử: variantId, weightG, productName, variantName, grindName, wholeBean, price, qty
     * @return items [{variantId, weightG, qty, label}], pickup (yyyy-MM-ddTHH:mm giờ VN) | null, phone | null,
     *         engine AI | MATCH, notFound (đoạn tin không khớp sản phẩm nào)
     */
    public static Map<String, Object> parse(String text, List<Map<String, Object>> catalog) {
        if (text == null || text.isBlank()) throw new IllegalArgumentException("Nhập nội dung tin nhắn");
        String raw = text.strip();
        if (raw.length() > MAX_TEXT) throw new IllegalArgumentException("Tin nhắn tối đa " + MAX_TEXT + " ký tự");

        Map<String, Object> result = new LinkedHashMap<>();
        List<Map<String, Object>> items = null;
        String engine = "MATCH";
        if (aiConfigured()) {
            try {
                items = parseWithAi(raw, catalog);
                if (!items.isEmpty()) engine = "AI";
            } catch (Exception e) {
                LOG.log(Level.WARNING, "Đọc tin bằng AI lỗi, chuyển sang đối chiếu tên: " + e.getMessage());
            }
        }
        List<String> notFound = new ArrayList<>();
        if (items == null || items.isEmpty()) items = parseByMatch(raw, catalog, notFound);
        result.put("items", items);
        result.put("pickup", pickup(raw));
        result.put("phone", phone(raw));
        result.put("engine", engine);
        result.put("notFound", notFound);
        return result;
    }

    /* ================================================================ ĐỐI CHIẾU TÊN */

    static List<Map<String, Object>> parseByMatch(String raw, List<Map<String, Object>> catalog, List<String> notFound) {
        Map<String, Map<String, Object>> picked = new LinkedHashMap<>();
        for (String segment : normalize(raw).split("[\\n,;+]|\\bva\\b|\\bvoi\\b|\\bthem\\b")) {
            String seg = segment.strip();
            if (seg.length() < 3) continue;
            Map<String, Object> best = null;
            int bestScore = 0;
            for (Map<String, Object> c : catalog) {
                int score = score(seg, c);
                if (score > bestScore) { bestScore = score; best = c; }
            }
            if (best == null) {
                if (seg.matches(".*[a-z]{3,}.*") && !seg.matches(".*\\b(lay|ghe|den|chieu|sang|toi|mai|nay|gio|ship|giu|nhe|a|em|anh|chi|shop|oi)\\b.*")) {
                    notFound.add(seg);
                }
                continue;
            }
            int qty = quantity(seg);
            String key = best.get("variantId") + ":" + best.get("weightG");
            Map<String, Object> it = picked.get(key);
            if (it == null) picked.put(key, item(best, qty));
            else it.put("qty", (Integer) it.get("qty") + qty);
        }
        return new ArrayList<>(picked.values());
    }

    /** Điểm khớp 1 đoạn tin với 1 dòng danh mục: phải có tên sản phẩm; cộng điểm khi đúng dạng, đúng khối lượng. */
    private static int score(String seg, Map<String, Object> c) {
        String product = core(normalize(String.valueOf(c.get("productName"))));
        if (product.isEmpty() || !containsWords(seg, product)) return 0;
        int score = 10 + product.length();
        boolean whole = Boolean.TRUE.equals(c.get("wholeBean"));
        String grind = normalize(String.valueOf(c.get("grindName")));
        String want = wantedForm(seg);
        if (want != null) {
            if (want.equals("whole") == whole && (whole || grind.contains(want))) score += 5;
            else if (want.equals("ground") && !whole) score += 3;
            else score -= 4;
        } else if (!whole && grind.contains("vua")) {
            score += 1;                                                  // không nói gì: ưu tiên xay vừa (pha phin)
        }
        Integer w = weight(seg);
        Object cw = c.get("weightG");
        if (w != null && cw != null) score += w.equals(((Number) cw).intValue()) ? 4 : -2;
        return score;
    }

    private static String wantedForm(String seg) {
        if (seg.matches(".*\\b(nguyen hat|hat nguyen|nguyen trai|hat)\\b.*")) return "whole";
        if (seg.matches(".*\\b(xay min|min|espresso|may pha)\\b.*")) return "min";
        if (seg.matches(".*\\b(xay tho|tho|cold brew|french press|ngam lanh)\\b.*")) return "tho";
        if (seg.matches(".*\\b(xay vua|vua|phin)\\b.*")) return "vua";
        if (seg.matches(".*\\b(xay|bot)\\b.*")) return "ground";
        return null;
    }

    private static final Pattern WEIGHT = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kg|ky|ki|g|gr|gram|lang)\\b");

    private static Integer weight(String seg) {
        Matcher m = WEIGHT.matcher(seg);
        if (!m.find()) return null;
        double n = Double.parseDouble(m.group(1).replace(',', '.'));
        return switch (m.group(2)) {
            case "kg", "ky", "ki" -> (int) Math.round(n * 1000);
            case "lang" -> (int) Math.round(n * 100);
            default -> (int) Math.round(n);
        };
    }

    private static final Pattern QTY = Pattern.compile("(?:\\bx\\s*(\\d{1,2})\\b)|(?:\\b(\\d{1,2})\\s*(goi|tui|bich|hop|bao|cai|x)\\b)");
    private static final Map<String, Integer> WORDS = Map.of("mot", 1, "hai", 2, "ba", 3, "bon", 4, "nam", 5,
            "sau", 6, "bay", 7, "tam", 8, "chin", 9, "muoi", 10);

    private static int quantity(String seg) {
        String noWeight = WEIGHT.matcher(seg).replaceAll(" ");
        Matcher m = QTY.matcher(noWeight);
        if (m.find()) {
            int n = Integer.parseInt(m.group(1) != null ? m.group(1) : m.group(2));
            return Math.max(1, Math.min(20, n));
        }
        Matcher w = Pattern.compile("\\b(mot|hai|ba|bon|nam|sau|bay|tam|chin|muoi)\\s+(goi|tui|bich|hop|bao)\\b").matcher(noWeight);
        if (w.find()) return WORDS.get(w.group(1));
        Matcher lead = Pattern.compile("^(\\d{1,2})\\s+\\D").matcher(noWeight);
        if (lead.find()) return Math.max(1, Math.min(20, Integer.parseInt(lead.group(1))));
        return 1;
    }

    /* ================================================================ GIỜ LẤY, SĐT */

    static String pickup(String raw) {
        String s = normalize(raw);
        LocalDateTime now = LocalDateTime.now(VN);
        LocalDate day = now.toLocalDate();
        boolean tomorrow = s.matches(".*\\b(mai|ngay mai)\\b.*");
        if (tomorrow) day = day.plusDays(1);
        LocalTime time = null;
        Matcher m = Pattern.compile("\\b(\\d{1,2})\\s*(?:h|gio|:)\\s*(\\d{2})?\\b").matcher(s);
        if (m.find()) {
            int h = Integer.parseInt(m.group(1));
            int min = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
            if (h <= 23 && min <= 59) {
                if (h < 12 && s.matches(".*\\b(chieu|toi)\\b.*")) h += 12;
                time = LocalTime.of(h, min);
            }
        }
        if (time == null) {
            if (s.matches(".*\\bsang\\b.*")) time = LocalTime.of(9, 0);
            else if (s.matches(".*\\btrua\\b.*")) time = LocalTime.of(12, 0);
            else if (s.matches(".*\\bchieu\\b.*")) time = LocalTime.of(17, 0);
            else if (s.matches(".*\\btoi\\b.*")) time = LocalTime.of(19, 30);
            else if (tomorrow) time = LocalTime.of(9, 0);
        }
        if (time == null) return null;
        LocalDateTime at = LocalDateTime.of(day, time);
        if (!at.isAfter(now)) return null;
        return at.format(LOCAL);
    }

    static String phone(String raw) {
        Matcher m = Pattern.compile("(?:\\+84|84|0)[\\s.]?(\\d[\\s.]?){8}\\d").matcher(raw);
        if (!m.find()) return null;
        return util.longdtta00178.PhoneUtil.normalize(m.group());
    }

    /* ================================================================ AI (Ollama) */

    private static boolean aiConfigured() {
        return config("OLLAMA_URL") != null && !"off".equalsIgnoreCase(config("ORDER_AI"));
    }

    private static List<Map<String, Object>> parseWithAi(String raw, List<Map<String, Object>> catalog) throws Exception {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < catalog.size(); i++) {
            Map<String, Object> c = catalog.get(i);
            list.append(i + 1).append(". ").append(c.get("productName")).append(" | ").append(c.get("grindName"))
                    .append(" | ").append(c.get("weightG")).append("g\n");
        }
        String prompt = """
                Bạn là nhân viên cửa hàng cà phê. Đọc tin nhắn đặt hàng của khách và chọn sản phẩm CHỈ trong danh sách.
                Danh sách (số thứ tự. tên | dạng | khối lượng):
                %s
                Tin nhắn của khách:
                \"\"\"%s\"\"\"
                Trả về DUY NHẤT 1 đối tượng JSON: {"items":[{"no":<số thứ tự trong danh sách>,"qty":<số túi>}]}
                Không đoán sản phẩm không có trong tin. Không chắc dạng xay thì chọn dòng "Xay vừa" nếu có.
                """.formatted(list, raw.replace("\"\"\"", "\""));
        String base = config("OLLAMA_URL").split("[,;\\r\\n]+")[0].trim().replaceAll("/+$", "");
        String model = config("OLLAMA_TEXT_MODEL");
        if (model == null) model = config("OLLAMA_MODEL");
        if (model == null) model = "qwen2.5vl:3b";
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("stream", false);
        body.addProperty("format", "json");
        JsonObject options = new JsonObject();
        options.addProperty("temperature", 0);
        body.add("options", options);
        JsonArray messages = new JsonArray();
        JsonObject msg = new JsonObject();
        msg.addProperty("role", "user");
        msg.addProperty("content", prompt);
        messages.add(msg);
        body.add("messages", messages);
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base + "/api/chat"))
                .timeout(Duration.ofSeconds(60)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString(), StandardCharsets.UTF_8));
        String key = config("OLLAMA_KEY");
        if (key != null) b.header("X-Api-Key", key);
        HttpResponse<String> resp = CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (resp.statusCode() / 100 != 2) throw new IllegalStateException("HTTP " + resp.statusCode());
        String content = JsonParser.parseString(resp.body()).getAsJsonObject()
                .getAsJsonObject("message").get("content").getAsString();
        JsonElement parsed = JsonParser.parseString(content);
        List<Map<String, Object>> items = new ArrayList<>();
        if (!parsed.isJsonObject() || !parsed.getAsJsonObject().has("items")) return items;
        Map<Integer, Map<String, Object>> byNo = new LinkedHashMap<>();
        for (JsonElement e : parsed.getAsJsonObject().getAsJsonArray("items")) {
            if (!e.isJsonObject()) continue;
            JsonObject o = e.getAsJsonObject();
            if (!o.has("no")) continue;
            int no = o.get("no").getAsInt();
            if (no < 1 || no > catalog.size()) continue;                       // ngoài danh mục: bỏ
            int qty = o.has("qty") ? Math.max(1, Math.min(20, o.get("qty").getAsInt())) : 1;
            Map<String, Object> it = byNo.get(no);
            if (it == null) byNo.put(no, item(catalog.get(no - 1), qty));
            else it.put("qty", (Integer) it.get("qty") + qty);
        }
        items.addAll(byNo.values());
        return items;
    }

    /* ================================================================ TIỆN ÍCH */

    private static Map<String, Object> item(Map<String, Object> c, int qty) {
        Map<String, Object> it = new LinkedHashMap<>();
        it.put("variantId", c.get("variantId"));
        it.put("weightG", c.get("weightG"));
        it.put("qty", qty);
        it.put("label", c.get("productName") + " · " + c.get("grindName") + " · " + c.get("weightG") + "g");
        it.put("price", c.get("price"));
        it.put("available", c.get("qty"));
        return it;
    }

    /** chữ thường, bỏ dấu, đ -> d, gộp khoảng trắng */
    static String normalize(String s) {
        String n = Normalizer.normalize(s.toLowerCase(), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replace('đ', 'd');
        return n.replaceAll("[^a-z0-9.,;+:\\n ]", " ").replaceAll("[ \\t]+", " ").strip();
    }

    /** "ca phe cau dat" -> "cau dat" */
    private static String core(String product) {
        return product.replaceFirst("^(ca phe|cafe|coffee)\\s+", "").strip();
    }

    private static boolean containsWords(String seg, String words) {
        return Pattern.compile("\\b" + Pattern.quote(words) + "\\b").matcher(seg).find();
    }

    private static String config(String name) {
        String v = System.getProperty(name);
        if (v == null || v.isBlank()) v = System.getenv(name);
        if (v == null || v.isBlank()) v = FILE_CONFIG.getProperty(name);
        return v == null || v.isBlank() ? null : v.trim();
    }

    private static final Properties FILE_CONFIG = new Properties();
    static {
        try (InputStream in = OrderTextParser.class.getClassLoader().getResourceAsStream("ai.properties")) {
            if (in != null) FILE_CONFIG.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (Exception ignored) {
            // không có file cấu hình: chỉ dùng đối chiếu tên
        }
    }
}
