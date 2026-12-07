package controllers.quangndth08631;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

@WebServlet("/quangndth08631/ai-stock-in")
@MultipartConfig(maxFileSize = 10 * 1024 * 1024)
public class AiStockInServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.sendRedirect(req.getContextPath() + "/pages/quangndth08631/tai-anh-nhap-hang.html");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json; charset=UTF-8");

        Part imagePart = req.getPart("invoiceImage");
        if (imagePart == null || imagePart.getSize() == 0) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"success\":false,\"error\":\"Vui lòng chọn tệp ảnh phiếu nhập hàng.\"}");
            return;
        }

        String submitted = Paths.get(imagePart.getSubmittedFileName()).getFileName().toString();
        String safeName = System.currentTimeMillis() + "_" + submitted.replaceAll("[^a-zA-Z0-9._-]", "_");
        String uploadDirPath = getServletContext().getRealPath("/uploads/purchase-invoices");
        Path uploadDir = uploadDirPath != null
                ? Paths.get(uploadDirPath)
                : Paths.get(System.getProperty("java.io.tmpdir"), "purchase-invoices");
        Files.createDirectories(uploadDir);
        try (InputStream in = imagePart.getInputStream()) {
            Files.copy(in, uploadDir.resolve(safeName), StandardCopyOption.REPLACE_EXISTING);
        }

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
                               .append(", Lô: ").append(batch.isBlank() ? "N/A" : batch)
                               .append(", Rang: ").append(rDate.isBlank() ? "N/A" : rDate)
                               .append(", HSD: ").append(eDate.isBlank() ? "N/A" : eDate)
                               .append(", SL: ").append(qty)
                               .append(", Giá: ").append(price).append("]");
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }

        String supplierLabel = (supplierName != null && !supplierName.isBlank()) ? supplierName : "Chưa rõ";
        String msg = "Đã tải ảnh lên (" + safeName + ") và xác nhận " + confirmedCount
                + " dòng (NCC: " + supplierLabel + ")." + summary;

        resp.getWriter().write("{\"success\":true,\"message\":" + jsonEscape(msg) + "}");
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