-- =====================================================================
-- Migration 2026-12-09: Khách hàng (tài khoản, đồng ý, OTP, hạng) + Voucher
-- Chỉ THÊM bảng/cột/thiết lập/quyền. Dữ liệu cũ không đổi:
--   discount_amount, discount_reclaim mặc định 0 => tiền phải thu của đơn cũ giữ nguyên.
-- Chạy được nhiều lần (IF NOT EXISTS / ON CONFLICT).
-- =====================================================================
BEGIN;

-- ---------------------------------------------------------------------
-- PHẦN KHÁCH HÀNG
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS membership_tiers (
    tier_id      SMALLINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tier_code    VARCHAR(20)  NOT NULL UNIQUE,
    tier_name    VARCHAR(50)  NOT NULL,
    min_spend    NUMERIC(14,0) NOT NULL CHECK (min_spend >= 0),
    sort_order   SMALLINT     NOT NULL UNIQUE,
    color_hex    VARCHAR(7),
    description  VARCHAR(255),
    is_active    BOOLEAN      NOT NULL DEFAULT TRUE,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT uq_tier_min_spend UNIQUE (min_spend)
);

CREATE TABLE IF NOT EXISTS customers (
    customer_id    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    phone          VARCHAR(10),                       -- dạng 0xxxxxxxxx; NULL khi đã ẩn danh hóa
    display_name   VARCHAR(100),
    email          VARCHAR(255),
    birth_date     DATE,
    tier_id        SMALLINT REFERENCES membership_tiers(tier_id),
    tier_since     TIMESTAMPTZ,
    tier_until     TIMESTAMPTZ,
    status         VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    anonymized_at  TIMESTAMPTZ,
    CONSTRAINT ck_customers_status CHECK (status IN ('ACTIVE','LOCKED','DELETED')),
    CONSTRAINT ck_customers_phone CHECK (phone IS NULL OR phone ~ '^0[0-9]{9}$'),
    CONSTRAINT ck_customers_deleted CHECK (
        (status = 'DELETED' AND phone IS NULL AND display_name IS NULL AND email IS NULL
                            AND birth_date IS NULL AND anonymized_at IS NOT NULL)
     OR (status <> 'DELETED' AND phone IS NOT NULL AND display_name IS NOT NULL AND anonymized_at IS NULL)),
    CONSTRAINT ck_customers_tier CHECK ((tier_id IS NULL) = (tier_since IS NULL))
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_customers_phone ON customers(phone) WHERE phone IS NOT NULL;

CREATE TABLE IF NOT EXISTS customer_accounts (
    customer_id          BIGINT PRIMARY KEY REFERENCES customers(customer_id) ON DELETE CASCADE,
    password_hash        VARCHAR(255) NOT NULL,
    phone_verified_at    TIMESTAMPTZ  NOT NULL,
    failed_login_count   SMALLINT     NOT NULL DEFAULT 0 CHECK (failed_login_count >= 0),
    locked_until         TIMESTAMPTZ,
    last_login_at        TIMESTAMPTZ,
    password_changed_at  TIMESTAMPTZ  NOT NULL DEFAULT now(),
    created_at           TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS customer_otps (
    otp_id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    phone            VARCHAR(10)  NOT NULL CHECK (phone ~ '^0[0-9]{9}$'),
    purpose          VARCHAR(12)  NOT NULL CHECK (purpose IN ('REGISTER','RESET_PW','CHANGE_PHONE')),
    code_hash        CHAR(64)     NOT NULL,          -- SHA-256 hex của (mã OTP + pepper)
    channel          VARCHAR(10)  NOT NULL CHECK (channel IN ('ZALO_ZNS','SMS','DEV')),
    provider_msg_id  VARCHAR(100),
    attempt_count    SMALLINT     NOT NULL DEFAULT 0 CHECK (attempt_count >= 0),
    sent_at          TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at       TIMESTAMPTZ  NOT NULL,
    verified_at      TIMESTAMPTZ,
    ip_address       INET,
    CONSTRAINT ck_otp_expiry CHECK (expires_at > sent_at)
);
CREATE INDEX IF NOT EXISTS ix_otp_phone ON customer_otps(phone, purpose, sent_at DESC);

CREATE TABLE IF NOT EXISTS customer_consents (
    consent_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id     BIGINT      NOT NULL REFERENCES customers(customer_id),
    purpose         VARCHAR(20) NOT NULL CHECK (purpose IN ('ACCOUNT','PROMOTION','ZALO_MESSAGE')),
    granted         BOOLEAN     NOT NULL,
    policy_version  VARCHAR(20) NOT NULL,
    method          VARCHAR(12) NOT NULL CHECK (method IN ('WEB_SIGNUP','WEB_PROFILE')),
    ip_address      INET,
    user_agent      VARCHAR(255),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_consents_customer ON customer_consents(customer_id, purpose, created_at DESC);

CREATE TABLE IF NOT EXISTS customer_tier_history (
    history_id    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    customer_id   BIGINT   NOT NULL REFERENCES customers(customer_id),
    from_tier_id  SMALLINT REFERENCES membership_tiers(tier_id),
    to_tier_id    SMALLINT REFERENCES membership_tiers(tier_id),
    spend_12m     NUMERIC(14,0) NOT NULL DEFAULT 0,
    reason        VARCHAR(10) NOT NULL CHECK (reason IN ('UP','DOWN','KEEP','MANUAL')),
    changed_by    INT REFERENCES users(user_id),
    note          VARCHAR(255),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_tier_hist_manual CHECK ((reason = 'MANUAL') = (changed_by IS NOT NULL))
);
CREATE INDEX IF NOT EXISTS ix_tier_hist_customer ON customer_tier_history(customer_id, created_at DESC);

-- Liên kết hóa đơn với khách + QR nhận đơn
ALTER TABLE sales_invoices
    ADD COLUMN IF NOT EXISTS customer_id                 BIGINT REFERENCES customers(customer_id),
    ADD COLUMN IF NOT EXISTS customer_linked_at          TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS customer_link_method        VARCHAR(8),
    ADD COLUMN IF NOT EXISTS customer_linked_operator_id INT REFERENCES operators(operator_id),
    ADD COLUMN IF NOT EXISTS claim_token_hash            CHAR(64),
    ADD COLUMN IF NOT EXISTS claim_expires_at            TIMESTAMPTZ;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_si_customer_link') THEN
    ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_customer_link CHECK (
      (customer_id IS NULL AND customer_linked_at IS NULL AND customer_link_method IS NULL)
      OR (customer_id IS NOT NULL AND customer_linked_at IS NOT NULL
          AND customer_link_method IN ('COUNTER','QR_CLAIM')));
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_si_claim_token') THEN
    ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_claim_token
      CHECK ((claim_token_hash IS NULL) = (claim_expires_at IS NULL));
  END IF;
END $$;
CREATE UNIQUE INDEX IF NOT EXISTS ux_si_claim_token ON sales_invoices(claim_token_hash) WHERE claim_token_hash IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_si_customer ON sales_invoices(customer_id, confirmed_at DESC) WHERE customer_id IS NOT NULL;

ALTER TABLE sales_returns ADD COLUMN IF NOT EXISTS customer_id BIGINT REFERENCES customers(customer_id);
CREATE INDEX IF NOT EXISTS ix_sr_customer ON sales_returns(customer_id) WHERE customer_id IS NOT NULL;

-- ---------------------------------------------------------------------
-- PHẦN VOUCHER
-- ---------------------------------------------------------------------
CREATE TABLE IF NOT EXISTS voucher_campaigns (
    campaign_id            INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    campaign_code          VARCHAR(30)  NOT NULL UNIQUE,
    campaign_name          VARCHAR(150) NOT NULL,
    code_type              VARCHAR(10)  NOT NULL CHECK (code_type IN ('SHARED','PERSONAL')),
    source                 VARCHAR(12)  NOT NULL DEFAULT 'MANUAL' CHECK (source IN ('MANUAL','TIER_REWARD','WELCOME')),
    discount_type          VARCHAR(10)  NOT NULL CHECK (discount_type IN ('PERCENT','AMOUNT','GIFT_ITEM')),
    discount_value         NUMERIC(14,2),
    max_discount           NUMERIC(14,0),
    gift_variant_id        INT REFERENCES product_variants(variant_id),
    gift_quantity          SMALLINT,
    min_order              NUMERIC(14,0) NOT NULL DEFAULT 0 CHECK (min_order >= 0),
    scope                  VARCHAR(10)  NOT NULL DEFAULT 'ALL' CHECK (scope IN ('ALL','PRODUCT','VARIANT')),
    starts_at              TIMESTAMPTZ  NOT NULL,
    ends_at                TIMESTAMPTZ  NOT NULL,
    valid_days_after_issue SMALLINT CHECK (valid_days_after_issue > 0),
    total_limit            INT CHECK (total_limit > 0),
    per_customer_limit     INT CHECK (per_customer_limit > 0),
    requires_member        BOOLEAN      NOT NULL DEFAULT FALSE,
    promo_notice_no        VARCHAR(50),
    promo_notice_date      DATE,
    status                 VARCHAR(10)  NOT NULL DEFAULT 'DRAFT' CHECK (status IN ('DRAFT','ACTIVE','PAUSED','ENDED')),
    created_by             INT NOT NULL REFERENCES users(user_id),
    created_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    updated_at             TIMESTAMPTZ  NOT NULL DEFAULT now(),
    CONSTRAINT ck_vc_time CHECK (ends_at > starts_at),
    CONSTRAINT ck_vc_value CHECK (
        (discount_type = 'PERCENT'   AND discount_value > 0 AND discount_value <= 100 AND max_discount > 0
                                     AND gift_variant_id IS NULL AND gift_quantity IS NULL)
     OR (discount_type = 'AMOUNT'    AND discount_value > 0 AND gift_variant_id IS NULL AND gift_quantity IS NULL)
     OR (discount_type = 'GIFT_ITEM' AND discount_value IS NULL AND gift_variant_id IS NOT NULL AND gift_quantity > 0)),
    CONSTRAINT ck_vc_source CHECK (source = 'MANUAL' OR code_type = 'PERSONAL')
);

CREATE TABLE IF NOT EXISTS voucher_campaign_targets (
    target_id    INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    campaign_id  INT NOT NULL REFERENCES voucher_campaigns(campaign_id) ON DELETE CASCADE,
    product_id   INT REFERENCES products(product_id),
    variant_id   INT REFERENCES product_variants(variant_id),
    CONSTRAINT ck_vct_one CHECK ((product_id IS NULL) <> (variant_id IS NULL)),
    CONSTRAINT uq_vct UNIQUE NULLS NOT DISTINCT (campaign_id, product_id, variant_id)
);

CREATE TABLE IF NOT EXISTS tier_rewards (
    tier_reward_id  INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    tier_id         SMALLINT NOT NULL REFERENCES membership_tiers(tier_id),
    campaign_id     INT      NOT NULL REFERENCES voucher_campaigns(campaign_id),
    quantity        SMALLINT NOT NULL DEFAULT 1 CHECK (quantity > 0),
    is_active       BOOLEAN  NOT NULL DEFAULT TRUE,
    CONSTRAINT uq_tier_reward UNIQUE (tier_id, campaign_id)
);

CREATE TABLE IF NOT EXISTS vouchers (
    voucher_id       BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    campaign_id      INT NOT NULL REFERENCES voucher_campaigns(campaign_id),
    code             VARCHAR(20) NOT NULL UNIQUE CHECK (code = upper(code)),
    customer_id      BIGINT REFERENCES customers(customer_id),       -- NULL = mã chung
    status           VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','USED','REVOKED')),
    valid_from       TIMESTAMPTZ NOT NULL,
    valid_until      TIMESTAMPTZ NOT NULL,
    issue_reason     VARCHAR(12) NOT NULL DEFAULT 'MANUAL'
                     CHECK (issue_reason IN ('MANUAL','SHARED_CODE','TIER_UP','WELCOME','COMPENSATE')),
    tier_history_id  BIGINT REFERENCES customer_tier_history(history_id),
    issued_by        INT REFERENCES users(user_id),
    issued_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at       TIMESTAMPTZ,
    revoke_note      VARCHAR(255),
    CONSTRAINT ck_v_time CHECK (valid_until > valid_from),
    CONSTRAINT ck_v_revoked CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL)),
    CONSTRAINT ck_v_tier CHECK ((issue_reason = 'TIER_UP') = (tier_history_id IS NOT NULL)),
    CONSTRAINT ck_v_shared CHECK ((issue_reason = 'SHARED_CODE') = (customer_id IS NULL))
);
CREATE INDEX IF NOT EXISTS ix_vouchers_customer ON vouchers(customer_id, status) WHERE customer_id IS NOT NULL;
CREATE INDEX IF NOT EXISTS ix_vouchers_campaign ON vouchers(campaign_id);

-- Mỗi lần áp mã vào một đơn = 1 dòng. Phần giảm phân bổ xuống từng dòng lúc bán và giữ cố định (pro-rata).
CREATE TABLE IF NOT EXISTS voucher_redemptions (
    redemption_id     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    voucher_id        BIGINT NOT NULL REFERENCES vouchers(voucher_id),
    sales_invoice_id  BIGINT NOT NULL REFERENCES sales_invoices(sales_invoice_id),
    customer_id       BIGINT REFERENCES customers(customer_id),
    basis_amount      NUMERIC(14,0) NOT NULL CHECK (basis_amount >= 0),   -- tổng giá gốc phần hàng được tính giảm
    discount_amount   NUMERIC(14,0) NOT NULL CHECK (discount_amount >= 0),
    status            VARCHAR(10) NOT NULL DEFAULT 'HELD'
                      CHECK (status IN ('HELD','APPLIED','RELEASED','RETURNED')),
    -- HELD: đang giữ trên đơn chờ; APPLIED: đơn đã xác nhận; RELEASED: gỡ mã / đơn chờ bị hủy;
    -- RETURNED: đơn bị trả hết, lượt không còn tính (phần giảm vẫn giữ để đối soát)
    note              VARCHAR(255),
    operator_id       INT REFERENCES operators(operator_id) DEFAULT fn_current_operator(),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);
-- 1 đơn chỉ có 1 voucher đang hiệu lực
CREATE UNIQUE INDEX IF NOT EXISTS ux_vr_one_active ON voucher_redemptions(sales_invoice_id)
    WHERE status IN ('HELD','APPLIED');
CREATE INDEX IF NOT EXISTS ix_vr_voucher ON voucher_redemptions(voucher_id, status);

CREATE TABLE IF NOT EXISTS voucher_line_allocations (
    redemption_id  BIGINT NOT NULL REFERENCES voucher_redemptions(redemption_id) ON DELETE CASCADE,
    sales_line_id  BIGINT NOT NULL REFERENCES sales_invoice_lines(sales_line_id),
    quantity       INT    NOT NULL CHECK (quantity > 0),          -- số túi của dòng lúc bán
    amount         NUMERIC(14,0) NOT NULL CHECK (amount >= 0),
    PRIMARY KEY (redemption_id, sales_line_id)
);

-- Đổi/trả khi đơn có voucher: phần giảm của túi trả, tiền thu hồi ưu đãi, xử lý mã
ALTER TABLE sales_return_lines ADD COLUMN IF NOT EXISTS discount_share NUMERIC(14,0) NOT NULL DEFAULT 0;
ALTER TABLE sales_returns
    ADD COLUMN IF NOT EXISTS voucher_clawback NUMERIC(14,0) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS voucher_action   VARCHAR(10)   NOT NULL DEFAULT 'NONE';
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_srl_discount_share') THEN
    ALTER TABLE sales_return_lines ADD CONSTRAINT ck_srl_discount_share CHECK (discount_share >= 0);
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_sr_voucher') THEN
    ALTER TABLE sales_returns ADD CONSTRAINT ck_sr_voucher CHECK (voucher_clawback >= 0
      AND voucher_action IN ('NONE','KEEP','CLAWBACK','RESTORE','COMPENSATE'));
  END IF;
END $$;

-- Tiền giảm đã tính vào từng hóa đơn (do app ghi khi áp mã / khi đổi hàng)
ALTER TABLE sales_invoices
    ADD COLUMN IF NOT EXISTS discount_amount  NUMERIC(14,0) NOT NULL DEFAULT 0,
    ADD COLUMN IF NOT EXISTS discount_reclaim NUMERIC(14,0) NOT NULL DEFAULT 0;
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_si_discount') THEN
    ALTER TABLE sales_invoices ADD CONSTRAINT ck_si_discount
      CHECK (discount_amount >= 0 AND discount_reclaim >= 0);
  END IF;
END $$;

-- ---------------------------------------------------------------------
-- TÍNH TIỀN: phải thu = tổng dòng - discount_amount + discount_reclaim
-- ---------------------------------------------------------------------
CREATE OR REPLACE FUNCTION public.fn_calc_invoice_status(p_id bigint)
 RETURNS TABLE(payment_status text, return_status text, refund_status text, has_exchange boolean,
               has_return boolean, has_defect boolean, has_rejected_return boolean)
 LANGUAGE sql STABLE SET search_path TO 'public', 'pg_temp'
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
$function$;

CREATE OR REPLACE FUNCTION public.trg_si_discount_recalc() RETURNS trigger
 LANGUAGE plpgsql SET search_path TO 'public', 'pg_temp' AS $$
BEGIN
  PERFORM fn_recalc_invoice_status(NEW.sales_invoice_id);
  RETURN NULL;
END $$;
DROP TRIGGER IF EXISTS recalc_status_discount ON sales_invoices;
CREATE TRIGGER recalc_status_discount AFTER UPDATE OF discount_amount, discount_reclaim ON sales_invoices
  FOR EACH ROW EXECUTE FUNCTION trg_si_discount_recalc();

CREATE OR REPLACE VIEW v_sales_invoice_totals AS
SELECT si.sales_invoice_id, si.invoice_no, si.order_status, si.payment_status, si.return_status, si.refund_status,
       si.created_at, si.confirmed_at,
       COALESCE(sum(l.quantity::numeric * l.unit_price), 0::numeric) AS total_amount,
       si.status,
       si.discount_amount, si.discount_reclaim,
       COALESCE(sum(l.quantity::numeric * l.unit_price), 0::numeric) - si.discount_amount + si.discount_reclaim AS net_amount,
       si.customer_id
FROM sales_invoices si
LEFT JOIN sales_invoice_lines l ON l.sales_invoice_id = si.sales_invoice_id
GROUP BY si.sales_invoice_id;

-- Giá thực thu từng dòng = giá gốc - phần giảm phân bổ lúc bán
CREATE OR REPLACE VIEW v_sales_line_net AS
SELECT l.sales_line_id, l.sales_invoice_id, l.variant_id, l.quantity, l.unit_price,
       l.quantity * l.unit_price AS gross_amount,
       COALESCE(a.amount, 0) AS discount_amount,
       COALESCE(a.quantity, 0) AS discount_quantity,
       CASE WHEN COALESCE(a.quantity, 0) > 0 THEN round(a.amount / a.quantity, 0) ELSE 0 END AS discount_per_unit
FROM sales_invoice_lines l
LEFT JOIN LATERAL (
    SELECT SUM(va.amount) AS amount, SUM(va.quantity) AS quantity
    FROM voucher_line_allocations va
    JOIN voucher_redemptions vr ON vr.redemption_id = va.redemption_id AND vr.status IN ('HELD','APPLIED','RETURNED')
    WHERE va.sales_line_id = l.sales_line_id) a ON TRUE;

-- Chi tiêu tính hạng: tiền thực thu - tiền hoàn, chỉ đơn đã qua N ngày và không còn phiếu chờ
CREATE OR REPLACE VIEW v_customer_spend AS
WITH cfg AS (
    SELECT COALESCE((SELECT setting_value::int FROM system_settings WHERE setting_key = 'tier.count_after_days'), 7) AS d,
           COALESCE((SELECT setting_value::int FROM system_settings WHERE setting_key = 'tier.window_months'), 12) AS m),
inv AS (
    SELECT si.customer_id, si.sales_invoice_id
    FROM sales_invoices si, cfg
    WHERE si.customer_id IS NOT NULL AND si.order_status = 'COMPLETED'
      AND si.confirmed_at <= now() - make_interval(days => cfg.d)
      AND si.confirmed_at >  now() - make_interval(months => cfg.m)
      AND NOT EXISTS (SELECT 1 FROM sales_returns sr WHERE sr.sales_invoice_id = si.sales_invoice_id AND sr.status = 'PENDING'))
SELECT inv.customer_id,
       COALESCE(SUM(CASE WHEN p.payment_kind = 'CHARGE' THEN p.amount ELSE -p.amount END), 0)::numeric(14,0) AS spend_12m,
       COUNT(DISTINCT inv.sales_invoice_id) AS invoice_count
FROM inv
LEFT JOIN payments p ON p.sales_invoice_id = inv.sales_invoice_id AND p.status = 'SUCCESS'
LEFT JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
WHERE p.payment_id IS NULL OR pm.method_code <> 'EXCHANGE_CREDIT'
GROUP BY inv.customer_id;

-- Truy xuất lô theo khách
CREATE OR REPLACE VIEW v_customer_lot_purchases AS
SELECT si.customer_id, a.lot_id, lo.lot_code, si.sales_invoice_id, si.invoice_no, si.confirmed_at,
       l.variant_id, a.quantity
FROM sales_invoices si
JOIN sales_invoice_lines l     ON l.sales_invoice_id = si.sales_invoice_id
JOIN sales_line_allocations a  ON a.sales_line_id = l.sales_line_id
JOIN lots lo                   ON lo.lot_id = a.lot_id
WHERE si.customer_id IS NOT NULL AND si.order_status = 'COMPLETED';

-- ---------------------------------------------------------------------
-- DỮ LIỆU CỨNG: hạng ví dụ, thiết lập, quyền
-- ---------------------------------------------------------------------
INSERT INTO membership_tiers (tier_code, tier_name, min_spend, sort_order, color_hex) VALUES
 ('IRON','Sắt',0,1,'#6B6B6B'), ('BRONZE','Đồng',500000,2,'#8C5A3C'), ('SILVER','Bạc',1000000,3,'#9AA4AE'),
 ('GOLD','Vàng',2000000,4,'#D4A017'), ('PLATINUM','Bạch Kim',3500000,5,'#3FA7A0'), ('EMERALD','Lục Bảo',5000000,6,'#2E8B57'),
 ('DIAMOND','Kim Cương',8000000,7,'#5B7FDB'), ('MASTER','Cao Thủ',12000000,8,'#8E44AD'),
 ('GRANDMASTER','Đại Cao Thủ',18000000,9,'#C0392B'), ('CHALLENGER','Thách Đấu',25000000,10,'#E6B422')
ON CONFLICT (tier_code) DO NOTHING;

INSERT INTO system_settings (setting_key, setting_value, description) VALUES
 ('customer.claim_days','7','Số ngày QR trên hóa đơn còn dùng để nhận đơn vào tài khoản'),
 ('customer.policy_version','2026-12-09','Phiên bản điều khoản dữ liệu cá nhân khách đồng ý'),
 ('customer.counter_link_minutes','10','Số phút sau xác nhận đơn nhân viên còn gắn/gỡ khách'),
 ('otp.channel','DEV','Kênh gửi OTP: ZALO_ZNS | SMS | DEV (DEV ghi mã ra log, chỉ dùng khi phát triển)'),
 ('otp.ttl_seconds','300','Thời hạn mã OTP'),
 ('otp.max_attempts','5','Số lần nhập sai tối đa mỗi mã'),
 ('otp.resend_seconds','60','Thời gian chờ gửi lại'),
 ('otp.daily_limit','5','Số OTP tối đa mỗi SĐT mỗi ngày'),
 ('customer.max_failed_login','5','Số lần sai mật khẩu trước khi khóa 15 phút'),
 ('tier.window_months','12','Cửa sổ tính chi tiêu xét hạng'),
 ('tier.count_after_days','7','Đơn chỉ tính chi tiêu sau số ngày này (bằng hạn đổi/trả)'),
 ('tier.hold_months','12','Thời gian giữ hạng kể từ ngày lên'),
 ('voucher.code_length','8','Độ dài mã voucher cá nhân sinh tự động')
ON CONFLICT (setting_key) DO NOTHING;

INSERT INTO permissions (permission_code, permission_name, module) VALUES
 ('CUSTOMER_LOOKUP','Tìm khách theo SĐT, gắn khách vào đơn','Khách hàng'),
 ('CUSTOMER_MANAGE','Xem, khóa, ẩn danh hóa khách; truy xuất lô theo khách','Khách hàng'),
 ('TIER_MANAGE','Cấu hình hạng thành viên và quà tri ân','Khách hàng'),
 ('VOUCHER_APPLY','Áp mã voucher vào đơn','Voucher'),
 ('VOUCHER_MANAGE','Quản lý chiến dịch và mã voucher','Voucher')
ON CONFLICT (permission_code) DO NOTHING;

INSERT INTO role_permissions (role_id, permission_id)
SELECT r.role_id, p.permission_id FROM roles r JOIN permissions p ON
   (r.role_code = 'OWNER' AND p.permission_code IN ('CUSTOMER_LOOKUP','CUSTOMER_MANAGE','TIER_MANAGE','VOUCHER_APPLY','VOUCHER_MANAGE'))
OR (r.role_code = 'STAFF' AND p.permission_code IN ('CUSTOMER_LOOKUP','VOUCHER_APPLY'))
ON CONFLICT DO NOTHING;

COMMIT;
