-- 12/12 B1 Giá xả tự động cho lô giảm hương
-- Lô ở mức "Giảm hương" (FADING) bán theo giá lô trừ fresh.fading_discount_pct %, làm tròn xuống bội 1.000 đ.
-- 0 = tắt. Giá chốt lúc thêm lô vào đơn (giữ nguyên nếu lô đổi mức trong lúc đơn đang chờ).

INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('fresh.fading_discount_pct', '15', 'Giảm giá tự động cho lô giảm hương (%), 0 = tắt')
ON CONFLICT (setting_key) DO NOTHING;

ALTER TABLE sales_invoice_lines ADD COLUMN IF NOT EXISTS markdown_pct SMALLINT
    CHECK (markdown_pct IS NULL OR markdown_pct BETWEEN 1 AND 90);
COMMENT ON COLUMN sales_invoice_lines.markdown_pct IS '12/12 % giá xả lô giảm hương đã áp cho dòng (NULL = giá thường)';

CREATE OR REPLACE FUNCTION fn_lot_markdown_pct(p_lot_id BIGINT)
RETURNS INT LANGUAGE sql STABLE SET search_path TO 'public', 'pg_temp' AS $fn$
  SELECT CASE WHEN EXISTS (SELECT 1 FROM v_lot_freshness f WHERE f.lot_id = p_lot_id AND f.freshness = 'FADING')
              THEN NULLIF(LEAST(90, GREATEST(0, fn_fresh_days('fresh.fading_discount_pct', 0))), 0) END
$fn$;

CREATE OR REPLACE FUNCTION fn_lot_sell_price(p_lot_id BIGINT)
RETURNS NUMERIC LANGUAGE sql STABLE SET search_path TO 'public', 'pg_temp' AS $fn$
  SELECT CASE WHEN fn_lot_markdown_pct(lo.lot_id) IS NULL THEN lo.sale_price
              ELSE floor(lo.sale_price * (100 - fn_lot_markdown_pct(lo.lot_id)) / 100 / 1000) * 1000 END
  FROM lots lo WHERE lo.lot_id = p_lot_id
$fn$;

COMMENT ON FUNCTION fn_lot_sell_price(BIGINT) IS '12/12 Giá bán thực tế của lô: giá lô, lô giảm hương thì trừ % giá xả';
