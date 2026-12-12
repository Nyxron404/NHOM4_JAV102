-- 12/12 Hạn bán theo độ tươi (việc C)
-- 1. Mốc độ tươi mới: nguyên hạt 3/21/35/60 ngày sau rang, xay sẵn 0/10/14/30 ngày sau xay.
-- 2. v_lot_freshness: thêm expiry_date, sell_by_date = sớm hơn trong (HSD - dispose_before_days - 1) và (ngày rang/xay + stop_days - 1).
--    Nhãn STALE đổi thành "Ngừng bán".
-- 3. fn_lot_stale(lot_id): lô quá mốc ngừng bán -> chặn bán ở POS, chuyển sang chờ xuất hủy.
-- NSX trên túi của bên thứ 3 coi là ngày rang.

UPDATE system_settings SET setting_value = v.val, updated_at = now()
FROM (VALUES ('fresh.whole.rest_days', '3'), ('fresh.whole.peak_days', '21'),
             ('fresh.whole.fade_days', '35'), ('fresh.whole.stop_days', '60'),
             ('fresh.ground.rest_days', '0'), ('fresh.ground.peak_days', '10'),
             ('fresh.ground.fade_days', '14'), ('fresh.ground.stop_days', '30')) AS v(key, val)
WHERE system_settings.setting_key = v.key;

CREATE OR REPLACE VIEW v_lot_freshness AS
WITH cfg AS (
    SELECT fn_fresh_days('fresh.whole.rest_days', 3)  AS w_rest,
           fn_fresh_days('fresh.whole.peak_days', 21) AS w_peak,
           fn_fresh_days('fresh.whole.fade_days', 35) AS w_fade,
           fn_fresh_days('fresh.whole.stop_days', 60) AS w_stop,
           fn_fresh_days('fresh.ground.rest_days', 0)  AS g_rest,
           fn_fresh_days('fresh.ground.peak_days', 10) AS g_peak,
           fn_fresh_days('fresh.ground.fade_days', 14) AS g_fade,
           fn_fresh_days('fresh.ground.stop_days', 30) AS g_stop,
           fn_fresh_days('inventory.dispose_before_days', 3) AS dispose_days,
           (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS today
), base AS (
    SELECT l.lot_id, pil.variant_id, l.roast_date, l.grind_date, l.expiry_date,
           COALESCE(g.is_whole_bean, true) AS is_whole_bean,
           CASE WHEN COALESCE(g.is_whole_bean, true) THEN l.roast_date
                ELSE COALESCE(l.grind_date, l.roast_date) END AS base_date,
           cfg.*
    FROM lots l
    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
    LEFT JOIN product_variants v ON v.variant_id = pil.variant_id
    LEFT JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
    CROSS JOIN cfg
), m AS (
    SELECT b.lot_id, b.variant_id, b.roast_date, b.grind_date, b.expiry_date, b.is_whole_bean, b.base_date,
           b.today, b.dispose_days,
           CASE WHEN b.is_whole_bean THEN b.w_rest ELSE b.g_rest END AS rest_days,
           CASE WHEN b.is_whole_bean THEN b.w_peak ELSE b.g_peak END AS peak_days,
           CASE WHEN b.is_whole_bean THEN b.w_fade ELSE b.g_fade END AS fade_days,
           CASE WHEN b.is_whole_bean THEN b.w_stop ELSE b.g_stop END AS stop_days,
           b.today - b.base_date AS age_days
    FROM base b
)
SELECT lot_id, variant_id, is_whole_bean, roast_date, grind_date, base_date, age_days,
       rest_days, peak_days, fade_days, stop_days,
       CASE WHEN base_date IS NULL THEN 'NO_DATE'
            WHEN age_days < rest_days THEN 'RESTING'
            WHEN age_days <= peak_days THEN 'PEAK'
            WHEN age_days < fade_days THEN 'GOOD'
            WHEN age_days < stop_days THEN 'FADING'
            ELSE 'STALE' END AS freshness,
       CASE WHEN base_date IS NULL THEN 'Chưa có ngày rang'
            WHEN age_days < rest_days THEN 'Đang nghỉ'
            WHEN age_days <= peak_days THEN 'Ngon nhất'
            WHEN age_days < fade_days THEN 'Còn tốt'
            WHEN age_days < stop_days THEN 'Giảm hương'
            ELSE 'Ngừng bán' END AS freshness_label,
       CASE WHEN base_date IS NULL THEN 5
            WHEN age_days < rest_days THEN 3
            WHEN age_days <= peak_days THEN 1
            WHEN age_days < fade_days THEN 2
            WHEN age_days < stop_days THEN 4
            ELSE 6 END AS sell_rank,
       CASE WHEN base_date IS NULL THEN NULL::date
            WHEN age_days < rest_days THEN base_date + rest_days
            WHEN age_days <= peak_days THEN base_date + peak_days + 1
            WHEN age_days < fade_days THEN base_date + fade_days
            WHEN age_days < stop_days THEN base_date + stop_days
            ELSE NULL::date END AS next_change_date,
       expiry_date,
       -- ngày cuối còn bán được: trước 3 ngày chờ xuất hủy theo HSD, và trước mốc ngừng bán theo độ tươi
       CASE WHEN expiry_date IS NULL AND base_date IS NULL THEN NULL::date
            ELSE LEAST(expiry_date - dispose_days - 1, base_date + stop_days - 1) END AS sell_by_date
FROM m;

COMMENT ON VIEW v_lot_freshness IS '12/12 Độ tươi + hạn bán (sell_by_date) của lô. Mốc ở system_settings fresh.*';

CREATE OR REPLACE FUNCTION fn_lot_stale(p_lot_id bigint)
RETURNS boolean
LANGUAGE sql STABLE
SET search_path TO 'public', 'pg_temp'
AS $fn$
  SELECT EXISTS (SELECT 1 FROM v_lot_freshness f WHERE f.lot_id = p_lot_id AND f.freshness = 'STALE')
$fn$;

COMMENT ON FUNCTION fn_lot_stale(bigint) IS '12/12 Lô quá mốc ngừng bán theo độ tươi: chặn bán, đưa vào chờ xuất hủy';
