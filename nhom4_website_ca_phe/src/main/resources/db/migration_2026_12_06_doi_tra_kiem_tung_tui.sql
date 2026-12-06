-- =====================================================================
-- ĐỔI / TRẢ: KIỂM BAO BÌ TỪNG TÚI (06/12/2026) - đã chạy trên Supabase
-- Mỗi túi kiểm 10 tiêu chí (SalesReturnDAO.CRITERIA), mỗi tiêu chí chụp được = 1 ảnh riêng.
-- Chạy lại nhiều lần không lỗi.
-- =====================================================================

-- Kết quả kiểm từng túi lưu trên dòng hàng
ALTER TABLE sales_return_lines ADD COLUMN IF NOT EXISTS checklist JSONB;
COMMENT ON COLUMN sales_return_lines.checklist IS
  'Kết quả kiểm từng túi: [{"bag":1,"criteria":{"lotMatch":{"ok":true},"noOdor":{"ok":false,"note":"..."}}}]';

-- 1 phiếu có thể vừa có túi bán lại được vừa có túi lỗi của cùng 1 lô bán
ALTER TABLE sales_return_lines DROP CONSTRAINT IF EXISTS sales_return_lines_sales_return_id_allocation_id_key;
ALTER TABLE sales_return_lines DROP CONSTRAINT IF EXISTS sales_return_lines_return_alloc_cond_key;
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_return_alloc_cond_key
  UNIQUE (sales_return_id, allocation_id, item_condition);

-- Ảnh gắn với dòng hàng + số túi + tiêu chí (phiếu từ chối: return_line_id để trống)
ALTER TABLE sales_return_images
  ADD COLUMN IF NOT EXISTS return_line_id BIGINT REFERENCES sales_return_lines(return_line_id),
  ADD COLUMN IF NOT EXISTS bag_no SMALLINT CHECK (bag_no > 0),
  ADD COLUMN IF NOT EXISTS criterion_key VARCHAR(30);
CREATE INDEX IF NOT EXISTS ix_sri_line ON sales_return_images(return_line_id);

-- Túi phải còn ít nhất N ngày đến HSD mới bán lại được (tiêu chí "Còn hạn bán", hệ thống tự tính)
INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('return.min_shelf_days', '30', 'Túi khách trả phải còn ít nhất số ngày này đến HSD mới được bán lại')
ON CONFLICT (setting_key) DO NOTHING;
