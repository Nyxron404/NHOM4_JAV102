-- 12/12 B7 Voucher theo lịch lễ Việt Nam (quà = voucher cá nhân cho thành viên)
-- Mỗi ngày lễ có 1 mẫu (mức giảm, phát trước bao nhiêu ngày, kéo dài bao lâu). Đến hạn, job tạo chiến dịch
-- nguồn HOLIDAY (mã cá nhân) ở trạng thái Nháp + báo chủ; chủ kiểm tra rồi kích hoạt và Phát cho khách.
-- Mẫu bật "Tự phát" thì job tự kích hoạt và phát luôn. Chỉ phát cho khách đang đồng ý nhận khuyến mãi (PROMOTION).

CREATE TABLE IF NOT EXISTS holidays (
    holiday_id      SMALLINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    holiday_code    VARCHAR(20)  NOT NULL UNIQUE,
    holiday_name    VARCHAR(100) NOT NULL,
    calendar        VARCHAR(5)   NOT NULL CHECK (calendar IN ('SOLAR', 'LUNAR')),
    month           SMALLINT     NOT NULL CHECK (month BETWEEN 1 AND 12),
    day             SMALLINT     NOT NULL CHECK (day BETWEEN 1 AND 31),
    lead_days       SMALLINT     NOT NULL DEFAULT 7  CHECK (lead_days BETWEEN 0 AND 60),
    duration_days   SMALLINT     NOT NULL DEFAULT 2  CHECK (duration_days BETWEEN 0 AND 30),
    discount_type   VARCHAR(10)  NOT NULL DEFAULT 'PERCENT' CHECK (discount_type IN ('PERCENT', 'AMOUNT')),
    discount_value  NUMERIC(12,2) NOT NULL CHECK (discount_value > 0),
    max_discount    NUMERIC(12,0),
    min_order       NUMERIC(12,0) NOT NULL DEFAULT 0 CHECK (min_order >= 0),
    auto_issue      BOOLEAN      NOT NULL DEFAULT false,
    is_active       BOOLEAN      NOT NULL DEFAULT true,
    CONSTRAINT ck_holiday_value CHECK (discount_type = 'AMOUNT' OR (discount_value <= 100 AND max_discount > 0))
);
COMMENT ON TABLE holidays IS '12/12 Lịch lễ Việt Nam + mẫu voucher quà lễ (âm lịch đổi sang dương bằng LunarCalendar)';

CREATE TABLE IF NOT EXISTS holiday_campaigns (
    holiday_id   SMALLINT NOT NULL REFERENCES holidays(holiday_id),
    year         SMALLINT NOT NULL,
    holiday_date DATE     NOT NULL,
    campaign_id  INT      UNIQUE REFERENCES voucher_campaigns(campaign_id) ON DELETE SET NULL,  -- NULL = chủ đã xóa nháp, không tạo lại
    PRIMARY KEY (holiday_id, year)
);
COMMENT ON TABLE holiday_campaigns IS '12/12 Chiến dịch voucher đã tạo cho từng lễ từng năm (không tạo trùng)';

ALTER TABLE voucher_campaigns DROP CONSTRAINT IF EXISTS voucher_campaigns_source_check;
ALTER TABLE voucher_campaigns ADD CONSTRAINT voucher_campaigns_source_check
    CHECK (source IN ('MANUAL', 'TIER_REWARD', 'WELCOME', 'HOLIDAY'));
ALTER TABLE vouchers DROP CONSTRAINT IF EXISTS vouchers_issue_reason_check;
ALTER TABLE vouchers ADD CONSTRAINT vouchers_issue_reason_check
    CHECK (issue_reason IN ('MANUAL', 'SHARED_CODE', 'TIER_UP', 'WELCOME', 'COMPENSATE', 'HOLIDAY'));

INSERT INTO holidays (holiday_code, holiday_name, calendar, month, day, lead_days, duration_days,
                      discount_type, discount_value, max_discount, min_order) VALUES
 ('TET_DUONG',   'Tết Dương lịch',            'SOLAR', 1, 1,   5, 2, 'PERCENT', 10, 50000, 0),
 ('TET_AM',      'Tết Nguyên đán',            'LUNAR', 1, 1,  21, 7, 'PERCENT', 10, 100000, 300000),
 ('VALENTINE',   'Lễ tình nhân 14/2',         'SOLAR', 2, 14,  5, 0, 'PERCENT', 10, 50000, 0),
 ('PHU_NU_QT',   'Quốc tế Phụ nữ 8/3',        'SOLAR', 3, 8,   5, 0, 'PERCENT', 10, 50000, 0),
 ('GIO_TO',      'Giỗ Tổ Hùng Vương',         'LUNAR', 3, 10,  3, 0, 'AMOUNT', 20000, NULL, 200000),
 ('THONG_NHAT',  'Giải phóng miền Nam 30/4 và Quốc tế Lao động 1/5', 'SOLAR', 4, 30, 5, 2, 'PERCENT', 10, 50000, 0),
 ('TRUNG_THU',   'Tết Trung thu',             'LUNAR', 8, 15, 14, 0, 'PERCENT', 10, 80000, 300000),
 ('QUOC_KHANH',  'Quốc khánh 2/9',            'SOLAR', 9, 2,   5, 1, 'PERCENT', 10, 50000, 0),
 ('PHU_NU_VN',   'Phụ nữ Việt Nam 20/10',     'SOLAR', 10, 20, 5, 0, 'PERCENT', 10, 50000, 0),
 ('NHA_GIAO',    'Nhà giáo Việt Nam 20/11',   'SOLAR', 11, 20, 7, 0, 'PERCENT', 10, 80000, 0),
 ('GIANG_SINH',  'Giáng sinh',                'SOLAR', 12, 25, 10, 1, 'PERCENT', 10, 50000, 0)
ON CONFLICT (holiday_code) DO NOTHING;
