package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.Map;

import dao.hieulnmth08470.GrindSizeDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.hieulnmth08470.catalog.GrindSize;

/** UC 42-45: Xem / Thêm / Sửa / Xóa độ xay (gồm cả dạng Nguyên hạt). */
// Địa chỉ API cho tab Độ xay
@WebServlet("/api/danh-muc/do-xay")
// Kế thừa CrudServlet: GET/POST, kiểm quyền, trả JSON
public class GrindSizeServlet extends CrudServlet<GrindSize> {

    // DAO làm việc với bảng grind_sizes
    private final GrindSizeDAO dao = new GrindSizeDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "độ xay"; }
    // [Danh mục cố định] chỉ đọc: tab đã bỏ khỏi thanh Phân loại, dữ liệu cố định trong CSDL
    @Override protected boolean readOnly() { return true; }

    // UC42 Xem danh sách độ xay, lọc theo ô tìm kiếm q
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // items = danh sách độ xay khớp từ khóa
        data.put("items", dao.search(Form.clean(req.getParameter("q"))));
        // usage = {mã độ xay: số biến thể đang dùng} ([3 lớp] độ xay nằm ở biến thể)
        data.put("usage", dao.usageMap());
    }

    // UC43 Thêm: giá trị mặc định của form
    @Override
    protected GrindSize newItem() throws SQLException {
        GrindSize g = new GrindSize();
        // Mặc định là hạt đã xay (không phải nguyên hạt)
        g.setIsWholeBean(false);
        // Điền sẵn thứ tự kế tiếp
        g.setSortOrder(dao.nextSortOrder());
        return g;
    }

    // UC44 Sửa: lấy 1 độ xay theo mã
    @Override protected GrindSize findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng GrindSize
    @Override
    protected GrindSize bind(Form f, Integer id) throws SQLException {
        GrindSize g = new GrindSize();
        g.setGrindSizeId(id);
        // Mã độ xay: bắt buộc, chỉ chữ in hoa / số / gạch nối
        g.setGrindCode(f.code("grindCode", "Mã độ xay"));
        // Tên độ xay: bắt buộc
        g.setGrindName(f.name("grindName", "Tên độ xay"));
        // Ô tick "Nguyên hạt"
        g.setIsWholeBean(f.checkbox("isWholeBean"));
        // Thứ tự: không bắt buộc, 1..32767
        Integer order = f.integer("sortOrder", "Thứ tự", false, 1, Short.MAX_VALUE);   // cột SMALLINT
        // Bỏ trống thứ tự -> tự lấy số kế tiếp
        g.setSortOrder(order != null ? order : dao.nextSortOrder());
        // Mô tả: không bắt buộc
        g.setDescription(f.optionalText("description", "Mô tả", 0));
        return g;
    }

    // UC43 thêm / UC44 sửa / UC45 xóa: gọi DAO
    @Override protected void insert(GrindSize g) throws SQLException { dao.insert(g); }
    @Override protected boolean update(GrindSize g) throws SQLException { return dao.update(g); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC45 Xóa: chặn nếu còn gói bán dùng độ xay này
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null
        return n > 0 ? "đang được dùng bởi " + n + " biến thể" : null;
    }
}
