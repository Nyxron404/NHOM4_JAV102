package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.CatalogExtraDAO;
import dao.hieulnmth08470.CatalogExtraDAO.Attr;
import dao.hieulnmth08470.BrewMethodDAO;
import dao.hieulnmth08470.BrewMethodGrindSizeDAO;
import dao.hieulnmth08470.GrindSizeDAO;
import dao.hieulnmth08470.RoastLevelDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import models.hieulnmth08470.catalog.BrewMethod;
import models.hieulnmth08470.catalog.BrewMethodGrindSize;
import models.hieulnmth08470.catalog.GrindSize;

/**
 * UC 38-41: Xem / Thêm / Sửa / Xóa phương pháp pha.
 * UC 46: Gán độ xay phù hợp cho phương pháp pha
 *   GET  ?action=grind&amp;id=5   -> dữ liệu cho màn hình gán độ xay
 *   POST action=saveGrind       -> lưu (mỗi độ xay: không dùng / phù hợp / khuyến nghị)
 */
// Địa chỉ API cho tab Phương pháp pha
@WebServlet("/api/danh-muc/phuong-phap-pha")
// Kế thừa CrudServlet; thêm 2 action riêng cho UC46 gán độ xay
public class BrewMethodServlet extends CrudServlet<BrewMethod> {

    /** Giá trị của ô chọn trên trang gán độ xay. */
    // Giá trị ô chọn: OK = phù hợp, REC = khuyến nghị (bỏ trống = không dùng)
    private static final String SUITABLE = "OK";
    private static final String RECOMMENDED = "REC";

    // DAO bảng brew_methods
    private final BrewMethodDAO dao = new BrewMethodDAO();
    // DAO bảng grind_sizes (lấy danh sách độ xay)
    private final GrindSizeDAO grindDao = new GrindSizeDAO();
    // DAO bảng nối brew_method_grind_sizes (phương pháp pha - độ xay)
    private final BrewMethodGrindSizeDAO assignDao = new BrewMethodGrindSizeDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "phương pháp pha"; }

    // UC38 Xem danh sách phương pháp pha
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // items = danh sách khớp từ khóa q
        data.put("items", dao.search(Form.clean(req.getParameter("q"))));
        // usage = {mã phương pháp: số sản phẩm đang gợi ý}
        data.put("usage", dao.usageMap());
        // grindNames = {mã phương pháp: tên các độ xay đã gán} để hiện trong bảng
        data.put("grindNames", assignDao.grindNamesByBrewMethod());
        // 12/12 danh sách mức rang cho ô "Mức rang hợp"
        data.put("roastLevels", new RoastLevelDAO().search(null));
    }

    // UC39 Thêm: form trống
    @Override protected BrewMethod newItem() { return new BrewMethod(); }
    // UC40 Sửa: lấy 1 phương pháp theo mã
    @Override protected BrewMethod findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng BrewMethod
    @Override
    protected BrewMethod bind(Form f, Integer id) {
        BrewMethod m = new BrewMethod();
        m.setBrewMethodId(id);
        // Tên phương pháp: bắt buộc
        m.setMethodName(f.name("methodName", "Tên phương pháp"));
        // Tỉ lệ cà phê : nước, nhiệt độ, thời gian pha: không bắt buộc, giới hạn độ dài
        m.setCoffeeWaterRatio(f.optionalText("coffeeWaterRatio", "Tỉ lệ cà phê : nước", 20));
        m.setWaterTempC(f.optionalText("waterTempC", "Nhiệt độ nước", 20));
        m.setBrewTime(f.optionalText("brewTime", "Thời gian pha", 30));
        // Hướng dẫn pha: không bắt buộc
        m.setGuide(f.optionalText("guide", "Hướng dẫn", 0));
        return m;
    }

    // UC39 thêm / UC40 sửa / UC41 xóa: gọi DAO
    @Override protected void insert(BrewMethod m) throws SQLException { dao.insert(m); }
    @Override protected Integer insertReturningId(BrewMethod m) throws SQLException { return dao.insert(m); }

    // 12/12 Thông số pha dạng số (chữ "1:15", "92–96", "2,5–3 phút" do CSDL tự sinh, trigger trg_brew_text)
    // và đặc điểm ly pha ra. Phương pháp pha KHÔNG cộng trừ điểm hạt (không có flavorFactor):
    // cup_body / cup_acidity / mức rang hợp dùng để chấm độ hợp hạt - cách pha (fn_taste_fit).
    private static final List<Attr> ATTRS = List.of(
            Attr.decimal("ratioWater", "ratio_water", "Lượng nước cho 1 phần cà phê", 1, 100),
            Attr.bool("isCold", "is_cold", "Pha nước lạnh"),
            Attr.integer("tempMinC", "temp_min_c", "Nhiệt độ nước thấp nhất", 0, 100),
            Attr.integer("tempMaxC", "temp_max_c", "Nhiệt độ nước cao nhất", 0, 100),
            Attr.integer("extractSecondsMin", "extract_seconds_min", "Thời gian chiết ngắn nhất", 1, 7 * 24 * 3600),
            Attr.integer("extractSecondsMax", "extract_seconds_max", "Thời gian chiết dài nhất", 1, 7 * 24 * 3600),
            Attr.code("pressure", "pressure", "Áp suất", "NONE", "MANUAL", "STEAM", "PUMP"),
            Attr.code("filterType", "filter_type", "Bộ lọc", "PHIN", "PAPER", "METAL_MESH", "CLOTH", "NONE"),
            Attr.code("cupBody", "cup_body", "Thân của ly", "LOW", "MID", "HIGH"),
            Attr.code("cupClarity", "cup_clarity", "Độ trong của ly", "LOW", "MID", "HIGH"),
            Attr.code("cupAcidity", "cup_acidity", "Độ chua nổi rõ", "LOW", "MID", "HIGH"),
            Attr.ids("roastLevelIds", "roast_level_ids", "Mức rang hợp"));
    @Override protected String table() { return "brew_methods"; }
    @Override protected String idColumn() { return "brew_method_id"; }
    @Override protected List<Attr> attrs() { return ATTRS; }
    @Override protected void checkExtra(Map<String, Object> v, Map<String, String> errors) {
        CatalogExtraDAO.checkRange(v, "tempMinC", "tempMaxC", "Nhiệt độ nước", errors);
        CatalogExtraDAO.checkRange(v, "extractSecondsMin", "extractSecondsMax", "Thời gian chiết", errors);
        if (Boolean.TRUE.equals(v.get("isCold"))) {   // pha lạnh: bỏ nhiệt độ nước
            v.put("tempMinC", null);
            v.put("tempMaxC", null);
        }
    }
    @Override protected boolean update(BrewMethod m) throws SQLException { return dao.update(m); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC41 Xóa: chặn nếu còn sản phẩm gợi ý phương pháp này
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null
        return n > 0 ? "đang được gợi ý cho " + n + " sản phẩm" : null;
    }

    // ------------------------------------------------------------ UC 46: gán độ xay

    /** GET ?action=grind&id=5 -> {"method":{...}, "grindSizes":[...], "selected":{grindSizeId:"OK"|"REC"}} */
    // UC46-B1: mở màn hình gán độ xay cho 1 phương pháp
    @Override
    protected boolean handleExtraGet(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        // Không phải action=grind -> để CrudServlet xử lý tiếp
        if (!"grind".equals(action)) return false;
        // Tìm phương pháp theo id; không thấy thì đã trả 404
        BrewMethod method = findMethod(req, resp);
        if (method == null) return true;

        // Các độ xay đang gán: {mã độ xay: OK | REC}
        Map<Integer, String> selected = new HashMap<>();   // grind_size_id -> OK / REC
        for (BrewMethodGrindSize a : assignDao.getByBrewMethod(method.getBrewMethodId())) {
            selected.put(a.getGrindSizeId(), Boolean.TRUE.equals(a.getIsRecommended()) ? RECOMMENDED : SUITABLE);
        }
        // Danh sách độ xay để chọn, bỏ dạng nguyên hạt
        List<GrindSize> grindSizes = new ArrayList<>();
        for (GrindSize g : grindDao.getAll()) {
            if (!Boolean.TRUE.equals(g.getIsWholeBean())) grindSizes.add(g);   // nguyên hạt không dùng để pha
        }
        // Trả về phương pháp, danh sách độ xay và lựa chọn hiện tại
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("method", method);
        data.put("grindSizes", grindSizes);
        data.put("selected", selected);
        Json.send(resp, 200, data);
        return true;
    }

    /** POST action=saveGrind&id=5&grind_3=REC&grind_4=OK ... (bỏ trống = không dùng) */
    // UC46-B2: lưu lựa chọn độ xay cho phương pháp pha
    @Override
    protected boolean handleExtraPost(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        // Không phải action=saveGrind -> không xử lý
        if (!"saveGrind".equals(action)) return false;
        BrewMethod method = findMethod(req, resp);
        if (method == null) return true;

        // Gom các độ xay được chọn từ form (ô grind_<mã>)
        List<BrewMethodGrindSize> items = new ArrayList<>();
        int recommended = 0;
        // Duyệt mọi độ xay (trừ nguyên hạt), đọc lựa chọn tương ứng
        for (GrindSize g : grindDao.getAll()) {
            if (Boolean.TRUE.equals(g.getIsWholeBean())) continue;
            String choice = req.getParameter("grind_" + g.getGrindSizeId());
            // Chọn OK hoặc REC -> thêm vào danh sách gán
            if (SUITABLE.equals(choice) || RECOMMENDED.equals(choice)) {
                BrewMethodGrindSize a = new BrewMethodGrindSize();
                a.setBrewMethodId(method.getBrewMethodId());
                a.setGrindSizeId(g.getGrindSizeId());
                a.setIsRecommended(RECOMMENDED.equals(choice));
                items.add(a);
                // Đếm số độ xay khuyến nghị để báo lại
                if (a.getIsRecommended()) recommended++;
            }
        }
        // Xóa hết gán cũ rồi ghi lại danh sách mới (trong 1 giao dịch)
        assignDao.replaceAll(method.getBrewMethodId(), items);

        // Báo kết quả: bỏ hết, hoặc đã gán bao nhiêu độ xay
        ok(resp, items.isEmpty()
                ? "Đã bỏ toàn bộ độ xay của \"" + method.getMethodName() + "\""
                : "Đã gán " + items.size() + " độ xay (" + recommended + " khuyến nghị) cho \""
                        + method.getMethodName() + "\"");
        return true;
    }

    // Đọc id trên request, lấy phương pháp pha; không có thì trả 404 và trả về null
    private BrewMethod findMethod(HttpServletRequest req, HttpServletResponse resp) throws IOException, SQLException {
        Integer id = Form.parseId(req.getParameter("id"));
        BrewMethod method = id == null ? null : dao.getById(id);
        if (method == null) {
            fail(resp, 404, "Không tìm thấy phương pháp pha");
        }
        return method;
    }
}
