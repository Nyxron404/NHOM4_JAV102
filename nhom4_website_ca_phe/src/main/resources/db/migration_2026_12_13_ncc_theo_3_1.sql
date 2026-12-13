-- 13/12 Làm lại NCC theo rà soát 3.1 (patch 49). Chạy lại được.
-- 1. NCC "dùng được" = đang hợp tác + đủ thông tin. Đúng vùng hay không chỉ để gợi ý / cảnh báo, không chặn.
-- 2. Gắn NCC khác vùng vào sản phẩm: cho phép (trang sản phẩm ẩn sau nút Hiện tất cả, có cảnh báo).
-- 3. Phiếu nhập: biến thể của sản phẩm chưa có NCC của phiếu -> cảnh báo ở trang nhập hàng, DB không chặn nữa.

CREATE OR REPLACE FUNCTION public.fn_supplier_usable(p_supplier_id integer, p_product_id integer)
 RETURNS boolean LANGUAGE sql STABLE
AS $function$
  SELECT EXISTS (SELECT 1 FROM suppliers WHERE supplier_id = p_supplier_id AND status = 'ACTIVE')
     AND fn_supplier_complete(p_supplier_id)
$function$;
COMMENT ON FUNCTION public.fn_supplier_usable(integer, integer) IS
  '13/12 rà soát 3.1: NCC đang hợp tác + đủ thông tin. Khác vùng vẫn dùng được (xem fn_supplier_fits_product để cảnh báo).';

CREATE OR REPLACE FUNCTION public.trg_product_supplier_check()
 RETURNS trigger LANGUAGE plpgsql
AS $function$
DECLARE st record;
BEGIN
  SELECT * INTO st FROM v_supplier_status WHERE supplier_id = NEW.supplier_id;
  IF st.supplier_id IS NULL THEN RAISE EXCEPTION 'Không tìm thấy nhà cung cấp' USING ERRCODE = 'P0001'; END IF;
  IF st.status <> 'ACTIVE' THEN
    RAISE EXCEPTION 'NCC % đã ngừng hợp tác', st.supplier_name USING ERRCODE = 'P0001';
  END IF;
  IF cardinality(st.missing) > 0 THEN
    RAISE EXCEPTION 'NCC % chưa đủ thông tin: %. Cập nhật ở trang Nhà cung cấp rồi thêm lại.',
      st.supplier_name, array_to_string(st.missing, ', ') USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;   -- khác vùng: cho phép, giao diện cảnh báo
END $function$;

-- Không chặn nữa; giữ trigger cho khỏi phải DROP (hộp xác nhận Supabase), hàm không làm gì.
CREATE OR REPLACE FUNCTION public.trg_purchase_line_supplier()
 RETURNS trigger LANGUAGE plpgsql
AS $function$
BEGIN
  RETURN NEW;   -- 13/12 rà soát 3.1: trang nhập hàng cảnh báo + nút "Thêm NCC này vào sản phẩm"
END $function$;

-- 4. Gợi ý theo 3.1 chỉ xét VÙNG đã khai ở Thông tin cung cấp (loài không còn tính vào "đúng vùng").
CREATE OR REPLACE FUNCTION public.fn_supplier_fits_product(p_supplier_id integer, p_product_id integer)
 RETURNS boolean LANGUAGE sql STABLE
AS $function$
  SELECT CASE WHEN p.product_type = 'BLEND' THEN
           EXISTS (SELECT 1 FROM product_blend_components b JOIN supplier_regions sr ON sr.region_id = b.region_id
                   WHERE b.product_id = p.product_id AND sr.supplier_id = p_supplier_id)
         ELSE
           p.region_id IS NOT NULL
           AND EXISTS (SELECT 1 FROM supplier_regions sr WHERE sr.supplier_id = p_supplier_id AND sr.region_id = p.region_id)
         END
  FROM products p WHERE p.product_id = p_product_id
$function$;
