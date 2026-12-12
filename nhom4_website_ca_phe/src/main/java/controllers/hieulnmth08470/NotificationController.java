package controllers.hieulnmth08470;

import dao.hieulnmth08470.NotificationDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;

import java.util.Map;

/**
 * API thông báo — UC113, UC125..UC129 và báo cáo QR không hợp lệ.
 * <p>Thông báo dành cho chủ cửa hàng (quyền INVENTORY_MANAGE), giống chú thích bảng notification_reads.</p>
 * <pre>
 * GET  /api/thong-bao?view=count                                 số chưa đọc (chuông trên header)
 * GET  /api/thong-bao?view=list&group=&type=&category=&actor=&from=&to=&keyword=&unread=true&page=&size=   UC127
 * GET  /api/thong-bao?view=actors                                người đã có thao tác (ô lọc)
 * GET  /api/thong-bao?view=detail&id=                            UC128
 * POST action=read&id=                                           UC129
 * POST action=readAll&group=                                     đánh dấu tất cả đã đọc (theo nhóm)
 * </pre>
 * <p>[10/12] Thông báo mọi hoạt động: group=ACTIVITY là thao tác trong web (trigger DB ghi),
 * group=ALERT là việc cần xử lý. Xem minh-buoc6-thong-bao-hoat-dong.sql.</p>
 * <pre>
 * POST action=scan                                               chạy ngay UC113 + UC125 + UC126
 * </pre>
 */
// Địa chỉ API thông báo
@WebServlet("/api/thong-bao")
// Kế thừa InventoryBaseController: trả JSON, kiểm quyền kho
public class NotificationController extends InventoryBaseController {

    // DAO bảng notifications / notification_reads
    private final NotificationDAO notifications = new NotificationDAO();

    // Các yêu cầu GET
    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        // view quyết định đọc gì: count / list / detail
        String view = text(request, "view");
        // Số thông báo chưa đọc cho chuông trên header
        if ("count".equals(view)) {
            // Nhân viên không có quyền: trả 0 để header ẩn số, không báo lỗi
            if (!canManage(request)) {
                return Map.of("unread", 0, "canView", false);
            }
            // [10/12] kèm số chưa đọc theo nhóm (việc cần xử lý / hoạt động)
            Map<String, Object> counts = new java.util.LinkedHashMap<>(notifications.unreadCountMap(currentUserId(request)));
            counts.put("canView", true);
            return counts;
        }
        // Các view còn lại chỉ dành cho chủ cửa hàng
        requireManager(request);
        // Mã người đang đăng nhập (để biết họ đã đọc thông báo nào)
        int userId = currentUserId(request);
        return switch (view == null ? "list" : view) {
            // UC127 Danh sách thông báo: lọc theo loại, chỉ chưa đọc, phân trang
            case "list" -> notifications.list(userId, new NotificationDAO.Filter(text(request, "group"),
                            text(request, "type"), text(request, "category"), optionalInt(request, "actor"),
                            date(request, "from"), date(request, "to"), text(request, "keyword"),
                            "true".equals(text(request, "unread"))),
                    optionalInt(request, "page"), optionalInt(request, "size"));
            // Người đã có thao tác, cho ô lọc "Người thực hiện"
            case "actors" -> notifications.actors();
            // UC128 Chi tiết 1 thông báo (kèm tình trạng hiện tại của lô / gói / phiếu đổi trả)
            case "detail" -> found(notifications.detail(requiredLong(request, "id", "mã thông báo"), userId),
                    "thông báo");
            default -> throw new IllegalArgumentException("view không hợp lệ");
        };
    }

    // Các yêu cầu POST
    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        // action bắt buộc có
        String action = action(request);
        // Mọi thao tác POST chỉ chủ cửa hàng làm được
        requireManager(request);
        int userId = currentUserId(request);
        return switch (action) {
            // UC129 Đánh dấu 1 thông báo đã đọc
            case "read" -> {
                notifications.markRead(requiredLong(request, "id", "mã thông báo"), userId);
                yield ok("Đã đánh dấu đã đọc");
            }
            // Đánh dấu tất cả đã đọc
            case "readAll" -> {
                int count = notifications.markAllRead(userId, text(request, "group"));
                yield ok("Đã đánh dấu " + count + " thông báo là đã đọc");
            }
            // Quét ngay (không chờ job 60 phút): UC113 + UC125 + UC126
            case "scan" -> {
                Map<String, Object> result = notifications.detectAll();
                // Cộng số thông báo mới của 3 loại để báo lại
                int total = ((Number) result.get("expired")).intValue() + ((Number) result.get("nearExpiry")).intValue()
                        + ((Number) result.get("lowStock")).intValue()
                        + ((Number) result.get("freshness")).intValue();   // 12/12 lô giảm hương
                yield ok(total == 0 ? "Không có cảnh báo mới" : "Có " + total + " thông báo mới", "created", result);
            }
            default -> throw new IllegalArgumentException("action không hợp lệ");
        };
    }
}
