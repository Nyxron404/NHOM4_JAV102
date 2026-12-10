package controllers.longdtta00178;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Map;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.CustomerDAO;
import dao.longdtta00178.CustomerPortalDAO;
import dao.minhpvth08530.PasswordHasher;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.longdtta00178.Customer;
import models.longdtta00178.CustomerAccount;
import util.longdtta00178.CustomerSession;
import util.longdtta00178.CustomerSettings;

/**
 * Trang thành viên (khách đã đăng nhập).
 * <pre>
 * GET  /api/thanh-vien/tai-khoan?action=
 *      me                                 hồ sơ + hạng
 *      orders&amp;page=0&amp;size=10             lịch sử đơn
 *      invoice&amp;id=                         chi tiết 1 hóa đơn (dòng, lô, thanh toán, đổi trả)
 *      lots                               các lô đã mua (truy xuất)
 *      tier                               chi tiêu 12 tháng, phần chờ tính, hạng kế tiếp còn thiếu bao nhiêu
 *      consents                           lựa chọn nhận tin hiện tại
 *      tiers                              bảng các hạng (Sắt -> Thách Đấu) để vẽ thang hạng
 *      voucher                            ưu đãi của tôi: mã voucher cá nhân (phần voucher)
 * POST /api/thanh-vien/tai-khoan action=
 *      updateProfile   displayName, email, birthDate (yyyy-MM-dd)
 *      changePassword  currentPassword, password, confirmPassword
 *      consent         purpose (PROMOTION | ZALO_MESSAGE), granted (true/false)
 *      deleteAccount   password, confirm=XOA      ẩn danh hóa tài khoản, đăng xuất
 * </pre>
 * Đổi SĐT (OTP CHANGE_PHONE) để sau, hiện khách liên hệ cửa hàng.
 */
@WebServlet("/api/thanh-vien/tai-khoan")
public class CustomerPortalController extends BaseController {

    private final CustomerDAO customerDAO = new CustomerDAO();
    private final CustomerPortalDAO portalDAO = new CustomerPortalDAO();

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        Customer c = CustomerAuthController.requireCustomer(request);
        long id = c.getCustomerId();
        String action = text(request, "action");
        return switch (action == null ? "me" : action) {
            case "me" -> CustomerAuthController.describe(c);
            case "orders" -> {
                int page = Math.max(0, optional(request, "page", 0));
                int size = Math.min(50, Math.max(1, optional(request, "size", 10)));
                yield portalDAO.orders(id, page, size);
            }
            case "invoice" -> found(portalDAO.invoice(id, Long.parseLong(required(request, "id"))), "hóa đơn");
            case "lots" -> portalDAO.lots(id);
            case "tier" -> portalDAO.tier(id);
            case "consents" -> portalDAO.consents(id);
            case "voucher" -> service.voucher.VoucherReads.customerVouchers(id);   // "Ưu đãi của tôi" (phần voucher)
            case "tiers" -> customerDAO.listTiers().stream().filter(t -> Boolean.TRUE.equals(t.getIsActive()))
                    .map(t -> Map.<String, Object>of("tierCode", t.getTierCode(), "tierName", t.getTierName(),
                            "minSpend", t.getMinSpend(), "colorHex", t.getColorHex() == null ? "" : t.getColorHex()))
                    .toList();
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        };
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        Customer c = CustomerAuthController.requireCustomer(request);
        long id = c.getCustomerId();
        switch (action(request)) {
            case "updateProfile" -> {
                String name = required(request, "displayName").strip();
                if (name.length() < 2 || name.length() > 100) throw new IllegalArgumentException("Tên từ 2 đến 100 ký tự");
                String email = text(request, "email");
                if (email != null) {
                    email = email.strip().toLowerCase();
                    if (email.length() > 255 || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                        throw new IllegalArgumentException("Email không hợp lệ");
                    }
                }
                customerDAO.updateProfile(id, name, email, birthDate(text(request, "birthDate")));
                return ok("Đã lưu thông tin", "customer", CustomerAuthController.describe(customerDAO.findById(id)));
            }
            case "changePassword" -> {
                CustomerAccount acc = customerDAO.findAccount(id);
                if (acc == null || !PasswordHasher.verify(request.getParameter("currentPassword"), acc.getPasswordHash())) {
                    throw new ApiException(400, "Mật khẩu hiện tại không đúng");
                }
                String password = request.getParameter("password");
                PasswordHasher.validate(password);
                if (!password.equals(request.getParameter("confirmPassword"))) {
                    throw new IllegalArgumentException("Mật khẩu nhập lại không khớp");
                }
                customerDAO.updatePassword(id, PasswordHasher.hash(password));
                CustomerSession.revoke(id);            // máy khác đăng xuất
                CustomerSession.start(request, id);    // máy này giữ đăng nhập bằng phiên mới
                return ok("Đã đổi mật khẩu");
            }
            case "consent" -> {
                String purpose = required(request, "purpose");
                if (!"PROMOTION".equals(purpose) && !"ZALO_MESSAGE".equals(purpose)) {
                    throw new IllegalArgumentException("Mục đích không hợp lệ");
                }
                boolean granted = "true".equals(request.getParameter("granted"));
                customerDAO.addConsent(id, purpose, granted, CustomerSettings.get("customer.policy_version", "2026-12-09"),
                        clientIp(request), request.getHeader("User-Agent"));
                return ok(granted ? "Đã bật nhận tin" : "Đã tắt nhận tin", "consents", portalDAO.consents(id));
            }
            case "deleteAccount" -> {
                CustomerAccount acc = customerDAO.findAccount(id);
                if (acc == null || !PasswordHasher.verify(request.getParameter("password"), acc.getPasswordHash())) {
                    throw new ApiException(400, "Mật khẩu không đúng");
                }
                if (!"XOA".equals(request.getParameter("confirm"))) {
                    throw new IllegalArgumentException("Hãy gõ XOA để xác nhận xóa tài khoản");
                }
                portalDAO.anonymize(id);
                CustomerSession.revoke(id);
                CustomerSession.logout(request);
                return ok("Đã xóa tài khoản. Hóa đơn cũ được giữ cho sổ sách nhưng không còn gắn với thông tin của bạn.");
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
    }

    private static LocalDate birthDate(String v) {
        if (v == null) return null;
        try {
            LocalDate d = LocalDate.parse(v.strip());
            if (d.isAfter(LocalDate.now()) || d.isBefore(LocalDate.of(1900, 1, 1))) {
                throw new IllegalArgumentException("Ngày sinh không hợp lệ");
            }
            return d;
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Ngày sinh không hợp lệ");
        }
    }

    private static String required(HttpServletRequest request, String name) {
        String v = text(request, name);
        if (v == null) throw new IllegalArgumentException("Thiếu " + name);
        return v;
    }

    private static int optional(HttpServletRequest request, String name, int def) {
        String v = text(request, name);
        return v == null ? def : Integer.parseInt(v.strip());
    }

    private static String clientIp(HttpServletRequest request) {
        String cf = request.getHeader("CF-Connecting-IP");
        if (cf != null && cf.strip().matches("[0-9A-Fa-f:.]{3,45}")) return cf.strip();
        String ip = request.getRemoteAddr();
        if (ip == null) return null;
        int zone = ip.indexOf('%');
        return zone >= 0 ? ip.substring(0, zone) : ip;
    }
}
