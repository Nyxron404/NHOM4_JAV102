-- ============================================================================
-- MIGRATION 05/12/2026 · BỎ GÓI BÁN – MÔ HÌNH 3 LỚP: SẢN PHẨM → BIẾN THỂ → LÔ
--   * Biến thể nhận thêm: grind_size_id (độ xay), weight_g (khối lượng), min_stock_level (tồn tối thiểu)
--   * Bỏ hẳn: packages (+ cột sku), package_price_histories, v_package_current_price, v_package_stock,
--             variant_grind_options (độ xay nay nằm trong biến thể)
--   * package_id -> variant_id ở: purchase_invoice_lines, sales_invoice_lines, supplier_item_mappings, notifications
--   * View mới: v_variant_stock; v_lot_stock / v_stock_value theo variant_id
--   * Giá bán chỉ nằm ở lô (lots.sale_price + lot_price_histories)
-- XÓA dữ liệu sản phẩm / lô / mọi giao dịch (đã sao lưu ở schema backup_20261205).
-- GIỮ: tài khoản, vai trò, quyền, nhân viên quầy, cấu hình, danh mục, nhà cung cấp, nhật ký đăng nhập/email.
-- Nạp dữ liệu mới: chạy tiếp seed_2026-12-05_ba-lop.sql
-- ============================================================================
BEGIN;

-- ---------------------------------------------------------------- 1. Xóa dữ liệu sản phẩm + giao dịch
TRUNCATE TABLE
  notification_reads, notifications,
  payment_gateway_logs, payment_gateway_transactions, payments,
  sales_return_images, supplier_return_lines, sales_return_lines, sales_returns, supplier_returns,
  stock_movements, stock_count_lines, stock_counts, disposal_lines, disposals,
  sales_line_allocations, sales_invoice_lines, sales_invoices,
  lot_price_histories, lots, purchase_invoice_lines, purchase_invoices,
  supplier_item_mappings, supplier_offerings, package_price_histories, packages,
  variant_grind_options, variant_images, variant_flavor_notes, variant_brew_methods,
  product_variants, qr_invalid_reports, products
RESTART IDENTITY;

DELETE FROM audit_logs
WHERE entity_type NOT IN ('users', 'operators', 'system_settings', 'payment_methods', 'roles');

-- ---------------------------------------------------------------- 2. Gỡ view / trigger phụ thuộc gói
DROP VIEW IF EXISTS v_package_current_price;
DROP VIEW IF EXISTS v_package_stock;
DROP VIEW IF EXISTS v_stock_value;
DROP VIEW IF EXISTS v_lot_stock;
DROP TRIGGER IF EXISTS allocation_same_package ON sales_line_allocations;
DROP FUNCTION IF EXISTS trg_allocation_same_package();

-- ---------------------------------------------------------------- 3. Biến thể nhận độ xay, khối lượng, tồn tối thiểu
ALTER TABLE product_variants
  ADD COLUMN grind_size_id   INT REFERENCES grind_sizes (grind_size_id),
  ADD COLUMN weight_g        INT CHECK (weight_g > 0),
  ADD COLUMN min_stock_level INT NOT NULL DEFAULT 0 CHECK (min_stock_level >= 0);

-- Đang bán / ngừng bán thì phải đủ độ xay + khối lượng (bản nháp được để trống)
ALTER TABLE product_variants
  ADD CONSTRAINT ck_variant_pack_info
  CHECK (status = 'DRAFT' OR (grind_size_id IS NOT NULL AND weight_g IS NOT NULL));

-- Chặn trùng: chỉ khi TRÙNG HẾT sản phẩm + vùng + giống + sơ chế + rang + độ xay + khối lượng
CREATE UNIQUE INDEX ux_variant_attributes
  ON product_variants (product_id, region_id, variety_id, process_id, roast_level_id, grind_size_id, weight_g)
  WHERE status <> 'DRAFT';

COMMENT ON COLUMN product_variants.grind_size_id   IS 'Độ xay của túi bán (trước đây ở packages)';
COMMENT ON COLUMN product_variants.weight_g        IS 'Khối lượng túi, gram (trước đây ở packages)';
COMMENT ON COLUMN product_variants.min_stock_level IS 'Tồn tối thiểu (túi) để báo LOW_STOCK';

-- ---------------------------------------------------------------- 4. package_id -> variant_id
-- Dòng nhập
ALTER TABLE purchase_invoice_lines DROP CONSTRAINT purchase_invoice_lines_package_id_fkey;
DROP INDEX IF EXISTS ix_pil_package;
ALTER TABLE purchase_invoice_lines RENAME COLUMN package_id TO variant_id;
ALTER TABLE purchase_invoice_lines
  ADD CONSTRAINT purchase_invoice_lines_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants (variant_id);
CREATE INDEX ix_pil_variant ON purchase_invoice_lines (variant_id);

-- Dòng bán: 1 dòng = biến thể + đơn giá (cùng giá gộp, khác giá lô thì tách dòng)
ALTER TABLE sales_invoice_lines DROP CONSTRAINT sales_invoice_lines_package_id_fkey;
ALTER TABLE sales_invoice_lines DROP CONSTRAINT uq_sales_line_package_price;
DROP INDEX IF EXISTS ix_sales_lines_package;
ALTER TABLE sales_invoice_lines RENAME COLUMN package_id TO variant_id;
ALTER TABLE sales_invoice_lines
  ADD CONSTRAINT sales_invoice_lines_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants (variant_id),
  ADD CONSTRAINT uq_sales_line_variant_price UNIQUE (sales_invoice_id, variant_id, unit_price);
CREATE INDEX ix_sales_lines_variant ON sales_invoice_lines (variant_id);

-- Mã hàng của nhà cung cấp
ALTER TABLE supplier_item_mappings DROP CONSTRAINT supplier_item_mappings_package_id_fkey;
ALTER TABLE supplier_item_mappings RENAME COLUMN package_id TO variant_id;
ALTER TABLE supplier_item_mappings
  ADD CONSTRAINT supplier_item_mappings_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants (variant_id);

-- Thông báo LOW_STOCK theo biến thể
ALTER TABLE notifications DROP CONSTRAINT ck_notif_target;
ALTER TABLE notifications DROP CONSTRAINT notifications_package_id_fkey;
DROP INDEX IF EXISTS ux_notif_once_per_day;
ALTER TABLE notifications RENAME COLUMN package_id TO variant_id;
ALTER TABLE notifications
  ADD CONSTRAINT notifications_variant_id_fkey FOREIGN KEY (variant_id) REFERENCES product_variants (variant_id),
  ADD CONSTRAINT ck_notif_target CHECK (
       (notification_type = 'LOW_STOCK' AND variant_id IS NOT NULL AND lot_id IS NULL AND sales_return_id IS NULL)
    OR (notification_type IN ('NEAR_EXPIRY', 'EXPIRED') AND lot_id IS NOT NULL AND variant_id IS NULL AND sales_return_id IS NULL)
    OR (notification_type IN ('RETURN_REQ', 'DEFECT_ITEM') AND sales_return_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL));
CREATE UNIQUE INDEX ux_notif_once_per_day ON notifications (
  notification_type, COALESCE(lot_id, 0), COALESCE(variant_id, 0), COALESCE(sales_return_id, 0),
  ((created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date));

-- ---------------------------------------------------------------- 5. Bỏ gói bán + giá gói + độ xay cho phép
DROP TABLE package_price_histories;
DROP TABLE packages;
DROP TABLE variant_grind_options;

-- ---------------------------------------------------------------- 6. View tồn kho theo biến thể
CREATE VIEW v_lot_stock AS
SELECT l.lot_id,
       l.lot_code,
       pil.variant_id,
       l.roast_date,
       l.expiry_date,
       pil.unit_cost,
       l.sale_price,
       COALESCE(m.qty, 0) AS quantity_on_hand,
       COALESCE(h.qty, 0) AS defective_hold_qty,
       COALESCE(m.qty, 0) AS sellable_qty
FROM lots l
JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
LEFT JOIN (SELECT lot_id, SUM(quantity_change) AS qty FROM stock_movements GROUP BY lot_id) m ON m.lot_id = l.lot_id
LEFT JOIN (SELECT a.lot_id, SUM(rl.quantity) AS qty
           FROM sales_return_lines rl
           JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
           JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
           WHERE rl.defect_status = 'HOLD'
           GROUP BY a.lot_id) h ON h.lot_id = l.lot_id;

CREATE VIEW v_variant_stock AS
SELECT v.variant_id,
       v.variant_code,
       v.min_stock_level,
       COALESCE(SUM(s.quantity_on_hand), 0) AS quantity_on_hand,
       COALESCE(SUM(s.quantity_on_hand), 0) <= v.min_stock_level AS is_low_stock
FROM product_variants v
LEFT JOIN v_lot_stock s ON s.variant_id = v.variant_id
GROUP BY v.variant_id;

CREATE VIEW v_stock_value AS
SELECT variant_id,
       SUM(quantity_on_hand) FILTER (WHERE quantity_on_hand > 0) AS quantity_on_hand,
       COALESCE(SUM(quantity_on_hand * unit_cost) FILTER (WHERE quantity_on_hand > 0), 0) AS stock_value
FROM v_lot_stock
GROUP BY variant_id;

-- ---------------------------------------------------------------- 7. Lô cấp cho dòng bán phải cùng biến thể
CREATE FUNCTION trg_allocation_same_variant() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF (SELECT variant_id FROM sales_invoice_lines WHERE sales_line_id = NEW.sales_line_id)
     <> (SELECT pil.variant_id FROM lots l
         JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
         WHERE l.lot_id = NEW.lot_id) THEN
    RAISE EXCEPTION 'Lô % không thuộc biến thể của dòng hóa đơn %', NEW.lot_id, NEW.sales_line_id;
  END IF;
  RETURN NEW;
END $$;

CREATE TRIGGER allocation_same_variant
  BEFORE INSERT OR UPDATE ON sales_line_allocations
  FOR EACH ROW EXECUTE FUNCTION trg_allocation_same_variant();

COMMIT;
