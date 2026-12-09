package filters.longdtta00178;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Chỉ nhận request đi qua Cloudflare (chặn truy cập thẳng vào địa chỉ *.onrender.com để vượt tường lửa).
 * Cloudflare gắn header bí mật X-Origin-Secret vào mọi request bằng Transform Rule; filter so với biến môi
 * trường ORIGIN_SECRET (hoặc -DORIGIN_SECRET). Chưa đặt biến (máy local, chưa cấu hình Cloudflare) thì bỏ qua.
 * /healthz luôn trả "ok" (Health Check Path của Render).
 * Khai báo trong web.xml (không dùng @WebFilter) để chạy TRƯỚC mọi filter khác.
 */
public class OriginGuardFilter implements Filter {

    public static final String HEADER = "X-Origin-Secret";

    private static byte[] secret() {
        String s = System.getProperty("ORIGIN_SECRET");
        if (s == null || s.isBlank()) s = System.getenv("ORIGIN_SECRET");
        return s == null || s.isBlank() ? null : s.strip().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        // Kiểm tra sức khỏe của Render gọi thẳng vào máy, không qua Cloudflare: trả OK, không chạm DB / phiên
        if ("/healthz".equals(request.getRequestURI().substring(request.getContextPath().length()))) {
            res.setContentType("text/plain;charset=UTF-8");
            res.getWriter().write("ok");
            return;
        }
        byte[] expect = secret();
        if (expect != null) {
            String got = request.getHeader(HEADER);
            if (got == null || !MessageDigest.isEqual(expect, got.strip().getBytes(StandardCharsets.UTF_8))) {
                HttpServletResponse response = (HttpServletResponse) res;
                response.setStatus(403);
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("Forbidden");
                return;
            }
        }
        chain.doFilter(req, res);
    }
}
