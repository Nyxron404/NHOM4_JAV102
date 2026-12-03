package controllers.longdtta00178;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import controllers.minhpvth08530.AuthSession;
import dao.longdtta00178.SalesReturnDAO;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.Part;

/**
 * API đổi / trả hàng (trang longdtta001785). Mọi POST gửi dạng multipart (FormData).
 *
 *   GET  ?action=me                                        -> quyền của người đang dùng
 *   GET  ?action=invoice&id=5 | &no=HD261202-0001          -> [184] đơn + lô đã bán + lịch sử đổi/trả
 *   GET  ?action=list&status=&channel=&keyword=            -> [185] danh sách phiếu
 *   GET  ?action=detail&id=3                               -> [184][186] chi tiết phiếu
 *   GET  ?action=defects                                   -> [188] hàng lỗi đang giữ
 *   POST action=create   invoiceId, channel=COUNTER|AFTER_LEAVE, requestType=RETURN|EXCHANGE, reason,
 *                        chk_tearNotch, chk_body, chk_seal, chk_valve (true/false), customerName, customerPhone,
 *                        newInvoiceNo, itemAllocationId[], itemQty[], itemCondition[] (RESALABLE|DEFECTIVE),
 *                        itemNote[], images[] (file ảnh webcam)                   -> [169][181][182]
 *                        Chủ cửa hàng (SALES_RETURN_APPROVE) tạo AFTER_LEAVE -> duyệt luôn, trả "autoApproved":true
 *   POST action=reject   giống create (không cần item), bắt buộc ảnh               -> [183]
 *   POST action=approve        id, note                                            -> [186]
 *   POST action=rejectRequest  id, note                                            -> [186]
 *   POST action=refund         id, methodCode=CASH|BANK_TRANSFER_MANUAL            -> [187]
 *   POST action=resolveDefect  lineId, decision=DISPOSE|RELEASE, note              -> [188]
 */
@WebServlet("/api/doi-tra")
@MultipartConfig(maxFileSize = 5 * 1024 * 1024, maxRequestSize = 25 * 1024 * 1024)
public class SalesReturnController extends HttpServlet {

    private static final String PERM_COUNTER = "SALES_RETURN_COUNTER";
    private static final String PERM_REQUEST = "SALES_RETURN_REQUEST";
    private static final String PERM_APPROVE = "SALES_RETURN_APPROVE";
    private static final String PERM_DEFECT = "SALES_DEFECT_RESOLVE";

    private final SalesReturnDAO dao = new SalesReturnDAO();
    private final dao.longdtta00178.SalesInvoiceDAO invoiceDao = new dao.longdtta00178.SalesInvoiceDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        HttpSession session = AuthSession.current(req);
        if (session == null) {
            fail(resp, 401, "Phiên đăng nhập đã hết, đăng nhập lại");
            return;
        }
        try {
            String action = req.getParameter("action");
            switch (action == null ? "" : action) {
                case "me" -> write(resp, perms(session));
                case "invoice" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    String id = blank(req.getParameter("id"));
                    Map<String, Object> data = dao.findInvoiceForReturn(id == null ? null : Long.valueOf(id), req.getParameter("no"));
                    @SuppressWarnings("unchecked")
                    long invoiceId = ((Number) ((Map<String, Object>) data.get("invoice")).get("salesInvoiceId")).longValue();
                    if (!SalesAccess.viewAll(session) && !invoiceDao.isVisibleToStaff(invoiceId)) {
                        fail(resp, 403, SalesAccess.OUT_OF_SCOPE);
                        return;
                    }
                    write(resp, data);
                }
                case "list" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    write(resp, dao.list(oneOf(req.getParameter("status"), "PENDING", "APPROVED", "REJECTED"),
                            oneOf(req.getParameter("channel"), "COUNTER", "AFTER_LEAVE"),
                            blank(req.getParameter("keyword"))));
                }
                case "detail" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    write(resp, dao.detail(Long.parseLong(req.getParameter("id"))));
                }
                case "defects" -> {
                    if (!AuthSession.can(session, PERM_DEFECT)) { fail(resp, 403, "Chỉ chủ cửa hàng xử lý hàng lỗi"); return; }
                    write(resp, dao.findDefects());
                }
                default -> fail(resp, 400, "Thao tác không hợp lệ: " + action);
            }
        } catch (NumberFormatException e) {
            fail(resp, 400, "Tham số không hợp lệ");
        } catch (IllegalArgumentException e) {
            fail(resp, 400, e.getMessage());
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi tải dữ liệu đổi / trả: " + e.getMessage());
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        HttpSession session = AuthSession.current(req);
        Integer userId = AuthSession.userId(req);
        if (session == null || userId == null) {
            fail(resp, 401, "Phiên đăng nhập đã hết, đăng nhập lại");
            return;
        }
        List<ReturnImageStorage.Stored> uploaded = new ArrayList<>();
        ReturnImageStorage storage = null;
        try {
            storage = new ReturnImageStorage(getServletContext());
            String action = req.getParameter("action");
            Map<String, Object> result = new LinkedHashMap<>();
            switch (action == null ? "" : action) {
                case "create", "reject" -> {
                    SalesReturnDAO.CreateRequest r = readRequest(req, "reject".equals(action));
                    String need = "COUNTER".equals(r.channel) && !r.reject ? PERM_COUNTER : PERM_REQUEST;
                    if (!AuthSession.can(session, need)) { fail(resp, 403, "Không có quyền thực hiện thao tác này"); return; }

                    // Ảnh: upload trước, lưu phiếu lỗi thì xóa lại (finally bên dưới)
                    for (Part part : req.getParts()) {
                        if (!"images".equals(part.getName()) || part.getSize() == 0) continue;
                        if (uploaded.size() >= ReturnImageStorage.MAX_IMAGES) {
                            throw new IllegalArgumentException("Tối đa " + ReturnImageStorage.MAX_IMAGES + " ảnh");
                        }
                        String ext = ReturnImageStorage.extension(part.getContentType());
                        if (ext == null) throw new IllegalArgumentException("Chỉ nhận ảnh JPG, PNG, WEBP");
                        if (part.getSize() > ReturnImageStorage.MAX_BYTES) throw new IllegalArgumentException("Ảnh tối đa 5MB");
                        byte[] data;
                        try (InputStream in = part.getInputStream()) {
                            data = in.readAllBytes();
                        }
                        ReturnImageStorage.Stored s = storage.save(data, ext, req.getContextPath());
                        uploaded.add(s);
                        r.images.add(new SalesReturnDAO.Image(s.url(), s.publicId()));
                    }
                    // Chủ tự tạo phiếu sau khi khách rời quầy -> duyệt luôn, không gửi yêu cầu (mục 6.1b)
                    boolean ownerApprove = "AFTER_LEAVE".equals(r.channel) && !r.reject
                            && AuthSession.can(session, PERM_APPROVE);
                    long id = dao.create(r, userId, ownerApprove);
                    uploaded.clear();                     // đã lưu vào DB, không xóa nữa
                    result.put("id", id);
                    result.put("autoApproved", ownerApprove);   // true -> giao diện mở ngay hộp thoại hoàn tiền
                    result.put("message", r.reject ? "Đã ghi nhận từ chối đổi / trả"
                            : "COUNTER".equals(r.channel) ? "Đã hoàn hàng, trả tiền mặt cho khách"
                            : ownerApprove ? "Đã duyệt, hàng đã hoàn về kho. Chọn cách hoàn tiền cho khách."
                            : "Đã gửi yêu cầu cho chủ cửa hàng duyệt");
                }
                case "approve" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng duyệt yêu cầu"); return; }
                    long id = Long.parseLong(req.getParameter("id"));
                    dao.approve(id, userId, req.getParameter("note"));
                    result.put("id", id);
                    result.put("message", "Đã duyệt, hàng đã hoàn về kho. Liên hệ khách để hoàn tiền.");
                }
                case "rejectRequest" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng từ chối yêu cầu"); return; }
                    long id = Long.parseLong(req.getParameter("id"));
                    dao.rejectRequest(id, userId, req.getParameter("note"));
                    result.put("id", id);
                    result.put("message", "Đã từ chối yêu cầu. Liên hệ khách đến lấy lại hàng.");
                }
                case "refund" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng ghi nhận hoàn tiền"); return; }
                    long id = Long.parseLong(req.getParameter("id"));
                    BigDecimal amount = dao.refund(id, req.getParameter("methodCode"), userId);
                    result.put("id", id);
                    result.put("amount", amount);
                    result.put("message", "Đã ghi nhận hoàn " + amount.toPlainString() + "đ");
                }
                case "resolveDefect" -> {
                    if (!AuthSession.can(session, PERM_DEFECT)) { fail(resp, 403, "Chỉ chủ cửa hàng xử lý hàng lỗi"); return; }
                    String decision = req.getParameter("decision");
                    dao.resolveDefect(Long.parseLong(req.getParameter("lineId")), decision, req.getParameter("note"), userId);
                    result.put("message", "DISPOSE".equals(decision) ? "Đã xuất hủy hàng lỗi" : "Đã trả hàng về tồn bán");
                }
                default -> {
                    fail(resp, 400, "Thao tác không hợp lệ: " + action);
                    return;
                }
            }
            write(resp, result);
        } catch (NumberFormatException e) {
            fail(resp, 400, "Tham số không hợp lệ");
        } catch (IllegalArgumentException e) {
            fail(resp, 400, e.getMessage());
        } catch (IllegalStateException e) {               // vượt maxFileSize / maxRequestSize
            fail(resp, 400, "Ảnh quá lớn (tối đa 5MB mỗi ảnh)");
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi xử lý đổi / trả: " + e.getMessage());
        } finally {
            if (storage != null) for (ReturnImageStorage.Stored s : uploaded) storage.delete(s.publicId());
        }
    }

    /** Đọc form tạo phiếu */
    private static SalesReturnDAO.CreateRequest readRequest(HttpServletRequest req, boolean reject) {
        SalesReturnDAO.CreateRequest r = new SalesReturnDAO.CreateRequest();
        r.invoiceId = Long.parseLong(req.getParameter("invoiceId"));
        r.channel = req.getParameter("channel");
        r.requestType = req.getParameter("requestType") == null ? "RETURN" : req.getParameter("requestType");
        r.reject = reject;
        r.reason = req.getParameter("reason");
        r.customerName = req.getParameter("customerName");
        r.customerPhone = req.getParameter("customerPhone");
        r.newInvoiceNo = req.getParameter("newInvoiceNo");
        for (String key : SalesReturnDAO.CHECKLIST_KEYS) {
            String v = req.getParameter("chk_" + key);
            if (v != null) r.checklist.put(key, "true".equals(v));
        }
        String[] ids = req.getParameterValues("itemAllocationId");
        String[] qtys = req.getParameterValues("itemQty");
        String[] conds = req.getParameterValues("itemCondition");
        String[] notes = req.getParameterValues("itemNote");
        if (ids != null) {
            if (qtys == null || conds == null || qtys.length != ids.length || conds.length != ids.length) {
                throw new IllegalArgumentException("Dữ liệu dòng hàng không hợp lệ");
            }
            for (int i = 0; i < ids.length; i++) {
                int qty = Integer.parseInt(qtys[i].trim());
                if (qty == 0) continue;                       // dòng không trả
                r.items.add(new SalesReturnDAO.ReturnItem(Long.parseLong(ids[i].trim()), qty,
                        "DEFECTIVE".equals(conds[i]), notes != null && i < notes.length ? notes[i] : null));
            }
        }
        return r;
    }

    private static Map<String, Object> perms(HttpSession s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("canCounter", AuthSession.can(s, PERM_COUNTER));
        m.put("canRequest", AuthSession.can(s, PERM_REQUEST));
        m.put("canApprove", AuthSession.can(s, PERM_APPROVE));
        m.put("canResolveDefect", AuthSession.can(s, PERM_DEFECT));
        return m;
    }

    private static boolean canView(HttpSession s) {
        return AuthSession.can(s, PERM_COUNTER) || AuthSession.can(s, PERM_REQUEST) || AuthSession.can(s, PERM_APPROVE);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** Chỉ nhận giá trị trong danh sách, rỗng = không lọc */
    private static String oneOf(String s, String... allowed) {
        s = blank(s);
        if (s == null) return null;
        for (String a : allowed) if (a.equals(s)) return s;
        throw new NumberFormatException();
    }

    /* ---------- JSON: Map / List lồng nhau ---------- */

    private static void write(HttpServletResponse resp, Object value) throws IOException {
        StringBuilder sb = new StringBuilder();
        json(sb, value);
        resp.getWriter().write(sb.toString());
    }

    private static void json(StringBuilder sb, Object v) {
        if (v == null) {
            sb.append("null");
        } else if (v instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                text(sb, String.valueOf(e.getKey()));
                sb.append(':');
                json(sb, e.getValue());
            }
            sb.append('}');
        } else if (v instanceof List<?> list) {
            sb.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                json(sb, list.get(i));
            }
            sb.append(']');
        } else if (v instanceof BigDecimal d) {
            sb.append(d.toPlainString());
        } else if (v instanceof Number || v instanceof Boolean) {
            sb.append(v);
        } else {
            text(sb, v.toString());
        }
    }

    private static void text(StringBuilder sb, String s) {
        sb.append('"');
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        sb.append('"');
    }

    private static void fail(HttpServletResponse resp, int status, String message) throws IOException {
        resp.setStatus(status);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("error", message);
        write(resp, m);
    }
}