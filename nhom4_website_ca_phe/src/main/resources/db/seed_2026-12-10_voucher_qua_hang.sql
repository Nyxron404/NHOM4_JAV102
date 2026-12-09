-- =====================================================================
-- Seed 2026-12-10: chiến dịch voucher QUÀ HẠNG + QUÀ ĐĂNG KÝ theo bảng ví dụ đã chốt
-- (tài liệu "Khách hàng: nghiệp vụ và cách thực hiện", mục Hạng thành viên).
-- Chạy SAU migration_2026-12-09_khach_hang_voucher.sql. Chạy được nhiều lần (ON CONFLICT).
--
-- Giả định (tài liệu chưa ghi, chủ sửa được ở trang Voucher):
--   * Chiến dịch chạy tới hết 31/12/2027; mã quà dùng trong 90 ngày kể từ lúc phát (mã chào mừng 30 ngày).
--   * Kim Cương (10%), Thách Đấu (15%) không ghi mức trần: tạm 150.000đ và 400.000đ (giảm % bắt buộc có trần).
--   * Quà "tặng túi" (Bạch Kim 250g, Kim Cương / Đại Cao Thủ / Thách Đấu 500g) cần chủ CHỌN BIẾN THỂ:
--     không tạo ở đây; chủ tạo chiến dịch Tặng túi, nguồn Quà lên hạng, rồi gắn ở "Quà theo hạng".
-- =====================================================================
BEGIN;

INSERT INTO voucher_campaigns (campaign_code, campaign_name, code_type, source, discount_type, discount_value,
                               max_discount, min_order, starts_at, ends_at, valid_days_after_issue, status, created_by)
SELECT v.code, v.name, 'PERSONAL', v.source, v.dtype, v.val, v.maxd, v.minord,
       now(), TIMESTAMPTZ '2027-12-31 23:59:59+07', v.days, 'ACTIVE',
       (SELECT u.user_id FROM users u JOIN roles r ON r.role_id = u.role_id
         WHERE r.role_code = 'OWNER' ORDER BY u.user_id LIMIT 1)
FROM (VALUES
  ('CHAO_MUNG',     'Chào mừng thành viên mới: giảm 5%, tối đa 30.000đ', 'WELCOME',     'PERCENT',  5::numeric,  30000::numeric,  0::numeric,      30::smallint),
  ('QUA_DONG',      'Quà hạng Đồng: giảm 20.000đ cho đơn từ 200.000đ',   'TIER_REWARD', 'AMOUNT',  20000,        NULL,            200000,          90),
  ('QUA_BAC',       'Quà hạng Bạc: giảm 50.000đ cho đơn từ 300.000đ',    'TIER_REWARD', 'AMOUNT',  50000,        NULL,            300000,          90),
  ('QUA_VANG',      'Quà hạng Vàng: giảm 8%, tối đa 80.000đ',            'TIER_REWARD', 'PERCENT', 8,            80000,           0,               90),
  ('QUA_LUC_BAO',   'Quà hạng Lục Bảo: giảm 10%, tối đa 150.000đ',       'TIER_REWARD', 'PERCENT', 10,           150000,          0,               90),
  ('QUA_KIM_CUONG', 'Quà hạng Kim Cương: giảm 10%, tối đa 150.000đ',     'TIER_REWARD', 'PERCENT', 10,           150000,          0,               90),
  ('QUA_CAO_THU',   'Quà hạng Cao Thủ: giảm 12%, tối đa 250.000đ',       'TIER_REWARD', 'PERCENT', 12,           250000,          0,               90),
  ('QUA_DAI_CAO_THU','Quà hạng Đại Cao Thủ: giảm 12%, tối đa 250.000đ',  'TIER_REWARD', 'PERCENT', 12,           250000,          0,               90),
  ('QUA_THACH_DAU', 'Quà hạng Thách Đấu: giảm 15%, tối đa 400.000đ',     'TIER_REWARD', 'PERCENT', 15,           400000,          0,               90)
) AS v(code, name, source, dtype, val, maxd, minord, days)
ON CONFLICT (campaign_code) DO NOTHING;

-- Hạng -> chiến dịch, số mã phát ("dùng 2 lần" = 2 mã)
INSERT INTO tier_rewards (tier_id, campaign_id, quantity)
SELECT t.tier_id, c.campaign_id, x.qty
FROM (VALUES ('BRONZE','QUA_DONG',1), ('SILVER','QUA_BAC',1), ('GOLD','QUA_VANG',1),
             ('EMERALD','QUA_LUC_BAO',2), ('DIAMOND','QUA_KIM_CUONG',2), ('MASTER','QUA_CAO_THU',3),
             ('GRANDMASTER','QUA_DAI_CAO_THU',3), ('CHALLENGER','QUA_THACH_DAU',4)) AS x(tier, camp, qty)
JOIN membership_tiers t   ON t.tier_code = x.tier
JOIN voucher_campaigns c  ON c.campaign_code = x.camp
ON CONFLICT (tier_id, campaign_id) DO NOTHING;

COMMIT;
