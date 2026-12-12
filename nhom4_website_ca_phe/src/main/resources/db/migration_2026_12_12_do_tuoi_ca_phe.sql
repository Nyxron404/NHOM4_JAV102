-- =====================================================================
-- 12/12/2026  Độ tươi cà phê theo ngày rang, tách NGUYÊN HẠT / XAY SẴN
--   1. Cấu hình mốc ngày cho 2 nhóm (chủ sửa được ở trang cấu hình)
--   2. lots.grind_date: ngày xay của lô xay sẵn (trống = coi như ngày rang)
--   3. fn_fresh_days(): đọc 1 mốc, thiếu thì dùng mặc định
--   4. v_lot_freshness: tuổi + trạng thái tươi của từng lô
-- Trạng thái (tính từ ngày rang; xay sẵn tính từ ngày xay nếu có):
--   NO_DATE  chưa có ngày rang
--   RESTING  đang nghỉ (tuổi < rest_days), hạt còn nhiều CO2, chưa nên bán
--   PEAK     ngon nhất (rest_days <= tuổi <= peak_days)
--   GOOD     còn tốt   (peak_days < tuổi < fade_days)
--   FADING   giảm hương (fade_days <= tuổi < stop_days), nên giảm giá
--   STALE    ngừng bán giá đặc sản (tuổi >= stop_days), bán xả hoặc hủy
-- Chạy lại được nhiều lần.
-- =====================================================================

-- 1. Cấu hình
INSERT INTO system_settings (setting_key, setting_value, description, updated_at) VALUES
  ('fresh.whole.rest_days',  '3',  'Nguyên hạt: số ngày nghỉ sau rang trước khi bán', now()),
  ('fresh.whole.peak_days',  '30', 'Nguyên hạt: ngon nhất đến ngày thứ', now()),
  ('fresh.whole.fade_days',  '45', 'Nguyên hạt: bắt đầu giảm hương từ ngày thứ', now()),
  ('fresh.whole.stop_days',  '90', 'Nguyên hạt: ngừng bán giá đặc sản từ ngày thứ', now()),
  ('fresh.ground.rest_days', '0',  'Xay sẵn: số ngày nghỉ sau rang/xay trước khi bán', now()),
  ('fresh.ground.peak_days', '14', 'Xay sẵn: ngon nhất đến ngày thứ', now()),
  ('fresh.ground.fade_days', '21', 'Xay sẵn: bắt đầu giảm hương từ ngày thứ', now()),
  ('fresh.ground.stop_days', '45', 'Xay sẵn: ngừng bán giá đặc sản từ ngày thứ', now())
ON CONFLICT (setting_key) DO NOTHING;

-- 2. Ngày xay
ALTER TABLE lots ADD COLUMN IF NOT EXISTS grind_date date;
COMMENT ON COLUMN lots.grind_date IS 'Ngày xay (lô xay sẵn). Trống = coi như ngày rang';
ALTER TABLE lots DROP CONSTRAINT IF EXISTS ck_lots_grind_date;
ALTER TABLE lots ADD CONSTRAINT ck_lots_grind_date
  CHECK (grind_date IS NULL OR roast_date IS NULL OR grind_date >= roast_date);

-- 3. Đọc 1 mốc ngày
CREATE OR REPLACE FUNCTION fn_fresh_days(p_key text, p_default int)
RETURNS int
LANGUAGE sql STABLE
SET search_path TO 'public', 'pg_temp'
AS $$
  SELECT COALESCE((SELECT NULLIF(setting_value, '')::int FROM system_settings WHERE setting_key = p_key), p_default)
$$;

-- 4. Độ tươi từng lô
--    is_whole_bean lấy theo cỡ xay của biến thể; lô chưa gán biến thể (chờ bổ sung) coi như nguyên hạt
CREATE OR REPLACE VIEW v_lot_freshness AS
WITH cfg AS (
  SELECT fn_fresh_days('fresh.whole.rest_days', 3)   AS w_rest,
         fn_fresh_days('fresh.whole.peak_days', 30)  AS w_peak,
         fn_fresh_days('fresh.whole.fade_days', 45)  AS w_fade,
         fn_fresh_days('fresh.whole.stop_days', 90)  AS w_stop,
         fn_fresh_days('fresh.ground.rest_days', 0)  AS g_rest,
         fn_fresh_days('fresh.ground.peak_days', 14) AS g_peak,
         fn_fresh_days('fresh.ground.fade_days', 21) AS g_fade,
         fn_fresh_days('fresh.ground.stop_days', 45) AS g_stop,
         (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS today
), base AS (
  SELECT l.lot_id, pil.variant_id, l.roast_date, l.grind_date,
         COALESCE(g.is_whole_bean, true) AS is_whole_bean,
         CASE WHEN COALESCE(g.is_whole_bean, true) THEN l.roast_date
              ELSE COALESCE(l.grind_date, l.roast_date) END AS base_date,
         cfg.*
  FROM lots l
  JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
  LEFT JOIN product_variants v ON v.variant_id = pil.variant_id
  LEFT JOIN grind_sizes g      ON g.grind_size_id = v.grind_size_id
  CROSS JOIN cfg
), m AS (
  SELECT b.lot_id, b.variant_id, b.roast_date, b.grind_date, b.is_whole_bean, b.base_date, b.today,
         CASE WHEN b.is_whole_bean THEN b.w_rest ELSE b.g_rest END AS rest_days,
         CASE WHEN b.is_whole_bean THEN b.w_peak ELSE b.g_peak END AS peak_days,
         CASE WHEN b.is_whole_bean THEN b.w_fade ELSE b.g_fade END AS fade_days,
         CASE WHEN b.is_whole_bean THEN b.w_stop ELSE b.g_stop END AS stop_days,
         (b.today - b.base_date) AS age_days
  FROM base b
)
SELECT lot_id, variant_id, is_whole_bean, roast_date, grind_date, base_date, age_days,
       rest_days, peak_days, fade_days, stop_days,
       CASE WHEN base_date IS NULL       THEN 'NO_DATE'
            WHEN age_days < rest_days    THEN 'RESTING'
            WHEN age_days <= peak_days   THEN 'PEAK'
            WHEN age_days < fade_days    THEN 'GOOD'
            WHEN age_days < stop_days    THEN 'FADING'
            ELSE 'STALE' END AS freshness,
       CASE WHEN base_date IS NULL       THEN 'Chưa có ngày rang'
            WHEN age_days < rest_days    THEN 'Đang nghỉ'
            WHEN age_days <= peak_days   THEN 'Ngon nhất'
            WHEN age_days < fade_days    THEN 'Còn tốt'
            WHEN age_days < stop_days    THEN 'Giảm hương'
            ELSE 'Ngừng bán đặc sản' END AS freshness_label,
       -- Thứ tự gợi ý bán: ngon nhất trước, đang nghỉ / quá tươi xếp sau
       CASE WHEN base_date IS NULL       THEN 5
            WHEN age_days < rest_days    THEN 3
            WHEN age_days <= peak_days   THEN 1
            WHEN age_days < fade_days    THEN 2
            WHEN age_days < stop_days    THEN 4
            ELSE 6 END AS sell_rank,
       -- Ngày lô chuyển sang trạng thái kế tiếp (null khi đã ngừng bán đặc sản / chưa có ngày)
       CASE WHEN base_date IS NULL       THEN NULL
            WHEN age_days < rest_days    THEN base_date + rest_days
            WHEN age_days <= peak_days   THEN base_date + peak_days + 1
            WHEN age_days < fade_days    THEN base_date + fade_days
            WHEN age_days < stop_days    THEN base_date + stop_days
            ELSE NULL END AS next_change_date
FROM m;

COMMENT ON VIEW v_lot_freshness IS 'Độ tươi từng lô theo ngày rang (xay sẵn: ngày xay), mốc ngày ở system_settings fresh.*';
