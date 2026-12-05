# Thay đổi mô hình sản phẩm: bỏ gói bán, còn 3 lớp

Ngày áp dụng trên Supabase: 06/12/2026 (migration `migration_2026-12-05_bo-goi-ban.sql`).
Schema đầy đủ sau thay đổi: `coffee_shop_schema_final.sql` (xuất từ DB thật).

## 1. Quyết định của nhóm

| Trước (4 lớp) | Sau (3 lớp) |
|---|---|
| Sản phẩm → Biến thể → **Gói bán (SKU)** → Lô | Sản phẩm → **Biến thể** → Lô |
| Gói giữ độ xay, khối lượng, tồn tối thiểu, giá bán | Biến thể giữ độ xay, khối lượng, tồn tối thiểu |
| Giá bán ở gói (`package_price_histories`) **và** ở lô | Giá bán **chỉ ở lô** (`lots.sale_price`, lịch sử `lot_price_histories`) |
| Mã SKU (`packages.sku`) | Không còn SKU. Mã nhận diện là `product_variants.variant_code` |

**Biến thể = 1 loại túi bán**, gồm vùng trồng, giống, sơ chế, mức rang, độ xay và khối lượng.
Ví dụ: *Cầu Đất Bourbon Washed, 250g, nguyên hạt* và *Cầu Đất Bourbon Washed, 500g, xay vừa* là 2 biến thể.

**Chặn trùng:** chỉ chặn khi trùng **tất cả** các trường sau: sản phẩm, vùng, giống, sơ chế, mức rang, độ xay và khối lượng. Khác 1 trường bất kỳ (ví dụ chỉ khác độ xay) thì vẫn là biến thể mới hợp lệ. Bản nháp (DRAFT) không bị chặn.
Ràng buộc này nằm ở index `ux_variant_attributes`. Khi trùng, DB báo lỗi `23505`; code nên bắt lỗi này và báo "Biến thể này đã có".

## 2. Thay đổi trong DB

### Bảng / cột

| Đối tượng | Thay đổi |
|---|---|
| `product_variants` | **Thêm** `grind_size_id` (FK `grind_sizes`), `weight_g` (> 0), `min_stock_level` (mặc định 0). Biến thể không ở trạng thái DRAFT thì bắt buộc có `grind_size_id` và `weight_g` (`ck_variant_pack_info`). |
| `packages` | **Xóa bảng** (kèm cột `sku`) |
| `package_price_histories` | **Xóa bảng** |
| `variant_grind_options` | **Xóa bảng** (độ xay giờ nằm trong biến thể) |
| `purchase_invoice_lines.package_id` | Đổi tên thành **`variant_id`** (FK `product_variants`) |
| `sales_invoice_lines.package_id` | Đổi tên thành **`variant_id`**. Ràng buộc mới `uq_sales_line_variant_price UNIQUE (sales_invoice_id, variant_id, unit_price)` |
| `supplier_item_mappings.package_id` | Đổi tên thành **`variant_id`** |
| `notifications.package_id` | Đổi tên thành **`variant_id`** (thông báo LOW_STOCK theo biến thể) |
| `supplier_offerings` | Giữ nguyên. Cột `grind_size_id` giờ trùng với độ xay của biến thể, có thể bỏ sau nếu phần NCC không cần. |

### View / trigger

| Cũ | Mới |
|---|---|
| `v_package_current_price` | **Xóa**. Giá lấy ở `lots.sale_price` |
| `v_package_stock (package_id, sku, min_stock_level, quantity_on_hand, is_low_stock)` | **`v_variant_stock (variant_id, variant_code, min_stock_level, quantity_on_hand, is_low_stock)`** |
| `v_lot_stock.package_id` | `v_lot_stock.variant_id` (thêm cột `sale_price`) |
| `v_stock_value.package_id` | `v_stock_value.variant_id` |
| trigger `allocation_same_package` | `allocation_same_variant`: lô cấp cho dòng bán phải cùng biến thể |

### Viết lại câu SQL

```sql
-- CŨ
JOIN packages pk        ON pk.package_id = pil.package_id
JOIN product_variants v ON v.variant_id = pk.variant_id
JOIN grind_sizes g      ON g.grind_size_id = pk.grind_size_id
... pk.sku, pk.weight_g, pk.min_stock_level, cp.sale_price (v_package_current_price)

-- MỚI
JOIN product_variants v ON v.variant_id = pil.variant_id      -- hoặc l.variant_id ở dòng bán
JOIN grind_sizes g      ON g.grind_size_id = v.grind_size_id
... v.variant_code, v.weight_g, v.min_stock_level, lo.sale_price (giá của lô)
```

Tên hiển thị một loại túi nên ghép: `variant_name + ' ' + weight_g + 'g · ' + grind_name`.
`variant_name` chỉ là tên dòng cà phê (ví dụ "Cầu Đất Bourbon Washed"); nhiều biến thể khác độ xay hoặc khối lượng có thể trùng tên.

## 3. Dữ liệu

- **Sao lưu:** toàn bộ 56 bảng trước khi đổi nằm ở schema `backup_20261205` trên Supabase (chỉ đọc bằng SQL, không lộ ra API).
- **Đã xóa:** sản phẩm, biến thể, ảnh, lô, phiếu nhập, kho, kiểm kê, xuất hủy, trả NCC, hóa đơn bán, thanh toán, đổi trả, thông báo, báo cáo QR lỗi, nhật ký thao tác của các đối tượng đó.
- **Giữ nguyên:** tài khoản, vai trò, quyền, nhân viên quầy và PIN, cấu hình, danh mục (tỉnh, vùng, loài, giống, sơ chế, rang, xay, hương, cách pha, lý do hủy), nhà cung cấp, phương thức thanh toán, lịch sử đăng nhập, email.
- **Dữ liệu mới** (`seed_2026-12-05_ba-lop.sql`):
  - 4 sản phẩm.
  - 17 biến thể (250g nguyên hạt, 500g xay vừa, 900g xay mịn), có ảnh, hương, cách pha.
  - 17 mã hàng NCC + 17 mặt hàng NCC chào bán.
  - 8 phiếu nhập, 23 lô có giá. Lô đặc biệt:
    - `L251120-01` đã hết hạn.
    - `L251222-01` cận hạn (HSD 20/12/2026).
    - `L261201-21..24`: 4 lô cùng biến thể, khác giá, dùng để test bán hàng.
  - 16 hóa đơn mẫu theo bộ test bán hàng.
- `seed_demo_2026_11_28.sql` dùng bảng `packages`: **không chạy lại nữa**.

## 4. Phần code cần sửa

Phần **bán hàng** (POS, hóa đơn, đổi trả, cấu hình bán hàng) đã sửa xong. Các phần dưới đây vẫn đọc hoặc ghi `packages`, `sku`, `package_id` nên **đang lỗi** cho tới khi sửa.

### Minh – sản phẩm
- `controllers/minhpvth08530/PackageController.java` (`/api/packages`), `BaseController.java`.
- `dao/minhpvth08530/CoffeePackageDAO.java`, `ProductVariantDAO.java`, `ProductDAO.java`.
- `models/minhpvth08530/CoffeePackage.java`, `PackageCurrentPrice.java`, `PackagePriceHistory.java`.
- `webapp/assets/js/minhpvth08530.js` (tab Gói bán, form giá gói, lịch sử giá gói).
- Hướng sửa:
  - Bỏ tab Gói bán.
  - Form biến thể thêm 3 ô: Độ xay, Khối lượng (g), Tồn tối thiểu.
  - Bảng lô (giá theo lô, Đổi giá, Lịch sử) chuyển xuống dưới biến thể.
  - Bỏ mọi chỗ nhập giá ở gói.
  - Bỏ quyền đường dẫn `/api/packages` trong `filters/AuthFilter.java` khi xóa controller.

### Hiếu – kho, lô, danh mục
- `dao/hieulnmth08470/InventoryDAO.java` (gồm `lotInfoByCode` dùng cho trang QR lô `lo.html`), `StockCountDAO.java`, `StockReportDAO.java`, `NotificationDAO.java`, `SupplierReturnDAO.java`.
- `GrindSizeDAO.java`, `VariantGrindDAO.java` và `controllers/hieulnmth08470/VariantGrindServlet.java`: bảng `variant_grind_options` đã xóa → bỏ chức năng này.
- `controllers/hieulnmth08470/InventoryController.java`, `StockCountController.java`, `GrindSizeServlet.java`.
- `models/hieulnmth08470/PackageStock.java` (đổi thành tồn theo biến thể, dùng `v_variant_stock`), `LotStock.java`, `Notification.java`.
- `webapp/assets/js/hieulnmth08470-kho.js`, `hieulnmth08470.js`, `pages/hieulnmth08470/kho-hang.html`, `hieulnmth08470.html`.
- Thông báo LOW_STOCK: ghi `notifications.variant_id`, so tồn với `product_variants.min_stock_level`.

### Quang – nhập kho, báo cáo
- `controllers/quangndth08631/PurchaseInvoiceController.java`, `ReportController.java`.
- `models/quangndth08631/*` có `packageId` / `sku`: AddPurchaseInvoiceLine, UpdatePurchaseInvoiceLine, GetPurchaseInvoiceDetail, AutoMatchSupplierItem, CreateSupplierItemMapping, UpdateSupplierItemMapping, ListSupplierItemMappings, SupplierInvoicePreview, InventoryReport, NearExpiryInventoryReport, BestSellingProductsReport, RevenueBy*Report.
- `webapp/assets/js/quangndth08631-nhap-kho.js`, `quangndth08631-bao-cao.js`, `pages/quangndth08631/nhap-kho.html`, `bao-cao.html`.
- Nhập kho:
  - Dòng nhập chọn **biến thể** (`variant_id`) thay cho gói.
  - Khi tạo lô, nhập luôn **giá bán của lô** (`lots.sale_price` + 1 dòng `lot_price_histories`). Lô không có giá sẽ không bán được ở POS.
- Báo cáo:
  - Doanh thu theo biến thể dùng `sales_invoice_lines.variant_id`.
  - Đọc `order_status` thay cho cột `status` cũ (cột `status` sẽ bị bỏ).

### Dùng chung (ai sửa `InventoryDAO` thì sửa luôn)
- `service/LotQrService.java` (tem QR lô in dòng SKU → đổi thành tên biến thể + khối lượng).
- `controllers/common/LotQrController.java`, `webapp/lo.html` (dòng "SKU" trên trang lô).
- `models/product/CoffeePackage.java`, `PackagePriceHistory.java`, `models/view/PackageCurrentPrice.java`: xóa.
- `models/purchase/PurchaseInvoiceLine.java`, `SupplierItemMapping.java`: đổi `packageId` thành `variantId`.

## 5. Kiểm tra nhanh sau khi sửa

```sql
-- Không còn chỗ nào nhắc tới gói
SELECT 1 FROM information_schema.tables WHERE table_name IN ('packages','package_price_histories','variant_grind_options');  -- 0 dòng
-- Biến thể đang bán phải đủ độ xay + khối lượng
SELECT variant_code FROM product_variants WHERE status <> 'DRAFT' AND (grind_size_id IS NULL OR weight_g IS NULL);    -- 0 dòng
-- Lô chưa có giá (không bán được)
SELECT lot_code FROM lots WHERE sale_price IS NULL;
-- Trạng thái hóa đơn khớp
SELECT * FROM v_invoice_status_mismatch;                                                                               -- 0 dòng
```

Tìm chỗ còn sót trong code: tìm `packages`, `package_id`, `packageId`, `sku`, `v_package`, `package_price`, `variant_grind_options`.
