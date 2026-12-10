package controllers.longdtta00178;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
 *
 * 10/12: đổi / trả CHỈ cho khách có tài khoản, đơn đã gắn tài khoản. Phải mở chức năng bằng OTP của khách:
 *   POST action=sendOtp    phone        -> gửi OTP về SĐT tài khoản {phone (che), waitSeconds, ttlSeconds}
 *   POST action=verifyOtp  phone, code  -> đúng mã: mở đổi / trả cho tài khoản đó trong return.otp_unlock_minutes
 *                                          phút (giữ trong phiên nhân viên) -> trả như unlockState
 *   POST action=lock                    -> đóng (xong khách / đổi sang khách khác)
 *   GET  ?action=unlockState            -> {unlocked, customer, orders: đơn đã gắn còn hạn, expiresAt}
 *   invoice / voucher / create / reject chỉ chạy với đơn của khách đang mở.
 *
 *   GET  ?action=invoice&id=5 | &no=HD261202-0001          -> [184] đơn + lô đã bán + lịch sử đổi/trả
 *   GET  ?action=list&status=&channel=&keyword=            -> [185] danh sách phiếu
 *   GET  ?action=detail&id=3                               -> [184][186] chi tiết phiếu
 *   GET  ?action=defects[&view=history|abandoned]          -> [188] hàng lỗi đang giữ | đã xử lý | khách bỏ lại
 *   GET  ?action=refundQueue                               -> {refunds, pickups, overpaid}: tab Chờ hoàn tiền
 *   POST action=refundOverpaid invoiceId, methodCode      -> hoàn phần thu dư (chỉ chủ)
 *   POST action=pickedUp       id, note                   -> khách đã lấy lại túi bị từ chối
 *   POST action=destroyAbandoned id, note (bắt buộc)     -> tiêu hủy túi khách bỏ lại (chỉ chủ)
 *   POST action=uploadImage    image (1 file, chụp xong là gửi ngay)      -> {token, url}  [182]
 *   POST action=deleteImage    token                                      -> xóa ảnh chưa dùng
 *   POST action=create   invoiceId, channel=COUNTER|AFTER_LEAVE, requestType=RETURN|EXCHANGE, reason,
 *                        EXCHANGE: lập luôn đơn đổi DRAFT gắn phiếu, trả newInvoiceId để mở ở màn bán hàng
 *                        bags = mỗi túi 1 dòng dạng query string:
 *                          a=<allocationId>&lot=<mã lô trên túi>&entry=SCAN|TYPED&<tiêu chí>=1|0&<tiêu chí>_note=...&<tiêu chí>_img=<token>
 *                                                                          -> [169][181][182]
 *                        Chủ cửa hàng (SALES_RETURN_APPROVE) tạo AFTER_LEAVE -> duyệt luôn, trả "autoApproved":true
 *   POST action=reject   giống create, bắt buộc ít nhất 1 ảnh, không lưu dòng hàng -> [183]
 *
 * Ảnh upload từng tấm ngay khi chụp (tránh 1 request quá nhiều part), giữ tạm trong session theo token;
 * tạo phiếu xong thì token được dùng hết, ảnh bỏ dở xóa bằng deleteImage.
 *   POST action=approve        id, note                                            -> [186]
 *   POST action=rejectRequest  id, note                                            -> [186]
 *   POST action=refund         id, methodCode=CASH|BANK_TRANSFER_MANUAL + chứng từ -> [187]
 *        chứng từ (08/12): receiverName, receiverPhone, receiverNote (người nhận khác khách trên phiếu),
 *        bankName, accountLast4, accountHolder, txnRef (chuyển khoản), proofToken (ảnh từ uploadProof), proofNote
 *   POST action=reopenExchange id -> đơn đổi của phiếu đã hủy: lập đơn chờ mới, gắn lại phiếu -> {newInvoiceId}
 *   POST action=uploadProof    image -> {token, url}: ảnh phiếu chi có chữ ký / ảnh giao dịch chuyển khoản
 *   POST action=attachProof    paymentId + chứng từ -> chủ bổ sung chứng từ cho khoản hoàn cũ
 *   GET  ?action=refundHistory&keyword=   -> tra khoản đã hoàn theo SĐT / mã giao dịch / số đơn / mã phiếu
 *   GET  ?action=priorRefunds&invoiceId=&phone= -> khoản đã hoàn của đơn / SĐT (cảnh báo đòi hoàn lại)
 *   POST action=resolveDefect  lineId, decision=DISPOSE|RELEASE, note (bắt buộc)  -> [188]
 *   POST action=returnSupplier lineId, note (bắt buộc) -> trả NCC qua SupplierReturnDAO (phần Kho)
 */
@WebServlet("/api/doi-tra")
@MultipartConfig(maxFileSize = 5 * 1024 * 1024, maxRequestSize = 6 * 1024 * 1024)
public class SalesReturnController extends HttpServlet {

    private static final String PERM_COUNTER = "SALES_RETURN_COUNTER";
    private static final String PERM_REQUEST = "SALES_RETURN_REQUEST";
    private static final String PERM_APPROVE = "SALES_RETURN_APPROVE";
    private static final String PERM_DEFECT = "SALES_DEFECT_RESOLVE";

    private static final String UPLOADS = "returnUploads";       // session: token -> ảnh đã upload chưa gắn phiếu
    private static final String PROOF_HASHES = "refundProofHashes";  // session: token ảnh chứng từ -> sha256
    private static final String UNLOCK = "returnUnlock";             // session: khách đã xác thực OTP (Unlock)

    /** Khách đang được mở đổi / trả trong phiên nhân viên này */
    private record Unlock(long customerId, long expiresAt) implements java.io.Serializable {}
    private static final int MAX_PENDING_UPLOADS = 600;

    private final SalesReturnDAO dao = new SalesReturnDAO();
    private final dao.longdtta00178.RefundProofDAO proofDao = new dao.longdtta00178.RefundProofDAO();
    private final dao.longdtta00178.SalesInvoiceDAO invoiceDao = new dao.longdtta00178.SalesInvoiceDAO();
    private final service.longdtta00178.OtpService otpService = new service.longdtta00178.OtpService();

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
                case "unlockState" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    write(resp, unlockState(session));
                }
                case "invoice" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    long customerId = requireUnlock(session);
                    String id = blank(req.getParameter("id"));
                    Map<String, Object> data = dao.findInvoiceForReturn(id == null ? null : Long.valueOf(id), req.getParameter("no"));
                    @SuppressWarnings("unchecked")
                    Map<String, Object> inv = (Map<String, Object>) data.get("invoice");
                    long invoiceId = ((Number) inv.get("salesInvoiceId")).longValue();
                    Object owner = inv.get("customerId");
                    if (owner == null) throw new IllegalArgumentException("Đơn chưa gắn tài khoản thành viên, không đổi / trả được");
                    if (((Number) owner).longValue() != customerId) {
                        throw new IllegalArgumentException("Đơn này không thuộc tài khoản khách vừa xác thực OTP");
                    }
                    // Khoản đã hoàn của đơn này + của cùng tài khoản (SĐT tài khoản)
                    Object phone = ((Map<?, ?>) unlockState(session).get("customer")).get("phone");
                    data.put("priorRefunds", proofDao.prior(invoiceId, phone == null ? null : phone.toString()));
                    write(resp, data);
                }
                case "voucher" -> {
                    // Voucher đơn gốc: phần giảm túi trả, cấn trừ, thu hồi, tiền hoàn / bù (VoucherService.computeReturn)
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    requireUnlock(session);
                    write(resp, service.voucher.VoucherReads.returnPreview(Long.parseLong(req.getParameter("invoiceId")),
                            req.getParameter("bags"), req.getParameter("type"), req.getParameter("newLines")));
                }
                case "list" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    write(resp, dao.list(oneOf(req.getParameter("status"), "PENDING", "APPROVED", "REJECTED"),
                            oneOf(req.getParameter("channel"), "COUNTER", "AFTER_LEAVE"),
                            blank(req.getParameter("keyword"))));
                }
                case "checkQr" -> {
                    // Kiểm tem QR vừa quét ở bước 2: chữ ký đúng mới trả mã lô
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("lotCode", service.LotQrService.verifiedCode(req.getParameter("qr")));
                    write(resp, m);
                }
                case "lotInfo" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    Map<String, Object> lot = dao.lotInfo(blank(req.getParameter("code")));
                    if (lot == null) lot = new LinkedHashMap<>();
                    lot.put("found", !lot.isEmpty());
                    write(resp, lot);
                }
                case "counterStats" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng xem thống kê"); return; }
                    write(resp, dao.counterStats(7));
                }
                case "detail" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    write(resp, dao.detail(Long.parseLong(req.getParameter("id"))));
                }
                case "defects" -> {
                    if (!AuthSession.can(session, PERM_DEFECT)) { fail(resp, 403, "Chỉ chủ cửa hàng xử lý hàng lỗi"); return; }
                    String view = String.valueOf(req.getParameter("view"));
                    write(resp, "history".equals(view) ? dao.findDefectHistory()
                            : "abandoned".equals(view) ? dao.findAbandoned() : dao.findDefects());
                }
                case "refundHistory" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    write(resp, proofDao.search(req.getParameter("keyword")));
                }
                case "priorRefunds" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    String inv = blank(req.getParameter("invoiceId"));
                    write(resp, proofDao.prior(inv == null ? null : Long.valueOf(inv), blank(req.getParameter("phone"))));
                }
                case "refundQueue" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền xem đổi / trả"); return; }
                    boolean owner = AuthSession.can(session, PERM_APPROVE);
                    Map<String, Object> q = new LinkedHashMap<>();
                    q.put("refunds", dao.findRefundQueue(!owner));
                    q.put("pickups", dao.findPickupQueue());
                    q.put("overpaid", owner ? new dao.longdtta00178.SalesConfigDAO().findOverpaidInvoices() : List.of());
                    write(resp, q);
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
        ReturnImageStorage storage = null;
        try {
            storage = new ReturnImageStorage(getServletContext());
            String action = req.getParameter("action");
            Map<String, Object> result = new LinkedHashMap<>();
            switch (action == null ? "" : action) {
                case "uploadImage" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    Part part = req.getPart("image");
                    if (part == null || part.getSize() == 0) throw new IllegalArgumentException("Chưa có ảnh");
                    String ext = ReturnImageStorage.extension(part.getContentType());
                    if (ext == null) throw new IllegalArgumentException("Chỉ nhận ảnh JPG, PNG, WEBP");
                    if (part.getSize() > ReturnImageStorage.MAX_BYTES) throw new IllegalArgumentException("Ảnh tối đa 5MB");
                    Map<String, ReturnImageStorage.Stored> pending = pendingUploads(session);
                    if (pending.size() >= MAX_PENDING_UPLOADS) {
                        throw new IllegalArgumentException("Quá nhiều ảnh chưa lưu, tải lại trang rồi chụp lại");
                    }
                    byte[] data;
                    try (InputStream in = part.getInputStream()) {
                        data = in.readAllBytes();
                    }
                    ReturnImageStorage.Stored s = storage.save(data, ext, req.getContextPath());
                    String token = UUID.randomUUID().toString();
                    synchronized (pending) { pending.put(token, s); }
                    result.put("token", token);
                    result.put("url", s.url());
                }
                case "uploadProof" -> {
                    // Ảnh chứng từ hoàn tiền: ảnh trùng ảnh đã dùng cho khoản hoàn khác -> từ chối ngay
                    if (!canView(session)) { fail(resp, 403, "Không có quyền hoàn tiền"); return; }
                    Part part = req.getPart("image");
                    if (part == null || part.getSize() == 0) throw new IllegalArgumentException("Chưa có ảnh");
                    String ext = ReturnImageStorage.extension(part.getContentType());
                    if (ext == null) throw new IllegalArgumentException("Chỉ nhận ảnh JPG, PNG, WEBP");
                    if (part.getSize() > ReturnImageStorage.MAX_BYTES) throw new IllegalArgumentException("Ảnh tối đa 5MB");
                    byte[] data;
                    try (InputStream in = part.getInputStream()) {
                        data = in.readAllBytes();
                    }
                    String sha = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
                    if (proofDao.hashUsed(sha)) {
                        throw new IllegalArgumentException("Ảnh này đã làm chứng từ cho khoản hoàn khác, chụp ảnh mới");
                    }
                    Map<String, ReturnImageStorage.Stored> pending = pendingUploads(session);
                    if (pending.size() >= MAX_PENDING_UPLOADS) {
                        throw new IllegalArgumentException("Quá nhiều ảnh chưa lưu, tải lại trang rồi chụp lại");
                    }
                    ReturnImageStorage.Stored s = storage.save(data, ext, req.getContextPath());
                    String token = UUID.randomUUID().toString();
                    synchronized (pending) { pending.put(token, s); }
                    Map<String, String> hashes = proofHashes(session);
                    synchronized (hashes) { hashes.put(token, sha); }
                    result.put("token", token);
                    result.put("url", s.url());
                }
                case "deleteImage" -> {
                    Map<String, ReturnImageStorage.Stored> pending = pendingUploads(session);
                    ReturnImageStorage.Stored s;
                    synchronized (pending) { s = pending.remove(String.valueOf(req.getParameter("token"))); }
                    if (s != null) storage.delete(s.publicId());
                    result.put("message", "Đã xóa ảnh");
                }
                case "sendOtp" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    String phone = util.longdtta00178.PhoneUtil.normalize(req.getParameter("phone"));
                    if (phone == null) throw new IllegalArgumentException("Số điện thoại phải gồm 10 số, bắt đầu bằng 0");
                    Map<String, Object> c = dao.customerByPhone(phone);
                    if (c == null) {
                        throw new IllegalArgumentException("SĐT " + phone + " chưa có tài khoản thành viên: không đổi / trả được");
                    }
                    if (!"ACTIVE".equals(c.get("status"))) {
                        throw new IllegalArgumentException("Tài khoản khách đang bị khóa, không đổi / trả được");
                    }
                    service.longdtta00178.OtpService.SendResult sr =
                            otpService.send(phone, service.longdtta00178.OtpService.RETURN, req.getRemoteAddr());
                    switch (sr.status()) {
                        case SENT -> { }
                        case WAIT -> throw new IllegalArgumentException("Vừa gửi mã, chờ " + sr.waitSeconds() + " giây rồi gửi lại");
                        case DAILY_LIMIT -> throw new IllegalArgumentException("SĐT này đã nhận quá số mã cho phép hôm nay");
                        case SHOP_LIMIT -> throw new IllegalArgumentException("Cửa hàng đã hết lượt gửi SMS hôm nay, báo chủ cửa hàng");
                        case SEND_FAILED -> throw new IllegalArgumentException("Không gửi được SMS, thử lại sau ít phút");
                        default -> throw new IllegalArgumentException("Số điện thoại không hợp lệ");
                    }
                    result.put("phone", util.longdtta00178.PhoneUtil.mask(phone));
                    result.put("waitSeconds", sr.waitSeconds());
                    result.put("ttlSeconds", sr.ttlSeconds());
                    result.put("message", "Đã gửi mã OTP tới " + util.longdtta00178.PhoneUtil.mask(phone)
                            + ". Khách đọc mã 6 số cho nhân viên nhập");
                }
                case "verifyOtp" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    String phone = util.longdtta00178.PhoneUtil.normalize(req.getParameter("phone"));
                    dao.longdtta00178.CustomerOtpDAO.VerifyResult vr =
                            otpService.verify(phone, service.longdtta00178.OtpService.RETURN, req.getParameter("code"));
                    switch (vr.status()) {
                        case OK -> { }
                        case WRONG -> throw new IllegalArgumentException("Mã chưa đúng, còn " + vr.attemptsLeft() + " lần thử");
                        case TOO_MANY_ATTEMPTS -> throw new IllegalArgumentException("Sai quá số lần, gửi mã mới");
                        default -> throw new IllegalArgumentException("Mã đã hết hạn hoặc chưa gửi, bấm gửi mã mới");
                    }
                    Map<String, Object> c = dao.customerByPhone(phone);
                    if (c == null || !"ACTIVE".equals(c.get("status"))) {
                        throw new IllegalArgumentException("Tài khoản khách đang bị khóa, không đổi / trả được");
                    }
                    long customerId = ((Number) c.get("customerId")).longValue();
                    long until = System.currentTimeMillis() + dao.unlockMinutes() * 60_000L;
                    session.setAttribute(UNLOCK, new Unlock(customerId, until));
                    dao.auditUnlock(userId, customerId, vr.otpId());
                    result.putAll(unlockState(session));
                    result.put("message", "Đã mở đổi / trả cho khách " + c.get("displayName"));
                }
                case "lock" -> {
                    session.removeAttribute(UNLOCK);
                    result.put("unlocked", false);
                    result.put("message", "Đã đóng đổi / trả của khách");
                }
                case "create", "reject" -> {
                    Map<String, ReturnImageStorage.Stored> pending = pendingUploads(session);
                    SalesReturnDAO.CreateRequest r;
                    List<String> tokens = new ArrayList<>();
                    synchronized (pending) { r = readRequest(req, "reject".equals(action), pending, tokens); }
                    r.customerId = requireUnlock(session);       // DAO kiểm đơn thuộc đúng khách này
                    String need = "COUNTER".equals(r.channel) && !r.reject ? PERM_COUNTER : PERM_REQUEST;
                    r.owner = AuthSession.can(session, PERM_APPROVE);
                    if (!AuthSession.can(session, need)) { fail(resp, 403, "Không có quyền thực hiện thao tác này"); return; }
                    // Chủ tự tạo phiếu sau khi khách rời quầy -> duyệt luôn, không gửi yêu cầu (mục 6.1b)
                    boolean ownerApprove = "AFTER_LEAVE".equals(r.channel) && !r.reject
                            && AuthSession.can(session, PERM_APPROVE);
                    SalesReturnDAO.Created created = dao.create(r, userId, ownerApprove);
                    synchronized (pending) { tokens.forEach(pending::remove); }     // ảnh đã gắn phiếu
                    boolean exchange = created.newInvoiceId() != null;
                    result.put("id", created.returnId());
                    result.put("newInvoiceId", created.newInvoiceId());   // đổi hàng: mở đơn này ở màn bán hàng
                    result.put("newInvoiceNo", created.newInvoiceNo());
                    result.put("autoApproved", ownerApprove && !exchange);   // true -> mở hộp thoại hoàn tiền
                    // Khách đang ở quầy (trả tại quầy / chủ duyệt luôn mà khách chờ): mở ngay hộp hoàn tiền mặt
                    boolean counterPending = "COUNTER".equals(r.channel) && "PENDING".equals(created.status());
                    String why = created.pendingNote() == null ? "" : " (" + created.pendingNote() + ")";
                    result.put("pending", "PENDING".equals(created.status()));
                    result.put("cashNow", !r.reject && !exchange && !counterPending
                            && ("COUNTER".equals(r.channel) || (ownerApprove && "WAIT".equals(r.refundPref))));
                    result.put("message", r.reject ? "Đã ghi nhận từ chối đổi / trả"
                            : exchange ? ("Đã lập đơn đổi " + created.newInvoiceNo()
                                    + ("COUNTER".equals(r.channel) || ownerApprove
                                        ? ". Tiền hàng trả được cấn trừ khi xác nhận đơn."
                                        : ". Phiếu chờ chủ duyệt: nếu khách trả đủ đơn đổi rồi về, chủ duyệt xong chuyển khoản hoàn tiền hàng trả."))
                            : counterPending ? "Đã gửi chủ duyệt" + why + ". Khách chờ, duyệt xong phiếu hiện ở tab Chờ hoàn tiền"
                            : "COUNTER".equals(r.channel) ? "Đã nhận hàng. In phiếu chi, đưa tiền mặt cho khách ký nhận"
                            : ownerApprove ? "Đã duyệt, hàng đã hoàn về kho. Chọn cách hoàn tiền cho khách."
                            : "WAIT".equals(r.refundPref)
                                ? "Đã gửi yêu cầu cho chủ duyệt. Khách chờ: duyệt xong phiếu hiện ở tab Chờ hoàn tiền để hoàn tiền mặt"
                            : "Đã gửi yêu cầu cho chủ cửa hàng duyệt");
                }
                case "approve" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng duyệt yêu cầu"); return; }
                    long id = Long.parseLong(req.getParameter("id"));
                    dao.approve(id, userId, req.getParameter("note"));
                    result.put("id", id);
                    result.put("message", "Đã duyệt, hàng đã hoàn về kho. Đổi hàng: đơn đổi chưa xác nhận thì tự cấn trừ, "
                            + "đã xác nhận thì hoàn tiền cho khách ở phiếu.");
                }
                case "rejectRequest" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng từ chối yêu cầu"); return; }
                    long id = Long.parseLong(req.getParameter("id"));
                    dao.rejectRequest(id, userId, req.getParameter("note"));
                    result.put("id", id);
                    result.put("message", "Đã từ chối yêu cầu. Liên hệ khách đến lấy lại hàng.");
                }
                case "refund" -> {
                    boolean owner = AuthSession.can(session, PERM_APPROVE);
                    // Nhân viên quầy: chỉ hoàn tiền mặt phần chưa đổi của phiếu tại quầy (DAO kiểm tra)
                    if (!owner && !AuthSession.can(session, PERM_COUNTER)) { fail(resp, 403, "Không có quyền hoàn tiền"); return; }
                    long id = Long.parseLong(req.getParameter("id"));
                    String token = blank(req.getParameter("proofToken"));
                    BigDecimal amount = dao.refund(id, req.getParameter("methodCode"), userId, owner, readProof(req, session));
                    forgetProof(session, token);
                    result.put("id", id);
                    result.put("amount", amount);
                    result.put("message", "Đã ghi nhận hoàn " + amount.toPlainString() + "đ");
                }
                case "refundOverpaid" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng hoàn phần thu dư"); return; }
                    new dao.longdtta00178.SalesConfigDAO().refundOverpaid(Long.parseLong(req.getParameter("invoiceId")),
                            req.getParameter("methodCode"), userId, readProof(req, session));
                    forgetProof(session, blank(req.getParameter("proofToken")));
                    result.put("message", "Đã ghi nhận hoàn phần thu dư");
                }
                case "attachProof" -> {
                    if (!AuthSession.can(session, PERM_APPROVE)) { fail(resp, 403, "Chỉ chủ cửa hàng bổ sung chứng từ"); return; }
                    proofDao.attach(Long.parseLong(req.getParameter("paymentId")), readProof(req, session), userId);
                    forgetProof(session, blank(req.getParameter("proofToken")));
                    result.put("message", "Đã bổ sung chứng từ hoàn tiền");
                }
                case "reopenExchange" -> {
                    // Đơn đổi bị hủy (quá 10 phút chưa xác nhận...): khách vẫn ở quầy -> lập đơn đổi mới cho phiếu
                    if (!AuthSession.can(session, PERM_COUNTER) && !AuthSession.can(session, PERM_APPROVE)) {
                        fail(resp, 403, "Không có quyền đổi / trả hàng");
                        return;
                    }
                    SalesReturnDAO.Created re = dao.reopenExchange(Long.parseLong(req.getParameter("id")), userId);
                    result.put("newInvoiceId", re.newInvoiceId());
                    result.put("newInvoiceNo", re.newInvoiceNo());
                    result.put("message", "Đã lập lại đơn đổi " + re.newInvoiceNo());
                }
                case "pickedUp" -> {
                    if (!canView(session)) { fail(resp, 403, "Không có quyền đổi / trả hàng"); return; }
                    dao.markPickedUp(Long.parseLong(req.getParameter("id")), userId, req.getParameter("note"));
                    result.put("message", "Đã ghi nhận khách lấy lại hàng");
                }
                case "destroyAbandoned" -> {
                    if (!AuthSession.can(session, PERM_DEFECT)) { fail(resp, 403, "Chỉ chủ cửa hàng xử lý hàng khách bỏ lại"); return; }
                    dao.destroyAbandoned(Long.parseLong(req.getParameter("id")), userId, req.getParameter("note"));
                    result.put("message", "Đã tiêu hủy túi khách bỏ lại");
                }
                case "returnSupplier" -> {
                    if (!AuthSession.can(session, PERM_DEFECT)) { fail(resp, 403, "Chỉ chủ cửa hàng xử lý hàng lỗi"); return; }
                    Map<String, Object> res = dao.returnToSupplier(Long.parseLong(req.getParameter("lineId")),
                            req.getParameter("note"), userId);
                    result.put("message", "Đã lập phiếu trả " + res.get("supplierName") + " " + res.get("returnNo")
                            + ", chờ nhà cung cấp hoàn tiền / cấn trừ ở phần Kho");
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
        } catch (SalesReturnDAO.ChannelChanged e) {      // vừa hết 10 phút: giao diện chuyển kênh rồi gửi lại
            resp.setStatus(409);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("error", e.getMessage());
            m.put("channel", e.channel);
            write(resp, m);
        } catch (IllegalArgumentException e) {
            fail(resp, 400, e.getMessage());
        } catch (IllegalStateException e) {               // vượt maxFileSize / maxRequestSize
            fail(resp, 400, "Ảnh quá lớn (tối đa 5MB)");
        } catch (Exception e) {
            e.printStackTrace();
            fail(resp, 500, "Lỗi xử lý đổi / trả: " + e.getMessage());
        }
    }

    /** Chứng từ hoàn tiền từ form; ảnh lấy theo proofToken đã upload trong phiên (token lạ = lỗi) */
    private static dao.longdtta00178.RefundProofDAO.Proof readProof(HttpServletRequest req, HttpSession session) {
        dao.longdtta00178.RefundProofDAO.Proof p = new dao.longdtta00178.RefundProofDAO.Proof();
        p.receiverName = req.getParameter("receiverName");
        p.receiverPhone = req.getParameter("receiverPhone");
        p.receiverNote = req.getParameter("receiverNote");
        p.bankName = req.getParameter("bankName");
        p.accountLast4 = req.getParameter("accountLast4");
        p.accountHolder = req.getParameter("accountHolder");
        p.txnRef = req.getParameter("txnRef");
        p.note = req.getParameter("proofNote");
        String token = blank(req.getParameter("proofToken"));
        if (token != null) {
            Map<String, ReturnImageStorage.Stored> pending = pendingUploads(session);
            Map<String, String> hashes = proofHashes(session);
            ReturnImageStorage.Stored s;
            String sha;
            synchronized (pending) { s = pending.get(token); }
            synchronized (hashes) { sha = hashes.get(token); }
            if (s == null || sha == null) throw new IllegalArgumentException("Ảnh chứng từ không còn trong phiên, chụp lại");
            p.imageUrl = s.url();
            p.imagePublicId = s.publicId();
            p.imageSha256 = sha;
        }
        return p;
    }

    /** Ảnh chứng từ đã gắn vào khoản hoàn: bỏ khỏi danh sách chờ (không xóa file) */
    private static void forgetProof(HttpSession session, String token) {
        if (token == null) return;
        Map<String, ReturnImageStorage.Stored> pending = pendingUploads(session);
        Map<String, String> hashes = proofHashes(session);
        synchronized (pending) { pending.remove(token); }
        synchronized (hashes) { hashes.remove(token); }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, String> proofHashes(HttpSession session) {
        synchronized (session) {
            Object m = session.getAttribute(PROOF_HASHES);
            if (m == null) {
                m = new LinkedHashMap<String, String>();
                session.setAttribute(PROOF_HASHES, m);
            }
            return (Map<String, String>) m;
        }
    }

    /** Ảnh đã upload, chưa gắn phiếu, của phiên đăng nhập này */
    @SuppressWarnings("unchecked")
    private static Map<String, ReturnImageStorage.Stored> pendingUploads(HttpSession session) {
        synchronized (session) {
            Object m = session.getAttribute(UPLOADS);
            if (m == null) {
                m = new LinkedHashMap<String, ReturnImageStorage.Stored>();
                session.setAttribute(UPLOADS, m);
            }
            return (Map<String, ReturnImageStorage.Stored>) m;
        }
    }

    /** Đọc form tạo phiếu; ảnh lấy theo token trong session (token lạ = lỗi) */
    private static SalesReturnDAO.CreateRequest readRequest(HttpServletRequest req, boolean reject,
            Map<String, ReturnImageStorage.Stored> pending, List<String> usedTokens) {
        SalesReturnDAO.CreateRequest r = new SalesReturnDAO.CreateRequest();
        r.invoiceId = Long.parseLong(req.getParameter("invoiceId"));
        r.channel = req.getParameter("channel");
        r.requestType = req.getParameter("requestType") == null ? "RETURN" : req.getParameter("requestType");
        r.reject = reject;
        r.reason = req.getParameter("reason");
        r.reasonCode = req.getParameter("reasonCode");
        r.refundPref = req.getParameter("refundPref");
        r.manualReason = req.getParameter("manualReason");
        String bags = req.getParameter("bags");
        if (bags == null) return r;
        for (String line : bags.split("\n")) {
            if (line.isBlank()) continue;
            Map<String, String> f = new LinkedHashMap<>();
            for (String pair : line.trim().split("&")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                f.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8),
                        URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            }
            SalesReturnDAO.Bag bag = new SalesReturnDAO.Bag();
            bag.allocationId = Long.parseLong(f.get("a"));
            bag.lotCode = f.get("lot");
            bag.entry = f.get("entry");
            bag.qr = f.get("qr");
            for (SalesReturnDAO.Criterion c : SalesReturnDAO.ALL_CRITERIA) {
                String v = f.get(c.key());
                if (v != null) bag.ok.put(c.key(), "1".equals(v));
                String note = f.get(c.key() + "_note");
                if (note != null && !note.isBlank()) bag.note.put(c.key(), note.length() > 200 ? note.substring(0, 200) : note);
                String token = f.get(c.key() + "_img");
                if (token != null && !token.isBlank()) {
                    ReturnImageStorage.Stored s = pending.get(token);
                    if (s == null || usedTokens.contains(token)) {
                        throw new IllegalArgumentException("Ảnh " + c.label() + " không còn hợp lệ, chụp lại");
                    }
                    usedTokens.add(token);
                    bag.image.put(c.key(), new SalesReturnDAO.Image(s.url(), s.publicId()));
                }
            }
            r.bags.add(bag);
        }
        return r;
    }

    /** Khách đang mở đổi / trả (chưa mở hoặc hết hạn -> lỗi để giao diện hiện ô SĐT + OTP) */
    private static long requireUnlock(HttpSession session) {
        Object o = session.getAttribute(UNLOCK);
        if (o instanceof Unlock u && u.expiresAt() > System.currentTimeMillis()) return u.customerId();
        session.removeAttribute(UNLOCK);
        throw new IllegalArgumentException("Nhập SĐT khách và mã OTP để mở đổi / trả");
    }

    private Map<String, Object> unlockState(HttpSession session) throws java.sql.SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        Object o = session.getAttribute(UNLOCK);
        if (!(o instanceof Unlock u) || u.expiresAt() <= System.currentTimeMillis()) {
            session.removeAttribute(UNLOCK);
            m.put("unlocked", false);
            return m;
        }
        Map<String, Object> c = dao.customerOrders(u.customerId());
        if (!"ACTIVE".equals(c.get("status"))) {          // vừa bị khóa trong lúc đang mở
            session.removeAttribute(UNLOCK);
            m.put("unlocked", false);
            return m;
        }
        m.put("unlocked", true);
        m.put("expiresAt", java.time.Instant.ofEpochMilli(u.expiresAt()).toString());
        m.put("orders", c.remove("orders"));
        m.put("customer", c);
        return m;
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