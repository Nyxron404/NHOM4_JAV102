package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import models.hieulnmth08470.catalog.GrindSize;

/** Độ xay / dạng sản phẩm (bảng grind_sizes) - UC 42-45. Sắp theo sort_order (thô -> mịn). */
// DAO bảng grind_sizes, phục vụ UC42-UC45 (và UC46 lấy danh sách độ xay)
public class GrindSizeDAO extends BaseDAO {

    // Các cột dùng chung cho mọi câu SELECT
    private static final String COLUMNS = "grind_size_id, grind_code, grind_name, is_whole_bean, sort_order, description";

    // UC42 Xem / tìm độ xay theo tên không dấu hoặc theo mã
    // 1. Xem danh sách (tìm theo tên không dấu hoặc theo mã)
    public List<GrindSize> search(String keyword) throws SQLException {
        String sql = "SELECT " + COLUMNS + " FROM grind_sizes"
                // Có từ khóa: khớp tên (không dấu) HOẶC mã (không phân biệt hoa thường)
                + (keyword != null ? " WHERE " + searchCondition("grind_name") + " OR grind_code ILIKE '%' || ? || '%'" : "")
                + " ORDER BY sort_order";
        List<GrindSize> list = new ArrayList<>();
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            if (keyword != null) {
                // Từ khóa dùng cho cả 2 dấu ?
                ps.setString(1, escapeLike(keyword));
                ps.setString(2, escapeLike(keyword));
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    // Tất cả độ xay (không lọc), dùng cho UC46 gán độ xay
    public List<GrindSize> getAll() throws SQLException {
        return search(null);
    }

    // UC44 Lấy 1 độ xay theo mã để sửa
    // 2. Tìm theo ID
    public GrindSize getById(int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT " + COLUMNS + " FROM grind_sizes WHERE grind_size_id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    // UC43 Gợi ý thứ tự kế tiếp = lớn nhất + 1
    public int nextSortOrder() throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("SELECT COALESCE(MAX(sort_order), 0) + 1 FROM grind_sizes");
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    // UC43 Thêm độ xay, trả về mã vừa tạo
    // 3. Thêm mới
    public int insert(GrindSize g) throws SQLException {
        String sql = "INSERT INTO grind_sizes (grind_code, grind_name, is_whole_bean, sort_order, description) "
                + "VALUES (?, ?, ?, ?, ?) RETURNING grind_size_id";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            setValues(ps, g);
            return returningId(ps);
        }
    }

    // UC44 Lưu thay đổi
    // 4. Cập nhật
    public boolean update(GrindSize g) throws SQLException {
        String sql = "UPDATE grind_sizes SET grind_code = ?, grind_name = ?, is_whole_bean = ?, sort_order = ?, "
                + "description = ? WHERE grind_size_id = ?";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            // 5 cột đầu giống câu INSERT, cột thứ 6 là mã cần sửa
            setValues(ps, g);
            ps.setInt(6, g.getGrindSizeId());
            return ps.executeUpdate() > 0;
        }
    }

    // UC45 Xóa độ xay
    // 5. Xóa: bỏ luôn các dòng gán cho phương pháp pha (cùng 1 giao dịch)
    public boolean delete(int id) throws SQLException {
        // Trong 1 giao dịch: xóa các dòng gán ở phương pháp pha trước, rồi xóa độ xay
        return inTransaction(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "DELETE FROM brew_method_grind_sizes WHERE grind_size_id = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM grind_sizes WHERE grind_size_id = ?")) {
                ps.setInt(1, id);
                return ps.executeUpdate() > 0;
            }
        });
    }

    /** Số biến thể đang dùng độ xay này ([3 lớp] độ xay nằm ở biến thể, bảng packages đã bỏ). */
    // UC45 Kiểm tra trước khi xóa: số gói bán (SKU) đang dùng độ xay này
    public int countUsage(int id) throws SQLException {
        return count("SELECT count(*) FROM product_variants WHERE grind_size_id = ?", id);
    }

    // Số gói bán theo từng độ xay
    public Map<Integer, Integer> usageMap() throws SQLException {
        return countMap("SELECT grind_size_id, count(*) FROM product_variants WHERE grind_size_id IS NOT NULL GROUP BY grind_size_id");
    }

    // Gán 5 tham số chung cho INSERT và UPDATE
    private void setValues(PreparedStatement ps, GrindSize g) throws SQLException {
        ps.setString(1, g.getGrindCode());
        ps.setString(2, g.getGrindName());
        ps.setBoolean(3, Boolean.TRUE.equals(g.getIsWholeBean()));
        ps.setInt(4, g.getSortOrder());
        setString(ps, 5, g.getDescription());
    }

    // Đọc 1 dòng thành đối tượng GrindSize
    private GrindSize mapRow(ResultSet rs) throws SQLException {
        GrindSize g = new GrindSize();
        g.setGrindSizeId(rs.getInt("grind_size_id"));
        g.setGrindCode(rs.getString("grind_code"));
        g.setGrindName(rs.getString("grind_name"));
        g.setIsWholeBean(rs.getBoolean("is_whole_bean"));
        g.setSortOrder(rs.getInt("sort_order"));
        g.setDescription(rs.getString("description"));
        return g;
    }
}
