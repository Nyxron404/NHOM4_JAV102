package dao.hieulnmth08470;

import java.sql.Array;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dao.hieulnmth08470.InventorySupport.exec;
import static dao.hieulnmth08470.InventorySupport.inTransaction;
import static dao.hieulnmth08470.InventorySupport.list;
import static dao.hieulnmth08470.InventorySupport.one;
import static dao.hieulnmth08470.InventorySupport.open;

/**
 * Tồn kho theo gói, theo lô, lịch sử biến động, xuất lô hết hạn và ngưỡng cảnh báo
 * — UC105..UC116 (Lê Nguyễn Minh Hiếu).
 * <p>Tồn kho không lưu thành cột: luôn tính từ sổ cái stock_movements qua view
 * v_lot_stock / v_package_stock. Câu SQL bám theo cột "Truy vấn SQL" trong file phân công.</p>
 */
// [Giờ VN] mọi "hôm nay" trong SQL lớp này dùng (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date thay CURRENT_DATE
// (Supabase chạy giờ UTC: 0h-7h sáng VN, CURRENT_DATE còn là hôm qua -> lệch 1 ngày so với POS).
public class InventoryDAO {
    // DAO kho hàng: tồn theo gói, lô, lịch sử, xuất hủy, ngưỡng cảnh báo (UC105-UC116)

    /** Quyền xuất hủy, đặt ngưỡng, duyệt / từ chối kiểm kê và xem thông báo (chủ cửa hàng). */
    // Mã quyền của chủ cửa hàng trong bảng permissions
    public static final String MANAGE_PERMISSION = "INVENTORY_MANAGE";
    // Lịch sử biến động chỉ trả tối đa 500 dòng mới nhất
    private static final int MAX_HISTORY_ROWS = 500;

    // ================================================================== UC105, UC106, UC107

    /** Tồn theo gói (đã gắn trạng thái tồn) — dùng chung cho UC105 / UC106 / UC107 / UC115-B1. */
    // Câu SQL gốc của tồn theo gói, dùng lại cho UC105/106/107 và ô thống kê:
    // tồn lấy từ v_package_stock (tính từ sổ cái), gắn trạng thái OUT_OF_STOCK / LOW_STOCK / IN_STOCK,
    // đếm số lô còn hàng, giá trị tồn (v_stock_value) và số túi đang giữ cho đơn chờ (f_lot_reserved),
    // chỉ lấy gói đang bán (ACTIVE)
    // [3 lớp] Bảng packages đã bỏ: 1 biến thể = 1 loại túi (có độ xay, khối lượng, tồn tối thiểu).
    // Tồn lấy từ v_variant_stock. Giữ tên cột trả về package_id / sku (= variant_id / variant_code)
    // để giao diện cũ không phải đổi.
    // [Tồn theo khối lượng] khối lượng túi nằm ở lô (lots.weight_g): 1 dòng = 1 biến thể + 1 khối lượng,
    // lấy từ view v_variant_weight_stock (phần Sản phẩm - Minh) gồm tồn, tồn tối thiểu (tự động / chủ sửa),
    // cờ tồn thấp / hết hàng. row_id = variant_id * 100000 + weight_g làm khóa dòng cho giao diện.
    // Số lô, giá trị tồn, số túi đang giữ tính riêng cho đúng khối lượng đó.
    private static final String PACKAGE_STOCK = """
            SELECT v.variant_id * 100000 + s.weight_g AS row_id,
                   v.variant_id AS package_id, v.variant_code AS sku, pr.product_name, v.variant_name,
                   s.weight_g, g.grind_name,
                   s.quantity_on_hand, s.min_stock_level, s.is_auto_min,
                   -- 13/12 Bán được (như POS), chờ xử lý = chưa giá + chờ xuất hủy; trạng thái tồn tính trên Bán được
                   s.sellable_qty, s.unpriced_qty, s.dispose_qty, s.pending_qty, s.total_qty,
                   fn_default_min_stock(s.weight_g) AS auto_min,
                   s.sellable_qty * s.weight_g AS total_weight_g,
                   CASE WHEN s.is_out_of_stock THEN 'OUT_OF_STOCK'
                        WHEN s.is_low_stock THEN 'LOW_STOCK'
                        ELSE 'IN_STOCK' END AS stock_status,
                   (SELECT COUNT(*) FROM v_lot_stock ls JOIN lots l ON l.lot_id = ls.lot_id
                     WHERE ls.variant_id = v.variant_id AND l.weight_g = s.weight_g AND ls.quantity_on_hand <> 0) AS lot_count,
                   (SELECT COALESCE(SUM(ls.quantity_on_hand * ls.unit_cost), 0) FROM v_lot_stock ls JOIN lots l ON l.lot_id = ls.lot_id
                     WHERE ls.variant_id = v.variant_id AND l.weight_g = s.weight_g AND ls.quantity_on_hand > 0) AS stock_value,
                   (SELECT COALESCE(SUM(f_lot_reserved(ls.lot_id)), 0) FROM v_lot_stock ls JOIN lots l ON l.lot_id = ls.lot_id
                     WHERE ls.variant_id = v.variant_id AND l.weight_g = s.weight_g AND ls.quantity_on_hand > 0) AS reserved_qty
            FROM v_variant_weight_stock s
            JOIN product_variants v ON v.variant_id = s.variant_id
            JOIN products pr ON pr.product_id = v.product_id
            LEFT JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
            WHERE v.status = 'ACTIVE'
            """;

    /**
     * UC105 xem tồn theo gói, UC106 tìm theo SKU / tên sản phẩm / tên biến thể (không dấu),
     * UC107 lọc theo trạng thái tồn. Từ khóa và trạng thái đều có thể bỏ trống.
     */
    // UC105 Xem tồn theo gói, UC106 tìm kiếm, UC107 lọc theo trạng thái tồn
    public List<Map<String, Object>> packageStock(String keyword, String stockStatus) throws SQLException {
        // Trạng thái lọc viết hoa, phải là 1 trong 3 giá trị
        String status = stockStatus == null ? null : stockStatus.strip().toUpperCase();
        if (status != null && !List.of("OUT_OF_STOCK", "LOW_STOCK", "IN_STOCK").contains(status)) {
            throw new IllegalArgumentException("Trạng thái tồn không hợp lệ");
        }
        // Từ khóa: rỗng -> null (không lọc)
        String key = keyword == null || keyword.isBlank() ? null : keyword.strip();
        try (Connection connection = open()) {
            // Bọc câu gốc thành bảng con t để lọc theo stock_status đã tính,
            // tìm theo SKU hoặc tên nhóm / tên sản phẩm không dấu (f_search_key)
            return list(connection, "SELECT * FROM (" + PACKAGE_STOCK + """
                      AND (CAST(? AS TEXT) IS NULL
                           OR v.variant_code ILIKE '%' || ? || '%'
                           OR f_search_key(pr.product_name) LIKE '%' || f_search_key(?) || '%'
                           OR f_search_key(v.variant_name) LIKE '%' || f_search_key(?) || '%')
                    ) t
                    WHERE (CAST(? AS TEXT) IS NULL OR t.stock_status = ?)
                    ORDER BY t.product_name, t.variant_name, t.weight_g
                    """, key, key, key, key, status, status);
        }
    }

    /** Đếm số gói theo từng trạng thái tồn (ô thống kê đầu trang). */
    // Ô thống kê đầu trang: đếm gói theo trạng thái, cộng giá trị tồn và số túi đang giữ
    public Map<String, Object> packageSummary() throws SQLException {
        try (Connection connection = open()) {
            return one(connection, """
                    SELECT COUNT(*) AS total,
                           COUNT(*) FILTER (WHERE stock_status = 'OUT_OF_STOCK') AS out_of_stock,
                           COUNT(*) FILTER (WHERE stock_status = 'LOW_STOCK') AS low_stock,
                           COUNT(*) FILTER (WHERE stock_status = 'IN_STOCK') AS in_stock,
                           COALESCE(SUM(stock_value), 0) AS stock_value,
                           COALESCE(SUM(reserved_qty), 0) AS reserved_qty,
                           COALESCE(SUM(total_weight_g), 0) AS total_weight_g   -- [Tồn theo khối lượng] tổng gram
                    FROM (""" + PACKAGE_STOCK + ") t");
        }
    }

    // ================================================================== UC108, UC109, UC110

    /**
     * UC108 danh sách lô còn tồn, UC109 lọc theo hạn sử dụng (EXPIRED / NEAR_EXPIRY / VALID)
     * và khoảng ngày hết hạn. Thêm lọc theo gói và từ khóa (mã lô / SKU) để mở từ trang tồn theo gói.
     */
    // UC108 Danh sách lô còn tồn, UC109 lọc theo hạn sử dụng / khoảng ngày / gói / từ khóa
    public List<Map<String, Object>> lots(String expiryStatus, LocalDate from, LocalDate to,
                                          Integer packageId, String keyword) throws SQLException {
        return lots(expiryStatus, from, to, packageId, null, keyword);
    }

    /** [Tồn theo khối lượng] như trên, lọc thêm khối lượng túi (lots.weight_g). */
    public List<Map<String, Object>> lots(String expiryStatus, LocalDate from, LocalDate to,
                                          Integer packageId, Integer weightG, String keyword) throws SQLException {
        // Trạng thái hạn: EXPIRED (hết hạn), NEAR_EXPIRY (cận hạn), VALID (còn hạn)
        String status = expiryStatus == null ? null : expiryStatus.strip().toUpperCase();
        if (status != null && !List.of("EXPIRED", "NEAR_EXPIRY", "VALID").contains(status)) {
            throw new IllegalArgumentException("Trạng thái hạn sử dụng không hợp lệ");
        }
        // Từ ngày phải trước hoặc bằng đến ngày
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("Từ ngày phải trước hoặc bằng đến ngày");
        }
        String key = keyword == null || keyword.isBlank() ? null : keyword.strip();
        try (Connection connection = open()) {
            // SQL: mỗi lô kèm SKU, ngày rang, hạn, tồn, giá nhập, số đang giữ, link QR,
            // số ngày còn lại và trạng thái hạn (so với số ngày cận hạn trong system_settings),
            // sau đó lọc theo các điều kiện, sắp theo hạn dùng gần nhất trước
            return list(connection, """
                    SELECT * FROM (
                      SELECT s.lot_id, s.lot_code, s.variant_id AS package_id, p.variant_code AS sku, s.roast_date, s.expiry_date,
                             (SELECT x.weight_g FROM lots x WHERE x.lot_id = s.lot_id) AS weight_g,   -- [Tồn theo khối lượng]
                             s.quantity_on_hand, s.unit_cost, f_lot_reserved(s.lot_id) AS reserved_qty,
                             (SELECT x.qr_url FROM lots x WHERE x.lot_id = s.lot_id) AS qr_url,
                             -- 12/12 độ tươi theo ngày rang (xay sẵn: ngày xay), xem v_lot_freshness
                             fr.grind_date, fr.is_whole_bean, fr.age_days, fr.freshness, fr.freshness_label, fr.next_change_date,
                             s.expiry_date - (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS days_left,
                             CASE WHEN s.expiry_date < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date THEN 'EXPIRED'
                                  WHEN s.expiry_date <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + CAST(st.setting_value AS INT) THEN 'NEAR_EXPIRY'
                                  ELSE 'VALID' END AS expiry_status
                      FROM v_lot_stock s
                      JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                      LEFT JOIN v_lot_freshness fr ON fr.lot_id = s.lot_id
                      CROSS JOIN (SELECT setting_value FROM system_settings
                                  WHERE setting_key = 'inventory.near_expiry_days') st
                      WHERE s.quantity_on_hand <> 0
                        -- [Chờ xuất hủy] lô còn <= N ngày hoặc đã hết hạn: chuyển sang tab Xuất hủy, không hiện ở đây
                        AND s.expiry_date > {CUT}
                        AND NOT fn_lot_stale(s.lot_id)   -- 12/12 quá hạn bán theo độ tươi cũng sang Xuất hủy
                    ) t
                    WHERE (CAST(? AS TEXT) IS NULL OR t.expiry_status = ?)
                      AND (CAST(? AS DATE) IS NULL OR t.expiry_date >= CAST(? AS DATE))
                      AND (CAST(? AS DATE) IS NULL OR t.expiry_date <= CAST(? AS DATE))
                      AND (CAST(? AS INT) IS NULL OR t.package_id = CAST(? AS INT))
                      AND (CAST(? AS INT) IS NULL OR t.weight_g = CAST(? AS INT))   -- [Tồn theo khối lượng]
                      AND (CAST(? AS TEXT) IS NULL OR t.lot_code ILIKE '%' || ? || '%' OR t.sku ILIKE '%' || ? || '%')
                    ORDER BY t.expiry_date, t.lot_id
                    """.replace("{CUT}", InventorySupport.DISPOSE_CUTOFF), status, status, from, from, to, to, packageId, packageId, weightG, weightG, key, key, key);
        }
    }

    /** UC110 chi tiết lô: mã lô, SKU, ngày rang, hạn, giá nhập, SL nhập, tồn hiện tại, hóa đơn nhập. */
    // UC110 Chi tiết 1 lô
    public Map<String, Object> lotDetail(long lotId) throws SQLException {
        try (Connection connection = open()) {
            // SQL: thông tin lô + sản phẩm + số lượng nhập ban đầu + tồn hiện tại
            // + hóa đơn nhập và nhà cung cấp của lô
            return one(connection, """
                    SELECT s.lot_id, s.lot_code, l.qr_url, s.variant_id AS package_id, p.variant_code AS sku, pr.product_name, v.variant_name,
                           l.weight_g AS weight_g,   -- 13/12: cột product_variants.weight_g đã xóa, khối lượng nằm ở lô
                           s.roast_date, s.expiry_date, s.unit_cost,
                           s.expiry_date - (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS days_left,
                           pil.quantity AS imported_qty, s.quantity_on_hand,
                           fr.grind_date, fr.is_whole_bean, fr.age_days, fr.freshness, fr.freshness_label, fr.next_change_date,
                           pi.invoice_no, pi.invoice_date, pi.supplier_id, sp.supplier_name
                    FROM v_lot_stock s
                    JOIN lots l ON l.lot_id = s.lot_id
                    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                    JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                    LEFT JOIN suppliers sp ON sp.supplier_id = pi.supplier_id
                    JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                    JOIN product_variants v ON v.variant_id = p.variant_id
                    JOIN products pr ON pr.product_id = v.product_id
                    LEFT JOIN v_lot_freshness fr ON fr.lot_id = s.lot_id   -- 12/12 độ tươi
                    WHERE s.lot_id = ?
                    """, lotId);
        }
    }

    // ================================================================== UC111

    /**
     * UC111 lịch sử biến động tồn: lọc theo lô, gói, khoảng ngày (đều có thể bỏ trống).
     * balance_after = tồn của lô sau dòng đó (cộng dồn theo thời gian). Tối đa 500 dòng mới nhất.
     */
    // UC111 Lịch sử biến động tồn (sổ cái stock_movements)
    public List<Map<String, Object>> movements(Long lotId, Integer packageId, LocalDate from, LocalDate to)
            throws SQLException {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("Từ ngày phải trước hoặc bằng đến ngày");
        }
        try (Connection connection = open()) {
            // SQL: mỗi biến động kèm mã lô, SKU, loại, số lượng thay đổi,
            // balance_after = tồn của lô sau dòng đó (SUM cộng dồn theo thời gian),
            // chứng từ liên quan: hóa đơn bán, phiếu hủy, phiếu kiểm, phiếu trả NCC, hóa đơn nhập / tồn đầu kỳ
            return list(connection, """
                    SELECT * FROM (
                      SELECT m.movement_id, m.occurred_at, l.lot_code, pil.variant_id AS package_id, p.variant_code AS sku,
                             m.movement_type, m.quantity_change,
                             SUM(m.quantity_change) OVER (PARTITION BY m.lot_id
                                 ORDER BY m.occurred_at, m.movement_id) AS balance_after,
                             si.invoice_no, m.disposal_id, m.stock_count_id,
                             m.supplier_return_id, sr.return_no AS supplier_return_no,
                             pi.invoice_no AS purchase_invoice_no, pi.input_method AS purchase_input_method,
                             u.full_name AS performed_by_name, m.lot_id
                      FROM stock_movements m
                      JOIN lots l ON l.lot_id = m.lot_id
                      JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                      JOIN product_variants p ON p.variant_id = pil.variant_id   -- [3 lớp] thay bảng packages
                      LEFT JOIN sales_invoices si ON si.sales_invoice_id = m.sales_invoice_id
                      LEFT JOIN supplier_returns sr ON sr.supplier_return_id = m.supplier_return_id
                      LEFT JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                      LEFT JOIN users u ON u.user_id = m.performed_by
                    ) t
                    WHERE (CAST(? AS BIGINT) IS NULL OR t.lot_id = CAST(? AS BIGINT))
                      AND (CAST(? AS INT) IS NULL OR t.package_id = CAST(? AS INT))
                      AND (CAST(? AS DATE) IS NULL OR t.occurred_at >= CAST(? AS DATE))
                      AND (CAST(? AS DATE) IS NULL OR t.occurred_at < CAST(? AS DATE) + 1)
                    ORDER BY t.occurred_at DESC, t.movement_id DESC
                    LIMIT ?
                    """, lotId, lotId, packageId, packageId, from, from, to, to, MAX_HISTORY_ROWS);
        }
    }

    // ================================================================== UC112, UC114

    /** UC112-B1: lô đã hết hạn nhưng còn tồn (chờ xuất hủy). */
    // UC112-B1 Lô đã hết hạn nhưng vẫn còn tồn, kèm giá trị lỗ nếu hủy
    public List<Map<String, Object>> expiredLots() throws SQLException {
        try (Connection connection = open()) {
            return list(connection, """
                    SELECT s.lot_id, s.lot_code, p.variant_code AS sku, s.expiry_date, s.quantity_on_hand, s.unit_cost,
                           s.quantity_on_hand * s.unit_cost AS loss_amount,
                           (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date - s.expiry_date AS days_over,
                           s.expiry_date - (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS days_left,  -- [Chờ xuất hủy] >= 0: còn hạn mấy ngày
                           s.expiry_date > {CUT} AS stale, fr.age_days, fr.is_whole_bean   -- 12/12 vào đây vì quá độ tươi
                    FROM v_lot_stock s
                    JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                    LEFT JOIN v_lot_freshness fr ON fr.lot_id = s.lot_id
                    -- [Chờ xuất hủy] trước: chỉ lô đã hết hạn; nay: cả lô còn <= N ngày (mặc định 3)
                    -- 12/12: thêm lô quá hạn bán theo độ tươi (fn_lot_stale)
                    WHERE (s.expiry_date <= {CUT} OR fr.freshness = 'STALE') AND s.quantity_on_hand > 0
                    ORDER BY s.expiry_date
                    """.replace("{CUT}", InventorySupport.DISPOSE_CUTOFF));
        }
    }

    /**
     * UC112-B2: tạo 1 phiếu xuất hủy (lý do EXPIRED) cho các lô đã chọn, xuất hết tồn của từng lô
     * và ghi sổ DISPOSAL. Lô chưa hết hạn hoặc đã hết tồn sẽ bị bỏ qua.
     * @return disposalId, lineCount, quantity
     */
    // UC112-B2 Xuất hủy các lô hết hạn đã chọn
    public Map<String, Object> disposeExpired(List<Long> lotIds, String noteInput, int userId)
            throws SQLException {
        // Phải chọn ít nhất 1 lô
        if (lotIds == null || lotIds.isEmpty()) {
            throw new IllegalArgumentException("Chọn ít nhất một lô hết hạn");
        }
        // Ghi chú không bắt buộc
        String note = InventorySupport.note(noteInput, "Ghi chú", 500);
        try (Connection connection = open()) {
            // Toàn bộ chạy trong 1 giao dịch
            return inTransaction(connection, c -> {
                // Lấy mã lý do EXPIRED
                Map<String, Object> reason = one(c,
                        "SELECT disposal_reason_id FROM disposal_reasons WHERE reason_code = 'EXPIRED'");
                if (reason == null) {
                    throw new IllegalStateException("Chưa có lý do xuất hủy EXPIRED trong bảng disposal_reasons");
                }
                // Đổi danh sách mã lô thành mảng PostgreSQL để dùng = ANY(...)
                Array ids = c.createArrayOf("bigint", lotIds.toArray(new Long[0]));
                // SQL 1 câu nhiều bước (CTE):
                // x  = các lô đã chọn mà thật sự hết hạn và còn tồn,
                // d  = tạo 1 phiếu xuất hủy (chỉ khi x có dòng),
                // dl = thêm 1 dòng phiếu cho mỗi lô, số lượng = toàn bộ tồn,
                // cuối cùng ghi sổ DISPOSAL (số âm) cho từng lô
                List<Map<String, Object>> rows = list(c, """
                        WITH x AS (
                          SELECT s.lot_id, CAST(s.quantity_on_hand AS INT) AS qty
                          FROM v_lot_stock s
                          WHERE s.lot_id = ANY (CAST(? AS BIGINT[]))
                            AND (s.expiry_date <= {CUT} OR fn_lot_stale(s.lot_id)) AND s.quantity_on_hand > 0   -- [Chờ xuất hủy] + 12/12 quá độ tươi
                        ), d AS (
                          INSERT INTO disposals (created_by, disposal_reason_id, note)
                          SELECT ?, ?, ?
                          WHERE EXISTS (SELECT 1 FROM x)
                          RETURNING disposal_id
                        ), dl AS (
                          INSERT INTO disposal_lines (disposal_id, lot_id, quantity)
                          SELECT d.disposal_id, x.lot_id, x.qty FROM d, x
                          RETURNING disposal_id, lot_id, quantity
                        )
                        INSERT INTO stock_movements (lot_id, movement_type, quantity_change, disposal_id, performed_by)
                        SELECT lot_id, 'DISPOSAL', -quantity, disposal_id, ? FROM dl
                        RETURNING disposal_id, lot_id, quantity_change
                        """.replace("{CUT}", InventorySupport.DISPOSE_CUTOFF), ids, userId, reason.get("disposalReasonId"), note, userId);
                // Không lô nào hợp lệ -> báo lỗi
                if (rows.isEmpty()) {
                    throw new IllegalStateException("Các lô đã chọn chưa tới mốc xuất hủy hoặc đã hết tồn");
                }
                // Cộng tổng số gói đã hủy (quantity_change âm nên lấy trừ)
                long quantity = 0;
                for (Map<String, Object> row : rows) {
                    quantity -= ((Number) row.get("quantityChange")).longValue();
                }
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("disposalId", rows.get(0).get("disposalId"));
                result.put("lineCount", rows.size());
                result.put("quantity", quantity);
                return result;
            });
        }
    }

    // ================================================================== Xuất hủy lô hỏng một phần

    /** Lý do được phép dùng cho "Hủy hỏng" (lô còn hạn). EXPIRED chỉ dùng cho xuất hủy lô hết hạn. */
    // Lý do được dùng cho hủy hàng hỏng (lô còn hạn)
    public static final List<String> DAMAGE_REASONS = List.of("DAMAGED", "DEFECTIVE");
    /** 12/12 Pha thử / mẫu thử: xuất gói còn tốt để pha mời khách hoặc tặng mẫu, tính chi phí, không tính lỗ. */
    public static final List<String> TASTING_REASONS = List.of("TASTING", "SAMPLE");

    /** Danh sách lý do xuất hủy (lọc báo cáo + form hủy hỏng). forDamage = dùng được cho hủy hỏng. */
    // Danh sách lý do xuất hủy, kèm cờ for_damage
    public List<Map<String, Object>> disposalReasons() throws SQLException {
        try (Connection connection = open()) {
            return list(connection, """
                    SELECT disposal_reason_id, reason_code, reason_name, counts_as_loss,
                           reason_code IN ('DAMAGED', 'DEFECTIVE') AS for_damage,
                           reason_code IN ('TASTING', 'SAMPLE') AS for_tasting
                    FROM disposal_reasons
                    ORDER BY CASE reason_code WHEN 'EXPIRED' THEN 0 WHEN 'DAMAGED' THEN 1 WHEN 'DEFECTIVE' THEN 2
                                              WHEN 'TASTING' THEN 3 WHEN 'SAMPLE' THEN 4 ELSE 5 END,
                             reason_name
                    """);
        }
    }

    /**
     * Hủy MỘT PHẦN (hoặc toàn bộ) tồn của 1 lô CÒN HẠN vì hỏng bao bì / sản phẩm lỗi.
     * Trong 1 giao dịch: disposals + disposal_lines + stock_movements (DISPOSAL, số âm) + audit_logs.
     * @return disposalId, lotId, lotCode, quantity, remaining, lossAmount
     */
    // Hủy hàng hỏng: hủy 1 phần hoặc toàn bộ 1 lô CÒN HẠN
    public Map<String, Object> disposeDamaged(long lotId, Integer quantity, String reasonCodeInput,
                                              String noteInput, int userId) throws SQLException {
        // Kiểm lý do: bắt buộc, không được là EXPIRED, phải thuộc DAMAGE_REASONS
        String reasonCode = reasonCodeInput == null ? null : reasonCodeInput.strip().toUpperCase();
        if (reasonCode == null || reasonCode.isEmpty()) {
            throw new IllegalArgumentException("Chọn lý do hủy");
        }
        if ("EXPIRED".equals(reasonCode)) {
            throw new IllegalArgumentException("Lô hết hạn hãy dùng chức năng \"Xuất hủy lô hết hạn\"");
        }
        boolean tasting = TASTING_REASONS.contains(reasonCode);     // 12/12 pha thử / mẫu thử
        if (!DAMAGE_REASONS.contains(reasonCode) && !tasting) {
            throw new IllegalArgumentException("Lý do chỉ được là Hỏng bao bì, Sản phẩm lỗi, Pha thử hoặc Mẫu thử");
        }
        // Kiểm số lượng: bắt buộc và >= 1
        if (quantity == null) {
            throw new IllegalArgumentException("Nhập số lượng hủy");
        }
        if (quantity < 1) {
            throw new IllegalArgumentException("Số lượng hủy phải từ 1 gói trở lên");
        }
        // Ghi chú bắt buộc khi hủy hỏng; pha thử / mẫu thử thì tùy chọn
        String note = tasting ? InventorySupport.note(noteInput, "Ghi chú", 500)
                : InventorySupport.requiredNote(noteInput, "Ghi chú", 500);
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                // khóa lô trước khi đọc tồn để 2 người không cùng hủy / bán vượt
                if (one(c, "SELECT lot_id FROM lots WHERE lot_id = ? FOR UPDATE", lotId) == null) {
                    throw new IllegalArgumentException("Không tìm thấy lô #" + lotId);
                }
                // Đọc tồn, giá nhập và cờ hết hạn của lô
                Map<String, Object> lot = one(c, """
                        SELECT s.lot_id, s.lot_code, s.expiry_date, s.unit_cost,
                               CAST(s.quantity_on_hand AS INT) AS qty,
                               s.expiry_date < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS expired
                        FROM v_lot_stock s
                        WHERE s.lot_id = ?
                        """, lotId);
                String lotCode = String.valueOf(lot.get("lotCode"));
                // Lô đã hết hạn -> phải dùng chức năng xuất hủy lô hết hạn
                if (Boolean.TRUE.equals(lot.get("expired"))) {
                    throw new IllegalStateException("Lô " + lotCode + " đã hết hạn. Hãy dùng chức năng "
                            + "\"Xuất hủy lô hết hạn\" để hủy toàn bộ tồn còn lại.");
                }
                // Kiểm còn tồn và số lượng hủy không vượt tồn
                int onHand = ((Number) lot.get("qty")).intValue();
                if (onHand <= 0) {
                    throw new IllegalStateException("Lô " + lotCode + " đã hết tồn, không còn gì để hủy");
                }
                if (quantity > onHand) {
                    throw new IllegalArgumentException("Số lượng hủy (" + quantity + ") vượt tồn hiện tại của lô "
                            + lotCode + " (" + onHand + " gói)");
                }
                // Lấy mã lý do; chưa có trong bảng thì báo chạy migration
                Map<String, Object> reason = one(c,
                        "SELECT disposal_reason_id, reason_name FROM disposal_reasons WHERE reason_code = ?", reasonCode);
                if (reason == null) {
                    throw new IllegalStateException("Chưa có lý do " + reasonCode
                            + " trong bảng disposal_reasons (hãy chạy file migration)");
                }
                // Tạo đầu phiếu xuất hủy
                Map<String, Object> disposal = one(c, """
                        INSERT INTO disposals (created_by, disposal_reason_id, note)
                        VALUES (?, ?, ?)
                        RETURNING disposal_id
                        """, userId, reason.get("disposalReasonId"), note);
                Object disposalId = disposal.get("disposalId");
                // Thêm 1 dòng phiếu cho lô
                exec(c, "INSERT INTO disposal_lines (disposal_id, lot_id, quantity) VALUES (?, ?, ?)",
                        disposalId, lotId, quantity);
                // Ghi sổ DISPOSAL (số âm)
                exec(c, """
                        INSERT INTO stock_movements (lot_id, movement_type, quantity_change, disposal_id, performed_by)
                        VALUES (?, 'DISPOSAL', ?, ?, ?)
                        """, lotId, -quantity, disposalId, userId);
                // Ghi nhật ký audit_logs: lô, số lượng, lý do, tồn trước khi hủy
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, CAST(? AS TEXT), 'disposals', ?,
                                jsonb_build_object('lotId', CAST(? AS BIGINT), 'lotCode', CAST(? AS TEXT),
                                                   'quantity', CAST(? AS INT), 'reasonCode', CAST(? AS TEXT),
                                                   'stockBefore', CAST(? AS INT), 'note', CAST(? AS TEXT)))
                        """, userId, tasting ? "DISPOSE_TASTING" : "DISPOSE_DAMAGED", disposalId, lotId, lotCode,
                        quantity, reasonCode, onHand, note);

                // Trả kết quả kèm tồn còn lại và giá trị lỗ = SL x giá nhập
                java.math.BigDecimal unitCost = (java.math.BigDecimal) lot.get("unitCost");
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("disposalId", disposalId);
                result.put("lotId", lotId);
                result.put("lotCode", lotCode);
                result.put("reasonName", reason.get("reasonName"));
                result.put("tasting", tasting);
                result.put("quantity", quantity);
                result.put("remaining", onHand - quantity);
                result.put("lossAmount", unitCost == null ? null : unitCost.multiply(java.math.BigDecimal.valueOf(quantity)));
                return result;
            });
        }
    }

    // ================================================================== Thông tin lô khi quét QR

    /**
     * Thông tin đầy đủ của lô theo mã (không phân biệt hoa thường) cho trang lo.html.
     * Controller tự bỏ bớt các cột nội bộ khi người xem chưa đăng nhập.
     */
    // Thông tin lô cho trang lo.html khi quét mã QR (chỉ lô của hóa đơn nhập đã xác nhận)
    public Map<String, Object> lotInfoByCode(String lotCode) throws SQLException {
        try (Connection connection = open()) {
            return one(connection, """
                    SELECT s.lot_id, s.lot_code, l.qr_url, pr.product_name, pr.qr_token, v.variant_name,
                           gr.region_name, pv.province_name, cv.variety_name, pm.process_name, rl.roast_name,
                           l.weight_g AS weight_g, g.grind_name,   -- 13/12: khối lượng nằm ở lô (cột biến thể đã xóa)
                           s.roast_date, s.expiry_date,
                           fr.grind_date, fr.is_whole_bean, fr.age_days, fr.freshness, fr.freshness_label, fr.next_change_date,
                           fr.sell_by_date,   -- 12/12 hạn bán
                           s.expiry_date - (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS days_left,
                           CAST(st.setting_value AS INT) AS near_expiry_days,
                           CASE WHEN s.expiry_date < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date THEN 'EXPIRED'
                                WHEN s.expiry_date <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date + CAST(st.setting_value AS INT) THEN 'NEAR_EXPIRY'
                                ELSE 'OK' END AS expiry_status,
                           s.quantity_on_hand, s.unit_cost, p.variant_code AS sku, s.variant_id AS package_id,
                           sp.supplier_name, pi.invoice_no AS purchase_invoice_no, pi.invoice_date AS purchase_invoice_date,
                           gr.altitude_min_m, gr.altitude_max_m,   -- 12/12 độ cao vùng trồng của biến thể
                           p.grind_size_id
                    FROM v_lot_stock s
                    JOIN lots l ON l.lot_id = s.lot_id
                    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                    JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                    LEFT JOIN suppliers sp ON sp.supplier_id = pi.supplier_id
                    JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                    JOIN grind_sizes g ON g.grind_size_id = p.grind_size_id
                    JOIN product_variants v ON v.variant_id = p.variant_id
                    JOIN products pr ON pr.product_id = v.product_id
                    LEFT JOIN growing_regions gr ON gr.region_id = v.region_id
                    LEFT JOIN provinces pv ON pv.province_id = gr.province_id
                    LEFT JOIN coffee_varieties cv ON cv.variety_id = v.variety_id
                    LEFT JOIN processing_methods pm ON pm.process_id = v.process_id
                    LEFT JOIN roast_levels rl ON rl.roast_level_id = v.roast_level_id
                    LEFT JOIN system_settings st ON st.setting_key = 'inventory.near_expiry_days'
                    LEFT JOIN v_lot_freshness fr ON fr.lot_id = s.lot_id   -- 12/12 độ tươi
                    WHERE upper(s.lot_code) = upper(?)
                      AND pi.status = 'CONFIRMED'   -- lô của phiếu nháp / đã hủy chưa phải hàng thật, không hiện cho khách
                    """, lotCode);
        }
    }

    /**
     * 12/12 Hộ chiếu lô (công khai): thành phần blend (13/12: của sản phẩm blend) + công thức pha.
     * Nguyên hạt: mọi cách pha, kèm cỡ xay nên dùng. Xay sẵn: cách pha hợp cỡ xay của túi (v_variant_brew). Gợi ý nổi bật lên đầu.
     */
    public Map<String, Object> lotPassport(int variantId, int grindSizeId, boolean wholeBean) throws SQLException {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        try (Connection connection = open()) {
            m.put("blend", list(connection, """
                    SELECT b.percent, gr.region_name, pv.province_name, cv.variety_name, pm.process_name, b.note
                    FROM product_blend_components b      -- 13/12 blend khai ở cấp sản phẩm (sản phẩm loại BLEND)
                    JOIN product_variants v ON v.product_id = b.product_id
                    LEFT JOIN growing_regions gr ON gr.region_id = b.region_id
                    LEFT JOIN provinces pv ON pv.province_id = gr.province_id
                    LEFT JOIN coffee_varieties cv ON cv.variety_id = b.variety_id
                    LEFT JOIN processing_methods pm ON pm.process_id = b.process_id
                    WHERE v.variant_id = ? ORDER BY b.component_no
                    """, variantId));
            m.put("brew", list(connection, """
                    SELECT vb.method_name, vb.coffee_water_ratio, vb.water_temp_c, vb.brew_time, vb.note,
                           vb.grind_hint, vb.is_featured, vb.taste_fit
                    FROM v_variant_brew vb          -- 12/12 cách pha suy từ cỡ xay, gợi ý nổi bật lên đầu
                    WHERE vb.variant_id = ?
                    -- 12/12 sau gợi ý nổi bật: hợp vị hạt (taste_fit) rồi mới đến cỡ xay khuyến nghị
                    ORDER BY vb.is_featured DESC,
                             CASE vb.taste_fit WHEN 'GREAT' THEN 0 WHEN 'GOOD' THEN 1 WHEN 'POOR' THEN 3 ELSE 2 END,
                             vb.fit = 'BEST' DESC, vb.brew_method_id
                    """, variantId));
        }
        return m;
    }

    /** UC114 danh sách phiếu xuất hủy + giá trị lỗ (SL hủy x giá nhập). Giữ hàm cũ (không lọc lý do). */
    // UC114 Danh sách phiếu xuất hủy (bản cũ không lọc lý do, giữ để code cũ vẫn chạy)
    public List<Map<String, Object>> disposals(LocalDate from, LocalDate to) throws SQLException {
        return disposals(from, to, null);
    }

    /** UC114 danh sách phiếu xuất hủy, lọc thêm theo mã lý do (EXPIRED / DAMAGED / DEFECTIVE...). */
    // UC114 Danh sách phiếu xuất hủy, lọc theo khoảng ngày và mã lý do
    public List<Map<String, Object>> disposals(LocalDate from, LocalDate to, String reasonCodeInput) throws SQLException {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("Từ ngày phải trước hoặc bằng đến ngày");
        }
        String reasonCode = reasonCodeInput == null || reasonCodeInput.isBlank() ? null : reasonCodeInput.strip().toUpperCase();
        try (Connection connection = open()) {
            // SQL: mỗi phiếu kèm lý do, người lập, giá trị lỗ (v_disposal_losses),
            // số lô và tổng số gói của phiếu
            return list(connection, """
                    SELECT d.disposal_id, d.disposed_at, r.reason_code, r.reason_name, d.note, d.created_by,
                           u.full_name AS created_by_name, lo.loss_amount,
                           (SELECT COUNT(*) FROM disposal_lines dl WHERE dl.disposal_id = d.disposal_id) AS line_count,
                           (SELECT SUM(dl.quantity) FROM disposal_lines dl WHERE dl.disposal_id = d.disposal_id) AS quantity
                    FROM disposals d
                    JOIN disposal_reasons r ON r.disposal_reason_id = d.disposal_reason_id
                    LEFT JOIN users u ON u.user_id = d.created_by
                    LEFT JOIN v_disposal_losses lo ON lo.disposal_id = d.disposal_id
                    WHERE (CAST(? AS DATE) IS NULL OR d.disposed_at >= CAST(? AS DATE))
                      AND (CAST(? AS DATE) IS NULL OR d.disposed_at < CAST(? AS DATE) + 1)
                      AND (CAST(? AS TEXT) IS NULL OR r.reason_code = ?)
                    ORDER BY d.disposed_at DESC
                    """, from, from, to, to, reasonCode, reasonCode);
        }
    }

    /** Các lô trong 1 phiếu xuất hủy (mở rộng dòng ở UC114). */
    // UC114 Các lô trong 1 phiếu xuất hủy, giá trị lỗ = SL x giá nhập
    public List<Map<String, Object>> disposalLines(long disposalId) throws SQLException {
        try (Connection connection = open()) {
            return list(connection, """
                    SELECT dl.disposal_line_id, l.lot_code, p.variant_code AS sku, l.expiry_date, dl.quantity, pil.unit_cost,
                           dl.quantity * pil.unit_cost AS loss_amount
                    FROM disposal_lines dl
                    JOIN lots l ON l.lot_id = dl.lot_id
                    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                    JOIN product_variants p ON p.variant_id = pil.variant_id   -- [3 lớp] thay bảng packages
                    WHERE dl.disposal_id = ?
                    ORDER BY l.lot_code
                    """, disposalId);
        }
    }

    // ================================================================== UC115, UC116

    /** UC115-B2: đặt ngưỡng tồn thấp cho 1 gói (>= 0). */
    // UC115-B2 Đặt ngưỡng tồn thấp cho 1 gói
    public boolean updateMinStock(int packageId, Integer weightG, Integer minStockLevel) throws SQLException {
        // Ngưỡng bắt buộc, không âm
        int level = InventorySupport.nonNegative(minStockLevel, "Ngưỡng tồn thấp");
        // [Tồn theo khối lượng] ngưỡng đặt riêng cho từng khối lượng (bảng variant_weight_min_stock, giống
        // ProductVariantDAO.setWeightMinStock của Minh): bằng mức tự động fn_default_min_stock thì xóa dòng
        // để quay về tự động; khác thì lưu mức chủ cửa hàng tự đặt.
        if (weightG == null || weightG <= 0) {
            throw new IllegalArgumentException("Thiếu khối lượng túi");
        }
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                if (one(c, "SELECT 1 AS found FROM product_variants WHERE variant_id = ?", packageId) == null) {
                    return false;
                }
                exec(c, "DELETE FROM variant_weight_min_stock WHERE variant_id = ? AND weight_g = ?", packageId, weightG);
                exec(c, """
                        INSERT INTO variant_weight_min_stock (variant_id, weight_g, min_stock_level)
                        SELECT ?, ?, ? WHERE ? <> fn_default_min_stock(?)
                        """, packageId, weightG, level, level, weightG);
                return true;
            });
        }
    }

    /** UC116-B1: số ngày cận hạn hiện tại + ai sửa lần cuối. */
    // UC116-B1 Số ngày cận hạn hiện tại và người sửa lần cuối
    public Map<String, Object> nearExpirySetting() throws SQLException {
        try (Connection connection = open()) {
            return one(connection, """
                    SELECT CAST(s.setting_value AS INT) AS near_expiry_days, s.updated_at, u.full_name AS updated_by_name,
                           -- [Chờ xuất hủy] số ngày trước hạn thì chuyển sang chờ xuất hủy (mặc định 3)
                           COALESCE((SELECT CAST(d.setting_value AS INT) FROM system_settings d
                                     WHERE d.setting_key = 'inventory.dispose_before_days'), 3) AS dispose_before_days
                    FROM system_settings s
                    LEFT JOIN users u ON u.user_id = s.updated_by
                    WHERE s.setting_key = 'inventory.near_expiry_days'
                    """);
        }
    }

    /** UC116-B2: cập nhật số ngày cận hạn (1..365). */
    // UC116-B2 Cập nhật số ngày cận hạn (1..365) trong system_settings
    public boolean updateNearExpiry(Integer days, int userId) throws SQLException {
        return updateNearExpiry(days, null, userId);
    }

    /** [Chờ xuất hủy] Cập nhật cả số ngày cận hạn và số ngày chuyển sang chờ xuất hủy (cận hạn phải lớn hơn). */
    public boolean updateNearExpiry(Integer days, Integer disposeDays, int userId) throws SQLException {
        if (days == null) {
            throw new IllegalArgumentException("Nhập số ngày cận hạn");
        }
        if (days <= 0 || days > 365) {
            throw new IllegalArgumentException("Số ngày cận hạn phải từ 1 đến 365");
        }
        if (disposeDays != null && (disposeDays < 0 || disposeDays > 60)) {
            throw new IllegalArgumentException("Số ngày chuyển sang xuất hủy phải từ 0 đến 60");
        }
        if (disposeDays != null && disposeDays >= days) {
            throw new IllegalArgumentException("Số ngày cận hạn phải lớn hơn số ngày chuyển sang xuất hủy");
        }
        try (Connection connection = open()) {
            if (disposeDays != null) {
                // [Chờ xuất hủy] chưa có dòng cấu hình thì thêm mới, có rồi thì sửa
                exec(connection, """
                        INSERT INTO system_settings (setting_key, setting_value, description, updated_by, updated_at)
                        VALUES ('inventory.dispose_before_days', CAST(CAST(? AS INT) AS TEXT),
                                'Số ngày trước hạn sử dụng thì chuyển lô sang chờ xuất hủy', ?, now())
                        ON CONFLICT (setting_key) DO UPDATE
                        SET setting_value = EXCLUDED.setting_value, updated_by = EXCLUDED.updated_by, updated_at = now()
                        """, disposeDays, userId);
            }
            return exec(connection, """
                    UPDATE system_settings
                    SET setting_value = CAST(CAST(? AS INT) AS TEXT),
                        updated_by = ?,
                        updated_at = now()
                    WHERE setting_key = 'inventory.near_expiry_days'
                      AND CAST(? AS INT) > 0
                    """, days, userId, days) == 1;
        }
    }
}
