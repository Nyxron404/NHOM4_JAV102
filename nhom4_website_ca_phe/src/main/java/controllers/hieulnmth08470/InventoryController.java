package controllers.hieulnmth08470;

import dao.hieulnmth08470.InventoryDAO;
import dao.hieulnmth08470.NotificationDAO;
import dao.hieulnmth08470.StockReportDAO;
import dao.hieulnmth08470.SupplierReturnDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API tồn kho — UC105..UC116 (Lê Nguyễn Minh Hiếu). Trang: pages/hieulnmth08470/kho-hang.html
 * <pre>
 * GET  /api/kho?view=packages&keyword=&stockStatus=          UC105, UC106, UC107
 * GET  /api/kho?view=lots&expiryStatus=&from=&to=&packageId=   UC108, UC109
 * GET  /api/kho?view=lot&id=                                    UC110
 * GET  /api/kho?view=movements&lotId=&packageId=&from=&to=      UC111
 * GET  /api/kho?view=expired                                    UC112-B1
 * GET  /api/kho?view=disposals&from=&to=&reasonCode= | view=disposal&id=   UC114 (lọc theo lý do, có giá trị lỗ)
 * GET  /api/kho?view=disposalReasons                            lý do xuất hủy (EXPIRED, DAMAGED, DEFECTIVE...)
 * GET  /api/kho?view=settings                                   UC116-B1
 * POST action=dispose&lotIds=1,2&note=                          UC112-B2  (chủ cửa hàng) — lô HẾT HẠN, hủy hết tồn
 * POST action=disposeDamaged&lotId=&quantity=&reasonCode=&note=  hủy hỏng 1 phần lô CÒN HẠN (chủ cửa hàng)
 *      reasonCode=TASTING|SAMPLE: xuất pha thử / mẫu thử (12/12), ghi chú tùy chọn, không tính lỗ
 * POST action=minStock&packageId=&minStockLevel=                UC115-B2  (chủ cửa hàng)
 * POST action=nearExpiry&days=                                  UC116-B2  (chủ cửa hàng)
 *
 * --- Bổ sung 04/12/2026 ---
 * GET  /api/kho?view=ledger&from=&to=&keyword=                  báo cáo xuất – nhập – tồn theo kỳ (+ giá trị)
 * GET  /api/kho?view=stockValue                                 tổng tiền hàng tồn + số túi đang giữ
 * GET  /api/kho?view=returnSuppliers                            NCC trả hàng được
 * GET  /api/kho?view=returnable&supplierId=                     lô còn tồn + hàng lỗi khách trả của NCC
 * GET  /api/kho?view=supplierReturns&from=&to=&supplierId=&settlement=  danh sách phiếu trả NCC
 * GET  /api/kho?view=supplierReturn&id=                         các dòng của 1 phiếu trả NCC
 * GET  /api/kho?view=openings                                   các lần khai báo tồn đầu kỳ
 * POST action=supplierReturn&supplierId=&lots=3:2,7:1&defects=5,6&reason=   lập phiếu trả NCC (trừ kho ngay)
 * POST action=settleReturn&id=&settlement=REFUNDED|OFFSET       NCC đã hoàn tiền / cấn trừ
 * POST action=opening&packageId=&quantity=&unitCost=&salePrice=&roastDate=&expiryDate=&lotCode=  khai báo tồn đầu kỳ
 * </pre>
 */
// Địa chỉ API kho hàng
@WebServlet("/api/kho")
// Kế thừa InventoryBaseController: trả JSON, kiểm quyền kho
public class InventoryController extends InventoryBaseController {

    // DAO tồn kho, lô, lịch sử, xuất hủy, ngưỡng
    private final InventoryDAO inventory = new InventoryDAO();
    // DAO thông báo: quét tồn thấp / cận hạn sau các thao tác làm đổi tồn
    private final NotificationDAO notifications = new NotificationDAO();
    // DAO trả hàng nhà cung cấp (UC-K01..K05)
    private final SupplierReturnDAO supplierReturns = new SupplierReturnDAO();
    // DAO báo cáo xuất - nhập - tồn, giá trị tồn, tồn đầu kỳ (UC-K06, K08, K09)
    private final StockReportDAO reports = new StockReportDAO();

    // Các yêu cầu GET: view quyết định đọc gì, mặc định packages
    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        String view = text(request, "view");
        // [Quyền quầy] không phải quản lý: chỉ được xem tồn theo biến thể, lô, chi tiết lô, lịch sử biến động.
        // packages: cần cho cả quầy kiểm kê (ô chọn gói khi tạo phiếu); lots/lot/movements: cần quyền xem tồn kho.
        // Xuất hủy, trả NCC, báo cáo, tồn đầu kỳ, cài đặt... vẫn chỉ quản lý.
        if (!canManage(request)) {
            String v = view == null ? "packages" : view;
            boolean allowed = v.equals("packages")
                    || (List.of("lots", "lot", "movements").contains(v) && has(request, "INVENTORY_VIEW"));
            if (!allowed) {
                throw new controllers.minhpvth08530.ApiException(403, "Chức năng này chỉ dành cho chủ cửa hàng");
            }
        }
        return switch (view == null ? "packages" : view) {
            // UC105 Xem tồn theo gói, UC106 tìm theo SKU / tên, UC107 lọc theo trạng thái tồn
            case "packages" -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("rows", inventory.packageStock(text(request, "keyword"), text(request, "stockStatus")));
                // summary = số gói theo từng trạng thái + giá trị tồn + số đang giữ (ô thống kê đầu trang)
                body.put("summary", inventory.packageSummary());
                // canManage để trang ẩn / hiện các nút chỉ chủ cửa hàng được dùng
                body.put("canManage", canManage(request));
                yield body;
            }
            // UC108 Danh sách lô còn tồn, UC109 lọc theo hạn sử dụng / khoảng ngày / gói / từ khóa
            case "lots" -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("rows", inventory.lots(text(request, "expiryStatus"), date(request, "from"),
                        date(request, "to"), optionalInt(request, "packageId"),
                        optionalInt(request, "weightG"), text(request, "keyword")));   // [Tồn theo khối lượng]
                // setting = số ngày cận hạn hiện tại (hiện trên tiêu đề cột)
                body.put("setting", inventory.nearExpirySetting());
                body.put("canManage", canManage(request));
                yield body;
            }
            // UC110 Chi tiết 1 lô
            case "lot" -> found(inventory.lotDetail(requiredLong(request, "id", "mã lô")), "lô");
            // UC111 Lịch sử biến động tồn, lọc theo lô / gói / khoảng ngày
            case "movements" -> inventory.movements(optionalLong(request, "lotId"), optionalInt(request, "packageId"),
                    date(request, "from"), date(request, "to"));
            // UC112-B1 Lô hết hạn còn tồn, chờ xuất hủy
            case "expired" -> inventory.expiredLots();
            // UC114 Danh sách phiếu xuất hủy, lọc theo ngày và lý do
            case "disposals" -> inventory.disposals(date(request, "from"), date(request, "to"),
                    text(request, "reasonCode"));
            // Danh sách lý do xuất hủy (cho ô lọc và form hủy hàng hỏng)
            case "disposalReasons" -> inventory.disposalReasons();
            // UC114 Các lô trong 1 phiếu xuất hủy
            case "disposal" -> inventory.disposalLines(requiredLong(request, "id", "mã phiếu xuất"));
            // UC116-B1 Xem số ngày cận hạn
            case "settings" -> {
                Map<String, Object> body = new LinkedHashMap<>(found(inventory.nearExpirySetting(), "cấu hình cận hạn"));
                body.put("canManage", canManage(request));
                yield body;
            }
            // UC-K09 Báo cáo xuất - nhập - tồn theo kỳ
            case "ledger" -> reports.ledger(date(request, "from"), date(request, "to"), text(request, "keyword"));
            // UC-K06 Tổng giá trị tồn kho + số túi đang giữ
            case "stockValue" -> reports.stockValue();
            // UC-K01 Danh sách NCC có thể trả hàng
            case "returnSuppliers" -> supplierReturns.suppliers();
            // UC-K01, K02 Lô còn tồn + hàng lỗi khách trả của 1 NCC
            case "returnable" -> supplierReturns.returnable(requiredInt(request, "supplierId", "nhà cung cấp"));
            // UC-K03 Danh sách phiếu trả NCC
            case "supplierReturns" -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("rows", supplierReturns.search(date(request, "from"), date(request, "to"),
                        optionalInt(request, "supplierId"), text(request, "settlement")));
                body.put("canManage", canManage(request));
                yield body;
            }
            // UC-K04 Các dòng của 1 phiếu trả NCC
            case "supplierReturn" -> supplierReturns.lines(requiredLong(request, "id", "mã phiếu trả"));
            // UC-K08 Lịch sử các lần khai báo tồn đầu kỳ
            case "openings" -> reports.openingList();
            default -> throw new IllegalArgumentException("view không hợp lệ");
        };
    }

    // Đọc tham số lots dạng mãLô:sốLượng cách nhau dấu phẩy
    /** "3:2,7:1" -> [(lô 3, 2 gói), (lô 7, 1 gói)] */
    private static List<SupplierReturnDAO.LotItem> lotItems(HttpServletRequest request) {
        List<SupplierReturnDAO.LotItem> items = new ArrayList<>();
        String value = text(request, "lots");
        if (value != null) {
            for (String part : value.split(",")) {
                if (part.isBlank()) {
                    continue;
                }
                // Tách mã lô và số lượng; sai dạng thì báo lỗi
                String[] pair = part.strip().split(":");
                if (pair.length != 2) {
                    throw new IllegalArgumentException("Danh sách lô trả không hợp lệ");
                }
                items.add(new SupplierReturnDAO.LotItem(Long.parseLong(pair[0].strip()), Integer.parseInt(pair[1].strip())));
            }
        }
        return items;
    }

    // Đọc tiền không bắt buộc: trống -> null, có thì dùng money() của BaseController (hiểu 255.000)
    private static BigDecimal optionalMoney(HttpServletRequest request, String name, String label) {
        return text(request, name) == null ? null : money(request, name, label);
    }

    // Các yêu cầu POST: mọi thao tác ghi đều chỉ chủ cửa hàng làm được
    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        String action = action(request);
        // Không có quyền INVENTORY_MANAGE -> 403
        requireManager(request);
        // Mã người thực hiện, ghi vào sổ kho và audit_logs
        int userId = currentUserId(request);
        return switch (action) {
            // UC112-B2 Xuất hủy các lô hết hạn đã chọn (hủy hết tồn của từng lô)
            case "dispose" -> {
                Map<String, Object> result = inventory.disposeExpired(longList(request, "lotIds"),
                        text(request, "note"), userId);
                notifications.detectLowStock();   // xuất hủy làm giảm tồn -> kiểm tra tồn thấp ngay
                yield ok("Đã tạo phiếu xuất hủy #" + result.get("disposalId") + " ("
                        + result.get("lineCount") + " lô, " + result.get("quantity") + " gói)", "disposal", result);
            }
            // Hủy hàng hỏng: hủy 1 phần lô còn hạn, có lý do
            case "disposeDamaged" -> {
                Map<String, Object> result = inventory.disposeDamaged(requiredLong(request, "lotId", "mã lô"),
                        optionalInt(request, "quantity"), text(request, "reasonCode"), text(request, "note"), userId);
                notifications.detectLowStock();
                yield ok((Boolean.TRUE.equals(result.get("tasting")) ? "Đã xuất " : "Đã hủy ")
                        + result.get("quantity") + " gói của lô " + result.get("lotCode")
                        + " (phiếu #" + result.get("disposalId") + ", còn lại " + result.get("remaining") + " gói)",
                        "disposal", result);
            }
            // UC115-B2 Đặt ngưỡng tồn thấp cho 1 gói
            case "minStock" -> {
                found(inventory.updateMinStock(requiredInt(request, "packageId", "gói"),
                        optionalInt(request, "weightG"), optionalInt(request, "minStockLevel")), "gói");   // [Tồn theo khối lượng]
                notifications.detectLowStock();
                yield ok("Đã cập nhật ngưỡng tồn thấp");
            }
            // UC116-B2 Đổi số ngày cận hạn rồi quét lại lô cận hạn
            // [Mốc cố định] không cho đổi ngưỡng qua API nữa (cận hạn 7 ngày, xuất hủy 3 ngày set sẵn trong CSDL)
            case "nearExpiry" -> throw new IllegalArgumentException("Ngưỡng cận hạn / xuất hủy là cố định, không đổi được");
            // UC-K01, K02 Lập phiếu trả NCC và trừ kho
            case "supplierReturn" -> {
                Map<String, Object> result = supplierReturns.create(requiredInt(request, "supplierId", "nhà cung cấp"),
                        lotItems(request), longList(request, "defects"), text(request, "reason"), userId);
                notifications.detectLowStock();   // trả NCC làm giảm tồn
                yield ok("Đã lập phiếu trả " + result.get("returnNo") + " cho " + result.get("supplierName") + " ("
                        + result.get("quantity") + " gói)", "supplierReturn", result);
            }
            // UC-K05 Ghi nhận NCC đã hoàn tiền / cấn trừ
            case "settleReturn" -> {
                supplierReturns.settle(requiredLong(request, "id", "mã phiếu trả"), text(request, "settlement"), userId);
                yield ok("Đã ghi nhận thanh toán của nhà cung cấp");
            }
            // UC-K08 Khai báo tồn đầu kỳ
            case "opening" -> {
                Map<String, Object> result = reports.declareOpening(requiredInt(request, "packageId", "gói"),
                        optionalInt(request, "quantity"), optionalMoney(request, "unitCost", "Giá vốn"),
                        date(request, "roastDate"), date(request, "expiryDate"),
                        optionalMoney(request, "salePrice", "Giá bán"), text(request, "lotCode"),
                        optionalInt(request, "weightG"), userId);   // [Tồn theo khối lượng] khối lượng túi của lô
                notifications.detectLowStock();
                yield ok("Đã khai báo tồn đầu kỳ " + result.get("quantity") + " gói " + result.get("sku")
                        + " (lô " + result.get("lotCode") + ")", "opening", result);
            }
            // action không có trong danh sách -> 400
            default -> throw new IllegalArgumentException("action không hợp lệ");
        };
    }
}
