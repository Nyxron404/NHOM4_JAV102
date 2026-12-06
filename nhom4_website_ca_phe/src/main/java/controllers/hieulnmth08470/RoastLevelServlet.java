package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.Map;

import dao.hieulnmth08470.RoastLevelDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.hieulnmth08470.catalog.RoastLevel;

/** UC 34-37: Xem / Thêm / Sửa / Xóa mức rang. */
// Địa chỉ API cho tab Mức rang
@WebServlet("/api/danh-muc/muc-rang")
// Kế thừa CrudServlet: GET/POST, kiểm quyền, trả JSON
public class RoastLevelServlet extends CrudServlet<RoastLevel> {

    // DAO làm việc với bảng roast_levels
    private final RoastLevelDAO dao = new RoastLevelDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "mức rang"; }
    // [Danh mục cố định] chỉ đọc: tab đã bỏ khỏi thanh Phân loại, dữ liệu cố định trong CSDL
    @Override protected boolean readOnly() { return true; }

    // UC34 Xem danh sách mức rang, lọc theo ô tìm kiếm q
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // items = danh sách mức rang khớp từ khóa
        data.put("items", dao.search(Form.clean(req.getParameter("q"))));
        // usage = {mã mức rang: số sản phẩm đang dùng}
        data.put("usage", dao.usageMap());
    }

    // UC35 Thêm
    /** Form thêm mới gợi ý sẵn thứ tự kế tiếp. */
    @Override
    protected RoastLevel newItem() throws SQLException {
        RoastLevel r = new RoastLevel();
        // Điền sẵn thứ tự = thứ tự lớn nhất hiện có + 1
        r.setSortOrder(dao.nextSortOrder());
        return r;
    }

    // UC36 Sửa: lấy 1 mức rang theo mã
    @Override protected RoastLevel findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng RoastLevel
    @Override
    protected RoastLevel bind(Form f, Integer id) throws SQLException {
        RoastLevel r = new RoastLevel();
        r.setRoastLevelId(id);
        // Tên mức rang: bắt buộc, kiểm độ dài
        r.setRoastName(f.name("roastName", "Tên mức rang"));
        // Thứ tự: không bắt buộc, số nguyên 1..32767
        Integer order = f.integer("sortOrder", "Thứ tự", false, 1, Short.MAX_VALUE);   // cột SMALLINT
        // Bỏ trống thứ tự -> tự lấy số kế tiếp
        r.setSortOrder(order != null ? order : dao.nextSortOrder());
        // Mô tả: không bắt buộc
        r.setDescription(f.optionalText("description", "Mô tả", 0));
        return r;
    }

    // UC35 thêm / UC36 sửa / UC37 xóa: gọi DAO
    @Override protected void insert(RoastLevel r) throws SQLException { dao.insert(r); }
    @Override protected boolean update(RoastLevel r) throws SQLException { return dao.update(r); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC37 Xóa: chặn nếu còn sản phẩm dùng mức rang này
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null nếu xóa được
        return n > 0 ? "đang được dùng bởi " + n + " sản phẩm" : null;
    }
}
