package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.CatalogExtraDAO;
import dao.hieulnmth08470.CatalogExtraDAO.Attr;
import dao.hieulnmth08470.CoffeeSpeciesDAO;
import dao.hieulnmth08470.CoffeeVarietyDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.hieulnmth08470.catalog.CoffeeSpecies;
import models.hieulnmth08470.catalog.CoffeeVariety;

/** UC 26-29: Xem / Thêm / Sửa / Xóa giống cà phê (mỗi giống thuộc 1 loài). */
// Địa chỉ API cho tab Giống cà phê
@WebServlet("/api/danh-muc/giong-ca-phe")
// Kế thừa CrudServlet: GET/POST, kiểm quyền, trả JSON
public class CoffeeVarietyServlet extends CrudServlet<CoffeeVariety> {

    // DAO bảng coffee_varieties
    private final CoffeeVarietyDAO dao = new CoffeeVarietyDAO();
    // DAO bảng coffee_species, dùng để đổ ô chọn loài
    private final CoffeeSpeciesDAO speciesDao = new CoffeeSpeciesDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "giống cà phê"; }

    // UC26 Xem danh sách giống, lọc theo từ khóa và theo loài
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // Mã loài đang lọc (null = tất cả loài)
        Integer speciesId = Form.parseId(req.getParameter("speciesId"));
        // items = danh sách giống khớp từ khóa + loài
        data.put("items", dao.search(Form.clean(req.getParameter("q")), speciesId));
        // usage = {mã giống: số sản phẩm đang dùng}
        data.put("usage", dao.usageMap());
        // Trả lại loài đang lọc để trang giữ lựa chọn
        data.put("speciesId", speciesId);

        // Danh sách loài cho ô chọn trên form và bộ lọc
        List<CoffeeSpecies> species = speciesDao.getAll();
        // Map {mã loài: tên loài} để bảng hiện tên loài theo mã
        Map<Integer, String> speciesNames = new LinkedHashMap<>();
        for (CoffeeSpecies s : species) speciesNames.put(s.getSpeciesId(), s.getSpeciesName());
        data.put("speciesList", species);
        data.put("speciesNames", speciesNames);
    }

    // UC27 Thêm: form trống
    @Override protected CoffeeVariety newItem() { return new CoffeeVariety(); }
    // UC28 Sửa: lấy 1 giống theo mã
    @Override protected CoffeeVariety findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng CoffeeVariety
    @Override
    protected CoffeeVariety bind(Form f, Integer id) {
        CoffeeVariety v = new CoffeeVariety();
        v.setVarietyId(id);
        // Loài cà phê: bắt buộc chọn
        v.setSpeciesId(f.select("speciesId", "loài cà phê"));
        // Tên giống: bắt buộc
        v.setVarietyName(f.name("varietyName", "Tên giống"));
        // Mô tả: không bắt buộc
        v.setDescription(f.optionalText("description", "Mô tả", 0));
        return v;
    }

    // UC27 thêm / UC28 sửa / UC29 xóa: gọi DAO
    @Override protected void insert(CoffeeVariety v) throws SQLException { dao.insert(v); }
    @Override protected Integer insertReturningId(CoffeeVariety v) throws SQLException { return dao.insert(v); }

    // 12/12 Thông tin đặc trưng của giống + ảnh hưởng hương vị (factor VARIETY, phần bù thêm so với loài)
    private static final List<Attr> ATTRS = List.of(
            Attr.code("lineage", "lineage", "Dòng gốc", "TYPICA", "BOURBON", "TIMOR_HYBRID", "LANDRACE", "SELECTED", "OTHER"),
            Attr.code("qualityPotential", "quality_potential", "Tiềm năng chất lượng", "HIGH", "MEDIUM", "LOW"),
            Attr.integer("altitudeMinM", "altitude_min_m", "Độ cao phù hợp thấp nhất", 0, 9000),
            Attr.integer("altitudeMaxM", "altitude_max_m", "Độ cao phù hợp cao nhất", 0, 9000));
    @Override protected String table() { return "coffee_varieties"; }
    @Override protected String idColumn() { return "variety_id"; }
    @Override protected List<Attr> attrs() { return ATTRS; }
    @Override protected String flavorFactor() { return "VARIETY"; }
    @Override protected void checkExtra(Map<String, Object> v, Map<String, String> errors) {
        CatalogExtraDAO.checkRange(v, "altitudeMinM", "altitudeMaxM", "Độ cao phù hợp", errors);
    }
    @Override protected boolean update(CoffeeVariety v) throws SQLException { return dao.update(v); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC29 Xóa: chặn nếu còn sản phẩm dùng giống này
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null
        return n > 0 ? "đang được dùng bởi " + n + " sản phẩm" : null;
    }
}
