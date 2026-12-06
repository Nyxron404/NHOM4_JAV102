-- =====================================================================
-- 06/12/2026 · POS giữ chỗ hàng theo đơn chờ + tự hủy đơn chờ quá hạn
--   1. sales_invoices.last_activity_at: lần thao tác cuối trên đơn (thêm/sửa/xóa hàng, tạo QR)
--   2. pos.draft_expire_minutes = 30: đơn chờ không thao tác quá 30 phút thì tự hủy, QR SePay hết hạn theo
--   3. v_lot_available: còn bán = tồn - số túi đang nằm trong đơn chờ (DRAFT)
-- Chạy được nhiều lần.
-- =====================================================================
BEGIN;

ALTER TABLE sales_invoices
    ADD COLUMN IF NOT EXISTS last_activity_at TIMESTAMPTZ NOT NULL DEFAULT now();

-- Đơn cũ: lấy mốc gần nhất có sẵn; đơn chờ hiện có được thêm 30 phút kể từ lúc chạy
UPDATE sales_invoices
SET last_activity_at = CASE WHEN order_status = 'DRAFT' THEN now()
                            ELSE COALESCE(confirmed_at, cancelled_at, created_at) END;

CREATE INDEX IF NOT EXISTS ix_si_draft_activity
    ON sales_invoices (last_activity_at) WHERE order_status = 'DRAFT';

INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('pos.draft_expire_minutes', '30',
        'Đơn chờ không thao tác quá số phút này thì tự hủy, QR SePay của đơn hết hạn theo')
ON CONFLICT (setting_key) DO NOTHING;

CREATE OR REPLACE VIEW v_lot_available AS
SELECT s.lot_id,
       s.variant_id,
       s.sellable_qty::int                          AS on_hand_qty,     -- tồn kho
       COALESCE(r.qty, 0)::int                      AS reserved_qty,    -- đơn chờ đang giữ
       (s.sellable_qty - COALESCE(r.qty, 0))::int   AS available_qty    -- còn bán (có thể âm khi quét QR bán vượt)
FROM v_lot_stock s
LEFT JOIN (
    SELECT a.lot_id, SUM(a.quantity) AS qty
    FROM sales_line_allocations a
    JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
    JOIN sales_invoices si     ON si.sales_invoice_id = l.sales_invoice_id
    WHERE si.order_status = 'DRAFT'
    GROUP BY a.lot_id
) r ON r.lot_id = s.lot_id;

COMMIT;
