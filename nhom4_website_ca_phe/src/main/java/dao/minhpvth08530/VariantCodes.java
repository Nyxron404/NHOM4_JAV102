package dao.minhpvth08530;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Quy tắc mã biến thể (Kai chốt 10/12): {@code <SP>-<giống><sơ chế>-<R><X>}, VD {@code CD-BW-12}.
 * <ul>
 *   <li>SP: chữ đầu mỗi phần của mã sản phẩm (CAU-DAT -> CD, TAY-NGUYEN -> TN).</li>
 *   <li>Giống: chữ đầu mỗi từ, giữ số (Bourbon -> B, TR4 -> T4); sơ chế: chữ đầu (Washed -> W).</li>
 *   <li>R = mức rang theo thứ tự danh mục, đếm từ 1 (1 rang sáng, 2 rang vừa, 3 rang vừa đậm, 4 rang đậm).</li>
 *   <li>X = độ xay theo thứ tự danh mục, đếm từ 0 (0 nguyên hạt, 1 xay thô, 2 xay vừa, 3 xay mịn).</li>
 *   <li>Trùng thì thêm -2, -3...</li>
 * </ul>
 * Cùng thuật toán với hàm ruleCode trong minhpvth08530.js và câu SQL minh-buoc5-ma-bien-the.sql.
 */
final class VariantCodes {

    private VariantCodes() {}

    /** Chữ đầu mỗi từ (bỏ dấu, viết hoa), giữ lại chữ số trong từ. VD "Robusta TR4" -> "RT4". */
    static String initials(String text, int maxLength) {
        if (text == null) return "";
        String plain = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "")
                .replace('đ', 'd').replace('Đ', 'D').toUpperCase(Locale.ROOT);
        StringBuilder out = new StringBuilder();
        for (String word : plain.split("[^A-Z0-9]+")) {
            if (word.isEmpty()) continue;
            out.append(word.charAt(0)).append(word.substring(1).replaceAll("[^0-9]", ""));
        }
        return out.length() > maxLength ? out.substring(0, maxLength) : out.toString();
    }

    /** Mã theo quy tắc (chưa chống trùng); null nếu chưa đủ sản phẩm, giống, sơ chế, mức rang, độ xay. */
    static String base(Connection connection, Integer productId, Integer varietyId, Integer processId,
                       Integer roastLevelId, Integer grindSizeId) throws SQLException {
        if (productId == null || varietyId == null || processId == null
                || roastLevelId == null || grindSizeId == null) {
            return null;
        }
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT p.product_code, cv.variety_name, pm.process_name,
                       (SELECT count(*) FROM roast_levels r2 WHERE r2.sort_order <= r.sort_order) AS roast_no,
                       (SELECT count(*) FROM grind_sizes g2 WHERE g2.sort_order < g.sort_order) AS grind_no
                FROM products p, coffee_varieties cv, processing_methods pm, roast_levels r, grind_sizes g
                WHERE p.product_id = ? AND cv.variety_id = ? AND pm.process_id = ?
                  AND r.roast_level_id = ? AND g.grind_size_id = ?
                """)) {
            ps.setInt(1, productId);
            ps.setInt(2, varietyId);
            ps.setInt(3, processId);
            ps.setInt(4, roastLevelId);
            ps.setInt(5, grindSizeId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                String product = initials(rs.getString(1), 4);
                String attrs = initials(rs.getString(2), 3) + initials(rs.getString(3), 1);
                if (product.isEmpty() || attrs.isEmpty()) return null;
                return product + "-" + attrs + "-" + rs.getInt(4) + rs.getInt(5);
            }
        }
    }

    /** Mã theo quy tắc của biến thể đang lưu trong DB; null nếu chưa đủ thông tin. */
    static String baseOf(Connection connection, int variantId) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
                SELECT product_id, variety_id, process_id, roast_level_id, grind_size_id
                FROM product_variants WHERE variant_id = ?
                """)) {
            ps.setInt(1, variantId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) return null;
                return base(connection, DaoSupport.getNullableInt(rs, "product_id"),
                        DaoSupport.getNullableInt(rs, "variety_id"), DaoSupport.getNullableInt(rs, "process_id"),
                        DaoSupport.getNullableInt(rs, "roast_level_id"), DaoSupport.getNullableInt(rs, "grind_size_id"));
            }
        }
    }

    /** Mã {@code code} có phải mã theo quy tắc {@code base} (kể cả đuôi -2, -3 chống trùng) không. */
    static boolean matches(String code, String base) {
        return code != null && base != null
                && code.toUpperCase(Locale.ROOT).matches(Pattern.quote(base) + "(-\\d+)?");
    }

    /** Thêm -2, -3... nếu mã đã có ở biến thể khác (excludeVariantId = biến thể đang sửa, null khi thêm mới). */
    static String unique(Connection connection, String base, Integer excludeVariantId) throws SQLException {
        String sql = "SELECT EXISTS (SELECT 1 FROM product_variants WHERE variant_code = ?"
                + (excludeVariantId == null ? "" : " AND variant_id <> " + excludeVariantId.intValue()) + ")";
        String candidate = base;
        for (int i = 2; DaoSupport.exists(connection, sql, candidate); i++) {
            candidate = base + "-" + i;
        }
        return candidate;
    }
}
