package controllers.longdtta00178;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.CustomerLinkDAO;
import dao.longdtta00178.InvoiceClaimDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Khách hàng ở quầy (nhân viên, quyền CUSTOMER_LOOKUP – AuthFilter kiểm tra theo đường dẫn).
 * <pre>
 * GET  /api/khach-hang?action=lookup&amp;phone=0912345678     tra khách theo SĐT (tên + hạng)
 * GET  /api/khach-hang?action=ofInvoice&amp;invoiceId=5       khách đang gắn với đơn + còn gắn / gỡ được không
 * POST /api/khach-hang action=link    invoiceId, customerId
 * POST /api/khach-hang action=unlink  invoiceId
 * POST /api/khach-hang action=claimQr invoiceId   lúc in hóa đơn: sinh QR nhận đơn (in lại = QR mới)
 *        -> {"qr":true,"url":".../hd/<token>","expiresAt":...,"png":"data:image/png;base64,..."}
 *        -> {"qr":false} khi đơn đã có khách / chưa xác nhận / quá hạn nhận: hóa đơn in không có QR
 * </pre>
 * Gắn / gỡ: đơn chờ, hoặc trong customer.counter_link_minutes phút sau xác nhận. Trả lại trạng thái ofInvoice.
 */
@WebServlet("/api/khach-hang")
public class CustomerCounterController extends BaseController {

    private final CustomerLinkDAO dao = new CustomerLinkDAO();
    private final InvoiceClaimDAO claimDao = new InvoiceClaimDAO();

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        return switch (action(request)) {
            case "lookup" -> dao.lookup(request.getParameter("phone"));
            case "ofInvoice" -> dao.ofInvoice(requiredLong(request, "invoiceId"));
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        };
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        int userId = currentUserId(request);
        long invoiceId = requiredLong(request, "invoiceId");
        String action = action(request);
        if ("claimQr".equals(action)) return claimQr(request, invoiceId);
        switch (action) {
            case "link" -> dao.link(invoiceId, requiredLong(request, "customerId"), userId);
            case "unlink" -> dao.unlink(invoiceId, userId);
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
        return dao.ofInvoice(invoiceId);
    }

    private Map<String, Object> claimQr(HttpServletRequest request, long invoiceId) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        InvoiceClaimDAO.Issued issued = claimDao.issue(invoiceId);
        m.put("qr", issued != null);
        if (issued == null) return m;
        String url = SepayConfig.baseUrl(request) + "/hd/" + issued.token();
        m.put("url", url);
        m.put("expiresAt", issued.expiresAt());
        m.put("png", "data:image/png;base64," + qrPng(url, 240));
        return m;
    }

    /** Ảnh QR PNG (base64) để trang in hóa đơn đặt thẳng vào thẻ img. */
    static String qrPng(String content, int size) throws Exception {
        BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size,
                Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 1));
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        MatrixToImageWriter.writeToStream(matrix, "PNG", out);
        return Base64.getEncoder().encodeToString(out.toByteArray());
    }

    private static long requiredLong(HttpServletRequest request, String name) {
        String v = text(request, name);
        if (v == null) throw new IllegalArgumentException("Thiếu " + name);
        return Long.parseLong(v.strip());
    }
}
