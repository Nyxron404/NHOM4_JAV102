package dao.longdtta00178;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import uri.DBConnect;

/**
 * Bán theo MÃ LÔ (thay cho FEFO tự động).
 *
 * Đơn đang lập: mỗi lần thêm 1 túi là thêm vào đúng 1 lô -> lưu ở sales_line_allocations
 *   (chưa trừ kho). scanned_qty = số túi trong đó được QUÉT QR (máy quét / camera).
 * Xác nhận đơn: trừ kho đúng các lô đã chọn (deductLots).
 *   - Lô còn <= inventory.dispose_before_days (3) ngày đến HSD: chờ xuất hủy, luôn chặn (fn_sell_cutoff).
 *   - Lô không đủ tồn: phần vượt phải nằm trong số túi đã quét -> cho bán âm,
 *     tạo / cập nhật phiếu điều chỉnh chờ chủ duyệt (stock_counts ADJUSTMENT, ghi chú [BAN_AM]).
 *     Chọn lô bằng tay thì không được vượt tồn.
 */
public class SalesLotDAO {

    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    public static final String NEGATIVE_NOTE = "[BAN_AM]";

    /** Kết quả thêm 1 túi: cảnh báo (nếu có) để màn bán hàng hiện cho nhân viên */
    public record AddResult(long invoiceId, String warning) {}

    /** Quét QR lô vượt tồn hệ thống mà người bán chưa xác nhận "vẫn bán" -> giao diện hỏi lại (HTTP 409) */
    public static class OverStockException extends RuntimeException {
        public OverStockException(String message) { super(message); }
    }

    /* =========================================================
       THÊM 1 TÚI THEO LÔ
       lotId hoặc lotCode (quét / gõ mã lô). scanned = true khi đọc bằng máy quét / camera.
       ========================================================= */
    public AddResult addLot(long invoiceId, Long lotId, String lotCode, boolean scanned) throws SQLException {
        return addLot(invoiceId, lotId, lotCode, scanned, false);
    }

    /** overConfirmed = người bán đã xác nhận bán vượt tồn cho lần quét này */
    public AddResult addLot(long invoiceId, Long lotId, String lotCode, boolean scanned, boolean overConfirmed)
            throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                requirePending(con, invoiceId);

                // 1. Lô + biến thể + giá bán của LÔ (mỗi lô nhập có giá riêng)
                String sql = """
                        SELECT lo.lot_id, lo.lot_code, lo.expiry_date, lo.roast_date, pil.variant_id, fn_sell_cutoff() AS cutoff,
                               v.status AS variant_status, v.variant_name, lo.weight_g, lo.sale_price,
                               fn_lot_sell_price(lo.lot_id) AS sell_price, fn_lot_markdown_pct(lo.lot_id) AS markdown_pct,   -- 12/12 giá xả
                               f.freshness, f.age_days, f.is_whole_bean, f.rest_days, f.next_change_date,
                               (SELECT COALESCE(SUM(m.quantity_change), 0) FROM stock_movements m
                                WHERE m.lot_id = lo.lot_id) AS stock
                        FROM lots lo
                        JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
                        LEFT JOIN product_variants v    ON v.variant_id = pil.variant_id   -- lô chờ bổ sung chưa có biến thể
                        LEFT JOIN v_lot_freshness f     ON f.lot_id = lo.lot_id            -- độ tươi (12/12)
                        WHERE (CAST(? AS BIGINT) IS NOT NULL AND lo.lot_id = CAST(? AS BIGINT))
                           OR (CAST(? AS BIGINT) IS NULL AND upper(lo.lot_code) = upper(?))
                        """;
                long foundLotId;
                int variantId, stock;
                Integer weight;                                // khối lượng / gói của LÔ (07/12)
                String code;
                BigDecimal price;
                Integer markdown;                               // 12/12 % giá xả lô giảm hương
                String freshWarning;                            // cảnh báo độ tươi (không chặn bán)
                try (PreparedStatement ps = con.prepareStatement(sql)) {
                    ps.setObject(1, lotId, Types.BIGINT);
                    ps.setObject(2, lotId, Types.BIGINT);
                    ps.setObject(3, lotId, Types.BIGINT);
                    ps.setString(4, lotCode == null ? null : lotCode.trim());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) {
                            throw new IllegalArgumentException("Không tìm thấy lô"
                                    + (lotCode != null ? " " + lotCode.trim() : ""));
                        }
                        foundLotId = rs.getLong("lot_id");
                        code = rs.getString("lot_code");
                        if (rs.getObject("variant_id") == null) {
                            throw new IllegalArgumentException("Lô " + code + " chưa gán biến thể, bổ sung ở trang Nhập hàng trước khi bán");
                        }
                        variantId = rs.getInt("variant_id");
                        weight = (Integer) rs.getObject("weight_g");
                        stock = rs.getInt("stock");
                        price = rs.getBigDecimal("sale_price");
                        if (!"ACTIVE".equals(rs.getString("variant_status"))) {
                            throw new IllegalArgumentException(rs.getString("variant_name")
                                    + (weight == null ? "" : " " + weight + "g") + " đã ngừng bán");
                        }
                        if (price == null) throw new IllegalArgumentException("Lô " + rs.getString("lot_code") + " chưa có giá bán");
                        price = rs.getBigDecimal("sell_price");          // 12/12 lô giảm hương: giá đã trừ % giá xả
                        markdown = (Integer) rs.getObject("markdown_pct");
                        LocalDate exp = rs.getObject("expiry_date", LocalDate.class);
                        if (exp == null) {                              // lô chờ bổ sung HSD (nhập hàng 10/12)
                            throw new IllegalArgumentException("Lô " + code + " chưa có hạn sử dụng, bổ sung ở trang Nhập hàng trước khi bán");
                        }
                        if (rs.getObject("roast_date") == null) {        // 12/12: thiếu ngày rang = chờ bổ sung
                            throw new IllegalArgumentException("Lô " + code + " chưa có ngày rang, bổ sung ở trang Nhập hàng trước khi bán");
                        }
                        if (exp.isBefore(LocalDate.now(VIETNAM))) {
                            throw new IllegalArgumentException("Lô " + code + " đã hết hạn, không bán");
                        }
                        if (!exp.isAfter(rs.getObject("cutoff", LocalDate.class))) {     // 3 ngày cuối
                            throw new IllegalArgumentException("Lô " + code + " sắp hết hạn, đã vào danh sách chờ xuất hủy, không bán");
                        }
                        if ("STALE".equals(rs.getString("freshness"))) {               // 12/12 quá mốc ngừng bán theo độ tươi
                            throw new IllegalArgumentException("Lô " + code + " đã quá hạn bán theo độ tươi ("
                                    + rs.getObject("age_days") + " ngày sau " + (rs.getBoolean("is_whole_bean") ? "rang" : "xay")
                                    + "), đã vào danh sách chờ xuất hủy, không bán");
                        }
                        freshWarning = freshnessWarning(code, rs.getString("freshness"), (Integer) rs.getObject("age_days"),
                                rs.getBoolean("is_whole_bean"), (Integer) rs.getObject("rest_days"),
                                rs.getObject("next_change_date", LocalDate.class));
                    }
                }

                // 1b. Khóa lô rồi mới đếm tồn + số đang giữ: 2 quầy thêm cùng lúc túi cuối thì quầy sau
                //     phải chờ quầy trước xong, đọc lại số mới (không sinh "lô ma")
                exec(con, "SELECT lot_id FROM lots WHERE lot_id = ? FOR UPDATE", foundLotId);
                stock = lotStock(con, foundLotId);
                int heldByOthers = reservedByOthers(con, foundLotId, invoiceId);
                int available = stock - heldByOthers;          // còn bán cho đơn này

                // 2. Số túi lô này đã có trong đơn + giá đã chốt (lô đã có trong đơn thì giữ giá lúc thêm lần đầu,
                //    chủ đổi giá lô giữa chừng cũng không làm nhảy giá đơn đang chờ)
                int inOrder = 0;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT COALESCE(SUM(a.quantity), 0), MIN(l.unit_price)
                        FROM sales_line_allocations a
                        JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                        WHERE l.sales_invoice_id = ? AND a.lot_id = ?
                        """)) {
                    ps.setLong(1, invoiceId);
                    ps.setLong(2, foundLotId);
                    try (ResultSet rs = ps.executeQuery()) {
                        rs.next();
                        inOrder = rs.getInt(1);
                        if (rs.getBigDecimal(2) != null) {
                            if (rs.getBigDecimal(2).compareTo(price) != 0) markdown = null;   // giữ giá lúc thêm lần đầu
                            price = rs.getBigDecimal(2);
                        }
                    }
                }
                String warning = null;
                if (inOrder + 1 > available) {
                    String held = heldByOthers > 0 ? " (đơn chờ khác đang giữ " + heldByOthers + ")" : "";
                    if (!scanned) {
                        throw new IllegalArgumentException(available - inOrder <= 0
                                ? "Lô " + code + " đã hết hàng để bán" + held + ". Quét QR trên túi nếu có hàng thật."
                                : "Lô " + code + " chỉ còn bán được " + Math.max(available, 0) + " túi" + held
                                  + ", trong đơn đã có " + inOrder);
                    }
                    if (!overConfirmed) {
                        throw new OverStockException("Lô " + code + " còn bán được " + Math.max(available, 0)
                                + " túi" + held + ", trong đơn đã có " + inOrder + ". Vẫn bán thêm túi này?");
                    }
                    warning = "Lô " + code + " vượt tồn hệ thống (còn bán " + Math.max(available, 0)
                            + "). Xác nhận đơn sẽ bán âm và gửi chủ cửa hàng duyệt điều chỉnh kho.";
                }

                // 3. Dòng hàng = biến thể + khối lượng + đơn giá: trùng cả 3 thì cộng vào dòng có sẵn, khác thì tách dòng
                //    (UNIQUE (sales_invoice_id, variant_id, khối lượng, unit_price); khóa dòng để 2 lần bấm nhanh không tạo trùng)
                Long lineId = null;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT sales_line_id FROM sales_invoice_lines
                        WHERE sales_invoice_id = ? AND variant_id = ? AND unit_price = ?
                          AND weight_g IS NOT DISTINCT FROM ?
                        FOR UPDATE
                        """)) {
                    ps.setLong(1, invoiceId);
                    ps.setInt(2, variantId);
                    ps.setBigDecimal(3, price);
                    ps.setObject(4, weight, Types.INTEGER);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) lineId = rs.getLong(1);
                    }
                }
                if (lineId != null) {
                    exec(con, "UPDATE sales_invoice_lines SET quantity = quantity + 1 WHERE sales_line_id = ?", lineId);
                } else {
                    try (PreparedStatement ps = con.prepareStatement("""
                            INSERT INTO sales_invoice_lines (sales_invoice_id, variant_id, quantity, unit_price, weight_g, markdown_pct)
                            VALUES (?, ?, 1, ?, ?, ?)
                            RETURNING sales_line_id
                            """)) {
                        ps.setLong(1, invoiceId);
                        ps.setInt(2, variantId);
                        ps.setBigDecimal(3, price);
                        ps.setObject(4, weight, Types.INTEGER);
                        ps.setObject(5, markdown, Types.INTEGER);
                        try (ResultSet rs = ps.executeQuery()) {
                            rs.next();
                            lineId = rs.getLong(1);
                        }
                    }
                }

                // 4. Lô của dòng, cộng 1 túi (quét thì cộng cả scanned_qty)
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO sales_line_allocations (sales_line_id, lot_id, quantity, scanned_qty)
                        VALUES (?, ?, 1, ?)
                        ON CONFLICT (sales_line_id, lot_id)
                        DO UPDATE SET quantity = sales_line_allocations.quantity + 1,
                                      scanned_qty = sales_line_allocations.scanned_qty + EXCLUDED.scanned_qty
                        """)) {
                    ps.setLong(1, lineId);
                    ps.setLong(2, foundLotId);
                    ps.setInt(3, scanned ? 1 : 0);
                    ps.executeUpdate();
                }

                SalesOrderDAO.touch(con, invoiceId);
                con.commit();
                // Cảnh báo độ tươi chỉ báo ở túi đầu tiên của lô trong đơn, không lặp lại mỗi lần quét
                if (inOrder == 0 && freshWarning != null) {
                    warning = warning == null ? freshWarning : warning + " " + freshWarning;
                }
                return new AddResult(invoiceId, warning);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * Cảnh báo độ tươi khi thêm lô vào đơn (12/12). Không chặn bán, chỉ nhắc nhân viên nói với khách.
     * STALE (quá mốc ngừng bán) bị chặn trước khi tới đây.
     * Mốc ngày ở system_settings fresh.whole.* (nguyên hạt) / fresh.ground.* (xay sẵn), tính trong v_lot_freshness.
     */
    static String freshnessWarning(String code, String freshness, Integer ageDays, boolean wholeBean,
                                   Integer restDays, LocalDate nextChange) {
        if (freshness == null) return null;
        String kind = wholeBean ? "nguyên hạt" : "xay sẵn";
        String age = ageDays == null ? "" : " (" + ageDays + " ngày sau " + (wholeBean ? "rang" : "rang/xay") + ")";
        return switch (freshness) {
            case "NO_DATE" -> "Lô " + code + " chưa có ngày rang, không báo được độ tươi cho khách.";
            case "RESTING" -> "Lô " + code + " " + kind + " đang nghỉ sau rang" + age + ", nên để đủ "
                    + restDays + " ngày" + (nextChange == null ? "" : " (từ " + nextChange.format(DMY) + ")")
                    + " mới pha ngon. Nhắc khách để vài ngày trước khi pha.";
            case "FADING" -> "Lô " + code + " " + kind + " đã giảm hương" + age + ". Nên báo khách hoặc giảm giá.";
            default -> null;                                        // PEAK, GOOD: không nhắc
        };
    }

    private static final java.time.format.DateTimeFormatter DMY = java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy");

    /* =========================================================
       ĐỔI SỐ TÚI CỦA 1 LÔ TRONG DÒNG (0 = bỏ lô đó). Dòng hết lô thì xóa dòng.
       Tăng bằng tay: không vượt tồn. Giảm: bớt túi quét trước phần chọn tay sau cùng.
       ========================================================= */
    public void updateLotQty(long invoiceId, long lineId, long lotId, int quantity) throws SQLException {
        if (quantity < 0) throw new IllegalArgumentException("Số lượng không hợp lệ");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                requirePending(con, invoiceId);
                int current, scannedQty;
                String lotCode;
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT a.quantity, a.scanned_qty, lo.lot_code
                        FROM sales_line_allocations a
                        JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                        JOIN lots lo               ON lo.lot_id = a.lot_id
                        WHERE a.sales_line_id = ? AND a.lot_id = ? AND l.sales_invoice_id = ?
                        FOR UPDATE OF a
                        """)) {
                    ps.setLong(1, lineId);
                    ps.setLong(2, lotId);
                    ps.setLong(3, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy lô trong đơn");
                        current = rs.getInt("quantity");
                        scannedQty = rs.getInt("scanned_qty");
                        lotCode = rs.getString("lot_code");
                    }
                }
                if (quantity > current) {
                    // Tăng: khóa lô, phần chọn tay (không quét) không vượt số còn bán (tồn - đơn chờ khác đang giữ)
                    exec(con, "SELECT lot_id FROM lots WHERE lot_id = ? FOR UPDATE", lotId);
                    int available = lotStock(con, lotId) - reservedByOthers(con, lotId, invoiceId);
                    if (quantity - Math.min(scannedQty, quantity) > Math.max(available, 0)) {
                        throw new IllegalArgumentException("Lô " + lotCode + " chỉ còn bán được "
                                + Math.max(available, 0) + " túi. Quét QR trên túi nếu có hàng thật.");
                    }
                }

                if (quantity == 0) {
                    exec(con, "DELETE FROM sales_line_allocations WHERE sales_line_id = ? AND lot_id = ?", lineId, lotId);
                } else {
                    try (PreparedStatement ps = con.prepareStatement("""
                            UPDATE sales_line_allocations SET quantity = ?, scanned_qty = LEAST(scanned_qty, ?)
                            WHERE sales_line_id = ? AND lot_id = ?
                            """)) {
                        ps.setInt(1, quantity);
                        ps.setInt(2, quantity);
                        ps.setLong(3, lineId);
                        ps.setLong(4, lotId);
                        ps.executeUpdate();
                    }
                }
                syncLine(con, lineId);
                SalesOrderDAO.touch(con, invoiceId);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /**
     * 12/12 Xay tại quầy: nhân viên xay giúp cả dòng nguyên hạt theo cỡ khách chọn. grindSizeId null = bỏ xay.
     * Chỉ dòng nguyên hạt, chỉ cỡ xay (không phải nguyên hạt), chỉ đơn chờ. Đã xay thì không nhận đổi trả.
     */
    public void setCounterGrind(long invoiceId, long lineId, Integer grindSizeId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                requirePending(con, invoiceId);
                try (PreparedStatement ps = con.prepareStatement("""
                        SELECT g.is_whole_bean FROM sales_invoice_lines l
                        JOIN product_variants v ON v.variant_id = l.variant_id
                        JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
                        WHERE l.sales_line_id = ? AND l.sales_invoice_id = ?
                        """)) {
                    ps.setLong(1, lineId);
                    ps.setLong(2, invoiceId);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy dòng hàng trong đơn");
                        if (!rs.getBoolean(1)) throw new IllegalArgumentException("Chỉ xay giúp được túi nguyên hạt");
                    }
                }
                if (grindSizeId != null) {
                    try (PreparedStatement ps = con.prepareStatement(
                            "SELECT is_whole_bean FROM grind_sizes WHERE grind_size_id = ?")) {
                        ps.setInt(1, grindSizeId);
                        try (ResultSet rs = ps.executeQuery()) {
                            if (!rs.next() || rs.getBoolean(1)) throw new IllegalArgumentException("Chọn cỡ xay");
                        }
                    }
                }
                exec(con, "UPDATE sales_invoice_lines SET counter_grind_size_id = ? WHERE sales_line_id = ?",
                        grindSizeId, lineId);
                SalesOrderDAO.touch(con, invoiceId);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** [134] Bỏ cả dòng: xóa lô đã chọn trước rồi xóa dòng */
    public void removeLine(long invoiceId, long lineId) throws SQLException {
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                requirePending(con, invoiceId);
                exec(con, """
                        DELETE FROM sales_line_allocations a USING sales_invoice_lines l
                        WHERE a.sales_line_id = l.sales_line_id AND l.sales_line_id = ? AND l.sales_invoice_id = ?
                        """, lineId, invoiceId);
                if (exec(con, "DELETE FROM sales_invoice_lines WHERE sales_line_id = ? AND sales_invoice_id = ?",
                        lineId, invoiceId) == 0) {
                    throw new IllegalArgumentException("Không tìm thấy dòng hàng trong đơn");
                }
                SalesOrderDAO.touch(con, invoiceId);
                con.commit();
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Hủy đơn chưa xác nhận: bỏ lô đã chọn (chưa trừ kho nên không hoàn kho) */
    public void releaseLots(Connection con, long invoiceId) throws SQLException {
        exec(con, """
                DELETE FROM sales_line_allocations a USING sales_invoice_lines l
                WHERE a.sales_line_id = l.sales_line_id AND l.sales_invoice_id = ?
                """, invoiceId);
    }

    /* =========================================================
       [142] TRỪ KHO THEO LÔ ĐÃ CHỌN (gọi trong transaction xác nhận đơn)
       userId null = hệ thống (VNPay tự xác nhận)
       ========================================================= */
    public void deductLots(Connection con, long invoiceId, Integer userId) throws SQLException {
        // 1. Mỗi dòng phải chọn đủ lô
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT v.variant_name || COALESCE(' ' || l.weight_g || 'g', '') AS item_name, l.quantity,
                       COALESCE(SUM(a.quantity), 0) AS allocated
                FROM sales_invoice_lines l
                JOIN product_variants v ON v.variant_id = l.variant_id
                LEFT JOIN sales_line_allocations a ON a.sales_line_id = l.sales_line_id
                WHERE l.sales_invoice_id = ?
                GROUP BY l.sales_line_id, v.variant_name, l.weight_g, l.quantity
                HAVING COALESCE(SUM(a.quantity), 0) <> l.quantity
                """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    throw new IllegalArgumentException(rs.getString("item_name")
                            + " chưa chọn đủ lô (" + rs.getInt("allocated") + "/" + rs.getInt("quantity")
                            + "). Bỏ dòng rồi thêm lại theo lô.");
                }
            }
        }

        // 2. Gom số túi theo lô, khóa lô (thứ tự lot_id để 2 quầy không chờ nhau vòng tròn)
        record LotNeed(long lotId, String code, LocalDate expiry, int qty, int scanned) {}
        List<LotNeed> needs = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT a.lot_id, lo.lot_code, lo.expiry_date, SUM(a.quantity) AS qty, SUM(a.scanned_qty) AS scanned
                FROM sales_line_allocations a
                JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                JOIN lots lo               ON lo.lot_id = a.lot_id
                WHERE l.sales_invoice_id = ?
                GROUP BY a.lot_id, lo.lot_code, lo.expiry_date
                ORDER BY a.lot_id
                """)) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    needs.add(new LotNeed(rs.getLong("lot_id"), rs.getString("lot_code"),
                            rs.getObject("expiry_date", LocalDate.class), rs.getInt("qty"), rs.getInt("scanned")));
                }
            }
        }

        // 2b. Khóa phiếu [BAN_AM] đang chờ của các lô TRƯỚC khi khóa lô — cùng thứ tự với
        //     StockCountDAO.approve (phiếu -> lô). Không khóa thì chủ duyệt đúng lúc quầy đang bán âm
        //     sẽ cộng theo số "tồn hệ thống" cũ: duyệt xong lô vẫn âm mà không còn phiếu chờ.
        if (!needs.isEmpty()) {
            try (PreparedStatement ps = con.prepareStatement("""
                    SELECT c.stock_count_id
                    FROM stock_counts c
                    JOIN stock_count_lines cl ON cl.stock_count_id = c.stock_count_id
                    WHERE cl.lot_id = ANY (?) AND c.count_type = 'ADJUSTMENT'
                      AND c.status = 'PENDING' AND c.note LIKE ?
                    ORDER BY c.stock_count_id
                    FOR UPDATE OF c
                    """)) {
                ps.setArray(1, con.createArrayOf("bigint", needs.stream().map(LotNeed::lotId).toArray()));
                ps.setString(2, NEGATIVE_NOTE + "%");
                ps.executeQuery().close();
            }
        }

        // 3. Kiểm tra hạn + tồn; phần vượt tồn phải là túi đã quét.
        //    Hạn bán: HSD > hôm nay + inventory.dispose_before_days (đơn lập hôm trước, qua ngày lô vào chờ xuất hủy)
        LocalDate cutoff;
        try (PreparedStatement ps = con.prepareStatement("SELECT fn_sell_cutoff()");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            cutoff = rs.getObject(1, LocalDate.class);
        }
        Set<Long> negativeLots = new LinkedHashSet<>();
        for (LotNeed n : needs) {
            exec(con, "SELECT lot_id FROM lots WHERE lot_id = ? FOR UPDATE", n.lotId());
            if (!n.expiry().isAfter(cutoff)) {
                throw new IllegalArgumentException("Lô " + n.code() + " đã vào danh sách chờ xuất hủy (HSD "
                        + n.expiry().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                        + "), bỏ khỏi đơn rồi chọn lô khác");
            }
            try (PreparedStatement ps = con.prepareStatement("SELECT fn_lot_stale(?)")) {   // 12/12 quá hạn bán theo độ tươi
                ps.setLong(1, n.lotId());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rs.getBoolean(1)) {
                        throw new IllegalArgumentException("Lô " + n.code()
                                + " đã quá hạn bán theo độ tươi, bỏ khỏi đơn rồi chọn lô khác");
                    }
                }
            }
            int stock = lotStock(con, n.lotId());
            int over = n.qty() - Math.max(stock, 0);          // số túi bán vượt tồn
            if (over > 0) {
                if (over > n.scanned()) {
                    throw new IllegalArgumentException("Lô " + n.code() + " chỉ còn " + Math.max(stock, 0)
                            + " túi. Giảm số lượng, hoặc quét QR trên túi nếu có hàng thật.");
                }
                negativeLots.add(n.lotId());
            }
        }

        // 4. Cho phép âm đúng các lô đã quét (trigger no_negative_stock đọc biến này)
        if (!negativeLots.isEmpty()) {
            StringBuilder list = new StringBuilder(",");
            for (Long id : negativeLots) list.append(id).append(',');
            try (PreparedStatement ps = con.prepareStatement("SELECT set_config('app.allow_negative_lots', ?, true)")) {
                ps.setString(1, list.toString());
                ps.executeQuery().close();
            }
        }

        // 5. Ghi sổ kho
        for (LotNeed n : needs) {
            try (PreparedStatement ps = con.prepareStatement("""
                    INSERT INTO stock_movements (lot_id, movement_type, quantity_change, sales_invoice_id, performed_by)
                    VALUES (?, 'SALE', ?, ?, ?)
                    """)) {
                ps.setLong(1, n.lotId());
                ps.setInt(2, -n.qty());
                ps.setLong(3, invoiceId);
                ps.setObject(4, userId, Types.INTEGER);
                ps.executeUpdate();
            } catch (SQLException e) {
                if (e.getMessage() != null && e.getMessage().contains("không đủ tồn")) {
                    throw new IllegalArgumentException("Lô " + n.code()
                            + " không đủ tồn. Bán âm khi quét QR chưa được bật trong DB (trigger no_negative_stock).");
                }
                throw e;
            }
        }

        // 6. Lô bị âm -> phiếu điều chỉnh chờ chủ duyệt
        for (Long lotId : negativeLots) {
            requestNegativeAdjustment(con, invoiceId, lotId, userId);
        }
        if (!negativeLots.isEmpty()) {
            try (PreparedStatement ps = con.prepareStatement("SELECT set_config('app.allow_negative_lots', '', true)")) {
                ps.executeQuery().close();
            }
        }
    }

    /**
     * Mỗi lô âm có tối đa 1 phiếu [BAN_AM] đang chờ duyệt. Đã có thì cập nhật "tồn hệ thống" = tồn hiện tại,
     * để chủ duyệt xong (approve ghi counted - system) tồn về đúng 0.
     */
    public  void requestNegativeAdjustment(Connection con, long invoiceId, long lotId, Integer userId)
            throws SQLException {
        int stock = lotStock(con, lotId);
        int updated;
        try (PreparedStatement ps = con.prepareStatement("""
                UPDATE stock_count_lines cl SET system_qty = ?
                FROM stock_counts c
                WHERE c.stock_count_id = cl.stock_count_id AND cl.lot_id = ?
                  AND c.count_type = 'ADJUSTMENT' AND c.status = 'PENDING' AND c.note LIKE ?
                """)) {
            ps.setInt(1, stock);
            ps.setLong(2, lotId);
            ps.setString(3, NEGATIVE_NOTE + "%");
            updated = ps.executeUpdate();
        }
        if (updated > 0) return;

        String invoiceNo, lotCode;
        int createdBy;
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT si.invoice_no, si.created_by, lo.lot_code
                FROM sales_invoices si, lots lo WHERE si.sales_invoice_id = ? AND lo.lot_id = ?
                """)) {
            ps.setLong(1, invoiceId);
            ps.setLong(2, lotId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                invoiceNo = rs.getString("invoice_no");
                createdBy = rs.getInt("created_by");
                lotCode = rs.getString("lot_code");
            }
        }
        String note = NEGATIVE_NOTE + " Lô " + lotCode + " bán vượt tồn khi quét QR (đơn " + invoiceNo
                + "). Duyệt để đưa tồn về 0.";
        long countId;
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO stock_counts (count_type, status, created_by, note)
                VALUES ('ADJUSTMENT', 'PENDING', ?, ?) RETURNING stock_count_id
                """)) {
            ps.setInt(1, userId != null ? userId : createdBy);
            ps.setString(2, note);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                countId = rs.getLong(1);
            }
        }
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO stock_count_lines (stock_count_id, lot_id, system_qty, counted_qty, note)
                VALUES (?, ?, ?, 0, ?)
                """)) {
            ps.setLong(1, countId);
            ps.setLong(2, lotId);
            ps.setInt(3, stock);
            ps.setString(4, "Bán âm khi quét QR");
            ps.executeUpdate();
        }
    }

    /* ---------- Hàm phụ ---------- */

    /** Số túi của dòng = tổng các lô; không còn lô thì xóa dòng */
    private void syncLine(Connection con, long lineId) throws SQLException {
        int total;
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT COALESCE(SUM(quantity), 0) FROM sales_line_allocations WHERE sales_line_id = ?")) {
            ps.setLong(1, lineId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                total = rs.getInt(1);
            }
        }
        if (total == 0) {
            exec(con, "DELETE FROM sales_invoice_lines WHERE sales_line_id = ?", lineId);
        } else {
            try (PreparedStatement ps = con.prepareStatement(
                    "UPDATE sales_invoice_lines SET quantity = ? WHERE sales_line_id = ?")) {
                ps.setInt(1, total);
                ps.setLong(2, lineId);
                ps.executeUpdate();
            }
        }
    }

    /** Số túi của lô đang nằm trong các đơn chờ KHÁC (đơn DRAFT, chưa trừ kho) */
    private int reservedByOthers(Connection con, long lotId, long invoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                SELECT COALESCE(SUM(a.quantity), 0)
                FROM sales_line_allocations a
                JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                JOIN sales_invoices si     ON si.sales_invoice_id = l.sales_invoice_id
                WHERE a.lot_id = ? AND si.order_status = 'DRAFT' AND si.sales_invoice_id <> ?
                """)) {
            ps.setLong(1, lotId);
            ps.setLong(2, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private int lotStock(Connection con, long lotId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT COALESCE(SUM(quantity_change), 0) FROM stock_movements WHERE lot_id = ?")) {
            ps.setLong(1, lotId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private void requirePending(Connection con, long invoiceId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE")) {
            ps.setLong(1, invoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("Không tìm thấy đơn");
                if (!"DRAFT".equals(rs.getString(1))) {
                    throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy, không sửa được");
                }
            }
        }
    }

    private static int exec(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            if (sql.trim().toUpperCase().startsWith("SELECT")) {
                ps.executeQuery().close();
                return 0;
            }
            return ps.executeUpdate();
        }
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}