package dao.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;

import uri.DBConnect;

/**
 * Mã OTP gửi tới SĐT khách (đăng ký, quên mật khẩu, đổi SĐT).
 * <p>Bảng: customer_otps. Chỉ lưu mã đã băm (code_hash), không lưu mã gốc.</p>
 */
public class CustomerOtpDAO {

    /** Kết quả kiểm tra giới hạn trước khi tạo mã mới. */
    public record IssueResult(long otpId, int waitSeconds, boolean dailyLimitReached) {
        public boolean ok() { return otpId > 0; }
    }

    /** Kết quả nhập mã. */
    public enum VerifyStatus { OK, WRONG, NO_ACTIVE_CODE, TOO_MANY_ATTEMPTS }

    public record VerifyResult(VerifyStatus status, long otpId, int attemptsLeft) {}

    /**
     * Tạo mã mới nếu không vướng giới hạn. Khóa theo SĐT (advisory lock) để 2 yêu cầu cùng lúc không vượt giới hạn.
     * Mã cũ chưa dùng cùng mục đích bị cho hết hạn ngay, chỉ mã mới nhất còn hiệu lực.
     *
     * @param resendSeconds thời gian chờ giữa 2 lần gửi (cùng SĐT, cùng mục đích)
     * @param dailyLimit    số mã tối đa / SĐT / ngày (giờ Việt Nam), mọi mục đích
     */
    public IssueResult issue(String phone, String purpose, String codeHash, String channel,
                             int ttlSeconds, int resendSeconds, int dailyLimit, String ip) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                try (PreparedStatement ps = con.prepareStatement("SELECT pg_advisory_xact_lock(hashtext('otp:' || ?))")) {
                    ps.setString(1, phone);
                    ps.execute();
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT
                          (SELECT GREATEST(0, CEIL(EXTRACT(EPOCH FROM (MAX(sent_at) + make_interval(secs => ?) - now()))))::int
                           FROM customer_otps WHERE phone = ? AND purpose = ?) AS wait_s,
                          (SELECT COUNT(*) FROM customer_otps
                           WHERE phone = ?
                             AND sent_at >= (date_trunc('day', now() AT TIME ZONE 'Asia/Ho_Chi_Minh')
                                             AT TIME ZONE 'Asia/Ho_Chi_Minh')) AS sent_today
                        """)) {
                    ps.setInt(1, resendSeconds);
                    ps.setString(2, phone);
                    ps.setString(3, purpose);
                    ps.setString(4, phone);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        int wait = rs.getInt("wait_s");
                        if (wait > 0) {
                            con.rollback();
                            return new IssueResult(0, wait, false);
                        }
                        if (rs.getInt("sent_today") >= dailyLimit) {
                            con.rollback();
                            return new IssueResult(0, 0, true);
                        }
                    }
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE customer_otps SET expires_at = now()
                        WHERE phone = ? AND purpose = ? AND verified_at IS NULL AND expires_at > now()
                        """)) {
                    ps.setString(1, phone);
                    ps.setString(2, purpose);
                    ps.executeUpdate();
                }
                long otpId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customer_otps (phone, purpose, code_hash, channel, expires_at, ip_address)
                        VALUES (?, ?, ?, ?, now() + make_interval(secs => ?), CAST(? AS INET))
                        RETURNING otp_id
                        """)) {
                    ps.setString(1, phone);
                    ps.setString(2, purpose);
                    ps.setString(3, codeHash);
                    ps.setString(4, channel);
                    ps.setInt(5, ttlSeconds);
                    if (ip == null || ip.isBlank()) ps.setNull(6, Types.VARCHAR); else ps.setString(6, ip);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        otpId = rs.getLong(1);
                    }
                }
                con.commit();
                return new IssueResult(otpId, 0, false);
            } catch (SQLException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Ghi mã tin nhắn của nhà cung cấp (Zalo/SMS) sau khi gửi được. */
    public void setProviderMessageId(long otpId, String providerMsgId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("UPDATE customer_otps SET provider_msg_id = ? WHERE otp_id = ?")) {
            ps.setString(1, providerMsgId);
            ps.setLong(2, otpId);
            ps.executeUpdate();
        }
    }

    /** Gửi lỗi: cho mã hết hạn để khách bấm gửi lại (vẫn tính vào giới hạn ngày để chống spam). */
    public void expire(long otpId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "UPDATE customer_otps SET expires_at = GREATEST(now(), sent_at + interval '1 millisecond') WHERE otp_id = ?")) {
            ps.setLong(1, otpId);
            ps.executeUpdate();
        }
    }

    /**
     * Kiểm tra mã khách nhập với mã mới nhất còn hạn. Khóa dòng (FOR UPDATE) để đếm số lần sai chính xác.
     *
     * @param codeHash    băm của mã khách nhập (cùng cách băm lúc tạo)
     * @param maxAttempts số lần sai tối đa của 1 mã
     */
    public VerifyResult verify(String phone, String purpose, String codeHash, int maxAttempts) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                long otpId;
                int attempts;
                String stored;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT otp_id, attempt_count, code_hash FROM customer_otps
                        WHERE phone = ? AND purpose = ? AND verified_at IS NULL AND expires_at > now()
                        ORDER BY sent_at DESC LIMIT 1
                        FOR UPDATE
                        """)) {
                    ps.setString(1, phone);
                    ps.setString(2, purpose);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            con.rollback();
                            return new VerifyResult(VerifyStatus.NO_ACTIVE_CODE, 0, 0);
                        }
                        otpId = rs.getLong(1);
                        attempts = rs.getInt(2);
                        stored = rs.getString(3).trim();
                    }
                }
                if (attempts >= maxAttempts) {
                    con.rollback();
                    return new VerifyResult(VerifyStatus.TOO_MANY_ATTEMPTS, otpId, 0);
                }
                boolean match = java.security.MessageDigest.isEqual(
                        stored.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                        codeHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
                if (match) {
                    try (PreparedStatement ps = con.prepareStatement(
                            "UPDATE customer_otps SET verified_at = now() WHERE otp_id = ?")) {
                        ps.setLong(1, otpId);
                        ps.executeUpdate();
                    }
                    con.commit();
                    return new VerifyResult(VerifyStatus.OK, otpId, maxAttempts - attempts);
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE customer_otps SET attempt_count = attempt_count + 1 WHERE otp_id = ?")) {
                    ps.setLong(1, otpId);
                    ps.executeUpdate();
                }
                con.commit();
                int left = maxAttempts - attempts - 1;
                return new VerifyResult(left > 0 ? VerifyStatus.WRONG : VerifyStatus.TOO_MANY_ATTEMPTS, otpId, left);
            } catch (SQLException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * Mã đã xác thực còn dùng được cho bước kế tiếp (tạo tài khoản / đặt lại mật khẩu) trong withinMinutes phút.
     * Dùng ở bước 3 để chắc chắn SĐT trong yêu cầu đúng là SĐT vừa xác thực.
     */
    public boolean isRecentlyVerified(long otpId, String phone, String purpose, int withinMinutes) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT 1 FROM customer_otps
                     WHERE otp_id = ? AND phone = ? AND purpose = ?
                       AND verified_at IS NOT NULL AND verified_at > now() - make_interval(mins => ?)
                     """)) {
            ps.setLong(1, otpId);
            ps.setString(2, phone);
            ps.setString(3, purpose);
            ps.setInt(4, withinMinutes);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Thời điểm sent_at gần nhất (cho màn hình đếm ngược). */
    public OffsetDateTime lastSentAt(String phone, String purpose) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT MAX(sent_at) FROM customer_otps WHERE phone = ? AND purpose = ?")) {
            ps.setString(1, phone);
            ps.setString(2, purpose);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject(1, OffsetDateTime.class) : null;
            }
        }
    }

    /** Số mã đã gửi hôm nay (giờ VN) qua 1 kênh, mọi SĐT; dùng để không vượt hạn mức của nhà cung cấp SMS. */
    public int countSentToday(String channel) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT COUNT(*) FROM customer_otps
                     WHERE channel = ?
                       AND sent_at >= (date_trunc('day', now() AT TIME ZONE 'Asia/Ho_Chi_Minh') AT TIME ZONE 'Asia/Ho_Chi_Minh')
                     """)) {
            ps.setString(1, channel);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
