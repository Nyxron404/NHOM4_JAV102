-- Dọn ảnh minh hoạ Unsplash sau khi đã tải ảnh thật lên Cloudinary.
-- 1) Xoá ảnh Unsplash ở sản phẩm nào đã có ảnh thật
DELETE FROM variant_images i
WHERE i.public_id LIKE 'unsplash/%'
  AND EXISTS (SELECT 1 FROM variant_images j
              WHERE j.variant_id = i.variant_id AND j.public_id NOT LIKE 'unsplash/%');
-- 2) Đánh lại thứ tự 0,1,2... để ảnh thật đầu tiên thành ảnh bìa
UPDATE variant_images SET sort_order = sort_order + 100;
UPDATE variant_images v SET sort_order = r.rn
FROM (SELECT image_id, row_number() OVER (PARTITION BY variant_id ORDER BY sort_order) - 1 AS rn
      FROM variant_images) r
WHERE v.image_id = r.image_id;
-- 3) Xem kết quả
SELECT pv.variant_name, vi.sort_order, vi.public_id
FROM variant_images vi JOIN product_variants pv USING (variant_id) ORDER BY 1, 2;
