-- 14/12/2026: nhân viên tạo tài khoản thành viên hộ khách tại quầy (patch 61)
-- Nhân viên nhập SĐT + tên, SMS OTP gửi tới khách, khách đọc mã cho nhân viên nhập.
-- Tài khoản tạo tại quầy CHƯA có mật khẩu: khách tự đặt bằng "Quên mật khẩu" (OTP) ở trang thành viên.
-- Chạy lại nhiều lần được.

-- 1. Cho phép tài khoản chưa có mật khẩu
ALTER TABLE customer_accounts ALTER COLUMN password_hash DROP NOT NULL;

-- 2. Ai tạo: NULL = khách tự đăng ký trên web, có giá trị = nhân viên tạo tại quầy
ALTER TABLE customer_accounts ADD COLUMN IF NOT EXISTS created_by_user_id INTEGER REFERENCES users(user_id);
COMMENT ON COLUMN customer_accounts.created_by_user_id IS 'Nhân viên tạo hộ tại quầy; NULL = khách tự đăng ký';

-- 3. Cách ghi nhận đồng ý: thêm COUNTER (nhân viên hỏi và tích thay khách tại quầy; cột method tối đa 12 ký tự)
ALTER TABLE customer_consents DROP CONSTRAINT IF EXISTS customer_consents_method_check;
ALTER TABLE customer_consents ADD CONSTRAINT customer_consents_method_check
    CHECK (method IN ('WEB_SIGNUP', 'WEB_PROFILE', 'COUNTER'));

-- 4. Mục đích OTP mới COUNTER_REG (tin nhắn ghi rõ "đọc mã cho nhân viên")
ALTER TABLE customer_otps DROP CONSTRAINT IF EXISTS customer_otps_purpose_check;
ALTER TABLE customer_otps ADD CONSTRAINT customer_otps_purpose_check
    CHECK (purpose IN ('REGISTER', 'RESET_PW', 'CHANGE_PHONE', 'RETURN', 'COUNTER_REG'));
