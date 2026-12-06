package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import models.enums.ActiveStatus;
import models.hieulnmth08470.Supplier;

/** Nhà cung cấp (bảng suppliers) - UC 47-50. */
// DAO bảng suppliers, phục vụ UC47-UC50
public class SupplierDAO extends BaseDAO {

    // Các cột dùng chung cho mọi câu SELECT
    private static final String COLUMNS =
            "supplier_id, supplier_code, supplier_name, tax_code, address, phone, email, status";

    // [Sửa 1] NCC hệ thống TON-DAU-KY (do migration tạo, dùng cho khai báo tồn đầu kỳ) không phải NCC thật:
    // ẩn khỏi danh sách, không cho xem / sửa / đổi trạng thái / xóa. Điều kiện này được nối vào mọi câu SQL bên dưới.
    private static final String NOT_SYSTEM = " AND supplier_code <> '" + StockReportDAO.OPENING_SUPPLIER + "'";

    // UC47 Xem / tìm nhà cung cấp
    // 1. Xem danh sách: tìm theo tên (không dấu), mã, SĐT; lọc theo trạng thái
    public List<Supplier> search(String keyword, ActiveStatus status) throws SQLException {
        StringBuilder sql = new StringBuilder("SELECT " + COLUMNS + " FROM suppliers WHERE 1 = 1" + NOT_SYSTEM);   // [Sửa 1] bỏ NCC hệ thống khỏi danh sách
        List<Object> params = new ArrayList<>();
        // Có từ khóa: khớp tên (không dấu) hoặc mã, số điện thoại
        // [Bỏ MST] không còn tìm theo mã số thuế (cửa hàng không quản lý thuế)
        if (keyword != null) {
            String like = escapeLike(keyword);
            sql.append(" AND (").append(searchCondition("supplier_name"))
               .append(" OR supplier_code ILIKE '%' || ? || '%'")
               .append(" OR phone LIKE '%' || ? || '%')");
            // Cùng 1 từ khóa cho cả 3 dấu ?
            params.add(like);
            params.add(like);
            params.add(like);
        }
        // Có chọn trạng thái -> lọc ACTIVE / INACTIVE
        if (status != null) {
            sql.append(" AND status = ?");
            params.add(status.name());
        }
        sql.append(" ORDER BY status, supplier_name");   // ACTIVE đứng trước INACTIVE

        List<Supplier> list = new ArrayList<>();
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql.toString())) {
            // Gán tham số rồi chạy câu
            bind(ps, params);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    // UC49 Lấy 1 NCC theo mã để sửa
    // 2. Tìm theo ID
    public Supplier getById(int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT " + COLUMNS + " FROM suppliers WHERE supplier_id = ?" + NOT_SYSTEM)) {   // [Sửa 1] mở NCC hệ thống -> 404
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    // UC48 Thêm NCC
    // 3. Thêm mới
    public int insert(Supplier s) throws SQLException {
        // [Bỏ MST] không ghi cột tax_code nữa (cột vẫn còn trong CSDL, để trống)
        String sql = "INSERT INTO suppliers (supplier_code, supplier_name, address, phone, email, status) "
                + "VALUES (?, ?, ?, ?, ?, ?) RETURNING supplier_id";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            setValues(ps, s);
            return returningId(ps);
        }
    }

    // UC49 Lưu thay đổi; tham số thứ 7 là mã NCC
    // 4. Cập nhật
    public boolean update(Supplier s) throws SQLException {
        // [Bỏ MST] không cập nhật tax_code -> giá trị cũ (nếu có) giữ nguyên trong CSDL
        String sql = "UPDATE suppliers SET supplier_code = ?, supplier_name = ?, address = ?, "
                + "phone = ?, email = ?, status = ? WHERE supplier_id = ?" + NOT_SYSTEM;   // [Sửa 1] sửa NCC hệ thống -> 0 dòng -> 404
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            setValues(ps, s);
            ps.setInt(7, s.getSupplierId());
            return ps.executeUpdate() > 0;
        }
    }

    /** Ngừng hợp tác / hợp tác lại (dùng khi NCC đã có hóa đơn nên không xóa được). */
    // Đổi trạng thái hợp tác (ACTIVE / INACTIVE)
    public boolean updateStatus(int id, ActiveStatus status) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("UPDATE suppliers SET status = ? WHERE supplier_id = ?" + NOT_SYSTEM)) {   // [Sửa 1] không cho "hợp tác lại" NCC hệ thống
            ps.setString(1, status.name());
            ps.setInt(2, id);
            return ps.executeUpdate() > 0;
        }
    }

    // UC50 Xóa NCC
    // 5. Xóa (chỉ khi chưa có hóa đơn nhập / ánh xạ mã hàng)
    public boolean delete(int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("DELETE FROM suppliers WHERE supplier_id = ?" + NOT_SYSTEM)) {   // [Sửa 1] không cho xóa NCC hệ thống
            ps.setInt(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    /** Số hóa đơn nhập + ánh xạ mã hàng đang tham chiếu NCC. */
    // UC50 Kiểm tra trước khi xóa: số hóa đơn nhập + số mã hàng ánh xạ của NCC
    public int countUsage(int id) throws SQLException {
        // [Sửa 2] Đếm thêm phiếu trả NCC (bảng supplier_returns) để chặn xóa NCC đã có phiếu trả
        return count("SELECT (SELECT count(*) FROM purchase_invoices WHERE supplier_id = ?)"
                + " + (SELECT count(*) FROM supplier_item_mappings WHERE supplier_id = ?)"
                + " + (SELECT count(*) FROM supplier_returns WHERE supplier_id = ?)"
                // [Gán độ xay theo biến thể] NCC đã khai báo mặt hàng chào bán cũng không xóa được
                + " + (SELECT count(*) FROM supplier_offerings WHERE supplier_id = ?)", id, id, id, id);
    }

    /** supplier_id -> số hóa đơn nhập. */
    // Số hóa đơn nhập theo từng NCC (cột "đang dùng")
    public Map<Integer, Integer> invoiceCountMap() throws SQLException {
        return countMap("SELECT supplier_id, count(*) FROM purchase_invoices GROUP BY supplier_id");
    }

    // Câu đếm có 2 tham số (cùng là mã NCC)
    private int count(String sql, int... ids) throws SQLException {   // [Sửa 2] nhận số tham số tùy ý
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < ids.length; i++) {   // gán lần lượt từng ? bằng mã NCC
                ps.setInt(i + 1, ids[i]);
            }
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    // Gán 6 tham số chung cho INSERT và UPDATE ([Bỏ MST] bỏ tham số mã số thuế)
    private void setValues(PreparedStatement ps, Supplier s) throws SQLException {
        ps.setString(1, s.getSupplierCode());
        ps.setString(2, s.getSupplierName());
        setString(ps, 3, s.getAddress());
        setString(ps, 4, s.getPhone());
        setString(ps, 5, s.getEmail());
        // Trạng thái trống thì mặc định ACTIVE
        ps.setString(6, (s.getStatus() == null ? ActiveStatus.ACTIVE : s.getStatus()).name());
    }

    // Đọc 1 dòng thành đối tượng Supplier
    private Supplier mapRow(ResultSet rs) throws SQLException {
        Supplier s = new Supplier();
        s.setSupplierId(rs.getInt("supplier_id"));
        s.setSupplierCode(rs.getString("supplier_code"));
        s.setSupplierName(rs.getString("supplier_name"));
        s.setTaxCode(rs.getString("tax_code"));
        s.setAddress(rs.getString("address"));
        s.setPhone(rs.getString("phone"));
        s.setEmail(rs.getString("email"));
        s.setStatus(ActiveStatus.valueOf(rs.getString("status")));
        return s;
    }
}
