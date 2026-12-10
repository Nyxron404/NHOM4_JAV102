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
 * Xét hạng thành viên. Quy tắc (chốt 10/12):
 * <ul>
 *   <li>Chi tiêu = v_customer_spend.spend_12m, tính NGAY khi chốt đơn: tiền thực thu - tiền đã hoàn
 *       - giá trị phiếu trả đang chờ / đã duyệt mà chưa hoàn, trong tier.window_months (12) tháng.</li>
 *   <li>Hạng đạt được = hạng có min_spend lớn nhất &lt;= chi tiêu.</li>
 *   <li>LÊN (UP): đạt hạng cao hơn -> lên ngay, giữ hạng tier.hold_months (12) tháng.
 *       Thưởng hạng chỉ dùng được sau tier.reward_delay_days (7) ngày (hết hạn đổi trả),
 *       mỗi hạng chỉ thưởng 1 lần trong 12 tháng (không tính lần lên hạng đã bị hoàn lại).</li>
 *   <li>HOÀN LẠI (REVERT): trong 7 ngày sau lần lên hạng mà trả hàng làm chi tiêu thiếu mốc -> về lại hạng cũ
 *       đúng như trước khi lên (kể cả hạn giữ hạng cũ), voucher thưởng của lần lên đó bị thu hồi.
 *       Không áp quy tắc giữ hạng 12 tháng cho trường hợp này.</li>
 *   <li>Hết hạn giữ (tier_until &lt;= now):
 *       vẫn đạt -> GIỮ (KEEP) thêm 12 tháng; không đạt -> XUỐNG (DOWN) tối đa 1 bậc, giữ 12 tháng ở bậc mới.</li>
 *   <li>Hạng thấp nhất (Sắt) không hết hạn (tier_until NULL).</li>
 * </ul>
 * Mỗi khách 1 transaction, khóa dòng khách; chạy lại nhiều lần trong ngày không đổi kết quả.
 */
public class TierService {

    private static final Logger LOG = Logger.getLogger(TierService.class.getName());
    private static volatile TierRewardHandler rewardHandler;

    /** Phần voucher gọi lúc khởi động để nhận sự kiện lên hạng. */
    public static void setRewardHandler(TierRewardHandler handler) {
        rewardHandler = handler;
    }

    public record Result(int checked, int up, int keep, int down, int failed) {}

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
     * Xét 1 khách. Trả UP / KEEP / DOWN / REVERT, hoặc null nếu không đổi gì.
     * Gọi ngay sau mỗi thay đổi tiền của khách (chốt đơn, gắn / gỡ khách, nhận đơn QR, đổi trả, hoàn tiền)
     * qua {@link #afterInvoice}, {@link #afterReturn}, {@link #afterCustomer}; job đêm xét hết hạn giữ hạng.
     */
    public String evaluate(long customerId) throws SQLException {
        int hold = CustomerSettings.getInt("tier.hold_months", 12);
        int delay = CustomerSettings.getInt("tier.reward_delay_days", 7);
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Integer curId = null, curOrder = null;
                boolean holdExpired;
                OffsetDateTime curSince, curUntil;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT c.tier_id, t.sort_order, (c.tier_until IS NOT NULL AND c.tier_until <= now()) AS expired,
                               c.tier_since, c.tier_until
                        FROM customers c LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                        WHERE c.customer_id = ? AND c.status = 'ACTIVE'
                        FOR UPDATE OF c
                        """)) {
                    ps.setLong(1, customerId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) { con.rollback(); return null; }
                        int t = rs.getInt(1);
                        if (!rs.wasNull()) { curId = t; curOrder = rs.getInt(2); }
                        holdExpired = rs.getBoolean(3);
                        curSince = rs.getObject(4, OffsetDateTime.class);
                        curUntil = rs.getObject(5, OffsetDateTime.class);
                    }
                }
                BigDecimal spend = BigDecimal.ZERO;
                try (PreparedStatement ps = con.prepareStatement(
                        "SELECT spend_12m FROM v_customer_spend WHERE customer_id = ?")) {
                    ps.setLong(1, customerId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) spend = rs.getBigDecimal(1);
                    }
                }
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
                    holdExpired = curUntil != null && !curUntil.isAfter(OffsetDateTime.now());
                }

                String reason;
                int toId, toOrder;
                if (curId == null || target[1] > curOrder) {
                    reason = "UP";
                    toId = target[0];
                    toOrder = target[1];
                } else if (!holdExpired) {
                    if (reverted) { con.commit(); return "REVERT"; }
                    con.rollback();
                    return null;                                // đang trong thời gian giữ hạng
                } else if (target[1] >= curOrder) {
                    reason = "KEEP";
                    toId = curId;
                    toOrder = curOrder;
                } else {
                    reason = "DOWN";
                    int[] lower = oneBelow(con, curOrder);      // xuống tối đa 1 bậc
                    toId = lower == null ? target[0] : lower[0];
                    toOrder = lower == null ? target[1] : lower[1];
                }

                boolean lowest = isLowest(con, toOrder);
                try (PreparedStatement ps = con.prepareStatement("""
                        UPDATE customers
                        SET tier_id = ?, updated_at = now(),
                            tier_since = CASE WHEN ? = 'KEEP' THEN tier_since ELSE now() END,
                            tier_until = CASE WHEN ? THEN NULL ELSE now() + make_interval(months => ?) END
                        WHERE customer_id = ?
                        """)) {
                    ps.setInt(1, toId);
                    ps.setString(2, reason);
                    ps.setBoolean(3, lowest);
                    ps.setInt(4, hold);
                    ps.setLong(5, customerId);
                    ps.executeUpdate();
                }
                long historyId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO customer_tier_history
                            (customer_id, from_tier_id, to_tier_id, spend_12m, reason, prev_tier_since, prev_tier_until)
                        VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING history_id
                        """)) {
                    ps.setLong(1, customerId);
                    if (curId == null) ps.setNull(2, Types.SMALLINT); else ps.setInt(2, curId);
                    ps.setInt(3, toId);
                    ps.setBigDecimal(4, spend);
                    ps.setString(5, reason);
                    ps.setObject(6, curSince);
                    ps.setObject(7, curUntil);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        historyId = rs.getLong(1);
                    }
                }
                TierRewardHandler h = rewardHandler;
                if ("UP".equals(reason) && h != null && !rewardedRecently(con, customerId, toId, historyId)) {
                    h.onTierUp(con, customerId, toId, historyId, OffsetDateTime.now().plusDays(delay));
                }
                con.commit();
                return reason;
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

    /** Đã có lần lên hạng này (chưa bị hoàn lại) trong 12 tháng thì không thưởng nữa. */
    private static boolean rewardedRecently(Connection con, long customerId, int tierId, long exceptHistoryId)
            throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT 1 FROM customer_tier_history
                WHERE customer_id = ? AND to_tier_id = ? AND reason = 'UP' AND reverted_at IS NULL
                  AND history_id <> ? AND created_at > now() - interval '12 months'
                LIMIT 1
                """)) {
            ps.setLong(1, customerId);
            ps.setInt(2, tierId);
            ps.setLong(3, exceptHistoryId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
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

    private static int[] oneBelow(Connection con, int sortOrder) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT tier_id, sort_order FROM membership_tiers
                WHERE is_active AND sort_order < ? ORDER BY sort_order DESC LIMIT 1
                """)) {
            ps.setInt(1, sortOrder);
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
