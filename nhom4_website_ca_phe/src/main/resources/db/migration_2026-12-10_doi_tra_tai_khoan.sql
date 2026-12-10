-- =====================================================================
-- Migration 2026-12-10: đổi / trả CHỈ cho khách có tài khoản, đơn đã gắn tài khoản
--   Phần 1 (ĐÃ CHẠY trên Supabase 10/12): OTP mục đích RETURN + thời gian mở đổi / trả sau OTP.
--   Phần 2 (CHẠY SAU KHI ĐÃ ÁP CODE MỚI): bỏ họ tên / SĐT gõ tay trên phiếu, lấy từ tài khoản (customer_id).
-- Chạy lại nhiều lần không lỗi.
-- =====================================================================

-- Phần 1
ALTER TABLE customer_otps DROP CONSTRAINT IF EXISTS customer_otps_purpose_check;
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_purpose_check
  CHECK (purpose IN ('REGISTER', 'RESET_PW', 'CHANGE_PHONE', 'RETURN'));
INSERT INTO system_settings (setting_key, setting_value, description)
VALUES ('return.otp_unlock_minutes', '30', 'Mở khóa đổi / trả bằng OTP của khách dùng được bao nhiêu phút')
ON CONFLICT (setting_key) DO NOTHING;

-- Phần 2: tên, SĐT khách của phiếu lấy từ customers qua sales_returns.customer_id
ALTER TABLE sales_returns DROP COLUMN IF EXISTS customer_name;
ALTER TABLE sales_returns DROP COLUMN IF EXISTS customer_phone;
COMMENT ON COLUMN sales_returns.customer_id IS
  'Tài khoản khách của đơn gốc (đã xác thực OTP lúc lập phiếu). Tên, SĐT lấy từ customers';
