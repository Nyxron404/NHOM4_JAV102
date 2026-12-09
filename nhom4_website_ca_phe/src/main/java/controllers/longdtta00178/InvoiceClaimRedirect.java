package controllers.longdtta00178;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import dao.longdtta00178.InvoiceClaimDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Đường dẫn ngắn trong QR hóa đơn: /hd/&lt;token&gt; -> trang nhận đơn /thanh-vien/nhan-don.html?t=&lt;token&gt;.
 * Trang đó (giai đoạn giao diện) gọi /api/thanh-vien/hoa-don để xem trước, rồi đăng nhập / đăng ký và nhận đơn.
 */
@WebServlet("/hd/*")
public class InvoiceClaimRedirect extends HttpServlet {

    public static final String PAGE = "/thanh-vien/nhan-don.html";

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String info = req.getPathInfo();
        String token = info == null ? "" : info.replaceFirst("^/", "");
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("Referrer-Policy", "no-referrer");
        if (!InvoiceClaimDAO.validToken(token)) {
            resp.sendRedirect(req.getContextPath() + PAGE + "?t=invalid");
            return;
        }
        resp.sendRedirect(req.getContextPath() + PAGE + "?t=" + URLEncoder.encode(token, StandardCharsets.UTF_8));
    }
}
