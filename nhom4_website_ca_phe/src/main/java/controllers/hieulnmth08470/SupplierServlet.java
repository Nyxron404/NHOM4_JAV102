package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

import dao.hieulnmth08470.SupplierDAO;
import dao.hieulnmth08470.SupplierOfferingDAO;
import dao.hieulnmth08470.VariantGrindDAO;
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
    // [Gán độ xay theo biến thể] mặt hàng NCC chào bán (nhân xanh / rang nguyên hạt / rang xay sẵn)
    private final SupplierOfferingDAO offerDao = new SupplierOfferingDAO();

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
        // Mã NCC: bắt buộc, chữ in hoa / số / gạch nối
        s.setSupplierCode(f.code("supplierCode", "Mã nhà cung cấp"));
        // Tên NCC: bắt buộc
        s.setSupplierName(f.name("supplierName", "Tên nhà cung cấp"));
        // Mã số thuế: không bắt buộc, 10 hoặc 13 số
        s.setTaxCode(f.taxCode("taxCode", "Mã số thuế"));
        // Địa chỉ: không bắt buộc, tối đa 255 ký tự
        s.setAddress(f.optionalText("address", "Địa chỉ", 255));
        // Số điện thoại, email: không bắt buộc, kiểm định dạng
        s.setPhone(f.phone("phone", "Số điện thoại"));
        s.setEmail(f.email("email", "Email"));
        // Trạng thái trên form; bỏ trống thì mặc định đang hợp tác
        ActiveStatus status = parseStatus(f.raw("status"));
        s.setStatus(status == null ? ActiveStatus.ACTIVE : status);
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
                ? "đã có " + n + " hóa đơn nhập / phiếu trả NCC / mã hàng / mặt hàng chào bán liên kết. Hãy dùng \"Ngừng hợp tác\" thay vì xóa"
                : null;
    }

    /** POST action=status&amp;id=..&amp;status=ACTIVE|INACTIVE: ngừng / tiếp tục hợp tác. */
    // Đổi trạng thái hợp tác (ngừng / tiếp tục)
    @Override
    protected boolean handleExtraPost(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        // Không phải action=status -> không xử lý
        // [Gán độ xay theo biến thể] thêm / xóa mặt hàng NCC chào bán
        if ("addOffer".equals(action)) {
            addOffer(req, resp);
            return true;
        }
        if ("deleteOffer".equals(action)) {
            Integer id = Form.parseId(req.getParameter("id"));
            Integer offeringId = Form.parseId(req.getParameter("offeringId"));
            if (id == null || offeringId == null) {
                fail(resp, 400, "Thao tác không hợp lệ");
            } else if (offerDao.delete(id, offeringId)) {
                ok(resp, "Đã xóa mặt hàng của nhà cung cấp");
            } else {
                fail(resp, 404, "Không tìm thấy mặt hàng (có thể đã bị xóa)");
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
     * [Gán độ xay theo biến thể] GET ?action=offers&amp;id=5
     * -> {"supplier", "offers":[mặt hàng], "variants":[ô chọn biến thể], "grindSizes":[độ xay xay sẵn]}
     */
    @Override
    protected boolean handleExtraGet(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        if (!"offers".equals(action)) return false;
        Integer id = Form.parseId(req.getParameter("id"));
        Supplier supplier = id == null ? null : dao.getById(id);   // NCC hệ thống TON-DAU-KY -> null
        if (supplier == null) {
            fail(resp, 404, "Không tìm thấy nhà cung cấp");
            return true;
        }
        Map<String, Object> data = new java.util.LinkedHashMap<>();
        data.put("supplier", supplier);
        data.put("offers", offerDao.bySupplier(id));
        data.put("variants", offerDao.variantOptions());
        data.put("grindSizes", offerDao.groundGrindOptions());
        Json.send(resp, 200, data);
        return true;
    }

    /** [Gán độ xay theo biến thể] POST action=addOffer&amp;id=NCC&amp;variantId&amp;supplyForm&amp;grindSizeId&amp;note */
    private void addOffer(HttpServletRequest req, HttpServletResponse resp) throws IOException, SQLException {
        Integer id = Form.parseId(req.getParameter("id"));
        Integer variantId = Form.parseId(req.getParameter("variantId"));
        String form = req.getParameter("supplyForm");
        // Dạng hàng chỉ nhận 3 giá trị
        boolean ground = VariantGrindDAO.ROASTED_GROUND.equals(form);
        if (!ground && !VariantGrindDAO.GREEN.equals(form) && !VariantGrindDAO.ROASTED_WHOLE.equals(form)) {
            fail(resp, 400, "Hãy chọn dạng hàng NCC giao");
            return;
        }
        // Xay sẵn thì bắt buộc chọn độ xay; dạng khác thì bỏ qua độ xay
        Integer grindSizeId = ground ? Form.parseId(req.getParameter("grindSizeId")) : null;
        if (id == null || dao.getById(id) == null) {
            fail(resp, 404, "Không tìm thấy nhà cung cấp");
            return;
        }
        if (variantId == null) {
            fail(resp, 400, "Hãy chọn biến thể cà phê");
            return;
        }
        if (ground && grindSizeId == null) {
            fail(resp, 400, "Hàng rang xay sẵn phải chọn độ xay NCC giao");
            return;
        }
        String note = Form.clean(req.getParameter("note"));
        if (note != null && note.length() > 255) note = note.substring(0, 255);
        try {
            offerDao.insert(id, variantId, form, grindSizeId, note);
            ok(resp, "Đã thêm mặt hàng cho nhà cung cấp");
        } catch (IllegalArgumentException e) {
            fail(resp, 400, e.getMessage());
        } catch (SQLException e) {
            // 23505 = trùng NCC + biến thể + dạng hàng + độ xay
            if ("23505".equals(e.getSQLState())) {
                fail(resp, 400, "Nhà cung cấp đã có mặt hàng này");
            } else if ("23503".equals(e.getSQLState())) {
                fail(resp, 400, "Biến thể hoặc độ xay không còn tồn tại");
            } else {
                throw e;
            }
        }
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
