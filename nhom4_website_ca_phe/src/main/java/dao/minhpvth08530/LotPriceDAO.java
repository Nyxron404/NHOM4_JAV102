package dao.minhpvth08530;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Giá bán theo lô (mô hình 3 lớp: giá chỉ nằm ở lô).
 * Bảng: lots.sale_price (giá hiện hành) + lot_price_histories (lịch sử, không ghi đè).
 * Lô được tạo ở phần nhập kho; ở đây chỉ xem lô của biến thể và đổi giá.
 *
 * <p><b>Đổi giá hẹn giờ (không sửa DB):</b> mỗi lần đổi giá ghi 1 dòng lot_price_histories với
 * changed_at = thời điểm áp dụng. changed_at &lt;= bây giờ: áp dụng ngay vào lots.sale_price.
 * changed_at trong tương lai: là giá "chờ áp dụng"; job nền {@code LotPriceJob} (mỗi phút) và mỗi lần
 * mở danh sách lô sẽ chép giá đến hạn vào lots.sale_price ({@link #applyDuePrices()}).
 * Quy tắc: giá hiện hành của lô = dòng lịch sử mới nhất có changed_at &lt;= bây giờ.</p>
 *
 * <p><b>Lý do đổi giá:</b> cột lot_price_histories.reason (CHECK ck_lot_price_reason, 5 giá trị).
 * Giá hẹn giờ có dấu "[Hẹn giờ]" ở đầu cột note để job chỉ áp dụng đúng các dòng hẹn giờ.
 * Dòng cũ (trước khi có cột reason) dạng "[Lý do] ghi chú" vẫn được tách đọc được.</p>
 */
public class LotPriceDAO {

    /**
     * 4 lý do + "Khác" (chọn ở giao diện). "Khác" bắt buộc có ghi chú.
     * 14/12 bỏ "Giảm giá để xả hàng tồn kho" và "Lô cận hạn sử dụng": lô giảm hương đã tự giảm giá ở quầy
     * (fn_lot_sell_price), lô quá độ tươi / cận hạn bị chặn bán; giá bán cũng không được thấp hơn giá vốn.
     * Dòng lịch sử cũ vẫn giữ lý do cũ (CHECK còn nhận để đọc), chỉ không chọn mới được.
     */
    public static final List<String> REASONS = List.of(
            "Giá nhập thay đổi", "Giá thị trường thay đổi", "Chi phí vận chuyển, đóng gói thay đổi",
            "Sửa giá đặt nhầm", "Khác");

    private static final ZoneId SHOP_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final String SCHEDULED_TAG = "[Hẹn giờ]";
    private static final Pattern REASON_NOTE = Pattern.compile("^\\[([^\\]]+)\\]\\s*(.*)$", Pattern.DOTALL);

    /**
     * Áp dụng giá hẹn giờ đã đến hạn: với mỗi lô, nếu dòng lịch sử mới nhất có changed_at <= now
     * là dòng hẹn giờ và khác lots.sale_price thì chép vào lots.sale_price. Trả số lô đã đổi.
     */
    public int applyDuePrices() throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.update(connection, """
                    UPDATE lots l SET sale_price = h.sale_price
                    FROM (SELECT DISTINCT ON (lot_id) lot_id, sale_price, note
                          FROM lot_price_histories
                          WHERE changed_at <= now()
                          ORDER BY lot_id, changed_at DESC, lot_price_id DESC) h
                    WHERE h.lot_id = l.lot_id
                      AND h.note LIKE '[Hẹn giờ]%'
                      AND l.sale_price IS DISTINCT FROM h.sale_price
                    """);
        }
    }

    /** Danh sách lô của biến thể: mã lô, ngày nhập, HSD, tồn, giá hiện hành, giá hẹn giờ sắp tới. */
    public List<Map<String, Object>> findByVariant(int variantId) throws SQLException {
        applyDuePrices();
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT l.lot_id, l.lot_code, l.weight_g, pi.invoice_date, l.roast_date, l.expiry_date,
                            s.quantity_on_hand, l.sale_price, pil.net_unit_cost, pil.unit,
                            l.expiry_date < CURRENT_DATE AS is_expired,
                            -- quầy chỉ bán lô có giá, còn hàng, HSD sau mốc fn_sell_cutoff() (cùng điều kiện trang Bán hàng)
                            (l.sale_price IS NOT NULL AND s.quantity_on_hand > 0
                             AND l.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(l.lot_id)) AS is_sellable,
                            nx.sale_price AS pending_price, nx.changed_at AS pending_at,
                            -- 13/12 độ tươi + chờ xuất hủy (hết hạn, 3 ngày chặn bán, quá độ tươi) + giá xả lô giảm hương
                            f.freshness, f.freshness_label,
                            (l.expiry_date <= fn_sell_cutoff() OR fn_lot_stale(l.lot_id)) AS to_dispose,
                            CASE WHEN l.sale_price IS NULL THEN 0 ELSE fn_lot_markdown_pct(l.lot_id) END AS markdown_pct,
                            CASE WHEN l.sale_price IS NULL THEN NULL ELSE fn_lot_sell_price(l.lot_id) END AS sell_price
                     FROM lots l
                     JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                     JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                     JOIN v_lot_stock s ON s.lot_id = l.lot_id
                     LEFT JOIN LATERAL (
                         SELECT h.sale_price, h.changed_at FROM lot_price_histories h
                         WHERE h.lot_id = l.lot_id AND h.changed_at > now()
                         ORDER BY h.changed_at, h.lot_price_id LIMIT 1
                     ) nx ON true
                     LEFT JOIN v_lot_freshness f ON f.lot_id = l.lot_id
                     WHERE pil.variant_id = ? AND pi.status <> 'CANCELLED'
                     ORDER BY pi.invoice_date DESC, l.lot_id DESC
                     """)) {
            statement.setInt(1, variantId);
            try (ResultSet rs = statement.executeQuery()) {
                List<Map<String, Object>> lots = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> lot = new LinkedHashMap<>();
                    lot.put("lotId", rs.getLong("lot_id"));
                    lot.put("lotCode", rs.getString("lot_code"));
                    lot.put("weightG", rs.getObject("weight_g"));
                    lot.put("importDate", rs.getObject("invoice_date", LocalDate.class));
                    lot.put("roastDate", rs.getObject("roast_date", LocalDate.class));
                    lot.put("expiryDate", rs.getObject("expiry_date", LocalDate.class));
                    lot.put("quantityOnHand", rs.getInt("quantity_on_hand"));
                    lot.put("salePrice", rs.getBigDecimal("sale_price"));
                    lot.put("unitCost", rs.getBigDecimal("net_unit_cost"));   // giá vốn 1 đơn vị sau chiết khấu
                    lot.put("unit", rs.getString("unit"));
                    lot.put("expired", rs.getBoolean("is_expired"));
                    lot.put("sellable", rs.getBoolean("is_sellable"));
                    lot.put("pendingPrice", rs.getBigDecimal("pending_price"));
                    lot.put("pendingAt", DaoSupport.getTime(rs, "pending_at"));
                    lot.put("freshness", rs.getString("freshness"));
                    lot.put("freshnessLabel", rs.getString("freshness_label"));
                    lot.put("toDispose", rs.getBoolean("to_dispose"));
                    lot.put("markdownPct", rs.getInt("markdown_pct"));
                    lot.put("sellPrice", rs.getBigDecimal("sell_price"));
                    lots.add(lot);
                }
                return lots;
            }
        }
    }

    /**
     * Đổi giá bán của lô.
     * @param reason    1 trong {@link #REASONS}; "Khác" bắt buộc có ghi chú
     * @param effective thời điểm áp dụng (giờ Việt Nam); null = ngay bây giờ.
     *                  Trong tương lai -> giá hẹn giờ, chưa đổi lots.sale_price.
     * @return true nếu đã áp dụng ngay, false nếu là giá hẹn giờ
     */
    public boolean updatePrice(long lotId, BigDecimal salePrice, int changedBy, String reason, String note,
                               LocalDateTime effective) throws SQLException {
        BigDecimal price = DaoSupport.money(salePrice, "Giá bán");
        if (reason == null || !REASONS.contains(reason)) {
            throw new IllegalArgumentException("Chọn lý do đổi giá");
        }
        String text = DaoSupport.optionalText(note, "Ghi chú", 480);
        if ("Khác".equals(reason) && text == null) {
            throw new IllegalArgumentException("Lý do \"Khác\" cần ghi chú cụ thể");
        }
        OffsetDateTime now = OffsetDateTime.now(SHOP_ZONE);
        OffsetDateTime at = effective == null ? null : effective.atZone(SHOP_ZONE).toOffsetDateTime();
        // Lùi quá 1 phút so với hiện tại thì không nhận (lịch sử là thứ tự thời gian, không ghi lùi)
        if (at != null && at.isBefore(now.minusMinutes(1))) {
            throw new IllegalArgumentException("Thời điểm áp dụng không được ở quá khứ");
        }
        boolean scheduled = at != null && at.isAfter(now.plusMinutes(1));
        // note: chỉ ghi chú của người dùng; giá hẹn giờ thêm dấu "[Hẹn giờ]" ở đầu cho job nhận biết
        String stored = scheduled ? (SCHEDULED_TAG + (text == null ? "" : " " + text)) : text;

        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.inTransaction(connection, c -> {
                BigDecimal current;
                BigDecimal cost;
                try (PreparedStatement ps = c.prepareStatement(
                        "SELECT l.sale_price, pil.net_unit_cost FROM lots l"
                        + " JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id"
                        + " WHERE l.lot_id = ? FOR UPDATE OF l")) {
                    ps.setLong(1, lotId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Không tìm thấy lô");
                        }
                        current = rs.getBigDecimal(1);
                        cost = rs.getBigDecimal(2);
                    }
                }
                // Giá bán không được thấp hơn giá vốn của lô (Kai chốt 10/12)
                if (cost != null && price.compareTo(cost) < 0) {
                    throw new IllegalArgumentException("Giá bán không được thấp hơn giá vốn "
                            + String.format("%,d", cost.longValue()).replace(',', '.') + "đ của lô");
                }
                if (scheduled) {
                    if (DaoSupport.exists(c, """
                            SELECT EXISTS (SELECT 1 FROM lot_price_histories
                                           WHERE lot_id = ? AND changed_at = ?)""", lotId, at)) {
                        throw new IllegalArgumentException("Lô đã có giá hẹn đúng thời điểm này");
                    }
                    DaoSupport.update(c, """
                            INSERT INTO lot_price_histories (lot_id, sale_price, changed_at, changed_by, reason, note)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """, lotId, price, at, changedBy, reason, stored);
                    return false;
                }
                if (current != null && current.compareTo(price) == 0) {
                    throw new IllegalArgumentException("Giá mới trùng với giá hiện tại của lô");
                }
                DaoSupport.update(c, "UPDATE lots SET sale_price = ? WHERE lot_id = ?", price, lotId);
                DaoSupport.update(c, """
                        INSERT INTO lot_price_histories (lot_id, sale_price, changed_by, reason, note)
                        VALUES (?, ?, ?, ?, ?)
                        """, lotId, price, changedBy, reason, stored);
                return true;
            });
        }
    }

    /** Hủy 1 giá hẹn giờ chưa đến hạn (xóa dòng lịch sử tương lai). */
    public boolean cancelScheduled(long lotPriceId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            int deleted = DaoSupport.update(connection, """
                    DELETE FROM lot_price_histories
                    WHERE lot_price_id = ? AND changed_at > now() AND note LIKE '[Hẹn giờ]%'
                    """, lotPriceId);
            if (deleted == 0) {
                throw new IllegalStateException("Giá này đã được áp dụng hoặc không phải giá hẹn giờ, không hủy được");
            }
            return true;
        }
    }

    /**
     * Lịch sử giá của lô, mới nhất trước.
     * status: SCHEDULED (hẹn giờ, chưa đến) | CURRENT (đang áp dụng) | REPLACED (đã thay).
     */
    public List<Map<String, Object>> findPriceHistory(long lotId) throws SQLException {
        applyDuePrices();
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT h.lot_price_id, h.sale_price, h.changed_at, h.reason, h.note, u.full_name,
                            h.changed_at > now() AS is_future
                     FROM lot_price_histories h
                     LEFT JOIN users u ON u.user_id = h.changed_by
                     WHERE h.lot_id = ?
                     ORDER BY h.changed_at DESC, h.lot_price_id DESC
                     """)) {
            statement.setLong(1, lotId);
            try (ResultSet rs = statement.executeQuery()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                boolean currentFound = false;
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    boolean future = rs.getBoolean("is_future");
                    String status = future ? "SCHEDULED" : (currentFound ? "REPLACED" : "CURRENT");
                    if (!future) currentFound = true;
                    String raw = rs.getString("note");
                    boolean tagged = raw != null && raw.startsWith(SCHEDULED_TAG);
                    if (tagged) raw = raw.substring(SCHEDULED_TAG.length()).trim();
                    String reason = rs.getString("reason");
                    String note = raw == null || raw.isBlank() ? null : raw;
                    if (reason == null && raw != null) {   // dòng cũ dạng "[Lý do] ghi chú"
                        Matcher m = REASON_NOTE.matcher(raw);
                        if (m.matches()) {
                            reason = m.group(1);
                            note = m.group(2).isBlank() ? null : m.group(2);
                        }
                    }
                    row.put("lotPriceId", rs.getLong("lot_price_id"));
                    row.put("salePrice", rs.getBigDecimal("sale_price"));
                    row.put("changedAt", DaoSupport.getTime(rs, "changed_at"));
                    row.put("changedByName", rs.getString("full_name"));
                    row.put("reason", reason);
                    row.put("note", note);
                    row.put("scheduled", tagged);
                    row.put("status", status);
                    row.put("current", "CURRENT".equals(status));
                    rows.add(row);
                }
                return rows;
            }
        }
    }
}
