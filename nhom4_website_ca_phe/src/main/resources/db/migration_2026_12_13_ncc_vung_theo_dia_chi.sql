-- 13/12 (patch 51) NCC tại vùng: vùng trồng phải cùng tỉnh với địa chỉ NCC (suppliers.province_id).
-- Lệch thì NCC bị tính là chưa đủ thông tin (không gắn vào sản phẩm, không hiện ở gợi ý). Chạy lại được.
CREATE OR REPLACE VIEW v_supplier_status AS
SELECT s.supplier_id, s.supplier_code, s.supplier_name, s.supplier_type, s.status,
       s.supplies_whole_bean, s.supplies_ground,
       COALESCE(rg.region_ids, '{}'::integer[]) AS region_ids,
       COALESCE(rg.province_count, 0::bigint) AS province_count,
       array_remove(ARRAY[
         CASE WHEN rg.region_ids IS NULL THEN 'Vùng trồng' END,
         CASE WHEN s.supplier_type = 'LOCAL' AND rg.province_count > 1
              THEN 'NCC tại vùng chỉ khai vùng trồng trong 1 tỉnh, nhiều tỉnh thì chọn loại Trung gian' END,
         CASE WHEN s.supplier_type = 'LOCAL' AND s.province_id IS NOT NULL
                   AND EXISTS (SELECT 1 FROM supplier_regions sr JOIN growing_regions gr ON gr.region_id = sr.region_id
                               WHERE sr.supplier_id = s.supplier_id AND gr.province_id <> s.province_id)
              THEN 'Vùng trồng khác tỉnh với địa chỉ (NCC tại vùng chỉ chọn vùng cùng tỉnh, nếu không thì chọn loại Trung gian)' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_species x WHERE x.supplier_id = s.supplier_id) THEN 'Loài' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_varieties x WHERE x.supplier_id = s.supplier_id) THEN 'Giống' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_processes x WHERE x.supplier_id = s.supplier_id) THEN 'Sơ chế' END,
         CASE WHEN NOT EXISTS (SELECT 1 FROM supplier_roast_levels x WHERE x.supplier_id = s.supplier_id) THEN 'Mức rang' END,
         CASE WHEN NOT s.supplies_whole_bean AND NOT s.supplies_ground THEN 'Dạng hàng nguyên hạt hoặc xay sẵn' END,
         CASE WHEN s.supplies_ground AND NOT EXISTS (SELECT 1 FROM supplier_grind_sizes x JOIN grind_sizes g ON g.grind_size_id = x.grind_size_id
                                                     WHERE x.supplier_id = s.supplier_id AND NOT g.is_whole_bean) THEN 'Cỡ xay' END
       ], NULL) AS missing
FROM suppliers s
LEFT JOIN (SELECT sr.supplier_id, array_agg(sr.region_id ORDER BY sr.region_id) AS region_ids,
                  count(DISTINCT gr.province_id) AS province_count
           FROM supplier_regions sr JOIN growing_regions gr ON gr.region_id = sr.region_id
           GROUP BY sr.supplier_id) rg ON rg.supplier_id = s.supplier_id;
