-- B2: Xay tại quầy (12/12/2026)
-- Dòng hóa đơn nguyên hạt được xay hộ khách tại quầy: ghi cỡ xay.
-- Túi đã xay tại quầy KHÔNG nhận đổi trả (trừ hàng lỗi bị từ chối).
ALTER TABLE sales_invoice_lines
  ADD COLUMN IF NOT EXISTS counter_grind_size_id INT REFERENCES grind_sizes(grind_size_id);
COMMENT ON COLUMN sales_invoice_lines.counter_grind_size_id IS
  'Xay tại quầy theo yêu cầu khách (chỉ dòng nguyên hạt). Có giá trị = không nhận đổi trả.';
