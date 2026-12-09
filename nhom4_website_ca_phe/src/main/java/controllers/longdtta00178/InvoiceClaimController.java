package controllers.longdtta00178;

import java.util.Map;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.InvoiceClaimDAO;
import dao.longdtta00178.InvoiceClaimDAO.ClaimStatus;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.longdtta00178.Customer;
import util.longdtta00178.CustomerSession;

/**
 * Khách nhận đơn bằng QR trên hóa đơn.
 * <pre>
 * GET  /api/thanh-vien/hoa-don?t=&lt;token&gt;          xem trước (không cần đăng nhập)
 *        state: OPEN | ALREADY_YOURS | TAKEN | EXPIRED | NOT_FOUND
 * POST /api/thanh-vien/hoa-don action=claim, t     nhận đơn vào tài khoản đang đăng nhập
 * </pre>
 * Đăng nhập / đăng ký kèm claimToken thì CustomerAuthController tự nhận đơn luôn.
 */
@WebServlet("/api/thanh-vien/hoa-don")
public class InvoiceClaimController extends BaseController {

    private final InvoiceClaimDAO dao = new InvoiceClaimDAO();

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        return dao.preview(request.getParameter("t"), CustomerSession.customerId(request));
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        if (!"claim".equals(action(request))) throw new IllegalArgumentException("Thao tác không hợp lệ");
        Customer c = CustomerAuthController.requireCustomer(request);
        return result(dao.claim(request.getParameter("t"), c.getCustomerId()));
    }

    /** Đổi kết quả nhận đơn thành JSON; lỗi thì ném ApiException với câu dễ hiểu. */
    static Map<String, Object> result(ClaimStatus s) {
        return switch (s) {
            case CLAIMED -> ok("Đã thêm hóa đơn vào tài khoản của bạn", "claim", s.name());
            case ALREADY_YOURS -> ok("Hóa đơn này đã có trong tài khoản của bạn", "claim", s.name());
            case TAKEN -> throw new ApiException(409, "Hóa đơn này đã được tài khoản khác nhận");
            case EXPIRED -> throw new ApiException(410, "Đã quá hạn nhận hóa đơn này");
            case NOT_FOUND -> throw new ApiException(404, "Mã QR không hợp lệ hoặc hóa đơn đã được in lại");
        };
    }
}
