package controllers.quangndth08631;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;

/**
 * Quet anh phieu nhap / hoa don bang AI.
 * Uu tien Ollama (bien moi truong OLLAMA_URL, tuy chon OLLAMA_MODEL, OLLAMA_KEY).
 * Neu Ollama khong cau hinh hoac loi thi du phong sang Gemini (bien moi truong GEMINI_API_KEY).
 * Backend tra nguyen JSON cua model; frontend tu doc message.content (Ollama) hoac candidates (Gemini).
 */
@WebServlet("/quangndth08631/ai-stock-in")
@MultipartConfig(maxFileSize = 10 * 1024 * 1024)
public class AiStockInServlet extends HttpServlet {

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        // Trang la file .html tinh (khong phai JSP) nen forward thang toi file nay
        req.getRequestDispatcher("/pages/quangndth08631/tai-anh-nhap-hang.html").forward(req, resp);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        String action = req.getParameter("action");
        if ("confirm".equals(action)) {
            handleConfirmStockIn(req, resp);
            return;
        }
        handleAiScan(req, resp);
    }

    private static String env(String name) {
        String v = System.getenv(name);
        return (v == null || v.isBlank()) ? null : v.trim();
    }

    private void handleAiScan(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.setContentType("application/json; charset=UTF-8");
        resp.setCharacterEncoding("UTF-8");

        String ollamaUrl = env("OLLAMA_URL");
        String geminiKey = env("GEMINI_API_KEY");
        if (ollamaUrl == null && geminiKey == null) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":\"Chua cau hinh OLLAMA_URL hoac GEMINI_API_KEY\"}");
            return;
        }

        Part imagePart = req.getPart("image");
        if (imagePart == null || imagePart.getSize() == 0) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":\"Vui long chon hoac chup anh phieu nhap hang\"}");
            return;
        }

        String mimeType = imagePart.getContentType() != null ? imagePart.getContentType() : "image/jpeg";
        byte[] imageBytes = readAllBytes(imagePart.getInputStream());
        String base64Image = Base64.getEncoder().encodeToString(imageBytes);

        String prompt = "Read this Vietnamese purchase receipt or sales invoice image (photo may be tilted). "
                + "Return ONLY one JSON object with exactly this structure: "
                + "{\"supplierName\":\"...\",\"items\":[{"
                + "\"productCode\":\"...\",\"productName\":\"...\",\"variantName\":\"...\","
                + "\"batchCode\":\"...\",\"roastDate\":\"YYYY-MM-DD\",\"expiryDate\":\"YYYY-MM-DD\","
                + "\"quantity\":1,\"unitPrice\":0,\"note\":\"...\"}]}. "
                + "supplierName = shop/company name printed at the top of the invoice. "
                + "One item per table row: productName = item name, quantity = the quantity column, "
                + "unitPrice = unit price column as plain integer without dots or commas (34,000 -> 34000). "
                + "Copy Vietnamese text exactly with diacritics. "
                + "If a field is not visible use empty string \"\" (dates) or 0 (numbers); quantity minimum 1.";

        String lastError = null;

        // 1) Ollama (may tinh phu qua tunnel)
        if (ollamaUrl != null) {
            try {
                String result = callOllama(ollamaUrl, prompt, base64Image);
                resp.getWriter().write(result);
                return;
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                lastError = "Ollama: " + e.getMessage();
                log("AiStockIn: goi Ollama loi: " + e);
            }
        }

        // 2) Gemini (du phong)
        if (geminiKey != null) {
            try {
                String result = callGemini(geminiKey, prompt, mimeType, base64Image);
                resp.getWriter().write(result);
                return;
            } catch (Exception e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                lastError = (lastError == null ? "" : lastError + " | ") + "Gemini: " + e.getMessage();
                log("AiStockIn: goi Gemini loi: " + e);
            }
        }

        resp.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
        resp.getWriter().write("{\"error\":\"May AI dang tat hoac khong ket noi duoc. Ban co the nhap tay.\",\"detail\":"
                + jsonEscape(lastError) + "}");
    }

    private String callOllama(String baseUrl, String prompt, String base64Image) throws IOException, InterruptedException {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String model = env("OLLAMA_MODEL");
        if (model == null) model = "qwen2.5vl:3b";
        String key = env("OLLAMA_KEY");

        String body = "{"
                + "\"model\":" + jsonEscape(model) + ","
                + "\"stream\":false,"
                + "\"format\":\"json\","
                + "\"keep_alive\":\"30m\","
                + "\"options\":{\"temperature\":0},"
                + "\"messages\":[{"
                + "\"role\":\"user\","
                + "\"content\":" + jsonEscape(prompt) + ","
                + "\"images\":[" + jsonEscape(base64Image) + "]"
                + "}]}";

        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(base + "/api/chat"))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json");
        if (key != null) b.header("X-Api-Key", key);

        HttpResponse<String> response = CLIENT.send(
                b.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode());
        }
        return response.body();
    }

    private String callGemini(String apiKey, String prompt, String mimeType, String base64Image) throws IOException, InterruptedException {
        String model = env("GEMINI_MODEL");
        if (model == null) model = "gemini-2.5-flash";

        String body = "{"
                + "\"contents\":[{"
                + "  \"parts\":["
                + "    {\"text\":" + jsonEscape(prompt) + "},"
                + "    {\"inline_data\":{\"mime_type\":" + jsonEscape(mimeType) + ",\"data\":" + jsonEscape(base64Image) + "}}"
                + "  ]"
                + "}],"
                + "\"generationConfig\":{\"responseMimeType\":\"application/json\"}"
                + "}";

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent"))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response = CLIENT.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode());
        }
        return response.body();
    }

    private void handleConfirmStockIn(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        String supplierName = req.getParameter("supplierName");
        String[] checkedIndexes = req.getParameterValues("selectedRow");
        String[] productNames = req.getParameterValues("productName");
        String[] variantNames = req.getParameterValues("variantName");
        String[] batchCodes = req.getParameterValues("batchCode");
        String[] roastDates = req.getParameterValues("roastDate");
        String[] expiryDates = req.getParameterValues("expiryDate");
        String[] quantities = req.getParameterValues("quantity");
        String[] unitPrices = req.getParameterValues("unitPrice");

        StringBuilder summary = new StringBuilder();
        int confirmedCount = 0;

        if (checkedIndexes != null && productNames != null) {
            for (String idxStr : checkedIndexes) {
                try {
                    int i = Integer.parseInt(idxStr);
                    if (i >= 0 && i < productNames.length) {
                        String pName = productNames[i];
                        String vName = variantNames != null && i < variantNames.length ? variantNames[i] : "";
                        String batch = batchCodes != null && i < batchCodes.length ? batchCodes[i] : "";
                        String rDate = roastDates != null && i < roastDates.length ? roastDates[i] : "";
                        String eDate = expiryDates != null && i < expiryDates.length ? expiryDates[i] : "";
                        int qty = quantities != null && i < quantities.length ? Integer.parseInt(quantities[i].trim()) : 1;
                        long price = unitPrices != null && i < unitPrices.length ? Long.parseLong(unitPrices[i].trim()) : 0L;

                        confirmedCount++;
                        summary.append(" [").append(pName)
                               .append(vName.isBlank() ? "" : " - " + vName)
                               .append(", Lo: ").append(batch.isBlank() ? "N/A" : batch)
                               .append(", Rang: ").append(rDate.isBlank() ? "N/A" : rDate)
                               .append(", HSD: ").append(eDate.isBlank() ? "N/A" : eDate)
                               .append(", SL: ").append(qty)
                               .append(", Gia: ").append(price).append("]");
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }

        String supplierLabel = (supplierName != null && !supplierName.isBlank()) ? supplierName : "Chua ro";
        String message = "Da xac nhan " + confirmedCount + " dong (NCC: " + supplierLabel + ")." + summary;
        // Trang la HTML tinh nen truyen thong bao qua query string
        resp.sendRedirect(req.getRequestURI() + "?msg=" + URLEncoder.encode(message, StandardCharsets.UTF_8));
    }

    private byte[] readAllBytes(InputStream in) throws IOException {
        try (InputStream input = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = input.read(buffer)) != -1) {
                out.write(buffer, 0, len);
            }
            return out.toByteArray();
        }
    }

    private String jsonEscape(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append("\"");
        return sb.toString();
    }
}
