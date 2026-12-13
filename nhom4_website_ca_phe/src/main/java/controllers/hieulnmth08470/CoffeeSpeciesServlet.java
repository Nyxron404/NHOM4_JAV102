package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.CatalogExtraDAO;
import dao.hieulnmth08470.CatalogExtraDAO.Attr;

import dao.hieulnmth08470.CoffeeSpeciesDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.hieulnmth08470.catalog.CoffeeSpecies;

/** UC 22-25: Xem / Thêm / Sửa / Xóa loài cà phê. */
// Địa chỉ API: trang danh mục gọi fetch('/api/danh-muc/loai-ca-phe')
@WebServlet("/api/danh-muc/loai-ca-phe")
// Kế thừa CrudServlet: phần GET/POST, kiểm quyền, trả JSON đã viết sẵn ở lớp cha
public class CoffeeSpeciesServlet extends CrudServlet<CoffeeSpecies> {

    // DAO làm việc với bảng coffee_species
    private final CoffeeSpeciesDAO dao = new CoffeeSpeciesDAO();

    // Tên dùng trong câu thông báo (VD: "Đã thêm loài cà phê mới")
    @Override protected String label() { return "loài cà phê"; }

    // UC22 Xem danh sách loài: lọc theo ô tìm kiếm q
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // items = danh sách loài khớp từ khóa (Form.clean bỏ khoảng trắng thừa, rỗng -> null)
        data.put("items", dao.search(Form.clean(req.getParameter("q"))));
        // usage = {mã loài: số giống đang dùng} để trang hiện "đang dùng" và khóa nút xóa
        data.put("usage", dao.usageMap());
    }

    // UC23 Thêm: form trống
    @Override protected CoffeeSpecies newItem() { return new CoffeeSpecies(); }
    // UC24 Sửa: lấy 1 loài theo mã để đổ lên form
    @Override protected CoffeeSpecies findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form gửi lên thành đối tượng CoffeeSpecies (id = null khi thêm mới)
    @Override
    protected CoffeeSpecies bind(Form f, Integer id) {
        CoffeeSpecies s = new CoffeeSpecies();
        s.setSpeciesId(id);
        // Tên loài: bắt buộc, kiểm độ dài (Form.name ghi lỗi vào ô speciesName nếu sai)
        s.setSpeciesName(f.name("speciesName", "Tên loài"));
        // Mô tả: không bắt buộc, 0 = không giới hạn độ dài riêng
        s.setDescription(f.optionalText("description", "Mô tả", 0));
        return s;
    }

    // UC23 lưu bản ghi mới / UC24 lưu thay đổi / UC25 xóa: chuyển thẳng cho DAO
    @Override protected void insert(CoffeeSpecies s) throws SQLException { dao.insert(s); }
    @Override protected Integer insertReturningId(CoffeeSpecies s) throws SQLException { return dao.insert(s); }

    // 12/12 Thông tin đặc trưng của loài + ảnh hưởng hương vị (factor SPECIES)
    private static final List<Attr> ATTRS = List.of(
            Attr.decimal("caffeineMinPct", "caffeine_min_pct", "Caffeine thấp nhất", 0, 5),
            Attr.decimal("caffeineMaxPct", "caffeine_max_pct", "Caffeine cao nhất", 0, 5),
            Attr.integer("altitudeMinM", "altitude_min_m", "Độ cao phù hợp thấp nhất", 0, 9000),
            Attr.integer("altitudeMaxM", "altitude_max_m", "Độ cao phù hợp cao nhất", 0, 9000),
            Attr.code("beanShape", "bean_shape", "Hình dạng hạt", "LONG_FLAT", "ROUND_SMALL", "LARGE_LONG", "OTHER"));
    @Override protected String table() { return "coffee_species"; }
    @Override protected String idColumn() { return "species_id"; }
    @Override protected List<Attr> attrs() { return ATTRS; }
    @Override protected String flavorFactor() { return "SPECIES"; }
    @Override protected void checkExtra(Map<String, Object> v, Map<String, String> errors) {
        CatalogExtraDAO.checkRange(v, "caffeineMinPct", "caffeineMaxPct", "Caffeine", errors);
        CatalogExtraDAO.checkRange(v, "altitudeMinM", "altitudeMaxM", "Độ cao phù hợp", errors);
    }
    @Override protected boolean update(CoffeeSpecies s) throws SQLException { return dao.update(s); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC25 Xóa: kiểm tra loài còn được giống cà phê dùng không
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Còn giống dùng -> trả lý do (CrudServlet trả 409, không xóa); null = được xóa
        return n > 0 ? "còn " + n + " giống cà phê thuộc loài này, hãy xóa hoặc chuyển các giống đó trước" : null;
    }
}
