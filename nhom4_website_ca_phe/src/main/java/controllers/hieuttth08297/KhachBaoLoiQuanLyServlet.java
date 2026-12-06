package controllers.hieuttth08297;

import controllers.minhpvth08530.AuthSession;
import dao.hieuttth08297.KhachBaoLoiDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

@WebServlet("/api/qr-invalid-reports")
public class KhachBaoLoiQuanLyServlet extends HttpServlet {

    private static final Logger LOG = Logger.getLogger(KhachBaoLoiQuanLyServlet.class.getName());
    private static final String PRODUCT_MANAGE = "PRODUCT_MANAGE";
    private final KhachBaoLoiDAO dao = new KhachBaoLoiDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        if (!authorize(req, resp)) return;
        String status = req.getParameter("status");
        status = status == null || status.isBlank() ? "NEW" : status.strip().toUpperCase(Locale.ROOT);
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("data", dao.findAll(status));
            KhachJson.send(resp, 200, body);
        } catch (IllegalArgumentException e) {
            KhachJson.error(resp, 400, "INVALID_STATUS", e.getMessage());
        } catch (SQLException e) {
            LOG.log(Level.SEVERE, "Không tải được danh sách báo cáo QR", e);
            KhachJson.error(resp, 503, "SERVER_ERROR", "Không tải được báo cáo, vui lòng thử lại.");
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        String action = req.getParameter("action");
        if ("report".equals(action)) {
            Integer userId = AuthSession.userId(req);
            if (userId == null) {
                KhachJson.error(resp, 401, "UNAUTHORIZED", "Phiên đăng nhập đã hết, hãy đăng nhập lại.");
                return;
            }
            try {
                int productId = Integer.parseInt(req.getParameter("productId"));
                if (productId <= 0) throw new NumberFormatException();
                String note = cut(req.getParameter("note"), 500);
                dao.reportProductQr(productId, note, req.getRemoteAddr(), userId);
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("ok", true);
                body.put("message", "Đã gửi báo cáo QR cho quản trị viên.");
                KhachJson.send(resp, 200, body);
            } catch (NumberFormatException e) {
                KhachJson.error(resp, 400, "INVALID_PRODUCT", "Mã sản phẩm không hợp lệ.");
            } catch (IllegalArgumentException e) {
                KhachJson.error(resp, 404, "PRODUCT_NOT_FOUND", e.getMessage());
            } catch (SQLException e) {
                LOG.log(Level.SEVERE, "Không gửi được báo cáo QR từ nhân viên", e);
                String message = requiresQrReportMigration(e)
                        ? "Cơ sở dữ liệu chưa cập nhật cho tính năng QR. Hãy áp dụng migration_2026-12-07_qr_report_notifications.sql."
                        : "Chưa gửi được báo cáo, vui lòng thử lại.";
                KhachJson.error(resp, 503, "SERVER_ERROR", message);
            }
            return;
        }
        if (!authorize(req, resp)) return;
        if (!"resolve".equals(action)) {
            KhachJson.error(resp, 400, "INVALID_ACTION", "Thao tác báo cáo không hợp lệ.");
            return;
        }
        try {
            long reportId = Long.parseLong(req.getParameter("id"));
            if (reportId <= 0) throw new NumberFormatException();
            int userId = AuthSession.userId(req);
            dao.resolve(reportId, userId);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("message", "Đã đánh dấu báo cáo QR là đã xử lý.");
            KhachJson.send(resp, 200, body);
        } catch (NumberFormatException e) {
            KhachJson.error(resp, 400, "INVALID_ID", "Mã báo cáo không hợp lệ.");
        } catch (IllegalStateException e) {
            KhachJson.error(resp, 409, "ALREADY_RESOLVED", e.getMessage());
        } catch (SQLException e) {
            LOG.log(Level.SEVERE, "Không xử lý được báo cáo QR", e);
            KhachJson.error(resp, 503, "SERVER_ERROR", "Không xử lý được báo cáo, vui lòng thử lại.");
        }
    }

    private static String cut(String value, int maxLength) {
        if (value == null) return null;
        String trimmed = value.strip();
        if (trimmed.isEmpty()) return null;
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private static boolean requiresQrReportMigration(SQLException exception) {
        for (SQLException current = exception; current != null; current = current.getNextException()) {
            if ("42703".equals(current.getSQLState()) || "42P01".equals(current.getSQLState())) return true;
            if ("23514".equals(current.getSQLState())
                    && String.valueOf(current.getMessage()).contains("ck_notif_")) return true;
        }
        return false;
    }

    private boolean authorize(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        var session = AuthSession.current(req);
        if (session == null) {
            KhachJson.error(resp, 401, "UNAUTHORIZED", "Phiên đăng nhập đã hết, hãy đăng nhập lại.");
            return false;
        }
        if (!AuthSession.can(session, PRODUCT_MANAGE)) {
            KhachJson.error(resp, 403, "FORBIDDEN", "Bạn không có quyền quản lý báo cáo QR.");
            return false;
        }
        return true;
    }
}
