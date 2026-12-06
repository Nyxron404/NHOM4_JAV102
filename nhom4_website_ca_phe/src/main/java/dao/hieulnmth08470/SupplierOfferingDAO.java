package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/**
 * Mặt hàng NCC chào bán (bảng supplier_offerings): NCC nào cung cấp biến thể nào, ở dạng hàng nào.
 * [3 lớp] Tab gán độ xay theo biến thể đã bỏ; 3 hằng dạng hàng chuyển từ VariantGrindDAO (đã xóa) sang đây.
 */
public class SupplierOfferingDAO {

    /** Dạng hàng NCC giao (cột supplier_offerings.supply_form). */
    public static final String GREEN = "GREEN";                    // nhân xanh
    public static final String ROASTED_WHOLE = "ROASTED_WHOLE";    // rang nguyên hạt
    public static final String ROASTED_GROUND = "ROASTED_GROUND";  // rang xay sẵn

    /** Các mặt hàng của 1 NCC. */
    public List<Map<String, Object>> bySupplier(int supplierId) throws SQLException {
        try (Connection con = InventorySupport.open()) {
            return InventorySupport.list(con, """
                    SELECT so.offering_id, so.variant_id, so.supply_form, so.grind_size_id, so.note,
                           v.variant_code, v.variant_name, p.product_name, gr.region_name, g.grind_name
                      FROM supplier_offerings so
                      JOIN product_variants v ON v.variant_id = so.variant_id
                      JOIN products p         ON p.product_id = v.product_id
                      LEFT JOIN growing_regions gr ON gr.region_id = v.region_id
                      LEFT JOIN grind_sizes g ON g.grind_size_id = so.grind_size_id
                     WHERE so.supplier_id = ?
                     ORDER BY p.product_name, v.variant_name, so.supply_form
                    """, supplierId);
        }
    }

    /** Biến thể cho ô chọn (bỏ biến thể đã ngừng). */
    public List<Map<String, Object>> variantOptions() throws SQLException {
        try (Connection con = InventorySupport.open()) {
            return InventorySupport.list(con, """
                    SELECT v.variant_id, v.variant_code, v.variant_name, p.product_name, gr.region_name
                      FROM product_variants v
                      JOIN products p ON p.product_id = v.product_id
                      LEFT JOIN growing_regions gr ON gr.region_id = v.region_id
                     WHERE v.status <> 'INACTIVE'
                     ORDER BY p.product_name, v.display_order, v.variant_name
                    """);
        }
    }

    /** Độ xay xay sẵn (không gồm nguyên hạt) cho ô chọn khi NCC giao hàng xay sẵn. */
    public List<Map<String, Object>> groundGrindOptions() throws SQLException {
        try (Connection con = InventorySupport.open()) {
            return InventorySupport.list(con,
                    "SELECT grind_size_id, grind_name FROM grind_sizes WHERE NOT is_whole_bean ORDER BY sort_order");
        }
    }

    /**
     * Thêm 1 mặt hàng. Lỗi trùng (ux_supplier_offerings) hoặc sai dạng hàng ném SQLException để servlet báo.
     * @throws IllegalArgumentException khi chọn độ xay "nguyên hạt" cho hàng xay sẵn
     */
    public void insert(int supplierId, int variantId, String supplyForm, Integer grindSizeId, String note)
            throws SQLException {
        try (Connection con = InventorySupport.open()) {
            if (grindSizeId != null) {
                // Hàng xay sẵn không thể mang độ xay "nguyên hạt"
                Map<String, Object> g = InventorySupport.one(con,
                        "SELECT is_whole_bean FROM grind_sizes WHERE grind_size_id = ?", grindSizeId);
                if (g == null) throw new IllegalArgumentException("Độ xay không tồn tại");
                if (Boolean.TRUE.equals(g.get("isWholeBean"))) {
                    throw new IllegalArgumentException("Hàng rang xay sẵn phải chọn một độ xay, không phải nguyên hạt");
                }
            }
            InventorySupport.exec(con, """
                    INSERT INTO supplier_offerings (supplier_id, variant_id, supply_form, grind_size_id, note)
                    VALUES (?, ?, ?, CAST(? AS INT), ?)
                    """, supplierId, variantId, supplyForm, grindSizeId, note);
        }
    }

    /** Xóa 1 mặt hàng của NCC. @return false nếu không còn. */
    public boolean delete(int supplierId, int offeringId) throws SQLException {
        try (Connection con = InventorySupport.open()) {
            return InventorySupport.exec(con,
                    "DELETE FROM supplier_offerings WHERE offering_id = ? AND supplier_id = ?", offeringId, supplierId) > 0;
        }
    }
}
