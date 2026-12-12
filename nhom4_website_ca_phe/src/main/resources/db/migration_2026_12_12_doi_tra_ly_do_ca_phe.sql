-- Bước 09 (12/12): đổi trả theo đặc thù cà phê
--   WRONG_GRIND  = Sai cỡ xay: chỉ túi xay sẵn còn niêm, chỉ ĐỔI (sang cỡ đúng / nguyên hạt). Lỗi tư vấn, không phải lỗi hàng.
--   ADULTERATION = Nghi trộn tạp chất: túi vào kho hàng lỗi, phiếu luôn chờ chủ duyệt, bắt buộc ghi chú.
-- Xay sẵn đã mở chỉ nhận khi lý do là lỗi hàng (DEFECT / ADULTERATION) - kiểm ở SalesReturnDAO.
ALTER TABLE sales_returns DROP CONSTRAINT IF EXISTS sales_returns_reason_code_check;
ALTER TABLE sales_returns ADD CONSTRAINT sales_returns_reason_code_check
    CHECK (reason_code IS NULL OR reason_code IN ('CHANGE_MIND', 'EXPIRED', 'DEFECT', 'WRONG_GRIND', 'ADULTERATION', 'OTHER'));
