-- =====================================================================
-- 12/12/2026 (sửa theo nhận xét) Bỏ phiếu kiểm hàng khi nhập, thay bằng ghi chú nhận hàng theo dòng hóa đơn
--   Cửa hàng nhận túi đã rang đóng gói sẵn từ bên thứ 3: không mở túi để kiểm, không tính % hạt lỗi.
--   Kiểm khi nhận = nhìn ngoài túi (số lượng, van, niêm, nhãn có ngày rang) -> ghi chú + đánh dấu "có túi lỗi".
--   lots.qc_status: mọi lô về PASSED, không còn chặn bán. Bảng lot_quality_checks giữ lại (không dùng) để không mất dữ liệu.
-- Chạy lại được nhiều lần.
-- =====================================================================
UPDATE lots SET qc_status = 'PASSED' WHERE qc_status <> 'PASSED';
COMMENT ON COLUMN lots.qc_status IS 'Không dùng từ 12/12 (bỏ phiếu kiểm hàng), luôn PASSED';
COMMENT ON TABLE lot_quality_checks IS 'Không dùng từ 12/12 (bỏ phiếu kiểm hàng), giữ dữ liệu cũ';
DELETE FROM system_settings WHERE setting_key = 'qc.whole.max_defect_pct';

ALTER TABLE purchase_invoice_lines ADD COLUMN IF NOT EXISTS receive_note VARCHAR(300);
ALTER TABLE purchase_invoice_lines ADD COLUMN IF NOT EXISTS receive_issue BOOLEAN NOT NULL DEFAULT false;
COMMENT ON COLUMN purchase_invoice_lines.receive_note IS 'Ghi chú nhận hàng (12/12): vd 2 túi xì van, nhãn mờ';
COMMENT ON COLUMN purchase_invoice_lines.receive_issue IS 'Có túi lỗi khi nhận (12/12): xử lý bằng xuất hủy / trả NCC, không chặn cả lô';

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
       false AS missing_qc            -- 12/12 (sửa) bỏ kiểm hàng: giữ cột cho tương thích
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id AND pi.status::text = 'CONFIRMED'::text
LEFT JOIN (SELECT stock_movements.lot_id, sum(stock_movements.quantity_change) AS qty
           FROM stock_movements GROUP BY stock_movements.lot_id) m ON m.lot_id = l.lot_id
WHERE (pil.variant_id IS NULL OR l.expiry_date IS NULL OR l.sale_price IS NULL OR l.roast_date IS NULL)
  AND COALESCE(m.qty, 0::bigint) > 0;

COMMENT ON VIEW v_lot_pending IS 'Lô chờ bổ sung: thiếu biến thể / HSD / giá bán / ngày rang, còn tồn';
