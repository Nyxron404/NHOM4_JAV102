package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import models.hieulnmth08470.catalog.BrewMethod;

/** Phương pháp pha (bảng brew_methods) - UC 38-41. */
// DAO bảng brew_methods, phục vụ UC38-UC41
public class BrewMethodDAO extends BaseDAO {

    // Các cột dùng chung cho mọi câu SELECT
    private static final String COLUMNS =
            "brew_method_id, method_name, coffee_water_ratio, water_temp_c, brew_time, guide";

    // UC38 Xem / tìm phương pháp pha
    // 1. Xem danh sách
    public List<BrewMethod> search(String keyword) throws SQLException {
        String sql = "SELECT " + COLUMNS + " FROM brew_methods"
                + (keyword != null ? " WHERE " + searchCondition("method_name") : "")
                + " ORDER BY method_name";
        List<BrewMethod> list = new ArrayList<>();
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

    // UC40 Lấy 1 phương pháp theo mã để sửa (và cho UC46)
    // 2. Tìm theo ID
    public BrewMethod getById(int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT " + COLUMNS + " FROM brew_methods WHERE brew_method_id = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapRow(rs) : null;
            }
        }
    }

    // UC39 Thêm phương pháp pha
    // 3. Thêm mới
    public int insert(BrewMethod m) throws SQLException {
        String sql = "INSERT INTO brew_methods (method_name, coffee_water_ratio, water_temp_c, brew_time, guide) "
                + "VALUES (?, ?, ?, ?, ?) RETURNING brew_method_id";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            setValues(ps, m);
            return returningId(ps);
        }
    }

    // UC40 Lưu thay đổi; tham số thứ 6 là mã cần sửa
    // 4. Cập nhật
    public boolean update(BrewMethod m) throws SQLException {
        String sql = "UPDATE brew_methods SET method_name = ?, coffee_water_ratio = ?, water_temp_c = ?, "
                + "brew_time = ?, guide = ? WHERE brew_method_id = ?";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            setValues(ps, m);
            ps.setInt(6, m.getBrewMethodId());
            return ps.executeUpdate() > 0;
        }
    }

    // UC41 Xóa phương pháp pha
    // 5. Xóa: bỏ luôn các dòng gán độ xay của phương pháp này (cùng 1 giao dịch)
    public boolean delete(int id) throws SQLException {
        // Trong 1 giao dịch: xóa phần gán độ xay trước, rồi xóa phương pháp
        return inTransaction(con -> {
            try (PreparedStatement ps = con.prepareStatement(
                    "DELETE FROM brew_method_grind_sizes WHERE brew_method_id = ?")) {
                ps.setInt(1, id);
                ps.executeUpdate();
            }
            try (PreparedStatement ps = con.prepareStatement("DELETE FROM brew_methods WHERE brew_method_id = ?")) {
                ps.setInt(1, id);
                return ps.executeUpdate() > 0;
            }
        });
    }

    /** Số biến thể sản phẩm đang gợi ý phương pháp pha này (bảng variant_brew_methods). */
    // UC41 Kiểm tra trước khi xóa: số sản phẩm đang gợi ý phương pháp này
    public int countUsage(int id) throws SQLException {
        return count("SELECT count(*) FROM variant_brew_methods WHERE brew_method_id = ?", id);
    }

    // Số sản phẩm theo từng phương pháp pha
    public Map<Integer, Integer> usageMap() throws SQLException {
        return countMap("SELECT brew_method_id, count(*) FROM variant_brew_methods GROUP BY brew_method_id");
    }

    // Gán 5 tham số chung cho INSERT và UPDATE
    private void setValues(PreparedStatement ps, BrewMethod m) throws SQLException {
        ps.setString(1, m.getMethodName());
        setString(ps, 2, m.getCoffeeWaterRatio());
        setString(ps, 3, m.getWaterTempC());
        setString(ps, 4, m.getBrewTime());
        setString(ps, 5, m.getGuide());
    }

    // Đọc 1 dòng thành đối tượng BrewMethod
    private BrewMethod mapRow(ResultSet rs) throws SQLException {
        BrewMethod m = new BrewMethod();
        m.setBrewMethodId(rs.getInt("brew_method_id"));
        m.setMethodName(rs.getString("method_name"));
        m.setCoffeeWaterRatio(rs.getString("coffee_water_ratio"));
        m.setWaterTempC(rs.getString("water_temp_c"));
        m.setBrewTime(rs.getString("brew_time"));
        m.setGuide(rs.getString("guide"));
        return m;
    }
}
