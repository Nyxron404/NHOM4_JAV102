-- 13/12 (patch 50) Gán tỉnh / phường-xã cho 10 NCC đang có. Chạy trong Supabase SQL Editor (1 lần, chạy lại cũng được).
-- Trigger supplier_defaults tự ghép lại cột address = "số nhà / khu vực, phường/xã, tỉnh/thành".
-- Gia Nghĩa nay chia thành 3 phường (Bắc / Nam / Đông Gia Nghĩa) nên chưa gán phường: chọn lại ở trang NCC.
-- Cầu Đất nay thuộc Phường Xuân Trường - Đà Lạt; giữ chữ "Cầu Đất" ở ô số nhà / đường.
UPDATE suppliers s SET province_id = v.pid, ward_code = v.ward, street_address = v.street
FROM (VALUES
  (1, 1, '24805', 'Cầu Đất'),   -- HTX Cầu Đất: Phường Xuân Trường - Đà Lạt, Lâm Đồng
  (2, 2, '24133', NULL),        -- Phường Buôn Ma Thuột, Đắk Lắk
  (3, 3, '23941', NULL),        -- Xã Chư Sê, Gia Lai
  (4, 4, '23500', NULL),        -- Xã Đăk Hà, Quảng Ngãi (Kon Tum cũ)
  (5, 5, '04105', NULL),        -- Xã Mai Sơn, Sơn La
  (6, 6, '19429', NULL),        -- Xã Khe Sanh, Quảng Trị
  (7, 7, '03256', NULL),        -- Xã Mường Ảng, Điện Biên
  (8, 1, NULL, 'Gia Nghĩa'),    -- Lâm Đồng (Đắk Nông cũ), chọn phường sau
  (9, 10, '25396', NULL),       -- Xã Bù Đăng, Đồng Nai (Bình Phước cũ)
  (10, 10, '26206', NULL)       -- Xã Định Quán, Đồng Nai
) AS v(id, pid, ward, street)
WHERE s.supplier_id = v.id;

SELECT supplier_id, supplier_code, supplier_name, address FROM suppliers ORDER BY supplier_id;
