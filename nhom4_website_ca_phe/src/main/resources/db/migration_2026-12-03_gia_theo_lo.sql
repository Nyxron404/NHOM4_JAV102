-- ============================================================================
-- GIÁ BÁN THEO LÔ - phần bán hàng (longdtta00178) · 03/12/2026
-- Mỗi lô nhập có giá riêng (lots.sale_price, lịch sử lot_price_histories - phần của Minh).
-- POS thêm hàng theo lô và lấy giá của lô. Một gói có thể có nhiều lô khác giá trong cùng 1 đơn,
-- nên dòng hóa đơn = gói + đơn giá: cùng giá gộp 1 dòng, khác giá tách dòng.
-- Mọi tổng tiền (quantity * unit_price), đổi/trả, báo cáo vẫn tính như cũ.
-- CHẠY SAU KHI đã deploy code mới (code cũ dùng ON CONFLICT (sales_invoice_id, package_id) sẽ lỗi).
-- ============================================================================
BEGIN;
ALTER TABLE sales_invoice_lines
    DROP CONSTRAINT IF EXISTS sales_invoice_lines_sales_invoice_id_package_id_key;
ALTER TABLE sales_invoice_lines
    ADD CONSTRAINT uq_sales_line_package_price UNIQUE (sales_invoice_id, package_id, unit_price);
COMMIT;
