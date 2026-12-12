package controllers.longdtta00178;

import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.CustomerAdminDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import service.longdtta00178.TierService;
import util.longdtta00178.CustomerSession;

/**
 * Trang Khách hàng thành viên của chủ cửa hàng (quyền CUSTOMER_MANAGE – AuthFilter kiểm tra).
 * <pre>
 * GET  /api/khach-hang-quan-ly?action=list&amp;q=&amp;tier=&amp;status=&amp;page=0&amp;size=20
 * GET  /api/khach-hang-quan-ly?action=detail&amp;id=
 * GET  /api/khach-hang-quan-ly?action=reorder              12/12 khách quen sắp hết cà phê
 * POST /api/khach-hang-quan-ly action=lock    id, note    khóa (khách bị đăng xuất ngay)
 * POST /api/khach-hang-quan-ly action=unlock  id, note
 * POST /api/khach-hang-quan-ly action=runTier             xét hạng ngay (không đợi 2 giờ sáng)
 * </pre>
 */
@WebServlet("/api/khach-hang-quan-ly")
public class CustomerAdminController extends BaseController {

    private final CustomerAdminDAO dao = new CustomerAdminDAO();

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        return switch (action(request)) {
            case "list" -> dao.list(text(request, "q"), text(request, "tier"), text(request, "status"),
                    Math.max(0, num(request, "page", 0)), Math.min(100, Math.max(1, num(request, "size", 20))));
            case "detail" -> found(dao.detail(Long.parseLong(required(request, "id"))), "khách hàng");
            case "reorder" -> dao.reorder();
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        };
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        int userId = currentUserId(request);
        switch (action(request)) {
            case "lock", "unlock" -> {
                boolean lock = "lock".equals(action(request));
                long id = Long.parseLong(required(request, "id"));
                String note = text(request, "note");
                if (lock && (note == null || note.strip().length() < 3)) {
                    throw new IllegalArgumentException("Hãy ghi lý do khóa");
                }
                dao.setStatus(id, lock, note == null ? null : note.strip(), userId);
                if (lock) CustomerSession.revoke(id);
                return ok(lock ? "Đã khóa tài khoản khách" : "Đã mở khóa tài khoản khách");
            }
            case "runTier" -> {
                TierService.Result r = TierJob.runNow();
                return ok("Đã xét hạng " + r.checked() + " khách: lên " + r.up() + ", giữ " + r.keep()
                        + ", xuống " + r.down() + (r.failed() > 0 ? ", lỗi " + r.failed() : ""));
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
    }

    private static String required(HttpServletRequest request, String name) {
        String v = text(request, name);
        if (v == null) throw new IllegalArgumentException("Thiếu " + name);
        return v;
    }

    private static int num(HttpServletRequest request, String name, int def) {
        String v = text(request, name);
        return v == null ? def : Integer.parseInt(v.strip());
    }
}
