-- =====================================================================
-- HẠN BÁN LÔ + RÚT THỜI GIAN QUẦY (06/12/2026) - đã chạy trên Supabase, chạy lại không lỗi
--   Lô còn <= inventory.dispose_before_days (3) ngày đến HSD: chờ xuất hủy, POS ẩn và chặn quét.
--   Đổi / trả tại quầy và đơn chờ tự hủy: 10 phút. Bỏ tiêu chí "Còn hạn bán" (return.min_shelf_days).
-- =====================================================================
CREATE OR REPLACE FUNCTION fn_sell_cutoff() RETURNS DATE
LANGUAGE sql STABLE AS $$
  SELECT (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
       + COALESCE((SELECT setting_value::int FROM system_settings WHERE setting_key = 'inventory.dispose_before_days'), 3)
$$;
COMMENT ON FUNCTION fn_sell_cutoff() IS 'Lô bán được khi expiry_date > fn_sell_cutoff()';

UPDATE system_settings SET setting_value = '10', updated_at = now()
WHERE setting_key IN ('return.counter_minutes', 'pos.draft_expire_minutes');
DELETE FROM system_settings WHERE setting_key = 'return.min_shelf_days';
