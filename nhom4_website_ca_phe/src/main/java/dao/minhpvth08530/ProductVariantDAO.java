package dao.minhpvth08530;

import models.enums.VariantStatus;
import models.minhpvth08530.FlavorNote;
import models.minhpvth08530.ProductVariant;
import models.minhpvth08530.VariantBrewMethod;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Truy cập bảng product_variants và các bảng N-N của biến thể — UC59..UC71.
 * Mô hình 3 lớp: Sản phẩm (loài + vùng) → Biến thể (giống + sơ chế + rang + độ xay; vùng lấy từ sản phẩm)
 * → Lô (khối lượng túi + giá bán theo lô). Tồn và tồn tối thiểu tính theo biến thể + khối lượng
 * (view v_variant_weight_stock, bảng variant_weight_min_stock). Cột product_variants.weight_g và
 * product_variants.min_stock_level là cột cũ, không còn dùng cho nghiệp vụ hiện tại.
 * <p>13/12: mã (VD CD-01) và tên (SP + giống + sơ chế + mức rang + dạng, hoặc tên hiển thị tự đặt) do trigger
 * variant_rules trong DB tự sinh; thuộc tính phải được NCC của sản phẩm khai (v_product_allowed_attrs),
 * DB chặn và báo lỗi rõ (SQLState P0001). Sản phẩm blend: biến thể chỉ có mức rang + dạng.</p>
 */
public class ProductVariantDAO {

    private static final String SELECT = """
            SELECT v.*, p.product_name, p.product_type,
                   r.region_name, cv.variety_name, pm.process_name, rl.roast_name,
                   g.grind_name, g.is_whole_bean,
                   COALESCE(vs.quantity_on_hand, 0) AS quantity_on_hand,
                   COALESCE(vs.sellable_qty, 0) AS sellable_qty, COALESCE(vs.pending_qty, 0) AS pending_qty,
                   COALESCE(vs.is_low_stock, false) AS is_low_stock,
                   COALESCE(vs.is_out_of_stock, false) AS is_out_of_stock,
                   lt.lot_count, lt.unpriced_lot_count, lt.current_price, pw.price_by_weight,
                   (EXISTS (SELECT 1 FROM purchase_invoice_lines x WHERE x.variant_id = v.variant_id)
                    OR EXISTS (SELECT 1 FROM sales_invoice_lines y WHERE y.variant_id = v.variant_id)) AS traded
            FROM product_variants v
            JOIN products p ON p.product_id = v.product_id
            LEFT JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
            LEFT JOIN (SELECT variant_id, SUM(quantity_on_hand) AS quantity_on_hand,
                              SUM(sellable_qty) AS sellable_qty, SUM(pending_qty) AS pending_qty,
                              BOOL_OR(is_low_stock) AS is_low_stock, BOOL_OR(is_out_of_stock) AS is_out_of_stock
                       FROM v_variant_weight_stock GROUP BY variant_id) vs ON vs.variant_id = v.variant_id
            LEFT JOIN LATERAL (
                SELECT COUNT(*) AS lot_count,
                       -- lô còn hàng, còn hạn bán (HSD sau fn_sell_cutoff()) nhưng chưa có giá: quầy không bán được
                       COUNT(*) FILTER (WHERE s.quantity_on_hand > 0 AND l.sale_price IS NULL
                                          AND l.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(l.lot_id)) AS unpriced_lot_count,
                       -- giá của lô quầy sẽ bán trước (FIFO theo hạn dùng), cùng điều kiện trang Bán hàng
                       (ARRAY_AGG(l.sale_price ORDER BY l.expiry_date, l.lot_id)
                            FILTER (WHERE s.quantity_on_hand > 0 AND l.sale_price IS NOT NULL
                                      AND l.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(l.lot_id)))[1] AS current_price
                FROM lots l
                JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                JOIN v_lot_stock s ON s.lot_id = l.lot_id
                WHERE pil.variant_id = v.variant_id AND pi.status <> 'CANCELLED'
            ) lt ON true
            LEFT JOIN LATERAL (
                -- giá quầy đang bán theo từng khối lượng: "250:120000,500:230000"
                SELECT string_agg(w.weight_g || ':' || w.sale_price, ',' ORDER BY w.weight_g) AS price_by_weight
                FROM (SELECT DISTINCT ON (l.weight_g) l.weight_g, l.sale_price
                      FROM lots l
                      JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                      JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                      JOIN v_lot_stock s ON s.lot_id = l.lot_id
                      WHERE pil.variant_id = v.variant_id AND pi.status <> 'CANCELLED'
                        AND l.weight_g IS NOT NULL AND s.quantity_on_hand > 0
                        AND l.sale_price IS NOT NULL AND l.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(l.lot_id)
                      ORDER BY l.weight_g, l.expiry_date, l.lot_id) w
            ) pw ON true
            LEFT JOIN growing_regions r ON r.region_id = v.region_id
            LEFT JOIN coffee_varieties cv ON cv.variety_id = v.variety_id
            LEFT JOIN processing_methods pm ON pm.process_id = v.process_id
            LEFT JOIN roast_levels rl ON rl.roast_level_id = v.roast_level_id
            """;

    private final VariantImageDAO imageDAO = new VariantImageDAO();

    /** UC59 - Danh sách biến thể của một sản phẩm (null = tất cả), lọc theo trạng thái. */
    public List<ProductVariant> findByProduct(Integer productId, VariantStatus status)
            throws SQLException {
        String statusValue = status == null ? null : status.name();
        String sql = SELECT + """
                WHERE (CAST(? AS integer) IS NULL OR v.product_id = ?)
                  AND (CAST(? AS text) IS NULL OR v.status = ?)
                ORDER BY v.product_id, v.display_order, v.variant_id
                """;
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            DaoSupport.setNullableInt(statement, 1, productId);
            DaoSupport.setNullableInt(statement, 2, productId);
            statement.setString(3, statusValue);
            statement.setString(4, statusValue);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<ProductVariant> variants = new ArrayList<>();
                while (resultSet.next()) {
                    variants.add(map(resultSet));
                }
                return variants;
            }
        }
    }

    /** Chi tiết biến thể kèm phương pháp pha, nốt hương và ảnh. */
    public ProductVariant findById(int variantId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement(
                     SELECT + " WHERE v.variant_id = ?")) {
            statement.setInt(1, variantId);
            ProductVariant variant;
            try (ResultSet resultSet = statement.executeQuery()) {
                if (!resultSet.next()) {
                    return null;
                }
                variant = map(resultSet);
            }
            variant.setBrewMethods(findBrewMethods(connection, variantId));
            variant.setFlavorNotes(findFlavorNotes(connection, variantId));
            variant.setImages(imageDAO.findByVariant(connection, variantId));
            return variant;
        }
    }

    /**
     * Thêm biến thể. 13/12: không nhập mã / tên; tên hiển thị tùy chọn. Đủ thuộc tính (SP một vùng: giống, sơ chế,
     * mức rang, dạng; SP blend: mức rang, dạng) và sản phẩm đang bán thì lưu ACTIVE, ngược lại DRAFT.
     */
    public int insert(ProductVariant variant) throws SQLException {
        String display = DaoSupport.optionalText(variant.getDisplayName(), "Tên hiển thị", 200);
        try (Connection connection = DaoSupport.openConnection()) {
            String type = productType(connection, variant.getProductId());
            variant.setProductType(type);
            if ("BLEND".equals(type)) {
                variant.setVarietyId(null);
                variant.setProcessId(null);
            }
            variant.setRegionId(productOrigin(connection, variant.getProductId())[1]);
            checkVarietySpecies(connection, variant.getProductId(), variant.getVarietyId());
            boolean productActive = DaoSupport.exists(connection, """
                    SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND status = 'ACTIVE')
                    """, variant.getProductId());
            String status = productActive && variant.isComplete() ? "ACTIVE" : "DRAFT";
            // variant_code / variant_name NULL -> trigger variant_rules sinh mã CD-01 và tên tự ghép
            String sql = """
                    INSERT INTO product_variants
                        (product_id, variant_code, variant_name, display_name, variety_id, process_id,
                         roast_level_id, grind_size_id, display_order, status)
                    VALUES (?, NULL, NULL, ?, ?, ?, ?, ?,
                            -- thứ tự hiển thị tự gán: cuối danh sách biến thể của sản phẩm
                            (SELECT COALESCE(MAX(display_order), 0) + 1 FROM product_variants WHERE product_id = ?),
                            ?)
                    """;
            try (PreparedStatement statement = connection.prepareStatement(sql,
                    Statement.RETURN_GENERATED_KEYS)) {
                statement.setInt(1, variant.getProductId());
                statement.setString(2, display);
                DaoSupport.setNullableInt(statement, 3, variant.getVarietyId());
                DaoSupport.setNullableInt(statement, 4, variant.getProcessId());
                DaoSupport.setNullableInt(statement, 5, variant.getRoastLevelId());
                DaoSupport.setNullableInt(statement, 6, variant.getGrindSizeId());
                statement.setInt(7, variant.getProductId());
                statement.setString(8, status);
                statement.executeUpdate();
                try (ResultSet keys = statement.getGeneratedKeys()) {
                    keys.next();
                    return keys.getInt(1);
                }
            }
        }
    }

    /** Loại sản phẩm SINGLE / BLEND (không có sản phẩm -> SINGLE). */
    private static String productType(Connection connection, Integer productId) throws SQLException {
        if (productId == null) return "SINGLE";
        return DaoSupport.exists(connection,
                "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND product_type = 'BLEND')", productId)
                ? "BLEND" : "SINGLE";
    }

    /**
     * 12/12 "Thêm dạng khác": tạo biến thể cùng loại cà phê (cùng sản phẩm, giống, sơ chế, mức rang)
     * ở dạng khác (nguyên hạt hoặc cỡ xay khác). Chép tên, 6 điểm vị, nốt hương.
     * Cách pha: đích nguyên hạt chép hết; đích xay sẵn chỉ giữ cách pha hợp cỡ xay đó
     * (brew_method_grind_sizes; cách pha chưa khai cỡ xay thì giữ). Ảnh không chép.
     * Trả về id biến thể mới.
     */
    public int addForm(int sourceVariantId, int grindSizeId) throws SQLException {
        ProductVariant source = findById(sourceVariantId);
        if (source == null) throw new IllegalArgumentException("Không tìm thấy biến thể");
        if (source.getStatus() == VariantStatus.INACTIVE) {
            throw new IllegalArgumentException("Biến thể đã ngừng bán, không tạo thêm dạng từ nó được");
        }
        if (Integer.valueOf(grindSizeId).equals(source.getGrindSizeId())) {
            throw new IllegalArgumentException("Biến thể đang là dạng này rồi, hãy chọn dạng khác");
        }
        boolean targetWhole;
        try (Connection connection = DaoSupport.openConnection()) {
            List<Boolean> g = new ArrayList<>();
            try (PreparedStatement ps = connection.prepareStatement(
                    "SELECT is_whole_bean FROM grind_sizes WHERE grind_size_id = ?")) {
                ps.setInt(1, grindSizeId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) g.add(rs.getBoolean(1));
                }
            }
            if (g.isEmpty()) throw new IllegalArgumentException("Dạng hạt / cỡ xay không hợp lệ");
            targetWhole = g.get(0);
            // Cùng loại cà phê đã có dạng này (còn kinh doanh) thì không tạo trùng
            if (DaoSupport.exists(connection, """
                    SELECT EXISTS (SELECT 1 FROM product_variants
                                   WHERE product_id = ? AND grind_size_id = ? AND status <> 'INACTIVE'
                                     AND variety_id IS NOT DISTINCT FROM CAST(? AS INT) AND process_id IS NOT DISTINCT FROM CAST(? AS INT)
                                     AND roast_level_id IS NOT DISTINCT FROM CAST(? AS INT))
                    """, source.getProductId(), grindSizeId, source.getVarietyId(), source.getProcessId(),
                    source.getRoastLevelId())) {
                throw new IllegalArgumentException("Loại cà phê này đã có dạng đó, không cần tạo thêm");
            }
        }

        ProductVariant copy = new ProductVariant();
        copy.setProductId(source.getProductId());
        copy.setDisplayName(source.getDisplayName());
        copy.setVarietyId(source.getVarietyId());
        copy.setProcessId(source.getProcessId());
        copy.setRoastLevelId(source.getRoastLevelId());
        copy.setGrindSizeId(grindSizeId);
        int newId = insert(copy);                      // mã tiếp theo của sản phẩm, tên tự ghép có dạng mới

        ProductVariant scores = new ProductVariant();
        scores.setVariantId(newId);
        scores.setAromaScore(source.getAromaScore());
        scores.setAcidityScore(source.getAcidityScore());
        scores.setSweetnessScore(source.getSweetnessScore());
        scores.setBitternessScore(source.getBitternessScore());
        scores.setBodyScore(source.getBodyScore());
        scores.setAftertasteScore(source.getAftertasteScore());
        List<Integer> noteIds = new ArrayList<>();
        for (FlavorNote note : source.getFlavorNotes()) noteIds.add(note.getFlavorNoteId());
        updateFlavorProfile(scores, noteIds);

        Map<Integer, String> brew = new LinkedHashMap<>();
        try (Connection connection = DaoSupport.openConnection()) {
            for (VariantBrewMethod method : source.getBrewMethods()) {
                boolean fits = targetWhole || !DaoSupport.exists(connection, """
                        SELECT EXISTS (SELECT 1 FROM brew_method_grind_sizes WHERE brew_method_id = ?)
                           AND NOT EXISTS (SELECT 1 FROM brew_method_grind_sizes WHERE brew_method_id = ? AND grind_size_id = ?)
                        """, method.getBrewMethodId(), method.getBrewMethodId(), grindSizeId);
                if (fits) brew.put(method.getBrewMethodId(), method.getNote());
            }
        }
        if (!brew.isEmpty()) setBrewMethods(newId, brew);
        return newId;
    }

    /**
     * UC61 + UC63 (13/12 gộp Sửa + Thông tin + Hoàn thiện nháp): sửa giống, sơ chế, mức rang, dạng, tên hiển thị,
     * chuyển sản phẩm (chỉ khi chưa nhập / bán, hoặc cùng vùng). Biến thể đã có phiếu nhập / hóa đơn thì khóa
     * thuộc tính, chỉ sửa được tên hiển thị. Mã giữ nguyên; mã nháp (DRAFT...) hoặc chuyển sản phẩm khi chưa
     * giao dịch thì sinh mã mới theo sản phẩm đích.
     */
    public boolean update(ProductVariant variant) throws SQLException {
        String display = DaoSupport.optionalText(variant.getDisplayName(), "Tên hiển thị", 200);
        int id = variant.getVariantId();
        try (Connection connection = DaoSupport.openConnection()) {
            checkTargetProduct(connection, variant.getProductId());
            Integer current = currentProductId(connection, id);
            if (current == null) return false;
            Integer target = variant.getProductId() != null ? variant.getProductId() : current;
            String type = productType(connection, target);
            variant.setProductType(type);
            if ("BLEND".equals(type)) {
                variant.setVarietyId(null);
                variant.setProcessId(null);
            }
            Integer targetRegion = "BLEND".equals(type) ? null : productOrigin(connection, target)[1];
            variant.setRegionId(targetRegion);
            boolean traded = isTraded(connection, id);
            checkLocked(connection, id, false, "region_id", targetRegion, "variety_id", variant.getVarietyId(),
                    "process_id", variant.getProcessId(), "roast_level_id", variant.getRoastLevelId(),
                    "grind_size_id", variant.getGrindSizeId());
            checkVarietySpecies(connection, target, variant.getVarietyId());
            boolean draft = DaoSupport.exists(connection,
                    "SELECT EXISTS (SELECT 1 FROM product_variants WHERE variant_id = ? AND status = 'DRAFT')", id);
            if (!draft && !variant.isComplete()) {
                throw new IllegalArgumentException("Biến thể đang bán phải đủ "
                        + ("BLEND".equals(type) ? "mức rang và dạng" : "giống, sơ chế, mức rang và dạng"));
            }
            boolean newCode = !traded && !target.equals(current);
            try (PreparedStatement statement = connection.prepareStatement("""
                     UPDATE product_variants
                     SET product_id = ?, variety_id = ?, process_id = ?, roast_level_id = ?, grind_size_id = ?,
                         display_name = ?,
                         variant_code = CASE WHEN ? OR variant_code ~* '^(VAR_)?DRAFT' THEN NULL ELSE variant_code END
                     WHERE variant_id = ?
                     """)) {
                statement.setInt(1, target);
                DaoSupport.setNullableInt(statement, 2, variant.getVarietyId());
                DaoSupport.setNullableInt(statement, 3, variant.getProcessId());
                DaoSupport.setNullableInt(statement, 4, variant.getRoastLevelId());
                DaoSupport.setNullableInt(statement, 5, variant.getGrindSizeId());
                statement.setString(6, display);
                statement.setBoolean(7, newCode);
                statement.setInt(8, id);
                return statement.executeUpdate() == 1;
            }
        }
    }

    /** [species_id, region_id] của sản phẩm; {null, null} nếu sản phẩm chưa có (VD "Hàng chờ phân loại"). */
    private static Integer[] productOrigin(Connection connection, Integer productId) throws SQLException {
        if (productId == null) {
            return new Integer[] {null, null};
        }
        try (PreparedStatement ps = connection.prepareStatement(
                "SELECT species_id, region_id FROM products WHERE product_id = ?")) {
            ps.setInt(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    throw new IllegalArgumentException("Không tìm thấy sản phẩm đã chọn");
                }
                return new Integer[] {DaoSupport.getNullableInt(rs, "species_id"), DaoSupport.getNullableInt(rs, "region_id")};
            }
        }
    }

    private static Integer currentProductId(Connection connection, int variantId) throws SQLException {
        return singleInt(connection, "SELECT product_id FROM product_variants WHERE variant_id = ?", variantId);
    }

    private static Integer singleInt(Connection connection, String sql, int id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                int value = rs.getInt(1);
                return rs.wasNull() ? null : value;
            }
        }
    }

    /** Giống phải thuộc loài của sản phẩm (sản phẩm chưa có loài thì bỏ qua). */
    private static void checkVarietySpecies(Connection connection, Integer productId, Integer varietyId)
            throws SQLException {
        if (productId == null || varietyId == null) {
            return;
        }
        if (DaoSupport.exists(connection, """
                SELECT EXISTS (SELECT 1 FROM products p, coffee_varieties cv
                               WHERE p.product_id = ? AND cv.variety_id = ?
                                 AND p.species_id IS NOT NULL AND cv.species_id <> p.species_id)
                """, productId, varietyId)) {
            throw new IllegalArgumentException("Giống cà phê không thuộc loài của sản phẩm");
        }
    }

    /**
     * Khóa sửa: biến thể đã có phiếu nhập / hóa đơn thì không đổi được vùng, giống, sơ chế,
     * mức rang và độ xay. Ô đang trống (biến thể nháp do nhập kho tự tạo) vẫn được điền lần đầu.
     * Khối lượng thuộc từng lô, không phải thuộc tính của biến thể. pairs = cột, giá trị mới, cột, giá trị mới...
     * Tên cột chỉ lấy từ hằng trong lớp này, không lấy từ request.
     * @param keepNull true = giá trị mới null nghĩa là "không đổi" (assign / hoàn thiện nháp)
     */
    private static void checkLocked(Connection connection, int variantId, boolean keepNull, Object... pairs)
            throws SQLException {
        if (!isTraded(connection, variantId)) {
            return;
        }
        StringBuilder where = new StringBuilder("FALSE");
        List<Object> params = new ArrayList<>();
        params.add(variantId);
        for (int i = 0; i < pairs.length; i += 2) {
            if (keepNull && pairs[i + 1] == null) continue;
            where.append(" OR (").append(pairs[i])
                 .append(" IS DISTINCT FROM CAST(? AS integer))");
            params.add(pairs[i + 1]);
        }
        if (DaoSupport.exists(connection, "SELECT EXISTS (SELECT 1 FROM product_variants WHERE variant_id = ? AND ("
                + where + "))", params.toArray())) {
            throw new IllegalStateException("Biến thể đã có phiếu nhập hoặc hóa đơn nên không đổi được vùng trồng, "
                    + "giống, sơ chế, mức rang và độ xay (các túi đã nhập thuộc quy cách cũ). "
                    + "Khối lượng được quản lý riêng theo từng lô. Cần quy cách khác thì hãy thêm biến thể mới.");
        }
    }

    /** Biến thể đã phát sinh nhập / bán chưa. */
    private static boolean isTraded(Connection connection, int variantId) throws SQLException {
        return DaoSupport.exists(connection, """
                SELECT EXISTS (SELECT 1 FROM purchase_invoice_lines WHERE variant_id = ?)
                    OR EXISTS (SELECT 1 FROM sales_invoice_lines WHERE variant_id = ?)
                """, variantId, variantId);
    }

    /** Sản phẩm đích khi chuyển biến thể sang sản phẩm khác: phải tồn tại. null = không đổi sản phẩm. */
    private static void checkTargetProduct(Connection connection, Integer productId) throws SQLException {
        if (productId != null && !DaoSupport.exists(connection,
                "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ?)", productId)) {
            throw new IllegalArgumentException("Không tìm thấy sản phẩm đã chọn");
        }
    }

    /**
     * UC62 - Xóa biến thể khi chưa phát sinh nhập / bán; ảnh, nốt hương, gợi ý pha xóa cùng giao dịch.
     * @return danh sách public_id ảnh đã xóa (để xóa tiếp trên Cloudinary), null nếu không có biến thể
     */
    public List<String> delete(int variantId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.inTransaction(connection, c -> {
                if (isTraded(c, variantId)) {
                    throw new IllegalStateException(
                            "Biến thể đã có phiếu nhập hoặc hóa đơn, không thể xóa. Hãy ngừng bán biến thể.");
                }
                if (DaoSupport.exists(c, """
                        SELECT EXISTS (SELECT 1 FROM supplier_item_mappings WHERE variant_id = ?)
                        """, variantId)) {
                    throw new IllegalStateException("Biến thể đang được ánh xạ mã hàng nhà cung cấp, "
                            + "không thể xóa. Hãy ngừng bán biến thể.");
                }
                List<String> publicIds = new ArrayList<>();
                try (PreparedStatement statement = c.prepareStatement(
                        "DELETE FROM variant_images WHERE variant_id = ? RETURNING public_id")) {
                    statement.setInt(1, variantId);
                    try (ResultSet resultSet = statement.executeQuery()) {
                        while (resultSet.next()) {
                            publicIds.add(resultSet.getString(1));
                        }
                    }
                }
                DaoSupport.update(c, "DELETE FROM variant_flavor_notes WHERE variant_id = ?", variantId);
                DaoSupport.update(c, "DELETE FROM variant_brew_methods WHERE variant_id = ?", variantId);
                int deleted = DaoSupport.update(c,
                        "DELETE FROM product_variants WHERE variant_id = ?", variantId);
                return deleted == 1 ? publicIds : null;
            });
        }
    }

    /**
     * UC63 - Hoàn thiện biến thể nháp (thường do nhập kho tự sinh): bổ sung đủ thuộc tính, có thể chuyển khỏi
     * "Hàng chờ phân loại". Biến thể vẫn DRAFT, kích hoạt để bán bằng UC64.
     */
    public boolean completeDraft(ProductVariant variant) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            Integer target = variant.getProductId() != null ? variant.getProductId()
                    : currentProductId(connection, variant.getVariantId());
            if (DaoSupport.exists(connection, "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND product_code = ?)",
                    target, HOLDING_PRODUCT_CODE)) {
                throw new IllegalArgumentException("Chuyển biến thể sang đúng sản phẩm trước khi hoàn thiện");
            }
            variant.setProductType(productType(connection, target));
            if ("BLEND".equals(variant.getProductType())) {
                variant.setVarietyId(null);
                variant.setProcessId(null);
            }
            variant.setRegionId("BLEND".equals(variant.getProductType()) ? null : productOrigin(connection, target)[1]);
        }
        if (!variant.isComplete()) {
            throw new IllegalArgumentException("BLEND".equals(variant.getProductType())
                    ? "Cần chọn đủ mức rang và dạng" : "Cần chọn đủ giống, phương pháp sơ chế, mức rang và dạng");
        }
        return update(variant);
    }

    /** UC64 - Kích hoạt biến thể: cần đủ vùng (từ sản phẩm), giống, sơ chế, rang, độ xay và sản phẩm cha đang kinh doanh. */
    public boolean activate(int variantId) throws SQLException {
        ProductVariant variant = findById(variantId);
        if (variant == null) {
            return false;
        }
        if (!variant.isComplete()) {
            throw new IllegalStateException("BLEND".equals(variant.getProductType())
                    ? "Biến thể chưa đủ mức rang và dạng"
                    : "Biến thể chưa đủ giống, phương pháp sơ chế, mức rang, dạng (hoặc sản phẩm chưa có vùng trồng)");
        }
        try (Connection connection = DaoSupport.openConnection()) {
            if (DaoSupport.exists(connection, """
                    SELECT EXISTS (SELECT 1 FROM product_variants v JOIN products p ON p.product_id = v.product_id
                                   WHERE v.variant_id = ? AND p.product_code = ?)
                    """, variantId, HOLDING_PRODUCT_CODE)) {
                throw new IllegalStateException("Biến thể đang nằm ở sản phẩm \"Hàng chờ phân loại\". "
                        + "Chuyển sang đúng sản phẩm trước khi mở bán.");
            }
            if (variant.getUnpricedLotCount() != null && variant.getUnpricedLotCount() > 0) {
                throw new IllegalStateException("Có " + variant.getUnpricedLotCount() + " lô còn hàng chưa có giá. "
                        + "Đặt giá cho các lô (tab \"Lô & giá bán\") trước khi mở bán.");
            }
            int changed = DaoSupport.update(connection, """
                    UPDATE product_variants v SET status = 'ACTIVE',
                           -- mã nháp do nhập kho tự tạo -> trigger sinh mã chính thức (VD CD-03)
                           variant_code = CASE WHEN v.variant_code ~* '^(VAR_)?DRAFT' THEN NULL ELSE v.variant_code END
                    FROM products p
                    WHERE v.variant_id = ? AND p.product_id = v.product_id
                      AND p.status = 'ACTIVE' AND v.status <> 'ACTIVE'
                    """, variantId);
            if (changed == 0 && variant.getStatus() != VariantStatus.ACTIVE) {
                throw new IllegalStateException(
                        "Biến thể đã ngừng bán, hãy bán lại biến thể trước");
            }
            return true;
        }
    }

    /**
     * Tồn theo khối lượng của biến thể (mỗi khối lượng = 1 loại túi), kèm tồn tối thiểu
     * (tự động theo khối lượng hoặc chủ đã sửa) và cờ tồn thấp / hết hàng.
     */
    public List<Map<String, Object>> findWeightStock(int variantId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement("""
                     SELECT s.weight_g, s.quantity_on_hand, s.min_stock_level, s.is_auto_min,
                            s.sellable_qty, s.reserved_qty, s.unpriced_qty, s.dispose_qty, s.pending_qty,
                            s.is_low_stock, s.is_out_of_stock, fn_default_min_stock(s.weight_g) AS auto_min,
                            (SELECT string_agg(l.lot_code || ': ' || ls.quantity_on_hand, ' + ' ORDER BY l.expiry_date)
                             FROM lots l
                             JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                             JOIN v_lot_stock ls ON ls.lot_id = l.lot_id
                             WHERE pil.variant_id = s.variant_id AND l.weight_g = s.weight_g
                               AND ls.quantity_on_hand > 0 AND l.expiry_date >= CURRENT_DATE) AS lot_breakdown
                     FROM v_variant_weight_stock s
                     WHERE s.variant_id = ?
                     ORDER BY s.weight_g
                     """)) {
            statement.setInt(1, variantId);
            try (ResultSet rs = statement.executeQuery()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new java.util.LinkedHashMap<>();
                    row.put("weightG", rs.getInt("weight_g"));
                    row.put("quantityOnHand", rs.getInt("quantity_on_hand"));
                    row.put("sellableQty", rs.getInt("sellable_qty"));
                    row.put("reservedQty", rs.getInt("reserved_qty"));
                    row.put("unpricedQty", rs.getInt("unpriced_qty"));
                    row.put("disposeQty", rs.getInt("dispose_qty"));
                    row.put("pendingQty", rs.getInt("pending_qty"));
                    row.put("minStockLevel", rs.getInt("min_stock_level"));
                    row.put("autoMin", rs.getInt("auto_min"));
                    row.put("isAutoMin", rs.getBoolean("is_auto_min"));
                    row.put("lowStock", rs.getBoolean("is_low_stock"));
                    row.put("outOfStock", rs.getBoolean("is_out_of_stock"));
                    row.put("lotBreakdown", rs.getString("lot_breakdown"));
                    rows.add(row);
                }
                return rows;
            }
        }
    }

    /**
     * Sửa tồn tối thiểu của 1 khối lượng; minStockLevel = null hoặc bằng mức tự động -> về tự động (xóa dòng).
     */
    public void setWeightMinStock(int variantId, int weightG, Integer minStockLevel) throws SQLException {
        if (weightG <= 0) {
            throw new IllegalArgumentException("Khối lượng không hợp lệ");
        }
        if (minStockLevel != null && minStockLevel < 0) {
            throw new IllegalArgumentException("Tồn tối thiểu không được âm");
        }
        try (Connection connection = DaoSupport.openConnection()) {
            DaoSupport.inTransaction(connection, c -> {
                DaoSupport.update(c, "DELETE FROM variant_weight_min_stock WHERE variant_id = ? AND weight_g = ?",
                        variantId, weightG);
                if (minStockLevel != null) {
                    DaoSupport.update(c, """
                            INSERT INTO variant_weight_min_stock (variant_id, weight_g, min_stock_level)
                            SELECT ?, ?, ? WHERE ? <> fn_default_min_stock(?)
                            """, variantId, weightG, minStockLevel, minStockLevel, weightG);
                }
                return null;
            });
        }
    }

    /** Sản phẩm chứa hàng tự tạo khi nhập kho (PurchaseInvoiceController) chờ chuyển sang đúng sản phẩm. */
    public static final String HOLDING_PRODUCT_CODE = "CHO-PHAN-LOAI";

    /** Mã nháp do nhập kho tự sinh: DRAFT..., VAR_DRAFT_... */
    static boolean isDraftCode(String code) {
        return code != null && code.toUpperCase().matches("^(VAR_)?DRAFT.*");
    }

    /** UC65 - Ngừng kinh doanh biến thể (chuyển INACTIVE); tồn kho, lô và lịch sử giá vẫn giữ. */
    public boolean deactivate(int variantId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.update(connection, """
                    UPDATE product_variants SET status = 'INACTIVE'
                    WHERE variant_id = ? AND status <> 'INACTIVE'
                    """, variantId) == 1;
        }
    }

    /** UC66 - Gán vùng trồng cho biến thể. */
    public boolean assignRegion(int variantId, int regionId) throws SQLException {
        throw new IllegalStateException("Vùng trồng lấy theo sản phẩm. Sửa vùng ở sản phẩm.");
    }

    /** UC67 - Gán giống cà phê cho biến thể. */
    public boolean assignVariety(int variantId, int varietyId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            checkVarietySpecies(connection, currentProductId(connection, variantId), varietyId);
        }
        return assign("variety_id", variantId, varietyId);
    }

    /** UC68 - Gán phương pháp sơ chế cho biến thể. */
    public boolean assignProcessingMethod(int variantId, int processId) throws SQLException {
        return assign("process_id", variantId, processId);
    }

    /** UC69 - Gán mức rang cho biến thể. */
    public boolean assignRoastLevel(int variantId, int roastLevelId) throws SQLException {
        return assign("roast_level_id", variantId, roastLevelId);
    }

    private boolean assign(String column, int variantId, int value) throws SQLException {
        // column chỉ nhận từ 4 hằng ở trên, không lấy từ request nên không có SQL injection
        try (Connection connection = DaoSupport.openConnection()) {
            checkLocked(connection, variantId, false, column, value);
            // 13/12 tên tự ghép do trigger variant_rules cập nhật; mã giữ nguyên
            return DaoSupport.update(connection,
                    "UPDATE product_variants SET " + column + " = ? WHERE variant_id = ?", value, variantId) == 1;
        }
    }

    /**
     * UC70 - Gán "Gợi ý nổi bật" (12/12: cách pha đầy đủ tự suy từ cỡ xay, xem v_variant_brew). Map truyền vào là trạng thái cuối cùng:
     * khóa = brew_method_id, giá trị = ghi chú (có thể rỗng). Phương pháp pha không còn trong map bị bỏ.
     */
    public void setBrewMethods(int variantId, Map<Integer, String> notesByBrewMethod)
            throws SQLException {
        for (String note : notesByBrewMethod.values()) {
            DaoSupport.optionalText(note, "Ghi chú phương pháp pha", 500);
        }
        // 12/12 Gợi ý nổi bật: tối đa 3; cách pha phải hợp dạng của biến thể (trigger variant_brew_check kiểm thêm)
        if (notesByBrewMethod.size() > 3) throw new IllegalArgumentException("Gợi ý nổi bật tối đa 3 cách pha");
        try (Connection connection = DaoSupport.openConnection()) {
            DaoSupport.inTransaction(connection, c -> {
                try (PreparedStatement statement = c.prepareStatement("""
                        DELETE FROM variant_brew_methods
                        WHERE variant_id = ? AND NOT (brew_method_id = ANY (?))
                        """)) {
                    statement.setInt(1, variantId);
                    statement.setArray(2, c.createArrayOf("integer",
                            notesByBrewMethod.keySet().toArray(new Integer[0])));
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = c.prepareStatement("""
                        INSERT INTO variant_brew_methods (variant_id, brew_method_id, note)
                        VALUES (?, ?, ?)
                        ON CONFLICT (variant_id, brew_method_id) DO UPDATE SET note = EXCLUDED.note
                        """)) {
                    for (Map.Entry<Integer, String> entry : notesByBrewMethod.entrySet()) {
                        statement.setInt(1, variantId);
                        statement.setInt(2, entry.getKey());
                        statement.setString(3,
                                DaoSupport.optionalText(entry.getValue(), "Ghi chú phương pháp pha", 500));
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
                return null;
            });
        }
    }

    /**
     * UC71 - Cập nhật hồ sơ hương vị: 6 điểm cảm quan (1..10, null = chưa chấm)
     * và tập nốt hương (trạng thái cuối cùng).
     */
    public boolean updateFlavorProfile(ProductVariant scores, Collection<Integer> flavorNoteIds)
            throws SQLException {
        Integer[] values = {scores.getAromaScore(), scores.getAcidityScore(),
                scores.getSweetnessScore(), scores.getBitternessScore(), scores.getBodyScore(),
                scores.getAftertasteScore()};
        for (Integer value : values) {
            if (value != null && (value < 1 || value > 10)) {
                throw new IllegalArgumentException("Điểm cảm quan phải từ 1 đến 10");
            }
        }
        Set<Integer> noteIds = new LinkedHashSet<>(flavorNoteIds);
        int variantId = scores.getVariantId();
        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.inTransaction(connection, c -> {
                try (PreparedStatement statement = c.prepareStatement("""
                        UPDATE product_variants
                        SET aroma_score = ?, acidity_score = ?, sweetness_score = ?,
                            bitterness_score = ?, body_score = ?, aftertaste_score = ?
                        WHERE variant_id = ?
                        """)) {
                    for (int index = 0; index < values.length; index++) {
                        DaoSupport.setNullableInt(statement, index + 1, values[index]);
                    }
                    statement.setInt(7, variantId);
                    if (statement.executeUpdate() != 1) {
                        return false;
                    }
                }
                try (PreparedStatement statement = c.prepareStatement("""
                        DELETE FROM variant_flavor_notes
                        WHERE variant_id = ? AND NOT (flavor_note_id = ANY (?))
                        """)) {
                    statement.setInt(1, variantId);
                    statement.setArray(2, c.createArrayOf("integer", noteIds.toArray(new Integer[0])));
                    statement.executeUpdate();
                }
                try (PreparedStatement statement = c.prepareStatement("""
                        INSERT INTO variant_flavor_notes (variant_id, flavor_note_id)
                        VALUES (?, ?) ON CONFLICT DO NOTHING
                        """)) {
                    for (Integer noteId : noteIds) {
                        statement.setInt(1, variantId);
                        statement.setInt(2, noteId);
                        statement.addBatch();
                    }
                    statement.executeBatch();
                }
                return true;
            });
        }
    }

    private List<VariantBrewMethod> findBrewMethods(Connection connection, int variantId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT vbm.variant_id, vbm.brew_method_id, vbm.note, bm.method_name,
                       bm.coffee_water_ratio, bm.water_temp_c, bm.brew_time
                FROM variant_brew_methods vbm
                JOIN brew_methods bm ON bm.brew_method_id = vbm.brew_method_id
                WHERE vbm.variant_id = ?
                ORDER BY bm.method_name
                """)) {
            statement.setInt(1, variantId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<VariantBrewMethod> list = new ArrayList<>();
                while (resultSet.next()) {
                    VariantBrewMethod item = new VariantBrewMethod();
                    item.setVariantId(resultSet.getInt("variant_id"));
                    item.setBrewMethodId(resultSet.getInt("brew_method_id"));
                    item.setNote(resultSet.getString("note"));
                    item.setMethodName(resultSet.getString("method_name"));
                    item.setCoffeeWaterRatio(resultSet.getString("coffee_water_ratio"));
                    item.setWaterTempC(resultSet.getString("water_temp_c"));
                    item.setBrewTime(resultSet.getString("brew_time"));
                    list.add(item);
                }
                return list;
            }
        }
    }

    private List<FlavorNote> findFlavorNotes(Connection connection, int variantId)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("""
                SELECT fn.flavor_note_id, fn.note_name, fn.category
                FROM variant_flavor_notes vfn
                JOIN flavor_notes fn ON fn.flavor_note_id = vfn.flavor_note_id
                WHERE vfn.variant_id = ?
                ORDER BY fn.category, fn.note_name
                """)) {
            statement.setInt(1, variantId);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<FlavorNote> list = new ArrayList<>();
                while (resultSet.next()) {
                    FlavorNote note = new FlavorNote();
                    note.setFlavorNoteId(resultSet.getInt("flavor_note_id"));
                    note.setNoteName(resultSet.getString("note_name"));
                    note.setCategory(resultSet.getString("category"));
                    list.add(note);
                }
                return list;
            }
        }
    }

    private static ProductVariant map(ResultSet resultSet) throws SQLException {
        ProductVariant variant = new ProductVariant();
        variant.setVariantId(resultSet.getInt("variant_id"));
        variant.setProductId(resultSet.getInt("product_id"));
        variant.setVariantCode(resultSet.getString("variant_code"));
        variant.setVariantName(resultSet.getString("variant_name"));
        variant.setRegionId(DaoSupport.getNullableInt(resultSet, "region_id"));
        variant.setVarietyId(DaoSupport.getNullableInt(resultSet, "variety_id"));
        variant.setProcessId(DaoSupport.getNullableInt(resultSet, "process_id"));
        variant.setRoastLevelId(DaoSupport.getNullableInt(resultSet, "roast_level_id"));
        variant.setAromaScore(DaoSupport.getNullableInt(resultSet, "aroma_score"));
        variant.setAcidityScore(DaoSupport.getNullableInt(resultSet, "acidity_score"));
        variant.setSweetnessScore(DaoSupport.getNullableInt(resultSet, "sweetness_score"));
        variant.setBitternessScore(DaoSupport.getNullableInt(resultSet, "bitterness_score"));
        variant.setBodyScore(DaoSupport.getNullableInt(resultSet, "body_score"));
        variant.setAftertasteScore(DaoSupport.getNullableInt(resultSet, "aftertaste_score"));
        variant.setDisplayOrder(resultSet.getInt("display_order"));
        variant.setStatus(VariantStatus.valueOf(resultSet.getString("status")));
        variant.setCreatedAt(DaoSupport.getTime(resultSet, "created_at"));
        variant.setProductName(resultSet.getString("product_name"));
        variant.setProductType(resultSet.getString("product_type"));
        variant.setDisplayName(resultSet.getString("display_name"));
        variant.setRegionName(resultSet.getString("region_name"));
        variant.setVarietyName(resultSet.getString("variety_name"));
        variant.setProcessName(resultSet.getString("process_name"));
        variant.setRoastName(resultSet.getString("roast_name"));
        variant.setGrindSizeId(DaoSupport.getNullableInt(resultSet, "grind_size_id"));
        variant.setGrindName(resultSet.getString("grind_name"));
        variant.setWholeBean((Boolean) resultSet.getObject("is_whole_bean"));
        variant.setQuantityOnHand(resultSet.getInt("quantity_on_hand"));
        variant.setSellableQty(resultSet.getInt("sellable_qty"));
        variant.setPendingQty(resultSet.getInt("pending_qty"));
        variant.setLowStock(resultSet.getBoolean("is_low_stock"));
        variant.setOutOfStock(resultSet.getBoolean("is_out_of_stock"));
        variant.setLotCount(resultSet.getInt("lot_count"));
        variant.setUnpricedLotCount(resultSet.getInt("unpriced_lot_count"));
        variant.setCurrentPrice(resultSet.getBigDecimal("current_price"));
        variant.setPriceByWeight(resultSet.getString("price_by_weight"));
        variant.setTraded(resultSet.getBoolean("traded"));
        return variant;
    }

    // ------------------------------------------------------------------ 12/12 điểm vị ước tính

    /**
     * 12/12 Điểm vị ước tính: 5 + cộng trừ theo loài, giống, sơ chế, mức rang, độ cao (bảng flavor_modifiers),
     * kẹp 1..10. Khóa giống tên trường điểm của biến thể (aromaScore...) + detail = các yếu tố đã tính.
     */
    /**
     * 14/12 Độ hợp vị của hạt với từng cách pha (fn_taste_fit: so thân, độ chua, mức rang với cách pha):
     * [{brewMethodId, tasteFit: GREAT | GOOD | POOR}]. Dùng ở tab Gợi ý nổi bật.
     */
    public List<Map<String, Object>> tasteFits(int variantId) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement ps = connection.prepareStatement(
                     "SELECT brew_method_id, fn_taste_fit(?, brew_method_id) FROM brew_methods")) {
            ps.setInt(1, variantId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("brewMethodId", rs.getInt(1));
                    m.put("tasteFit", rs.getString(2));
                    list.add(m);
                }
            }
        }
        return list;
    }

    public Map<String, Object> flavorEstimate(int variantId) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement ps = connection.prepareStatement("SELECT * FROM fn_flavor_estimate(?)")) {
            ps.setInt(1, variantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    m.put("aromaScore", rs.getInt("aroma"));
                    m.put("acidityScore", rs.getInt("acidity"));
                    m.put("sweetnessScore", rs.getInt("sweetness"));
                    m.put("bitternessScore", rs.getInt("bitterness"));
                    m.put("bodyScore", rs.getInt("body"));
                    m.put("aftertasteScore", rs.getInt("aftertaste"));
                    m.put("detail", rs.getString("detail"));
                }
            }
        }
        return m;
    }

}
