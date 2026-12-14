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

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.CustomerDAO;
import dao.longdtta00178.CustomerLinkDAO;
import dao.longdtta00178.CustomerOtpDAO.VerifyResult;
import service.longdtta00178.OtpService;
import util.longdtta00178.CustomerSettings;
import util.longdtta00178.PhoneUtil;
import dao.longdtta00178.InvoiceClaimDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Khách hàng ở quầy (nhân viên, quyền CUSTOMER_LOOKUP – AuthFilter kiểm tra theo đường dẫn).
 * <pre>
 * GET  /api/khach-hang?action=lookup&amp;phone=0912345678     tra khách theo SĐT (tên + hạng)
 * GET  /api/khach-hang?action=ofInvoice&amp;invoiceId=5       khách đang gắn với đơn + còn gắn được không
 * POST /api/khach-hang action=link    invoiceId, customerId
 * POST /api/khach-hang action=claimQr invoiceId   lúc in hóa đơn: sinh QR nhận đơn (in lại = QR mới)
 *        -> {"qr":true,"url":".../hd/<token>","expiresAt":...,"png":"data:image/png;base64,..."}
 *        -> {"qr":false} khi đơn đã có khách / chưa xác nhận / quá hạn nhận: hóa đơn in không có QR
 *           kèm "needPassword":true, "loginUrl" khi khách của đơn có tài khoản tạo tại quầy, chưa đặt mật khẩu
 * 14/12 tạo tài khoản hộ khách (khách đọc mã OTP cho nhân viên nhập):
 * POST /api/khach-hang action=createOtp phone                     gửi SMS mã (mục đích COUNTER_REG)
 * POST /api/khach-hang action=create    phone, code, displayName, agreeTerms=true, promotion [, invoiceId]
 *        -> tạo tài khoản chưa có mật khẩu, có invoiceId thì gắn luôn vào đơn. Trả lookup của khách mới.
 * </pre>
 * Gắn: đơn chờ, hoặc trong customer.counter_link_minutes phút sau xác nhận. Trả lại trạng thái ofInvoice.
 * 10/12: bỏ gỡ khách, đã gắn là cố định.
 */
@WebServlet("/api/khach-hang")
public class CustomerCounterController extends BaseController {

    private final CustomerLinkDAO dao = new CustomerLinkDAO();
    private final InvoiceClaimDAO claimDao = new InvoiceClaimDAO();
    private final CustomerDAO customerDAO = new CustomerDAO();
    private final OtpService otpService = new OtpService();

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
        String action = action(request);
        if ("createOtp".equals(action)) return createOtp(request);
        if ("create".equals(action)) return create(request, userId);
        long invoiceId = requiredLong(request, "invoiceId");
        if ("claimQr".equals(action)) return claimQr(request, invoiceId);
        switch (action) {
            case "link" -> dao.link(invoiceId, requiredLong(request, "customerId"), userId);
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
        return dao.ofInvoice(invoiceId);
    }

    private Map<String, Object> claimQr(HttpServletRequest request, long invoiceId) throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        InvoiceClaimDAO.Issued issued = claimDao.issue(invoiceId);
        m.put("qr", issued != null);
        if (issued == null) {
            // Khách tạo tại quầy chưa đặt mật khẩu: hóa đơn in dòng nhắc đặt mật khẩu
            if (dao.customerNeedsPassword(invoiceId)) {
                m.put("needPassword", true);
                m.put("loginUrl", SepayConfig.baseUrl(request) + "/thanh-vien/dang-nhap.html");
            }
            return m;
        }
        String url = SepayConfig.baseUrl(request) + "/hd/" + issued.token();
        m.put("url", url);
        m.put("expiresAt", issued.expiresAt());
        m.put("png", "data:image/png;base64," + qrPng(url, 240));
        return m;
    }

    /* ================================================================ TẠO TÀI KHOẢN HỘ KHÁCH */
    private Map<String, Object> createOtp(HttpServletRequest request) throws Exception {
        String phone = requirePhone(request);
        if (customerDAO.findByPhone(phone) != null) {
            throw new ApiException(409, "SĐT " + phone + " đã có tài khoản, bấm Tìm để gắn vào đơn");
        }
        OtpService.SendResult r = otpService.send(phone, OtpService.COUNTER_REGISTER, null);
        switch (r.status()) {
            case SENT -> { }
            case WAIT -> throw new IllegalArgumentException("Vừa gửi mã, chờ " + r.waitSeconds() + " giây rồi gửi lại");
            case DAILY_LIMIT -> throw new IllegalArgumentException("SĐT này đã nhận đủ số mã cho phép hôm nay");
            case SHOP_LIMIT -> throw new IllegalArgumentException("Cửa hàng đã hết lượt gửi SMS hôm nay, báo chủ cửa hàng");
            case SEND_FAILED -> throw new IllegalArgumentException("Không gửi được SMS, thử lại sau ít phút");
            default -> throw new IllegalArgumentException("Số điện thoại không hợp lệ");
        }
        Map<String, Object> m = ok("Đã gửi mã tới " + PhoneUtil.mask(phone) + ". Khách đọc mã 6 số cho nhân viên nhập");
        m.put("waitSeconds", r.waitSeconds());
        m.put("ttlSeconds", r.ttlSeconds());
        return m;
    }

    private Map<String, Object> create(HttpServletRequest request, int userId) throws Exception {
        String phone = requirePhone(request);
        // Kiểm mọi thứ trước khi dùng mã, để nhập thiếu không làm mất mã khách vừa đọc
        if (!"true".equals(request.getParameter("agreeTerms"))) {
            throw new IllegalArgumentException("Hãy hỏi và tích \"Khách đã đồng ý điều khoản\" trước khi tạo");
        }
        String name = text(request, "displayName");
        if (name == null || name.strip().length() < 2) throw new IllegalArgumentException("Hãy nhập tên khách (ít nhất 2 ký tự)");
        name = name.strip();
        if (name.length() > 100) throw new IllegalArgumentException("Tên tối đa 100 ký tự");
        if (customerDAO.findByPhone(phone) != null) {
            throw new ApiException(409, "SĐT " + phone + " đã có tài khoản, bấm Tìm để gắn vào đơn");
        }
        String inv = text(request, "invoiceId");
        Long invoiceId = inv == null ? null : Long.parseLong(inv.strip());
        if (invoiceId != null && !Boolean.TRUE.equals(dao.ofInvoice(invoiceId).get("canLink"))) {
            throw new IllegalArgumentException("Đơn này không gắn khách được nữa, tạo tài khoản ở trang Khách hàng");
        }

        VerifyResult vr = otpService.verify(phone, OtpService.COUNTER_REGISTER, request.getParameter("code"));
        switch (vr.status()) {
            case OK -> { }
            case WRONG -> throw new IllegalArgumentException("Mã chưa đúng, còn " + vr.attemptsLeft() + " lần thử");
            case TOO_MANY_ATTEMPTS -> throw new IllegalArgumentException("Sai quá số lần, bấm gửi mã mới");
            default -> throw new IllegalArgumentException("Mã đã hết hạn hoặc chưa gửi, bấm gửi mã mới");
        }

        long customerId;
        try {
            String policy = CustomerSettings.get("customer.policy_version");
            customerId = customerDAO.registerAtCounter(phone, name, "true".equals(request.getParameter("promotion")),
                    policy == null || policy.isBlank() ? "2026-12-10" : policy.strip(), userId, vr.otpId());
        } catch (CustomerDAO.PhoneTakenException e) {
            throw new ApiException(409, "SĐT " + phone + " vừa được tạo tài khoản, bấm Tìm để gắn vào đơn");
        }
        Map<String, Object> m = dao.lookup(phone);
        m.put("ok", true);
        if (invoiceId != null) {
            try {
                dao.link(invoiceId, customerId, userId);
                m.put("linked", true);
                m.put("message", "Đã tạo tài khoản cho " + name + " và gắn vào đơn");
            } catch (IllegalArgumentException e) {
                m.put("linked", false);
                m.put("message", "Đã tạo tài khoản cho " + name + ", nhưng chưa gắn được vào đơn: " + e.getMessage());
            }
        } else {
            m.put("message", "Đã tạo tài khoản cho " + name);
        }
        return m;
    }

    private static String requirePhone(HttpServletRequest request) {
        String phone = PhoneUtil.normalize(request.getParameter("phone"));
        if (phone == null) throw new IllegalArgumentException("Số điện thoại phải gồm 10 số, bắt đầu bằng 0");
        return phone;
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
