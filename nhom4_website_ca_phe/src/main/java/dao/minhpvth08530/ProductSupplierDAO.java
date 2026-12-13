package dao.minhpvth08530;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 13/12 Nhà cung cấp của sản phẩm + thuộc tính biến thể được chọn + thành phần blend (cấp sản phẩm).
 * <ul>
 *   <li>NCC của sản phẩm (product_suppliers): chỉ NCC đang hợp tác, đủ thông tin (v_supplier_status.missing rỗng).
 *       Rà soát 3.1: gợi ý NCC tại vùng có khai vùng của sản phẩm trước, rồi NCC trung gian có khai vùng đó;
 *       NCC khác vùng vẫn thêm được nhưng ẩn sau nút Hiện tất cả và có cảnh báo (cột fits = false).</li>
 *   <li>Giống / sơ chế / mức rang / dạng của biến thể chỉ chọn trong những gì NCC của sản phẩm đã khai
 *       (v_product_allowed_attrs). Trigger variant_rules trong DB chặn lần cuối.</li>
 *   <li>Phiếu nhập: biến thể của sản phẩm chưa có NCC của phiếu thì cảnh báo, không chặn; có nút thêm NCC vào sản phẩm.</li>
 * </ul>
 */
public class ProductSupplierDAO {

    /** Một thành phần blend: vùng (bắt buộc), loài, giống, sơ chế, tỉ lệ %, ghi chú. */
    public record BlendPart(Integer regionId, Integer speciesId, Integer varietyId, Integer processId,
                            BigDecimal percent, String note) {}

    /** NCC đang gắn với sản phẩm, kèm loại NCC và còn dùng được không (NCC có thể bị sửa thiếu thông tin sau). */
    public List<Map<String, Object>> findByProduct(int productId) throws SQLException {
        try (Connection c = DaoSupport.openConnection()) {
            return rows(c, """
                    SELECT s.supplier_id, s.supplier_code, s.supplier_name, s.supplier_type, s.status,
                           array_to_string(s.missing, ', ') AS missing,
                           fn_supplier_usable(s.supplier_id, ps.product_id) AS usable,
                           COALESCE(fn_supplier_fits_product(s.supplier_id, ps.product_id), false) AS fits,
                           (SELECT string_agg(gr.region_name, ', ' ORDER BY gr.region_name)
                            FROM supplier_regions sr JOIN growing_regions gr ON gr.region_id = sr.region_id
                            WHERE sr.supplier_id = s.supplier_id) AS regions
                    FROM product_suppliers ps
                    JOIN v_supplier_status s ON s.supplier_id = ps.supplier_id
                    WHERE ps.product_id = ?
                    ORDER BY s.supplier_type, s.supplier_name
                    """, productId);
        }
    }

    /**
     * NCC thêm được cho sản phẩm (dùng được, chưa gắn) + số NCC cùng vùng còn thiếu thông tin
     * (chỉ đếm để nhắc cập nhật ở Danh mục NCC, không cho chọn).
     */
    public Map<String, Object> choices(int productId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        try (Connection c = DaoSupport.openConnection()) {
            out.put("options", rows(c, """
                    SELECT t.* FROM (
                        SELECT s.supplier_id, s.supplier_code, s.supplier_name, s.supplier_type,
                               COALESCE(fn_supplier_fits_product(s.supplier_id, ?), false) AS fits,
                               (SELECT string_agg(gr.region_name, ', ' ORDER BY gr.region_name)
                                FROM supplier_regions sr JOIN growing_regions gr ON gr.region_id = sr.region_id
                                WHERE sr.supplier_id = s.supplier_id) AS regions
                        FROM suppliers s
                        WHERE fn_supplier_usable(s.supplier_id, ?)
                          AND NOT EXISTS (SELECT 1 FROM product_suppliers x WHERE x.product_id = ? AND x.supplier_id = s.supplier_id)
                    ) t
                    -- tại vùng đúng vùng, trung gian đúng vùng, rồi NCC khác vùng
                    ORDER BY NOT t.fits, t.supplier_type = 'DISTRIBUTOR', t.supplier_name
                    """, productId, productId, productId));
            out.put("incomplete", rows(c, """
                    SELECT s.supplier_name, array_to_string(s.missing, ', ') AS missing
                    FROM v_supplier_status s
                    JOIN products p ON p.product_id = ?
                    WHERE s.status = 'ACTIVE' AND cardinality(s.missing) > 0
                      AND (s.region_ids && ARRAY[p.region_id]
                           OR s.region_ids && ARRAY(SELECT b.region_id FROM product_blend_components b
                                                    WHERE b.product_id = p.product_id))
                    ORDER BY s.supplier_name
                    """, productId));
        }
        return out;
    }

    public void add(int productId, int supplierId) throws SQLException {
        try (Connection c = DaoSupport.openConnection()) {
            if (DaoSupport.exists(c, "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND product_code = ?)",
                    productId, ProductVariantDAO.HOLDING_PRODUCT_CODE)) {
                throw new IllegalArgumentException("Hàng chờ phân loại không gắn nhà cung cấp");
            }
            // trigger product_supplier_check báo rõ lý do nếu NCC ngừng hợp tác / thiếu thông tin / lệch vùng
            DaoSupport.update(c, """
                    INSERT INTO product_suppliers (product_id, supplier_id) VALUES (?, ?)
                    ON CONFLICT DO NOTHING
                    """, productId, supplierId);
        }
    }

    /** Bỏ NCC khỏi sản phẩm. Sản phẩm còn biến thể đang bán thì phải giữ ít nhất 1 NCC dùng được. */
    public void remove(int productId, int supplierId) throws SQLException {
        try (Connection c = DaoSupport.openConnection()) {
            DaoSupport.inTransaction(c, cn -> {
                DaoSupport.update(cn, "DELETE FROM product_suppliers WHERE product_id = ? AND supplier_id = ?",
                        productId, supplierId);
                if (DaoSupport.exists(cn, """
                        SELECT EXISTS (SELECT 1 FROM product_variants WHERE product_id = ? AND status = 'ACTIVE')
                           AND NOT EXISTS (SELECT 1 FROM product_suppliers x
                                           WHERE x.product_id = ? AND fn_supplier_usable(x.supplier_id, x.product_id))
                        """, productId, productId)) {
                    throw new IllegalStateException("Sản phẩm đang có biến thể bán, cần giữ ít nhất 1 nhà cung cấp. "
                            + "Thêm NCC khác trước rồi mới bỏ NCC này.");
                }
                return null;
            });
        }
    }

    /** Giống / sơ chế / mức rang / dạng mà NCC dùng được của sản phẩm đã khai. */
    public Map<String, Object> allowed(int productId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Integer> variety = new ArrayList<>(), process = new ArrayList<>(),
                roast = new ArrayList<>(), grind = new ArrayList<>();
        try (Connection c = DaoSupport.openConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT attr_type, attr_id FROM v_product_allowed_attrs WHERE product_id = ?")) {
            ps.setInt(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int id = rs.getInt(2);
                    switch (rs.getString(1)) {
                        case "VARIETY" -> variety.add(id);
                        case "PROCESS" -> process.add(id);
                        case "ROAST" -> roast.add(id);
                        case "GRIND" -> grind.add(id);
                        default -> { }
                    }
                }
            }
        }
        out.put("varietyIds", variety);
        out.put("processIds", process);
        out.put("roastLevelIds", roast);
        out.put("grindSizeIds", grind);
        return out;
    }

    /** Thành phần blend của sản phẩm kèm tên để hiển thị. */
    public List<Map<String, Object>> findBlend(int productId) throws SQLException {
        try (Connection c = DaoSupport.openConnection()) {
            return rows(c, """
                    SELECT b.component_no, b.region_id, gr.region_name, b.species_id, cs.species_name,
                           b.variety_id, cv.variety_name, b.process_id, pm.process_name, b.percent, b.note
                    FROM product_blend_components b
                    LEFT JOIN growing_regions gr ON gr.region_id = b.region_id
                    LEFT JOIN coffee_species cs ON cs.species_id = b.species_id
                    LEFT JOIN coffee_varieties cv ON cv.variety_id = b.variety_id
                    LEFT JOIN processing_methods pm ON pm.process_id = b.process_id
                    WHERE b.product_id = ? ORDER BY b.component_no
                    """, productId);
        }
    }

    /**
     * Ghi lại thành phần blend của sản phẩm BLEND: 2–10 thành phần, mỗi thành phần có vùng, tổng đúng 100%.
     * Giống phải thuộc loài đã chọn. NCC không còn cung cấp vùng nào của blend thì tự bỏ khỏi sản phẩm.
     */
    public void setBlend(int productId, List<BlendPart> parts) throws SQLException {
        if (parts.size() < 2) throw new IllegalArgumentException("Blend cần ít nhất 2 thành phần");
        if (parts.size() > 10) throw new IllegalArgumentException("Tối đa 10 thành phần");
        BigDecimal total = BigDecimal.ZERO;
        for (int i = 0; i < parts.size(); i++) {
            BlendPart p = parts.get(i);
            String label = "Thành phần " + (i + 1) + ": ";
            if (p.regionId() == null) throw new IllegalArgumentException(label + "chọn vùng trồng");
            if (p.percent() == null || p.percent().signum() <= 0 || p.percent().compareTo(new BigDecimal("100")) > 0) {
                throw new IllegalArgumentException(label + "tỉ lệ phải từ 0 đến 100%");
            }
            if (p.note() != null && p.note().length() > 150) {
                throw new IllegalArgumentException(label + "ghi chú tối đa 150 ký tự");
            }
            total = total.add(p.percent());
        }
        if (total.compareTo(new BigDecimal("100")) != 0) {
            throw new IllegalArgumentException("Tổng tỉ lệ các thành phần phải bằng 100%, hiện là "
                    + total.stripTrailingZeros().toPlainString() + "%");
        }
        try (Connection c = DaoSupport.openConnection()) {
            DaoSupport.inTransaction(c, cn -> {
                if (!DaoSupport.exists(cn, "SELECT EXISTS (SELECT 1 FROM products WHERE product_id = ? AND product_type = 'BLEND')",
                        productId)) {
                    throw new IllegalArgumentException("Chỉ sản phẩm loại Blend mới có thành phần");
                }
                DaoSupport.update(cn, "DELETE FROM product_blend_components WHERE product_id = ?", productId);
                try (PreparedStatement ins = cn.prepareStatement("""
                        INSERT INTO product_blend_components
                            (product_id, component_no, region_id, species_id, variety_id, process_id, percent, note)
                        VALUES (?, ?, ?, COALESCE(CAST(? AS int), (SELECT species_id FROM coffee_varieties WHERE variety_id = CAST(? AS int))),
                                ?, ?, ?, ?)
                        """)) {
                    for (int i = 0; i < parts.size(); i++) {
                        BlendPart p = parts.get(i);
                        ins.setInt(1, productId);
                        ins.setInt(2, i + 1);
                        ins.setInt(3, p.regionId());
                        ins.setObject(4, p.speciesId(), java.sql.Types.INTEGER);
                        ins.setObject(5, p.varietyId(), java.sql.Types.INTEGER);
                        ins.setObject(6, p.varietyId(), java.sql.Types.INTEGER);
                        ins.setObject(7, p.processId(), java.sql.Types.INTEGER);
                        ins.setBigDecimal(8, p.percent());
                        ins.setString(9, p.note());
                        ins.addBatch();
                    }
                    ins.executeBatch();
                }
                if (DaoSupport.exists(cn, """
                        SELECT EXISTS (SELECT 1 FROM product_blend_components b JOIN coffee_varieties cv ON cv.variety_id = b.variety_id
                                       WHERE b.product_id = ? AND b.species_id IS NOT NULL AND cv.species_id <> b.species_id)
                        """, productId)) {
                    throw new IllegalArgumentException("Có thành phần chọn giống không thuộc loài đã chọn");
                }
                return null;
            });
        }
    }

    private static List<Map<String, Object>> rows(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                List<Map<String, Object>> list = new ArrayList<>();
                var meta = rs.getMetaData();
                while (rs.next()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    for (int i = 1; i <= meta.getColumnCount(); i++) {
                        m.put(camel(meta.getColumnLabel(i)), rs.getObject(i));
                    }
                    list.add(m);
                }
                return list;
            }
        }
    }

    private static String camel(String snake) {
        StringBuilder sb = new StringBuilder();
        boolean up = false;
        for (char ch : snake.toCharArray()) {
            if (ch == '_') { up = true; continue; }
            sb.append(up ? Character.toUpperCase(ch) : ch);
            up = false;
        }
        return sb.toString();
    }
}
