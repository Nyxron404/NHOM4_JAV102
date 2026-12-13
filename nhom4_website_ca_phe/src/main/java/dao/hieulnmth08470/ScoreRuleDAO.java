package dao.hieulnmth08470;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 13/12 Bảng điểm tham khảo (bảng flavor_score_rules).
 * <p>Mỗi bảng (table_code) gắn với 1 ô thông tin đặc trưng của danh mục, VD SPECIES_CAFFEINE = ô Caffeine của loài.
 * Dòng khớp theo mã (match_code, ô chọn) hoặc theo khoảng số [min_value, max_value).
 * Trang Danh mục đọc các bảng này để gợi ý cộng trừ; chỉ sửa điểm, lý do và khoảng số, không thêm/xóa dòng.</p>
 */
public class ScoreRuleDAO extends BaseDAO {

    /** Mọi dòng, sắp theo bảng rồi thứ tự: [{ruleId, table, code, min, max, aroma.., note}]. */
    public List<Map<String, Object>> all() throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT * FROM flavor_score_rules ORDER BY table_code, sort_order");
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("ruleId", rs.getInt("rule_id"));
                r.put("table", rs.getString("table_code"));
                r.put("code", rs.getString("match_code"));
                r.put("min", rs.getBigDecimal("min_value"));
                r.put("max", rs.getBigDecimal("max_value"));
                for (String c : FlavorModifierDAO.CRITERIA) r.put(c, rs.getInt(c));
                r.put("note", rs.getString("note"));
                list.add(r);
            }
        }
        return list;
    }

    /** Lưu các dòng đã sửa trong 1 giao dịch. Mỗi dòng: ruleId, min, max (dòng theo mã bỏ qua), aroma.., note. */
    public void save(List<Map<String, Object>> rows) throws SQLException {
        String sql = """
                UPDATE flavor_score_rules SET aroma = ?, acidity = ?, sweetness = ?, bitterness = ?, body = ?,
                    aftertaste = ?, note = ?,
                    min_value = CASE WHEN match_code IS NULL THEN ? ELSE min_value END,
                    max_value = CASE WHEN match_code IS NULL THEN ? ELSE max_value END
                WHERE rule_id = ?""";
        try (Connection con = open()) {
            con.setAutoCommit(false);
            try (PreparedStatement ps = con.prepareStatement(sql)) {
                for (Map<String, Object> r : rows) {
                    String[] c = FlavorModifierDAO.CRITERIA;
                    for (int i = 0; i < c.length; i++) ps.setInt(1 + i, (Integer) r.get(c[i]));
                    setString(ps, 7, (String) r.get("note"));
                    setDecimal(ps, 8, (BigDecimal) r.get("min"));
                    setDecimal(ps, 9, (BigDecimal) r.get("max"));
                    ps.setInt(10, (Integer) r.get("ruleId"));
                    ps.addBatch();
                }
                ps.executeBatch();
                con.commit();
            } catch (SQLException e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }
    }

    private static void setDecimal(PreparedStatement ps, int index, BigDecimal value) throws SQLException {
        if (value == null) ps.setNull(index, Types.NUMERIC); else ps.setBigDecimal(index, value);
    }
}
