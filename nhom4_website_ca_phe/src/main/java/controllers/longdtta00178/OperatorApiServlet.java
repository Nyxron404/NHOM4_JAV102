package controllers.longdtta00178;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.AuthSession;
import controllers.minhpvth08530.BaseController;
import dao.longdtta00178.OperatorDAO;
import dao.minhpvth08530.DBContext;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import models.longdtta00178.CurrentOperator;
import service.longdtta00178.PinService;
import util.longdtta00178.OperatorContext;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * PIN người giữ quầy + quản lý nhân viên quầy.
 * <pre>
 * GET  /api/operator                        trạng thái khóa, người đang giữ quầy, bộ ký tự PIN
 * GET  /api/operator?action=staff           (chủ) danh sách nhân viên quầy
 * POST /api/operator action=unlock  pin     mở khóa / đổi người
 * POST /api/operator action=lock            khóa ngay (nút "Khóa / Đổi người")
 * POST /api/operator action=ping    active  giữ phiên; active=true mới tính là có thao tác
 * POST /api/operator action=createStaff fullName   (chủ) tạo nhân viên, trả PIN 1 lần
 * POST /api/operator action=resetPin operatorId    (chủ) cấp lại PIN
 * POST /api/operator action=deactivate operatorId  (chủ) ngừng hoạt động
 * </pre>
 */
@WebServlet("/api/operator")
public class OperatorApiServlet extends BaseController {

    private static final String PERM_MANAGE = "OPERATOR_MANAGE";
    private final PinService pinService = new PinService();
    private final OperatorDAO dao = new OperatorDAO();

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        HttpSession s = session(request);
        if ("staff".equals(request.getParameter("action"))) {
            requireManage(s);
            return dao.listStaff();
        }
        CurrentOperator op = OperatorContext.checkIdle(s);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("isOwner", OperatorContext.isOwner(s));
        d.put("locked", op == null);
        d.put("operatorName", op == null ? null : op.getFullName());
        d.put("operatorCode", op == null ? null : op.getOperatorCode());
        d.put("charset", OperatorContext.setting("pin.charset"));
        d.put("length", OperatorContext.settingInt("pin.length", 6));
        d.put("idleMinutes", OperatorContext.settingInt("pos.lock_idle_minutes", 15));
        d.put("maxFailed", OperatorContext.settingInt("pin.max_failed", 5));
        if (op == null && !OperatorContext.isOwner(s)) {
            // Thông tin cho màn khóa: lý do khóa, người trực trước, PIN đang bị khóa tạm còn bao nhiêu giây
            d.put("lockReason", s.getAttribute(OperatorContext.LOCK_REASON));
            Integer prev = (Integer) s.getAttribute(OperatorContext.PREV);
            try (Connection c = DBContext.getConnection()) {
                if (prev != null) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "SELECT operator_code, full_name FROM operators WHERE operator_id = ?")) {
                        ps.setInt(1, prev);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                d.put("prevOperatorCode", rs.getString(1));
                                d.put("prevOperatorName", rs.getString(2));
                            }
                        }
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("""
                        SELECT COALESCE(CEIL(EXTRACT(EPOCH FROM (pin_locked_until - now())))::int, 0)
                        FROM users WHERE user_id = ?
                        """)) {
                    ps.setInt(1, (Integer) s.getAttribute(AuthSession.USER_ID));
                    try (ResultSet rs = ps.executeQuery()) {
                        d.put("pinLockedSeconds", rs.next() ? Math.max(0, rs.getInt(1)) : 0);
                    }
                }
            }
        }
        return d;
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        HttpSession s = session(request);
        int userId = (Integer) s.getAttribute(AuthSession.USER_ID);
        switch (action(request)) {
            case "unlock":
                return unlock(request, s, userId);
            case "lock": {
                CurrentOperator op = (CurrentOperator) s.getAttribute(OperatorContext.CUR);
                if (op != null && !OperatorContext.isOwner(s)) {
                    s.setAttribute(OperatorContext.PREV, op.getOperatorId());
                    s.setAttribute(OperatorContext.LOCK_REASON, "MANUAL");
                    s.removeAttribute(OperatorContext.CUR);
                    try (Connection c = DBContext.getConnection()) {
                        OperatorDAO.audit(c, userId, op.getOperatorId(), "OPERATOR_LOCK", "operators",
                                (long) op.getOperatorId(), null);
                    }
                }
                return Map.of("locked", !OperatorContext.isOwner(s));
            }
            case "ping": {
                CurrentOperator op = OperatorContext.checkIdle(s);
                if (op != null && "true".equals(request.getParameter("active"))) {
                    s.setAttribute(OperatorContext.LAST, System.currentTimeMillis());
                }
                return Map.of("locked", op == null);
            }
            case "createStaff": {
                requireManage(s);
                String pin = pinService.createStaff(request.getParameter("fullName"), userId);
                return ok("Đã tạo nhân viên. Đưa PIN cho nhân viên, PIN chỉ hiện 1 lần", "pin", pin);
            }
            case "resetPin": {
                requireManage(s);
                String pin = pinService.resetPin(requiredInt(request, "operatorId", "nhân viên"), userId);
                return ok("Đã cấp PIN mới, PIN cũ hết hiệu lực", "pin", pin);
            }
            case "deactivate":
                requireManage(s);
                dao.deactivate(requiredInt(request, "operatorId", "nhân viên"), userId);
                return ok("Đã ngừng hoạt động nhân viên");
            default:
                throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
    }

    private Object unlock(HttpServletRequest request, HttpSession s, int userId) throws Exception {
        if (OperatorContext.isOwner(s)) throw new IllegalArgumentException("Tài khoản chủ không cần nhập PIN");
        PinService.Result r = pinService.verify(userId, request.getParameter("pin"));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("status", r.status.name());
        if (r.status == PinService.Status.OK) {
            Integer prev = (Integer) s.getAttribute(OperatorContext.PREV);
            boolean switched = prev != null && prev != r.operator.getOperatorId();
            s.setAttribute(OperatorContext.CUR, r.operator);
            s.setAttribute(OperatorContext.LAST, System.currentTimeMillis());
            s.setAttribute(OperatorContext.PREV, r.operator.getOperatorId());
            try (Connection c = DBContext.getConnection()) {
                OperatorDAO.audit(c, userId, r.operator.getOperatorId(),
                        switched ? "OPERATOR_SWITCH" : "OPERATOR_UNLOCK", "operators",
                        (long) r.operator.getOperatorId(), switched ? "{\"fromOperatorId\":" + prev + "}" : null);
            }
            d.put("operatorName", r.operator.getFullName());
            d.put("operatorCode", r.operator.getOperatorCode());
            d.put("switched", switched);
        } else if (r.status == PinService.Status.WRONG) {
            d.put("remainingAttempts", r.remainingAttempts);
            d.put("maxFailed", OperatorContext.settingInt("pin.max_failed", 5));
        } else {
            d.put("lockedSeconds", r.lockedSeconds);
        }
        return d;
    }

    private static HttpSession session(HttpServletRequest request) {
        HttpSession s = AuthSession.current(request);
        if (s == null) throw new ApiException(401, "Phiên đăng nhập đã hết, hãy đăng nhập lại");
        return s;
    }

    private static void requireManage(HttpSession s) {
        if (!AuthSession.can(s, PERM_MANAGE)) throw new ApiException(403, "Chỉ chủ cửa hàng quản lý nhân viên quầy");
    }
}