-- Quét ảnh phiếu nhập bằng AI (phần Nhập kho AI - Minh, minhpvth08530)
-- 1) Lưu ảnh hóa đơn vào phiếu nhập
ALTER TABLE purchase_invoices
    ADD COLUMN IF NOT EXISTS invoice_image_url text,
    ADD COLUMN IF NOT EXISTS invoice_image_public_id text;
COMMENT ON COLUMN purchase_invoices.invoice_image_url IS 'Ảnh hóa đơn NCC (phiếu tạo bằng quét ảnh AI)';

-- 2) Thêm phương thức nhập AI
ALTER TABLE purchase_invoices DROP CONSTRAINT IF EXISTS purchase_invoices_input_method_check;
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_input_method_check
    CHECK (input_method IN ('QR','LOOKUP','MANUAL','OPENING','AI'));
