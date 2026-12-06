-- =====================================================================
-- ĐỔI / TRẢ: LÝ DO KHÁCH (07/12/2026) - đã chạy trên Supabase, chạy lại không lỗi
--   Lý do khách chỉ để thống kê; được nhận hay không do kết quả kiểm bao bì quyết định:
--   nhóm "Dấu hiệu đã mở" không đạt -> không nhận; nhóm "Lỗi sản phẩm" không đạt -> hàng lỗi.
-- =====================================================================
ALTER TABLE sales_returns ADD COLUMN IF NOT EXISTS reason_code VARCHAR(20)
  CHECK (reason_code IN ('CHANGE_MIND', 'EXPIRED', 'DEFECT', 'OTHER'));
COMMENT ON COLUMN sales_returns.reason_code IS
  'Lý do khách (thống kê): CHANGE_MIND đổi ý / mua nhầm, EXPIRED hết hạn, DEFECT khách báo lỗi, OTHER khác. Không quyết định được hay không';
