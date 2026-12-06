-- ============================================================================
-- THÔNG TIN CUNG CẤP CỦA NHÀ CUNG CẤP (phần Lê Nguyễn Minh Hiếu)
-- NCC cung cấp những gì: dạng hàng giao (chọn 1: rang nguyên hạt / rang xay sẵn), vùng trồng, loài, giống,
-- phương pháp sơ chế, mức rang, và độ xay (chỉ khi NCC giao hàng rang xay sẵn). Mỗi phần chọn được nhiều.
-- Chọn từ danh mục có sẵn (không nhập tay), bấm nút Lưu để ghi.
-- Phần Sản phẩm (Minh) dùng để lọc / gợi ý khi tạo biến thể theo NCC (xem view cuối file).
--
-- 6 bảng nối N-N + 1 cột dạng hàng (supply_form) trong suppliers. ON DELETE CASCADE: xóa 1 mục danh mục / 1 NCC thì phần gán tự mất,
-- không chặn việc xóa danh mục.
-- Chạy lại nhiều lần không lỗi.
-- ============================================================================
SET client_encoding = 'UTF8';
BEGIN;

-- Dạng hàng NCC giao: CHỌN 1 (cửa hàng không tự rang nên không có "nhân xanh").
--   WHOLE = rang nguyên hạt, GROUND = rang xay sẵn (khi đó khai báo thêm độ xay). NULL = chưa khai báo.
ALTER TABLE suppliers DROP COLUMN IF EXISTS supplies_whole_bean;   -- bản nháp trước dùng 2 cột, bỏ
ALTER TABLE suppliers DROP COLUMN IF EXISTS supplies_ground;
ALTER TABLE suppliers ADD COLUMN IF NOT EXISTS supply_form VARCHAR(10);
ALTER TABLE suppliers DROP CONSTRAINT IF EXISTS ck_suppliers_supply_form;
ALTER TABLE suppliers ADD CONSTRAINT ck_suppliers_supply_form CHECK (supply_form IS NULL OR supply_form IN ('WHOLE', 'GROUND'));
COMMENT ON COLUMN suppliers.supply_form IS 'Dạng hàng NCC giao: WHOLE rang nguyên hạt / GROUND rang xay sẵn';

CREATE TABLE IF NOT EXISTS supplier_regions (
    supplier_id INT NOT NULL REFERENCES suppliers(supplier_id) ON DELETE CASCADE,
    region_id   INT NOT NULL REFERENCES growing_regions(region_id) ON DELETE CASCADE,
    PRIMARY KEY (supplier_id, region_id)
);
COMMENT ON TABLE supplier_regions IS 'NCC lấy hàng từ vùng trồng nào (N-N)';

CREATE TABLE IF NOT EXISTS supplier_species (
    supplier_id INT NOT NULL REFERENCES suppliers(supplier_id) ON DELETE CASCADE,
    species_id  INT NOT NULL REFERENCES coffee_species(species_id) ON DELETE CASCADE,
    PRIMARY KEY (supplier_id, species_id)
);
COMMENT ON TABLE supplier_species IS 'NCC cung cấp loài cà phê nào (N-N)';

CREATE TABLE IF NOT EXISTS supplier_varieties (
    supplier_id INT NOT NULL REFERENCES suppliers(supplier_id) ON DELETE CASCADE,
    variety_id  INT NOT NULL REFERENCES coffee_varieties(variety_id) ON DELETE CASCADE,
    PRIMARY KEY (supplier_id, variety_id)
);
COMMENT ON TABLE supplier_varieties IS 'NCC cung cấp giống cà phê nào (N-N)';

CREATE TABLE IF NOT EXISTS supplier_processes (
    supplier_id INT NOT NULL REFERENCES suppliers(supplier_id) ON DELETE CASCADE,
    process_id  INT NOT NULL REFERENCES processing_methods(process_id) ON DELETE CASCADE,
    PRIMARY KEY (supplier_id, process_id)
);
COMMENT ON TABLE supplier_processes IS 'NCC sơ chế theo phương pháp nào (N-N)';

CREATE TABLE IF NOT EXISTS supplier_roast_levels (
    supplier_id    INT NOT NULL REFERENCES suppliers(supplier_id) ON DELETE CASCADE,
    roast_level_id INT NOT NULL REFERENCES roast_levels(roast_level_id) ON DELETE CASCADE,
    PRIMARY KEY (supplier_id, roast_level_id)
);
COMMENT ON TABLE supplier_roast_levels IS 'NCC rang ở mức rang nào (N-N)';

CREATE TABLE IF NOT EXISTS supplier_grind_sizes (
    supplier_id   INT NOT NULL REFERENCES suppliers(supplier_id) ON DELETE CASCADE,
    grind_size_id INT NOT NULL REFERENCES grind_sizes(grind_size_id) ON DELETE CASCADE,
    PRIMARY KEY (supplier_id, grind_size_id)
);
COMMENT ON TABLE supplier_grind_sizes IS 'Độ xay NCC giao (chỉ khi NCC giao hàng rang xay sẵn) (N-N)';

-- View gộp cho phần Sản phẩm dùng: mỗi dòng = 1 NCC + 1 thuộc tính NCC cung cấp
--   attr_type: REGION / SPECIES / VARIETY / PROCESS / ROAST / GRIND ; attr_id = id trong bảng danh mục tương ứng
-- VD lọc NCC cung cấp vùng 3:  SELECT supplier_id FROM v_supplier_capabilities WHERE attr_type='REGION' AND attr_id=3
DROP VIEW IF EXISTS v_supplier_capabilities;
CREATE VIEW v_supplier_capabilities AS
    SELECT supplier_id, 'REGION'::VARCHAR(10)  AS attr_type, region_id      AS attr_id FROM supplier_regions
    UNION ALL SELECT supplier_id, 'SPECIES', species_id     FROM supplier_species
    UNION ALL SELECT supplier_id, 'VARIETY', variety_id     FROM supplier_varieties
    UNION ALL SELECT supplier_id, 'PROCESS', process_id     FROM supplier_processes
    UNION ALL SELECT supplier_id, 'ROAST',   roast_level_id FROM supplier_roast_levels
    UNION ALL SELECT supplier_id, 'GRIND',   grind_size_id  FROM supplier_grind_sizes;
COMMENT ON VIEW v_supplier_capabilities IS 'Thông tin cung cấp của NCC (gộp 6 bảng nối), dùng cho phần Sản phẩm';

-- Bảng mặt hàng NCC theo biến thể (đã bỏ ở code) - xóa nếu còn
DROP TABLE IF EXISTS supplier_offerings;

COMMIT;

SELECT to_regclass('supplier_regions'), to_regclass('supplier_roast_levels'), to_regclass('v_supplier_capabilities');
