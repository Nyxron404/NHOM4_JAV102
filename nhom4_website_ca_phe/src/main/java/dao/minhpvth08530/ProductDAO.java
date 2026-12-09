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
import java.util.HexFormat;
import java.util.List;

/**
 * Truy cập bảng products — UC51..UC58.
 * Sản phẩm = 1 loài + 1 vùng trồng (chặn trùng bằng ux_products_species_region);
 * tên mặc định "Cà phê + loài + vùng", mã mặc định "LOÀI-VÙNG". Biến thể lấy vùng từ sản phẩm.
 */
public class ProductDAO {

    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String SELECT = """
            SELECT p.product_id, p.product_code, p.product_name, p.description, p.qr_token,
                   p.status, p.created_at, p.species_id, p.region_id,
                   MIN(cs.species_name) AS species_name, MIN(gr.region_name) AS region_name,
                   COUNT(v.variant_id) AS variant_count,
                   COUNT(v.variant_id) FILTER (WHERE v.status = 'ACTIVE') AS active_variant_count
            FROM products p
            LEFT JOIN coffee_species cs ON cs.species_id = p.species_id
            LEFT JOIN growing_regions gr ON gr.region_id = p.region_id
            LEFT JOIN product_variants v ON v.product_id = p.product_id
            """;

    /**
     * UC51 + UC52 + UC53 - Danh sách sản phẩm, tìm theo từ khóa và lọc theo trạng thái.
     * <p>Tên so khớp qua f_search_key nên gõ không dấu ("ca phe") vẫn ra "Cà phê";
     * từ khóa cũng khớp theo mã sản phẩm. Tham số null = không lọc.</p>
     */
    public List<Product> findAll(String keyword, ActiveStatus status) throws SQLException {
        String key = keyword == null || keyword.isBlank() ? null : keyword.strip();
        String statusValue = status == null ? null : status.name();
        String sql = SELECT + """
                WHERE (CAST(? AS text) IS NULL
                       OR f_search_key(p.product_name) LIKE '%' || f_search_key(?) || '%'
                       OR p.product_code ILIKE '%' || ? || '%')
                  AND (CAST(? AS text) IS NULL OR p.status = ?)
                GROUP BY p.product_id
                ORDER BY p.created_at DESC, p.product_id DESC   -- sản phẩm mới thêm lên đầu
                """;
        try (Connection connection = DaoSupport.openConnection();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, key);
            statement.setString(2, key);
            statement.setString(3, key);
            statement.setString(4, statusValue);
            statement.setString(5, statusValue);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<Product> products = new ArrayList<>();
                while (resultSet.next()) {
                    products.add(map(resultSet));
                }
                return products;
            }
        }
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

    /** UC55 - Thêm sản phẩm (loài + vùng bắt buộc); qr_token sinh ngẫu nhiên cho trang QR của sản phẩm. */
    public int insert(Product product) throws SQLException {
        if (product.getSpeciesId() == null || product.getRegionId() == null) {
            throw new IllegalArgumentException("Chọn loài cà phê và vùng trồng");
        }
        String name = DaoSupport.requiredText(product.getProductName(), "Tên sản phẩm", 200);
        String description = DaoSupport.optionalText(product.getDescription(), "Mô tả", 5000);
        String sql = """
                INSERT INTO products (product_code, product_name, description, qr_token, species_id, region_id)
                VALUES (?, ?, ?, ?, ?, ?)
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
            statement.setInt(5, product.getSpeciesId());
            statement.setInt(6, product.getRegionId());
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
        String code = DaoSupport.code(product.getProductCode(), "Mã sản phẩm");
        String name = DaoSupport.requiredText(product.getProductName(), "Tên sản phẩm", 200);
        String description = DaoSupport.optionalText(product.getDescription(), "Mô tả", 5000);
        boolean holding = ProductVariantDAO.HOLDING_PRODUCT_CODE.equals(code);   // "Hàng chờ phân loại": không có loài / vùng
        if (!holding && (product.getSpeciesId() == null || product.getRegionId() == null)) {
            throw new IllegalArgumentException("Chọn loài cà phê và vùng trồng");
        }
        int id = product.getProductId();
        try (Connection connection = DaoSupport.openConnection()) {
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
                        SET product_code = ?, product_name = ?, description = ?, species_id = ?, region_id = ?
                        WHERE product_id = ?
                        """, code, name, description, product.getSpeciesId(), product.getRegionId(), id);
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
                        "Sản phẩm đã có biến thể, không thể xóa. Hãy ngừng kinh doanh sản phẩm.");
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
        product.setSpeciesName(resultSet.getString("species_name"));
        product.setRegionName(resultSet.getString("region_name"));
        product.setVariantCount(resultSet.getInt("variant_count"));
        product.setActiveVariantCount(resultSet.getInt("active_variant_count"));
        return product;
    }
}
