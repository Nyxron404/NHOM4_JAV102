package dao;

public class OperatorDAO {
    private static final String SEL = "SELECT operator_id, operator_code, full_name FROM operators ";

    public CurrentOperator findActiveByPin(Connection c, String pinHmac) throws SQLException {
        return one(c, SEL + "WHERE pin_hmac = ? AND is_active", pinHmac);
    }
    public CurrentOperator findByUserId(int userId) throws SQLException {
        try (Connection c = DBContext.getConnection()) {
            return one(c, SEL + "WHERE user_id = ? AND is_active", userId);
        }
    }
    public boolean pinExists(Connection c, String pinHmac) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT 1 FROM operators WHERE pin_hmac = ? AND is_active")) {
            ps.setString(1, pinHmac);
            try (ResultSet rs = ps.executeQuery()) { return rs.next(); }
        }
    }
    public int insertStaff(Connection c, String fullName, String pinHmac, int createdBy) throws SQLException {
        String sql = "INSERT INTO operators (operator_code, full_name, pin_hmac, pin_set_at, created_by) "
                   + "VALUES ('NV' || LPAD(((SELECT COUNT(*) FROM operators WHERE user_id IS NULL) + 1)::text, 3, '0'), "
                   + "?, ?, now(), ?) RETURNING operator_id";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, fullName); ps.setString(2, pinHmac); ps.setInt(3, createdBy);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getInt(1); }
        }
    }
    public void updatePin(Connection c, int operatorId, String pinHmac) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "UPDATE operators SET pin_hmac = ?, pin_set_at = now() WHERE operator_id = ? AND user_id IS NULL")) {
            ps.setString(1, pinHmac); ps.setInt(2, operatorId); ps.executeUpdate();
        }
    }
    public void deactivate(int operatorId) throws SQLException {
        try (Connection c = DBContext.getConnection();
             PreparedStatement ps = c.prepareStatement(
                "UPDATE operators SET is_active = false, deactivated_at = now() WHERE operator_id = ? AND user_id IS NULL")) {
            ps.setInt(1, operatorId); ps.executeUpdate();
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
