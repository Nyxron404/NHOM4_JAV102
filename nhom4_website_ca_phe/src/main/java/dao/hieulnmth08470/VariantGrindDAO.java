package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * UC Gán độ xay theo biến thể cà phê (bảng variant_grind_options).
 *
 * Gợi ý tự động = PHÙ HỢP ∩ LÀM ĐƯỢC
 *   - PHÙ HỢP  : nguyên hạt luôn phù hợp; độ xay xay sẵn phù hợp khi nằm trong bảng gán độ xay
 *                (brew_method_grind_sizes) của các cách pha đã gán cho biến thể (variant_brew_methods).
 *   - LÀM ĐƯỢC : theo mặt hàng NCC chào bán (supplier_offerings). Chưa khai báo NCC nào -> không giới hạn.
 *                Có NCC giao nhân xanh / rang nguyên hạt -> làm được mọi độ xay.
 *                Chỉ có NCC giao rang xay sẵn -> chỉ đúng các độ xay NCC giao, KHÔNG bán được nguyên hạt.
 * Người dùng vẫn tick / bỏ tick tùy ý; chỉ LÀM ĐƯỢC là quy tắc cứng (server kiểm tra lại khi lưu).
 */
public class VariantGrindDAO {

    /** Dạng hàng NCC giao (cột supplier_offerings.supply_form). */
    public static final String GREEN = "GREEN";
    public static final String ROASTED_WHOLE = "ROASTED_WHOLE";
    public static final String ROASTED_GROUND = "ROASTED_GROUND";

    // Phần SELECT dùng chung cho danh sách và chi tiết biến thể
    private static final String VARIANT_SELECT = """
            SELECT v.variant_id, v.variant_code, v.variant_name, p.product_name,
                   s.species_id, s.species_name, cv.variety_name, gr.region_name, pm.process_name, rl.roast_name,
                   (SELECT count(*) FROM variant_grind_options o WHERE o.variant_id = v.variant_id) AS option_count,
                   (SELECT count(*) FROM packages pk WHERE pk.variant_id = v.variant_id AND pk.status = 'ACTIVE') AS package_count,
                   (SELECT count(*) FROM supplier_offerings so WHERE so.variant_id = v.variant_id) AS offer_count,
                   (SELECT count(*) FROM variant_brew_methods vb WHERE vb.variant_id = v.variant_id) AS brew_count
              FROM product_variants v
              JOIN products p              ON p.product_id = v.product_id
              LEFT JOIN coffee_varieties cv ON cv.variety_id = v.variety_id
              LEFT JOIN coffee_species s    ON s.species_id = cv.species_id
              LEFT JOIN growing_regions gr  ON gr.region_id = v.region_id
              LEFT JOIN processing_methods pm ON pm.process_id = v.process_id
              LEFT JOIN roast_levels rl     ON rl.roast_level_id = v.roast_level_id
            """;

    /** Danh sách biến thể (bỏ biến thể đã ngừng), lọc theo từ khóa và loài cà phê. */
    public List<Map<String, Object>> variants(String keyword, Integer speciesId) throws SQLException {
        try (Connection con = InventorySupport.open()) {
            // CAST(? AS ...) vì tham số null được gửi dưới dạng VARCHAR (xem InventorySupport.bind)
            return InventorySupport.list(con, VARIANT_SELECT + """
                     WHERE v.status <> 'INACTIVE'
                       AND (CAST(? AS TEXT) IS NULL OR v.variant_name ILIKE '%' || CAST(? AS TEXT) || '%'
                            OR v.variant_code ILIKE '%' || CAST(? AS TEXT) || '%'
                            OR p.product_name ILIKE '%' || CAST(? AS TEXT) || '%')
                       AND (CAST(? AS INT) IS NULL OR s.species_id = CAST(? AS INT))
                     ORDER BY s.species_name NULLS LAST, p.product_name, v.display_order, v.variant_name
                    """, keyword, keyword, keyword, keyword, speciesId, speciesId);
        }
    }

    /** Danh sách loài cho ô lọc. */
    public List<Map<String, Object>> species() throws SQLException {
        try (Connection con = InventorySupport.open()) {
            return InventorySupport.list(con, "SELECT species_id, species_name FROM coffee_species ORDER BY species_name");
        }
    }

    /**
     * Toàn bộ dữ liệu cho màn hình gán độ xay của 1 biến thể:
     * variant, grinds (mỗi độ xay kèm phù hợp / làm được / gợi ý / đang chọn), brews, offers, packages.
     * @return null nếu không có biến thể
     */
    public Map<String, Object> detail(int variantId) throws SQLException {
        try (Connection con = InventorySupport.open()) {
            Map<String, Object> variant = InventorySupport.one(con, VARIANT_SELECT + " WHERE v.variant_id = ?", variantId);
            if (variant == null) return null;

            // Cách pha đã gán cho biến thể (do trang Sản phẩm khai báo)
            List<Map<String, Object>> brews = InventorySupport.list(con, """
                    SELECT bm.brew_method_id, bm.method_name
                      FROM variant_brew_methods vb JOIN brew_methods bm ON bm.brew_method_id = vb.brew_method_id
                     WHERE vb.variant_id = ? ORDER BY bm.method_name
                    """, variantId);
            // Mặt hàng NCC chào bán cho biến thể này
            List<Map<String, Object>> offers = InventorySupport.list(con, """
                    SELECT so.offering_id, so.supply_form, so.grind_size_id, so.note,
                           su.supplier_code, su.supplier_name, su.status AS supplier_status, g.grind_name
                      FROM supplier_offerings so
                      JOIN suppliers su ON su.supplier_id = so.supplier_id
                      LEFT JOIN grind_sizes g ON g.grind_size_id = so.grind_size_id
                     WHERE so.variant_id = ? ORDER BY su.supplier_name
                    """, variantId);
            // Gói đang có của biến thể (để cảnh báo gói dùng độ xay không còn bán)
            List<Map<String, Object>> packages = InventorySupport.list(con, """
                    SELECT pk.sku, pk.weight_g, pk.grind_size_id, pk.status, g.grind_name
                      FROM packages pk JOIN grind_sizes g ON g.grind_size_id = pk.grind_size_id
                     WHERE pk.variant_id = ? ORDER BY pk.weight_g, g.sort_order
                    """, variantId);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("variant", variant);
            data.put("grinds", grindRows(con, variantId, offers));
            data.put("brews", brews);
            data.put("offers", offers);
            data.put("packages", packages);
            return data;
        }
    }

    /**
     * Mỗi độ xay 1 dòng: brewNames (cách pha dùng nó), recommended, suitable, feasible, suggested,
     * selected / isDefault / isManual (phần đã lưu).
     */
    private List<Map<String, Object>> grindRows(Connection con, int variantId, List<Map<String, Object>> offers)
            throws SQLException {
        // Độ xay của các cách pha đã gán cho biến thể; is_recommended = độ xay ★ của cách pha đó
        List<Map<String, Object>> brewGrinds = InventorySupport.list(con, """
                SELECT bg.grind_size_id, bm.method_name, bg.is_recommended
                  FROM variant_brew_methods vb
                  JOIN brew_methods bm ON bm.brew_method_id = vb.brew_method_id
                  JOIN brew_method_grind_sizes bg ON bg.brew_method_id = vb.brew_method_id
                 WHERE vb.variant_id = ? ORDER BY bm.method_name
                """, variantId);
        // Phần đã lưu
        Map<Number, Map<String, Object>> saved = new LinkedHashMap<>();
        for (Map<String, Object> o : InventorySupport.list(con,
                "SELECT grind_size_id, is_default, is_manual FROM variant_grind_options WHERE variant_id = ?", variantId)) {
            saved.put(((Number) o.get("grindSizeId")).intValue(), o);
        }
        Set<Integer> feasible = feasibleGrinds(con, offers);   // null = không giới hạn

        List<Map<String, Object>> rows = new ArrayList<>();
        for (Map<String, Object> g : InventorySupport.list(con,
                "SELECT grind_size_id, grind_code, grind_name, is_whole_bean, sort_order FROM grind_sizes ORDER BY sort_order")) {
            int id = ((Number) g.get("grindSizeId")).intValue();
            boolean wholeBean = Boolean.TRUE.equals(g.get("isWholeBean"));
            // Gom tên các cách pha dùng độ xay này, và xem có cách pha nào khuyến nghị nó không
            List<String> brewNames = new ArrayList<>();
            boolean recommended = false;
            for (Map<String, Object> bg : brewGrinds) {
                if (((Number) bg.get("grindSizeId")).intValue() != id) continue;
                brewNames.add((String) bg.get("methodName"));
                recommended |= Boolean.TRUE.equals(bg.get("isRecommended"));
            }
            // PHÙ HỢP: nguyên hạt luôn phù hợp (khách tự xay); xay sẵn phải có cách pha dùng nó
            boolean suitable = wholeBean || !brewNames.isEmpty();
            // LÀM ĐƯỢC: theo dạng hàng NCC giao
            boolean canMake = feasible == null || feasible.contains(id);
            Map<String, Object> s = saved.get(id);

            Map<String, Object> row = new LinkedHashMap<>(g);
            row.put("brewNames", brewNames);
            row.put("recommended", recommended);
            row.put("suitable", suitable);
            row.put("feasible", canMake);
            row.put("suggested", suitable && canMake);   // gợi ý = phù hợp ∩ làm được
            row.put("selected", s != null);
            row.put("isDefault", s != null && Boolean.TRUE.equals(s.get("isDefault")));
            row.put("isManual", s != null && Boolean.TRUE.equals(s.get("isManual")));
            rows.add(row);
        }
        return rows;
    }

    /**
     * Tập độ xay LÀM ĐƯỢC theo mặt hàng NCC; null = không giới hạn
     * (chưa khai báo NCC, hoặc có NCC giao nhân xanh / rang nguyên hạt -> cửa hàng tự xay được mọi cỡ).
     */
    private Set<Integer> feasibleGrinds(Connection con, List<Map<String, Object>> offers) {
        if (offers.isEmpty()) return null;
        Set<Integer> grinds = new LinkedHashSet<>();
        for (Map<String, Object> o : offers) {
            if (!ROASTED_GROUND.equals(o.get("supplyForm"))) return null;   // hạt nguyên -> xay được mọi cỡ
            grinds.add(((Number) o.get("grindSizeId")).intValue());      // xay sẵn -> chỉ đúng cỡ NCC giao
        }
        return grinds;
    }

    /**
     * Lưu độ xay được bán của biến thể (xóa phần cũ rồi thêm lại trong 1 giao dịch).
     * @param grindIds  các độ xay được tick
     * @param defaultId độ xay mặc định (phải nằm trong grindIds); null = tự chọn
     * @return số độ xay đã lưu
     * @throws IllegalArgumentException khi chọn độ xay mà NCC không làm được
     */
    public int save(int variantId, List<Integer> grindIds, Integer defaultId) throws SQLException {
        Map<String, Object> data = detail(variantId);
        if (data == null) throw new IllegalArgumentException("Không tìm thấy biến thể cà phê");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> grinds = (List<Map<String, Object>>) data.get("grinds");

        Map<Integer, Map<String, Object>> byId = new LinkedHashMap<>();
        for (Map<String, Object> g : grinds) byId.put(((Number) g.get("grindSizeId")).intValue(), g);

        // Kiểm tra quy tắc cứng: chỉ lưu độ xay có thật và LÀM ĐƯỢC theo NCC
        Set<Integer> chosen = new LinkedHashSet<>(grindIds);
        for (Integer id : chosen) {
            Map<String, Object> g = byId.get(id);
            if (g == null) throw new IllegalArgumentException("Độ xay không tồn tại (có thể đã bị xóa)");
            if (!Boolean.TRUE.equals(g.get("feasible"))) {
                throw new IllegalArgumentException("Không bán được dạng “" + g.get("grindName")
                        + "”: nhà cung cấp chỉ giao hàng đã xay sẵn ở cỡ khác");
            }
        }
        // Độ xay mặc định: lấy cái người dùng chọn; không có thì ưu tiên độ xay khuyến nghị, rồi tới cái đầu tiên
        Integer def = defaultId != null && chosen.contains(defaultId) ? defaultId : null;
        if (def == null) {
            for (Integer id : chosen) {
                if (Boolean.TRUE.equals(byId.get(id).get("recommended"))) { def = id; break; }
            }
        }
        if (def == null && !chosen.isEmpty()) def = chosen.iterator().next();
        final Integer defaultGrind = def;

        try (Connection con = InventorySupport.open()) {
            return InventorySupport.inTransaction(con, c -> {
                InventorySupport.exec(c, "DELETE FROM variant_grind_options WHERE variant_id = ?", variantId);
                for (Integer id : chosen) {
                    // is_manual = độ xay người dùng tự thêm dù hệ thống không gợi ý
                    boolean manual = !Boolean.TRUE.equals(byId.get(id).get("suggested"));
                    InventorySupport.exec(c, """
                            INSERT INTO variant_grind_options (variant_id, grind_size_id, is_default, is_manual)
                            VALUES (?, ?, ?, ?)
                            """, variantId, id, id.equals(defaultGrind), manual);
                }
                return chosen.size();
            });
        }
    }
}
