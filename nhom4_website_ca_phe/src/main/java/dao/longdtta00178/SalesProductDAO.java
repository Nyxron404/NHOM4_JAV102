package dao.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import models.longdtta00178.SalesProductCard;
import uri.DBConnect;

/**
 * Dữ liệu cho cột trái màn bán hàng: mỗi hàng 1 biến thể (độ xay + khối lượng) kèm các lô bán được
 * (UC 131 tìm kiếm, 136 tồn còn hạn). Giá bán theo lô.
 */
public class SalesProductDAO {

    /**
     * 1 dòng = 1 biến thể ACTIVE + 1 khối lượng (07/12: khối lượng nằm ở LÔ, nhập kho cắt từ tên hàng trên
     * hóa đơn nhập; 1 biến thể có thể có lô 250g và lô 500g -> 2 dòng "Tên biến thể 250g", "Tên biến thể 500g").
     * Chỉ lấy lô CÓ GIÁ (07/12): lô chưa có giá không hiện, không cộng vào Còn bán, không tìm thấy theo mã.
     * Biến thể + khối lượng từng có lô có giá nhưng nay hết hàng / hết hạn -> vẫn 1 dòng, ô lô ghi "Hết hàng".
     * Biến thể chưa có lô có giá nào -> không hiện.
     */
    private static final String SQL_SELLABLE = """
            WITH params AS (
                SELECT CAST(? AS TEXT)    AS keyword,
                       CAST(? AS TEXT)    AS species_name,
                       CAST(? AS BOOLEAN) AS whole_bean,
                       CAST(? AS INT)     AS region_id,
                       CAST(? AS INT)     AS roast_level_id,
                       CAST(? AS BOOLEAN) AS in_stock_only,
                       CAST(? AS INT)     AS brew_method_id,     -- 12/12 dụng cụ pha của khách (tư vấn cỡ xay)
                       (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS today,
                       COALESCE((SELECT setting_value::int FROM system_settings
                                 WHERE setting_key = 'inventory.near_expiry_days'), 30) AS near_days
            ), lot_stock AS (            -- lô bán được: có giá, còn hạn bán (HSD > hôm nay + 3 ngày chờ xuất hủy), còn tồn
                SELECT a.variant_id, lo.weight_g, a.lot_id, lo.expiry_date, GREATEST(a.available_qty, 0) AS qty
                FROM v_lot_available a
                JOIN lots lo ON lo.lot_id = a.lot_id
                CROSS JOIN params
                WHERE lo.sale_price IS NOT NULL AND lo.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(lo.lot_id) AND a.on_hand_qty > 0
            ), variant_weights AS (      -- khối lượng biến thể từng có lô CÓ GIÁ (kể cả đã hết hàng / hết hạn)
                SELECT DISTINCT pil.variant_id, lo.weight_g
                FROM lots lo
                JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
                JOIN purchase_invoices pi       ON pi.purchase_invoice_id = pil.purchase_invoice_id
                WHERE pi.status <> 'CANCELLED' AND lo.sale_price IS NOT NULL
            ), weight_stock AS (         -- còn bán theo biến thể + khối lượng
                SELECT variant_id, weight_g, SUM(qty) AS sellable_qty, MIN(expiry_date) AS nearest_expiry
                FROM lot_stock
                GROUP BY variant_id, weight_g
            )
            SELECT v.variant_id, v.variant_code, v.variant_name, pr.product_name,
                   sp.species_name, r.region_name, pm.process_name, rl.roast_name,
                   (SELECT i.image_url FROM variant_images i
                    WHERE i.variant_id = v.variant_id ORDER BY i.sort_order LIMIT 1)          AS image_url,
                   (SELECT string_agg(f.note_name, ', ' ORDER BY f.note_name)
                    FROM variant_flavor_notes vf JOIN flavor_notes f ON f.flavor_note_id = vf.flavor_note_id
                    WHERE vf.variant_id = v.variant_id)                                       AS flavor_notes,
                   -- 14/12 nhóm nốt hương (Ngọt, Hoa, Trái cây...) cho ô lọc "Nốt hương" ở quầy
                   (SELECT string_agg(DISTINCT f.category, ',')
                    FROM variant_flavor_notes vf JOIN flavor_notes f ON f.flavor_note_id = vf.flavor_note_id
                    WHERE vf.variant_id = v.variant_id)                                       AS note_groups,
                   -- 14/12 6 chỉ số vị: điểm đã nhập, ô trống lấy điểm ước tính (fn_flavor_estimate)
                   COALESCE(v.aroma_score, est.aroma)           AS t_aroma,
                   COALESCE(v.acidity_score, est.acidity)       AS t_acidity,
                   COALESCE(v.sweetness_score, est.sweetness)   AS t_sweetness,
                   COALESCE(v.bitterness_score, est.bitterness) AS t_bitterness,
                   COALESCE(v.body_score, est.body)             AS t_body,
                   COALESCE(v.aftertaste_score, est.aftertaste) AS t_aftertaste,
                   (v.aroma_score IS NULL OR v.acidity_score IS NULL OR v.sweetness_score IS NULL
                    OR v.bitterness_score IS NULL OR v.body_score IS NULL OR v.aftertaste_score IS NULL) AS t_estimated,
                   vw.weight_g, g.grind_name, g.is_whole_bean,
                   COALESCE(m.min_stock_level, fn_default_min_stock(vw.weight_g))             AS min_stock_level,
                   COALESCE(vs.sellable_qty, 0)                                               AS sellable_qty,
                   COALESCE(vs.nearest_expiry <= params.today + params.near_days, false)      AS has_near_expiry,
                   -- 12/12 độ hợp với dụng cụ pha: nguyên hạt luôn hợp (xay khi pha); xay sẵn theo brew_method_grind_sizes
                   CASE WHEN params.brew_method_id IS NULL THEN NULL
                        WHEN EXISTS (SELECT 1 FROM variant_brew_methods f WHERE f.variant_id = v.variant_id
                                       AND f.brew_method_id = params.brew_method_id) THEN 'FEATURED'   -- gợi ý nổi bật
                        WHEN g.is_whole_bean THEN 'WHOLE'
                        WHEN EXISTS (SELECT 1 FROM brew_method_grind_sizes b WHERE b.brew_method_id = params.brew_method_id
                                       AND b.grind_size_id = v.grind_size_id AND b.is_recommended) THEN 'BEST'
                        WHEN EXISTS (SELECT 1 FROM brew_method_grind_sizes b WHERE b.brew_method_id = params.brew_method_id
                                       AND b.grind_size_id = v.grind_size_id) THEN 'OK'
                        ELSE 'NO' END                                                          AS brew_fit,
                   -- 12/12 độ hợp VỊ hạt với cách pha (thân, độ chua, mức rang): GREAT / GOOD / POOR
                   CASE WHEN params.brew_method_id IS NULL THEN NULL
                        ELSE fn_taste_fit(v.variant_id, params.brew_method_id) END             AS taste_fit
            FROM product_variants v
            JOIN products pr               ON pr.product_id = v.product_id
            JOIN grind_sizes g             ON g.grind_size_id = v.grind_size_id
            LEFT JOIN growing_regions r    ON r.region_id = v.region_id
            LEFT JOIN coffee_varieties cv  ON cv.variety_id = v.variety_id
            LEFT JOIN coffee_species sp    ON sp.species_id = cv.species_id
            LEFT JOIN processing_methods pm ON pm.process_id = v.process_id
            LEFT JOIN roast_levels rl      ON rl.roast_level_id = v.roast_level_id
            JOIN variant_weights vw        ON vw.variant_id = v.variant_id
            LEFT JOIN weight_stock vs      ON vs.variant_id = v.variant_id AND vs.weight_g IS NOT DISTINCT FROM vw.weight_g
            LEFT JOIN variant_weight_min_stock m ON m.variant_id = v.variant_id AND m.weight_g = vw.weight_g
            LEFT JOIN LATERAL fn_flavor_estimate(v.variant_id) est ON true
            CROSS JOIN params
            WHERE v.status = 'ACTIVE' AND pr.status = 'ACTIVE'
              AND (params.keyword IS NULL
                   OR v.variant_code ILIKE '%' || params.keyword || '%'
                   OR f_search_key(pr.product_name) LIKE '%' || f_search_key(params.keyword) || '%'
                   OR f_search_key(v.variant_name)  LIKE '%' || f_search_key(params.keyword) || '%'
                   OR f_search_key(v.variant_name || ' ' || vw.weight_g || 'g') LIKE '%' || f_search_key(params.keyword) || '%'
                   OR EXISTS (SELECT 1 FROM lots lo2                                   -- tìm theo mã lô
                              JOIN purchase_invoice_lines pil2 ON pil2.purchase_line_id = lo2.purchase_line_id
                              WHERE pil2.variant_id = v.variant_id
                                AND lo2.sale_price IS NOT NULL
                                AND lo2.weight_g IS NOT DISTINCT FROM vw.weight_g
                                AND lo2.lot_code ILIKE '%' || params.keyword || '%'))
              AND (params.species_name   IS NULL OR sp.species_name    = params.species_name)
              AND (params.whole_bean     IS NULL OR g.is_whole_bean     = params.whole_bean)
              AND (params.region_id      IS NULL OR v.region_id         = params.region_id)
              AND (params.roast_level_id IS NULL OR v.roast_level_id    = params.roast_level_id)
              AND (params.in_stock_only  IS NOT TRUE OR COALESCE(vs.sellable_qty, 0) > 0)
            -- Có chọn dụng cụ pha: xay đúng cỡ khuyên dùng lên đầu, rồi nguyên hạt, hợp được, không hợp cuối
            ORDER BY CASE WHEN params.brew_method_id IS NULL THEN 0
                          WHEN EXISTS (SELECT 1 FROM variant_brew_methods f WHERE f.variant_id = v.variant_id
                                         AND f.brew_method_id = params.brew_method_id) THEN 0
                          WHEN g.is_whole_bean THEN 2
                          WHEN EXISTS (SELECT 1 FROM brew_method_grind_sizes b WHERE b.brew_method_id = params.brew_method_id
                                         AND b.grind_size_id = v.grind_size_id AND b.is_recommended) THEN 1
                          WHEN EXISTS (SELECT 1 FROM brew_method_grind_sizes b WHERE b.brew_method_id = params.brew_method_id
                                         AND b.grind_size_id = v.grind_size_id) THEN 3
                          ELSE 4 END,
                     pr.product_name, v.display_order, v.variant_id, vw.weight_g NULLS LAST
            """;

    /**
     * Lấy các biến thể đang bán. Tham số null = không lọc.
     *
     * @param keyword      tên sản phẩm / biến thể (không dấu), mã biến thể hoặc mã lô
     * @param speciesName  Arabica, Robusta, Liberica...
     * @param wholeBean    true = nguyên hạt, false = xay sẵn
     * @param regionId     vùng trồng
     * @param roastLevelId mức rang
     * @param inStockOnly  true = bỏ các biến thể hết hàng
     */
    public List<SalesProductCard> findSellableCards(String keyword, String speciesName, Boolean wholeBean,
            Integer regionId, Integer roastLevelId, boolean inStockOnly) throws SQLException {
        return findSellableCards(keyword, speciesName, wholeBean, regionId, roastLevelId, inStockOnly, null);
    }

    /** 12/12: brewMethodId = dụng cụ pha của khách -> mỗi thẻ có brewFit (FEATURED / BEST / OK / WHOLE / NO), xếp hợp lên đầu */
    public List<SalesProductCard> findSellableCards(String keyword, String speciesName, Boolean wholeBean,
            Integer regionId, Integer roastLevelId, boolean inStockOnly, Integer brewMethodId) throws SQLException {

        Map<String, SalesProductCard> cards = new LinkedHashMap<>();    // khóa "biến thể-khối lượng", giữ thứ tự

        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(SQL_SELLABLE)) {
            setText(ps, 1, keyword);
            setText(ps, 2, speciesName);
            if (wholeBean == null) ps.setNull(3, Types.BOOLEAN); else ps.setBoolean(3, wholeBean);
            setInt(ps, 4, regionId);
            setInt(ps, 5, roastLevelId);
            ps.setBoolean(6, inStockOnly);
            setInt(ps, 7, brewMethodId);

            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    SalesProductCard card = new SalesProductCard();
                    card.setVariantId(rs.getInt("variant_id"));
                    card.setVariantCode(rs.getString("variant_code"));
                    card.setVariantName(rs.getString("variant_name"));
                    card.setProductName(rs.getString("product_name"));
                    card.setSpeciesName(rs.getString("species_name"));
                    card.setRegionName(rs.getString("region_name"));
                    card.setProcessName(rs.getString("process_name"));
                    card.setRoastName(rs.getString("roast_name"));
                    card.setImageUrl(rs.getString("image_url"));
                    card.setFlavorNotes(rs.getString("flavor_notes"));
                    card.setWeightG((Integer) rs.getObject("weight_g"));
                    card.setGrindName(rs.getString("grind_name"));
                    card.setWholeBean(rs.getBoolean("is_whole_bean"));
                    card.setMinStockLevel(rs.getInt("min_stock_level"));
                    card.setSellableQty(rs.getInt("sellable_qty"));
                    card.setNearExpiry(rs.getBoolean("has_near_expiry"));
                    card.setBrewFit(rs.getString("brew_fit"));
                    card.setTasteFit(rs.getString("taste_fit"));
                    Map<String, Object> taste = new LinkedHashMap<>();       // 14/12 xem nhanh vị + lọc khẩu vị
                    taste.put("aroma", rs.getObject("t_aroma"));
                    taste.put("acidity", rs.getObject("t_acidity"));
                    taste.put("sweetness", rs.getObject("t_sweetness"));
                    taste.put("bitterness", rs.getObject("t_bitterness"));
                    taste.put("body", rs.getObject("t_body"));
                    taste.put("aftertaste", rs.getObject("t_aftertaste"));
                    taste.put("estimated", rs.getBoolean("t_estimated"));
                    taste.put("noteGroups", rs.getString("note_groups"));
                    card.setTaste(taste);
                    cards.put(card.getCardKey(), card);
                }
            }
        }
        attachLots(cards, keyword);
        // Giá hiện ở hàng = giá lô có giá, hạn gần nhất (lô được chọn sẵn); không còn lô có giá -> null
        for (SalesProductCard c : cards.values()) {
            c.getLots().stream().map(l -> (java.math.BigDecimal) l.get("salePrice")).filter(java.util.Objects::nonNull)
                    .findFirst().ifPresent(c::setSalePrice);
        }
        return new ArrayList<>(cards.values());
    }

    /**
     * Gắn danh sách lô vào từng biến thể (ô chọn lô) + đánh dấu lô khớp mã lô đang tìm.
     * Lô trong ô chọn: có giá, còn hạn bán, tồn > 0. Lô bị đơn chờ khác giữ hết (tồn > 0, còn bán 0) vẫn hiện.
     * Lô tồn <= 0 không hiện: có hàng thật thì quét QR trên túi để bán âm (addLot tra thẳng DB).
     */
    private void attachLots(Map<String, SalesProductCard> byKey, String keyword) throws SQLException {
        if (byKey.isEmpty()) return;
        Integer[] variantIds = byKey.values().stream().map(SalesProductCard::getVariantId).distinct().toArray(Integer[]::new);
        String sql = """
                SELECT a.variant_id, lo.weight_g, lo.lot_id, lo.lot_code, lo.expiry_date, lo.sale_price,
                       fn_lot_sell_price(lo.lot_id) AS sell_price, fn_lot_markdown_pct(lo.lot_id) AS markdown_pct,   -- 12/12 giá xả
                       a.on_hand_qty, a.reserved_qty, GREATEST(a.available_qty, 0) AS qty,
                       -- 12/12 cận hạn = giảm hương theo độ tươi, hoặc HSD trong số ngày cận hạn (lưới an toàn)
                       (f.freshness = 'FADING'
                        OR lo.expiry_date <= (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
                           + COALESCE((SELECT setting_value::int FROM system_settings
                                       WHERE setting_key = 'inventory.near_expiry_days'), 30)) AS near_expiry,
                       lo.roast_date, lo.grind_date, f.age_days, f.freshness, f.freshness_label, f.sell_rank,
                       f.next_change_date, f.sell_by_date
                FROM v_lot_available a
                JOIN lots lo ON lo.lot_id = a.lot_id
                LEFT JOIN v_lot_freshness f ON f.lot_id = lo.lot_id   -- độ tươi theo ngày rang / ngày xay (12/12)
                WHERE a.variant_id = ANY (?)
                  AND lo.sale_price IS NOT NULL                      -- lô chưa có giá: không lấy ra
                  AND lo.roast_date IS NOT NULL                      -- 12/12 thiếu ngày rang: chờ bổ sung
                  AND lo.expiry_date > fn_sell_cutoff() AND NOT fn_lot_stale(lo.lot_id)              -- 3 ngày cuối: chờ xuất hủy, không bán
                  AND a.on_hand_qty > 0
                -- Cận hạn lên trước để kịp bán, sau đó lô ngon nhất, cùng mức thì HSD gần trước
                ORDER BY near_expiry DESC, COALESCE(f.sell_rank, 5), lo.expiry_date, lo.lot_id
                """;
        String kw = keyword == null ? null : keyword.trim().toUpperCase();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setArray(1, con.createArrayOf("integer", variantIds));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    SalesProductCard c = byKey.get(SalesProductCard.key(rs.getInt("variant_id"), (Integer) rs.getObject("weight_g")));
                    if (c == null) continue;
                    Map<String, Object> lot = new LinkedHashMap<>();
                    lot.put("lotId", rs.getLong("lot_id"));
                    lot.put("lotCode", rs.getString("lot_code"));
                    lot.put("expiryDate", rs.getObject("expiry_date", java.time.LocalDate.class));
                    lot.put("qty", rs.getInt("qty"));                 // còn bán
                    lot.put("onHand", rs.getInt("on_hand_qty"));      // tồn kho
                    lot.put("reserved", rs.getInt("reserved_qty"));   // đơn chờ đang giữ
                    lot.put("nearExpiry", rs.getBoolean("near_expiry"));
                    lot.put("salePrice", rs.getBigDecimal("sell_price"));        // 12/12 giá bán thực tế (đã trừ giá xả)
                    lot.put("listPrice", rs.getBigDecimal("sale_price"));        // giá lô gốc
                    lot.put("markdownPct", rs.getObject("markdown_pct"));
                    lot.put("roastDate", rs.getObject("roast_date", java.time.LocalDate.class));
                    lot.put("grindDate", rs.getObject("grind_date", java.time.LocalDate.class));
                    lot.put("ageDays", rs.getObject("age_days"));                 // số ngày từ ngày rang (xay sẵn: ngày xay)
                    lot.put("freshness", rs.getString("freshness"));              // NO_DATE / RESTING / PEAK / GOOD / FADING / STALE
                    lot.put("freshnessLabel", rs.getString("freshness_label"));
                    lot.put("nextChangeDate", rs.getObject("next_change_date", java.time.LocalDate.class));
                    lot.put("sellByDate", rs.getObject("sell_by_date", java.time.LocalDate.class));   // 12/12 hạn bán
                    c.getLots().add(lot);
                    if (kw != null && !kw.isEmpty() && c.getMatchedLotId() == null
                            && rs.getString("lot_code").toUpperCase().contains(kw)) {
                        c.setMatchedLotId(rs.getLong("lot_id"));
                    }
                }
            }

            // Tìm theo mã lô mà lô đó không bán được -> ghi chú, không chọn sẵn lô khác
            if (kw != null && !kw.isEmpty()) {
                String sqlMatched = """
                        SELECT pil.variant_id, lo.weight_g, lo.lot_code, lo.expiry_date,
                               COALESCE(SUM(m.quantity_change), 0) AS qty,
                               lo.expiry_date < (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS expired,
                               lo.expiry_date <= fn_sell_cutoff() AS to_dispose
                        FROM lots lo
                        JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
                        LEFT JOIN stock_movements m     ON m.lot_id = lo.lot_id
                        WHERE pil.variant_id = ANY (?) AND lo.lot_code ILIKE '%' || ? || '%'
                          AND lo.sale_price IS NOT NULL AND lo.expiry_date IS NOT NULL
                        GROUP BY pil.variant_id, lo.weight_g, lo.lot_id, lo.lot_code, lo.expiry_date
                        ORDER BY lo.expiry_date DESC
                        """;
                try (PreparedStatement ps2 = con.prepareStatement(sqlMatched)) {
                    ps2.setArray(1, con.createArrayOf("integer", variantIds));
                    ps2.setString(2, keyword.trim());
                    try (ResultSet rs = ps2.executeQuery()) {
                        while (rs.next()) {
                            SalesProductCard c = byKey.get(SalesProductCard.key(rs.getInt("variant_id"), (Integer) rs.getObject("weight_g")));
                            if (c == null || c.getMatchedLotId() != null || c.getMatchedLotNote() != null) continue;
                            java.time.LocalDate exp = rs.getObject("expiry_date", java.time.LocalDate.class);
                            String hsd = exp.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"));
                            c.setMatchedLotNote("Lô " + rs.getString("lot_code") + (rs.getBoolean("expired")
                                    ? " đã hết hạn ngày " + hsd + ", không bán được"
                                    : rs.getBoolean("to_dispose")
                                    ? " HSD " + hsd + ", đã vào danh sách chờ xuất hủy, không bán được"
                                    : " đã hết hàng trên hệ thống (tồn " + rs.getInt("qty")
                                      + "). Có hàng thật thì quét QR trên túi"));
                        }
                    }
                }
            }
        }
    }

    /**
     * "Phiên bản" tồn kho + đơn chờ: màn bán hàng hỏi mỗi 3 giây, khác lần trước mới tải lại danh sách.
     * Đổi khi: có phiếu kho mới (bán, nhập, hủy, kiểm kê), đơn chờ được thêm / sửa / xóa hàng / tạo / đóng,
     * giá lô đổi.
     */
    public String findStockVersion() throws SQLException {
        String sql = """
                SELECT md5(
                    COALESCE((SELECT max(movement_id) FROM stock_movements)::text, '0') || '|' ||
                    COALESCE((SELECT string_agg(sales_invoice_id || '@' || floor(extract(epoch FROM last_activity_at) * 1000),
                                                ',' ORDER BY sales_invoice_id)
                              FROM sales_invoices WHERE order_status = 'DRAFT'), '') || '|' ||
                    COALESCE((SELECT string_agg(lot_id || ':' || COALESCE(sale_price::text, ''), ',' ORDER BY lot_id)
                              FROM lots), ''))
                """;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getString(1);
        }
    }

    /** Danh mục cho các ô lọc (loài, vùng trồng, mức rang): tải 1 lần khi mở trang. */
    public Map<String, List<Map<String, Object>>> findFilterOptions() throws SQLException {
        Map<String, List<Map<String, Object>>> result = new LinkedHashMap<>();
        try (Connection con = connect()) {
            result.put("species", lookup(con,
                    "SELECT species_id AS id, species_name AS name FROM coffee_species ORDER BY species_name"));
            result.put("regions", lookup(con,
                    "SELECT region_id AS id, region_name AS name FROM growing_regions ORDER BY region_name"));
            result.put("roastLevels", lookup(con,
                    "SELECT roast_level_id AS id, roast_name AS name FROM roast_levels ORDER BY sort_order"));
            // 12/12 dụng cụ pha + công thức ngắn để nhân viên đọc cho khách: "1:8 · 92–96°C · 4–5 phút · Xay vừa"
            result.put("brewMethods", lookup(con, """
                    SELECT b.brew_method_id AS id, b.method_name AS name,
                           concat_ws(' · ', b.coffee_water_ratio, b.water_temp_c, b.brew_time,
                                     (SELECT string_agg(g.grind_name, ', ' ORDER BY g.sort_order)
                                      FROM brew_method_grind_sizes x JOIN grind_sizes g ON g.grind_size_id = x.grind_size_id
                                      WHERE x.brew_method_id = b.brew_method_id AND x.is_recommended)) AS detail
                    FROM brew_methods b ORDER BY b.brew_method_id
                    """));
            // 12/12 xay tại quầy: các cỡ xay + cỡ khuyên dùng của từng cách pha (id = cách pha, name = cỡ xay)
            result.put("grindSizes", lookup(con,
                    "SELECT grind_size_id AS id, grind_name AS name FROM grind_sizes WHERE NOT is_whole_bean ORDER BY sort_order"));
            result.put("brewGrinds", lookup(con,
                    "SELECT brew_method_id AS id, grind_size_id::text AS name FROM brew_method_grind_sizes WHERE is_recommended"));
            // 14/12 nhóm nốt hương (Ngọt, Hoa, Trái cây...) cho ô lọc "Nốt hương"
            result.put("noteGroups", lookup(con, """
                    SELECT CAST(row_number() OVER (ORDER BY category) AS INT) AS id, category AS name
                    FROM (SELECT DISTINCT category FROM flavor_notes WHERE category IS NOT NULL) c
                    """));
        }
        return result;
    }

    private List<Map<String, Object>> lookup(Connection con, String sql) throws SQLException {
        List<Map<String, Object>> list = new ArrayList<>();
        try (PreparedStatement ps = con.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("id", rs.getInt("id"));
                item.put("name", rs.getString("name"));
                if (rs.getMetaData().getColumnCount() >= 3) item.put("detail", rs.getString(3));   // 12/12 công thức pha
                list.add(item);
            }
        }
        return list;
    }

    /** uri.DBConnect trả null khi lỗi -> đổi thành exception để servlet báo lỗi rõ ràng. */
    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) {
            throw new SQLException("Không kết nối được database (xem log Tomcat)");
        }
        return con;
    }

    private static void setText(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null || value.isBlank()) ps.setNull(index, Types.VARCHAR);
        else ps.setString(index, value.trim());
    }

    private static void setInt(PreparedStatement ps, int index, Integer value) throws SQLException {
        if (value == null) ps.setNull(index, Types.INTEGER);
        else ps.setInt(index, value);
    }
}
