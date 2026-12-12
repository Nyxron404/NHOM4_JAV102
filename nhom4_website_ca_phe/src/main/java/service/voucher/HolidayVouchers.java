package service.voucher;

import static service.voucher.Sql.exec;
import static service.voucher.Sql.insertId;
import static service.voucher.Sql.one;
import static service.voucher.Sql.rows;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 12/12 Voucher theo lịch lễ Việt Nam (B7). Quà lễ = voucher CÁ NHÂN (nguồn HOLIDAY) cho thành viên đồng ý nhận khuyến mãi.
 * <ul>
 *   <li>{@link #calendar}: các lễ + ngày lễ sắp tới (âm lịch đổi qua {@link LunarCalendar}) + chiến dịch năm đó.</li>
 *   <li>{@link #prepare}: tạo chiến dịch Nháp cho 1 lễ 1 năm (mã LE_&lt;mã lễ&gt;_&lt;năm&gt;), không tạo trùng.</li>
 *   <li>{@link #issueAll}: phát mỗi khách 1 mã (khách ACTIVE, đang đồng ý PROMOTION, chưa có mã của chiến dịch).</li>
 *   <li>{@link #runDaily}: job gọi; đến ngày bắt đầu phát thì tạo Nháp + báo chủ; lễ bật Tự phát thì kích hoạt và phát luôn,
 *       và mỗi lần chạy phát thêm cho khách mới đồng ý.</li>
 * </ul>
 */
public final class HolidayVouchers {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    private HolidayVouchers() {}

    /** Ngày lễ trong năm dương {@code year} (lễ âm lịch: tháng 1 âm thuộc năm âm = year) */
    public static LocalDate dateOf(Map<String, Object> h, int year) {
        int m = ((Number) h.get("month")).intValue();
        int d = ((Number) h.get("day")).intValue();
        return "LUNAR".equals(h.get("calendar")) ? LunarCalendar.toSolar(d, m, year) : LocalDate.of(year, m, d);
    }

    /** Lần tới của lễ: năm nay nếu chưa qua hết thời gian kéo dài, không thì năm sau */
    public static LocalDate nextDate(Map<String, Object> h, LocalDate today) {
        int dur = ((Number) h.get("durationDays")).intValue();
        LocalDate d = dateOf(h, today.getYear());
        return d.plusDays(dur).isBefore(today) ? dateOf(h, today.getYear() + 1) : d;
    }

    public static List<Map<String, Object>> calendar(Connection con) throws SQLException {
        LocalDate today = LocalDate.now(VN);
        List<Map<String, Object>> list = rows(con, "SELECT * FROM holidays ORDER BY holiday_id");
        for (Map<String, Object> h : list) {
            LocalDate d = nextDate(h, today);
            h.put("nextDate", d.toString());
            h.put("startDate", d.minusDays(((Number) h.get("leadDays")).intValue()).toString());
            h.put("endDate", d.plusDays(((Number) h.get("durationDays")).intValue()).toString());
            Map<String, Object> c = one(con, """
                    SELECT hc.campaign_id, c.campaign_code, c.status,
                           (SELECT COUNT(*) FROM vouchers v WHERE v.campaign_id = c.campaign_id) AS code_count,
                           hc.campaign_id IS NULL AS deleted
                    FROM holiday_campaigns hc LEFT JOIN voucher_campaigns c ON c.campaign_id = hc.campaign_id
                    WHERE hc.holiday_id = ? AND hc.year = ?
                    """, h.get("holidayId"), (short) d.getYear());
            h.put("campaign", c);
        }
        list.sort((a, b) -> String.valueOf(a.get("nextDate")).compareTo(String.valueOf(b.get("nextDate"))));
        return list;
    }

    /** Sửa mẫu của 1 lễ */
    public static void save(Connection con, int holidayId, int leadDays, int durationDays, String discountType,
                            BigDecimal value, BigDecimal maxDiscount, BigDecimal minOrder, boolean autoIssue,
                            boolean active) throws SQLException {
        if (leadDays < 0 || leadDays > 60) throw new IllegalArgumentException("Phát trước từ 0 đến 60 ngày");
        if (durationDays < 0 || durationDays > 30) throw new IllegalArgumentException("Kéo dài từ 0 đến 30 ngày");
        if (!"PERCENT".equals(discountType) && !"AMOUNT".equals(discountType)) throw new IllegalArgumentException("Chọn loại giảm");
        if (value == null || value.signum() <= 0) throw new IllegalArgumentException("Nhập mức giảm");
        if ("PERCENT".equals(discountType)) {
            if (value.compareTo(BigDecimal.valueOf(100)) > 0) throw new IllegalArgumentException("Giảm tối đa 100%");
            if (maxDiscount == null || maxDiscount.signum() <= 0) throw new IllegalArgumentException("Giảm % cần nhập Giảm tối đa");
        } else {
            maxDiscount = null;
        }
        int n = exec(con, """
                UPDATE holidays SET lead_days = ?::smallint, duration_days = ?::smallint, discount_type = ?,
                       discount_value = ?, max_discount = ?, min_order = ?, auto_issue = ?, is_active = ?
                WHERE holiday_id = ?::smallint
                """, leadDays, durationDays, discountType, value, maxDiscount,
                minOrder == null ? BigDecimal.ZERO : minOrder, autoIssue, active, holidayId);
        if (n == 0) throw new IllegalArgumentException("Không tìm thấy ngày lễ");
    }

    /**
     * Tạo chiến dịch Nháp cho lần tới của lễ. Đã có (kể cả chủ đã xóa nháp) thì không tạo lại.
     * @return campaign_id, null nếu đã có / đã xóa
     */
    public static Integer prepare(Connection con, int holidayId, Integer userId) throws SQLException {
        Map<String, Object> h = one(con, "SELECT * FROM holidays WHERE holiday_id = ?::smallint FOR UPDATE", holidayId);
        if (h == null) throw new IllegalArgumentException("Không tìm thấy ngày lễ");
        LocalDate date = nextDate(h, LocalDate.now(VN));
        if (one(con, "SELECT 1 FROM holiday_campaigns WHERE holiday_id = ?::smallint AND year = ?::smallint",
                holidayId, date.getYear()) != null) {
            return null;
        }
        int lead = ((Number) h.get("leadDays")).intValue();
        int dur = ((Number) h.get("durationDays")).intValue();
        OffsetDateTime start = date.minusDays(lead).atStartOfDay(VN).toOffsetDateTime();
        OffsetDateTime now = OffsetDateTime.now(VN);
        if (start.isBefore(now)) start = now;
        OffsetDateTime end = date.plusDays(dur).atTime(LocalTime.of(23, 59)).atZone(VN).toOffsetDateTime();
        String type = (String) h.get("discountType");
        BigDecimal value = (BigDecimal) h.get("discountValue");
        String code = ("LE_" + h.get("holidayCode") + "_" + date.getYear());
        String what = "PERCENT".equals(type)
                ? value.stripTrailingZeros().toPlainString() + "%" : String.format("%,dđ", value.longValue()).replace(',', '.');
        String name = "Quà " + h.get("holidayName") + " " + date.getYear() + ": giảm " + what;
        Integer owner = userId;
        if (owner == null) {
            Map<String, Object> o = one(con, """
                    SELECT u.user_id FROM users u JOIN roles r ON r.role_id = u.role_id
                    WHERE r.role_code = 'OWNER' ORDER BY u.user_id LIMIT 1
                    """);
            if (o == null) throw new IllegalStateException("Chưa có tài khoản chủ cửa hàng");
            owner = ((Number) o.get("userId")).intValue();
        }
        int id = (int) insertId(con, """
                INSERT INTO voucher_campaigns (campaign_code, campaign_name, code_type, source, discount_type,
                    discount_value, max_discount, min_order, scope, starts_at, ends_at, total_limit,
                    per_customer_limit, requires_member, status, created_by)
                VALUES (?, ?, 'PERSONAL', 'HOLIDAY', ?, ?, ?, ?, 'ALL', ?, ?, 100000, 1, true, 'DRAFT', ?)
                RETURNING campaign_id
                """, code, name, type, value, h.get("maxDiscount"), h.get("minOrder"), start, end, owner);
        exec(con, "INSERT INTO holiday_campaigns (holiday_id, year, holiday_date, campaign_id) VALUES (?::smallint, ?::smallint, ?, ?)",
                holidayId, date.getYear(), date, id);
        return id;
    }

    /** Phát mỗi khách đủ điều kiện 1 mã. @return số mã đã phát */
    public static int issueAll(Connection con, int campaignId, Integer userId) throws SQLException {
        Map<String, Object> c = one(con, "SELECT source, status, ends_at > now() AS open FROM voucher_campaigns WHERE campaign_id = ?",
                campaignId);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy chiến dịch");
        if (!"HOLIDAY".equals(c.get("source"))) throw new IllegalArgumentException("Chỉ phát hàng loạt cho chiến dịch quà lễ");
        if (!"ACTIVE".equals(c.get("status"))) throw new IllegalArgumentException("Kích hoạt chiến dịch trước khi phát");
        if (!Boolean.TRUE.equals(c.get("open"))) throw new IllegalArgumentException("Chiến dịch đã hết thời gian");
        int count = 0;
        for (Map<String, Object> k : rows(con, """
                SELECT c.customer_id FROM customers c
                WHERE c.status = 'ACTIVE'
                  AND COALESCE((SELECT cc.granted FROM customer_consents cc
                                WHERE cc.customer_id = c.customer_id AND cc.purpose = 'PROMOTION'
                                ORDER BY cc.created_at DESC LIMIT 1), false)
                  AND NOT EXISTS (SELECT 1 FROM vouchers v WHERE v.campaign_id = ? AND v.customer_id = c.customer_id)
                ORDER BY c.customer_id
                """, campaignId)) {
            VoucherService.issuePersonal(con, campaignId, ((Number) k.get("customerId")).longValue(), "HOLIDAY",
                    null, userId, 1);
            count++;
        }
        return count;
    }

    /** Khóa theo transaction cho job (nhiều máy chủ chỉ 1 máy chạy) */
    public static boolean tryXactLock(Connection con, long key) throws SQLException {
        Map<String, Object> r = one(con, "SELECT pg_try_advisory_xact_lock(?) AS ok", key);
        return r != null && Boolean.TRUE.equals(r.get("ok"));
    }

    /** Job mỗi giờ. @return thông tin đã làm (để ghi log) */
    public static Map<String, Object> runDaily(Connection con) throws SQLException {
        LocalDate today = LocalDate.now(VN);
        Map<String, Object> done = new LinkedHashMap<>();
        for (Map<String, Object> h : rows(con, "SELECT * FROM holidays WHERE is_active ORDER BY holiday_id")) {
            LocalDate date = nextDate(h, today);
            LocalDate start = date.minusDays(((Number) h.get("leadDays")).intValue());
            if (today.isBefore(start)) continue;
            int holidayId = ((Number) h.get("holidayId")).intValue();
            Integer id = prepare(con, holidayId, null);
            if (id != null) {
                done.put(String.valueOf(h.get("holidayCode")), id);
                exec(con, """
                        INSERT INTO notifications (notification_type, category, message, entity_type, entity_id, link_url)
                        VALUES ('ACTIVITY', 'VOUCHER', ?, 'voucher_campaigns', ?, 'pages/voucher/voucher.html')
                        """, "Đã tạo nháp quà " + h.get("holidayName") + " " + date.getYear()
                                + (Boolean.TRUE.equals(h.get("autoIssue")) ? ", tự kích hoạt và phát cho khách"
                                   : ". Kiểm tra mức giảm rồi kích hoạt, bấm Phát cho khách"), id);
                if (Boolean.TRUE.equals(h.get("autoIssue"))) VoucherAdmin.setStatus(con, id, "ACTIVE");
            }
            if (Boolean.TRUE.equals(h.get("autoIssue"))) {               // phát thêm cho khách mới đồng ý nhận tin
                Map<String, Object> c = one(con, """
                        SELECT c.campaign_id FROM holiday_campaigns hc JOIN voucher_campaigns c ON c.campaign_id = hc.campaign_id
                        WHERE hc.holiday_id = ?::smallint AND hc.year = ?::smallint AND c.status = 'ACTIVE' AND c.ends_at > now()
                        """, holidayId, date.getYear());
                if (c != null) issueAll(con, ((Number) c.get("campaignId")).intValue(), null);
            }
        }
        return done;
    }
}
