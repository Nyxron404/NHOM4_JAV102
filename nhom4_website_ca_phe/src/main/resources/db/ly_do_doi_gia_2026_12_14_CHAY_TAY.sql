-- 14/12 (patch 52) Lý do đổi giá bán theo lô: bỏ "Giảm giá để xả hàng tồn kho", "Lô cận hạn sử dụng"
-- (lô giảm hương đã tự giảm giá ở quầy, lô quá độ tươi bị chặn bán). Thêm lý do mới.
-- Lý do cũ vẫn để trong CHECK để các dòng lịch sử cũ hợp lệ; giao diện không cho chọn nữa.
-- Chạy trong Supabase SQL Editor TRƯỚC khi áp patch 52.
ALTER TABLE lot_price_histories DROP CONSTRAINT IF EXISTS ck_lot_price_reason;
ALTER TABLE lot_price_histories ADD CONSTRAINT ck_lot_price_reason CHECK (reason IN (
  'Giá nhập thay đổi', 'Giá thị trường thay đổi', 'Chi phí vận chuyển, đóng gói thay đổi', 'Sửa giá đặt nhầm', 'Khác',
  -- lý do cũ, chỉ để đọc lịch sử
  'Giảm giá để xả hàng tồn kho', 'Lô cận hạn sử dụng', 'Chi phí vận chuyển tăng'));
