-- ============================================================================
-- SCHEMA CHỐT · Website bán cà phê đặc sản Việt Nam · PostgreSQL 16+ (Supabase PG 17)
-- Xuất từ DB thật ngày 06/12/2026, SAU migration_2026-12-05_bo-goi-ban.sql
--
-- MÔ HÌNH SẢN PHẨM 3 LỚP:  Sản phẩm (products) → Biến thể (product_variants) → Lô (lots)
--   * Biến thể = vùng + giống + sơ chế + mức rang + ĐỘ XAY + KHỐI LƯỢNG (= 1 loại túi bán)
--   * Lô = 1 dòng nhập; GIÁ BÁN nằm ở lô (lots.sale_price, lịch sử: lot_price_histories)
--   * Không còn: packages, sku, package_price_histories, v_package_current_price, v_package_stock,
--     variant_grind_options
--
-- Thứ tự: extension → domain → hàm → bảng → khóa ngoại → index → view → trigger → chú thích cột
-- Chạy trên DB trống. Dữ liệu mẫu: seed_tai_khoan.sql (tài khoản, danh mục) + seed_2026-12-05_ba-lop.sql
-- ============================================================================
-- Yêu cầu: database ENCODING 'UTF8' (Supabase mặc định)
SET client_encoding = 'UTF8';
SET check_function_bodies = false;

-- ---------------------------------------------------------------- EXTENSIONS
CREATE EXTENSION IF NOT EXISTS unaccent;
CREATE EXTENSION IF NOT EXISTS pg_trgm;

-- Sắp xếp theo bảng chữ cái tiếng Việt (a ă â b c d đ e ê ...)
CREATE COLLATION IF NOT EXISTS vi_vn (provider = icu, locale = 'vi-VN');

-- ---------------------------------------------------------------- DOMAINS
CREATE DOMAIN d_name AS character varying(200) COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND ((VALUE)::text = btrim((VALUE)::text)) AND ((VALUE)::text <> ''::text)));
CREATE DOMAIN d_address AS character varying(255) COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND ((VALUE)::text = btrim((VALUE)::text)) AND ((VALUE)::text <> ''::text)));
CREATE DOMAIN d_note AS character varying(500) COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND ((VALUE)::text = btrim((VALUE)::text)) AND ((VALUE)::text <> ''::text)));
CREATE DOMAIN d_text AS text COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND (btrim(VALUE) <> ''::text)));
CREATE DOMAIN d_code AS character varying(40) CHECK (((VALUE)::text ~ '^[A-Z0-9][A-Z0-9_.-]*$'::text));
CREATE DOMAIN d_email AS character varying(255) CHECK ((((VALUE)::text = lower((VALUE)::text)) AND ((VALUE)::text ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$'::text)));
CREATE DOMAIN d_phone AS character varying(15) CHECK (((VALUE)::text ~ '^(\+84|0)[0-9]{9,10}$'::text));
CREATE DOMAIN d_tax_code AS character varying(14) CHECK (((VALUE)::text ~ '^[0-9]{10}(-[0-9]{3})?$'::text));
CREATE DOMAIN d_username AS character varying(50) CHECK (((VALUE)::text ~ '^[a-z0-9_.]{3,50}$'::text));

-- ---------------------------------------------------------------- FUNCTIONS
CREATE OR REPLACE FUNCTION public.fn_current_operator()
 RETURNS integer
 LANGUAGE sql
 STABLE
AS $function$ SELECT NULLIF(current_setting('app.operator_id', true), '')::int $function$
;

CREATE OR REPLACE FUNCTION public.f_search_key(t text)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE PARALLEL SAFE STRICT
AS $function$ SELECT lower(public.unaccent('public.unaccent'::regdictionary, normalize(t, NFC))) $function$
;

CREATE OR REPLACE FUNCTION public.f_lot_reserved(p_lot_id bigint, p_except_invoice bigint DEFAULT NULL::bigint)
 RETURNS integer
 LANGUAGE sql
 STABLE
AS $function$
    SELECT COALESCE(SUM(a.quantity), 0)::INT
    FROM sales_line_allocations a
    JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
    JOIN sales_invoices si     ON si.sales_invoice_id = l.sales_invoice_id
    WHERE a.lot_id = p_lot_id
      AND si.order_status = 'DRAFT'           -- đơn chờ (đang lập / chờ thanh toán), chưa trừ kho
      AND si.sales_invoice_id IS DISTINCT FROM p_except_invoice
      AND si.created_at > now() - make_interval(mins => COALESCE(
            (SELECT setting_value::INT FROM system_settings WHERE setting_key = 'inventory.reserve_minutes'), 30))
$function$
;

CREATE OR REPLACE FUNCTION public.fn_calc_invoice_status(p_id bigint)
 RETURNS TABLE(payment_status text, return_status text, refund_status text, has_exchange boolean, has_return boolean, has_defect boolean, has_rejected_return boolean)
 LANGUAGE sql
 STABLE
AS $function$
WITH t AS (SELECT COALESCE(SUM(quantity * unit_price), 0) AS total, COALESCE(SUM(quantity), 0) AS qty
           FROM sales_invoice_lines WHERE sales_invoice_id = p_id),
     p AS (SELECT COALESCE(SUM(amount) FILTER (WHERE payment_kind = 'CHARGE'), 0) AS paid,
                  COALESCE(SUM(amount) FILTER (WHERE payment_kind = 'REFUND'), 0) AS refunded
           FROM payments WHERE sales_invoice_id = p_id AND status = 'SUCCESS'),
     ar AS (SELECT sr.request_type, rl.quantity, rl.item_condition
            FROM sales_returns sr JOIN sales_return_lines rl ON rl.sales_return_id = sr.sales_return_id
            WHERE sr.sales_invoice_id = p_id AND sr.status = 'APPROVED'),
     r AS (SELECT
             COALESCE((SELECT SUM(quantity) FROM ar), 0) AS rqty,
             EXISTS (SELECT 1 FROM ar WHERE request_type = 'EXCHANGE') AS ex,
             EXISTS (SELECT 1 FROM ar WHERE request_type = 'RETURN') AS rt,
             EXISTS (SELECT 1 FROM ar WHERE item_condition = 'DEFECTIVE') AS df,
             EXISTS (SELECT 1 FROM sales_returns WHERE sales_invoice_id = p_id AND status = 'REJECTED') AS rj)
SELECT CASE WHEN p.paid = 0 THEN 'UNPAID' WHEN p.paid < t.total THEN 'PARTIALLY_PAID'
            WHEN p.paid = t.total THEN 'PAID' ELSE 'OVERPAID' END,
       CASE WHEN r.rqty = 0 THEN 'NONE' WHEN r.rqty < t.qty THEN 'PARTIAL' ELSE 'FULL' END,
       CASE WHEN p.refunded = 0 THEN 'NONE' WHEN p.refunded < p.paid THEN 'PARTIAL' ELSE 'FULL' END,
       r.ex, r.rt, r.df, r.rj
FROM t, p, r
$function$
;

CREATE OR REPLACE FUNCTION public.fn_recalc_invoice_status(p_id bigint)
 RETURNS void
 LANGUAGE plpgsql
AS $function$
BEGIN
  UPDATE sales_invoices si SET
         payment_status = c.payment_status, return_status = c.return_status, refund_status = c.refund_status,
         has_exchange = c.has_exchange, has_return = c.has_return, has_defect = c.has_defect,
         has_rejected_return = c.has_rejected_return
  FROM fn_calc_invoice_status(p_id) c
  WHERE si.sales_invoice_id = p_id
    AND (si.payment_status, si.return_status, si.refund_status, si.has_exchange, si.has_return, si.has_defect, si.has_rejected_return)
        IS DISTINCT FROM
        (c.payment_status, c.return_status, c.refund_status, c.has_exchange, c.has_return, c.has_defect, c.has_rejected_return);
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_allocation_same_variant()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF (SELECT variant_id FROM sales_invoice_lines WHERE sales_line_id = NEW.sales_line_id)
     <> (SELECT pil.variant_id FROM lots l
         JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
         WHERE l.lot_id = NEW.lot_id) THEN
    RAISE EXCEPTION 'Lô % không thuộc biến thể của dòng hóa đơn %', NEW.lot_id, NEW.sales_line_id;
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_ledger_append_only()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN RAISE EXCEPTION 'stock_movements chỉ cho phép INSERT'; END $function$
;

CREATE OR REPLACE FUNCTION public.trg_no_negative_stock()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  PERFORM 1 FROM lots WHERE lot_id = NEW.lot_id FOR UPDATE;
  IF (SELECT COALESCE(SUM(quantity_change),0) FROM stock_movements WHERE lot_id = NEW.lot_id)
     + NEW.quantity_change < 0
     AND NEW.movement_type <> 'DEFECT_HOLD'
     AND NOT (NEW.movement_type = 'SALE'
              AND COALESCE(current_setting('app.allow_negative_lots', true), '') LIKE '%,' || NEW.lot_id || ',%') THEN
    RAISE EXCEPTION 'Lô % không đủ tồn', NEW.lot_id;
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_operator_owner_only()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.user_id IS NOT NULL AND NOT EXISTS (
       SELECT 1 FROM users u JOIN roles r ON r.role_id = u.role_id
       WHERE u.user_id = NEW.user_id AND r.role_code = 'OWNER') THEN
    RAISE EXCEPTION 'operators.user_id chỉ gắn với tài khoản chủ cửa hàng';
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_payment_rules()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE online BOOLEAN;
BEGIN
  SELECT is_online INTO online FROM payment_methods WHERE payment_method_id = NEW.payment_method_id;
  IF NEW.status = 'SUCCESS' AND NOT online AND NEW.confirmed_by IS NULL THEN
    RAISE EXCEPTION 'Thanh toán tiền mặt phải có nhân viên xác nhận';
  END IF;
  IF NEW.status = 'SUCCESS' AND online AND NOT EXISTS
     (SELECT 1 FROM payment_gateway_transactions g WHERE g.payment_id = NEW.payment_id) THEN
    RAISE EXCEPTION 'Thanh toán online thành công phải có dữ liệu cổng thanh toán';
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_recalc_invoice_status()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE v_new BIGINT; v_old BIGINT;
BEGIN
  IF TG_TABLE_NAME = 'sales_return_lines' THEN
    IF TG_OP <> 'DELETE' THEN SELECT sales_invoice_id INTO v_new FROM sales_returns WHERE sales_return_id = NEW.sales_return_id; END IF;
    IF TG_OP <> 'INSERT' THEN SELECT sales_invoice_id INTO v_old FROM sales_returns WHERE sales_return_id = OLD.sales_return_id; END IF;
  ELSE
    IF TG_OP <> 'DELETE' THEN v_new := NEW.sales_invoice_id; END IF;
    IF TG_OP <> 'INSERT' THEN v_old := OLD.sales_invoice_id; END IF;
  END IF;
  IF v_new IS NOT NULL THEN PERFORM fn_recalc_invoice_status(v_new); END IF;
  IF v_old IS NOT NULL AND v_old IS DISTINCT FROM v_new THEN PERFORM fn_recalc_invoice_status(v_old); END IF;
  RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_sc_operator()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.reviewed_by IS NOT NULL AND OLD.reviewed_by IS NULL AND NEW.reviewed_operator_id IS NULL THEN
    NEW.reviewed_operator_id := fn_current_operator();
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_si_operator()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.order_status = 'COMPLETED' AND OLD.order_status <> 'COMPLETED' AND NEW.confirmed_operator_id IS NULL THEN
    NEW.confirmed_operator_id := COALESCE(fn_current_operator(),
      (SELECT p.operator_id FROM payments p
       WHERE p.sales_invoice_id = NEW.sales_invoice_id AND p.payment_kind = 'CHARGE'
         AND p.operator_id IS NOT NULL
       ORDER BY (p.status = 'SUCCESS') DESC, p.created_at DESC LIMIT 1));   -- SePay: người tạo QR
  END IF;
  IF NEW.order_status = 'CANCELLED' AND OLD.order_status <> 'CANCELLED' AND NEW.cancelled_operator_id IS NULL THEN
    NEW.cancelled_operator_id := fn_current_operator();
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_sr_operator()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.status <> 'PENDING' AND NEW.reviewed_operator_id IS NULL
     AND (TG_OP = 'INSERT' OR OLD.status = 'PENDING') THEN
    NEW.reviewed_operator_id := fn_current_operator();
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_srl_operator()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.resolved_by IS NOT NULL AND OLD.resolved_by IS NULL AND NEW.resolved_operator_id IS NULL THEN
    NEW.resolved_operator_id := fn_current_operator();
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_supplier_return_same_supplier()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NOT EXISTS (
      SELECT 1
      FROM lots l
      JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
      JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
      JOIN supplier_returns sr ON sr.supplier_return_id = NEW.supplier_return_id
      WHERE l.lot_id = NEW.lot_id AND pi.supplier_id = sr.supplier_id AND pi.status = 'CONFIRMED') THEN
    RAISE EXCEPTION 'Lô % không phải hàng nhập từ nhà cung cấp của phiếu trả', NEW.lot_id;
  END IF;
  RETURN NEW;
END $function$
;

-- ---------------------------------------------------------------- TABLES (theo ABC)
CREATE TABLE audit_logs (
    audit_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    user_id integer,
    action character varying(50) NOT NULL,
    entity_type character varying(50) NOT NULL,
    entity_id bigint,
    detail jsonb,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    operator_id integer DEFAULT fn_current_operator(),
    CONSTRAINT audit_logs_pkey PRIMARY KEY (audit_id)
);
COMMENT ON TABLE audit_logs IS 'Nhật ký thao tác nhạy cảm (sửa/hủy đơn, phân quyền...)';

CREATE TABLE brew_method_grind_sizes (
    brew_method_id integer NOT NULL,
    grind_size_id integer NOT NULL,
    is_recommended boolean NOT NULL DEFAULT true,
    CONSTRAINT brew_method_grind_sizes_pkey PRIMARY KEY (brew_method_id, grind_size_id)
);
COMMENT ON TABLE brew_method_grind_sizes IS 'Độ xay phù hợp cho từng phương pháp pha (N-N)';

CREATE TABLE brew_methods (
    brew_method_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    method_name d_name NOT NULL,
    coffee_water_ratio character varying(20),
    water_temp_c character varying(20),
    brew_time character varying(30),
    guide d_text,
    CONSTRAINT brew_methods_pkey PRIMARY KEY (brew_method_id)
);
COMMENT ON TABLE brew_methods IS 'Phương pháp pha';

CREATE TABLE coffee_species (
    species_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    species_name d_name NOT NULL,
    description d_text,
    CONSTRAINT coffee_species_pkey PRIMARY KEY (species_id)
);
COMMENT ON TABLE coffee_species IS 'Loài cà phê (Arabica, Robusta, Liberica, Excelsa)';

CREATE TABLE coffee_varieties (
    variety_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    species_id integer NOT NULL,
    variety_name d_name NOT NULL,
    description d_text,
    CONSTRAINT coffee_varieties_pkey PRIMARY KEY (variety_id)
);
COMMENT ON TABLE coffee_varieties IS 'Giống cà phê';

CREATE TABLE disposal_lines (
    disposal_line_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    disposal_id bigint NOT NULL,
    lot_id bigint NOT NULL,
    quantity integer NOT NULL,
    CONSTRAINT disposal_lines_disposal_id_lot_id_key UNIQUE (disposal_id, lot_id),
    CONSTRAINT disposal_lines_pkey PRIMARY KEY (disposal_line_id),
    CONSTRAINT disposal_lines_quantity_check CHECK ((quantity > 0))
);
COMMENT ON TABLE disposal_lines IS 'Chi tiết xuất hủy theo lô';

CREATE TABLE disposal_reasons (
    disposal_reason_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    reason_code d_code NOT NULL,
    reason_name d_name NOT NULL,
    counts_as_loss boolean NOT NULL DEFAULT true,
    CONSTRAINT disposal_reasons_reason_code_key UNIQUE (reason_code),
    CONSTRAINT disposal_reasons_pkey PRIMARY KEY (disposal_reason_id)
);
COMMENT ON TABLE disposal_reasons IS 'Lý do xuất hủy (hết hạn, hỏng bao bì...)';

CREATE TABLE disposals (
    disposal_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    created_by integer NOT NULL,
    disposed_at timestamp with time zone NOT NULL DEFAULT now(),
    disposal_reason_id integer NOT NULL,
    note d_note,
    created_operator_id integer DEFAULT fn_current_operator(),
    CONSTRAINT disposals_pkey PRIMARY KEY (disposal_id)
);
COMMENT ON TABLE disposals IS 'Phiếu xuất hủy (lô hết hạn, hỏng)';

CREATE TABLE email_logs (
    email_log_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    user_id integer,
    to_email d_email NOT NULL,
    template_code d_code NOT NULL,
    provider_message_id character varying(100),
    status character varying(10) NOT NULL,
    error_message character varying(500),
    sent_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT email_logs_provider_message_id_key UNIQUE (provider_message_id),
    CONSTRAINT email_logs_pkey PRIMARY KEY (email_log_id),
    CONSTRAINT email_logs_check CHECK ((((status)::text = 'FAILED'::text) OR (error_message IS NULL))),
    CONSTRAINT email_logs_status_check CHECK (((status)::text = ANY ((ARRAY['SENT'::character varying, 'FAILED'::character varying])::text[])))
);
COMMENT ON TABLE email_logs IS 'Email đã gửi qua Brevo';

CREATE TABLE flavor_notes (
    flavor_note_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    note_name d_name NOT NULL,
    category character varying(30) NOT NULL,
    CONSTRAINT flavor_notes_pkey PRIMARY KEY (flavor_note_id)
);
COMMENT ON TABLE flavor_notes IS 'Nốt hương (nhài, cam, socola...)';

CREATE TABLE grind_sizes (
    grind_size_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    grind_code d_code NOT NULL,
    grind_name d_name NOT NULL,
    is_whole_bean boolean NOT NULL DEFAULT false,
    sort_order smallint NOT NULL,
    description d_text,
    CONSTRAINT grind_sizes_grind_code_key UNIQUE (grind_code),
    CONSTRAINT grind_sizes_sort_order_key UNIQUE (sort_order),
    CONSTRAINT grind_sizes_pkey PRIMARY KEY (grind_size_id)
);
COMMENT ON TABLE grind_sizes IS 'Độ xay / dạng sản phẩm (gồm cả Nguyên hạt)';

CREATE TABLE growing_regions (
    region_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    province_id integer NOT NULL,
    region_name d_name NOT NULL,
    altitude_min_m integer,
    altitude_max_m integer,
    soil d_text,
    climate d_text,
    description d_text,
    CONSTRAINT growing_regions_pkey PRIMARY KEY (region_id),
    CONSTRAINT growing_regions_check CHECK (((altitude_min_m IS NULL) OR (altitude_max_m IS NULL) OR (altitude_min_m <= altitude_max_m)))
);
COMMENT ON TABLE growing_regions IS 'Vùng trồng (Cầu Đất, Khe Sanh...)';

CREATE TABLE login_histories (
    login_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    user_id integer,
    attempted_username character varying(50),
    is_success boolean NOT NULL,
    ip_address inet,
    user_agent character varying(255),
    logged_in_at timestamp with time zone NOT NULL DEFAULT now(),
    logged_out_at timestamp with time zone,
    CONSTRAINT login_histories_pkey PRIMARY KEY (login_id),
    CONSTRAINT login_histories_check CHECK (((user_id IS NULL) = (attempted_username IS NOT NULL))),
    CONSTRAINT login_histories_check1 CHECK ((is_success OR (logged_out_at IS NULL))),
    CONSTRAINT login_histories_check2 CHECK (((user_id IS NOT NULL) OR (NOT is_success)))
);
COMMENT ON TABLE login_histories IS 'Lịch sử đăng nhập (máy quầy dùng chung)';

CREATE TABLE lot_price_histories (
    lot_price_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    lot_id bigint NOT NULL,
    sale_price numeric(14,0) NOT NULL,
    changed_at timestamp with time zone NOT NULL DEFAULT now(),
    changed_by integer,
    note d_note,
    CONSTRAINT lot_price_histories_pkey PRIMARY KEY (lot_price_id),
    CONSTRAINT lot_price_histories_sale_price_check CHECK ((sale_price >= (0)::numeric))
);
COMMENT ON TABLE lot_price_histories IS 'Lịch sử giá bán theo lô; giá hiện hành = lots.sale_price';

CREATE TABLE lots (
    lot_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    purchase_line_id bigint NOT NULL,
    lot_code d_code NOT NULL,
    roast_date date,
    expiry_date date NOT NULL,
    qr_url text,
    qr_public_id text,
    sale_price numeric(14,0),
    CONSTRAINT lots_lot_code_key UNIQUE (lot_code),
    CONSTRAINT lots_purchase_line_id_key UNIQUE (purchase_line_id),
    CONSTRAINT lots_pkey PRIMARY KEY (lot_id),
    CONSTRAINT lots_check CHECK (((roast_date IS NULL) OR (roast_date <= expiry_date))),
    CONSTRAINT lots_sale_price_check CHECK (((sale_price IS NULL) OR (sale_price >= (0)::numeric)))
);
COMMENT ON TABLE lots IS 'Lô hàng: mỗi dòng nhập sinh đúng 1 lô';

CREATE TABLE notification_reads (
    notification_id bigint NOT NULL,
    user_id integer NOT NULL,
    read_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT notification_reads_pkey PRIMARY KEY (notification_id, user_id)
);
COMMENT ON TABLE notification_reads IS 'Trạng thái đã đọc theo từng CCH (N-N)';

CREATE TABLE notifications (
    notification_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    notification_type character varying(12) NOT NULL,
    lot_id bigint,
    variant_id integer,
    message d_note NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    sales_return_id bigint,
    qr_report_id bigint,
    CONSTRAINT notifications_pkey PRIMARY KEY (notification_id),
    CONSTRAINT ck_notif_target CHECK (
        (notification_type = 'LOW_STOCK' AND variant_id IS NOT NULL AND lot_id IS NULL AND sales_return_id IS NULL AND qr_report_id IS NULL)
        OR (notification_type IN ('NEAR_EXPIRY', 'EXPIRED') AND lot_id IS NOT NULL AND variant_id IS NULL AND sales_return_id IS NULL AND qr_report_id IS NULL)
        OR (notification_type IN ('RETURN_REQ', 'DEFECT_ITEM') AND sales_return_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL AND qr_report_id IS NULL)
        OR (notification_type = 'QR_REPORT' AND qr_report_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL AND sales_return_id IS NULL)
    ),
    CONSTRAINT ck_notif_type CHECK (((notification_type)::text = ANY ((ARRAY['NEAR_EXPIRY'::character varying, 'EXPIRED'::character varying, 'LOW_STOCK'::character varying, 'RETURN_REQ'::character varying, 'DEFECT_ITEM'::character varying, 'QR_REPORT'::character varying])::text[])))
);
COMMENT ON TABLE notifications IS 'Thông báo hệ thống (kho, đổi trả, QR không hợp lệ)';

CREATE TABLE operators (
    operator_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    operator_code d_code NOT NULL,
    full_name d_name NOT NULL,
    user_id integer,
    pin_hmac character varying(64),
    pin_set_at timestamp with time zone,
    is_active boolean NOT NULL DEFAULT true,
    created_by integer,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    deactivated_at timestamp with time zone,
    CONSTRAINT operators_operator_code_key UNIQUE (operator_code),
    CONSTRAINT operators_user_id_key UNIQUE (user_id),
    CONSTRAINT operators_pkey PRIMARY KEY (operator_id),
    CONSTRAINT ck_operators_active CHECK ((is_active = (deactivated_at IS NULL))),
    CONSTRAINT ck_operators_pin CHECK (((user_id IS NULL) = ((pin_hmac IS NOT NULL) AND (pin_set_at IS NOT NULL)))),
    CONSTRAINT ck_operators_pin_hex CHECK (((pin_hmac IS NULL) OR ((pin_hmac)::text ~ '^[0-9a-f]{64}$'::text)))
);
COMMENT ON TABLE operators IS 'Người thao tác: chủ (gắn users) + nhân viên quầy (xác thực PIN)';

CREATE TABLE password_reset_tokens (
    token_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    user_id integer NOT NULL,
    token_hash character varying(255) NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    used_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT password_reset_tokens_token_hash_key UNIQUE (token_hash),
    CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (token_id)
);
COMMENT ON TABLE password_reset_tokens IS 'Mã khôi phục mật khẩu gửi qua email';

CREATE TABLE payment_gateway_logs (
    log_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    payment_id bigint,
    source character varying(10) NOT NULL,
    payload jsonb NOT NULL,
    signature_valid boolean NOT NULL,
    received_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT payment_gateway_logs_pkey PRIMARY KEY (log_id),
    CONSTRAINT ck_gateway_logs_source CHECK (((source)::text = ANY ((ARRAY['WEBHOOK'::character varying, 'API'::character varying, 'IPN'::character varying, 'RETURN'::character varying])::text[])))
);
COMMENT ON TABLE payment_gateway_logs IS 'Log thô webhook/API từ SePay (đối soát)';

CREATE TABLE payment_gateway_transactions (
    payment_id bigint NOT NULL,
    txn_ref character varying(50) NOT NULL,
    gateway_txn_no character varying(50),
    bank_code character varying(20),
    response_code character varying(5),
    pay_date timestamp with time zone,
    reference_code character varying(50),
    CONSTRAINT payment_gateway_transactions_txn_ref_key UNIQUE (txn_ref),
    CONSTRAINT payment_gateway_transactions_pkey PRIMARY KEY (payment_id)
);
COMMENT ON TABLE payment_gateway_transactions IS 'Thông tin giao dịch chuyển khoản SePay (1-1 với payments)';

CREATE TABLE payment_methods (
    payment_method_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    method_code d_code NOT NULL,
    method_name d_name NOT NULL,
    is_online boolean NOT NULL,
    is_active boolean NOT NULL DEFAULT true,
    CONSTRAINT payment_methods_method_code_key UNIQUE (method_code),
    CONSTRAINT payment_methods_pkey PRIMARY KEY (payment_method_id)
);
COMMENT ON TABLE payment_methods IS 'Phương thức thanh toán (Tiền mặt, SePay...)';

CREATE TABLE payments (
    payment_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    sales_invoice_id bigint NOT NULL,
    payment_method_id integer NOT NULL,
    amount numeric(14,0) NOT NULL,
    status character varying(10) NOT NULL DEFAULT 'PENDING'::character varying,
    confirmed_by integer,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    paid_at timestamp with time zone,
    payment_kind character varying(10) NOT NULL DEFAULT 'CHARGE'::character varying,
    sales_return_id bigint,
    operator_id integer DEFAULT fn_current_operator(),
    cash_received numeric(14,0),
    change_amount numeric(14,0),
    CONSTRAINT payments_pkey PRIMARY KEY (payment_id),
    CONSTRAINT ck_payments_cash CHECK (((cash_received IS NULL) = (change_amount IS NULL))),
    CONSTRAINT ck_payments_cash_calc CHECK (((cash_received IS NULL) OR (((payment_kind)::text = 'CHARGE'::text) AND (cash_received >= amount) AND (change_amount = (cash_received - amount))))),
    CONSTRAINT payments_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT payments_check CHECK ((((status)::text = 'SUCCESS'::text) = (paid_at IS NOT NULL))),
    CONSTRAINT payments_check1 CHECK (((sales_return_id IS NULL) OR ((payment_kind)::text = 'REFUND'::text))),
    CONSTRAINT payments_payment_kind_check CHECK (((payment_kind)::text = ANY ((ARRAY['CHARGE'::character varying, 'REFUND'::character varying])::text[]))),
    CONSTRAINT payments_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SUCCESS'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[])))
);
COMMENT ON TABLE payments IS 'Giao dịch thanh toán của hóa đơn';

CREATE TABLE permissions (
    permission_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    permission_code d_code NOT NULL,
    permission_name d_name NOT NULL,
    module character varying(40) NOT NULL,
    CONSTRAINT permissions_permission_code_key UNIQUE (permission_code),
    CONSTRAINT permissions_pkey PRIMARY KEY (permission_id)
);
COMMENT ON TABLE permissions IS 'Quyền chức năng';

CREATE TABLE processing_methods (
    process_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    process_name d_name NOT NULL,
    description d_text,
    CONSTRAINT processing_methods_pkey PRIMARY KEY (process_id)
);
COMMENT ON TABLE processing_methods IS 'Phương pháp sơ chế';

-- Biến thể = 1 loại túi bán: thuộc tính cà phê + độ xay + khối lượng (thay cho bảng packages cũ)
CREATE TABLE product_variants (
    variant_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    product_id integer NOT NULL,
    variant_code d_code NOT NULL,
    variant_name d_name NOT NULL,
    region_id integer,
    variety_id integer,
    process_id integer,
    roast_level_id integer,
    aroma_score smallint,
    acidity_score smallint,
    sweetness_score smallint,
    bitterness_score smallint,
    body_score smallint,
    aftertaste_score smallint,
    display_order smallint NOT NULL DEFAULT 0,
    status character varying(10) NOT NULL DEFAULT 'DRAFT'::character varying,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    grind_size_id integer,
    weight_g integer,
    min_stock_level integer NOT NULL DEFAULT 0,
    CONSTRAINT product_variants_variant_code_key UNIQUE (variant_code),
    CONSTRAINT product_variants_pkey PRIMARY KEY (variant_id),
    CONSTRAINT ck_variant_pack_info CHECK ((((status)::text = 'DRAFT'::text) OR ((grind_size_id IS NOT NULL) AND (weight_g IS NOT NULL)))),
    CONSTRAINT product_variants_acidity_score_check CHECK (((acidity_score >= 1) AND (acidity_score <= 10))),
    CONSTRAINT product_variants_aftertaste_score_check CHECK (((aftertaste_score >= 1) AND (aftertaste_score <= 10))),
    CONSTRAINT product_variants_aroma_score_check CHECK (((aroma_score >= 1) AND (aroma_score <= 10))),
    CONSTRAINT product_variants_bitterness_score_check CHECK (((bitterness_score >= 1) AND (bitterness_score <= 10))),
    CONSTRAINT product_variants_body_score_check CHECK (((body_score >= 1) AND (body_score <= 10))),
    CONSTRAINT product_variants_check CHECK ((((status)::text = 'DRAFT'::text) OR ((region_id IS NOT NULL) AND (variety_id IS NOT NULL) AND (process_id IS NOT NULL) AND (roast_level_id IS NOT NULL)))),
    CONSTRAINT product_variants_min_stock_level_check CHECK ((min_stock_level >= 0)),
    CONSTRAINT product_variants_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'INACTIVE'::character varying])::text[]))),
    CONSTRAINT product_variants_sweetness_score_check CHECK (((sweetness_score >= 1) AND (sweetness_score <= 10))),
    CONSTRAINT product_variants_weight_g_check CHECK ((weight_g > 0))
);
COMMENT ON TABLE product_variants IS 'Biến thể = vùng, giống, sơ chế, mức rang + độ xay + khối lượng (1 loại túi bán); giá bán nằm ở lô';

CREATE TABLE products (
    product_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    product_code d_code NOT NULL,
    product_name d_name NOT NULL,
    description d_text,
    qr_token character varying(64) NOT NULL,
    status character varying(12) NOT NULL DEFAULT 'ACTIVE'::character varying,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT products_product_code_key UNIQUE (product_code),
    CONSTRAINT products_qr_token_key UNIQUE (qr_token),
    CONSTRAINT products_pkey PRIMARY KEY (product_id),
    CONSTRAINT products_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);
COMMENT ON TABLE products IS 'Sản phẩm (trang QR chung, vd Cafe Robusta)';

CREATE TABLE provinces (
    province_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    province_name d_name NOT NULL,
    CONSTRAINT provinces_pkey PRIMARY KEY (province_id)
);
COMMENT ON TABLE provinces IS 'Tỉnh/thành';

CREATE TABLE purchase_invoice_lines (
    purchase_line_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    purchase_invoice_id bigint NOT NULL,
    line_no smallint NOT NULL,
    variant_id integer NOT NULL,
    supplier_item_code character varying(50),
    supplier_item_name d_name,
    quantity integer NOT NULL,
    unit_cost numeric(14,0) NOT NULL,
    CONSTRAINT purchase_invoice_lines_purchase_invoice_id_line_no_key UNIQUE (purchase_invoice_id, line_no),
    CONSTRAINT purchase_invoice_lines_pkey PRIMARY KEY (purchase_line_id),
    CONSTRAINT purchase_invoice_lines_quantity_check CHECK ((quantity > 0)),
    CONSTRAINT purchase_invoice_lines_unit_cost_check CHECK ((unit_cost >= (0)::numeric))
);
COMMENT ON TABLE purchase_invoice_lines IS 'Dòng hóa đơn nhập: 1 biến thể, sinh đúng 1 lô';

CREATE TABLE purchase_invoices (
    purchase_invoice_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    supplier_id integer NOT NULL,
    invoice_no character varying(50) NOT NULL,
    lookup_code character varying(50),
    invoice_date date NOT NULL,
    input_method character varying(10) NOT NULL,
    status character varying(10) NOT NULL DEFAULT 'DRAFT'::character varying,
    created_by integer NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    confirmed_at timestamp with time zone,
    CONSTRAINT purchase_invoices_supplier_id_invoice_no_key UNIQUE (supplier_id, invoice_no),
    CONSTRAINT purchase_invoices_pkey PRIMARY KEY (purchase_invoice_id),
    CONSTRAINT purchase_invoices_check CHECK ((((status)::text = 'CONFIRMED'::text) = (confirmed_at IS NOT NULL))),
    CONSTRAINT purchase_invoices_input_method_check CHECK (((input_method)::text = ANY ((ARRAY['QR'::character varying, 'LOOKUP'::character varying, 'MANUAL'::character varying, 'OPENING'::character varying])::text[]))),
    CONSTRAINT purchase_invoices_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'CONFIRMED'::character varying, 'CANCELLED'::character varying])::text[])))
);
COMMENT ON TABLE purchase_invoices IS 'Hóa đơn nhập (QR / mã tra cứu / nhập tay)';

CREATE TABLE qr_invalid_reports (
    report_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    scanned_token character varying(64) NOT NULL,
    product_id integer,
    reported_by integer,
    reason character varying(12) NOT NULL,
    note d_note,
    ip_address inet,
    reported_at timestamp with time zone NOT NULL DEFAULT now(),
    status character varying(10) NOT NULL DEFAULT 'NEW'::character varying,
    resolved_by integer,
    resolved_at timestamp with time zone,
    CONSTRAINT qr_invalid_reports_pkey PRIMARY KEY (report_id),
    CONSTRAINT ck_qr_reports_reason CHECK (((reason)::text = ANY ((ARRAY['NOT_FOUND'::character varying, 'INACTIVE'::character varying, 'WRONG_INFO'::character varying, 'OTHER'::character varying])::text[]))),
    CONSTRAINT ck_qr_reports_resolve CHECK ((((status)::text = 'RESOLVED'::text) = ((resolved_by IS NOT NULL) AND (resolved_at IS NOT NULL)))),
    CONSTRAINT ck_qr_reports_status CHECK (((status)::text = ANY ((ARRAY['NEW'::character varying, 'RESOLVED'::character varying])::text[])))
);
COMMENT ON TABLE qr_invalid_reports IS 'Báo cáo QR không hợp lệ từ khách hàng hoặc nhân viên';

CREATE TABLE roast_levels (
    roast_level_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    roast_name d_name NOT NULL,
    sort_order smallint NOT NULL,
    description d_text,
    CONSTRAINT roast_levels_sort_order_key UNIQUE (sort_order),
    CONSTRAINT roast_levels_pkey PRIMARY KEY (roast_level_id)
);
COMMENT ON TABLE roast_levels IS 'Mức rang';

CREATE TABLE role_permissions (
    role_id integer NOT NULL,
    permission_id integer NOT NULL,
    CONSTRAINT role_permissions_pkey PRIMARY KEY (role_id, permission_id)
);
COMMENT ON TABLE role_permissions IS 'Gán quyền cho vai trò (N-N)';

CREATE TABLE roles (
    role_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    role_code d_code NOT NULL,
    role_name d_name NOT NULL,
    description d_text,
    CONSTRAINT roles_role_code_key UNIQUE (role_code),
    CONSTRAINT roles_pkey PRIMARY KEY (role_id)
);
COMMENT ON TABLE roles IS 'Vai trò (CCH, NV quầy...)';

CREATE TABLE sales_invoice_lines (
    sales_line_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    sales_invoice_id bigint NOT NULL,
    variant_id integer NOT NULL,
    quantity integer NOT NULL,
    unit_price numeric(14,0) NOT NULL,
    CONSTRAINT uq_sales_line_variant_price UNIQUE (sales_invoice_id, variant_id, unit_price),
    CONSTRAINT sales_invoice_lines_pkey PRIMARY KEY (sales_line_id),
    CONSTRAINT sales_invoice_lines_quantity_check CHECK ((quantity > 0)),
    CONSTRAINT sales_invoice_lines_unit_price_check CHECK ((unit_price >= (0)::numeric))
);
COMMENT ON TABLE sales_invoice_lines IS 'Chi tiết hóa đơn bán: 1 dòng = biến thể + đơn giá lô';

CREATE TABLE sales_invoices (
    sales_invoice_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    invoice_no d_code NOT NULL,
    created_by integer NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    order_status character varying(16) NOT NULL DEFAULT 'DRAFT'::character varying,
    cancelled_by integer,
    cancelled_at timestamp with time zone,
    cancel_reason d_note,
    is_restocked boolean,
    confirmed_at timestamp with time zone,
    created_operator_id integer DEFAULT fn_current_operator(),
    confirmed_operator_id integer,
    cancelled_operator_id integer,
    print_count smallint NOT NULL DEFAULT 0,
    payment_status character varying(16) NOT NULL DEFAULT 'UNPAID'::character varying,
    return_status character varying(8) NOT NULL DEFAULT 'NONE'::character varying,
    refund_status character varying(8) NOT NULL DEFAULT 'NONE'::character varying,
    has_exchange boolean NOT NULL DEFAULT false,
    has_return boolean NOT NULL DEFAULT false,
    has_defect boolean NOT NULL DEFAULT false,
    has_rejected_return boolean NOT NULL DEFAULT false,
    status character varying(16) GENERATED ALWAYS AS (
        CASE order_status
            WHEN 'DRAFT'::text THEN 'PENDING'::text
            WHEN 'COMPLETED'::text THEN 'PAID'::text
            ELSE 'CANCELLED'::text
        END) STORED,
    CONSTRAINT sales_invoices_invoice_no_key UNIQUE (invoice_no),
    CONSTRAINT sales_invoices_pkey PRIMARY KEY (sales_invoice_id),
    CONSTRAINT ck_si_cancelled CHECK ((((order_status)::text <> 'CANCELLED'::text) OR ((confirmed_at IS NULL) AND ((payment_status)::text = 'UNPAID'::text) AND ((return_status)::text = 'NONE'::text)))),
    CONSTRAINT ck_si_completed CHECK ((((order_status)::text <> 'COMPLETED'::text) OR (confirmed_at IS NOT NULL))),
    CONSTRAINT ck_si_draft CHECK ((((order_status)::text <> 'DRAFT'::text) OR ((confirmed_at IS NULL) AND ((return_status)::text = 'NONE'::text) AND ((refund_status)::text = 'NONE'::text) AND (NOT (has_exchange OR has_return OR has_defect OR has_rejected_return))))),
    CONSTRAINT ck_si_order_status CHECK (((order_status)::text = ANY ((ARRAY['DRAFT'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[]))),
    CONSTRAINT ck_si_payment_status CHECK (((payment_status)::text = ANY ((ARRAY['UNPAID'::character varying, 'PARTIALLY_PAID'::character varying, 'PAID'::character varying, 'OVERPAID'::character varying])::text[]))),
    CONSTRAINT ck_si_refund_status CHECK (((refund_status)::text = ANY ((ARRAY['NONE'::character varying, 'PARTIAL'::character varying, 'FULL'::character varying])::text[]))),
    CONSTRAINT ck_si_return_flags CHECK ((((return_status)::text = 'NONE'::text) = (NOT (has_exchange OR has_return)))),
    CONSTRAINT ck_si_return_status CHECK (((return_status)::text = ANY ((ARRAY['NONE'::character varying, 'PARTIAL'::character varying, 'FULL'::character varying])::text[]))),
    CONSTRAINT sales_invoices_check CHECK ((((order_status)::text = 'CANCELLED'::text) = ((cancelled_at IS NOT NULL) AND (cancelled_by IS NOT NULL) AND (is_restocked IS NOT NULL)))),
    CONSTRAINT sales_invoices_print_count_check CHECK ((print_count >= 0))
);
COMMENT ON TABLE sales_invoices IS 'Hóa đơn bán tại quầy';

CREATE TABLE sales_line_allocations (
    allocation_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    sales_line_id bigint NOT NULL,
    lot_id bigint NOT NULL,
    quantity integer NOT NULL,
    scanned_qty integer NOT NULL DEFAULT 0,
    CONSTRAINT sales_line_allocations_sales_line_id_lot_id_key UNIQUE (sales_line_id, lot_id),
    CONSTRAINT sales_line_allocations_pkey PRIMARY KEY (allocation_id),
    CONSTRAINT sales_line_allocations_quantity_check CHECK ((quantity > 0)),
    CONSTRAINT sales_line_allocations_scanned_check CHECK (((scanned_qty >= 0) AND (scanned_qty <= quantity)))
);
COMMENT ON TABLE sales_line_allocations IS 'Chi tiết trừ kho: dòng bán lấy từ lô nào';

CREATE TABLE sales_return_images (
    image_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    sales_return_id bigint NOT NULL,
    image_url character varying(500) NOT NULL,
    public_id character varying(255) NOT NULL,
    captured_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT sales_return_images_public_id_key UNIQUE (public_id),
    CONSTRAINT sales_return_images_pkey PRIMARY KEY (image_id)
);
COMMENT ON TABLE sales_return_images IS 'Ảnh bằng chứng bao bì chụp qua webcam';

CREATE TABLE sales_return_lines (
    return_line_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    sales_return_id bigint NOT NULL,
    allocation_id bigint NOT NULL,
    quantity integer NOT NULL,
    item_condition character varying(10) NOT NULL,
    defect_note d_note,
    defect_status character varying(10),
    disposal_id bigint,
    resolved_by integer,
    resolved_at timestamp with time zone,
    resolved_operator_id integer,
    CONSTRAINT sales_return_lines_sales_return_id_allocation_id_key UNIQUE (sales_return_id, allocation_id),
    CONSTRAINT sales_return_lines_pkey PRIMARY KEY (return_line_id),
    CONSTRAINT sales_return_lines_check CHECK ((((item_condition)::text = 'DEFECTIVE'::text) = (defect_status IS NOT NULL))),
    CONSTRAINT sales_return_lines_check1 CHECK ((((defect_status)::text = 'DISPOSED'::text) = (disposal_id IS NOT NULL))),
    CONSTRAINT sales_return_lines_check2 CHECK ((((defect_status)::text = ANY ((ARRAY['DISPOSED'::character varying, 'RELEASED'::character varying, 'RETURNED'::character varying])::text[])) = ((resolved_by IS NOT NULL) AND (resolved_at IS NOT NULL)))),
    CONSTRAINT sales_return_lines_defect_status_check CHECK (((defect_status)::text = ANY ((ARRAY['HOLD'::character varying, 'DISPOSED'::character varying, 'RELEASED'::character varying, 'RETURNED'::character varying])::text[]))),
    CONSTRAINT sales_return_lines_item_condition_check CHECK (((item_condition)::text = ANY ((ARRAY['RESALABLE'::character varying, 'DEFECTIVE'::character varying])::text[]))),
    CONSTRAINT sales_return_lines_quantity_check CHECK ((quantity > 0))
);
COMMENT ON TABLE sales_return_lines IS 'Chi tiết đổi/trả theo lô; hàng lỗi giữ riêng đến khi chủ xử lý';

CREATE TABLE sales_returns (
    sales_return_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    return_no d_code NOT NULL,
    sales_invoice_id bigint NOT NULL,
    channel character varying(12) NOT NULL,
    request_type character varying(10) NOT NULL,
    status character varying(10) NOT NULL DEFAULT 'PENDING'::character varying,
    reason d_note NOT NULL,
    checklist jsonb,
    customer_name d_name,
    customer_phone d_phone,
    new_invoice_id bigint,
    created_by integer NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    reviewed_by integer,
    reviewed_at timestamp with time zone,
    review_note d_note,
    created_operator_id integer DEFAULT fn_current_operator(),
    reviewed_operator_id integer,
    CONSTRAINT sales_returns_return_no_key UNIQUE (return_no),
    CONSTRAINT sales_returns_pkey PRIMARY KEY (sales_return_id),
    CONSTRAINT sales_returns_channel_check CHECK (((channel)::text = ANY ((ARRAY['COUNTER'::character varying, 'AFTER_LEAVE'::character varying])::text[]))),
    CONSTRAINT sales_returns_check CHECK ((((channel)::text = 'AFTER_LEAVE'::text) OR ((status)::text <> 'PENDING'::text))),
    CONSTRAINT sales_returns_check1 CHECK ((((channel)::text = 'COUNTER'::text) OR ((status)::text = 'REJECTED'::text) OR ((customer_name IS NOT NULL) AND (customer_phone IS NOT NULL) AND (checklist IS NOT NULL)))),
    CONSTRAINT sales_returns_check2 CHECK ((((status)::text = 'PENDING'::text) = ((reviewed_by IS NULL) AND (reviewed_at IS NULL)))),
    CONSTRAINT sales_returns_check3 CHECK ((((request_type)::text = 'EXCHANGE'::text) OR (new_invoice_id IS NULL))),
    CONSTRAINT sales_returns_check4 CHECK (((new_invoice_id IS NULL) OR (new_invoice_id <> sales_invoice_id))),
    CONSTRAINT sales_returns_request_type_check CHECK (((request_type)::text = ANY ((ARRAY['RETURN'::character varying, 'EXCHANGE'::character varying])::text[]))),
    CONSTRAINT sales_returns_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])))
);
COMMENT ON TABLE sales_returns IS 'Phiếu đổi/trả hàng (tại quầy hoặc sau khi rời cửa hàng)';

CREATE TABLE stock_count_lines (
    count_line_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    stock_count_id bigint NOT NULL,
    lot_id bigint NOT NULL,
    system_qty integer NOT NULL,
    counted_qty integer NOT NULL,
    note d_note,
    CONSTRAINT stock_count_lines_stock_count_id_lot_id_key UNIQUE (stock_count_id, lot_id),
    CONSTRAINT stock_count_lines_pkey PRIMARY KEY (count_line_id),
    CONSTRAINT stock_count_lines_check CHECK ((counted_qty >= 0))
);
COMMENT ON TABLE stock_count_lines IS 'Chi tiết kiểm kê theo lô';

CREATE TABLE stock_counts (
    stock_count_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    count_type character varying(12) NOT NULL,
    status character varying(10) NOT NULL DEFAULT 'PENDING'::character varying,
    created_by integer NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    reviewed_by integer,
    reviewed_at timestamp with time zone,
    note d_note,
    created_operator_id integer DEFAULT fn_current_operator(),
    reviewed_operator_id integer,
    CONSTRAINT stock_counts_pkey PRIMARY KEY (stock_count_id),
    CONSTRAINT ck_stock_counts_review CHECK ((((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying])::text[])) = ((reviewed_by IS NULL) AND (reviewed_at IS NULL)))),
    CONSTRAINT ck_stock_counts_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[]))),
    CONSTRAINT stock_counts_count_type_check CHECK (((count_type)::text = ANY ((ARRAY['COUNT'::character varying, 'ADJUSTMENT'::character varying])::text[])))
);
COMMENT ON TABLE stock_counts IS 'Phiếu kiểm kê / điều chỉnh tồn';

CREATE TABLE stock_movements (
    movement_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    lot_id bigint NOT NULL,
    movement_type character varying(16) NOT NULL,
    quantity_change integer NOT NULL,
    sales_invoice_id bigint,
    disposal_id bigint,
    stock_count_id bigint,
    performed_by integer,
    occurred_at timestamp with time zone NOT NULL DEFAULT now(),
    sales_return_id bigint,
    operator_id integer DEFAULT fn_current_operator(),
    supplier_return_id bigint,
    CONSTRAINT stock_movements_pkey PRIMARY KEY (movement_id),
    CONSTRAINT ck_movements_refs CHECK (((((movement_type)::text = 'IMPORT'::text) AND (quantity_change > 0) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'SALE'::text) AND (quantity_change < 0) AND (sales_invoice_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'SALE_RETURN'::text) AND (quantity_change > 0) AND (sales_invoice_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'DEFECT_HOLD'::text) AND (quantity_change < 0) AND (sales_invoice_id IS NOT NULL) AND (sales_return_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'DEFECT_RELEASE'::text) AND (quantity_change > 0) AND (sales_invoice_id IS NOT NULL) AND (sales_return_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'DISPOSAL'::text) AND (quantity_change < 0) AND (disposal_id IS NOT NULL) AND (sales_invoice_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'ADJUSTMENT'::text) AND (stock_count_id IS NOT NULL) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL)) OR (((movement_type)::text = 'SUPPLIER_RETURN'::text) AND (quantity_change < 0) AND (supplier_return_id IS NOT NULL) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)))),
    CONSTRAINT ck_movements_return CHECK (((sales_return_id IS NULL) OR ((movement_type)::text = ANY ((ARRAY['SALE_RETURN'::character varying, 'DEFECT_HOLD'::character varying, 'DEFECT_RELEASE'::character varying])::text[])))),
    CONSTRAINT ck_movements_supplier_return CHECK (((supplier_return_id IS NULL) OR ((movement_type)::text = 'SUPPLIER_RETURN'::text))),
    CONSTRAINT ck_movements_type CHECK (((movement_type)::text = ANY ((ARRAY['IMPORT'::character varying, 'SALE'::character varying, 'SALE_RETURN'::character varying, 'DEFECT_HOLD'::character varying, 'DEFECT_RELEASE'::character varying, 'DISPOSAL'::character varying, 'ADJUSTMENT'::character varying, 'SUPPLIER_RETURN'::character varying])::text[]))),
    CONSTRAINT stock_movements_quantity_change_check CHECK ((quantity_change <> 0))
);
COMMENT ON TABLE stock_movements IS 'Sổ cái biến động tồn (append-only), tồn = SUM theo lô';

CREATE TABLE supplier_item_mappings (
    mapping_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    supplier_id integer NOT NULL,
    supplier_item_code character varying(50) NOT NULL,
    variant_id integer NOT NULL,
    CONSTRAINT supplier_item_mappings_supplier_id_supplier_item_code_key UNIQUE (supplier_id, supplier_item_code),
    CONSTRAINT supplier_item_mappings_pkey PRIMARY KEY (mapping_id)
);
COMMENT ON TABLE supplier_item_mappings IS 'Ánh xạ mã hàng NCC -> biến thể (nhớ cho lần nhập sau)';

CREATE TABLE supplier_offerings (
    offering_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    supplier_id integer NOT NULL,
    variant_id integer NOT NULL,
    supply_form character varying(16) NOT NULL,
    grind_size_id integer,
    note character varying(255),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT supplier_offerings_pkey PRIMARY KEY (offering_id),
    CONSTRAINT ck_supplier_offerings_form CHECK (((supply_form)::text = ANY ((ARRAY['GREEN'::character varying, 'ROASTED_WHOLE'::character varying, 'ROASTED_GROUND'::character varying])::text[]))),
    CONSTRAINT ck_supplier_offerings_grind CHECK ((((supply_form)::text = 'ROASTED_GROUND'::text) = (grind_size_id IS NOT NULL)))
);
COMMENT ON TABLE supplier_offerings IS 'Mặt hàng NCC chào bán: biến thể + dạng hàng giao (nhân xanh / rang nguyên hạt / rang xay sẵn)';

CREATE TABLE supplier_return_lines (
    supplier_return_line_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    supplier_return_id bigint NOT NULL,
    lot_id bigint NOT NULL,
    quantity integer NOT NULL,
    unit_cost numeric(14,0) NOT NULL,
    return_line_id bigint,
    CONSTRAINT supplier_return_lines_pkey PRIMARY KEY (supplier_return_line_id),
    CONSTRAINT supplier_return_lines_quantity_check CHECK ((quantity > 0)),
    CONSTRAINT supplier_return_lines_unit_cost_check CHECK ((unit_cost >= (0)::numeric))
);
COMMENT ON TABLE supplier_return_lines IS 'Dòng trả NCC. return_line_id khác NULL = trả hàng lỗi khách trả (đã bị DEFECT_HOLD trừ tồn, không ghi sổ lần 2)';

CREATE TABLE supplier_returns (
    supplier_return_id bigint GENERATED ALWAYS AS IDENTITY NOT NULL,
    return_no d_code NOT NULL,
    supplier_id integer NOT NULL,
    reason d_note NOT NULL,
    settlement character varying(10) NOT NULL DEFAULT 'WAITING'::character varying,
    settled_by integer,
    settled_at timestamp with time zone,
    created_by integer NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT supplier_returns_return_no_key UNIQUE (return_no),
    CONSTRAINT supplier_returns_pkey PRIMARY KEY (supplier_return_id),
    CONSTRAINT ck_supplier_returns_settled CHECK ((((settlement)::text = 'WAITING'::text) = ((settled_at IS NULL) AND (settled_by IS NULL)))),
    CONSTRAINT ck_supplier_returns_settlement CHECK (((settlement)::text = ANY ((ARRAY['WAITING'::character varying, 'REFUNDED'::character varying, 'OFFSET'::character varying])::text[])))
);
COMMENT ON TABLE supplier_returns IS 'Phiếu trả hàng cho NCC (hàng lỗi / giao sai). Lập là trừ kho ngay; settlement = NCC đã hoàn tiền hay cấn trừ chưa';

CREATE TABLE suppliers (
    supplier_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    supplier_code d_code NOT NULL,
    supplier_name d_name NOT NULL,
    tax_code d_tax_code,
    address d_address,
    phone d_phone,
    email d_email,
    status character varying(10) NOT NULL DEFAULT 'ACTIVE'::character varying,
    CONSTRAINT suppliers_supplier_code_key UNIQUE (supplier_code),
    CONSTRAINT suppliers_tax_code_key UNIQUE (tax_code),
    CONSTRAINT suppliers_pkey PRIMARY KEY (supplier_id),
    CONSTRAINT suppliers_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])))
);
COMMENT ON TABLE suppliers IS 'Nhà cung cấp';

CREATE TABLE system_settings (
    setting_key character varying(60) NOT NULL,
    setting_value text NOT NULL,
    description d_text,
    updated_by integer,
    updated_at timestamp with time zone NOT NULL DEFAULT now(),
    CONSTRAINT system_settings_pkey PRIMARY KEY (setting_key)
);
COMMENT ON TABLE system_settings IS 'Cấu hình: thông tin cửa hàng, số ngày cận hạn...';

CREATE TABLE users (
    user_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    role_id integer NOT NULL,
    username d_username NOT NULL,
    password_hash character varying(255) NOT NULL,
    full_name d_name NOT NULL,
    email d_email,
    phone d_phone,
    status character varying(10) NOT NULL DEFAULT 'ACTIVE'::character varying,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    last_login_at timestamp with time zone,
    pin_failed_count smallint NOT NULL DEFAULT 0,
    pin_lock_level smallint NOT NULL DEFAULT 0,
    pin_locked_until timestamp with time zone,
    CONSTRAINT users_email_key UNIQUE (email),
    CONSTRAINT users_username_key UNIQUE (username),
    CONSTRAINT users_pkey PRIMARY KEY (user_id),
    CONSTRAINT ck_users_pin_lock CHECK (((pin_failed_count >= 0) AND (pin_lock_level >= 0))),
    CONSTRAINT users_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'LOCKED'::character varying])::text[])))
);
COMMENT ON TABLE users IS 'Người dùng: chủ cửa hàng + tài khoản quầy dùng chung';

CREATE TABLE variant_brew_methods (
    variant_id integer NOT NULL,
    brew_method_id integer NOT NULL,
    note d_note,
    CONSTRAINT variant_brew_methods_pkey PRIMARY KEY (variant_id, brew_method_id)
);
COMMENT ON TABLE variant_brew_methods IS 'Gợi ý pha cho biến thể (N-N)';

CREATE TABLE variant_flavor_notes (
    variant_id integer NOT NULL,
    flavor_note_id integer NOT NULL,
    CONSTRAINT variant_flavor_notes_pkey PRIMARY KEY (variant_id, flavor_note_id)
);
COMMENT ON TABLE variant_flavor_notes IS 'Nốt hương của biến thể (N-N)';

CREATE TABLE variant_images (
    image_id integer GENERATED ALWAYS AS IDENTITY NOT NULL,
    variant_id integer NOT NULL,
    image_url character varying(500) NOT NULL,
    sort_order smallint NOT NULL DEFAULT 0,
    public_id character varying(255) NOT NULL,
    CONSTRAINT variant_images_public_id_key UNIQUE (public_id),
    CONSTRAINT variant_images_variant_id_sort_order_key UNIQUE (variant_id, sort_order),
    CONSTRAINT variant_images_pkey PRIMARY KEY (image_id)
);
COMMENT ON TABLE variant_images IS 'Ảnh biến thể (thuộc tính đa trị)';

-- ---------------------------------------------------------------- FOREIGN KEYS
ALTER TABLE audit_logs ADD CONSTRAINT audit_logs_operator_id_fkey FOREIGN KEY (operator_id) REFERENCES operators(operator_id);
ALTER TABLE audit_logs ADD CONSTRAINT audit_logs_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE brew_method_grind_sizes ADD CONSTRAINT brew_method_grind_sizes_brew_method_id_fkey FOREIGN KEY (brew_method_id) REFERENCES brew_methods(brew_method_id);
ALTER TABLE brew_method_grind_sizes ADD CONSTRAINT brew_method_grind_sizes_grind_size_id_fkey FOREIGN KEY (grind_size_id) REFERENCES grind_sizes(grind_size_id);
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_species_id_fkey FOREIGN KEY (species_id) REFERENCES coffee_species(species_id);
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_disposal_id_fkey FOREIGN KEY (disposal_id) REFERENCES disposals(disposal_id);
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_disposal_reason_id_fkey FOREIGN KEY (disposal_reason_id) REFERENCES disposal_reasons(disposal_reason_id);
ALTER TABLE email_logs ADD CONSTRAINT email_logs_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_province_id_fkey FOREIGN KEY (province_id) REFERENCES provinces(province_id);
ALTER TABLE login_histories ADD CONSTRAINT login_histories_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE lot_price_histories ADD CONSTRAINT lot_price_histories_changed_by_fkey FOREIGN KEY (changed_by) REFERENCES users(user_id);
ALTER TABLE lot_price_histories ADD CONSTRAINT lot_price_histories_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE lots ADD CONSTRAINT lots_purchase_line_id_fkey FOREIGN KEY (purchase_line_id) REFERENCES purchase_invoice_lines(purchase_line_id);
ALTER TABLE notification_reads ADD CONSTRAINT notification_reads_notification_id_fkey FOREIGN KEY (notification_id) REFERENCES notifications(notification_id);
ALTER TABLE notification_reads ADD CONSTRAINT notification_reads_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_qr_report_id_fkey FOREIGN KEY (qr_report_id) REFERENCES qr_invalid_reports(report_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE operators ADD CONSTRAINT operators_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE operators ADD CONSTRAINT operators_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE password_reset_tokens ADD CONSTRAINT password_reset_tokens_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE payment_gateway_logs ADD CONSTRAINT payment_gateway_logs_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES payments(payment_id);
ALTER TABLE payment_gateway_transactions ADD CONSTRAINT payment_gateway_transactions_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES payments(payment_id);
ALTER TABLE payments ADD CONSTRAINT payments_confirmed_by_fkey FOREIGN KEY (confirmed_by) REFERENCES users(user_id);
ALTER TABLE payments ADD CONSTRAINT payments_operator_id_fkey FOREIGN KEY (operator_id) REFERENCES operators(operator_id);
ALTER TABLE payments ADD CONSTRAINT payments_payment_method_id_fkey FOREIGN KEY (payment_method_id) REFERENCES payment_methods(payment_method_id);
ALTER TABLE payments ADD CONSTRAINT payments_sales_invoice_id_fkey FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE payments ADD CONSTRAINT payments_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_grind_size_id_fkey FOREIGN KEY (grind_size_id) REFERENCES grind_sizes(grind_size_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_process_id_fkey FOREIGN KEY (process_id) REFERENCES processing_methods(process_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_region_id_fkey FOREIGN KEY (region_id) REFERENCES growing_regions(region_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_roast_level_id_fkey FOREIGN KEY (roast_level_id) REFERENCES roast_levels(roast_level_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_variety_id_fkey FOREIGN KEY (variety_id) REFERENCES coffee_varieties(variety_id);
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_purchase_invoice_id_fkey FOREIGN KEY (purchase_invoice_id) REFERENCES purchase_invoices(purchase_invoice_id);
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id);
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_reported_by_fkey FOREIGN KEY (reported_by) REFERENCES users(user_id) ON DELETE SET NULL;
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES users(user_id);
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_permission_id_fkey FOREIGN KEY (permission_id) REFERENCES permissions(permission_id);
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_role_id_fkey FOREIGN KEY (role_id) REFERENCES roles(role_id);
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_sales_invoice_id_fkey FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_cancelled_by_fkey FOREIGN KEY (cancelled_by) REFERENCES users(user_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_cancelled_operator_id_fkey FOREIGN KEY (cancelled_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_confirmed_operator_id_fkey FOREIGN KEY (confirmed_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_sales_line_id_fkey FOREIGN KEY (sales_line_id) REFERENCES sales_invoice_lines(sales_line_id);
ALTER TABLE sales_return_images ADD CONSTRAINT sales_return_images_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_allocation_id_fkey FOREIGN KEY (allocation_id) REFERENCES sales_line_allocations(allocation_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_disposal_id_fkey FOREIGN KEY (disposal_id) REFERENCES disposals(disposal_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES users(user_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_resolved_operator_id_fkey FOREIGN KEY (resolved_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_new_invoice_id_fkey FOREIGN KEY (new_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_reviewed_by_fkey FOREIGN KEY (reviewed_by) REFERENCES users(user_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_reviewed_operator_id_fkey FOREIGN KEY (reviewed_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_sales_invoice_id_fkey FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE stock_count_lines ADD CONSTRAINT stock_count_lines_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE stock_count_lines ADD CONSTRAINT stock_count_lines_stock_count_id_fkey FOREIGN KEY (stock_count_id) REFERENCES stock_counts(stock_count_id);
ALTER TABLE stock_counts ADD CONSTRAINT stock_counts_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE stock_counts ADD CONSTRAINT stock_counts_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE stock_counts ADD CONSTRAINT stock_counts_reviewed_by_fkey FOREIGN KEY (reviewed_by) REFERENCES users(user_id);
ALTER TABLE stock_counts ADD CONSTRAINT stock_counts_reviewed_operator_id_fkey FOREIGN KEY (reviewed_operator_id) REFERENCES operators(operator_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_disposal_id_fkey FOREIGN KEY (disposal_id) REFERENCES disposals(disposal_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_operator_id_fkey FOREIGN KEY (operator_id) REFERENCES operators(operator_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_performed_by_fkey FOREIGN KEY (performed_by) REFERENCES users(user_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_sales_invoice_id_fkey FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_stock_count_id_fkey FOREIGN KEY (stock_count_id) REFERENCES stock_counts(stock_count_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_supplier_return_id_fkey FOREIGN KEY (supplier_return_id) REFERENCES supplier_returns(supplier_return_id);
ALTER TABLE supplier_item_mappings ADD CONSTRAINT supplier_item_mappings_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE supplier_item_mappings ADD CONSTRAINT supplier_item_mappings_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE supplier_offerings ADD CONSTRAINT supplier_offerings_grind_size_id_fkey FOREIGN KEY (grind_size_id) REFERENCES grind_sizes(grind_size_id);
ALTER TABLE supplier_offerings ADD CONSTRAINT supplier_offerings_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE supplier_offerings ADD CONSTRAINT supplier_offerings_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_return_line_id_fkey FOREIGN KEY (return_line_id) REFERENCES sales_return_lines(return_line_id);
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_supplier_return_id_fkey FOREIGN KEY (supplier_return_id) REFERENCES supplier_returns(supplier_return_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_settled_by_fkey FOREIGN KEY (settled_by) REFERENCES users(user_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE system_settings ADD CONSTRAINT system_settings_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES users(user_id);
ALTER TABLE users ADD CONSTRAINT users_role_id_fkey FOREIGN KEY (role_id) REFERENCES roles(role_id);
ALTER TABLE variant_brew_methods ADD CONSTRAINT variant_brew_methods_brew_method_id_fkey FOREIGN KEY (brew_method_id) REFERENCES brew_methods(brew_method_id);
ALTER TABLE variant_brew_methods ADD CONSTRAINT variant_brew_methods_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE variant_flavor_notes ADD CONSTRAINT variant_flavor_notes_flavor_note_id_fkey FOREIGN KEY (flavor_note_id) REFERENCES flavor_notes(flavor_note_id);
ALTER TABLE variant_flavor_notes ADD CONSTRAINT variant_flavor_notes_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE variant_images ADD CONSTRAINT variant_images_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);

-- ---------------------------------------------------------------- INDEXES
CREATE UNIQUE INDEX ux_brew_methods_method_name_ci ON public.brew_methods USING btree (lower((method_name)::text));
CREATE UNIQUE INDEX ux_coffee_species_species_name_ci ON public.coffee_species USING btree (lower((species_name)::text));
CREATE INDEX ix_coffee_varieties_variety_name_search ON public.coffee_varieties USING gin (f_search_key((variety_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_coffee_varieties_variety_name_ci ON public.coffee_varieties USING btree (lower((variety_name)::text));
CREATE INDEX ix_flavor_notes_note_name_search ON public.flavor_notes USING gin (f_search_key((note_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_flavor_notes_note_name_ci ON public.flavor_notes USING btree (lower((note_name)::text));
CREATE UNIQUE INDEX ux_grind_sizes_grind_name_ci ON public.grind_sizes USING btree (lower((grind_name)::text));
CREATE INDEX ix_growing_regions_region_name_search ON public.growing_regions USING gin (f_search_key((region_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_growing_regions_name_ci ON public.growing_regions USING btree (province_id, lower((region_name)::text));
CREATE INDEX ix_login_user ON public.login_histories USING btree (user_id, logged_in_at DESC);
CREATE INDEX ix_lot_price_hist_lot ON public.lot_price_histories USING btree (lot_id, changed_at DESC);
CREATE INDEX ix_lots_expiry ON public.lots USING btree (expiry_date);
CREATE INDEX ix_notifications_created ON public.notifications USING btree (created_at DESC);
CREATE UNIQUE INDEX ux_notif_once_per_day ON public.notifications USING btree (notification_type, COALESCE(lot_id, (0)::bigint), COALESCE(variant_id, 0), COALESCE(sales_return_id, (0)::bigint), COALESCE(qr_report_id, (0)::bigint), (((created_at AT TIME ZONE 'Asia/Ho_Chi_Minh'::text))::date));
CREATE UNIQUE INDEX ux_operators_pin_active ON public.operators USING btree (pin_hmac) WHERE (is_active AND (pin_hmac IS NOT NULL));
CREATE INDEX ix_payments_invoice ON public.payments USING btree (sales_invoice_id);
CREATE INDEX ix_payments_operator ON public.payments USING btree (operator_id, paid_at);
CREATE UNIQUE INDEX ux_processing_methods_process_name_ci ON public.processing_methods USING btree (lower((process_name)::text));
CREATE INDEX ix_product_variants_variant_name_search ON public.product_variants USING gin (f_search_key((variant_name)::text) gin_trgm_ops);
CREATE INDEX ix_variants_product ON public.product_variants USING btree (product_id, display_order);
-- Chặn trùng biến thể: chỉ khi TRÙNG HẾT sản phẩm + vùng + giống + sơ chế + rang + độ xay + khối lượng (bỏ qua bản nháp)
CREATE UNIQUE INDEX ux_variant_attributes ON public.product_variants USING btree (product_id, region_id, variety_id, process_id, roast_level_id, grind_size_id, weight_g) WHERE ((status)::text <> 'DRAFT'::text);
CREATE INDEX ix_products_product_name_search ON public.products USING gin (f_search_key((product_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_provinces_province_name_ci ON public.provinces USING btree (lower((province_name)::text));
CREATE INDEX ix_pil_variant ON public.purchase_invoice_lines USING btree (variant_id);
CREATE INDEX ix_qr_reports_status ON public.qr_invalid_reports USING btree (status, reported_at DESC);
CREATE UNIQUE INDEX ux_roast_levels_roast_name_ci ON public.roast_levels USING btree (lower((roast_name)::text));
CREATE INDEX ix_sales_lines_variant ON public.sales_invoice_lines USING btree (variant_id);
CREATE INDEX ix_sales_invoices_confirmed_op ON public.sales_invoices USING btree (confirmed_operator_id, confirmed_at);
CREATE INDEX ix_sales_invoices_created ON public.sales_invoices USING btree (created_at);
CREATE INDEX ix_sales_invoices_status ON public.sales_invoices USING btree (order_status, created_at DESC);
CREATE INDEX ix_alloc_lot ON public.sales_line_allocations USING btree (lot_id);
CREATE INDEX ix_return_lines_alloc ON public.sales_return_lines USING btree (allocation_id);
CREATE INDEX ix_return_lines_hold ON public.sales_return_lines USING btree (defect_status) WHERE ((defect_status)::text = 'HOLD'::text);
CREATE INDEX ix_sales_returns_invoice ON public.sales_returns USING btree (sales_invoice_id);
CREATE INDEX ix_sales_returns_status ON public.sales_returns USING btree (status, created_at DESC);
CREATE INDEX ix_movements_lot ON public.stock_movements USING btree (lot_id, occurred_at);
CREATE INDEX ix_movements_supplier_return ON public.stock_movements USING btree (supplier_return_id) WHERE (supplier_return_id IS NOT NULL);
CREATE UNIQUE INDEX ux_supplier_offerings ON public.supplier_offerings USING btree (supplier_id, variant_id, supply_form, COALESCE(grind_size_id, 0));
CREATE INDEX ix_supplier_return_lines_lot ON public.supplier_return_lines USING btree (lot_id);
CREATE INDEX ix_supplier_return_lines_return ON public.supplier_return_lines USING btree (supplier_return_id);
CREATE INDEX ix_suppliers_supplier_name_search ON public.suppliers USING gin (f_search_key((supplier_name)::text) gin_trgm_ops);

-- ---------------------------------------------------------------- VIEWS
CREATE VIEW v_disposal_losses AS
 SELECT d.disposal_id,
    d.disposed_at,
    d.disposal_reason_id,
    sum(((dl.quantity)::numeric * pil.unit_cost)) AS loss_amount
   FROM ((((disposals d
     JOIN disposal_reasons dr ON ((dr.disposal_reason_id = d.disposal_reason_id)))
     JOIN disposal_lines dl ON ((dl.disposal_id = d.disposal_id)))
     JOIN lots l ON ((l.lot_id = dl.lot_id)))
     JOIN purchase_invoice_lines pil ON ((pil.purchase_line_id = l.purchase_line_id)))
  WHERE dr.counts_as_loss
  GROUP BY d.disposal_id;

CREATE VIEW v_invoice_status_mismatch AS
 SELECT si.sales_invoice_id,
    si.invoice_no,
    si.payment_status,
    c.payment_status AS calc_payment_status,
    si.return_status,
    c.return_status AS calc_return_status,
    si.refund_status,
    c.refund_status AS calc_refund_status
   FROM (sales_invoices si
     CROSS JOIN LATERAL fn_calc_invoice_status(si.sales_invoice_id) c(payment_status, return_status, refund_status, has_exchange, has_return, has_defect, has_rejected_return))
  WHERE ((((((((si.payment_status)::text IS DISTINCT FROM c.payment_status) OR ((si.return_status)::text IS DISTINCT FROM c.return_status)) OR ((si.refund_status)::text IS DISTINCT FROM c.refund_status)) OR (si.has_exchange IS DISTINCT FROM c.has_exchange)) OR (si.has_return IS DISTINCT FROM c.has_return)) OR (si.has_defect IS DISTINCT FROM c.has_defect)) OR (si.has_rejected_return IS DISTINCT FROM c.has_rejected_return));

-- Tồn từng lô (kèm biến thể, giá vốn, giá bán của lô)
CREATE VIEW v_lot_stock AS
 SELECT l.lot_id,
    l.lot_code,
    pil.variant_id,
    l.roast_date,
    l.expiry_date,
    pil.unit_cost,
    l.sale_price,
    COALESCE(m.qty, (0)::bigint) AS quantity_on_hand,
    COALESCE(h.qty, (0)::bigint) AS defective_hold_qty,
    COALESCE(m.qty, (0)::bigint) AS sellable_qty
   FROM (((lots l
     JOIN purchase_invoice_lines pil ON ((pil.purchase_line_id = l.purchase_line_id)))
     LEFT JOIN ( SELECT stock_movements.lot_id,
            sum(stock_movements.quantity_change) AS qty
           FROM stock_movements
          GROUP BY stock_movements.lot_id) m ON ((m.lot_id = l.lot_id)))
     LEFT JOIN ( SELECT a.lot_id,
            sum(rl.quantity) AS qty
           FROM ((sales_return_lines rl
             JOIN sales_returns r ON (((r.sales_return_id = rl.sales_return_id) AND ((r.status)::text = 'APPROVED'::text))))
             JOIN sales_line_allocations a ON ((a.allocation_id = rl.allocation_id)))
          WHERE ((rl.defect_status)::text = 'HOLD'::text)
          GROUP BY a.lot_id) h ON ((h.lot_id = l.lot_id)));

CREATE VIEW v_purchase_invoice_totals AS
 SELECT pi.purchase_invoice_id,
    pi.invoice_no,
    pi.status,
    COALESCE(sum(((pil.quantity)::numeric * pil.unit_cost)), (0)::numeric) AS total_amount,
    pi.confirmed_at,
    pi.supplier_id
   FROM (purchase_invoices pi
     LEFT JOIN purchase_invoice_lines pil ON ((pil.purchase_invoice_id = pi.purchase_invoice_id)))
  GROUP BY pi.purchase_invoice_id;

CREATE VIEW v_sales_invoice_totals AS
 SELECT si.sales_invoice_id,
    si.invoice_no,
    si.order_status,
    si.payment_status,
    si.return_status,
    si.refund_status,
    si.created_at,
    si.confirmed_at,
    COALESCE(sum(((l.quantity)::numeric * l.unit_price)), (0)::numeric) AS total_amount,
    si.status
   FROM (sales_invoices si
     LEFT JOIN sales_invoice_lines l ON ((l.sales_invoice_id = si.sales_invoice_id)))
  GROUP BY si.sales_invoice_id;

CREATE VIEW v_stock_value AS
 SELECT variant_id,
    sum(quantity_on_hand) FILTER (WHERE (quantity_on_hand > 0)) AS quantity_on_hand,
    COALESCE(sum(((quantity_on_hand)::numeric * unit_cost)) FILTER (WHERE (quantity_on_hand > 0)), (0)::numeric) AS stock_value
   FROM v_lot_stock
  GROUP BY variant_id;

CREATE VIEW v_supplier_return_values AS
 SELECT sr.supplier_return_id,
    sr.return_no,
    sr.supplier_id,
    sr.created_at,
    sr.settlement,
    COALESCE(sum(l.quantity), (0)::bigint) AS quantity,
    COALESCE(sum(((l.quantity)::numeric * l.unit_cost)), (0)::numeric) AS return_amount
   FROM (supplier_returns sr
     LEFT JOIN supplier_return_lines l ON ((l.supplier_return_id = sr.supplier_return_id)))
  GROUP BY sr.supplier_return_id;

-- Tồn theo biến thể + cờ tồn thấp (thay v_package_stock)
CREATE VIEW v_variant_stock AS
 SELECT v.variant_id,
    v.variant_code,
    v.min_stock_level,
    COALESCE(sum(s.quantity_on_hand), (0)::numeric) AS quantity_on_hand,
    (COALESCE(sum(s.quantity_on_hand), (0)::numeric) <= (v.min_stock_level)::numeric) AS is_low_stock
   FROM (product_variants v
     LEFT JOIN v_lot_stock s ON ((s.variant_id = v.variant_id)))
  GROUP BY v.variant_id;

-- ---------------------------------------------------------------- TRIGGERS
CREATE TRIGGER operator_owner_only BEFORE INSERT OR UPDATE ON public.operators FOR EACH ROW EXECUTE FUNCTION trg_operator_owner_only();
CREATE TRIGGER payment_rules BEFORE INSERT OR UPDATE ON public.payments FOR EACH ROW EXECUTE FUNCTION trg_payment_rules();
CREATE TRIGGER recalc_status_payments AFTER INSERT OR DELETE OR UPDATE ON public.payments FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER recalc_status_lines AFTER INSERT OR DELETE OR UPDATE ON public.sales_invoice_lines FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER si_operator BEFORE UPDATE ON public.sales_invoices FOR EACH ROW EXECUTE FUNCTION trg_si_operator();
CREATE TRIGGER allocation_same_variant BEFORE INSERT OR UPDATE ON public.sales_line_allocations FOR EACH ROW EXECUTE FUNCTION trg_allocation_same_variant();
CREATE TRIGGER recalc_status_rlines AFTER INSERT OR DELETE OR UPDATE ON public.sales_return_lines FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER srl_operator BEFORE UPDATE ON public.sales_return_lines FOR EACH ROW EXECUTE FUNCTION trg_srl_operator();
CREATE TRIGGER recalc_status_returns AFTER INSERT OR DELETE OR UPDATE ON public.sales_returns FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER sr_operator BEFORE INSERT OR UPDATE ON public.sales_returns FOR EACH ROW EXECUTE FUNCTION trg_sr_operator();
CREATE TRIGGER sc_operator BEFORE UPDATE ON public.stock_counts FOR EACH ROW EXECUTE FUNCTION trg_sc_operator();
CREATE TRIGGER ledger_append_only BEFORE DELETE OR UPDATE ON public.stock_movements FOR EACH ROW EXECUTE FUNCTION trg_ledger_append_only();
CREATE TRIGGER no_negative_stock BEFORE INSERT ON public.stock_movements FOR EACH ROW EXECUTE FUNCTION trg_no_negative_stock();
CREATE TRIGGER supplier_return_same_supplier BEFORE INSERT OR UPDATE ON public.supplier_return_lines FOR EACH ROW EXECUTE FUNCTION trg_supplier_return_same_supplier();

-- ---------------------------------------------------------------- COLUMN COMMENTS
COMMENT ON COLUMN lots.sale_price IS 'Giá bán hiện hành của lô; mỗi lần đổi ghi thêm 1 dòng lot_price_histories';
COMMENT ON COLUMN product_variants.grind_size_id IS 'Độ xay của túi bán (trước đây ở packages)';
COMMENT ON COLUMN product_variants.weight_g IS 'Khối lượng túi, gram (trước đây ở packages)';
COMMENT ON COLUMN product_variants.min_stock_level IS 'Tồn tối thiểu (túi) để báo LOW_STOCK';
COMMENT ON COLUMN sales_invoices.status IS 'DEPRECATED: alias chỉ đọc của order_status (PENDING/PAID/CANCELLED) cho code cũ';

-- ---------------------------------------------------------------- DỮ LIỆU BẮT BUỘC
INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('inventory.near_expiry_days', '30', 'Số ngày trước hạn sử dụng để cảnh báo cận hạn')
ON CONFLICT (setting_key) DO NOTHING;

INSERT INTO disposal_reasons (reason_code, reason_name, counts_as_loss)
VALUES ('EXPIRED', 'Hết hạn sử dụng', true)
ON CONFLICT (reason_code) DO NOTHING;
