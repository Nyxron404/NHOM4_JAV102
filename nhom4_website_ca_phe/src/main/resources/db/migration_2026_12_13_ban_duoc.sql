-- =====================================================================
-- 13/12/2026 Patch 35: một định nghĩa "Bán được" dùng chung
--   Trước đây "Tồn" (v_variant_weight_stock.quantity_on_hand) tính cả lô chưa có giá,
--   lô trong 3 ngày chặn bán và lô quá độ tươi (STALE), nên lệch số quầy bán được thật.
--   Cảnh báo sắp hết / hết hàng giờ tính trên số BÁN ĐƯỢC (cùng điều kiện trang Bán hàng).
--   Cột cũ giữ nguyên tên + thứ tự, chỉ thêm cột mới ở cuối (CREATE OR REPLACE VIEW).
--   Chạy lại được nhiều lần.
-- =====================================================================

CREATE OR REPLACE VIEW v_variant_weight_stock AS
WITH lot_rows AS (
    SELECT pil.variant_id, l.weight_g, l.lot_id, l.expiry_date, l.sale_price,
           s.quantity_on_hand::int AS on_hand,
           GREATEST(COALESCE(a.available_qty, 0), 0) AS available,
           COALESCE(a.reserved_qty, 0) AS reserved,
           (l.expiry_date <= fn_sell_cutoff() OR fn_lot_stale(l.lot_id)) AS to_dispose
    FROM lots l
    JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
    JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id AND pi.status::text <> 'CANCELLED'
    JOIN v_lot_stock s ON s.lot_id = l.lot_id
    LEFT JOIN v_lot_available a ON a.lot_id = l.lot_id
    WHERE l.weight_g IS NOT NULL
), agg AS (
    SELECT variant_id, weight_g,
           -- Cột cũ: còn trong kho, chưa quá HSD (giữ để tương thích)
           COALESCE(SUM(on_hand) FILTER (WHERE expiry_date >= CURRENT_DATE), 0)::int AS quantity_on_hand,
           -- Bán được: lô có giá, còn hạn bán, chưa quá độ tươi, trừ túi đang giữ cho đơn chờ (giống POS)
           COALESCE(SUM(available) FILTER (WHERE on_hand > 0 AND sale_price IS NOT NULL AND NOT to_dispose), 0)::int AS sellable_qty,
           COALESCE(SUM(reserved) FILTER (WHERE on_hand > 0 AND sale_price IS NOT NULL AND NOT to_dispose), 0)::int AS reserved_qty,
           -- Chờ xử lý: chưa có giá (còn hạn bán) / chờ xuất hủy (hết hạn, 3 ngày chặn bán, quá độ tươi)
           COALESCE(SUM(on_hand) FILTER (WHERE on_hand > 0 AND sale_price IS NULL AND NOT to_dispose), 0)::int AS unpriced_qty,
           COALESCE(SUM(on_hand) FILTER (WHERE on_hand > 0 AND to_dispose), 0)::int AS dispose_qty,
           COALESCE(SUM(on_hand) FILTER (WHERE on_hand > 0), 0)::int AS total_qty
    FROM lot_rows
    GROUP BY variant_id, weight_g
)
SELECT g.variant_id,
       g.weight_g,
       g.quantity_on_hand,
       COALESCE(m.min_stock_level, fn_default_min_stock(g.weight_g)) AS min_stock_level,
       m.min_stock_level IS NULL AS is_auto_min,
       g.sellable_qty <= 0 AS is_out_of_stock,
       g.sellable_qty <= COALESCE(m.min_stock_level, fn_default_min_stock(g.weight_g)) AS is_low_stock,
       g.sellable_qty,
       g.reserved_qty,
       g.unpriced_qty,
       g.dispose_qty,
       g.total_qty,
       (g.unpriced_qty + g.dispose_qty) AS pending_qty
FROM agg g
LEFT JOIN variant_weight_min_stock m ON m.variant_id = g.variant_id AND m.weight_g = g.weight_g;

COMMENT ON VIEW v_variant_weight_stock IS
  'Tồn theo biến thể + khối lượng. sellable_qty = quầy bán được (như POS); pending_qty = chưa giá + chờ hủy; is_low_stock/is_out_of_stock tính trên sellable_qty (13/12/2026)';

-- v_variant_stock: tổng theo biến thể, ngưỡng lấy từ bảng mới (không còn dùng product_variants.min_stock_level)
CREATE OR REPLACE VIEW v_variant_stock AS
SELECT v.variant_id,
       v.variant_code,
       COALESCE((SELECT SUM(w.min_stock_level) FROM v_variant_weight_stock w WHERE w.variant_id = v.variant_id), 0)::int AS min_stock_level,
       COALESCE((SELECT SUM(s.quantity_on_hand) FROM v_lot_stock s WHERE s.variant_id = v.variant_id), 0::numeric) AS quantity_on_hand,
       COALESCE((SELECT BOOL_OR(w.is_low_stock) FROM v_variant_weight_stock w WHERE w.variant_id = v.variant_id), false) AS is_low_stock,
       COALESCE((SELECT SUM(w.sellable_qty) FROM v_variant_weight_stock w WHERE w.variant_id = v.variant_id), 0)::int AS sellable_qty
FROM product_variants v;
