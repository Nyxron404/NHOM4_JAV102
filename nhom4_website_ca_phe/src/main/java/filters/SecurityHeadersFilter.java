package filters;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;

/**
 * Header bảo mật cho mọi phản hồi (trang, API, ảnh).
 * <ul>
 *   <li>X-Content-Type-Options: nosniff - trình duyệt không tự đoán kiểu file (chặn chạy JS giả dạng ảnh).</li>
 *   <li>X-Frame-Options: SAMEORIGIN - trang web khác không nhúng được trang quản trị vào iframe để lừa bấm.</li>
 *   <li>Referrer-Policy - không lộ đường dẫn đầy đủ (mã đơn, tham số) khi bấm link ra ngoài.</li>
 *   <li>Permissions-Policy - chỉ trang của mình được dùng camera (quét QR, chụp ảnh bao bì); tắt micro, định vị.</li>
 *   <li>Strict-Transport-Security - chỉ gửi khi request là HTTPS (Render), local http không bị ép.</li>
 * </ul>
 * Không đặt Content-Security-Policy vì các trang còn dùng script/style viết thẳng trong HTML.
 */
@WebFilter("/*")
public class SecurityHeadersFilter implements Filter {

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletResponse http = (HttpServletResponse) response;
        http.setHeader("X-Content-Type-Options", "nosniff");
        http.setHeader("X-Frame-Options", "SAMEORIGIN");
        http.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");
        http.setHeader("Permissions-Policy", "camera=(self), microphone=(), geolocation=()");
        if (request.isSecure()) {
            http.setHeader("Strict-Transport-Security", "max-age=15552000");
        }
        chain.doFilter(request, response);
    }
}
