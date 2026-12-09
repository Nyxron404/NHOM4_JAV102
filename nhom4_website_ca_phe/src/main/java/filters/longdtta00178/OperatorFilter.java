package filters.longdtta00178;

import controllers.minhpvth08530.AuthSession;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import models.longdtta00178.CurrentOperator;
import util.longdtta00178.OperatorContext;

import java.io.IOException;

/**
 * Màn khóa PIN cho tài khoản quầy dùng chung.
 * - Đang khóa (chưa nhập PIN / rảnh quá pos.lock_idle_minutes): mọi API trả 423, trang vẫn tải khung,
 *   shared.js hiện bàn phím PIN che màn hình.
 * - Mỗi request gắn operator_id vào ThreadLocal -> DBConnect gửi xuống DB -> cột operator_id tự điền.
 * Không phụ thuộc thứ tự với AuthFilter: chưa đăng nhập thì cho qua để AuthFilter xử lý.
 */
@WebFilter("/*")
public class OperatorFilter implements Filter {

    /** API vẫn gọi được khi đang khóa. */
    private static final String[] OPEN_API = {
        "/api/operator", "/api/auth", "/api/sepay/", "/api/khach/", "/api/thanh-vien/"
    };

    @Override
    public void doFilter(ServletRequest rq, ServletResponse rs, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) rq;
        HttpServletResponse resp = (HttpServletResponse) rs;
        String path = req.getRequestURI().substring(req.getContextPath().length());

        HttpSession s = AuthSession.current(req);
        if (s == null) {                       // chưa đăng nhập / webhook / trang khách
            OperatorContext.clear();
            chain.doFilter(rq, rs);
            return;
        }

        CurrentOperator op = OperatorContext.checkIdle(s);
        boolean api = path.startsWith("/api/");
        boolean open = isOpen(path);
        if (op == null && api && !open) {
            resp.setStatus(423);
            resp.setCharacterEncoding("UTF-8");
            resp.setContentType("application/json;charset=UTF-8");
            resp.setHeader("Cache-Control", "no-store");
            resp.getWriter().write("{\"ok\":false,\"locked\":true,\"error\":\"Màn hình đang khóa, nhập PIN để tiếp tục\"}");
            return;
        }
        // Thao tác ghi (POST) của người dùng tính là có hoạt động; GET tự động (thông báo, chờ SePay) thì không
        if (op != null && api && !open && "POST".equals(req.getMethod())) {
            s.setAttribute(OperatorContext.LAST, System.currentTimeMillis());
        }

        OperatorContext.bind(op == null ? null : op.getOperatorId());
        try {
            chain.doFilter(rq, rs);
        } finally {
            OperatorContext.clear();
        }
    }

    private static boolean isOpen(String path) {
        for (String p : OPEN_API) {
            if (path.equals(p) || path.startsWith(p.endsWith("/") ? p : p + "/") || path.startsWith(p + "?")) {
                return true;
            }
        }
        return false;
    }
}