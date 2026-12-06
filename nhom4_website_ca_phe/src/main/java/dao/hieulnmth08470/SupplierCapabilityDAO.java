package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * [Thông tin cung cấp NCC] NCC cung cấp những gì - chọn từ danh mục có sẵn, mỗi phần chọn được nhiều, tick là lưu.
 * <ul>
 *   <li>Dạng hàng giao: suppliers.supplies_whole_bean (rang nguyên hạt), suppliers.supplies_ground (rang xay sẵn)</li>
 *   <li>6 bảng nối N-N: supplier_regions / _species / _varieties / _processes / _roast_levels / _grind_sizes</li>
 *   <li>Độ xay chỉ khai báo được khi NCC giao hàng rang xay sẵn.</li>
 * </ul>
 * Phần Sản phẩm (Minh) đọc qua view v_supplier_capabilities để gợi ý (không chặn).
 */
public class SupplierCapabilityDAO {

    /** 1 phần thông tin: bảng nối, cột id, câu lấy danh sách lựa chọn từ danh mục. */
    private record Part(String table, String column, String optionsSql) {}

    /** Khóa phần (gửi từ giao diện) -> cấu hình. LinkedHashMap để giữ thứ tự hiển thị. */
    private static final Map<String, Part> PARTS = new LinkedHashMap<>();
    static {
        // Vùng trồng: kèm tên tỉnh cho dễ phân biệt
        PARTS.put("REGION", new Part("supplier_regions", "region_id", """
                SELECT r.region_id AS id, r.region_name || ' (' || p.province_name || ')' AS name
                FROM growing_regions r JOIN provinces p ON p.province_id = r.province_id
                ORDER BY p.province_name, r.region_name"""));
        PARTS.put("SPECIES", new Part("supplier_species", "species_id",
                "SELECT species_id AS id, species_name AS name FROM coffee_species ORDER BY species_name"));
        // Giống: kèm loài (group_id) để giao diện chỉ hiện giống của loài đã chọn
        PARTS.put("VARIETY", new Part("supplier_varieties", "variety_id", """
                SELECT v.variety_id AS id, v.variety_name AS name, v.species_id AS group_id, s.species_name AS group_name
                FROM coffee_varieties v JOIN coffee_species s ON s.species_id = v.species_id
                ORDER BY s.species_name, v.variety_name"""));
        PARTS.put("PROCESS", new Part("supplier_processes", "process_id",
                "SELECT process_id AS id, process_name AS name FROM processing_methods ORDER BY process_name"));
        PARTS.put("ROAST", new Part("supplier_roast_levels", "roast_level_id",
                "SELECT roast_level_id AS id, roast_name AS name FROM roast_levels ORDER BY sort_order"));
        // Độ xay: bỏ "nguyên hạt" vì đó là dạng hàng, không phải độ xay
        PARTS.put("GRIND", new Part("supplier_grind_sizes", "grind_size_id",
                "SELECT grind_size_id AS id, grind_name AS name FROM grind_sizes WHERE NOT is_whole_bean ORDER BY sort_order"));
    }

    /**
     * Dữ liệu màn hình Thông tin cung cấp của 1 NCC:
     * {"forms": {"WHOLE": bool, "GROUND": bool}, "options": {phần: [lựa chọn]}, "selected": {phần: [id đã chọn]}}
     */
    public Map<String, Object> detail(int supplierId) throws SQLException {
        try (Connection con = InventorySupport.open()) {
            Map<String, Object> flags = InventorySupport.one(con,
                    "SELECT supplies_whole_bean, supplies_ground FROM suppliers WHERE supplier_id = ?", supplierId);
            Map<String, Object> forms = new LinkedHashMap<>();
            forms.put("WHOLE", flags != null && Boolean.TRUE.equals(flags.get("suppliesWholeBean")));
            forms.put("GROUND", flags != null && Boolean.TRUE.equals(flags.get("suppliesGround")));

            Map<String, Object> options = new LinkedHashMap<>();
            Map<String, Object> selected = new LinkedHashMap<>();
            for (Map.Entry<String, Part> e : PARTS.entrySet()) {
                Part part = e.getValue();
                // Lựa chọn lấy từ danh mục (thông tin tĩnh, không nhập tay)
                options.put(e.getKey(), InventorySupport.list(con, part.optionsSql()));
                // Các id NCC đã chọn ở phần này (tên bảng/cột lấy từ PARTS cố định, không từ người dùng)
                selected.put(e.getKey(), InventorySupport.list(con,
                        "SELECT " + part.column() + " AS id FROM " + part.table() + " WHERE supplier_id = ?", supplierId)
                        .stream().map(r -> r.get("id")).toList());
            }
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("forms", forms);
            data.put("options", options);
            data.put("selected", selected);
            return data;
        }
    }

    /**
     * Tick / bỏ tick 1 lựa chọn (lưu ngay).
     * - Chọn 1 giống -> tự chọn luôn loài của giống đó.
     * - Bỏ 1 loài -> bỏ luôn các giống thuộc loài đó.
     * - Độ xay chỉ chọn được khi NCC có giao hàng rang xay sẵn.
     * @throws IllegalArgumentException phần không hợp lệ / vi phạm quy tắc
     */
    public void toggle(int supplierId, String partKey, int valueId, boolean on) throws SQLException {
        Part part = PARTS.get(partKey);
        if (part == null) throw new IllegalArgumentException("Phần thông tin không hợp lệ");
        try (Connection con = InventorySupport.open()) {
            InventorySupport.inTransaction(con, c -> {
                if (on && "GRIND".equals(partKey)) {
                    Map<String, Object> f = InventorySupport.one(c,
                            "SELECT supplies_ground FROM suppliers WHERE supplier_id = ?", supplierId);
                    if (f == null || !Boolean.TRUE.equals(f.get("suppliesGround"))) {
                        throw new IllegalArgumentException("Hãy chọn dạng hàng \"Rang xay sẵn\" trước khi chọn độ xay");
                    }
                }
                if (on) {
                    // ON CONFLICT: tick lại cái đã có thì bỏ qua
                    InventorySupport.exec(c, "INSERT INTO " + part.table() + " (supplier_id, " + part.column()
                            + ") VALUES (?, ?) ON CONFLICT DO NOTHING", supplierId, valueId);
                    if ("VARIETY".equals(partKey)) {
                        // Chọn giống -> tự chọn loài của giống
                        InventorySupport.exec(c, """
                                INSERT INTO supplier_species (supplier_id, species_id)
                                SELECT ?, species_id FROM coffee_varieties WHERE variety_id = ?
                                ON CONFLICT DO NOTHING""", supplierId, valueId);
                    }
                } else {
                    InventorySupport.exec(c, "DELETE FROM " + part.table() + " WHERE supplier_id = ? AND "
                            + part.column() + " = ?", supplierId, valueId);
                    if ("SPECIES".equals(partKey)) {
                        // Bỏ loài -> bỏ các giống thuộc loài đó
                        InventorySupport.exec(c, """
                                DELETE FROM supplier_varieties sv USING coffee_varieties v
                                WHERE sv.supplier_id = ? AND v.variety_id = sv.variety_id AND v.species_id = ?""",
                                supplierId, valueId);
                    }
                }
                return null;
            });
        }
    }

    /**
     * Tick / bỏ tick dạng hàng giao. Bỏ "Rang xay sẵn" -> xóa luôn các độ xay đã chọn.
     * @param form WHOLE (rang nguyên hạt) | GROUND (rang xay sẵn)
     */
    public void setForm(int supplierId, String form, boolean on) throws SQLException {
        String column = switch (form == null ? "" : form) {
            case "WHOLE" -> "supplies_whole_bean";
            case "GROUND" -> "supplies_ground";
            default -> throw new IllegalArgumentException("Dạng hàng không hợp lệ");
        };
        try (Connection con = InventorySupport.open()) {
            InventorySupport.inTransaction(con, c -> {
                InventorySupport.exec(c, "UPDATE suppliers SET " + column + " = ? WHERE supplier_id = ?", on, supplierId);
                if (!on && "GROUND".equals(form)) {
                    InventorySupport.exec(c, "DELETE FROM supplier_grind_sizes WHERE supplier_id = ?", supplierId);
                }
                return null;
            });
        }
    }

    /** Tóm tắt cho cột "Cung cấp" ở danh sách NCC: supplier_id -> {wholeBean, ground, regions, species, ...}. */
    public Map<Object, Map<String, Object>> summary() throws SQLException {
        try (Connection con = InventorySupport.open()) {
            List<Map<String, Object>> rows = InventorySupport.list(con, """
                    SELECT s.supplier_id, s.supplies_whole_bean AS whole_bean, s.supplies_ground AS ground,
                           (SELECT count(*) FROM supplier_regions x WHERE x.supplier_id = s.supplier_id) AS regions,
                           (SELECT count(*) FROM supplier_species x WHERE x.supplier_id = s.supplier_id) AS species,
                           (SELECT count(*) FROM supplier_varieties x WHERE x.supplier_id = s.supplier_id) AS varieties,
                           (SELECT count(*) FROM supplier_processes x WHERE x.supplier_id = s.supplier_id) AS processes,
                           (SELECT count(*) FROM supplier_roast_levels x WHERE x.supplier_id = s.supplier_id) AS roasts,
                           (SELECT count(*) FROM supplier_grind_sizes x WHERE x.supplier_id = s.supplier_id) AS grinds
                    FROM suppliers s""");
            Map<Object, Map<String, Object>> map = new LinkedHashMap<>();
            for (Map<String, Object> r : rows) map.put(r.get("supplierId"), r);
            return map;
        }
    }
}
