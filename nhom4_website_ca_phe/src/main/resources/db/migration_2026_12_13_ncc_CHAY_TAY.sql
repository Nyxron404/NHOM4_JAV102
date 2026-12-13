-- 13/12 Patch 42 (chạy tay trong Supabase SQL Editor, bấm xác nhận khi được hỏi).
-- Bỏ ràng buộc cũ bắt vùng / giống / sơ chế với mọi biến thể không nháp: sản phẩm blend không có vùng / giống / sơ chế
-- ở biến thể (nằm ở thành phần của sản phẩm). Trigger variant_rules đã kiểm thay: SP một vùng vẫn bắt đủ.
-- Sao lưu bảng ở schema backup_20261213_ncc.
ALTER TABLE product_variants DROP CONSTRAINT IF EXISTS product_variants_check;

-- Sản phẩm blend tạo tự động: đặt mã dễ đọc
UPDATE products SET product_code = 'BLEND-01', short_code = 'BL' WHERE product_code = 'BLEND-14' AND product_type = 'BLEND';

-- Sinh lại mã + tên cho MỌI biến thể (anh chốt 13/12 21:35):
--   mã <mã ngắn SP>-NN theo thứ tự hiển thị (CD-01, BMT-01, GN-01, GN-02...), tên tự ghép
--   = tên SP + giống + sơ chế + mức rang + dạng (bỏ tên tự đặt cũ).
-- Mã cũ / tên cũ xem ở bảng backup_20261213_ncc.variant_code_map sau khi chạy.
BEGIN;
SELECT set_config('app.skip_variant_rules', 'on', true);
UPDATE product_variants SET variant_code = 'TMP-' || variant_id, display_name = NULL;
UPDATE product_variants v SET variant_code = p.short_code || '-' || lpad(x.n::text, 2, '0')
FROM (SELECT variant_id, row_number() OVER (PARTITION BY product_id ORDER BY display_order, variant_id) AS n
      FROM product_variants) x, products p
WHERE x.variant_id = v.variant_id AND p.product_id = v.product_id;
SELECT set_config('app.skip_variant_rules', 'off', true);
CREATE TABLE IF NOT EXISTS backup_20261213_ncc.variant_code_map AS
SELECT b.variant_id, b.variant_code AS old_code, b.variant_name AS old_name, v.variant_code AS new_code, v.variant_name AS new_name
FROM backup_20261213_ncc.product_variants b JOIN product_variants v USING (variant_id);
COMMIT;

SELECT * FROM backup_20261213_ncc.variant_code_map ORDER BY variant_id;
