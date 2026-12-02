package controllers.longdtta00178;

import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import controllers.minhpvth08530.AuthSession;
import dao.longdtta00178.SalesInvoiceDAO;
import dao.longdtta00178.SalesOrderDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import models.longdtta00178.SalesInvoice;
import dao.longdtta00178.InvoiceDetailDAO;

/**
 * API trang hóa đơn (longdtta001782).
 *
 *   GET  /api/hoa-don?action=list&keyword=&from=&to=&methodId=&status=&page=1   -> [148–152]
 *   GET  /api/hoa-don?action=methods                                            -> ô lọc thanh toán
 *   GET  /api/hoa-don?id=5                                                      -> [153] chi tiết
 *        trả {"order":{invoice,lines,payments,allocations},"extra":{...},"canCancel":true}
 *   POST /api/hoa-don  action=reprint  id                                       -> [147] trả {"reprintCount":n}
 *   POST /api/hoa-don  action=cancel   id, reason, restock(true/false), refund(true/false)
 *                                                                               -> [168 + 170/172 + 171]
 *   Đổi / trả hàng: /api/doi-tra (SalesReturnController).
 * Hủy đơn đã xác nhận cần quyền SALES_INVOICE_CANCEL (chủ cửa hàng).
 */
@WebServlet("/api/hoa-don")
public class SalesInvoiceController extends HttpServlet {

    private static final String PERM_CANCEL = "SALES_INVOICE_CANCEL";
    private final SalesInvoiceDAO dao = new SalesInvoiceDAO();
    private final SalesOrderDAO orderDao = new SalesOrderDAO();
    private final InvoiceDetailDAO detailDao = new InvoiceDetailDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        try {
            String action = req.getParameter("action");
            if ("list".equals(action)) {
                writeList(req, resp);
            } else if ("methods".equals(action)) {
                resp.getWriter().write(array(dao.findPaymentMethods()));
            } else {
                writeDetail(req, resp, Long.parseLong(req.getParameter("id")));
            }
        } catch (NumberFormatException | java.time.format.DateTimeParseException e) {
            fail(resp, 400, "Tham số không hợp lệ");
                    } catch (IllegalArgumentException e) {
            fail(resp, 400, e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi tải hóa đơn: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        try {
            String action = req.getParameter("action");
            long invoiceId = Long.parseLong(req.getParameter("id"));
            Integer userId = AuthSession.userId(req);
            if (userId == null) {
                fail(resp, 401, "Phiên đăng nhập đã hết, đăng nhập lại");
                return;
            }

            if ("reprint".equals(action)) {
                int count = dao.logReprint(invoiceId, userId);
                resp.getWriter().write("{\"reprintCount\":" + count + "}");
            } else if ("cancel".equals(action)) {
                // Chính sách 2026-12-02: đơn đã xác nhận không hủy nữa, muốn hủy thì tạo phiếu hoàn toàn bộ (/api/doi-tra)
                fail(resp, 400, "Đơn đã xác nhận không hủy được. Hãy tạo phiếu hoàn hàng toàn bộ ở mục Đổi / trả hàng");
            } else {
                fail(resp, 400, "Thao tác không hợp lệ: " + action);
            }
        } catch (NumberFormatException e) {
            fail(resp, 400, "Tham số không hợp lệ");
        } catch (IllegalArgumentException e) {      // lỗi nghiệp vụ: đơn không ở trạng thái đã xác nhận, thiếu lý do...
            fail(resp, 400, e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi xử lý hóa đơn: " + e.getMessage());
        }
    }

    /* [148–152] */
    private void writeList(HttpServletRequest req, HttpServletResponse resp) throws Exception {
        String page = req.getParameter("page");
        String methodId = blankToNull(req.getParameter("methodId"));
        Map<String, Object> result = dao.search(
                blankToNull(req.getParameter("keyword")),
                date(req.getParameter("from")),
                date(req.getParameter("to")),
                methodId == null ? null : Integer.valueOf(methodId),
                status(req.getParameter("status")),
                page == null || page.isBlank() ? 1 : Math.max(1, Integer.parseInt(page)));

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> rows = (List<Map<String, Object>>) result.remove("rows");
        String head = SalesJson.object(result);                     // {"total":..,"page":..,"pageSize":..}
        resp.getWriter().write(head.substring(0, head.length() - 1) + ",\"rows\":" + array(rows) + "}");
    }

    /* [153] */
    private void writeDetail(HttpServletRequest req, HttpServletResponse resp, long invoiceId) throws Exception {
        SalesInvoice invoice = orderDao.findInvoice(invoiceId);
        if (invoice == null) {
            fail(resp, 404, "Không tìm thấy hóa đơn");
            return;
        }
        String order = SalesJson.order(invoice, orderDao.findLines(invoiceId),
                orderDao.findPayments(invoiceId), orderDao.findAllocations(invoiceId));
                        // order + extra: dùng cho in lại hóa đơn; general + các khối: màn chi tiết 4 khối
        StringBuilder json = new StringBuilder("{\"order\":").append(order)
                .append(",\"extra\":").append(SalesJson.object(dao.findExtra(invoiceId)))
                .append(",\"canCancel\":").append(canCancel(req))
                .append(",\"general\":").append(SalesJson.object(detailDao.findGeneral(invoiceId)));
        for (Map.Entry<String, List<Map<String, Object>>> block : detailDao.findBlocks(invoiceId).entrySet()) {
            json.append(",\"").append(block.getKey()).append("\":").append(array(block.getValue()));
        }
        resp.getWriter().write(json.append('}').toString());
    }

    private static boolean canCancel(HttpServletRequest req) {
        return false;
    }

    /* ---------- Hàm phụ ---------- */

    private static String array(List<Map<String, Object>> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(SalesJson.object(list.get(i)));
        }
        return sb.append(']').toString();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Chỉ nhận yyyy-MM-dd, sai định dạng thì báo lỗi 400 */
    private static String date(String s) {
        s = blankToNull(s);
        return s == null ? null : LocalDate.parse(s).toString();
    }

    private static String status(String s) {
        s = blankToNull(s);
        if (s == null) return null;
        if (!List.of("PENDING", "PAID", "CANCELLED").contains(s)) throw new NumberFormatException();
        return s;
    }

    private static void fail(HttpServletResponse resp, int status, String message) throws IOException {
        resp.setStatus(status);
        resp.getWriter().write(SalesJson.error(message));
    }
}