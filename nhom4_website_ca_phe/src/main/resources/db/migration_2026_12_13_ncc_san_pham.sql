-- =====================================================================
-- 13/12/2026 Patch 42: NCC của sản phẩm, loại NCC, sản phẩm blend, mã + tên biến thể tự sinh
-- Quyết định của chủ (13/12 21:35):
--   1. NCC lệch vùng: CHẶN và không hiển thị. NCC có loại: LOCAL (tại vùng) / DISTRIBUTOR (trung gian).
--   2. Sơ chế / mức rang / dạng mà chưa NCC nào của sản phẩm khai: CHẶN. Chỉ NCC đủ thông tin mới dùng được.
--   3. Giữ blend, tách thành loại sản phẩm riêng (thành phần khai ở cấp sản phẩm).
--   4. Mã biến thể mới <mã ngắn SP>-NN (VD CD-01), tên tự ghép; sinh lại cho mọi biến thể đang có
--      (phần sinh lại nằm ở cuối file, mục 9).
-- Chạy lại được (IF NOT EXISTS / CREATE OR REPLACE / ON CONFLICT).
-- =====================================================================

-- 0. Sao lưu trước khi đổi
CREATE SCHEMA IF NOT EXISTS backup_20261213_ncc;
DO $$
DECLARE t text;
BEGIN
  FOREACH t IN ARRAY ARRAY['suppliers','products','product_variants','variant_blend_components',
                           'supplier_regions','supplier_species','supplier_varieties','supplier_processes',
                           'supplier_roast_levels','supplier_grind_sizes'] LOOP
    IF NOT EXISTS (SELECT 1 FROM information_schema.tables
                   WHERE table_schema = 'backup_20261213_ncc' AND table_name = t) THEN
      EXECUTE format('CREATE TABLE backup_20261213_ncc.%I AS TABLE public.%I', t, t);
    END IF;
  END LOOP;
END $$;

-- 1. Loại NCC
ALTER TABLE suppliers ADD COLUMN IF NOT EXISTS supplier_type varchar(12) NOT NULL DEFAULT 'LOCAL';
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_supplier_type') THEN
    ALTER TABLE suppliers ADD CONSTRAINT ck_supplier_type CHECK (supplier_type IN ('LOCAL', 'DISTRIBUTOR'));
  END IF;
END $$;
COMMENT ON COLUMN suppliers.supplier_type IS
  'LOCAL = NCC tại vùng (vùng trồng chỉ trong 1 tỉnh); DISTRIBUTOR = trung gian (công ty mua lại, có thể nhiều tỉnh)';

-- 2. Loại sản phẩm + mã ngắn
ALTER TABLE products ADD COLUMN IF NOT EXISTS product_type varchar(10) NOT NULL DEFAULT 'SINGLE';
ALTER TABLE products ADD COLUMN IF NOT EXISTS short_code varchar(12);
DO $$ BEGIN
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'ck_product_type') THEN
    ALTER TABLE products ADD CONSTRAINT ck_product_type CHECK (product_type IN ('SINGLE', 'BLEND'));
  END IF;
  IF NOT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'products_short_code_key') THEN
    ALTER TABLE products ADD CONSTRAINT products_short_code_key UNIQUE (short_code);
  END IF;
END $$;
COMMENT ON COLUMN products.product_type IS 'SINGLE = một vùng (loài + vùng); BLEND = phối trộn, thành phần ở product_blend_components';
COMMENT ON COLUMN products.short_code IS 'Mã ngắn dùng làm đầu mã biến thể: CAU-DAT -> CD, biến thể CD-01, CD-02';

-- Mã ngắn: chữ đầu mỗi phần của mã SP; trùng thì lấy thêm chữ của phần đầu (ARABUSTA-BU-DANG -> ARBD), rồi thêm số
CREATE OR REPLACE FUNCTION fn_make_short_code(p_code text, p_product_id int)
RETURNS text LANGUAGE plpgsql AS $$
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
END $$;

CREATE OR REPLACE FUNCTION trg_product_short_code() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.short_code IS NULL OR btrim(NEW.short_code) = '' THEN
    NEW.short_code := fn_make_short_code(NEW.product_code, NEW.product_id);
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER product_short_code BEFORE INSERT OR UPDATE OF short_code ON products
  FOR EACH ROW EXECUTE FUNCTION trg_product_short_code();

DO $$
DECLARE r record;
BEGIN
  FOR r IN SELECT product_id, product_code FROM products WHERE short_code IS NULL ORDER BY product_id LOOP
    UPDATE products SET short_code = fn_make_short_code(r.product_code, r.product_id) WHERE product_id = r.product_id;
  END LOOP;
END $$;

-- 3. NCC của sản phẩm
CREATE TABLE IF NOT EXISTS product_suppliers (
  product_id  int NOT NULL REFERENCES products(product_id) ON DELETE CASCADE,
  supplier_id int NOT NULL REFERENCES suppliers(supplier_id),
  created_at  timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (product_id, supplier_id)
);
COMMENT ON TABLE product_suppliers IS 'NCC được nhập sản phẩm này (13/12). Phiếu nhập chỉ nhận biến thể của sản phẩm có NCC của phiếu.';

-- 4. Thành phần blend ở cấp sản phẩm
CREATE TABLE IF NOT EXISTS product_blend_components (
  product_id   int NOT NULL REFERENCES products(product_id) ON DELETE CASCADE,
  component_no smallint NOT NULL,
  region_id    int NOT NULL REFERENCES growing_regions(region_id),
  species_id   int REFERENCES coffee_species(species_id),
  variety_id   int REFERENCES coffee_varieties(variety_id),
  process_id   int REFERENCES processing_methods(process_id),
  percent      numeric(5,2) NOT NULL CHECK (percent > 0 AND percent <= 100),
  note         varchar(150),
  PRIMARY KEY (product_id, component_no)
);
COMMENT ON TABLE product_blend_components IS 'Thành phần của sản phẩm BLEND: vùng (bắt buộc), loài, giống, sơ chế, tỉ lệ %. Thay variant_blend_components.';

-- 5. Tên hiển thị tùy chọn của biến thể (trống = tên tự ghép)
ALTER TABLE product_variants ADD COLUMN IF NOT EXISTS display_name varchar(200);
COMMENT ON COLUMN product_variants.display_name IS 'Tên bán hàng tự đặt; NULL thì variant_name = tên tự ghép (SP + giống + sơ chế + rang + dạng)';

-- 6. Tình trạng thông tin NCC: thiếu gì thì chưa dùng được
CREATE OR REPLACE VIEW v_supplier_status AS
SELECT s.supplier_id, s.supplier_code, s.supplier_name, s.supplier_type, s.status,
       s.supplies_whole_bean, s.supplies_ground,
       COALESCE(rg.region_ids, '{}') AS region_ids,
       COALESCE(rg.province_count, 0) AS province_count,
       array_remove(ARRAY[
         CASE WHEN rg.region_ids IS NULL THEN 'Vùng trồng' END,
         CASE WHEN s.supplier_type = 'LOCAL' AND rg.province_count > 1
              THEN 'NCC tại vùng chỉ khai vùng trồng trong 1 tỉnh, nhiều tỉnh thì chọn loại Trung gian' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_species x WHERE x.supplier_id = s.supplier_id) THEN 'Loài' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_varieties x WHERE x.supplier_id = s.supplier_id) THEN 'Giống' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_processes x WHERE x.supplier_id = s.supplier_id) THEN 'Sơ chế' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_roast_levels x WHERE x.supplier_id = s.supplier_id) THEN 'Mức rang' END,
         CASE WHEN NOT s.supplies_whole_bean AND NOT s.supplies_ground THEN 'Dạng hàng nguyên hạt hoặc xay sẵn' END,
         CASE WHEN s.supplies_ground AND NOT EXISTS (
                SELECT 1 FROM supplier_grind_sizes x JOIN grind_sizes g ON g.grind_size_id = x.grind_size_id
                WHERE x.supplier_id = s.supplier_id AND NOT g.is_whole_bean) THEN 'Cỡ xay' END
       ]::text[], NULL) AS missing
FROM suppliers s
LEFT JOIN (SELECT sr.supplier_id, array_agg(sr.region_id ORDER BY sr.region_id) AS region_ids,
                  count(DISTINCT gr.province_id) AS province_count
           FROM supplier_regions sr JOIN growing_regions gr ON gr.region_id = sr.region_id
           GROUP BY sr.supplier_id) rg ON rg.supplier_id = s.supplier_id;

CREATE OR REPLACE FUNCTION fn_supplier_complete(p_supplier_id int) RETURNS boolean
LANGUAGE sql STABLE AS $$
  SELECT COALESCE((SELECT cardinality(missing) = 0 FROM v_supplier_status WHERE supplier_id = p_supplier_id), false)
$$;

-- NCC có hợp sản phẩm không: SP một vùng -> NCC khai đúng vùng + loài; SP blend -> NCC khai ít nhất 1 vùng thành phần
CREATE OR REPLACE FUNCTION fn_supplier_fits_product(p_supplier_id int, p_product_id int) RETURNS boolean
LANGUAGE sql STABLE AS $$
  SELECT CASE WHEN p.product_type = 'BLEND' THEN
           EXISTS (SELECT 1 FROM product_blend_components b JOIN supplier_regions sr ON sr.region_id = b.region_id
                   WHERE b.product_id = p.product_id AND sr.supplier_id = p_supplier_id)
         ELSE
           p.region_id IS NOT NULL
           AND EXISTS (SELECT 1 FROM supplier_regions sr WHERE sr.supplier_id = p_supplier_id AND sr.region_id = p.region_id)
           AND (p.species_id IS NULL OR EXISTS (SELECT 1 FROM supplier_species x
                                                WHERE x.supplier_id = p_supplier_id AND x.species_id = p.species_id))
         END
  FROM products p WHERE p.product_id = p_product_id
$$;

-- NCC dùng được cho sản phẩm: đang hợp tác + đủ thông tin + hợp vùng / loài
CREATE OR REPLACE FUNCTION fn_supplier_usable(p_supplier_id int, p_product_id int) RETURNS boolean
LANGUAGE sql STABLE AS $$
  SELECT EXISTS (SELECT 1 FROM suppliers WHERE supplier_id = p_supplier_id AND status = 'ACTIVE')
     AND fn_supplier_complete(p_supplier_id)
     AND COALESCE(fn_supplier_fits_product(p_supplier_id, p_product_id), false)
$$;

-- Thuộc tính biến thể được chọn của từng sản phẩm = hợp các khai báo của NCC dùng được của sản phẩm.
-- Dạng: nguyên hạt khi NCC giao nguyên hạt; cỡ xay khi NCC giao xay sẵn và đã khai cỡ đó.
CREATE OR REPLACE VIEW v_product_allowed_attrs AS
WITH ps AS (
  SELECT x.product_id, x.supplier_id
  FROM product_suppliers x
  WHERE fn_supplier_usable(x.supplier_id, x.product_id)
)
SELECT ps.product_id, 'VARIETY'::varchar(10) AS attr_type, v.variety_id AS attr_id
FROM ps JOIN supplier_varieties v ON v.supplier_id = ps.supplier_id
UNION
SELECT ps.product_id, 'PROCESS', x.process_id FROM ps JOIN supplier_processes x ON x.supplier_id = ps.supplier_id
UNION
SELECT ps.product_id, 'ROAST', x.roast_level_id FROM ps JOIN supplier_roast_levels x ON x.supplier_id = ps.supplier_id
UNION
SELECT ps.product_id, 'GRIND', g.grind_size_id
FROM ps JOIN suppliers s ON s.supplier_id = ps.supplier_id
JOIN grind_sizes g ON (g.is_whole_bean AND s.supplies_whole_bean)
                   OR (NOT g.is_whole_bean AND s.supplies_ground
                       AND EXISTS (SELECT 1 FROM supplier_grind_sizes sg
                                   WHERE sg.supplier_id = s.supplier_id AND sg.grind_size_id = g.grind_size_id));

-- Lý do thuộc tính không chọn được (NULL = chọn được)
CREATE OR REPLACE FUNCTION fn_variant_attr_problem(p_product_id int, p_variety int, p_process int,
                                                   p_roast int, p_grind int) RETURNS text
LANGUAGE plpgsql STABLE AS $$
DECLARE
  v_type text; v_code text; miss text[] := '{}';
BEGIN
  SELECT product_type, product_code INTO v_type, v_code FROM products WHERE product_id = p_product_id;
  IF v_code IS NULL OR v_code = 'CHO-PHAN-LOAI' THEN RETURN NULL; END IF;   -- hàng chờ phân loại: chưa kiểm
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
END $$;

-- 7. Tên tự ghép và mã tiếp theo
CREATE OR REPLACE FUNCTION fn_variant_auto_name(p_product_id int, p_variety int, p_process int,
                                                p_roast int, p_grind int) RETURNS text
LANGUAGE sql STABLE AS $$
  SELECT btrim(regexp_replace(
           concat_ws(' ', p.product_name,
                     (SELECT variety_name FROM coffee_varieties WHERE variety_id = p_variety),
                     (SELECT process_name FROM processing_methods WHERE process_id = p_process),
                     (SELECT lower(roast_name) FROM roast_levels WHERE roast_level_id = p_roast))
           || COALESCE(', ' || (SELECT lower(grind_name) FROM grind_sizes WHERE grind_size_id = p_grind), ''),
           '\s+', ' ', 'g'))
  FROM products p WHERE p.product_id = p_product_id
$$;

CREATE OR REPLACE FUNCTION fn_next_variant_code(p_product_id int) RETURNS text
LANGUAGE plpgsql AS $$
DECLARE
  sc text; n int;
BEGIN
  SELECT short_code INTO sc FROM products WHERE product_id = p_product_id;
  IF sc IS NULL THEN sc := 'SP'; END IF;
  SELECT COALESCE(max(substring(variant_code FROM '^' || sc || '-(\d+)$')::int), 0) + 1 INTO n
  FROM product_variants WHERE variant_code ~ ('^' || sc || '-\d+$');
  RETURN sc || '-' || lpad(n::text, 2, '0');
END $$;

-- Trigger biến thể: vùng theo sản phẩm, tên = tên hiển thị hoặc tên tự ghép, mã trống thì sinh mã tiếp theo,
-- thuộc tính phải được NCC của sản phẩm khai (chỉ kiểm khi thêm mới hoặc đổi thuộc tính / sản phẩm).
CREATE OR REPLACE FUNCTION trg_variant_rules() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  problem text;
  v_type text;
  v_code text;
BEGIN
  SELECT region_id, product_type, product_code INTO NEW.region_id, v_type, v_code
  FROM products WHERE product_id = NEW.product_id;
  IF v_type = 'BLEND' THEN NEW.region_id := NULL; END IF;
  NEW.display_name := NULLIF(btrim(NEW.display_name), '');
  -- Hàng chờ phân loại (nhập kho tự tạo): giữ tên hàng trên hóa đơn để dễ phân loại
  IF NOT (v_code = 'CHO-PHAN-LOAI' AND NEW.display_name IS NULL AND btrim(COALESCE(NEW.variant_name, '')) <> '') THEN
    NEW.variant_name := COALESCE(NEW.display_name,
        fn_variant_auto_name(NEW.product_id, NEW.variety_id, NEW.process_id, NEW.roast_level_id, NEW.grind_size_id));
  END IF;
  IF NEW.variant_code IS NULL OR btrim(NEW.variant_code) = '' THEN
    NEW.variant_code := fn_next_variant_code(NEW.product_id);
  END IF;
  -- Chuyển dữ liệu một lượt (migration) thì bỏ qua kiểm tra: SET LOCAL app.skip_variant_rules = 'on'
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
  -- Đủ thông tin để bán: SP một vùng cần vùng + giống + sơ chế + rang + dạng; SP blend cần rang + dạng
  IF NEW.status <> 'DRAFT' AND (NEW.roast_level_id IS NULL OR NEW.grind_size_id IS NULL
       OR (v_type = 'SINGLE' AND (NEW.region_id IS NULL OR NEW.variety_id IS NULL OR NEW.process_id IS NULL))) THEN
    RAISE EXCEPTION 'Biến thể chưa đủ thông tin để bán: %',
      CASE WHEN v_type = 'BLEND' THEN 'mức rang và dạng' ELSE 'giống, sơ chế, mức rang và dạng' END
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER variant_rules BEFORE INSERT OR UPDATE ON product_variants
  FOR EACH ROW EXECUTE FUNCTION trg_variant_rules();

-- Ràng buộc cũ product_variants_check (bắt vùng / giống / sơ chế với mọi biến thể không nháp) chặn biến thể blend
-- mở bán; trigger trên kiểm thay. Lệnh bỏ ràng buộc nằm ở file migration_2026_12_13_ncc_CHAY_TAY.sql.

-- Đổi tên sản phẩm -> tên tự ghép của biến thể đổi theo
CREATE OR REPLACE FUNCTION trg_product_rename_variants() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.product_name IS DISTINCT FROM OLD.product_name OR NEW.region_id IS DISTINCT FROM OLD.region_id
     OR NEW.product_type IS DISTINCT FROM OLD.product_type THEN
    UPDATE product_variants SET variant_name = variant_name WHERE product_id = NEW.product_id;
  END IF;
  RETURN NULL;
END $$;
CREATE OR REPLACE TRIGGER product_rename_variants AFTER UPDATE ON products
  FOR EACH ROW EXECUTE FUNCTION trg_product_rename_variants();

-- NCC của sản phẩm: chỉ NCC đang hợp tác, đủ thông tin, đúng vùng / loài
CREATE OR REPLACE FUNCTION trg_product_supplier_check() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE st record;
BEGIN
  SELECT * INTO st FROM v_supplier_status WHERE supplier_id = NEW.supplier_id;
  IF st.supplier_id IS NULL THEN RAISE EXCEPTION 'Không tìm thấy nhà cung cấp' USING ERRCODE = 'P0001'; END IF;
  IF st.status <> 'ACTIVE' THEN
    RAISE EXCEPTION 'NCC % đã ngừng hợp tác', st.supplier_name USING ERRCODE = 'P0001';
  END IF;
  IF cardinality(st.missing) > 0 THEN
    RAISE EXCEPTION 'NCC % chưa đủ thông tin: %', st.supplier_name, array_to_string(st.missing, ', ')
      USING ERRCODE = 'P0001';
  END IF;
  IF NOT COALESCE(fn_supplier_fits_product(NEW.supplier_id, NEW.product_id), false) THEN
    RAISE EXCEPTION 'NCC % không cung cấp vùng trồng / loài của sản phẩm này', st.supplier_name
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER product_supplier_check BEFORE INSERT OR UPDATE ON product_suppliers
  FOR EACH ROW EXECUTE FUNCTION trg_product_supplier_check();

-- 8. Dữ liệu
-- 8a. NCC mẫu: bổ sung khai báo cho đúng hàng đã nhập / đang bán của vùng mình
--     (mức rang + cỡ xay của các biến thể đang có, NCC 6 và 9 có biến thể xay sẵn nên giao xay sẵn)
INSERT INTO supplier_roast_levels (supplier_id, roast_level_id)
SELECT DISTINCT sr.supplier_id, v.roast_level_id
FROM product_variants v JOIN products p ON p.product_id = v.product_id
JOIN supplier_regions sr ON sr.region_id = p.region_id
WHERE v.roast_level_id IS NOT NULL AND v.status <> 'DRAFT'
ON CONFLICT DO NOTHING;

UPDATE suppliers s SET supplies_ground = true
WHERE NOT s.supplies_ground AND EXISTS (
  SELECT 1 FROM product_variants v JOIN products p ON p.product_id = v.product_id
  JOIN supplier_regions sr ON sr.region_id = p.region_id JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
  WHERE sr.supplier_id = s.supplier_id AND NOT g.is_whole_bean AND v.status <> 'DRAFT');

INSERT INTO supplier_grind_sizes (supplier_id, grind_size_id)
SELECT DISTINCT sr.supplier_id, v.grind_size_id
FROM product_variants v JOIN products p ON p.product_id = v.product_id
JOIN supplier_regions sr ON sr.region_id = p.region_id
WHERE v.grind_size_id IS NOT NULL AND v.status <> 'DRAFT'
ON CONFLICT DO NOTHING;

-- 8b. Blend: thành phần đang nằm ở biến thể nháp -> sản phẩm BLEND mới, chuyển biến thể nháp sang
DO $$
DECLARE
  r record; new_pid int;
BEGIN
  FOR r IN SELECT DISTINCT b.variant_id, v.product_id, v.status
           FROM variant_blend_components b JOIN product_variants v ON v.variant_id = b.variant_id LOOP
    IF EXISTS (SELECT 1 FROM purchase_invoice_lines WHERE variant_id = r.variant_id)
       OR EXISTS (SELECT 1 FROM sales_invoice_lines WHERE variant_id = r.variant_id) THEN
      CONTINUE;   -- đã giao dịch: để chủ xử lý tay
    END IF;
    new_pid := NULL;
    INSERT INTO products (product_code, product_name, description, qr_token, status, product_type)
    VALUES ('BLEND-' || r.variant_id,
            'Cà phê Blend ' || (SELECT string_agg(DISTINCT gr.region_name, ' - ')
                                FROM variant_blend_components b JOIN growing_regions gr ON gr.region_id = b.region_id
                                WHERE b.variant_id = r.variant_id),
            'Tạo tự động 13/12 từ thành phần blend của biến thể nháp cũ',
            md5(random()::text || clock_timestamp()::text), 'ACTIVE', 'BLEND')
    ON CONFLICT (product_code) DO NOTHING
    RETURNING product_id INTO new_pid;
    IF new_pid IS NULL THEN CONTINUE; END IF;
    INSERT INTO product_blend_components (product_id, component_no, region_id, species_id, variety_id, process_id, percent, note)
    SELECT new_pid, b.component_no, b.region_id,
           COALESCE(b.species_id, (SELECT species_id FROM coffee_varieties WHERE variety_id = b.variety_id)),
           b.variety_id, b.process_id, b.percent, b.note
    FROM variant_blend_components b WHERE b.variant_id = r.variant_id AND b.region_id IS NOT NULL
    ON CONFLICT DO NOTHING;
    -- chuyển biến thể nháp sang SP blend: bỏ giống / sơ chế (đã ở thành phần), giữ rang + dạng
    PERFORM set_config('app.skip_variant_rules', 'on', true);
    UPDATE product_variants SET product_id = new_pid, variety_id = NULL, process_id = NULL, region_id = NULL,
           display_order = 1
    WHERE variant_id = r.variant_id;
    PERFORM set_config('app.skip_variant_rules', 'off', true);
  END LOOP;
END $$;
COMMENT ON TABLE variant_blend_components IS 'CŨ (13/12): blend chuyển sang product_blend_components. Bảng giữ để tra, không còn ghi.';

-- 8c. NCC của sản phẩm: NCC dùng được (đủ thông tin, đúng vùng + loài)
INSERT INTO product_suppliers (product_id, supplier_id)
SELECT p.product_id, s.supplier_id
FROM products p CROSS JOIN suppliers s
WHERE fn_supplier_usable(s.supplier_id, p.product_id)
ON CONFLICT DO NOTHING;

-- 9. Phiếu nhập: dòng hàng phải là biến thể của sản phẩm có NCC của phiếu (mọi đường nhập: hóa đơn giấy, AI, nhập tay).
--    Bỏ qua: tồn đầu kỳ (OPENING / NCC TON-DAU-KY), biến thể ở "Hàng chờ phân loại", dòng chưa gán biến thể.
CREATE OR REPLACE FUNCTION trg_purchase_line_supplier() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
  inv record; prod record;
BEGIN
  IF NEW.variant_id IS NULL THEN RETURN NEW; END IF;
  IF TG_OP = 'UPDATE' AND NEW.variant_id IS NOT DISTINCT FROM OLD.variant_id THEN RETURN NEW; END IF;
  SELECT pi.input_method, pi.supplier_id, s.supplier_code, s.supplier_name INTO inv
  FROM purchase_invoices pi JOIN suppliers s ON s.supplier_id = pi.supplier_id
  WHERE pi.purchase_invoice_id = NEW.purchase_invoice_id;
  IF inv.supplier_id IS NULL OR inv.input_method = 'OPENING' OR inv.supplier_code = 'TON-DAU-KY' THEN RETURN NEW; END IF;
  SELECT p.product_id, p.product_code, p.product_name INTO prod
  FROM product_variants v JOIN products p ON p.product_id = v.product_id WHERE v.variant_id = NEW.variant_id;
  IF prod.product_code = 'CHO-PHAN-LOAI' THEN RETURN NEW; END IF;
  IF NOT EXISTS (SELECT 1 FROM product_suppliers WHERE product_id = prod.product_id AND supplier_id = inv.supplier_id) THEN
    RAISE EXCEPTION 'NCC % không phải nhà cung cấp của sản phẩm %. Thêm NCC ở tab Nhà cung cấp của sản phẩm (chỉ NCC đúng vùng, đủ thông tin) rồi nhập lại.',
      inv.supplier_name, prod.product_name USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;
CREATE OR REPLACE TRIGGER purchase_line_supplier BEFORE INSERT OR UPDATE OF variant_id ON purchase_invoice_lines
  FOR EACH ROW EXECUTE FUNCTION trg_purchase_line_supplier();

-- 10. Điểm vị ước tính của biến thể blend: mỗi thành phần tính cộng trừ như cà phê một vùng
--     (loài, giống, vùng, sơ chế của thành phần + mức rang của biến thể), rồi lấy trung bình theo tỉ lệ %.
CREATE OR REPLACE FUNCTION public.fn_flavor_estimate(p_variant_id integer)
 RETURNS TABLE(aroma integer, acidity integer, sweetness integer, bitterness integer, body integer, aftertaste integer, detail text)
 LANGUAGE plpgsql STABLE SET search_path TO 'public', 'pg_temp'
AS $fn$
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
END $fn$;
