-- 13/12 (patch 50) Danh mục NCC: mã NCC tự sinh + địa chỉ chọn Tỉnh/thành -> Phường/xã, nhập tay số nhà / đường.
-- Dữ liệu phường/xã: 3.321 đơn vị cấp xã theo Quyết định 19/2025/QĐ-TTg (mã số đơn vị hành chính, hiệu lực 01/07/2025),
-- cập nhật tới NQ 388/NQ-UBTVQH16 (20/09/2026). Nguồn: github.com/ThangLeQuoc/vietnamese-provinces-database v5.2.0.
-- Chạy lại được (IF NOT EXISTS / ON CONFLICT / CREATE OR REPLACE).

-- 1. Bảng phường / xã / đặc khu (dữ liệu cứng, chỉ đọc)
CREATE TABLE IF NOT EXISTS wards (
  ward_code    varchar(5)   PRIMARY KEY,                 -- mã đơn vị hành chính cấp xã (QĐ 19/2025/QĐ-TTg)
  province_id  integer      NOT NULL REFERENCES provinces(province_id),
  ward_name    varchar(120) NOT NULL,                    -- tên đầy đủ: "Phường Ba Đình", "Xã Chư Sê", "Đặc khu Phú Quốc"
  ward_type    varchar(10)  NOT NULL CHECK (ward_type IN ('PHUONG', 'XA', 'DAC_KHU'))
);
CREATE INDEX IF NOT EXISTS ix_wards_province ON wards(province_id, ward_name);
COMMENT ON TABLE wards IS '13/12 3.321 phường/xã/đặc khu sau sắp xếp 01/07/2025 (QĐ 19/2025/QĐ-TTg, cập nhật NQ 388/NQ-UBTVQH16).';

-- 2. Cột địa chỉ có cấu trúc của NCC; cột address giữ làm địa chỉ đầy đủ (trigger tự ghép) cho các trang khác đọc
ALTER TABLE suppliers ADD COLUMN IF NOT EXISTS province_id integer REFERENCES provinces(province_id);
ALTER TABLE suppliers ADD COLUMN IF NOT EXISTS ward_code varchar(5) REFERENCES wards(ward_code);
ALTER TABLE suppliers ADD COLUMN IF NOT EXISTS street_address varchar(200);
COMMENT ON COLUMN suppliers.street_address IS 'Số nhà, tên đường, thôn / ấp (nhập tay)';
COMMENT ON COLUMN suppliers.address IS 'Địa chỉ đầy đủ. Có chọn tỉnh thì trigger supplier_defaults tự ghép: số nhà, phường/xã, tỉnh/thành';

-- 3. Mã NCC tự sinh NCC-001, NCC-002... + ghép địa chỉ + kiểm phường thuộc tỉnh
CREATE OR REPLACE FUNCTION trg_supplier_defaults() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE wprov int; wname text; pname text; n int := 0; code text;
BEGIN
  IF TG_OP = 'INSERT' AND (NEW.supplier_code IS NULL OR btrim(NEW.supplier_code) = '') THEN
    code := 'NCC-' || lpad(NEW.supplier_id::text, 3, '0');
    WHILE EXISTS (SELECT 1 FROM suppliers WHERE supplier_code = code) LOOP
      n := n + 1; code := 'NCC-' || lpad(NEW.supplier_id::text, 3, '0') || '-' || n;
    END LOOP;
    NEW.supplier_code := code;
  ELSIF TG_OP = 'UPDATE' AND (NEW.supplier_code IS NULL OR btrim(NEW.supplier_code) = '') THEN
    NEW.supplier_code := OLD.supplier_code;   -- form không gửi mã -> giữ mã cũ
  END IF;

  IF NEW.ward_code IS NOT NULL THEN
    SELECT province_id, ward_name INTO wprov, wname FROM wards WHERE ward_code = NEW.ward_code;
    IF NEW.province_id IS NULL THEN NEW.province_id := wprov; END IF;
    IF wprov <> NEW.province_id THEN
      RAISE EXCEPTION '% không thuộc tỉnh/thành đã chọn', wname USING ERRCODE = 'P0001';
    END IF;
  END IF;
  NEW.street_address := NULLIF(btrim(NEW.street_address), '');
  IF NEW.province_id IS NOT NULL THEN
    SELECT province_name INTO pname FROM provinces WHERE province_id = NEW.province_id;
    NEW.address := concat_ws(', ', NEW.street_address, wname, pname);
  END IF;
  RETURN NEW;
END $$;

CREATE OR REPLACE TRIGGER supplier_defaults BEFORE INSERT OR UPDATE ON suppliers
  FOR EACH ROW EXECUTE FUNCTION trg_supplier_defaults();

-- 4. Dữ liệu phường / xã
-- 3.321 dòng: mã | tỉnh (province_id của hệ thống) | P phường, X xã, D đặc khu | tên
INSERT INTO wards (ward_code, province_id, ward_name, ward_type)
SELECT split_part(l, '|', 1), split_part(l, '|', 2)::int,
       CASE split_part(l, '|', 3) WHEN 'P' THEN 'Phường ' WHEN 'D' THEN 'Đặc khu ' ELSE 'Xã ' END || split_part(l, '|', 4),
       CASE split_part(l, '|', 3) WHEN 'P' THEN 'PHUONG' WHEN 'D' THEN 'DAC_KHU' ELSE 'XA' END
FROM string_to_table($w$00004|8|P|Ba Đình
00008|8|P|Ngọc Hà
00025|8|P|Giảng Võ
00070|8|P|Hoàn Kiếm
00082|8|P|Cửa Nam
00091|8|P|Phú Thượng
00097|8|P|Hồng Hà
00103|8|P|Tây Hồ
00118|8|P|Bồ Đề
00127|8|P|Việt Hưng
00136|8|P|Phúc Lợi
00145|8|P|Long Biên
00160|8|P|Nghĩa Đô
00166|8|P|Cầu Giấy
00175|8|P|Yên Hoà
00190|8|P|Ô Chợ Dừa
00199|8|P|Láng
00226|8|P|Văn Miếu - Quốc Tử Giám
00229|8|P|Kim Liên
00235|8|P|Đống Đa
00256|8|P|Hai Bà Trưng
00283|8|P|Vĩnh Tuy
00292|8|P|Bạch Mai
00301|8|P|Vĩnh Hưng
00316|8|P|Định Công
00322|8|P|Tương Mai
00328|8|P|Lĩnh Nam
00331|8|P|Hoàng Mai
00337|8|P|Hoàng Liệt
00340|8|P|Yên Sở
00352|8|P|Phương Liệt
00364|8|P|Khương Đình
00367|8|P|Thanh Xuân
00376|8|X|Sóc Sơn
00382|8|X|Kim Anh
00385|8|X|Trung Giã
00430|8|X|Đa Phúc
00433|8|X|Nội Bài
00454|8|X|Đông Anh
00466|8|X|Phúc Thịnh
00475|8|X|Thư Lâm
00493|8|X|Thiên Lộc
00508|8|X|Vĩnh Thanh
00541|8|X|Phù Đổng
00562|8|X|Thuận An
00565|8|X|Gia Lâm
00577|8|X|Bát Tràng
00592|8|P|Từ Liêm
00598|8|P|Thượng Cát
00602|8|P|Đông Ngạc
00611|8|P|Xuân Đỉnh
00613|8|P|Tây Tựu
00619|8|P|Phú Diễn
00622|8|P|Xuân Phương
00634|8|P|Tây Mỗ
00637|8|P|Đại Mỗ
00640|8|X|Thanh Trì
00643|8|P|Thanh Liệt
00664|8|X|Đại Thanh
00679|8|X|Ngọc Hồi
00685|8|X|Nam Phù
04930|8|X|Yên Xuân
08974|8|X|Quang Minh
08980|8|X|Yên Lãng
08995|8|X|Tiến Thắng
09022|8|X|Mê Linh
09552|8|P|Kiến Hưng
09556|8|P|Hà Đông
09562|8|P|Yên Nghĩa
09568|8|P|Phú Lương
09574|8|P|Sơn Tây
09604|8|P|Tùng Thiện
09616|8|X|Đoài Phương
09619|8|X|Quảng Oai
09634|8|X|Cổ Đô
09661|8|X|Minh Châu
09664|8|X|Vật Lại
09676|8|X|Bất Bạt
09694|8|X|Suối Hai
09700|8|X|Ba Vì
09706|8|X|Yên Bài
09715|8|X|Phúc Thọ
09739|8|X|Phúc Lộc
09772|8|X|Hát Môn
09784|8|X|Đan Phượng
09787|8|X|Liên Minh
09817|8|X|Ô Diên
09832|8|X|Hoài Đức
09856|8|X|Dương Hoà
09871|8|X|Sơn Đồng
09877|8|X|An Khánh
09886|8|P|Dương Nội
09895|8|X|Quốc Oai
09910|8|X|Kiều Phú
09931|8|X|Hưng Đạo
09952|8|X|Phú Cát
09955|8|X|Thạch Thất
09982|8|X|Hạ Bằng
09988|8|X|Hoà Lạc
10003|8|X|Tây Phương
10015|8|P|Chương Mỹ
10030|8|X|Phú Nghĩa
10045|8|X|Xuân Mai
10072|8|X|Quảng Bị
10081|8|X|Trần Phú
10096|8|X|Hoà Phú
10114|8|X|Thanh Oai
10126|8|X|Bình Minh
10144|8|X|Tam Hưng
10180|8|X|Dân Hoà
10183|8|X|Thường Tín
10210|8|X|Hồng Vân
10231|8|X|Thượng Phúc
10237|8|X|Chương Dương
10273|8|X|Phú Xuyên
10279|8|X|Phượng Dực
10330|8|X|Chuyên Mỹ
10342|8|X|Đại Xuyên
10354|8|X|Vân Đình
10369|8|X|Ứng Thiên
10402|8|X|Ứng Hoà
10417|8|X|Hoà Xá
10441|8|X|Mỹ Đức
10459|8|X|Phúc Sơn
10465|8|X|Hồng Sơn
10489|8|X|Hương Sơn
01273|25|P|Thục Phán
01279|25|P|Nùng Trí Cao
01288|25|P|Tân Giang
01290|25|X|Bảo Lâm
01294|25|X|Lý Bôn
01297|25|X|Nam Quang
01304|25|X|Quảng Lâm
01318|25|X|Yên Thổ
01321|25|X|Bảo Lạc
01324|25|X|Cốc Pàng
01327|25|X|Cô Ba
01336|25|X|Khánh Xuân
01339|25|X|Xuân Trường
01351|25|X|Hưng Đạo
01354|25|X|Huy Giáp
01360|25|X|Sơn Lộ
01363|25|X|Thông Nông
01366|25|X|Cần Yên
01387|25|X|Thanh Long
01392|25|X|Trường Hà
01393|25|X|Lũng Nặm
01414|25|X|Tổng Cọt
01438|25|X|Hà Quảng
01447|25|X|Trà Lĩnh
01456|25|X|Quang Hán
01465|25|X|Quang Trung
01477|25|X|Trùng Khánh
01489|25|X|Đình Phong
01501|25|X|Đàm Thuỷ
01525|25|X|Đoài Dương
01537|25|X|Lý Quốc
01552|25|X|Quang Long
01558|25|X|Hạ Lang
01561|25|X|Vinh Quý
01576|25|X|Quảng Uyên
01594|25|X|Độc Lập
01618|25|X|Hạnh Phúc
01636|25|X|Bế Văn Đàn
01648|25|X|Phục Hoà
01654|25|X|Hoà An
01660|25|X|Nam Tuấn
01699|25|X|Nguyễn Huệ
01708|25|X|Bạch Đằng
01726|25|X|Nguyên Bình
01729|25|X|Tĩnh Túc
01738|25|X|Ca Thành
01747|25|X|Minh Tâm
01768|25|X|Phan Thanh
01774|25|X|Tam Kim
01777|25|X|Thành Công
01786|25|X|Đông Khê
01789|25|X|Canh Tân
01792|25|X|Kim Đồng
01795|25|X|Minh Khai
01807|25|X|Thạch An
01822|25|X|Đức Long
00691|14|P|Hà Giang 2
00694|14|P|Hà Giang 1
00700|14|X|Ngọc Đường
00706|14|X|Phú Linh
00715|14|X|Lũng Cú
00721|14|X|Đồng Văn
00733|14|X|Sà Phìn
00745|14|X|Phố Bảng
00763|14|X|Lũng Phìn
00769|14|X|Mèo Vạc
00778|14|X|Sơn Vĩ
00787|14|X|Sủng Máng
00802|14|X|Khâu Vai
00808|14|X|Tát Ngà
00817|14|X|Niêm Sơn
00820|14|X|Yên Minh
00829|14|X|Thắng Mố
00832|14|X|Bạch Đích
00847|14|X|Mậu Duệ
00859|14|X|Ngọc Long
00865|14|X|Đường Thượng
00871|14|X|Du Già
00874|14|X|Quản Bạ
00883|14|X|Cán Tỷ
00889|14|X|Nghĩa Thuận
00892|14|X|Tùng Vài
00901|14|X|Lùng Tám
00913|14|X|Vị Xuyên
00919|14|X|Minh Tân
00922|14|X|Thuận Hoà
00925|14|X|Tùng Bá
00928|14|X|Thanh Thuỷ
00937|14|X|Lao Chải
00952|14|X|Cao Bồ
00958|14|X|Thượng Sơn
00967|14|X|Việt Lâm
00970|14|X|Linh Hồ
00976|14|X|Bạch Ngọc
00982|14|X|Minh Sơn
00985|14|X|Giáp Trung
00991|14|X|Bắc Mê
00994|14|X|Minh Ngọc
01006|14|X|Yên Cường
01012|14|X|Đường Hồng
01021|14|X|Hoàng Su Phì
01024|14|X|Bản Máy
01033|14|X|Thàng Tín
01051|14|X|Tân Tiến
01057|14|X|Pờ Ly Ngài
01075|14|X|Nậm Dịch
01084|14|X|Hồ Thầu
01090|14|X|Thông Nguyên
01096|14|X|Pà Vầy Sủ
01108|14|X|Xín Mần
01117|14|X|Trung Thịnh
01141|14|X|Nấm Dẩn
01144|14|X|Quảng Nguyên
01147|14|X|Khuôn Lùng
01153|14|X|Bắc Quang
01156|14|X|Vĩnh Tuy
01165|14|X|Đồng Tâm
01171|14|X|Tân Quang
01180|14|X|Bằng Hành
01192|14|X|Liên Hiệp
01201|14|X|Hùng An
01216|14|X|Đồng Yên
01225|14|X|Tiên Nguyên
01234|14|X|Yên Thành
01237|14|X|Quang Bình
01243|14|X|Tân Trịnh
01246|14|X|Bằng Lang
01255|14|X|Xuân Giang
01261|14|X|Tiên Yên
02212|14|P|Nông Tiến
02215|14|P|Minh Xuân
02221|14|X|Nà Hang
02239|14|X|Thượng Nông
02245|14|X|Côn Lôn
02248|14|X|Yên Hoa
02260|14|X|Hồng Thái
02266|14|X|Lâm Bình
02269|14|X|Thượng Lâm
02287|14|X|Chiêm Hoá
02296|14|X|Bình An
02302|14|X|Minh Quang
02305|14|X|Trung Hà
02308|14|X|Tân Mỹ
02317|14|X|Yên Lập
02320|14|X|Tân An
02332|14|X|Kiên Đài
02350|14|X|Kim Bình
02353|14|X|Hoà An
02359|14|X|Tri Phú
02365|14|X|Yên Nguyên
02374|14|X|Hàm Yên
02380|14|X|Bạch Xa
02392|14|X|Phù Lưu
02398|14|X|Yên Phú
02404|14|X|Bình Xa
02407|14|X|Thái Sơn
02419|14|X|Thái Hoà
02425|14|X|Hùng Đức
02434|14|X|Lực Hành
02437|14|X|Kiến Thiết
02449|14|X|Xuân Vân
02455|14|X|Hùng Lợi
02458|14|X|Trung Sơn
02470|14|X|Tân Long
02473|14|X|Yên Sơn
02494|14|X|Thái Bình
02509|14|P|Mỹ Lâm
02512|14|P|An Tường
02524|14|P|Bình Thuận
02530|14|X|Nhữ Khê
02536|14|X|Sơn Dương
02545|14|X|Tân Trào
02548|14|X|Bình Ca
02554|14|X|Minh Thanh
02572|14|X|Đông Thọ
02578|14|X|Tân Thanh
02608|14|X|Hồng Sơn
02611|14|X|Phú Lương
02620|14|X|Sơn Thuỷ
02623|14|X|Trường Sinh
03127|7|P|Điện Biên Phủ
03151|7|P|Mường Lay
03158|7|X|Sín Thầu
03160|7|X|Mường Nhé
03162|7|X|Nậm Kè
03163|7|X|Mường Toong
03164|7|X|Quảng Lâm
03166|7|X|Mường Chà
03169|7|X|Nà Hỳ
03172|7|X|Na Sang
03175|7|X|Chà Tở
03176|7|X|Nà Bủng
03181|7|X|Mường Tùng
03193|7|X|Pa Ham
03194|7|X|Nậm Nèn
03199|7|X|Si Pa Phìn
03202|7|X|Mường Pồn
03203|7|X|Na Son
03208|7|X|Xa Dung
03214|7|X|Mường Luân
03217|7|X|Tủa Chùa
03220|7|X|Tủa Thàng
03226|7|X|Sín Chải
03241|7|X|Sính Phình
03244|7|X|Sáng Nhè
03253|7|X|Tuần Giáo
03256|7|X|Mường Ảng
03260|7|X|Pú Nhung
03268|7|X|Mường Mùn
03283|7|X|Chiềng Sinh
03295|7|X|Quài Tở
03301|7|X|Búng Lao
03313|7|X|Mường Lạn
03316|7|X|Nà Tấu
03325|7|X|Mường Phăng
03328|7|X|Thanh Nưa
03334|7|P|Mường Thanh
03349|7|X|Thanh Yên
03352|7|X|Thanh An
03356|7|X|Sam Mứn
03358|7|X|Núa Ngam
03368|7|X|Mường Nhà
03370|7|X|Pu Nhi
03382|7|X|Phình Giàng
03385|7|X|Tìa Dình
03388|24|P|Đoàn Kết
03390|24|X|Bình Lư
03394|24|X|Sin Suối Hồ
03405|24|X|Tả Lèng
03408|24|P|Tân Phong
03424|24|X|Bản Bo
03430|24|X|Khun Há
03433|24|X|Bum Tở
03434|24|X|Nậm Hàng
03439|24|X|Thu Lũm
03442|24|X|Pa Ủ
03445|24|X|Mường Tè
03451|24|X|Mù Cả
03460|24|X|Hua Bum
03463|24|X|Tà Tổng
03466|24|X|Bum Nưa
03472|24|X|Mường Mô
03478|24|X|Sìn Hồ
03487|24|X|Lê Lợi
03503|24|X|Pa Tần
03508|24|X|Hồng Thu
03517|24|X|Nậm Tăm
03529|24|X|Tủa Sín Chải
03532|24|X|Pu Sam Cáp
03538|24|X|Nậm Mạ
03544|24|X|Nậm Cuổi
03549|24|X|Phong Thổ
03562|24|X|Sì Lở Lầu
03571|24|X|Dào San
03583|24|X|Khổng Lào
03595|24|X|Than Uyên
03598|24|X|Tân Uyên
03601|24|X|Mường Khoa
03613|24|X|Nậm Sỏ
03616|24|X|Pắc Ta
03618|24|X|Mường Than
03637|24|X|Mường Kim
03640|24|X|Khoen On
03646|5|P|Tô Hiệu
03664|5|P|Chiềng An
03670|5|P|Chiềng Cơi
03679|5|P|Chiềng Sinh
03688|5|X|Mường Chiên
03694|5|X|Mường Giôn
03703|5|X|Quỳnh Nhai
03712|5|X|Mường Sại
03721|5|X|Thuận Châu
03724|5|X|Bình Thuận
03727|5|X|Mường É
03754|5|X|Chiềng La
03757|5|X|Mường Khiêng
03760|5|X|Mường Bám
03763|5|X|Long Hẹ
03781|5|X|Co Mạ
03784|5|X|Nậm Lầu
03799|5|X|Muổi Nọi
03808|5|X|Mường La
03814|5|X|Chiềng Lao
03820|5|X|Ngọc Chiến
03847|5|X|Mường Bú
03850|5|X|Chiềng Hoa
03856|5|X|Bắc Yên
03862|5|X|Xím Vàng
03868|5|X|Tà Xùa
03871|5|X|Pắc Ngà
03880|5|X|Tạ Khoa
03892|5|X|Chiềng Sại
03901|5|X|Suối Tọ
03907|5|X|Mường Cơi
03910|5|X|Phù Yên
03922|5|X|Gia Phù
03943|5|X|Mường Bang
03958|5|X|Tường Hạ
03961|5|X|Kim Bon
03970|5|X|Tân Phong
03979|5|P|Mộc Sơn
03980|5|P|Mộc Châu
03982|5|P|Thảo Nguyên
03985|5|X|Chiềng Sơn
03997|5|X|Tân Yên
04000|5|X|Đoàn Kết
04006|5|X|Song Khủa
04018|5|X|Tô Múa
04033|5|P|Vân Sơn
04045|5|X|Lóng Sập
04048|5|X|Vân Hồ
04057|5|X|Xuân Nha
04075|5|X|Yên Châu
04078|5|X|Chiềng Hặc
04087|5|X|Yên Sơn
04096|5|X|Lóng Phiêng
04099|5|X|Phiêng Khoài
04105|5|X|Mai Sơn
04108|5|X|Chiềng Sung
04117|5|X|Mường Chanh
04123|5|X|Chiềng Mung
04132|5|X|Chiềng Mai
04136|5|X|Tà Hộc
04144|5|X|Phiêng Cằm
04159|5|X|Phiêng Pằn
04168|5|X|Sông Mã
04171|5|X|Bó Sinh
04183|5|X|Mường Lầm
04186|5|X|Nậm Ty
04195|5|X|Chiềng Sơ
04204|5|X|Chiềng Khoong
04210|5|X|Huổi Một
04219|5|X|Mường Hung
04222|5|X|Chiềng Khương
04228|5|X|Púng Bánh
04231|5|X|Sốp Cộp
04240|5|X|Mường Lèo
04246|5|X|Mường Lạn
02647|26|P|Lào Cai
02671|26|P|Cam Đường
02680|26|X|Hợp Thành
02683|26|X|Bát Xát
02686|26|X|A Mú Sung
02695|26|X|Trịnh Tường
02701|26|X|Y Tý
02707|26|X|Dền Sáng
02725|26|X|Bản Xèo
02728|26|X|Mường Hum
02746|26|X|Cốc San
02752|26|X|Pha Long
02761|26|X|Mường Khương
02782|26|X|Cao Sơn
02788|26|X|Bản Lầu
02809|26|X|Si Ma Cai
02824|26|X|Sín Chéng
02839|26|X|Bắc Hà
02842|26|X|Tả Củ Tỷ
02848|26|X|Lùng Phình
02869|26|X|Bản Liền
02890|26|X|Bảo Nhai
02896|26|X|Cốc Lầu
02902|26|X|Phong Hải
02905|26|X|Bảo Thắng
02908|26|X|Tằng Loỏng
02923|26|X|Gia Phú
02926|26|X|Xuân Quang
02947|26|X|Bảo Yên
02953|26|X|Nghĩa Đô
02962|26|X|Xuân Hoà
02968|26|X|Thượng Hà
02989|26|X|Bảo Hà
02998|26|X|Phúc Khánh
03004|26|X|Ngũ Chỉ Sơn
03006|26|P|Sa Pa
03013|26|X|Tả Phìn
03037|26|X|Tả Van
03043|26|X|Mường Bo
03046|26|X|Bản Hồ
03061|26|X|Võ Lao
03076|26|X|Nậm Chày
03082|26|X|Văn Bàn
03085|26|X|Nậm Xé
03091|26|X|Chiềng Ken
03103|26|X|Khánh Yên
03106|26|X|Dương Quỳ
03121|26|X|Minh Lương
04252|26|P|Yên Bái
04273|26|P|Nam Cường
04279|26|P|Văn Phú
04288|26|P|Nghĩa Lộ
04303|26|X|Lục Yên
04309|26|X|Lâm Thượng
04336|26|X|Tân Lĩnh
04342|26|X|Khánh Hoà
04345|26|X|Mường Lai
04363|26|X|Phúc Lợi
04375|26|X|Mậu A
04381|26|X|Lâm Giang
04387|26|X|Châu Quế
04399|26|X|Đông Cuông
04402|26|X|Phong Dụ Hạ
04423|26|X|Phong Dụ Thượng
04429|26|X|Tân Hợp
04441|26|X|Xuân Ái
04450|26|X|Mỏ Vàng
04456|26|X|Mù Cang Chải
04462|26|X|Nậm Có
04465|26|X|Khao Mang
04474|26|X|Lao Chải
04489|26|X|Chế Tạo
04492|26|X|Púng Luông
04498|26|X|Trấn Yên
04531|26|X|Quy Mông
04537|26|X|Lương Thịnh
04543|26|P|Âu Lâu
04564|26|X|Việt Hồng
04576|26|X|Hưng Khánh
04585|26|X|Hạnh Phúc
04603|26|X|Tà Xi Láng
04606|26|X|Trạm Tấu
04609|26|X|Phình Hồ
04630|26|X|Tú Lệ
04636|26|X|Gia Hội
04651|26|X|Sơn Lương
04660|26|X|Liên Sơn
04663|26|P|Trung Tâm
04672|26|X|Văn Chấn
04681|26|P|Cầu Thia
04693|26|X|Cát Thịnh
04699|26|X|Chấn Thịnh
04705|26|X|Thượng Bằng La
04711|26|X|Nghĩa Tâm
04714|26|X|Yên Bình
04717|26|X|Thác Bà
04726|26|X|Cảm Nhân
04744|26|X|Yên Thành
04750|26|X|Bảo Ái
01840|22|P|Đức Xuân
01843|22|P|Bắc Kạn
01849|22|X|Phong Quang
01864|22|X|Bằng Thành
01879|22|X|Cao Minh
01882|22|X|Nghiên Loan
01894|22|X|Phúc Lộc
01906|22|X|Ba Bể
01912|22|X|Chợ Rã
01921|22|X|Thượng Minh
01933|22|X|Đồng Phúc
01936|22|X|Nà Phặc
01942|22|X|Bằng Vân
01954|22|X|Ngân Sơn
01957|22|X|Thượng Quan
01960|22|X|Hiệp Lực
01969|22|X|Phủ Thông
01981|22|X|Vĩnh Thông
02008|22|X|Cẩm Giàng
02014|22|X|Bạch Thông
02020|22|X|Chợ Đồn
02026|22|X|Nam Cường
02038|22|X|Quảng Bạch
02044|22|X|Yên Thịnh
02071|22|X|Nghĩa Tá
02083|22|X|Yên Phong
02086|22|X|Chợ Mới
02101|22|X|Thanh Mai
02104|22|X|Tân Kỳ
02107|22|X|Thanh Thịnh
02116|22|X|Yên Bình
02143|22|X|Văn Lang
02152|22|X|Cường Lợi
02155|22|X|Na Rì
02176|22|X|Trần Phú
02185|22|X|Côn Minh
02191|22|X|Xuân Dương
05443|22|P|Phan Đình Phùng
05455|22|P|Quyết Thắng
05467|22|P|Gia Sàng
05482|22|P|Quan Triều
05488|22|X|Đại Phúc
05500|22|P|Tích Lương
05503|22|X|Tân Cương
05518|22|P|Sông Công
05528|22|P|Bách Quang
05533|22|P|Bá Xuyên
05542|22|X|Lam Vỹ
05551|22|X|Kim Phượng
05563|22|X|Phượng Tiến
05569|22|X|Định Hoá
05581|22|X|Trung Hội
05587|22|X|Bình Yên
05602|22|X|Phú Đình
05605|22|X|Bình Thành
05611|22|X|Phú Lương
05620|22|X|Yên Trạch
05632|22|X|Hợp Thành
05641|22|X|Vô Tranh
05662|22|X|Trại Cau
05665|22|X|Văn Lăng
05674|22|X|Quang Sơn
05680|22|X|Văn Hán
05692|22|X|Đồng Hỷ
05707|22|X|Nam Hoà
05710|22|P|Linh Sơn
05716|22|X|Võ Nhai
05719|22|X|Sảng Mộc
05722|22|X|Nghinh Tường
05725|22|X|Thần Sa
05740|22|X|La Hiên
05746|22|X|Tràng Xá
05755|22|X|Dân Tiến
05773|22|X|Phú Xuyên
05776|22|X|Đức Lương
05788|22|X|Phú Lạc
05800|22|X|Phú Thịnh
05809|22|X|An Khánh
05818|22|X|La Bằng
05830|22|X|Đại Từ
05845|22|X|Vạn Phú
05851|22|X|Quân Chu
05857|22|P|Phúc Thuận
05860|22|P|Phổ Yên
05881|22|X|Thành Công
05890|22|P|Vạn Xuân
05899|22|P|Trung Thành
05908|22|X|Phú Bình
05917|22|X|Tân Khánh
05923|22|X|Tân Thành
05941|22|X|Điềm Thuỵ
05953|22|X|Kha Sơn
05977|32|P|Đông Kinh
05983|32|P|Lương Văn Tri
05986|32|P|Tam Thanh
06001|32|X|Đoàn Kết
06004|32|X|Quốc Khánh
06019|32|X|Tân Tiến
06037|32|X|Kháng Chiến
06040|32|X|Thất Khê
06046|32|X|Tràng Định
06058|32|X|Quốc Việt
06073|32|X|Hoa Thám
06076|32|X|Quý Hoà
06079|32|X|Hồng Phong
06085|32|X|Thiện Hoà
06091|32|X|Thiện Thuật
06103|32|X|Thiện Long
06112|32|X|Bình Gia
06115|32|X|Tân Văn
06124|32|X|Na Sầm
06148|32|X|Thuỵ Hùng
06151|32|X|Hội Hoan
06154|32|X|Văn Lãng
06172|32|X|Hoàng Văn Thụ
06184|32|X|Đồng Đăng
06187|32|P|Kỳ Lừa
06196|32|X|Ba Sơn
06211|32|X|Cao Lộc
06220|32|X|Công Sơn
06253|32|X|Văn Quan
06280|32|X|Điềm He
06286|32|X|Khánh Khê
06298|32|X|Yên Phúc
06313|32|X|Tri Lễ
06316|32|X|Tân Đoàn
06325|32|X|Bắc Sơn
06337|32|X|Tân Tri
06349|32|X|Hưng Vũ
06364|32|X|Vũ Lễ
06367|32|X|Vũ Lăng
06376|32|X|Nhất Hoà
06385|32|X|Hữu Lũng
06391|32|X|Yên Bình
06400|32|X|Hữu Liên
06415|32|X|Vân Nham
06427|32|X|Cai Kinh
06436|32|X|Thiện Tân
06445|32|X|Tân Thành
06457|32|X|Tuấn Sơn
06463|32|X|Chi Lăng
06475|32|X|Bằng Mạc
06481|32|X|Chiến Thắng
06496|32|X|Nhân Lý
06505|32|X|Vạn Linh
06517|32|X|Quan Sơn
06526|32|X|Na Dương
06529|32|X|Lộc Bình
06541|32|X|Mẫu Sơn
06565|32|X|Khuất Xá
06577|32|X|Thống Nhất
06601|32|X|Lợi Bác
06607|32|X|Xuân Dương
06613|32|X|Đình Lập
06616|32|X|Thái Bình
06625|32|X|Kiên Mộc
06637|32|X|Châu Sơn
06652|21|P|Hà Tu
06658|21|P|Cao Xanh
06661|21|P|Việt Hưng
06673|21|P|Bãi Cháy
06676|21|P|Hà Lầm
06685|21|P|Hồng Gai
06688|21|P|Hạ Long
06706|21|P|Tuần Châu
06709|21|P|Móng Cái 2
06712|21|P|Móng Cái 1
06724|21|X|Hải Sơn
06733|21|X|Hải Ninh
06736|21|P|Móng Cái 3
06757|21|X|Vĩnh Thực
06760|21|P|Mông Dương
06778|21|P|Quang Hanh
06781|21|P|Cửa Ông
06793|21|P|Cẩm Phả
06799|21|X|Hải Hoà
06811|21|P|Uông Bí
06820|21|P|Vàng Danh
06832|21|P|Yên Tử
06838|21|X|Bình Liêu
06841|21|X|Hoành Mô
06856|21|X|Lục Hồn
06862|21|X|Tiên Yên
06874|21|X|Điền Xá
06877|21|X|Đông Ngũ
06886|21|X|Hải Lạng
06895|21|X|Đầm Hà
06913|21|X|Quảng Tân
06922|21|X|Quảng Hà
06931|21|X|Quảng Đức
06946|21|X|Đường Hoa
06967|21|X|Cái Chiên
06970|21|X|Ba Chẽ
06979|21|X|Kỳ Thượng
06985|21|X|Lương Minh
06994|21|D|Vân Đồn
07030|21|P|Hoành Bồ
07054|21|X|Quảng La
07060|21|X|Thống Nhất
07069|21|P|Mạo Khê
07081|21|P|Bình Khê
07090|21|P|An Sinh
07093|21|P|Đông Triều
07114|21|P|Hoàng Quế
07132|21|P|Quảng Yên
07135|21|P|Đông Mai
07147|21|P|Hiệp Hoà
07168|21|P|Hà An
07180|21|P|Liên Hoà
07183|21|P|Phong Cốc
07192|21|D|Cô Tô
07210|12|P|Bắc Giang
07228|12|P|Đa Mai
07246|12|X|Xuân Lương
07264|12|X|Tam Tiến
07282|12|X|Đồng Kỳ
07288|12|X|Yên Thế
07294|12|P|Bố Hạ
07306|12|X|Nhã Nam
07330|12|X|Phúc Hoà
07333|12|X|Quang Trung
07339|12|X|Tân Yên
07351|12|X|Ngọc Thiện
07375|12|P|Lạng Giang
07381|12|X|Tiên Lục
07399|12|P|Kép
07420|12|X|Mỹ Thái
07432|12|X|Tân Dĩnh
07444|12|P|Lục Nam
07450|12|X|Đông Phú
07462|12|X|Bảo Đài
07486|12|X|Nghĩa Phương
07489|12|X|Trường Sơn
07492|12|X|Lục Sơn
07498|12|X|Bắc Lũng
07519|12|X|Cẩm Lý
07525|12|P|Chũ
07531|12|X|Tân Sơn
07534|12|X|Sa Lý
07537|12|X|Biên Sơn
07543|12|X|Sơn Hải
07552|12|X|Kiên Lao
07573|12|X|Biển Động
07582|12|X|Lục Ngạn
07594|12|X|Đèo Gia
07603|12|X|Nam Dương
07612|12|P|Phượng Sơn
07615|12|X|Sơn Động
07616|12|X|Tây Yên Tử
07621|12|X|Vân Sơn
07627|12|X|Đại Sơn
07642|12|X|Yên Định
07654|12|X|An Lạc
07663|12|X|Tuấn Đạo
07672|12|X|Dương Hưu
07681|12|P|Yên Dũng
07682|12|P|Tân An
07696|12|P|Tiền Phong
07699|12|P|Tân Tiến
07735|12|X|Đồng Việt
07738|12|P|Cảnh Thuỵ
07774|12|P|Tự Lạn
07777|12|P|Việt Yên
07795|12|P|Nếnh
07798|12|P|Vân Hà
07822|12|X|Hoàng Vân
07840|12|P|Hiệp Hoà
07864|12|X|Hợp Thịnh
07870|12|X|Xuân Cẩm
09169|12|P|Vũ Ninh
09187|12|P|Kinh Bắc
09190|12|P|Võ Cường
09193|12|P|Yên Phong
09202|12|X|Tam Giang
09205|12|X|Yên Trung
09208|12|X|Tam Đa
09238|12|X|Văn Môn
09247|12|P|Quế Võ
09253|12|P|Nhân Hoà
09265|12|P|Phương Liễu
09286|12|P|Nam Sơn
09292|12|P|Phù Lãng
09295|12|P|Bồng Lai
09301|12|P|Đào Viên
09313|12|P|Chi Lăng
09319|12|P|Tiên Du
09325|12|P|Hạp Lĩnh
09334|12|X|Liên Bão
09340|12|X|Đại Đồng
09343|12|X|Tân Chi
09349|12|X|Phật Tích
09367|12|P|Từ Sơn
09370|12|P|Tam Sơn
09379|12|P|Phù Khê
09385|12|P|Đồng Nguyên
09400|12|P|Thuận Thành
09409|12|P|Mão Điền
09427|12|P|Trí Quả
09430|12|P|Trạm Lộ
09433|12|P|Song Liễu
09445|12|P|Ninh Xá
09454|12|P|Gia Bình
09466|12|X|Cao Đức
09469|12|X|Đại Lai
09475|12|P|Nhân Thắng
09487|12|X|Đông Cứu
09496|12|P|Lương Tài
09499|12|X|Trung Kênh
09523|12|X|Trung Chính
09529|12|X|Lâm Thao
04792|19|P|Tân Hoà
04795|19|P|Hoà Bình
04828|19|P|Thống Nhất
04831|19|X|Đà Bắc
04846|19|X|Đức Nhàn
04849|19|X|Tân Pheo
04873|19|X|Quy Đức
04876|19|X|Cao Sơn
04891|19|X|Tiền Phong
04894|19|P|Kỳ Sơn
04897|19|X|Thịnh Minh
04924|19|X|Lương Sơn
04960|19|X|Liên Sơn
04978|19|X|Kim Bôi
04990|19|X|Nật Sơn
05014|19|X|Mường Động
05047|19|X|Cao Dương
05068|19|X|Hợp Kim
05086|19|X|Dũng Tiến
05089|19|X|Cao Phong
05092|19|X|Thung Nai
05116|19|X|Mường Thàng
05128|19|X|Tân Lạc
05134|19|X|Mường Hoa
05152|19|X|Vân Sơn
05158|19|X|Mường Bi
05191|19|X|Toàn Thắng
05200|19|X|Mai Châu
05206|19|X|Tân Mai
05212|19|X|Pà Cò
05245|19|X|Bao La
05251|19|X|Mai Hạ
05266|19|X|Lạc Sơn
05287|19|X|Mường Vang
05290|19|X|Nhân Nghĩa
05293|19|X|Thượng Cốc
05305|19|X|Yên Phú
05323|19|X|Quyết Thắng
05329|19|X|Ngọc Sơn
05347|19|X|Đại Đồng
05353|19|X|Yên Thuỷ
05362|19|X|Lạc Lương
05386|19|X|Yên Trị
05392|19|X|Lạc Thuỷ
05395|19|X|An Nghĩa
05425|19|X|An Bình
07894|19|P|Nông Trang
07900|19|P|Việt Trì
07909|19|P|Thanh Miếu
07918|19|P|Vân Phú
07942|19|P|Phú Thọ
07948|19|P|Âu Cơ
07954|19|P|Phong Châu
07969|19|X|Đoan Hùng
07996|19|X|Bằng Luân
07999|19|X|Chí Đám
08023|19|X|Tây Cốc
08038|19|X|Chân Mộng
08053|19|X|Hạ Hoà
08071|19|X|Đan Thượng
08110|19|X|Hiền Lương
08113|19|X|Yên Kỳ
08134|19|X|Văn Lang
08143|19|X|Vĩnh Chân
08152|19|X|Thanh Ba
08173|19|X|Quảng Yên
08203|19|X|Hoàng Cương
08209|19|X|Đông Thành
08218|19|X|Chí Tiên
08227|19|X|Liên Minh
08230|19|X|Phù Ninh
08236|19|X|Phú Mỹ
08245|19|X|Trạm Thản
08254|19|X|Dân Chủ
08275|19|X|Bình Phú
08290|19|X|Yên Lập
08296|19|X|Sơn Lương
08305|19|X|Xuân Viên
08311|19|X|Trung Sơn
08323|19|X|Thượng Long
08338|19|X|Minh Hoà
08341|19|X|Cẩm Khê
08344|19|X|Tiên Lương
08377|19|X|Vân Bán
08398|19|X|Phú Khê
08416|19|X|Hùng Việt
08431|19|X|Đồng Lương
08434|19|X|Tam Nông
08443|19|X|Hiền Quan
08467|19|X|Vạn Xuân
08479|19|X|Thọ Văn
08494|19|X|Lâm Thao
08500|19|X|Xuân Lũng
08515|19|X|Hy Cương
08521|19|X|Phùng Nguyên
08527|19|X|Bản Nguyên
08542|19|X|Thanh Sơn
08545|19|X|Thu Cúc
08560|19|X|Lai Đồng
08566|19|X|Tân Sơn
08584|19|X|Võ Miếu
08590|19|X|Xuân Đài
08593|19|X|Minh Đài
08611|19|X|Văn Miếu
08614|19|X|Cự Đồng
08620|19|X|Long Cốc
08632|19|X|Hương Cần
08635|19|X|Khả Cửu
08656|19|X|Yên Sơn
08662|19|X|Đào Xá
08674|19|X|Thanh Thuỷ
08686|19|X|Tu Vũ
08707|19|P|Vĩnh Yên
08716|19|P|Vĩnh Phúc
08740|19|P|Phúc Yên
08746|19|P|Xuân Hoà
08761|19|X|Lập Thạch
08770|19|X|Hợp Lý
08773|19|X|Yên Lãng
08782|19|X|Hải Lựu
08788|19|X|Thái Hoà
08812|19|X|Liên Hoà
08824|19|X|Tam Sơn
08842|19|X|Tiên Lữ
08848|19|X|Sông Lô
08866|19|X|Sơn Đông
08869|19|X|Tam Dương
08872|19|X|Tam Dương Bắc
08896|19|X|Hoàng An
08905|19|X|Hội Thịnh
08911|19|X|Tam Đảo
08914|19|X|Đạo Trù
08923|19|X|Đại Đình
08935|19|X|Bình Nguyên
08944|19|X|Bình Tuyền
08950|19|X|Bình Xuyên
08971|19|X|Xuân Lãng
09025|19|X|Yên Lạc
09040|19|X|Tề Lỗ
09043|19|X|Tam Hồng
09052|19|X|Nguyệt Đức
09064|19|X|Liên Châu
09076|19|X|Vĩnh Tường
09079|19|X|Vĩnh An
09100|19|X|Vĩnh Hưng
09106|19|X|Vĩnh Thành
09112|19|X|Thổ Tang
09154|19|X|Vĩnh Phú
10507|28|P|Thành Đông
10525|28|P|Hải Dương
10532|28|P|Lê Thanh Nghị
10537|28|P|Tân Hưng
10543|28|P|Việt Hoà
10546|28|P|Chí Linh
10549|28|P|Chu Văn An
10552|28|P|Nguyễn Trãi
10570|28|P|Trần Hưng Đạo
10573|28|P|Trần Nhân Tông
10603|28|P|Lê Đại Hành
10606|28|X|Nam Sách
10615|28|X|Hợp Tiến
10633|28|X|Trần Phú
10642|28|X|Thái Tân
10645|28|X|An Phú
10660|28|P|Ái Quốc
10675|28|P|Kinh Môn
10678|28|P|Bắc An Phụ
10705|28|X|Nam An Phụ
10714|28|P|Nhị Chiểu
10726|28|P|Phạm Sư Mạnh
10729|28|P|Trần Liễu
10744|28|P|Nguyễn Đại Năng
10750|28|X|Phú Thái
10756|28|X|Lai Khê
10792|28|X|An Thành
10804|28|X|Kim Thành
10813|28|X|Thanh Hà
10816|28|X|Hà Bắc
10837|28|P|Nam Đồng
10843|28|X|Hà Nam
10846|28|X|Hà Tây
10882|28|X|Hà Đông
10888|28|X|Cẩm Giang
10891|28|P|Tứ Minh
10903|28|X|Cẩm Giàng
10909|28|X|Tuệ Tĩnh
10930|28|X|Mao Điền
10945|28|X|Kẻ Sặt
10966|28|X|Bình Giang
10972|28|X|Đường An
10993|28|X|Thượng Hồng
10999|28|X|Gia Lộc
11002|28|P|Thạch Khôi
11020|28|X|Yết Kiêu
11050|28|X|Gia Phúc
11065|28|X|Trường Tân
11074|28|X|Tứ Kỳ
11086|28|X|Đại Sơn
11113|28|X|Tân Kỳ
11131|28|X|Chí Minh
11140|28|X|Lạc Phượng
11146|28|X|Nguyên Giáp
11164|28|X|Vĩnh Lại
11167|28|X|Tân An
11203|28|X|Ninh Giang
11218|28|X|Hồng Châu
11224|28|X|Khúc Thừa Dụ
11239|28|X|Thanh Miện
11242|28|X|Nguyễn Lương Bằng
11254|28|X|Bắc Thanh Miện
11257|28|X|Hải Hưng
11284|28|X|Nam Thanh Miện
11311|28|P|Hồng Bàng
11329|28|P|Ngô Quyền
11359|28|P|Gia Viên
11383|28|P|Lê Chân
11407|28|P|An Biên
11411|28|P|Đông Hải
11413|28|P|Hải An
11443|28|P|Kiến An
11446|28|P|Phù Liễn
11455|28|P|Đồ Sơn
11473|28|P|Bạch Đằng
11488|28|P|Lưu Kiếm
11503|28|X|Việt Khê
11506|28|P|Lê Ích Mộc
11533|28|P|Hoà Bình
11542|28|P|Nam Triệu
11557|28|P|Thiên Hương
11560|28|P|Thuỷ Nguyên
11581|28|P|An Dương
11593|28|P|An Phong
11602|28|P|Hồng An
11617|28|P|An Hải
11629|28|X|An Lão
11635|28|X|An Trường
11647|28|X|An Quang
11668|28|X|An Khánh
11674|28|X|An Hưng
11680|28|X|Kiến Thuỵ
11689|28|P|Hưng Đạo
11692|28|P|Dương Kinh
11713|28|X|Nghi Dương
11725|28|X|Kiến Minh
11728|28|X|Kiến Hưng
11737|28|P|Nam Đồ Sơn
11749|28|X|Kiến Hải
11755|28|X|Tiên Lãng
11761|28|X|Quyết Thắng
11779|28|X|Tân Minh
11791|28|X|Tiên Minh
11806|28|X|Chấn Hưng
11809|28|X|Hùng Thắng
11824|28|X|Vĩnh Bảo
11836|28|X|Vĩnh Thịnh
11842|28|X|Vĩnh Thuận
11848|28|X|Vĩnh Hoà
11875|28|X|Vĩnh Hải
11887|28|X|Vĩnh Am
11911|28|X|Nguyễn Bỉnh Khiêm
11914|28|D|Cát Hải
11948|28|D|Bạch Long Vĩ
11953|17|P|Phố Hiến
11977|17|X|Tân Hưng
11980|17|P|Hồng Châu
11983|17|P|Sơn Nam
11992|17|X|Lạc Đạo
11995|17|X|Đại Đồng
12004|17|X|Như Quỳnh
12019|17|X|Văn Giang
12025|17|X|Phụng Công
12031|17|X|Nghĩa Trụ
12049|17|X|Mễ Sở
12064|17|X|Nguyễn Văn Linh
12070|17|X|Hoàn Long
12073|17|X|Yên Mỹ
12091|17|X|Việt Yên
12103|17|P|Mỹ Hào
12127|17|P|Thượng Hồng
12133|17|P|Đường Hào
12142|17|X|Ân Thi
12148|17|X|Phạm Ngũ Lão
12166|17|X|Xuân Trúc
12184|17|X|Nguyễn Trãi
12196|17|X|Hồng Quang
12205|17|X|Khoái Châu
12223|17|X|Triệu Việt Vương
12238|17|X|Việt Tiến
12247|17|X|Châu Ninh
12271|17|X|Chí Minh
12280|17|X|Lương Bằng
12286|17|X|Nghĩa Dân
12313|17|X|Đức Hợp
12322|17|X|Hiệp Cường
12337|17|X|Hoàng Hoa Thám
12361|17|X|Tiên Hoa
12364|17|X|Tiên Lữ
12391|17|X|Quang Hưng
12406|17|X|Đoàn Đào
12424|17|X|Tiên Tiến
12427|17|X|Tống Trân
12452|17|P|Trần Hưng Đạo
12454|17|P|Trần Lãm
12466|17|P|Vũ Phúc
12472|17|X|Quỳnh Phụ
12499|17|X|A Sào
12511|17|X|Minh Thọ
12517|17|X|Ngọc Lâm
12523|17|X|Phụ Dực
12526|17|X|Đồng Bằng
12532|17|X|Nguyễn Du
12577|17|X|Quỳnh An
12583|17|X|Tân Tiến
12586|17|X|Hưng Hà
12595|17|X|Ngự Thiên
12613|17|X|Long Hưng
12619|17|X|Diên Hà
12631|17|X|Thần Khê
12634|17|X|Tiên La
12676|17|X|Lê Quý Đôn
12685|17|X|Hồng Minh
12688|17|X|Đông Hưng
12694|17|X|Bắc Đông Hưng
12700|17|X|Bắc Tiên Hưng
12736|17|X|Đông Tiên Hưng
12745|17|X|Bắc Đông Quan
12754|17|X|Tiên Hưng
12763|17|X|Nam Tiên Hưng
12775|17|X|Nam Đông Hưng
12793|17|X|Đông Quan
12817|17|P|Trà Lý
12826|17|X|Thái Thuỵ
12850|17|X|Tây Thuỵ Anh
12859|17|X|Bắc Thuỵ Anh
12862|17|X|Đông Thuỵ Anh
12865|17|X|Thuỵ Anh
12904|17|X|Nam Thuỵ Anh
12916|17|X|Bắc Thái Ninh
12919|17|X|Tây Thái Ninh
12922|17|X|Thái Ninh
12943|17|X|Đông Thái Ninh
12961|17|X|Nam Thái Ninh
12970|17|X|Tiền Hải
12988|17|X|Đông Tiền Hải
13003|17|X|Đồng Châu
13021|17|X|Ái Quốc
13039|17|X|Tây Tiền Hải
13057|17|X|Nam Cường
13063|17|X|Nam Tiền Hải
13066|17|X|Hưng Phú
13075|17|X|Kiến Xương
13093|17|X|Trà Giang
13096|17|X|Bình Nguyên
13120|17|X|Lê Lợi
13132|17|X|Quang Lịch
13141|17|X|Vũ Quý
13159|17|X|Hồng Vũ
13183|17|X|Bình Thanh
13186|17|X|Bình Định
13192|17|X|Vũ Thư
13219|17|X|Vạn Xuân
13222|17|X|Thư Trì
13225|17|P|Thái Bình
13246|17|X|Tân Thuận
13264|17|X|Thư Vũ
13279|17|X|Vũ Tiên
13285|11|P|Phủ Lý
13291|11|P|Phù Vân
13318|11|P|Châu Sơn
13324|11|P|Duy Tiên
13330|11|P|Duy Tân
13336|11|P|Duy Hà
13348|11|P|Đồng Văn
13363|11|P|Tiên Sơn
13366|11|P|Hà Nam
13384|11|P|Kim Bảng
13393|11|P|Lê Hồ
13396|11|P|Nguyễn Úy
13402|11|P|Kim Thanh
13420|11|P|Tam Chúc
13435|11|P|Lý Thường Kiệt
13444|11|P|Liêm Tuyền
13456|11|X|Liêm Hà
13474|11|X|Tân Thanh
13483|11|X|Thanh Bình
13489|11|X|Thanh Lâm
13495|11|X|Thanh Liêm
13501|11|X|Bình Mỹ
13504|11|X|Bình Lục
13531|11|X|Bình Giang
13540|11|X|Bình An
13558|11|X|Bình Sơn
13573|11|X|Lý Nhân
13579|11|X|Bắc Lý
13591|11|X|Nam Xang
13594|11|X|Trần Thương
13597|11|X|Vĩnh Trụ
13609|11|X|Nhân Hà
13627|11|X|Nam Lý
13669|11|P|Nam Định
13684|11|P|Thiên Trường
13693|11|P|Đông A
13699|11|P|Thành Nam
13708|11|P|Mỹ Lộc
13741|11|X|Vụ Bản
13750|11|X|Minh Tân
13753|11|X|Hiển Khánh
13777|11|P|Trường Thi
13786|11|X|Liên Minh
13795|11|X|Ý Yên
13807|11|X|Tân Minh
13822|11|X|Phong Doanh
13834|11|X|Vũ Dương
13864|11|X|Vạn Thắng
13870|11|X|Yên Cường
13879|11|X|Yên Đồng
13891|11|X|Nghĩa Hưng
13894|11|X|Rạng Đông
13900|11|X|Đồng Thịnh
13918|11|X|Nghĩa Sơn
13927|11|X|Hồng Phong
13939|11|X|Quỹ Nhất
13957|11|X|Nghĩa Lâm
13966|11|X|Nam Trực
13972|11|P|Vị Khê
13984|11|P|Hồng Quang
13987|11|X|Nam Hồng
14005|11|X|Nam Ninh
14011|11|X|Nam Minh
14014|11|X|Nam Đồng
14026|11|X|Cổ Lễ
14038|11|X|Ninh Giang
14053|11|X|Trực Ninh
14056|11|X|Cát Thành
14062|11|X|Quang Hưng
14071|11|X|Minh Thái
14077|11|X|Ninh Cường
14089|11|X|Xuân Trường
14095|11|X|Xuân Hồng
14104|11|X|Xuân Giang
14122|11|X|Xuân Hưng
14161|11|X|Giao Minh
14167|11|X|Giao Thuỷ
14179|11|X|Giao Hưng
14182|11|X|Giao Hoà
14194|11|X|Giao Bình
14203|11|X|Giao Phúc
14212|11|X|Giao Ninh
14215|11|X|Hải Hậu
14218|11|X|Hải Tiến
14221|11|X|Hải Thịnh
14236|11|X|Hải Anh
14248|11|X|Hải Hưng
14281|11|X|Hải An
14287|11|X|Hải Quang
14308|11|X|Hải Xuân
14329|11|P|Hoa Lư
14359|11|P|Nam Hoa Lư
14362|11|P|Tam Điệp
14365|11|P|Trung Sơn
14371|11|P|Yên Sơn
14389|11|X|Gia Lâm
14401|11|X|Gia Tường
14404|11|X|Cúc Phương
14407|11|X|Phú Sơn
14428|11|X|Nho Quan
14434|11|X|Thanh Sơn
14452|11|X|Quỳnh Lưu
14458|11|X|Phú Long
14464|11|X|Gia Viễn
14482|11|X|Gia Hưng
14488|11|X|Gia Vân
14494|11|X|Gia Trấn
14500|11|X|Đại Hoàng
14524|11|X|Gia Phong
14533|11|P|Tây Hoa Lư
14560|11|X|Yên Khánh
14563|11|X|Khánh Thiện
14566|11|P|Đông Hoa Lư
14608|11|X|Khánh Trung
14611|11|X|Khánh Nhạc
14614|11|X|Khánh Hội
14620|11|X|Phát Diệm
14623|11|X|Bình Minh
14638|11|X|Kim Sơn
14647|11|X|Quang Thiện
14653|11|X|Chất Bình
14674|11|X|Lai Thành
14677|11|X|Định Hoá
14698|11|X|Kim Đông
14701|11|X|Yên Mô
14725|11|P|Yên Thắng
14728|11|X|Yên Từ
14743|11|X|Yên Mạc
14746|11|X|Đồng Thái
14758|23|P|Hàm Rồng
14797|23|P|Hạc Thành
14812|23|P|Bỉm Sơn
14818|23|P|Quang Trung
14845|23|X|Mường Lát
14848|23|X|Tam Chung
14854|23|X|Mường Lý
14857|23|X|Trung Lý
14860|23|X|Quang Chiểu
14863|23|X|Pù Nhi
14864|23|X|Nhi Sơn
14866|23|X|Mường Chanh
14869|23|X|Hồi Xuân
14872|23|X|Trung Thành
14875|23|X|Trung Sơn
14878|23|X|Phú Lệ
14890|23|X|Phú Xuân
14896|23|X|Hiền Kiệt
14902|23|X|Nam Xuân
14908|23|X|Thiên Phủ
14923|23|X|Bá Thước
14932|23|X|Điền Quang
14950|23|X|Điền Lư
14953|23|X|Quý Lương
14956|23|X|Pù Luông
14959|23|X|Cổ Lũng
14974|23|X|Văn Nho
14980|23|X|Thiết Ống
15001|23|X|Trung Hạ
15007|23|X|Tam Thanh
15010|23|X|Sơn Thuỷ
15013|23|X|Na Mèo
15016|23|X|Quan Sơn
15019|23|X|Tam Lư
15022|23|X|Sơn Điện
15025|23|X|Mường Mìn
15031|23|X|Yên Khương
15034|23|X|Yên Thắng
15043|23|X|Giao An
15049|23|X|Văn Phú
15055|23|X|Linh Sơn
15058|23|X|Đồng Lương
15061|23|X|Ngọc Lặc
15085|23|X|Thạch Lập
15091|23|X|Ngọc Liên
15106|23|X|Nguyệt Ấn
15112|23|X|Kiên Thọ
15124|23|X|Minh Sơn
15127|23|X|Cẩm Thuỷ
15142|23|X|Cẩm Thạch
15148|23|X|Cẩm Tú
15163|23|X|Cẩm Vân
15178|23|X|Cẩm Tân
15187|23|X|Kim Tân
15190|23|X|Vân Du
15199|23|X|Thạch Quảng
15211|23|X|Thạch Bình
15229|23|X|Thành Vinh
15250|23|X|Ngọc Trạo
15271|23|X|Hà Trung
15274|23|X|Hà Long
15286|23|X|Hoạt Giang
15298|23|X|Lĩnh Toại
15316|23|X|Tống Sơn
15349|23|X|Vĩnh Lộc
15361|23|X|Tây Đô
15382|23|X|Biện Thượng
15409|23|X|Yên Phú
15412|23|X|Quý Lộc
15421|23|X|Yên Trường
15442|23|X|Yên Ninh
15448|23|X|Định Hoà
15457|23|X|Định Tân
15469|23|X|Yên Định
15499|23|X|Thọ Xuân
15505|23|X|Thọ Long
15520|23|X|Xuân Hoà
15544|23|X|Lam Sơn
15553|23|X|Sao Vàng
15568|23|X|Thọ Lập
15574|23|X|Xuân Tín
15592|23|X|Xuân Lập
15607|23|X|Bát Mọt
15610|23|X|Yên Nhân
15622|23|X|Vạn Xuân
15628|23|X|Lương Sơn
15634|23|X|Luận Thành
15643|23|X|Thắng Lộc
15646|23|X|Thường Xuân
15658|23|X|Xuân Chinh
15661|23|X|Tân Thành
15664|23|X|Triệu Sơn
15667|23|X|Thọ Bình
15682|23|X|Hợp Tiến
15715|23|X|Tân Ninh
15724|23|X|Đồng Tiến
15754|23|X|Thọ Ngọc
15763|23|X|Thọ Phú
15766|23|X|An Nông
15772|23|X|Thiệu Hoá
15778|23|X|Thiệu Tiến
15796|23|X|Thiệu Quang
15820|23|X|Thiệu Toán
15835|23|X|Thiệu Trung
15853|23|P|Đông Tiến
15865|23|X|Hoằng Hoá
15880|23|X|Hoằng Giang
15889|23|X|Hoằng Phú
15910|23|X|Hoằng Sơn
15925|23|P|Nguyệt Viên
15961|23|X|Hoằng Lộc
15976|23|X|Hoằng Châu
15991|23|X|Hoằng Tiến
16000|23|X|Hoằng Thanh
16012|23|X|Hậu Lộc
16021|23|X|Triệu Lộc
16033|23|X|Đông Thành
16072|23|X|Hoa Lộc
16078|23|X|Vạn Lộc
16093|23|X|Nga Sơn
16108|23|X|Tân Tiến
16114|23|X|Nga Thắng
16138|23|X|Hồ Vương
16144|23|X|Nga An
16171|23|X|Ba Đình
16174|23|X|Như Xuân
16177|23|X|Xuân Bình
16186|23|X|Hoá Quỳ
16213|23|X|Thanh Phong
16222|23|X|Thanh Quân
16225|23|X|Thượng Ninh
16228|23|X|Như Thanh
16234|23|X|Xuân Du
16249|23|X|Mậu Lâm
16258|23|X|Xuân Thái
16264|23|X|Yên Thọ
16273|23|X|Thanh Kỳ
16279|23|X|Nông Cống
16297|23|X|Trung Chính
16309|23|X|Thắng Lợi
16342|23|X|Thăng Bình
16348|23|X|Trường Văn
16363|23|X|Tượng Lĩnh
16369|23|X|Công Chính
16378|23|P|Đông Sơn
16417|23|P|Đông Quang
16438|23|X|Lưu Vệ
16480|23|X|Quảng Yên
16489|23|X|Quảng Chính
16498|23|X|Quảng Ngọc
16516|23|P|Nam Sầm Sơn
16522|23|P|Quảng Phú
16531|23|P|Sầm Sơn
16540|23|X|Quảng Ninh
16543|23|X|Quảng Bình
16549|23|X|Tiên Trang
16561|23|P|Tĩnh Gia
16576|23|P|Ngọc Sơn
16591|23|X|Các Sơn
16594|23|P|Tân Dân
16597|23|P|Hải Lĩnh
16609|23|P|Đào Duy Từ
16624|23|P|Trúc Lâm
16636|23|X|Trường Lâm
16645|23|P|Hải Bình
16654|23|P|Nghi Sơn
16681|29|P|Thành Vinh
16690|29|P|Trường Vinh
16702|29|P|Vinh Phú
16708|29|P|Vinh Lộc
16732|29|P|Cửa Lò
16738|29|X|Quế Phong
16744|29|X|Thông Thụ
16750|29|X|Tiền Phong
16756|29|X|Tri Lễ
16774|29|X|Mường Quàng
16777|29|X|Quỳ Châu
16792|29|X|Châu Tiến
16801|29|X|Hùng Chân
16804|29|X|Châu Bình
16813|29|X|Mường Xén
16816|29|X|Mỹ Lý
16819|29|X|Bắc Lý
16822|29|X|Keng Đu
16828|29|X|Huồi Tụ
16831|29|X|Mường Lống
16834|29|X|Na Loi
16837|29|X|Nậm Cắn
16849|29|X|Hữu Kiệm
16855|29|X|Chiêu Lưu
16858|29|X|Mường Típ
16870|29|X|Na Ngoi
16876|29|X|Tương Dương
16882|29|X|Nhôn Mai
16885|29|X|Hữu Khuông
16903|29|X|Nga My
16906|29|X|Lượng Minh
16909|29|X|Yên Hoà
16912|29|X|Yên Na
16933|29|X|Tam Quang
16936|29|X|Tam Thái
16939|29|P|Thái Hoà
16941|29|X|Nghĩa Đàn
16951|29|X|Nghĩa Lâm
16969|29|X|Nghĩa Thọ
16972|29|X|Nghĩa Hưng
16975|29|X|Nghĩa Mai
17011|29|P|Tây Hiếu
17017|29|X|Đông Hiếu
17029|29|X|Nghĩa Lộc
17032|29|X|Nghĩa Khánh
17035|29|X|Quỳ Hợp
17044|29|X|Châu Hồng
17056|29|X|Châu Lộc
17059|29|X|Tam Hợp
17071|29|X|Minh Hợp
17077|29|X|Mường Ham
17089|29|X|Mường Chọng
17110|29|P|Hoàng Mai
17125|29|P|Quỳnh Mai
17128|29|P|Tân Mai
17143|29|X|Quỳnh Văn
17149|29|X|Quỳnh Tam
17170|29|X|Quỳnh Sơn
17176|29|X|Quỳnh Anh
17179|29|X|Quỳnh Lưu
17212|29|X|Quỳnh Phú
17224|29|X|Quỳnh Thắng
17230|29|X|Bình Chuẩn
17239|29|X|Mậu Thạch
17242|29|X|Cam Phục
17248|29|X|Châu Khê
17254|29|X|Con Cuông
17263|29|X|Môn Sơn
17266|29|X|Tân Kỳ
17272|29|X|Tân Phú
17278|29|X|Giai Xuân
17284|29|X|Nghĩa Đồng
17287|29|X|Tiên Đồng
17305|29|X|Tân An
17326|29|X|Nghĩa Hành
17329|29|X|Anh Sơn
17335|29|X|Thành Bình Thọ
17344|29|X|Nhân Hoà
17357|29|X|Vĩnh Tường
17365|29|X|Anh Sơn Đông
17380|29|X|Yên Xuân
17395|29|X|Hùng Châu
17416|29|X|Đức Châu
17419|29|X|Hải Châu
17443|29|X|Quảng Châu
17464|29|X|Diễn Châu
17476|29|X|Minh Châu
17479|29|X|An Châu
17488|29|X|Tân Châu
17506|29|X|Yên Thành
17515|29|X|Bình Minh
17521|29|X|Quang Đồng
17524|29|X|Giai Lạc
17530|29|X|Đông Thành
17560|29|X|Vân Du
17569|29|X|Quan Thành
17605|29|X|Hợp Minh
17611|29|X|Vân Tụ
17623|29|X|Bạch Ngọc
17641|29|X|Lương Sơn
17662|29|X|Đô Lương
17677|29|X|Văn Hiến
17689|29|X|Thuần Trung
17707|29|X|Bạch Hà
17713|29|X|Đại Đồng
17722|29|X|Hạnh Lâm
17728|29|X|Cát Ngạn
17743|29|X|Tam Đồng
17759|29|X|Sơn Lâm
17770|29|X|Hoa Quân
17779|29|X|Xuân Lâm
17791|29|X|Kim Bảng
17818|29|X|Bích Hào
17827|29|X|Nghi Lộc
17833|29|X|Hải Lộc
17842|29|X|Thần Lĩnh
17854|29|X|Văn Kiều
17857|29|X|Phúc Lộc
17866|29|X|Trung Lộc
17878|29|X|Đông Lộc
17920|29|P|Vinh Hưng
17935|29|X|Nam Đàn
17944|29|X|Đại Huệ
17950|29|X|Vạn An
17971|29|X|Kim Liên
17989|29|X|Thiên Nhẫn
18001|29|X|Hưng Nguyên
18007|29|X|Yên Trung
18028|29|X|Hưng Nguyên Nam
18040|29|X|Lam Thành
18073|33|P|Thành Sen
18100|33|P|Trần Phú
18115|33|P|Bắc Hồng Lĩnh
18118|33|P|Nam Hồng Lĩnh
18133|33|X|Hương Sơn
18160|33|X|Sơn Hồng
18163|33|X|Sơn Tiến
18172|33|X|Sơn Tây
18184|33|X|Sơn Giang
18196|33|X|Sơn Kim 1
18199|33|X|Sơn Kim 2
18202|33|X|Tứ Mỹ
18223|33|X|Kim Hoa
18229|33|X|Đức Thọ
18244|33|X|Đức Minh
18262|33|X|Đức Quang
18277|33|X|Đức Thịnh
18304|33|X|Đức Đồng
18313|33|X|Vũ Quang
18322|33|X|Mai Hoa
18328|33|X|Thượng Đức
18352|33|X|Nghi Xuân
18364|33|X|Đan Hải
18373|33|X|Tiên Điền
18394|33|X|Cổ Đạm
18406|33|X|Can Lộc
18409|33|X|Hồng Lộc
18418|33|X|Tùng Lộc
18436|33|X|Trường Lưu
18466|33|X|Gia Hanh
18481|33|X|Xuân Lộc
18484|33|X|Đồng Lộc
18496|33|X|Hương Khê
18502|33|X|Hà Linh
18523|33|X|Hương Bình
18532|33|X|Hương Phố
18544|33|X|Hương Xuân
18547|33|X|Phúc Trạch
18550|33|X|Hương Đô
18562|33|X|Thạch Hà
18568|33|X|Lộc Hà
18583|33|X|Mai Phụ
18586|33|X|Đông Kinh
18601|33|X|Việt Xuyên
18604|33|X|Thạch Khê
18619|33|X|Đồng Tiến
18628|33|X|Thạch Lạc
18634|33|X|Toàn Lưu
18652|33|P|Hà Huy Tập
18667|33|X|Thạch Xuân
18673|33|X|Cẩm Xuyên
18676|33|X|Thiên Cầm
18682|33|X|Yên Hoà
18685|33|X|Cẩm Bình
18736|33|X|Cẩm Hưng
18739|33|X|Cẩm Duệ
18742|33|X|Cẩm Trung
18748|33|X|Cẩm Lạc
18754|33|P|Sông Trí
18766|33|X|Kỳ Xuân
18775|33|X|Kỳ Anh
18781|33|P|Hải Ninh
18787|33|X|Kỳ Văn
18790|33|X|Kỳ Khang
18814|33|X|Kỳ Hoa
18823|33|P|Vũng Áng
18832|33|P|Hoành Sơn
18838|33|X|Kỳ Lạc
18844|33|X|Kỳ Thượng
18859|6|P|Đồng Thuận
18871|6|P|Đồng Sơn
18880|6|P|Đồng Hới
18901|6|X|Minh Hoá
18904|6|X|Dân Hoá
18919|6|X|Tân Thành
18922|6|X|Kim Điền
18943|6|X|Kim Phú
18949|6|X|Đồng Lê
18952|6|X|Tuyên Sơn
18958|6|X|Tuyên Lâm
18985|6|X|Tuyên Phú
18991|6|X|Tuyên Bình
18997|6|X|Tuyên Hoá
19009|6|P|Ba Đồn
19021|6|X|Phú Trạch
19030|6|X|Trung Thuần
19033|6|X|Hoà Trạch
19051|6|X|Tân Gianh
19057|6|X|Quảng Trạch
19066|6|P|Bắc Gianh
19075|6|X|Nam Ba Đồn
19093|6|X|Nam Gianh
19111|6|X|Hoàn Lão
19126|6|X|Bắc Trạch
19138|6|X|Phong Nha
19141|6|X|Bố Trạch
19147|6|X|Thượng Trạch
19159|6|X|Đông Trạch
19198|6|X|Nam Trạch
19204|6|X|Trường Sơn
19207|6|X|Quảng Ninh
19225|6|X|Ninh Châu
19237|6|X|Trường Ninh
19246|6|X|Lệ Ninh
19249|6|X|Lệ Thuỷ
19255|6|X|Cam Hồng
19288|6|X|Sen Ngư
19291|6|X|Tân Mỹ
19309|6|X|Trường Phú
19318|6|X|Kim Ngân
19333|6|P|Đông Hà
19351|6|P|Nam Đông Hà
19360|6|P|Quảng Trị
19363|6|X|Vĩnh Linh
19366|6|X|Bến Quan
19372|6|X|Vĩnh Hoàng
19405|6|X|Vĩnh Thuỷ
19414|6|X|Cửa Tùng
19429|6|X|Khe Sanh
19432|6|X|Lao Bảo
19435|6|X|Hướng Lập
19441|6|X|Hướng Phùng
19462|6|X|Tân Lập
19483|6|X|A Dơi
19489|6|X|Lìa
19495|6|X|Gio Linh
19496|6|X|Cửa Việt
19501|6|X|Bến Hải
19537|6|X|Cồn Tiên
19555|6|X|Hướng Hiệp
19564|6|X|Đakrông
19567|6|X|Ba Lòng
19588|6|X|Tà Rụt
19594|6|X|La Lay
19597|6|X|Cam Lộ
19603|6|X|Hiếu Giang
19624|6|X|Triệu Phong
19639|6|X|Nam Cửa Việt
19645|6|X|Triệu Bình
19654|6|X|Triệu Cơ
19669|6|X|Ái Tử
19681|6|X|Diên Sanh
19699|6|X|Vĩnh Định
19702|6|X|Hải Lăng
19735|6|X|Nam Hải Lăng
19741|6|X|Mỹ Thuỷ
19742|6|D|Cồn Cỏ
19753|9|P|Phú Xuân
19774|9|P|Kim Long
19777|9|P|Vỹ Dạ
19789|9|P|Thuận Hoá
19804|9|P|Hương An
19813|9|P|Thuỷ Xuân
19815|9|P|An Cựu
19819|9|P|Phong Điền
19828|9|P|Phong Phú
19831|9|P|Phong Dinh
19858|9|P|Phong Thái
19867|9|X|Quảng Điền
19873|9|P|Phong Quảng
19885|9|X|Đan Điền
19900|9|P|Thuận An
19909|9|P|Dương Nỗ
19918|9|X|Phú Hồ
19930|9|P|Mỹ Thượng
19942|9|X|Phú Vang
19945|9|X|Phú Vinh
19960|9|P|Phú Bài
19969|9|P|Thanh Thuỷ
19975|9|P|Hương Thuỷ
19996|9|P|Hương Trà
20014|9|P|Hoá Châu
20017|9|P|Kim Trà
20035|9|X|Bình Điền
20044|9|X|A Lưới 2
20050|9|X|A Lưới 5
20056|9|X|A Lưới 1
20071|9|X|A Lưới 3
20101|9|X|A Lưới 4
20107|9|X|Phú Lộc
20122|9|X|Vinh Lộc
20131|9|X|Hưng Lộc
20137|9|X|Chân Mây - Lăng Cô
20140|9|X|Lộc An
20161|9|X|Khe Tre
20179|9|X|Nam Đông
20182|9|X|Long Quảng
20194|16|P|Hải Vân
20197|16|P|Liên Chiểu
20200|16|P|Hoà Khánh
20209|16|P|Thanh Khê
20242|16|P|Hải Châu
20257|16|P|Hoà Cường
20260|16|P|Cẩm Lệ
20263|16|P|Sơn Trà
20275|16|P|An Hải
20285|16|P|Ngũ Hành Sơn
20305|16|P|An Khê
20308|16|X|Bà Nà
20314|16|P|Hoà Xuân
20320|16|X|Hoà Vang
20332|16|X|Hoà Tiến
20333|16|D|Hoàng Sa
20335|16|P|Bàn Thạch
20341|16|P|Tam Kỳ
20350|16|P|Hương Trà
20356|16|P|Quảng Phú
20364|16|X|Chiên Đàn
20380|16|X|Tây Hồ
20392|16|X|Phú Ninh
20401|16|P|Hội An Tây
20410|16|P|Hội An
20413|16|P|Hội An Đông
20434|16|X|Tân Hiệp
20443|16|X|Hùng Sơn
20455|16|X|Tây Giang
20458|16|X|Avương
20467|16|X|Đông Giang
20476|16|X|Sông Kôn
20485|16|X|Sông Vàng
20494|16|X|Bến Hiên
20500|16|X|Đại Lộc
20506|16|X|Thượng Đức
20515|16|X|Hà Nha
20539|16|X|Vu Gia
20542|16|X|Phú Thuận
20551|16|P|Điện Bàn
20557|16|P|Điện Bàn Bắc
20569|16|X|Điện Bàn Tây
20575|16|P|An Thắng
20579|16|P|Điện Bàn Đông
20587|16|X|Gò Nổi
20599|16|X|Nam Phước
20611|16|X|Thu Bồn
20623|16|X|Duy Xuyên
20635|16|X|Duy Nghĩa
20641|16|X|Quế Sơn
20650|16|X|Xuân Phú
20656|16|X|Nông Sơn
20662|16|X|Quế Sơn Trung
20669|16|X|Quế Phước
20695|16|X|Thạnh Mỹ
20698|16|X|La Êê
20704|16|X|La Dêê
20707|16|X|Nam Giang
20710|16|X|Bến Giằng
20716|16|X|Đắc Pring
20722|16|X|Khâm Đức
20728|16|X|Phước Hiệp
20734|16|X|Phước Năng
20740|16|X|Phước Chánh
20752|16|X|Phước Thành
20767|16|X|Việt An
20770|16|X|Phước Trà
20779|16|X|Hiệp Đức
20791|16|X|Thăng Bình
20794|16|X|Thăng An
20818|16|X|Đồng Dương
20827|16|X|Thăng Phú
20836|16|X|Thăng Trường
20848|16|X|Thăng Điền
20854|16|X|Tiên Phước
20857|16|X|Sơn Cẩm Hà
20875|16|X|Lãnh Ngọc
20878|16|X|Thạnh Bình
20900|16|X|Trà My
20908|16|X|Trà Liên
20920|16|X|Trà Đốc
20923|16|X|Trà Tân
20929|16|X|Trà Giáp
20938|16|X|Trà Leng
20941|16|X|Trà Tập
20944|16|X|Nam Trà My
20950|16|X|Trà Linh
20959|16|X|Trà Vân
20965|16|X|Núi Thành
20971|16|X|Tam Xuân
20977|16|X|Đức Phú
20984|16|X|Tam Anh
20992|16|X|Tam Hải
21004|16|X|Tam Mỹ
21025|4|P|Cẩm Thành
21028|4|P|Nghĩa Lộ
21034|4|X|An Phú
21040|4|X|Bình Sơn
21061|4|X|Vạn Tường
21085|4|X|Bình Minh
21100|4|X|Bình Chương
21109|4|X|Đông Sơn
21115|4|X|Trà Bồng
21124|4|X|Thanh Bồng
21127|4|X|Đông Trà Bồng
21136|4|X|Cà Đam
21154|4|X|Tây Trà
21157|4|X|Tây Trà Bồng
21172|4|P|Trương Quang Trọng
21181|4|X|Thọ Phong
21196|4|X|Trường Giang
21205|4|X|Ba Gia
21211|4|X|Tịnh Khê
21220|4|X|Sơn Tịnh
21235|4|X|Tư Nghĩa
21238|4|X|Vệ Giang
21244|4|X|Trà Giang
21250|4|X|Nghĩa Giang
21289|4|X|Sơn Hà
21292|4|X|Sơn Hạ
21307|4|X|Sơn Linh
21319|4|X|Sơn Thuỷ
21325|4|X|Sơn Kỳ
21334|4|X|Sơn Tây Thượng
21340|4|X|Sơn Tây
21343|4|X|Sơn Tây Hạ
21349|4|X|Sơn Mai
21361|4|X|Minh Long
21364|4|X|Nghĩa Hành
21370|4|X|Phước Giang
21385|4|X|Đình Cương
21388|4|X|Thiện Tín
21400|4|X|Mộ Đức
21409|4|X|Long Phụng
21421|4|X|Mỏ Cày
21433|4|X|Lân Phong
21439|4|P|Đức Phổ
21451|4|P|Trà Câu
21457|4|X|Nguyễn Nghiêm
21472|4|X|Khánh Cường
21478|4|P|Sa Huỳnh
21484|4|X|Ba Tơ
21490|4|X|Ba Vinh
21496|4|X|Ba Động
21499|4|X|Ba Dinh
21520|4|X|Đặng Thuỳ Trâm
21523|4|X|Ba Tô
21529|4|X|Ba Vì
21538|4|X|Ba Xa
21548|4|D|Lý Sơn
23284|4|P|Đăk Cấm
23293|4|P|Kon Tum
23302|4|P|Đăk Bla
23317|4|X|Ngọk Bay
23326|4|X|Ia Chim
23332|4|X|Đăk Rơ Wa
23341|4|X|Đăk Pék
23344|4|X|Đăk Plô
23356|4|X|Xốp
23365|4|X|Ngọc Linh
23368|4|X|Đăk Long
23374|4|X|Đăk Môn
23377|4|X|Bờ Y
23383|4|X|Dục Nông
23392|4|X|Sa Loong
23401|4|X|Đăk Tô
23416|4|X|Đăk Sao
23419|4|X|Đăk Tờ Kan
23425|4|X|Tu Mơ Rông
23428|4|X|Ngọk Tụ
23430|4|X|Kon Đào
23446|4|X|Măng Ri
23455|4|X|Măng Bút
23473|4|X|Măng Đen
23476|4|X|Kon Plông
23479|4|X|Đăk Rve
23485|4|X|Đăk Kôi
23497|4|X|Kon Braih
23500|4|X|Đăk Hà
23504|4|X|Đăk Pxi
23510|4|X|Đăk Ui
23512|4|X|Đăk Mar
23515|4|X|Ngọk Réo
23527|4|X|Sa Thầy
23530|4|X|Rờ Kơi
23534|4|X|Sa Bình
23535|4|X|Ia Đal
23536|4|X|Mô Rai
23538|4|X|Ia Tơi
23548|4|X|Ya Ly
21553|3|P|Quy Nhơn Bắc
21583|3|P|Quy Nhơn
21589|3|P|Quy Nhơn Tây
21592|3|P|Quy Nhơn Nam
21601|3|P|Quy Nhơn Đông
21607|3|X|Nhơn Châu
21609|3|X|An Lão
21616|3|X|An Vinh
21622|3|X|An Toàn
21628|3|X|An Hoà
21637|3|P|Tam Quan
21640|3|P|Bồng Sơn
21655|3|P|Hoài Nhơn Bắc
21661|3|P|Hoài Nhơn Tây
21664|3|P|Hoài Nhơn
21670|3|P|Hoài Nhơn Đông
21673|3|P|Hoài Nhơn Nam
21688|3|X|Hoài Ân
21697|3|X|Ân Hảo
21703|3|X|Vạn Đức
21715|3|X|Ân Tường
21727|3|X|Kim Sơn
21730|3|X|Phù Mỹ
21733|3|X|Bình Dương
21739|3|X|Phù Mỹ Bắc
21751|3|X|Phù Mỹ Đông
21757|3|X|Phù Mỹ Tây
21769|3|X|An Lương
21775|3|X|Phù Mỹ Nam
21786|3|X|Vĩnh Thạnh
21787|3|X|Vĩnh Sơn
21796|3|X|Vĩnh Thịnh
21805|3|X|Vĩnh Quang
21808|3|X|Tây Sơn
21817|3|X|Bình Hiệp
21820|3|X|Bình Khê
21829|3|X|Bình An
21835|3|X|Bình Phú
21853|3|X|Phù Cát
21859|3|X|Đề Gi
21868|3|X|Hội Sơn
21871|3|X|Hoà Hội
21880|3|X|Cát Tiến
21892|3|X|Xuân An
21901|3|X|Ngô Mây
21907|3|P|Bình Định
21910|3|P|An Nhơn
21925|3|P|An Nhơn Bắc
21934|3|P|An Nhơn Đông
21940|3|X|An Nhơn Tây
21943|3|P|An Nhơn Nam
21952|3|X|Tuy Phước
21964|3|X|Tuy Phước Bắc
21970|3|X|Tuy Phước Đông
21985|3|X|Tuy Phước Tây
21994|3|X|Vân Canh
21997|3|X|Canh Liên
22006|3|X|Canh Vinh
23563|3|P|Diên Hồng
23575|3|P|Pleiku
23584|3|P|Thống Nhất
23586|3|P|Hội Phú
23590|3|X|Biển Hồ
23602|3|P|An Phú
23611|3|X|Gào
23614|3|P|An Bình
23617|3|P|An Khê
23629|3|X|Cửu An
23638|3|X|Kbang
23644|3|X|Đak Rong
23647|3|X|Sơn Lang
23650|3|X|Krong
23668|3|X|Tơ Tung
23674|3|X|Kông Bơ La
23677|3|X|Đak Đoa
23683|3|X|Đak Sơmei
23701|3|X|Kon Gang
23710|3|X|Ia Băng
23714|3|X|KDang
23722|3|X|Chư Păh
23728|3|X|Ia Khươl
23734|3|X|Ia Ly
23749|3|X|Ia Phí
23764|3|X|Ia Grai
23767|3|X|Ia Hrung
23776|3|X|Ia Krái
23782|3|X|Ia O
23788|3|X|Ia Chia
23794|3|X|Mang Yang
23798|3|X|Ayun
23799|3|X|Hra
23812|3|X|Lơ Pang
23818|3|X|Kon Chiêng
23824|3|X|Kông Chro
23830|3|X|Chư Krey
23833|3|X|Ya Ma
23839|3|X|SRó
23842|3|X|Đăk Song
23851|3|X|Chơ Long
23857|3|X|Đức Cơ
23866|3|X|Ia Krêl
23869|3|X|Ia Dơk
23872|3|X|Ia Dom
23881|3|X|Ia Pnôn
23884|3|X|Ia Nan
23887|3|X|Chư Prông
23896|3|X|Bàu Cạn
23908|3|X|Ia Tôr
23911|3|X|Ia Boòng
23917|3|X|Ia Púch
23926|3|X|Ia Pia
23935|3|X|Ia Lâu
23938|3|X|Ia Mơ
23941|3|X|Chư Sê
23942|3|X|Chư Pưh
23947|3|X|Bờ Ngoong
23954|3|X|Al Bá
23971|3|X|Ia Hrú
23977|3|X|Ia Ko
23986|3|X|Ia Le
23995|3|X|Đak Pơ
24007|3|X|Ya Hội
24013|3|X|Pờ Tó
24022|3|X|Ia Pa
24028|3|X|Ia Tul
24043|3|X|Phú Thiện
24044|3|P|Ayun Pa
24049|3|X|Chư A Thai
24061|3|X|Ia Hiao
24065|3|X|Ia Rbol
24073|3|X|Ia Sao
24076|3|X|Phú Túc
24100|3|X|Ia Dreh
24109|3|X|Uar
24112|3|X|Ia Rsai
22333|20|P|Bắc Nha Trang
22366|20|P|Nha Trang
22390|20|P|Tây Nha Trang
22402|20|P|Nam Nha Trang
22411|20|P|Bắc Cam Ranh
22420|20|P|Cam Ranh
22423|20|P|Ba Ngòi
22432|20|P|Cam Linh
22435|20|X|Cam Hiệp
22453|20|X|Cam Lâm
22465|20|X|Cam An
22480|20|X|Nam Cam Ranh
22489|20|X|Vạn Ninh
22498|20|X|Tu Bông
22504|20|X|Đại Lãnh
22516|20|X|Vạn Thắng
22525|20|X|Vạn Hưng
22528|20|P|Ninh Hoà
22546|20|X|Bắc Ninh Hoà
22552|20|X|Tây Ninh Hoà
22558|20|X|Hoà Trí
22561|20|P|Đông Ninh Hoà
22576|20|X|Tân Định
22591|20|P|Hoà Thắng
22597|20|X|Nam Ninh Hoà
22609|20|X|Khánh Vĩnh
22612|20|X|Trung Khánh Vĩnh
22615|20|X|Bắc Khánh Vĩnh
22624|20|X|Tây Khánh Vĩnh
22648|20|X|Nam Khánh Vĩnh
22651|20|X|Diên Khánh
22657|20|X|Diên Điền
22660|20|X|Diên Lâm
22672|20|X|Diên Thọ
22678|20|X|Diên Lạc
22702|20|X|Suối Hiệp
22708|20|X|Suối Dầu
22714|20|X|Khánh Sơn
22720|20|X|Tây Khánh Sơn
22732|20|X|Đông Khánh Sơn
22736|20|D|Trường Sa
22738|20|P|Đô Vinh
22741|20|P|Bảo An
22759|20|P|Phan Rang
22780|20|P|Đông Hải
22786|20|X|Bác Ái Tây
22795|20|X|Bác Ái
22801|20|X|Bác Ái Đông
22810|20|X|Ninh Sơn
22813|20|X|Lâm Sơn
22822|20|X|Mỹ Sơn
22828|20|X|Anh Dũng
22834|20|P|Ninh Chử
22840|20|X|Công Hải
22846|20|X|Vĩnh Hải
22849|20|X|Thuận Bắc
22852|20|X|Ninh Hải
22861|20|X|Xuân Hải
22870|20|X|Ninh Phước
22873|20|X|Phước Hậu
22888|20|X|Phước Dinh
22891|20|X|Phước Hữu
22897|20|X|Thuận Nam
22900|20|X|Phước Hà
22909|20|X|Cà Ná
22015|2|P|Tuy Hoà
22045|2|P|Bình Kiến
22051|2|P|Sông Cầu
22057|2|X|Xuân Lộc
22060|2|X|Xuân Cảnh
22075|2|X|Xuân Thọ
22076|2|P|Xuân Đài
22081|2|X|Đồng Xuân
22090|2|X|Xuân Lãnh
22096|2|X|Phú Mỡ
22111|2|X|Xuân Phước
22114|2|X|Tuy An Bắc
22120|2|X|Tuy An Đông
22132|2|X|Tuy An Tây
22147|2|X|Ô Loan
22153|2|X|Tuy An Nam
22165|2|X|Sơn Hoà
22171|2|X|Tây Sơn
22177|2|X|Vân Hoà
22192|2|X|Suối Trai
22207|2|X|Sông Hinh
22222|2|X|Đức Bình
22225|2|X|Ea Bá
22237|2|X|Ea Ly
22240|2|P|Phú Yên
22250|2|X|Sơn Thành
22255|2|X|Tây Hoà
22258|2|P|Đông Hoà
22261|2|P|Hoà Hiệp
22276|2|X|Hoà Thịnh
22285|2|X|Hoà Mỹ
22291|2|X|Hoà Xuân
22303|2|X|Phú Hoà 2
22319|2|X|Phú Hoà 1
24121|2|P|Tân Lập
24133|2|P|Buôn Ma Thuột
24154|2|P|Thành Nhất
24163|2|P|Tân An
24169|2|P|Ea Kao
24175|2|X|Hoà Phú
24181|2|X|Ea Drăng
24184|2|X|Ea H'Leo
24187|2|X|Ea Hiao
24193|2|X|Ea Wy
24208|2|X|Ea Khăl
24211|2|X|Ea Súp
24214|2|X|Ia Lốp
24217|2|X|Ea Rốk
24221|2|X|Ia Rvê
24229|2|X|Ea Bung
24235|2|X|Buôn Đôn
24241|2|X|Ea Wer
24250|2|X|Ea Nuôl
24259|2|X|Quảng Phú
24265|2|X|Ea Kiết
24277|2|X|Ea Tul
24280|2|X|Cư M'gar
24286|2|X|Ea M'Droh
24301|2|X|Cuôr Đăng
24305|2|P|Buôn Hồ
24310|2|X|Krông Búk
24313|2|X|Cư Pơng
24316|2|X|Pơng Drang
24328|2|X|Ea Drông
24340|2|P|Cư Bao
24343|2|X|Krông Năng
24346|2|X|Dliê Ya
24352|2|X|Tam Giang
24364|2|X|Phú Xuân
24373|2|X|Ea Kar
24376|2|X|Ea Knốp
24400|2|X|Ea Păl
24403|2|X|Ea Ô
24406|2|X|Cư Yang
24412|2|X|M'Drắk
24415|2|X|Cư Prao
24433|2|X|Ea Riêng
24436|2|X|Cư M'ta
24444|2|X|Krông Á
24445|2|X|Ea Trang
24448|2|X|Krông Bông
24454|2|X|Dang Kang
24472|2|X|Hoà Sơn
24478|2|X|Cư Pui
24484|2|X|Yang Mao
24490|2|X|Krông Pắc
24496|2|X|Ea Kly
24502|2|X|Ea Phê
24505|2|X|Ea Knuếc
24526|2|X|Tân Tiến
24529|2|X|Vụ Bổn
24538|2|X|Krông Ana
24540|2|X|Ea Ning
24544|2|X|Ea Ktur
24559|2|X|Ea Na
24561|2|X|Dray Bhăng
24568|2|X|Dur Kmăl
24580|2|X|Liên Sơn Lắk
24595|2|X|Đắk Liêng
24598|2|X|Đắk Phơi
24604|2|X|Krông Nô
24607|2|X|Nam Ka
22918|1|P|Mũi Né
22924|1|P|Phú Thuỷ
22933|1|P|Hàm Thắng
22945|1|P|Phan Thiết
22954|1|P|Tiến Thành
22960|1|P|Bình Thuận
22963|1|X|Tuyên Quang
22969|1|X|Liên Hương
22972|1|X|Phan Rí Cửa
22978|1|X|Tuy Phong
22981|1|X|Vĩnh Hảo
23005|1|X|Bắc Bình
23008|1|X|Phan Sơn
23020|1|X|Hải Ninh
23023|1|X|Sông Luỹ
23032|1|X|Lương Sơn
23041|1|X|Hồng Thái
23053|1|X|Hoà Thắng
23059|1|X|Hàm Thuận
23065|1|X|La Dạ
23074|1|X|Đông Giang
23086|1|X|Hồng Sơn
23089|1|X|Hàm Thuận Bắc
23095|1|X|Hàm Liêm
23110|1|X|Hàm Thuận Nam
23122|1|X|Hàm Thạnh
23128|1|X|Hàm Kiệm
23134|1|X|Tân Lập
23143|1|X|Tân Thành
23149|1|X|Tánh Linh
23152|1|X|Bắc Ruộng
23158|1|X|Nghị Đức
23173|1|X|Đồng Kho
23188|1|X|Suối Kiết
23191|1|X|Đức Linh
23194|1|X|Hoài Đức
23200|1|X|Nam Thành
23227|1|X|Trà Tân
23230|1|X|Tân Minh
23231|1|P|Phước Hội
23235|1|P|La Gi
23236|1|X|Hàm Tân
23246|1|X|Tân Hải
23266|1|X|Sơn Mỹ
23272|1|D|Phú Quý
24611|1|P|Bắc Gia Nghĩa
24615|1|P|Nam Gia Nghĩa
24616|1|X|Quảng Sơn
24617|1|P|Đông Gia Nghĩa
24620|1|X|Quảng Hoà
24631|1|X|Quảng Khê
24637|1|X|Tà Đùng
24640|1|X|Cư Jút
24646|1|X|Đắk Wil
24649|1|X|Nam Dong
24664|1|X|Đức Lập
24670|1|X|Đắk Mil
24678|1|X|Đắk Sắk
24682|1|X|Thuận An
24688|1|X|Krông Nô
24697|1|X|Nam Đà
24703|1|X|Nâm Nung
24712|1|X|Quảng Phú
24717|1|X|Đức An
24718|1|X|Đắk Song
24722|1|X|Thuận Hạnh
24730|1|X|Trường Xuân
24733|1|X|Kiến Đức
24736|1|X|Quảng Trực
24739|1|X|Tuy Đức
24748|1|X|Quảng Tân
24751|1|X|Nhân Cơ
24760|1|X|Quảng Tín
24778|1|P|Lâm Viên - Đà Lạt
24781|1|P|Xuân Hương - Đà Lạt
24787|1|P|Cam Ly - Đà Lạt
24805|1|P|Xuân Trường - Đà Lạt
24820|1|P|2 Bảo Lộc
24823|1|P|1 Bảo Lộc
24829|1|P|B'Lao
24841|1|P|3 Bảo Lộc
24846|1|P|Lang Biang - Đà Lạt
24848|1|X|Lạc Dương
24853|1|X|Đam Rông 4
24868|1|X|Nam Ban Lâm Hà
24871|1|X|Đinh Văn Lâm Hà
24875|1|X|Đam Rông 3
24877|1|X|Đam Rông 2
24883|1|X|Nam Hà Lâm Hà
24886|1|X|Đam Rông 1
24895|1|X|Phú Sơn Lâm Hà
24907|1|X|Phúc Thọ Lâm Hà
24916|1|X|Tân Hà Lâm Hà
24931|1|X|Đơn Dương
24934|1|X|D'Ran
24943|1|X|Ka Đô
24955|1|X|Quảng Lập
24958|1|X|Đức Trọng
24967|1|X|Hiệp Thạnh
24976|1|X|Tân Hội
24985|1|X|Ninh Gia
24988|1|X|Tà Năng
24991|1|X|Tà Hine
25000|1|X|Di Linh
25007|1|X|Đinh Trang Thượng
25015|1|X|Gia Hiệp
25018|1|X|Bảo Thuận
25036|1|X|Hoà Ninh
25042|1|X|Hoà Bắc
25051|1|X|Sơn Điền
25054|1|X|Bảo Lâm 1
25057|1|X|Bảo Lâm 5
25063|1|X|Bảo Lâm 4
25084|1|X|Bảo Lâm 2
25093|1|X|Bảo Lâm 3
25099|1|X|Đạ Huoai
25105|1|X|Đạ Huoai 2
25114|1|X|Đạ Huoai 3
25126|1|X|Đạ Tẻh
25135|1|X|Đạ Tẻh 3
25138|1|X|Đạ Tẻh 2
25159|1|X|Cát Tiên
25162|1|X|Cát Tiên 3
25180|1|X|Cát Tiên 2
25195|10|P|Bình Phước
25210|10|P|Đồng Xoài
25217|10|P|Phước Long
25220|10|P|Phước Bình
25222|10|X|Bù Gia Mập
25225|10|X|Đăk Ơ
25231|10|X|Đa Kia
25246|10|X|Bình Tân
25252|10|X|Phú Riềng
25255|10|X|Long Hà
25261|10|X|Phú Trung
25267|10|X|Phú Nghĩa
25270|10|P|Lộc Ninh
25279|10|X|Lộc Tấn
25280|10|X|Lộc Thạnh
25292|10|X|Lộc Quang
25294|10|X|Lộc Thành
25303|10|X|Lộc Hưng
25308|10|X|Thiện Hưng
25309|10|X|Hưng Phước
25318|10|X|Tân Tiến
25326|10|P|Bình Long
25333|10|P|An Lộc
25345|10|X|Tân Hưng
25349|10|X|Minh Đức
25351|10|X|Tân Quan
25357|10|P|Tân Khai
25363|10|P|Đồng Phú
25378|10|X|Tân Lợi
25387|10|X|Thuận Lợi
25390|10|X|Đồng Tâm
25396|10|X|Bù Đăng
25399|10|X|Đak Nhau
25402|10|X|Thọ Sơn
25405|10|X|Bom Bo
25417|10|X|Nghĩa Trung
25420|10|X|Phước Sơn
25432|10|P|Chơn Thành
25441|10|P|Minh Hưng
25450|10|X|Nha Bích
25993|10|P|Trảng Dài
26005|10|P|Hố Nai
26017|10|P|Tam Hiệp
26020|10|P|Long Bình
26041|10|P|Trấn Biên
26068|10|P|Biên Hoà
26080|10|P|Long Khánh
26089|10|P|Bình Lộc
26098|10|P|Bảo Vinh
26104|10|P|Xuân Lập
26113|10|P|Hàng Gòn
26116|10|P|Tân Phú
26119|10|X|Đak Lua
26122|10|X|Nam Cát Tiên
26134|10|X|Tà Lài
26158|10|X|Phú Lâm
26170|10|P|Trị An
26173|10|X|Phú Lý
26179|10|X|Tân An
26188|10|P|Tân Triều
26206|10|X|Định Quán
26209|10|X|Thanh Sơn
26215|10|X|Phú Vinh
26221|10|X|Phú Hoà
26227|10|X|La Ngà
26248|10|P|Trảng Bom
26254|10|X|Bàu Hàm
26278|10|X|Bình Minh
26281|10|X|Hưng Thịnh
26296|10|X|An Viễn
26299|10|X|Thống Nhất
26311|10|X|Gia Kiệm
26326|10|P|Dầu Giây
26332|10|X|Xuân Quế
26341|10|X|Cẩm Mỹ
26347|10|X|Xuân Đường
26359|10|X|Xuân Đông
26362|10|X|Sông Ray
26368|10|P|Long Thành
26374|10|P|Tam Phước
26377|10|P|Phước Tân
26380|10|P|Long Hưng
26383|10|X|An Phước
26389|10|X|Bình An
26413|10|X|Long Phước
26422|10|X|Phước Thái
26425|10|P|Xuân Lộc
26428|10|X|Xuân Bắc
26434|10|X|Xuân Thành
26446|10|X|Xuân Hoà
26458|10|X|Xuân Phú
26461|10|X|Xuân Định
26485|10|P|Nhơn Trạch
26491|10|X|Đại Phước
26503|10|X|Phước An
25747|15|P|Thủ Dầu Một
25750|15|P|Phú Lợi
25760|15|P|Bình Dương
25768|15|P|Phú An
25771|15|P|Chánh Hiệp
25777|15|X|Dầu Tiếng
25780|15|X|Minh Thạnh
25792|15|X|Long Hoà
25807|15|X|Thanh An
25813|15|P|Bến Cát
25819|15|X|Trừ Văn Thố
25822|15|X|Bàu Bàng
25837|15|P|Chánh Phú Hoà
25840|15|P|Long Nguyên
25843|15|P|Tây Nam
25846|15|P|Thới Hoà
25849|15|P|Hoà Lợi
25858|15|X|Phú Giáo
25864|15|X|Phước Thành
25867|15|X|An Long
25882|15|X|Phước Hoà
25888|15|P|Tân Uyên
25891|15|P|Tân Khánh
25906|15|X|Bắc Tân Uyên
25909|15|X|Thường Tân
25912|15|P|Vĩnh Tân
25915|15|P|Bình Cơ
25920|15|P|Tân Hiệp
25942|15|P|Dĩ An
25945|15|P|Tân Đông Hiệp
25951|15|P|Đông Hoà
25966|15|P|Lái Thiêu
25969|15|P|Thuận Giao
25975|15|P|An Phú
25978|15|P|Thuận An
25987|15|P|Bình Hoà
26506|15|P|Vũng Tàu
26526|15|P|Tam Thắng
26536|15|P|Rạch Dừa
26542|15|P|Phước Thắng
26545|15|X|Long Sơn
26560|15|P|Bà Rịa
26566|15|P|Long Hương
26572|15|P|Tam Long
26575|15|X|Ngãi Giao
26584|15|X|Xuân Sơn
26590|15|X|Bình Giã
26596|15|X|Châu Đức
26608|15|X|Kim Long
26617|15|X|Nghĩa Thành
26620|15|X|Hồ Tràm
26632|15|X|Xuyên Mộc
26638|15|X|Bàu Lâm
26641|15|X|Hoà Hội
26647|15|X|Hoà Hiệp
26656|15|X|Bình Châu
26659|15|X|Long Điền
26662|15|X|Long Hải
26680|15|X|Đất Đỏ
26686|15|X|Phước Hải
26704|15|P|Phú Mỹ
26710|15|P|Tân Hải
26713|15|P|Tân Phước
26725|15|P|Tân Thành
26728|15|X|Châu Pha
26732|15|D|Côn Đảo
26737|15|P|Tân Định
26740|15|P|Sài Gòn
26743|15|P|Bến Thành
26758|15|P|Cầu Ông Lãnh
26767|15|P|An Phú Đông
26773|15|P|Thới An
26782|15|P|Tân Thới Hiệp
26785|15|P|Trung Mỹ Tây
26791|15|P|Đông Hưng Thuận
26800|15|P|Linh Xuân
26803|15|P|Tam Bình
26809|15|P|Hiệp Bình
26824|15|P|Thủ Đức
26833|15|P|Long Bình
26842|15|P|Tăng Nhơn Phú
26848|15|P|Phước Long
26857|15|P|Long Phước
26860|15|P|Long Trường
26876|15|P|An Nhơn
26878|15|P|An Hội Đông
26882|15|P|An Hội Tây
26884|15|P|Gò Vấp
26890|15|P|Hạnh Thông
26898|15|P|Thông Tây Hội
26905|15|P|Bình Lợi Trung
26911|15|P|Bình Quới
26929|15|P|Bình Thạnh
26944|15|P|Gia Định
26956|15|P|Thạnh Mỹ Tây
26968|15|P|Tân Sơn Nhất
26977|15|P|Tân Sơn Hoà
26983|15|P|Bảy Hiền
26995|15|P|Tân Hoà
27004|15|P|Tân Bình
27007|15|P|Tân Sơn
27013|15|P|Tây Thạnh
27019|15|P|Tân Sơn Nhì
27022|15|P|Phú Thọ Hoà
27028|15|P|Phú Thạnh
27031|15|P|Tân Phú
27043|15|P|Đức Nhuận
27058|15|P|Cầu Kiệu
27073|15|P|Phú Nhuận
27094|15|P|An Khánh
27097|15|P|Bình Trưng
27112|15|P|Cát Lái
27139|15|P|Xuân Hoà
27142|15|P|Nhiêu Lộc
27154|15|P|Bàn Cờ
27163|15|P|Hoà Hưng
27169|15|P|Diên Hồng
27190|15|P|Vườn Lài
27211|15|P|Hoà Bình
27226|15|P|Phú Thọ
27232|15|P|Bình Thới
27238|15|P|Minh Phụng
27259|15|P|Xóm Chiếu
27265|15|P|Khánh Hội
27286|15|P|Vĩnh Hội
27301|15|P|Chợ Quán
27316|15|P|An Đông
27343|15|P|Chợ Lớn
27349|15|P|Phú Lâm
27364|15|P|Bình Phú
27367|15|P|Bình Tây
27373|15|P|Bình Tiên
27418|15|P|Chánh Hưng
27424|15|P|Bình Đông
27427|15|P|Phú Định
27439|15|P|Bình Hưng Hoà
27442|15|P|Bình Tân
27448|15|P|Bình Trị Đông
27457|15|P|Tân Tạo
27460|15|P|An Lạc
27475|15|P|Tân Hưng
27478|15|P|Tân Thuận
27484|15|P|Phú Thuận
27487|15|P|Tân Mỹ
27496|15|X|Tân An Hội
27508|15|X|An Nhơn Tây
27511|15|X|Nhuận Đức
27526|15|X|Thái Mỹ
27541|15|X|Phú Hoà Đông
27544|15|X|Bình Mỹ
27553|15|X|Củ Chi
27559|15|X|Hóc Môn
27568|15|X|Đông Thạnh
27577|15|X|Xuân Thới Sơn
27592|15|X|Bà Điểm
27595|15|X|Tân Nhựt
27601|15|X|Vĩnh Lộc
27604|15|X|Tân Vĩnh Lộc
27610|15|X|Bình Lợi
27619|15|X|Bình Hưng
27628|15|X|Hưng Long
27637|15|X|Bình Chánh
27655|15|X|Nhà Bè
27658|15|X|Hiệp Phước
27664|15|X|Cần Giờ
27667|15|X|Bình Khánh
27673|15|X|An Thới Đông
27676|15|X|Thạnh An
25459|34|P|Tân Ninh
25480|34|P|Bình Minh
25486|34|X|Tân Biên
25489|34|X|Tân Lập
25498|34|X|Thạnh Bình
25510|34|X|Trà Vong
25516|34|X|Tân Châu
25522|34|X|Tân Đông
25525|34|X|Tân Hội
25531|34|X|Tân Hoà
25534|34|X|Tân Thành
25549|34|X|Tân Phú
25552|34|X|Dương Minh Châu
25567|34|P|Ninh Thạnh
25573|34|X|Cầu Khởi
25579|34|X|Lộc Ninh
25585|34|X|Châu Thành
25588|34|X|Hảo Đước
25591|34|X|Phước Vinh
25606|34|X|Hoà Hội
25621|34|X|Ninh Điền
25630|34|P|Long Hoa
25633|34|P|Thanh Điền
25645|34|P|Hoà Thành
25654|34|P|Gò Dầu
25657|34|X|Thạnh Đức
25663|34|X|Phước Thạnh
25666|34|X|Truông Mít
25672|34|P|Gia Lộc
25681|34|X|Bến Cầu
25684|34|X|Long Chữ
25702|34|X|Long Thuận
25708|34|P|Trảng Bàng
25711|34|X|Hưng Thuận
25729|34|X|Phước Chỉ
25732|34|P|An Tịnh
27694|34|P|Long An
27712|34|P|Tân An
27715|34|P|Khánh Hậu
27721|34|X|Tân Hưng
27727|34|X|Hưng Điền
27736|34|X|Vĩnh Thạnh
27748|34|X|Vĩnh Châu
27757|34|X|Vĩnh Hưng
27763|34|X|Khánh Hưng
27775|34|X|Tuyên Bình
27787|34|P|Kiến Tường
27793|34|X|Bình Hiệp
27811|34|X|Bình Hoà
27817|34|X|Tuyên Thạnh
27823|34|X|Mộc Hoá
27826|34|X|Tân Thạnh
27838|34|X|Nhơn Hoà Lập
27841|34|X|Hậu Thạnh
27856|34|X|Nhơn Ninh
27865|34|X|Thạnh Hoá
27868|34|X|Bình Thành
27877|34|X|Thạnh Phước
27889|34|X|Tân Tây
27898|34|X|Đông Thành
27907|34|X|Mỹ Quý
27925|34|X|Đức Huệ
27931|34|X|Hậu Nghĩa
27937|34|X|Đức Hoà
27943|34|X|An Ninh
27952|34|X|Hiệp Hoà
27964|34|X|Đức Lập
27976|34|X|Mỹ Hạnh
27979|34|X|Hoà Khánh
27991|34|X|Bến Lức
27994|34|X|Thạnh Lợi
28003|34|X|Lương Hoà
28015|34|X|Bình Đức
28018|34|X|Mỹ Yên
28036|34|X|Thủ Thừa
28051|34|X|Mỹ Thạnh
28066|34|X|Mỹ An
28072|34|X|Tân Long
28075|34|X|Tân Trụ
28087|34|X|Nhựt Tảo
28093|34|X|Vàm Cỏ
28108|34|X|Cần Đước
28114|34|X|Rạch Kiến
28126|34|X|Long Cang
28132|34|X|Mỹ Lệ
28138|34|X|Tân Lân
28144|34|X|Long Hựu
28159|34|X|Cần Giuộc
28165|34|X|Phước Lý
28177|34|X|Mỹ Lộc
28201|34|X|Phước Vĩnh Tây
28207|34|X|Tân Tập
28210|34|X|Tầm Vu
28222|34|X|Vĩnh Công
28225|34|X|Thuận Mỹ
28243|34|X|An Lục Long
28249|31|P|Đạo Thạnh
28261|31|P|Mỹ Tho
28270|31|P|Thới Sơn
28273|31|P|Mỹ Phong
28285|31|P|Trung An
28297|31|P|Long Thuận
28306|31|P|Gò Công
28315|31|P|Bình Xuân
28321|31|X|Tân Phước 1
28327|31|X|Tân Phước 2
28336|31|X|Hưng Thạnh
28345|31|X|Tân Phước 3
28360|31|X|Cái Bè
28366|31|X|Hậu Mỹ
28378|31|X|Mỹ Thiện
28393|31|X|Hội Cư
28405|31|X|Mỹ Đức Tây
28414|31|X|Mỹ Lợi
28426|31|X|Thanh Hưng
28429|31|X|An Hữu
28435|31|P|Mỹ Phước Tây
28436|31|P|Thanh Hoà
28439|31|P|Cai Lậy
28444|31|X|Thạnh Phú
28456|31|X|Mỹ Thành
28468|31|X|Tân Phú
28471|31|X|Bình Phú
28477|31|P|Nhị Quý
28501|31|X|Hiệp Đức
28504|31|X|Long Tiên
28516|31|X|Ngũ Hiệp
28519|31|X|Châu Thành
28525|31|X|Tân Hương
28537|31|X|Long Hưng
28543|31|X|Long Định
28564|31|X|Bình Trưng
28576|31|X|Vĩnh Kim
28582|31|X|Kim Sơn
28594|31|X|Chợ Gạo
28603|31|X|Mỹ Tịnh An
28615|31|X|Lương Hoà Lạc
28627|31|X|Tân Thuận Bình
28633|31|X|An Thạnh Thuỷ
28648|31|X|Bình Ninh
28651|31|X|Vĩnh Bình
28660|31|X|Đồng Sơn
28663|31|X|Phú Thành
28678|31|X|Vĩnh Hựu
28687|31|X|Long Bình
28693|31|X|Tân Thới
28696|31|X|Tân Phú Đông
28702|31|X|Tân Hoà
28720|31|X|Gia Thuận
28723|31|X|Tân Đông
28729|31|P|Sơn Qui
28738|31|X|Tân Điền
28747|31|X|Gò Công Đông
29869|31|P|Cao Lãnh
29884|31|P|Mỹ Ngãi
29888|31|P|Mỹ Trà
29905|31|P|Sa Đéc
29926|31|X|Tân Hồng
29929|31|X|Tân Hộ Cơ
29938|31|X|Tân Thành
29944|31|X|An Phước
29954|31|P|An Bình
29955|31|P|Hồng Ngự
29971|31|X|Thường Phước
29978|31|P|Thường Lạc
29983|31|X|Long Khánh
29992|31|X|Long Phú Thuận
30001|31|X|Tràm Chim
30010|31|X|Tam Nông
30019|31|X|An Hoà
30025|31|X|Phú Cường
30028|31|X|An Long
30034|31|X|Phú Thọ
30037|31|X|Tháp Mười
30043|31|X|Phương Thịnh
30046|31|X|Trường Xuân
30055|31|X|Mỹ Quí
30061|31|X|Đốc Binh Kiều
30073|31|X|Thanh Mỹ
30076|31|X|Mỹ Thọ
30085|31|X|Ba Sao
30088|31|X|Phong Mỹ
30112|31|X|Mỹ Hiệp
30118|31|X|Bình Hàng Trung
30130|31|X|Thanh Bình
30154|31|X|Tân Long
30157|31|X|Tân Thạnh
30163|31|X|Bình Thành
30169|31|X|Lấp Vò
30178|31|X|Mỹ An Hưng
30184|31|X|Tân Khánh Trung
30208|31|X|Hoà Long
30214|31|X|Tân Dương
30226|31|X|Lai Vung
30235|31|X|Phong Hoà
30244|31|X|Phú Hựu
30253|31|X|Tân Nhuận Đông
30259|31|X|Tân Phú Trung
28756|18|P|Phú Khương
28777|18|P|An Hội
28783|18|P|Sơn Đông
28789|18|P|Bến Tre
28807|18|X|Giao Long
28810|18|X|Phú Túc
28840|18|X|Tân Phú
28858|18|P|Phú Tân
28861|18|X|Tiên Thuỷ
28870|18|X|Chợ Lách
28879|18|X|Phú Phụng
28894|18|X|Vĩnh Thành
28901|18|X|Hưng Khánh Trung
28903|18|X|Mỏ Cày
28915|18|X|Phước Mỹ Trung
28921|18|X|Tân Thành Bình
28945|18|X|Đồng Khởi
28948|18|X|Nhuận Phú Tân
28957|18|X|An Định
28969|18|X|Thành Thới
28981|18|X|Hương Mỹ
28984|18|X|Giồng Trôm
28987|18|X|Lương Hoà
28993|18|X|Lương Phú
28996|18|X|Châu Hoà
29020|18|X|Phước Long
29029|18|X|Tân Hào
29044|18|X|Hưng Nhượng
29050|18|X|Bình Đại
29062|18|X|Phú Thuận
29077|18|X|Lộc Thuận
29083|18|X|Châu Hưng
29089|18|X|Thạnh Trị
29104|18|X|Thạnh Phước
29107|18|X|Thới Thuận
29110|18|X|Ba Tri
29122|18|X|Mỹ Chánh Hoà
29125|18|X|Bảo Thạnh
29137|18|X|Tân Xuân
29143|18|X|An Ngãi Trung
29158|18|X|An Hiệp
29167|18|X|Tân Thuỷ
29182|18|X|Thạnh Phú
29191|18|X|Quới Điền
29194|18|X|Đại Điền
29221|18|X|Thạnh Hải
29224|18|X|An Qui
29227|18|X|Thạnh Phong
29242|18|P|Trà Vinh
29254|18|P|Nguyệt Hoá
29263|18|P|Long Đức
29266|18|X|Càng Long
29275|18|X|An Trường
29278|18|X|Tân An
29287|18|X|Bình Phú
29302|18|X|Nhị Long
29308|18|X|Cầu Kè
29317|18|X|An Phú Tân
29329|18|X|Phong Thạnh
29335|18|X|Tam Ngãi
29341|18|X|Tiểu Cần
29362|18|X|Hùng Hoà
29365|18|X|Tập Ngãi
29371|18|X|Tân Hoà
29374|18|X|Châu Thành
29386|18|X|Song Lộc
29398|18|P|Hoà Thuận
29407|18|X|Hưng Mỹ
29410|18|X|Hoà Minh
29413|18|X|Long Hoà
29416|18|X|Cầu Ngang
29419|18|X|Mỹ Long
29431|18|X|Vinh Kim
29446|18|X|Nhị Trường
29455|18|X|Hiệp Mỹ
29461|18|X|Trà Cú
29467|18|X|Tập Sơn
29476|18|X|Lưu Nghiệp Anh
29489|18|X|Hàm Giang
29491|18|X|Đại An
29497|18|X|Đôn Châu
29506|18|X|Long Hiệp
29512|18|P|Duyên Hải
29513|18|X|Long Thành
29516|18|P|Trường Long Hoà
29518|18|X|Long Hữu
29530|18|X|Ngũ Lạc
29533|18|X|Long Vĩnh
29536|18|X|Đông Hải
29551|18|P|Long Châu
29557|18|P|Phước Hậu
29566|18|P|Tân Ngãi
29584|18|X|An Bình
29590|18|P|Thanh Đức
29593|18|P|Tân Hạnh
29602|18|X|Long Hồ
29611|18|X|Phú Quới
29623|18|X|Nhơn Phú
29638|18|X|Bình Phước
29641|18|X|Cái Nhum
29653|18|X|Tân Long Hội
29659|18|X|Trung Thành
29668|18|X|Quới An
29677|18|X|Quới Thiện
29683|18|X|Trung Hiệp
29698|18|X|Trung Ngãi
29701|18|X|Hiếu Phụng
29713|18|X|Hiếu Thành
29719|18|X|Tam Bình
29728|18|X|Cái Ngang
29734|18|X|Hoà Hiệp
29740|18|X|Song Phú
29767|18|X|Ngãi Tứ
29770|18|P|Cái Vồn
29771|18|P|Bình Minh
29785|18|X|Tân Lược
29788|18|X|Mỹ Thuận
29800|18|X|Tân Quới
29812|18|P|Đông Thành
29821|18|X|Trà Ôn
29830|18|X|Hoà Bình
29836|18|X|Trà Côn
29845|18|X|Vĩnh Xuân
29857|18|X|Lục Sĩ Thành
30292|27|P|Bình Đức
30301|27|P|Mỹ Thới
30307|27|P|Long Xuyên
30313|27|X|Mỹ Hoà Hưng
30316|27|P|Châu Đốc
30325|27|P|Vĩnh Tế
30337|27|X|An Phú
30341|27|X|Khánh Bình
30346|27|X|Nhơn Hội
30352|27|X|Phú Hữu
30367|27|X|Vĩnh Hậu
30376|27|P|Tân Châu
30377|27|P|Long Phú
30385|27|X|Vĩnh Xương
30388|27|X|Tân An
30403|27|X|Châu Phong
30406|27|X|Phú Tân
30409|27|X|Chợ Vàm
30421|27|X|Phú Lâm
30430|27|X|Hoà Lạc
30436|27|X|Phú An
30445|27|X|Bình Thạnh Đông
30463|27|X|Châu Phú
30469|27|X|Mỹ Đức
30478|27|X|Vĩnh Thạnh Trung
30481|27|X|Thạnh Mỹ Tây
30487|27|X|Bình Mỹ
30502|27|P|Thới Sơn
30505|27|P|Chi Lăng
30520|27|P|Tịnh Biên
30526|27|X|An Cư
30538|27|X|Núi Cấm
30544|27|X|Tri Tôn
30547|27|X|Ba Chúc
30568|27|X|Vĩnh Gia
30577|27|X|Ô Lâm
30580|27|X|Cô Tô
30589|27|X|An Châu
30595|27|X|Cần Đăng
30604|27|X|Vĩnh An
30607|27|X|Bình Hoà
30619|27|X|Vĩnh Hanh
30628|27|X|Chợ Mới
30631|27|X|Long Điền
30643|27|X|Cù Lao Giêng
30658|27|X|Nhơn Mỹ
30664|27|X|Long Kiến
30673|27|X|Hội An
30682|27|X|Thoại Sơn
30685|27|X|Phú Hoà
30688|27|X|Óc Eo
30691|27|X|Tây Phú
30697|27|X|Vĩnh Trạch
30709|27|X|Định Mỹ
30742|27|P|Rạch Giá
30760|27|P|Vĩnh Thông
30766|27|P|Tô Châu
30769|27|P|Hà Tiên
30781|27|X|Tiên Hải
30787|27|X|Kiên Lương
30790|27|X|Hoà Điền
30793|27|X|Vĩnh Điều
30796|27|X|Giang Thành
30811|27|X|Sơn Hải
30814|27|X|Hòn Nghệ
30817|27|X|Hòn Đất
30823|27|X|Bình Sơn
30826|27|X|Bình Giang
30835|27|X|Sơn Kiên
30838|27|X|Mỹ Thuận
30850|27|X|Tân Hiệp
30856|27|X|Tân Hội
30874|27|X|Thạnh Đông
30880|27|X|Châu Thành
30886|27|X|Thạnh Lộc
30898|27|X|Bình An
30904|27|X|Giồng Riềng
30910|27|X|Thạnh Hưng
30928|27|X|Ngọc Chúc
30934|27|X|Hoà Hưng
30943|27|X|Long Thạnh
30949|27|X|Hoà Thuận
30952|27|X|Gò Quao
30958|27|X|Định Hoà
30970|27|X|Vĩnh Hoà Hưng
30982|27|X|Vĩnh Tuy
30985|27|X|An Biên
30988|27|X|Tây Yên
31006|27|X|Đông Thái
31012|27|X|Vĩnh Hoà
31018|27|X|An Minh
31024|27|X|Đông Hoà
31027|27|X|U Minh Thượng
31031|27|X|Tân Thạnh
31036|27|X|Đông Hưng
31042|27|X|Vân Khánh
31051|27|X|Vĩnh Phong
31064|27|X|Vĩnh Bình
31069|27|X|Vĩnh Thuận
31078|27|D|Phú Quốc
31105|27|D|Thổ Châu
31108|27|D|Kiên Hải
31120|13|P|Cái Khế
31135|13|P|Ninh Kiều
31147|13|P|Tân An
31150|13|P|An Bình
31153|13|P|Ô Môn
31157|13|P|Thới Long
31162|13|P|Phước Thới
31168|13|P|Bình Thuỷ
31174|13|P|Thới An Đông
31183|13|P|Long Tuyền
31186|13|P|Cái Răng
31201|13|P|Hưng Phú
31207|13|P|Thốt Nốt
31213|13|P|Tân Lộc
31217|13|P|Trung Nhứt
31228|13|P|Thuận Hưng
31231|13|X|Thạnh An
31232|13|X|Vĩnh Thạnh
31237|13|X|Vĩnh Trinh
31246|13|X|Thạnh Quới
31249|13|X|Thạnh Phú
31255|13|X|Trung Hưng
31258|13|X|Thới Lai
31261|13|X|Cờ Đỏ
31264|13|X|Thới Hưng
31273|13|X|Đông Hiệp
31282|13|X|Đông Thuận
31288|13|X|Trường Thành
31294|13|X|Trường Xuân
31299|13|X|Phong Điền
31309|13|X|Trường Long
31315|13|X|Nhơn Ái
31321|13|P|Vị Thanh
31333|13|P|Vị Tân
31338|13|X|Hoả Lựu
31340|13|P|Ngã Bảy
31342|13|X|Tân Hoà
31348|13|X|Trường Long Tây
31360|13|X|Thạnh Xuân
31366|13|X|Châu Thành
31369|13|X|Đông Phước
31378|13|X|Phú Hữu
31393|13|X|Hoà An
31396|13|X|Hiệp Hưng
31399|13|X|Tân Bình
31408|13|X|Thạnh Hoà
31411|13|P|Đại Thành
31420|13|X|Phụng Hiệp
31426|13|X|Phương Bình
31432|13|X|Tân Phước Hưng
31441|13|X|Vị Thuỷ
31453|13|X|Vĩnh Thuận Đông
31459|13|X|Vĩnh Tường
31465|13|X|Vị Thanh 1
31471|13|P|Long Mỹ
31473|13|P|Long Bình
31480|13|P|Long Phú 1
31489|13|X|Vĩnh Viễn
31492|13|X|Lương Tâm
31495|13|X|Xà Phiên
31507|13|P|Sóc Trăng
31510|13|P|Phú Lợi
31528|13|X|Kế Sách
31531|13|X|An Lạc Thôn
31537|13|X|Phong Nẫm
31540|13|X|Thới An Hội
31552|13|X|Nhơn Mỹ
31561|13|X|Đại Hải
31567|13|X|Mỹ Tú
31569|13|X|Phú Tâm
31570|13|X|Hồ Đắc Kiện
31579|13|X|Long Hưng
31582|13|X|Thuận Hoà
31591|13|X|Mỹ Hương
31594|13|X|An Ninh
31603|13|X|Mỹ Phước
31615|13|X|An Thạnh
31633|13|X|Cù Lao Dung
31639|13|X|Long Phú
31645|13|X|Đại Ngãi
31654|13|X|Trường Khánh
31666|13|X|Tân Thạnh
31673|13|X|Trần Đề
31675|13|X|Liêu Tú
31679|13|X|Lịch Hội Thượng
31684|13|P|Mỹ Xuyên
31687|13|X|Tài Văn
31699|13|X|Thạnh Thới An
31708|13|X|Nhu Gia
31717|13|X|Hoà Tú
31723|13|X|Ngọc Tố
31726|13|X|Gia Hoà
31732|13|P|Ngã Năm
31741|13|X|Tân Long
31753|13|P|Mỹ Quới
31756|13|X|Phú Lộc
31759|13|X|Lâm Tân
31777|13|X|Vĩnh Lợi
31783|13|P|Vĩnh Châu
31789|13|P|Khánh Hoà
31795|13|X|Vĩnh Hải
31804|13|P|Vĩnh Phước
31810|13|X|Lai Hoà
31825|30|P|Bạc Liêu
31834|30|P|Vĩnh Trạch
31840|30|P|Hiệp Thành
31843|30|X|Hồng Dân
31849|30|X|Ninh Quới
31858|30|X|Vĩnh Lộc
31864|30|X|Ninh Thạnh Lợi
31867|30|X|Phước Long
31876|30|X|Vĩnh Phước
31882|30|X|Vĩnh Thanh
31885|30|X|Phong Hiệp
31891|30|X|Hoà Bình
31894|30|X|Châu Thới
31900|30|X|Vĩnh Lợi
31906|30|X|Hưng Hội
31918|30|X|Vĩnh Mỹ
31927|30|X|Vĩnh Hậu
31942|30|P|Giá Rai
31951|30|P|Láng Tròn
31957|30|X|Phong Thạnh
31972|30|X|Gành Hào
31975|30|X|Đông Hải
31985|30|X|Long Điền
31988|30|X|An Trạch
31993|30|X|Định Thành
32002|30|P|An Xuyên
32014|30|P|Lý Văn Lâm
32025|30|P|Tân Thành
32041|30|P|Hoà Thành
32044|30|X|Nguyễn Phích
32047|30|X|U Minh
32059|30|X|Khánh An
32062|30|X|Khánh Lâm
32065|30|X|Thới Bình
32069|30|X|Biển Bạch
32071|30|X|Trí Phải
32083|30|X|Tân Lộc
32092|30|X|Hồ Thị Kỷ
32095|30|X|Trần Văn Thời
32098|30|X|Sông Đốc
32104|30|X|Đá Bạc
32110|30|X|Khánh Bình
32119|30|X|Khánh Hưng
32128|30|X|Cái Nước
32134|30|X|Lương Thế Trân
32137|30|X|Tân Hưng
32140|30|X|Hưng Mỹ
32152|30|X|Đầm Dơi
32155|30|X|Tạ An Khương
32161|30|X|Trần Phán
32167|30|X|Tân Thuận
32182|30|X|Quách Phẩm
32185|30|X|Thanh Tùng
32188|30|X|Tân Tiến
32191|30|X|Năm Căn
32201|30|X|Đất Mới
32206|30|X|Tam Giang
32212|30|X|Cái Đôi Vàm
32214|30|X|Phú Mỹ
32218|30|X|Phú Tân
32227|30|X|Nguyễn Việt Khái
32236|30|X|Tân Ân
32244|30|X|Phan Ngọc Hiển
32248|30|X|Đất Mũi$w$, E'\n') AS l
WHERE l <> ''
ON CONFLICT (ward_code) DO UPDATE SET province_id = EXCLUDED.province_id, ward_name = EXCLUDED.ward_name,
  ward_type = EXCLUDED.ward_type;
