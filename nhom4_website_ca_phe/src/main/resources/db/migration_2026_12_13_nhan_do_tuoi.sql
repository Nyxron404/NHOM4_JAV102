-- 13/12/2026 Patch 39: nhãn độ tươi STALE "Ngừng bán" -> "Quá độ tươi"
-- (chữ "Ngừng bán" giờ là trạng thái kinh doanh của sản phẩm / biến thể, tránh trùng nghĩa).
-- Chỉ đổi chữ hiển thị trong v_lot_freshness, giữ nguyên mọi cột và quy tắc. Chạy lại được.
DO $$
BEGIN
    EXECUTE 'CREATE OR REPLACE VIEW v_lot_freshness AS '
        || replace(pg_get_viewdef('v_lot_freshness'::regclass), '''Ngừng bán''::text', '''Quá độ tươi''::text');
END $$;
