-- =====================================================================
-- 12/12/2026  Bước 11: nguồn gốc theo lô, thành phần blend, hộ chiếu lô trên trang QR
--   coffee_sources: nông trại / hợp tác xã / trạm sơ chế cung cấp nhân, thuộc 1 vùng trồng.
--   lots.source_id, lots.harvest_season: mỗi lô ghi rõ nguồn và mùa vụ (vd 2025/26). Không bắt buộc để bán.
--   variant_blend_components: biến thể blend gồm nhiều thành phần (vùng, giống, sơ chế, %), tổng 100%.
-- Chạy lại được nhiều lần.
-- =====================================================================
CREATE TABLE IF NOT EXISTS coffee_sources (
    source_id     SERIAL PRIMARY KEY,
    source_name   VARCHAR(150) NOT NULL,
    region_id     INT REFERENCES growing_regions(region_id),
    producer_name VARCHAR(150),                       -- chủ vườn / HTX / trạm sơ chế
    altitude_m    INT CHECK (altitude_m IS NULL OR altitude_m BETWEEN 0 AND 3000),
    description   TEXT,
    status        VARCHAR(10) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'INACTIVE')),
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE UNIQUE INDEX IF NOT EXISTS ux_coffee_sources_name ON coffee_sources (lower(source_name));
COMMENT ON TABLE coffee_sources IS 'Nguồn nhân: nông trại / HTX / trạm sơ chế, thuộc vùng trồng (12/12)';

ALTER TABLE lots ADD COLUMN IF NOT EXISTS source_id INT REFERENCES coffee_sources(source_id);
ALTER TABLE lots ADD COLUMN IF NOT EXISTS harvest_season VARCHAR(20);
COMMENT ON COLUMN lots.source_id IS 'Nguồn nhân của lô (12/12), trống = theo vùng trồng của biến thể';
COMMENT ON COLUMN lots.harvest_season IS 'Mùa vụ thu hoạch, vd 2025/26 (12/12)';

CREATE TABLE IF NOT EXISTS variant_blend_components (
    variant_id   INT      NOT NULL REFERENCES product_variants(variant_id) ON DELETE CASCADE,
    component_no SMALLINT NOT NULL CHECK (component_no BETWEEN 1 AND 10),
    species_id   INT REFERENCES coffee_species(species_id),
    region_id    INT REFERENCES growing_regions(region_id),
    variety_id   INT REFERENCES coffee_varieties(variety_id),
    process_id   INT REFERENCES processing_methods(process_id),
    percent      NUMERIC(5,2) NOT NULL CHECK (percent > 0 AND percent <= 100),
    note         VARCHAR(150),
    PRIMARY KEY (variant_id, component_no)
);
COMMENT ON TABLE variant_blend_components IS 'Thành phần blend của biến thể (12/12), tổng percent = 100 (kiểm ở ứng dụng)';
