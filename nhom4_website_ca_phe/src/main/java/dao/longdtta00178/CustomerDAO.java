package dao.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

import models.longdtta00178.Customer;
import models.longdtta00178.CustomerAccount;
import models.longdtta00178.MembershipTier;
import uri.DBConnect;

/**
 * Khách hàng thành viên: hồ sơ, tài khoản đăng nhập, đồng ý xử lý dữ liệu, bảng hạng.
 * <p>Bảng: customers, customer_accounts, customer_consents, membership_tiers.</p>
 * <p>Khách tự đăng ký (nhân viên không tạo tài khoản). SĐT là định danh, duy nhất khi chưa xóa.</p>
 */
public class CustomerDAO {

    /** Lỗi trùng SĐT khi đăng ký (bắt từ unique index ux_customers_phone). */
    public static class PhoneTakenException extends Exception {
        public PhoneTakenException() { super("Số điện thoại đã có tài khoản"); }
    }

    private static final String SELECT_CUSTOMER = """
            SELECT c.customer_id, c.phone, c.display_name, c.email, c.birth_date, c.tier_id,
                   c.tier_since, c.tier_until, c.status, c.created_at, c.updated_at, c.anonymized_at,
                   t.tier_code, t.tier_name, t.color_hex
            FROM customers c
            LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
            """;

    /* =========================================================
       ĐỌC HỒ SƠ
       ========================================================= */
    public Customer findById(long customerId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(SELECT_CUSTOMER + " WHERE c.customer_id = ?")) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapCustomer(rs) : null;
            }
        }
    }

    /** Tìm theo SĐT (đã chuẩn hóa 0xxxxxxxxx). Khách đã xóa có phone NULL nên không bao giờ khớp. */
    public Customer findByPhone(String phone) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(SELECT_CUSTOMER + " WHERE c.phone = ?")) {
            ps.setString(1, phone);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? mapCustomer(rs) : null;
            }
        }
    }

    public CustomerAccount findAccount(long customerId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT customer_id, password_hash, phone_verified_at, failed_login_count, locked_until,
                            last_login_at, password_changed_at, created_at
                     FROM customer_accounts WHERE customer_id = ?
                     """)) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                CustomerAccount a = new CustomerAccount();
                a.setCustomerId(rs.getLong("customer_id"));
                a.setPasswordHash(rs.getString("password_hash"));
                a.setPhoneVerifiedAt(rs.getObject("phone_verified_at", OffsetDateTime.class));
                a.setFailedLoginCount(rs.getInt("failed_login_count"));
                a.setLockedUntil(rs.getObject("locked_until", OffsetDateTime.class));
                a.setLastLoginAt(rs.getObject("last_login_at", OffsetDateTime.class));
                a.setPasswordChangedAt(rs.getObject("password_changed_at", OffsetDateTime.class));
                a.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
                return a;
            }
        }
    }

    /* =========================================================
       ĐĂNG KÝ: 1 transaction tạo khách (hạng thấp nhất) + tài khoản + các dòng đồng ý
       ========================================================= */
    /**
     * @param passwordHash      chuỗi từ PasswordHasher.hash
     * @param promotionConsent  khách tự tích nhận khuyến mãi (mặc định KHÔNG tích sẵn)
     * @param zaloConsent       khách tự tích nhận tin Zalo
     * @return customer_id mới
     */
    public long register(String phone, String displayName, String passwordHash,
                         boolean promotionConsent, boolean zaloConsent,
                         String policyVersion, String ip, String userAgent)
            throws SQLException, PhoneTakenException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                long customerId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customers (phone, display_name, tier_id, tier_since)
                        SELECT ?, ?, t.tier_id, now()
                        FROM (SELECT tier_id FROM membership_tiers WHERE is_active
                              ORDER BY sort_order LIMIT 1) t
                        RETURNING customer_id
                        """)) {
                    ps.setString(1, phone);
                    ps.setString(2, displayName);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Chưa có hạng thành viên nào đang bật (membership_tiers)");
                        customerId = rs.getLong(1);
                    }
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customer_accounts (customer_id, password_hash, phone_verified_at)
                        VALUES (?, ?, now())
                        """)) {
                    ps.setLong(1, customerId);
                    ps.setString(2, passwordHash);
                    ps.executeUpdate();
                }
                insertConsent(con, customerId, "ACCOUNT", true, policyVersion, "WEB_SIGNUP", ip, userAgent);
                insertConsent(con, customerId, "PROMOTION", promotionConsent, policyVersion, "WEB_SIGNUP", ip, userAgent);
                insertConsent(con, customerId, "ZALO_MESSAGE", zaloConsent, policyVersion, "WEB_SIGNUP", ip, userAgent);
                // Voucher chào mừng (chiến dịch nguồn WELCOME đang chạy). Lỗi không chặn đăng ký.
                service.voucher.VoucherService.issueWelcome(con, customerId);
                con.commit();
                return customerId;
            } catch (SQLException e) {
                con.rollback();
                if ("23505".equals(e.getSQLState())) throw new PhoneTakenException();
                throw e;
            }
        }
    }

    /**
     * 14/12: nhân viên tạo tài khoản hộ khách tại quầy, sau khi khách đọc đúng mã OTP gửi về SĐT.
     * Tài khoản CHƯA có mật khẩu (password_hash NULL): khách tự đặt bằng "Quên mật khẩu" ở trang thành viên.
     * Đồng ý ghi method COUNTER (nhân viên hỏi khách và tích thay). Ghi audit_logs CUSTOMER_CREATE.
     * @return customer_id mới
     */
    public long registerAtCounter(String phone, String displayName, boolean promotionConsent,
                                  String policyVersion, int userId, long otpId)
            throws SQLException, PhoneTakenException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                long customerId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customers (phone, display_name, tier_id, tier_since)
                        SELECT ?, ?, t.tier_id, now()
                        FROM (SELECT tier_id FROM membership_tiers WHERE is_active
                              ORDER BY sort_order LIMIT 1) t
                        RETURNING customer_id
                        """)) {
                    ps.setString(1, phone);
                    ps.setString(2, displayName);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Chưa có hạng thành viên nào đang bật (membership_tiers)");
                        customerId = rs.getLong(1);
                    }
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customer_accounts (customer_id, password_hash, phone_verified_at, created_by_user_id)
                        VALUES (?, NULL, now(), ?)
                        """)) {
                    ps.setLong(1, customerId);
                    ps.setInt(2, userId);
                    ps.executeUpdate();
                }
                insertConsent(con, customerId, "ACCOUNT", true, policyVersion, "COUNTER", null, null);
                insertConsent(con, customerId, "PROMOTION", promotionConsent, policyVersion, "COUNTER", null, null);
                insertConsent(con, customerId, "ZALO_MESSAGE", false, policyVersion, "COUNTER", null, null);
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, 'CUSTOMER_CREATE', 'customers', ?, CAST(? AS JSONB))
                        """)) {
                    ps.setInt(1, userId);
                    ps.setLong(2, customerId);
                    ps.setString(3, "{\"channel\":\"COUNTER\",\"otpId\":" + otpId + "}");
                    ps.executeUpdate();
                }
                service.voucher.VoucherService.issueWelcome(con, customerId);
                con.commit();
                return customerId;
            } catch (SQLException e) {
                con.rollback();
                if ("23505".equals(e.getSQLState())) throw new PhoneTakenException();
                throw e;
            }
        }
    }

    /** Khách đổi lựa chọn nhận khuyến mãi / tin Zalo trên trang thành viên: ghi thêm dòng mới, không sửa dòng cũ. */
    public void addConsent(long customerId, String purpose, boolean granted, String policyVersion,
                           String ip, String userAgent) throws SQLException {
        try (Connection con = connect()) {
            insertConsent(con, customerId, purpose, granted, policyVersion, "WEB_PROFILE", ip, userAgent);
        }
    }

    private static void insertConsent(Connection con, long customerId, String purpose, boolean granted,
                                      String policyVersion, String method, String ip, String userAgent)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO customer_consents (customer_id, purpose, granted, policy_version, method, ip_address, user_agent)
                VALUES (?, ?, ?, ?, ?, CAST(? AS INET), ?)
                """)) {
            ps.setLong(1, customerId);
            ps.setString(2, purpose);
            ps.setBoolean(3, granted);
            ps.setString(4, policyVersion);
            ps.setString(5, method);
            setNullable(ps, 6, ip);
            setNullable(ps, 7, userAgent == null ? null
                    : userAgent.substring(0, Math.min(255, userAgent.length())));
            ps.executeUpdate();
        }
    }

    /* =========================================================
       ĐĂNG NHẬP: đếm sai, khóa tạm
       ========================================================= */
    /**
     * Ghi 1 lần sai mật khẩu. Đủ maxFailed lần thì khóa lockMinutes phút và đếm lại từ 0.
     * @return thời điểm hết khóa nếu vừa bị khóa, null nếu chưa
     */
    public OffsetDateTime recordLoginFailure(long customerId, int maxFailed, int lockMinutes) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     UPDATE customer_accounts
                     SET locked_until = CASE WHEN failed_login_count + 1 >= ?
                                             THEN now() + make_interval(mins => ?) ELSE locked_until END,
                         failed_login_count = CASE WHEN failed_login_count + 1 >= ? THEN 0
                                                   ELSE failed_login_count + 1 END
                     WHERE customer_id = ?
                     RETURNING CASE WHEN locked_until > now() THEN locked_until END
                     """)) {
            ps.setInt(1, maxFailed);
            ps.setInt(2, lockMinutes);
            ps.setInt(3, maxFailed);
            ps.setLong(4, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getObject(1, OffsetDateTime.class) : null;
            }
        }
    }

    public void recordLoginSuccess(long customerId) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     UPDATE customer_accounts
                     SET failed_login_count = 0, locked_until = NULL, last_login_at = now()
                     WHERE customer_id = ?
                     """)) {
            ps.setLong(1, customerId);
            ps.executeUpdate();
        }
    }

    /** Đặt mật khẩu mới (quên mật khẩu qua OTP hoặc đổi trong trang thành viên); mở khóa luôn. */
    public void updatePassword(long customerId, String passwordHash) throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     UPDATE customer_accounts
                     SET password_hash = ?, password_changed_at = now(), failed_login_count = 0, locked_until = NULL
                     WHERE customer_id = ?
                     """)) {
            ps.setString(1, passwordHash);
            ps.setLong(2, customerId);
            ps.executeUpdate();
        }
    }

    /* =========================================================
       HỒ SƠ
       ========================================================= */
    public void updateProfile(long customerId, String displayName, String email, LocalDate birthDate)
            throws SQLException {
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     UPDATE customers SET display_name = ?, email = ?, birth_date = ?, updated_at = now()
                     WHERE customer_id = ? AND status <> 'DELETED'
                     """)) {
            ps.setString(1, displayName);
            setNullable(ps, 2, email);
            if (birthDate == null) ps.setNull(3, Types.DATE); else ps.setObject(3, birthDate);
            ps.setLong(4, customerId);
            ps.executeUpdate();
        }
    }

    /* =========================================================
       BẢNG HẠNG
       ========================================================= */
    public List<MembershipTier> listTiers() throws SQLException {
        List<MembershipTier> list = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT tier_id, tier_code, tier_name, min_spend, sort_order, color_hex, description, is_active
                     FROM membership_tiers ORDER BY sort_order
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                MembershipTier t = new MembershipTier();
                t.setTierId(rs.getInt("tier_id"));
                t.setTierCode(rs.getString("tier_code"));
                t.setTierName(rs.getString("tier_name"));
                t.setMinSpend(rs.getBigDecimal("min_spend"));
                t.setSortOrder(rs.getInt("sort_order"));
                t.setColorHex(rs.getString("color_hex"));
                t.setDescription(rs.getString("description"));
                t.setIsActive(rs.getBoolean("is_active"));
                list.add(t);
            }
        }
        return list;
    }

    /* ========================================================= */
    private static Customer mapCustomer(ResultSet rs) throws SQLException {
        Customer c = new Customer();
        c.setCustomerId(rs.getLong("customer_id"));
        c.setPhone(rs.getString("phone"));
        c.setDisplayName(rs.getString("display_name"));
        c.setEmail(rs.getString("email"));
        c.setBirthDate(rs.getObject("birth_date", LocalDate.class));
        int tierId = rs.getInt("tier_id");
        c.setTierId(rs.wasNull() ? null : tierId);
        c.setTierSince(rs.getObject("tier_since", OffsetDateTime.class));
        c.setTierUntil(rs.getObject("tier_until", OffsetDateTime.class));
        c.setStatus(rs.getString("status"));
        c.setCreatedAt(rs.getObject("created_at", OffsetDateTime.class));
        c.setUpdatedAt(rs.getObject("updated_at", OffsetDateTime.class));
        c.setAnonymizedAt(rs.getObject("anonymized_at", OffsetDateTime.class));
        c.setTierCode(rs.getString("tier_code"));
        c.setTierName(rs.getString("tier_name"));
        c.setTierColor(rs.getString("color_hex"));
        return c;
    }

    private static void setNullable(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null || value.isBlank()) ps.setNull(index, Types.VARCHAR); else ps.setString(index, value);
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
