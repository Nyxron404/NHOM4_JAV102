package controllers.hieulnmth08470;

import java.io.IOException;
import java.sql.SQLException;
import java.util.Map;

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
                ? "đã có " + n + " hóa đơn nhập / phiếu trả NCC / mã hàng liên kết. Hãy dùng \"Ngừng hợp tác\" thay vì xóa"
                : null;
    }

    /** POST action=status&amp;id=..&amp;status=ACTIVE|INACTIVE: ngừng / tiếp tục hợp tác. */
    // Đổi trạng thái hợp tác (ngừng / tiếp tục)
    @Override
    protected boolean handleExtraPost(String action, HttpServletRequest req, HttpServletResponse resp)
            throws IOException, SQLException {
        // Không phải action=status -> không xử lý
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
    private static ActiveStatus parseStatus(String raw) {
        if (raw == null) return null;
        try {
            return ActiveStatus.valueOf(raw.trim());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
