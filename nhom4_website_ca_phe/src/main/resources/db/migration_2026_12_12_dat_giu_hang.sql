-- 12/12 B6a Đơn đặt giữ hàng cho khách
-- Đơn giữ = đơn chờ (DRAFT) có reserved_until: lô vẫn bị giữ như đơn chờ thường (v_lot_available),
-- nhưng không chiếm tab đơn chờ ở POS, không tự hủy sau vài phút / cuối ngày mà hủy khi quá reserved_until.
-- Khách đến lấy: POS bỏ giữ (reserved_until = NULL) rồi thu tiền như đơn thường; tên / SĐT / nguồn giữ lại làm lịch sử.

ALTER TABLE sales_invoices
    ADD COLUMN IF NOT EXISTS reserved_until timestamptz,
    ADD COLUMN IF NOT EXISTS reserve_name varchar(100),
    ADD COLUMN IF NOT EXISTS reserve_phone varchar(15),
    ADD COLUMN IF NOT EXISTS reserve_note varchar(500),
    ADD COLUMN IF NOT EXISTS reserve_source varchar(10);
ALTER TABLE sales_invoices DROP CONSTRAINT IF EXISTS ck_si_reserve_source;
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_reserve_source
    CHECK (reserve_source IS NULL OR reserve_source IN ('COUNTER', 'MEMBER'));
COMMENT ON COLUMN sales_invoices.reserved_until IS '12/12 Đơn chờ đang giữ hàng cho khách đến lúc này (NULL = không giữ / đã lấy)';
COMMENT ON COLUMN sales_invoices.reserve_source IS 'COUNTER = nhân viên lập (khách gọi / nhắn Zalo), MEMBER = khách tự đặt ở trang thành viên';
CREATE INDEX IF NOT EXISTS ix_si_reserved ON sales_invoices (reserved_until) WHERE reserved_until IS NOT NULL;

INSERT INTO system_settings (setting_key, setting_value, description) VALUES
 ('reserve.hold_hours', '24', 'Giữ hàng cho khách tối đa (giờ)'),
 ('reserve.max_open', '20', 'Số đơn giữ hàng tối đa cùng lúc')
ON CONFLICT (setting_key) DO NOTHING;

-- Số túi đơn chờ đang giữ: thêm đơn giữ hàng còn hạn (trước chỉ tính đơn chờ tạo trong inventory.reserve_minutes)
CREATE OR REPLACE FUNCTION f_lot_reserved(p_lot_id bigint, p_except_invoice bigint DEFAULT NULL)
RETURNS integer LANGUAGE sql STABLE AS $$
    SELECT COALESCE(SUM(a.quantity), 0)::INT
    FROM sales_line_allocations a
    JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
    JOIN sales_invoices si     ON si.sales_invoice_id = l.sales_invoice_id
    WHERE a.lot_id = p_lot_id
      AND si.order_status = 'DRAFT'           -- đơn chờ (đang lập / chờ thanh toán / giữ hàng), chưa trừ kho
      AND si.sales_invoice_id IS DISTINCT FROM p_except_invoice
      AND (si.reserved_until > now()
           OR si.created_at > now() - make_interval(mins => COALESCE(
                (SELECT setting_value::INT FROM system_settings WHERE setting_key = 'inventory.reserve_minutes'), 30)))
$$;
