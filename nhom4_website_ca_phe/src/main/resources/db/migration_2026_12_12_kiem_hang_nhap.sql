-- =====================================================================
-- 12/12/2026  Bước 10: phiếu kiểm hàng khi nhập, tiêu chí riêng nguyên hạt / xay sẵn
--   lots.qc_status: PENDING (chưa kiểm) | PASSED (đạt) | FAILED (không đạt). Chỉ PASSED mới bán, in QR.
--   Mặc định PASSED để lô cũ và các lối tạo lô khác (tồn đầu kỳ) không bị khóa;
--   trang Nhập hàng (PurchaseDAO) ghi PENDING cho lô mới.
--   lot_quality_checks: mỗi lần kiểm 1 dòng (kiểm lại được), lần mới nhất quyết định qc_status.
--   v_lot_pending: lô chưa kiểm / không đạt cũng là "Chờ bổ sung" (thêm cột cuối: qc_status, missing_qc).
-- Chạy lại được nhiều lần.
-- =====================================================================
ALTER TABLE lots ADD COLUMN IF NOT EXISTS qc_status VARCHAR(10) NOT NULL DEFAULT 'PASSED';
ALTER TABLE lots DROP CONSTRAINT IF EXISTS ck_lots_qc_status;
ALTER TABLE lots ADD CONSTRAINT ck_lots_qc_status CHECK (qc_status IN ('PENDING', 'PASSED', 'FAILED'));
COMMENT ON COLUMN lots.qc_status IS 'Kiểm hàng khi nhập: PENDING chưa kiểm, PASSED đạt (được bán), FAILED không đạt';

CREATE TABLE IF NOT EXISTS lot_quality_checks (
    check_id     BIGSERIAL PRIMARY KEY,
    lot_id       BIGINT      NOT NULL REFERENCES lots(lot_id),
    whole_bean   BOOLEAN     NOT NULL,                     -- bộ tiêu chí đã dùng: nguyên hạt / xay sẵn
    result       VARCHAR(10) NOT NULL CHECK (result IN ('PASSED', 'FAILED')),
    criteria     JSONB       NOT NULL,                     -- {"aroma":{"ok":true,"note":null}, ...}
    defect_pct   NUMERIC(5,2) CHECK (defect_pct IS NULL OR defect_pct BETWEEN 0 AND 100),  -- nguyên hạt: % hạt lỗi / vỡ / cháy
    note         VARCHAR(500),
    checked_by   INT         NOT NULL REFERENCES users(user_id),
    checked_at   TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_lqc_lot ON lot_quality_checks (lot_id, checked_at DESC);
COMMENT ON TABLE lot_quality_checks IS 'Phiếu kiểm hàng khi nhập theo lô (12/12), tiêu chí riêng nguyên hạt / xay sẵn';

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
       (l.roast_date IS NULL) AS missing_roast,
       l.qc_status,
       (l.qc_status <> 'PASSED') AS missing_qc
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id AND pi.status::text = 'CONFIRMED'::text
LEFT JOIN (SELECT stock_movements.lot_id, sum(stock_movements.quantity_change) AS qty
           FROM stock_movements GROUP BY stock_movements.lot_id) m ON m.lot_id = l.lot_id
WHERE (pil.variant_id IS NULL OR l.expiry_date IS NULL OR l.sale_price IS NULL OR l.roast_date IS NULL
       OR l.qc_status <> 'PASSED')
  AND COALESCE(m.qty, 0::bigint) > 0;

COMMENT ON VIEW v_lot_pending IS 'Lô chờ bổ sung: thiếu biến thể / HSD / giá bán / ngày rang, chưa kiểm hoặc kiểm không đạt (12/12), còn tồn';

-- Ngưỡng % hạt lỗi, vỡ, cháy của nguyên hạt (vượt = lô không đạt)
INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('qc.whole.max_defect_pct', '5', 'Kiểm hàng nguyên hạt: % hạt lỗi, vỡ, cháy tối đa để lô đạt')
ON CONFLICT (setting_key) DO NOTHING;
