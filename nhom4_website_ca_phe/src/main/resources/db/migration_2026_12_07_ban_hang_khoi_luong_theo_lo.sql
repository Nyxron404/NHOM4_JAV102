-- =====================================================================
-- BÁN HÀNG: KHỐI LƯỢNG THEO LÔ (07/12/2026) - đã chạy trên Supabase, chạy lại không lỗi
--   Khối lượng chuyển từ biến thể sang lô (nhập kho cắt từ tên hàng trên hóa đơn nhập, lots.weight_g).
--   POS: 1 dòng bán = biến thể + khối lượng + đơn giá; lưu khối lượng trên dòng (như đơn giá).
-- =====================================================================
ALTER TABLE sales_invoice_lines ADD COLUMN IF NOT EXISTS weight_g INT CHECK (weight_g > 0);
COMMENT ON COLUMN sales_invoice_lines.weight_g IS 'Khối lượng / gói của dòng bán, lấy từ lô lúc thêm vào đơn';

-- Dữ liệu cũ: lấy theo lô đã phân bổ, chưa phân bổ thì theo biến thể
UPDATE sales_invoice_lines l SET weight_g = COALESCE(
    (SELECT lo.weight_g FROM sales_line_allocations a JOIN lots lo ON lo.lot_id = a.lot_id
     WHERE a.sales_line_id = l.sales_line_id ORDER BY a.allocation_id LIMIT 1),
    (SELECT v.weight_g FROM product_variants v WHERE v.variant_id = l.variant_id))
WHERE l.weight_g IS NULL;

-- Dòng bán duy nhất theo biến thể + khối lượng + đơn giá (thay uq_sales_line_variant_price)
ALTER TABLE sales_invoice_lines DROP CONSTRAINT IF EXISTS uq_sales_line_variant_price;
CREATE UNIQUE INDEX IF NOT EXISTS uq_sales_line_variant_weight_price
    ON sales_invoice_lines (sales_invoice_id, variant_id, COALESCE(weight_g, 0), unit_price);
