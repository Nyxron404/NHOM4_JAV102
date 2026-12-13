package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 12/12 "Ảnh hưởng hương vị" của danh mục (bảng flavor_modifiers).
 * <p>Điểm ước tính = 5 + cộng trừ của loài + giống + bậc độ cao + điều chỉnh vùng + sơ chế + mức rang, kẹp 1..10.
 * Phương pháp pha KHÔNG có ở đây: nó không đổi điểm hạt, chỉ chấm độ hợp (fn_taste_fit).</p>
 * factor: SPECIES, VARIETY, REGION, PROCESS, ROAST, ALTITUDE (ref_id = altitude_bands.band_id).
 */
public class FlavorModifierDAO extends BaseDAO {

    /** 6 tiêu chí: tên ô trên form (sau tiền tố "fl_") = tên cột = tên thuộc tính JSON. */
    public static final String[] CRITERIA = {"aroma", "acidity", "sweetness", "bitterness", "body", "aftertaste"};
    /** Tên tiếng Việt cho thông báo lỗi. */
    public static final String[] CRITERIA_VI = {"Hương", "Chua", "Ngọt", "Đắng", "Thân", "Hậu vị"};
    public static final int LIMIT = 3;

    /** {ref_id: {aroma.., note}} của 1 loại yếu tố (dùng ở danh sách). */
    public Map<Integer, Map<String, Object>> all(String factor) throws SQLException {
        Map<Integer, Map<String, Object>> result = new LinkedHashMap<>();
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT * FROM flavor_modifiers WHERE factor = ? ORDER BY ref_id")) {
            ps.setString(1, factor);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.put(rs.getInt("ref_id"), row(rs));
            }
        }
        return result;
    }

    /** Dòng cộng trừ của 1 mục; null nếu chưa khai báo. */
    public Map<String, Object> get(String factor, int refId) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(
                        "SELECT * FROM flavor_modifiers WHERE factor = ? AND ref_id = ?")) {
            ps.setString(1, factor);
            ps.setInt(2, refId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? row(rs) : null;
            }
        }
    }

    /** Thêm hoặc sửa dòng cộng trừ. */
    public void save(String factor, int refId, Map<String, Object> v) throws SQLException {
        String sql = """
                INSERT INTO flavor_modifiers (factor, ref_id, aroma, acidity, sweetness, bitterness, body, aftertaste, note)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (factor, ref_id) DO UPDATE SET aroma = EXCLUDED.aroma, acidity = EXCLUDED.acidity,
                    sweetness = EXCLUDED.sweetness, bitterness = EXCLUDED.bitterness, body = EXCLUDED.body,
                    aftertaste = EXCLUDED.aftertaste, note = EXCLUDED.note""";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setString(1, factor);
            ps.setInt(2, refId);
            for (int i = 0; i < CRITERIA.length; i++) ps.setInt(3 + i, (Integer) v.get(CRITERIA[i]));
            setString(ps, 9, (String) v.get("note"));
            ps.executeUpdate();
        }
    }

    /** Bỏ dòng cộng trừ (khi xóa mục danh mục, hoặc vùng bỏ điều chỉnh riêng). */
    public void delete(String factor, int refId) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("DELETE FROM flavor_modifiers WHERE factor = ? AND ref_id = ?")) {
            ps.setString(1, factor);
            ps.setInt(2, refId);
            ps.executeUpdate();
        }
    }

    /**
     * Đọc phần "Ảnh hưởng hương vị" từ form: fl_aroma ... fl_aftertaste (-limit..+limit, trống = 0) và fl_note.
     * @param limit       biên cộng trừ (3; điều chỉnh vùng dùng 2)
     * @param needNote    true = bắt buộc ghi lý do
     */
    public static Map<String, Object> parse(java.util.function.Function<String, String> raw, int limit,
            boolean needNote, Map<String, String> errors) {
        Map<String, Object> v = new LinkedHashMap<>();
        for (int i = 0; i < CRITERIA.length; i++) {
            String s = raw.apply("fl_" + CRITERIA[i]);
            int n = 0;
            if (s != null && !s.isBlank()) {
                try {
                    n = Integer.parseInt(s.trim().replace("+", ""));
                    if (n < -limit || n > limit) errors.putIfAbsent("fl_" + CRITERIA[i], CRITERIA_VI[i] + " phải từ -" + limit + " đến +" + limit);
                } catch (NumberFormatException e) {
                    errors.putIfAbsent("fl_" + CRITERIA[i], CRITERIA_VI[i] + " phải là số nguyên");
                }
            }
            v.put(CRITERIA[i], n);
        }
        String note = raw.apply("fl_note");
        note = note == null || note.isBlank() ? null : note.strip();
        if (note != null && note.length() > 200) errors.putIfAbsent("fl_note", "Lý do tối đa 200 ký tự");
        if (needNote && note == null) {
            errors.putIfAbsent("fl_note", "Hãy ghi lý do ảnh hưởng hương vị (VD: chua thanh, thơm hoa). Không ảnh hưởng thì ghi \"trung tính\"");
        }
        v.put("note", note);
        return v;
    }

    /** true nếu cả 6 ô bằng 0 và không có lý do. */
    public static boolean isEmpty(Map<String, Object> v) {
        for (String c : CRITERIA) if (((Integer) v.get(c)) != 0) return false;
        return v.get("note") == null;
    }

    // ------------------------------------------------------------ Thử tính

    /**
     * Bảng cộng dồn (fn_flavor_breakdown): mỗi yếu tố 1 dòng + dòng tổng.
     * Loài để trống thì lấy theo giống.
     */
    public Map<String, Object> breakdown(Integer speciesId, Integer varietyId, Integer regionId,
            Integer processId, Integer roastLevelId) throws SQLException {
        List<Map<String, Object>> rows = new ArrayList<>();
        int[] sum = new int[CRITERIA.length];
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("SELECT * FROM fn_flavor_breakdown(?, ?, ?, ?, ?)")) {
            setInt(ps, 1, speciesId);
            setInt(ps, 2, varietyId);
            setInt(ps, 3, regionId);
            setInt(ps, 4, processId);
            setInt(ps, 5, roastLevelId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> r = new LinkedHashMap<>();
                    r.put("factor", rs.getString("factor"));
                    r.put("name", rs.getString("name"));
                    r.put("declared", rs.getBoolean("declared"));
                    for (int i = 0; i < CRITERIA.length; i++) {
                        int n = rs.getInt(CRITERIA[i]);
                        r.put(CRITERIA[i], n);
                        sum[i] += n;
                    }
                    r.put("note", rs.getString("note"));
                    rows.add(r);
                }
            }
        }
        Map<String, Object> total = new LinkedHashMap<>();
        for (int i = 0; i < CRITERIA.length; i++) total.put(CRITERIA[i], Math.max(1, Math.min(10, 5 + sum[i])));
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("rows", rows);
        result.put("total", total);
        return result;
    }

    /** Cảnh báo khi độ cao vùng nằm ngoài khoảng phù hợp của giống (hoặc loài); null = không lệch / thiếu dữ liệu. */
    public String altitudeWarning(Integer varietyId, Integer regionId) throws SQLException {
        if (varietyId == null || regionId == null) return null;
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement("SELECT fn_altitude_warning(?, ?)")) {
            ps.setInt(1, varietyId);
            ps.setInt(2, regionId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    // ------------------------------------------------------------ Bậc độ cao

    /** Các bậc độ cao kèm cộng trừ: [{bandId, minM, aroma.., note}] sắp tăng dần. */
    public List<Map<String, Object>> bands() throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        String sql = """
                SELECT b.band_id, b.min_m, m.aroma, m.acidity, m.sweetness, m.bitterness, m.body, m.aftertaste, m.note
                FROM altitude_bands b
                LEFT JOIN flavor_modifiers m ON m.factor = 'ALTITUDE' AND m.ref_id = b.band_id
                ORDER BY b.min_m""";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> r = row(rs);
                r.put("bandId", rs.getInt("band_id"));
                r.put("minM", rs.getInt("min_m"));
                list.add(r);
            }
        }
        return list;
    }

    /**
     * Lưu các bậc độ cao (số bậc giữ nguyên, chỉ đổi mốc và điểm). Bậc đầu luôn từ 0 m, các mốc tăng dần.
     * Ghi trong 1 giao dịch; đổi mốc qua giá trị âm tạm để không vướng UNIQUE(min_m).
     */
    public void saveBands(List<Map<String, Object>> bands) throws SQLException {
        try (Connection con = open()) {
            con.setAutoCommit(false);
            try {
                // Bước tạm: đẩy mốc lên số rất lớn không trùng nhau (CHECK chặn số âm), rồi mới gán mốc mới
                try (PreparedStatement ps = con.prepareStatement("UPDATE altitude_bands SET min_m = 9000 - band_id")) {
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = con.prepareStatement("UPDATE altitude_bands SET min_m = ? WHERE band_id = ?")) {
                    for (Map<String, Object> b : bands) {
                        ps.setInt(1, (Integer) b.get("minM"));
                        ps.setInt(2, (Integer) b.get("bandId"));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                String upsert = """
                        INSERT INTO flavor_modifiers (factor, ref_id, aroma, acidity, sweetness, bitterness, body, aftertaste, note)
                        VALUES ('ALTITUDE', ?, ?, ?, ?, ?, ?, ?, ?)
                        ON CONFLICT (factor, ref_id) DO UPDATE SET aroma = EXCLUDED.aroma, acidity = EXCLUDED.acidity,
                            sweetness = EXCLUDED.sweetness, bitterness = EXCLUDED.bitterness, body = EXCLUDED.body,
                            aftertaste = EXCLUDED.aftertaste, note = EXCLUDED.note""";
                try (PreparedStatement ps = con.prepareStatement(upsert)) {
                    for (Map<String, Object> b : bands) {
                        ps.setInt(1, (Integer) b.get("bandId"));
                        for (int i = 0; i < CRITERIA.length; i++) ps.setInt(2 + i, (Integer) b.get(CRITERIA[i]));
                        setString(ps, 8, (String) b.get("note"));
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
                con.commit();
            } catch (SQLException e) {
                con.rollback();
                throw e;
            } finally {
                con.setAutoCommit(true);
            }
        }
    }

    private static Map<String, Object> row(ResultSet rs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        for (String c : CRITERIA) m.put(c, rs.getInt(c));
        m.put("note", rs.getString("note"));
        return m;
    }
}
