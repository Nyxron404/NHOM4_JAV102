-- ============================================================================
-- DỮ LIỆU MẪU MÔ HÌNH 3 LỚP (Sản phẩm → Biến thể → Lô) · seed_2026-12-05_ba-lop.sql
-- Chạy SAU migration_2026-12-05_bo-goi-ban.sql (bảng sản phẩm/lô/giao dịch đang trống).
--   4 sản phẩm · 17 biến thể (mỗi biến thể = 1 loại túi: độ xay + khối lượng) · 8 phiếu nhập · 23 lô có giá
--   Lô đặc biệt: L251120-01 ĐÃ HẾT HẠN · L251222-01 CẬN HẠN (HSD 20/12/2026)
--   Lô test bán hàng (Sơn La Catimor Washed 250g nguyên hạt): L261201-21..24 giá 150/165/170/160 nghìn
-- Phần hóa đơn mẫu (16 đơn, "hôm nay" = ngày chạy) nằm cuối file, giữ nguyên kịch bản test T1.1 → T5.2.
-- ============================================================================
BEGIN;
SET LOCAL TIME ZONE 'Asia/Ho_Chi_Minh';

-- ---------------------------------------------------------------- 1. Sản phẩm
INSERT INTO products (product_code, product_name, description, qr_token, status, created_at) VALUES
  ('CAU-DAT', 'Cà phê Cầu Đất', 'Arabica trồng ở độ cao 1.500–1.650 m tại Cầu Đất, Đà Lạt. Hương hoa, trái cây, chua thanh.', '0b6b5dcb0dc4023fde435b19cb32174c', 'ACTIVE', '2026-11-01 08:00+07'),
  ('KHE-SANH', 'Cà phê Khe Sanh', 'Cà phê vùng Khe Sanh, Quảng Trị: Arabica Catimor và Robusta đậm vị.', 'cbdc35b3d2a8b431b079497df1e80da0', 'ACTIVE', '2026-11-01 08:00+07'),
  ('SON-LA', 'Cà phê Sơn La', 'Arabica Tây Bắc trồng ở Thuận Châu, Sơn La. Chua thanh, hậu vị ngọt.', '0178e0feb12da72587c2f8170252636c', 'ACTIVE', '2026-11-01 08:00+07'),
  ('TAY-NGUYEN', 'Cà phê Tây Nguyên', 'Robusta Buôn Ma Thuột: đậm, đắng, thân dày, hợp pha phin và pha sữa.', '1443aae6c6de8c65b55c85401dad54a1', 'ACTIVE', '2026-11-01 08:00+07');

-- ---------------------------------------------------------------- 2. Biến thể = thuộc tính + độ xay + khối lượng
INSERT INTO product_variants (product_id, variant_code, variant_name, region_id, variety_id, process_id, roast_level_id,
  aroma_score, acidity_score, sweetness_score, bitterness_score, body_score, aftertaste_score,
  grind_size_id, weight_g, min_stock_level, display_order, status, created_at)
SELECT p.product_id, t.code, t.name, t.r, t.v, t.pr, t.rl, t.s1, t.s2, t.s3, t.s4, t.s5, t.s6, t.g, t.w, t.mn, t.ord, 'ACTIVE', '2026-11-01 08:30+07'
FROM (VALUES
  ('CAU-DAT', 'CAU-DAT-BOURBON-WASHED-250-NH', 'Cầu Đất Bourbon Washed', 1, 1, 1, 1, 8, 7, 7, 3, 6, 7, 1, 250, 6, 1),
  ('CAU-DAT', 'CAU-DAT-BOURBON-WASHED-500-XV', 'Cầu Đất Bourbon Washed', 1, 1, 1, 1, 8, 7, 7, 3, 6, 7, 3, 500, 4, 2),
  ('CAU-DAT', 'CAU-DAT-BOURBON-WASHED-900-XM', 'Cầu Đất Bourbon Washed', 1, 1, 1, 1, 8, 7, 7, 3, 6, 7, 4, 900, 3, 3),
  ('CAU-DAT', 'CAU-DAT-TYPICA-HONEY-250-NH', 'Cầu Đất Typica Honey', 1, 2, 3, 2, 8, 6, 8, 4, 7, 7, 1, 250, 6, 4),
  ('CAU-DAT', 'CAU-DAT-TYPICA-HONEY-500-XV', 'Cầu Đất Typica Honey', 1, 2, 3, 2, 8, 6, 8, 4, 7, 7, 3, 500, 3, 5),
  ('KHE-SANH', 'KHE-SANH-CATIMOR-NATURAL-250-NH', 'Khe Sanh Catimor Natural', 2, 3, 2, 2, 7, 5, 7, 5, 6, 6, 1, 250, 6, 1),
  ('KHE-SANH', 'KHE-SANH-CATIMOR-NATURAL-500-XV', 'Khe Sanh Catimor Natural', 2, 3, 2, 2, 7, 5, 7, 5, 6, 6, 3, 500, 3, 2),
  ('KHE-SANH', 'KHE-SANH-ROBUSTA-HONEY-250-NH', 'Khe Sanh Robusta Honey', 2, 4, 3, 3, 6, 3, 6, 7, 8, 6, 1, 250, 6, 3),
  ('KHE-SANH', 'KHE-SANH-ROBUSTA-HONEY-500-XV', 'Khe Sanh Robusta Honey', 2, 4, 3, 3, 6, 3, 6, 7, 8, 6, 3, 500, 3, 4),
  ('SON-LA', 'SON-LA-CATIMOR-WASHED-250-NH', 'Sơn La Catimor Washed', 3, 3, 1, 2, 7, 6, 6, 5, 6, 6, 1, 250, 6, 1),
  ('SON-LA', 'SON-LA-CATIMOR-WASHED-500-XV', 'Sơn La Catimor Washed', 3, 3, 1, 2, 7, 6, 6, 5, 6, 6, 3, 500, 3, 2),
  ('SON-LA', 'SON-LA-TYPICA-NATURAL-250-NH', 'Sơn La Typica Natural', 3, 2, 2, 1, 8, 7, 8, 3, 5, 7, 1, 250, 6, 3),
  ('SON-LA', 'SON-LA-TYPICA-NATURAL-500-XV', 'Sơn La Typica Natural', 3, 2, 2, 1, 8, 7, 8, 3, 5, 7, 3, 500, 3, 4),
  ('TAY-NGUYEN', 'TAY-NGUYEN-ROBUSTA-NATURAL-250-NH', 'Tây Nguyên Robusta Natural', 4, 4, 2, 4, 6, 2, 5, 8, 9, 6, 1, 250, 6, 1),
  ('TAY-NGUYEN', 'TAY-NGUYEN-ROBUSTA-NATURAL-500-XV', 'Tây Nguyên Robusta Natural', 4, 4, 2, 4, 6, 2, 5, 8, 9, 6, 3, 500, 3, 2),
  ('TAY-NGUYEN', 'TAY-NGUYEN-ROBUSTA-WASHED-250-NH', 'Tây Nguyên Robusta Washed', 4, 5, 1, 3, 6, 3, 6, 7, 8, 6, 1, 250, 6, 3),
  ('TAY-NGUYEN', 'TAY-NGUYEN-ROBUSTA-WASHED-500-XV', 'Tây Nguyên Robusta Washed', 4, 5, 1, 3, 6, 3, 6, 7, 8, 6, 3, 500, 3, 4)
) AS t(pcode, code, name, r, v, pr, rl, s1, s2, s3, s4, s5, s6, g, w, mn, ord)
JOIN products p ON p.product_code = t.pcode;

-- Ảnh, ghi chú hương, cách pha: dùng chung theo dòng cà phê
CREATE TEMP TABLE tmp_line ON COMMIT DROP AS
SELECT v.variant_id, t.old FROM product_variants v JOIN (VALUES
  ('CAU-DAT-BOURBON-WASHED-250-NH', 1),
  ('CAU-DAT-BOURBON-WASHED-500-XV', 1),
  ('CAU-DAT-BOURBON-WASHED-900-XM', 1),
  ('CAU-DAT-TYPICA-HONEY-250-NH', 2),
  ('CAU-DAT-TYPICA-HONEY-500-XV', 2),
  ('KHE-SANH-CATIMOR-NATURAL-250-NH', 3),
  ('KHE-SANH-CATIMOR-NATURAL-500-XV', 3),
  ('KHE-SANH-ROBUSTA-HONEY-250-NH', 4),
  ('KHE-SANH-ROBUSTA-HONEY-500-XV', 4),
  ('SON-LA-CATIMOR-WASHED-250-NH', 5),
  ('SON-LA-CATIMOR-WASHED-500-XV', 5),
  ('SON-LA-TYPICA-NATURAL-250-NH', 6),
  ('SON-LA-TYPICA-NATURAL-500-XV', 6),
  ('TAY-NGUYEN-ROBUSTA-NATURAL-250-NH', 7),
  ('TAY-NGUYEN-ROBUSTA-NATURAL-500-XV', 7),
  ('TAY-NGUYEN-ROBUSTA-WASHED-250-NH', 8),
  ('TAY-NGUYEN-ROBUSTA-WASHED-500-XV', 8)) AS t(code, old) ON t.code = v.variant_code;
INSERT INTO variant_images (variant_id, image_url, sort_order, public_id)
SELECT l.variant_id, 'https://images.unsplash.com/' || t.photo || '?w=800&h=800&fit=crop&q=80&auto=format', 0, 'unsplash/' || t.pid || '-' || l.variant_id
FROM tmp_line l JOIN (VALUES
  (1, 'photo-1680338703568-fc868bef34da', 'ExMNCvtGoE0'),
  (2, 'photo-1690983327198-f8d20e945f88', 'UbkD2GdRVMs'),
  (3, 'photo-1741012253421-365cf4c78083', '8T8zhNm2fpE'),
  (4, 'photo-1663123459145-792ecee0fc23', '8aMrb7l1aVw'),
  (5, 'photo-1703646615591-7a5deb4276ea', 'G8LoCAPEqcU'),
  (6, 'photo-1703646618632-5eeb27fc6734', 'jerG2tXeI8w'),
  (7, 'photo-1651051322036-d441b38a85fb', '_xJgTCdVfh8'),
  (8, 'photo-1741994042855-48baa6a524b6', 'GWPLtRdsaHo')) AS t(old, photo, pid) ON t.old = l.old;
INSERT INTO variant_flavor_notes (variant_id, flavor_note_id)
SELECT l.variant_id, t.fn FROM tmp_line l JOIN (VALUES
  (1, 1),
  (1, 2),
  (1, 4),
  (2, 4),
  (2, 5),
  (2, 7),
  (3, 3),
  (3, 6),
  (4, 6),
  (4, 5),
  (5, 2),
  (5, 7),
  (6, 3),
  (6, 1),
  (7, 6),
  (7, 7),
  (8, 5),
  (8, 6)) AS t(old, fn) ON t.old = l.old;
INSERT INTO variant_brew_methods (variant_id, brew_method_id)
SELECT l.variant_id, t.bm FROM tmp_line l JOIN (VALUES
  (1, 2),
  (1, 1),
  (2, 2),
  (2, 4),
  (3, 1),
  (3, 5),
  (4, 1),
  (4, 3),
  (5, 2),
  (5, 1),
  (6, 2),
  (6, 5),
  (7, 1),
  (7, 3),
  (8, 1),
  (8, 3)) AS t(old, bm) ON t.old = l.old;

-- ---------------------------------------------------------------- 3. Nhà cung cấp: mã hàng + mặt hàng cung cấp
INSERT INTO supplier_item_mappings (supplier_id, supplier_item_code, variant_id)
SELECT t.sup, t.item, v.variant_id FROM (VALUES
  (1, 'CD-BW-250', 'CAU-DAT-BOURBON-WASHED-250-NH'),
  (3, 'TN-RN-250', 'TAY-NGUYEN-ROBUSTA-NATURAL-250-NH'),
  (1, 'CD-BW-500', 'CAU-DAT-BOURBON-WASHED-500-XV'),
  (1, 'CD-TH-250', 'CAU-DAT-TYPICA-HONEY-250-NH'),
  (1, 'CD-TH-500', 'CAU-DAT-TYPICA-HONEY-500-XV'),
  (2, 'SL-CW-250', 'SON-LA-CATIMOR-WASHED-250-NH'),
  (2, 'SL-CW-500', 'SON-LA-CATIMOR-WASHED-500-XV'),
  (2, 'SL-TN-250', 'SON-LA-TYPICA-NATURAL-250-NH'),
  (3, 'KS-CN-250', 'KHE-SANH-CATIMOR-NATURAL-250-NH'),
  (3, 'KS-CN-500', 'KHE-SANH-CATIMOR-NATURAL-500-XV'),
  (3, 'KS-RH-250', 'KHE-SANH-ROBUSTA-HONEY-250-NH'),
  (3, 'KS-RH-500', 'KHE-SANH-ROBUSTA-HONEY-500-XV'),
  (3, 'TN-RN-500', 'TAY-NGUYEN-ROBUSTA-NATURAL-500-XV'),
  (3, 'TN-RW-250', 'TAY-NGUYEN-ROBUSTA-WASHED-250-NH'),
  (3, 'TN-RW-500', 'TAY-NGUYEN-ROBUSTA-WASHED-500-XV'),
  (2, 'SL-TN-500', 'SON-LA-TYPICA-NATURAL-500-XV'),
  (1, 'CD-BW-900', 'CAU-DAT-BOURBON-WASHED-900-XM')) AS t(sup, item, code)
JOIN product_variants v ON v.variant_code = t.code;
INSERT INTO supplier_offerings (supplier_id, variant_id, supply_form, grind_size_id)
SELECT DISTINCT m.supplier_id, v.variant_id,
       CASE WHEN g.is_whole_bean THEN 'ROASTED_WHOLE' ELSE 'ROASTED_GROUND' END,
       CASE WHEN g.is_whole_bean THEN NULL ELSE v.grind_size_id END
FROM supplier_item_mappings m
JOIN product_variants v ON v.variant_id = m.variant_id
JOIN grind_sizes g      ON g.grind_size_id = v.grind_size_id;

-- ---------------------------------------------------------------- 4. Phiếu nhập (đã xác nhận)
INSERT INTO purchase_invoices (supplier_id, invoice_no, lookup_code, invoice_date, input_method, status, created_by, created_at, confirmed_at)
SELECT t.sup, t.no, t.lk, t.d::date, t.m, 'CONFIRMED', (SELECT user_id FROM users WHERE username = 'admin'), t.c::timestamptz, t.cf::timestamptz
FROM (VALUES
  (1, 'HDN-251120', NULL, '2025-11-20', 'MANUAL', '2025-11-20 09:00+07', '2025-11-20 10:00+07'),
  (3, 'TN-0388', NULL, '2025-12-22', 'MANUAL', '2025-12-22 09:00+07', '2025-12-22 10:00+07'),
  (1, 'HDN-261105', NULL, '2026-11-05', 'QR', '2026-11-05 09:00+07', '2026-11-05 10:00+07'),
  (2, 'SL-2611-018', 'SL2611018', '2026-11-08', 'LOOKUP', '2026-11-08 09:00+07', '2026-11-08 10:00+07'),
  (3, 'TN-0451', NULL, '2026-11-12', 'MANUAL', '2026-11-12 09:00+07', '2026-11-12 10:00+07'),
  (2, 'SL-2611-025', 'SL2611025', '2026-11-27', 'LOOKUP', '2026-11-27 09:00+07', '2026-11-29 19:39+07'),
  (1, 'HDN-261130', NULL, '2026-11-30', 'MANUAL', '2026-11-30 09:00+07', '2026-11-30 10:00+07'),
  (2, 'PN-TEST-261201', NULL, '2026-12-01', 'MANUAL', '2026-12-01 19:42+07', '2026-12-01 19:42+07')) AS t(sup, no, lk, d, m, c, cf);

-- ---------------------------------------------------------------- 5. Dòng nhập → lô (giá bán theo lô) → lịch sử giá → nhập kho
DO $$
DECLARE
  v_admin INT := (SELECT user_id FROM users WHERE username = 'admin');
  v_line BIGINT; v_lot BIGINT; r RECORD;
BEGIN
  FOR r IN SELECT t.*, pi.purchase_invoice_id, pi.confirmed_at, v.variant_id,
                  row_number() OVER (PARTITION BY t.pino ORDER BY t.ord)::smallint AS line_no
           FROM (VALUES
             (1, 'L251120-01', 'CAU-DAT-BOURBON-WASHED-250-NH', 10, 125000, 220000, '2025-11-18'::date, '2026-11-20'::date, 'HDN-251120'),
             (2, 'L261105-01', 'CAU-DAT-BOURBON-WASHED-250-NH', 20, 130000, 230000, '2026-11-01'::date, '2027-11-01'::date, 'HDN-261105'),
             (3, 'L261105-02', 'CAU-DAT-BOURBON-WASHED-500-XV', 10, 250000, 420000, '2026-11-01'::date, '2027-11-01'::date, 'HDN-261105'),
             (4, 'L261105-03', 'CAU-DAT-TYPICA-HONEY-250-NH', 20, 140000, 240000, '2026-11-01'::date, '2027-11-01'::date, 'HDN-261105'),
             (5, 'L261105-04', 'CAU-DAT-TYPICA-HONEY-500-XV', 10, 270000, 460000, '2026-11-01'::date, '2027-11-01'::date, 'HDN-261105'),
             (6, 'L261112-01', 'KHE-SANH-CATIMOR-NATURAL-250-NH', 15, 105000, 180000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (7, 'L261112-02', 'KHE-SANH-CATIMOR-NATURAL-500-XV', 8, 200000, 340000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (8, 'L261112-03', 'KHE-SANH-ROBUSTA-HONEY-250-NH', 20, 70000, 120000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (9, 'L261112-04', 'KHE-SANH-ROBUSTA-HONEY-500-XV', 4, 130000, 220000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (10, 'L261112-05', 'TAY-NGUYEN-ROBUSTA-NATURAL-250-NH', 25, 60000, 110000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (11, 'L261112-06', 'TAY-NGUYEN-ROBUSTA-NATURAL-500-XV', 12, 115000, 200000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (12, 'L261112-07', 'TAY-NGUYEN-ROBUSTA-WASHED-250-NH', 20, 70000, 125000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (13, 'L261112-08', 'TAY-NGUYEN-ROBUSTA-WASHED-500-XV', 10, 135000, 230000, '2026-11-08'::date, '2027-05-08'::date, 'TN-0451'),
             (14, 'L261108-01', 'SON-LA-CATIMOR-WASHED-250-NH', 15, 100000, 170000, '2026-11-03'::date, '2027-05-03'::date, 'SL-2611-018'),
             (15, 'L261108-02', 'SON-LA-CATIMOR-WASHED-500-XV', 8, 190000, 320000, '2026-11-03'::date, '2027-05-03'::date, 'SL-2611-018'),
             (16, 'L261108-03', 'SON-LA-TYPICA-NATURAL-250-NH', 12, 120000, 200000, '2026-11-03'::date, '2027-05-03'::date, 'SL-2611-018'),
             (17, 'L261127-01', 'SON-LA-TYPICA-NATURAL-500-XV', 8, 225000, 380000, '2026-11-24'::date, '2027-05-24'::date, 'SL-2611-025'),
             (18, 'L251222-01', 'TAY-NGUYEN-ROBUSTA-NATURAL-250-NH', 10, 55000, 110000, '2025-12-20'::date, '2026-12-20'::date, 'TN-0388'),
             (19, 'L261130-01', 'CAU-DAT-BOURBON-WASHED-900-XM', 6, 420000, 690000, '2026-11-28'::date, '2027-11-28'::date, 'HDN-261130'),
             (20, 'L261201-21', 'SON-LA-CATIMOR-WASHED-250-NH', 10, 95000, 150000, '2026-11-30'::date, '2027-06-01'::date, 'PN-TEST-261201'),
             (21, 'L261201-22', 'SON-LA-CATIMOR-WASHED-250-NH', 10, 95000, 165000, '2026-11-30'::date, '2027-06-01'::date, 'PN-TEST-261201'),
             (22, 'L261201-23', 'SON-LA-CATIMOR-WASHED-250-NH', 2, 95000, 170000, '2026-11-30'::date, '2027-06-01'::date, 'PN-TEST-261201'),
             (23, 'L261201-24', 'SON-LA-CATIMOR-WASHED-250-NH', 2, 95000, 160000, '2026-11-30'::date, '2027-06-01'::date, 'PN-TEST-261201')
           ) AS t(ord, code, vcode, qty, cost, price, roast, expiry, pino)
           JOIN purchase_invoices pi ON pi.invoice_no = t.pino
           JOIN product_variants v   ON v.variant_code = t.vcode
           ORDER BY t.ord
  LOOP
    INSERT INTO purchase_invoice_lines (purchase_invoice_id, line_no, variant_id, quantity, unit_cost)
    VALUES (r.purchase_invoice_id, r.line_no, r.variant_id, r.qty, r.cost) RETURNING purchase_line_id INTO v_line;
    INSERT INTO lots (purchase_line_id, lot_code, roast_date, expiry_date, sale_price)
    VALUES (v_line, r.code, r.roast, r.expiry, r.price) RETURNING lot_id INTO v_lot;
    INSERT INTO lot_price_histories (lot_id, sale_price, changed_at, changed_by, note)
    VALUES (v_lot, r.price, r.confirmed_at, v_admin, 'Giá bán khi nhập lô');
    INSERT INTO stock_movements (lot_id, movement_type, quantity_change, performed_by, occurred_at)
    VALUES (v_lot, 'IMPORT', r.qty, v_admin, r.confirmed_at);
  END LOOP;
END $$;

-- ---------------------------------------------------------------- 6. Hàm tạm (mô phỏng đúng thao tác của app)
CREATE FUNCTION pg_temp.op(p_code TEXT) RETURNS VOID LANGUAGE plpgsql AS $f$
BEGIN
  PERFORM set_config('app.operator_id',
                     COALESCE((SELECT operator_id::text FROM operators WHERE operator_code = p_code), ''), true);
END $f$;

CREATE FUNCTION pg_temp.uid(p_username TEXT) RETURNS INT LANGUAGE sql AS $f$
  SELECT user_id FROM users WHERE username = p_username
$f$;

CREATE FUNCTION pg_temp.audit(p_user TEXT, p_action TEXT, p_entity TEXT, p_id BIGINT, p_detail JSONB, p_at TIMESTAMPTZ)
RETURNS VOID LANGUAGE sql AS $f$
  INSERT INTO audit_logs (user_id, action, entity_type, entity_id, detail, created_at)
  VALUES (pg_temp.uid(p_user), p_action, p_entity, p_id, p_detail, p_at)
$f$;

CREATE FUNCTION pg_temp.new_invoice(p_user TEXT, p_op TEXT, p_at TIMESTAMPTZ) RETURNS BIGINT
LANGUAGE plpgsql AS $f$
DECLARE v_prefix TEXT := 'HD' || to_char(p_at, 'YYMMDD') || '-'; v_id BIGINT;
BEGIN
  PERFORM pg_temp.op(p_op);
  INSERT INTO sales_invoices (invoice_no, created_by, created_at)
  SELECT v_prefix || lpad((COALESCE(MAX(substring(invoice_no FROM 10)::int), 0) + 1)::text, 4, '0'),
         pg_temp.uid(p_user), p_at
  FROM sales_invoices WHERE invoice_no LIKE v_prefix || '%'
  RETURNING sales_invoice_id INTO v_id;
  RETURN v_id;
END $f$;

-- Thêm túi theo LÔ, giá = giá của lô; dòng = biến thể + đơn giá (cùng giá gộp, khác giá tách dòng)
CREATE FUNCTION pg_temp.add(p_inv BIGINT, p_lot TEXT, p_qty INT, p_scanned INT DEFAULT 0) RETURNS VOID
LANGUAGE plpgsql AS $f$
DECLARE v_lot BIGINT; v_var INT; v_price NUMERIC; v_line BIGINT;
BEGIN
  SELECT lo.lot_id, pil.variant_id, lo.sale_price INTO v_lot, v_var, v_price
  FROM lots lo JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
  WHERE lo.lot_code = p_lot;
  IF v_price IS NULL THEN RAISE EXCEPTION 'Lô % không có / chưa có giá', p_lot; END IF;
  SELECT sales_line_id INTO v_line FROM sales_invoice_lines
  WHERE sales_invoice_id = p_inv AND variant_id = v_var AND unit_price = v_price;
  IF v_line IS NULL THEN
    INSERT INTO sales_invoice_lines (sales_invoice_id, variant_id, quantity, unit_price)
    VALUES (p_inv, v_var, p_qty, v_price) RETURNING sales_line_id INTO v_line;
  ELSE
    UPDATE sales_invoice_lines SET quantity = quantity + p_qty WHERE sales_line_id = v_line;
  END IF;
  INSERT INTO sales_line_allocations (sales_line_id, lot_id, quantity, scanned_qty)
  VALUES (v_line, v_lot, p_qty, p_scanned)
  ON CONFLICT (sales_line_id, lot_id) DO UPDATE
  SET quantity = sales_line_allocations.quantity + EXCLUDED.quantity,
      scanned_qty = sales_line_allocations.scanned_qty + EXCLUDED.scanned_qty;
END $f$;

CREATE FUNCTION pg_temp.complete(p_inv BIGINT, p_user TEXT, p_at TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql AS $f$
BEGIN
  INSERT INTO stock_movements (lot_id, movement_type, quantity_change, sales_invoice_id, performed_by, occurred_at)
  SELECT a.lot_id, 'SALE', -a.quantity, p_inv, pg_temp.uid(p_user), p_at
  FROM sales_line_allocations a JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
  WHERE l.sales_invoice_id = p_inv;
  UPDATE sales_invoices SET order_status = 'COMPLETED', confirmed_at = p_at WHERE sales_invoice_id = p_inv;
END $f$;

CREATE FUNCTION pg_temp.due(p_inv BIGINT) RETURNS NUMERIC LANGUAGE sql AS $f$
  SELECT t.total_amount - COALESCE((SELECT SUM(amount) FROM payments
                                     WHERE sales_invoice_id = p_inv AND status = 'SUCCESS' AND payment_kind = 'CHARGE'), 0)
  FROM v_sales_invoice_totals t WHERE t.sales_invoice_id = p_inv
$f$;

CREATE FUNCTION pg_temp.pay_cash(p_inv BIGINT, p_user TEXT, p_op TEXT, p_cash NUMERIC, p_at TIMESTAMPTZ) RETURNS VOID
LANGUAGE plpgsql AS $f$
DECLARE v_due NUMERIC := pg_temp.due(p_inv);
BEGIN
  PERFORM pg_temp.op(p_op);
  INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind, confirmed_by,
                        created_at, paid_at, cash_received, change_amount)
  VALUES (p_inv, (SELECT payment_method_id FROM payment_methods WHERE method_code = 'CASH'), v_due, 'SUCCESS',
          'CHARGE', pg_temp.uid(p_user), p_at, p_at, p_cash, p_cash - v_due);
  PERFORM pg_temp.complete(p_inv, p_user, p_at);
END $f$;

CREATE FUNCTION pg_temp.sepay(p_inv BIGINT, p_op TEXT, p_created TIMESTAMPTZ, p_received NUMERIC, p_paid_at TIMESTAMPTZ)
RETURNS BIGINT LANGUAGE plpgsql AS $f$
DECLARE v_pay BIGINT; v_ref TEXT; v_due NUMERIC := pg_temp.due(p_inv); v_no TEXT;
BEGIN
  PERFORM pg_temp.op(p_op);
  SELECT invoice_no INTO v_no FROM sales_invoices WHERE sales_invoice_id = p_inv;
  INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind, created_at)
  VALUES (p_inv, (SELECT payment_method_id FROM payment_methods WHERE method_code = 'SEPAY'), v_due,
          'PENDING', 'CHARGE', p_created)
  RETURNING payment_id INTO v_pay;
  v_ref := replace(v_no, '-', '') || 'P' || v_pay;
  INSERT INTO payment_gateway_transactions (payment_id, txn_ref) VALUES (v_pay, v_ref);
  IF p_paid_at IS NULL THEN RETURN v_pay; END IF;
  UPDATE payment_gateway_transactions
  SET gateway_txn_no = (9000000 + v_pay)::text, bank_code = 'MBBank',
      reference_code = 'FT' || to_char(p_paid_at, 'YYDDD') || lpad(v_pay::text, 6, '0'), pay_date = p_paid_at
  WHERE payment_id = v_pay;
  INSERT INTO payment_gateway_logs (payment_id, source, payload, signature_valid, received_at)
  VALUES (v_pay, 'WEBHOOK',
          jsonb_build_object('id', 9000000 + v_pay, 'gateway', 'MBBank', 'transferType', 'in',
                             'transferAmount', p_received, 'content', v_ref,
                             'transactionDate', to_char(p_paid_at, 'YYYY-MM-DD HH24:MI:SS')),
          true, p_paid_at);
  UPDATE payments SET amount = p_received, status = 'SUCCESS', paid_at = p_paid_at WHERE payment_id = v_pay;
  RETURN v_pay;
END $f$;

CREATE FUNCTION pg_temp.print(p_inv BIGINT, p_user TEXT, p_op TEXT, p_at TIMESTAMPTZ, p_reprint BOOLEAN DEFAULT false)
RETURNS VOID LANGUAGE plpgsql AS $f$
BEGIN
  PERFORM pg_temp.op(p_op);
  UPDATE sales_invoices SET print_count = print_count + 1 WHERE sales_invoice_id = p_inv;
  PERFORM pg_temp.audit(p_user, CASE WHEN p_reprint THEN 'REPRINT_INVOICE' ELSE 'EXPORT_INVOICE' END,
                        'sales_invoices', p_inv, NULL, p_at);
END $f$;

CREATE FUNCTION pg_temp.new_return(p_inv BIGINT, p_channel TEXT, p_type TEXT, p_status TEXT, p_reason TEXT,
                                   p_checklist JSONB, p_cus_name TEXT, p_cus_phone TEXT, p_new_inv BIGINT,
                                   p_user TEXT, p_op TEXT, p_at TIMESTAMPTZ, p_review_note TEXT DEFAULT NULL)
RETURNS BIGINT LANGUAGE plpgsql AS $f$
DECLARE v_prefix TEXT := 'TH' || to_char(p_at, 'YYMMDD') || '-'; v_id BIGINT;
BEGIN
  PERFORM pg_temp.op(p_op);
  INSERT INTO sales_returns (return_no, sales_invoice_id, channel, request_type, status, reason, checklist,
                             customer_name, customer_phone, new_invoice_id, created_by, created_at,
                             reviewed_by, reviewed_at, review_note)
  SELECT v_prefix || lpad((COALESCE(MAX(substring(return_no FROM 10)::int), 0) + 1)::text, 4, '0'),
         p_inv, p_channel, p_type, p_status, p_reason, p_checklist, p_cus_name, p_cus_phone, p_new_inv,
         pg_temp.uid(p_user), p_at,
         CASE WHEN p_status <> 'PENDING' THEN pg_temp.uid(p_user) END,
         CASE WHEN p_status <> 'PENDING' THEN p_at END, p_review_note
  FROM sales_returns WHERE return_no LIKE v_prefix || '%'
  RETURNING sales_return_id INTO v_id;
  RETURN v_id;
END $f$;

CREATE FUNCTION pg_temp.return_line(p_ret BIGINT, p_lot TEXT, p_qty INT, p_condition TEXT, p_note TEXT DEFAULT NULL)
RETURNS VOID LANGUAGE sql AS $f$
  INSERT INTO sales_return_lines (sales_return_id, allocation_id, quantity, item_condition, defect_note, defect_status)
  SELECT p_ret, a.allocation_id, p_qty, p_condition, p_note, CASE WHEN p_condition = 'DEFECTIVE' THEN 'HOLD' END
  FROM sales_returns r
  JOIN sales_invoice_lines l    ON l.sales_invoice_id = r.sales_invoice_id
  JOIN sales_line_allocations a ON a.sales_line_id = l.sales_line_id
  JOIN lots lo                  ON lo.lot_id = a.lot_id AND lo.lot_code = p_lot
  WHERE r.sales_return_id = p_ret
  LIMIT 1
$f$;

CREATE FUNCTION pg_temp.return_image(p_ret BIGINT, p_at TIMESTAMPTZ) RETURNS VOID LANGUAGE sql AS $f$
  INSERT INTO sales_return_images (sales_return_id, image_url, public_id, captured_at)
  SELECT p_ret, (SELECT image_url FROM variant_images ORDER BY image_id LIMIT 1),
         'seed/returns/' || r.return_no || '-1', p_at
  FROM sales_returns r WHERE r.sales_return_id = p_ret
$f$;

CREATE FUNCTION pg_temp.apply_stock(p_ret BIGINT, p_user TEXT, p_at TIMESTAMPTZ) RETURNS VOID LANGUAGE sql AS $f$
  INSERT INTO stock_movements (lot_id, movement_type, quantity_change, sales_invoice_id, sales_return_id,
                               performed_by, occurred_at)
  SELECT a.lot_id, 'SALE_RETURN', rl.quantity, r.sales_invoice_id, r.sales_return_id, pg_temp.uid(p_user), p_at
  FROM sales_return_lines rl
  JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
  JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
  WHERE rl.sales_return_id = p_ret
  UNION ALL
  SELECT a.lot_id, 'DEFECT_HOLD', -rl.quantity, r.sales_invoice_id, r.sales_return_id, pg_temp.uid(p_user), p_at
  FROM sales_return_lines rl
  JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
  JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
  WHERE rl.sales_return_id = p_ret AND rl.item_condition = 'DEFECTIVE'
$f$;

CREATE FUNCTION pg_temp.refund(p_ret BIGINT, p_method TEXT, p_user TEXT, p_op TEXT, p_at TIMESTAMPTZ)
RETURNS NUMERIC LANGUAGE plpgsql AS $f$
DECLARE v_amount NUMERIC; v_inv BIGINT;
BEGIN
  PERFORM pg_temp.op(p_op);
  SELECT r.sales_invoice_id, SUM(rl.quantity * l.unit_price) INTO v_inv, v_amount
  FROM sales_returns r
  JOIN sales_return_lines rl    ON rl.sales_return_id = r.sales_return_id
  JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
  JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
  WHERE r.sales_return_id = p_ret GROUP BY r.sales_invoice_id;
  INSERT INTO payments (sales_invoice_id, payment_method_id, amount, status, payment_kind, confirmed_by,
                        created_at, paid_at, sales_return_id)
  VALUES (v_inv, (SELECT payment_method_id FROM payment_methods WHERE method_code = p_method), v_amount,
          'SUCCESS', 'REFUND', pg_temp.uid(p_user), p_at, p_at, p_ret);
  RETURN v_amount;
END $f$;

CREATE FUNCTION pg_temp.notify(p_type TEXT, p_ret BIGINT, p_msg TEXT, p_at TIMESTAMPTZ, p_read_by TEXT DEFAULT NULL)
RETURNS VOID LANGUAGE plpgsql AS $f$
DECLARE v_id BIGINT;
BEGIN
  INSERT INTO notifications (notification_type, sales_return_id, message, created_at)
  VALUES (p_type, p_ret, p_msg, p_at) RETURNING notification_id INTO v_id;
  IF p_read_by IS NOT NULL THEN
    INSERT INTO notification_reads (notification_id, user_id, read_at)
    VALUES (v_id, pg_temp.uid(p_read_by), p_at + INTERVAL '30 minutes');
  END IF;
END $f$;

-- ---------------------------------------------------------------- 7. Hóa đơn mẫu
DO $$
DECLARE
  d0 DATE := CURRENT_DATE;
  ok_list CONSTANT JSONB := '{"tearNotch": true, "body": true, "seal": true, "valve": true}';
  inv BIGINT; inv2 BIGINT; ret BIGINT; amt NUMERIC; t TIMESTAMPTZ;
BEGIN
  -- A. 9 ngày trước · tiền mặt 2 × 110.000, khách đưa 250.000 -> QUÁ HẠN 7 ngày: tài khoản quầy không xem được
  t := (d0 - 9) + TIME '10:05';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261112-05', 2);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV001', 250000, t + INTERVAL '3 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV001', t + INTERVAL '3 minutes');

  -- B. 3 ngày trước · tiền mặt 2 biến thể (240.000 + 180.000), đưa 500.000, đã in lại 1 lần
  t := (d0 - 3) + TIME '09:20';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261105-03', 1, 1);
  PERFORM pg_temp.add(inv, 'L261112-01', 1, 1);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV001', 500000, t + INTERVAL '4 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV001', t + INTERVAL '4 minutes');
  PERFORM pg_temp.print(inv, 'admin', 'CCH-1', t + INTERVAL '2 hours', true);

  -- C. 3 ngày trước · SePay đủ 380.000 -> webhook tự xác nhận (người thu = NV002 tạo QR)
  t := (d0 - 3) + TIME '14:40';
  inv := pg_temp.new_invoice('quay01', 'NV002', t);
  PERFORM pg_temp.add(inv, 'L261127-01', 1);
  PERFORM pg_temp.sepay(inv, 'NV002', t + INTERVAL '1 minute', 380000, t + INTERVAL '3 minutes');
  PERFORM pg_temp.op('');
  PERFORM pg_temp.complete(inv, 'quay01', t + INTERVAL '3 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV002', t + INTERVAL '4 minutes');

  -- D. 2 ngày trước · kết hợp: SePay 600.000 / 670.000 + tiền mặt 70.000 (khách đưa 100.000)
  t := (d0 - 2) + TIME '10:10';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261105-02', 1);
  PERFORM pg_temp.add(inv, 'L261112-07', 2);
  PERFORM pg_temp.sepay(inv, 'NV001', t + INTERVAL '2 minutes', 600000, t + INTERVAL '4 minutes');
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV001', 100000, t + INTERVAL '6 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV001', t + INTERVAL '6 minutes');

  -- E. 2 ngày trước · 2 túi -> hôm qua trả 1 túi XÌ VAN (AFTER_LEAVE), chủ duyệt, hoàn tiền mặt, hàng lỗi giữ riêng
  t := (d0 - 2) + TIME '16:30';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261112-03', 2, 2);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV001', 240000, t + INTERVAL '2 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV001', t + INTERVAL '2 minutes');
  t := (d0 - 1) + TIME '09:30';
  ret := pg_temp.new_return(inv, 'AFTER_LEAVE', 'RETURN', 'PENDING', 'Hàng bị lỗi: van một chiều bị xì, túi phồng',
                            ok_list, 'Phạm Thu Hà', '0912345678', NULL, 'quay01', 'NV001', t);
  PERFORM pg_temp.return_line(ret, 'L261112-03', 1, 'DEFECTIVE', 'Van xì, túi phồng khí');
  PERFORM pg_temp.return_image(ret, t);
  PERFORM pg_temp.audit('quay01', 'CREATE_RETURN', 'sales_returns', ret,
                        jsonb_build_object('status', 'PENDING', 'invoiceId', inv, 'refund', 0), t);
  PERFORM pg_temp.notify('RETURN_REQ', ret, 'Yêu cầu trả hàng mới cần chủ duyệt', t, 'admin');
  t := (d0 - 1) + TIME '11:00';
  PERFORM pg_temp.op('CCH-1');
  UPDATE sales_returns SET status = 'APPROVED', reviewed_by = pg_temp.uid('admin'), reviewed_at = t,
         review_note = 'Lỗi van của nhà sản xuất, đồng ý hoàn tiền'
  WHERE sales_return_id = ret;
  PERFORM pg_temp.apply_stock(ret, 'admin', t);
  PERFORM pg_temp.audit('admin', 'APPROVE_RETURN', 'sales_returns', ret, NULL, t);
  PERFORM pg_temp.notify('DEFECT_ITEM', ret, 'Có 1 dòng hàng lỗi khách trả đang giữ riêng, chờ xử lý', t);
  amt := pg_temp.refund(ret, 'CASH', 'admin', 'CCH-1', t + INTERVAL '5 minutes');
  PERFORM pg_temp.audit('admin', 'REFUND_RETURN', 'sales_returns', ret,
                        jsonb_build_object('amount', amt, 'method', 'CASH'), t + INTERVAL '5 minutes');

  -- F. Hôm qua · SePay -> khách đòi trả túi đã XÉ MIỆNG: TỪ CHỐI (cờ cảnh báo đỏ)
  t := (d0 - 1) + TIME '10:15';
  inv := pg_temp.new_invoice('quay01', 'NV002', t);
  PERFORM pg_temp.add(inv, 'L261108-01', 1);
  PERFORM pg_temp.sepay(inv, 'NV002', t + INTERVAL '1 minute', 170000, t + INTERVAL '2 minutes');
  PERFORM pg_temp.op('');
  PERFORM pg_temp.complete(inv, 'quay01', t + INTERVAL '2 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV002', t + INTERVAL '3 minutes');
  t := (d0 - 1) + TIME '17:10';
  ret := pg_temp.new_return(inv, 'AFTER_LEAVE', 'RETURN', 'REJECTED', 'Khách muốn trả vì không hợp khẩu vị',
                            '{"tearNotch": false, "body": true, "seal": false, "valve": true}',
                            'Lê Quốc Bảo', '0987654321', NULL, 'quay01', 'NV002', t,
                            'Túi đã xé miệng, mất seal: không nhận trả');
  PERFORM pg_temp.return_image(ret, t);
  PERFORM pg_temp.audit('quay01', 'REJECT_RETURN', 'sales_returns', ret,
                        jsonb_build_object('status', 'REJECTED', 'invoiceId', inv), t);

  -- G. Hôm qua · SePay chuyển DƯ 50.000 (250.000 / 200.000) -> chờ chủ hoàn phần dư
  t := (d0 - 1) + TIME '15:45';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261112-06', 1);
  PERFORM pg_temp.sepay(inv, 'NV001', t + INTERVAL '1 minute', 250000, t + INTERVAL '3 minutes');
  PERFORM pg_temp.op('');
  PERFORM pg_temp.complete(inv, 'quay01', t + INTERVAL '3 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV001', t + INTERVAL '4 minutes');

  -- Z. Hôm qua · bán HẾT 2 túi lô test L261201-24 -> lô còn 0 túi (dùng cho T2.4 quét QR bán vượt tồn)
  t := (d0 - 1) + TIME '16:20';
  inv := pg_temp.new_invoice('quay01', 'NV002', t);
  PERFORM pg_temp.add(inv, 'L261201-24', 2);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV002', 320000, t + INTERVAL '2 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV002', t + INTERVAL '2 minutes');

  -- M. Hôm qua · SePay chuyển THIẾU 200.000 / 220.000, chưa trả nốt -> đơn chờ, thu thiếu
  t := (d0 - 1) + TIME '18:20';
  inv := pg_temp.new_invoice('quay01', 'NV002', t);
  PERFORM pg_temp.add(inv, 'L261105-01', 1);
  PERFORM pg_temp.sepay(inv, 'NV002', t + INTERVAL '1 minute', 200000, t + INTERVAL '3 minutes');

  -- H. Hôm nay · ĐỔI HÀNG sau khi rời quầy: H1 -> đơn mới H2 -> phiếu đổi chờ chủ duyệt
  t := now() - INTERVAL '3 hours';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261108-03', 1);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV001', 200000, t + INTERVAL '2 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV001', t + INTERVAL '2 minutes');
  t := now() - INTERVAL '2 hours';
  inv2 := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv2, 'L261105-03', 1);
  PERFORM pg_temp.pay_cash(inv2, 'quay01', 'NV001', 300000, t + INTERVAL '2 minutes');
  PERFORM pg_temp.print(inv2, 'quay01', 'NV001', t + INTERVAL '2 minutes');
  t := now() - INTERVAL '115 minutes';
  ret := pg_temp.new_return(inv, 'AFTER_LEAVE', 'EXCHANGE', 'PENDING', 'Khách muốn đổi sang Typica Honey (túi còn nguyên seal)',
                            ok_list, 'Ngô Thanh Tâm', '0935111222', inv2, 'quay01', 'NV001', t);
  PERFORM pg_temp.return_line(ret, 'L261108-03', 1, 'RESALABLE');
  PERFORM pg_temp.return_image(ret, t);
  PERFORM pg_temp.audit('quay01', 'CREATE_RETURN', 'sales_returns', ret,
                        jsonb_build_object('status', 'PENDING', 'invoiceId', inv, 'refund', 0), t);
  PERFORM pg_temp.notify('RETURN_REQ', ret, 'Yêu cầu đổi hàng mới cần chủ duyệt', t);

  -- I. Hôm nay · hoàn TẠI QUẦY trong 30 phút, hoàn tiền mặt ngay
  t := now() - INTERVAL '50 minutes';
  inv := pg_temp.new_invoice('quay01', 'NV002', t);
  PERFORM pg_temp.add(inv, 'L261112-02', 1, 1);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV002', 340000, t + INTERVAL '2 minutes');
  PERFORM pg_temp.print(inv, 'quay01', 'NV002', t + INTERVAL '2 minutes');
  t := now() - INTERVAL '40 minutes';
  ret := pg_temp.new_return(inv, 'COUNTER', 'RETURN', 'APPROVED', 'Khách đổi ý ngay tại quầy, túi chưa mở',
                            NULL, NULL, NULL, NULL, 'quay01', 'NV002', t);
  PERFORM pg_temp.return_line(ret, 'L261112-02', 1, 'RESALABLE');
  PERFORM pg_temp.apply_stock(ret, 'quay01', t);
  amt := pg_temp.refund(ret, 'CASH', 'quay01', 'NV002', t);
  PERFORM pg_temp.audit('quay01', 'CREATE_RETURN', 'sales_returns', ret,
                        jsonb_build_object('status', 'APPROVED', 'invoiceId', inv, 'refund', amt), t);

  -- N. Hôm nay · đã xác nhận, CHƯA IN lần nào (T4.3: in lần đầu -> 1, in lại -> 2)
  t := now() - INTERVAL '30 minutes';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261201-22', 1);
  PERFORM pg_temp.pay_cash(inv, 'quay01', 'NV001', 200000, t + INTERVAL '2 minutes');

  -- J. Hôm nay · đơn chờ bị HỦY (chưa thu tiền)
  t := now() - INTERVAL '25 minutes';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261112-08', 1);
  PERFORM pg_temp.op('NV001');
  UPDATE sales_invoices SET order_status = 'CANCELLED', cancelled_by = pg_temp.uid('quay01'),
         cancelled_at = t + INTERVAL '5 minutes', cancel_reason = 'Khách đổi ý, không mua nữa', is_restocked = false
  WHERE sales_invoice_id = inv;
  PERFORM pg_temp.audit('quay01', 'CANCEL_PENDING_INVOICE', 'sales_invoices', inv,
                        jsonb_build_object('reason', 'Khách đổi ý, không mua nữa'), t + INTERVAL '5 minutes');

  -- K. Hôm nay · đơn chờ đang hiện QR SePay (khách chưa chuyển)
  t := now() - INTERVAL '10 minutes';
  inv := pg_temp.new_invoice('quay01', 'NV001', t);
  PERFORM pg_temp.add(inv, 'L261112-04', 1);
  PERFORM pg_temp.sepay(inv, 'NV001', t + INTERVAL '1 minute', NULL, NULL);

  -- L. Hôm nay · đơn chờ 2 LÔ KHÁC GIÁ cùng 1 biến thể (150.000 + 165.000 = 315.000) -> 2 dòng; dùng cho T4.2 hủy
  t := now() - INTERVAL '5 minutes';
  inv := pg_temp.new_invoice('quay01', 'NV002', t);
  PERFORM pg_temp.add(inv, 'L261201-21', 1);
  PERFORM pg_temp.add(inv, 'L261201-22', 1);

  PERFORM pg_temp.op('');
END $$;

-- ---------------------------------------------------------------- 8. Tự kiểm tra (sai -> ROLLBACK)
DO $$
BEGIN
  IF (SELECT count(*) FROM sales_invoices) <> 16 THEN RAISE EXCEPTION 'Sai số hóa đơn'; END IF;
  IF EXISTS (SELECT 1 FROM v_invoice_status_mismatch) THEN RAISE EXCEPTION 'Trạng thái hóa đơn lệch'; END IF;
  IF EXISTS (SELECT 1 FROM v_lot_stock WHERE quantity_on_hand < 0) THEN RAISE EXCEPTION 'Tồn âm'; END IF;
  IF (SELECT count(*) FROM sales_invoices WHERE order_status = 'DRAFT') <> 3 THEN RAISE EXCEPTION 'Sai số đơn chờ'; END IF;
  IF (SELECT count(*) FROM sales_invoices WHERE payment_status = 'OVERPAID') <> 1 THEN RAISE EXCEPTION 'Thiếu đơn thu dư'; END IF;
  IF (SELECT count(*) FROM sales_invoices WHERE payment_status = 'PARTIALLY_PAID') <> 1 THEN RAISE EXCEPTION 'Thiếu đơn thu thiếu'; END IF;
  IF EXISTS (SELECT 1 FROM sales_invoices WHERE created_operator_id IS NULL) THEN RAISE EXCEPTION 'Thiếu người tạo'; END IF;
  IF EXISTS (SELECT 1 FROM sales_invoices WHERE order_status = 'COMPLETED' AND confirmed_operator_id IS NULL) THEN
    RAISE EXCEPTION 'Thiếu người thu tiền';
  END IF;
  -- Giá dòng = giá lô
  IF EXISTS (SELECT 1 FROM sales_line_allocations a JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
             JOIN lots lo ON lo.lot_id = a.lot_id WHERE l.unit_price <> lo.sale_price) THEN
    RAISE EXCEPTION 'Đơn giá dòng khác giá lô';
  END IF;
  -- Lô test: 21 còn 10, 22 còn 9 (đơn N), 23 còn 2, 24 còn 0
  IF (SELECT string_agg(lo.lot_code || '=' || s.quantity_on_hand, ',' ORDER BY lo.lot_code)
      FROM v_lot_stock s JOIN lots lo ON lo.lot_id = s.lot_id WHERE lo.lot_code LIKE 'L261201-2%')
     <> 'L261201-21=10,L261201-22=9,L261201-23=2,L261201-24=0' THEN
    RAISE EXCEPTION 'Tồn lô test sai';
  END IF;
  IF (SELECT count(*) FROM sales_invoice_lines l JOIN sales_invoices si USING (sales_invoice_id)
      WHERE si.order_status = 'DRAFT' AND l.unit_price IN (150000, 165000)) <> 2 THEN
    RAISE EXCEPTION 'Đơn L phải có 2 dòng khác giá';
  END IF;
  -- Mô hình 3 lớp
  IF EXISTS (SELECT 1 FROM product_variants WHERE status <> 'DRAFT' AND (grind_size_id IS NULL OR weight_g IS NULL)) THEN
    RAISE EXCEPTION 'Biến thể thiếu độ xay / khối lượng';
  END IF;
  IF EXISTS (SELECT 1 FROM lots WHERE sale_price IS NULL) THEN RAISE EXCEPTION 'Lô chưa có giá'; END IF;
END $$;

COMMIT;

-- ============================================================================
-- 16 HÓA ĐƠN MẪU (mã theo ngày chạy)
--  A  -9 ngày  COMPLETED · tiền mặt                           -> quá hạn: tài khoản quầy KHÔNG xem được (403)
--  B  -3 ngày  COMPLETED · tiền mặt 2 biến thể, đã in lại 1 lần
--  C  -3 ngày  COMPLETED · SePay đủ, webhook tự xác nhận (người thu = NV002)
--  D  -2 ngày  COMPLETED · kết hợp SePay 600.000 + tiền mặt 70.000
--  E  -2 ngày  COMPLETED · trả 1/2 túi hàng lỗi, chủ duyệt, hoàn tiền mặt
--  F  -1 ngày  COMPLETED · đổi/trả bị TỪ CHỐI -> cờ đỏ
--  G  -1 ngày  COMPLETED · SePay DƯ 50.000 -> OVERPAID, chờ hoàn ở trang Cấu hình
--  Z  -1 ngày  COMPLETED · bán hết 2 túi lô L261201-24 (lô còn 0)
--  M  -1 ngày  DRAFT     · SePay THIẾU 200.000/220.000 -> PARTIALLY_PAID
--  H1 hôm nay  COMPLETED · phiếu ĐỔI HÀNG chờ chủ duyệt (đơn mới H2)
--  H2 hôm nay  COMPLETED · đơn mua mới của phiếu đổi
--  I  hôm nay  COMPLETED · hoàn tại quầy, hoàn tiền mặt ngay
--  N  hôm nay  COMPLETED · 1 túi lô L261201-22 (165.000), CHƯA IN lần nào (T4.3)
--  J  hôm nay  CANCELLED · hủy đơn chờ
--  K  hôm nay  DRAFT     · QR SePay đang chờ
--  L  hôm nay  DRAFT     · 2 dòng: lô 150.000 + lô 165.000 = 315.000
-- ============================================================================
