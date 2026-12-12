-- =====================================================================
-- 12/12/2026  Bước 06: lô thiếu NGÀY RANG cũng là lô "Chờ bổ sung" (không bán, không in QR)
--   Cà phê đặc sản bán theo độ tươi tính từ ngày rang, thiếu ngày rang thì không báo được cho khách.
--   v_lot_pending: thêm cột grind_date, missing_roast (thêm vào CUỐI để CREATE OR REPLACE giữ cột cũ).
-- Chạy lại được nhiều lần.
-- =====================================================================
CREATE OR REPLACE VIEW v_lot_pending AS
SELECT l.lot_id,
       l.lot_code,
       l.weight_g,
       l.expiry_date,
       l.roast_date,
       l.sale_price,
       l.split_from_lot_id,
       pil.purchase_line_id,
       pil.variant_id,
       pil.supplier_item_name,
       pil.unit,
       pil.net_unit_cost AS unit_cost,
       pi.purchase_invoice_id,
       pi.invoice_no,
       pi.invoice_date,
       pi.supplier_id,
       COALESCE(m.qty, 0::bigint) AS quantity_on_hand,
       (pil.variant_id IS NULL) AS missing_variant,
       (l.expiry_date IS NULL) AS missing_expiry,
       (l.sale_price IS NULL) AS missing_price,
       l.grind_date,
       (l.roast_date IS NULL) AS missing_roast
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id AND pi.status::text = 'CONFIRMED'::text
LEFT JOIN (SELECT stock_movements.lot_id, sum(stock_movements.quantity_change) AS qty
           FROM stock_movements GROUP BY stock_movements.lot_id) m ON m.lot_id = l.lot_id
WHERE (pil.variant_id IS NULL OR l.expiry_date IS NULL OR l.sale_price IS NULL OR l.roast_date IS NULL)
  AND COALESCE(m.qty, 0::bigint) > 0;

COMMENT ON VIEW v_lot_pending IS 'Lô chờ bổ sung: thiếu biến thể / HSD / giá bán / ngày rang (12/12), còn tồn';
