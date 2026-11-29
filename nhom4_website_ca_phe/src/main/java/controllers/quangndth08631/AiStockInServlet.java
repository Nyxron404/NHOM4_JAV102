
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
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

@WebServlet("/quangndth08631/ai-stock-in")
@MultipartConfig(maxFileSize = 10 * 1024 * 1024)
public class AiStockInServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.getRequestDispatcher("/pages/quangndth08631/ai-nhap-hang.jsp").forward(req, resp);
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

    private void handleAiScan(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.setContentType("application/json; charset=UTF-8");

        String apiKey = System.getenv("GEMINI_API_KEY");
        if (apiKey == null || apiKey.isBlank()) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":\"Chua cau hinh bien moi truong GEMINI_API_KEY\"}");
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

        String prompt = "Doc anh phieu nhap hang ca phe va tra ve DUY NHAT mot JSON theo cau truc: "
                + "{\"supplierName\":\"...\",\"items\":[{"
                + "\"productCode\":\"...\",\"productName\":\"...\",\"variantName\":\"...\","
                + "\"batchCode\":\"...\",\"roastDate\":\"YYYY-MM-DD\",\"expiryDate\":\"YYYY-MM-DD\","
                + "\"quantity\":1,\"unitPrice\":0,\"note\":\"...\"}]}. "
                + "Khong co ngay thi de \"\", so luong toi thieu 1, don gia so nguyen.";

        String requestBody = "{"
                + "\"contents\":[{"
                + "  \"parts\":["
                + "    {\"text\":" + jsonEscape(prompt) + "},"
                + "    {\"inline_data\":{\"mime_type\":" + jsonEscape(mimeType) + ",\"data\":" + jsonEscape(base64Image) + "}}"
                + "  ]"
                + "}],"
                + "\"generationConfig\":{\"responseMimeType\":\"application/json\"}"
                + "}";

        String endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=" + apiKey;

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(endpoint))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                .build();

        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                resp.getWriter().write(response.body());
            } else {
                resp.setStatus(response.statusCode());
                resp.getWriter().write("{\"error\":\"Loi goi Gemini API\",\"detail\":" + jsonEscape(response.body()) + "}");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            resp.setStatus(HttpServletResponse.SC_INTERNAL_SERVER_ERROR);
            resp.getWriter().write("{\"error\":\"Tien trinh quet AI bi gian doan\"}");
        }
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
                        int qty = quantities != null && i < quantities.length ? Integer.parseInt(quantities[i]) : 1;
                        long price = unitPrices != null && i < unitPrices.length ? Long.parseLong(unitPrices[i]) : 0L;

                        // TODO: Goi DAO cua quangndth08631 de luu phieu nhap / lo hang vao PostgreSQL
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
        req.setAttribute("confirmMessage", "Da xac nhan " + confirmedCount
                + " dong (NCC: " + supplierLabel + ")." + summary);
        req.getRequestDispatcher("/pages/quangndth08631/ai-nhap-hang.jsp").forward(req, resp);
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
                default -> sb.append(c);
            }
        }
        sb.append("\"");
        return sb.toString();
    }
}