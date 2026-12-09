package dao.longdtta00178;

import dao.minhpvth08530.DBContext;
import models.longdtta00178.CurrentOperator;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Bảng operators: chủ (gắn user_id, không PIN) + nhân viên quầy (PIN). */
public class OperatorDAO {

    private static final String SEL = "SELECT operator_id, operator_code, full_name FROM operators ";

    public CurrentOperator findActiveByPin(Connection c, String pinHmac) throws SQLException {
        return one(c, SEL + "WHERE pin_hmac = ? AND is_active", pinHmac);
    }

    /** Người thao tác của tài khoản chủ; chưa có (tài khoản chủ tạo sau) thì tạo luôn. */
    public CurrentOperator ensureOwner(int userId, String fullName) throws SQLException {
        try (Connection c = DBContext.getConnection()) {
            CurrentOperator op = one(c, SEL + "WHERE user_id = ?", userId);
            if (op != null) return op;
            try (PreparedStatement ps = c.prepareStatement("""
                    INSERT INTO operators (operator_code, full_name, user_id)
                    VALUES ('CCH-' || ?, ?, ?)
                    ON CONFLICT (user_id) DO UPDATE SET full_name = EXCLUDED.full_name
                    RETURNING operator_id, operator_code, full_name
                    """)) {
                ps.setInt(1, userId);
                ps.setString(2, fullName);
                ps.setInt(3, userId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return new CurrentOperator(rs.getInt(1), rs.getString(2), rs.getString(3));
                }
            }
        }
    }

    public boolean pinExists(Connection c, String pinHmac) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM operators WHERE pin_hmac = ? AND is_active")) {
            ps.setString(1, pinHmac);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    public int insertStaff(Connection c, String fullName, String pinHmac, int createdBy) throws SQLException {
        String sql = """
                INSERT INTO operators (operator_code, full_name, pin_hmac, pin_set_at, created_by)
                VALUES ('NV' || LPAD(((SELECT COUNT(*) FROM operators WHERE user_id IS NULL) + 1)::text, 3, '0'),
                        ?, ?, now(), ?)
                RETURNING operator_id
                """;
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, fullName);
            ps.setString(2, pinHmac);
            ps.setInt(3, createdBy);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    public void updatePin(Connection c, int operatorId, String pinHmac) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE operators SET pin_hmac = ?, pin_set_at = now() WHERE operator_id = ? AND user_id IS NULL AND is_active")) {
            ps.setString(1, pinHmac);
            ps.setInt(2, operatorId);
            if (ps.executeUpdate() == 0) throw new IllegalArgumentException("Không tìm thấy nhân viên đang hoạt động");
        }
    }

    public void deactivate(int operatorId, int ownerUserId) throws SQLException {
        try (Connection c = DBContext.getConnection()) {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE operators SET is_active = false, deactivated_at = now() WHERE operator_id = ? AND user_id IS NULL AND is_active")) {
                ps.setInt(1, operatorId);
                if (ps.executeUpdate() == 0) throw new IllegalArgumentException("Không tìm thấy nhân viên đang hoạt động");
            }
            audit(c, ownerUserId, null, "DEACTIVATE_OPERATOR", "operators", (long) operatorId, null);
        }
    }

    /** Danh sách nhân viên quầy cho chủ (không trả PIN). */
    public List<Map<String, Object>> listStaff() throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection c = DBContext.getConnection();
             PreparedStatement ps = c.prepareStatement("""
                     SELECT operator_id, operator_code, full_name, is_active,
                            to_char(pin_set_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY HH24:MI') AS pin_set_at
                     FROM operators WHERE user_id IS NULL
                     ORDER BY is_active DESC, operator_code
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("operatorId", rs.getInt(1));
                m.put("operatorCode", rs.getString(2));
                m.put("fullName", rs.getString(3));
                m.put("active", rs.getBoolean(4));
                m.put("pinSetAt", rs.getString(5));
                list.add(m);
            }
        }
        return list;
    }

    /** Ghi audit_logs; operatorId null thì DB tự lấy người đang giữ quầy (fn_current_operator). */
    public static void audit(Connection c, Integer userId, Integer operatorId, String action,
                             String entityType, Long entityId, String detailJson) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("""
                INSERT INTO audit_logs (user_id, operator_id, action, entity_type, entity_id, detail)
                VALUES (?, COALESCE(?, fn_current_operator()), ?, ?, ?, ?::jsonb)
                """)) {
            ps.setObject(1, userId, Types.INTEGER);
            ps.setObject(2, operatorId, Types.INTEGER);
            ps.setString(3, action);
            ps.setString(4, entityType);
            ps.setObject(5, entityId, Types.BIGINT);
            ps.setString(6, detailJson);
            ps.executeUpdate();
        }
    }

    private CurrentOperator one(Connection c, String sql, Object p) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, p);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new CurrentOperator(rs.getInt(1), rs.getString(2), rs.getString(3)) : null;
            }
        }
    }
}