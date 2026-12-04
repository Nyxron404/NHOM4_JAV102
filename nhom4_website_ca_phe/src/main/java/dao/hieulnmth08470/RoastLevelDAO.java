package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import models.hieulnmth08470.catalog.RoastLevel;

/** Mức rang (bảng roast_levels) - UC 34-37. Danh sách sắp theo sort_order (nhạt -> đậm). */
// DAO bảng roast_levels, phục vụ UC34-UC37
public class RoastLevelDAO extends BaseDAO {

    // Các cột dùng chung cho mọi câu SELECT
    private static final String COLUMNS = "roast_level_id, roast_name, sort_order, description";

    // UC34 Xem / tìm mức rang, sắp theo thứ tự (nhạt -> đậm)
    // 1. Xem danh sách
    public List<RoastLevel> search(String keyword) throws SQLException {
        String sql = "SELECT " + COLUMNS + " FROM roast_levels"
                + (keyword != null ? " WHERE " + searchCondition("roast_name") : "")
                + " ORDER BY sort_order";
        List<RoastLevel> list = new ArrayList<>();
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            // Gán từ khóa đã thoát ký tự LIKE
            if (keyword != null) ps.setString(1, escapeLike(keyword));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapRow(rs));
                }
            }
        }
        return list;
    }

    // UC36 Lấy 1 mức rang theo mã để sửa
    // 2. Tìm theo ID
    public RoastLevel getById(int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT " + COLUMNS + " FROM roast_levels WHERE roast_level_id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    // UC35 Gợi ý thứ tự = lớn nhất + 1 (bảng trống thì là 1)
    /** Thứ tự kế tiếp (max + 1) khi người dùng để trống ô "Thứ tự". */
    public int nextSortOrder() throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("SELECT COALESCE(MAX(sort_order), 0) + 1 FROM roast_levels");
                ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    // UC35 Thêm mức rang, trả về mã vừa tạo
    // 3. Thêm mới
    public int insert(RoastLevel r) throws SQLException {
        String sql = "INSERT INTO roast_levels (roast_name, sort_order, description) VALUES (?, ?, ?) "
                + "RETURNING roast_level_id";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, r.getRoastName());
            ps.setInt(2, r.getSortOrder());
            setString(ps, 3, r.getDescription());
            return returningId(ps);
        }
    }

    // UC36 Lưu thay đổi
    // 4. Cập nhật
    public boolean update(RoastLevel r) throws SQLException {
        String sql = "UPDATE roast_levels SET roast_name = ?, sort_order = ?, description = ? WHERE roast_level_id = ?";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, r.getRoastName());
            ps.setInt(2, r.getSortOrder());
            setString(ps, 3, r.getDescription());
            ps.setInt(4, r.getRoastLevelId());
            return ps.executeUpdate() > 0;
        }
    }

    // UC37 Xóa
    // 5. Xóa
    public boolean delete(int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("DELETE FROM roast_levels WHERE roast_level_id = ?")) {
            ps.setInt(1, id);
            return ps.executeUpdate() > 0;
        }
    }

    // UC37 Kiểm tra trước khi xóa: số sản phẩm đang dùng
    public int countUsage(int id) throws SQLException {
        return count("SELECT count(*) FROM product_variants WHERE roast_level_id = ?", id);
    }

    // Số sản phẩm theo từng mức rang
    public Map<Integer, Integer> usageMap() throws SQLException {
        return countMap("SELECT roast_level_id, count(*) FROM product_variants "
                + "WHERE roast_level_id IS NOT NULL GROUP BY roast_level_id");
    }

    // Đọc 1 dòng thành đối tượng RoastLevel
    private RoastLevel mapRow(ResultSet rs) throws SQLException {
        RoastLevel r = new RoastLevel();
        r.setRoastLevelId(rs.getInt("roast_level_id"));
        r.setRoastName(rs.getString("roast_name"));
        r.setSortOrder(rs.getInt("sort_order"));
        r.setDescription(rs.getString("description"));
        return r;
    }
}
