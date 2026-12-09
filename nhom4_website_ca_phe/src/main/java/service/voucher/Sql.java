package service.voucher;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Hàm phụ JDBC cho phần voucher: chạy câu SQL có tham số, đọc kết quả thành Map (tên cột snake_case -> camelCase). */
final class Sql {

    private Sql() {}

    static PreparedStatement prepare(Connection con, String sql, Object... params) throws SQLException {
        PreparedStatement ps = con.prepareStatement(sql);
        for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
        return ps;
    }

    static int exec(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(con, sql, params)) {
            return ps.executeUpdate();
        }
    }

    static List<Map<String, Object>> rows(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (PreparedStatement ps = prepare(con, sql, params);
             ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData md = rs.getMetaData();
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                for (int i = 1; i <= md.getColumnCount(); i++) {
                    Object v = rs.getObject(i);
                    if (v instanceof Timestamp) v = rs.getObject(i, OffsetDateTime.class);
                    m.put(camel(md.getColumnLabel(i)), v);
                }
                list.add(m);
            }
        }
        return list;
    }

    static Map<String, Object> one(Connection con, String sql, Object... params) throws SQLException {
        List<Map<String, Object>> list = rows(con, sql, params);
        return list.isEmpty() ? null : list.get(0);
    }

    static long insertId(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = prepare(con, sql, params);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getLong(1);
        }
    }

    static String camel(String key) {
        StringBuilder sb = new StringBuilder();
        boolean upper = false;
        for (char c : key.toCharArray()) {
            if (c == '_') { upper = true; continue; }
            sb.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        return sb.toString();
    }
}
