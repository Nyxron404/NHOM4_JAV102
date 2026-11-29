package controllers.longdtta00178;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import dao.longdtta00178.VnpayDAO;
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
    private final VnpayDAO dao = new VnpayDAO();

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");

        // 1. Kiểm tra request đến từ SePay
        String key = VnpayConfig.sepayApiKey();
        String auth = req.getHeader("Authorization");
        if (key.isEmpty() || auth == null || !auth.trim().equals("Apikey " + key)) {
            resp.setStatus(401);
            resp.getWriter().write("{\"success\":false}");
            return;
        }

        // 2. Đọc dữ liệu giao dịch
        String body = new String(req.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!"in".equals(str(body, "transferType"))) { ok(resp); return; }   // bỏ qua tiền ra

        Matcher m = TXN.matcher(str(body, "content"));
        if (!m.find()) { ok(resp); return; }   // CK không có mã đơn -> nhân viên tự đối chiếu

        // 3. Đổi sang dạng tham số VNPay để dùng lại handleResult
        Map<String, String> p = new LinkedHashMap<>();
        p.put("vnp_TxnRef", m.group().toUpperCase());
        p.put("vnp_Amount", num(body, "transferAmount") + "00");                   // handleResult so sánh x100
        p.put("vnp_ResponseCode", "00");
        p.put("vnp_TransactionStatus", "00");
        p.put("vnp_TransactionNo", num(body, "id"));
        p.put("vnp_BankCode", str(body, "gateway"));
        p.put("vnp_PayDate", str(body, "transactionDate").replaceAll("\\D", "")); // yyyyMMddHHmmss

        try {
            String code = dao.handleResult(p, "IPN", true, body);
            System.out.println("SePay " + p.get("vnp_TxnRef") + " -> " + code);   // 04 = sai số tiền, đơn vẫn chờ
        } catch (Exception e) {
            e.printStackTrace();
            resp.setStatus(500);
            resp.getWriter().write("{\"success\":false}");
            return;
        }
        ok(resp);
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