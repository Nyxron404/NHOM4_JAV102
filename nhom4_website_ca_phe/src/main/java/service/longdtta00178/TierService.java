package service.longdtta00178;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import uri.DBConnect;
import util.longdtta00178.CustomerSettings;

/**
 * Xét hạng thành viên. Quy tắc (Kai chốt 11/12/2026, thay quy tắc 12 tháng cuốn chiếu của 10/12):
 * <ul>
 *   <li>Chi tiêu = v_customer_spend.spend_12m (tên cột cũ, nay là chi tiêu KỲ HIỆN TẠI):
 *       customers.spend_base + tiền thực thu - tiền đã hoàn - phiếu trả chờ / đã duyệt chưa hoàn,
 *       của các đơn từ customers.spend_since (lần reset gần nhất). Tính NGAY khi chốt đơn.</li>
 *   <li>Hạng đạt được = hạng có min_spend lớn nhất &lt;= chi tiêu. Giữa 2 lần reset hạng chỉ LÊN (UP), không xuống.</li>
 *   <li>Ưu đãi của hạng mới (voucher hạng, mã chung) chỉ dùng được sau tier.reward_delay_days (7) ngày kể từ lúc lên
 *       (hết hạn đổi trả), xem VoucherService. Lên hạng KHÔNG phát mã / quà riêng nữa.</li>
 *   <li>HOÀN LẠI (REVERT): trong 7 ngày sau lần lên hạng mà trả hàng làm chi tiêu thiếu mốc -> về lại hạng cũ.</li>
 *   <li>RESET: cả cửa hàng cùng ngày, mỗi tier.reset_months (6) tháng tính từ tier.reset_anchor_date
 *       (fn_tier_period_start). Mỗi khách hạ membership_tiers.reset_drop bậc (Sắt 0, Đồng - Kim Cương 1,
 *       Cao Thủ trở lên 2), chi tiêu khởi điểm = mốc của hạng mới (spend_base), đếm đơn từ đầu kỳ (spend_since).</li>
 *   <li>tier_until = ngày reset kế tiếp (hạng thấp nhất: NULL).</li>
 * </ul>
 * Mỗi khách 1 transaction, khóa dòng khách; chạy lại nhiều lần không đổi kết quả.
 */
public class TierService {

    private static final Logger LOG = Logger.getLogger(TierService.class.getName());
    private static volatile TierRewardHandler rewardHandler;

    /** Phần voucher gọi lúc khởi động. Từ 11/12 không còn gọi (lên hạng không phát quà riêng), giữ để không lỗi biên dịch. */
    public static void setRewardHandler(TierRewardHandler handler) {
        rewardHandler = handler;
    }

    public record Result(int checked, int up, int keep, int down, int failed) {}  // keep / down luôn 0 (từ 11/12)

    /** Xét toàn bộ khách đang hoạt động. */
    public Result evaluateAll() throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT customer_id FROM customers WHERE status = 'ACTIVE' ORDER BY customer_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) ids.add(rs.getLong(1));
        }
        int up = 0, keep = 0, down = 0, failed = 0;
        for (long id : ids) {
            try {
                String r = evaluate(id);
                if ("UP".equals(r)) up++;
                else if ("KEEP".equals(r)) keep++;
                else if ("DOWN".equals(r)) down++;
            } catch (SQLException | RuntimeException e) {
                failed++;
                LOG.log(Level.WARNING, "Xét hạng khách " + id + " lỗi", e);
            }
        }
        return new Result(ids.size(), up, keep, down, failed);
    }

    /**
     * Xét 1 khách. Trả UP / REVERT, hoặc null nếu không đổi gì (giữa 2 lần reset hạng không xuống).
     * Gọi ngay sau mỗi thay đổi tiền của khách (chốt đơn, gắn / gỡ khách, nhận đơn QR, đổi trả, hoàn tiền)
     * qua {@link #afterInvoice}, {@link #afterReturn}, {@link #afterCustomer}; job đêm xét hết hạn giữ hạng.
     */
    public String evaluate(long customerId) throws SQLException {
        int delay = CustomerSettings.getInt("tier.reward_delay_days", 7);
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Integer curId = null, curOrder = null;
                OffsetDateTime curSince, curUntil;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT c.tier_id, t.sort_order, c.tier_since, c.tier_until
                        FROM customers c LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                        WHERE c.customer_id = ? AND c.status = 'ACTIVE'
                        FOR UPDATE OF c
                        """)) {
                    ps.setLong(1, customerId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) { con.rollback(); return null; }
                        int t = rs.getInt(1);
                        if (!rs.wasNull()) { curId = t; curOrder = rs.getInt(2); }
                        curSince = rs.getObject(3, OffsetDateTime.class);
                        curUntil = rs.getObject(4, OffsetDateTime.class);
                    }
                }
                BigDecimal spend = spendOf(con, customerId);
                int[] target = tierFor(con, spend);            // {tier_id, sort_order}
                if (target == null) { con.rollback(); return null; }

                // Trả hàng ngay sau khi lên hạng làm thiếu mốc: hoàn lại từng lần lên hạng gần đây (mới nhất trước).
                boolean reverted = false;
                while (curId != null && target[1] < curOrder) {
                    Reverted r = revertLastUp(con, customerId, curId, spend, delay);
                    if (r == null) break;
                    reverted = true;
                    curId = r.tierId();
                    curOrder = r.sortOrder();
                    curSince = r.since();
                    curUntil = r.until();
                }
                if (curId != null && target[1] <= curOrder) {
                    // Giữa 2 lần reset hạng không xuống (chỉ REVERT ở trên)
                    if (reverted) { con.commit(); return "REVERT"; }
                    con.rollback();
                    return null;
                }
                int toId = target[0];
                boolean lowest = isLowest(con, target[1]);
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE customers
                        SET tier_id = ?, updated_at = now(), tier_since = now(),
                            tier_until = CASE WHEN ? THEN NULL ELSE fn_tier_next_reset() END
                        WHERE customer_id = ?
                        """)) {
                    ps.setInt(1, toId);
                    ps.setBoolean(2, lowest);
                    ps.setLong(3, customerId);
                    ps.executeUpdate();
                }
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customer_tier_history
                            (customer_id, from_tier_id, to_tier_id, spend_12m, reason, prev_tier_since, prev_tier_until)
                        VALUES (?, ?, ?, ?, 'UP', ?, ?)
                        """)) {
                    ps.setLong(1, customerId);
                    if (curId == null) ps.setNull(2, Types.SMALLINT); else ps.setInt(2, curId);
                    ps.setInt(3, toId);
                    ps.setBigDecimal(4, spend);
                    ps.setObject(5, curSince);
                    ps.setObject(6, curUntil);
                    ps.executeUpdate();
                }
                // 11/12: lên hạng không phát quà / mã riêng nữa (rewardHandler không được gọi).
                con.commit();
                return "UP";
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    private static BigDecimal spendOf(Connection con, long customerId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT spend_12m FROM v_customer_spend WHERE customer_id = ?")) {
            ps.setLong(1, customerId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getBigDecimal(1) : BigDecimal.ZERO;
            }
        }
    }

    /* ---------------------------------------------------------------- reset 6 tháng */

    public record ResetResult(boolean due, int reset, int failed) {}

    /**
     * Reset hạng nếu đã sang kỳ mới (fn_tier_period_start sau ngày bắt đầu đếm). Khách nào đã reset cho kỳ này
     * (spend_since &gt;= đầu kỳ) hoặc tạo tài khoản sau đầu kỳ thì bỏ qua, nên chạy lại / chạy dở rồi chạy tiếp vẫn đúng.
     */
    public ResetResult resetIfDue() throws SQLException {
        OffsetDateTime start;
        List<Long> ids = new ArrayList<>();
        try (Connection con = connect()) {
            try (PreparedStatement ps = con.prepareStatement("""
                    SELECT p.s FROM (SELECT fn_tier_period_start() AS s) p
                    WHERE p.s > (SELECT (NULLIF(setting_value, '')::date)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh'
                                 FROM system_settings WHERE setting_key = 'tier.reset_anchor_date')
                    """);
                 ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return new ResetResult(false, 0, 0);
                start = rs.getObject(1, OffsetDateTime.class);
            }
            try (PreparedStatement ps = con.prepareStatement("""
                    SELECT customer_id FROM customers
                    WHERE anonymized_at IS NULL AND tier_id IS NOT NULL AND created_at < ?
                      AND (spend_since IS NULL OR spend_since < ?)
                    ORDER BY customer_id
                    """)) {
                ps.setObject(1, start);
                ps.setObject(2, start);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) ids.add(rs.getLong(1));
                }
            }
        }
        int done = 0, failed = 0;
        for (long id : ids) {
            try {
                if (resetOne(id, start)) done++;
            } catch (SQLException | RuntimeException e) {
                failed++;
                LOG.log(Level.WARNING, "Reset hạng khách " + id + " lỗi", e);
            }
        }
        return new ResetResult(true, done, failed);
    }

    private boolean resetOne(long customerId, OffsetDateTime start) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                int curId, curOrder, drop;
                OffsetDateTime curSince, curUntil;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT c.tier_id, t.sort_order, t.reset_drop, c.tier_since, c.tier_until
                        FROM customers c JOIN membership_tiers t ON t.tier_id = c.tier_id
                        WHERE c.customer_id = ? AND (c.spend_since IS NULL OR c.spend_since < ?)
                        FOR UPDATE OF c
                        """)) {
                    ps.setLong(1, customerId);
                    ps.setObject(2, start);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) { con.rollback(); return false; }
                        curId = rs.getInt(1);
                        curOrder = rs.getInt(2);
                        drop = rs.getInt(3);
                        curSince = rs.getObject(4, OffsetDateTime.class);
                        curUntil = rs.getObject(5, OffsetDateTime.class);
                    }
                }
                BigDecimal spend = spendOf(con, customerId);
                // Hạ "drop" bậc theo thứ tự hạng đang dùng, thấp nhất là hạng thấp nhất
                int toId;
                BigDecimal toMin;
                int toOrder;
                try (PreparedStatement ps = con.prepareStatement("""
                        WITH r AS (SELECT tier_id, min_spend, sort_order,
                                          row_number() OVER (ORDER BY sort_order) AS n
                                   FROM membership_tiers WHERE is_active),
                             cur AS (SELECT COALESCE((SELECT n FROM r WHERE sort_order = ?), 1) AS n)
                        SELECT r.tier_id, r.min_spend, r.sort_order FROM r, cur
                        WHERE r.n = GREATEST(1, cur.n - ?)
                        """)) {
                    ps.setInt(1, curOrder);
                    ps.setInt(2, drop);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        toId = rs.getInt(1);
                        toMin = rs.getBigDecimal(2);
                        toOrder = rs.getInt(3);
                    }
                }
                boolean lowest = isLowest(con, toOrder);
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE customers
                        SET tier_id = ?, spend_base = ?, spend_since = ?, updated_at = now(),
                            tier_since = CASE WHEN tier_id = ? THEN tier_since ELSE now() END,
                            tier_until = CASE WHEN ? THEN NULL ELSE fn_tier_next_reset() END
                        WHERE customer_id = ?
                        """)) {
                    ps.setInt(1, toId);
                    ps.setBigDecimal(2, toMin);
                    ps.setObject(3, start);
                    ps.setInt(4, toId);
                    ps.setBoolean(5, lowest);
                    ps.setLong(6, customerId);
                    ps.executeUpdate();
                }
                // Hạng thấp nhất (hạ 0 bậc) chỉ đếm lại chi tiêu, không ghi lịch sử cho đỡ rác
                if (toId != curId) try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customer_tier_history
                            (customer_id, from_tier_id, to_tier_id, spend_12m, reason, note, prev_tier_since, prev_tier_until)
                        VALUES (?, ?, ?, ?, 'RESET', ?, ?, ?)
                        """)) {
                    ps.setLong(1, customerId);
                    ps.setInt(2, curId);
                    ps.setInt(3, toId);
                    ps.setBigDecimal(4, spend);
                    ps.setString(5, "Reset hạng 6 tháng: hạ " + drop + " bậc, chi tiêu khởi điểm " + toMin.toPlainString());
                    ps.setObject(6, curSince);
                    ps.setObject(7, curUntil);
                    ps.executeUpdate();
                }
                con.commit();
                return true;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    private record Reverted(int tierId, int sortOrder, OffsetDateTime since, OffsetDateTime until) {}

    /**
     * Hoàn lại lần lên hạng gần nhất tới hạng hiện tại nếu còn trong delay ngày và chưa hoàn:
     * trả khách về hạng cũ với đúng tier_since / tier_until cũ, thu hồi voucher thưởng chưa dùng của lần đó.
     */
    private static Reverted revertLastUp(Connection con, long customerId, int curId, BigDecimal spend, int delay)
            throws SQLException {
        long upId;
        Integer fromId;
        OffsetDateTime since, until;
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT history_id, from_tier_id, prev_tier_since, prev_tier_until
                FROM customer_tier_history
                WHERE customer_id = ? AND to_tier_id = ? AND reason = 'UP' AND reverted_at IS NULL
                  AND created_at > now() - make_interval(days => ?)
                ORDER BY created_at DESC LIMIT 1
                """)) {
            ps.setLong(1, customerId);
            ps.setInt(2, curId);
            ps.setInt(3, delay);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                upId = rs.getLong(1);
                int f = rs.getInt(2);
                fromId = rs.wasNull() ? null : f;
                since = rs.getObject(3, OffsetDateTime.class);
                until = rs.getObject(4, OffsetDateTime.class);
            }
        }
        if (fromId == null) return null;                        // lần đầu vào hạng thấp nhất: không có gì để về
        int fromOrder;
        try (PreparedStatement ps = con.prepareStatement("SELECT sort_order FROM membership_tiers WHERE tier_id = ?")) {
            ps.setInt(1, fromId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                fromOrder = rs.getInt(1);
            }
        }
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE customers SET tier_id = ?, tier_since = COALESCE(?, tier_since), tier_until = ?, updated_at = now()
                WHERE customer_id = ?
                """)) {
            ps.setInt(1, fromId);
            ps.setObject(2, since);
            ps.setObject(3, until);
            ps.setLong(4, customerId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement(
                "UPDATE customer_tier_history SET reverted_at = now() WHERE history_id = ?")) {
            ps.setLong(1, upId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO customer_tier_history (customer_id, from_tier_id, to_tier_id, spend_12m, reason)
                VALUES (?, ?, ?, ?, 'REVERT')
                """)) {
            ps.setLong(1, customerId);
            ps.setInt(2, curId);
            ps.setInt(3, fromId);
            ps.setBigDecimal(4, spend);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE vouchers SET status = 'REVOKED', revoked_at = now(),
                       revoke_note = 'Trả hàng làm tụt hạng trong thời gian đổi trả'
                WHERE tier_history_id = ? AND status = 'ACTIVE'
                """)) {
            ps.setLong(1, upId);
            ps.executeUpdate();
        }
        return new Reverted(fromId, fromOrder, since, until);
    }

    /* ---------------------------------------------------------------- xét ngay sau khi tiền của khách đổi */
    /** Sau khi chốt đơn / hoàn thu dư / gắn khách: xét khách đang gắn với đơn. Lỗi chỉ ghi log. */
    public static void afterInvoice(long invoiceId) {
        afterQuery("SELECT customer_id FROM sales_invoices WHERE sales_invoice_id = ?", invoiceId);
    }

    /** Sau khi tạo / duyệt / từ chối phiếu đổi trả hoặc hoàn tiền phiếu. */
    public static void afterReturn(long returnId) {
        afterQuery("""
                SELECT COALESCE(r.customer_id, si.customer_id) FROM sales_returns r
                JOIN sales_invoices si ON si.sales_invoice_id = r.sales_invoice_id
                WHERE r.sales_return_id = ?
                """, returnId);
    }

    public static void afterCustomer(Long customerId) {
        if (customerId == null) return;
        try {
            new TierService().evaluate(customerId);
        } catch (SQLException | RuntimeException e) {
            LOG.log(Level.WARNING, "Xét hạng ngay cho khách " + customerId + " lỗi, job đêm sẽ xét lại", e);
        }
    }

    private static void afterQuery(String sql, long id) {
        Long customerId = null;
        try (Connection con = connect(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    long c = rs.getLong(1);
                    if (!rs.wasNull()) customerId = c;
                }
            }
        } catch (SQLException | RuntimeException e) {
            LOG.log(Level.WARNING, "Không tìm được khách để xét hạng (id " + id + ")", e);
            return;
        }
        afterCustomer(customerId);
    }

    private static int[] tierFor(Connection con, BigDecimal spend) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT tier_id, sort_order FROM membership_tiers
                WHERE is_active AND min_spend <= ? ORDER BY min_spend DESC LIMIT 1
                """)) {
            ps.setBigDecimal(1, spend);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? new int[] {rs.getInt(1), rs.getInt(2)} : null;
            }
        }
    }

    private static boolean isLowest(Connection con, int sortOrder) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT NOT EXISTS (SELECT 1 FROM membership_tiers WHERE is_active AND sort_order < ?)")) {
            ps.setInt(1, sortOrder);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    private static Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
