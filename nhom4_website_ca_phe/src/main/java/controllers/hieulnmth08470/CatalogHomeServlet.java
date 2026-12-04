package controllers.hieulnmth08470;

import java.io.IOException;

import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Địa chỉ cũ /danh-muc (bản JSP trước đây) -> chuyển sang trang mới pages/hieulnmth08470.html.
 * Giữ lại để link cũ / bookmark không bị lỗi 404.
 */
// Bắt cả /danh-muc và /danh-muc/ (địa chỉ của bản JSP cũ)
@WebServlet(urlPatterns = {"/danh-muc", "/danh-muc/"})
public class CatalogHomeServlet extends HttpServlet {

    // Mọi yêu cầu GET tới địa chỉ cũ đều chuyển hướng (302) sang trang danh mục mới
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        // getContextPath() = tên ứng dụng (VD /nhom4_website_ca_phe) để link đúng dù deploy ở đâu
        resp.sendRedirect(req.getContextPath() + "/pages/hieulnmth08470/hieulnmth08470.html");
    }
}
