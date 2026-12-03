-- ============================================================================
-- ERD LEVEL 3 (PHYSICAL) - HỆ THỐNG BÁN CÀ PHÊ ĐẶC SẢN TẠI QUẦY
-- RDBMS: PostgreSQL 16 | Chuẩn hóa: 3NF/BCNF, dữ liệu dẫn xuất tính bằng VIEW
-- Văn bản tiếng Việt: UTF-8, Unicode NFC, sắp xếp ICU vi-VN, tìm kiếm không dấu
-- 46 bảng, 6 view
-- BẢN CHỐT 2026-11-17 (khớp DB Supabase), cập nhật 2026-11-25. Thay đổi so với bản gốc:
--   * variant_images: thêm public_id (Cloudinary)
--   * lots: thêm qr_url, qr_public_id (ảnh QR lô trên Cloudinary)   [2026-11-25]
--   * disposal_reasons: thêm DAMAGED, DEFECTIVE (hủy hàng hỏng)       [2026-11-25]
--     (DB đang chạy: dùng file migration_2026_11_25_lot_qr_disposal.sql)
--   * stock_counts.status: thêm DRAFT (phiếu kiểm kê nháp)
--   * Dữ liệu bắt buộc ở cuối file: inventory.near_expiry_days, disposal_reasons EXPIRED
-- ============================================================================

-- ---------------------------------------------------------------- Tiếng Việt: extension, collation, domain

-- Yêu cầu: database tạo với ENCODING 'UTF8', ví dụ:
--   CREATE DATABASE coffee_shop ENCODING 'UTF8' TEMPLATE template0
--          LOCALE_PROVIDER icu ICU_LOCALE 'vi-VN' LOCALE 'C.UTF-8';
SET client_encoding = 'UTF8';

CREATE EXTENSION IF NOT EXISTS unaccent;   -- bỏ dấu khi tìm kiếm: "cau dat" tìm ra "Cầu Đất"
CREATE EXTENSION IF NOT EXISTS pg_trgm;    -- tìm gần đúng, gõ thiếu/sai vẫn ra

-- Sắp xếp theo bảng chữ cái tiếng Việt (a ă â b c d đ e ê ...)
CREATE COLLATION IF NOT EXISTS vi_vn (provider = icu, locale = 'vi-VN');

-- Khóa tìm kiếm: chuẩn NFC -> bỏ dấu -> chữ thường (IMMUTABLE để dùng được trong index)
CREATE FUNCTION f_search_key(t text) RETURNS text
LANGUAGE sql IMMUTABLE PARALLEL SAFE STRICT AS
$$ SELECT lower(public.unaccent('public.unaccent'::regdictionary, normalize(t, NFC))) $$;

-- ---------------- Domain: kiểu dữ liệu dùng chung ----------------
-- Văn bản tiếng Việt: bắt buộc Unicode NFC (dựng sẵn), không khoảng trắng thừa ở 2 đầu, không rỗng
CREATE DOMAIN d_name    AS VARCHAR(200) COLLATE vi_vn
  CHECK (VALUE IS NFC NORMALIZED AND VALUE = btrim(VALUE) AND VALUE <> '');
CREATE DOMAIN d_address AS VARCHAR(255) COLLATE vi_vn
  CHECK (VALUE IS NFC NORMALIZED AND VALUE = btrim(VALUE) AND VALUE <> '');
CREATE DOMAIN d_note    AS VARCHAR(500) COLLATE vi_vn
  CHECK (VALUE IS NFC NORMALIZED AND VALUE = btrim(VALUE) AND VALUE <> '');
CREATE DOMAIN d_text    AS TEXT COLLATE vi_vn
  CHECK (VALUE IS NFC NORMALIZED AND btrim(VALUE) <> '');
-- Mã nội bộ: chỉ chữ IN HOA không dấu, số, _ - .
CREATE DOMAIN d_code    AS VARCHAR(40)
  CHECK (VALUE ~ '^[A-Z0-9][A-Z0-9_.-]*$');
CREATE DOMAIN d_email   AS VARCHAR(255)
  CHECK (VALUE = lower(VALUE) AND VALUE ~ '^[^@\s]+@[^@\s]+\.[^@\s]+$');
CREATE DOMAIN d_phone   AS VARCHAR(15)
  CHECK (VALUE ~ '^(\+84|0)[0-9]{9,10}$');
CREATE DOMAIN d_tax_code AS VARCHAR(14)
  CHECK (VALUE ~ '^[0-9]{10}(-[0-9]{3})?$');          -- MST 10 số hoặc 10-3
CREATE DOMAIN d_username AS VARCHAR(50)
  CHECK (VALUE ~ '^[a-z0-9_.]{3,50}$');                -- không dấu, chữ thường


-- ---------------------------------------------------------------- Tài khoản & hệ thống
-- Vai trò (CCH, NV quầy...)
CREATE TABLE roles (
    role_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    role_code d_code NOT NULL UNIQUE,
    role_name d_name NOT NULL,
    description d_text
);
COMMENT ON TABLE roles IS 'Vai trò (CCH, NV quầy...)';

-- Quyền chức năng
CREATE TABLE permissions (
    permission_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    permission_code d_code NOT NULL UNIQUE,
    permission_name d_name NOT NULL,
    module VARCHAR(40) NOT NULL
);
COMMENT ON TABLE permissions IS 'Quyền chức năng';

-- Gán quyền cho vai trò (N-N)
CREATE TABLE role_permissions (
    role_id INT NOT NULL REFERENCES roles(role_id),
    permission_id INT NOT NULL REFERENCES permissions(permission_id),
    PRIMARY KEY (role_id, permission_id)
);
COMMENT ON TABLE role_permissions IS 'Gán quyền cho vai trò (N-N)';

-- Người dùng: chủ cửa hàng + tài khoản quầy dùng chung
CREATE TABLE users (
    user_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    role_id INT NOT NULL REFERENCES roles(role_id),
    username d_username NOT NULL UNIQUE,
    password_hash VARCHAR(255) NOT NULL,
    full_name d_name NOT NULL,
    email d_email UNIQUE,
    phone d_phone,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_login_at TIMESTAMPTZ,
    CHECK (status IN ('ACTIVE','LOCKED'))
);
COMMENT ON TABLE users IS 'Người dùng: chủ cửa hàng + tài khoản quầy dùng chung';

-- Mã khôi phục mật khẩu gửi qua email
CREATE TABLE password_reset_tokens (
    token_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id INT NOT NULL REFERENCES users(user_id),
    token_hash VARCHAR(255) NOT NULL UNIQUE,
    expires_at TIMESTAMPTZ NOT NULL,
    used_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE password_reset_tokens IS 'Mã khôi phục mật khẩu gửi qua email';

-- Lịch sử đăng nhập (máy quầy dùng chung)
CREATE TABLE login_histories (
    login_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id INT REFERENCES users(user_id),
    attempted_username VARCHAR(50),
    is_success BOOLEAN NOT NULL,
    ip_address INET,
    user_agent VARCHAR(255),
    logged_in_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    logged_out_at TIMESTAMPTZ,
    CHECK ((user_id IS NULL) = (attempted_username IS NOT NULL)),
    CHECK (is_success OR logged_out_at IS NULL),
    CHECK (user_id IS NOT NULL OR NOT is_success)
);
COMMENT ON TABLE login_histories IS 'Lịch sử đăng nhập (máy quầy dùng chung)';

-- Email đã gửi qua Brevo
CREATE TABLE email_logs (
    email_log_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id INT REFERENCES users(user_id),
    to_email d_email NOT NULL,
    template_code d_code NOT NULL,
    provider_message_id VARCHAR(100) UNIQUE,
    status VARCHAR(10) NOT NULL,
    error_message VARCHAR(500),
    sent_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (status IN ('SENT','FAILED')),
    CHECK (status = 'FAILED' OR error_message IS NULL)
);
COMMENT ON TABLE email_logs IS 'Email đã gửi qua Brevo';

-- Nhật ký thao tác nhạy cảm (sửa/hủy đơn, phân quyền...)
CREATE TABLE audit_logs (
    audit_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id INT REFERENCES users(user_id),
    action VARCHAR(50) NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    entity_id BIGINT,
    detail JSONB,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE audit_logs IS 'Nhật ký thao tác nhạy cảm (sửa/hủy đơn, phân quyền...)';

-- Cấu hình: thông tin cửa hàng, số ngày cận hạn...
CREATE TABLE system_settings (
    setting_key VARCHAR(60) PRIMARY KEY,
    setting_value TEXT NOT NULL,
    description d_text,
    updated_by INT REFERENCES users(user_id),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
COMMENT ON TABLE system_settings IS 'Cấu hình: thông tin cửa hàng, số ngày cận hạn...';


-- ---------------------------------------------------------------- Danh mục chuyên môn
-- Tỉnh/thành
CREATE TABLE provinces (
    province_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    province_name d_name NOT NULL
);
COMMENT ON TABLE provinces IS 'Tỉnh/thành';

-- Vùng trồng (Cầu Đất, Khe Sanh...)
CREATE TABLE growing_regions (
    region_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    province_id INT NOT NULL REFERENCES provinces(province_id),
    region_name d_name NOT NULL,
    altitude_min_m INT,
    altitude_max_m INT,
    soil d_text,
    climate d_text,
    description d_text,
    CHECK (altitude_min_m IS NULL OR altitude_max_m IS NULL OR altitude_min_m <= altitude_max_m)
);
COMMENT ON TABLE growing_regions IS 'Vùng trồng (Cầu Đất, Khe Sanh...)';

-- Loài cà phê (Arabica, Robusta, Liberica, Excelsa)
CREATE TABLE coffee_species (
    species_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    species_name d_name NOT NULL,
    description d_text
);
COMMENT ON TABLE coffee_species IS 'Loài cà phê (Arabica, Robusta, Liberica, Excelsa)';

-- Giống cà phê
CREATE TABLE coffee_varieties (
    variety_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    species_id INT NOT NULL REFERENCES coffee_species(species_id),
    variety_name d_name NOT NULL,
    description d_text
);
COMMENT ON TABLE coffee_varieties IS 'Giống cà phê';

-- Phương pháp sơ chế
CREATE TABLE processing_methods (
    process_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    process_name d_name NOT NULL,
    description d_text
);
COMMENT ON TABLE processing_methods IS 'Phương pháp sơ chế';

-- Mức rang
CREATE TABLE roast_levels (
    roast_level_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    roast_name d_name NOT NULL,
    sort_order SMALLINT NOT NULL UNIQUE,
    description d_text
);
COMMENT ON TABLE roast_levels IS 'Mức rang';

-- Phương pháp pha
CREATE TABLE brew_methods (
    brew_method_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    method_name d_name NOT NULL,
    coffee_water_ratio VARCHAR(20),
    water_temp_c VARCHAR(20),
    brew_time VARCHAR(30),
    guide d_text
);
COMMENT ON TABLE brew_methods IS 'Phương pháp pha';

-- Độ xay / dạng sản phẩm (gồm cả Nguyên hạt)
CREATE TABLE grind_sizes (
    grind_size_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    grind_code d_code NOT NULL UNIQUE,
    grind_name d_name NOT NULL,
    is_whole_bean BOOLEAN NOT NULL DEFAULT false,
    sort_order SMALLINT NOT NULL UNIQUE,
    description d_text
);
COMMENT ON TABLE grind_sizes IS 'Độ xay / dạng sản phẩm (gồm cả Nguyên hạt)';

-- Độ xay phù hợp cho từng phương pháp pha (N-N)
CREATE TABLE brew_method_grind_sizes (
    brew_method_id INT NOT NULL REFERENCES brew_methods(brew_method_id),
    grind_size_id INT NOT NULL REFERENCES grind_sizes(grind_size_id),
    is_recommended BOOLEAN NOT NULL DEFAULT true,
    PRIMARY KEY (brew_method_id, grind_size_id)
);
COMMENT ON TABLE brew_method_grind_sizes IS 'Độ xay phù hợp cho từng phương pháp pha (N-N)';

-- Nốt hương (nhài, cam, socola...)
CREATE TABLE flavor_notes (
    flavor_note_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    note_name d_name NOT NULL,
    category VARCHAR(30) NOT NULL
);
COMMENT ON TABLE flavor_notes IS 'Nốt hương (nhài, cam, socola...)';


-- ---------------------------------------------------------------- Sản phẩm
-- Sản phẩm (trang QR chung, vd Cafe Robusta)
CREATE TABLE products (
    product_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_code d_code NOT NULL UNIQUE,
    product_name d_name NOT NULL,
    description d_text,
    qr_token VARCHAR(64) NOT NULL UNIQUE,
    status VARCHAR(12) NOT NULL DEFAULT 'ACTIVE',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (status IN ('ACTIVE','INACTIVE'))
);
COMMENT ON TABLE products IS 'Sản phẩm (trang QR chung, vd Cafe Robusta)';

-- Biến thể = tổ hợp vùng, giống, sơ chế, mức rang
CREATE TABLE product_variants (
    variant_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    product_id INT NOT NULL REFERENCES products(product_id),
    variant_code d_code NOT NULL UNIQUE,
    variant_name d_name NOT NULL,
    region_id INT REFERENCES growing_regions(region_id),
    variety_id INT REFERENCES coffee_varieties(variety_id),
    process_id INT REFERENCES processing_methods(process_id),
    roast_level_id INT REFERENCES roast_levels(roast_level_id),
    altitude_m INT,
    harvest_season VARCHAR(20),
    aroma_score SMALLINT,
    acidity_score SMALLINT,
    sweetness_score SMALLINT,
    bitterness_score SMALLINT,
    body_score SMALLINT,
    aftertaste_score SMALLINT,
    display_order SMALLINT NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (status IN ('DRAFT','ACTIVE','INACTIVE')),
    CHECK (status = 'DRAFT' OR (region_id IS NOT NULL AND variety_id IS NOT NULL AND process_id IS NOT NULL AND roast_level_id IS NOT NULL)),
    CHECK (aroma_score BETWEEN 1 AND 10),
    CHECK (acidity_score BETWEEN 1 AND 10),
    CHECK (sweetness_score BETWEEN 1 AND 10),
    CHECK (bitterness_score BETWEEN 1 AND 10),
    CHECK (body_score BETWEEN 1 AND 10),
    CHECK (aftertaste_score BETWEEN 1 AND 10)
);
COMMENT ON TABLE product_variants IS 'Biến thể = tổ hợp vùng, giống, sơ chế, mức rang';

-- Ảnh biến thể (thuộc tính đa trị)
CREATE TABLE variant_images (
    image_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    variant_id INT NOT NULL REFERENCES product_variants(variant_id),
    image_url VARCHAR(500) NOT NULL,
    sort_order SMALLINT NOT NULL DEFAULT 0,
    public_id VARCHAR(255) NOT NULL UNIQUE,              -- public_id Cloudinary (xóa/thay ảnh)
    UNIQUE (variant_id, sort_order)
);
COMMENT ON TABLE variant_images IS 'Ảnh biến thể (thuộc tính đa trị)';

-- Gợi ý pha cho biến thể (N-N)
CREATE TABLE variant_brew_methods (
    variant_id INT NOT NULL REFERENCES product_variants(variant_id),
    brew_method_id INT NOT NULL REFERENCES brew_methods(brew_method_id),
    note d_note,
    PRIMARY KEY (variant_id, brew_method_id)
);
COMMENT ON TABLE variant_brew_methods IS 'Gợi ý pha cho biến thể (N-N)';

-- Nốt hương của biến thể (N-N)
CREATE TABLE variant_flavor_notes (
    variant_id INT NOT NULL REFERENCES product_variants(variant_id),
    flavor_note_id INT NOT NULL REFERENCES flavor_notes(flavor_note_id),
    PRIMARY KEY (variant_id, flavor_note_id)
);
COMMENT ON TABLE variant_flavor_notes IS 'Nốt hương của biến thể (N-N)';

-- Gói bán (SKU): biến thể + trọng lượng + dạng hạt
CREATE TABLE packages (
    package_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    variant_id INT NOT NULL REFERENCES product_variants(variant_id),
    grind_size_id INT NOT NULL REFERENCES grind_sizes(grind_size_id),
    sku d_code NOT NULL UNIQUE,
    weight_g INT NOT NULL,
    min_stock_level INT NOT NULL DEFAULT 0,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    UNIQUE (variant_id, weight_g, grind_size_id),
    CHECK (weight_g > 0),
    CHECK (min_stock_level >= 0),
    CHECK (status IN ('ACTIVE','INACTIVE'))
);
COMMENT ON TABLE packages IS 'Gói bán (SKU): biến thể + trọng lượng + dạng hạt';

-- Lịch sử giá bán; giá hiện hành = bản ghi hiệu lực mới nhất
CREATE TABLE package_price_histories (
    price_history_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    package_id INT NOT NULL REFERENCES packages(package_id),
    sale_price NUMERIC(14,0) NOT NULL,
    effective_from TIMESTAMPTZ NOT NULL DEFAULT now(),
    changed_by INT NOT NULL REFERENCES users(user_id),
    note d_note,
    UNIQUE (package_id, effective_from),
    CHECK (sale_price >= 0)
);
COMMENT ON TABLE package_price_histories IS 'Lịch sử giá bán; giá hiện hành = bản ghi hiệu lực mới nhất';


-- ---------------------------------------------------------------- Nhập kho
-- Nhà cung cấp
CREATE TABLE suppliers (
    supplier_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    supplier_code d_code NOT NULL UNIQUE,
    supplier_name d_name NOT NULL,
    tax_code d_tax_code UNIQUE,
    address d_address,
    phone d_phone,
    email d_email,
    status VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
    CHECK (status IN ('ACTIVE','INACTIVE'))
);
COMMENT ON TABLE suppliers IS 'Nhà cung cấp';

-- Ánh xạ mã hàng NCC -> gói bán (nhớ cho lần nhập sau)
CREATE TABLE supplier_item_mappings (
    mapping_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    supplier_id INT NOT NULL REFERENCES suppliers(supplier_id),
    supplier_item_code VARCHAR(50) NOT NULL,
    package_id INT NOT NULL REFERENCES packages(package_id),
    UNIQUE (supplier_id, supplier_item_code)
);
COMMENT ON TABLE supplier_item_mappings IS 'Ánh xạ mã hàng NCC -> gói bán (nhớ cho lần nhập sau)';

-- Hóa đơn nhập (QR / mã tra cứu / nhập tay)
CREATE TABLE purchase_invoices (
    purchase_invoice_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    supplier_id INT NOT NULL REFERENCES suppliers(supplier_id),
    invoice_no VARCHAR(50) NOT NULL,
    lookup_code VARCHAR(50),
    invoice_date DATE NOT NULL,
    input_method VARCHAR(10) NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'DRAFT',
    created_by INT NOT NULL REFERENCES users(user_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    confirmed_at TIMESTAMPTZ,
    UNIQUE (supplier_id, invoice_no),
    CHECK (input_method IN ('QR','LOOKUP','MANUAL')),
    CHECK (status IN ('DRAFT','CONFIRMED','CANCELLED')),
    CHECK ((status = 'CONFIRMED') = (confirmed_at IS NOT NULL))
);
COMMENT ON TABLE purchase_invoices IS 'Hóa đơn nhập (QR / mã tra cứu / nhập tay)';

-- Dòng hóa đơn nhập
CREATE TABLE purchase_invoice_lines (
    purchase_line_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    purchase_invoice_id BIGINT NOT NULL REFERENCES purchase_invoices(purchase_invoice_id),
    line_no SMALLINT NOT NULL,
    package_id INT NOT NULL REFERENCES packages(package_id),
    supplier_item_code VARCHAR(50),
    supplier_item_name d_name,
    quantity INT NOT NULL,
    unit_cost NUMERIC(14,0) NOT NULL,
    UNIQUE (purchase_invoice_id, line_no),
    CHECK (quantity > 0),
    CHECK (unit_cost >= 0)
);
COMMENT ON TABLE purchase_invoice_lines IS 'Dòng hóa đơn nhập';

-- Lô hàng: mỗi dòng nhập sinh đúng 1 lô
CREATE TABLE lots (
    lot_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    purchase_line_id BIGINT NOT NULL UNIQUE REFERENCES purchase_invoice_lines(purchase_line_id),
    lot_code d_code NOT NULL UNIQUE,
    roast_date DATE,
    expiry_date DATE NOT NULL,
    qr_url VARCHAR(500),                                   -- link ảnh QR trên Cloudinary
    qr_public_id VARCHAR(255) UNIQUE,                      -- public_id Cloudinary (coffee-shop/lot-qr/<mã lô>)
    CHECK (roast_date IS NULL OR roast_date <= expiry_date)
);
COMMENT ON TABLE lots IS 'Lô hàng: mỗi dòng nhập sinh đúng 1 lô';


-- ---------------------------------------------------------------- Bán hàng & thanh toán
-- Hóa đơn bán tại quầy
CREATE TABLE sales_invoices (
    sales_invoice_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    invoice_no d_code NOT NULL UNIQUE,
    created_by INT NOT NULL REFERENCES users(user_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    cancelled_by INT REFERENCES users(user_id),
    cancelled_at TIMESTAMPTZ,
    cancel_reason d_note,
    is_restocked BOOLEAN,
    CHECK (status IN ('PENDING','PAID','CANCELLED')),
    CHECK ((status = 'CANCELLED') = (cancelled_at IS NOT NULL AND cancelled_by IS NOT NULL AND is_restocked IS NOT NULL))
);
COMMENT ON TABLE sales_invoices IS 'Hóa đơn bán tại quầy';

-- Chi tiết hóa đơn bán
CREATE TABLE sales_invoice_lines (
    sales_line_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sales_invoice_id BIGINT NOT NULL REFERENCES sales_invoices(sales_invoice_id),
    package_id INT NOT NULL REFERENCES packages(package_id),
    quantity INT NOT NULL,
    unit_price NUMERIC(14,0) NOT NULL,
    UNIQUE (sales_invoice_id, package_id, unit_price),   -- dòng = gói + đơn giá (giá theo lô, 03/12)
    CHECK (quantity > 0),
    CHECK (unit_price >= 0)
);
COMMENT ON TABLE sales_invoice_lines IS 'Chi tiết hóa đơn bán';

-- Chi tiết trừ kho: dòng bán lấy từ lô nào (FEFO)
CREATE TABLE sales_line_allocations (
    allocation_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sales_line_id BIGINT NOT NULL REFERENCES sales_invoice_lines(sales_line_id),
    lot_id BIGINT NOT NULL REFERENCES lots(lot_id),
    quantity INT NOT NULL,
    UNIQUE (sales_line_id, lot_id),
    CHECK (quantity > 0)
);
COMMENT ON TABLE sales_line_allocations IS 'Chi tiết trừ kho: dòng bán lấy từ lô nào (FEFO)';

-- Phương thức thanh toán (Tiền mặt, VNPay...)
CREATE TABLE payment_methods (
    payment_method_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    method_code d_code NOT NULL UNIQUE,
    method_name d_name NOT NULL,
    is_online BOOLEAN NOT NULL,
    is_active BOOLEAN NOT NULL DEFAULT true
);
COMMENT ON TABLE payment_methods IS 'Phương thức thanh toán (Tiền mặt, VNPay...)';

-- Giao dịch thanh toán của hóa đơn
CREATE TABLE payments (
    payment_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    sales_invoice_id BIGINT NOT NULL REFERENCES sales_invoices(sales_invoice_id),
    payment_method_id INT NOT NULL REFERENCES payment_methods(payment_method_id),
    amount NUMERIC(14,0) NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'PENDING',
    confirmed_by INT REFERENCES users(user_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    paid_at TIMESTAMPTZ,
    CHECK (amount > 0),
    CHECK (status IN ('PENDING','SUCCESS','FAILED','CANCELLED')),
    CHECK ((status = 'SUCCESS') = (paid_at IS NOT NULL))
);
COMMENT ON TABLE payments IS 'Giao dịch thanh toán của hóa đơn';

-- Thông tin riêng của giao dịch qua cổng (1-1 với payments)
CREATE TABLE payment_gateway_transactions (
    payment_id BIGINT PRIMARY KEY REFERENCES payments(payment_id),
    txn_ref VARCHAR(50) NOT NULL UNIQUE,
    gateway_txn_no VARCHAR(50),
    bank_code VARCHAR(20),
    response_code VARCHAR(5),
    pay_date TIMESTAMPTZ
);
COMMENT ON TABLE payment_gateway_transactions IS 'Thông tin riêng của giao dịch qua cổng (1-1 với payments)';

-- Log thô IPN/Return từ VNPay (đối soát)
CREATE TABLE payment_gateway_logs (
    log_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    payment_id BIGINT REFERENCES payments(payment_id),
    source VARCHAR(10) NOT NULL,
    payload JSONB NOT NULL,
    signature_valid BOOLEAN NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (source IN ('IPN','RETURN'))
);
COMMENT ON TABLE payment_gateway_logs IS 'Log thô IPN/Return từ VNPay (đối soát)';


-- ---------------------------------------------------------------- Tồn kho & thông báo
-- Phiếu kiểm kê / điều chỉnh tồn
CREATE TABLE stock_counts (
    stock_count_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    count_type VARCHAR(12) NOT NULL,
    status VARCHAR(10) NOT NULL DEFAULT 'PENDING',
    created_by INT NOT NULL REFERENCES users(user_id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_by INT REFERENCES users(user_id),
    reviewed_at TIMESTAMPTZ,
    note d_note,
    CHECK (count_type IN ('COUNT','ADJUSTMENT')),
    CONSTRAINT ck_stock_counts_status CHECK (status IN ('DRAFT','PENDING','APPROVED','REJECTED')),
    CONSTRAINT ck_stock_counts_review CHECK ((status IN ('DRAFT','PENDING')) = (reviewed_by IS NULL AND reviewed_at IS NULL))
);
COMMENT ON TABLE stock_counts IS 'Phiếu kiểm kê / điều chỉnh tồn';

-- Chi tiết kiểm kê theo lô
CREATE TABLE stock_count_lines (
    count_line_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    stock_count_id BIGINT NOT NULL REFERENCES stock_counts(stock_count_id),
    lot_id BIGINT NOT NULL REFERENCES lots(lot_id),
    system_qty INT NOT NULL,
    counted_qty INT NOT NULL,
    note d_note,
    UNIQUE (stock_count_id, lot_id),
    CHECK (system_qty >= 0 AND counted_qty >= 0)
);
COMMENT ON TABLE stock_count_lines IS 'Chi tiết kiểm kê theo lô';

-- Lý do xuất hủy (hết hạn, hỏng bao bì...)
CREATE TABLE disposal_reasons (
    disposal_reason_id INT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    reason_code d_code NOT NULL UNIQUE,
    reason_name d_name NOT NULL,
    counts_as_loss BOOLEAN NOT NULL DEFAULT true
);
COMMENT ON TABLE disposal_reasons IS 'Lý do xuất hủy (hết hạn, hỏng bao bì...)';

-- Phiếu xuất hủy (lô hết hạn, hỏng)
CREATE TABLE disposals (
    disposal_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    created_by INT NOT NULL REFERENCES users(user_id),
    disposed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    disposal_reason_id INT NOT NULL REFERENCES disposal_reasons(disposal_reason_id),
    note d_note
);
COMMENT ON TABLE disposals IS 'Phiếu xuất hủy (lô hết hạn, hỏng)';

-- Chi tiết xuất hủy theo lô
CREATE TABLE disposal_lines (
    disposal_line_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    disposal_id BIGINT NOT NULL REFERENCES disposals(disposal_id),
    lot_id BIGINT NOT NULL REFERENCES lots(lot_id),
    quantity INT NOT NULL,
    UNIQUE (disposal_id, lot_id),
    CHECK (quantity > 0)
);
COMMENT ON TABLE disposal_lines IS 'Chi tiết xuất hủy theo lô';

-- Sổ cái biến động tồn (append-only), tồn = SUM theo lô
CREATE TABLE stock_movements (
    movement_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    lot_id BIGINT NOT NULL REFERENCES lots(lot_id),
    movement_type VARCHAR(16) NOT NULL,
    quantity_change INT NOT NULL,
    sales_invoice_id BIGINT REFERENCES sales_invoices(sales_invoice_id),
    disposal_id BIGINT REFERENCES disposals(disposal_id),
    stock_count_id BIGINT REFERENCES stock_counts(stock_count_id),
    performed_by INT REFERENCES users(user_id),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (movement_type IN ('IMPORT','SALE','SALE_RETURN','DISPOSAL','ADJUSTMENT')),
    CHECK (quantity_change <> 0),
    CHECK (
    (movement_type = 'IMPORT'      AND quantity_change > 0 AND sales_invoice_id IS NULL AND disposal_id IS NULL AND stock_count_id IS NULL) OR
    (movement_type = 'SALE'        AND quantity_change < 0 AND sales_invoice_id IS NOT NULL AND disposal_id IS NULL AND stock_count_id IS NULL) OR
    (movement_type = 'SALE_RETURN' AND quantity_change > 0 AND sales_invoice_id IS NOT NULL AND disposal_id IS NULL AND stock_count_id IS NULL) OR
    (movement_type = 'DISPOSAL'    AND quantity_change < 0 AND disposal_id IS NOT NULL AND sales_invoice_id IS NULL AND stock_count_id IS NULL) OR
    (movement_type = 'ADJUSTMENT'  AND stock_count_id IS NOT NULL AND sales_invoice_id IS NULL AND disposal_id IS NULL)
  )
);
COMMENT ON TABLE stock_movements IS 'Sổ cái biến động tồn (append-only), tồn = SUM theo lô';

-- Thông báo hệ thống (cận hạn, hết hạn, tồn thấp)
CREATE TABLE notifications (
    notification_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    notification_type VARCHAR(12) NOT NULL,
    lot_id BIGINT REFERENCES lots(lot_id),
    package_id INT REFERENCES packages(package_id),
    message d_note NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CHECK (notification_type IN ('NEAR_EXPIRY','EXPIRED','LOW_STOCK')),
    CHECK ((notification_type = 'LOW_STOCK' AND package_id IS NOT NULL AND lot_id IS NULL) OR (notification_type <> 'LOW_STOCK' AND lot_id IS NOT NULL AND package_id IS NULL))
);
COMMENT ON TABLE notifications IS 'Thông báo hệ thống (cận hạn, hết hạn, tồn thấp)';

-- Trạng thái đã đọc theo từng CCH (N-N)
CREATE TABLE notification_reads (
    notification_id BIGINT NOT NULL REFERENCES notifications(notification_id),
    user_id INT NOT NULL REFERENCES users(user_id),
    read_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (notification_id, user_id)
);
COMMENT ON TABLE notification_reads IS 'Trạng thái đã đọc theo từng CCH (N-N)';


-- ---------------------------------------------------------------- Index
CREATE UNIQUE INDEX ux_payments_one_success ON payments (sales_invoice_id) WHERE status = 'SUCCESS';
CREATE INDEX ix_variants_product ON product_variants (product_id, display_order);
CREATE INDEX ix_packages_variant ON packages (variant_id);
CREATE INDEX ix_price_hist_pkg ON package_price_histories (package_id, effective_from DESC);
CREATE INDEX ix_login_user ON login_histories (user_id, logged_in_at DESC);
CREATE INDEX ix_lots_expiry ON lots (expiry_date);
CREATE INDEX ix_movements_lot ON stock_movements (lot_id, occurred_at);
CREATE INDEX ix_sales_invoices_created ON sales_invoices (created_at);
CREATE INDEX ix_sales_lines_package ON sales_invoice_lines (package_id);
CREATE INDEX ix_alloc_lot ON sales_line_allocations (lot_id);
CREATE INDEX ix_pil_package ON purchase_invoice_lines (package_id);
CREATE INDEX ix_payments_invoice ON payments (sales_invoice_id);
CREATE INDEX ix_notifications_created ON notifications (created_at DESC);
CREATE UNIQUE INDEX ux_notif_once_per_day ON notifications (notification_type, COALESCE(lot_id,0), COALESCE(package_id,0), ((created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date));
CREATE UNIQUE INDEX ux_provinces_province_name_ci ON provinces (lower(province_name));
CREATE UNIQUE INDEX ux_coffee_species_species_name_ci ON coffee_species (lower(species_name));
CREATE UNIQUE INDEX ux_coffee_varieties_variety_name_ci ON coffee_varieties (lower(variety_name));
CREATE UNIQUE INDEX ux_processing_methods_process_name_ci ON processing_methods (lower(process_name));
CREATE UNIQUE INDEX ux_roast_levels_roast_name_ci ON roast_levels (lower(roast_name));
CREATE UNIQUE INDEX ux_brew_methods_method_name_ci ON brew_methods (lower(method_name));
CREATE UNIQUE INDEX ux_grind_sizes_grind_name_ci ON grind_sizes (lower(grind_name));
CREATE UNIQUE INDEX ux_flavor_notes_note_name_ci ON flavor_notes (lower(note_name));
CREATE UNIQUE INDEX ux_growing_regions_name_ci ON growing_regions (province_id, lower(region_name));
CREATE INDEX ix_products_product_name_search ON products USING gin (f_search_key(product_name) gin_trgm_ops);
CREATE INDEX ix_product_variants_variant_name_search ON product_variants USING gin (f_search_key(variant_name) gin_trgm_ops);
CREATE INDEX ix_growing_regions_region_name_search ON growing_regions USING gin (f_search_key(region_name) gin_trgm_ops);
CREATE INDEX ix_coffee_varieties_variety_name_search ON coffee_varieties USING gin (f_search_key(variety_name) gin_trgm_ops);
CREATE INDEX ix_suppliers_supplier_name_search ON suppliers USING gin (f_search_key(supplier_name) gin_trgm_ops);
CREATE INDEX ix_flavor_notes_note_name_search ON flavor_notes USING gin (f_search_key(note_name) gin_trgm_ops);

-- ---------------------------------------------------------------- View (dữ liệu dẫn xuất)

-- Tồn hiện tại theo lô = tổng sổ cái (không lưu cột tồn để tránh dữ liệu dẫn xuất)
CREATE VIEW v_lot_stock AS
SELECT l.lot_id, l.lot_code, pil.package_id, l.roast_date, l.expiry_date,
       pil.unit_cost,
       COALESCE(SUM(m.quantity_change), 0) AS quantity_on_hand
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
LEFT JOIN stock_movements m ON m.lot_id = l.lot_id
GROUP BY l.lot_id, pil.package_id, pil.unit_cost;

-- Tồn theo gói bán + cờ tồn thấp
CREATE VIEW v_package_stock AS
SELECT p.package_id, p.sku, p.min_stock_level,
       COALESCE(SUM(s.quantity_on_hand), 0) AS quantity_on_hand,
       COALESCE(SUM(s.quantity_on_hand), 0) <= p.min_stock_level AS is_low_stock
FROM packages p
LEFT JOIN v_lot_stock s ON s.package_id = p.package_id
GROUP BY p.package_id;

-- Giá bán hiện hành = bản ghi lịch sử giá có hiệu lực mới nhất
CREATE VIEW v_package_current_price AS
SELECT DISTINCT ON (h.package_id) h.package_id, h.sale_price, h.effective_from
FROM package_price_histories h
WHERE h.effective_from <= now()
ORDER BY h.package_id, h.effective_from DESC;

-- Tổng tiền hóa đơn bán (dẫn xuất)
CREATE VIEW v_sales_invoice_totals AS
SELECT si.sales_invoice_id, si.invoice_no, si.status, si.created_at,
       COALESCE(SUM(l.quantity * l.unit_price), 0) AS total_amount
FROM sales_invoices si
LEFT JOIN sales_invoice_lines l ON l.sales_invoice_id = si.sales_invoice_id
GROUP BY si.sales_invoice_id;

-- Tổng tiền hóa đơn nhập (dẫn xuất)
CREATE VIEW v_purchase_invoice_totals AS
SELECT pi.purchase_invoice_id, pi.invoice_no, pi.status,
       COALESCE(SUM(l.quantity * l.unit_cost), 0) AS total_amount
FROM purchase_invoices pi
LEFT JOIN purchase_invoice_lines l ON l.purchase_invoice_id = pi.purchase_invoice_id
GROUP BY pi.purchase_invoice_id;

-- Giá trị lỗ của phiếu xuất hủy = SL hủy x giá nhập của lô
CREATE VIEW v_disposal_losses AS
SELECT d.disposal_id, d.disposed_at, d.disposal_reason_id,
       SUM(dl.quantity * pil.unit_cost) AS loss_amount
FROM disposals d
JOIN disposal_lines dl ON dl.disposal_id = d.disposal_id
JOIN lots l ON l.lot_id = dl.lot_id
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
GROUP BY d.disposal_id;

-- ---------------------------------------------------------------- Trigger (ràng buộc liên bảng)

-- Lô được trừ phải cùng gói bán với dòng hóa đơn (ràng buộc liên bảng)
CREATE FUNCTION trg_allocation_same_package() RETURNS trigger AS $$
BEGIN
  IF (SELECT package_id FROM sales_invoice_lines WHERE sales_line_id = NEW.sales_line_id)
     <> (SELECT pil.package_id FROM lots l JOIN purchase_invoice_lines pil
           ON pil.purchase_line_id = l.purchase_line_id WHERE l.lot_id = NEW.lot_id) THEN
    RAISE EXCEPTION 'Lô % không thuộc gói bán của dòng hóa đơn %', NEW.lot_id, NEW.sales_line_id;
  END IF;
  RETURN NEW;
END $$ LANGUAGE plpgsql;
CREATE TRIGGER allocation_same_package BEFORE INSERT OR UPDATE ON sales_line_allocations
FOR EACH ROW EXECUTE FUNCTION trg_allocation_same_package();

-- Không cho tồn lô âm (chống bán vượt tồn)
CREATE FUNCTION trg_no_negative_stock() RETURNS trigger AS $$
BEGIN
  PERFORM 1 FROM lots WHERE lot_id = NEW.lot_id FOR UPDATE;   -- khóa lô, tránh 2 quầy trừ cùng lúc
  IF (SELECT COALESCE(SUM(quantity_change),0) FROM stock_movements WHERE lot_id = NEW.lot_id)
     + NEW.quantity_change < 0 THEN
    RAISE EXCEPTION 'Lô % không đủ tồn', NEW.lot_id;
  END IF;
  RETURN NEW;
END $$ LANGUAGE plpgsql;
CREATE TRIGGER no_negative_stock BEFORE INSERT ON stock_movements
FOR EACH ROW EXECUTE FUNCTION trg_no_negative_stock();

-- Thanh toán tiền mặt thành công phải có người xác nhận; thanh toán online phải có bản ghi cổng
CREATE FUNCTION trg_payment_rules() RETURNS trigger AS $$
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
END $$ LANGUAGE plpgsql;
CREATE TRIGGER payment_rules BEFORE INSERT OR UPDATE ON payments
FOR EACH ROW EXECUTE FUNCTION trg_payment_rules();

-- Sổ cái chỉ được thêm, không sửa/xóa
CREATE FUNCTION trg_ledger_append_only() RETURNS trigger AS $$
BEGIN RAISE EXCEPTION 'stock_movements chỉ cho phép INSERT'; END $$ LANGUAGE plpgsql;
CREATE TRIGGER ledger_append_only BEFORE UPDATE OR DELETE ON stock_movements
FOR EACH ROW EXECUTE FUNCTION trg_ledger_append_only();

-- ---------------------------------------------------------------- Dữ liệu bắt buộc
INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('inventory.near_expiry_days', '30', 'Số ngày trước hạn sử dụng để cảnh báo cận hạn')
ON CONFLICT (setting_key) DO NOTHING;

INSERT INTO disposal_reasons (reason_code, reason_name, counts_as_loss)
VALUES ('EXPIRED',   'Hết hạn sử dụng', true),
       ('DAMAGED',   'Hỏng bao bì',     true),
       ('DEFECTIVE', 'Sản phẩm lỗi',    true)
ON CONFLICT (reason_code) DO NOTHING;
