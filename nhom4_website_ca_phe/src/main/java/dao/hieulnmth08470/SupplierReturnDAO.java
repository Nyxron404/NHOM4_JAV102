package dao.hieulnmth08470;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dao.hieulnmth08470.InventorySupport.exec;
import static dao.hieulnmth08470.InventorySupport.inTransaction;
import static dao.hieulnmth08470.InventorySupport.list;
import static dao.hieulnmth08470.InventorySupport.one;
import static dao.hieulnmth08470.InventorySupport.open;

/**
 * Trả hàng cho nhà cung cấp (Lê Nguyễn Minh Hiếu) — bảng supplier_returns / supplier_return_lines.
 * <p>Hai nguồn hàng trả:</p>
 * <ul>
 *   <li>Lô đang có trong kho (giao sai, lỗi phát hiện khi mở thùng...): ghi sổ SUPPLIER_RETURN (số âm).</li>
 *   <li>Hàng lỗi khách trả đang giữ riêng (defect_status = HOLD): tồn đã bị DEFECT_HOLD trừ rồi nên
 *       KHÔNG ghi sổ lần 2, chỉ đổi defect_status sang RETURNED.</li>
 * </ul>
 * <p>Khác xuất hủy: tiền hàng trả do NCC chịu (hoàn tiền / cấn trừ), không tính vào lỗ.</p>
 */
// DAO trả hàng nhà cung cấp (UC-K01..UC-K05): bảng supplier_returns + supplier_return_lines
public class SupplierReturnDAO {

    // Múi giờ Việt Nam để sinh số phiếu theo ngày
    private static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");
    // Hai cách NCC thanh toán: hoàn tiền / cấn trừ vào lần mua sau
    public static final List<String> SETTLEMENTS = List.of("REFUNDED", "OFFSET");

    /** 1 dòng lô cần trả: lotId + số lượng. */
    // 1 dòng lô cần trả gửi lên từ form
    public record LotItem(long lotId, int quantity) {}

    // ================================================================== Dữ liệu cho form

    /** NCC có hàng còn trả được (đã nhập ít nhất 1 hóa đơn xác nhận), bỏ NCC hệ thống "Tồn đầu kỳ". */
    // UC-K01 Danh sách NCC trả hàng được
    public List<Map<String, Object>> suppliers() throws SQLException {
        try (Connection connection = open()) {
            // SQL: NCC đã có hóa đơn nhập CONFIRMED, bỏ NCC hệ thống TON-DAU-KY
            return list(connection, """
                    SELECT s.supplier_id, s.supplier_code, s.supplier_name
                    FROM suppliers s
                    WHERE s.supplier_code <> 'TON-DAU-KY'
                      AND EXISTS (SELECT 1 FROM purchase_invoices pi
                                  WHERE pi.supplier_id = s.supplier_id AND pi.status = 'CONFIRMED')
                    ORDER BY s.supplier_name
                    """);
        }
    }

    /**
     * Hàng của 1 NCC có thể trả:
     * lots = lô còn tồn (kèm số đang giữ cho đơn chờ thanh toán), defects = hàng lỗi khách trả đang HOLD.
     */
    // UC-K01, K02 Hàng của 1 NCC có thể trả
    public Map<String, Object> returnable(int supplierId) throws SQLException {
        try (Connection connection = open()) {
            Map<String, Object> result = new LinkedHashMap<>();
            // lots: lô còn tồn thuộc hóa đơn nhập đã xác nhận của NCC,
            // kèm số túi đơn chờ đang giữ (f_lot_reserved) để biết trả tối đa được bao nhiêu
            result.put("lots", list(connection, """
                    SELECT s.lot_id, s.lot_code, p.variant_code AS sku, s.roast_date, s.expiry_date, s.unit_cost,
                           CAST(s.quantity_on_hand AS INT) AS quantity_on_hand,
                           f_lot_reserved(s.lot_id) AS reserved_qty,
                           pi.invoice_no, pi.invoice_date
                    FROM v_lot_stock s
                    JOIN lots l ON l.lot_id = s.lot_id
                    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                    JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                    JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                    WHERE pi.supplier_id = ? AND pi.status = 'CONFIRMED' AND s.quantity_on_hand > 0
                    ORDER BY pi.invoice_date DESC, s.lot_code
                    """, supplierId));
            // defects: hàng lỗi khách trả đang HOLD (phiếu đổi/trả đã duyệt)
            // mà lô thuộc NCC này
            result.put("defects", list(connection, """
                    SELECT rl.return_line_id, rl.quantity, rl.defect_note, r.return_no,
                           l.lot_id, l.lot_code, p.variant_code AS sku, pil.unit_cost
                    FROM sales_return_lines rl
                    JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
                    JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                    JOIN lots l ON l.lot_id = a.lot_id
                    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                    JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                    JOIN product_variants p ON p.variant_id = pil.variant_id   -- [3 lớp] thay bảng packages
                    WHERE rl.defect_status = 'HOLD' AND pi.supplier_id = ?
                    ORDER BY r.return_no, l.lot_code
                    """, supplierId));
            return result;
        }
    }

    // ================================================================== Danh sách / chi tiết

    // UC-K03 Danh sách phiếu trả NCC, lọc theo khoảng ngày, NCC và trạng thái thanh toán
    public List<Map<String, Object>> search(LocalDate from, LocalDate to, Integer supplierId, String settlementInput)
            throws SQLException {
        // Từ ngày phải trước hoặc bằng đến ngày
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("Từ ngày phải trước hoặc bằng đến ngày");
        }
        // Trạng thái thanh toán viết hoa, rỗng = tất cả
        String settlement = settlementInput == null || settlementInput.isBlank()
                ? null : settlementInput.strip().toUpperCase();
        try (Connection connection = open()) {
            // SQL: dùng view v_supplier_return_values (số gói, tiền NCC phải hoàn),
            // kèm tên NCC, người lập, số dòng; mới nhất trước
            return list(connection, """
                    SELECT v.supplier_return_id, v.return_no, v.created_at, v.settlement, v.quantity, v.return_amount,
                           sr.reason, sr.settled_at, s.supplier_name, u.full_name AS created_by_name,
                           (SELECT COUNT(*) FROM supplier_return_lines x WHERE x.supplier_return_id = sr.supplier_return_id) AS line_count
                    FROM v_supplier_return_values v
                    JOIN supplier_returns sr ON sr.supplier_return_id = v.supplier_return_id
                    JOIN suppliers s ON s.supplier_id = sr.supplier_id
                    LEFT JOIN users u ON u.user_id = sr.created_by
                    WHERE (CAST(? AS DATE) IS NULL OR sr.created_at >= CAST(? AS DATE))
                      AND (CAST(? AS DATE) IS NULL OR sr.created_at < CAST(? AS DATE) + 1)
                      AND (CAST(? AS INT) IS NULL OR sr.supplier_id = CAST(? AS INT))
                      AND (CAST(? AS TEXT) IS NULL OR sr.settlement = ?)
                    ORDER BY sr.created_at DESC
                    """, from, from, to, to, supplierId, supplierId, settlement, settlement);
        }
    }

    // UC-K04 Các dòng của 1 phiếu: lô, SL, giá nhập, thành tiền, nguồn (trong kho / hàng lỗi khách trả)
    public List<Map<String, Object>> lines(long supplierReturnId) throws SQLException {
        try (Connection connection = open()) {
            return list(connection, """
                    SELECT x.supplier_return_line_id, l.lot_code, p.variant_code AS sku, l.expiry_date, x.quantity, x.unit_cost,
                           x.quantity * x.unit_cost AS amount,
                           (x.return_line_id IS NOT NULL) AS from_customer_return, r.return_no AS customer_return_no
                    FROM supplier_return_lines x
                    JOIN lots l ON l.lot_id = x.lot_id
                    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                    JOIN product_variants p ON p.variant_id = pil.variant_id   -- [3 lớp] thay bảng packages
                    LEFT JOIN sales_return_lines rl ON rl.return_line_id = x.return_line_id
                    LEFT JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id
                    WHERE x.supplier_return_id = ?
                    ORDER BY x.supplier_return_line_id
                    """, supplierReturnId);
        }
    }

    // ================================================================== Lập phiếu

    /**
     * Lập phiếu trả NCC và trừ kho ngay trong 1 giao dịch.
     * @param lots        lô trong kho cần trả (lotId, số lượng)
     * @param defectLines return_line_id của hàng lỗi khách trả đang HOLD (trả nguyên dòng)
     * @return supplierReturnId, returnNo, quantity, amount
     */
    // UC-K01, K02 Lập phiếu trả NCC và trừ kho trong 1 giao dịch
    public Map<String, Object> create(int supplierId, List<LotItem> lots, List<Long> defectLines,
                                      String reasonInput, int userId) throws SQLException {
        // Chuẩn hóa đầu vào: null -> danh sách rỗng, bỏ mã hàng lỗi trùng
        List<LotItem> lotItems = lots == null ? List.of() : lots;
        Set<Long> defects = defectLines == null ? Set.of() : new LinkedHashSet<>(defectLines);
        // Phải chọn ít nhất 1 lô hoặc 1 dòng hàng lỗi
        if (lotItems.isEmpty() && defects.isEmpty()) {
            throw new IllegalArgumentException("Chọn ít nhất một lô hoặc một dòng hàng lỗi để trả");
        }
        // Mỗi lô: SL >= 1 và không chọn trùng lô
        Set<Long> seenLots = new LinkedHashSet<>();
        for (LotItem item : lotItems) {
            if (item.quantity() < 1) {
                throw new IllegalArgumentException("Số lượng trả phải từ 1 gói trở lên");
            }
            if (!seenLots.add(item.lotId())) {
                throw new IllegalArgumentException("Một lô chỉ được chọn một lần trong phiếu");
            }
        }
        // Lý do bắt buộc, tối đa 500 ký tự
        String reason = InventorySupport.requiredNote(reasonInput, "Lý do trả hàng", 500);

        try (Connection connection = open()) {
            // Bắt đầu giao dịch: lỗi ở bất kỳ bước nào thì hoàn tác toàn bộ
            return inTransaction(connection, c -> {
                // NCC phải tồn tại và không phải NCC hệ thống
                Map<String, Object> supplier = one(c, """
                        SELECT supplier_id, supplier_name FROM suppliers
                        WHERE supplier_id = ? AND supplier_code <> 'TON-DAU-KY'
                        """, supplierId);
                if (supplier == null) {
                    throw new IllegalArgumentException("Không tìm thấy nhà cung cấp");
                }
                // Số phiếu dạng TNyyMMdd-0001: lấy số lớn nhất trong ngày + 1
                String prefix = "TN" + LocalDate.now(VIETNAM).format(DateTimeFormatter.ofPattern("yyMMdd")) + "-";
                Map<String, Object> next = one(c, """
                        SELECT COALESCE(MAX(CAST(substring(return_no FROM '[0-9]+$') AS INT)), 0) + 1 AS seq
                        FROM supplier_returns WHERE return_no LIKE ? || '%'
                        """, prefix);
                String returnNo = prefix + String.format("%04d", ((Number) next.get("seq")).intValue());
                // Tạo đầu phiếu (settlement mặc định WAITING)
                Object returnId = one(c, """
                        INSERT INTO supplier_returns (return_no, supplier_id, reason, created_by)
                        VALUES (?, ?, ?, ?)
                        RETURNING supplier_return_id
                        """, returnNo, supplierId, reason, userId).get("supplierReturnId");

                // Cộng dồn tổng gói, tổng tiền và danh sách dòng để trả về
                int totalQty = 0;
                BigDecimal totalAmount = BigDecimal.ZERO;
                List<Map<String, Object>> detail = new ArrayList<>();

                // 1) Lô đang trong kho: khóa lô, kiểm tồn khả dụng, ghi dòng + sổ SUPPLIER_RETURN
                for (LotItem item : lotItems) {
                    // Khóa lô (FOR UPDATE) để không ai bán / hủy cùng lúc
                    if (one(c, "SELECT lot_id FROM lots WHERE lot_id = ? FOR UPDATE", item.lotId()) == null) {
                        throw new IllegalArgumentException("Không tìm thấy lô #" + item.lotId());
                    }
                    // Đọc tồn, giá nhập, số đang giữ và NCC của lô
                    Map<String, Object> lot = one(c, """
                            SELECT s.lot_code, s.unit_cost, CAST(s.quantity_on_hand AS INT) AS qty,
                                   f_lot_reserved(s.lot_id) AS reserved, pi.supplier_id
                            FROM v_lot_stock s
                            JOIN lots l ON l.lot_id = s.lot_id
                            JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                            JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                            WHERE s.lot_id = ? AND pi.status = 'CONFIRMED'
                            """, item.lotId());
                    // Lô phải thuộc hóa đơn nhập của đúng NCC
                    if (lot == null || ((Number) lot.get("supplierId")).intValue() != supplierId) {
                        throw new IllegalArgumentException("Lô #" + item.lotId() + " không phải hàng nhập từ "
                                + supplier.get("supplierName"));
                    }
                    String lotCode = String.valueOf(lot.get("lotCode"));
                    int onHand = ((Number) lot.get("qty")).intValue();
                    int reserved = ((Number) lot.get("reserved")).intValue();
                    // Chỉ trả được phần tồn chưa bị đơn chờ giữ
                    if (item.quantity() > onHand - reserved) {
                        throw new IllegalArgumentException("Lô " + lotCode + " chỉ trả được tối đa "
                                + Math.max(onHand - reserved, 0) + " gói (tồn " + onHand
                                + (reserved > 0 ? ", đơn chờ thanh toán đang giữ " + reserved : "") + ")");
                    }
                    // Ghi 1 dòng phiếu, chụp giá nhập lúc trả
                    BigDecimal unitCost = (BigDecimal) lot.get("unitCost");
                    exec(c, """
                            INSERT INTO supplier_return_lines (supplier_return_id, lot_id, quantity, unit_cost)
                            VALUES (?, ?, ?, ?)
                            """, returnId, item.lotId(), item.quantity(), unitCost);
                    // Ghi sổ kho SUPPLIER_RETURN (số âm) để trừ tồn
                    exec(c, """
                            INSERT INTO stock_movements (lot_id, movement_type, quantity_change, supplier_return_id, performed_by)
                            VALUES (?, 'SUPPLIER_RETURN', ?, ?, ?)
                            """, item.lotId(), -item.quantity(), returnId, userId);
                    // Cộng dồn tổng
                    totalQty += item.quantity();
                    totalAmount = totalAmount.add(unitCost.multiply(BigDecimal.valueOf(item.quantity())));
                    detail.add(Map.of("lotCode", lotCode, "quantity", item.quantity()));
                }

                // 2) Hàng lỗi khách trả đang giữ: không ghi sổ (DEFECT_HOLD đã trừ), chỉ đổi trạng thái
                for (Long returnLineId : defects) {
                    // Khóa dòng hàng lỗi (FOR UPDATE OF rl) và đọc lô, giá nhập, NCC
                    Map<String, Object> line = one(c, """
                            SELECT rl.quantity, rl.defect_status, a.lot_id, l.lot_code, pil.unit_cost, pi.supplier_id
                            FROM sales_return_lines rl
                            JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
                            JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                            JOIN lots l ON l.lot_id = a.lot_id
                            JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                            JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                            WHERE rl.return_line_id = ?
                            FOR UPDATE OF rl
                            """, returnLineId);
                    // Không có dòng hàng lỗi -> lỗi
                    if (line == null) {
                        throw new IllegalArgumentException("Không tìm thấy dòng hàng lỗi #" + returnLineId);
                    }
                    // Dòng đã xử lý trước đó (hủy / bán lại / trả NCC) -> không trả nữa
                    if (!"HOLD".equals(line.get("defectStatus"))) {
                        throw new IllegalStateException("Hàng lỗi của lô " + line.get("lotCode")
                                + " đã được xử lý (hủy / bán lại / trả NCC) trước đó");
                    }
                    // Lô của hàng lỗi phải thuộc đúng NCC
                    if (((Number) line.get("supplierId")).intValue() != supplierId) {
                        throw new IllegalArgumentException("Hàng lỗi của lô " + line.get("lotCode")
                                + " không phải hàng nhập từ " + supplier.get("supplierName"));
                    }
                    // Trả nguyên dòng: số lượng = số lượng khách trả
                    int quantity = ((Number) line.get("quantity")).intValue();
                    BigDecimal unitCost = (BigDecimal) line.get("unitCost");
                    // Ghi 1 dòng phiếu có return_line_id (không ghi sổ kho vì DEFECT_HOLD đã trừ tồn)
                    exec(c, """
                            INSERT INTO supplier_return_lines (supplier_return_id, lot_id, quantity, unit_cost, return_line_id)
                            VALUES (?, ?, ?, ?, ?)
                            """, returnId, line.get("lotId"), quantity, unitCost, returnLineId);
                    // Đổi trạng thái hàng lỗi HOLD -> RETURNED, lưu người xử lý
                    exec(c, """
                            UPDATE sales_return_lines
                            SET defect_status = 'RETURNED', resolved_by = ?, resolved_at = now()
                            WHERE return_line_id = ? AND defect_status = 'HOLD'
                            """, userId, returnLineId);
                    // Cộng dồn tổng
                    totalQty += quantity;
                    totalAmount = totalAmount.add(unitCost.multiply(BigDecimal.valueOf(quantity)));
                    detail.add(Map.of("lotCode", String.valueOf(line.get("lotCode")), "quantity", quantity,
                            "returnLineId", returnLineId));
                }

                // Ghi nhật ký audit_logs: số phiếu, NCC, tổng gói, tổng tiền, lý do
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, 'CREATE_SUPPLIER_RETURN', 'supplier_returns', ?,
                                jsonb_build_object('returnNo', CAST(? AS TEXT), 'supplierId', CAST(? AS INT),
                                                   'quantity', CAST(? AS INT), 'amount', CAST(? AS NUMERIC),
                                                   'reason', CAST(? AS TEXT)))
                        """, userId, returnId, returnNo, supplierId, totalQty, totalAmount, reason);

                // Trả kết quả cho controller
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("supplierReturnId", returnId);
                result.put("returnNo", returnNo);
                result.put("supplierName", supplier.get("supplierName"));
                result.put("quantity", totalQty);
                result.put("amount", totalAmount);
                result.put("lines", detail);
                return result;
            });
        }
    }

    /** NCC đã hoàn tiền (REFUNDED) hoặc đã cấn trừ vào lần mua sau (OFFSET). Chỉ ghi nhận 1 lần. */
    // UC-K05 Ghi nhận NCC đã hoàn tiền / cấn trừ
    public boolean settle(long supplierReturnId, String settlementInput, int userId) throws SQLException {
        String settlement = settlementInput == null ? null : settlementInput.strip().toUpperCase();
        // Chỉ nhận REFUNDED hoặc OFFSET
        if (!SETTLEMENTS.contains(settlement)) {
            throw new IllegalArgumentException("Chọn NCC đã hoàn tiền hoặc đã cấn trừ");
        }
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                // Khóa phiếu (FOR UPDATE) rồi kiểm tra
                Map<String, Object> row = one(c, """
                        SELECT settlement FROM supplier_returns WHERE supplier_return_id = ? FOR UPDATE
                        """, supplierReturnId);
                // Không có phiếu -> lỗi
                if (row == null) {
                    throw new IllegalArgumentException("Không tìm thấy phiếu trả NCC");
                }
                // Phiếu đã ghi nhận rồi -> không cho ghi lần 2
                if (!"WAITING".equals(row.get("settlement"))) {
                    throw new IllegalStateException("Phiếu này đã ghi nhận thanh toán trước đó");
                }
                // Cập nhật trạng thái thanh toán, người và thời điểm ghi nhận
                exec(c, """
                        UPDATE supplier_returns
                        SET settlement = ?, settled_by = ?, settled_at = now()
                        WHERE supplier_return_id = ?
                        """, settlement, userId, supplierReturnId);
                // Ghi nhật ký audit_logs
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, 'SETTLE_SUPPLIER_RETURN', 'supplier_returns', ?,
                                jsonb_build_object('settlement', CAST(? AS TEXT)))
                        """, userId, supplierReturnId, settlement);
                return true;
            });
        }
    }
}
