package service.longdtta00178;

import dao.longdtta00178.OperatorDAO;
import dao.minhpvth08530.DBContext;
import models.longdtta00178.CurrentOperator;
import util.longdtta00178.OperatorContext;
import util.longdtta00178.PinUtil;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/** Xác thực PIN (khóa tăng dần khi sai) và cấp PIN mới cho nhân viên quầy. */
public class PinService {

    public enum Status { OK, WRONG, LOCKED }

    public static class Result {
        public Status status;
        public CurrentOperator operator;
        public int remainingAttempts;
        public int lockedSeconds;
    }

    private final OperatorDAO dao = new OperatorDAO();

    /** counterUserId = tài khoản quầy đang đăng nhập (bộ đếm sai tính theo tài khoản này). */
    public Result verify(int counterUserId, String pin) throws SQLException {
        String charset = OperatorContext.setting("pin.charset");
        int length = OperatorContext.settingInt("pin.length", 6);
        int maxFailed = OperatorContext.settingInt("pin.max_failed", 5);
        String lockConfig = OperatorContext.setting("pin.lock_seconds");
        String[] lockSecs = (lockConfig == null ? "60,300,1800" : lockConfig).split(",");

        try (Connection c = DBContext.getConnection()) {
            c.setAutoCommit(false);
            try {
                int failed;
                int level;
                int remain;
                try (PreparedStatement ps = c.prepareStatement("""
                        SELECT pin_failed_count, pin_lock_level,
                               COALESCE(CEIL(EXTRACT(EPOCH FROM (pin_locked_until - now())))::int, 0)
                        FROM users WHERE user_id = ? FOR UPDATE
                        """)) {
                    ps.setInt(1, counterUserId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy tài khoản");
                        failed = rs.getInt(1);
                        level = rs.getInt(2);
                        remain = rs.getInt(3);
                    }
                }
                Result r = new Result();
                if (remain > 0) {
                    c.commit();
                    r.status = Status.LOCKED;
                    r.lockedSeconds = remain;
                    return r;
                }

                CurrentOperator op = PinUtil.isValidFormat(pin, charset, length)
                        ? dao.findActiveByPin(c, PinUtil.hmac(pin)) : null;

                if (op != null) {
                    try (PreparedStatement ps = c.prepareStatement(
                            "UPDATE users SET pin_failed_count = 0, pin_lock_level = 0, pin_locked_until = NULL WHERE user_id = ?")) {
                        ps.setInt(1, counterUserId);
                        ps.executeUpdate();
                    }
                    c.commit();
                    r.status = Status.OK;
                    r.operator = op;
                    return r;
                }

                failed++;
                if (failed >= maxFailed) {
                    int secs = Integer.parseInt(lockSecs[Math.min(level, lockSecs.length - 1)].trim());
                    try (PreparedStatement ps = c.prepareStatement("""
                            UPDATE users SET pin_failed_count = 0, pin_lock_level = pin_lock_level + 1,
                                   pin_locked_until = now() + make_interval(secs => ?)
                            WHERE user_id = ?
                            """)) {
                        ps.setInt(1, secs);
                        ps.setInt(2, counterUserId);
                        ps.executeUpdate();
                    }
                    OperatorDAO.audit(c, counterUserId, null, "PIN_LOCKED", "users", (long) counterUserId,
                            "{\"lockedSeconds\":" + secs + "}");
                    c.commit();
                    r.status = Status.LOCKED;
                    r.lockedSeconds = secs;
                    return r;
                }
                try (PreparedStatement ps = c.prepareStatement("UPDATE users SET pin_failed_count = ? WHERE user_id = ?")) {
                    ps.setInt(1, failed);
                    ps.setInt(2, counterUserId);
                    ps.executeUpdate();
                }
                c.commit();
                r.status = Status.WRONG;
                r.remainingAttempts = maxFailed - failed;
                return r;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        }
    }

    /** Chủ tạo nhân viên. Trả PIN rõ, chỉ hiện cho chủ đúng 1 lần. */
    public String createStaff(String fullName, int ownerUserId) throws SQLException {
        if (fullName == null || fullName.isBlank()) throw new IllegalArgumentException("Nhập họ tên nhân viên");
        String name = java.text.Normalizer.normalize(fullName, java.text.Normalizer.Form.NFC).strip();
        return withNewPin((c, hmac) -> {
            int id = dao.insertStaff(c, name, hmac, ownerUserId);
            OperatorDAO.audit(c, ownerUserId, null, "CREATE_OPERATOR", "operators", (long) id, null);
        });
    }

    /** Chủ cấp lại PIN (nhân viên quên / lộ PIN). PIN cũ hết hiệu lực ngay. */
    public String resetPin(int operatorId, int ownerUserId) throws SQLException {
        return withNewPin((c, hmac) -> {
            dao.updatePin(c, operatorId, hmac);
            OperatorDAO.audit(c, ownerUserId, null, "RESET_PIN", "operators", (long) operatorId, null);
        });
    }

    private interface PinWriter {
        void write(Connection c, String hmac) throws SQLException;
    }

    private String withNewPin(PinWriter writer) throws SQLException {
        String charset = OperatorContext.setting("pin.charset");
        int length = OperatorContext.settingInt("pin.length", 6);
        if (charset == null || charset.isEmpty()) throw new IllegalStateException("Thiếu cấu hình pin.charset");
        for (int i = 0; i < 10; i++) {
            String pin = PinUtil.generate(charset, length);
            String hmac = PinUtil.hmac(pin);
            try (Connection c = DBContext.getConnection()) {
                c.setAutoCommit(false);
                try {
                    if (dao.pinExists(c, hmac)) {
                        c.rollback();
                        continue;
                    }
                    writer.write(c, hmac);
                    c.commit();
                    return pin;
                } catch (SQLException e) {
                    c.rollback();
                    if (!"23505".equals(e.getSQLState())) throw e;   // trùng PIN do tạo cùng lúc -> sinh lại
                } catch (RuntimeException e) {
                    c.rollback();
                    throw e;
                }
            }
        }
        throw new SQLException("Không sinh được PIN không trùng, thử lại");
    }
}