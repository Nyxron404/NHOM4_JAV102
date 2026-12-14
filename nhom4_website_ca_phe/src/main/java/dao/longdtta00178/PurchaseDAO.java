package dao.longdtta00178;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Types;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import uri.DBConnect;

/**
 * Nhập hàng theo hóa đơn giấy (longdtta00178, 10/12/2026). Gộp nhập tay và quét ảnh AI vào 1 luồng.
 * <ul>
 *   <li>Mỗi dòng hóa đơn sinh 1 lô (mã LOTddMM-nnn), khối lượng cắt từ tên hàng ("400g", "1kg").</li>
 *   <li>Biến thể, HSD để trống được: lô "Chờ bổ sung" (view v_lot_pending), không bán được, không tính cận hạn.</li>
 *   <li>12/12: thiếu ngày rang cũng chờ bổ sung (độ tươi tính từ ngày rang). Lô xay sẵn có thêm ngày xay.</li>
 *   <li>NCC: chọn NCC có sẵn gắn cho phiếu; chưa có thì nhập tên / SĐT, khớp theo SĐT rồi tên, không có thì tạo mới.</li>
 *   <li>Tự nhớ (NCC, tên hàng) -> biến thể (supplier_item_mappings) khi dòng / lô có biến thể; lần sau form tự chọn.</li>
 *   <li>Tách lô: 1 dòng có 2 HSD -> lô con cùng dòng, chuyển tồn bằng phát sinh LOT_SPLIT.</li>
 * </ul>
 * Migration: sql/migration_2026-12-10_nhap_hang_theo_hoa_don.sql
 */
public class PurchaseDAO {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern WEIGHT = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kg|g|gr|gram)(?![\\p{L}])",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern PHONE = Pattern.compile("^0[0-9]{9,10}$");

    /**
     * Một dòng hàng trên form. variantId / weightG / expiry / roast / grind được để trống.
     * 12/12: thiếu ngày rang cũng là lô chờ bổ sung; grind = ngày xay (chỉ biến thể xay sẵn).
     */
    public record Line(String name, String unit, Integer variantId, int quantity, BigDecimal unitPrice,
                       BigDecimal discount, Integer weightG, LocalDate expiry, LocalDate roast, BigDecimal salePrice,
                       LocalDate grind, String receiveNote, boolean receiveIssue) {}

    /** Phần đầu hóa đơn. supplierId = null -> tìm theo SĐT / tên, không có thì tạo NCC mới. */
    public record Header(Integer supplierId, String supplierName, String supplierPhone, String supplierAddress,
                         String invoiceNo, LocalDate invoiceDate, BigDecimal paperTotal,
                         String sellerName, String sellerPhone, String note, boolean ai) {}

    public record Created(long invoiceId, String invoiceNo, int supplierId, boolean newSupplier,
                          List<String> lotCodes, int pendingLots) {}

    // =================================================================== tiện ích dùng chung (JS dùng y hệt)

    /** Khóa ánh xạ = tên hàng viết thường, gộp khoảng trắng, tối đa 50 ký tự. */
    public static String itemKey(String name) {
        if (name == null) return null;
        String n = Normalizer.normalize(name, Normalizer.Form.NFC).strip().replaceAll("\\s+", " ").toLowerCase();
        return n.length() > 50 ? n.substring(0, 50) : n;
    }

    /** "Lương khô hạt điều 400g(20)" -> 400; "gói 1kg" -> 1000; "1,5kg" -> 1500; không có -> null. */
    public static Integer parseWeight(String text) {
        Matcher m = WEIGHT.matcher(text == null ? "" : text);
        if (!m.find()) return null;
        double v = Double.parseDouble(m.group(1).replace(',', '.'));
        if (m.group(2).equalsIgnoreCase("kg")) v *= 1000;
        int g = (int) Math.round(v);
        return g > 0 ? g : null;
    }

    public static String normalizePhone(String raw) {
        if (raw == null) return null;
        String p = raw.replaceAll("[^0-9+]", "");
        if (p.startsWith("+84")) p = "0" + p.substring(3);
        else if (p.startsWith("84") && p.length() >= 11) p = "0" + p.substring(2);
        return PHONE.matcher(p).matches() ? p : null;
    }

    private static String nfc(String s) {
        if (s == null) return null;
        String t = Normalizer.normalize(s, Normalizer.Form.NFC).strip().replaceAll("\\s+", " ");
        return t.isEmpty() ? null : t;
    }

    // =================================================================== danh mục cho form

    public Map<String, Object> lookups() throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        try (Connection con = connect()) {
            m.put("suppliers", rows(con, """
                    SELECT supplier_id AS id, supplier_code AS code, supplier_name AS name, phone, address
                    FROM suppliers WHERE status = 'ACTIVE' ORDER BY supplier_name
                    """));
            m.put("variants", rows(con, """
                    SELECT v.variant_id AS id, v.variant_code AS code, v.variant_name AS name, NULL::int AS weight_g, v.status,   -- 13/12 cột đã bỏ
                           p.product_name, rl.roast_name, g.grind_name, pm.process_name,
                           COALESCE(g.is_whole_bean, true) AS whole_bean,  -- 12/12: nguyên hạt thì khóa ô ngày xay
                           v.product_id, p.product_code = 'CHO-PHAN-LOAI' AS holding,
                           -- 13/12 rà soát 3.1: NCC của sản phẩm, để cảnh báo biến thể không thuộc NCC của phiếu
                           (SELECT string_agg(ps.supplier_id::text, ',') FROM product_suppliers ps
                            WHERE ps.product_id = v.product_id) AS supplier_ids
                    FROM product_variants v JOIN products p ON p.product_id = v.product_id
                    LEFT JOIN roast_levels rl ON rl.roast_level_id = v.roast_level_id
                    LEFT JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
                    LEFT JOIN processing_methods pm ON pm.process_id = v.process_id
                    -- (Minh 10/12) thêm cách rang / độ xay / sơ chế để ô chọn biến thể hiện rõ, lọc được
                    WHERE v.status <> 'INACTIVE' ORDER BY p.product_name, v.variant_name, rl.roast_name, g.grind_name
                    """));
            m.put("mappings", rows(con, """
                    SELECT m.mapping_id AS id, m.supplier_id, m.supplier_item_code AS item_key, m.variant_id
                    FROM supplier_item_mappings m
                    """));
            m.put("pendingLots", ((Number) rows(con, "SELECT COUNT(*) AS n FROM v_lot_pending").get(0).get("n")).intValue());
        }
        return m;
    }

    /** 13/12 Sản phẩm của biến thể (nút thêm NCC vào sản phẩm ở trang nhập hàng). */
    public int productOfVariant(int variantId) throws SQLException {
        try (Connection con = connect()) {
            List<Map<String, Object>> r = rows(con, "SELECT product_id FROM product_variants WHERE variant_id = ?", variantId);
            if (r.isEmpty()) throw new IllegalArgumentException("Không tìm thấy biến thể");
            return ((Number) r.get(0).values().iterator().next()).intValue();
        }
    }

    // =================================================================== danh sách / chi tiết phiếu

    public List<Map<String, Object>> list(String keyword, Integer supplierId, LocalDate from, LocalDate to) throws SQLException {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.strip();
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT pi.purchase_invoice_id AS id, pi.invoice_no, pi.invoice_date, pi.input_method, pi.status,
                           pi.paper_total, pi.seller_name, pi.invoice_image_url, pi.created_at,
                           s.supplier_id, s.supplier_name, s.phone AS supplier_phone, u.full_name AS created_by_name,
                           (SELECT COUNT(*) FROM purchase_invoice_lines l WHERE l.purchase_invoice_id = pi.purchase_invoice_id) AS line_count,
                           (SELECT COALESCE(SUM(l.line_total), 0) FROM purchase_invoice_lines l
                             WHERE l.purchase_invoice_id = pi.purchase_invoice_id) AS total_amount,
                           (SELECT COUNT(*) FROM v_lot_pending p WHERE p.purchase_invoice_id = pi.purchase_invoice_id) AS pending_lots
                    FROM purchase_invoices pi
                    JOIN suppliers s ON s.supplier_id = pi.supplier_id
                    LEFT JOIN users u ON u.user_id = pi.created_by
                    WHERE (CAST(? AS INT) IS NULL OR pi.supplier_id = CAST(? AS INT))
                      AND (CAST(? AS DATE) IS NULL OR pi.invoice_date >= CAST(? AS DATE))
                      AND (CAST(? AS DATE) IS NULL OR pi.invoice_date <= CAST(? AS DATE))
                      AND (CAST(? AS TEXT) IS NULL OR pi.invoice_no ILIKE '%' || CAST(? AS TEXT) || '%'
                           OR s.supplier_name ILIKE '%' || CAST(? AS TEXT) || '%'
                           OR EXISTS (SELECT 1 FROM purchase_invoice_lines l JOIN lots lo ON lo.purchase_line_id = l.purchase_line_id
                                      WHERE l.purchase_invoice_id = pi.purchase_invoice_id
                                        AND (l.supplier_item_name ILIKE '%' || CAST(? AS TEXT) || '%'
                                             OR lo.lot_code ILIKE '%' || CAST(? AS TEXT) || '%')))
                    ORDER BY pi.invoice_date DESC, pi.purchase_invoice_id DESC
                    LIMIT 300
                    """, supplierId, supplierId, from, from, to, to, kw, kw, kw, kw, kw);
        }
    }

    public Map<String, Object> detail(long invoiceId) throws SQLException {
        try (Connection con = connect()) {
            List<Map<String, Object>> head = rows(con, """
                    SELECT pi.purchase_invoice_id AS id, pi.invoice_no, pi.invoice_date, pi.input_method, pi.status,
                           pi.paper_total, pi.seller_name, pi.seller_phone, pi.note, pi.invoice_image_url,
                           pi.created_at, pi.confirmed_at, u.full_name AS created_by_name,
                           s.supplier_id, s.supplier_code, s.supplier_name, s.phone AS supplier_phone, s.address AS supplier_address
                    FROM purchase_invoices pi
                    JOIN suppliers s ON s.supplier_id = pi.supplier_id
                    LEFT JOIN users u ON u.user_id = pi.created_by
                    WHERE pi.purchase_invoice_id = ?
                    """, invoiceId);
            if (head.isEmpty()) return null;
            Map<String, Object> m = head.get(0);
            List<Map<String, Object>> lines = rows(con, """
                    SELECT l.purchase_line_id AS line_id, l.line_no, l.supplier_item_name AS item_name, l.unit,
                           l.quantity, l.unit_cost AS unit_price, l.discount_amount, l.line_total, l.net_unit_cost,
                           l.variant_id, v.variant_name, v.variant_code, NULL::int AS variant_weight_g,   -- 13/12 cột đã bỏ
                           l.receive_note, l.receive_issue
                    FROM purchase_invoice_lines l
                    LEFT JOIN product_variants v ON v.variant_id = l.variant_id
                    WHERE l.purchase_invoice_id = ?
                    ORDER BY l.line_no
                    """, invoiceId);
            List<Map<String, Object>> lots = rows(con, """
                    SELECT lo.purchase_line_id AS line_id, lo.lot_id, lo.lot_code, lo.weight_g, lo.roast_date, lo.expiry_date,
                           lo.grind_date, lo.sale_price, lo.qr_url, lo.split_from_lot_id,
                           COALESCE((SELECT SUM(quantity_change) FROM stock_movements sm WHERE sm.lot_id = lo.lot_id), 0) AS quantity_on_hand
                    FROM lots lo JOIN purchase_invoice_lines l ON l.purchase_line_id = lo.purchase_line_id
                    WHERE l.purchase_invoice_id = ?
                    ORDER BY lo.lot_id
                    """, invoiceId);
            for (Map<String, Object> line : lines) {
                List<Map<String, Object>> own = new ArrayList<>();
                for (Map<String, Object> lot : lots) {
                    if (lot.get("lineId").equals(line.get("lineId"))) own.add(lot);
                }
                line.put("lots", own);
            }
            m.put("lines", lines);
            return m;
        }
    }

    /** Hóa đơn giống: cùng NCC + cùng ngày + cùng tổng tiền giấy (chỉ cảnh báo, không chặn). */
    public List<Map<String, Object>> similar(Integer supplierId, LocalDate date, BigDecimal total) throws SQLException {
        if (supplierId == null || date == null || total == null) return List.of();
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT purchase_invoice_id AS id, invoice_no, invoice_date FROM purchase_invoices
                    WHERE supplier_id = ? AND invoice_date = ? AND paper_total = ? AND status <> 'CANCELLED'
                    """, supplierId, date, total);
        }
    }

    // =================================================================== nhập hàng

    public Created create(Header h, List<Line> lines, int userId, String imageUrl, String imagePublicId) throws SQLException {
        if (lines == null || lines.isEmpty()) throw new IllegalArgumentException("Chưa có dòng hàng nào");
        if (h.invoiceDate() == null) throw new IllegalArgumentException("Chưa nhập ngày hóa đơn");
        if (h.invoiceDate().isAfter(LocalDate.now(VN))) throw new IllegalArgumentException("Ngày hóa đơn không được sau hôm nay");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                boolean[] isNew = {false};
                int supplierId = resolveSupplier(con, h, isNew);

                String invoiceNo = nfc(h.invoiceNo());
                if (invoiceNo != null) {
                    if (!rows(con, """
                            SELECT 1 FROM purchase_invoices WHERE supplier_id = ? AND lower(invoice_no) = lower(?)
                              AND status <> 'CANCELLED'
                            """, supplierId, invoiceNo).isEmpty()) {
                        throw new IllegalArgumentException("Số hóa đơn " + invoiceNo + " của nhà cung cấp này đã được nhập");
                    }
                } else {
                    invoiceNo = "PN-" + LocalDateTime.now(VN).format(DateTimeFormatter.ofPattern("yyMMdd-HHmmss"));
                }

                long invoiceId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO purchase_invoices (supplier_id, invoice_no, invoice_date, input_method, status, created_by,
                                                       invoice_image_url, invoice_image_public_id, paper_total,
                                                       seller_name, seller_phone, note)
                        VALUES (?, ?, ?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, ?) RETURNING purchase_invoice_id
                        """)) {
                    ps.setInt(1, supplierId);
                    ps.setString(2, invoiceNo);
                    ps.setObject(3, h.invoiceDate());
                    ps.setString(4, h.ai() ? "AI" : "MANUAL");
                    ps.setInt(5, userId);
                    ps.setString(6, imageUrl);
                    ps.setString(7, imagePublicId);
                    ps.setBigDecimal(8, h.paperTotal());
                    ps.setString(9, nfc(h.sellerName()));
                    ps.setString(10, normalizePhone(h.sellerPhone()) != null ? normalizePhone(h.sellerPhone()) : nfc(h.sellerPhone()));
                    ps.setString(11, nfc(h.note()));
                    try (ResultSet rs = ps.executeQuery()) { rs.next(); invoiceId = rs.getLong(1); }
                }

                String day = LocalDate.now(VN).format(DateTimeFormatter.ofPattern("ddMM"));
                lockLotSequence(con, day);
                int seq = lastLotSeq(con, day);
                List<String> codes = new ArrayList<>();
                int pending = 0, lineNo = 0;
                for (Line raw : lines) {
                    lineNo++;
                    Line line = checkLine(con, raw, lineNo);
                    long lineId = insertLine(con, invoiceId, lineNo, line);
                    Integer weight = line.weightG() != null ? line.weightG() : parseWeight(line.name());
                    if (weight == null && line.variantId() != null) weight = variantWeight(con, line.variantId());
                    String code = String.format("LOT%s-%03d", day, ++seq);
                    long lotId = insertLot(con, lineId, code, weight, line.roast(), line.grind(), line.expiry(), null);
                    if (line.salePrice() != null) {
                        // Giá bán nhập ngay trên form (Minh 10/12): đã kiểm tra >= giá vốn ở checkLine
                        exec(con, "UPDATE lots SET sale_price = ? WHERE lot_id = ?", line.salePrice(), lotId);
                        priceHistory(con, lotId, line.salePrice(), userId, "Đặt giá khi nhập hàng");
                    }
                    if (line.variantId() != null) {
                        if (line.salePrice() == null) inheritPrice(con, lotId, line.variantId(), weight, userId);
                        saveMapping(con, supplierId, line.name(), line.variantId());
                    }
                    movement(con, lotId, "IMPORT", line.quantity(), userId);
                    if (line.variantId() == null || line.expiry() == null || line.roast() == null
                            || lotPrice(con, lotId) == null) pending++;
                    codes.add(code);
                }
                try (PreparedStatement ps = con.prepareStatement(
                        "UPDATE purchase_invoices SET status = 'CONFIRMED', confirmed_at = now() WHERE purchase_invoice_id = ?")) {
                    ps.setLong(1, invoiceId);
                    ps.executeUpdate();
                }
                con.commit();
                return new Created(invoiceId, invoiceNo, supplierId, isNew[0], codes, pending);
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    private Line checkLine(Connection con, Line l, int n) throws SQLException {
        String name = nfc(l.name());
        if (name == null) throw new IllegalArgumentException("Dòng " + n + ": chưa nhập tên hàng");
        if (name.length() > 255) throw new IllegalArgumentException("Dòng " + n + ": tên hàng quá dài");
        if (l.quantity() <= 0) throw new IllegalArgumentException("Dòng " + n + ": số lượng phải lớn hơn 0");
        if (l.unitPrice() == null || l.unitPrice().signum() < 0) throw new IllegalArgumentException("Dòng " + n + ": đơn giá không hợp lệ");
        BigDecimal disc = l.discount() == null ? BigDecimal.ZERO : l.discount();
        if (disc.signum() < 0 || disc.compareTo(l.unitPrice().multiply(BigDecimal.valueOf(l.quantity()))) > 0) {
            throw new IllegalArgumentException("Dòng " + n + ": chiết khấu không được âm hoặc lớn hơn tiền hàng");
        }
        if (l.weightG() != null && l.weightG() <= 0) throw new IllegalArgumentException("Dòng " + n + ": khối lượng phải lớn hơn 0");
        if (l.roast() != null && l.expiry() != null && l.roast().isAfter(l.expiry())) {
            throw new IllegalArgumentException("Dòng " + n + ": ngày rang sau hạn sử dụng");
        }
        checkGrind(con, l.variantId(), l.roast(), l.grind(), "Dòng " + n);
        if (l.variantId() != null) {
            List<Map<String, Object>> v = rows(con, "SELECT NULL::int AS weight_g, status FROM product_variants WHERE variant_id = ?", l.variantId());
            if (v.isEmpty() || "INACTIVE".equals(v.get(0).get("status"))) {
                throw new IllegalArgumentException("Dòng " + n + ": biến thể không tồn tại hoặc đã ngừng kinh doanh");
            }
            Integer vw = (Integer) v.get(0).get("weightG");
            Integer w = l.weightG() != null ? l.weightG() : parseWeight(name);
            if (vw != null && w != null && !vw.equals(w)) {
                throw new IllegalArgumentException("Dòng " + n + ": khối lượng " + w + "g khác biến thể đã chọn (" + vw + "g)");
            }
        }
        if (l.salePrice() != null) {
            // Giá bán không được thấp hơn giá vốn 1 đơn vị (sau chiết khấu) - Kai chốt 10/12
            BigDecimal cost = netUnitCost(l.unitPrice(), disc, l.quantity());
            if (l.salePrice().compareTo(cost) < 0) {
                throw new IllegalArgumentException("Dòng " + n + ": giá bán " + vnd(l.salePrice())
                        + " thấp hơn giá vốn " + vnd(cost));
            }
        }
        String unit = nfc(l.unit());
        if (unit != null && unit.length() > 20) unit = unit.substring(0, 20);
        // 12/12 ghi chú nhận hàng (nhìn ngoài túi, không mở): tối đa 300 ký tự
        String note = l.receiveNote() == null || l.receiveNote().isBlank() ? null : nfc(l.receiveNote()).strip();
        if (note != null && note.length() > 300) throw new IllegalArgumentException("Dòng " + n + ": ghi chú nhận hàng tối đa 300 ký tự");
        if (l.receiveIssue() && note == null) throw new IllegalArgumentException("Dòng " + n + ": có túi lỗi khi nhận, ghi rõ lỗi gì");
        return new Line(name, unit, l.variantId(), l.quantity(), l.unitPrice(), disc, l.weightG(), l.expiry(), l.roast(),
                l.salePrice(), l.grind(), note, l.receiveIssue());
    }

    /**
     * 12/12 Ngày xay: không trước ngày rang, không sau hôm nay, chỉ cho biến thể xay sẵn
     * (nguyên hạt không có ngày xay). Chưa chọn biến thể thì chỉ kiểm ngày.
     */
    private static void checkGrind(Connection con, Integer variantId, LocalDate roast, LocalDate grind, String where)
            throws SQLException {
        if (grind == null) return;
        if (roast != null && grind.isBefore(roast)) throw new IllegalArgumentException(where + ": ngày xay trước ngày rang");
        if (grind.isAfter(LocalDate.now(VN))) throw new IllegalArgumentException(where + ": ngày xay sau hôm nay");
        if (variantId != null && isWholeBean(con, variantId)) {
            throw new IllegalArgumentException(where + ": biến thể nguyên hạt không có ngày xay");
        }
    }

    private static boolean isWholeBean(Connection con, int variantId) throws SQLException {
        List<Map<String, Object>> r = rows(con, """
                SELECT COALESCE(g.is_whole_bean, true) AS whole
                FROM product_variants v LEFT JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
                WHERE v.variant_id = ?
                """, variantId);
        return r.isEmpty() || Boolean.TRUE.equals(r.get(0).get("whole"));
    }

    /** NCC chọn sẵn (bổ sung SĐT / địa chỉ nếu NCC chưa có), hoặc tìm theo SĐT rồi tên, không có thì tạo mới. */
    private int resolveSupplier(Connection con, Header h, boolean[] isNew) throws SQLException {
        String phone = normalizePhone(h.supplierPhone());
        String address = nfc(h.supplierAddress());
        if (h.supplierId() != null) {
            List<Map<String, Object>> r = rows(con, "SELECT status FROM suppliers WHERE supplier_id = ?", h.supplierId());
            if (r.isEmpty() || !"ACTIVE".equals(r.get(0).get("status"))) {
                throw new IllegalArgumentException("Nhà cung cấp không tồn tại hoặc đã ngừng hợp tác");
            }
            try (PreparedStatement ps = con.prepareStatement("""
                    UPDATE suppliers SET phone = COALESCE(NULLIF(phone, ''), ?), address = COALESCE(NULLIF(address, ''), ?)
                    WHERE supplier_id = ?
                    """)) {
                ps.setString(1, phone);
                ps.setString(2, address);
                ps.setInt(3, h.supplierId());
                ps.executeUpdate();
            }
            return h.supplierId();
        }
        String name = nfc(h.supplierName());
        if (name == null) throw new IllegalArgumentException("Chưa nhập tên nhà cung cấp");
        List<Map<String, Object>> found = rows(con, """
                SELECT supplier_id, status FROM suppliers
                WHERE (CAST(? AS TEXT) IS NOT NULL AND regexp_replace(COALESCE(phone, ''), '[^0-9]', '', 'g') = CAST(? AS TEXT))
                   OR lower(supplier_name) = lower(?)
                ORDER BY (regexp_replace(COALESCE(phone, ''), '[^0-9]', '', 'g') = COALESCE(CAST(? AS TEXT), '')) DESC,
                         (status = 'ACTIVE') DESC
                LIMIT 1
                """, phone, phone, name, phone);
        if (!found.isEmpty()) {
            if (!"ACTIVE".equals(found.get(0).get("status"))) {
                throw new IllegalArgumentException("Nhà cung cấp " + name + " đang ngừng hợp tác. Mở lại ở trang Nhà cung cấp trước khi nhập.");
            }
            return (Integer) found.get(0).get("supplierId");
        }
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO suppliers (supplier_code, supplier_name, address, phone, status)
                VALUES (?, ?, ?, ?, 'ACTIVE') RETURNING supplier_id
                """)) {
            ps.setString(1, null);   // 13/12 mã NCC do trigger supplier_defaults sinh (NCC-001...)
            ps.setString(2, name);
            ps.setString(3, address);
            ps.setString(4, phone);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                isNew[0] = true;
                return rs.getInt(1);
            }
        }
    }

    private long insertLine(Connection con, long invoiceId, int lineNo, Line l) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO purchase_invoice_lines (purchase_invoice_id, line_no, variant_id, supplier_item_code,
                                                    supplier_item_name, unit, quantity, unit_cost, discount_amount,
                                                    receive_note, receive_issue)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) RETURNING purchase_line_id
                """)) {
            ps.setLong(1, invoiceId);
            ps.setInt(2, lineNo);
            ps.setObject(3, l.variantId(), Types.INTEGER);
            ps.setString(4, itemKey(l.name()));
            ps.setString(5, l.name());
            ps.setString(6, l.unit());
            ps.setInt(7, l.quantity());
            ps.setBigDecimal(8, l.unitPrice());
            ps.setBigDecimal(9, l.discount());
            ps.setString(10, l.receiveNote());
            ps.setBoolean(11, l.receiveIssue());
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getLong(1); }
        }
    }

    private long insertLot(Connection con, long lineId, String code, Integer weight, LocalDate roast, LocalDate grind,
                           LocalDate expiry, Long splitFrom) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO lots (purchase_line_id, lot_code, roast_date, grind_date, expiry_date, weight_g, split_from_lot_id)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING lot_id
                """)) {
            ps.setLong(1, lineId);
            ps.setString(2, code);
            ps.setObject(3, roast, Types.DATE);
            ps.setObject(4, grind, Types.DATE);
            ps.setObject(5, expiry, Types.DATE);
            ps.setObject(6, weight, Types.INTEGER);
            ps.setObject(7, splitFrom, Types.BIGINT);
            try (ResultSet rs = ps.executeQuery()) { rs.next(); return rs.getLong(1); }
        }
    }

    private void movement(Connection con, long lotId, String type, int qty, int userId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO stock_movements (lot_id, movement_type, quantity_change, performed_by) VALUES (?, ?, ?, ?)")) {
            ps.setLong(1, lotId);
            ps.setString(2, type);
            ps.setInt(3, qty);
            ps.setInt(4, userId);
            ps.executeUpdate();
        }
    }

    /** Giá bán kế thừa lô gần nhất cùng biến thể + cùng khối lượng (lô đang chưa có giá). */
    private void inheritPrice(Connection con, long lotId, int variantId, Integer weight, int userId) throws SQLException {
        List<Map<String, Object>> r = rows(con, """
                SELECT lo.sale_price FROM lots lo
                JOIN purchase_invoice_lines pl ON pl.purchase_line_id = lo.purchase_line_id
                WHERE pl.variant_id = ? AND lo.sale_price IS NOT NULL AND lo.lot_id <> ?
                  AND lo.weight_g IS NOT DISTINCT FROM CAST(? AS INT)
                ORDER BY lo.lot_id DESC LIMIT 1
                """, variantId, lotId, weight);
        if (r.isEmpty()) return;
        BigDecimal price = (BigDecimal) r.get(0).get("salePrice");
        // Giá lô trước thấp hơn giá vốn lô này (giá nhập tăng): không kế thừa, để lô chờ bổ sung giá bán
        List<Map<String, Object>> c = rows(con, """
                SELECT pl.net_unit_cost FROM lots lo JOIN purchase_invoice_lines pl ON pl.purchase_line_id = lo.purchase_line_id
                WHERE lo.lot_id = ?
                """, lotId);
        BigDecimal cost = c.isEmpty() ? null : (BigDecimal) c.get(0).get("netUnitCost");
        if (cost != null && price.compareTo(cost) < 0) return;
        try (PreparedStatement ps = con.prepareStatement(
                "UPDATE lots SET sale_price = ? WHERE lot_id = ? AND sale_price IS NULL")) {
            ps.setBigDecimal(1, price);
            ps.setLong(2, lotId);
            if (ps.executeUpdate() == 0) return;
        }
        priceHistory(con, lotId, price, userId, "Giá kế thừa từ lô gần nhất cùng biến thể");
    }

    private void priceHistory(Connection con, long lotId, BigDecimal price, int userId, String note) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "INSERT INTO lot_price_histories (lot_id, sale_price, changed_by, note) VALUES (?, ?, ?, ?)")) {
            ps.setLong(1, lotId);
            ps.setBigDecimal(2, price);
            ps.setInt(3, userId);
            ps.setString(4, note);
            ps.executeUpdate();
        }
    }

    private void saveMapping(Connection con, int supplierId, String itemName, int variantId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO supplier_item_mappings (supplier_id, supplier_item_code, variant_id) VALUES (?, ?, ?)
                ON CONFLICT (supplier_id, supplier_item_code) DO UPDATE SET variant_id = EXCLUDED.variant_id
                """)) {
            ps.setInt(1, supplierId);
            ps.setString(2, itemKey(itemName));
            ps.setInt(3, variantId);
            ps.executeUpdate();
        }
    }

    private Integer variantWeight(Connection con, int variantId) throws SQLException {
        List<Map<String, Object>> r = rows(con, "SELECT NULL::int AS weight_g FROM product_variants WHERE variant_id = ?", variantId);
        return r.isEmpty() ? null : (Integer) r.get(0).get("weightG");
    }

    /** Giá vốn 1 đơn vị sau chiết khấu, làm tròn đồng (giống cột net_unit_cost). */
    private static BigDecimal netUnitCost(BigDecimal unitPrice, BigDecimal discount, int quantity) {
        BigDecimal d = discount == null ? BigDecimal.ZERO : discount;
        return unitPrice.multiply(BigDecimal.valueOf(quantity)).subtract(d)
                .divide(BigDecimal.valueOf(quantity), 0, java.math.RoundingMode.HALF_UP);
    }

    private static String vnd(BigDecimal v) {
        return String.format("%,d", v.longValue()).replace(',', '.') + "đ";
    }

    private BigDecimal lotPrice(Connection con, long lotId) throws SQLException {
        return (BigDecimal) rows(con, "SELECT sale_price FROM lots WHERE lot_id = ?", lotId).get(0).get("salePrice");
    }

    private void lockLotSequence(Connection con, String day) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?))")) {
            ps.setString(1, "lot-seq-" + day);
            ps.execute();
        }
    }

    private int lastLotSeq(Connection con, String day) throws SQLException {
        Object v = rows(con, """
                SELECT COALESCE(MAX(substring(lot_code FROM '^LOT[0-9]{4}-([0-9]+)$')::int), 0) AS n
                FROM lots WHERE lot_code LIKE ?
                """, "LOT" + day + "-%").get(0).get("n");
        return ((Number) v).intValue();
    }

    // =================================================================== lô chờ bổ sung

    public List<Map<String, Object>> pendingLots(String keyword, Integer supplierId, String missing) throws SQLException {
        String kw = keyword == null || keyword.isBlank() ? null : keyword.strip();
        String miss = missing == null || missing.isBlank() ? null : missing.strip().toUpperCase();
        try (Connection con = connect()) {
            return rows(con, """
                    SELECT p.lot_id, p.lot_code, p.weight_g, p.expiry_date, p.roast_date, p.sale_price, p.split_from_lot_id,
                           p.purchase_line_id AS line_id, p.variant_id, p.supplier_item_name AS item_name, p.unit, p.unit_cost,
                           p.purchase_invoice_id AS invoice_id, p.invoice_no, p.invoice_date, p.quantity_on_hand,
                           p.missing_variant, p.missing_expiry, p.missing_price, p.missing_roast, p.grind_date,
                           g.is_whole_bean AS whole_bean,
                           s.supplier_id, s.supplier_name, v.variant_name, NULL::int AS variant_weight_g   -- 13/12 cột đã bỏ
                    FROM v_lot_pending p
                    JOIN suppliers s ON s.supplier_id = p.supplier_id
                    LEFT JOIN product_variants v ON v.variant_id = p.variant_id
                    LEFT JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
                    WHERE (CAST(? AS INT) IS NULL OR p.supplier_id = CAST(? AS INT))
                      AND (CAST(? AS TEXT) IS NULL
                           OR (CAST(? AS TEXT) = 'VARIANT' AND p.missing_variant)
                           OR (CAST(? AS TEXT) = 'EXPIRY' AND p.missing_expiry)
                           OR (CAST(? AS TEXT) = 'PRICE' AND p.missing_price)
                           OR (CAST(? AS TEXT) = 'ROAST' AND p.missing_roast))
                      AND (CAST(? AS TEXT) IS NULL OR p.lot_code ILIKE '%' || CAST(? AS TEXT) || '%'
                           OR p.supplier_item_name ILIKE '%' || CAST(? AS TEXT) || '%'
                           OR p.invoice_no ILIKE '%' || CAST(? AS TEXT) || '%')
                    ORDER BY p.invoice_date DESC, p.purchase_invoice_id DESC, p.lot_id
                    """, supplierId, supplierId, miss, miss, miss, miss, miss, kw, kw, kw, kw);
        }
    }

    /**
     * Bổ sung / sửa 1 hoặc nhiều lô. Tham số null = giữ nguyên.
     * Biến thể gán cho DÒNG hóa đơn (mọi lô tách từ dòng đó cùng biến thể) và lưu ánh xạ cho NCC.
     */
    public int updateLots(List<Long> lotIds, Integer variantId, LocalDate expiry, LocalDate roast, BigDecimal salePrice,
                          int userId) throws SQLException {
        return updateLots(lotIds, variantId, expiry, roast, null, salePrice, userId);
    }

    /** 12/12: thêm ngày xay (grind, null = giữ nguyên) cho lô xay sẵn */
    public int updateLots(List<Long> lotIds, Integer variantId, LocalDate expiry, LocalDate roast, LocalDate grind,
                          BigDecimal salePrice, int userId) throws SQLException {
        if (lotIds == null || lotIds.isEmpty()) throw new IllegalArgumentException("Chưa chọn lô nào");
        if (variantId == null && expiry == null && roast == null && grind == null && salePrice == null) {
            throw new IllegalArgumentException("Chưa nhập thông tin cần bổ sung");
        }
        if (salePrice != null && salePrice.signum() < 0) throw new IllegalArgumentException("Giá bán không được âm");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                Integer vWeight = null;
                if (variantId != null) {
                    List<Map<String, Object>> v = rows(con, "SELECT NULL::int AS weight_g, status FROM product_variants WHERE variant_id = ?", variantId);
                    if (v.isEmpty() || "INACTIVE".equals(v.get(0).get("status"))) {
                        throw new IllegalArgumentException("Biến thể không tồn tại hoặc đã ngừng kinh doanh");
                    }
                    vWeight = (Integer) v.get(0).get("weightG");
                }
                int done = 0;
                for (Long lotId : lotIds) {
                    List<Map<String, Object>> r = rows(con, """
                            SELECT lo.lot_code, lo.weight_g, lo.roast_date, lo.grind_date, lo.expiry_date, lo.sale_price,
                                   l.purchase_line_id, l.variant_id, l.supplier_item_name, pi.supplier_id, pi.status,
                                   l.net_unit_cost
                            FROM lots lo
                            JOIN purchase_invoice_lines l ON l.purchase_line_id = lo.purchase_line_id
                            JOIN purchase_invoices pi ON pi.purchase_invoice_id = l.purchase_invoice_id
                            WHERE lo.lot_id = ? FOR UPDATE OF lo
                            """, lotId);
                    if (r.isEmpty()) throw new IllegalArgumentException("Không tìm thấy lô #" + lotId);
                    Map<String, Object> lot = r.get(0);
                    String code = (String) lot.get("lotCode");
                    if (!"CONFIRMED".equals(lot.get("status"))) throw new IllegalArgumentException("Lô " + code + " thuộc phiếu đã hủy");

                    if (variantId != null && !variantId.equals(lot.get("variantId"))) {
                        Integer w = (Integer) lot.get("weightG");
                        if (vWeight != null && w != null && !vWeight.equals(w)) {
                            throw new IllegalArgumentException("Lô " + code + " là " + w + "g, khác khối lượng biến thể (" + vWeight + "g)");
                        }
                        long lineId = ((Number) lot.get("purchaseLineId")).longValue();
                        if (lot.get("variantId") != null && !rows(con, """
                                SELECT 1 FROM stock_movements sm JOIN lots x ON x.lot_id = sm.lot_id
                                WHERE x.purchase_line_id = ? AND sm.movement_type NOT IN ('IMPORT', 'LOT_SPLIT') LIMIT 1
                                """, lineId).isEmpty()) {
                            throw new IllegalArgumentException("Lô " + code + " đã bán / kiểm kê, không đổi biến thể được");
                        }
                        exec(con, "UPDATE purchase_invoice_lines SET variant_id = ? WHERE purchase_line_id = ?", variantId, lineId);
                        if (w == null && vWeight != null) {
                            exec(con, "UPDATE lots SET weight_g = ? WHERE purchase_line_id = ? AND weight_g IS NULL", vWeight, lineId);
                        }
                        saveMapping(con, (Integer) lot.get("supplierId"), (String) lot.get("supplierItemName"), variantId);
                    }
                    LocalDate newExp = expiry != null ? expiry : (LocalDate) lot.get("expiryDate");
                    LocalDate newRoast = roast != null ? roast : (LocalDate) lot.get("roastDate");
                    if (newExp != null && newRoast != null && newRoast.isAfter(newExp)) {
                        throw new IllegalArgumentException("Lô " + code + ": ngày rang sau hạn sử dụng");
                    }
                    // 12/12 ngày xay: kiểm khi nhập ngày xay mới; đổi ngày rang sau ngày xay cũ thì báo lỗi
                    LocalDate newGrind = grind != null ? grind : (LocalDate) lot.get("grindDate");
                    Integer finalVariant = variantId != null ? variantId : (Integer) lot.get("variantId");
                    checkGrind(con, finalVariant, newRoast, grind, "Lô " + code);
                    if (grind == null && newGrind != null && newRoast != null && newGrind.isBefore(newRoast)) {
                        throw new IllegalArgumentException("Lô " + code + ": ngày rang mới sau ngày xay đã ghi");
                    }
                    if (expiry != null || roast != null || grind != null) {
                        exec(con, "UPDATE lots SET expiry_date = ?, roast_date = ?, grind_date = ? WHERE lot_id = ?",
                                newExp, newRoast, newGrind, lotId);
                    }
                    if (salePrice != null) {
                        BigDecimal cost = (BigDecimal) lot.get("netUnitCost");
                        if (cost != null && salePrice.compareTo(cost) < 0) {
                            throw new IllegalArgumentException("Lô " + code + ": giá bán " + vnd(salePrice)
                                    + " thấp hơn giá vốn " + vnd(cost));
                        }
                        BigDecimal old = (BigDecimal) lot.get("salePrice");
                        if (old == null || old.compareTo(salePrice) != 0) {
                            exec(con, "UPDATE lots SET sale_price = ? WHERE lot_id = ?", salePrice, lotId);
                            priceHistory(con, lotId, salePrice, userId, "Đặt giá khi bổ sung lô nhập hàng");
                        }
                    } else if (variantId != null && lot.get("salePrice") == null) {
                        Integer w = (Integer) rows(con, "SELECT weight_g FROM lots WHERE lot_id = ?", lotId).get(0).get("weightG");
                        inheritPrice(con, lotId, variantId, w, userId);
                    }
                    done++;
                }
                con.commit();
                return done;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    /** Tách lô: chuyển qty túi sang lô con có HSD khác (cùng dòng hóa đơn, cùng giá bán, khối lượng). */
    public Map<String, Object> splitLot(long lotId, int qty, LocalDate expiry, LocalDate roast, int userId) throws SQLException {
        if (qty <= 0) throw new IllegalArgumentException("Số lượng tách phải lớn hơn 0");
        if (expiry == null) throw new IllegalArgumentException("Chưa nhập hạn sử dụng cho lô tách ra");
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                List<Map<String, Object>> r = rows(con, """
                        SELECT lo.lot_code, lo.weight_g, lo.roast_date, lo.grind_date, lo.sale_price, lo.purchase_line_id, pi.status,
                               pi.purchase_invoice_id
                        FROM lots lo
                        JOIN purchase_invoice_lines l ON l.purchase_line_id = lo.purchase_line_id
                        JOIN purchase_invoices pi ON pi.purchase_invoice_id = l.purchase_invoice_id
                        WHERE lo.lot_id = ? FOR UPDATE OF lo
                        """, lotId);
                if (r.isEmpty()) throw new IllegalArgumentException("Không tìm thấy lô");
                Map<String, Object> lot = r.get(0);
                if (!"CONFIRMED".equals(lot.get("status"))) throw new IllegalArgumentException("Lô thuộc phiếu đã hủy");
                int stock = ((Number) rows(con, "SELECT COALESCE(SUM(quantity_change), 0) AS n FROM stock_movements WHERE lot_id = ?",
                        lotId).get(0).get("n")).intValue();
                int reserved = ((Number) rows(con, "SELECT COALESCE(f_lot_reserved(CAST(? AS BIGINT)), 0) AS n", lotId).get(0).get("n")).intValue();
                if (qty >= stock - reserved) {
                    throw new IllegalArgumentException("Lô " + lot.get("lotCode") + " còn " + stock
                            + (reserved > 0 ? " (đang giữ trong đơn chờ " + reserved + ")" : "")
                            + ", chỉ tách được tối đa " + Math.max(0, stock - reserved - 1));
                }
                LocalDate newRoast = roast != null ? roast : (LocalDate) lot.get("roastDate");
                if (newRoast != null && newRoast.isAfter(expiry)) throw new IllegalArgumentException("Ngày rang sau hạn sử dụng");
                // 12/12: lô tách giữ ngày xay của lô gốc; ngày rang mới sau ngày xay thì bỏ ngày xay
                LocalDate grind = (LocalDate) lot.get("grindDate");
                if (grind != null && newRoast != null && grind.isBefore(newRoast)) grind = null;

                String day = LocalDate.now(VN).format(DateTimeFormatter.ofPattern("ddMM"));
                lockLotSequence(con, day);
                String code = String.format("LOT%s-%03d", day, lastLotSeq(con, day) + 1);
                long childId = insertLot(con, ((Number) lot.get("purchaseLineId")).longValue(), code,
                        (Integer) lot.get("weightG"), newRoast, grind, expiry, lotId);
                BigDecimal price = (BigDecimal) lot.get("salePrice");
                if (price != null) {
                    exec(con, "UPDATE lots SET sale_price = ? WHERE lot_id = ?", price, childId);
                    priceHistory(con, childId, price, userId, "Giá theo lô gốc " + lot.get("lotCode") + " khi tách lô");
                }
                movement(con, lotId, "LOT_SPLIT", -qty, userId);
                movement(con, childId, "LOT_SPLIT", qty, userId);
                con.commit();
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("lotId", childId);
                m.put("lotCode", code);
                m.put("invoiceId", lot.get("purchaseInvoiceId"));
                return m;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }

    // =================================================================== ghi chú nhận hàng (12/12)

    /** Sửa ghi chú nhận hàng của 1 dòng hóa đơn. Có túi lỗi thì bắt buộc ghi chú. Không ảnh hưởng điều kiện bán. */
    public void setReceiveNote(long lineId, String note, boolean issue) throws SQLException {
        note = note == null || note.isBlank() ? null : nfc(note).strip();
        if (note != null && note.length() > 300) throw new IllegalArgumentException("Ghi chú nhận hàng tối đa 300 ký tự");
        if (issue && note == null) throw new IllegalArgumentException("Có túi lỗi khi nhận: ghi rõ lỗi gì");
        try (Connection con = connect()) {
            if (exec(con, "UPDATE purchase_invoice_lines SET receive_note = ?, receive_issue = ? WHERE purchase_line_id = ?",
                    note, issue, lineId) == 0) {
                throw new IllegalArgumentException("Không tìm thấy dòng hóa đơn");
            }
        }
    }

    // =================================================================== JDBC

    private static int exec(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            return ps.executeUpdate();
        }
    }

    private static List<Map<String, Object>> rows(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> list = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int c = 1; c <= md.getColumnCount(); c++) {
                        Object v = switch (md.getColumnType(c)) {
                            case Types.TIMESTAMP_WITH_TIMEZONE, Types.TIMESTAMP -> rs.getObject(c, OffsetDateTime.class);
                            case Types.DATE -> rs.getObject(c, LocalDate.class);
                            default -> rs.getObject(c);
                        };
                        m.put(camel(md.getColumnLabel(c)), v);
                    }
                    list.add(m);
                }
                return list;
            }
        }
    }

    private static String camel(String s) {
        StringBuilder b = new StringBuilder();
        boolean up = false;
        for (char ch : s.toCharArray()) {
            if (ch == '_') { up = true; continue; }
            b.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return b.toString();
    }

    private static Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được cơ sở dữ liệu", "08001");
        return con;
    }
}
