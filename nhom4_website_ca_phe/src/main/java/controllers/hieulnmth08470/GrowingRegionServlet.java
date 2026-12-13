package controllers.hieulnmth08470;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.CatalogExtraDAO;
import dao.hieulnmth08470.CatalogExtraDAO.Attr;
import dao.hieulnmth08470.CoffeeSpeciesDAO;
import dao.hieulnmth08470.GrowingRegionDAO;
import dao.hieulnmth08470.ProvinceDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.hieulnmth08470.catalog.GrowingRegion;
import models.hieulnmth08470.catalog.Province;

/** UC 18-21: Xem / Thêm / Sửa / Xóa vùng trồng. */
// Địa chỉ API cho tab Vùng trồng
@WebServlet("/api/danh-muc/vung-trong")
// Kế thừa CrudServlet: GET/POST, kiểm quyền, trả JSON
public class GrowingRegionServlet extends CrudServlet<GrowingRegion> {

    // DAO bảng growing_regions
    private final GrowingRegionDAO dao = new GrowingRegionDAO();
    // DAO bảng provinces, dùng cho ô chọn tỉnh/thành
    private final ProvinceDAO provinceDao = new ProvinceDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "vùng trồng"; }

    // UC18 Xem danh sách vùng trồng, lọc theo từ khóa và tỉnh
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // Mã tỉnh đang lọc (null = tất cả)
        Integer provinceId = Form.parseId(req.getParameter("provinceId"));
        // items = danh sách vùng trồng khớp điều kiện
        data.put("items", dao.search(Form.clean(req.getParameter("q")), provinceId));
        // usage = {mã vùng: số sản phẩm đang dùng}
        data.put("usage", dao.usageMap());
        // Trả lại tỉnh đang lọc để trang giữ lựa chọn
        data.put("provinceId", provinceId);

        // Danh sách tỉnh cho ô chọn
        List<Province> provinces = provinceDao.getAll();
        // Map {mã tỉnh: tên tỉnh} để bảng hiện tên tỉnh
        Map<Integer, String> provinceNames = new LinkedHashMap<>();
        for (Province p : provinces) provinceNames.put(p.getProvinceId(), p.getProvinceName());
        data.put("provinces", provinces);
        data.put("provinceNames", provinceNames);
        // 12/12 danh sách loài cho ô "Loài chủ lực"
        data.put("speciesList", new CoffeeSpeciesDAO().getAll());
    }

    // UC19 Thêm: form trống
    @Override protected GrowingRegion newItem() { return new GrowingRegion(); }
    // UC20 Sửa: lấy 1 vùng trồng theo mã
    @Override protected GrowingRegion findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng GrowingRegion
    @Override
    protected GrowingRegion bind(Form f, Integer id) {
        GrowingRegion r = new GrowingRegion();
        r.setRegionId(id);
        // Tỉnh/thành: bắt buộc chọn
        r.setProvinceId(f.select("provinceId", "tỉnh/thành"));
        // Tên vùng trồng: bắt buộc
        r.setRegionName(f.name("regionName", "Tên vùng trồng"));
        // Độ cao thấp nhất (m): không bắt buộc, 0..9000
        r.setAltitudeMinM(f.integer("altitudeMinM", "Độ cao thấp nhất", false, 0, 9000));
        // Độ cao cao nhất (m): không bắt buộc, 0..9000
        r.setAltitudeMaxM(f.integer("altitudeMaxM", "Độ cao cao nhất", false, 0, 9000));
        // Thổ nhưỡng, khí hậu, mô tả: không bắt buộc
        r.setSoil(f.optionalText("soil", "Thổ nhưỡng", 0));
        r.setClimate(f.optionalText("climate", "Khí hậu", 0));
        r.setDescription(f.optionalText("description", "Mô tả", 0));
        // Ràng buộc CHECK trong schema: altitude_min_m <= altitude_max_m
        // Có đủ 2 độ cao mà thấp > cao -> báo lỗi ở ô độ cao cao nhất
        if (r.getAltitudeMinM() != null && r.getAltitudeMaxM() != null
                && r.getAltitudeMinM() > r.getAltitudeMaxM()) {
            f.error("altitudeMaxM", "Độ cao cao nhất phải lớn hơn hoặc bằng độ cao thấp nhất");
        }
        return r;
    }

    // UC19 thêm / UC20 sửa / UC21 xóa: gọi DAO
    @Override protected void insert(GrowingRegion r) throws SQLException { dao.insert(r); }
    @Override protected Integer insertReturningId(GrowingRegion r) throws SQLException { return dao.insert(r); }

    // 12/12 Thông tin đặc trưng của vùng + điều chỉnh riêng (factor REGION, -2..+2, không bắt buộc).
    // Độ cao (đã có) quyết định bậc độ cao tính điểm; các bậc sửa ở ?action=bands.
    private static final List<Attr> ATTRS = List.of(
            Attr.code("soilType", "soil_type", "Loại đất", "BASALT", "FERALIT", "GREY", "ALLUVIAL", "OTHER"),
            Attr.decimal("tempMinC", "temp_min_c", "Nhiệt độ trung bình thấp nhất", -10, 50),
            Attr.decimal("tempMaxC", "temp_max_c", "Nhiệt độ trung bình cao nhất", -10, 50),
            Attr.integer("rainfallMm", "rainfall_mm", "Lượng mưa", 0, 10000),
            Attr.integer("harvestFromMonth", "harvest_from_month", "Tháng bắt đầu thu hoạch", 1, 12),
            Attr.integer("harvestToMonth", "harvest_to_month", "Tháng kết thúc thu hoạch", 1, 12),
            Attr.ids("mainSpeciesIds", "main_species_ids", "Loài chủ lực"));
    @Override protected String table() { return "growing_regions"; }
    @Override protected String idColumn() { return "region_id"; }
    @Override protected List<Attr> attrs() { return ATTRS; }
    @Override protected String flavorFactor() { return "REGION"; }
    @Override protected int flavorLimit() { return 2; }
    @Override protected boolean flavorRequired() { return false; }
    @Override protected void checkExtra(Map<String, Object> v, Map<String, String> errors) {
        CatalogExtraDAO.checkRange(v, "tempMinC", "tempMaxC", "Nhiệt độ trung bình", errors);
        // tháng thu hoạch được phép vắt năm (VD 11 -> 1) nên không so sánh
    }

    // 13/12 Bậc độ cao tính điểm: xem và sửa ở Bảng điểm (ScoreTableServlet, /api/danh-muc/bang-diem).

    @Override protected boolean update(GrowingRegion r) throws SQLException { return dao.update(r); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC21 Xóa: chặn nếu còn sản phẩm dùng vùng trồng này
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null
        return n > 0 ? "đang được dùng bởi " + n + " sản phẩm" : null;
    }
}
