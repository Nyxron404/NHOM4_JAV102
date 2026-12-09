-- =====================================================================
-- Migration 2026-12-10: voucher trong đổi hàng (chạy SAU migration_2026-12-09_khach_hang_voucher.sql)
-- Cấn trừ đổi hàng tính theo GIÁ THỰC THU của túi trả (giá gốc - phần giảm voucher của túi,
-- sales_return_lines.discount_share) và số phải thu của đơn đổi sau giảm / thu hồi ưu đãi
-- (sales_invoices.discount_amount, discount_reclaim).
-- Đơn không có voucher: discount_share = discount_amount = discount_reclaim = 0 -> kết quả như cũ.
-- Chạy được nhiều lần (CREATE OR REPLACE).
-- =====================================================================
CREATE OR REPLACE FUNCTION public.fn_exchange_credit(p_id bigint)
 RETURNS numeric
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
SELECT COALESCE((
  SELECT GREATEST(0, LEAST(
           (SELECT COALESCE(SUM(rl.quantity * l.unit_price - rl.discount_share), 0)
              FROM sales_return_lines rl
              JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
              JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
             WHERE rl.sales_return_id = r.sales_return_id)
         - (SELECT COALESCE(SUM(amount), 0) FROM payments
             WHERE sales_return_id = r.sales_return_id AND status = 'SUCCESS' AND payment_kind = 'REFUND'),
           (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
              FROM payments WHERE sales_invoice_id = r.sales_invoice_id AND status = 'SUCCESS'),
           (SELECT COALESCE(SUM(quantity * unit_price), 0) FROM sales_invoice_lines WHERE sales_invoice_id = p_id)
         - ni.discount_amount + ni.discount_reclaim
         - (SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0)
              FROM payments WHERE sales_invoice_id = p_id AND status = 'SUCCESS')))
  FROM sales_returns r
  JOIN sales_invoices ni ON ni.sales_invoice_id = r.new_invoice_id
  WHERE r.new_invoice_id = p_id AND r.request_type = 'EXCHANGE' AND r.status = 'APPROVED'
    AND ni.order_status = 'DRAFT'), 0)
$function$;
