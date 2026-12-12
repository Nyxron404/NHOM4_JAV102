-- 12/12 Bỏ nguồn gốc theo lô (nhập qua bên thứ 3 không có thông tin này). Giữ blend.
-- Giữ bảng/cột để không mất dữ liệu cũ, chỉ đánh dấu không dùng.
COMMENT ON TABLE coffee_sources IS 'KHÔNG DÙNG từ 12/12: nguồn gốc theo lô đã bỏ, nguồn gốc lấy theo biến thể + nhà cung cấp';
COMMENT ON COLUMN lots.source_id IS 'KHÔNG DÙNG từ 12/12';
COMMENT ON COLUMN lots.harvest_season IS 'KHÔNG DÙNG từ 12/12';
