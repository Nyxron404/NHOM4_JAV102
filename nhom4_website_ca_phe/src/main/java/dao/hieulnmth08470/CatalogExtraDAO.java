package dao.hieulnmth08470;

import java.math.BigDecimal;
import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 12/12 "Thông tin đặc trưng" của danh mục: các cột mới có cấu trúc (số, ô chọn, chọn nhiều)
 * của loài, giống, vùng trồng, sơ chế, mức rang, phương pháp pha.
 * <p>Mỗi danh mục khai báo danh sách {@link Attr} (tên ô trên form = tên thuộc tính JSON, tên cột, kiểu).
 * Lớp này đọc / ghi các cột đó theo khóa chính, nên không phải sửa model và DAO cũ của từng danh mục.</p>
 */
public class CatalogExtraDAO extends BaseDAO {

    /** Kiểu ô: số nguyên, số thập phân, mã chọn từ danh sách, có / không, chọn nhiều (mảng số). */
    public enum Kind { INT, DECIMAL, CODE, BOOL, IDS }

    /**
     * 1 ô thông tin đặc trưng.
     * @param param   tên ô trên form, cũng là tên thuộc tính trong JSON (VD "caffeineMinPct")
     * @param column  tên cột trong bảng (VD "caffeine_min_pct")
     * @param label   tên hiện trong thông báo lỗi
     * @param min     giá trị nhỏ nhất (INT / DECIMAL)
     * @param max     giá trị lớn nhất (INT / DECIMAL)
     * @param codes   các mã hợp lệ (CODE)
     */
    public record Attr(String param, String column, Kind kind, String label, double min, double max, List<String> codes) {
        public static Attr integer(String param, String column, String label, int min, int max) {
            return new Attr(param, column, Kind.INT, label, min, max, List.of());
        }
        public static Attr decimal(String param, String column, String label, double min, double max) {
            return new Attr(param, column, Kind.DECIMAL, label, min, max, List.of());
        }
        public static Attr code(String param, String column, String label, String... codes) {
            return new Attr(param, column, Kind.CODE, label, 0, 0, List.of(codes));
        }
        public static Attr bool(String param, String column, String label) {
            return new Attr(param, column, Kind.BOOL, label, 0, 0, List.of());
        }
        public static Attr ids(String param, String column, String label) {
            return new Attr(param, column, Kind.IDS, label, 0, 0, List.of());
        }
    }

    /** {mã: {tên ô: giá trị}} cho cả bảng (dùng ở danh sách). */
    public Map<Integer, Map<String, Object>> loadAll(String table, String idColumn, List<Attr> attrs) throws SQLException {
        Map<Integer, Map<String, Object>> result = new LinkedHashMap<>();
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(select(table, idColumn, attrs))) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.put(rs.getInt(idColumn), row(rs, attrs));
            }
        }
        return result;
    }

    /** Giá trị các ô của 1 bản ghi; null nếu không có. */
    public Map<String, Object> load(String table, String idColumn, List<Attr> attrs, int id) throws SQLException {
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(select(table, idColumn, attrs) + " WHERE " + idColumn + " = ?")) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? row(rs, attrs) : null;
            }
        }
    }

    /** Ghi các ô (values lấy từ {@link #parse}). */
    public void save(String table, String idColumn, List<Attr> attrs, int id, Map<String, Object> values) throws SQLException {
        if (attrs.isEmpty()) return;
        StringBuilder sql = new StringBuilder("UPDATE " + table + " SET ");
        for (int i = 0; i < attrs.size(); i++) {
            sql.append(i > 0 ? ", " : "").append(attrs.get(i).column()).append(" = ?");
        }
        sql.append(" WHERE ").append(idColumn).append(" = ?");
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql.toString())) {
            int i = 1;
            for (Attr a : attrs) {
                Object v = values.get(a.param());
                switch (a.kind()) {
                    case INT -> { if (v == null) ps.setNull(i, Types.INTEGER); else ps.setInt(i, (Integer) v); }
                    case DECIMAL -> { if (v == null) ps.setNull(i, Types.NUMERIC); else ps.setBigDecimal(i, (BigDecimal) v); }
                    case CODE -> setString(ps, i, (String) v);
                    case BOOL -> ps.setBoolean(i, Boolean.TRUE.equals(v));
                    case IDS -> {
                        Integer[] arr = v == null ? new Integer[0] : ((List<?>) v).toArray(new Integer[0]);
                        ps.setArray(i, con.createArrayOf("integer", arr));
                    }
                }
                i++;
            }
            ps.setInt(i, id);
            ps.executeUpdate();
        }
    }

    /**
     * Đọc các ô từ request. Lỗi nhập trả về qua errors {tên ô: lỗi}.
     * Chọn nhiều gửi lên dạng "1,3,4".
     */
    public static Map<String, Object> parse(List<Attr> attrs, java.util.function.Function<String, String> raw,
            Map<String, String> errors) {
        Map<String, Object> values = new LinkedHashMap<>();
        for (Attr a : attrs) {
            String v = raw.apply(a.param());
            if (v != null) v = v.strip();
            if (v != null && v.isEmpty()) v = null;
            Object value = null;
            switch (a.kind()) {
                case BOOL -> value = v != null && (v.equals("on") || v.equals("true") || v.equals("1"));
                case CODE -> {
                    if (v != null && !a.codes().contains(v)) errors.putIfAbsent(a.param(), a.label() + " không hợp lệ");
                    else value = v;
                }
                case IDS -> {
                    List<Integer> ids = new ArrayList<>();
                    if (v != null) {
                        for (String part : v.split(",")) {
                            try {
                                int n = Integer.parseInt(part.trim());
                                if (n > 0 && !ids.contains(n)) ids.add(n);
                            } catch (NumberFormatException e) {
                                errors.putIfAbsent(a.param(), a.label() + " không hợp lệ");
                            }
                        }
                    }
                    value = ids;
                }
                case INT, DECIMAL -> {
                    if (v == null) break;
                    try {
                        BigDecimal n = new BigDecimal(v.replace(",", "."));
                        if (n.doubleValue() < a.min() || n.doubleValue() > a.max()) {
                            errors.putIfAbsent(a.param(), a.label() + " phải từ " + fmt(a.min()) + " đến " + fmt(a.max()));
                        } else if (a.kind() == Kind.INT) {
                            value = n.intValueExact();
                        } else {
                            value = n.stripTrailingZeros();
                        }
                    } catch (NumberFormatException | ArithmeticException e) {
                        errors.putIfAbsent(a.param(), a.label() + (a.kind() == Kind.INT ? " phải là số nguyên" : " phải là số"));
                    }
                }
            }
            values.put(a.param(), value);
        }
        return values;
    }

    /** Kiểm tra cặp "từ - đến": cả 2 có giá trị thì từ <= đến, lỗi ghi vào ô "đến". */
    public static void checkRange(Map<String, Object> values, String from, String to, String label, Map<String, String> errors) {
        Object a = values.get(from), b = values.get(to);
        if (a instanceof Number x && b instanceof Number y && x.doubleValue() > y.doubleValue()) {
            errors.putIfAbsent(to, label + ": giá trị sau phải lớn hơn hoặc bằng giá trị trước");
        }
    }

    private static String fmt(double d) {
        return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
    }

    private static String select(String table, String idColumn, List<Attr> attrs) {
        StringBuilder sql = new StringBuilder("SELECT " + idColumn);
        for (Attr a : attrs) sql.append(", ").append(a.column());
        return sql.append(" FROM ").append(table).toString();
    }

    private static Map<String, Object> row(ResultSet rs, List<Attr> attrs) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        for (Attr a : attrs) {
            Object v;
            switch (a.kind()) {
                case INT -> v = getInt(rs, a.column());
                case DECIMAL -> {
                    BigDecimal d = rs.getBigDecimal(a.column());
                    v = d == null ? null : d.stripTrailingZeros().toPlainString();
                }
                case BOOL -> v = rs.getBoolean(a.column());
                case IDS -> {
                    Array arr = rs.getArray(a.column());
                    v = arr == null ? List.of() : Arrays.asList((Integer[]) arr.getArray());
                }
                default -> v = rs.getString(a.column());
            }
            m.put(a.param(), v);
        }
        return m;
    }
}
