package controllers.hieulnmth08470;

import dao.hieulnmth08470.NotificationDAO;
import dao.hieulnmth08470.StockCountDAO;
import dao.hieulnmth08470.StockCountDAO.CountedLine;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API kiểm kê / điều chỉnh tồn — UC117..UC124 (Lê Nguyễn Minh Hiếu). Trang: pages/hieulnmth08470/kiem-ke.html
 * <pre>
 * GET  /api/kiem-ke?view=list&status=&type=            UC120
 * GET  /api/kiem-ke?view=detail&id=                    UC121 (kèm các dòng để nhập UC118)
 * GET  /api/kiem-ke?view=preview&packageId=            UC117-B1
 * POST action=create&packageId=&note=                  UC117-B2
 * POST action=save&id=&lineId=..&countedQty=..&lineNote=..  (lặp lại)   UC118
 * POST action=submit&id=                               UC119
 * POST action=approve&id=                              UC122 (chủ cửa hàng)
 * POST action=reject&id=&reason=                       UC123 (chủ cửa hàng)
 * POST action=adjust&lotId=&newQty=&reason=            UC124
 * </pre>
 */
// Địa chỉ API kiểm kê
@WebServlet("/api/kiem-ke")
// Kế thừa InventoryBaseController: trả JSON, kiểm quyền kho
public class StockCountController extends InventoryBaseController {

    // DAO bảng stock_counts / stock_count_lines
    private final StockCountDAO counts = new StockCountDAO();
    // Dùng để quét tồn thấp sau khi duyệt điều chỉnh
    private final NotificationDAO notifications = new NotificationDAO();

    // Các yêu cầu GET
    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        String view = text(request, "view");
        return switch (view == null ? "list" : view) {
            // UC120 Danh sách phiếu kiểm kê, lọc theo trạng thái và loại phiếu
            case "list" -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("rows", counts.search(text(request, "status"), text(request, "type")));
                // canManage để trang biết có hiện nút Duyệt / Từ chối không
                body.put("canManage", canManage(request));
                // userId để trang biết phiếu nào do chính người này tạo
                body.put("userId", currentUserId(request));
                yield body;
            }
            // UC121 Chi tiết phiếu + các dòng lô (dùng luôn để nhập số đếm UC118)
            case "detail" -> {
                Map<String, Object> body = found(counts.detail(requiredLong(request, "id", "mã phiếu")), "phiếu kiểm kê");
                body.put("canManage", canManage(request));
                yield body;
            }
            // UC117-B1 Xem trước các lô sẽ đưa vào phiếu (theo gói hoặc tất cả)
            case "preview" -> counts.lotsToCount(optionalInt(request, "packageId"));
            default -> throw new IllegalArgumentException("view không hợp lệ");
        };
    }

    // Các yêu cầu POST
    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        String action = action(request);
        int userId = currentUserId(request);
        return switch (action) {
            // UC117-B2 Tạo phiếu kiểm kê (DRAFT), chụp tồn hệ thống của từng lô
            case "create" -> {
                long id = counts.createCount(optionalInt(request, "packageId"), text(request, "note"), userId);
                yield ok("Đã tạo phiếu kiểm kê #" + id, "stockCountId", id);
            }
            // UC118 Lưu số lượng đếm thực tế của các dòng
            case "save" -> {
                int saved = counts.saveCounted(requiredLong(request, "id", "mã phiếu"), countedLines(request));
                yield ok("Đã lưu " + saved + " dòng", "saved", saved);
            }
            // UC119 Gửi báo cáo chênh lệch, phiếu chuyển sang chờ duyệt
            case "submit" -> {
                long id = requiredLong(request, "id", "mã phiếu");
                Map<String, Object> diff = counts.submit(id, userId);
                // [Quản lý duyệt luôn] người có quyền quản lý kho gửi thì duyệt ngay, không phải chờ;
                // nhân viên quầy gửi thì vẫn chờ chủ cửa hàng duyệt như cũ
                if (canManage(request)) {
                    int movements = counts.approve(id, userId);
                    notifications.detectLowStock();
                    yield ok("Đã chốt phiếu #" + id + " và điều chỉnh tồn " + movements + " lô"
                            + " (quản lý tự duyệt)", "diff", diff);
                }
                yield ok("Đã gửi báo cáo chênh lệch phiếu #" + id + " (" + diff.get("diffLines")
                        + " dòng lệch), chờ chủ cửa hàng duyệt", "diff", diff);
            }
            // UC122 Duyệt phiếu: ghi sổ ADJUSTMENT cho các lô lệch (chỉ chủ cửa hàng)
            case "approve" -> {
                requireManager(request);
                int movements = counts.approve(requiredLong(request, "id", "mã phiếu"), userId);
                // Tồn vừa thay đổi -> quét lại tồn thấp
                notifications.detectLowStock();
                yield ok(movements == 0 ? "Đã xác nhận phiếu, không có lô nào lệch"
                        : "Đã xác nhận và điều chỉnh tồn " + movements + " lô", "movements", movements);
            }
            // UC123 Từ chối phiếu, bắt buộc lý do (chỉ chủ cửa hàng)
            case "reject" -> {
                requireManager(request);
                counts.reject(requiredLong(request, "id", "mã phiếu"), text(request, "reason"), userId);
                yield ok("Đã từ chối phiếu");
            }
            // UC124 Điều chỉnh tồn 1 lô: tạo phiếu ADJUSTMENT chờ duyệt
            case "adjust" -> {
                requireManager(request);   // [Quyền quầy] quầy chỉ kiểm kê, không điều chỉnh lô
                long id = counts.requestAdjustment(requiredLong(request, "lotId", "lô"),
                        optionalInt(request, "newQty"), text(request, "reason"), userId,
                        canManage(request));   // [Kiểm kê] chỉ chủ cửa hàng được điều chỉnh tăng
                yield ok("Đã tạo phiếu điều chỉnh #" + id + ", chờ chủ cửa hàng duyệt", "stockCountId", id);
            }
            default -> throw new IllegalArgumentException("action không hợp lệ");
        };
    }

    /** Các ô lineId / countedQty / lineNote gửi lặp lại theo cùng thứ tự. */
    // Đọc các ô lặp lại lineId / countedQty / lineNote thành danh sách dòng
    private static List<CountedLine> countedLines(HttpServletRequest request) {
        String[] ids = request.getParameterValues("lineId");
        String[] qtys = request.getParameterValues("countedQty");
        String[] notes = request.getParameterValues("lineNote");
        // [Kiểm kê] mã lý do thiếu của từng dòng (HAO_HUT / HONG / MAT / DEM_NHAM, rỗng nếu không thiếu)
        String[] reasons = request.getParameterValues("lineReason");
        List<CountedLine> lines = new ArrayList<>();
        // Không gửi dòng nào -> danh sách rỗng
        if (ids == null) {
            return lines;
        }
        // Số ô số lượng phải bằng số dòng
        if (qtys == null || qtys.length != ids.length) {
            throw new IllegalArgumentException("Dữ liệu số lượng thực tế không khớp");
        }
        for (int i = 0; i < ids.length; i++) {
            // Ô số lượng trống -> null (chưa đếm)
            String qty = qtys[i] == null ? "" : qtys[i].strip();
            lines.add(new CountedLine(Long.parseLong(ids[i].strip()),
                    qty.isEmpty() ? null : Integer.valueOf(qty),
                    notes != null && i < notes.length ? notes[i] : null,
                    reasons != null && i < reasons.length ? reasons[i] : null));
        }
        return lines;
    }
}
