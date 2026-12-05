package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.VariantGrindDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * UC Gán độ xay theo biến thể cà phê (nguyên hạt / xay sẵn), gợi ý tự động nhưng vẫn chỉnh tay được.
 * <pre>
 * GET  /api/danh-muc/gan-do-xay?q=..&amp;speciesId=..  -> {"items":[biến thể], "speciesList":[...]}
 * GET  /api/danh-muc/gan-do-xay?id=7                -> {"variant", "grinds", "brews", "offers", "packages"}
 * POST action=save&amp;id=7&amp;grind=3&amp;grind=5&amp;defaultGrind=3 -> lưu độ xay được bán
 * </pre>
 * Xem: AuthFilter đã yêu cầu đăng nhập + quyền CATALOG_MANAGE cho /api/danh-muc; POST kiểm tra lại như CrudServlet.
 */
@WebServlet("/api/danh-muc/gan-do-xay")
public class VariantGrindServlet extends HttpServlet {

    private final VariantGrindDAO dao = new VariantGrindDAO();

    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp)
            throws jakarta.servlet.ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setCharacterEncoding("UTF-8");
        super.service(req, resp);
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            if (req.getParameter("id") != null) {
                // Chi tiết 1 biến thể: các độ xay kèm phù hợp / làm được / gợi ý / đang chọn
                Integer id = Form.parseId(req.getParameter("id"));
                Map<String, Object> data = id == null ? null : dao.detail(id);
                if (data == null) {
                    CrudServlet.fail(resp, 404, "Không tìm thấy biến thể cà phê");
                } else {
                    Json.send(resp, 200, data);
                }
                return;
            }
            // Danh sách biến thể, lọc theo từ khóa và loài
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("items", dao.variants(Form.clean(req.getParameter("q")), Form.parseId(req.getParameter("speciesId"))));
            data.put("speciesList", dao.species());
            Json.send(resp, 200, data);
        } catch (SQLException e) {
            e.printStackTrace();
            CrudServlet.fail(resp, 500, CrudServlet.dbMessage(e));
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        // Kiểm tra phiên + quyền giống CrudServlet
        jakarta.servlet.http.HttpSession session = controllers.minhpvth08530.AuthSession.current(req);
        if (session == null) {
            CrudServlet.fail(resp, 401, "Phiên đăng nhập đã hết, hãy đăng nhập lại");
            return;
        }
        if (!controllers.minhpvth08530.AuthSession.can(session, CrudServlet.MANAGE_PERMISSION)) {
            CrudServlet.fail(resp, 403, "Chỉ chủ cửa hàng (quyền quản lý danh mục) mới được gán độ xay");
            return;
        }
        if (!"save".equals(req.getParameter("action"))) {
            CrudServlet.fail(resp, 400, "Thao tác không hợp lệ");
            return;
        }
        Integer id = Form.parseId(req.getParameter("id"));
        if (id == null) {
            CrudServlet.fail(resp, 400, "Thiếu mã biến thể");
            return;
        }
        // Các ô tick gửi lên cùng tên "grind" (nhiều giá trị)
        List<Integer> grindIds = new ArrayList<>();
        String[] values = req.getParameterValues("grind");
        if (values != null) {
            for (String v : values) {
                Integer g = Form.parseId(v);
                if (g != null) grindIds.add(g);
            }
        }
        try {
            int n = dao.save(id, grindIds, Form.parseId(req.getParameter("defaultGrind")));
            CrudServlet.ok(resp, n == 0 ? "Đã bỏ toàn bộ độ xay của biến thể" : "Đã lưu " + n + " độ xay được bán");
        } catch (IllegalArgumentException e) {
            // Vi phạm quy tắc LÀM ĐƯỢC theo NCC
            CrudServlet.fail(resp, 400, e.getMessage());
        } catch (SQLException e) {
            e.printStackTrace();
            CrudServlet.fail(resp, 500, CrudServlet.dbMessage(e));
        }
    }
}
