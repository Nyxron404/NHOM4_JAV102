package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.CatalogExtraDAO;
import dao.hieulnmth08470.FlavorModifierDAO;

import org.postgresql.util.PSQLException;
import org.postgresql.util.ServerErrorMessage;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Khung API JSON dùng chung cho 1 danh mục. Trang pages/hieulnmth08470.html gọi bằng fetch().
 *
 * <pre>
 * GET  /api/danh-muc/xxx?q=...            -> 200 {"items":[...], "usage":{id:số}, ...dữ liệu cho ô chọn}
 * GET  /api/danh-muc/xxx?action=new        -> 200 {"item":{giá trị mặc định}}
 * GET  /api/danh-muc/xxx?id=5              -> 200 {"item":{...}}  | 404 {"ok":false,"message":...}
 * POST /api/danh-muc/xxx  action=save      -> 200 {"ok":true,"message":...}
 *                                           | 400 {"ok":false,"errors":{"tenO":"lỗi"}}  (lỗi nhập / trùng)
 * POST /api/danh-muc/xxx  action=delete&id -> 200 {"ok":true,...} | 409 {"ok":false,"message":"đang được dùng..."}
 * </pre>
 * Dữ liệu POST gửi dạng form (application/x-www-form-urlencoded) nên vẫn đọc bằng req.getParameter().
 *
 * @param <T> model của danh mục (GrowingRegion, Supplier...)
 */
// Lớp cha trừu tượng cho 8 API danh mục + nhà cung cấp; <T> là model của từng danh mục
public abstract class CrudServlet<T> extends HttpServlet {

    /** Quyền quản lý danh mục và nhà cung cấp (bảng permissions). */
    // Mã quyền trong bảng permissions; chỉ ai có quyền này mới thêm / sửa / xóa
    public static final String MANAGE_PERMISSION = "CATALOG_MANAGE";

    /**
     * Tên ràng buộc UNIQUE trong schema -> {ô bị lỗi, thông báo}.
     * Tên index ux_* lấy từ file schema; *_key là tên PostgreSQL tự đặt cho cột UNIQUE.
     */
    // Bảng tra: tên ràng buộc UNIQUE bị vi phạm -> {tên ô trên form, câu báo lỗi tiếng Việt}
    private static final Map<String, String[]> UNIQUE_MESSAGES = Map.ofEntries(
            Map.entry("ux_growing_regions_name_ci", new String[] {"regionName", "Tỉnh này đã có vùng trồng cùng tên"}),
            Map.entry("ux_coffee_species_species_name_ci", new String[] {"speciesName", "Tên loài đã tồn tại"}),
            Map.entry("ux_coffee_varieties_variety_name_ci", new String[] {"varietyName", "Tên giống đã tồn tại"}),
            Map.entry("ux_processing_methods_process_name_ci", new String[] {"processName", "Tên phương pháp sơ chế đã tồn tại"}),
            Map.entry("ux_roast_levels_roast_name_ci", new String[] {"roastName", "Tên mức rang đã tồn tại"}),
            Map.entry("roast_levels_sort_order_key", new String[] {"sortOrder", "Thứ tự này đã được dùng cho mức rang khác"}),
            Map.entry("ux_brew_methods_method_name_ci", new String[] {"methodName", "Tên phương pháp pha đã tồn tại"}),
            Map.entry("ux_grind_sizes_grind_name_ci", new String[] {"grindName", "Tên độ xay đã tồn tại"}),
            Map.entry("grind_sizes_grind_code_key", new String[] {"grindCode", "Mã độ xay đã tồn tại"}),
            Map.entry("grind_sizes_sort_order_key", new String[] {"sortOrder", "Thứ tự này đã được dùng cho độ xay khác"}),
            Map.entry("suppliers_supplier_code_key", new String[] {"supplierCode", "Mã nhà cung cấp đã tồn tại"}),
            Map.entry("suppliers_tax_code_key", new String[] {"taxCode", "Mã số thuế đã thuộc về nhà cung cấp khác"}));

    // ------------------------------------------------------------ phần lớp con phải viết

    /** Tên hiển thị trong thông báo, VD "vùng trồng". */
    // Lớp con trả về tên danh mục, VD "vùng trồng"
    protected abstract String label();

    /**
     * [Danh mục cố định] true = danh mục chỉ đọc: không thêm / sửa / xóa qua API (dữ liệu cố định trong CSDL).
     * Mặc định false; Độ xay, Mức rang, Sơ chế trả true.
     */
    protected boolean readOnly() {
        return false;
    }

    /** Đọc danh sách theo ô tìm kiếm/bộ lọc, ghi vào data ("items", "usage", danh sách cho ô chọn...). */
    // Lớp con đọc danh sách (UC Xem) và ghi vào map data
    protected abstract void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException;

    /** Bản ghi mới với giá trị mặc định (VD thứ tự kế tiếp). */
    // Lớp con tạo bản ghi mặc định cho form Thêm
    protected abstract T newItem() throws SQLException;

    // Lớp con tìm 1 bản ghi theo mã (form Sửa)
    protected abstract T findById(int id) throws SQLException;

    /** Đọc form thành model; lỗi nhập ghi vào form.error(...). id = null khi thêm mới. */
    // Lớp con đọc form + kiểm tra dữ liệu nhập
    protected abstract T bind(Form form, Integer id) throws SQLException;

    // Lớp con thêm mới vào CSDL
    protected abstract void insert(T item) throws SQLException;

    // ------------------------------------------------------------ 12/12 Thông tin đặc trưng + ảnh hưởng hương vị

    /** DAO đọc / ghi các cột "thông tin đặc trưng" và bảng flavor_modifiers. */
    protected static final CatalogExtraDAO EXTRA_DAO = new CatalogExtraDAO();
    protected static final FlavorModifierDAO FLAVOR_DAO = new FlavorModifierDAO();

    /** Thêm mới và trả mã vừa tạo (cần để ghi phần thông tin đặc trưng). Mặc định không trả mã. */
    protected Integer insertReturningId(T item) throws SQLException {
        insert(item);
        return null;
    }

    /** Tên bảng và cột khóa chính (chỉ cần khi có attrs() hoặc flavorFactor()). */
    protected String table() { return null; }
    protected String idColumn() { return null; }

    /** Các ô "thông tin đặc trưng" của danh mục; rỗng = không có. */
    protected List<CatalogExtraDAO.Attr> attrs() { return List.of(); }

    /** Yếu tố trong flavor_modifiers (SPECIES, VARIETY, REGION, PROCESS, ROAST); null = danh mục không tính điểm. */
    protected String flavorFactor() { return null; }

    /** Biên cộng trừ cho mỗi tiêu chí (điều chỉnh vùng dùng 2). */
    protected int flavorLimit() { return FlavorModifierDAO.LIMIT; }

    /** true = bắt buộc ghi lý do ảnh hưởng (loài, giống, sơ chế, mức rang). */
    protected boolean flavorRequired() { return true; }

    /** Kiểm tra thêm giữa các ô thông tin đặc trưng (VD từ <= đến). */
    protected void checkExtra(Map<String, Object> values, Map<String, String> errors) {}

    /** Gắn "extra" (thông tin đặc trưng) và "flavor" (ảnh hưởng hương vị) của 1 bản ghi vào JSON trả về. */
    private void putExtra(Map<String, Object> body, Integer id) throws SQLException {
        if (id == null) return;
        if (!attrs().isEmpty()) body.put("extra", EXTRA_DAO.load(table(), idColumn(), attrs(), id));
        if (flavorFactor() != null) body.put("flavor", FLAVOR_DAO.get(flavorFactor(), id));
    }

    /** @return false nếu bản ghi không còn tồn tại */
    // Lớp con cập nhật; false = bản ghi đã bị xóa
    protected abstract boolean update(T item) throws SQLException;

    /** Trả về lý do không xóa được (đang được dùng), hoặc null nếu xóa được. */
    // Lớp con kiểm tra bản ghi có đang được dùng không (trước khi xóa)
    protected abstract String usageMessage(int id) throws SQLException;

    /** @return false nếu bản ghi không còn tồn tại */
    // Lớp con xóa; false = không còn bản ghi
    protected abstract boolean delete(int id) throws SQLException;

    /** Lớp con xử lý thêm action GET riêng (VD dữ liệu trang gán độ xay). Trả false nếu không nhận. */
    // Điểm mở rộng cho GET riêng (mặc định không xử lý gì)
    protected boolean handleExtraGet(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        return false;
    }

    /** Lớp con xử lý thêm action POST riêng (VD đổi trạng thái NCC). Trả false nếu không nhận. */
    // Điểm mở rộng cho POST riêng, VD đổi trạng thái nhà cung cấp
    protected boolean handleExtraPost(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        return false;
    }

    // ------------------------------------------------------------ xử lý chung

    // Chạy trước doGet/doPost: đặt bảng mã UTF-8 cho cả yêu cầu và phản hồi
    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");      // đọc đúng tiếng Việt từ form
        resp.setCharacterEncoding("UTF-8");
        // Chuyển tiếp cho HttpServlet chọn doGet / doPost theo phương thức
        super.service(req, resp);
    }

    // GET: xem danh sách / form thêm / chi tiết 1 bản ghi
    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            // action trên URL, VD ?action=new
            String action = req.getParameter("action");
            // Cho lớp con xử lý action riêng trước; đã xử lý thì dừng
            if (action != null && handleExtraGet(action, req, resp)) {
                return;
            }
            // ?action=new -> trả bản ghi mặc định cho form Thêm
            if ("new".equals(action)) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("item", newItem());
                body.put("flavorRequired", flavorFactor() != null && flavorRequired());
                Json.send(resp, 200, body);
                return;
            }
            // ?id=5 -> trả chi tiết 1 bản ghi cho form Sửa
            if (req.getParameter("id") != null) {
                // parseId trả null nếu id không phải số dương
                Integer id = Form.parseId(req.getParameter("id"));
                T item = id == null ? null : findById(id);
                // Không thấy (đã bị người khác xóa) -> 404
                if (item == null) {
                    fail(resp, 404, "Không tìm thấy " + label() + " (có thể đã bị xóa)");
                } else {
                    Map<String, Object> body = new LinkedHashMap<>();
                    body.put("item", item);
                    putExtra(body, id);
                    body.put("flavorRequired", flavorFactor() != null && flavorRequired());
                    Json.send(resp, 200, body);
                }
                return;
            }
            // Không có action / id -> trả danh sách (lớp con quyết định nội dung)
            Map<String, Object> data = new LinkedHashMap<>();
            loadList(req, data);
            // 12/12 {mã: thông tin đặc trưng} và {mã: ảnh hưởng hương vị} cho cột trên bảng
            if (!attrs().isEmpty()) data.put("extra", EXTRA_DAO.loadAll(table(), idColumn(), attrs()));
            if (flavorFactor() != null) data.put("flavor", FLAVOR_DAO.all(flavorFactor()));
            Json.send(resp, 200, data);
        // Lỗi CSDL -> trả 500 kèm câu báo dễ hiểu
        } catch (SQLException e) {
            dbFail(resp, e);
        }
    }

    // POST: lưu (thêm/sửa), xóa và các thao tác riêng của lớp con
    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        // Thêm / sửa / xóa / gán độ xay cần quyền CATALOG_MANAGE (chủ cửa hàng); nhân viên chỉ xem.
        // Lấy phiên đăng nhập hiện tại (null nếu đã hết hạn)
        jakarta.servlet.http.HttpSession session = controllers.minhpvth08530.AuthSession.current(req);
        if (session == null) {
            fail(resp, 401, "Phiên đăng nhập đã hết, hãy đăng nhập lại");
            return;
        }
        // Kiểm quyền CATALOG_MANAGE: không có -> 403
        if (!controllers.minhpvth08530.AuthSession.can(session, MANAGE_PERMISSION)) {
            fail(resp, 403, "Chỉ chủ cửa hàng (quyền quản lý danh mục) mới được thay đổi " + label());
            return;
        }
        // [Danh mục cố định] danh mục chỉ đọc -> chặn mọi thao tác ghi, kể cả gọi thẳng API
        if (readOnly()) {
            fail(resp, 403, "Danh mục " + label() + " là dữ liệu cố định, không thể thêm / sửa / xóa");
            return;
        }
        String action = req.getParameter("action");
        try {
            // action=save -> thêm hoặc sửa
            if ("save".equals(action)) {
                save(req, resp);
            // action=delete -> xóa
            } else if ("delete".equals(action)) {
                remove(req, resp);
            // Không phải save/delete và lớp con cũng không nhận -> 400
            } else if (!handleExtraPost(action, req, resp)) {
                fail(resp, 400, "Thao tác không hợp lệ");
            }
        } catch (SQLException e) {
            dbFail(resp, e);
        }
    }

    // Lưu: id rỗng = thêm mới, có id = sửa
    private void save(HttpServletRequest req, HttpServletResponse resp) throws IOException, SQLException {
        Integer id = Form.parseId(req.getParameter("id"));
        // Gói request vào Form để đọc và kiểm tra từng ô
        Form form = new Form(req);
        // Lớp con đọc form thành model, lỗi nhập ghi vào form
        T item = bind(form, id);
        // 12/12 Đọc thêm thông tin đặc trưng + ảnh hưởng hương vị (lỗi ghi chung vào form)
        Map<String, String> extraErrors = new LinkedHashMap<>();
        Map<String, Object> extra = CatalogExtraDAO.parse(attrs(), form::raw, extraErrors);
        checkExtra(extra, extraErrors);
        Map<String, Object> flavor = flavorFactor() == null ? null
                : FlavorModifierDAO.parse(form::raw, flavorLimit(), flavorRequired(), extraErrors);
        extraErrors.forEach(form::error);

        // Chỉ ghi CSDL khi form không có lỗi
        if (!form.hasErrors()) {
            try {
                // Thêm mới
                if (id == null) {
                    Integer newId = insertReturningId(item);
                    saveExtra(newId, extra, flavor);
                    ok(resp, "Đã thêm " + label() + " mới");
                // Sửa; update trả false nghĩa là bản ghi đã bị xóa
                } else if (update(item)) {
                    saveExtra(id, extra, flavor);
                    ok(resp, "Đã cập nhật " + label());
                } else {
                    fail(resp, 404, "Không tìm thấy " + label() + " (có thể đã bị xóa)");
                }
                return;
            // Lỗi khi ghi (VD trùng tên) -> gắn vào đúng ô trên form
            } catch (SQLException e) {
                applyDbError(form, e);
            }
        }
        // Lỗi nhập hoặc trùng dữ liệu: trả về từng ô bị lỗi để JS tô đỏ
        // Trả 400 + errors {tên ô: câu lỗi} để JS tô đỏ từng ô
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("errors", form.getErrors());
        Json.send(resp, 400, body);
    }

    /** Ghi thông tin đặc trưng + ảnh hưởng hương vị sau khi thêm / sửa. Không có thay đổi nào ở vùng thì bỏ dòng. */
    private void saveExtra(Integer id, Map<String, Object> extra, Map<String, Object> flavor) throws SQLException {
        if (id == null) return;
        if (!attrs().isEmpty()) EXTRA_DAO.save(table(), idColumn(), attrs(), id, extra);
        if (flavor != null) {
            if (!flavorRequired() && FlavorModifierDAO.isEmpty(flavor)) FLAVOR_DAO.delete(flavorFactor(), id);
            else FLAVOR_DAO.save(flavorFactor(), id, flavor);
        }
    }

    // Xóa 1 bản ghi theo id
    private void remove(HttpServletRequest req, HttpServletResponse resp) throws IOException, SQLException {
        Integer id = Form.parseId(req.getParameter("id"));
        if (id == null) {
            fail(resp, 400, "Thiếu mã " + label() + " cần xóa");
            return;
        }
        // Hỏi lớp con: còn đang được dùng không
        String reason = usageMessage(id);
        // Đang được dùng -> 409, không xóa
        if (reason != null) {
            fail(resp, 409, "Không thể xóa " + label() + ": " + reason);
            return;
        }
        try {
            // Xóa được -> 200; không còn bản ghi -> 404
            if (delete(id)) {
                // 12/12 bỏ luôn dòng cộng trừ hương vị của mục vừa xóa
                if (flavorFactor() != null) FLAVOR_DAO.delete(flavorFactor(), id);
                ok(resp, "Đã xóa " + label());
            } else {
                fail(resp, 404, "Không tìm thấy " + label() + " (có thể đã bị xóa)");
            }
        } catch (SQLException e) {
            // Có người khác vừa dùng tới bản ghi này giữa lúc kiểm tra và lúc xóa
            // 23503 = vi phạm khóa ngoại: có người vừa dùng bản ghi trong lúc xóa
            if ("23503".equals(e.getSQLState())) {
                fail(resp, 409, "Không thể xóa " + label() + " vì đang được sử dụng");
            } else {
                throw e;
            }
        }
    }

    // ------------------------------------------------------------ tiện ích trả kết quả

    // Trả {ok:true, message} với mã 200
    protected static void ok(HttpServletResponse resp, String message) throws IOException {
        Json.send(resp, 200, Map.of("ok", true, "message", message));
    }

    // Trả {ok:false, message} với mã lỗi truyền vào
    protected static void fail(HttpServletResponse resp, int status, String message) throws IOException {
        Json.send(resp, status, Map.of("ok", false, "message", message));
    }

    // In lỗi ra log server rồi trả 500 kèm câu dễ hiểu
    private static void dbFail(HttpServletResponse resp, SQLException e) throws IOException {
        e.printStackTrace();
        fail(resp, 500, dbMessage(e));
    }

    /** Gắn lỗi trùng dữ liệu vào đúng ô; lỗi khác thành lỗi chung. */
    // 23505 = vi phạm UNIQUE: tra bảng UNIQUE_MESSAGES để báo đúng ô
    protected void applyDbError(Form form, SQLException e) {
        if ("23505".equals(e.getSQLState())) {
            String[] mapped = UNIQUE_MESSAGES.get(constraintName(e));
            if (mapped != null) {
                form.error(mapped[0], mapped[1]);
                return;
            }
        }
        // Lỗi khác: in log và báo lỗi chung ở đầu form
        e.printStackTrace();
        form.error(Form.GLOBAL, dbMessage(e));
    }

    // Đổi SQLState thành câu tiếng Việt cho người dùng
    protected static String dbMessage(SQLException e) {
        String state = e.getSQLState() == null ? "" : e.getSQLState();
        // 08xxx = lỗi kết nối
        if (state.startsWith("08")) return "Không kết nối được cơ sở dữ liệu, vui lòng thử lại";
        return switch (state) {
            case "23505" -> "Dữ liệu bị trùng với bản ghi đã có";
            case "23503" -> "Dữ liệu đang được sử dụng hoặc tham chiếu tới bản ghi không tồn tại";
            case "23514", "23502", "22001" -> "Dữ liệu không hợp lệ: " + e.getMessage();
            default -> "Lỗi cơ sở dữ liệu: " + e.getMessage();
        };
    }

    // Lấy tên ràng buộc bị vi phạm từ lỗi của driver PostgreSQL
    private static String constraintName(SQLException e) {
        if (e instanceof PSQLException pe) {
            ServerErrorMessage m = pe.getServerErrorMessage();
            if (m != null) return m.getConstraint();
        }
        return null;
    }
}
