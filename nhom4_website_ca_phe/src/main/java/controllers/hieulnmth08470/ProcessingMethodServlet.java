package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.CatalogExtraDAO;
import dao.hieulnmth08470.CatalogExtraDAO.Attr;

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
    // 12/12 mở lại cho sửa: sơ chế tham gia tính điểm hương vị nên chủ cần khai báo được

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
    @Override protected Integer insertReturningId(ProcessingMethod m) throws SQLException { return dao.insert(m); }

    // 12/12 Thông tin đặc trưng của sơ chế (khâu xử lý quả ở nông trại) + ảnh hưởng hương vị (factor PROCESS)
    private static final List<Attr> ATTRS = List.of(
            Attr.code("processGroup", "process_group", "Nhóm sơ chế", "WASHED", "NATURAL", "SEMI", "CONTROLLED"),
            Attr.code("fermentation", "fermentation", "Kiểu lên men", "NONE", "AEROBIC", "ANAEROBIC", "CARBONIC", "YEAST"),
            Attr.integer("fermentHoursMin", "ferment_hours_min", "Thời gian lên men ít nhất", 0, 1000),
            Attr.integer("fermentHoursMax", "ferment_hours_max", "Thời gian lên men nhiều nhất", 0, 1000),
            Attr.code("mucilage", "mucilage", "Mức giữ lớp nhớt", "NONE", "LOW", "MEDIUM", "HIGH", "FULL", "WHOLE_CHERRY"),
            Attr.integer("dryingDaysMin", "drying_days_min", "Thời gian phơi ít nhất", 0, 365),
            Attr.integer("dryingDaysMax", "drying_days_max", "Thời gian phơi nhiều nhất", 0, 365));
    @Override protected String table() { return "processing_methods"; }
    @Override protected String idColumn() { return "process_id"; }
    @Override protected List<Attr> attrs() { return ATTRS; }
    @Override protected String flavorFactor() { return "PROCESS"; }
    @Override protected void checkExtra(Map<String, Object> v, Map<String, String> errors) {
        CatalogExtraDAO.checkRange(v, "fermentHoursMin", "fermentHoursMax", "Thời gian lên men", errors);
        CatalogExtraDAO.checkRange(v, "dryingDaysMin", "dryingDaysMax", "Thời gian phơi", errors);
    }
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
