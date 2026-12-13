package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * [Thông tin cung cấp NCC] NCC cung cấp những gì - chọn từ danh mục có sẵn, mỗi phần chọn được nhiều, bấm Lưu để ghi.
 * <ul>
 *   <li>Dạng hàng giao (chọn 1 hoặc cả 2): suppliers.supplies_whole_bean (nguyên hạt), suppliers.supplies_ground (xay sẵn)</li>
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
                SELECT r.region_id AS id, r.region_name || ' (' || p.province_name || ')' AS name,
                       r.province_id   -- 13/12 NCC tại vùng chỉ chọn vùng trong tỉnh của địa chỉ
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
            // Dạng hàng giao: chọn 1 hoặc cả 2
            Map<String, Object> sup = InventorySupport.one(con,
                    "SELECT supplies_whole_bean, supplies_ground FROM suppliers WHERE supplier_id = ?", supplierId);
            Map<String, Object> forms = new LinkedHashMap<>();
            forms.put("WHOLE", sup != null && Boolean.TRUE.equals(sup.get("suppliesWholeBean")));
            forms.put("GROUND", sup != null && Boolean.TRUE.equals(sup.get("suppliesGround")));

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
            data.put("regionRule", regionRule(con, supplierId));
            data.put("forms", forms);
            data.put("options", options);
            data.put("selected", selected);
            return data;
        }
    }

    /**
     * Lưu toàn bộ thông tin cung cấp của 1 NCC (nút Lưu), trong 1 giao dịch: lỗi giữa chừng thì giữ dữ liệu cũ.
     * <ul>
     *   <li>wholeBean / ground: dạng hàng giao, chọn 1 hoặc cả 2</li>
     *   <li>Không giao xay sẵn -> bỏ hết độ xay (độ xay chỉ dành cho hàng xay sẵn)</li>
     *   <li>Giống của loài không được chọn -> bỏ; mỗi phần: xóa phần cũ rồi thêm phần mới</li>
     * </ul>
     * @param chosen phần -> danh sách id được chọn (REGION, SPECIES, VARIETY, PROCESS, ROAST, GRIND)
     */
    public void saveAll(int supplierId, boolean wholeBean, boolean ground, Map<String, List<Integer>> chosen)
            throws SQLException {
        // [Bắt buộc đủ 7/7] phải chọn dạng hàng + ít nhất 1 lựa chọn ở mọi phần
        // (độ xay chỉ bắt buộc khi giao xay sẵn); thiếu thì báo rõ phần nào, không lưu
        List<String> missing = new java.util.ArrayList<>();
        if (!wholeBean && !ground) missing.add("Dạng hàng giao");
        Map<String, String> labels = Map.of("REGION", "Vùng trồng", "SPECIES", "Loài cà phê", "VARIETY", "Giống cà phê",
                "PROCESS", "Phương pháp sơ chế", "ROAST", "Mức rang", "GRIND", "Độ xay");
        for (String part : PARTS.keySet()) {
            if ("GRIND".equals(part) && !ground) continue;
            if (chosen.getOrDefault(part, List.of()).isEmpty()) missing.add(labels.get(part));
        }
        if (!missing.isEmpty()) {
            throw new IllegalArgumentException("Chưa đủ thông tin, còn thiếu: " + String.join(", ", missing));
        }
        try (Connection con = InventorySupport.open()) {
            // 13/12 NCC tại vùng: vùng trồng phải thuộc tỉnh trong địa chỉ NCC
            Map<String, Object> rule = regionRule(con, supplierId);
            if (Boolean.TRUE.equals(rule.get("locked"))) {
                Object pid = rule.get("provinceId");
                for (Integer regionId : chosen.getOrDefault("REGION", List.of())) {
                    Map<String, Object> r = InventorySupport.one(con,
                            "SELECT region_name, province_id FROM growing_regions WHERE region_id = ?", regionId);
                    if (r == null || !String.valueOf(pid).equals(String.valueOf(r.get("provinceId")))) {
                        throw new IllegalArgumentException("NCC tại vùng chỉ chọn vùng trồng thuộc " + rule.get("provinceName")
                                + " (tỉnh trong địa chỉ). " + (r == null ? "" : r.get("regionName") + " ở tỉnh khác. ")
                                + "Nếu NCC mua cà phê từ tỉnh khác thì đổi loại NCC sang Trung gian.");
                    }
                }
            }
            InventorySupport.inTransaction(con, c -> {
                InventorySupport.exec(c, "UPDATE suppliers SET supplies_whole_bean = ?, supplies_ground = ? WHERE supplier_id = ?",
                        wholeBean, ground, supplierId);
                for (Map.Entry<String, Part> e : PARTS.entrySet()) {
                    Part part = e.getValue();
                    // Tên bảng / cột lấy từ PARTS cố định, không từ người dùng
                    InventorySupport.exec(c, "DELETE FROM " + part.table() + " WHERE supplier_id = ?", supplierId);
                    // Độ xay chỉ lưu khi giao hàng rang xay sẵn
                    if ("GRIND".equals(e.getKey()) && !ground) continue;
                    for (Integer id : chosen.getOrDefault(e.getKey(), List.of())) {
                        InventorySupport.exec(c, "INSERT INTO " + part.table() + " (supplier_id, " + part.column()
                                + ") VALUES (?, ?) ON CONFLICT DO NOTHING", supplierId, id);
                    }
                }
                // Giống phải thuộc loài đã chọn: bỏ giống của loài không được chọn
                InventorySupport.exec(c, """
                        DELETE FROM supplier_varieties sv USING coffee_varieties v
                        WHERE sv.supplier_id = ? AND v.variety_id = sv.variety_id
                          AND NOT EXISTS (SELECT 1 FROM supplier_species ss
                                          WHERE ss.supplier_id = sv.supplier_id AND ss.species_id = v.species_id)""",
                        supplierId);
                return null;
            });
        }
    }

    /**
     * 13/12 Quy tắc chọn vùng trồng theo loại NCC + địa chỉ:
     * {type, provinceId, provinceName, locked}. locked = NCC tại vùng đã chọn tỉnh ở địa chỉ
     * -> chỉ chọn vùng trồng của tỉnh đó. Trung gian chọn vùng ở nhiều tỉnh.
     */
    private static Map<String, Object> regionRule(Connection con, int supplierId) throws SQLException {
        Map<String, Object> r = InventorySupport.one(con, """
                SELECT s.supplier_type AS type, s.province_id, p.province_name
                FROM suppliers s LEFT JOIN provinces p ON p.province_id = s.province_id
                WHERE s.supplier_id = ?""", supplierId);
        Map<String, Object> out = new LinkedHashMap<>();
        if (r == null) return out;
        out.put("type", r.get("type"));
        out.put("provinceId", r.get("provinceId"));
        out.put("provinceName", r.get("provinceName"));
        out.put("locked", "LOCAL".equals(r.get("type")) && r.get("provinceId") != null);
        return out;
    }

    /**
     * Tóm tắt cho cột "Cung cấp" ở danh sách NCC: supplier_id -> {wholeBean, ground, regions, species, ...}.
     * 13/12 thêm missing = phần còn thiếu (v_supplier_status); thiếu thì NCC chưa gắn được vào sản phẩm.
     */
    public Map<Object, Map<String, Object>> summary() throws SQLException {
        try (Connection con = InventorySupport.open()) {
            List<Map<String, Object>> rows = InventorySupport.list(con, """
                    SELECT s.supplier_id, s.supplies_whole_bean AS whole_bean, s.supplies_ground AS ground,
                           (SELECT count(*) FROM supplier_regions x WHERE x.supplier_id = s.supplier_id) AS regions,
                           (SELECT count(*) FROM supplier_species x WHERE x.supplier_id = s.supplier_id) AS species,
                           (SELECT count(*) FROM supplier_varieties x WHERE x.supplier_id = s.supplier_id) AS varieties,
                           (SELECT count(*) FROM supplier_processes x WHERE x.supplier_id = s.supplier_id) AS processes,
                           (SELECT count(*) FROM supplier_roast_levels x WHERE x.supplier_id = s.supplier_id) AS roasts,
                           (SELECT count(*) FROM supplier_grind_sizes x WHERE x.supplier_id = s.supplier_id) AS grinds,
                           (SELECT array_to_string(v.missing, ', ') FROM v_supplier_status v
                            WHERE v.supplier_id = s.supplier_id) AS missing
                    FROM suppliers s""");
            Map<Object, Map<String, Object>> map = new LinkedHashMap<>();
            for (Map<String, Object> r : rows) map.put(r.get("supplierId"), r);
            return map;
        }
    }
}
