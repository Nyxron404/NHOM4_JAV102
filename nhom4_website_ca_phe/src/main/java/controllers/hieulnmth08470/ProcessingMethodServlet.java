package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.Map;

import dao.hieulnmth08470.ProcessingMethodDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.hieulnmth08470.catalog.ProcessingMethod;

/** UC 30-33: Xem / Thêm / Sửa / Xóa phương pháp sơ chế. */
// Địa chỉ API cho trang danh mục, tab Phương pháp sơ chế
@WebServlet("/api/danh-muc/so-che")
// Kế thừa CrudServlet: GET/POST, kiểm quyền CATALOG_MANAGE, trả JSON
public class ProcessingMethodServlet extends CrudServlet<ProcessingMethod> {

    // DAO làm việc với bảng processing_methods
    private final ProcessingMethodDAO dao = new ProcessingMethodDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "phương pháp sơ chế"; }
    // [Danh mục cố định] chỉ đọc: tab đã bỏ khỏi thanh Phân loại, dữ liệu cố định trong CSDL
    @Override protected boolean readOnly() { return true; }

    // UC30 Xem danh sách phương pháp sơ chế, lọc theo ô tìm kiếm q
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // items = danh sách khớp từ khóa
        data.put("items", dao.search(Form.clean(req.getParameter("q"))));
        // usage = {mã phương pháp: số sản phẩm (biến thể) đang dùng}
        data.put("usage", dao.usageMap());
    }

    // UC31 Thêm: form trống
    @Override protected ProcessingMethod newItem() { return new ProcessingMethod(); }
    // UC32 Sửa: lấy 1 bản ghi theo mã
    @Override protected ProcessingMethod findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng ProcessingMethod (id = null khi thêm)
    @Override
    protected ProcessingMethod bind(Form f, Integer id) {
        ProcessingMethod m = new ProcessingMethod();
        m.setProcessId(id);
        // Tên phương pháp: bắt buộc, kiểm độ dài
        m.setProcessName(f.name("processName", "Tên phương pháp"));
        // Mô tả: không bắt buộc
        m.setDescription(f.optionalText("description", "Mô tả", 0));
        return m;
    }

    // UC31 thêm / UC32 sửa / UC33 xóa: gọi DAO
    @Override protected void insert(ProcessingMethod m) throws SQLException { dao.insert(m); }
    @Override protected boolean update(ProcessingMethod m) throws SQLException { return dao.update(m); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC33 Xóa: chặn nếu còn sản phẩm dùng phương pháp này
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null nếu xóa được
        return n > 0 ? "đang được dùng bởi " + n + " sản phẩm" : null;
    }
}
