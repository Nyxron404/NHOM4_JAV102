package controllers.longdtta00178;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dao.longdtta00178.SepayDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * SePay báo có tiền vào tài khoản -> tìm mã giao dịch (VD HD2611190002P15) trong nội dung CK
 * -> dùng lại VnpayDAO.handleResult: đúng số tiền thì tự xác nhận đơn + trừ kho.
 */
@WebServlet("/api/sepay/webhook")
public class SepayWebhookController extends HttpServlet {

    private static final Pattern TXN = Pattern.compile("HD\\d+P\\d+", Pattern.CASE_INSENSITIVE);
    private final SepayDAO dao = new SepayDAO();
    private static final DateTimeFormatter SEPAY_DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");

        // 1. Kiểm tra request đến từ SePay
        if (!SepayConfig.checkAuth(req.getHeader("Authorization"))) {
            resp.setStatus(401);
            resp.getWriter().write("{\"success\":false}");
            return;
        }

        // 2. Đọc dữ liệu giao dịch
        String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!"in".equals(str(body, "transferType"))) { ok(resp); return; }   // bỏ qua tiền ra

        if (!"in".equals(str(body, "transferType"))) { ok(resp); return; }
        Matcher m = TXN.matcher(str(body, "content"));
        if (!m.find()) { ok(resp); return; }

        try {
            String result = dao.handleWebhook(
                    m.group().toUpperCase(),
                    new BigDecimal(num(body, "transferAmount")),
                    num(body, "id"),
                    str(body, "gateway"),
                    str(body, "referenceCode"),
                    parseDate(str(body, "transactionDate")),
                    body);
            System.out.println("SePay " + m.group() + " -> " + result);
        } catch (Exception e) {
            e.printStackTrace();
            resp.setStatus(500);
            resp.getWriter().write("{\"success\":false}");
            return;
        }
        ok(resp);
    }

private static OffsetDateTime parseDate(String s) {
        try {
            return LocalDateTime.parse(s, SEPAY_DATE).atZone(SepayConfig.VIETNAM).toOffsetDateTime();
        } catch (Exception e) {
            return null;
        }
    }

    private static void ok(HttpServletResponse resp) throws IOException {
        resp.getWriter().write("{\"success\":true}");
    }

    /** Lấy giá trị chuỗi "key":"value" trong JSON phẳng */
    private static String str(String json, String k) {
        Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        return m.find() ? m.group(1) : "";
    }

    /** Lấy giá trị số "key":123 trong JSON phẳng */
    private static String num(String json, String k) {
        Matcher m = Pattern.compile("\"" + k + "\"\\s*:\\s*(\\d+)").matcher(json);
        return m.find() ? m.group(1) : "0";
    }
}