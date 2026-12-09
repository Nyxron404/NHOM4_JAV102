package service.longdtta00178;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import uri.DBConnect;
import util.longdtta00178.CustomerSettings;

/**
 * Xét hạng thành viên (bước 7). Quy tắc:
 * <ul>
 *   <li>Chi tiêu = v_customer_spend.spend_12m: tiền thực thu - hoàn, đơn đã qua tier.count_after_days (7) ngày,
 *       trong tier.window_months (12) tháng, không còn phiếu đổi trả chờ.</li>
 *   <li>Hạng đạt được = hạng có min_spend lớn nhất &lt;= chi tiêu.</li>
 *   <li>LÊN (UP): đạt hạng cao hơn -> lên ngay, giữ hạng tier.hold_months (12) tháng, phát thưởng hạng mới.</li>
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
     * Xét 1 khách. Trả UP / KEEP / DOWN, hoặc null nếu không đổi gì.
     * Gọi được riêng (vd ngay sau khi khách nhận đơn) nhưng thường chỉ job đêm gọi.
     */
    public String evaluate(long customerId) throws SQLException {
        int hold = CustomerSettings.getInt("tier.hold_months", 12);
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Integer curId = null, curOrder = null;
                boolean holdExpired;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT c.tier_id, t.sort_order, (c.tier_until IS NOT NULL AND c.tier_until <= now()) AS expired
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

                String reason;
                int toId, toOrder;
                if (curId == null || target[1] > curOrder) {
                    reason = "UP";
                    toId = target[0];
                    toOrder = target[1];
                } else if (!holdExpired) {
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
                        INSERT INTO customer_tier_history (customer_id, from_tier_id, to_tier_id, spend_12m, reason)
                        VALUES (?, ?, ?, ?, ?) RETURNING history_id
                        """)) {
                    ps.setLong(1, customerId);
                    if (curId == null) ps.setNull(2, Types.SMALLINT); else ps.setInt(2, curId);
                    ps.setInt(3, toId);
                    ps.setBigDecimal(4, spend);
                    ps.setString(5, reason);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        historyId = rs.getLong(1);
                    }
                }
                TierRewardHandler h = rewardHandler;
                if ("UP".equals(reason) && h != null) h.onTierUp(con, customerId, toId, historyId);
                con.commit();
                return reason;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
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
