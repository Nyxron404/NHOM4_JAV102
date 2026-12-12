-- 12/12 B5 Danh sách khách quen sắp hết cà phê (công cụ cho CHỦ, không tự nhắn khách)
-- Ước tính ngày khách dùng hết túi mua gần nhất:
--   số gam của đơn gần nhất / số gam khách dùng mỗi ngày.
--   Khách có >= 2 đơn cách nhau >= 7 ngày: gam/ngày = tổng gam các đơn trước / số ngày từ đơn đầu đến đơn gần nhất (5..150 g).
--   Khách 1 đơn: dùng reorder.grams_per_day (mặc định 15 g, khoảng 1 ly phin / ngày).
-- Chu kỳ giới hạn 5..120 ngày.

INSERT INTO system_settings (setting_key, setting_value, description) VALUES
 ('reorder.grams_per_day', '15', 'Khách 1 đơn: ước lượng gam cà phê dùng mỗi ngày'),
 ('reorder.notice_days', '3', 'Đưa khách vào danh sách sắp hết trước ngày dự kiến hết (ngày)')
ON CONFLICT (setting_key) DO NOTHING;

CREATE OR REPLACE VIEW v_customer_reorder AS
WITH o AS (
    SELECT si.customer_id, si.sales_invoice_id, si.confirmed_at,
           ROW_NUMBER() OVER (PARTITION BY si.customer_id ORDER BY si.confirmed_at DESC) AS rn,
           COUNT(*) OVER (PARTITION BY si.customer_id) AS orders,
           MIN(si.confirmed_at) OVER (PARTITION BY si.customer_id) AS first_at,
           (SELECT COALESCE(SUM(a.quantity * lo.weight_g), 0)
            FROM sales_invoice_lines l
            JOIN sales_line_allocations a ON a.sales_line_id = l.sales_line_id
            JOIN lots lo ON lo.lot_id = a.lot_id
            WHERE l.sales_invoice_id = si.sales_invoice_id) AS grams
    FROM sales_invoices si
    WHERE si.customer_id IS NOT NULL AND si.order_status = 'COMPLETED' AND si.confirmed_at IS NOT NULL
), agg AS (
    SELECT customer_id, MAX(orders) AS orders,
           MAX(first_at) AS first_at,
           MAX(confirmed_at) FILTER (WHERE rn = 1) AS last_at,
           MAX(sales_invoice_id) FILTER (WHERE rn = 1) AS last_invoice_id,
           SUM(grams) FILTER (WHERE rn = 1) AS last_grams,
           SUM(grams) FILTER (WHERE rn > 1) AS before_grams
    FROM o GROUP BY customer_id
), rate AS (
    SELECT agg.*,
           CASE WHEN orders >= 2 AND before_grams > 0 AND last_at - first_at >= interval '7 days'
                THEN LEAST(150, GREATEST(5, before_grams / (EXTRACT(EPOCH FROM last_at - first_at) / 86400)))
                ELSE GREATEST(1, fn_fresh_days('reorder.grams_per_day', 15)) END AS grams_per_day
    FROM agg
)
SELECT r.customer_id, r.orders, r.last_invoice_id,
       (r.last_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS last_date,
       r.last_grams, ROUND(r.grams_per_day, 1) AS grams_per_day,
       GREATEST(5, LEAST(120, ROUND(r.last_grams / r.grams_per_day)))::int AS cycle_days,
       ((r.last_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
         + GREATEST(5, LEAST(120, ROUND(r.last_grams / r.grams_per_day)))::int) AS due_date
FROM rate r;

COMMENT ON VIEW v_customer_reorder IS '12/12 Ước tính ngày khách quen dùng hết cà phê của đơn gần nhất (danh sách nhắc cho chủ)';
