package controllers.voucher;

import java.util.LinkedHashMap;
import java.util.Map;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.BaseController;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import service.voucher.VoucherService;

/**
 * Mã giảm giá trên màn bán hàng (quyền VOUCHER_APPLY, AuthFilter kiểm). Tên thao tác theo tài liệu nghiệp vụ.
 * <pre>
 * GET  /api/ban-hang/voucher?action=ma-ca-nhan&amp;invoiceId=        mã đang áp + mã cá nhân của khách đang gắn
 * GET  /api/ban-hang/voucher?action=xem-truoc&amp;invoiceId=&amp;code=   tiền giảm hoặc lý do không đạt (không lưu)
 * POST /api/ban-hang/voucher action=ap  invoiceId, code, replace (true = thay mã cũ)
 *                                       -> 409 khi đơn đã có mã khác và chưa xác nhận thay
 * POST /api/ban-hang/voucher action=go  invoiceId
 * </pre>
 * Xem trước voucher khi đổi / trả: /api/doi-tra?action=voucher (SalesReturnController).
 */
@WebServlet("/api/ban-hang/voucher")
public class VoucherPosController extends BaseController {

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        long invoiceId = Long.parseLong(request.getParameter("invoiceId"));
        String action = text(request, "action");
        switch (action == null ? "ma-ca-nhan" : action) {
            case "ma-ca-nhan" -> {
                return Tx.run(con -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("current", VoucherService.invoiceVoucher(con, invoiceId));
                    m.put("codes", VoucherService.codesForInvoice(con, invoiceId));
                    return m;
                }, true);
            }
            case "xem-truoc" -> {
                String code = text(request, "code");
                try {
                    Map<String, Object> r = Tx.run(con -> VoucherService.preview(con, invoiceId, code), true);
                    r.put("ok", true);
                    r.put("eligible", true);
                    return r;
                } catch (IllegalArgumentException e) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("ok", true);
                    m.put("eligible", false);
                    m.put("reason", e.getMessage());
                    return m;
                }
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ: " + action);
        }
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        long invoiceId = Long.parseLong(request.getParameter("invoiceId"));
        switch (action(request)) {
            case "ap" -> {
                String code = text(request, "code");
                boolean replace = "true".equals(request.getParameter("replace"));
                try {
                    Map<String, Object> r = Tx.run(con -> VoucherService.apply(con, invoiceId, code, replace));
                    r.put("ok", true);
                    r.put("message", "Đã áp mã " + r.get("code"));
                    return r;
                } catch (VoucherService.NeedReplace e) {
                    throw new ApiException(409, e.getMessage());
                }
            }
            case "go" -> {
                Tx.run(con -> { VoucherService.remove(con, invoiceId); return null; });
                return ok("Đã gỡ mã giảm giá");
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
    }
}
