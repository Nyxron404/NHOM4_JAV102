-- ============================================================================
-- SCHEMA CHỐT · Website bán cà phê đặc sản Việt Nam · PostgreSQL 16+ (Supabase PG 17)
-- Xuất từ DB thật (Supabase Web_Ca_Phe) ngày 16/12/2026, sau mọi migration tới
-- migration_2026_12_14_tao_tai_khoan_tai_quay.sql (patch 61) và đợt dữ liệu demo 14/12.
--
-- Số lượng: 82 bảng · 20 view · 77 hàm/trigger function · 69 trigger · 9 domain
--
-- MÔ HÌNH SẢN PHẨM 3 LỚP:  Sản phẩm (products, 1 loài + 1 vùng) → Biến thể (product_variants:
--   giống + sơ chế + mức rang + dạng nguyên hạt / xay) → Lô (lots: ngày rang, ngày xay, HSD, giá bán).
--   Khối lượng túi nằm ở lô (lots.weight_g). Giá bán theo lô, lịch sử ở lot_price_histories.
-- Độ tươi: fn_freshness_* + system_settings (mốc nguyên hạt 3/21/35/60 ngày, xay 0/10/14/30 ngày).
-- Blend: product_type = 'BLEND' + product_blend_components (TẠM TẮT ở giao diện từ 14/12).
-- Bảng còn giữ nhưng KHÔNG dùng: operators (PIN cũ), variant_blend_components,
--   backup_20261212_variant_brew_methods. Cột reserve_* ở sales_invoices: đặt giữ đơn TẠM TẮT.
--
-- Thứ tự: extension → collation → domain → bảng → hàm → mặc định → ràng buộc → khóa ngoại
--         → index → view → trigger → RLS → chú thích
-- Chạy trên DB trống. Dữ liệu: du-lieu-demo/02_nap_lai_du_lieu_demo.sql (bản demo 14/12).
-- Đã chạy thử toàn bộ file trên PostgreSQL 16 trống: không lỗi.
-- ============================================================================
SET client_encoding = 'UTF8';
SET check_function_bodies = false;

-- ---------------------------------------------------------------- EXTENSIONS
CREATE SCHEMA IF NOT EXISTS extensions;
CREATE EXTENSION IF NOT EXISTS unaccent WITH SCHEMA public;
CREATE EXTENSION IF NOT EXISTS pg_trgm  WITH SCHEMA public;
CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA extensions;
-- extension "http" (schema extensions) chỉ dùng 1 lần để nạp dữ liệu phường/xã, không bắt buộc

-- Sắp xếp theo bảng chữ cái tiếng Việt (a ă â b c d đ e ê ...)
CREATE COLLATION IF NOT EXISTS vi_vn (provider = icu, locale = 'vi-VN');

-- ---------------------------------------------------------------- DOMAINS
CREATE DOMAIN d_address AS character varying(255) COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND ((VALUE)::text = btrim((VALUE)::text)) AND ((VALUE)::text <> ''::text)));
CREATE DOMAIN d_code AS character varying(40) CHECK (((VALUE)::text ~ '^[A-Z0-9][A-Z0-9_.-]*$'::text));
CREATE DOMAIN d_email AS character varying(255) CHECK ((((VALUE)::text = lower((VALUE)::text)) AND ((VALUE)::text ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$'::text)));
CREATE DOMAIN d_name AS character varying(200) COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND ((VALUE)::text = btrim((VALUE)::text)) AND ((VALUE)::text <> ''::text)));
CREATE DOMAIN d_note AS character varying(500) COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND ((VALUE)::text = btrim((VALUE)::text)) AND ((VALUE)::text <> ''::text)));
CREATE DOMAIN d_phone AS character varying(15) CHECK (((VALUE)::text ~ '^(\+84|0)[0-9]{9,10}$'::text));
CREATE DOMAIN d_tax_code AS character varying(14) CHECK (((VALUE)::text ~ '^[0-9]{10}(-[0-9]{3})?$'::text));
CREATE DOMAIN d_text AS text COLLATE vi_vn CHECK (((VALUE IS NFC NORMALIZED) AND (btrim(VALUE) <> ''::text)));
CREATE DOMAIN d_username AS character varying(50) CHECK (((VALUE)::text ~ '^[a-z0-9_.]{3,50}$'::text));

CREATE SEQUENCE IF NOT EXISTS flavor_score_rules_rule_id_seq;

-- ---------------------------------------------------------------- BẢNG (82)
CREATE TABLE altitude_bands (
  band_id smallint NOT NULL,
  min_m integer NOT NULL
);
CREATE TABLE audit_logs (
  audit_id bigint GENERATED ALWAYS AS IDENTITY,
  user_id integer,
  action character varying(50) NOT NULL,
  entity_type character varying(50) NOT NULL,
  entity_id bigint,
  detail jsonb,
  created_at timestamp with time zone NOT NULL,
  operator_id integer
);
-- Bảng sao lưu 12/12 (giữ lại để đối chiếu, không dùng trong code)
CREATE TABLE backup_20261212_variant_brew_methods (
  variant_id integer,
  brew_method_id integer,
  note d_note
);
CREATE TABLE brew_method_grind_sizes (
  brew_method_id integer NOT NULL,
  grind_size_id integer NOT NULL,
  is_recommended boolean NOT NULL
);
CREATE TABLE brew_methods (
  brew_method_id integer GENERATED ALWAYS AS IDENTITY,
  method_name d_name NOT NULL,
  coffee_water_ratio character varying(20),
  water_temp_c character varying(20),
  brew_time character varying(30),
  guide d_text,
  ratio_water numeric(4,1),
  is_cold boolean NOT NULL,
  temp_min_c integer,
  temp_max_c integer,
  extract_seconds_min integer,
  extract_seconds_max integer,
  pressure character varying(20),
  filter_type character varying(20),
  cup_body character varying(4),
  cup_clarity character varying(4),
  cup_acidity character varying(4),
  roast_level_ids integer[] NOT NULL
);
CREATE TABLE coffee_species (
  species_id integer GENERATED ALWAYS AS IDENTITY,
  species_name d_name NOT NULL,
  description d_text,
  caffeine_min_pct numeric(3,1),
  caffeine_max_pct numeric(3,1),
  altitude_min_m integer,
  altitude_max_m integer,
  bean_shape character varying(20)
);
CREATE TABLE coffee_varieties (
  variety_id integer GENERATED ALWAYS AS IDENTITY,
  species_id integer NOT NULL,
  variety_name d_name NOT NULL,
  description d_text,
  lineage character varying(20),
  quality_potential character varying(10),
  altitude_min_m integer,
  altitude_max_m integer
);
CREATE TABLE customer_accounts (
  customer_id bigint NOT NULL,
  password_hash character varying(255),
  phone_verified_at timestamp with time zone NOT NULL,
  failed_login_count smallint NOT NULL,
  locked_until timestamp with time zone,
  last_login_at timestamp with time zone,
  password_changed_at timestamp with time zone NOT NULL,
  created_at timestamp with time zone NOT NULL,
  created_by_user_id integer
);
CREATE TABLE customer_consents (
  consent_id bigint GENERATED ALWAYS AS IDENTITY,
  customer_id bigint NOT NULL,
  purpose character varying(20) NOT NULL,
  granted boolean NOT NULL,
  policy_version character varying(20) NOT NULL,
  method character varying(12) NOT NULL,
  ip_address inet,
  user_agent character varying(255),
  created_at timestamp with time zone NOT NULL
);
CREATE TABLE customer_otps (
  otp_id bigint GENERATED ALWAYS AS IDENTITY,
  phone character varying(10) NOT NULL,
  purpose character varying(12) NOT NULL,
  code_hash character(64) NOT NULL,
  channel character varying(10) NOT NULL,
  provider_msg_id character varying(100),
  attempt_count smallint NOT NULL,
  sent_at timestamp with time zone NOT NULL,
  expires_at timestamp with time zone NOT NULL,
  verified_at timestamp with time zone,
  ip_address inet
);
CREATE TABLE customer_tier_history (
  history_id bigint GENERATED ALWAYS AS IDENTITY,
  customer_id bigint NOT NULL,
  from_tier_id smallint,
  to_tier_id smallint,
  spend_12m numeric(14,0) NOT NULL,
  reason character varying(10) NOT NULL,
  changed_by integer,
  note character varying(255),
  created_at timestamp with time zone NOT NULL,
  prev_tier_since timestamp with time zone,
  prev_tier_until timestamp with time zone,
  reverted_at timestamp with time zone
);
CREATE TABLE customers (
  customer_id bigint GENERATED ALWAYS AS IDENTITY,
  phone character varying(10),
  display_name character varying(100),
  email character varying(255),
  birth_date date,
  tier_id smallint,
  tier_since timestamp with time zone,
  tier_until timestamp with time zone,
  status character varying(10) NOT NULL,
  created_at timestamp with time zone NOT NULL,
  updated_at timestamp with time zone NOT NULL,
  anonymized_at timestamp with time zone,
  spend_base numeric(14,0) NOT NULL,
  spend_since timestamp with time zone
);
CREATE TABLE disposal_lines (
  disposal_line_id bigint GENERATED ALWAYS AS IDENTITY,
  disposal_id bigint NOT NULL,
  lot_id bigint NOT NULL,
  quantity integer NOT NULL
);
CREATE TABLE disposal_reasons (
  disposal_reason_id integer GENERATED ALWAYS AS IDENTITY,
  reason_code d_code NOT NULL,
  reason_name d_name NOT NULL,
  counts_as_loss boolean NOT NULL
);
CREATE TABLE disposals (
  disposal_id bigint GENERATED ALWAYS AS IDENTITY,
  created_by integer NOT NULL,
  disposed_at timestamp with time zone NOT NULL,
  disposal_reason_id integer NOT NULL,
  note d_note,
  created_operator_id integer
);
CREATE TABLE email_logs (
  email_log_id bigint GENERATED ALWAYS AS IDENTITY,
  user_id integer,
  to_email d_email NOT NULL,
  template_code d_code NOT NULL,
  provider_message_id character varying(100),
  status character varying(10) NOT NULL,
  error_message character varying(500),
  sent_at timestamp with time zone NOT NULL
);
CREATE TABLE flavor_modifiers (
  factor character varying(10) NOT NULL,
  ref_id integer NOT NULL,
  aroma smallint NOT NULL,
  acidity smallint NOT NULL,
  sweetness smallint NOT NULL,
  bitterness smallint NOT NULL,
  body smallint NOT NULL,
  aftertaste smallint NOT NULL,
  note character varying(200)
);
CREATE TABLE flavor_notes (
  flavor_note_id integer GENERATED ALWAYS AS IDENTITY,
  note_name d_name NOT NULL,
  category character varying(30) NOT NULL
);
CREATE TABLE flavor_score_rules (
  rule_id integer NOT NULL,
  table_code character varying(30) NOT NULL,
  match_code character varying(30),
  min_value numeric(8,2),
  max_value numeric(8,2),
  aroma smallint NOT NULL,
  acidity smallint NOT NULL,
  sweetness smallint NOT NULL,
  bitterness smallint NOT NULL,
  body smallint NOT NULL,
  aftertaste smallint NOT NULL,
  note character varying(200),
  sort_order smallint NOT NULL
);
CREATE TABLE grind_sizes (
  grind_size_id integer GENERATED ALWAYS AS IDENTITY,
  grind_code d_code NOT NULL,
  grind_name d_name NOT NULL,
  is_whole_bean boolean NOT NULL,
  sort_order smallint NOT NULL,
  description d_text
);
CREATE TABLE growing_regions (
  region_id integer GENERATED ALWAYS AS IDENTITY,
  province_id integer NOT NULL,
  region_name d_name NOT NULL,
  altitude_min_m integer,
  altitude_max_m integer,
  soil d_text,
  climate d_text,
  description d_text,
  soil_type character varying(20),
  temp_min_c numeric(4,1),
  temp_max_c numeric(4,1),
  rainfall_mm integer,
  harvest_from_month smallint,
  harvest_to_month smallint,
  main_species_ids integer[] NOT NULL
);
CREATE TABLE holiday_campaigns (
  holiday_id smallint NOT NULL,
  year smallint NOT NULL,
  holiday_date date NOT NULL,
  campaign_id integer
);
CREATE TABLE holidays (
  holiday_id smallint GENERATED ALWAYS AS IDENTITY,
  holiday_code character varying(20) NOT NULL,
  holiday_name character varying(100) NOT NULL,
  calendar character varying(5) NOT NULL,
  month smallint NOT NULL,
  day smallint NOT NULL,
  lead_days smallint NOT NULL,
  duration_days smallint NOT NULL,
  discount_type character varying(10) NOT NULL,
  discount_value numeric(12,2) NOT NULL,
  max_discount numeric(12,0),
  min_order numeric(12,0) NOT NULL,
  auto_issue boolean NOT NULL,
  is_active boolean NOT NULL
);
CREATE TABLE login_histories (
  login_id bigint GENERATED ALWAYS AS IDENTITY,
  user_id integer,
  attempted_username character varying(50),
  is_success boolean NOT NULL,
  ip_address inet,
  user_agent character varying(255),
  logged_in_at timestamp with time zone NOT NULL,
  logged_out_at timestamp with time zone,
  login_method character varying(10) NOT NULL
);
CREATE TABLE lot_price_histories (
  lot_price_id bigint GENERATED ALWAYS AS IDENTITY,
  lot_id bigint NOT NULL,
  sale_price numeric(14,0) NOT NULL,
  changed_at timestamp with time zone NOT NULL,
  changed_by integer,
  note d_note,
  reason character varying(40)
);
CREATE TABLE lots (
  lot_id bigint GENERATED ALWAYS AS IDENTITY,
  purchase_line_id bigint NOT NULL,
  lot_code d_code NOT NULL,
  roast_date date,
  expiry_date date,
  qr_url text,
  qr_public_id text,
  sale_price numeric(14,0),
  weight_g integer,
  split_from_lot_id bigint,
  grind_date date
);
CREATE TABLE membership_tiers (
  tier_id smallint GENERATED ALWAYS AS IDENTITY,
  tier_code character varying(20) NOT NULL,
  tier_name character varying(50) NOT NULL,
  min_spend numeric(14,0) NOT NULL,
  sort_order smallint NOT NULL,
  color_hex character varying(7),
  description character varying(255),
  is_active boolean NOT NULL,
  created_at timestamp with time zone NOT NULL,
  max_discount_percent numeric(5,2),
  max_discount_amount numeric(14,0),
  reset_drop smallint NOT NULL
);
CREATE TABLE notification_reads (
  notification_id bigint NOT NULL,
  user_id integer NOT NULL,
  read_at timestamp with time zone NOT NULL
);
CREATE TABLE notifications (
  notification_id bigint GENERATED ALWAYS AS IDENTITY,
  notification_type character varying(12) NOT NULL,
  lot_id bigint,
  variant_id integer,
  message d_note NOT NULL,
  created_at timestamp with time zone NOT NULL,
  sales_return_id bigint,
  weight_g integer,
  qr_report_id bigint,
  payment_id bigint,
  category character varying(12),
  actor_user_id integer,
  entity_type character varying(30),
  entity_id bigint,
  link_url character varying(300)
);
-- operators: bảng PIN cũ, KHÔNG còn dùng từ 10/12 (mỗi nhân viên 1 tài khoản); giữ vì cột *_operator_id cũ tham chiếu
CREATE TABLE operators (
  operator_id integer GENERATED ALWAYS AS IDENTITY,
  operator_code d_code NOT NULL,
  full_name d_name NOT NULL,
  user_id integer,
  pin_hmac character varying(64),
  pin_set_at timestamp with time zone,
  is_active boolean NOT NULL,
  created_by integer,
  created_at timestamp with time zone NOT NULL,
  deactivated_at timestamp with time zone
);
CREATE TABLE password_reset_tokens (
  token_id bigint GENERATED ALWAYS AS IDENTITY,
  user_id integer NOT NULL,
  token_hash character varying(255) NOT NULL,
  expires_at timestamp with time zone NOT NULL,
  used_at timestamp with time zone,
  created_at timestamp with time zone NOT NULL
);
CREATE TABLE payment_gateway_logs (
  log_id bigint GENERATED ALWAYS AS IDENTITY,
  payment_id bigint,
  source character varying(10) NOT NULL,
  payload jsonb NOT NULL,
  signature_valid boolean NOT NULL,
  received_at timestamp with time zone NOT NULL
);
CREATE TABLE payment_gateway_transactions (
  payment_id bigint NOT NULL,
  txn_ref character varying(50) NOT NULL,
  gateway_txn_no character varying(50),
  bank_code character varying(20),
  response_code character varying(5),
  pay_date timestamp with time zone,
  reference_code character varying(50)
);
CREATE TABLE payment_methods (
  payment_method_id integer GENERATED ALWAYS AS IDENTITY,
  method_code d_code NOT NULL,
  method_name d_name NOT NULL,
  is_online boolean NOT NULL,
  is_active boolean NOT NULL
);
CREATE TABLE payments (
  payment_id bigint GENERATED ALWAYS AS IDENTITY,
  sales_invoice_id bigint NOT NULL,
  payment_method_id integer NOT NULL,
  amount numeric(14,0) NOT NULL,
  status character varying(10) NOT NULL,
  confirmed_by integer,
  created_at timestamp with time zone NOT NULL,
  paid_at timestamp with time zone,
  payment_kind character varying(10) NOT NULL,
  sales_return_id bigint,
  operator_id integer,
  cash_received numeric(14,0),
  change_amount numeric(14,0)
);
CREATE TABLE permissions (
  permission_id integer GENERATED ALWAYS AS IDENTITY,
  permission_code d_code NOT NULL,
  permission_name d_name NOT NULL,
  module character varying(40) NOT NULL
);
CREATE TABLE processing_methods (
  process_id integer GENERATED ALWAYS AS IDENTITY,
  process_name d_name NOT NULL,
  description d_text,
  process_group character varying(20),
  fermentation character varying(20),
  ferment_hours_min integer,
  ferment_hours_max integer,
  mucilage character varying(20),
  drying_days_min integer,
  drying_days_max integer
);
CREATE TABLE product_blend_components (
  product_id integer NOT NULL,
  component_no smallint NOT NULL,
  region_id integer NOT NULL,
  species_id integer,
  variety_id integer,
  process_id integer,
  percent numeric(5,2) NOT NULL,
  note character varying(150)
);
CREATE TABLE product_suppliers (
  product_id integer NOT NULL,
  supplier_id integer NOT NULL,
  created_at timestamp with time zone NOT NULL
);
CREATE TABLE product_variants (
  variant_id integer GENERATED ALWAYS AS IDENTITY,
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
  display_order smallint NOT NULL,
  status character varying(10) NOT NULL,
  created_at timestamp with time zone NOT NULL,
  grind_size_id integer,
  display_name character varying(200)
);
CREATE TABLE products (
  product_id integer GENERATED ALWAYS AS IDENTITY,
  product_code d_code NOT NULL,
  product_name d_name NOT NULL,
  description d_text,
  qr_token character varying(64) NOT NULL,
  status character varying(12) NOT NULL,
  created_at timestamp with time zone NOT NULL,
  species_id integer,
  region_id integer,
  product_type character varying(10) NOT NULL,
  short_code character varying(12)
);
CREATE TABLE provinces (
  province_id integer GENERATED ALWAYS AS IDENTITY,
  province_name d_name NOT NULL,
  former_names character varying(200)
);
CREATE TABLE purchase_invoice_lines (
  purchase_line_id bigint GENERATED ALWAYS AS IDENTITY,
  purchase_invoice_id bigint NOT NULL,
  line_no smallint NOT NULL,
  variant_id integer,
  supplier_item_code character varying(50),
  supplier_item_name d_name,
  quantity integer NOT NULL,
  unit_cost numeric(14,0) NOT NULL,
  unit character varying(20),
  discount_amount numeric(14,0) NOT NULL,
  line_total numeric(14,0) GENERATED ALWAYS AS ((((quantity)::numeric * unit_cost) - discount_amount)) STORED,
  net_unit_cost numeric(14,0) GENERATED ALWAYS AS (round(((((quantity)::numeric * unit_cost) - discount_amount) / (quantity)::numeric), 0)) STORED,
  receive_note character varying(300),
  receive_issue boolean NOT NULL
);
CREATE TABLE purchase_invoices (
  purchase_invoice_id bigint GENERATED ALWAYS AS IDENTITY,
  supplier_id integer NOT NULL,
  invoice_no character varying(50) NOT NULL,
  lookup_code character varying(50),
  invoice_date date NOT NULL,
  input_method character varying(10) NOT NULL,
  status character varying(10) NOT NULL,
  created_by integer NOT NULL,
  created_at timestamp with time zone NOT NULL,
  confirmed_at timestamp with time zone,
  invoice_image_url text,
  invoice_image_public_id text,
  invoice_image_sha256 character(64),
  paper_total numeric(14,0),
  seller_name character varying(100),
  seller_phone character varying(20),
  note character varying(500)
);
CREATE TABLE qr_invalid_reports (
  report_id bigint GENERATED ALWAYS AS IDENTITY,
  scanned_token character varying(64) NOT NULL,
  product_id integer,
  reason character varying(12) NOT NULL,
  note d_note,
  ip_address inet,
  reported_at timestamp with time zone NOT NULL,
  status character varying(10) NOT NULL,
  resolved_by integer,
  resolved_at timestamp with time zone,
  reported_by integer
);
CREATE TABLE refund_proofs (
  payment_id bigint NOT NULL,
  receiver_name character varying(100) NOT NULL,
  receiver_phone character varying(15) NOT NULL,
  receiver_note character varying(300),
  bank_name character varying(100),
  account_last4 character varying(4),
  account_holder character varying(100),
  bank_txn_ref character varying(60),
  image_url text,
  image_public_id text,
  image_sha256 character(64),
  note character varying(500),
  is_auto boolean NOT NULL,
  created_by integer,
  created_operator_id integer,
  created_at timestamp with time zone NOT NULL
);
CREATE TABLE roast_levels (
  roast_level_id integer GENERATED ALWAYS AS IDENTITY,
  roast_name d_name NOT NULL,
  sort_order smallint NOT NULL,
  description d_text,
  end_temp_min_c integer,
  end_temp_max_c integer
);
CREATE TABLE role_permissions (
  role_id integer NOT NULL,
  permission_id integer NOT NULL
);
CREATE TABLE roles (
  role_id integer GENERATED ALWAYS AS IDENTITY,
  role_code d_code NOT NULL,
  role_name d_name NOT NULL,
  description d_text
);
CREATE TABLE sales_invoice_lines (
  sales_line_id bigint GENERATED ALWAYS AS IDENTITY,
  sales_invoice_id bigint NOT NULL,
  variant_id integer NOT NULL,
  quantity integer NOT NULL,
  unit_price numeric(14,0) NOT NULL,
  weight_g integer,
  markdown_pct smallint,
  counter_grind_size_id integer
);
CREATE TABLE sales_invoices (
  sales_invoice_id bigint GENERATED ALWAYS AS IDENTITY,
  invoice_no d_code NOT NULL,
  created_by integer NOT NULL,
  created_at timestamp with time zone NOT NULL,
  order_status character varying(16) NOT NULL,
  cancelled_by integer,
  cancelled_at timestamp with time zone,
  cancel_reason d_note,
  is_restocked boolean,
  confirmed_at timestamp with time zone,
  created_operator_id integer,
  confirmed_operator_id integer,
  cancelled_operator_id integer,
  print_count smallint NOT NULL,
  payment_status character varying(16) NOT NULL,
  return_status character varying(8) NOT NULL,
  refund_status character varying(8) NOT NULL,
  has_exchange boolean NOT NULL,
  has_return boolean NOT NULL,
  has_defect boolean NOT NULL,
  has_rejected_return boolean NOT NULL,
  status character varying(16) GENERATED ALWAYS AS (
CASE order_status
    WHEN 'DRAFT'::text THEN 'PENDING'::text
    WHEN 'COMPLETED'::text THEN 'PAID'::text
    ELSE 'CANCELLED'::text
END) STORED,
  last_activity_at timestamp with time zone NOT NULL,
  customer_id bigint,
  customer_linked_at timestamp with time zone,
  customer_link_method character varying(8),
  claim_token_hash character(64),
  claim_expires_at timestamp with time zone,
  discount_amount numeric(14,0) NOT NULL,
  discount_reclaim numeric(14,0) NOT NULL,
  reserved_until timestamp with time zone,
  reserve_name character varying(100),
  reserve_phone character varying(15),
  reserve_note character varying(500),
  reserve_source character varying(10)
);
CREATE TABLE sales_line_allocations (
  allocation_id bigint GENERATED ALWAYS AS IDENTITY,
  sales_line_id bigint NOT NULL,
  lot_id bigint NOT NULL,
  quantity integer NOT NULL,
  scanned_qty integer NOT NULL
);
CREATE TABLE sales_return_images (
  image_id bigint GENERATED ALWAYS AS IDENTITY,
  sales_return_id bigint NOT NULL,
  image_url character varying(500) NOT NULL,
  public_id character varying(255) NOT NULL,
  captured_at timestamp with time zone NOT NULL,
  return_line_id bigint,
  bag_no smallint,
  criterion_key character varying(30)
);
CREATE TABLE sales_return_lines (
  return_line_id bigint GENERATED ALWAYS AS IDENTITY,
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
  checklist jsonb,
  resolve_note d_note,
  discount_share numeric(14,0) NOT NULL
);
CREATE TABLE sales_returns (
  sales_return_id bigint GENERATED ALWAYS AS IDENTITY,
  return_no d_code NOT NULL,
  sales_invoice_id bigint NOT NULL,
  channel character varying(12) NOT NULL,
  request_type character varying(10) NOT NULL,
  status character varying(10) NOT NULL,
  reason d_note NOT NULL,
  checklist jsonb,
  new_invoice_id bigint,
  created_by integer NOT NULL,
  created_at timestamp with time zone NOT NULL,
  reviewed_by integer,
  reviewed_at timestamp with time zone,
  review_note d_note,
  created_operator_id integer,
  reviewed_operator_id integer,
  reason_code character varying(20),
  refund_pref character varying(20),
  pickup_status character varying(20),
  pickup_at timestamp with time zone,
  pickup_by integer,
  pickup_operator_id integer,
  pickup_note character varying(500),
  abandoned_at timestamp with time zone,
  customer_id bigint,
  voucher_clawback numeric(14,0) NOT NULL,
  voucher_action character varying(10) NOT NULL
);
CREATE TABLE stock_count_lines (
  count_line_id bigint GENERATED ALWAYS AS IDENTITY,
  stock_count_id bigint NOT NULL,
  lot_id bigint NOT NULL,
  system_qty integer NOT NULL,
  counted_qty integer NOT NULL,
  note d_note
);
CREATE TABLE stock_counts (
  stock_count_id bigint GENERATED ALWAYS AS IDENTITY,
  count_type character varying(12) NOT NULL,
  status character varying(10) NOT NULL,
  created_by integer NOT NULL,
  created_at timestamp with time zone NOT NULL,
  reviewed_by integer,
  reviewed_at timestamp with time zone,
  note d_note,
  created_operator_id integer,
  reviewed_operator_id integer
);
CREATE TABLE stock_movements (
  movement_id bigint GENERATED ALWAYS AS IDENTITY,
  lot_id bigint NOT NULL,
  movement_type character varying(16) NOT NULL,
  quantity_change integer NOT NULL,
  sales_invoice_id bigint,
  disposal_id bigint,
  stock_count_id bigint,
  performed_by integer,
  occurred_at timestamp with time zone NOT NULL,
  sales_return_id bigint,
  operator_id integer,
  supplier_return_id bigint
);
CREATE TABLE supplier_grind_sizes (
  supplier_id integer NOT NULL,
  grind_size_id integer NOT NULL
);
CREATE TABLE supplier_item_mappings (
  mapping_id integer GENERATED ALWAYS AS IDENTITY,
  supplier_id integer NOT NULL,
  supplier_item_code character varying(50) NOT NULL,
  variant_id integer NOT NULL
);
CREATE TABLE supplier_processes (
  supplier_id integer NOT NULL,
  process_id integer NOT NULL
);
CREATE TABLE supplier_regions (
  supplier_id integer NOT NULL,
  region_id integer NOT NULL
);
CREATE TABLE supplier_return_lines (
  supplier_return_line_id bigint GENERATED ALWAYS AS IDENTITY,
  supplier_return_id bigint NOT NULL,
  lot_id bigint NOT NULL,
  quantity integer NOT NULL,
  unit_cost numeric(14,0) NOT NULL,
  return_line_id bigint
);
CREATE TABLE supplier_returns (
  supplier_return_id bigint GENERATED ALWAYS AS IDENTITY,
  return_no d_code NOT NULL,
  supplier_id integer NOT NULL,
  reason d_note NOT NULL,
  settlement character varying(10) NOT NULL,
  settled_by integer,
  settled_at timestamp with time zone,
  created_by integer NOT NULL,
  created_at timestamp with time zone NOT NULL
);
CREATE TABLE supplier_roast_levels (
  supplier_id integer NOT NULL,
  roast_level_id integer NOT NULL
);
CREATE TABLE supplier_species (
  supplier_id integer NOT NULL,
  species_id integer NOT NULL
);
CREATE TABLE supplier_varieties (
  supplier_id integer NOT NULL,
  variety_id integer NOT NULL
);
CREATE TABLE suppliers (
  supplier_id integer GENERATED ALWAYS AS IDENTITY,
  supplier_code d_code NOT NULL,
  supplier_name d_name NOT NULL,
  tax_code d_tax_code,
  address d_address,
  phone d_phone,
  email d_email,
  status character varying(10) NOT NULL,
  supplies_whole_bean boolean NOT NULL,
  supplies_ground boolean NOT NULL,
  supplier_type character varying(12) NOT NULL,
  province_id integer,
  ward_code character varying(5),
  street_address character varying(200)
);
CREATE TABLE system_settings (
  setting_key character varying(60) NOT NULL,
  setting_value text NOT NULL,
  description d_text,
  updated_by integer,
  updated_at timestamp with time zone NOT NULL
);
CREATE TABLE tier_rewards (
  tier_reward_id integer GENERATED ALWAYS AS IDENTITY,
  tier_id smallint NOT NULL,
  campaign_id integer NOT NULL,
  quantity smallint NOT NULL,
  is_active boolean NOT NULL
);
CREATE TABLE users (
  user_id integer GENERATED ALWAYS AS IDENTITY,
  role_id integer NOT NULL,
  username d_username NOT NULL,
  password_hash character varying(255) NOT NULL,
  full_name d_name NOT NULL,
  email d_email,
  phone d_phone,
  status character varying(10) NOT NULL,
  created_at timestamp with time zone NOT NULL,
  last_login_at timestamp with time zone,
  pin_hash character varying(255),
  pin_set_at timestamp with time zone,
  pin_failed_count smallint NOT NULL
);
-- variant_blend_components: bỏ dùng từ 13/12 (thay bằng product_blend_components)
CREATE TABLE variant_blend_components (
  variant_id integer NOT NULL,
  component_no smallint NOT NULL,
  species_id integer,
  region_id integer,
  variety_id integer,
  process_id integer,
  percent numeric(5,2) NOT NULL,
  note character varying(150)
);
CREATE TABLE variant_brew_methods (
  variant_id integer NOT NULL,
  brew_method_id integer NOT NULL,
  note d_note
);
CREATE TABLE variant_flavor_notes (
  variant_id integer NOT NULL,
  flavor_note_id integer NOT NULL
);
CREATE TABLE variant_images (
  image_id integer GENERATED ALWAYS AS IDENTITY,
  variant_id integer NOT NULL,
  image_url character varying(500) NOT NULL,
  sort_order smallint NOT NULL,
  public_id character varying(255) NOT NULL
);
CREATE TABLE variant_weight_min_stock (
  variant_id integer NOT NULL,
  weight_g integer NOT NULL,
  min_stock_level integer NOT NULL
);
CREATE TABLE voucher_campaign_targets (
  target_id integer GENERATED ALWAYS AS IDENTITY,
  campaign_id integer NOT NULL,
  product_id integer,
  variant_id integer
);
CREATE TABLE voucher_campaigns (
  campaign_id integer GENERATED ALWAYS AS IDENTITY,
  campaign_code character varying(30) NOT NULL,
  campaign_name character varying(150) NOT NULL,
  code_type character varying(10) NOT NULL,
  source character varying(12) NOT NULL,
  discount_type character varying(10) NOT NULL,
  discount_value numeric(14,2),
  max_discount numeric(14,0),
  gift_variant_id integer,
  gift_quantity smallint,
  min_order numeric(14,0) NOT NULL,
  scope character varying(10) NOT NULL,
  starts_at timestamp with time zone NOT NULL,
  ends_at timestamp with time zone NOT NULL,
  valid_days_after_issue smallint,
  total_limit integer,
  per_customer_limit integer,
  requires_member boolean NOT NULL,
  promo_notice_no character varying(50),
  promo_notice_date date,
  status character varying(10) NOT NULL,
  created_by integer NOT NULL,
  created_at timestamp with time zone NOT NULL,
  updated_at timestamp with time zone NOT NULL
);
CREATE TABLE voucher_line_allocations (
  redemption_id bigint NOT NULL,
  sales_line_id bigint NOT NULL,
  quantity integer NOT NULL,
  amount numeric(14,0) NOT NULL
);
CREATE TABLE voucher_redemptions (
  redemption_id bigint GENERATED ALWAYS AS IDENTITY,
  voucher_id bigint NOT NULL,
  sales_invoice_id bigint NOT NULL,
  customer_id bigint,
  basis_amount numeric(14,0) NOT NULL,
  discount_amount numeric(14,0) NOT NULL,
  status character varying(10) NOT NULL,
  note character varying(255),
  operator_id integer,
  created_at timestamp with time zone NOT NULL,
  updated_at timestamp with time zone NOT NULL
);
CREATE TABLE vouchers (
  voucher_id bigint GENERATED ALWAYS AS IDENTITY,
  campaign_id integer NOT NULL,
  code character varying(20) NOT NULL,
  customer_id bigint,
  status character varying(10) NOT NULL,
  valid_from timestamp with time zone NOT NULL,
  valid_until timestamp with time zone NOT NULL,
  issue_reason character varying(12) NOT NULL,
  tier_history_id bigint,
  issued_by integer,
  issued_at timestamp with time zone NOT NULL,
  revoked_at timestamp with time zone,
  revoke_note character varying(255)
);
CREATE TABLE wards (
  ward_code character varying(5) NOT NULL,
  province_id integer NOT NULL,
  ward_name character varying(120) NOT NULL,
  ward_type character varying(10) NOT NULL
);

-- ---------------------------------------------------------------- HÀM (77)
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
      AND si.order_status = 'DRAFT'
      AND si.sales_invoice_id IS DISTINCT FROM p_except_invoice
      AND (si.reserved_until > now()
           OR si.created_at > now() - make_interval(mins => COALESCE(
                (SELECT setting_value::INT FROM system_settings WHERE setting_key = 'inventory.reserve_minutes'), 30)))
$function$
;

CREATE OR REPLACE FUNCTION public.f_search_key(t text)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE PARALLEL SAFE STRICT
 SET search_path TO 'public', 'pg_temp'
AS $function$ SELECT lower(public.unaccent('public.unaccent'::regdictionary, normalize(t, NFC))) $function$
;

CREATE OR REPLACE FUNCTION public.fn_altitude_warning(p_variety_id integer, p_region_id integer)
 RETURNS text
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
WITH x AS (
    SELECT v.variety_name, s.species_name,
           COALESCE(v.altitude_min_m, s.altitude_min_m) AS lo, COALESCE(v.altitude_max_m, s.altitude_max_m) AS hi,
           gr.region_name,
           (COALESCE(gr.altitude_min_m, gr.altitude_max_m) + COALESCE(gr.altitude_max_m, gr.altitude_min_m)) / 2 AS alt
    FROM coffee_varieties v JOIN coffee_species s ON s.species_id = v.species_id, growing_regions gr
    WHERE v.variety_id = p_variety_id AND gr.region_id = p_region_id
)
SELECT CASE WHEN alt IS NULL OR (lo IS NULL AND hi IS NULL) THEN NULL
            WHEN alt < COALESCE(lo, 0) OR alt > COALESCE(hi, 9000)
            THEN variety_name || ' (' || species_name || ') hợp độ cao ' || fn_fmt_range(lo, hi, ' m')
                 || ', vùng ' || region_name || ' khoảng ' || alt || ' m. Kiểm tra lại giống hoặc vùng trồng.' END
FROM x
$function$
;

CREATE OR REPLACE FUNCTION public.fn_calc_invoice_status(p_id bigint)
 RETURNS TABLE(payment_status text, return_status text, refund_status text, has_exchange boolean, has_return boolean, has_defect boolean, has_rejected_return boolean)
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
WITH g AS (SELECT COALESCE(SUM(quantity * unit_price), 0) AS gross, COALESCE(SUM(quantity), 0) AS qty
           FROM sales_invoice_lines WHERE sales_invoice_id = p_id),
     t AS (SELECT g.gross - si.discount_amount + si.discount_reclaim AS total, g.qty
           FROM g, sales_invoices si WHERE si.sales_invoice_id = p_id),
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
SELECT CASE WHEN p.paid = 0 AND t.total > 0 THEN 'UNPAID'
            WHEN p.paid < t.total THEN 'PARTIALLY_PAID'
            WHEN p.paid = t.total THEN 'PAID' ELSE 'OVERPAID' END,
       CASE WHEN r.rqty = 0 THEN 'NONE' WHEN r.rqty < t.qty THEN 'PARTIAL' ELSE 'FULL' END,
       CASE WHEN p.refunded = 0 THEN 'NONE' WHEN p.refunded < p.paid THEN 'PARTIAL' ELSE 'FULL' END,
       r.ex, r.rt, r.df, r.rj
FROM t, p, r
$function$
;

CREATE OR REPLACE FUNCTION public.fn_current_operator()
 RETURNS integer
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$ SELECT NULLIF(current_setting('app.operator_id', true), '')::int $function$
;

CREATE OR REPLACE FUNCTION public.fn_current_user()
 RETURNS integer
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$ SELECT NULLIF(current_setting('app.user_id', true), '')::int $function$
;

CREATE OR REPLACE FUNCTION public.fn_customer_benefit_order(p_customer bigint)
 RETURNS integer
 LANGUAGE sql
 STABLE
AS $function$
  WITH cfg AS (
    SELECT now() - make_interval(days => COALESCE((SELECT NULLIF(setting_value, '')::int FROM system_settings
                                                    WHERE setting_key = 'tier.reward_delay_days'), 7)) AS at
  ), cust AS (
    SELECT c.customer_id, c.tier_since, t.sort_order AS cur
    FROM customers c JOIN membership_tiers t ON t.tier_id = c.tier_id
    WHERE c.customer_id = p_customer AND c.status = 'ACTIVE'
  )
  SELECT (CASE WHEN cust.tier_since <= cfg.at THEN cust.cur
               ELSE LEAST(cust.cur, COALESCE(
                      (SELECT t2.sort_order FROM customer_tier_history h JOIN membership_tiers t2 ON t2.tier_id = h.to_tier_id
                       WHERE h.customer_id = cust.customer_id AND h.reverted_at IS NULL AND h.created_at <= cfg.at
                       ORDER BY h.created_at DESC, h.history_id DESC LIMIT 1),
                      (SELECT MIN(sort_order) FROM membership_tiers WHERE is_active))) END)::int
  FROM cust, cfg
$function$
;

CREATE OR REPLACE FUNCTION public.fn_default_min_stock(p_weight integer)
 RETURNS integer
 LANGUAGE sql
 IMMUTABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT CASE WHEN p_weight <= 100 THEN 10 WHEN p_weight <= 250 THEN 6 WHEN p_weight <= 500 THEN 4 ELSE 3 END
$function$
;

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
$function$
;

CREATE OR REPLACE FUNCTION public.fn_flavor_breakdown(p_species_id integer, p_variety_id integer, p_region_id integer, p_process_id integer, p_roast_level_id integer)
 RETURNS TABLE(ord integer, factor text, ref_id integer, name text, declared boolean, aroma integer, acidity integer, sweetness integer, bitterness integer, body integer, aftertaste integer, note text)
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
WITH sp AS (
    SELECT COALESCE(p_species_id, (SELECT species_id FROM coffee_varieties WHERE variety_id = p_variety_id)) AS species_id
), reg AS (
    SELECT gr.region_id, gr.region_name,
           CASE WHEN gr.altitude_min_m IS NULL AND gr.altitude_max_m IS NULL THEN NULL
                ELSE (COALESCE(gr.altitude_min_m, gr.altitude_max_m) + COALESCE(gr.altitude_max_m, gr.altitude_min_m)) / 2 END AS alt
    FROM growing_regions gr WHERE gr.region_id = p_region_id
), band AS (
    SELECT b.band_id, b.min_m, reg.alt,
           (SELECT min(b2.min_m) FROM altitude_bands b2 WHERE b2.min_m > b.min_m) AS next_m
    FROM reg JOIN altitude_bands b ON b.min_m = (SELECT max(min_m) FROM altitude_bands WHERE min_m <= reg.alt)
), items AS (
    SELECT 1 AS ord, 'SPECIES' AS factor, s.species_id AS ref_id, s.species_name::text AS name
      FROM sp JOIN coffee_species s ON s.species_id = sp.species_id
    UNION ALL
    SELECT 2, 'VARIETY', v.variety_id, v.variety_name::text FROM coffee_varieties v WHERE v.variety_id = p_variety_id
    UNION ALL
    SELECT 3, 'ALTITUDE', band.band_id::int,
           'Độ cao ' || band.alt || ' m (bậc ' || band.min_m || COALESCE('–' || (band.next_m - 1), '+') || ' m)' FROM band
    UNION ALL
    SELECT 4, 'REGION', reg.region_id, reg.region_name::text FROM reg
    UNION ALL
    SELECT 5, 'PROCESS', p.process_id, p.process_name::text FROM processing_methods p WHERE p.process_id = p_process_id
    UNION ALL
    SELECT 6, 'ROAST', r.roast_level_id, r.roast_name::text FROM roast_levels r WHERE r.roast_level_id = p_roast_level_id
)
SELECT i.ord, i.factor, i.ref_id, i.name, m.factor IS NOT NULL,
       COALESCE(m.aroma, 0), COALESCE(m.acidity, 0), COALESCE(m.sweetness, 0),
       COALESCE(m.bitterness, 0), COALESCE(m.body, 0), COALESCE(m.aftertaste, 0),
       COALESCE(m.note, CASE WHEN i.factor = 'REGION' THEN 'Không có điều chỉnh riêng' ELSE 'Chưa khai báo ảnh hưởng' END)
FROM items i
LEFT JOIN flavor_modifiers m ON m.factor = i.factor AND m.ref_id = i.ref_id
-- vùng không có điều chỉnh riêng thì bỏ dòng cho gọn
WHERE NOT (i.factor = 'REGION' AND m.factor IS NULL)
ORDER BY i.ord
$function$
;

CREATE OR REPLACE FUNCTION public.fn_flavor_estimate(p_variant_id integer)
 RETURNS TABLE(aroma integer, acidity integer, sweetness integer, bitterness integer, body integer, aftertaste integer, detail text)
 LANGUAGE plpgsql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
  IF EXISTS (SELECT 1 FROM product_variants pv JOIN products p ON p.product_id = pv.product_id
             WHERE pv.variant_id = p_variant_id AND p.product_type = 'BLEND') THEN
    RETURN QUERY
    WITH c AS (
      SELECT b.component_no, b.percent, gr.region_name,
             COALESCE(SUM(x.aroma), 0) AS d1, COALESCE(SUM(x.acidity), 0) AS d2, COALESCE(SUM(x.sweetness), 0) AS d3,
             COALESCE(SUM(x.bitterness), 0) AS d4, COALESCE(SUM(x.body), 0) AS d5, COALESCE(SUM(x.aftertaste), 0) AS d6
      FROM product_variants pv
      JOIN product_blend_components b ON b.product_id = pv.product_id
      LEFT JOIN growing_regions gr ON gr.region_id = b.region_id
      LEFT JOIN LATERAL fn_flavor_breakdown(b.species_id, b.variety_id, b.region_id, b.process_id, pv.roast_level_id) x ON true
      WHERE pv.variant_id = p_variant_id
      GROUP BY b.component_no, b.percent, gr.region_name)
    SELECT LEAST(10, GREATEST(1, round(5 + SUM(c.d1 * c.percent) / NULLIF(SUM(c.percent), 0))))::int,
           LEAST(10, GREATEST(1, round(5 + SUM(c.d2 * c.percent) / NULLIF(SUM(c.percent), 0))))::int,
           LEAST(10, GREATEST(1, round(5 + SUM(c.d3 * c.percent) / NULLIF(SUM(c.percent), 0))))::int,
           LEAST(10, GREATEST(1, round(5 + SUM(c.d4 * c.percent) / NULLIF(SUM(c.percent), 0))))::int,
           LEAST(10, GREATEST(1, round(5 + SUM(c.d5 * c.percent) / NULLIF(SUM(c.percent), 0))))::int,
           LEAST(10, GREATEST(1, round(5 + SUM(c.d6 * c.percent) / NULLIF(SUM(c.percent), 0))))::int,
           'Blend, trung bình theo tỉ lệ: '
             || string_agg(c.region_name || ' ' || trim_scale(c.percent) || '%', ', ' ORDER BY c.component_no)
    FROM c;
  ELSE
    RETURN QUERY
    SELECT LEAST(10, GREATEST(1, 5 + COALESCE(SUM(b.aroma), 0)))::int,
           LEAST(10, GREATEST(1, 5 + COALESCE(SUM(b.acidity), 0)))::int,
           LEAST(10, GREATEST(1, 5 + COALESCE(SUM(b.sweetness), 0)))::int,
           LEAST(10, GREATEST(1, 5 + COALESCE(SUM(b.bitterness), 0)))::int,
           LEAST(10, GREATEST(1, 5 + COALESCE(SUM(b.body), 0)))::int,
           LEAST(10, GREATEST(1, 5 + COALESCE(SUM(b.aftertaste), 0)))::int,
           string_agg(b.name || ': ' || b.note, ' · ' ORDER BY b.ord)
    FROM product_variants pv
    LEFT JOIN LATERAL fn_flavor_breakdown(NULL, pv.variety_id, pv.region_id, pv.process_id, pv.roast_level_id) b ON true
    WHERE pv.variant_id = p_variant_id;
  END IF;
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_fmt_duration(s1 integer, s2 integer)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE
AS $function$
    SELECT CASE WHEN s1 IS NULL AND s2 IS NULL THEN NULL
                WHEN GREATEST(COALESCE(s1, 0), COALESCE(s2, 0)) < 120
                    THEN fn_fmt_range(s1, s2, ' giây')
                WHEN GREATEST(COALESCE(s1, 0), COALESCE(s2, 0)) < 7200
                    THEN fn_fmt_range(round(s1 / 60.0, 1), round(s2 / 60.0, 1), ' phút')
                ELSE fn_fmt_range(round(s1 / 3600.0, 1), round(s2 / 3600.0, 1), ' giờ') END
$function$
;

CREATE OR REPLACE FUNCTION public.fn_fmt_range(a numeric, b numeric, unit text)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE
AS $function$
    SELECT CASE WHEN a IS NULL AND b IS NULL THEN NULL
                WHEN a IS NULL OR b IS NULL OR a = b THEN replace(trim_scale(COALESCE(a, b))::text, '.', ',') || unit
                ELSE replace(trim_scale(a)::text, '.', ',') || '–' || replace(trim_scale(b)::text, '.', ',') || unit END
$function$
;

CREATE OR REPLACE FUNCTION public.fn_fresh_days(p_key text, p_default integer)
 RETURNS integer
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT COALESCE((SELECT NULLIF(setting_value, '')::int FROM system_settings WHERE setting_key = p_key), p_default)
$function$
;

CREATE OR REPLACE FUNCTION public.fn_lot_markdown_pct(p_lot_id bigint)
 RETURNS integer
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT CASE WHEN EXISTS (SELECT 1 FROM v_lot_freshness f WHERE f.lot_id = p_lot_id AND f.freshness = 'FADING')
              THEN NULLIF(LEAST(90, GREATEST(0, fn_fresh_days('fresh.fading_discount_pct', 0))), 0) END
$function$
;

CREATE OR REPLACE FUNCTION public.fn_lot_sell_price(p_lot_id bigint)
 RETURNS numeric
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT CASE WHEN fn_lot_markdown_pct(lo.lot_id) IS NULL THEN lo.sale_price
              ELSE floor(lo.sale_price * (100 - fn_lot_markdown_pct(lo.lot_id)) / 100 / 1000) * 1000 END
  FROM lots lo WHERE lo.lot_id = p_lot_id
$function$
;

CREATE OR REPLACE FUNCTION public.fn_lot_stale(p_lot_id bigint)
 RETURNS boolean
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT EXISTS (SELECT 1 FROM v_lot_freshness f WHERE f.lot_id = p_lot_id AND f.freshness = 'STALE')
$function$
;

CREATE OR REPLACE FUNCTION public.fn_make_short_code(p_code text, p_product_id integer)
 RETURNS text
 LANGUAGE plpgsql
AS $function$
DECLARE
  parts text[];
  rest text := '';
  cand text;
  i int;
BEGIN
  parts := array_remove(regexp_split_to_array(upper(coalesce(p_code, 'SP')), '[^A-Z0-9]+'), '');
  IF parts IS NULL OR cardinality(parts) = 0 THEN parts := ARRAY['SP']; END IF;
  FOR i IN 2 .. cardinality(parts) LOOP rest := rest || left(parts[i], 1); END LOOP;
  FOR i IN 1 .. length(parts[1]) LOOP
    cand := left(left(parts[1], i) || rest, 10);
    IF NOT EXISTS (SELECT 1 FROM products WHERE short_code = cand
                   AND product_id IS DISTINCT FROM p_product_id) THEN
      RETURN cand;
    END IF;
  END LOOP;
  FOR i IN 2 .. 99 LOOP
    cand := left(left(parts[1], 1) || rest, 8) || i;
    IF NOT EXISTS (SELECT 1 FROM products WHERE short_code = cand
                   AND product_id IS DISTINCT FROM p_product_id) THEN
      RETURN cand;
    END IF;
  END LOOP;
  RAISE EXCEPTION 'Không tạo được mã ngắn cho sản phẩm %', p_code;
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_next_variant_code(p_product_id integer)
 RETURNS text
 LANGUAGE plpgsql
AS $function$
DECLARE
  sc text; n int;
BEGIN
  SELECT short_code INTO sc FROM products WHERE product_id = p_product_id;
  IF sc IS NULL THEN sc := 'SP'; END IF;
  SELECT COALESCE(max(substring(variant_code FROM '^' || sc || '-(\d+)$')::int), 0) + 1 INTO n
  FROM product_variants WHERE variant_code ~ ('^' || sc || '-\d+$');
  RETURN sc || '-' || lpad(n::text, 2, '0');
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_notify_activity(p_category text, p_entity_type text, p_entity_id bigint, p_message text, p_link text, p_actor integer DEFAULT NULL::integer)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    INSERT INTO notifications (notification_type, category, entity_type, entity_id, actor_user_id, message, link_url)
    VALUES ('ACTIVITY', p_category, p_entity_type, p_entity_id,
            COALESCE(p_actor, fn_notify_actor()), left(COALESCE(p_message, ''), 500), p_link);
EXCEPTION WHEN OTHERS THEN
    RAISE WARNING 'fn_notify_activity (%): %', p_category, SQLERRM;
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_notify_actor()
 RETURNS integer
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$ SELECT NULLIF(current_setting('app.user_id', true), '')::int $function$
;

CREATE OR REPLACE FUNCTION public.fn_notify_col_label(p text)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE
AS $function$ SELECT CASE
    WHEN p IN ('product_name', 'variant_name', 'supplier_name', 'campaign_name', 'tier_name', 'role_name',
               'method_name', 'species_name', 'variety_name', 'region_name', 'grind_name', 'roast_name',
               'process_name', 'note_name', 'reason_name') THEN 'tên'
    WHEN p IN ('product_code', 'variant_code', 'supplier_code', 'campaign_code', 'tier_code', 'role_code',
               'method_code', 'grind_code', 'reason_code', 'lot_code', 'invoice_no') THEN 'mã'
    WHEN p IN ('description', 'guide') THEN 'mô tả'
    WHEN p LIKE '%\_score' THEN 'điểm hương vị'
    WHEN p IN ('display_order', 'sort_order') THEN 'thứ tự'
    WHEN p = 'weight_g' THEN 'khối lượng'
    WHEN p = 'min_stock_level' THEN 'tồn tối thiểu'
    WHEN p = 'roast_level_id' THEN 'mức rang'
    WHEN p = 'process_id' THEN 'sơ chế'
    WHEN p IN ('region_id', 'province_id') THEN 'vùng trồng'
    WHEN p = 'variety_id' THEN 'giống'
    WHEN p = 'species_id' THEN 'loài'
    WHEN p = 'grind_size_id' THEN 'cỡ xay'
    WHEN p = 'product_id' THEN 'sản phẩm'
    WHEN p = 'tax_code' THEN 'mã số thuế'
    WHEN p = 'address' THEN 'địa chỉ'
    WHEN p = 'phone' THEN 'SĐT'
    WHEN p = 'email' THEN 'email'
    WHEN p IN ('full_name', 'display_name') THEN 'họ tên'
    WHEN p = 'username' THEN 'tên đăng nhập'
    WHEN p = 'birth_date' THEN 'ngày sinh'
    WHEN p = 'expiry_date' THEN 'hạn sử dụng'
    WHEN p = 'roast_date' THEN 'ngày rang'
    WHEN p IN ('supplies_whole_bean', 'supplies_ground') THEN 'loại hàng cung cấp'
    WHEN p IN ('discount_type', 'discount_value', 'max_discount') THEN 'mức giảm'
    WHEN p IN ('starts_at', 'ends_at', 'valid_days_after_issue') THEN 'thời gian áp dụng'
    WHEN p IN ('total_limit', 'per_customer_limit') THEN 'giới hạn số lượng'
    WHEN p = 'min_order' THEN 'đơn tối thiểu'
    WHEN p IN ('gift_variant_id', 'gift_quantity') THEN 'quà tặng'
    WHEN p = 'min_spend' THEN 'mức chi tiêu'
    WHEN p IN ('is_active', 'status') THEN 'trạng thái'
    WHEN p = 'counts_as_loss' THEN 'tính hao hụt'
    WHEN p = 'is_online' THEN 'thanh toán online'
    ELSE p END $function$
;

CREATE OR REPLACE FUNCTION public.fn_notify_money(p numeric)
 RETURNS text
 LANGUAGE sql
 IMMUTABLE
AS $function$ SELECT replace(to_char(COALESCE(p, 0), 'FM999,999,999,990'), ',', '.') || 'đ' $function$
;

CREATE OR REPLACE FUNCTION public.fn_recalc_invoice_status(p_id bigint)
 RETURNS void
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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

CREATE OR REPLACE FUNCTION public.fn_return_root_at(p_invoice_id bigint)
 RETURNS timestamp with time zone
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  WITH RECURSIVE up AS (
    SELECT si.sales_invoice_id, COALESCE(si.confirmed_at, si.created_at) AS root_at, 0 AS depth
    FROM sales_invoices si WHERE si.sales_invoice_id = p_invoice_id
    UNION ALL
    SELECT p.sales_invoice_id, COALESCE(p.confirmed_at, p.created_at), up.depth + 1
    FROM up
    JOIN sales_returns r  ON r.new_invoice_id = up.sales_invoice_id
    JOIN sales_invoices p ON p.sales_invoice_id = r.sales_invoice_id
    WHERE up.depth < 20
  )
  SELECT root_at FROM up ORDER BY depth DESC LIMIT 1
$function$
;

CREATE OR REPLACE FUNCTION public.fn_sell_cutoff()
 RETURNS date
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
  SELECT (now() AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
       + COALESCE((SELECT setting_value::int FROM system_settings WHERE setting_key = 'inventory.dispose_before_days'), 3)
$function$
;

CREATE OR REPLACE FUNCTION public.fn_supplier_complete(p_supplier_id integer)
 RETURNS boolean
 LANGUAGE sql
 STABLE
AS $function$
  SELECT COALESCE((SELECT cardinality(missing) = 0 FROM v_supplier_status WHERE supplier_id = p_supplier_id), false)
$function$
;

CREATE OR REPLACE FUNCTION public.fn_supplier_fits_product(p_supplier_id integer, p_product_id integer)
 RETURNS boolean
 LANGUAGE sql
 STABLE
AS $function$
  SELECT CASE WHEN p.product_type = 'BLEND' THEN
           EXISTS (SELECT 1 FROM product_blend_components b JOIN supplier_regions sr ON sr.region_id = b.region_id
                   WHERE b.product_id = p.product_id AND sr.supplier_id = p_supplier_id)
         ELSE
           p.region_id IS NOT NULL
           AND EXISTS (SELECT 1 FROM supplier_regions sr WHERE sr.supplier_id = p_supplier_id AND sr.region_id = p.region_id)
         END
  FROM products p WHERE p.product_id = p_product_id
$function$
;

CREATE OR REPLACE FUNCTION public.fn_supplier_usable(p_supplier_id integer, p_product_id integer)
 RETURNS boolean
 LANGUAGE sql
 STABLE
AS $function$
  SELECT EXISTS (SELECT 1 FROM suppliers WHERE supplier_id = p_supplier_id AND status = 'ACTIVE')
     AND fn_supplier_complete(p_supplier_id)
$function$
;

CREATE OR REPLACE FUNCTION public.fn_taste_fit(p_variant_id integer, p_brew_method_id integer)
 RETURNS text
 LANGUAGE sql
 STABLE
 SET search_path TO 'public', 'pg_temp'
AS $function$
WITH v AS (
    SELECT pv.roast_level_id,
           COALESCE(pv.acidity_score::int, e.acidity) AS acid,
           COALESCE(pv.body_score::int, e.body)       AS body
    FROM product_variants pv LEFT JOIN LATERAL fn_flavor_estimate(pv.variant_id) e ON true
    WHERE pv.variant_id = p_variant_id
), s AS (
    SELECT
      CASE WHEN cardinality(b.roast_level_ids) = 0 OR v.roast_level_id IS NULL THEN 0
           WHEN v.roast_level_id = ANY (b.roast_level_ids) THEN 1 ELSE -1 END
    + CASE b.cup_acidity WHEN 'HIGH' THEN CASE WHEN v.acid >= 6 THEN 1 WHEN v.acid <= 4 THEN -1 ELSE 0 END
                         WHEN 'LOW'  THEN CASE WHEN v.acid <= 5 THEN 1 WHEN v.acid >= 7 THEN -1 ELSE 0 END
                         ELSE 0 END
    + CASE b.cup_body WHEN 'HIGH' THEN CASE WHEN v.body >= 6 THEN 1 WHEN v.body <= 4 THEN -1 ELSE 0 END
                      WHEN 'LOW'  THEN CASE WHEN v.body <= 5 THEN 1 WHEN v.body >= 7 THEN -1 ELSE 0 END
                      ELSE 0 END AS pts,
      (cardinality(b.roast_level_ids) > 0 OR b.cup_acidity IN ('HIGH', 'LOW') OR b.cup_body IN ('HIGH', 'LOW')) AS declared
    FROM v, brew_methods b WHERE b.brew_method_id = p_brew_method_id
)
SELECT CASE WHEN NOT declared THEN NULL WHEN pts >= 2 THEN 'GREAT' WHEN pts >= 0 THEN 'GOOD' ELSE 'POOR' END FROM s
$function$
;

CREATE OR REPLACE FUNCTION public.fn_tier_next_reset(p_at timestamp with time zone DEFAULT now())
 RETURNS timestamp with time zone
 LANGUAGE plpgsql
 STABLE
AS $function$
DECLARE
  v_start timestamptz := fn_tier_period_start(p_at);
  v_m int;
BEGIN
  SELECT COALESCE(NULLIF(setting_value, '')::int, 6) INTO v_m FROM system_settings WHERE setting_key = 'tier.reset_months';
  v_m := COALESCE(v_m, 6);
  IF v_start IS NULL THEN
    RETURN (SELECT (NULLIF(setting_value, '')::date)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh'
            FROM system_settings WHERE setting_key = 'tier.reset_anchor_date');
  END IF;
  RETURN ((((v_start AT TIME ZONE 'Asia/Ho_Chi_Minh')::date) + make_interval(months => v_m))::date)::timestamp
         AT TIME ZONE 'Asia/Ho_Chi_Minh';
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_tier_period_start(p_at timestamp with time zone DEFAULT now())
 RETURNS timestamp with time zone
 LANGUAGE plpgsql
 STABLE
AS $function$
DECLARE
  v_anchor date;
  v_m int;
  v_day date := (p_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date;
  v_k int;
BEGIN
  SELECT NULLIF(setting_value, '')::date INTO v_anchor FROM system_settings WHERE setting_key = 'tier.reset_anchor_date';
  SELECT COALESCE(NULLIF(setting_value, '')::int, 6) INTO v_m FROM system_settings WHERE setting_key = 'tier.reset_months';
  v_m := COALESCE(v_m, 6);
  IF v_anchor IS NULL OR v_day < v_anchor THEN RETURN NULL; END IF;
  v_k := ((date_part('year', age(v_day, v_anchor)) * 12 + date_part('month', age(v_day, v_anchor)))::int) / v_m;
  RETURN ((v_anchor + make_interval(months => v_k * v_m))::date)::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh';
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_variant_attr_problem(p_product_id integer, p_variety integer, p_process integer, p_roast integer, p_grind integer)
 RETURNS text
 LANGUAGE plpgsql
 STABLE
AS $function$
DECLARE
  v_type text; v_code text; miss text[] := '{}';
BEGIN
  SELECT product_type, product_code INTO v_type, v_code FROM products WHERE product_id = p_product_id;
  IF v_code IS NULL OR v_code = 'CHO-PHAN-LOAI' THEN RETURN NULL; END IF;
  IF NOT EXISTS (SELECT 1 FROM product_suppliers x WHERE x.product_id = p_product_id
                 AND fn_supplier_usable(x.supplier_id, x.product_id)) THEN
    RETURN 'Sản phẩm chưa có nhà cung cấp đủ thông tin. Thêm NCC ở tab Nhà cung cấp của sản phẩm trước.';
  END IF;
  IF p_variety IS NOT NULL AND v_type = 'SINGLE' AND NOT EXISTS (SELECT 1 FROM v_product_allowed_attrs
       WHERE product_id = p_product_id AND attr_type = 'VARIETY' AND attr_id = p_variety) THEN
    miss := miss || ('giống ' || (SELECT variety_name FROM coffee_varieties WHERE variety_id = p_variety));
  END IF;
  IF p_process IS NOT NULL AND v_type = 'SINGLE' AND NOT EXISTS (SELECT 1 FROM v_product_allowed_attrs
       WHERE product_id = p_product_id AND attr_type = 'PROCESS' AND attr_id = p_process) THEN
    miss := miss || ('sơ chế ' || (SELECT process_name FROM processing_methods WHERE process_id = p_process));
  END IF;
  IF p_roast IS NOT NULL AND NOT EXISTS (SELECT 1 FROM v_product_allowed_attrs
       WHERE product_id = p_product_id AND attr_type = 'ROAST' AND attr_id = p_roast) THEN
    miss := miss || lower((SELECT roast_name FROM roast_levels WHERE roast_level_id = p_roast));
  END IF;
  IF p_grind IS NOT NULL AND NOT EXISTS (SELECT 1 FROM v_product_allowed_attrs
       WHERE product_id = p_product_id AND attr_type = 'GRIND' AND attr_id = p_grind) THEN
    miss := miss || lower((SELECT grind_name FROM grind_sizes WHERE grind_size_id = p_grind));
  END IF;
  IF cardinality(miss) = 0 THEN RETURN NULL; END IF;
  RETURN 'Chưa NCC nào của sản phẩm khai: ' || array_to_string(miss, ', ')
      || '. Cập nhật thông tin cung cấp của NCC ở Danh mục NCC trước.';
END $function$
;

CREATE OR REPLACE FUNCTION public.fn_variant_auto_name(p_product_id integer, p_variety integer, p_process integer, p_roast integer, p_grind integer)
 RETURNS text
 LANGUAGE sql
 STABLE
AS $function$
  SELECT btrim(regexp_replace(
           concat_ws(' ', p.product_name,
                     (SELECT variety_name FROM coffee_varieties WHERE variety_id = p_variety),
                     (SELECT process_name FROM processing_methods WHERE process_id = p_process),
                     (SELECT lower(roast_name) FROM roast_levels WHERE roast_level_id = p_roast))
           || COALESCE(', ' || (SELECT lower(grind_name) FROM grind_sizes WHERE grind_size_id = p_grind), ''),
           '\s+', ' ', 'g'))
  FROM products p WHERE p.product_id = p_product_id
$function$
;

CREATE OR REPLACE FUNCTION public.trg_allocation_same_variant()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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

CREATE OR REPLACE FUNCTION public.trg_brew_text()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF NEW.ratio_water IS NOT NULL THEN
        NEW.coffee_water_ratio := '1:' || replace(trim_scale(NEW.ratio_water)::text, '.', ',');
    END IF;
    IF NEW.is_cold THEN
        NEW.water_temp_c := 'Nước lạnh';
    ELSIF NEW.temp_min_c IS NOT NULL OR NEW.temp_max_c IS NOT NULL THEN
        NEW.water_temp_c := fn_fmt_range(NEW.temp_min_c, NEW.temp_max_c, '');
    END IF;
    IF NEW.extract_seconds_min IS NOT NULL OR NEW.extract_seconds_max IS NOT NULL THEN
        NEW.brew_time := fn_fmt_duration(NEW.extract_seconds_min, NEW.extract_seconds_max);
    END IF;
    RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_ledger_append_only()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN RAISE EXCEPTION 'stock_movements chỉ cho phép INSERT'; END $function$
;

CREATE OR REPLACE FUNCTION public.trg_no_negative_stock()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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

CREATE OR REPLACE FUNCTION public.trg_notify_change()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_old jsonb;
    v_new jsonb;
    v_row jsonb;
    v_ignore text[];
    v_label text := TG_ARGV[1];
    v_name text;
    v_cols text;
    v_id bigint;
    v_msg text;
    k text;
BEGIN
    IF TG_OP IN ('UPDATE', 'DELETE') THEN v_old := to_jsonb(OLD); END IF;
    IF TG_OP IN ('UPDATE', 'INSERT') THEN v_new := to_jsonb(NEW); END IF;
    v_row := COALESCE(v_new, v_old);
    v_ignore := ARRAY['created_at', 'updated_at', 'created_by', 'qr_token', 'qr_url', 'qr_public_id', 'public_id']
                || string_to_array(COALESCE(TG_ARGV[4], ''), ',');

    IF TG_OP = 'UPDATE' THEN
        IF ('status' = ANY (v_ignore) AND v_old -> 'status' IS DISTINCT FROM v_new -> 'status')
           OR ('is_active' = ANY (v_ignore) AND v_old -> 'is_active' IS DISTINCT FROM v_new -> 'is_active') THEN
            RETURN NULL;
        END IF;
        SELECT string_agg(DISTINCT fn_notify_col_label(n.key), ', ') INTO v_cols
        FROM jsonb_each(v_new) n
        WHERE n.key <> ALL (v_ignore) AND n.value IS DISTINCT FROM v_old -> n.key;
        IF v_cols IS NULL THEN RETURN NULL; END IF;
    END IF;

    FOREACH k IN ARRAY string_to_array(COALESCE(TG_ARGV[3], ''), ',') LOOP
        v_name := COALESCE(v_name, NULLIF(v_row ->> k, ''));
    END LOOP;
    IF v_name IS NULL AND v_row ? 'variant_id' THEN
        SELECT variant_code || ' - ' || variant_name INTO v_name
        FROM product_variants WHERE variant_id = (v_row ->> 'variant_id')::int;
        IF v_row ? 'weight_g' AND TG_TABLE_NAME = 'variant_weight_min_stock' THEN
            v_name := COALESCE(v_name, '#' || (v_row ->> 'variant_id')) || ' (' || (v_row ->> 'weight_g') || 'g)';
        END IF;
    END IF;
    v_name := COALESCE(v_name, '#' || (v_row ->> TG_ARGV[5]));
    v_id := NULLIF(v_row ->> TG_ARGV[5], '')::bigint;

    v_msg := CASE TG_OP WHEN 'INSERT' THEN 'Thêm ' WHEN 'DELETE' THEN 'Xóa ' ELSE 'Sửa ' END
             || v_label || CASE WHEN right(v_label, 1) = '#' THEN '' ELSE ' ' END || v_name
             || COALESCE(' (' || v_cols || ')', '');
    PERFORM fn_notify_activity(TG_ARGV[0], TG_TABLE_NAME, v_id, v_msg, TG_ARGV[2]);
    RETURN NULL;
EXCEPTION WHEN OTHERS THEN
    RAISE WARNING 'trg_notify_change (%): %', TG_TABLE_NAME, SQLERRM;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_customer()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_name text;
BEGIN
    v_name := COALESCE(NEW.display_name, OLD.display_name, 'khách')
              || COALESCE(' (***' || right(COALESCE(NEW.phone, OLD.phone), 3) || ')', '');
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('KHACH_HANG', 'customers', NEW.customer_id,
            'Khách mới đăng ký thành viên: ' || v_name, 'pages/longdtta00178/khach-hang.html');
    ELSIF OLD.status IS DISTINCT FROM NEW.status THEN
        PERFORM fn_notify_activity('KHACH_HANG', 'customers', NEW.customer_id,
            CASE NEW.status WHEN 'LOCKED' THEN 'Khóa khách hàng ' WHEN 'DELETED' THEN 'Xóa dữ liệu khách hàng '
                            ELSE 'Mở khóa khách hàng ' END || v_name,
            'pages/longdtta00178/khach-hang.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_disposal()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_reason text;
BEGIN
    SELECT reason_name INTO v_reason FROM disposal_reasons WHERE disposal_reason_id = NEW.disposal_reason_id;
    PERFORM fn_notify_activity('KHO', 'disposals', NEW.disposal_id,
        'Tạo phiếu xuất hủy #' || NEW.disposal_id || COALESCE(' (' || v_reason || ')', ''),
        'pages/hieulnmth08470/kho-hang.html?tab=disposals', NEW.created_by);
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_login()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_name text; v_pin boolean;
BEGIN
    v_pin := (to_jsonb(NEW) ->> 'login_method') = 'PIN';
    SELECT full_name || ' (' || username || ')' INTO v_name FROM users WHERE user_id = NEW.user_id;
    IF TG_OP = 'INSERT' THEN
        IF NEW.is_success AND NOT v_pin THEN
            PERFORM fn_notify_activity('DANG_NHAP', 'users', NEW.user_id, v_name || ' đăng nhập',
                'pages/minhpvth08530/tai-khoan.html', NEW.user_id);
        ELSIF NOT NEW.is_success AND v_pin THEN
            PERFORM fn_notify_activity('DANG_NHAP', 'users', NEW.user_id, v_name || ' nhập sai PIN mở khóa màn hình',
                'pages/minhpvth08530/tai-khoan.html', NEW.user_id);
        ELSIF NOT NEW.is_success AND NEW.user_id IS NOT NULL THEN
            PERFORM fn_notify_activity('DANG_NHAP', 'users', NEW.user_id, v_name || ' đăng nhập sai mật khẩu',
                'pages/minhpvth08530/tai-khoan.html', NEW.user_id);
        ELSIF NOT NEW.is_success THEN
            PERFORM fn_notify_activity('DANG_NHAP', 'login_histories', NEW.login_id,
                'Đăng nhập thất bại với tên "' || COALESCE(NEW.attempted_username, '') || '"',
                'pages/minhpvth08530/tai-khoan.html');
        END IF;
    ELSIF OLD.logged_out_at IS NULL AND NEW.logged_out_at IS NOT NULL AND NOT v_pin THEN
        PERFORM fn_notify_activity('DANG_NHAP', 'users', NEW.user_id, v_name || ' đăng xuất',
            'pages/minhpvth08530/tai-khoan.html', NEW.user_id);
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_lot_price()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_lot text;
BEGIN
    SELECT lot_code INTO v_lot FROM lots WHERE lot_id = NEW.lot_id;
    PERFORM fn_notify_activity('GIA', 'lots', NEW.lot_id,
        'Đặt giá bán lô ' || COALESCE(v_lot, '#' || NEW.lot_id) || ': ' || fn_notify_money(NEW.sale_price)
            || COALESCE(' (' || NEW.reason || ')', ''),
        'pages/minhpvth08530/minhpvth08530.html', NEW.changed_by);
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_payment()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_no text;
BEGIN
    IF NEW.payment_kind = 'REFUND' AND NEW.status = 'SUCCESS'
       AND (TG_OP = 'INSERT' OR OLD.status IS DISTINCT FROM 'SUCCESS') THEN
        SELECT invoice_no INTO v_no FROM sales_invoices WHERE sales_invoice_id = NEW.sales_invoice_id;
        PERFORM fn_notify_activity('THANH_TOAN', 'payments', NEW.payment_id,
            'Hoàn tiền ' || fn_notify_money(NEW.amount) || ' cho đơn ' || COALESCE(v_no, '#' || NEW.sales_invoice_id),
            'pages/longdtta00178/doi-tra.html', NEW.confirmed_by);
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_payment_method()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF OLD.is_active IS DISTINCT FROM NEW.is_active THEN
        PERFORM fn_notify_activity('CAU_HINH', 'payment_methods', NEW.payment_method_id,
            CASE WHEN NEW.is_active THEN 'Bật' ELSE 'Tắt' END || ' phương thức thanh toán ' || NEW.method_name,
            'pages/longdtta00178/cau-hinh-ban-hang.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_product()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('SAN_PHAM', 'products', NEW.product_id,
            'Thêm sản phẩm ' || NEW.product_name, 'pages/minhpvth08530/minhpvth08530.html');
    ELSIF OLD.status IS DISTINCT FROM NEW.status THEN
        PERFORM fn_notify_activity('SAN_PHAM', 'products', NEW.product_id,
            CASE NEW.status WHEN 'INACTIVE' THEN 'Ngừng kinh doanh sản phẩm ' ELSE 'Kinh doanh lại sản phẩm ' END
                || NEW.product_name, 'pages/minhpvth08530/minhpvth08530.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_purchase_invoice()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_supplier text; v_how text;
BEGIN
    SELECT supplier_name INTO v_supplier FROM suppliers WHERE supplier_id = NEW.supplier_id;
    v_how := CASE NEW.input_method WHEN 'AI' THEN ' (quét AI)' WHEN 'OPENING' THEN ' (tồn đầu kỳ)'
                                   WHEN 'QR' THEN ' (quét QR)' WHEN 'LOOKUP' THEN ' (tra cứu)' ELSE '' END;
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('NHAP_HANG', 'purchase_invoices', NEW.purchase_invoice_id,
            CASE WHEN NEW.status = 'CONFIRMED' THEN 'Nhập hàng phiếu ' ELSE 'Tạo phiếu nhập ' END
                || NEW.invoice_no || ' từ ' || COALESCE(v_supplier, 'NCC') || v_how,
            'pages/longdtta00178/nhap-hang.html', NEW.created_by);
    ELSIF OLD.status IS DISTINCT FROM NEW.status AND NEW.status IN ('CONFIRMED', 'CANCELLED') THEN
        PERFORM fn_notify_activity('NHAP_HANG', 'purchase_invoices', NEW.purchase_invoice_id,
            CASE NEW.status WHEN 'CONFIRMED' THEN 'Xác nhận phiếu nhập ' ELSE 'Hủy phiếu nhập ' END
                || NEW.invoice_no || ' từ ' || COALESCE(v_supplier, 'NCC'),
            'pages/longdtta00178/nhap-hang.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_qr_report()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF OLD.status IS DISTINCT FROM NEW.status AND NEW.status = 'RESOLVED' THEN
        PERFORM fn_notify_activity('SAN_PHAM', 'qr_invalid_reports', NEW.report_id,
            'Đã xử lý báo cáo QR #' || NEW.report_id, 'qr.html?report=' || NEW.report_id, NEW.resolved_by);
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_role_permission()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_role_id integer;
    v_key text;
    v_role text;
BEGIN
    v_role_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.role_id ELSE NEW.role_id END;
    v_key := 'notify.perm_role_' || v_role_id;
    IF current_setting(v_key, true) = txid_current()::text THEN RETURN NULL; END IF;
    PERFORM set_config(v_key, txid_current()::text, true);
    SELECT role_name INTO v_role FROM roles WHERE role_id = v_role_id;
    PERFORM fn_notify_activity('TAI_KHOAN', 'roles', v_role_id,
        'Cập nhật phân quyền vai trò ' || COALESCE(v_role, '#' || v_role_id), 'pages/minhpvth08530/tai-khoan.html');
    RETURN NULL;
EXCEPTION WHEN OTHERS THEN
    RAISE WARNING 'trg_notify_role_permission: %', SQLERRM;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_sales_invoice()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_total numeric;
BEGIN
    IF OLD.order_status <> 'COMPLETED' AND NEW.order_status = 'COMPLETED' THEN
        SELECT net_amount INTO v_total FROM v_sales_invoice_totals WHERE sales_invoice_id = NEW.sales_invoice_id;
        PERFORM fn_notify_activity('BAN_HANG', 'sales_invoices', NEW.sales_invoice_id,
            'Bán đơn ' || NEW.invoice_no || ' · ' || fn_notify_money(v_total),
            'pages/longdtta00178/hoa-don.html');
    ELSIF OLD.order_status <> 'CANCELLED' AND NEW.order_status = 'CANCELLED' THEN
        PERFORM fn_notify_activity('BAN_HANG', 'sales_invoices', NEW.sales_invoice_id,
            'Hủy đơn ' || NEW.invoice_no || COALESCE(': ' || NEW.cancel_reason, ''),
            'pages/longdtta00178/hoa-don.html', NEW.cancelled_by);
    END IF;
    IF NEW.print_count > OLD.print_count AND NEW.print_count > 1 THEN
        PERFORM fn_notify_activity('BAN_HANG', 'sales_invoices', NEW.sales_invoice_id,
            'In lại hóa đơn ' || NEW.invoice_no || ' (lần ' || NEW.print_count || ')',
            'pages/longdtta00178/hoa-don.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_sales_return()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_no text; v_kind text;
BEGIN
    v_kind := CASE NEW.request_type WHEN 'EXCHANGE' THEN 'đổi' ELSE 'trả' END;
    SELECT invoice_no INTO v_no FROM sales_invoices WHERE sales_invoice_id = NEW.sales_invoice_id;
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('DOI_TRA', 'sales_returns', NEW.sales_return_id,
            'Tạo yêu cầu ' || v_kind || ' hàng ' || NEW.return_no || ' cho đơn ' || COALESCE(v_no, '?'),
            'pages/longdtta00178/doi-tra.html?return=' || NEW.sales_return_id, NEW.created_by);
    ELSIF OLD.status IS DISTINCT FROM NEW.status AND NEW.status IN ('APPROVED', 'REJECTED') THEN
        PERFORM fn_notify_activity('DOI_TRA', 'sales_returns', NEW.sales_return_id,
            CASE NEW.status WHEN 'APPROVED' THEN 'Duyệt' ELSE 'Từ chối' END || ' yêu cầu ' || v_kind || ' hàng '
                || NEW.return_no || ' (đơn ' || COALESCE(v_no, '?') || ')',
            'pages/longdtta00178/doi-tra.html?return=' || NEW.sales_return_id, NEW.reviewed_by);
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_setting()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF OLD.setting_value IS DISTINCT FROM NEW.setting_value THEN
        PERFORM fn_notify_activity('CAU_HINH', 'system_settings', NULL,
            'Đổi cấu hình ' || COALESCE(NEW.description, NEW.setting_key) || ': '
                || left(OLD.setting_value, 40) || ' → ' || left(NEW.setting_value, 40),
            'pages/longdtta00178/cau-hinh-ban-hang.html', NEW.updated_by);
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_stock_count()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_kind text;
BEGIN
    v_kind := CASE NEW.count_type WHEN 'ADJUSTMENT' THEN 'phiếu điều chỉnh lô #' ELSE 'phiếu kiểm kê #' END;
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('KHO', 'stock_counts', NEW.stock_count_id,
            'Tạo ' || v_kind || NEW.stock_count_id, 'pages/hieulnmth08470/kiem-ke.html', NEW.created_by);
    ELSIF OLD.status IS DISTINCT FROM NEW.status AND NEW.status IN ('PENDING', 'APPROVED', 'REJECTED') THEN
        PERFORM fn_notify_activity('KHO', 'stock_counts', NEW.stock_count_id,
            CASE NEW.status WHEN 'PENDING' THEN 'Gửi duyệt ' WHEN 'APPROVED' THEN 'Duyệt ' ELSE 'Từ chối ' END
                || v_kind || NEW.stock_count_id, 'pages/hieulnmth08470/kiem-ke.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_supplier()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('NCC', 'suppliers', NEW.supplier_id,
            'Thêm nhà cung cấp ' || NEW.supplier_name, 'pages/hieulnmth08470/hieulnmth08470.html');
    ELSIF OLD.status IS DISTINCT FROM NEW.status THEN
        PERFORM fn_notify_activity('NCC', 'suppliers', NEW.supplier_id,
            CASE NEW.status WHEN 'INACTIVE' THEN 'Ngừng hợp tác nhà cung cấp ' ELSE 'Hợp tác lại nhà cung cấp ' END
                || NEW.supplier_name, 'pages/hieulnmth08470/hieulnmth08470.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_supplier_return()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_supplier text;
BEGIN
    SELECT supplier_name INTO v_supplier FROM suppliers WHERE supplier_id = NEW.supplier_id;
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('KHO', 'supplier_returns', NEW.supplier_return_id,
            'Trả hàng nhà cung cấp ' || COALESCE(v_supplier, '') || ', phiếu ' || NEW.return_no,
            'pages/hieulnmth08470/kho-hang.html', NEW.created_by);
    ELSIF OLD.settlement IS DISTINCT FROM NEW.settlement AND NEW.settlement <> 'WAITING' THEN
        PERFORM fn_notify_activity('KHO', 'supplier_returns', NEW.supplier_return_id,
            'Quyết toán phiếu trả NCC ' || NEW.return_no || ': '
                || CASE NEW.settlement WHEN 'REFUNDED' THEN 'NCC đã hoàn tiền' ELSE 'cấn trừ công nợ' END,
            'pages/hieulnmth08470/kho-hang.html', NEW.settled_by);
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_user()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE v_actor integer := fn_notify_actor(); v_name text; v_old_role text; v_new_role text;
BEGIN
    v_name := NEW.full_name || ' (' || NEW.username || ')';
    SELECT role_name INTO v_new_role FROM roles WHERE role_id = NEW.role_id;
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('TAI_KHOAN', 'users', NEW.user_id,
            'Tạo tài khoản ' || v_name || COALESCE(', vai trò ' || v_new_role, ''), 'pages/minhpvth08530/tai-khoan.html');
        RETURN NULL;
    END IF;
    IF OLD.status IS DISTINCT FROM NEW.status THEN
        PERFORM fn_notify_activity('TAI_KHOAN', 'users', NEW.user_id,
            CASE WHEN NEW.status = 'LOCKED' AND v_actor = NEW.user_id
                     THEN 'Tài khoản ' || v_name || ' bị khóa do nhập sai PIN quá số lần cho phép - cần chủ mở khóa'
                 WHEN NEW.status = 'LOCKED' THEN 'Khóa tài khoản ' || v_name
                 ELSE 'Mở khóa tài khoản ' || v_name END,
            'pages/minhpvth08530/tai-khoan.html');
    END IF;
    IF OLD.role_id IS DISTINCT FROM NEW.role_id THEN
        SELECT role_name INTO v_old_role FROM roles WHERE role_id = OLD.role_id;
        PERFORM fn_notify_activity('TAI_KHOAN', 'users', NEW.user_id,
            'Đổi vai trò ' || v_name || ': ' || COALESCE(v_old_role, '?') || ' → ' || COALESCE(v_new_role, '?'),
            'pages/minhpvth08530/tai-khoan.html');
    END IF;
    IF OLD.password_hash IS DISTINCT FROM NEW.password_hash THEN
        PERFORM fn_notify_activity('TAI_KHOAN', 'users', NEW.user_id,
            CASE WHEN v_actor = NEW.user_id THEN v_name || ' tự đổi mật khẩu'
                 WHEN v_actor IS NULL THEN v_name || ' đặt lại mật khẩu qua email'
                 ELSE 'Đặt lại mật khẩu cho ' || v_name END,
            'pages/minhpvth08530/tai-khoan.html', COALESCE(v_actor, NEW.user_id));
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_variant()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('SAN_PHAM', 'product_variants', NEW.variant_id,
            'Thêm biến thể ' || NEW.variant_code || ' - ' || NEW.variant_name, 'pages/minhpvth08530/minhpvth08530.html');
    ELSIF OLD.status IS DISTINCT FROM NEW.status THEN
        PERFORM fn_notify_activity('SAN_PHAM', 'product_variants', NEW.variant_id,
            CASE NEW.status WHEN 'ACTIVE' THEN 'Mở bán biến thể ' WHEN 'INACTIVE' THEN 'Ngừng bán biến thể '
                            ELSE 'Chuyển về nháp biến thể ' END || NEW.variant_code || ' - ' || NEW.variant_name,
            'pages/minhpvth08530/minhpvth08530.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_voucher()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF TG_OP = 'INSERT' AND NEW.issue_reason IN ('MANUAL', 'COMPENSATE') THEN
        PERFORM fn_notify_activity('VOUCHER', 'vouchers', NEW.voucher_id,
            CASE NEW.issue_reason WHEN 'COMPENSATE' THEN 'Phát voucher bù ' ELSE 'Phát voucher ' END || NEW.code,
            'pages/voucher/voucher.html', NEW.issued_by);
    ELSIF TG_OP = 'UPDATE' AND OLD.status IS DISTINCT FROM NEW.status AND NEW.status = 'REVOKED' THEN
        PERFORM fn_notify_activity('VOUCHER', 'vouchers', NEW.voucher_id,
            'Thu hồi voucher ' || NEW.code || COALESCE(': ' || NEW.revoke_note, ''), 'pages/voucher/voucher.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_notify_voucher_campaign()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
    IF TG_OP = 'INSERT' THEN
        PERFORM fn_notify_activity('VOUCHER', 'voucher_campaigns', NEW.campaign_id,
            'Tạo chương trình voucher ' || NEW.campaign_name, 'pages/voucher/voucher.html', NEW.created_by);
    ELSIF OLD.status IS DISTINCT FROM NEW.status THEN
        PERFORM fn_notify_activity('VOUCHER', 'voucher_campaigns', NEW.campaign_id,
            CASE NEW.status WHEN 'ACTIVE' THEN 'Bật chương trình voucher ' WHEN 'PAUSED' THEN 'Tạm dừng chương trình voucher '
                            WHEN 'ENDED' THEN 'Kết thúc chương trình voucher ' ELSE 'Chuyển về nháp chương trình voucher ' END
                || NEW.campaign_name, 'pages/voucher/voucher.html');
    END IF;
    RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_operator_owner_only()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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
 SET search_path TO 'public', 'pg_temp'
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

CREATE OR REPLACE FUNCTION public.trg_product_rename_variants()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.product_name IS DISTINCT FROM OLD.product_name OR NEW.region_id IS DISTINCT FROM OLD.region_id
     OR NEW.product_type IS DISTINCT FROM OLD.product_type THEN
    UPDATE product_variants SET variant_name = variant_name WHERE product_id = NEW.product_id;
  END IF;
  RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_product_short_code()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  IF NEW.short_code IS NULL OR btrim(NEW.short_code) = '' THEN
    NEW.short_code := fn_make_short_code(NEW.product_code, NEW.product_id);
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_product_supplier_check()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE st record;
BEGIN
  SELECT * INTO st FROM v_supplier_status WHERE supplier_id = NEW.supplier_id;
  IF st.supplier_id IS NULL THEN RAISE EXCEPTION 'Không tìm thấy nhà cung cấp' USING ERRCODE = 'P0001'; END IF;
  IF st.status <> 'ACTIVE' THEN
    RAISE EXCEPTION 'NCC % đã ngừng hợp tác', st.supplier_name USING ERRCODE = 'P0001';
  END IF;
  IF cardinality(st.missing) > 0 THEN
    RAISE EXCEPTION 'NCC % chưa đủ thông tin: %. Cập nhật ở trang Nhà cung cấp rồi thêm lại.',
      st.supplier_name, array_to_string(st.missing, ', ') USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_purchase_line_supplier()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
BEGIN
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_recalc_invoice_status()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
  IF NEW.reviewed_by IS NOT NULL AND OLD.reviewed_by IS NULL AND NEW.reviewed_operator_id IS NULL THEN
    NEW.reviewed_operator_id := fn_current_operator();
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_si_discount_recalc()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
  PERFORM fn_recalc_invoice_status(NEW.sales_invoice_id);
  RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_si_operator()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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
 SET search_path TO 'public', 'pg_temp'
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
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
  IF NEW.resolved_by IS NOT NULL AND OLD.resolved_by IS NULL AND NEW.resolved_operator_id IS NULL THEN
    NEW.resolved_operator_id := fn_current_operator();
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_stock_count_line_rules()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
DECLARE
    v_type VARCHAR(12);
BEGIN
    -- Loại phiếu của dòng đang ghi
    SELECT count_type INTO v_type FROM stock_counts WHERE stock_count_id = NEW.stock_count_id;
    IF v_type IS DISTINCT FROM 'COUNT' THEN
        RETURN NEW;                                   -- phiếu điều chỉnh lô: bỏ qua
    END IF;

    -- 1. Không đếm vượt tồn sổ sách
    IF NEW.counted_qty > NEW.system_qty THEN
        RAISE EXCEPTION 'Kiểm kê: số đếm % vượt tồn sổ sách % (lô %)',
            NEW.counted_qty, NEW.system_qty, NEW.lot_id
            USING ERRCODE = 'check_violation';
    END IF;

    -- 2. Thiếu hàng phải có lý do ở đầu ghi chú
    IF NEW.counted_qty < NEW.system_qty
       AND COALESCE(NEW.note, '') !~ '^(Rách / xì bao bì|Ẩm mốc / biến chất|Hỏng|Hao hụt|Pha mẫu / thử nếm|Dùng nội bộ|Tặng / khuyến mãi chưa ghi|Bán chưa ghi hóa đơn|Mất|Đếm nhầm trước đó|Khác)' THEN
        RAISE EXCEPTION 'Kiểm kê: dòng thiếu hàng (lô %) phải chọn lý do thiếu',
            NEW.lot_id
            USING ERRCODE = 'check_violation';
    END IF;

    RETURN NEW;
END;
$function$
;

CREATE OR REPLACE FUNCTION public.trg_supplier_defaults()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE wprov int; wname text; pname text; n int := 0; code text;
BEGIN
  IF TG_OP = 'INSERT' AND (NEW.supplier_code IS NULL OR btrim(NEW.supplier_code) = '') THEN
    code := 'NCC-' || lpad(NEW.supplier_id::text, 3, '0');
    WHILE EXISTS (SELECT 1 FROM suppliers WHERE supplier_code = code) LOOP
      n := n + 1; code := 'NCC-' || lpad(NEW.supplier_id::text, 3, '0') || '-' || n;
    END LOOP;
    NEW.supplier_code := code;
  ELSIF TG_OP = 'UPDATE' AND (NEW.supplier_code IS NULL OR btrim(NEW.supplier_code) = '') THEN
    NEW.supplier_code := OLD.supplier_code;
  END IF;

  IF NEW.ward_code IS NOT NULL THEN
    SELECT province_id, ward_name INTO wprov, wname FROM wards WHERE ward_code = NEW.ward_code;
    IF NEW.province_id IS NULL THEN NEW.province_id := wprov; END IF;
    IF wprov <> NEW.province_id THEN
      RAISE EXCEPTION '% không thuộc tỉnh/thành đã chọn', wname USING ERRCODE = 'P0001';
    END IF;
  END IF;
  NEW.street_address := NULLIF(btrim(NEW.street_address), '');
  IF NEW.province_id IS NOT NULL THEN
    SELECT province_name INTO pname FROM provinces WHERE province_id = NEW.province_id;
    NEW.address := concat_ws(', ', NEW.street_address, wname, pname);
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_supplier_return_same_supplier()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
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

CREATE OR REPLACE FUNCTION public.trg_variant_brew_check()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM v_variant_brew WHERE variant_id = NEW.variant_id AND brew_method_id = NEW.brew_method_id) THEN
    RAISE EXCEPTION 'Cách pha này không hợp cỡ xay của biến thể';
  END IF;
  IF (SELECT count(*) FROM variant_brew_methods WHERE variant_id = NEW.variant_id
        AND brew_method_id <> NEW.brew_method_id) >= 3 THEN
    RAISE EXCEPTION 'Gợi ý nổi bật tối đa 3 cách pha';
  END IF;
  RETURN NEW;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_variant_grind_brew_cleanup()
 RETURNS trigger
 LANGUAGE plpgsql
 SET search_path TO 'public', 'pg_temp'
AS $function$
BEGIN
  DELETE FROM variant_brew_methods vb
  WHERE vb.variant_id = NEW.variant_id
    AND NOT EXISTS (SELECT 1 FROM v_variant_brew x WHERE x.variant_id = vb.variant_id AND x.brew_method_id = vb.brew_method_id);
  RETURN NULL;
END $function$
;

CREATE OR REPLACE FUNCTION public.trg_variant_rules()
 RETURNS trigger
 LANGUAGE plpgsql
AS $function$
DECLARE
  problem text;
  v_type text;
  v_code text;
BEGIN
  SELECT region_id, product_type, product_code INTO NEW.region_id, v_type, v_code
  FROM products WHERE product_id = NEW.product_id;
  IF v_type = 'BLEND' THEN NEW.region_id := NULL; END IF;
  NEW.display_name := NULLIF(btrim(NEW.display_name), '');
  IF NOT (v_code = 'CHO-PHAN-LOAI' AND NEW.display_name IS NULL AND btrim(COALESCE(NEW.variant_name, '')) <> '') THEN
    NEW.variant_name := COALESCE(NEW.display_name,
        fn_variant_auto_name(NEW.product_id, NEW.variety_id, NEW.process_id, NEW.roast_level_id, NEW.grind_size_id));
  END IF;
  IF NEW.variant_code IS NULL OR btrim(NEW.variant_code) = '' THEN
    NEW.variant_code := fn_next_variant_code(NEW.product_id);
  END IF;
  IF current_setting('app.skip_variant_rules', true) = 'on' THEN RETURN NEW; END IF;
  IF TG_OP = 'INSERT'
     OR NEW.product_id IS DISTINCT FROM OLD.product_id
     OR NEW.variety_id IS DISTINCT FROM OLD.variety_id
     OR NEW.process_id IS DISTINCT FROM OLD.process_id
     OR NEW.roast_level_id IS DISTINCT FROM OLD.roast_level_id
     OR NEW.grind_size_id IS DISTINCT FROM OLD.grind_size_id
     OR (NEW.status = 'ACTIVE' AND OLD.status IS DISTINCT FROM 'ACTIVE') THEN
    problem := fn_variant_attr_problem(NEW.product_id, NEW.variety_id, NEW.process_id,
                                       NEW.roast_level_id, NEW.grind_size_id);
    IF problem IS NOT NULL THEN
      RAISE EXCEPTION '%', problem USING ERRCODE = 'P0001';
    END IF;
  END IF;
  IF NEW.status <> 'DRAFT' AND (NEW.roast_level_id IS NULL OR NEW.grind_size_id IS NULL
       OR (v_type = 'SINGLE' AND (NEW.region_id IS NULL OR NEW.variety_id IS NULL OR NEW.process_id IS NULL))) THEN
    RAISE EXCEPTION 'Biến thể chưa đủ thông tin để bán: %',
      CASE WHEN v_type = 'BLEND' THEN 'mức rang và dạng' ELSE 'giống, sơ chế, mức rang và dạng' END
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $function$
;

-- ---------------------------------------------------------------- GIÁ TRỊ MẶC ĐỊNH (sau khi có hàm)
ALTER TABLE audit_logs ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE audit_logs ALTER COLUMN operator_id SET DEFAULT fn_current_operator();
ALTER TABLE brew_method_grind_sizes ALTER COLUMN is_recommended SET DEFAULT true;
ALTER TABLE brew_methods ALTER COLUMN is_cold SET DEFAULT false;
ALTER TABLE brew_methods ALTER COLUMN roast_level_ids SET DEFAULT '{}'::integer[];
ALTER TABLE customer_accounts ALTER COLUMN failed_login_count SET DEFAULT 0;
ALTER TABLE customer_accounts ALTER COLUMN password_changed_at SET DEFAULT now();
ALTER TABLE customer_accounts ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE customer_consents ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE customer_otps ALTER COLUMN attempt_count SET DEFAULT 0;
ALTER TABLE customer_otps ALTER COLUMN sent_at SET DEFAULT now();
ALTER TABLE customer_tier_history ALTER COLUMN spend_12m SET DEFAULT 0;
ALTER TABLE customer_tier_history ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE customers ALTER COLUMN status SET DEFAULT 'ACTIVE'::character varying;
ALTER TABLE customers ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE customers ALTER COLUMN updated_at SET DEFAULT now();
ALTER TABLE customers ALTER COLUMN spend_base SET DEFAULT 0;
ALTER TABLE disposal_reasons ALTER COLUMN counts_as_loss SET DEFAULT true;
ALTER TABLE disposals ALTER COLUMN disposed_at SET DEFAULT now();
ALTER TABLE disposals ALTER COLUMN created_operator_id SET DEFAULT fn_current_operator();
ALTER TABLE email_logs ALTER COLUMN sent_at SET DEFAULT now();
ALTER TABLE flavor_modifiers ALTER COLUMN aroma SET DEFAULT 0;
ALTER TABLE flavor_modifiers ALTER COLUMN acidity SET DEFAULT 0;
ALTER TABLE flavor_modifiers ALTER COLUMN sweetness SET DEFAULT 0;
ALTER TABLE flavor_modifiers ALTER COLUMN bitterness SET DEFAULT 0;
ALTER TABLE flavor_modifiers ALTER COLUMN body SET DEFAULT 0;
ALTER TABLE flavor_modifiers ALTER COLUMN aftertaste SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN rule_id SET DEFAULT nextval('flavor_score_rules_rule_id_seq'::regclass);
ALTER TABLE flavor_score_rules ALTER COLUMN aroma SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN acidity SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN sweetness SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN bitterness SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN body SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN aftertaste SET DEFAULT 0;
ALTER TABLE flavor_score_rules ALTER COLUMN sort_order SET DEFAULT 0;
ALTER TABLE grind_sizes ALTER COLUMN is_whole_bean SET DEFAULT false;
ALTER TABLE growing_regions ALTER COLUMN main_species_ids SET DEFAULT '{}'::integer[];
ALTER TABLE holidays ALTER COLUMN lead_days SET DEFAULT 7;
ALTER TABLE holidays ALTER COLUMN duration_days SET DEFAULT 2;
ALTER TABLE holidays ALTER COLUMN discount_type SET DEFAULT 'PERCENT'::character varying;
ALTER TABLE holidays ALTER COLUMN min_order SET DEFAULT 0;
ALTER TABLE holidays ALTER COLUMN auto_issue SET DEFAULT false;
ALTER TABLE holidays ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE login_histories ALTER COLUMN logged_in_at SET DEFAULT now();
ALTER TABLE login_histories ALTER COLUMN login_method SET DEFAULT 'PASSWORD'::character varying;
ALTER TABLE lot_price_histories ALTER COLUMN changed_at SET DEFAULT now();
ALTER TABLE membership_tiers ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE membership_tiers ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE membership_tiers ALTER COLUMN reset_drop SET DEFAULT 1;
ALTER TABLE notification_reads ALTER COLUMN read_at SET DEFAULT now();
ALTER TABLE notifications ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE operators ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE operators ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE password_reset_tokens ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE payment_gateway_logs ALTER COLUMN received_at SET DEFAULT now();
ALTER TABLE payment_methods ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE payments ALTER COLUMN status SET DEFAULT 'PENDING'::character varying;
ALTER TABLE payments ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE payments ALTER COLUMN payment_kind SET DEFAULT 'CHARGE'::character varying;
ALTER TABLE payments ALTER COLUMN operator_id SET DEFAULT fn_current_operator();
ALTER TABLE product_suppliers ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE product_variants ALTER COLUMN display_order SET DEFAULT 0;
ALTER TABLE product_variants ALTER COLUMN status SET DEFAULT 'DRAFT'::character varying;
ALTER TABLE product_variants ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE products ALTER COLUMN status SET DEFAULT 'ACTIVE'::character varying;
ALTER TABLE products ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE products ALTER COLUMN product_type SET DEFAULT 'SINGLE'::character varying;
ALTER TABLE purchase_invoice_lines ALTER COLUMN discount_amount SET DEFAULT 0;
ALTER TABLE purchase_invoice_lines ALTER COLUMN receive_issue SET DEFAULT false;
ALTER TABLE purchase_invoices ALTER COLUMN status SET DEFAULT 'DRAFT'::character varying;
ALTER TABLE purchase_invoices ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE qr_invalid_reports ALTER COLUMN reported_at SET DEFAULT now();
ALTER TABLE qr_invalid_reports ALTER COLUMN status SET DEFAULT 'NEW'::character varying;
ALTER TABLE refund_proofs ALTER COLUMN is_auto SET DEFAULT false;
ALTER TABLE refund_proofs ALTER COLUMN created_operator_id SET DEFAULT fn_current_operator();
ALTER TABLE refund_proofs ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE sales_invoices ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE sales_invoices ALTER COLUMN order_status SET DEFAULT 'DRAFT'::character varying;
ALTER TABLE sales_invoices ALTER COLUMN created_operator_id SET DEFAULT fn_current_operator();
ALTER TABLE sales_invoices ALTER COLUMN print_count SET DEFAULT 0;
ALTER TABLE sales_invoices ALTER COLUMN payment_status SET DEFAULT 'UNPAID'::character varying;
ALTER TABLE sales_invoices ALTER COLUMN return_status SET DEFAULT 'NONE'::character varying;
ALTER TABLE sales_invoices ALTER COLUMN refund_status SET DEFAULT 'NONE'::character varying;
ALTER TABLE sales_invoices ALTER COLUMN has_exchange SET DEFAULT false;
ALTER TABLE sales_invoices ALTER COLUMN has_return SET DEFAULT false;
ALTER TABLE sales_invoices ALTER COLUMN has_defect SET DEFAULT false;
ALTER TABLE sales_invoices ALTER COLUMN has_rejected_return SET DEFAULT false;
ALTER TABLE sales_invoices ALTER COLUMN last_activity_at SET DEFAULT now();
ALTER TABLE sales_invoices ALTER COLUMN discount_amount SET DEFAULT 0;
ALTER TABLE sales_invoices ALTER COLUMN discount_reclaim SET DEFAULT 0;
ALTER TABLE sales_line_allocations ALTER COLUMN scanned_qty SET DEFAULT 0;
ALTER TABLE sales_return_images ALTER COLUMN captured_at SET DEFAULT now();
ALTER TABLE sales_return_lines ALTER COLUMN discount_share SET DEFAULT 0;
ALTER TABLE sales_returns ALTER COLUMN status SET DEFAULT 'PENDING'::character varying;
ALTER TABLE sales_returns ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE sales_returns ALTER COLUMN created_operator_id SET DEFAULT fn_current_operator();
ALTER TABLE sales_returns ALTER COLUMN voucher_clawback SET DEFAULT 0;
ALTER TABLE sales_returns ALTER COLUMN voucher_action SET DEFAULT 'NONE'::character varying;
ALTER TABLE stock_counts ALTER COLUMN status SET DEFAULT 'PENDING'::character varying;
ALTER TABLE stock_counts ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE stock_counts ALTER COLUMN created_operator_id SET DEFAULT fn_current_operator();
ALTER TABLE stock_movements ALTER COLUMN occurred_at SET DEFAULT now();
ALTER TABLE stock_movements ALTER COLUMN operator_id SET DEFAULT fn_current_operator();
ALTER TABLE supplier_returns ALTER COLUMN settlement SET DEFAULT 'WAITING'::character varying;
ALTER TABLE supplier_returns ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE suppliers ALTER COLUMN status SET DEFAULT 'ACTIVE'::character varying;
ALTER TABLE suppliers ALTER COLUMN supplies_whole_bean SET DEFAULT false;
ALTER TABLE suppliers ALTER COLUMN supplies_ground SET DEFAULT false;
ALTER TABLE suppliers ALTER COLUMN supplier_type SET DEFAULT 'LOCAL'::character varying;
ALTER TABLE system_settings ALTER COLUMN updated_at SET DEFAULT now();
ALTER TABLE tier_rewards ALTER COLUMN quantity SET DEFAULT 1;
ALTER TABLE tier_rewards ALTER COLUMN is_active SET DEFAULT true;
ALTER TABLE users ALTER COLUMN status SET DEFAULT 'ACTIVE'::character varying;
ALTER TABLE users ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE users ALTER COLUMN pin_failed_count SET DEFAULT 0;
ALTER TABLE variant_images ALTER COLUMN sort_order SET DEFAULT 0;
ALTER TABLE voucher_campaigns ALTER COLUMN source SET DEFAULT 'MANUAL'::character varying;
ALTER TABLE voucher_campaigns ALTER COLUMN min_order SET DEFAULT 0;
ALTER TABLE voucher_campaigns ALTER COLUMN scope SET DEFAULT 'ALL'::character varying;
ALTER TABLE voucher_campaigns ALTER COLUMN requires_member SET DEFAULT false;
ALTER TABLE voucher_campaigns ALTER COLUMN status SET DEFAULT 'DRAFT'::character varying;
ALTER TABLE voucher_campaigns ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE voucher_campaigns ALTER COLUMN updated_at SET DEFAULT now();
ALTER TABLE voucher_redemptions ALTER COLUMN status SET DEFAULT 'HELD'::character varying;
ALTER TABLE voucher_redemptions ALTER COLUMN operator_id SET DEFAULT fn_current_operator();
ALTER TABLE voucher_redemptions ALTER COLUMN created_at SET DEFAULT now();
ALTER TABLE voucher_redemptions ALTER COLUMN updated_at SET DEFAULT now();
ALTER TABLE vouchers ALTER COLUMN status SET DEFAULT 'ACTIVE'::character varying;
ALTER TABLE vouchers ALTER COLUMN issue_reason SET DEFAULT 'MANUAL'::character varying;
ALTER TABLE vouchers ALTER COLUMN issued_at SET DEFAULT now();
ALTER SEQUENCE flavor_score_rules_rule_id_seq OWNED BY flavor_score_rules.rule_id;

-- ---------------------------------------------------------------- KHÓA CHÍNH / UNIQUE / CHECK
ALTER TABLE altitude_bands ADD CONSTRAINT altitude_bands_min_m_key UNIQUE (min_m);
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_disposal_id_lot_id_key UNIQUE (disposal_id, lot_id);
ALTER TABLE disposal_reasons ADD CONSTRAINT disposal_reasons_reason_code_key UNIQUE (reason_code);
ALTER TABLE email_logs ADD CONSTRAINT email_logs_provider_message_id_key UNIQUE (provider_message_id);
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_table_code_match_code_key UNIQUE (table_code, match_code);
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_table_code_sort_order_key UNIQUE (table_code, sort_order);
ALTER TABLE grind_sizes ADD CONSTRAINT grind_sizes_grind_code_key UNIQUE (grind_code);
ALTER TABLE grind_sizes ADD CONSTRAINT grind_sizes_sort_order_key UNIQUE (sort_order);
ALTER TABLE holiday_campaigns ADD CONSTRAINT holiday_campaigns_campaign_id_key UNIQUE (campaign_id);
ALTER TABLE holidays ADD CONSTRAINT holidays_holiday_code_key UNIQUE (holiday_code);
ALTER TABLE lots ADD CONSTRAINT lots_lot_code_key UNIQUE (lot_code);
ALTER TABLE membership_tiers ADD CONSTRAINT membership_tiers_sort_order_key UNIQUE (sort_order);
ALTER TABLE membership_tiers ADD CONSTRAINT membership_tiers_tier_code_key UNIQUE (tier_code);
ALTER TABLE membership_tiers ADD CONSTRAINT uq_tier_min_spend UNIQUE (min_spend);
ALTER TABLE operators ADD CONSTRAINT operators_operator_code_key UNIQUE (operator_code);
ALTER TABLE operators ADD CONSTRAINT operators_user_id_key UNIQUE (user_id);
ALTER TABLE password_reset_tokens ADD CONSTRAINT password_reset_tokens_token_hash_key UNIQUE (token_hash);
ALTER TABLE payment_gateway_transactions ADD CONSTRAINT payment_gateway_transactions_txn_ref_key UNIQUE (txn_ref);
ALTER TABLE payment_methods ADD CONSTRAINT payment_methods_method_code_key UNIQUE (method_code);
ALTER TABLE permissions ADD CONSTRAINT permissions_permission_code_key UNIQUE (permission_code);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_variant_code_key UNIQUE (variant_code);
ALTER TABLE products ADD CONSTRAINT products_product_code_key UNIQUE (product_code);
ALTER TABLE products ADD CONSTRAINT products_qr_token_key UNIQUE (qr_token);
ALTER TABLE products ADD CONSTRAINT products_short_code_key UNIQUE (short_code);
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_purchase_invoice_id_line_no_key UNIQUE (purchase_invoice_id, line_no);
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_supplier_id_invoice_no_key UNIQUE (supplier_id, invoice_no);
ALTER TABLE roast_levels ADD CONSTRAINT roast_levels_sort_order_key UNIQUE (sort_order);
ALTER TABLE roles ADD CONSTRAINT roles_role_code_key UNIQUE (role_code);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_invoice_no_key UNIQUE (invoice_no);
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_sales_line_id_lot_id_key UNIQUE (sales_line_id, lot_id);
ALTER TABLE sales_return_images ADD CONSTRAINT sales_return_images_public_id_key UNIQUE (public_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_return_alloc_cond_key UNIQUE (sales_return_id, allocation_id, item_condition);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_return_no_key UNIQUE (return_no);
ALTER TABLE stock_count_lines ADD CONSTRAINT stock_count_lines_stock_count_id_lot_id_key UNIQUE (stock_count_id, lot_id);
ALTER TABLE supplier_item_mappings ADD CONSTRAINT supplier_item_mappings_supplier_id_supplier_item_code_key UNIQUE (supplier_id, supplier_item_code);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_return_no_key UNIQUE (return_no);
ALTER TABLE suppliers ADD CONSTRAINT suppliers_supplier_code_key UNIQUE (supplier_code);
ALTER TABLE suppliers ADD CONSTRAINT suppliers_tax_code_key UNIQUE (tax_code);
ALTER TABLE tier_rewards ADD CONSTRAINT uq_tier_reward UNIQUE (tier_id, campaign_id);
ALTER TABLE users ADD CONSTRAINT users_email_key UNIQUE (email);
ALTER TABLE users ADD CONSTRAINT users_username_key UNIQUE (username);
ALTER TABLE variant_images ADD CONSTRAINT variant_images_public_id_key UNIQUE (public_id);
ALTER TABLE variant_images ADD CONSTRAINT variant_images_variant_id_sort_order_key UNIQUE (variant_id, sort_order);
ALTER TABLE voucher_campaign_targets ADD CONSTRAINT uq_vct UNIQUE NULLS NOT DISTINCT (campaign_id, product_id, variant_id);
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_campaign_code_key UNIQUE (campaign_code);
ALTER TABLE vouchers ADD CONSTRAINT vouchers_code_key UNIQUE (code);
ALTER TABLE altitude_bands ADD CONSTRAINT altitude_bands_pkey PRIMARY KEY (band_id);
ALTER TABLE audit_logs ADD CONSTRAINT audit_logs_pkey PRIMARY KEY (audit_id);
ALTER TABLE brew_method_grind_sizes ADD CONSTRAINT brew_method_grind_sizes_pkey PRIMARY KEY (brew_method_id, grind_size_id);
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_pkey PRIMARY KEY (brew_method_id);
ALTER TABLE coffee_species ADD CONSTRAINT coffee_species_pkey PRIMARY KEY (species_id);
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_pkey PRIMARY KEY (variety_id);
ALTER TABLE customer_accounts ADD CONSTRAINT customer_accounts_pkey PRIMARY KEY (customer_id);
ALTER TABLE customer_consents ADD CONSTRAINT customer_consents_pkey PRIMARY KEY (consent_id);
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_pkey PRIMARY KEY (otp_id);
ALTER TABLE customer_tier_history ADD CONSTRAINT customer_tier_history_pkey PRIMARY KEY (history_id);
ALTER TABLE customers ADD CONSTRAINT customers_pkey PRIMARY KEY (customer_id);
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_pkey PRIMARY KEY (disposal_line_id);
ALTER TABLE disposal_reasons ADD CONSTRAINT disposal_reasons_pkey PRIMARY KEY (disposal_reason_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_pkey PRIMARY KEY (disposal_id);
ALTER TABLE email_logs ADD CONSTRAINT email_logs_pkey PRIMARY KEY (email_log_id);
ALTER TABLE flavor_modifiers ADD CONSTRAINT flavor_modifiers_pkey PRIMARY KEY (factor, ref_id);
ALTER TABLE flavor_notes ADD CONSTRAINT flavor_notes_pkey PRIMARY KEY (flavor_note_id);
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_pkey PRIMARY KEY (rule_id);
ALTER TABLE grind_sizes ADD CONSTRAINT grind_sizes_pkey PRIMARY KEY (grind_size_id);
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_pkey PRIMARY KEY (region_id);
ALTER TABLE holiday_campaigns ADD CONSTRAINT holiday_campaigns_pkey PRIMARY KEY (holiday_id, year);
ALTER TABLE holidays ADD CONSTRAINT holidays_pkey PRIMARY KEY (holiday_id);
ALTER TABLE login_histories ADD CONSTRAINT login_histories_pkey PRIMARY KEY (login_id);
ALTER TABLE lot_price_histories ADD CONSTRAINT lot_price_histories_pkey PRIMARY KEY (lot_price_id);
ALTER TABLE lots ADD CONSTRAINT lots_pkey PRIMARY KEY (lot_id);
ALTER TABLE membership_tiers ADD CONSTRAINT membership_tiers_pkey PRIMARY KEY (tier_id);
ALTER TABLE notification_reads ADD CONSTRAINT notification_reads_pkey PRIMARY KEY (notification_id, user_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_pkey PRIMARY KEY (notification_id);
ALTER TABLE operators ADD CONSTRAINT operators_pkey PRIMARY KEY (operator_id);
ALTER TABLE password_reset_tokens ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (token_id);
ALTER TABLE payment_gateway_logs ADD CONSTRAINT payment_gateway_logs_pkey PRIMARY KEY (log_id);
ALTER TABLE payment_gateway_transactions ADD CONSTRAINT payment_gateway_transactions_pkey PRIMARY KEY (payment_id);
ALTER TABLE payment_methods ADD CONSTRAINT payment_methods_pkey PRIMARY KEY (payment_method_id);
ALTER TABLE payments ADD CONSTRAINT payments_pkey PRIMARY KEY (payment_id);
ALTER TABLE permissions ADD CONSTRAINT permissions_pkey PRIMARY KEY (permission_id);
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_pkey PRIMARY KEY (process_id);
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_pkey PRIMARY KEY (product_id, component_no);
ALTER TABLE product_suppliers ADD CONSTRAINT product_suppliers_pkey PRIMARY KEY (product_id, supplier_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_pkey PRIMARY KEY (variant_id);
ALTER TABLE products ADD CONSTRAINT products_pkey PRIMARY KEY (product_id);
ALTER TABLE provinces ADD CONSTRAINT provinces_pkey PRIMARY KEY (province_id);
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_pkey PRIMARY KEY (purchase_line_id);
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_pkey PRIMARY KEY (purchase_invoice_id);
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_pkey PRIMARY KEY (report_id);
ALTER TABLE refund_proofs ADD CONSTRAINT refund_proofs_pkey PRIMARY KEY (payment_id);
ALTER TABLE roast_levels ADD CONSTRAINT roast_levels_pkey PRIMARY KEY (roast_level_id);
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_pkey PRIMARY KEY (role_id, permission_id);
ALTER TABLE roles ADD CONSTRAINT roles_pkey PRIMARY KEY (role_id);
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_pkey PRIMARY KEY (sales_line_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_pkey PRIMARY KEY (sales_invoice_id);
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_pkey PRIMARY KEY (allocation_id);
ALTER TABLE sales_return_images ADD CONSTRAINT sales_return_images_pkey PRIMARY KEY (image_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_pkey PRIMARY KEY (return_line_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_pkey PRIMARY KEY (sales_return_id);
ALTER TABLE stock_count_lines ADD CONSTRAINT stock_count_lines_pkey PRIMARY KEY (count_line_id);
ALTER TABLE stock_counts ADD CONSTRAINT stock_counts_pkey PRIMARY KEY (stock_count_id);
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_pkey PRIMARY KEY (movement_id);
ALTER TABLE supplier_grind_sizes ADD CONSTRAINT supplier_grind_sizes_pkey PRIMARY KEY (supplier_id, grind_size_id);
ALTER TABLE supplier_item_mappings ADD CONSTRAINT supplier_item_mappings_pkey PRIMARY KEY (mapping_id);
ALTER TABLE supplier_processes ADD CONSTRAINT supplier_processes_pkey PRIMARY KEY (supplier_id, process_id);
ALTER TABLE supplier_regions ADD CONSTRAINT supplier_regions_pkey PRIMARY KEY (supplier_id, region_id);
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_pkey PRIMARY KEY (supplier_return_line_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_pkey PRIMARY KEY (supplier_return_id);
ALTER TABLE supplier_roast_levels ADD CONSTRAINT supplier_roast_levels_pkey PRIMARY KEY (supplier_id, roast_level_id);
ALTER TABLE supplier_species ADD CONSTRAINT supplier_species_pkey PRIMARY KEY (supplier_id, species_id);
ALTER TABLE supplier_varieties ADD CONSTRAINT supplier_varieties_pkey PRIMARY KEY (supplier_id, variety_id);
ALTER TABLE suppliers ADD CONSTRAINT suppliers_pkey PRIMARY KEY (supplier_id);
ALTER TABLE system_settings ADD CONSTRAINT system_settings_pkey PRIMARY KEY (setting_key);
ALTER TABLE tier_rewards ADD CONSTRAINT tier_rewards_pkey PRIMARY KEY (tier_reward_id);
ALTER TABLE users ADD CONSTRAINT users_pkey PRIMARY KEY (user_id);
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_pkey PRIMARY KEY (variant_id, component_no);
ALTER TABLE variant_brew_methods ADD CONSTRAINT variant_brew_methods_pkey PRIMARY KEY (variant_id, brew_method_id);
ALTER TABLE variant_flavor_notes ADD CONSTRAINT variant_flavor_notes_pkey PRIMARY KEY (variant_id, flavor_note_id);
ALTER TABLE variant_images ADD CONSTRAINT variant_images_pkey PRIMARY KEY (image_id);
ALTER TABLE variant_weight_min_stock ADD CONSTRAINT variant_weight_min_stock_pkey PRIMARY KEY (variant_id, weight_g);
ALTER TABLE voucher_campaign_targets ADD CONSTRAINT voucher_campaign_targets_pkey PRIMARY KEY (target_id);
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_pkey PRIMARY KEY (campaign_id);
ALTER TABLE voucher_line_allocations ADD CONSTRAINT voucher_line_allocations_pkey PRIMARY KEY (redemption_id, sales_line_id);
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_pkey PRIMARY KEY (redemption_id);
ALTER TABLE vouchers ADD CONSTRAINT vouchers_pkey PRIMARY KEY (voucher_id);
ALTER TABLE wards ADD CONSTRAINT wards_pkey PRIMARY KEY (ward_code);
ALTER TABLE altitude_bands ADD CONSTRAINT altitude_bands_min_m_check CHECK (((min_m >= 0) AND (min_m <= 9000)));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_cup_acidity_check CHECK (((cup_acidity)::text = ANY ((ARRAY['LOW'::character varying, 'MID'::character varying, 'HIGH'::character varying])::text[])));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_cup_body_check CHECK (((cup_body)::text = ANY ((ARRAY['LOW'::character varying, 'MID'::character varying, 'HIGH'::character varying])::text[])));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_cup_clarity_check CHECK (((cup_clarity)::text = ANY ((ARRAY['LOW'::character varying, 'MID'::character varying, 'HIGH'::character varying])::text[])));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_extract_seconds_max_check CHECK ((extract_seconds_max > 0));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_extract_seconds_min_check CHECK ((extract_seconds_min > 0));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_filter_type_check CHECK (((filter_type)::text = ANY ((ARRAY['PHIN'::character varying, 'PAPER'::character varying, 'METAL_MESH'::character varying, 'CLOTH'::character varying, 'NONE'::character varying])::text[])));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_pressure_check CHECK (((pressure)::text = ANY ((ARRAY['NONE'::character varying, 'MANUAL'::character varying, 'STEAM'::character varying, 'PUMP'::character varying])::text[])));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_ratio_water_check CHECK (((ratio_water > (0)::numeric) AND (ratio_water <= (100)::numeric)));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_temp_max_c_check CHECK (((temp_max_c >= 0) AND (temp_max_c <= 100)));
ALTER TABLE brew_methods ADD CONSTRAINT brew_methods_temp_min_c_check CHECK (((temp_min_c >= 0) AND (temp_min_c <= 100)));
ALTER TABLE coffee_species ADD CONSTRAINT coffee_species_altitude_max_m_check CHECK (((altitude_max_m >= 0) AND (altitude_max_m <= 9000)));
ALTER TABLE coffee_species ADD CONSTRAINT coffee_species_altitude_min_m_check CHECK (((altitude_min_m >= 0) AND (altitude_min_m <= 9000)));
ALTER TABLE coffee_species ADD CONSTRAINT coffee_species_bean_shape_check CHECK (((bean_shape)::text = ANY ((ARRAY['LONG_FLAT'::character varying, 'ROUND_SMALL'::character varying, 'LARGE_LONG'::character varying, 'OTHER'::character varying])::text[])));
ALTER TABLE coffee_species ADD CONSTRAINT coffee_species_caffeine_max_pct_check CHECK (((caffeine_max_pct >= (0)::numeric) AND (caffeine_max_pct <= (5)::numeric)));
ALTER TABLE coffee_species ADD CONSTRAINT coffee_species_caffeine_min_pct_check CHECK (((caffeine_min_pct >= (0)::numeric) AND (caffeine_min_pct <= (5)::numeric)));
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_altitude_max_m_check CHECK (((altitude_max_m >= 0) AND (altitude_max_m <= 9000)));
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_altitude_min_m_check CHECK (((altitude_min_m >= 0) AND (altitude_min_m <= 9000)));
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_lineage_check CHECK (((lineage)::text = ANY ((ARRAY['TYPICA'::character varying, 'BOURBON'::character varying, 'TIMOR_HYBRID'::character varying, 'LANDRACE'::character varying, 'SELECTED'::character varying, 'OTHER'::character varying])::text[])));
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_quality_potential_check CHECK (((quality_potential)::text = ANY ((ARRAY['HIGH'::character varying, 'MEDIUM'::character varying, 'LOW'::character varying])::text[])));
ALTER TABLE customer_accounts ADD CONSTRAINT customer_accounts_failed_login_count_check CHECK ((failed_login_count >= 0));
ALTER TABLE customer_consents ADD CONSTRAINT customer_consents_method_check CHECK (((method)::text = ANY ((ARRAY['WEB_SIGNUP'::character varying, 'WEB_PROFILE'::character varying, 'COUNTER'::character varying])::text[])));
ALTER TABLE customer_consents ADD CONSTRAINT customer_consents_purpose_check CHECK (((purpose)::text = ANY ((ARRAY['ACCOUNT'::character varying, 'PROMOTION'::character varying, 'ZALO_MESSAGE'::character varying])::text[])));
ALTER TABLE customer_otps ADD CONSTRAINT ck_otp_expiry CHECK ((expires_at > sent_at));
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_attempt_count_check CHECK ((attempt_count >= 0));
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_channel_check CHECK (((channel)::text = 'SMS'::text));
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_phone_check CHECK (((phone)::text ~ '^0[0-9]{9}$'::text));
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_purpose_check CHECK (((purpose)::text = ANY ((ARRAY['REGISTER'::character varying, 'RESET_PW'::character varying, 'CHANGE_PHONE'::character varying, 'RETURN'::character varying, 'COUNTER_REG'::character varying])::text[])));
ALTER TABLE customer_tier_history ADD CONSTRAINT ck_tier_hist_manual CHECK ((((reason)::text = 'MANUAL'::text) = (changed_by IS NOT NULL)));
ALTER TABLE customer_tier_history ADD CONSTRAINT customer_tier_history_reason_check CHECK (((reason)::text = ANY ((ARRAY['UP'::character varying, 'DOWN'::character varying, 'KEEP'::character varying, 'MANUAL'::character varying, 'REVERT'::character varying, 'RESET'::character varying])::text[])));
ALTER TABLE customers ADD CONSTRAINT ck_customers_deleted CHECK (((((status)::text = 'DELETED'::text) AND (phone IS NULL) AND (display_name IS NULL) AND (email IS NULL) AND (birth_date IS NULL) AND (anonymized_at IS NOT NULL)) OR (((status)::text <> 'DELETED'::text) AND (phone IS NOT NULL) AND (display_name IS NOT NULL) AND (anonymized_at IS NULL))));
ALTER TABLE customers ADD CONSTRAINT ck_customers_phone CHECK (((phone IS NULL) OR ((phone)::text ~ '^0[0-9]{9}$'::text)));
ALTER TABLE customers ADD CONSTRAINT ck_customers_status CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'LOCKED'::character varying, 'DELETED'::character varying])::text[])));
ALTER TABLE customers ADD CONSTRAINT ck_customers_tier CHECK (((tier_id IS NULL) = (tier_since IS NULL)));
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_quantity_check CHECK ((quantity > 0));
ALTER TABLE email_logs ADD CONSTRAINT email_logs_check CHECK ((((status)::text = 'FAILED'::text) OR (error_message IS NULL)));
ALTER TABLE email_logs ADD CONSTRAINT email_logs_status_check CHECK (((status)::text = ANY ((ARRAY['SENT'::character varying, 'FAILED'::character varying])::text[])));
ALTER TABLE flavor_modifiers ADD CONSTRAINT flavor_modifiers_factor_check CHECK (((factor)::text = ANY ((ARRAY['SPECIES'::character varying, 'VARIETY'::character varying, 'PROCESS'::character varying, 'ROAST'::character varying, 'ALTITUDE'::character varying, 'REGION'::character varying])::text[])));
ALTER TABLE flavor_modifiers ADD CONSTRAINT flavor_modifiers_range_check CHECK ((((aroma >= '-3'::integer) AND (aroma <= 3)) AND ((acidity >= '-3'::integer) AND (acidity <= 3)) AND ((sweetness >= '-3'::integer) AND (sweetness <= 3)) AND ((bitterness >= '-3'::integer) AND (bitterness <= 3)) AND ((body >= '-3'::integer) AND (body <= 3)) AND ((aftertaste >= '-3'::integer) AND (aftertaste <= 3))));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_acidity_check CHECK (((acidity >= '-3'::integer) AND (acidity <= 3)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_aftertaste_check CHECK (((aftertaste >= '-3'::integer) AND (aftertaste <= 3)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_aroma_check CHECK (((aroma >= '-3'::integer) AND (aroma <= 3)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_bitterness_check CHECK (((bitterness >= '-3'::integer) AND (bitterness <= 3)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_body_check CHECK (((body >= '-3'::integer) AND (body <= 3)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_check CHECK (((match_code IS NOT NULL) OR (min_value IS NOT NULL) OR (max_value IS NOT NULL)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_check1 CHECK (((min_value IS NULL) OR (max_value IS NULL) OR (min_value < max_value)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_sweetness_check CHECK (((sweetness >= '-3'::integer) AND (sweetness <= 3)));
ALTER TABLE flavor_score_rules ADD CONSTRAINT flavor_score_rules_table_code_check CHECK (((table_code)::text = ANY ((ARRAY['SPECIES_CAFFEINE'::character varying, 'SPECIES_ALTITUDE'::character varying, 'SPECIES_SHAPE'::character varying, 'VARIETY_LINEAGE'::character varying, 'VARIETY_QUALITY'::character varying, 'REGION_TEMP'::character varying, 'REGION_SOIL'::character varying, 'REGION_RAIN'::character varying, 'PROCESS_MUCILAGE'::character varying, 'PROCESS_FERMENT'::character varying, 'PROCESS_FERMENT_HOURS'::character varying, 'PROCESS_DRYING_DAYS'::character varying, 'ROAST_END_TEMP'::character varying])::text[])));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_check CHECK (((altitude_min_m IS NULL) OR (altitude_max_m IS NULL) OR (altitude_min_m <= altitude_max_m)));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_harvest_from_month_check CHECK (((harvest_from_month >= 1) AND (harvest_from_month <= 12)));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_harvest_to_month_check CHECK (((harvest_to_month >= 1) AND (harvest_to_month <= 12)));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_rainfall_mm_check CHECK (((rainfall_mm >= 0) AND (rainfall_mm <= 10000)));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_soil_type_check CHECK (((soil_type)::text = ANY ((ARRAY['BASALT'::character varying, 'FERALIT'::character varying, 'GREY'::character varying, 'ALLUVIAL'::character varying, 'OTHER'::character varying])::text[])));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_temp_max_c_check CHECK (((temp_max_c >= ('-10'::integer)::numeric) AND (temp_max_c <= (50)::numeric)));
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_temp_min_c_check CHECK (((temp_min_c >= ('-10'::integer)::numeric) AND (temp_min_c <= (50)::numeric)));
ALTER TABLE holidays ADD CONSTRAINT ck_holiday_value CHECK ((((discount_type)::text = 'AMOUNT'::text) OR ((discount_value <= (100)::numeric) AND (max_discount > (0)::numeric))));
ALTER TABLE holidays ADD CONSTRAINT holidays_calendar_check CHECK (((calendar)::text = ANY ((ARRAY['SOLAR'::character varying, 'LUNAR'::character varying])::text[])));
ALTER TABLE holidays ADD CONSTRAINT holidays_day_check CHECK (((day >= 1) AND (day <= 31)));
ALTER TABLE holidays ADD CONSTRAINT holidays_discount_type_check CHECK (((discount_type)::text = ANY ((ARRAY['PERCENT'::character varying, 'AMOUNT'::character varying])::text[])));
ALTER TABLE holidays ADD CONSTRAINT holidays_discount_value_check CHECK ((discount_value > (0)::numeric));
ALTER TABLE holidays ADD CONSTRAINT holidays_duration_days_check CHECK (((duration_days >= 0) AND (duration_days <= 30)));
ALTER TABLE holidays ADD CONSTRAINT holidays_lead_days_check CHECK (((lead_days >= 0) AND (lead_days <= 60)));
ALTER TABLE holidays ADD CONSTRAINT holidays_min_order_check CHECK ((min_order >= (0)::numeric));
ALTER TABLE holidays ADD CONSTRAINT holidays_month_check CHECK (((month >= 1) AND (month <= 12)));
ALTER TABLE login_histories ADD CONSTRAINT ck_login_histories_method CHECK (((login_method)::text = ANY ((ARRAY['PASSWORD'::character varying, 'PIN'::character varying])::text[])));
ALTER TABLE login_histories ADD CONSTRAINT login_histories_check CHECK (((user_id IS NULL) = (attempted_username IS NOT NULL)));
ALTER TABLE login_histories ADD CONSTRAINT login_histories_check1 CHECK ((is_success OR (logged_out_at IS NULL)));
ALTER TABLE login_histories ADD CONSTRAINT login_histories_check2 CHECK (((user_id IS NOT NULL) OR (NOT is_success)));
ALTER TABLE lot_price_histories ADD CONSTRAINT ck_lot_price_reason CHECK (((reason)::text = ANY ((ARRAY['Giá nhập thay đổi'::character varying, 'Giá thị trường thay đổi'::character varying, 'Chi phí vận chuyển, đóng gói thay đổi'::character varying, 'Sửa giá đặt nhầm'::character varying, 'Khác'::character varying, 'Giảm giá để xả hàng tồn kho'::character varying, 'Lô cận hạn sử dụng'::character varying, 'Chi phí vận chuyển tăng'::character varying])::text[])));
ALTER TABLE lot_price_histories ADD CONSTRAINT lot_price_histories_sale_price_check CHECK ((sale_price >= (0)::numeric));
ALTER TABLE lots ADD CONSTRAINT ck_lots_grind_date CHECK (((grind_date IS NULL) OR (roast_date IS NULL) OR (grind_date >= roast_date)));
ALTER TABLE lots ADD CONSTRAINT lots_check CHECK (((roast_date IS NULL) OR (roast_date <= expiry_date)));
ALTER TABLE lots ADD CONSTRAINT lots_sale_price_check CHECK (((sale_price IS NULL) OR (sale_price >= (0)::numeric)));
ALTER TABLE lots ADD CONSTRAINT lots_weight_g_check CHECK ((weight_g > 0));
ALTER TABLE membership_tiers ADD CONSTRAINT ck_tier_max_amount CHECK (((max_discount_amount IS NULL) OR (max_discount_amount > (0)::numeric)));
ALTER TABLE membership_tiers ADD CONSTRAINT ck_tier_max_percent CHECK (((max_discount_percent IS NULL) OR ((max_discount_percent > (0)::numeric) AND (max_discount_percent <= (100)::numeric))));
ALTER TABLE membership_tiers ADD CONSTRAINT ck_tier_reset_drop CHECK (((reset_drop >= 0) AND (reset_drop <= 5)));
ALTER TABLE membership_tiers ADD CONSTRAINT membership_tiers_min_spend_check CHECK ((min_spend >= (0)::numeric));
ALTER TABLE notifications ADD CONSTRAINT ck_notif_target CHECK (((((notification_type)::text = ANY ((ARRAY['LOW_STOCK'::character varying, 'OUT_OF_STOCK'::character varying])::text[])) AND (variant_id IS NOT NULL) AND (lot_id IS NULL) AND (sales_return_id IS NULL) AND (qr_report_id IS NULL) AND (payment_id IS NULL)) OR (((notification_type)::text = ANY ((ARRAY['NEAR_EXPIRY'::character varying, 'EXPIRED'::character varying, 'FADING'::character varying, 'STALE'::character varying])::text[])) AND (lot_id IS NOT NULL) AND (variant_id IS NULL) AND (sales_return_id IS NULL) AND (qr_report_id IS NULL) AND (payment_id IS NULL)) OR (((notification_type)::text = ANY ((ARRAY['RETURN_REQ'::character varying, 'DEFECT_ITEM'::character varying])::text[])) AND (sales_return_id IS NOT NULL) AND (lot_id IS NULL) AND (variant_id IS NULL) AND (qr_report_id IS NULL) AND (payment_id IS NULL)) OR (((notification_type)::text = 'QR_REPORT'::text) AND (qr_report_id IS NOT NULL) AND (lot_id IS NULL) AND (variant_id IS NULL) AND (sales_return_id IS NULL) AND (payment_id IS NULL)) OR (((notification_type)::text = 'LATE_PAYMENT'::text) AND (payment_id IS NOT NULL) AND (lot_id IS NULL) AND (variant_id IS NULL) AND (sales_return_id IS NULL) AND (qr_report_id IS NULL)) OR (((notification_type)::text = 'ACTIVITY'::text) AND (category IS NOT NULL) AND (lot_id IS NULL) AND (variant_id IS NULL) AND (sales_return_id IS NULL) AND (qr_report_id IS NULL) AND (payment_id IS NULL))));
ALTER TABLE notifications ADD CONSTRAINT ck_notif_type CHECK (((notification_type)::text = ANY ((ARRAY['NEAR_EXPIRY'::character varying, 'EXPIRED'::character varying, 'LOW_STOCK'::character varying, 'OUT_OF_STOCK'::character varying, 'RETURN_REQ'::character varying, 'DEFECT_ITEM'::character varying, 'QR_REPORT'::character varying, 'LATE_PAYMENT'::character varying, 'ACTIVITY'::character varying, 'FADING'::character varying, 'STALE'::character varying])::text[])));
ALTER TABLE notifications ADD CONSTRAINT notifications_weight_g_check CHECK ((weight_g > 0));
ALTER TABLE operators ADD CONSTRAINT ck_operators_active CHECK ((is_active = (deactivated_at IS NULL)));
ALTER TABLE operators ADD CONSTRAINT ck_operators_pin CHECK (((user_id IS NULL) = ((pin_hmac IS NOT NULL) AND (pin_set_at IS NOT NULL))));
ALTER TABLE operators ADD CONSTRAINT ck_operators_pin_hex CHECK (((pin_hmac IS NULL) OR ((pin_hmac)::text ~ '^[0-9a-f]{64}$'::text)));
ALTER TABLE payment_gateway_logs ADD CONSTRAINT ck_gateway_logs_source CHECK (((source)::text = ANY ((ARRAY['WEBHOOK'::character varying, 'API'::character varying, 'IPN'::character varying, 'RETURN'::character varying])::text[])));
ALTER TABLE payments ADD CONSTRAINT ck_payments_cash CHECK (((cash_received IS NULL) = (change_amount IS NULL)));
ALTER TABLE payments ADD CONSTRAINT ck_payments_cash_calc CHECK (((cash_received IS NULL) OR (((payment_kind)::text = 'CHARGE'::text) AND (cash_received >= amount) AND (change_amount = (cash_received - amount)))));
ALTER TABLE payments ADD CONSTRAINT payments_amount_check CHECK ((amount > (0)::numeric));
ALTER TABLE payments ADD CONSTRAINT payments_check CHECK ((((status)::text = 'SUCCESS'::text) = (paid_at IS NOT NULL)));
ALTER TABLE payments ADD CONSTRAINT payments_check1 CHECK (((sales_return_id IS NULL) OR ((payment_kind)::text = 'REFUND'::text)));
ALTER TABLE payments ADD CONSTRAINT payments_payment_kind_check CHECK (((payment_kind)::text = ANY ((ARRAY['CHARGE'::character varying, 'REFUND'::character varying])::text[])));
ALTER TABLE payments ADD CONSTRAINT payments_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'SUCCESS'::character varying, 'FAILED'::character varying, 'CANCELLED'::character varying])::text[])));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_drying_days_max_check CHECK (((drying_days_max >= 0) AND (drying_days_max <= 365)));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_drying_days_min_check CHECK (((drying_days_min >= 0) AND (drying_days_min <= 365)));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_ferment_hours_max_check CHECK (((ferment_hours_max >= 0) AND (ferment_hours_max <= 1000)));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_ferment_hours_min_check CHECK (((ferment_hours_min >= 0) AND (ferment_hours_min <= 1000)));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_fermentation_check CHECK (((fermentation)::text = ANY ((ARRAY['NONE'::character varying, 'AEROBIC'::character varying, 'ANAEROBIC'::character varying, 'CARBONIC'::character varying, 'YEAST'::character varying])::text[])));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_mucilage_check CHECK (((mucilage)::text = ANY ((ARRAY['NONE'::character varying, 'LOW'::character varying, 'MEDIUM'::character varying, 'HIGH'::character varying, 'FULL'::character varying, 'WHOLE_CHERRY'::character varying])::text[])));
ALTER TABLE processing_methods ADD CONSTRAINT processing_methods_process_group_check CHECK (((process_group)::text = ANY ((ARRAY['WASHED'::character varying, 'NATURAL'::character varying, 'SEMI'::character varying, 'CONTROLLED'::character varying])::text[])));
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_percent_check CHECK (((percent > (0)::numeric) AND (percent <= (100)::numeric)));
ALTER TABLE product_variants ADD CONSTRAINT ck_variant_grind CHECK ((((status)::text = 'DRAFT'::text) OR (grind_size_id IS NOT NULL)));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_acidity_score_check CHECK (((acidity_score >= 1) AND (acidity_score <= 10)));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_aftertaste_score_check CHECK (((aftertaste_score >= 1) AND (aftertaste_score <= 10)));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_aroma_score_check CHECK (((aroma_score >= 1) AND (aroma_score <= 10)));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_bitterness_score_check CHECK (((bitterness_score >= 1) AND (bitterness_score <= 10)));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_body_score_check CHECK (((body_score >= 1) AND (body_score <= 10)));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])));
ALTER TABLE product_variants ADD CONSTRAINT product_variants_sweetness_score_check CHECK (((sweetness_score >= 1) AND (sweetness_score <= 10)));
ALTER TABLE products ADD CONSTRAINT ck_product_type CHECK (((product_type)::text = ANY ((ARRAY['SINGLE'::character varying, 'BLEND'::character varying])::text[])));
ALTER TABLE products ADD CONSTRAINT products_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])));
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT ck_pil_discount CHECK (((discount_amount >= (0)::numeric) AND (discount_amount <= ((quantity)::numeric * unit_cost))));
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_quantity_check CHECK ((quantity > 0));
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_unit_cost_check CHECK ((unit_cost >= (0)::numeric));
ALTER TABLE purchase_invoices ADD CONSTRAINT ck_pi_paper_total CHECK (((paper_total IS NULL) OR (paper_total >= (0)::numeric)));
ALTER TABLE purchase_invoices ADD CONSTRAINT ck_purchase_invoices_image_sha256 CHECK (((invoice_image_sha256 IS NULL) OR (invoice_image_sha256 ~ '^[0-9a-f]{64}$'::text)));
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_check CHECK ((((status)::text = 'CONFIRMED'::text) = (confirmed_at IS NOT NULL)));
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_input_method_check CHECK (((input_method)::text = ANY ((ARRAY['QR'::character varying, 'LOOKUP'::character varying, 'MANUAL'::character varying, 'OPENING'::character varying, 'AI'::character varying])::text[])));
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'CONFIRMED'::character varying, 'CANCELLED'::character varying])::text[])));
ALTER TABLE qr_invalid_reports ADD CONSTRAINT ck_qr_reports_reason CHECK (((reason)::text = ANY ((ARRAY['NOT_FOUND'::character varying, 'INACTIVE'::character varying, 'WRONG_INFO'::character varying, 'OTHER'::character varying])::text[])));
ALTER TABLE qr_invalid_reports ADD CONSTRAINT ck_qr_reports_resolve CHECK ((((status)::text = 'RESOLVED'::text) = ((resolved_by IS NOT NULL) AND (resolved_at IS NOT NULL))));
ALTER TABLE qr_invalid_reports ADD CONSTRAINT ck_qr_reports_status CHECK (((status)::text = ANY ((ARRAY['NEW'::character varying, 'RESOLVED'::character varying])::text[])));
ALTER TABLE refund_proofs ADD CONSTRAINT ck_refund_proofs_bank CHECK (((bank_txn_ref IS NULL) OR ((bank_name IS NOT NULL) AND (account_last4 IS NOT NULL) AND (account_holder IS NOT NULL) AND (image_url IS NOT NULL))));
ALTER TABLE refund_proofs ADD CONSTRAINT ck_refund_proofs_last4 CHECK (((account_last4 IS NULL) OR ((account_last4)::text ~ '^[0-9]{4}$'::text)));
ALTER TABLE refund_proofs ADD CONSTRAINT ck_refund_proofs_phone CHECK (((receiver_phone)::text ~ '^(\+84|0)[0-9]{9,10}$'::text));
ALTER TABLE roast_levels ADD CONSTRAINT roast_levels_end_temp_max_c_check CHECK (((end_temp_max_c >= 100) AND (end_temp_max_c <= 300)));
ALTER TABLE roast_levels ADD CONSTRAINT roast_levels_end_temp_min_c_check CHECK (((end_temp_min_c >= 100) AND (end_temp_min_c <= 300)));
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_markdown_pct_check CHECK (((markdown_pct IS NULL) OR ((markdown_pct >= 1) AND (markdown_pct <= 90))));
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_quantity_check CHECK ((quantity > 0));
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_unit_price_check CHECK ((unit_price >= (0)::numeric));
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_weight_g_check CHECK ((weight_g > 0));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_cancelled CHECK ((((order_status)::text <> 'CANCELLED'::text) OR ((confirmed_at IS NULL) AND ((payment_status)::text = 'UNPAID'::text) AND ((return_status)::text = 'NONE'::text))));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_claim_token CHECK (((claim_token_hash IS NULL) = (claim_expires_at IS NULL)));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_completed CHECK ((((order_status)::text <> 'COMPLETED'::text) OR (confirmed_at IS NOT NULL)));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_customer_link CHECK ((((customer_id IS NULL) AND (customer_linked_at IS NULL) AND (customer_link_method IS NULL)) OR ((customer_id IS NOT NULL) AND (customer_linked_at IS NOT NULL) AND ((customer_link_method)::text = ANY ((ARRAY['COUNTER'::character varying, 'QR_CLAIM'::character varying])::text[])))));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_discount CHECK (((discount_amount >= (0)::numeric) AND (discount_reclaim >= (0)::numeric)));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_draft CHECK ((((order_status)::text <> 'DRAFT'::text) OR ((confirmed_at IS NULL) AND ((return_status)::text = 'NONE'::text) AND ((refund_status)::text = 'NONE'::text) AND (NOT (has_exchange OR has_return OR has_defect OR has_rejected_return)))));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_order_status CHECK (((order_status)::text = ANY ((ARRAY['DRAFT'::character varying, 'COMPLETED'::character varying, 'CANCELLED'::character varying])::text[])));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_payment_status CHECK (((payment_status)::text = ANY ((ARRAY['UNPAID'::character varying, 'PARTIALLY_PAID'::character varying, 'PAID'::character varying, 'OVERPAID'::character varying])::text[])));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_refund_status CHECK (((refund_status)::text = ANY ((ARRAY['NONE'::character varying, 'PARTIAL'::character varying, 'FULL'::character varying])::text[])));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_reserve_source CHECK (((reserve_source IS NULL) OR ((reserve_source)::text = ANY ((ARRAY['COUNTER'::character varying, 'MEMBER'::character varying])::text[]))));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_return_flags CHECK ((((return_status)::text = 'NONE'::text) = (NOT (has_exchange OR has_return))));
ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_return_status CHECK (((return_status)::text = ANY ((ARRAY['NONE'::character varying, 'PARTIAL'::character varying, 'FULL'::character varying])::text[])));
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_check CHECK ((((order_status)::text = 'CANCELLED'::text) = ((cancelled_at IS NOT NULL) AND (cancelled_by IS NOT NULL) AND (is_restocked IS NOT NULL))));
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_print_count_check CHECK ((print_count >= 0));
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_quantity_check CHECK ((quantity > 0));
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_scanned_check CHECK (((scanned_qty >= 0) AND (scanned_qty <= quantity)));
ALTER TABLE sales_return_images ADD CONSTRAINT sales_return_images_bag_no_check CHECK ((bag_no > 0));
ALTER TABLE sales_return_lines ADD CONSTRAINT ck_srl_discount_share CHECK ((discount_share >= (0)::numeric));
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_check CHECK ((((item_condition)::text = 'DEFECTIVE'::text) = (defect_status IS NOT NULL)));
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_check1 CHECK ((((defect_status)::text = 'DISPOSED'::text) = (disposal_id IS NOT NULL)));
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_check2 CHECK ((((defect_status)::text = ANY ((ARRAY['DISPOSED'::character varying, 'RELEASED'::character varying, 'RETURNED'::character varying])::text[])) = ((resolved_by IS NOT NULL) AND (resolved_at IS NOT NULL))));
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_defect_status_check CHECK (((defect_status)::text = ANY ((ARRAY['HOLD'::character varying, 'DISPOSED'::character varying, 'RELEASED'::character varying, 'RETURNED'::character varying])::text[])));
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_item_condition_check CHECK (((item_condition)::text = ANY ((ARRAY['RESALABLE'::character varying, 'DEFECTIVE'::character varying])::text[])));
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_quantity_check CHECK ((quantity > 0));
ALTER TABLE sales_returns ADD CONSTRAINT ck_sr_customer CHECK ((customer_id IS NOT NULL)) NOT VALID;
ALTER TABLE sales_returns ADD CONSTRAINT ck_sr_pickup CHECK (((pickup_status IS NULL) OR (((status)::text = 'REJECTED'::text) AND ((pickup_status)::text = ANY ((ARRAY['WAITING'::character varying, 'PICKED_UP'::character varying, 'ABANDONED'::character varying, 'DESTROYED'::character varying])::text[])))));
ALTER TABLE sales_returns ADD CONSTRAINT ck_sr_pickup_done CHECK (((pickup_status IS NULL) OR ((pickup_status)::text = ANY ((ARRAY['WAITING'::character varying, 'ABANDONED'::character varying])::text[])) OR ((pickup_at IS NOT NULL) AND (pickup_by IS NOT NULL))));
ALTER TABLE sales_returns ADD CONSTRAINT ck_sr_refund_pref CHECK (((refund_pref IS NULL) OR ((refund_pref)::text = ANY ((ARRAY['WAIT'::character varying, 'CASH_LATER'::character varying, 'TRANSFER'::character varying])::text[]))));
ALTER TABLE sales_returns ADD CONSTRAINT ck_sr_voucher CHECK (((voucher_clawback >= (0)::numeric) AND ((voucher_action)::text = ANY ((ARRAY['NONE'::character varying, 'KEEP'::character varying, 'CLAWBACK'::character varying, 'RESTORE'::character varying, 'COMPENSATE'::character varying])::text[]))));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_channel_check CHECK (((channel)::text = ANY ((ARRAY['COUNTER'::character varying, 'AFTER_LEAVE'::character varying])::text[])));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_check1 CHECK ((((channel)::text = 'COUNTER'::text) OR ((status)::text = 'REJECTED'::text) OR (checklist IS NOT NULL)));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_check2 CHECK ((((status)::text = 'PENDING'::text) = ((reviewed_by IS NULL) AND (reviewed_at IS NULL))));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_check3 CHECK ((((request_type)::text = 'EXCHANGE'::text) OR (new_invoice_id IS NULL)));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_check4 CHECK (((new_invoice_id IS NULL) OR (new_invoice_id <> sales_invoice_id)));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_reason_code_check CHECK (((reason_code IS NULL) OR ((reason_code)::text = ANY ((ARRAY['CHANGE_MIND'::character varying, 'EXPIRED'::character varying, 'DEFECT'::character varying, 'WRONG_GRIND'::character varying, 'ADULTERATION'::character varying, 'OTHER'::character varying])::text[]))));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_request_type_check CHECK (((request_type)::text = ANY ((ARRAY['RETURN'::character varying, 'EXCHANGE'::character varying])::text[])));
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_status_check CHECK (((status)::text = ANY ((ARRAY['PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])));
ALTER TABLE stock_count_lines ADD CONSTRAINT stock_count_lines_check CHECK ((counted_qty >= 0));
ALTER TABLE stock_counts ADD CONSTRAINT ck_stock_counts_review CHECK ((((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying])::text[])) = ((reviewed_by IS NULL) AND (reviewed_at IS NULL))));
ALTER TABLE stock_counts ADD CONSTRAINT ck_stock_counts_status CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'PENDING'::character varying, 'APPROVED'::character varying, 'REJECTED'::character varying])::text[])));
ALTER TABLE stock_counts ADD CONSTRAINT stock_counts_count_type_check CHECK (((count_type)::text = ANY ((ARRAY['COUNT'::character varying, 'ADJUSTMENT'::character varying])::text[])));
ALTER TABLE stock_movements ADD CONSTRAINT ck_movements_refs CHECK (((((movement_type)::text = 'IMPORT'::text) AND (quantity_change > 0) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'SALE'::text) AND (quantity_change < 0) AND (sales_invoice_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'SALE_RETURN'::text) AND (quantity_change > 0) AND (sales_invoice_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'DEFECT_HOLD'::text) AND (quantity_change < 0) AND (sales_invoice_id IS NOT NULL) AND (sales_return_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'DEFECT_RELEASE'::text) AND (quantity_change > 0) AND (sales_invoice_id IS NOT NULL) AND (sales_return_id IS NOT NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'DISPOSAL'::text) AND (quantity_change < 0) AND (disposal_id IS NOT NULL) AND (sales_invoice_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'ADJUSTMENT'::text) AND (stock_count_id IS NOT NULL) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL)) OR (((movement_type)::text = 'SUPPLIER_RETURN'::text) AND (quantity_change < 0) AND (supplier_return_id IS NOT NULL) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL)) OR (((movement_type)::text = 'LOT_SPLIT'::text) AND (sales_invoice_id IS NULL) AND (disposal_id IS NULL) AND (stock_count_id IS NULL) AND (supplier_return_id IS NULL))));
ALTER TABLE stock_movements ADD CONSTRAINT ck_movements_return CHECK (((sales_return_id IS NULL) OR ((movement_type)::text = ANY ((ARRAY['SALE_RETURN'::character varying, 'DEFECT_HOLD'::character varying, 'DEFECT_RELEASE'::character varying])::text[]))));
ALTER TABLE stock_movements ADD CONSTRAINT ck_movements_supplier_return CHECK (((supplier_return_id IS NULL) OR ((movement_type)::text = 'SUPPLIER_RETURN'::text)));
ALTER TABLE stock_movements ADD CONSTRAINT ck_movements_type CHECK (((movement_type)::text = ANY ((ARRAY['IMPORT'::character varying, 'SALE'::character varying, 'SALE_RETURN'::character varying, 'DEFECT_HOLD'::character varying, 'DEFECT_RELEASE'::character varying, 'DISPOSAL'::character varying, 'ADJUSTMENT'::character varying, 'SUPPLIER_RETURN'::character varying, 'LOT_SPLIT'::character varying])::text[])));
ALTER TABLE stock_movements ADD CONSTRAINT stock_movements_quantity_change_check CHECK ((quantity_change <> 0));
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_quantity_check CHECK ((quantity > 0));
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_unit_cost_check CHECK ((unit_cost >= (0)::numeric));
ALTER TABLE supplier_returns ADD CONSTRAINT ck_supplier_returns_settled CHECK ((((settlement)::text = 'WAITING'::text) = ((settled_at IS NULL) AND (settled_by IS NULL))));
ALTER TABLE supplier_returns ADD CONSTRAINT ck_supplier_returns_settlement CHECK (((settlement)::text = ANY ((ARRAY['WAITING'::character varying, 'REFUNDED'::character varying, 'OFFSET'::character varying])::text[])));
ALTER TABLE suppliers ADD CONSTRAINT ck_supplier_type CHECK (((supplier_type)::text = ANY ((ARRAY['LOCAL'::character varying, 'DISTRIBUTOR'::character varying])::text[])));
ALTER TABLE suppliers ADD CONSTRAINT suppliers_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'INACTIVE'::character varying])::text[])));
ALTER TABLE tier_rewards ADD CONSTRAINT tier_rewards_quantity_check CHECK ((quantity > 0));
ALTER TABLE users ADD CONSTRAINT ck_users_pin CHECK (((pin_failed_count >= 0) AND ((pin_hash IS NULL) = (pin_set_at IS NULL))));
ALTER TABLE users ADD CONSTRAINT users_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'LOCKED'::character varying])::text[])));
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_component_no_check CHECK (((component_no >= 1) AND (component_no <= 10)));
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_percent_check CHECK (((percent > (0)::numeric) AND (percent <= (100)::numeric)));
ALTER TABLE variant_weight_min_stock ADD CONSTRAINT variant_weight_min_stock_min_stock_level_check CHECK ((min_stock_level >= 0));
ALTER TABLE variant_weight_min_stock ADD CONSTRAINT variant_weight_min_stock_weight_g_check CHECK ((weight_g > 0));
ALTER TABLE voucher_campaign_targets ADD CONSTRAINT ck_vct_one CHECK (((product_id IS NULL) <> (variant_id IS NULL)));
ALTER TABLE voucher_campaigns ADD CONSTRAINT ck_vc_source CHECK ((((source)::text <> 'WELCOME'::text) OR ((code_type)::text = 'PERSONAL'::text)));
ALTER TABLE voucher_campaigns ADD CONSTRAINT ck_vc_time CHECK ((ends_at > starts_at));
ALTER TABLE voucher_campaigns ADD CONSTRAINT ck_vc_value CHECK (((((discount_type)::text = 'PERCENT'::text) AND (discount_value > (0)::numeric) AND (discount_value <= (100)::numeric) AND (max_discount > (0)::numeric) AND (gift_variant_id IS NULL) AND (gift_quantity IS NULL)) OR (((discount_type)::text = 'AMOUNT'::text) AND (discount_value > (0)::numeric) AND (gift_variant_id IS NULL) AND (gift_quantity IS NULL)) OR (((discount_type)::text = 'GIFT_ITEM'::text) AND (discount_value IS NULL) AND (gift_variant_id IS NOT NULL) AND (gift_quantity > 0))));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_code_type_check CHECK (((code_type)::text = ANY ((ARRAY['SHARED'::character varying, 'PERSONAL'::character varying])::text[])));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_discount_type_check CHECK (((discount_type)::text = ANY ((ARRAY['PERCENT'::character varying, 'AMOUNT'::character varying, 'GIFT_ITEM'::character varying])::text[])));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_min_order_check CHECK ((min_order >= (0)::numeric));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_per_customer_limit_check CHECK ((per_customer_limit > 0));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_scope_check CHECK (((scope)::text = ANY ((ARRAY['ALL'::character varying, 'PRODUCT'::character varying, 'VARIANT'::character varying])::text[])));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_source_check CHECK (((source)::text = ANY ((ARRAY['MANUAL'::character varying, 'TIER_REWARD'::character varying, 'WELCOME'::character varying, 'HOLIDAY'::character varying])::text[])));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_status_check CHECK (((status)::text = ANY ((ARRAY['DRAFT'::character varying, 'ACTIVE'::character varying, 'PAUSED'::character varying, 'ENDED'::character varying])::text[])));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_total_limit_check CHECK ((total_limit > 0));
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_valid_days_after_issue_check CHECK ((valid_days_after_issue > 0));
ALTER TABLE voucher_line_allocations ADD CONSTRAINT voucher_line_allocations_amount_check CHECK ((amount >= (0)::numeric));
ALTER TABLE voucher_line_allocations ADD CONSTRAINT voucher_line_allocations_quantity_check CHECK ((quantity > 0));
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_basis_amount_check CHECK ((basis_amount >= (0)::numeric));
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_discount_amount_check CHECK ((discount_amount >= (0)::numeric));
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_status_check CHECK (((status)::text = ANY ((ARRAY['HELD'::character varying, 'APPLIED'::character varying, 'RELEASED'::character varying, 'RETURNED'::character varying])::text[])));
ALTER TABLE vouchers ADD CONSTRAINT ck_v_revoked CHECK ((((status)::text = 'REVOKED'::text) = (revoked_at IS NOT NULL)));
ALTER TABLE vouchers ADD CONSTRAINT ck_v_shared CHECK ((((issue_reason)::text = 'SHARED_CODE'::text) = (customer_id IS NULL)));
ALTER TABLE vouchers ADD CONSTRAINT ck_v_tier CHECK ((((issue_reason)::text = 'TIER_UP'::text) = (tier_history_id IS NOT NULL)));
ALTER TABLE vouchers ADD CONSTRAINT ck_v_time CHECK ((valid_until > valid_from));
ALTER TABLE vouchers ADD CONSTRAINT vouchers_code_check CHECK (((code)::text = upper((code)::text)));
ALTER TABLE vouchers ADD CONSTRAINT vouchers_issue_reason_check CHECK (((issue_reason)::text = ANY ((ARRAY['MANUAL'::character varying, 'SHARED_CODE'::character varying, 'TIER_UP'::character varying, 'WELCOME'::character varying, 'COMPENSATE'::character varying, 'HOLIDAY'::character varying])::text[])));
ALTER TABLE vouchers ADD CONSTRAINT vouchers_status_check CHECK (((status)::text = ANY ((ARRAY['ACTIVE'::character varying, 'USED'::character varying, 'REVOKED'::character varying])::text[])));
ALTER TABLE wards ADD CONSTRAINT wards_ward_type_check CHECK (((ward_type)::text = ANY ((ARRAY['PHUONG'::character varying, 'XA'::character varying, 'DAC_KHU'::character varying])::text[])));

-- ---------------------------------------------------------------- KHÓA NGOẠI
ALTER TABLE audit_logs ADD CONSTRAINT audit_logs_operator_id_fkey FOREIGN KEY (operator_id) REFERENCES operators(operator_id);
ALTER TABLE audit_logs ADD CONSTRAINT audit_logs_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE brew_method_grind_sizes ADD CONSTRAINT brew_method_grind_sizes_brew_method_id_fkey FOREIGN KEY (brew_method_id) REFERENCES brew_methods(brew_method_id);
ALTER TABLE brew_method_grind_sizes ADD CONSTRAINT brew_method_grind_sizes_grind_size_id_fkey FOREIGN KEY (grind_size_id) REFERENCES grind_sizes(grind_size_id);
ALTER TABLE coffee_varieties ADD CONSTRAINT coffee_varieties_species_id_fkey FOREIGN KEY (species_id) REFERENCES coffee_species(species_id);
ALTER TABLE customer_accounts ADD CONSTRAINT customer_accounts_created_by_user_id_fkey FOREIGN KEY (created_by_user_id) REFERENCES users(user_id);
ALTER TABLE customer_accounts ADD CONSTRAINT customer_accounts_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id) ON DELETE CASCADE;
ALTER TABLE customer_consents ADD CONSTRAINT customer_consents_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id);
ALTER TABLE customer_tier_history ADD CONSTRAINT customer_tier_history_changed_by_fkey FOREIGN KEY (changed_by) REFERENCES users(user_id);
ALTER TABLE customer_tier_history ADD CONSTRAINT customer_tier_history_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id);
ALTER TABLE customer_tier_history ADD CONSTRAINT customer_tier_history_from_tier_id_fkey FOREIGN KEY (from_tier_id) REFERENCES membership_tiers(tier_id);
ALTER TABLE customer_tier_history ADD CONSTRAINT customer_tier_history_to_tier_id_fkey FOREIGN KEY (to_tier_id) REFERENCES membership_tiers(tier_id);
ALTER TABLE customers ADD CONSTRAINT customers_tier_id_fkey FOREIGN KEY (tier_id) REFERENCES membership_tiers(tier_id);
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_disposal_id_fkey FOREIGN KEY (disposal_id) REFERENCES disposals(disposal_id);
ALTER TABLE disposal_lines ADD CONSTRAINT disposal_lines_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE disposals ADD CONSTRAINT disposals_disposal_reason_id_fkey FOREIGN KEY (disposal_reason_id) REFERENCES disposal_reasons(disposal_reason_id);
ALTER TABLE email_logs ADD CONSTRAINT email_logs_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE growing_regions ADD CONSTRAINT growing_regions_province_id_fkey FOREIGN KEY (province_id) REFERENCES provinces(province_id);
ALTER TABLE holiday_campaigns ADD CONSTRAINT holiday_campaigns_campaign_id_fkey FOREIGN KEY (campaign_id) REFERENCES voucher_campaigns(campaign_id) ON DELETE SET NULL;
ALTER TABLE holiday_campaigns ADD CONSTRAINT holiday_campaigns_holiday_id_fkey FOREIGN KEY (holiday_id) REFERENCES holidays(holiday_id);
ALTER TABLE login_histories ADD CONSTRAINT login_histories_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE lot_price_histories ADD CONSTRAINT lot_price_histories_changed_by_fkey FOREIGN KEY (changed_by) REFERENCES users(user_id);
ALTER TABLE lot_price_histories ADD CONSTRAINT lot_price_histories_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE lots ADD CONSTRAINT lots_purchase_line_id_fkey FOREIGN KEY (purchase_line_id) REFERENCES purchase_invoice_lines(purchase_line_id);
ALTER TABLE lots ADD CONSTRAINT lots_split_from_lot_id_fkey FOREIGN KEY (split_from_lot_id) REFERENCES lots(lot_id);
ALTER TABLE notification_reads ADD CONSTRAINT notification_reads_notification_id_fkey FOREIGN KEY (notification_id) REFERENCES notifications(notification_id);
ALTER TABLE notification_reads ADD CONSTRAINT notification_reads_user_id_fkey FOREIGN KEY (user_id) REFERENCES users(user_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_actor_user_id_fkey FOREIGN KEY (actor_user_id) REFERENCES users(user_id) ON DELETE SET NULL;
ALTER TABLE notifications ADD CONSTRAINT notifications_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE notifications ADD CONSTRAINT notifications_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES payments(payment_id) ON DELETE CASCADE;
ALTER TABLE notifications ADD CONSTRAINT notifications_qr_report_id_fkey FOREIGN KEY (qr_report_id) REFERENCES qr_invalid_reports(report_id) NOT VALID;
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
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_process_id_fkey FOREIGN KEY (process_id) REFERENCES processing_methods(process_id);
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id) ON DELETE CASCADE;
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_region_id_fkey FOREIGN KEY (region_id) REFERENCES growing_regions(region_id);
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_species_id_fkey FOREIGN KEY (species_id) REFERENCES coffee_species(species_id);
ALTER TABLE product_blend_components ADD CONSTRAINT product_blend_components_variety_id_fkey FOREIGN KEY (variety_id) REFERENCES coffee_varieties(variety_id);
ALTER TABLE product_suppliers ADD CONSTRAINT product_suppliers_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id) ON DELETE CASCADE;
ALTER TABLE product_suppliers ADD CONSTRAINT product_suppliers_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_grind_size_id_fkey FOREIGN KEY (grind_size_id) REFERENCES grind_sizes(grind_size_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_process_id_fkey FOREIGN KEY (process_id) REFERENCES processing_methods(process_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_region_id_fkey FOREIGN KEY (region_id) REFERENCES growing_regions(region_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_roast_level_id_fkey FOREIGN KEY (roast_level_id) REFERENCES roast_levels(roast_level_id);
ALTER TABLE product_variants ADD CONSTRAINT product_variants_variety_id_fkey FOREIGN KEY (variety_id) REFERENCES coffee_varieties(variety_id);
ALTER TABLE products ADD CONSTRAINT products_region_id_fkey FOREIGN KEY (region_id) REFERENCES growing_regions(region_id);
ALTER TABLE products ADD CONSTRAINT products_species_id_fkey FOREIGN KEY (species_id) REFERENCES coffee_species(species_id);
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_purchase_invoice_id_fkey FOREIGN KEY (purchase_invoice_id) REFERENCES purchase_invoices(purchase_invoice_id);
ALTER TABLE purchase_invoice_lines ADD CONSTRAINT purchase_invoice_lines_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE purchase_invoices ADD CONSTRAINT purchase_invoices_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id);
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_reported_by_fkey FOREIGN KEY (reported_by) REFERENCES users(user_id) ON DELETE SET NULL;
ALTER TABLE qr_invalid_reports ADD CONSTRAINT qr_invalid_reports_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES users(user_id);
ALTER TABLE refund_proofs ADD CONSTRAINT refund_proofs_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE refund_proofs ADD CONSTRAINT refund_proofs_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE refund_proofs ADD CONSTRAINT refund_proofs_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES payments(payment_id) ON DELETE CASCADE;
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_permission_id_fkey FOREIGN KEY (permission_id) REFERENCES permissions(permission_id);
ALTER TABLE role_permissions ADD CONSTRAINT role_permissions_role_id_fkey FOREIGN KEY (role_id) REFERENCES roles(role_id);
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_counter_grind_size_id_fkey FOREIGN KEY (counter_grind_size_id) REFERENCES grind_sizes(grind_size_id);
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_sales_invoice_id_fkey FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE sales_invoice_lines ADD CONSTRAINT sales_invoice_lines_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_cancelled_by_fkey FOREIGN KEY (cancelled_by) REFERENCES users(user_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_cancelled_operator_id_fkey FOREIGN KEY (cancelled_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_confirmed_operator_id_fkey FOREIGN KEY (confirmed_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_invoices ADD CONSTRAINT sales_invoices_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id);
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE sales_line_allocations ADD CONSTRAINT sales_line_allocations_sales_line_id_fkey FOREIGN KEY (sales_line_id) REFERENCES sales_invoice_lines(sales_line_id);
ALTER TABLE sales_return_images ADD CONSTRAINT sales_return_images_return_line_id_fkey FOREIGN KEY (return_line_id) REFERENCES sales_return_lines(return_line_id);
ALTER TABLE sales_return_images ADD CONSTRAINT sales_return_images_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_allocation_id_fkey FOREIGN KEY (allocation_id) REFERENCES sales_line_allocations(allocation_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_disposal_id_fkey FOREIGN KEY (disposal_id) REFERENCES disposals(disposal_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_resolved_by_fkey FOREIGN KEY (resolved_by) REFERENCES users(user_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_resolved_operator_id_fkey FOREIGN KEY (resolved_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_return_lines ADD CONSTRAINT sales_return_lines_sales_return_id_fkey FOREIGN KEY (sales_return_id) REFERENCES sales_returns(sales_return_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_created_operator_id_fkey FOREIGN KEY (created_operator_id) REFERENCES operators(operator_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_new_invoice_id_fkey FOREIGN KEY (new_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_pickup_by_fkey FOREIGN KEY (pickup_by) REFERENCES users(user_id);
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_pickup_operator_id_fkey FOREIGN KEY (pickup_operator_id) REFERENCES operators(operator_id);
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
ALTER TABLE supplier_grind_sizes ADD CONSTRAINT supplier_grind_sizes_grind_size_id_fkey FOREIGN KEY (grind_size_id) REFERENCES grind_sizes(grind_size_id) ON DELETE CASCADE;
ALTER TABLE supplier_grind_sizes ADD CONSTRAINT supplier_grind_sizes_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id) ON DELETE CASCADE;
ALTER TABLE supplier_item_mappings ADD CONSTRAINT supplier_item_mappings_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE supplier_item_mappings ADD CONSTRAINT supplier_item_mappings_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE supplier_processes ADD CONSTRAINT supplier_processes_process_id_fkey FOREIGN KEY (process_id) REFERENCES processing_methods(process_id) ON DELETE CASCADE;
ALTER TABLE supplier_processes ADD CONSTRAINT supplier_processes_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id) ON DELETE CASCADE;
ALTER TABLE supplier_regions ADD CONSTRAINT supplier_regions_region_id_fkey FOREIGN KEY (region_id) REFERENCES growing_regions(region_id) ON DELETE CASCADE;
ALTER TABLE supplier_regions ADD CONSTRAINT supplier_regions_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id) ON DELETE CASCADE;
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_lot_id_fkey FOREIGN KEY (lot_id) REFERENCES lots(lot_id);
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_return_line_id_fkey FOREIGN KEY (return_line_id) REFERENCES sales_return_lines(return_line_id);
ALTER TABLE supplier_return_lines ADD CONSTRAINT supplier_return_lines_supplier_return_id_fkey FOREIGN KEY (supplier_return_id) REFERENCES supplier_returns(supplier_return_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_settled_by_fkey FOREIGN KEY (settled_by) REFERENCES users(user_id);
ALTER TABLE supplier_returns ADD CONSTRAINT supplier_returns_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id);
ALTER TABLE supplier_roast_levels ADD CONSTRAINT supplier_roast_levels_roast_level_id_fkey FOREIGN KEY (roast_level_id) REFERENCES roast_levels(roast_level_id) ON DELETE CASCADE;
ALTER TABLE supplier_roast_levels ADD CONSTRAINT supplier_roast_levels_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id) ON DELETE CASCADE;
ALTER TABLE supplier_species ADD CONSTRAINT supplier_species_species_id_fkey FOREIGN KEY (species_id) REFERENCES coffee_species(species_id) ON DELETE CASCADE;
ALTER TABLE supplier_species ADD CONSTRAINT supplier_species_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id) ON DELETE CASCADE;
ALTER TABLE supplier_varieties ADD CONSTRAINT supplier_varieties_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES suppliers(supplier_id) ON DELETE CASCADE;
ALTER TABLE supplier_varieties ADD CONSTRAINT supplier_varieties_variety_id_fkey FOREIGN KEY (variety_id) REFERENCES coffee_varieties(variety_id) ON DELETE CASCADE;
ALTER TABLE suppliers ADD CONSTRAINT suppliers_province_id_fkey FOREIGN KEY (province_id) REFERENCES provinces(province_id);
ALTER TABLE suppliers ADD CONSTRAINT suppliers_ward_code_fkey FOREIGN KEY (ward_code) REFERENCES wards(ward_code);
ALTER TABLE system_settings ADD CONSTRAINT system_settings_updated_by_fkey FOREIGN KEY (updated_by) REFERENCES users(user_id);
ALTER TABLE tier_rewards ADD CONSTRAINT tier_rewards_campaign_id_fkey FOREIGN KEY (campaign_id) REFERENCES voucher_campaigns(campaign_id);
ALTER TABLE tier_rewards ADD CONSTRAINT tier_rewards_tier_id_fkey FOREIGN KEY (tier_id) REFERENCES membership_tiers(tier_id);
ALTER TABLE users ADD CONSTRAINT users_role_id_fkey FOREIGN KEY (role_id) REFERENCES roles(role_id);
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_process_id_fkey FOREIGN KEY (process_id) REFERENCES processing_methods(process_id);
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_region_id_fkey FOREIGN KEY (region_id) REFERENCES growing_regions(region_id);
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_species_id_fkey FOREIGN KEY (species_id) REFERENCES coffee_species(species_id);
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id) ON DELETE CASCADE;
ALTER TABLE variant_blend_components ADD CONSTRAINT variant_blend_components_variety_id_fkey FOREIGN KEY (variety_id) REFERENCES coffee_varieties(variety_id);
ALTER TABLE variant_brew_methods ADD CONSTRAINT variant_brew_methods_brew_method_id_fkey FOREIGN KEY (brew_method_id) REFERENCES brew_methods(brew_method_id);
ALTER TABLE variant_brew_methods ADD CONSTRAINT variant_brew_methods_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE variant_flavor_notes ADD CONSTRAINT variant_flavor_notes_flavor_note_id_fkey FOREIGN KEY (flavor_note_id) REFERENCES flavor_notes(flavor_note_id);
ALTER TABLE variant_flavor_notes ADD CONSTRAINT variant_flavor_notes_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE variant_images ADD CONSTRAINT variant_images_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE variant_weight_min_stock ADD CONSTRAINT variant_weight_min_stock_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE voucher_campaign_targets ADD CONSTRAINT voucher_campaign_targets_campaign_id_fkey FOREIGN KEY (campaign_id) REFERENCES voucher_campaigns(campaign_id) ON DELETE CASCADE;
ALTER TABLE voucher_campaign_targets ADD CONSTRAINT voucher_campaign_targets_product_id_fkey FOREIGN KEY (product_id) REFERENCES products(product_id);
ALTER TABLE voucher_campaign_targets ADD CONSTRAINT voucher_campaign_targets_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_created_by_fkey FOREIGN KEY (created_by) REFERENCES users(user_id);
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_gift_variant_id_fkey FOREIGN KEY (gift_variant_id) REFERENCES product_variants(variant_id);
ALTER TABLE voucher_line_allocations ADD CONSTRAINT voucher_line_allocations_redemption_id_fkey FOREIGN KEY (redemption_id) REFERENCES voucher_redemptions(redemption_id) ON DELETE CASCADE;
ALTER TABLE voucher_line_allocations ADD CONSTRAINT voucher_line_allocations_sales_line_id_fkey FOREIGN KEY (sales_line_id) REFERENCES sales_invoice_lines(sales_line_id);
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id);
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_operator_id_fkey FOREIGN KEY (operator_id) REFERENCES operators(operator_id);
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_sales_invoice_id_fkey FOREIGN KEY (sales_invoice_id) REFERENCES sales_invoices(sales_invoice_id);
ALTER TABLE voucher_redemptions ADD CONSTRAINT voucher_redemptions_voucher_id_fkey FOREIGN KEY (voucher_id) REFERENCES vouchers(voucher_id);
ALTER TABLE vouchers ADD CONSTRAINT vouchers_campaign_id_fkey FOREIGN KEY (campaign_id) REFERENCES voucher_campaigns(campaign_id);
ALTER TABLE vouchers ADD CONSTRAINT vouchers_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers(customer_id);
ALTER TABLE vouchers ADD CONSTRAINT vouchers_issued_by_fkey FOREIGN KEY (issued_by) REFERENCES users(user_id);
ALTER TABLE vouchers ADD CONSTRAINT vouchers_tier_history_id_fkey FOREIGN KEY (tier_history_id) REFERENCES customer_tier_history(history_id);
ALTER TABLE wards ADD CONSTRAINT wards_province_id_fkey FOREIGN KEY (province_id) REFERENCES provinces(province_id);

-- ---------------------------------------------------------------- INDEX
CREATE INDEX ix_audit_entity ON public.audit_logs USING btree (entity_type, entity_id);
CREATE UNIQUE INDEX ux_brew_methods_method_name_ci ON public.brew_methods USING btree (lower((method_name)::text));
CREATE UNIQUE INDEX ux_coffee_species_species_name_ci ON public.coffee_species USING btree (lower((species_name)::text));
CREATE INDEX ix_coffee_varieties_variety_name_search ON public.coffee_varieties USING gin (f_search_key((variety_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_coffee_varieties_variety_name_ci ON public.coffee_varieties USING btree (lower((variety_name)::text));
CREATE INDEX ix_consents_customer ON public.customer_consents USING btree (customer_id, purpose, created_at DESC);
CREATE INDEX ix_otp_channel_day ON public.customer_otps USING btree (channel, sent_at);
CREATE INDEX ix_otp_phone ON public.customer_otps USING btree (phone, purpose, sent_at DESC);
CREATE INDEX ix_tier_hist_customer ON public.customer_tier_history USING btree (customer_id, created_at DESC);
CREATE INDEX ix_tier_hist_up ON public.customer_tier_history USING btree (customer_id, to_tier_id, created_at DESC) WHERE (((reason)::text = 'UP'::text) AND (reverted_at IS NULL));
CREATE UNIQUE INDEX ux_customers_phone ON public.customers USING btree (phone) WHERE (phone IS NOT NULL);
CREATE INDEX ix_flavor_notes_note_name_search ON public.flavor_notes USING gin (f_search_key((note_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_flavor_notes_note_name_ci ON public.flavor_notes USING btree (lower((note_name)::text));
CREATE UNIQUE INDEX ux_grind_sizes_grind_name_ci ON public.grind_sizes USING btree (lower((grind_name)::text));
CREATE INDEX ix_growing_regions_region_name_search ON public.growing_regions USING gin (f_search_key((region_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_growing_regions_name_ci ON public.growing_regions USING btree (province_id, lower((region_name)::text));
CREATE INDEX ix_login_user ON public.login_histories USING btree (user_id, logged_in_at DESC);
CREATE INDEX ix_lot_price_hist_lot ON public.lot_price_histories USING btree (lot_id, changed_at DESC);
CREATE INDEX ix_lots_expiry ON public.lots USING btree (expiry_date);
CREATE INDEX ix_lots_purchase_line ON public.lots USING btree (purchase_line_id);
CREATE INDEX ix_notif_actor ON public.notifications USING btree (actor_user_id) WHERE (actor_user_id IS NOT NULL);
CREATE INDEX ix_notif_payment ON public.notifications USING btree (payment_id) WHERE (payment_id IS NOT NULL);
CREATE INDEX ix_notif_type_created ON public.notifications USING btree (notification_type, created_at DESC);
CREATE INDEX ix_notifications_created ON public.notifications USING btree (created_at DESC);
CREATE UNIQUE INDEX ux_notif_once_per_day ON public.notifications USING btree (notification_type, COALESCE(lot_id, (0)::bigint), COALESCE(variant_id, 0), COALESCE(weight_g, 0), COALESCE(sales_return_id, (0)::bigint), COALESCE(qr_report_id, (0)::bigint), COALESCE(payment_id, (0)::bigint), (((created_at AT TIME ZONE 'Asia/Ho_Chi_Minh'::text))::date)) WHERE ((notification_type)::text <> 'ACTIVITY'::text);
CREATE UNIQUE INDEX ux_operators_pin_active ON public.operators USING btree (pin_hmac) WHERE (is_active AND (pin_hmac IS NOT NULL));
CREATE INDEX ix_payments_invoice ON public.payments USING btree (sales_invoice_id);
CREATE INDEX ix_payments_operator ON public.payments USING btree (operator_id, paid_at);
CREATE INDEX ix_payments_return ON public.payments USING btree (sales_return_id) WHERE (sales_return_id IS NOT NULL);
CREATE UNIQUE INDEX ux_processing_methods_process_name_ci ON public.processing_methods USING btree (lower((process_name)::text));
CREATE INDEX ix_product_variants_variant_name_search ON public.product_variants USING gin (f_search_key((variant_name)::text) gin_trgm_ops);
CREATE INDEX ix_variants_product ON public.product_variants USING btree (product_id, display_order);
CREATE UNIQUE INDEX ux_variant_attributes ON public.product_variants USING btree (product_id, region_id, variety_id, process_id, roast_level_id, grind_size_id) WHERE ((status)::text <> 'DRAFT'::text);
CREATE INDEX ix_products_product_name_search ON public.products USING gin (f_search_key((product_name)::text) gin_trgm_ops);
CREATE UNIQUE INDEX ux_products_species_region ON public.products USING btree (species_id, region_id) WHERE ((species_id IS NOT NULL) AND (region_id IS NOT NULL));
CREATE UNIQUE INDEX ux_provinces_province_name_ci ON public.provinces USING btree (lower((province_name)::text));
CREATE INDEX ix_pil_variant ON public.purchase_invoice_lines USING btree (variant_id);
CREATE INDEX ix_purchase_invoices_image_sha256 ON public.purchase_invoices USING btree (invoice_image_sha256) WHERE (invoice_image_sha256 IS NOT NULL);
CREATE INDEX ix_qr_reports_status ON public.qr_invalid_reports USING btree (status, reported_at DESC);
CREATE INDEX ix_refund_proofs_phone ON public.refund_proofs USING btree (receiver_phone);
CREATE UNIQUE INDEX ux_refund_proofs_hash ON public.refund_proofs USING btree (image_sha256) WHERE (image_sha256 IS NOT NULL);
CREATE UNIQUE INDEX ux_refund_proofs_txn ON public.refund_proofs USING btree (upper((bank_txn_ref)::text)) WHERE (bank_txn_ref IS NOT NULL);
CREATE UNIQUE INDEX ux_roast_levels_roast_name_ci ON public.roast_levels USING btree (lower((roast_name)::text));
CREATE INDEX ix_sales_lines_variant ON public.sales_invoice_lines USING btree (variant_id);
CREATE UNIQUE INDEX uq_sales_line_variant_weight_price ON public.sales_invoice_lines USING btree (sales_invoice_id, variant_id, COALESCE(weight_g, 0), unit_price);
CREATE INDEX ix_sales_invoices_confirmed_op ON public.sales_invoices USING btree (confirmed_operator_id, confirmed_at);
CREATE INDEX ix_sales_invoices_created ON public.sales_invoices USING btree (created_at);
CREATE INDEX ix_sales_invoices_status ON public.sales_invoices USING btree (order_status, created_at DESC);
CREATE INDEX ix_si_customer ON public.sales_invoices USING btree (customer_id, confirmed_at DESC) WHERE (customer_id IS NOT NULL);
CREATE INDEX ix_si_draft_activity ON public.sales_invoices USING btree (last_activity_at) WHERE ((order_status)::text = 'DRAFT'::text);
CREATE INDEX ix_si_reserved ON public.sales_invoices USING btree (reserved_until) WHERE (reserved_until IS NOT NULL);
CREATE UNIQUE INDEX ux_si_claim_token ON public.sales_invoices USING btree (claim_token_hash) WHERE (claim_token_hash IS NOT NULL);
CREATE INDEX ix_alloc_lot ON public.sales_line_allocations USING btree (lot_id);
CREATE INDEX ix_sri_line ON public.sales_return_images USING btree (return_line_id);
CREATE INDEX ix_return_lines_alloc ON public.sales_return_lines USING btree (allocation_id);
CREATE INDEX ix_return_lines_hold ON public.sales_return_lines USING btree (defect_status) WHERE ((defect_status)::text = 'HOLD'::text);
CREATE INDEX ix_sales_returns_invoice ON public.sales_returns USING btree (sales_invoice_id);
CREATE INDEX ix_sales_returns_status ON public.sales_returns USING btree (status, created_at DESC);
CREATE INDEX ix_sr_customer ON public.sales_returns USING btree (customer_id) WHERE (customer_id IS NOT NULL);
CREATE INDEX ix_sr_pickup ON public.sales_returns USING btree (pickup_status) WHERE ((pickup_status)::text = ANY ((ARRAY['WAITING'::character varying, 'ABANDONED'::character varying])::text[]));
CREATE UNIQUE INDEX ux_sr_new_invoice ON public.sales_returns USING btree (new_invoice_id) WHERE (new_invoice_id IS NOT NULL);
CREATE INDEX ix_movements_lot ON public.stock_movements USING btree (lot_id, occurred_at);
CREATE INDEX ix_movements_supplier_return ON public.stock_movements USING btree (supplier_return_id) WHERE (supplier_return_id IS NOT NULL);
CREATE INDEX ix_supplier_return_lines_lot ON public.supplier_return_lines USING btree (lot_id);
CREATE INDEX ix_supplier_return_lines_return ON public.supplier_return_lines USING btree (supplier_return_id);
CREATE INDEX ix_suppliers_supplier_name_search ON public.suppliers USING gin (f_search_key((supplier_name)::text) gin_trgm_ops);
CREATE INDEX ix_vr_voucher ON public.voucher_redemptions USING btree (voucher_id, status);
CREATE UNIQUE INDEX ux_vr_one_active ON public.voucher_redemptions USING btree (sales_invoice_id) WHERE ((status)::text = ANY ((ARRAY['HELD'::character varying, 'APPLIED'::character varying])::text[]));
CREATE INDEX ix_vouchers_campaign ON public.vouchers USING btree (campaign_id);
CREATE INDEX ix_vouchers_customer ON public.vouchers USING btree (customer_id, status) WHERE (customer_id IS NOT NULL);
CREATE INDEX ix_wards_province ON public.wards USING btree (province_id, ward_name);

-- ---------------------------------------------------------------- VIEW (20, theo thứ tự phụ thuộc)
CREATE OR REPLACE VIEW v_customer_lot_purchases AS
 SELECT si.customer_id,
    a.lot_id,
    lo.lot_code,
    si.sales_invoice_id,
    si.invoice_no,
    si.confirmed_at,
    l.variant_id,
    a.quantity
   FROM (((sales_invoices si
     JOIN sales_invoice_lines l ON ((l.sales_invoice_id = si.sales_invoice_id)))
     JOIN sales_line_allocations a ON ((a.sales_line_id = l.sales_line_id)))
     JOIN lots lo ON ((lo.lot_id = a.lot_id)))
  WHERE ((si.customer_id IS NOT NULL) AND ((si.order_status)::text = 'COMPLETED'::text));

CREATE OR REPLACE VIEW v_customer_reorder AS
 WITH o AS (
         SELECT si.customer_id,
            si.sales_invoice_id,
            si.confirmed_at,
            row_number() OVER (PARTITION BY si.customer_id ORDER BY si.confirmed_at DESC) AS rn,
            count(*) OVER (PARTITION BY si.customer_id) AS orders,
            min(si.confirmed_at) OVER (PARTITION BY si.customer_id) AS first_at,
            ( SELECT COALESCE(sum((a.quantity * lo.weight_g)), (0)::bigint) AS "coalesce"
                   FROM ((sales_invoice_lines l
                     JOIN sales_line_allocations a ON ((a.sales_line_id = l.sales_line_id)))
                     JOIN lots lo ON ((lo.lot_id = a.lot_id)))
                  WHERE (l.sales_invoice_id = si.sales_invoice_id)) AS grams
           FROM sales_invoices si
          WHERE ((si.customer_id IS NOT NULL) AND ((si.order_status)::text = 'COMPLETED'::text) AND (si.confirmed_at IS NOT NULL))
        ), agg AS (
         SELECT o.customer_id,
            max(o.orders) AS orders,
            max(o.first_at) AS first_at,
            max(o.confirmed_at) FILTER (WHERE (o.rn = 1)) AS last_at,
            max(o.sales_invoice_id) FILTER (WHERE (o.rn = 1)) AS last_invoice_id,
            sum(o.grams) FILTER (WHERE (o.rn = 1)) AS last_grams,
            sum(o.grams) FILTER (WHERE (o.rn > 1)) AS before_grams
           FROM o
          GROUP BY o.customer_id
        ), rate AS (
         SELECT agg.customer_id,
            agg.orders,
            agg.first_at,
            agg.last_at,
            agg.last_invoice_id,
            agg.last_grams,
            agg.before_grams,
                CASE
                    WHEN ((agg.orders >= 2) AND (agg.before_grams > (0)::numeric) AND ((agg.last_at - agg.first_at) >= '7 days'::interval)) THEN LEAST((150)::numeric, GREATEST((5)::numeric, (agg.before_grams / (EXTRACT(epoch FROM (agg.last_at - agg.first_at)) / (86400)::numeric))))
                    ELSE (GREATEST(1, fn_fresh_days('reorder.grams_per_day'::text, 15)))::numeric
                END AS grams_per_day
           FROM agg
        )
 SELECT customer_id,
    orders,
    last_invoice_id,
    ((last_at AT TIME ZONE 'Asia/Ho_Chi_Minh'::text))::date AS last_date,
    last_grams,
    round(grams_per_day, 1) AS grams_per_day,
    (GREATEST((5)::numeric, LEAST((120)::numeric, round((last_grams / grams_per_day)))))::integer AS cycle_days,
    (((last_at AT TIME ZONE 'Asia/Ho_Chi_Minh'::text))::date + (GREATEST((5)::numeric, LEAST((120)::numeric, round((last_grams / grams_per_day)))))::integer) AS due_date
   FROM rate r;

CREATE OR REPLACE VIEW v_customer_spend AS
 WITH inv AS (
         SELECT si.customer_id,
            si.sales_invoice_id
           FROM (sales_invoices si
             JOIN customers c_1 ON ((c_1.customer_id = si.customer_id)))
          WHERE (((si.order_status)::text = 'COMPLETED'::text) AND ((c_1.spend_since IS NULL) OR (si.confirmed_at >= c_1.spend_since)))
        ), paid AS (
         SELECT inv.customer_id,
            inv.sales_invoice_id,
            COALESCE(sum(
                CASE
                    WHEN ((p.payment_kind)::text = 'CHARGE'::text) THEN p.amount
                    ELSE (- p.amount)
                END), (0)::numeric) AS v
           FROM (inv
             LEFT JOIN payments p ON (((p.sales_invoice_id = inv.sales_invoice_id) AND ((p.status)::text = 'SUCCESS'::text) AND (NOT (EXISTS ( SELECT 1
                   FROM payment_methods pm
                  WHERE ((pm.payment_method_id = p.payment_method_id) AND ((pm.method_code)::text = 'EXCHANGE_CREDIT'::text))))))))
          GROUP BY inv.customer_id, inv.sales_invoice_id
        ), owed AS (
         SELECT inv.customer_id,
            sum((((rl.quantity)::numeric * sl.unit_price) - COALESCE(rl.discount_share, (0)::numeric))) AS v
           FROM ((((inv
             JOIN sales_returns r ON (((r.sales_invoice_id = inv.sales_invoice_id) AND ((r.request_type)::text = 'RETURN'::text))))
             JOIN sales_return_lines rl ON ((rl.sales_return_id = r.sales_return_id)))
             JOIN sales_line_allocations a ON ((a.allocation_id = rl.allocation_id)))
             JOIN sales_invoice_lines sl ON ((sl.sales_line_id = a.sales_line_id)))
          WHERE (((r.status)::text = 'PENDING'::text) OR (((r.status)::text = 'APPROVED'::text) AND (NOT (EXISTS ( SELECT 1
                   FROM (payments p
                     JOIN payment_methods pm ON ((pm.payment_method_id = p.payment_method_id)))
                  WHERE ((p.sales_return_id = r.sales_return_id) AND ((p.payment_kind)::text = 'REFUND'::text) AND ((p.status)::text = 'SUCCESS'::text) AND ((pm.method_code)::text <> 'EXCHANGE_CREDIT'::text)))))))
          GROUP BY inv.customer_id
        ), agg AS (
         SELECT paid.customer_id,
            sum(paid.v) AS v,
            count(DISTINCT paid.sales_invoice_id) AS n
           FROM paid
          GROUP BY paid.customer_id
        )
 SELECT c.customer_id,
    (GREATEST(((c.spend_base + COALESCE(agg.v, (0)::numeric)) - COALESCE(owed.v, (0)::numeric)), (0)::numeric))::numeric(14,0) AS spend_12m,
    COALESCE(agg.n, (0)::bigint) AS invoice_count
   FROM ((customers c
     LEFT JOIN agg ON ((agg.customer_id = c.customer_id)))
     LEFT JOIN owed ON ((owed.customer_id = c.customer_id)))
  WHERE ((agg.customer_id IS NOT NULL) OR (c.spend_base > (0)::numeric));

CREATE OR REPLACE VIEW v_disposal_losses AS
 SELECT d.disposal_id,
    d.disposed_at,
    d.disposal_reason_id,
    sum(((dl.quantity)::numeric * pil.net_unit_cost)) AS loss_amount
   FROM ((((disposals d
     JOIN disposal_reasons dr ON ((dr.disposal_reason_id = d.disposal_reason_id)))
     JOIN disposal_lines dl ON ((dl.disposal_id = d.disposal_id)))
     JOIN lots l ON ((l.lot_id = dl.lot_id)))
     JOIN purchase_invoice_lines pil ON ((pil.purchase_line_id = l.purchase_line_id)))
  WHERE dr.counts_as_loss
  GROUP BY d.disposal_id;

CREATE OR REPLACE VIEW v_invoice_status_mismatch AS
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

CREATE OR REPLACE VIEW v_lot_freshness AS
 WITH cfg AS (
         SELECT fn_fresh_days('fresh.whole.rest_days'::text, 3) AS w_rest,
            fn_fresh_days('fresh.whole.peak_days'::text, 21) AS w_peak,
            fn_fresh_days('fresh.whole.fade_days'::text, 35) AS w_fade,
            fn_fresh_days('fresh.whole.stop_days'::text, 60) AS w_stop,
            fn_fresh_days('fresh.ground.rest_days'::text, 0) AS g_rest,
            fn_fresh_days('fresh.ground.peak_days'::text, 10) AS g_peak,
            fn_fresh_days('fresh.ground.fade_days'::text, 14) AS g_fade,
            fn_fresh_days('fresh.ground.stop_days'::text, 30) AS g_stop,
            fn_fresh_days('inventory.dispose_before_days'::text, 3) AS dispose_days,
            ((now() AT TIME ZONE 'Asia/Ho_Chi_Minh'::text))::date AS today
        ), base AS (
         SELECT l.lot_id,
            pil.variant_id,
            l.roast_date,
            l.grind_date,
            l.expiry_date,
            COALESCE(g.is_whole_bean, true) AS is_whole_bean,
                CASE
                    WHEN COALESCE(g.is_whole_bean, true) THEN l.roast_date
                    ELSE COALESCE(l.grind_date, l.roast_date)
                END AS base_date,
            cfg.w_rest,
            cfg.w_peak,
            cfg.w_fade,
            cfg.w_stop,
            cfg.g_rest,
            cfg.g_peak,
            cfg.g_fade,
            cfg.g_stop,
            cfg.dispose_days,
            cfg.today
           FROM ((((lots l
             JOIN purchase_invoice_lines pil ON ((pil.purchase_line_id = l.purchase_line_id)))
             LEFT JOIN product_variants v ON ((v.variant_id = pil.variant_id)))
             LEFT JOIN grind_sizes g ON ((g.grind_size_id = v.grind_size_id)))
             CROSS JOIN cfg)
        ), m AS (
         SELECT b.lot_id,
            b.variant_id,
            b.roast_date,
            b.grind_date,
            b.expiry_date,
            b.is_whole_bean,
            b.base_date,
            b.today,
            b.dispose_days,
                CASE
                    WHEN b.is_whole_bean THEN b.w_rest
                    ELSE b.g_rest
                END AS rest_days,
                CASE
                    WHEN b.is_whole_bean THEN b.w_peak
                    ELSE b.g_peak
                END AS peak_days,
                CASE
                    WHEN b.is_whole_bean THEN b.w_fade
                    ELSE b.g_fade
                END AS fade_days,
                CASE
                    WHEN b.is_whole_bean THEN b.w_stop
                    ELSE b.g_stop
                END AS stop_days,
            (b.today - b.base_date) AS age_days
           FROM base b
        )
 SELECT lot_id,
    variant_id,
    is_whole_bean,
    roast_date,
    grind_date,
    base_date,
    age_days,
    rest_days,
    peak_days,
    fade_days,
    stop_days,
        CASE
            WHEN (base_date IS NULL) THEN 'NO_DATE'::text
            WHEN (age_days < rest_days) THEN 'RESTING'::text
            WHEN (age_days <= peak_days) THEN 'PEAK'::text
            WHEN (age_days < fade_days) THEN 'GOOD'::text
            WHEN (age_days < stop_days) THEN 'FADING'::text
            ELSE 'STALE'::text
        END AS freshness,
        CASE
            WHEN (base_date IS NULL) THEN 'Chưa có ngày rang'::text
            WHEN (age_days < rest_days) THEN 'Đang nghỉ'::text
            WHEN (age_days <= peak_days) THEN 'Ngon nhất'::text
            WHEN (age_days < fade_days) THEN 'Còn tốt'::text
            WHEN (age_days < stop_days) THEN 'Giảm hương'::text
            ELSE 'Quá độ tươi'::text
        END AS freshness_label,
        CASE
            WHEN (base_date IS NULL) THEN 5
            WHEN (age_days < rest_days) THEN 3
            WHEN (age_days <= peak_days) THEN 1
            WHEN (age_days < fade_days) THEN 2
            WHEN (age_days < stop_days) THEN 4
            ELSE 6
        END AS sell_rank,
        CASE
            WHEN (base_date IS NULL) THEN NULL::date
            WHEN (age_days < rest_days) THEN (base_date + rest_days)
            WHEN (age_days <= peak_days) THEN ((base_date + peak_days) + 1)
            WHEN (age_days < fade_days) THEN (base_date + fade_days)
            WHEN (age_days < stop_days) THEN (base_date + stop_days)
            ELSE NULL::date
        END AS next_change_date,
    expiry_date,
        CASE
            WHEN ((expiry_date IS NULL) AND (base_date IS NULL)) THEN NULL::date
            ELSE LEAST(((expiry_date - dispose_days) - 1), ((base_date + stop_days) - 1))
        END AS sell_by_date
   FROM m;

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
    COALESCE(m.qty, (0)::bigint) AS quantity_on_hand,
    (pil.variant_id IS NULL) AS missing_variant,
    (l.expiry_date IS NULL) AS missing_expiry,
    (l.sale_price IS NULL) AS missing_price,
    l.grind_date,
    (l.roast_date IS NULL) AS missing_roast
   FROM (((lots l
     JOIN purchase_invoice_lines pil ON ((pil.purchase_line_id = l.purchase_line_id)))
     JOIN purchase_invoices pi ON (((pi.purchase_invoice_id = pil.purchase_invoice_id) AND ((pi.status)::text = 'CONFIRMED'::text))))
     LEFT JOIN ( SELECT stock_movements.lot_id,
            sum(stock_movements.quantity_change) AS qty
           FROM stock_movements
          GROUP BY stock_movements.lot_id) m ON ((m.lot_id = l.lot_id)))
  WHERE (((pil.variant_id IS NULL) OR (l.expiry_date IS NULL) OR (l.sale_price IS NULL) OR (l.roast_date IS NULL)) AND (COALESCE(m.qty, (0)::bigint) > 0));

CREATE OR REPLACE VIEW v_lot_stock AS
 SELECT l.lot_id,
    l.lot_code,
    pil.variant_id,
    l.roast_date,
    l.expiry_date,
    pil.net_unit_cost AS unit_cost,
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

CREATE OR REPLACE VIEW v_product_allowed_attrs AS
 WITH ps AS (
         SELECT x.product_id,
            x.supplier_id
           FROM product_suppliers x
          WHERE fn_supplier_usable(x.supplier_id, x.product_id)
        )
 SELECT ps.product_id,
    'VARIETY'::character varying(10) AS attr_type,
    v.variety_id AS attr_id
   FROM (ps
     JOIN supplier_varieties v ON ((v.supplier_id = ps.supplier_id)))
UNION
 SELECT ps.product_id,
    'PROCESS'::character varying AS attr_type,
    x.process_id AS attr_id
   FROM (ps
     JOIN supplier_processes x ON ((x.supplier_id = ps.supplier_id)))
UNION
 SELECT ps.product_id,
    'ROAST'::character varying AS attr_type,
    x.roast_level_id AS attr_id
   FROM (ps
     JOIN supplier_roast_levels x ON ((x.supplier_id = ps.supplier_id)))
UNION
 SELECT ps.product_id,
    'GRIND'::character varying AS attr_type,
    g.grind_size_id AS attr_id
   FROM ((ps
     JOIN suppliers s ON ((s.supplier_id = ps.supplier_id)))
     JOIN grind_sizes g ON (((g.is_whole_bean AND s.supplies_whole_bean) OR ((NOT g.is_whole_bean) AND s.supplies_ground AND (EXISTS ( SELECT 1
           FROM supplier_grind_sizes sg
          WHERE ((sg.supplier_id = s.supplier_id) AND (sg.grind_size_id = g.grind_size_id))))))));

CREATE OR REPLACE VIEW v_purchase_invoice_totals AS
 SELECT pi.purchase_invoice_id,
    pi.invoice_no,
    pi.status,
    COALESCE(sum(pil.line_total), (0)::numeric) AS total_amount,
    pi.confirmed_at,
    pi.supplier_id
   FROM (purchase_invoices pi
     LEFT JOIN purchase_invoice_lines pil ON ((pil.purchase_invoice_id = pi.purchase_invoice_id)))
  GROUP BY pi.purchase_invoice_id;

CREATE OR REPLACE VIEW v_sales_invoice_totals AS
 SELECT si.sales_invoice_id,
    si.invoice_no,
    si.order_status,
    si.payment_status,
    si.return_status,
    si.refund_status,
    si.created_at,
    si.confirmed_at,
    COALESCE(sum(((l.quantity)::numeric * l.unit_price)), (0)::numeric) AS total_amount,
    si.status,
    si.discount_amount,
    si.discount_reclaim,
    ((COALESCE(sum(((l.quantity)::numeric * l.unit_price)), (0)::numeric) - si.discount_amount) + si.discount_reclaim) AS net_amount,
    si.customer_id
   FROM (sales_invoices si
     LEFT JOIN sales_invoice_lines l ON ((l.sales_invoice_id = si.sales_invoice_id)))
  GROUP BY si.sales_invoice_id;

CREATE OR REPLACE VIEW v_sales_line_net AS
 SELECT l.sales_line_id,
    l.sales_invoice_id,
    l.variant_id,
    l.quantity,
    l.unit_price,
    ((l.quantity)::numeric * l.unit_price) AS gross_amount,
    COALESCE(a.amount, (0)::numeric) AS discount_amount,
    COALESCE(a.quantity, (0)::bigint) AS discount_quantity,
        CASE
            WHEN (COALESCE(a.quantity, (0)::bigint) > 0) THEN round((a.amount / (a.quantity)::numeric), 0)
            ELSE (0)::numeric
        END AS discount_per_unit
   FROM (sales_invoice_lines l
     LEFT JOIN LATERAL ( SELECT sum(va.amount) AS amount,
            sum(va.quantity) AS quantity
           FROM (voucher_line_allocations va
             JOIN voucher_redemptions vr ON (((vr.redemption_id = va.redemption_id) AND ((vr.status)::text = ANY ((ARRAY['HELD'::character varying, 'APPLIED'::character varying, 'RETURNED'::character varying])::text[])))))
          WHERE (va.sales_line_id = l.sales_line_id)) a ON (true));

CREATE OR REPLACE VIEW v_supplier_capabilities AS
 SELECT supplier_regions.supplier_id,
    'REGION'::character varying(10) AS attr_type,
    supplier_regions.region_id AS attr_id
   FROM supplier_regions
UNION ALL
 SELECT supplier_species.supplier_id,
    'SPECIES'::character varying AS attr_type,
    supplier_species.species_id AS attr_id
   FROM supplier_species
UNION ALL
 SELECT supplier_varieties.supplier_id,
    'VARIETY'::character varying AS attr_type,
    supplier_varieties.variety_id AS attr_id
   FROM supplier_varieties
UNION ALL
 SELECT supplier_processes.supplier_id,
    'PROCESS'::character varying AS attr_type,
    supplier_processes.process_id AS attr_id
   FROM supplier_processes
UNION ALL
 SELECT supplier_roast_levels.supplier_id,
    'ROAST'::character varying AS attr_type,
    supplier_roast_levels.roast_level_id AS attr_id
   FROM supplier_roast_levels
UNION ALL
 SELECT supplier_grind_sizes.supplier_id,
    'GRIND'::character varying AS attr_type,
    supplier_grind_sizes.grind_size_id AS attr_id
   FROM supplier_grind_sizes;

CREATE OR REPLACE VIEW v_supplier_return_values AS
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

CREATE OR REPLACE VIEW v_supplier_status AS
 SELECT s.supplier_id,
    s.supplier_code,
    s.supplier_name,
    s.supplier_type,
    s.status,
    s.supplies_whole_bean,
    s.supplies_ground,
    COALESCE(rg.region_ids, '{}'::integer[]) AS region_ids,
    COALESCE(rg.province_count, (0)::bigint) AS province_count,
    array_remove(ARRAY[
        CASE
            WHEN (rg.region_ids IS NULL) THEN 'Vùng trồng'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (((s.supplier_type)::text = 'LOCAL'::text) AND (rg.province_count > 1)) THEN 'NCC tại vùng chỉ khai vùng trồng trong 1 tỉnh, nhiều tỉnh thì chọn loại Trung gian'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (((s.supplier_type)::text = 'LOCAL'::text) AND (s.province_id IS NOT NULL) AND (EXISTS ( SELECT 1
               FROM (supplier_regions sr
                 JOIN growing_regions gr ON ((gr.region_id = sr.region_id)))
              WHERE ((sr.supplier_id = s.supplier_id) AND (gr.province_id <> s.province_id))))) THEN 'Vùng trồng khác tỉnh với địa chỉ (NCC tại vùng chỉ chọn vùng cùng tỉnh, nếu không thì chọn loại Trung gian)'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (NOT (EXISTS ( SELECT 1
               FROM supplier_species x
              WHERE (x.supplier_id = s.supplier_id)))) THEN 'Loài'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (NOT (EXISTS ( SELECT 1
               FROM supplier_varieties x
              WHERE (x.supplier_id = s.supplier_id)))) THEN 'Giống'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (NOT (EXISTS ( SELECT 1
               FROM supplier_processes x
              WHERE (x.supplier_id = s.supplier_id)))) THEN 'Sơ chế'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (NOT (EXISTS ( SELECT 1
               FROM supplier_roast_levels x
              WHERE (x.supplier_id = s.supplier_id)))) THEN 'Mức rang'::text
            ELSE NULL::text
        END,
        CASE
            WHEN ((NOT s.supplies_whole_bean) AND (NOT s.supplies_ground)) THEN 'Dạng hàng nguyên hạt hoặc xay sẵn'::text
            ELSE NULL::text
        END,
        CASE
            WHEN (s.supplies_ground AND (NOT (EXISTS ( SELECT 1
               FROM (supplier_grind_sizes x
                 JOIN grind_sizes g ON ((g.grind_size_id = x.grind_size_id)))
              WHERE ((x.supplier_id = s.supplier_id) AND (NOT g.is_whole_bean)))))) THEN 'Cỡ xay'::text
            ELSE NULL::text
        END], NULL::text) AS missing
   FROM (suppliers s
     LEFT JOIN ( SELECT sr.supplier_id,
            array_agg(sr.region_id ORDER BY sr.region_id) AS region_ids,
            count(DISTINCT gr.province_id) AS province_count
           FROM (supplier_regions sr
             JOIN growing_regions gr ON ((gr.region_id = sr.region_id)))
          GROUP BY sr.supplier_id) rg ON ((rg.supplier_id = s.supplier_id)));

CREATE OR REPLACE VIEW v_variant_brew AS
 SELECT v.variant_id,
    bm.brew_method_id,
    bm.method_name,
    bm.coffee_water_ratio,
    bm.water_temp_c,
    bm.brew_time,
    bm.guide,
    g.is_whole_bean,
    (vb.variant_id IS NOT NULL) AS is_featured,
    vb.note,
        CASE
            WHEN g.is_whole_bean THEN 'WHOLE'::text
            WHEN x.is_recommended THEN 'BEST'::text
            ELSE 'OK'::text
        END AS fit,
    ( SELECT string_agg((gg.grind_name)::text, ', '::text ORDER BY gg.sort_order) AS string_agg
           FROM (brew_method_grind_sizes r
             JOIN grind_sizes gg ON ((gg.grind_size_id = r.grind_size_id)))
          WHERE ((r.brew_method_id = bm.brew_method_id) AND r.is_recommended AND (NOT gg.is_whole_bean))) AS grind_hint,
    fn_taste_fit(v.variant_id, bm.brew_method_id) AS taste_fit
   FROM ((((product_variants v
     JOIN grind_sizes g ON ((g.grind_size_id = v.grind_size_id)))
     CROSS JOIN brew_methods bm)
     LEFT JOIN brew_method_grind_sizes x ON (((x.brew_method_id = bm.brew_method_id) AND (x.grind_size_id = v.grind_size_id))))
     LEFT JOIN variant_brew_methods vb ON (((vb.variant_id = v.variant_id) AND (vb.brew_method_id = bm.brew_method_id))))
  WHERE (g.is_whole_bean OR (x.brew_method_id IS NOT NULL));

CREATE OR REPLACE VIEW v_lot_available AS
 SELECT s.lot_id,
    s.variant_id,
    (s.sellable_qty)::integer AS on_hand_qty,
    (COALESCE(r.qty, (0)::bigint))::integer AS reserved_qty,
    ((s.sellable_qty - COALESCE(r.qty, (0)::bigint)))::integer AS available_qty
   FROM (v_lot_stock s
     LEFT JOIN ( SELECT a.lot_id,
            sum(a.quantity) AS qty
           FROM ((sales_line_allocations a
             JOIN sales_invoice_lines l ON ((l.sales_line_id = a.sales_line_id)))
             JOIN sales_invoices si ON ((si.sales_invoice_id = l.sales_invoice_id)))
          WHERE ((si.order_status)::text = 'DRAFT'::text)
          GROUP BY a.lot_id) r ON ((r.lot_id = s.lot_id)));

CREATE OR REPLACE VIEW v_stock_value AS
 SELECT variant_id,
    sum(quantity_on_hand) FILTER (WHERE (quantity_on_hand > 0)) AS quantity_on_hand,
    COALESCE(sum(((quantity_on_hand)::numeric * unit_cost)) FILTER (WHERE (quantity_on_hand > 0)), (0)::numeric) AS stock_value
   FROM v_lot_stock
  GROUP BY variant_id;

CREATE OR REPLACE VIEW v_variant_weight_stock AS
 WITH lot_rows AS (
         SELECT pil.variant_id,
            l.weight_g,
            l.lot_id,
            l.expiry_date,
            l.sale_price,
            (s.quantity_on_hand)::integer AS on_hand,
            GREATEST(COALESCE(a.available_qty, 0), 0) AS available,
            COALESCE(a.reserved_qty, 0) AS reserved,
            ((l.expiry_date <= fn_sell_cutoff()) OR fn_lot_stale(l.lot_id)) AS to_dispose
           FROM ((((lots l
             JOIN purchase_invoice_lines pil ON ((pil.purchase_line_id = l.purchase_line_id)))
             JOIN purchase_invoices pi ON (((pi.purchase_invoice_id = pil.purchase_invoice_id) AND ((pi.status)::text <> 'CANCELLED'::text))))
             JOIN v_lot_stock s ON ((s.lot_id = l.lot_id)))
             LEFT JOIN v_lot_available a ON ((a.lot_id = l.lot_id)))
          WHERE (l.weight_g IS NOT NULL)
        ), agg AS (
         SELECT lot_rows.variant_id,
            lot_rows.weight_g,
            (COALESCE(sum(lot_rows.on_hand) FILTER (WHERE (lot_rows.expiry_date >= CURRENT_DATE)), (0)::bigint))::integer AS quantity_on_hand,
            (COALESCE(sum(lot_rows.available) FILTER (WHERE ((lot_rows.on_hand > 0) AND (lot_rows.sale_price IS NOT NULL) AND (NOT lot_rows.to_dispose))), (0)::bigint))::integer AS sellable_qty,
            (COALESCE(sum(lot_rows.reserved) FILTER (WHERE ((lot_rows.on_hand > 0) AND (lot_rows.sale_price IS NOT NULL) AND (NOT lot_rows.to_dispose))), (0)::bigint))::integer AS reserved_qty,
            (COALESCE(sum(lot_rows.on_hand) FILTER (WHERE ((lot_rows.on_hand > 0) AND (lot_rows.sale_price IS NULL) AND (NOT lot_rows.to_dispose))), (0)::bigint))::integer AS unpriced_qty,
            (COALESCE(sum(lot_rows.on_hand) FILTER (WHERE ((lot_rows.on_hand > 0) AND lot_rows.to_dispose)), (0)::bigint))::integer AS dispose_qty,
            (COALESCE(sum(lot_rows.on_hand) FILTER (WHERE (lot_rows.on_hand > 0)), (0)::bigint))::integer AS total_qty
           FROM lot_rows
          GROUP BY lot_rows.variant_id, lot_rows.weight_g
        )
 SELECT g.variant_id,
    g.weight_g,
    g.quantity_on_hand,
    COALESCE(m.min_stock_level, fn_default_min_stock(g.weight_g)) AS min_stock_level,
    (m.min_stock_level IS NULL) AS is_auto_min,
    (g.sellable_qty <= 0) AS is_out_of_stock,
    (g.sellable_qty <= COALESCE(m.min_stock_level, fn_default_min_stock(g.weight_g))) AS is_low_stock,
    g.sellable_qty,
    g.reserved_qty,
    g.unpriced_qty,
    g.dispose_qty,
    g.total_qty,
    (g.unpriced_qty + g.dispose_qty) AS pending_qty
   FROM (agg g
     LEFT JOIN variant_weight_min_stock m ON (((m.variant_id = g.variant_id) AND (m.weight_g = g.weight_g))));

CREATE OR REPLACE VIEW v_variant_stock AS
 SELECT variant_id,
    variant_code,
    (COALESCE(( SELECT sum(w.min_stock_level) AS sum
           FROM v_variant_weight_stock w
          WHERE (w.variant_id = v.variant_id)), (0)::bigint))::integer AS min_stock_level,
    COALESCE(( SELECT sum(s.quantity_on_hand) AS sum
           FROM v_lot_stock s
          WHERE (s.variant_id = v.variant_id)), (0)::numeric) AS quantity_on_hand,
    COALESCE(( SELECT bool_or(w.is_low_stock) AS bool_or
           FROM v_variant_weight_stock w
          WHERE (w.variant_id = v.variant_id)), false) AS is_low_stock,
    (COALESCE(( SELECT sum(w.sellable_qty) AS sum
           FROM v_variant_weight_stock w
          WHERE (w.variant_id = v.variant_id)), (0)::bigint))::integer AS sellable_qty
   FROM product_variants v;

-- ---------------------------------------------------------------- TRIGGER (69)
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.brew_methods FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'cách pha', 'pages/hieulnmth08470/hieulnmth08470.html', 'method_name', '', 'brew_method_id');
CREATE TRIGGER trg_brew_text BEFORE INSERT OR UPDATE ON public.brew_methods FOR EACH ROW EXECUTE FUNCTION trg_brew_text();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.coffee_species FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'loài cà phê', 'pages/hieulnmth08470/hieulnmth08470.html', 'species_name', '', 'species_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.coffee_varieties FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'giống cà phê', 'pages/hieulnmth08470/hieulnmth08470.html', 'variety_name', '', 'variety_id');
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.customers FOR EACH ROW EXECUTE FUNCTION trg_notify_customer();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.customers FOR EACH ROW EXECUTE FUNCTION trg_notify_change('KHACH_HANG', 'thông tin khách hàng', 'pages/longdtta00178/khach-hang.html', 'display_name', 'status,tier_id,tier_since,tier_until,anonymized_at', 'customer_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.disposal_reasons FOR EACH ROW EXECUTE FUNCTION trg_notify_change('KHO', 'lý do xuất hủy', 'pages/hieulnmth08470/kho-hang.html', 'reason_name', '', 'disposal_reason_id');
CREATE TRIGGER notify_activity AFTER INSERT ON public.disposals FOR EACH ROW EXECUTE FUNCTION trg_notify_disposal();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.flavor_notes FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'nốt hương', 'pages/hieulnmth08470/hieulnmth08470.html', 'note_name', '', 'flavor_note_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.grind_sizes FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'cỡ xay', 'pages/hieulnmth08470/hieulnmth08470.html', 'grind_name', '', 'grind_size_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.growing_regions FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'vùng trồng', 'pages/hieulnmth08470/hieulnmth08470.html', 'region_name', '', 'region_id');
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF logged_out_at ON public.login_histories FOR EACH ROW EXECUTE FUNCTION trg_notify_login();
CREATE TRIGGER notify_activity AFTER INSERT ON public.lot_price_histories FOR EACH ROW EXECUTE FUNCTION trg_notify_lot_price();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.lots FOR EACH ROW EXECUTE FUNCTION trg_notify_change('KHO', 'lô', 'pages/hieulnmth08470/kho-hang.html', 'lot_code', 'sale_price,purchase_line_id', 'lot_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.membership_tiers FOR EACH ROW EXECUTE FUNCTION trg_notify_change('KHACH_HANG', 'hạng thành viên', 'pages/longdtta00178/khach-hang.html', 'tier_name', '', 'tier_id');
CREATE TRIGGER operator_owner_only BEFORE INSERT OR UPDATE ON public.operators FOR EACH ROW EXECUTE FUNCTION trg_operator_owner_only();
CREATE TRIGGER notify_activity AFTER UPDATE OF is_active ON public.payment_methods FOR EACH ROW EXECUTE FUNCTION trg_notify_payment_method();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.payment_methods FOR EACH ROW EXECUTE FUNCTION trg_notify_change('CAU_HINH', 'phương thức thanh toán', 'pages/longdtta00178/cau-hinh-ban-hang.html', 'method_name', 'is_active', 'payment_method_id');
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.payments FOR EACH ROW EXECUTE FUNCTION trg_notify_payment();
CREATE TRIGGER payment_rules BEFORE INSERT OR UPDATE ON public.payments FOR EACH ROW EXECUTE FUNCTION trg_payment_rules();
CREATE TRIGGER recalc_status_payments AFTER INSERT OR DELETE OR UPDATE ON public.payments FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.processing_methods FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'phương pháp sơ chế', 'pages/hieulnmth08470/hieulnmth08470.html', 'process_name', '', 'process_id');
CREATE TRIGGER product_supplier_check BEFORE INSERT OR UPDATE ON public.product_suppliers FOR EACH ROW EXECUTE FUNCTION trg_product_supplier_check();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.product_variants FOR EACH ROW EXECUTE FUNCTION trg_notify_variant();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.product_variants FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'biến thể', 'pages/minhpvth08530/minhpvth08530.html', 'variant_code', 'status', 'variant_id');
CREATE TRIGGER variant_grind_brew_cleanup AFTER UPDATE OF grind_size_id ON public.product_variants FOR EACH ROW WHEN ((old.grind_size_id IS DISTINCT FROM new.grind_size_id)) EXECUTE FUNCTION trg_variant_grind_brew_cleanup();
CREATE TRIGGER variant_rules BEFORE INSERT OR UPDATE ON public.product_variants FOR EACH ROW EXECUTE FUNCTION trg_variant_rules();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.products FOR EACH ROW EXECUTE FUNCTION trg_notify_product();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.products FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'sản phẩm', 'pages/minhpvth08530/minhpvth08530.html', 'product_name', 'status', 'product_id');
CREATE TRIGGER product_rename_variants AFTER UPDATE ON public.products FOR EACH ROW EXECUTE FUNCTION trg_product_rename_variants();
CREATE TRIGGER product_short_code BEFORE INSERT OR UPDATE OF short_code ON public.products FOR EACH ROW EXECUTE FUNCTION trg_product_short_code();
CREATE TRIGGER purchase_line_supplier BEFORE INSERT OR UPDATE OF variant_id ON public.purchase_invoice_lines FOR EACH ROW EXECUTE FUNCTION trg_purchase_line_supplier();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.purchase_invoices FOR EACH ROW EXECUTE FUNCTION trg_notify_purchase_invoice();
CREATE TRIGGER notify_change AFTER DELETE ON public.purchase_invoices FOR EACH ROW EXECUTE FUNCTION trg_notify_change('NHAP_HANG', 'phiếu nhập', 'pages/longdtta00178/nhap-hang.html', 'invoice_no', '', 'purchase_invoice_id');
CREATE TRIGGER notify_activity AFTER UPDATE OF status ON public.qr_invalid_reports FOR EACH ROW EXECUTE FUNCTION trg_notify_qr_report();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.roast_levels FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'mức rang', 'pages/hieulnmth08470/hieulnmth08470.html', 'roast_name', '', 'roast_level_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE ON public.role_permissions FOR EACH ROW EXECUTE FUNCTION trg_notify_role_permission();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.roles FOR EACH ROW EXECUTE FUNCTION trg_notify_change('TAI_KHOAN', 'vai trò', 'pages/minhpvth08530/tai-khoan.html', 'role_name', '', 'role_id');
CREATE TRIGGER recalc_status_lines AFTER INSERT OR DELETE OR UPDATE ON public.sales_invoice_lines FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER notify_activity AFTER UPDATE OF order_status, print_count ON public.sales_invoices FOR EACH ROW EXECUTE FUNCTION trg_notify_sales_invoice();
CREATE TRIGGER recalc_status_discount AFTER UPDATE OF discount_amount, discount_reclaim ON public.sales_invoices FOR EACH ROW EXECUTE FUNCTION trg_si_discount_recalc();
CREATE TRIGGER si_operator BEFORE UPDATE ON public.sales_invoices FOR EACH ROW EXECUTE FUNCTION trg_si_operator();
CREATE TRIGGER allocation_same_variant BEFORE INSERT OR UPDATE ON public.sales_line_allocations FOR EACH ROW EXECUTE FUNCTION trg_allocation_same_variant();
CREATE TRIGGER recalc_status_rlines AFTER INSERT OR DELETE OR UPDATE ON public.sales_return_lines FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER srl_operator BEFORE UPDATE ON public.sales_return_lines FOR EACH ROW EXECUTE FUNCTION trg_srl_operator();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.sales_returns FOR EACH ROW EXECUTE FUNCTION trg_notify_sales_return();
CREATE TRIGGER recalc_status_returns AFTER INSERT OR DELETE OR UPDATE ON public.sales_returns FOR EACH ROW EXECUTE FUNCTION trg_recalc_invoice_status();
CREATE TRIGGER sr_operator BEFORE INSERT OR UPDATE ON public.sales_returns FOR EACH ROW EXECUTE FUNCTION trg_sr_operator();
CREATE TRIGGER stock_count_line_rules BEFORE INSERT OR UPDATE OF counted_qty, system_qty, note ON public.stock_count_lines FOR EACH ROW EXECUTE FUNCTION trg_stock_count_line_rules();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.stock_counts FOR EACH ROW EXECUTE FUNCTION trg_notify_stock_count();
CREATE TRIGGER notify_change AFTER DELETE ON public.stock_counts FOR EACH ROW EXECUTE FUNCTION trg_notify_change('KHO', 'phiếu kiểm kê #', 'pages/hieulnmth08470/kiem-ke.html', 'stock_count_id', '', 'stock_count_id');
CREATE TRIGGER sc_operator BEFORE UPDATE ON public.stock_counts FOR EACH ROW EXECUTE FUNCTION trg_sc_operator();
CREATE TRIGGER ledger_append_only BEFORE DELETE OR UPDATE ON public.stock_movements FOR EACH ROW EXECUTE FUNCTION trg_ledger_append_only();
CREATE TRIGGER no_negative_stock BEFORE INSERT ON public.stock_movements FOR EACH ROW EXECUTE FUNCTION trg_no_negative_stock();
CREATE TRIGGER supplier_return_same_supplier BEFORE INSERT OR UPDATE ON public.supplier_return_lines FOR EACH ROW EXECUTE FUNCTION trg_supplier_return_same_supplier();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF settlement ON public.supplier_returns FOR EACH ROW EXECUTE FUNCTION trg_notify_supplier_return();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.suppliers FOR EACH ROW EXECUTE FUNCTION trg_notify_supplier();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.suppliers FOR EACH ROW EXECUTE FUNCTION trg_notify_change('NCC', 'nhà cung cấp', 'pages/hieulnmth08470/hieulnmth08470.html', 'supplier_name', 'status', 'supplier_id');
CREATE TRIGGER supplier_defaults BEFORE INSERT OR UPDATE ON public.suppliers FOR EACH ROW EXECUTE FUNCTION trg_supplier_defaults();
CREATE TRIGGER notify_activity AFTER UPDATE OF setting_value ON public.system_settings FOR EACH ROW EXECUTE FUNCTION trg_notify_setting();
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status, role_id, password_hash ON public.users FOR EACH ROW EXECUTE FUNCTION trg_notify_user();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.users FOR EACH ROW EXECUTE FUNCTION trg_notify_change('TAI_KHOAN', 'thông tin tài khoản', 'pages/minhpvth08530/tai-khoan.html', 'full_name,username', 'status,role_id,password_hash,last_login_at,pin_failed_count,pin_lock_level,pin_locked_until,pin_hash,pin_set_at', 'user_id');
CREATE TRIGGER variant_brew_check BEFORE INSERT OR UPDATE ON public.variant_brew_methods FOR EACH ROW EXECUTE FUNCTION trg_variant_brew_check();
CREATE TRIGGER notify_change AFTER INSERT OR DELETE ON public.variant_images FOR EACH ROW EXECUTE FUNCTION trg_notify_change('SAN_PHAM', 'ảnh biến thể', 'pages/minhpvth08530/minhpvth08530.html', '', '', 'image_id');
CREATE TRIGGER notify_change AFTER INSERT OR DELETE OR UPDATE ON public.variant_weight_min_stock FOR EACH ROW EXECUTE FUNCTION trg_notify_change('KHO', 'tồn tối thiểu của', 'pages/minhpvth08530/minhpvth08530.html', '', '', 'variant_id');
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.voucher_campaigns FOR EACH ROW EXECUTE FUNCTION trg_notify_voucher_campaign();
CREATE TRIGGER notify_change AFTER DELETE OR UPDATE ON public.voucher_campaigns FOR EACH ROW EXECUTE FUNCTION trg_notify_change('VOUCHER', 'chương trình voucher', 'pages/voucher/voucher.html', 'campaign_name', 'status', 'campaign_id');
CREATE TRIGGER notify_activity AFTER INSERT OR UPDATE OF status ON public.vouchers FOR EACH ROW EXECUTE FUNCTION trg_notify_voucher();
CREATE TRIGGER notify_change AFTER DELETE ON public.vouchers FOR EACH ROW EXECUTE FUNCTION trg_notify_change('VOUCHER', 'voucher', 'pages/voucher/voucher.html', 'code', '', 'voucher_id');

-- ---------------------------------------------------------------- RLS (Supabase: chặn truy cập trực tiếp qua API công khai)
ALTER TABLE altitude_bands ENABLE ROW LEVEL SECURITY;
ALTER TABLE backup_20261212_variant_brew_methods ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_accounts ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_consents ENABLE ROW LEVEL SECURITY;
ALTER TABLE customer_tier_history ENABLE ROW LEVEL SECURITY;
ALTER TABLE customers ENABLE ROW LEVEL SECURITY;
ALTER TABLE membership_tiers ENABLE ROW LEVEL SECURITY;
ALTER TABLE sales_return_images ENABLE ROW LEVEL SECURITY;
ALTER TABLE sales_return_lines ENABLE ROW LEVEL SECURITY;
ALTER TABLE sales_returns ENABLE ROW LEVEL SECURITY;
ALTER TABLE tier_rewards ENABLE ROW LEVEL SECURITY;
ALTER TABLE variant_weight_min_stock ENABLE ROW LEVEL SECURITY;
ALTER TABLE voucher_campaign_targets ENABLE ROW LEVEL SECURITY;
ALTER TABLE voucher_campaigns ENABLE ROW LEVEL SECURITY;
ALTER TABLE voucher_line_allocations ENABLE ROW LEVEL SECURITY;
ALTER TABLE voucher_redemptions ENABLE ROW LEVEL SECURITY;
ALTER TABLE vouchers ENABLE ROW LEVEL SECURITY;

-- ---------------------------------------------------------------- CHÚ THÍCH
COMMENT ON TABLE altitude_bands IS '12/12 Bậc độ cao tính điểm: vùng thuộc bậc có min_m lớn nhất <= độ cao trung bình. Điểm ở flavor_modifiers factor ALTITUDE ref_id = band_id';
COMMENT ON TABLE audit_logs IS 'Nhật ký thao tác nhạy cảm (sửa/hủy đơn, phân quyền...)';
COMMENT ON TABLE brew_method_grind_sizes IS 'Độ xay phù hợp cho từng phương pháp pha (N-N)';
COMMENT ON TABLE brew_methods IS 'Phương pháp pha';
COMMENT ON COLUMN brew_methods.cup_body IS '12/12 Ly pha ra: thân (body) thấp/vừa/dày. Dùng so khớp với điểm Thân của hạt (fn_taste_fit)';
COMMENT ON COLUMN brew_methods.cup_acidity IS '12/12 Cách pha làm nổi độ chua: thấp/vừa/cao. So khớp với điểm Chua của hạt';
COMMENT ON COLUMN brew_methods.roast_level_ids IS '12/12 Mức rang hợp cách pha này (rỗng = mọi mức)';
COMMENT ON TABLE coffee_species IS 'Loài cà phê (Arabica, Robusta, Liberica, Excelsa)';
COMMENT ON TABLE coffee_varieties IS 'Giống cà phê';
COMMENT ON COLUMN customer_accounts.created_by_user_id IS 'Nhân viên tạo hộ tại quầy; NULL = khách tự đăng ký';
COMMENT ON COLUMN customers.spend_base IS 'Chi tiêu khởi điểm của kỳ (= mốc hạng sau lần reset gần nhất)';
COMMENT ON COLUMN customers.spend_since IS 'Đầu kỳ hạng hiện tại (lần reset gần nhất). NULL = chưa reset lần nào, tính mọi đơn';
COMMENT ON TABLE disposal_lines IS 'Chi tiết xuất hủy theo lô';
COMMENT ON TABLE disposal_reasons IS 'Lý do xuất hủy (hết hạn, hỏng bao bì...)';
COMMENT ON TABLE disposals IS 'Phiếu xuất hủy (lô hết hạn, hỏng)';
COMMENT ON TABLE email_logs IS 'Email đã gửi qua Brevo';
COMMENT ON TABLE flavor_modifiers IS '12/12 Mức cộng trừ điểm vị ước tính, sửa ở trang Danh mục. ALTITUDE ref_id = altitude_bands.band_id; REGION = điều chỉnh riêng của vùng trồng';
COMMENT ON TABLE flavor_notes IS 'Nốt hương (nhài, cam, socola...)';
COMMENT ON TABLE flavor_score_rules IS '13/12 Bảng điểm tham khảo: cộng trừ gợi ý theo từng ô thông tin đặc trưng của danh mục. Khớp match_code hoặc khoảng [min_value, max_value)';
COMMENT ON TABLE grind_sizes IS 'Độ xay / dạng sản phẩm (gồm cả Nguyên hạt)';
COMMENT ON TABLE growing_regions IS 'Vùng trồng (Cầu Đất, Khe Sanh...)';
COMMENT ON TABLE holiday_campaigns IS '12/12 Chiến dịch voucher đã tạo cho từng lễ từng năm (không tạo trùng)';
COMMENT ON COLUMN holiday_campaigns.campaign_id IS 'NULL = chủ đã xóa chiến dịch nháp của lễ năm đó (job không tạo lại)';
COMMENT ON TABLE holidays IS '12/12 Lịch lễ Việt Nam + mẫu voucher quà lễ (âm lịch đổi sang dương bằng LunarCalendar)';
COMMENT ON TABLE login_histories IS 'Lịch sử đăng nhập (máy quầy dùng chung)';
COMMENT ON TABLE lot_price_histories IS 'Lịch sử giá bán theo lô; giá hiện hành = lots.sale_price';
COMMENT ON COLUMN lot_price_histories.reason IS 'Lý do đổi giá; NULL = dòng cũ / giá khi nhập lô';
COMMENT ON TABLE lots IS 'Lô hàng: mỗi dòng nhập sinh đúng 1 lô';
COMMENT ON COLUMN lots.expiry_date IS 'HSD; NULL = chưa gán (lô chờ bổ sung, không bán)';
COMMENT ON COLUMN lots.sale_price IS 'Giá bán hiện hành của lô; mỗi lần đổi ghi thêm 1 dòng lot_price_histories';
COMMENT ON COLUMN lots.weight_g IS 'Khối lượng túi của lô (gram), lấy từ tên hàng khi nhập kho';
COMMENT ON COLUMN lots.split_from_lot_id IS 'Lô gốc khi lô này được tách ra (cùng dòng hóa đơn, khác HSD)';
COMMENT ON COLUMN lots.grind_date IS 'Ngày xay (lô xay sẵn). Trống = coi như ngày rang';
COMMENT ON COLUMN membership_tiers.max_discount_percent IS 'Quyền lợi hạng: % giảm tối đa mỗi mã quà (NULL = không giới hạn)';
COMMENT ON COLUMN membership_tiers.max_discount_amount IS 'Mức của hạng: số tiền giảm tối đa của 1 lần dùng voucher hạng (áp cả voucher % lẫn voucher tiền)';
COMMENT ON COLUMN membership_tiers.reset_drop IS 'Số bậc bị hạ mỗi lần reset 6 tháng (hạng thấp nhất 0)';
COMMENT ON TABLE notification_reads IS 'Trạng thái đã đọc theo từng CCH (N-N)';
COMMENT ON TABLE notifications IS 'Thông báo hệ thống (cận hạn, hết hạn, tồn thấp)';
COMMENT ON COLUMN notifications.category IS 'Nhóm của thông báo hoạt động (ACTIVITY): BAN_HANG, DOI_TRA, THANH_TOAN, NHAP_HANG, KHO, SAN_PHAM, GIA, TAI_KHOAN, DANG_NHAP, KHACH_HANG, VOUCHER, NCC, CAU_HINH';
COMMENT ON COLUMN notifications.actor_user_id IS 'Người thực hiện thao tác (app.user_id); NULL = hệ thống / khách';
COMMENT ON COLUMN notifications.link_url IS 'Trang để mở, tính từ gốc web (VD pages/longdtta00178/hoa-don.html)';
COMMENT ON TABLE operators IS 'Người thao tác: chủ (gắn users) + nhân viên quầy (xác thực PIN)';
COMMENT ON TABLE password_reset_tokens IS 'Mã khôi phục mật khẩu gửi qua email';
COMMENT ON TABLE payment_gateway_logs IS 'Log thô webhook/API từ SePay (đối soát)';
COMMENT ON TABLE payment_gateway_transactions IS 'Thông tin giao dịch chuyển khoản SePay (1-1 với payments)';
COMMENT ON TABLE payment_methods IS 'Phương thức thanh toán (Tiền mặt, VNPay...)';
COMMENT ON TABLE payments IS 'Giao dịch thanh toán của hóa đơn';
COMMENT ON TABLE permissions IS 'Quyền chức năng';
COMMENT ON TABLE processing_methods IS 'Phương pháp sơ chế';
COMMENT ON TABLE product_blend_components IS 'Thành phần của sản phẩm BLEND: vùng (bắt buộc), loài, giống, sơ chế, tỉ lệ %. Thay variant_blend_components.';
COMMENT ON TABLE product_suppliers IS 'NCC được nhập sản phẩm này (13/12). Phiếu nhập chỉ nhận biến thể của sản phẩm có NCC của phiếu.';
COMMENT ON TABLE product_variants IS 'Biến thể = vùng, giống, sơ chế, mức rang + độ xay + khối lượng (1 loại túi bán); giá bán nằm ở lô';
COMMENT ON COLUMN product_variants.grind_size_id IS 'Độ xay của túi bán (trước đây ở packages)';
COMMENT ON COLUMN product_variants.display_name IS 'Tên bán hàng tự đặt; NULL thì variant_name = tên tự ghép (SP + giống + sơ chế + rang + dạng)';
COMMENT ON TABLE products IS 'Sản phẩm (trang QR chung, vd Cafe Robusta)';
COMMENT ON COLUMN products.species_id IS 'Loài cà phê; tên sản phẩm = Cà phê + loài + vùng';
COMMENT ON COLUMN products.region_id IS 'Vùng trồng; biến thể lấy vùng từ sản phẩm';
COMMENT ON COLUMN products.product_type IS 'SINGLE = một vùng (loài + vùng); BLEND = phối trộn, thành phần ở product_blend_components';
COMMENT ON COLUMN products.short_code IS 'Mã ngắn dùng làm đầu mã biến thể: CAU-DAT -> CD, biến thể CD-01, CD-02';
COMMENT ON TABLE provinces IS 'Tỉnh/thành';
COMMENT ON COLUMN provinces.former_names IS '13/12 Các tỉnh cũ sáp nhập vào tỉnh này từ 01/07/2025 (NQ 202/2025/QH15); NULL = giữ nguyên';
COMMENT ON TABLE purchase_invoice_lines IS 'Dòng hóa đơn nhập: 1 biến thể, sinh đúng 1 lô';
COMMENT ON COLUMN purchase_invoice_lines.variant_id IS 'Biến thể; NULL = chưa gán (lô chờ bổ sung, không bán)';
COMMENT ON COLUMN purchase_invoice_lines.unit_cost IS 'Đơn giá ghi trên hóa đơn (trước chiết khấu)';
COMMENT ON COLUMN purchase_invoice_lines.discount_amount IS 'Chiết khấu của dòng, tính bằng tiền';
COMMENT ON COLUMN purchase_invoice_lines.line_total IS 'Thành tiền = SL x đơn giá - chiết khấu (tự tính)';
COMMENT ON COLUMN purchase_invoice_lines.net_unit_cost IS 'Giá vốn 1 đơn vị sau chiết khấu (tự tính), dùng cho tồn kho / thất thoát';
COMMENT ON COLUMN purchase_invoice_lines.receive_note IS 'Ghi chú nhận hàng (12/12): vd 2 túi xì van, nhãn mờ';
COMMENT ON COLUMN purchase_invoice_lines.receive_issue IS 'Có túi lỗi khi nhận (12/12): xử lý bằng xuất hủy / trả NCC, không chặn cả lô';
COMMENT ON TABLE purchase_invoices IS 'Hóa đơn nhập (QR / mã tra cứu / nhập tay)';
COMMENT ON COLUMN purchase_invoices.invoice_image_url IS 'Ảnh hóa đơn NCC (phiếu tạo bằng quét ảnh AI)';
COMMENT ON COLUMN purchase_invoices.invoice_image_sha256 IS 'SHA-256 của ảnh hóa đơn gốc (nhập bằng AI), dùng cảnh báo quét lại ảnh đã nhập kho';
COMMENT ON COLUMN purchase_invoices.paper_total IS 'Tổng tiền ghi trên hóa đơn giấy (để đối chiếu với tổng các dòng)';
COMMENT ON COLUMN purchase_invoices.seller_name IS 'Nhân viên bán hàng của NCC ghi trên hóa đơn';
COMMENT ON COLUMN purchase_invoices.seller_phone IS 'SĐT nhân viên bán hàng của NCC';
COMMENT ON TABLE qr_invalid_reports IS 'Báo cáo QR không hợp lệ từ khách quét QR sản phẩm';
COMMENT ON TABLE refund_proofs IS 'Chứng từ hoàn tiền: người nhận, ảnh phiếu chi / ảnh chuyển khoản, mã giao dịch (08/12)';
COMMENT ON TABLE roast_levels IS 'Mức rang';
COMMENT ON TABLE role_permissions IS 'Gán quyền cho vai trò (N-N)';
COMMENT ON TABLE roles IS 'Vai trò (CCH, NV quầy...)';
COMMENT ON TABLE sales_invoice_lines IS 'Chi tiết hóa đơn bán: 1 dòng = biến thể + đơn giá lô';
COMMENT ON COLUMN sales_invoice_lines.weight_g IS 'Khối lượng / gói của dòng bán, lấy từ lô lúc thêm vào đơn';
COMMENT ON COLUMN sales_invoice_lines.markdown_pct IS '12/12 % giá xả lô giảm hương đã áp cho dòng (NULL = giá thường)';
COMMENT ON COLUMN sales_invoice_lines.counter_grind_size_id IS 'Xay tại quầy theo yêu cầu khách (chỉ dòng nguyên hạt). Có giá trị = không nhận đổi trả.';
COMMENT ON TABLE sales_invoices IS 'Hóa đơn bán tại quầy';
COMMENT ON COLUMN sales_invoices.status IS 'DEPRECATED: alias chỉ đọc của order_status (PENDING/PAID/CANCELLED) cho code cũ';
COMMENT ON COLUMN sales_invoices.reserved_until IS '12/12 Đơn chờ đang giữ hàng cho khách đến lúc này (NULL = không giữ / đã lấy)';
COMMENT ON COLUMN sales_invoices.reserve_source IS 'COUNTER = nhân viên lập (khách gọi / nhắn Zalo), MEMBER = khách tự đặt ở trang thành viên';
COMMENT ON TABLE sales_line_allocations IS 'Chi tiết trừ kho: dòng bán lấy từ lô nào (FEFO)';
COMMENT ON TABLE sales_return_images IS 'Ảnh bằng chứng bao bì chụp qua webcam';
COMMENT ON TABLE sales_return_lines IS 'Chi tiết đổi/trả theo lô; hàng lỗi giữ riêng đến khi chủ xử lý';
COMMENT ON COLUMN sales_return_lines.checklist IS 'Kết quả kiểm từng túi: [{bag, lot (mã lô quét/gõ từ túi), entry SCAN|TYPED, criteria:{key:{ok,note}}}]. Tại quầy dùng bộ tiêu chí rút gọn (lotMatch, sealIntact, bodyIntact, airTight)';
COMMENT ON COLUMN sales_return_lines.resolve_note IS 'Ghi chú của chủ khi xử lý hàng lỗi (xuất hủy / trả về bán), bắt buộc';
COMMENT ON TABLE sales_returns IS 'Phiếu đổi/trả hàng (tại quầy hoặc sau khi rời cửa hàng)';
COMMENT ON COLUMN sales_returns.reason_code IS 'Lý do khách (thống kê): CHANGE_MIND đổi ý / mua nhầm, EXPIRED hết hạn, DEFECT khách báo lỗi, OTHER khác. Không quyết định được hay không';
COMMENT ON COLUMN sales_returns.customer_id IS 'Tài khoản khách của đơn gốc (đã xác thực OTP lúc lập phiếu). Tên, SĐT lấy từ customers';
COMMENT ON TABLE stock_count_lines IS 'Chi tiết kiểm kê theo lô';
COMMENT ON TABLE stock_counts IS 'Phiếu kiểm kê / điều chỉnh tồn';
COMMENT ON TABLE stock_movements IS 'Sổ cái biến động tồn (append-only), tồn = SUM theo lô';
COMMENT ON TABLE supplier_grind_sizes IS 'Độ xay NCC giao (chỉ khi NCC giao hàng rang xay sẵn) (N-N)';
COMMENT ON TABLE supplier_item_mappings IS 'Ánh xạ mã hàng NCC -> biến thể (nhớ cho lần nhập sau)';
COMMENT ON TABLE supplier_processes IS 'NCC sơ chế theo phương pháp nào (N-N)';
COMMENT ON TABLE supplier_regions IS 'NCC lấy hàng từ vùng trồng nào (N-N)';
COMMENT ON TABLE supplier_return_lines IS 'Dòng trả NCC. return_line_id khác NULL = trả hàng lỗi khách trả (đã bị DEFECT_HOLD trừ tồn, không ghi sổ lần 2)';
COMMENT ON TABLE supplier_returns IS 'Phiếu trả hàng cho NCC (hàng lỗi / giao sai). Lập là trừ kho ngay; settlement = NCC đã hoàn tiền hay cấn trừ chưa';
COMMENT ON TABLE supplier_roast_levels IS 'NCC rang ở mức rang nào (N-N)';
COMMENT ON TABLE supplier_species IS 'NCC cung cấp loài cà phê nào (N-N)';
COMMENT ON TABLE supplier_varieties IS 'NCC cung cấp giống cà phê nào (N-N)';
COMMENT ON TABLE suppliers IS 'Nhà cung cấp';
COMMENT ON COLUMN suppliers.address IS 'Địa chỉ đầy đủ. Có chọn tỉnh thì trigger supplier_defaults tự ghép: số nhà, phường/xã, tỉnh/thành';
COMMENT ON COLUMN suppliers.supplies_whole_bean IS 'NCC giao cà phê rang nguyên hạt';
COMMENT ON COLUMN suppliers.supplies_ground IS 'NCC giao cà phê rang xay sẵn (khi đó khai báo thêm độ xay)';
COMMENT ON COLUMN suppliers.supplier_type IS 'LOCAL = NCC tại vùng (vùng trồng chỉ trong 1 tỉnh); DISTRIBUTOR = trung gian (công ty mua lại, có thể nhiều tỉnh)';
COMMENT ON COLUMN suppliers.street_address IS 'Số nhà, tên đường, thôn / ấp (nhập tay)';
COMMENT ON TABLE system_settings IS 'Cấu hình: thông tin cửa hàng, số ngày cận hạn...';
COMMENT ON TABLE users IS 'Người dùng: chủ cửa hàng + tài khoản quầy dùng chung';
COMMENT ON COLUMN users.pin_hash IS 'Băm PBKDF2 của PIN 4-6 số để mở khóa màn hình (NULL = chưa đặt)';
COMMENT ON COLUMN users.pin_failed_count IS 'Số lần nhập sai PIN liên tiếp; đủ 5 lần thì khóa tài khoản (status = LOCKED)';
COMMENT ON VIEW v_customer_reorder IS '12/12 Ước tính ngày khách quen dùng hết cà phê của đơn gần nhất (danh sách nhắc cho chủ)';
COMMENT ON VIEW v_customer_spend IS 'Chi tiêu kỳ hạng hiện tại (tên cột spend_12m giữ để tương thích, không còn là 12 tháng)';
COMMENT ON VIEW v_lot_freshness IS '12/12 Độ tươi + hạn bán (sell_by_date) của lô. Mốc ở system_settings fresh.*';
COMMENT ON VIEW v_supplier_capabilities IS 'Thông tin cung cấp của NCC (gộp 6 bảng nối), dùng cho phần Sản phẩm';
COMMENT ON VIEW v_variant_brew IS '12/12 Cách pha hợp với biến thể: xay sẵn theo cỡ xay, nguyên hạt mọi cách. is_featured = Gợi ý nổi bật';
COMMENT ON VIEW v_variant_weight_stock IS 'Tồn theo biến thể + khối lượng. sellable_qty = quầy bán được (như POS); pending_qty = chưa giá + chờ hủy; is_low_stock/is_out_of_stock tính trên sellable_qty (13/12/2026)';
COMMENT ON TABLE variant_blend_components IS 'CŨ (13/12): blend chuyển sang product_blend_components. Bảng giữ để tra, không còn ghi.';
COMMENT ON TABLE variant_brew_methods IS '12/12 Gợi ý nổi bật của biến thể (tối đa 3, phải hợp dạng). Danh sách cách pha đầy đủ: v_variant_brew';
COMMENT ON TABLE variant_flavor_notes IS 'Nốt hương của biến thể (N-N)';
COMMENT ON TABLE variant_images IS 'Ảnh biến thể (thuộc tính đa trị)';
COMMENT ON TABLE variant_weight_min_stock IS 'Tồn tối thiểu chủ đã sửa theo biến thể + khối lượng; không có dòng = mức tự động (≤100g 10, ≤250g 6, ≤500g 4, >500g 3)';
COMMENT ON TABLE wards IS '13/12 3.321 phường/xã/đặc khu sau sắp xếp 01/07/2025 (QĐ 19/2025/QĐ-TTg, cập nhật NQ 388/NQ-UBTVQH16).';
