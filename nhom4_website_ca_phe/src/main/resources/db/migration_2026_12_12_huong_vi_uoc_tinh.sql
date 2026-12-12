-- 12/12 Chỉ số hương vị ước tính (việc G)
-- Điểm gốc 5 cho cả 6 tiêu chí, cộng trừ theo loài, giống, sơ chế, mức rang, độ cao vùng trồng; kẹp trong 1..10.
-- Chỉ là ƯỚC TÍNH để điền nhanh, người nhập vẫn chỉnh tay được. Sửa bảng flavor_modifiers để đổi mức cộng trừ.

CREATE TABLE IF NOT EXISTS flavor_modifiers (
    factor      VARCHAR(10) NOT NULL CHECK (factor IN ('SPECIES', 'VARIETY', 'PROCESS', 'ROAST', 'ALTITUDE')),
    ref_id      INT NOT NULL,          -- species_id / variety_id / process_id / roast_level_id / dải độ cao 1..4
    aroma       SMALLINT NOT NULL DEFAULT 0,
    acidity     SMALLINT NOT NULL DEFAULT 0,
    sweetness   SMALLINT NOT NULL DEFAULT 0,
    bitterness  SMALLINT NOT NULL DEFAULT 0,
    body        SMALLINT NOT NULL DEFAULT 0,
    aftertaste  SMALLINT NOT NULL DEFAULT 0,
    note        VARCHAR(200),
    PRIMARY KEY (factor, ref_id)
);
COMMENT ON TABLE flavor_modifiers IS '12/12 Mức cộng trừ điểm vị ước tính. ALTITUDE ref_id: 1 dưới 800m, 2 800-1199m, 3 1200-1499m, 4 từ 1500m';

INSERT INTO flavor_modifiers (factor, ref_id, aroma, acidity, sweetness, bitterness, body, aftertaste, note) VALUES
 -- loài
 ('SPECIES', 1,  2,  2,  1, -1,  0,  1, 'Arabica: thơm phức hợp, chua thanh'),
 ('SPECIES', 2, -1, -2, -1,  2,  2,  0, 'Robusta: đắng, thân dày'),
 ('SPECIES', 3,  1, -1,  0,  1,  1,  1, 'Liberica: hương gỗ, trái chín'),
 ('SPECIES', 4,  1,  1,  0,  0,  0,  1, 'Excelsa: chua trái cây'),
 ('SPECIES', 10, 1,  0,  0,  1,  1,  0, 'Arabusta: lai'),
 -- giống
 ('VARIETY', 1,  1,  0,  1,  0,  0,  1, 'Typica: sạch, ngọt'),
 ('VARIETY', 2,  0,  0,  1,  0,  1,  0, 'Bourbon: ngọt, tròn'),
 ('VARIETY', 3, -1,  0,  0,  1,  0, -1, 'Catimor: hương kém hơn'),
 ('VARIETY', 4,  0,  1,  0,  0,  0,  0, 'Caturra: chua sáng'),
 ('VARIETY', 5,  2,  1,  1,  0, -1,  1, 'Geisha: hoa, trà'),
 ('VARIETY', 6,  1,  2,  0,  0,  0,  0, 'SL28: chua rõ'),
 ('VARIETY', 7,  0,  0,  0,  0,  1,  0, 'TR4'),
 ('VARIETY', 8,  0,  0,  0,  0,  1,  0, 'TR9'),
 -- sơ chế
 ('PROCESS', 1,  0,  1,  0,  0, -1,  0, 'Washed: sạch, chua rõ'),
 ('PROCESS', 2,  1, -1,  1,  0,  1,  0, 'Natural: trái chín, ngọt, dày'),
 ('PROCESS', 3,  0,  0,  1,  0,  0,  0, 'Honey: ngọt'),
 ('PROCESS', 5,  0, -1,  0,  0,  2,  0, 'Wet-hulled: thân dày, chua thấp'),
 ('PROCESS', 6,  2,  0,  0,  0,  0,  1, 'Anaerobic: hương lên men rõ'),
 ('PROCESS', 7,  2,  1,  0,  0,  0,  0, 'Carbonic maceration: hương nổi bật'),
 ('PROCESS', 8,  1,  0,  0,  0,  0,  0, 'Lên men men'),
 ('PROCESS', 9,  0, -1,  2,  0,  1,  0, 'Black Honey: rất ngọt'),
 ('PROCESS', 10, 0,  0,  1,  0,  1,  0, 'Red Honey: ngọt, tròn'),
 -- mức rang
 ('ROAST', 1,  1,  2,  0, -2, -1,  0, 'Rang sáng: hoa, chua rõ'),
 ('ROAST', 2,  0,  0,  1,  0,  0,  0, 'Rang vừa: cân bằng'),
 ('ROAST', 3,  0, -1,  1,  1,  1,  0, 'Rang vừa đậm: caramel'),
 ('ROAST', 4, -1, -2,  0,  3,  2,  0, 'Rang đậm: đắng, thân dày'),
 -- độ cao vùng trồng
 ('ALTITUDE', 1, 0, -1,  0,  0,  1,  0, 'Dưới 800 m'),
 ('ALTITUDE', 3, 1,  1,  0,  0,  0,  0, '1200 đến 1499 m'),
 ('ALTITUDE', 4, 1,  2,  0,  0,  0,  0, 'Từ 1500 m')
ON CONFLICT (factor, ref_id) DO NOTHING;

CREATE OR REPLACE FUNCTION fn_flavor_estimate(p_variant_id INT)
RETURNS TABLE (aroma INT, acidity INT, sweetness INT, bitterness INT, body INT, aftertaste INT, detail TEXT)
LANGUAGE sql STABLE SET search_path TO 'public', 'pg_temp' AS $fn$
WITH v AS (
    SELECT pv.variant_id, cv.species_id, pv.variety_id, pv.process_id, pv.roast_level_id,
           CASE WHEN gr.altitude_min_m IS NULL AND gr.altitude_max_m IS NULL THEN NULL
                ELSE (COALESCE(gr.altitude_min_m, gr.altitude_max_m) + COALESCE(gr.altitude_max_m, gr.altitude_min_m)) / 2 END AS alt
    FROM product_variants pv
    LEFT JOIN coffee_varieties cv ON cv.variety_id = pv.variety_id
    LEFT JOIN growing_regions gr ON gr.region_id = pv.region_id
    WHERE pv.variant_id = p_variant_id
), f AS (
    SELECT m.*, CASE m.factor WHEN 'SPECIES' THEN 1 WHEN 'VARIETY' THEN 2 WHEN 'PROCESS' THEN 3 WHEN 'ROAST' THEN 4 ELSE 5 END AS ord
    FROM v JOIN flavor_modifiers m ON
         (m.factor = 'SPECIES' AND m.ref_id = v.species_id)
      OR (m.factor = 'VARIETY' AND m.ref_id = v.variety_id)
      OR (m.factor = 'PROCESS' AND m.ref_id = v.process_id)
      OR (m.factor = 'ROAST'   AND m.ref_id = v.roast_level_id)
      OR (m.factor = 'ALTITUDE' AND m.ref_id = CASE WHEN v.alt < 800 THEN 1 WHEN v.alt < 1200 THEN 2
                                                    WHEN v.alt < 1500 THEN 3 WHEN v.alt IS NOT NULL THEN 4 END)
)
SELECT LEAST(10, GREATEST(1, 5 + COALESCE(SUM(f.aroma), 0)))::int,
       LEAST(10, GREATEST(1, 5 + COALESCE(SUM(f.acidity), 0)))::int,
       LEAST(10, GREATEST(1, 5 + COALESCE(SUM(f.sweetness), 0)))::int,
       LEAST(10, GREATEST(1, 5 + COALESCE(SUM(f.bitterness), 0)))::int,
       LEAST(10, GREATEST(1, 5 + COALESCE(SUM(f.body), 0)))::int,
       LEAST(10, GREATEST(1, 5 + COALESCE(SUM(f.aftertaste), 0)))::int,
       string_agg(f.note, ' · ' ORDER BY f.ord)
FROM v LEFT JOIN f ON true
$fn$;

COMMENT ON FUNCTION fn_flavor_estimate(INT) IS '12/12 Điểm vị ước tính của biến thể: 5 + cộng trừ theo flavor_modifiers, kẹp 1..10';
