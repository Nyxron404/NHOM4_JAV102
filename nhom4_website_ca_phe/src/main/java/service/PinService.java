package service;

public class PinService {
    public enum Status { OK, WRONG, LOCKED }
    public static class Result {
        public Status status; public CurrentOperator operator;
        public int remainingAttempts; public int lockedSeconds;
    }

    private final OperatorDAO dao = new OperatorDAO();
    private final SettingDAO settings = new SettingDAO();

    public Result verify(int counterUserId, String pin) throws SQLException {
        String charset = settings.get("pin.charset");
        int length = Integer.parseInt(settings.get("pin.length"));
        int maxFailed = Integer.parseInt(settings.get("pin.max_failed"));
        String[] lockSecs = settings.get("pin.lock_seconds").split(",");

        try (Connection c = DBContext.getConnection()) {
            c.setAutoCommit(false);
            try {
                int failed, level, remain;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT pin_failed_count, pin_lock_level, "
                      + "COALESCE(CEIL(EXTRACT(EPOCH FROM (pin_locked_until - now())))::int, 0) "
                      + "FROM users WHERE user_id = ? FOR UPDATE")) {
                    ps.setInt(1, counterUserId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next(); failed = rs.getInt(1); level = rs.getInt(2); remain = rs.getInt(3);
                    }
                }
                Result r = new Result();
                if (remain > 0) { c.commit(); r.status = Status.LOCKED; r.lockedSeconds = remain; return r; }

                CurrentOperator op = PinUtil.isValidFormat(pin, charset, length)
                        ? dao.findActiveByPin(c, PinUtil.hmac(pin)) : null;

                if (op != null) {
                    exec(c, "UPDATE users SET pin_failed_count = 0, pin_lock_level = 0, pin_locked_until = NULL WHERE user_id = ?", counterUserId);
                    c.commit(); r.status = Status.OK; r.operator = op; return r;
                }

                failed++;
                if (failed >= maxFailed) {
                    int secs = Integer.parseInt(lockSecs[Math.min(level, lockSecs.length - 1)].trim());
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE users SET pin_failed_count = 0, pin_lock_level = pin_lock_level + 1, "
                          + "pin_locked_until = now() + make_interval(secs => ?) WHERE user_id = ?")) {
                        ps.setInt(1, secs); ps.setInt(2, counterUserId); ps.executeUpdate();
                    }
                    AuditLogDAO.log(c, counterUserId, null, "PIN_LOCKED", "users", (long) counterUserId,
                            "{\"lockedSeconds\":" + secs + "}");
                    c.commit(); r.status = Status.LOCKED; r.lockedSeconds = secs; return r;
                }
                try (PreparedStatement ps = c.prepareStatement(
                        "UPDATE users SET pin_failed_count = ? WHERE user_id = ?")) {
                    ps.setInt(1, failed); ps.setInt(2, counterUserId); ps.executeUpdate();
                }
                c.commit(); r.status = Status.WRONG; r.remainingAttempts = maxFailed - failed; return r;
            } catch (SQLException e) { c.rollback(); throw e; }
        }
    }

    /** Chủ tạo nhân viên. Trả về PIN rõ, chỉ hiện cho chủ đúng 1 lần. */
    public String createStaff(String fullName, int ownerUserId, int ownerOperatorId) throws SQLException {
        return withNewPin((c, hmac) -> {
            int id = dao.insertStaff(c, fullName, hmac, ownerUserId);
            AuditLogDAO.log(c, ownerUserId, ownerOperatorId, "CREATE_OPERATOR", "operators", (long) id, null);
        });
    }

    public String resetPin(int operatorId, int ownerUserId, int ownerOperatorId) throws SQLException {
        return withNewPin((c, hmac) -> {
            dao.updatePin(c, operatorId, hmac);
            AuditLogDAO.log(c, ownerUserId, ownerOperatorId, "RESET_PIN", "operators", (long) operatorId, null);
        });
    }

    private interface PinWriter { void write(Connection c, String hmac) throws SQLException; }

    private String withNewPin(PinWriter writer) throws SQLException {
        String charset = settings.get("pin.charset");
        int length = Integer.parseInt(settings.get("pin.length"));
        for (int i = 0; i < 10; i++) {
            String pin = PinUtil.generate(charset, length);
            String hmac = PinUtil.hmac(pin);
            try (Connection c = DBContext.getConnection()) {
                c.setAutoCommit(false);
                try {
                    if (dao.pinExists(c, hmac)) { c.rollback(); continue; }
                    writer.write(c, hmac);
                    c.commit();
                    return pin;
                } catch (SQLException e) {
                    c.rollback();
                    if (!"23505".equals(e.getSQLState())) throw e;   // trùng PIN do tạo đồng thời: sinh lại
                }
            }
        }
        throw new SQLException("Không sinh được PIN không trùng");
    }

    private void exec(Connection c, String sql, int p) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) { ps.setInt(1, p); ps.executeUpdate(); }
    }
}
