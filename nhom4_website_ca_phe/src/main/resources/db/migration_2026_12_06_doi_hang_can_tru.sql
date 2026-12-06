-- =====================================================================
-- ĐỔI HÀNG + CẤN TRỪ (06/12/2026) - đã chạy trên Supabase, chạy lại không lỗi
--   Trang Đổi / trả bấm "Lập đơn đổi": tạo phiếu EXCHANGE + đơn DRAFT gắn qua sales_returns.new_invoice_id.
--   Xác nhận đơn đổi khi phiếu đã APPROVED: CHARGE "Cấn trừ đổi hàng" trên đơn đổi
--   + REFUND cùng số trên đơn gốc (sales_return_id). Phần chưa cấn trừ hết hoàn ở phiếu.
-- =====================================================================

INSERT INTO payment_methods (method_code, method_name, is_online, is_active)
SELECT 'EXCHANGE_CREDIT', 'Cấn trừ đổi hàng', false, true
WHERE NOT EXISTS (SELECT 1 FROM payment_methods WHERE method_code = 'EXCHANGE_CREDIT');

-- 1 đơn đổi chỉ gắn với 1 phiếu
CREATE UNIQUE INDEX IF NOT EXISTS ux_sr_new_invoice ON sales_returns(new_invoice_id) WHERE new_invoice_id IS NOT NULL;

-- Số tiền cấn trừ được cho đơn đổi đang lập (DRAFT), phiếu đổi đã APPROVED:
--   min(giá trị hàng trả - đã hoàn / cấn trừ của phiếu, tiền thực thu còn lại của đơn gốc, số còn phải thu của đơn đổi)
CREATE OR REPLACE FUNCTION fn_exchange_credit(p_id BIGINT) RETURNS NUMERIC
LANGUAGE sql STABLE AS $$
SELECT COALESCE((
  SELECT GREATEST(0, LEAST(
           (SELECT COALESCE(SUM(rl.quantity * l.unit_price), 0)
              FROM sales_return_lines rl
              JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
              JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
             WHERE rl.sales_return_id = r.sales_return_id)
         - (SELECT COALESCE(SUM(amount), 0) FROM payments
             WHERE sales_return_id = r.sales_return_id AND status = 'SUCCESS' AND payment_kind = 'REFUND'),
           (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
              FROM payments WHERE sales_invoice_id = r.sales_invoice_id AND status = 'SUCCESS'),
           (SELECT COALESCE(SUM(quantity * unit_price), 0) FROM sales_invoice_lines WHERE sales_invoice_id = p_id)
         - (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
              FROM payments WHERE sales_invoice_id = p_id AND status = 'SUCCESS')))
  FROM sales_returns r
  JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
  WHERE r.new_invoice_id = p_id AND r.request_type = 'EXCHANGE' AND r.status = 'APPROVED'
    AND ni.order_status = 'DRAFT'), 0)
$$;
