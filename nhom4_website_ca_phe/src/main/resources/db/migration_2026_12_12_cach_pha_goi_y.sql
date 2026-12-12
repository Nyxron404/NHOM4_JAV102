-- 12/12 Cách pha (việc D)
-- Xay sẵn: cách pha suy ra từ cỡ xay (brew_method_grind_sizes). Nguyên hạt: hợp mọi cách pha (khách xay khi pha).
-- variant_brew_methods đổi nghĩa thành "Gợi ý nổi bật": không bắt buộc, tối đa 3, chỉ cách pha mà dạng của biến thể pha được.

-- 1. Sao lưu rồi dọn dữ liệu lệch + bỏ "Phin giấy (drip bag)" (là dạng đóng gói, không phải cách pha)
CREATE TABLE IF NOT EXISTS backup_20261212_variant_brew_methods AS
SELECT vb.* FROM variant_brew_methods vb WHERE false;
INSERT INTO backup_20261212_variant_brew_methods
SELECT vb.* FROM variant_brew_methods vb
JOIN product_variants v ON v.variant_id = vb.variant_id
JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
JOIN brew_methods bm ON bm.brew_method_id = vb.brew_method_id
WHERE bm.method_name = 'Phin giấy (drip bag)'
   OR (NOT g.is_whole_bean AND NOT EXISTS (SELECT 1 FROM brew_method_grind_sizes x
                                          WHERE x.brew_method_id = vb.brew_method_id AND x.grind_size_id = v.grind_size_id));
DELETE FROM variant_brew_methods vb
USING backup_20261212_variant_brew_methods b
WHERE b.variant_id = vb.variant_id AND b.brew_method_id = vb.brew_method_id;

DELETE FROM brew_method_grind_sizes WHERE brew_method_id IN (SELECT brew_method_id FROM brew_methods WHERE method_name = 'Phin giấy (drip bag)');
DELETE FROM brew_methods WHERE method_name = 'Phin giấy (drip bag)';

-- 2. Mọi cách pha hợp với biến thể, gợi ý nổi bật lên đầu
CREATE OR REPLACE VIEW v_variant_brew AS
SELECT v.variant_id, bm.brew_method_id, bm.method_name, bm.coffee_water_ratio, bm.water_temp_c, bm.brew_time, bm.guide,
       g.is_whole_bean,
       (vb.variant_id IS NOT NULL) AS is_featured,
       vb.note,
       CASE WHEN g.is_whole_bean THEN 'WHOLE' WHEN x.is_recommended THEN 'BEST' ELSE 'OK' END AS fit,
       (SELECT string_agg(gg.grind_name, ', ' ORDER BY gg.sort_order)
          FROM brew_method_grind_sizes r JOIN grind_sizes gg ON gg.grind_size_id = r.grind_size_id
         WHERE r.brew_method_id = bm.brew_method_id AND r.is_recommended AND NOT gg.is_whole_bean) AS grind_hint
FROM product_variants v
JOIN grind_sizes g ON g.grind_size_id = v.grind_size_id
CROSS JOIN brew_methods bm
LEFT JOIN brew_method_grind_sizes x ON x.brew_method_id = bm.brew_method_id AND x.grind_size_id = v.grind_size_id
LEFT JOIN variant_brew_methods vb ON vb.variant_id = v.variant_id AND vb.brew_method_id = bm.brew_method_id
WHERE g.is_whole_bean OR x.brew_method_id IS NOT NULL;

COMMENT ON VIEW v_variant_brew IS '12/12 Cách pha hợp với biến thể: xay sẵn theo cỡ xay, nguyên hạt mọi cách. is_featured = Gợi ý nổi bật';
COMMENT ON TABLE variant_brew_methods IS '12/12 Gợi ý nổi bật của biến thể (tối đa 3, phải hợp dạng). Danh sách cách pha đầy đủ: v_variant_brew';

-- 3. Chặn gán sai ở DB
CREATE OR REPLACE FUNCTION trg_variant_brew_check() RETURNS trigger
LANGUAGE plpgsql SET search_path TO 'public', 'pg_temp' AS $fn$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM v_variant_brew WHERE variant_id = NEW.variant_id AND brew_method_id = NEW.brew_method_id) THEN
    RAISE EXCEPTION 'Cách pha này không hợp cỡ xay của biến thể';
  END IF;
  IF (SELECT count(*) FROM variant_brew_methods WHERE variant_id = NEW.variant_id
        AND brew_method_id <> NEW.brew_method_id) >= 3 THEN
    RAISE EXCEPTION 'Gợi ý nổi bật tối đa 3 cách pha';
  END IF;
  RETURN NEW;
END $fn$;

DROP TRIGGER IF EXISTS variant_brew_check ON variant_brew_methods;
CREATE TRIGGER variant_brew_check BEFORE INSERT OR UPDATE ON variant_brew_methods
FOR EACH ROW EXECUTE FUNCTION trg_variant_brew_check();

-- 4. Đổi cỡ xay của biến thể: bỏ các gợi ý nổi bật không còn hợp
CREATE OR REPLACE FUNCTION trg_variant_grind_brew_cleanup() RETURNS trigger
LANGUAGE plpgsql SET search_path TO 'public', 'pg_temp' AS $fn$
BEGIN
  DELETE FROM variant_brew_methods vb
  WHERE vb.variant_id = NEW.variant_id
    AND NOT EXISTS (SELECT 1 FROM v_variant_brew x WHERE x.variant_id = vb.variant_id AND x.brew_method_id = vb.brew_method_id);
  RETURN NULL;
END $fn$;

DROP TRIGGER IF EXISTS variant_grind_brew_cleanup ON product_variants;
CREATE TRIGGER variant_grind_brew_cleanup AFTER UPDATE OF grind_size_id ON product_variants
FOR EACH ROW WHEN (OLD.grind_size_id IS DISTINCT FROM NEW.grind_size_id)
EXECUTE FUNCTION trg_variant_grind_brew_cleanup();
