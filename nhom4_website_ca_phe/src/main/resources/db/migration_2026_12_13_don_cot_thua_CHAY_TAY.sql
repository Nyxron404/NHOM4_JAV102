-- =====================================================================
-- 13/12/2026 Patch 40: dọn cột / bảng thừa (CHẠY TAY trong Supabase SQL Editor)
--   CHỈ CHẠY SAU KHI đã áp code patch 40 (code không còn đọc các cột này).
--   Bước 1 sao lưu vào schema backup_20261213_san_pham trước khi xóa (bài học 09/12).
--   Đã kiểm 13/12: product_variants.weight_g NULL cả 11 dòng; coffee_sources, lot_quality_checks 0 dòng;
--   lots.source_id / harvest_season trống hết; lots.qc_status không còn code nào đọc.
--   GIỮ product_variants.region_id: code luôn đồng bộ theo vùng của sản phẩm (0 dòng lệch)
--   và đang được POS, Danh mục, nhập hàng đọc, bỏ đi phải sửa nhiều phần của nhóm khác.
-- =====================================================================

BEGIN;

-- 1. Sao lưu
CREATE SCHEMA IF NOT EXISTS backup_20261213_san_pham;
DROP TABLE IF EXISTS backup_20261213_san_pham.product_variants_cot_cu;
CREATE TABLE backup_20261213_san_pham.product_variants_cot_cu AS
    SELECT variant_id, weight_g, min_stock_level FROM public.product_variants;
DROP TABLE IF EXISTS backup_20261213_san_pham.lots_cot_cu;
CREATE TABLE backup_20261213_san_pham.lots_cot_cu AS
    SELECT lot_id, qc_status, source_id, harvest_season FROM public.lots;
DROP TABLE IF EXISTS backup_20261213_san_pham.coffee_sources;
CREATE TABLE backup_20261213_san_pham.coffee_sources AS SELECT * FROM public.coffee_sources;
DROP TABLE IF EXISTS backup_20261213_san_pham.lot_quality_checks;
CREATE TABLE backup_20261213_san_pham.lot_quality_checks AS SELECT * FROM public.lot_quality_checks;

-- 2. v_lot_pending còn cột qc_status / missing_qc (kiểm hàng đã bỏ ở patch 13): tạo lại không có 2 cột này
DROP VIEW IF EXISTS v_lot_pending;
CREATE VIEW v_lot_pending AS
SELECT l.lot_id, l.lot_code, l.weight_g, l.expiry_date, l.roast_date, l.sale_price, l.split_from_lot_id,
       pil.purchase_line_id, pil.variant_id, pil.supplier_item_name, pil.unit, pil.net_unit_cost AS unit_cost,
       pi.purchase_invoice_id, pi.invoice_no, pi.invoice_date, pi.supplier_id,
       COALESCE(m.qty, 0::bigint) AS quantity_on_hand,
       pil.variant_id IS NULL AS missing_variant,
       l.expiry_date IS NULL AS missing_expiry,
       l.sale_price IS NULL AS missing_price,
       l.grind_date,
       l.roast_date IS NULL AS missing_roast
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id AND pi.status::text = 'CONFIRMED'
LEFT JOIN (SELECT lot_id, SUM(quantity_change) AS qty FROM stock_movements GROUP BY lot_id) m ON m.lot_id = l.lot_id
WHERE (pil.variant_id IS NULL OR l.expiry_date IS NULL OR l.sale_price IS NULL OR l.roast_date IS NULL)
  AND COALESCE(m.qty, 0::bigint) > 0;

-- 3. Xóa cột / bảng thừa
ALTER TABLE lots DROP COLUMN IF EXISTS qc_status;
ALTER TABLE lots DROP COLUMN IF EXISTS source_id;
ALTER TABLE lots DROP COLUMN IF EXISTS harvest_season;
DROP TABLE IF EXISTS lot_quality_checks;
DROP TABLE IF EXISTS coffee_sources;
ALTER TABLE product_variants DROP COLUMN IF EXISTS weight_g;
ALTER TABLE product_variants DROP COLUMN IF EXISTS min_stock_level;

-- 4. Kiểm tra nhanh: các view chính vẫn chạy
SELECT (SELECT COUNT(*) FROM v_variant_weight_stock) AS weight_rows,
       (SELECT COUNT(*) FROM v_variant_stock) AS variant_rows,
       (SELECT COUNT(*) FROM v_lot_pending) AS pending_rows;

COMMIT;
