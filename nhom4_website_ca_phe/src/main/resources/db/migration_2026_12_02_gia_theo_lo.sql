-- ============================================================================
-- MIGRATION 2026-12-02: giá bán theo lô + tồn tối thiểu theo trọng lượng
--                      + bỏ mùa vụ, độ cao của biến thể
-- Phần: Phạm Văn Minh (Sản phẩm & giá bán)
-- Chạy trên Supabase / pgAdmin: dán toàn bộ -> Run. Chạy lại nhiều lần không lỗi.
-- ============================================================================
SET client_encoding = 'UTF8';
BEGIN;

-- 1. Giá bán hiện hành của lô (NULL = chưa có giá)
ALTER TABLE lots ADD COLUMN IF NOT EXISTS sale_price NUMERIC(14,0);
ALTER TABLE lots DROP CONSTRAINT IF EXISTS lots_sale_price_check;
ALTER TABLE lots ADD CONSTRAINT lots_sale_price_check CHECK (sale_price IS NULL OR sale_price >= 0);
COMMENT ON COLUMN lots.sale_price IS 'Giá bán hiện hành của lô; mỗi lần đổi ghi thêm 1 dòng lot_price_histories';

-- 2. Lịch sử giá theo lô (không ghi đè)
CREATE TABLE IF NOT EXISTS lot_price_histories (
    lot_price_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    lot_id       BIGINT NOT NULL REFERENCES lots(lot_id),
    sale_price   NUMERIC(14,0) NOT NULL CHECK (sale_price >= 0),
    changed_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    changed_by   INT REFERENCES users(user_id),     -- NULL = hệ thống tự gán khi nhập kho
    note         d_note
);
CREATE INDEX IF NOT EXISTS ix_lot_price_hist_lot ON lot_price_histories (lot_id, changed_at DESC);
COMMENT ON TABLE lot_price_histories IS 'Lịch sử giá bán theo lô; giá hiện hành = lots.sale_price';

-- 3. Điền giá ban đầu cho các lô đang có = giá gói hiện hành
WITH filled AS (
    UPDATE lots lo
    SET sale_price = cp.sale_price
    FROM purchase_invoice_lines pil
    JOIN v_package_current_price cp ON cp.package_id = pil.package_id
    WHERE pil.purchase_line_id = lo.purchase_line_id
      AND lo.sale_price IS NULL
    RETURNING lo.lot_id, lo.sale_price
)
INSERT INTO lot_price_histories (lot_id, sale_price, changed_by, note)
SELECT lot_id, sale_price, NULL, 'Giá ban đầu lấy từ giá gói (chuyển sang giá theo lô)'
FROM filled;

-- 4. Tồn tối thiểu theo trọng lượng (chỉ gói đang để mặc định cũ 5)
UPDATE packages
SET min_stock_level = CASE
        WHEN weight_g <= 100 THEN 10
        WHEN weight_g <= 250 THEN 6
        WHEN weight_g <= 500 THEN 4
        WHEN weight_g <  900 THEN 4
        ELSE 3 END
WHERE min_stock_level = 5;

-- 5. Bỏ mùa vụ, độ cao của biến thể (không cần cho nghiệp vụ).
--    Code đã bỏ ở: ProductVariantDAO, VariantController, trang Sản phẩm, KhachSanPhamDAO + trang khách QR.
--    Giữ display_order (màn Bán hàng và trang khách vẫn dùng để sắp xếp; biến thể mới tự gán thứ tự).
ALTER TABLE product_variants DROP COLUMN IF EXISTS altitude_m;
ALTER TABLE product_variants DROP COLUMN IF EXISTS harvest_season;

COMMIT;

-- Kiểm tra:
-- SELECT lot_code, sale_price FROM lots ORDER BY lot_id;
-- SELECT * FROM lot_price_histories ORDER BY lot_price_id;
-- SELECT sku, weight_g, min_stock_level FROM packages ORDER BY package_id;
