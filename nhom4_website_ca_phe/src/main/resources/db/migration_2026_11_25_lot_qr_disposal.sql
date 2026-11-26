-- ============================================================================
-- MIGRATION 2026-11-25: QR lô hàng (Cloudinary) + lý do xuất hủy hàng hỏng
-- Chạy lại nhiều lần không lỗi (IF NOT EXISTS / ON CONFLICT DO NOTHING).
-- Chạy trên Supabase: SQL Editor -> dán toàn bộ file -> Run.
-- ============================================================================
SET client_encoding = 'UTF8';

BEGIN;

-- 1. Ảnh QR của lô lưu trên Cloudinary (thư mục coffee-shop/lot-qr, public_id = mã lô)
ALTER TABLE lots ADD COLUMN IF NOT EXISTS qr_url       VARCHAR(500);
ALTER TABLE lots ADD COLUMN IF NOT EXISTS qr_public_id VARCHAR(255);

-- UNIQUE cho qr_public_id (ADD CONSTRAINT không có IF NOT EXISTS nên kiểm tra trước)
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM pg_constraint
                   WHERE conname = 'lots_qr_public_id_key' AND conrelid = 'lots'::regclass) THEN
        ALTER TABLE lots ADD CONSTRAINT lots_qr_public_id_key UNIQUE (qr_public_id);
    END IF;
END $$;

COMMENT ON COLUMN lots.qr_url       IS 'Link ảnh QR của lô trên Cloudinary (secure_url)';
COMMENT ON COLUMN lots.qr_public_id IS 'public_id Cloudinary của ảnh QR (coffee-shop/lot-qr/<mã lô>)';

-- 2. Lý do xuất hủy (EXPIRED đã có trong schema chính; thêm lại cho chắc)
INSERT INTO disposal_reasons (reason_code, reason_name, counts_as_loss) VALUES
    ('EXPIRED',   'Hết hạn sử dụng', true),
    ('DAMAGED',   'Hỏng bao bì',     true),
    ('DEFECTIVE', 'Sản phẩm lỗi',    true)
ON CONFLICT (reason_code) DO NOTHING;

COMMIT;

-- Kiểm tra nhanh:
-- SELECT column_name, data_type FROM information_schema.columns WHERE table_name = 'lots';
-- SELECT * FROM disposal_reasons ORDER BY disposal_reason_id;
