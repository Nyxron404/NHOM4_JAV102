-- ============================================================================
-- MIGRATION 2026-11-28: đồng bộ quyền giữa code và database
-- Chạy lại nhiều lần không lỗi (ON CONFLICT DO NOTHING).
-- Chạy trên Supabase: SQL Editor -> dán toàn bộ file -> Run.
--
-- Lý do: code đang kiểm tra 2 quyền SALES_CONFIG (trang Cấu hình bán hàng) và
-- SALES_INVOICE_EDIT (chủ sửa mọi hóa đơn) nhưng bảng permissions chưa có,
-- nên kể cả chủ cửa hàng cũng bị chặn.
-- Quyền PRODUCT_MANAGE nay được kiểm tra thật ở API sản phẩm / biến thể / gói bán / ảnh.
-- ============================================================================
SET client_encoding = 'UTF8';

BEGIN;

INSERT INTO permissions (permission_code, permission_name, module) VALUES
    ('SALES_CONFIG',       'Cấu hình bán hàng và thông tin hóa đơn', 'Bán hàng'),
    ('SALES_INVOICE_EDIT', 'Sửa mọi hóa đơn đã xác nhận',            'Bán hàng')
ON CONFLICT (permission_code) DO NOTHING;

-- Chủ cửa hàng (OWNER) luôn có toàn bộ quyền
INSERT INTO role_permissions (role_id, permission_id)
SELECT r.role_id, p.permission_id
FROM roles r CROSS JOIN permissions p
WHERE r.role_code = 'OWNER'
ON CONFLICT DO NOTHING;

COMMIT;

-- Kiểm tra nhanh:
-- SELECT r.role_code, p.permission_code FROM role_permissions rp
-- JOIN roles r ON r.role_id = rp.role_id JOIN permissions p ON p.permission_id = rp.permission_id
-- ORDER BY 1, 2;
