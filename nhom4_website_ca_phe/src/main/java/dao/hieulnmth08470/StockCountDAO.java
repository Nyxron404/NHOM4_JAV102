package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import static dao.hieulnmth08470.InventorySupport.exec;
import static dao.hieulnmth08470.InventorySupport.inTransaction;
import static dao.hieulnmth08470.InventorySupport.list;
import static dao.hieulnmth08470.InventorySupport.one;
import static dao.hieulnmth08470.InventorySupport.open;

/**
 * Phiếu kiểm kê và phiếu điều chỉnh tồn theo lô — UC117..UC124 (Lê Nguyễn Minh Hiếu).
 * <p>Luồng: tạo phiếu nháp (DRAFT) → nhập SL thực tế → gửi báo cáo (PENDING)
 * → chủ cửa hàng xác nhận (APPROVED, ghi sổ ADJUSTMENT) hoặc từ chối (REJECTED).
 * Phiếu điều chỉnh 1 lô (UC124) tạo thẳng ở PENDING và duyệt bằng cùng UC122/UC123.</p>
 */
// DAO phiếu kiểm kê / điều chỉnh: bảng stock_counts (đầu phiếu) + stock_count_lines (từng lô)
public class StockCountDAO {

    // ================================================================== UC117

    /** UC117-B1: các lô sẽ được kiểm (packageId = null -> tất cả lô còn tồn). */
    // UC117-B1 Xem trước các lô sẽ kiểm
    public List<Map<String, Object>> lotsToCount(Integer packageId) throws SQLException {
        try (Connection connection = open()) {
            // SQL: lấy các lô có tồn khác 0 từ v_lot_stock,
            // nếu có chọn gói thì chỉ lấy lô của gói đó; sắp theo SKU rồi hạn dùng
            return list(connection, """
                    SELECT s.lot_id, s.lot_code, p.variant_code AS sku, s.expiry_date, s.quantity_on_hand
                    FROM v_lot_stock s
                    JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                    WHERE s.quantity_on_hand <> 0
                      AND (CAST(? AS INT) IS NULL OR s.variant_id = CAST(? AS INT))   -- [3 lớp] lọc theo biến thể
                    ORDER BY p.variant_code, s.expiry_date
                    """, packageId, packageId);
        }
    }

    /**
     * UC117-B2: tạo phiếu kiểm kê nháp và chụp tồn hệ thống của từng lô;
     * SL thực tế mặc định bằng SL hệ thống để chỉ phải sửa dòng lệch.
     * @return mã phiếu vừa tạo
     */
    // UC117-B2 Tạo phiếu kiểm kê nháp
    public long createCount(Integer packageId, String noteInput, int userId) throws SQLException {
        // Ghi chú không bắt buộc, tối đa 500 ký tự
        String note = InventorySupport.note(noteInput, "Ghi chú", 500);
        try (Connection connection = open()) {
            // Tạo đầu phiếu và các dòng trong cùng 1 giao dịch
            return inTransaction(connection, c -> {
                // Kiểm trước: CTE INSERT luôn chạy nên không kiểm thì sẽ sinh phiếu rỗng
                Map<String, Object> any = one(c, """
                        SELECT 1 AS found FROM v_lot_stock s
                        WHERE s.quantity_on_hand <> 0
                          AND (CAST(? AS INT) IS NULL OR s.variant_id = CAST(? AS INT))   -- [3 lớp] lọc theo biến thể
                        LIMIT 1
                        """, packageId, packageId);
                // Không có lô nào để kiểm -> báo lỗi, không tạo phiếu rỗng
                if (any == null) {
                    throw new IllegalStateException("Không có lô nào còn tồn (hoặc đang âm) để kiểm kê");
                }
                // SQL 1 câu: CTE c tạo đầu phiếu (COUNT, DRAFT) và trả mã phiếu,
                // sau đó thêm 1 dòng cho mỗi lô: system_qty = tồn lúc tạo phiếu,
                // counted_qty mặc định = tồn (âm thì 0) để người đếm chỉ sửa dòng lệch
                List<Map<String, Object>> rows = list(c, """
                        WITH c AS (
                          INSERT INTO stock_counts (count_type, status, created_by, note)
                          VALUES ('COUNT', 'DRAFT', ?, ?)
                          RETURNING stock_count_id
                        )
                        INSERT INTO stock_count_lines (stock_count_id, lot_id, system_qty, counted_qty)
                        SELECT c.stock_count_id, s.lot_id, s.quantity_on_hand, GREATEST(s.quantity_on_hand, 0)
                        FROM c, v_lot_stock s
                        JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                        WHERE s.quantity_on_hand <> 0
                          AND (CAST(? AS INT) IS NULL OR s.variant_id = CAST(? AS INT))   -- [3 lớp] lọc theo biến thể
                        RETURNING stock_count_id, count_line_id
                        """, userId, note, packageId, packageId);
                // Trả mã phiếu vừa tạo
                return ((Number) rows.get(0).get("stockCountId")).longValue();
            });
        }
    }

    // ================================================================== UC118

    /** Một dòng SL thực tế người dùng nhập. */
    // 1 dòng số lượng thực tế gửi lên từ form: mã dòng, số đếm, ghi chú
    public record CountedLine(long countLineId, Integer countedQty, String note, String reason) {}

    /**
     * [Kiểm kê] Lý do thiếu cố định: mã gửi từ ô chọn -> nhãn lưu ở đầu ghi chú dòng ("Hỏng – rách bao").
     * Hàng đã được NCC kiểm đếm nên kiểm kê thường chỉ THIẾU; mọi dòng thiếu bắt buộc có 1 lý do.
     */
    // [Lý do thiếu - mở rộng] thêm các lý do sát thực tế quán; giữ nguyên 4 nhãn cũ để phiếu cũ vẫn hợp lệ.
    // Thứ tự = thứ tự hiện trong ô chọn. Không nhãn nào là phần đầu của nhãn khác (JS tách nhãn theo startsWith).
    public static final Map<String, String> SHORTAGE_REASONS;
    static {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("RACH_BAO", "Rách / xì bao bì");
        m.put("AM_MOC", "Ẩm mốc / biến chất");
        m.put("HONG", "Hỏng");
        m.put("HAO_HUT", "Hao hụt");
        m.put("PHA_MAU", "Pha mẫu / thử nếm");
        m.put("NOI_BO", "Dùng nội bộ");
        m.put("TANG", "Tặng / khuyến mãi chưa ghi");
        m.put("BAN_SOT", "Bán chưa ghi hóa đơn");
        m.put("MAT", "Mất");
        m.put("DEM_NHAM", "Đếm nhầm trước đó");
        m.put("KHAC", "Khác");   // bắt buộc ghi chú thêm
        SHORTAGE_REASONS = java.util.Collections.unmodifiableMap(m);
    }

    /** Biểu thức kiểm tra ghi chú dòng thiếu bắt đầu bằng 1 nhãn lý do (dùng trong submit + trigger DB). */
    static final String SHORTAGE_REGEX = "^(" + String.join("|", SHORTAGE_REASONS.values()) + ")";

    /**
     * UC118-B2: lưu SL thực tế cho các dòng của phiếu (chỉ khi phiếu còn nháp), một giao dịch.
     * @return số dòng đã lưu
     */
    // UC118-B2 Lưu số lượng đếm thực tế
    public int saveCounted(long stockCountId, List<CountedLine> lines) throws SQLException {
        // Không có dòng nào -> lỗi
        if (lines == null || lines.isEmpty()) {
            throw new IllegalArgumentException("Không có dòng nào để lưu");
        }
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                // Khóa phiếu và kiểm tra phiếu còn nháp
                requireStatus(c, stockCountId, "DRAFT", "Chỉ sửa được phiếu đang ở trạng thái nháp");
                int saved = 0;
                for (CountedLine line : lines) {
                    // Số đếm bắt buộc, không âm
                    int counted = InventorySupport.nonNegative(line.countedQty(), "Số lượng thực tế");
                    String note = InventorySupport.note(line.note(), "Ghi chú dòng", 400);
                    // [Kiểm kê] Đọc SL hệ thống (chốt lúc tạo phiếu) của dòng để so số đếm
                    Map<String, Object> sys = one(c, """
                            SELECT cl.system_qty, l.lot_code
                            FROM stock_count_lines cl JOIN lots l ON l.lot_id = cl.lot_id
                            WHERE cl.count_line_id = ? AND cl.stock_count_id = ?
                            """, line.countLineId(), stockCountId);
                    if (sys == null) {
                        throw new IllegalArgumentException("Dòng kiểm kê không thuộc phiếu này");
                    }
                    int systemQty = ((Number) sys.get("systemQty")).intValue();
                    // [Kiểm kê] Không được đếm vượt tồn sổ sách (hàng NCC đã kiểm đếm trước khi giao)
                    if (counted > systemQty) {
                        throw new IllegalArgumentException("Lô " + sys.get("lotCode") + ": số đếm " + counted
                                + " vượt tồn sổ sách " + systemQty
                                + ". Thừa hàng thì chủ cửa hàng dùng Điều chỉnh lô (tăng) kèm lý do.");
                    }
                    // [Kiểm kê] Thiếu hàng -> bắt buộc chọn lý do; lưu nhãn lý do ở đầu ghi chú
                    if (counted < systemQty) {
                        String label = line.reason() == null ? null : SHORTAGE_REASONS.get(line.reason().strip());
                        if (label == null) {
                            throw new IllegalArgumentException("Lô " + sys.get("lotCode")
                                    + ": thiếu " + (systemQty - counted) + " gói, hãy chọn lý do thiếu");
                        }
                        // [Lý do thiếu - mở rộng] chọn "Khác" thì bắt buộc ghi rõ lý do
                        if ("KHAC".equals(line.reason().strip()) && note == null) {
                            throw new IllegalArgumentException("Lô " + sys.get("lotCode")
                                    + ": chọn lý do \"Khác\" thì phải ghi chú rõ lý do");
                        }
                        note = note == null ? label : label + " – " + note;
                    }
                    // SQL: cập nhật số đếm + ghi chú của 1 dòng,
                    // chỉ khi dòng thuộc đúng phiếu và phiếu vẫn đang DRAFT
                    saved += exec(c, """
                            UPDATE stock_count_lines cl
                            SET counted_qty = ?,
                                note = ?
                            FROM stock_counts c
                            WHERE cl.count_line_id = ?
                              AND cl.stock_count_id = ?
                              AND c.stock_count_id = cl.stock_count_id
                              AND c.status = 'DRAFT'
                            """, counted, note, line.countLineId(), stockCountId);
                }
                // Trả số dòng đã lưu
                return saved;
            });
        }
    }

    // ================================================================== UC119

    /**
     * UC119: gửi báo cáo chênh lệch — chuyển phiếu DRAFT sang PENDING (chờ chủ cửa hàng duyệt)
     * và ghi audit_logs số dòng lệch, tổng SL lệch.
     */
    // UC119 Gửi báo cáo chênh lệch
    public Map<String, Object> submit(long stockCountId, int userId) throws SQLException {
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                // [Kiểm kê] Chặn gửi nếu còn dòng vượt sổ sách hoặc dòng thiếu chưa có lý do
                // (phòng phiếu lưu trước khi có quy tắc mới, hoặc gọi thẳng API)
                Map<String, Object> bad = one(c, """
                        SELECT COUNT(*) FILTER (WHERE counted_qty > system_qty) AS over_lines,
                               COUNT(*) FILTER (WHERE counted_qty < system_qty
                                   AND NOT (COALESCE(note, '') ~ ?)) AS no_reason_lines   -- [Lý do thiếu - mở rộng]
                        FROM stock_count_lines WHERE stock_count_id = ?
                        """, SHORTAGE_REGEX, stockCountId);
                if (((Number) bad.get("overLines")).intValue() > 0) {
                    throw new IllegalArgumentException("Có dòng số đếm vượt tồn sổ sách, hãy sửa lại trước khi gửi");
                }
                if (((Number) bad.get("noReasonLines")).intValue() > 0) {
                    throw new IllegalArgumentException("Có dòng thiếu hàng chưa chọn lý do, hãy chọn lý do rồi Lưu nháp");
                }
                // Tính số dòng lệch và tổng số lượng lệch của phiếu
                Map<String, Object> diff = one(c, """
                        SELECT COUNT(*) FILTER (WHERE counted_qty <> system_qty) AS diff_lines,
                               COALESCE(SUM(counted_qty - system_qty), 0) AS diff_qty
                        FROM stock_count_lines
                        WHERE stock_count_id = ?
                        """, stockCountId);
                // Chuyển phiếu DRAFT -> PENDING (chờ chủ cửa hàng duyệt)
                int changed = exec(c, """
                        UPDATE stock_counts
                        SET status = 'PENDING'
                        WHERE stock_count_id = ? AND status = 'DRAFT'
                        """, stockCountId);
                // Không đổi được dòng nào nghĩa là phiếu đã không còn nháp
                if (changed != 1) {
                    throw new IllegalStateException("Phiếu không còn ở trạng thái nháp");
                }
                // Ghi nhật ký audit_logs kèm số dòng lệch, tổng lệch
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        SELECT ?, 'SUBMIT_STOCK_COUNT', 'stock_counts', ?,
                               jsonb_build_object('diff_lines', COUNT(*) FILTER (WHERE counted_qty <> system_qty),
                                                  'diff_qty', COALESCE(SUM(counted_qty - system_qty), 0))
                        FROM stock_count_lines
                        WHERE stock_count_id = ?
                        """, userId, stockCountId, stockCountId);
                return diff;
            });
        }
    }

    // ================================================================== UC120, UC121

    /** UC120 danh sách phiếu (lọc trạng thái, loại phiếu). */
    // UC120 Danh sách phiếu kiểm kê
    public List<Map<String, Object>> search(String statusInput, String typeInput) throws SQLException {
        // Trạng thái và loại phiếu lọc phải nằm trong danh sách cho phép
        String status = upper(statusInput, List.of("DRAFT", "PENDING", "APPROVED", "REJECTED"), "Trạng thái phiếu");
        String type = upper(typeInput, List.of("COUNT", "ADJUSTMENT"), "Loại phiếu");
        try (Connection connection = open()) {
            // SQL: mỗi phiếu kèm người tạo, người duyệt, số dòng,
            // số dòng lệch và tổng lệch (GROUP BY theo phiếu), mới nhất trước
            return InventorySupport.list(connection, """
                    SELECT c.stock_count_id, c.count_type, c.status, c.created_at, c.created_by,
                           u.full_name AS created_by_name, c.reviewed_at, rv.full_name AS reviewed_by_name, c.note,
                           COUNT(cl.count_line_id) AS line_count,
                           COUNT(cl.count_line_id) FILTER (WHERE cl.counted_qty <> cl.system_qty) AS diff_line_count,
                           COALESCE(SUM(cl.counted_qty - cl.system_qty), 0) AS diff_qty
                    FROM stock_counts c
                    JOIN users u ON u.user_id = c.created_by
                    LEFT JOIN users rv ON rv.user_id = c.reviewed_by
                    LEFT JOIN stock_count_lines cl ON cl.stock_count_id = c.stock_count_id
                    WHERE (CAST(? AS TEXT) IS NULL OR c.status = ?)
                      AND (CAST(? AS TEXT) IS NULL OR c.count_type = ?)
                    GROUP BY c.stock_count_id, u.full_name, rv.full_name
                    ORDER BY c.created_at DESC
                    """, status, status, type, type);
        }
    }

    /** UC121 chi tiết phiếu: đầu phiếu + các dòng (chênh lệch SL và giá trị theo giá nhập). */
    // UC121 Chi tiết phiếu
    public Map<String, Object> detail(long stockCountId) throws SQLException {
        try (Connection connection = open()) {
            // Đầu phiếu + lý do từ chối (lấy từ audit_logs lần REJECT gần nhất)
            Map<String, Object> head = one(connection, """
                    SELECT c.stock_count_id, c.count_type, c.status, c.created_at, c.created_by, c.reviewed_at, c.note,
                           cu.full_name AS created_by_name, rv.full_name AS reviewed_by_name,
                           (SELECT a.detail ->> 'reason' FROM audit_logs a
                             WHERE a.entity_type = 'stock_counts' AND a.entity_id = c.stock_count_id
                               AND a.action = 'REJECT_STOCK_COUNT'
                             ORDER BY a.created_at DESC LIMIT 1) AS reject_reason
                    FROM stock_counts c
                    JOIN users cu ON cu.user_id = c.created_by
                    LEFT JOIN users rv ON rv.user_id = c.reviewed_by
                    WHERE c.stock_count_id = ?
                    """, stockCountId);
            // Không có phiếu -> null (controller trả 404)
            if (head == null) {
                return null;
            }
            // Các dòng của phiếu: SL hệ thống, SL đếm, chênh lệch,
            // giá trị chênh lệch = lệch x giá nhập của lô, và tồn hiện tại để so sánh
            head.put("lines", InventorySupport.list(connection, """
                    SELECT cl.count_line_id, cl.lot_id, s.lot_code, p.variant_code AS sku, s.expiry_date,
                           cl.system_qty, cl.counted_qty,
                           cl.counted_qty - cl.system_qty AS diff_qty,
                           (cl.counted_qty - cl.system_qty) * s.unit_cost AS diff_value,
                           s.unit_cost, s.quantity_on_hand AS current_qty,
                           cl.note
                    FROM stock_count_lines cl
                    JOIN v_lot_stock s ON s.lot_id = cl.lot_id
                    JOIN product_variants p ON p.variant_id = s.variant_id   -- [3 lớp] thay bảng packages
                    WHERE cl.stock_count_id = ?
                    ORDER BY p.variant_code, s.expiry_date
                    """, stockCountId));
            return head;
        }
    }

    // ================================================================== UC122, UC123

    /**
     * UC122 xác nhận điều chỉnh: khóa phiếu PENDING, ghi sổ ADJUSTMENT theo chênh lệch từng lô,
     * chuyển APPROVED và ghi nhật ký — tất cả trong 1 giao dịch.
     * @return số dòng sổ cái đã ghi
     */
    // UC122 Duyệt phiếu (chỉ chủ cửa hàng)
    public int approve(long stockCountId, int userId) throws SQLException {
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                // Khóa phiếu FOR UPDATE và kiểm tra đang chờ duyệt
                requireStatus(c, stockCountId, "PENDING", "Phiếu không ở trạng thái chờ duyệt");   // B1 FOR UPDATE
                // Ghi sổ kho: mỗi dòng lệch -> 1 biến động ADJUSTMENT = SL đếm - SL hệ thống,
                // dòng không lệch thì không ghi
                int movements = exec(c, """
                        INSERT INTO stock_movements (lot_id, movement_type, quantity_change, stock_count_id, performed_by)
                        SELECT cl.lot_id, 'ADJUSTMENT', cl.counted_qty - cl.system_qty, cl.stock_count_id, ?
                        FROM stock_count_lines cl
                        WHERE cl.stock_count_id = ? AND cl.counted_qty <> cl.system_qty
                        ORDER BY cl.lot_id
                        """, userId, stockCountId);
                // Chuyển phiếu sang APPROVED, lưu người duyệt và thời điểm
                exec(c, """
                        UPDATE stock_counts
                        SET status = 'APPROVED', reviewed_by = ?, reviewed_at = now()
                        WHERE stock_count_id = ? AND status = 'PENDING'
                        """, userId, stockCountId);
                // Ghi nhật ký duyệt
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id)
                        VALUES (?, 'APPROVE_STOCK_COUNT', 'stock_counts', ?)
                        """, userId, stockCountId);
                // Trả số biến động đã ghi
                return movements;
            });
        }
    }

    /** UC123 từ chối điều chỉnh (bắt buộc nhập lý do, lưu vào audit_logs). */
    // UC123 Từ chối phiếu (chỉ chủ cửa hàng), lý do bắt buộc
    public void reject(long stockCountId, String reasonInput, int userId) throws SQLException {
        String reason = InventorySupport.requiredNote(reasonInput, "Lý do từ chối", 500);
        try (Connection connection = open()) {
            inTransaction(connection, c -> {
                // Chuyển PENDING -> REJECTED; không đổi được thì phiếu không còn chờ duyệt
                int changed = exec(c, """
                        UPDATE stock_counts
                        SET status = 'REJECTED', reviewed_by = ?, reviewed_at = now()
                        WHERE stock_count_id = ? AND status = 'PENDING'
                        """, userId, stockCountId);
                if (changed != 1) {
                    throw new IllegalStateException("Phiếu không ở trạng thái chờ duyệt");
                }
                // Lý do từ chối lưu trong audit_logs (detail.reason)
                exec(c, """
                        INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail)
                        VALUES (?, 'REJECT_STOCK_COUNT', 'stock_counts', ?, jsonb_build_object('reason', CAST(? AS TEXT)))
                        """, userId, stockCountId, reason);
                return null;
            });
        }
    }

    // ================================================================== UC124

    /**
     * UC124 điều chỉnh tồn theo lô: tạo phiếu ADJUSTMENT 1 dòng ở trạng thái chờ duyệt.
     * Chỉ tạo khi SL mới khác tồn hiện tại; lý do bắt buộc.
     * @return mã phiếu
     */
    // UC124 Điều chỉnh tồn 1 lô: tạo phiếu ADJUSTMENT 1 dòng, chờ duyệt
    public long requestAdjustment(long lotId, Integer newQtyInput, String reasonInput, int userId,
            boolean manager) throws SQLException {
        // Số lượng mới bắt buộc, không âm
        int newQty = InventorySupport.nonNegative(newQtyInput, "Số lượng mới");
        // Lý do bắt buộc
        String reason = InventorySupport.requiredNote(reasonInput, "Lý do điều chỉnh", 500);
        try (Connection connection = open()) {
            return inTransaction(connection, c -> {
                // Đọc tồn hiện tại của lô
                Map<String, Object> lot = one(c, """
                        SELECT s.lot_id, s.lot_code, s.expiry_date, s.quantity_on_hand
                        FROM v_lot_stock s
                        WHERE s.lot_id = ?
                        """, lotId);
                if (lot == null) {
                    throw new IllegalArgumentException("Không tìm thấy lô");
                }
                // SL mới bằng tồn hiện tại -> không cần điều chỉnh
                if (((Number) lot.get("quantityOnHand")).longValue() == newQty) {
                    throw new IllegalArgumentException("Số lượng mới bằng tồn hiện tại, không cần điều chỉnh");
                }
                // [Kiểm kê] Điều chỉnh TĂNG (thừa hàng) chỉ chủ cửa hàng được tạo; vẫn phải qua duyệt
                if (newQty > ((Number) lot.get("quantityOnHand")).longValue() && !manager) {
                    throw new IllegalArgumentException(
                            "Số lượng lớn hơn tồn hệ thống: chỉ chủ cửa hàng được tạo phiếu điều chỉnh tăng");
                }
                // SQL 1 câu: tạo đầu phiếu ADJUSTMENT ở trạng thái PENDING,
                // EXISTS kiểm lại tồn vẫn khác SL mới ngay lúc ghi (tránh 2 người làm cùng lúc),
                // rồi thêm 1 dòng: system_qty = tồn hiện tại, counted_qty = SL mới
                List<Map<String, Object>> rows = list(c, """
                        WITH c AS (
                          INSERT INTO stock_counts (count_type, status, created_by, note)
                          SELECT 'ADJUSTMENT', 'PENDING', ?, ?
                          WHERE EXISTS (SELECT 1 FROM v_lot_stock
                                        WHERE lot_id = ? AND quantity_on_hand <> ?)
                          RETURNING stock_count_id
                        )
                        INSERT INTO stock_count_lines (stock_count_id, lot_id, system_qty, counted_qty, note)
                        SELECT c.stock_count_id, s.lot_id, s.quantity_on_hand, ?, ?
                        FROM c, v_lot_stock s
                        WHERE s.lot_id = ?
                        RETURNING stock_count_id
                        """, userId, reason, lotId, newQty, newQty, reason, lotId);
                // Không tạo được dòng nào -> tồn vừa bị đổi bởi người khác
                if (rows.isEmpty()) {
                    throw new IllegalStateException("Tồn của lô vừa thay đổi, hãy tải lại và thử lại");
                }
                return ((Number) rows.get(0).get("stockCountId")).longValue();
            });
        }
    }

    // ------------------------------------------------------------------ tiện ích

    /** Khóa phiếu (SELECT ... FOR UPDATE) và kiểm tra trạng thái. */
    // Khóa đầu phiếu (FOR UPDATE) rồi kiểm trạng thái đúng như yêu cầu
    private static void requireStatus(Connection connection, long stockCountId, String status, String message)
            throws SQLException {
        Map<String, Object> row = one(connection, """
                SELECT stock_count_id, status FROM stock_counts
                WHERE stock_count_id = ?
                FOR UPDATE
                """, stockCountId);
        // Không có phiếu -> lỗi
        if (row == null) {
            throw new IllegalArgumentException("Không tìm thấy phiếu kiểm kê");
        }
        if (!status.equals(row.get("status"))) {
            throw new IllegalStateException(message);
        }
    }

    // Chuẩn hóa giá trị lọc: viết hoa và phải nằm trong danh sách cho phép
    private static String upper(String value, List<String> allowed, String label) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String text = value.strip().toUpperCase();
        if (!allowed.contains(text)) {
            throw new IllegalArgumentException(label + " không hợp lệ");
        }
        return text;
    }
}
