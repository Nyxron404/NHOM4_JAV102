package controllers.longdtta00178;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import dao.longdtta00178.SepayDAO;
import dao.longdtta00178.SalesOrderDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import models.longdtta00178.SalesInvoice;
import dao.longdtta00178.SalesLotDAO;
// import dao.longdtta00178.ReservationDAO;   // đặt giữ đơn: tạm tắt 12/12

/**
 * API đơn đang lập ở màn bán hàng.
 *
 *   GET  /api/ban-hang/don?id=5                          -> xem đơn
 *   POST /api/ban-hang/don  action=create                -> [130] tạo đơn mới
 *   POST /api/ban-hang/don  action=updateQty   invoiceId, lineId, quantity                  -> [132.2]
 *   POST /api/ban-hang/don  action=removeLine  invoiceId, lineId                            -> [134]
 *   POST /api/ban-hang/don  action=counterGrind invoiceId, lineId, grindSizeId (trống = bỏ)  -> 12/12 xay tại quầy
 *   POST /api/ban-hang/don  action=confirm     invoiceId, cashGiven (tiền khách đưa)        -> [138 + 140 + 142]
 *   POST /api/ban-hang/don  action=cancel      invoiceId, reason                            -> [135]
 *   POST /api/ban-hang/don  action=printLog    invoiceId                                    -> [145] ghi lần xuất hóa đơn
 *   GET  /api/ban-hang/don?action=overview                -> chỉ số trong ngày + thông tin in hóa đơn
 *   GET  /api/ban-hang/don?action=reservations            -> 12/12 danh sách đơn giữ hàng
 *   POST /api/ban-hang/don  action=reserve     invoiceId, name, phone, until (yyyy-MM-ddTHH:mm giờ VN), note
 *   POST /api/ban-hang/don  action=unreserve   invoiceId   -> khách đến lấy, thành đơn chờ thường
 *   POST /api/ban-hang/don  action=parseMessage text      -> 12/12 đọc tin khách (Zalo / SMS) thành giỏ nháp, không tạo đơn
 *   POST /api/ban-hang/don  action=addItems    invoiceId, items=biếnThể:khốiLượng:sốTúi,...  -> tự chọn lô như POS
 *
 * Mọi lệnh thành công đều trả lại toàn bộ đơn: {"invoice":{...},"lines":[...]} để JS vẽ lại.
 * Lỗi: {"error":"..."} với mã 400 (lỗi nghiệp vụ / tham số), 404 (không có đơn), 500 (lỗi DB).
 */
@WebServlet("/api/ban-hang/don")
public class SalesOrderController extends HttpServlet {

    private final SalesOrderDAO dao = new SalesOrderDAO();
    private final SepayDAO sepayDao = new SepayDAO();
        private final SalesLotDAO lotDao = new SalesLotDAO();
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        try {
            if ("overview".equals(req.getParameter("action"))) {
                resp.getWriter().write(SalesJson.object(dao.findOverview()));
                return;
            }
            /* TẠM TẮT 12/12: đặt giữ đơn lưu code để phát triển sau (bỏ comment để bật lại)
            if ("reservations".equals(req.getParameter("action"))) {         // 12/12 đơn giữ hàng
                resp.getWriter().write(SalesJson.list(dao.listReservations()));
                return;
            }
            */
                        if ("paymentStatus".equals(req.getParameter("action"))) {
                long paymentId = Long.parseLong(req.getParameter("paymentId"));
                resp.getWriter().write(SalesJson.object(sepayDao.findPaymentStatus(paymentId)));
                return;
            }
            long invoiceId = Long.parseLong(req.getParameter("id"));
            writeOrder(resp, invoiceId);
        } catch (NumberFormatException e) {
            fail(resp, 400, "Thiếu hoặc sai mã đơn");
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi tải đơn: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        try {
            String action = req.getParameter("action");
            long invoiceId;
            String warning = null;

                        if ("create".equals(action)) {
                invoiceId = dao.createInvoice(currentUserId(req));
            /* TẠM TẮT 12/12: đặt giữ đơn lưu code để phát triển sau (bỏ comment để bật lại)
            } else if ("parseMessage".equals(action)) {      // 12/12 dán tin khách
                java.util.List<Map<String, Object>> catalog = new ReservationDAO().catalog();
                Map<String, Object> parsed = service.longdtta00178.OrderTextParser.parse(req.getParameter("text"), catalog);
                resp.getWriter().write(new com.google.gson.Gson().toJson(parsed));
                return;
            */
            } else if ("sepayCreate".equals(action)) {
                createSepayPayment(resp, Long.parseLong(req.getParameter("invoiceId")));
                return;                                      // trả thông tin QR, không trả đơn
            } else {
                invoiceId = Long.parseLong(req.getParameter("invoiceId"));
                                if ("addLot".equals(action)) {
                    // Thêm 1 túi theo lô: lotId (chọn ở ô thả xuống) hoặc lotCode (quét / gõ mã lô)
                    String lotId = req.getParameter("lotId");
                    // 08/12: chỉ link QR CÓ CHỮ KÝ đúng mới tính là "quét" (được bán vượt tồn). Link QR thiếu / sai
                    // chữ ký -> từ chối. Gõ mã lô (không phải link) = gõ tay, không được vượt tồn
                    String raw = req.getParameter("lotCode");
                    boolean qrLink = service.LotQrService.isQrLink(raw);
                    String code = qrLink ? service.LotQrService.verifiedCode(raw)
                            : service.LotQrService.extractLotCode(raw);
                    SalesLotDAO.AddResult r = lotDao.addLot(invoiceId,
                            lotId == null || lotId.isBlank() ? null : Long.valueOf(lotId),
                            code,
                            qrLink,
                            "true".equals(req.getParameter("overConfirmed")));
                    warning = r.warning();
                } else if ("updateLotQty".equals(action)) {
                    lotDao.updateLotQty(invoiceId,
                            Long.parseLong(req.getParameter("lineId")),
                            Long.parseLong(req.getParameter("lotId")),
                            Integer.parseInt(req.getParameter("quantity")));
                } else if ("counterGrind".equals(action)) {     // 12/12 xay tại quầy
                    String g = req.getParameter("grindSizeId");
                    lotDao.setCounterGrind(invoiceId, Long.parseLong(req.getParameter("lineId")),
                            g == null || g.isBlank() ? null : Integer.valueOf(g));
                /* TẠM TẮT 12/12: đặt giữ đơn lưu code để phát triển sau (bỏ comment để bật lại)
                } else if ("reserve".equals(action)) {           // 12/12 giữ hàng cho khách
                    dao.reserve(invoiceId, req.getParameter("name"), req.getParameter("phone"),
                            req.getParameter("until"), req.getParameter("note"), "COUNTER", currentUserId(req));
                } else if ("addItems".equals(action)) {          // 12/12 thêm hàng từ tin khách
                    ReservationDAO rd = new ReservationDAO();
                    rd.addItems(invoiceId, ReservationDAO.parseItems(req.getParameter("items")));
                } else if ("unreserve".equals(action)) {
                    dao.unreserve(invoiceId, currentUserId(req));
                */
                } else if ("removeLine".equals(action)) {
                    lotDao.removeLine(invoiceId, Long.parseLong(req.getParameter("lineId")));
                } else if ("confirm".equals(action)) {
                    dao.confirmOrder(invoiceId, currentUserId(req), toMoney(req.getParameter("cashGiven")));
                } else if ("cancel".equals(action)) {
                    dao.cancelPendingOrder(invoiceId, currentUserId(req), req.getParameter("reason"));
                } else if ("printLog".equals(action)) {
                    dao.logExportInvoice(invoiceId, currentUserId(req));
                } else {
                    fail(resp, 400, "Thao tác không hợp lệ: " + action);
                    return;
                }
            }
                        writeOrder(resp, invoiceId, warning);

        } catch (SalesLotDAO.OverStockException e) {   // quét lô vượt tồn: hỏi người bán có bán tiếp không
            resp.setStatus(409);
            resp.getWriter().write("{\"needConfirm\":true," + SalesJson.error(e.getMessage()).substring(1));
        } catch (NumberFormatException e) {
            fail(resp, 400, "Tham số không hợp lệ");
        } catch (IllegalArgumentException e) {        // lỗi nghiệp vụ: vượt tồn, đơn đã đóng...
            fail(resp, 400, e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi xử lý đơn: " + e.getMessage());
        }
    }

        /** [145] Tạo giao dịch chờ + ảnh VietQR. Trả: {paymentId, txnRef, amount, invoiceNo, qrImage, expireMinutes} */
    private void createSepayPayment(HttpServletResponse resp, long invoiceId) throws IOException, SQLException {
        if (!SepayConfig.isConfigured()) throw new IllegalArgumentException("Chưa cấu hình tài khoản nhận tiền SePay");
        Map<String, Object> result = new LinkedHashMap<>(sepayDao.createPayment(invoiceId));
        result.put("qrImage", SepayConfig.qrImage((BigDecimal) result.get("amount"), (String) result.get("txnRef")));
        result.put("expireMinutes", dao.draftExpireMinutes());   // QR hết hạn cùng đơn chờ
        resp.getWriter().write(SalesJson.object(result));
    }

    /** Đọc lại đơn + dòng hàng + thanh toán + lô đã trừ rồi trả JSON */
        private void writeOrder(HttpServletResponse resp, long invoiceId) throws IOException, SQLException {
        writeOrder(resp, invoiceId, null);
    }

    /** warning: cảnh báo kèm theo (VD quét lô vượt tồn) -> {"warning":"...","invoice":...} */
    private void writeOrder(HttpServletResponse resp, long invoiceId, String warning) throws IOException, SQLException {
        SalesInvoice invoice = dao.findInvoice(invoiceId);
        if (invoice == null) {
            fail(resp, 404, "Không tìm thấy đơn");
            return;
        }
        String json = SalesJson.order(invoice, dao.findLines(invoiceId),
                dao.findPayments(invoiceId), dao.findAllocations(invoiceId));
        Map<String, Object> w = new LinkedHashMap<>();
        if (warning != null) w.put("warning", warning);
        // Đổi tại quầy sang hàng rẻ hơn: tiền thối lại khách (phần hàng hoàn chưa cấn trừ hết)
        if (invoice.getExchangeReturnId() != null) {
            BigDecimal back = dao.exchangeCashBack(invoiceId);
            if (back.signum() > 0) w.put("exchangeCashBack", back);
        }
        if (!w.isEmpty()) {
            String head = SalesJson.object(w);                       // {"warning":"...","exchangeCashBack":...}
            json = head.substring(0, head.length() - 1) + "," + json.substring(1);
        }
        resp.getWriter().write(json);
    }

    /**
     * Người thao tác: session "userId" (AuthSession.USER_ID của phần đăng nhập).
     * Chưa đăng nhập thì tạm dùng tài khoản quầy STAFF.
     */
    private int currentUserId(HttpServletRequest req) throws SQLException {
        HttpSession session = req.getSession(false);
        if (session != null && session.getAttribute("userId") instanceof Number id) {
            return id.intValue();
        }
        Integer fallback = dao.findDefaultUserId();
        if (fallback == null) throw new IllegalArgumentException("Chưa có tài khoản người dùng nào");
        return fallback;
    }

    /** "500.000" hoặc "500000" -> 500000; trống -> null */
    private static BigDecimal toMoney(String value) {
        if (value == null) return null;
        String digits = value.replaceAll("[^0-9]", "");
        return digits.isEmpty() ? null : new BigDecimal(digits);
    }

    private static void fail(HttpServletResponse resp, int status, String message) throws IOException {
        resp.setStatus(status);
        resp.getWriter().write(SalesJson.error(message));
    }
}