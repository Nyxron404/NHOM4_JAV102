-- =====================================================================
-- HÀNG LỖI KHÁCH TRẢ: GHI CHÚ XỬ LÝ (06/12/2026) - đã chạy trên Supabase, chạy lại không lỗi
--   Chủ xuất hủy / trả về bán hàng lỗi phải ghi chú (bắt buộc ở server), lưu trên dòng hàng trả.
-- =====================================================================
ALTER TABLE sales_return_lines ADD COLUMN IF NOT EXISTS resolve_note d_note;
COMMENT ON COLUMN sales_return_lines.resolve_note IS 'Ghi chú của chủ khi xử lý hàng lỗi (xuất hủy / trả về bán), bắt buộc';
