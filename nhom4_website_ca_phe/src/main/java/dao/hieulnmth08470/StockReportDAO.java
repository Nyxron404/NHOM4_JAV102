package dao.hieulnmth08470;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static dao.hieulnmth08470.InventorySupport.exec;
import static dao.hieulnmth08470.InventorySupport.inTransaction;
import static dao.hieulnmth08470.InventorySupport.list;
import static dao.hieulnmth08470.InventorySupport.one;
import static dao.hieulnmth08470.InventorySupport.open;

/**
 * Báo cáo xuất – nhập – tồn theo kỳ, giá trị tồn kho và khai báo tồn đầu kỳ (Lê Nguyễn Minh Hiếu).
 * <p>Mọi con số tính thẳng từ sổ cái stock_movements: tồn cuối = tồn đầu + các biến động trong kỳ,
 * nên báo cáo luôn khớp với tồn hiện tại. Giá trị = số lượng x giá nhập của đúng lô (giá vốn đích danh).</p>
 */
// DAO báo cáo kho: UC-K09 xuất - nhập - tồn, UC-K06 giá trị tồn, UC-K08 tồn đầu kỳ
// [Giờ VN] mọi "hôm nay" trong SQL lớp này dùng (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date thay CURRENT_DATE
// (Supabase chạy giờ UTC: 0h-7h sáng VN, CURRENT_DATE còn là hôm qua -> lệch 1 ngày so với POS).
public class StockReportDAO {

    // Múi giờ Việt Nam để tính ngày cho đúng
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    /** Nhà cung cấp hệ thống dùng cho hóa đơn khai báo tồn đầu kỳ (tạo trong migration 2026-12-04). */
    // Mã NCC hệ thống dùng làm "nhà cung cấp" của hóa đơn tồn đầu kỳ
    public static final String OPENING_SUPPLIER = "TON-DAU-KY";

    // ================================================================== Xuất – nhập – tồn

    /**
     * Báo cáo xuất – nhập – tồn theo gói trong khoảng [from, to] (giờ Việt Nam).
     * Cột: tồn đầu, nhập mua, khai báo đầu kỳ, bán, khách trả, hàng lỗi giữ riêng (giữ - bỏ giữ),
     * xuất hủy, điều chỉnh kiểm kê, trả NCC, tồn cuối, giá trị tồn đầu / cuối.
     */
    // UC-K09 Báo cáo xuất - nhập - tồn theo gói trong khoảng ngày
    public Map<String, Object> ledger(LocalDate fromInput, LocalDate toInput, String keyword) throws SQLException {
        // Không chọn ngày: đến ngày = hôm nay, từ ngày = ngày 1 của tháng
        LocalDate to = toInput == null ? LocalDate.now(VIETNAM) : toInput;
        LocalDate from = fromInput == null ? to.withDayOfMonth(1) : fromInput;
        // Từ ngày phải trước hoặc bằng đến ngày
        if (from.isAfter(to)) {
            throw new IllegalArgumentException("Từ ngày phải trước hoặc bằng đến ngày");
        }
        // Từ khóa tìm theo SKU / tên, rỗng -> null
        String key = keyword == null || keyword.isBlank() ? null : keyword.strip();
        try (Connection connection = open()) {
            // SQL: b = mốc đầu kỳ / cuối kỳ đổi sang giờ Việt Nam,
            // m = mọi biến động kèm gói, giá nhập và cờ is_opening (lô từ hóa đơn tồn đầu kỳ),
            // agg = cộng theo từng gói bằng FILTER:
            //   tồn đầu = tổng biến động trước kỳ; tồn cuối = tổng biến động tới hết kỳ,
            //   các cột trong kỳ tách theo movement_type (IMPORT mua / khai báo, SALE, SALE_RETURN,
            //   DEFECT_HOLD + DEFECT_RELEASE, DISPOSAL, ADJUSTMENT, SUPPLIER_RETURN),
            //   giá trị = số lượng x giá nhập của đúng lô.
            // Chỉ hiện gói có tồn hoặc có phát sinh trong kỳ, lọc thêm theo từ khóa
            List<Map<String, Object>> rows = list(connection, """
                    WITH b AS (
                      SELECT (CAST(? AS DATE)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh')       AS t_from,
                             ((CAST(? AS DATE) + 1)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh') AS t_to
                    ), m AS (
                      SELECT pil.variant_id AS package_id, m.movement_type, m.quantity_change, pil.unit_cost, m.occurred_at,
                             (pi.input_method = 'OPENING') AS is_opening
                      FROM stock_movements m
                      JOIN lots l ON l.lot_id = m.lot_id
                      JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                      JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                    ), agg AS (
                      SELECT m.package_id,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at < b.t_from), 0) AS opening_qty,
                        COALESCE(SUM(m.quantity_change * m.unit_cost) FILTER (WHERE m.occurred_at < b.t_from), 0) AS opening_value,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'IMPORT' AND NOT m.is_opening), 0) AS purchased,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'IMPORT' AND m.is_opening), 0) AS declared,
                        COALESCE(-SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'SALE'), 0) AS sold,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'SALE_RETURN'), 0) AS customer_returned,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type IN ('DEFECT_HOLD', 'DEFECT_RELEASE')), 0) AS defect_net,
                        COALESCE(-SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'DISPOSAL'), 0) AS disposed,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'ADJUSTMENT'), 0) AS adjusted,
                        COALESCE(-SUM(m.quantity_change) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to
                                 AND m.movement_type = 'SUPPLIER_RETURN'), 0) AS supplier_returned,
                        COALESCE(SUM(m.quantity_change) FILTER (WHERE m.occurred_at < b.t_to), 0) AS closing_qty,
                        COALESCE(SUM(m.quantity_change * m.unit_cost) FILTER (WHERE m.occurred_at < b.t_to), 0) AS closing_value,
                        COUNT(*) FILTER (WHERE m.occurred_at >= b.t_from AND m.occurred_at < b.t_to) AS movement_count
                      FROM m CROSS JOIN b
                      GROUP BY m.package_id
                    )
                    SELECT p.variant_id AS package_id, p.variant_code AS sku, pr.product_name, v.variant_name, NULL::int AS weight_g, g.grind_name, agg.*   -- 13/12 cột product_variants.weight_g đã xóa
                    FROM agg
                    JOIN product_variants p ON p.variant_id = agg.package_id   -- [3 lớp] thay bảng packages (package_id = variant_id)
                    JOIN product_variants v ON v.variant_id = p.variant_id
                    JOIN products pr ON pr.product_id = v.product_id
                    JOIN grind_sizes g ON g.grind_size_id = p.grind_size_id
                    WHERE (agg.opening_qty <> 0 OR agg.closing_qty <> 0 OR agg.movement_count > 0)
                      AND (CAST(? AS TEXT) IS NULL
                           OR p.variant_code ILIKE '%' || ? || '%'
                           OR f_search_key(pr.product_name) LIKE '%' || f_search_key(?) || '%'
                           OR f_search_key(v.variant_name) LIKE '%' || f_search_key(?) || '%')
                    ORDER BY pr.product_name, v.variant_name
                    """, from, to, key, key, key, key);

            // Dòng Tổng cộng: cộng từng cột số lượng của mọi gói
            Map<String, Object> total = new LinkedHashMap<>();
            for (String column : List.of("openingQty", "purchased", "declared", "sold", "customerReturned",
                    "defectNet", "disposed", "adjusted", "supplierReturned", "closingQty")) {
                long sum = 0;
                for (Map<String, Object> row : rows) {
                    sum += ((Number) row.get(column)).longValue();
                }
                total.put(column, sum);
            }
            // Cộng 2 cột giá trị (kiểu tiền BigDecimal)
            for (String column : List.of("openingValue", "closingValue")) {
                BigDecimal sum = BigDecimal.ZERO;
                for (Map<String, Object> row : rows) {
                    sum = sum.add(new BigDecimal(String.valueOf(row.get(column))));
                }
                total.put(column, sum);
            }
            // Trả về kỳ báo cáo, các dòng và dòng tổng
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("from", from);
            result.put("to", to);
            result.put("rows", rows);
            result.put("total", total);
            return result;
        }
    }

    // ================================================================== Giá trị tồn kho

    /** Tổng tiền hàng đang nằm trong kho (SL tồn x giá nhập từng lô) + số túi đang giữ cho đơn chờ thanh toán. */
    // UC-K06 Tổng giá trị tồn kho + tổng số túi đang giữ cho đơn chờ
    public Map<String, Object> stockValue() throws SQLException {
        try (Connection connection = open()) {
            return one(connection, """
                    SELECT COALESCE(SUM(v.stock_value), 0) AS stock_value,
                           COALESCE(SUM(v.quantity_on_hand), 0) AS quantity_on_hand,
                           (SELECT COALESCE(SUM(f_lot_reserved(l.lot_id)), 0) FROM lots l) AS reserved_qty
                    FROM v_stock_value v
                    """);
        }
    }

    // ================================================================== Tồn đầu kỳ

    /** Lịch sử các lần khai báo tồn đầu kỳ. */
    // UC-K08 Lịch sử khai báo tồn đầu kỳ (hóa đơn nhập loại OPENING)
    public List<Map<String, Object>> openingList() throws SQLException {
        try (Connection connection = open()) {
            return list(connection, """
                    SELECT pi.purchase_invoice_id, pi.invoice_no, pi.confirmed_at, l.lot_id, l.lot_code,
                           p.variant_code AS sku, pil.quantity, pil.unit_cost, l.roast_date, l.expiry_date, l.sale_price,
                           u.full_name AS created_by_name
                    FROM purchase_invoices pi
                    JOIN purchase_invoice_lines pil ON pil.purchase_invoice_id = pi.purchase_invoice_id
                    JOIN lots l ON l.purchase_line_id = pil.purchase_line_id
                    JOIN product_variants p ON p.variant_id = pil.variant_id   -- [3 lớp] thay bảng packages
                    LEFT JOIN users u ON u.user_id = pi.created_by
                    WHERE pi.input_method = 'OPENING'
                    ORDER BY pi.confirmed_at DESC
                    """);
        }
    }

    /**
     * Khai báo hàng đang có sẵn trên kệ khi bắt đầu dùng hệ thống.
     * Tạo 1 hóa đơn nhập loại OPENING (NCC hệ thống TON-DAU-KY, đã xác nhận) + 1 lô + sổ IMPORT.
     * Báo cáo chi phí / dòng tiền bỏ qua loại OPENING nên không bị tính là tiền mua hàng.
     * @return purchaseInvoiceId, invoiceNo, lotId, lotCode, quantity
     */
    // UC-K08 Khai báo tồn đầu kỳ
    public Map<String, Object> declareOpening(int packageId, Integer quantity, BigDecimal unitCost,
                                              LocalDate roastDate, LocalDate expiryDate, BigDecimal salePrice,
                                              String lotCodeInput, int userId) throws SQLException {
        return declareOpening(packageId, quantity, unitCost, roastDate, expiryDate, salePrice, lotCodeInput, null, userId);
    }

    /** [Tồn theo khối lượng] khai báo tồn đầu kỳ kèm khối lượng túi của lô (lots.weight_g). */
    public Map<String, Object> declareOpening(int packageId, Integer quantity, BigDecimal unitCost,
                                              LocalDate roastDate, LocalDate expiryDate, BigDecimal salePrice,
                                              String lotCodeInput, Integer weightG, int userId) throws SQLException {
        if (weightG == null || weightG <= 0) {
            throw new IllegalArgumentException("Nhập khối lượng túi (gram, lớn hơn 0)");
        }
        // Kiểm dữ liệu nhập: SL >= 1, giá vốn >= 0, giá bán không âm
        if (quantity == null || quantity < 1) {
            throw new IllegalArgumentException("Số lượng tồn đầu kỳ phải từ 1 gói trở lên");
        }
        if (unitCost == null || unitCost.signum() < 0) {
            throw new IllegalArgumentException("Nhập giá vốn (giá nhập) mỗi gói, từ 0 trở lên");
        }
        if (salePrice != null && salePrice.signum() < 0) {
            throw new IllegalArgumentException("Giá bán không được âm");
        }
        // [Giá bán > giá vốn] có nhập giá bán thì phải cao hơn giá vốn (bán bằng / thấp hơn vốn là lỗ)
        if (salePrice != null && salePrice.compareTo(unitCost) <= 0) {
            throw new IllegalArgumentException("Giá bán phải cao hơn giá vốn (" + unitCost.toPlainString() + " đ)");
        }
        // Hạn sử dụng bắt buộc, ngày rang không được sau hạn
        if (expiryDate == null) {
            throw new IllegalArgumentException("Nhập hạn sử dụng");
        }
        if (roastDate != null && roastDate.isAfter(expiryDate)) {
            throw new IllegalArgumentException("Ngày rang phải trước hạn sử dụng");
        }
        // Mã lô không bắt buộc; có nhập thì viết hoa và chỉ gồm chữ không dấu, số, - _ .
        String lotCode = lotCodeInput == null || lotCodeInput.isBlank() ? null : lotCodeInput.strip().toUpperCase();
        if (lotCode != null && !lotCode.matches("^[A-Z0-9][A-Z0-9_.-]{0,39}$")) {
            throw new IllegalArgumentException("Mã lô chỉ gồm chữ không dấu, số và - _ . (tối đa 40 ký tự)");
        }
        try (Connection connection = open()) {
            // Toàn bộ chạy trong 1 giao dịch
            return inTransaction(connection, c -> {
                // [3 lớp] Biến thể phải tồn tại (packageId giờ là variant_id, bảng packages đã bỏ)
                Map<String, Object> pkg = one(c,
                        "SELECT variant_id, variant_code AS sku FROM product_variants WHERE variant_id = ?", packageId);
                if (pkg == null) {
                    throw new IllegalArgumentException("Không tìm thấy biến thể");
                }
                // Lấy NCC hệ thống TON-DAU-KY (tạo bởi file migration)
                Map<String, Object> supplier = one(c,
                        "SELECT supplier_id FROM suppliers WHERE supplier_code = ?", OPENING_SUPPLIER);
                if (supplier == null) {
                    throw new IllegalStateException("Chưa có NCC hệ thống TON-DAU-KY, hãy chạy file "
                            + "migration_2026_12_04_kho_nghiep_vu.sql");
                }
                // Số hóa đơn dạng TDK-yyMMdd-0001, số thứ tự tăng trong ngày
                String prefix = "TDK-" + LocalDate.now(VIETNAM).format(DateTimeFormatter.ofPattern("yyMMdd")) + "-";
                Map<String, Object> next = one(c, """
                        SELECT COALESCE(MAX(CAST(substring(invoice_no FROM '[0-9]+$') AS INT)), 0) + 1 AS seq
                        FROM purchase_invoices WHERE input_method = 'OPENING' AND invoice_no LIKE ? || '%'
                        """, prefix);
                String invoiceNo = prefix + String.format("%04d", ((Number) next.get("seq")).intValue());

                // Tạo hóa đơn nhập loại OPENING, trạng thái CONFIRMED luôn
                Object invoiceId = one(c, """
                        INSERT INTO purchase_invoices (supplier_id, invoice_no, invoice_date, input_method,
                                                       status, created_by, confirmed_at)
                        VALUES (?, ?, (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date, 'OPENING', 'CONFIRMED', ?, now())
                        RETURNING purchase_invoice_id
                        """, supplier.get("supplierId"), invoiceNo, userId).get("purchaseInvoiceId");
                // Tạo 1 dòng hóa đơn: gói, số lượng, giá vốn
                Object lineId = one(c, """
                        INSERT INTO purchase_invoice_lines (purchase_invoice_id, line_no, variant_id, quantity, unit_cost)
                        VALUES (?, 1, ?, ?, ?)
                        RETURNING purchase_line_id
                        """, invoiceId, packageId, quantity, unitCost).get("purchaseLineId");

                // Mã lô: dùng mã nhập tay, bỏ trống thì TDK-<mã hóa đơn>; trùng thì báo lỗi
                String code = lotCode != null ? lotCode : "TDK-" + invoiceId;
                if (one(c, "SELECT 1 AS found FROM lots WHERE upper(lot_code) = ?", code) != null) {
                    throw new IllegalArgumentException("Mã lô " + code + " đã tồn tại");
                }
                // [3 lớp] Giá bán chỉ nằm ở lô: nhập tay, bỏ trống thì lấy giá của lô mới nhất cùng biến thể
                // (view v_package_current_price đã bỏ). Lô không có giá thì POS không bán được.
                Map<String, Object> lot = one(c, """
                        INSERT INTO lots (purchase_line_id, lot_code, roast_date, expiry_date, weight_g, sale_price)
                        VALUES (?, ?, CAST(? AS DATE), ?, ?,   -- [Tồn theo khối lượng] khối lượng túi của lô
                                COALESCE(CAST(? AS NUMERIC),
                                         (SELECT x.sale_price FROM lots x
                                            JOIN purchase_invoice_lines xl ON xl.purchase_line_id = x.purchase_line_id
                                           WHERE xl.variant_id = ? AND x.weight_g = ? AND x.sale_price IS NOT NULL   -- [Tồn theo khối lượng] cùng cỡ túi
                                           ORDER BY x.lot_id DESC LIMIT 1)))
                        RETURNING lot_id, sale_price
                        """, lineId, code, roastDate, expiryDate, weightG, salePrice, packageId, weightG);
                Object lotId = lot.get("lotId");
                // [Giá bán > giá vốn] bỏ trống giá bán -> lấy giá lô gần nhất; giá đó cũng phải cao hơn giá vốn,
                // không thì hủy cả giao dịch và yêu cầu nhập giá bán
                if (lot.get("salePrice") != null
                        && new BigDecimal(lot.get("salePrice").toString()).compareTo(unitCost) <= 0) {
                    throw new IllegalArgumentException("Giá bán lấy từ lô gần nhất ("
                            + new BigDecimal(lot.get("salePrice").toString()).toPlainString()
                            + " đ) không cao hơn giá vốn, hãy nhập giá bán cao hơn giá vốn");
                }
                // Có giá bán -> ghi 1 dòng lịch sử giá lô
                if (lot.get("salePrice") != null) {
                    exec(c, """
                            INSERT INTO lot_price_histories (lot_id, sale_price, changed_by, note)
                            VALUES (?, ?, ?, 'Giá khai báo tồn đầu kỳ')
                            """, lotId, lot.get("salePrice"), userId);
                }
                // Ghi sổ kho IMPORT (số dương) để cộng tồn
                exec(c, """
                        INSERT INTO stock_movements (lot_id, movement_type, quantity_change, performed_by)
                        VALUES (?, 'IMPORT', ?, ?)
                        """, lotId, quantity, userId);
                // Ghi nhật ký audit_logs
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, 'DECLARE_OPENING_STOCK', 'purchase_invoices', ?,
                                jsonb_build_object('lotCode', CAST(? AS TEXT), 'sku', CAST(? AS TEXT),
                                                   'quantity', CAST(? AS INT), 'unitCost', CAST(? AS NUMERIC)))
                        """, userId, invoiceId, code, pkg.get("sku"), quantity, unitCost);

                // Trả thông tin để trang báo kết quả
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("purchaseInvoiceId", invoiceId);
                result.put("invoiceNo", invoiceNo);
                result.put("lotId", lotId);
                result.put("lotCode", code);
                result.put("sku", pkg.get("sku"));
                result.put("quantity", quantity);
                result.put("salePrice", lot.get("salePrice"));
                return result;
            });
        }
    }
}
