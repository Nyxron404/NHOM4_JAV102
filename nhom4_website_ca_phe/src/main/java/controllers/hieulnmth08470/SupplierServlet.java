package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

import dao.hieulnmth08470.ProvinceDAO;
import dao.hieulnmth08470.SupplierCapabilityDAO;
import dao.hieulnmth08470.SupplierDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import models.enums.ActiveStatus;
import models.hieulnmth08470.Supplier;

/**
 * UC 47-50: Xem / Thêm / Sửa / Xóa nhà cung cấp.
 * NCC đã có hóa đơn nhập thì không xóa được (giữ lịch sử) -> dùng "Ngừng hợp tác" (status = INACTIVE).
 * POST action=status&amp;id=..&amp;status=ACTIVE|INACTIVE -> đổi trạng thái hợp tác.
 */
// Địa chỉ API cho tab Nhà cung cấp
@WebServlet("/api/danh-muc/nha-cung-cap")
// Kế thừa CrudServlet; thêm action đổi trạng thái hợp tác
public class SupplierServlet extends CrudServlet<Supplier> {

    // DAO bảng suppliers
    private final SupplierDAO dao = new SupplierDAO();
    // [Thông tin cung cấp NCC] NCC cung cấp những gì (dạng hàng, vùng, loài, giống, sơ chế, mức rang, độ xay)
    private final SupplierCapabilityDAO capDao = new SupplierCapabilityDAO();
    // 13/12 ô chọn tỉnh/thành ở form NCC
    private final ProvinceDAO provinceDao = new ProvinceDAO();

    // Tên dùng trong câu thông báo
    @Override protected String label() { return "nhà cung cấp"; }

    // UC47 Xem danh sách NCC, lọc theo từ khóa và trạng thái
    @Override
    protected void loadList(HttpServletRequest req, Map<String, Object> data) throws SQLException {
        // Trạng thái lọc: ACTIVE / INACTIVE / null = tất cả
        ActiveStatus status = parseStatus(req.getParameter("status"));
        // items = danh sách NCC khớp điều kiện
        data.put("items", dao.search(Form.clean(req.getParameter("q")), status));
        // usage = {mã NCC: số hóa đơn nhập} để khóa nút xóa
        data.put("usage", dao.invoiceCountMap());
        // [Thông tin cung cấp NCC] tóm tắt cho cột "Cung cấp" ở danh sách
        data.put("caps", capDao.summary());
        // 13/12 tỉnh/thành cho ô địa chỉ (phường/xã tải theo tỉnh: ?action=wards&provinceId=)
        data.put("provinces", provinceDao.getAll());
        // Trả lại trạng thái đang lọc để trang giữ lựa chọn
        data.put("status", status == null ? "" : status.name());
    }

    // UC48 Thêm: form trống
    @Override protected Supplier newItem() { return new Supplier(); }
    // UC49 Sửa: lấy 1 NCC theo mã
    @Override protected Supplier findById(int id) throws SQLException { return dao.getById(id); }

    // Đọc form thành đối tượng Supplier
    @Override
    protected Supplier bind(Form f, Integer id) {
        Supplier s = new Supplier();
        s.setSupplierId(id);
        // 13/12 Mã NCC tự sinh (NCC-001...) khi thêm, giữ nguyên khi sửa: form không còn ô mã
        s.setSupplierCode(null);
        // Tên NCC: bắt buộc
        s.setSupplierName(f.name("supplierName", "Tên nhà cung cấp"));
        // Mã số thuế: không bắt buộc, 10 hoặc 13 số
        // [Bỏ MST] form không còn ô mã số thuế
        // 13/12 Địa chỉ: chọn tỉnh/thành, phường/xã (dữ liệu cứng 3.321 đơn vị), nhập tay số nhà / đường.
        // Cột address do trigger ghép lại thành địa chỉ đầy đủ.
        s.setProvinceId(f.select("provinceId", "tỉnh/thành"));
        String ward = f.raw("wardCode");
        if (ward == null || ward.isBlank()) f.error("wardCode", "Vui lòng chọn phường/xã");
        else if (!ward.strip().matches("\\d{5}")) f.error("wardCode", "Phường/xã không hợp lệ");
        else s.setWardCode(ward.strip());
        s.setStreetAddress(f.optionalText("streetAddress", "Số nhà, đường", 200));
        s.setAddress(null);
        // Số điện thoại, email: không bắt buộc, kiểm định dạng
        s.setPhone(f.phone("phone", "Số điện thoại"));
        s.setEmail(f.email("email", "Email"));
        // Trạng thái trên form; bỏ trống thì mặc định đang hợp tác
        ActiveStatus status = parseStatus(f.raw("status"));
        s.setStatus(status == null ? ActiveStatus.ACTIVE : status);
        // 13/12 Loại NCC: LOCAL tại vùng / DISTRIBUTOR trung gian (mua lại của nhiều vùng)
        s.setSupplierType("DISTRIBUTOR".equals(f.raw("supplierType")) ? "DISTRIBUTOR" : "LOCAL");
        return s;
    }

    // UC48 thêm / UC49 sửa / UC50 xóa: gọi DAO
    @Override protected void insert(Supplier s) throws SQLException { dao.insert(s); }
    @Override protected boolean update(Supplier s) throws SQLException { return dao.update(s); }
    @Override protected boolean delete(int id) throws SQLException { return dao.delete(id); }

    // UC50 Xóa: NCC đã có hóa đơn nhập hoặc mã hàng thì không xóa, phải ngừng hợp tác
    @Override
    protected String usageMessage(int id) throws SQLException {
        int n = dao.countUsage(id);
        // Trả lý do không xóa được, hoặc null
        return n > 0
                ? "đã có " + n + " hóa đơn nhập / phiếu trả NCC / mã hàng liên kết. Hãy dùng \"Ngừng hợp tác\" thay vì xóa"
                : null;
    }

    /** POST action=status&amp;id=..&amp;status=ACTIVE|INACTIVE: ngừng / tiếp tục hợp tác. */
    // Đổi trạng thái hợp tác (ngừng / tiếp tục)
    @Override
    protected boolean handleExtraPost(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        // Không phải action=status -> không xử lý
        // [Thông tin cung cấp NCC] nút Lưu: action=saveCaps&id=NCC&form=WHOLE&form=GROUND (1 hoặc cả 2)
        //   &REGION=1&REGION=2&SPECIES=..&VARIETY=..&PROCESS=..&ROAST=..&GRIND=.. (mỗi phần gửi lặp nhiều giá trị)
        if ("saveCaps".equals(action)) {
            Integer id = Form.parseId(req.getParameter("id"));
            if (id == null || dao.getById(id) == null) {           // NCC hệ thống TON-DAU-KY -> null
                fail(resp, 404, "Không tìm thấy nhà cung cấp");
                return true;
            }
            // Dạng hàng giao: gửi 0, 1 hoặc 2 giá trị form
            java.util.List<String> forms = req.getParameterValues("form") == null
                    ? java.util.List.of() : java.util.List.of(req.getParameterValues("form"));
            java.util.Map<String, java.util.List<Integer>> chosen = new java.util.HashMap<>();
            for (String part : java.util.List.of("REGION", "SPECIES", "VARIETY", "PROCESS", "ROAST", "GRIND")) {
                java.util.List<Integer> ids = new java.util.ArrayList<>();
                String[] values = req.getParameterValues(part);
                if (values != null) {
                    for (String v : values) {
                        Integer n = Form.parseId(v);
                        if (n != null) ids.add(n);
                    }
                }
                chosen.put(part, ids);
            }
            try {
                capDao.saveAll(id, forms.contains("WHOLE"), forms.contains("GROUND"), chosen);
                ok(resp, "Đã lưu thông tin cung cấp");
            } catch (IllegalArgumentException e) {
                fail(resp, 400, e.getMessage());
            } catch (SQLException e) {
                // 23503: 1 mục danh mục vừa bị xóa trong lúc đang chọn
                if ("23503".equals(e.getSQLState())) fail(resp, 400, "Có lựa chọn không còn tồn tại, hãy tải lại trang");
                else throw e;
            }
            return true;
        }
        if (!"status".equals(action)) return false;
        Integer id = Form.parseId(req.getParameter("id"));
        ActiveStatus status = parseStatus(req.getParameter("status"));
        // Thiếu id hoặc trạng thái sai -> 400
        if (id == null || status == null) {
            fail(resp, 400, "Thao tác không hợp lệ");
        // Cập nhật được -> báo theo trạng thái mới; không có NCC -> 404
        } else if (dao.updateStatus(id, status)) {
            ok(resp, status == ActiveStatus.ACTIVE
                    ? "Đã chuyển nhà cung cấp về trạng thái đang hợp tác"
                    : "Đã ngừng hợp tác với nhà cung cấp");
        } else {
            fail(resp, 404, "Không tìm thấy nhà cung cấp");
        }
        return true;
    }

    // Đổi chuỗi thành enum ActiveStatus; sai giá trị thì trả null
    /**
     * [Thông tin cung cấp NCC] GET ?action=caps&amp;id=5
     * -> {"supplier", "forms":{WHOLE:bool,GROUND:bool}, "options":{phần:[{id,name,..}]}, "selected":{phần:[id]}}
     */
    @Override
    protected boolean handleExtraGet(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        // 13/12 GET ?action=wards&provinceId=8 -> [{value: mã phường/xã, text: tên}]
        if ("wards".equals(action)) {
            Integer provinceId = Form.parseId(req.getParameter("provinceId"));
            Map<String, Object> data = new java.util.LinkedHashMap<>();
            data.put("items", provinceId == null ? java.util.List.of() : dao.wardsOf(provinceId));
            Json.send(resp, 200, data);
            return true;
        }
        if (!"caps".equals(action)) return false;
        Integer id = Form.parseId(req.getParameter("id"));
        Supplier supplier = id == null ? null : dao.getById(id);
        if (supplier == null) {
            fail(resp, 404, "Không tìm thấy nhà cung cấp");
            return true;
        }
        Map<String, Object> data = new java.util.LinkedHashMap<>(capDao.detail(id));
        data.put("supplier", supplier);
        Json.send(resp, 200, data);
        return true;
    }

    private static ActiveStatus parseStatus(String raw) {
        if (raw == null) return null;
        try {
            return ActiveStatus.valueOf(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
