package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

import dao.hieulnmth08470.FlavorModifierDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 12/12 "Thử tính" điểm hương vị ước tính: chọn loài / giống / vùng / sơ chế / mức rang,
 * trả bảng cộng dồn từng yếu tố để thấy điểm được tính ra sao.
 * <pre>
 * GET /api/danh-muc/thu-tinh?speciesId=&varietyId=&regionId=&processId=&roastLevelId=
 *   -> {"rows":[{factor,name,declared,aroma..aftertaste,note}], "total":{aroma..}, "altitudeWarning": "..."|null}
 * </pre>
 * Trang Sản phẩm cũng gọi để hiện cảnh báo lệch độ cao (quyền CATALOG_MANAGE hoặc PRODUCT_MANAGE, xem AuthFilter).
 */
@WebServlet("/api/danh-muc/thu-tinh")
public class FlavorPreviewServlet extends HttpServlet {

    private final FlavorModifierDAO dao = new FlavorModifierDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setCharacterEncoding("UTF-8");
        Integer species = Form.parseId(req.getParameter("speciesId"));
        Integer variety = Form.parseId(req.getParameter("varietyId"));
        Integer region = Form.parseId(req.getParameter("regionId"));
        Integer process = Form.parseId(req.getParameter("processId"));
        Integer roast = Form.parseId(req.getParameter("roastLevelId"));
        try {
            Map<String, Object> data = dao.breakdown(species, variety, region, process, roast);
            data.put("altitudeWarning", dao.altitudeWarning(variety, region));
            Json.send(resp, 200, data);
        } catch (SQLException e) {
            e.printStackTrace();
            Json.send(resp, 500, Map.of("ok", false, "message", "Không tính được điểm ước tính, vui lòng thử lại"));
        }
    }
}
