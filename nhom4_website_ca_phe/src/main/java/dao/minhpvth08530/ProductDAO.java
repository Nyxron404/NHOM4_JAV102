package dao.minhpvth08530;

import models.enums.ActiveStatus;
import models.minhpvth08530.Product;

import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Truy cập bảng products — UC51..UC58.
 * Sản phẩm = 1 loài + 1 vùng trồng (chặn trùng bằng ux_products_species_region);
 * tên mặc định "Cà phê + loài + vùng", mã mặc định "LOÀI-VÙNG". Biến thể lấy vùng từ sản phẩm.
 */
public class ProductDAO {

    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Tổng hợp mỗi sản phẩm cho danh sách bên trái: số biến thể theo trạng thái, số biến thể
     * quầy bán được thật (cùng điều kiện trang Bán hàng: lô có giá, còn hàng, HSD sau fn_sell_cutoff()),
     * số biến thể hết hàng / tồn thấp và số lô còn hàng nhưng chưa có giá.
     */
    private static final String SELECT = """
            SELECT p.product_id, p.product_code, p.product_name, p.description, p.qr_token,
                   p.status, p.created_at, p.species_id, p.region_id, p.product_type, p.short_code,
                   -- 13/12 số NCC dùng được (đủ thông tin, đúng vùng) của sản phẩm
                   (SELECT COUNT(*) FROM product_suppliers x
                    WHERE x.product_id = p.product_id AND fn_supplier_usable(x.supplier_id, x.product_id)) AS supplier_count,
                   MIN(cs.species_name) AS species_name, MIN(gr.region_name) AS region_name,
                   COUNT(v.variant_id) AS variant_count,
                   COUNT(v.variant_id) FILTER (WHERE v.status = 'ACTIVE') AS active_variant_count,
                   COUNT(v.variant_id) FILTER (WHERE v.status = 'DRAFT') AS draft_variant_count,
                   COUNT(v.variant_id) FILTER (WHERE v.status = 'ACTIVE' AND ls.sellable) AS sellable_variant_count,
                   COUNT(v.variant_id) FILTER (WHERE v.status = 'ACTIVE' AND ws.out_of_stock) AS out_of_stock_count,
                   COUNT(v.variant_id) FILTER (WHERE v.status = 'ACTIVE' AND ws.low_stock
                                                 AND NOT ws.out_of_stock) AS low_stock_count,
                   COALESCE(SUM(ls.unpriced_lot_count) FILTER (WHERE v.status <> 'INACTIVE'), 0) AS unpriced_lot_count,
                   COALESCE(SUM(ws.quantity_on_hand), 0) AS quantity_on_hand,
                   -- 13/12 Bán được (như POS) và chờ xử lý (chưa giá + chờ hủy), chỉ biến thể chưa ngừng
                   COALESCE(SUM(ws.sellable_qty) FILTER (WHERE v.status <> 'INACTIVE'), 0) AS sellable_qty,
                   COALESCE(SUM(ws.pending_qty) FILTER (WHERE v.status <> 'INACTIVE'), 0) AS pending_qty,
                   COALESCE(SUM(ws.sellable_grams) FILTER (WHERE v.status <> 'INACTIVE'), 0) AS sellable_g
            FROM products p
            LEFT JOIN coffee_species cs ON cs.species_id = p.species_id
            LEFT JOIN growing_regions gr ON gr.region_id = p.region_id
            LEFT JOIN product_variants v ON v.product_id = p.product_id
            LEFT JOIN (SELECT variant_id, SUM(quantity_on_hand) AS quantity_on_hand,
                              SUM(sellable_qty) AS sellable_qty, SUM(pending_qty) AS pending_qty,
                              SUM(sellable_qty * weight_g) AS sellable_grams,
                              BOOL_OR(is_low_stock) AS low_stock, BOOL_OR(is_out_of_stock) AS out_of_stock
                       FROM v_variant_weight_stock GROUP BY variant_id) ws ON ws.variant_id = v.variant_id
            LEFT JOIN (SELECT pil.variant_id,
                              COUNT(*) FILTER (WHERE s.quantity_on_hand > 0 AND l.sale_price IS NULL
                                                 AND l.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(l.lot_id)) AS unpriced_lot_count,
                              BOOL_OR(l.sale_price IS NOT NULL AND s.quantity_on_hand > 0
                                      AND l.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(l.lot_id)) AS sellable
                       FROM lots l
                       JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                       JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                       JOIN v_lot_stock s ON s.lot_id = l.lot_id
                       WHERE pi.status <> 'CANCELLED'
                       GROUP BY pil.variant_id) ls ON ls.variant_id = v.variant_id
            """;

    /** Tên / mã sản phẩm khớp từ khóa k.key (gõ không dấu vẫn khớp). */
    private static final String PRODUCT_MATCH = """
            (f_search_key(p.product_name) LIKE '%' || f_search_key(k.key) || '%'
             OR p.product_code ILIKE '%' || k.key || '%')
            """;

    /** Biến thể mv khớp từ khóa k.key: mã (CD-BW-12), tên, giống, sơ chế, mức rang. */
    private static final String VARIANT_MATCH = """
            (mv.variant_code ILIKE '%' || k.key || '%'
             OR f_search_key(COALESCE(mv.variant_name, '') || ' ' || COALESCE(cv.variety_name, '') || ' '
                             || COALESCE(pm.process_name, '') || ' ' || COALESCE(rl.roast_name, ''))
                LIKE '%' || f_search_key(k.key) || '%')
            """;

    private static final String VARIANT_MATCH_JOINS = """
            LEFT JOIN coffee_varieties cv ON cv.variety_id = mv.variety_id
            LEFT JOIN processing_methods pm ON pm.process_id = mv.process_id
            LEFT JOIN roast_levels rl ON rl.roast_level_id = mv.roast_level_id
            """;

    /** Kiểu sắp xếp danh sách. */
    public enum Sort { NEW, NAME, ISSUE }

    /** Số biến thể tối đa hiện dưới mỗi sản phẩm khi tìm theo biến thể. */
    private static final int MAX_MATCHED_VARIANTS = 5;

    /**
     * UC51 + UC52 + UC53 - Danh sách sản phẩm, tìm theo từ khóa, lọc theo trạng thái và sắp xếp.
     * <ul>
     *   <li>Từ khóa khớp tên (không dấu) / mã sản phẩm, hoặc mã / tên / giống / sơ chế / mức rang của biến thể.
     *       Sản phẩm chỉ khớp nhờ biến thể sẽ kèm danh sách biến thể khớp (matchedVariants).</li>
     *   <li>issueOnly = chỉ sản phẩm đang kinh doanh có việc cần xử lý (hết hàng, tồn thấp, lô chưa giá, biến thể nháp).</li>
     *   <li>"Hàng chờ phân loại" luôn ở đầu và chỉ hiện khi có biến thể chờ phân loại.</li>
     * </ul>
     */
    public List<Product> findAll(String keyword, ActiveStatus status, boolean issueOnly, Sort sort)
            throws SQLException {
        String key = keyword == null || keyword.isBlank() ? null : keyword.strip();
        String statusValue = status == null ? null : status.name();
        Sort order = sort == null ? Sort.NEW : sort;
        String sql = "WITH k AS (SELECT CAST(? AS text) AS key)\n" + SELECT + """
                CROSS JOIN k
                WHERE (k.key IS NULL OR %s
                       OR EXISTS (SELECT 1 FROM product_variants mv
                                  %s
                                  WHERE mv.product_id = p.product_id AND %s))
                  AND (CAST(? AS text) IS NULL OR p.status = ?)
                GROUP BY p.product_id
                ORDER BY (p.product_code = '%s') DESC,   -- "Hàng chờ phân loại" ghim đầu
                         %s
                """.formatted(PRODUCT_MATCH, VARIANT_MATCH_JOINS, VARIANT_MATCH,
                ProductVariantDAO.HOLDING_PRODUCT_CODE,
                order == Sort.NAME ? "f_search_key(p.product_name), p.product_id"
                        : "p.created_at DESC, p.product_id DESC");   // mặc định: mới thêm lên đầu
        List<Product> products = new ArrayList<>();
        try (Connection connection = DaoSupport.openConnection()) {
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, key);
                statement.setString(2, statusValue);
                statement.setString(3, statusValue);
                try (ResultSet resultSet = statement.executeQuery()) {
                    while (resultSet.next()) {
                        Product product = map(resultSet);
                        if (Boolean.TRUE.equals(product.getHolding()) && product.getVariantCount() == 0) {
                            continue;   // không có hàng chờ phân loại thì ẩn
                        }
                        if (issueOnly && product.getIssueCount() == 0) {
                            continue;
                        }
                        products.add(product);
                    }
                }
            }
            if (key != null && !products.isEmpty()) {
                attachMatchedVariants(connection, key, products);
            }
        }
        if (order == Sort.ISSUE) {
            products.sort(Comparator
                    .comparing((Product p) -> !Boolean.TRUE.equals(p.getHolding()))
                    .thenComparing(Product::getIssueCount, Comparator.reverseOrder())
                    .thenComparing(p -> p.getProductName().toLowerCase()));
        }
        return products;
    }

    /** Gắn các biến thể khớp từ khóa cho sản phẩm mà tên / mã sản phẩm không khớp. */
    private static void attachMatchedVariants(Connection connection, String key, List<Product> products)
            throws SQLException {
        Map<Integer, Product> byId = new HashMap<>();
        for (Product product : products) {
            byId.put(product.getProductId(), product);
        }
        String sql = "WITH k AS (SELECT CAST(? AS text) AS key)\n" + """
                SELECT mv.product_id, mv.variant_id, mv.variant_code, mv.variant_name, mv.status
                FROM product_variants mv
                JOIN products p ON p.product_id = mv.product_id
                %s
                CROSS JOIN k
                WHERE NOT %s AND %s
                ORDER BY mv.product_id, mv.display_order, mv.variant_id
                """.formatted(VARIANT_MATCH_JOINS, PRODUCT_MATCH, VARIANT_MATCH);
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, key);
            try (ResultSet resultSet = statement.executeQuery()) {
                while (resultSet.next()) {
                    Product product = byId.get(resultSet.getInt("product_id"));
                    if (product == null || product.getMatchedVariants().size() >= MAX_MATCHED_VARIANTS) {
                        continue;
                    }
                    Map<String, Object> variant = new LinkedHashMap<>();
                    variant.put("variantId", resultSet.getInt("variant_id"));
                    variant.put("variantCode", resultSet.getString("variant_code"));
                    variant.put("variantName", resultSet.getString("variant_name"));
                    variant.put("status", resultSet.getString("status"));
                    product.getMatchedVariants().add(variant);
                }
            }
        }
    }

    /** Giữ chữ ký cũ: danh sách, tìm, lọc theo trạng thái, mới thêm lên đầu. */
    public List<Product> findAll(String keyword, ActiveStatus status) throws SQLException {
        return findAll(keyword, status, false, Sort.NEW);
    }

    /** UC51 - Xem danh sách sản phẩm. */
    public List<Product> findAll() throws SQLException {
        return findAll(null, null);
    }

    /** UC52 - Tìm kiếm sản phẩm theo tên (không dấu) hoặc mã. */
    public List<Product> search(String keyword) throws SQLException {
        return findAll(keyword, null);
    }

    /** UC53 - Lọc sản phẩm theo trạng thái. */
    public List<Product> filterByStatus(ActiveStatus status) throws SQLException {
        return findAll(null, status);
    }

    /** UC54 - Xem chi tiết sản phẩm (biến thể lấy qua ProductVariantDAO.findByProduct). */
    public Product findById(int productId) throws SQLException {
        String sql = SELECT + " WHERE p.product_id = ? GROUP BY p.product_id";
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setInt(1, productId);
            try (ResultSet resultSet = statement.executeQuery()) {
                return resultSet.next() ? map(resultSet) : null;
            }
        }
    }

    /**
     * UC55 - Thêm sản phẩm; qr_token sinh ngẫu nhiên cho trang QR của sản phẩm.
     * 13/12 Loại: SINGLE (một vùng, bắt buộc loài + vùng) hoặc BLEND (không loài / vùng, khai thành phần sau).
     * Mã ngắn (đầu mã biến thể, VD CD) do trigger product_short_code tự đặt.
     */
    public int insert(Product product) throws SQLException {
        boolean blend = "BLEND".equals(product.getProductType());
        if (blend) {
            product.setSpeciesId(null);
            product.setRegionId(null);
        } else if (product.getSpeciesId() == null || product.getRegionId() == null) {
            throw new IllegalArgumentException("Chọn loài cà phê và vùng trồng");
        }
        String name = DaoSupport.requiredText(product.getProductName(), "Tên sản phẩm", 200);
        String description = DaoSupport.optionalText(product.getDescription(), "Mô tả", 5000);
        String sql = """
                INSERT INTO products (product_code, product_name, description, qr_token, species_id, region_id, product_type)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection connection = DaoSupport.openConnection()) {
          // Mã nhóm để trống -> tự tạo theo tên (VD "Cà phê Robusta Khe Sanh" -> "ROBUSTA-KHE-SANH")
          String code = DaoSupport.codeOrAuto(connection, product.getProductCode(), name, "Mã sản phẩm",
                  "NHOM", "SELECT EXISTS (SELECT 1 FROM products WHERE product_code = ?)");
          try (PreparedStatement statement = connection.prepareStatement(sql,
                     Statement.RETURN_GENERATED_KEYS)) {
            statement.setString(1, code);
            statement.setString(2, name);
            statement.setString(3, description);
            statement.setString(4, newQrToken());
            DaoSupport.setNullableInt(statement, 5, product.getSpeciesId());
            DaoSupport.setNullableInt(statement, 6, product.getRegionId());
            statement.setString(7, blend ? "BLEND" : "SINGLE");
            statement.executeUpdate();
            try (ResultSet keys = statement.getGeneratedKeys()) {
                keys.next();
                return keys.getInt(1);
            }
          }
        }
    }

    /**
     * UC56 - Sửa mã, tên, mô tả, loài, vùng sản phẩm.
     * Đổi vùng thì vùng của mọi biến thể đi theo; không đổi được loài / vùng nếu có biến thể đã nhập hoặc bán,
     * và không đổi được loài nếu đã có biến thể mang giống của loài khác.
     */
    public boolean update(Product product) throws SQLException {
        // 13/12 mã sản phẩm ẩn khỏi form: không gửi thì giữ mã đang có
        String code = product.getProductCode() == null || product.getProductCode().isBlank() ? null
                : DaoSupport.code(product.getProductCode(), "Mã sản phẩm");
        String name = DaoSupport.requiredText(product.getProductName(), "Tên sản phẩm", 200);
        String description = DaoSupport.optionalText(product.getDescription(), "Mô tả", 5000);
        int id = product.getProductId();
        try (Connection connection = DaoSupport.openConnection()) {
            // "Hàng chờ phân loại": không có loài / vùng (xét theo mã đang lưu khi form không gửi mã)
            boolean holding = DaoSupport.exists(connection,
                    "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND product_code = ?)",
                    id, ProductVariantDAO.HOLDING_PRODUCT_CODE)
                    || ProductVariantDAO.HOLDING_PRODUCT_CODE.equals(code);
            // 13/12 loại sản phẩm (một vùng / blend) chỉ đổi được khi chưa có biến thể
            String currentType = DaoSupport.exists(connection,
                    "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND product_type = 'BLEND')", id) ? "BLEND" : "SINGLE";
            String type = product.getProductType() == null ? currentType : product.getProductType();
            if (!type.equals(currentType) && DaoSupport.exists(connection,
                    "SELECT EXISTS (SELECT 1 FROM product_variants WHERE product_id = ?)", id)) {
                throw new IllegalStateException("Sản phẩm đã có biến thể, không đổi được loại một vùng / blend");
            }
            boolean blend = "BLEND".equals(type);
            if (blend) {
                product.setSpeciesId(null);
                product.setRegionId(null);
            } else if (!holding && (product.getSpeciesId() == null || product.getRegionId() == null)) {
                throw new IllegalArgumentException("Chọn loài cà phê và vùng trồng");
            }
            return DaoSupport.inTransaction(connection, c -> {
                boolean changesOrigin = DaoSupport.exists(c, """
                        SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ?
                                       AND (species_id IS DISTINCT FROM CAST(? AS integer) OR region_id IS DISTINCT FROM CAST(? AS integer)))
                        """, id, product.getSpeciesId(), product.getRegionId());
                if (changesOrigin && DaoSupport.exists(c, """
                        SELECT EXISTS (SELECT 1 FROM product_variants v
                                       WHERE v.product_id = ?
                                         AND (EXISTS (SELECT 1 FROM purchase_invoice_lines x WHERE x.variant_id = v.variant_id)
                                           OR EXISTS (SELECT 1 FROM sales_invoice_lines y WHERE y.variant_id = v.variant_id)))
                        """, id)) {
                    throw new IllegalStateException("Sản phẩm đã có biến thể nhập / bán, không đổi được loài và vùng trồng. "
                            + "Hãy thêm sản phẩm mới.");
                }
                if (product.getSpeciesId() != null && DaoSupport.exists(c, """
                        SELECT EXISTS (SELECT 1 FROM product_variants v
                                       JOIN coffee_varieties cv ON cv.variety_id = v.variety_id
                                       WHERE v.product_id = ? AND cv.species_id <> ?)
                        """, id, product.getSpeciesId())) {
                    throw new IllegalStateException("Sản phẩm đang có biến thể thuộc giống của loài khác, không đổi được loài");
                }
                int changed = DaoSupport.update(c, """
                        UPDATE products
                        SET product_code = COALESCE(?, product_code), product_name = ?, description = ?, species_id = ?, region_id = ?,
                            product_type = ?
                        WHERE product_id = ?
                        """, code, name, description, product.getSpeciesId(), product.getRegionId(), type, id);
                if (blend) DaoSupport.update(c, "DELETE FROM product_suppliers WHERE product_id = ? AND NOT EXISTS "
                        + "(SELECT 1 FROM product_blend_components b WHERE b.product_id = ?)", id, id);
                // 13/12 (rà soát 3.1) đổi vùng / loài không tự bỏ NCC: NCC khác vùng vẫn giữ, tab NCC cảnh báo
                // Vùng của biến thể luôn kế thừa từ sản phẩm; khi chuyển về sản phẩm chờ phân loại
                // (region_id = NULL) cũng phải xóa vùng cũ khỏi các biến thể nháp.
                DaoSupport.update(c, "UPDATE product_variants SET region_id = ? WHERE product_id = ?",
                        product.getRegionId(), id);
                return changed == 1;
            });
        }
    }

    /**
     * UC57 - Xóa sản phẩm. Chỉ xóa khi chưa có biến thể nào;
     * sản phẩm đã có biến thể phải ngừng kinh doanh (UC58) để giữ lịch sử bán.
     */
    public boolean delete(int productId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            if (DaoSupport.exists(connection,
                    "SELECT EXISTS (SELECT 1 FROM product_variants WHERE product_id = ?)", productId)) {
                throw new IllegalStateException(
                        "Sản phẩm đã có biến thể, không thể xóa. Hãy ngừng bán sản phẩm.");
            }
            return DaoSupport.update(connection,
                    "DELETE FROM products WHERE product_id = ?", productId) == 1;
        }
    }

    /**
     * UC58 - Ngừng kinh doanh sản phẩm: sản phẩm, các biến thể đang bán của nó
     * cùng chuyển INACTIVE trong một giao dịch để quầy không chọn bán được nữa.
     */
    public boolean deactivate(int productId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.inTransaction(connection, c -> {
                int changed = DaoSupport.update(c, """
                        UPDATE products SET status = 'INACTIVE'
                        WHERE product_id = ? AND status = 'ACTIVE'
                        """, productId);
                DaoSupport.update(c, """
                        UPDATE product_variants SET status = 'INACTIVE'
                        WHERE product_id = ? AND status = 'ACTIVE'
                        """, productId);
                return changed == 1;
            });
        }
    }

    /** Kinh doanh lại sản phẩm (biến thể được kích hoạt lại riêng từng cái). */
    public boolean activate(int productId) throws SQLException {
        try (Connection connection = DaoSupport.openConnection()) {
            return DaoSupport.update(connection, """
                    UPDATE products SET status = 'ACTIVE'
                    WHERE product_id = ? AND status = 'INACTIVE'
                    """, productId) == 1;
        }
    }

    /**
     * Tạo lại mã QR cho sản phẩm: sinh qr_token mới, link/QR cũ sẽ hết hiệu lực.
     * @return token mới, null nếu không có sản phẩm này
     */
    public String regenerateQrToken(int productId) throws SQLException {
        String token = newQrToken();
        try (Connection connection = DaoSupport.openConnection()) {
            int rows = DaoSupport.update(connection,
                    "UPDATE products SET qr_token = ? WHERE product_id = ?", token, productId);
            return rows == 1 ? token : null;
        }
    }

    private static String newQrToken() {
        byte[] bytes = new byte[16];
        RANDOM.nextBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    private static Product map(ResultSet resultSet) throws SQLException {
        Product product = new Product();
        product.setProductId(resultSet.getInt("product_id"));
        product.setProductCode(resultSet.getString("product_code"));
        product.setProductName(resultSet.getString("product_name"));
        product.setDescription(resultSet.getString("description"));
        product.setQrToken(resultSet.getString("qr_token"));
        product.setStatus(ActiveStatus.valueOf(resultSet.getString("status")));
        product.setCreatedAt(DaoSupport.getTime(resultSet, "created_at"));
        product.setSpeciesId(DaoSupport.getNullableInt(resultSet, "species_id"));
        product.setRegionId(DaoSupport.getNullableInt(resultSet, "region_id"));
        product.setProductType(resultSet.getString("product_type"));
        product.setShortCode(resultSet.getString("short_code"));
        product.setSupplierCount(resultSet.getInt("supplier_count"));
        product.setSpeciesName(resultSet.getString("species_name"));
        product.setRegionName(resultSet.getString("region_name"));
        product.setVariantCount(resultSet.getInt("variant_count"));
        product.setActiveVariantCount(resultSet.getInt("active_variant_count"));
        product.setDraftVariantCount(resultSet.getInt("draft_variant_count"));
        product.setSellableVariantCount(resultSet.getInt("sellable_variant_count"));
        product.setOutOfStockCount(resultSet.getInt("out_of_stock_count"));
        product.setLowStockCount(resultSet.getInt("low_stock_count"));
        product.setUnpricedLotCount(resultSet.getInt("unpriced_lot_count"));
        product.setQuantityOnHand(resultSet.getInt("quantity_on_hand"));
        product.setSellableQty(resultSet.getInt("sellable_qty"));
        product.setPendingQty(resultSet.getInt("pending_qty"));
        product.setSellableGrams(resultSet.getLong("sellable_g"));
        product.setHolding(ProductVariantDAO.HOLDING_PRODUCT_CODE.equals(product.getProductCode()));
        return product;
    }
}
