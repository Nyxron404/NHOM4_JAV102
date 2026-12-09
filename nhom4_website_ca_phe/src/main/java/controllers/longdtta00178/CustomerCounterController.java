package controllers.longdtta00178;

import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.CustomerLinkDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Khách hàng ở quầy (nhân viên, quyền CUSTOMER_LOOKUP – AuthFilter kiểm tra theo đường dẫn).
 * <pre>
 * GET  /api/khach-hang?action=lookup&amp;phone=0912345678     tra khách theo SĐT (tên + hạng)
 * GET  /api/khach-hang?action=ofInvoice&amp;invoiceId=5       khách đang gắn với đơn + còn gắn / gỡ được không
 * POST /api/khach-hang action=link    invoiceId, customerId
 * POST /api/khach-hang action=unlink  invoiceId
 * </pre>
 * Gắn / gỡ: đơn chờ, hoặc trong customer.counter_link_minutes phút sau xác nhận. Trả lại trạng thái ofInvoice.
 */
@WebServlet("/api/khach-hang")
public class CustomerCounterController extends BaseController {

    private final CustomerLinkDAO dao = new CustomerLinkDAO();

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
        switch (action(request)) {
            case "link" -> dao.link(invoiceId, requiredLong(request, "customerId"), userId);
            case "unlink" -> dao.unlink(invoiceId, userId);
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
        return dao.ofInvoice(invoiceId);
    }

    private static long requiredLong(HttpServletRequest request, String name) {
        String v = text(request, name);
        if (v == null) throw new IllegalArgumentException("Thiếu " + name);
        return Long.parseLong(v.strip());
    }
}
