-- ============================================================================
-- NHẬP HÀNG THEO HÓA ĐƠN GIẤY (longdtta00178, 10/12/2026)
-- Chốt với nhóm:
--   * Form nhập ghi đúng hóa đơn: NCC (tên, SĐT, địa chỉ), nhân viên bán của NCC, số HĐ (có thể không có),
--     ngày, tổng tiền trên giấy, ảnh hóa đơn; mỗi dòng: tên hàng nguyên văn, ĐVT, SL, đơn giá, chiết khấu.
--     Không VAT, không công nợ.
--   * Mỗi dòng sinh 1 lô (mã tự sinh), khối lượng cắt từ tên ("400g").
--   * Biến thể và HSD được để trống lúc nhập -> lô "Chờ bổ sung": không bán, không tính cận hạn / xuất hủy.
--     Bổ sung sau ở trang Nhập hàng > Lô chờ bổ sung.
--   * Một dòng có 2 HSD -> Tách lô (lô con cùng dòng hóa đơn, chuyển tồn bằng phát sinh LOT_SPLIT).
-- Chạy lại nhiều lần không lỗi.
-- ============================================================================
SET client_encoding = 'UTF8';
BEGIN;

-- 1) Phiếu nhập: tổng tiền ghi trên hóa đơn, nhân viên bán của NCC, ghi chú
ALTER TABLE purchase_invoices
    ADD COLUMN IF NOT EXISTS paper_total  NUMERIC(14,0),
    ADD COLUMN IF NOT EXISTS seller_name  VARCHAR(100),
    ADD COLUMN IF NOT EXISTS seller_phone VARCHAR(20),
    ADD COLUMN IF NOT EXISTS note         VARCHAR(500);
ALTER TABLE purchase_invoices DROP CONSTRAINT IF EXISTS ck_pi_paper_total;
ALTER TABLE purchase_invoices ADD CONSTRAINT ck_pi_paper_total CHECK (paper_total IS NULL OR paper_total >= 0);
COMMENT ON COLUMN purchase_invoices.paper_total  IS 'Tổng tiền ghi trên hóa đơn giấy (để đối chiếu với tổng các dòng)';
COMMENT ON COLUMN purchase_invoices.seller_name  IS 'Nhân viên bán hàng của NCC ghi trên hóa đơn';
COMMENT ON COLUMN purchase_invoices.seller_phone IS 'SĐT nhân viên bán hàng của NCC';

-- 2) Dòng phiếu: ĐVT, chiết khấu (tiền), thành tiền + giá vốn sau chiết khấu (tự tính); biến thể để trống được
ALTER TABLE purchase_invoice_lines ALTER COLUMN variant_id DROP NOT NULL;
ALTER TABLE purchase_invoice_lines
    ADD COLUMN IF NOT EXISTS unit            VARCHAR(20),
    ADD COLUMN IF NOT EXISTS discount_amount NUMERIC(14,0) NOT NULL DEFAULT 0;
ALTER TABLE purchase_invoice_lines DROP CONSTRAINT IF EXISTS ck_pil_discount;
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT ck_pil_discount
    CHECK (discount_amount >= 0 AND discount_amount <= quantity * unit_cost);
DO $$
BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_name = 'purchase_invoice_lines' AND column_name = 'line_total') THEN
        ALTER TABLE purchase_invoice_lines
            ADD COLUMN line_total NUMERIC(14,0) GENERATED ALWAYS AS (quantity * unit_cost - discount_amount) STORED;
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns
                   WHERE table_name = 'purchase_invoice_lines' AND column_name = 'net_unit_cost') THEN
        ALTER TABLE purchase_invoice_lines
            ADD COLUMN net_unit_cost NUMERIC(14,0) GENERATED ALWAYS AS (round((quantity * unit_cost - discount_amount) / quantity, 0)) STORED;
    END IF;
END $$;
COMMENT ON COLUMN purchase_invoice_lines.unit_cost       IS 'Đơn giá ghi trên hóa đơn (trước chiết khấu)';
COMMENT ON COLUMN purchase_invoice_lines.discount_amount IS 'Chiết khấu của dòng, tính bằng tiền';
COMMENT ON COLUMN purchase_invoice_lines.line_total      IS 'Thành tiền = SL x đơn giá - chiết khấu (tự tính)';
COMMENT ON COLUMN purchase_invoice_lines.net_unit_cost   IS 'Giá vốn 1 đơn vị sau chiết khấu (tự tính), dùng cho tồn kho / thất thoát';
COMMENT ON COLUMN purchase_invoice_lines.variant_id      IS 'Biến thể; NULL = chưa gán (lô chờ bổ sung, không bán)';

-- 3) Lô: HSD để trống được (chờ bổ sung), tách lô (bỏ ràng buộc 1 dòng = 1 lô)
ALTER TABLE lots ALTER COLUMN expiry_date DROP NOT NULL;
ALTER TABLE lots DROP CONSTRAINT IF EXISTS lots_purchase_line_id_key;
CREATE INDEX IF NOT EXISTS ix_lots_purchase_line ON lots (purchase_line_id);
ALTER TABLE lots ADD COLUMN IF NOT EXISTS split_from_lot_id BIGINT REFERENCES lots(lot_id);
COMMENT ON COLUMN lots.expiry_date       IS 'HSD; NULL = chưa gán (lô chờ bổ sung, không bán)';
COMMENT ON COLUMN lots.split_from_lot_id IS 'Lô gốc khi lô này được tách ra (cùng dòng hóa đơn, khác HSD)';

-- 4) Phát sinh kho LOT_SPLIT: trừ lô gốc, cộng lô con (cùng thời điểm, không gắn chứng từ khác)
ALTER TABLE stock_movements DROP CONSTRAINT IF EXISTS ck_movements_type;
ALTER TABLE stock_movements ADD CONSTRAINT ck_movements_type CHECK (movement_type IN
    ('IMPORT','SALE','SALE_RETURN','DEFECT_HOLD','DEFECT_RELEASE','DISPOSAL','ADJUSTMENT','SUPPLIER_RETURN','LOT_SPLIT'));
ALTER TABLE stock_movements DROP CONSTRAINT IF EXISTS ck_movements_refs;
ALTER TABLE stock_movements ADD CONSTRAINT ck_movements_refs CHECK (
       (movement_type = 'IMPORT' AND quantity_change > 0 AND sales_invoice_id IS NULL AND disposal_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'SALE' AND quantity_change < 0 AND sales_invoice_id IS NOT NULL AND disposal_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'SALE_RETURN' AND quantity_change > 0 AND sales_invoice_id IS NOT NULL AND disposal_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'DEFECT_HOLD' AND quantity_change < 0 AND sales_invoice_id IS NOT NULL AND sales_return_id IS NOT NULL AND disposal_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'DEFECT_RELEASE' AND quantity_change > 0 AND sales_invoice_id IS NOT NULL AND sales_return_id IS NOT NULL AND disposal_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'DISPOSAL' AND quantity_change < 0 AND disposal_id IS NOT NULL AND sales_invoice_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'ADJUSTMENT' AND stock_count_id IS NOT NULL AND sales_invoice_id IS NULL AND disposal_id IS NULL)
    OR (movement_type = 'SUPPLIER_RETURN' AND quantity_change < 0 AND supplier_return_id IS NOT NULL AND sales_invoice_id IS NULL AND disposal_id IS NULL AND stock_count_id IS NULL)
    OR (movement_type = 'LOT_SPLIT' AND sales_invoice_id IS NULL AND disposal_id IS NULL AND stock_count_id IS NULL AND supplier_return_id IS NULL)
);

-- 5) Ánh xạ tên hàng NCC -> biến thể: khóa = tên viết thường, gộp khoảng trắng (trước đây phân biệt hoa thường)
UPDATE supplier_item_mappings m
SET supplier_item_code = left(lower(regexp_replace(btrim(m.supplier_item_code), '\s+', ' ', 'g')), 50)
WHERE m.supplier_item_code <> left(lower(regexp_replace(btrim(m.supplier_item_code), '\s+', ' ', 'g')), 50)
  AND NOT EXISTS (SELECT 1 FROM supplier_item_mappings x
                  WHERE x.supplier_id = m.supplier_id AND x.mapping_id <> m.mapping_id
                    AND x.supplier_item_code = left(lower(regexp_replace(btrim(m.supplier_item_code), '\s+', ' ', 'g')), 50));

-- 6) Giá vốn trong view dùng giá sau chiết khấu (cột giữ nguyên tên / thứ tự)
CREATE OR REPLACE VIEW v_lot_stock AS
SELECT l.lot_id, l.lot_code, pil.variant_id, l.roast_date, l.expiry_date,
       pil.net_unit_cost AS unit_cost, l.sale_price,
       COALESCE(m.qty, 0::bigint) AS quantity_on_hand,
       COALESCE(h.qty, 0::bigint) AS defective_hold_qty,
       COALESCE(m.qty, 0::bigint) AS sellable_qty
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
LEFT JOIN (SELECT lot_id, sum(quantity_change) AS qty FROM stock_movements GROUP BY lot_id) m ON m.lot_id = l.lot_id
LEFT JOIN (SELECT a.lot_id, sum(rl.quantity) AS qty
           FROM sales_return_lines rl
           JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
           JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
           WHERE rl.defect_status = 'HOLD'
           GROUP BY a.lot_id) h ON h.lot_id = l.lot_id;

CREATE OR REPLACE VIEW v_purchase_invoice_totals AS
SELECT pi.purchase_invoice_id, pi.invoice_no, pi.status,
       COALESCE(sum(pil.line_total), 0::numeric) AS total_amount,
       pi.confirmed_at, pi.supplier_id
FROM purchase_invoices pi
LEFT JOIN purchase_invoice_lines pil ON pil.purchase_invoice_id = pi.purchase_invoice_id
GROUP BY pi.purchase_invoice_id;

CREATE OR REPLACE VIEW v_disposal_losses AS
SELECT d.disposal_id, d.disposed_at, d.disposal_reason_id,
       sum(dl.quantity::numeric * pil.net_unit_cost) AS loss_amount
FROM disposals d
JOIN disposal_reasons dr ON dr.disposal_reason_id = d.disposal_reason_id
JOIN disposal_lines dl ON dl.disposal_id = d.disposal_id
JOIN lots l ON l.lot_id = dl.lot_id
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
WHERE dr.counts_as_loss
GROUP BY d.disposal_id;

-- 7) Lô chờ bổ sung: phiếu đã nhập, còn tồn, thiếu biến thể / HSD / giá bán
CREATE OR REPLACE VIEW v_lot_pending AS
SELECT l.lot_id, l.lot_code, l.weight_g, l.expiry_date, l.roast_date, l.sale_price, l.split_from_lot_id,
       pil.purchase_line_id, pil.variant_id, pil.supplier_item_name, pil.unit, pil.net_unit_cost AS unit_cost,
       pi.purchase_invoice_id, pi.invoice_no, pi.invoice_date, pi.supplier_id,
       COALESCE(m.qty, 0) AS quantity_on_hand,
       (pil.variant_id IS NULL) AS missing_variant,
       (l.expiry_date IS NULL)  AS missing_expiry,
       (l.sale_price IS NULL)   AS missing_price
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id AND pi.status = 'CONFIRMED'
LEFT JOIN (SELECT lot_id, sum(quantity_change) AS qty FROM stock_movements GROUP BY lot_id) m ON m.lot_id = l.lot_id
WHERE (pil.variant_id IS NULL OR l.expiry_date IS NULL OR l.sale_price IS NULL)
  AND COALESCE(m.qty, 0) > 0;
COMMENT ON VIEW v_lot_pending IS 'Lô chờ bổ sung biến thể / HSD / giá bán (không bán được cho tới khi đủ)';

COMMIT;

-- Kiểm tra
SELECT column_name, is_nullable FROM information_schema.columns
WHERE (table_name, column_name) IN (('purchase_invoice_lines','variant_id'), ('lots','expiry_date'),
                                    ('purchase_invoice_lines','line_total'), ('purchase_invoices','paper_total'));
