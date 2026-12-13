package filters;

import controllers.minhpvth08530.AuthSession;
import dao.minhpvth08530.AccountDAO;
import dao.minhpvth08530.CurrentUser;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

@WebFilter("/*")
public class AuthFilter implements Filter {

    private static final String LOGIN_PAGE = "/pages/minhpvth08530/dang-nhap.html";

    @Override
    public void doFilter(ServletRequest req, ServletResponse res, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest request = (HttpServletRequest) req;
        HttpServletResponse response = (HttpServletResponse) res;
        String path = request.getRequestURI().substring(request.getContextPath().length());

        if (isPublic(path) || isPublicLotQr(request, path)) {
            CurrentUser.clear();   // trang khách / webhook: không có nhân viên thao tác
            chain.doFilter(req, res);
            return;
        }

        HttpSession session = AuthSession.current(request);
        boolean api = path.startsWith("/api/");
        if (session == null) {
            if (api) {
                json(response, 401, "Phiên đăng nhập đã hết, hãy đăng nhập lại");
            } else {
                String next = request.getRequestURI()
                        + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
                response.sendRedirect(request.getContextPath() + LOGIN_PAGE + "?next="
                        + URLEncoder.encode(next, StandardCharsets.UTF_8));
            }
            return;
        }
        // Khóa màn hình bằng PIN cá nhân (Phạm Văn Minh): màn hình đang khóa / nhân viên chưa đặt PIN thì chỉ
        // cho mở trang (trang tự hiện màn khóa), mọi API khác trả 423 cho tới khi nhập đúng PIN qua /api/auth.
        boolean needPin = AuthSession.needsPin(session);
        if (needPin || AuthSession.screenLocked(session)) {
            if (!isPageView(request, path)) {
                response.setHeader("X-Screen-Lock", needPin ? "need-pin" : "locked");
                json(response, 423, needPin ? "Hãy đặt mã PIN trước khi làm việc"
                        : "Màn hình đang khóa, hãy nhập PIN để mở");
                return;
            }
        } else if (!api || !"GET".equals(request.getMethod())) {
            AuthSession.touch(session);   // mở trang / gửi dữ liệu = đang thao tác (GET API tự động không tính)
        }
        if (isManagerOnly(path) && !AuthSession.can(session, AccountDAO.MANAGE_PERMISSION)) {
            if (api) {
                json(response, 403, "Chỉ chủ cửa hàng mới quản lý được tài khoản");
            } else {
                response.sendRedirect(request.getContextPath() + "/index.html");
            }
            return;
        }
        String required = requiredPermission(path);
        if (required != null && !canAny(session, required)) {   // [Quyền quầy] hỗ trợ "A|B"
            if (api) {
                json(response, 403, "Bạn không có quyền truy cập chức năng này");
            } else {
                response.sendRedirect(request.getContextPath() + "/index.html");
            }
            return;
        }
        // Mỗi nhân viên 1 tài khoản: người thao tác = user_id của phiên, gửi xuống DB qua app.user_id
        CurrentUser.bind((Integer) session.getAttribute(AuthSession.USER_ID));
        try {
            chain.doFilter(req, res);
        } finally {
            CurrentUser.clear();
        }
    }

    /**
     * Phân quyền theo đường dẫn: trang / API -> mã quyền cần có (bảng permissions).
     * Khóa kết thúc bằng "/" hoặc "*" = khớp theo tiền tố, còn lại khớp đúng đường dẫn (và cả "/..." bên dưới).
     * Nhân viên quầy (STAFF) không vào trang quản lý sản phẩm, danh mục hoặc kho;
     * trang QR là ngoại lệ chỉ đọc, còn các thao tác ghi vẫn được kiểm tra bởi ProductController.
     */
    private static final Map<String, String> PATH_PERMISSIONS = new LinkedHashMap<>();
    static {
        // Sản phẩm & giá bán
        PATH_PERMISSIONS.put("/pages/minhpvth08530/minhpvth08530.html", "PRODUCT_MANAGE");
        // /qr.html và GET /api/products cho nhân viên đăng nhập xem/báo lỗi QR;
        // ProductController vẫn yêu cầu PRODUCT_MANAGE cho mọi thao tác ghi.
        PATH_PERMISSIONS.put("/api/variants", "PRODUCT_MANAGE");
        PATH_PERMISSIONS.put("/api/variant-images", "PRODUCT_MANAGE");
        PATH_PERMISSIONS.put("/api/product-lookups", "PRODUCT_MANAGE");
        // Danh mục & nhà cung cấp
        PATH_PERMISSIONS.put("/pages/hieulnmth08470/hieulnmth08470.html", "CATALOG_MANAGE");
        PATH_PERMISSIONS.put("/danh-muc", "CATALOG_MANAGE");
        // 12/12 Thử tính điểm + cảnh báo độ cao: trang Sản phẩm cũng gọi (đặt trước /api/danh-muc để khớp trước)
        PATH_PERMISSIONS.put("/api/danh-muc/thu-tinh", "CATALOG_MANAGE|PRODUCT_MANAGE");
        PATH_PERMISSIONS.put("/api/danh-muc", "CATALOG_MANAGE");
        // Kho hàng: nhập kho, tồn kho, kiểm kê, thông báo kho
        // [Quyền quầy - hieulnmth08470] "A|B" = có 1 trong các quyền là vào được.
        // Quầy: INVENTORY_VIEW xem tồn kho, INVENTORY_COUNT kiểm kê gửi chờ duyệt;
        // các thao tác quản lý vẫn do controller kiểm tra INVENTORY_MANAGE.
        PATH_PERMISSIONS.put("/pages/hieulnmth08470/kho-hang.html", "INVENTORY_MANAGE|INVENTORY_VIEW");
        PATH_PERMISSIONS.put("/pages/hieulnmth08470/kiem-ke.html", "INVENTORY_MANAGE|INVENTORY_COUNT");
        PATH_PERMISSIONS.put("/pages/hieulnmth08470/thong-bao.html", "INVENTORY_MANAGE");
        PATH_PERMISSIONS.put("/pages/quangndth08631/nhap-kho.html", "INVENTORY_MANAGE");
        PATH_PERMISSIONS.put("/pages/minhpvth08530/tai-anh-nhap-hang.html", "INVENTORY_MANAGE");
        PATH_PERMISSIONS.put("/minhpvth08530/ai-stock-in", "INVENTORY_MANAGE");
        PATH_PERMISSIONS.put("/api/kho", "INVENTORY_MANAGE|INVENTORY_VIEW|INVENTORY_COUNT");   // [Quyền quầy]
        PATH_PERMISSIONS.put("/api/kiem-ke", "INVENTORY_MANAGE|INVENTORY_COUNT");               // [Quyền quầy]
        PATH_PERMISSIONS.put("/api/purchase-invoices", "INVENTORY_MANAGE");
        // Nhập hàng theo hóa đơn (longdtta00178, 10/12): trang gộp nhập tay + quét AI, lô chờ bổ sung
        PATH_PERMISSIONS.put("/pages/longdtta00178/nhap-hang.html", "INVENTORY_MANAGE");
        PATH_PERMISSIONS.put("/api/nhap-hang", "INVENTORY_MANAGE");
        // Báo cáo: trang thống kê nay là trang Tổng quan (index.html, ai đăng nhập cũng vào được);
        // bao-cao.html chỉ còn chuyển hướng về index.html. Nhân viên quầy (SALES_POS) gọi được API
        // nhưng ReportController chỉ trả số liệu bán hàng của hôm nay; báo cáo đầy đủ cần REPORT_VIEW.
        PATH_PERMISSIONS.put("/api/reports", "REPORT_VIEW|SALES_POS");
        // Bán hàng (tên trang đúng theo thư mục pages/longdtta00178 và menu shared.js; trước đây trỏ vào
        // longdtta00178.html / longdtta001782.html / longdtta001784.html không còn tồn tại nên các trang này
        // không được kiểm tra quyền ở cấp trang). API bán hàng vẫn do controller tự kiểm tra.
        PATH_PERMISSIONS.put("/pages/longdtta00178/pos.html", "SALES_POS");
        PATH_PERMISSIONS.put("/pages/longdtta00178/hoa-don.html", "SALES_INVOICE_VIEW");
        PATH_PERMISSIONS.put("/pages/longdtta00178/doi-tra.html",
                "SALES_RETURN_REQUEST|SALES_RETURN_COUNTER|SALES_RETURN_APPROVE|SALES_DEFECT_RESOLVE");
        PATH_PERMISSIONS.put("/pages/longdtta00178/cau-hinh-ban-hang.html", "SALES_CONFIG");
        // Khách hàng ở quầy: tra SĐT, gắn / gỡ khách vào đơn (longdtta00178)
        PATH_PERMISSIONS.put("/api/khach-hang", "CUSTOMER_LOOKUP");
        PATH_PERMISSIONS.put("/api/khach-hang-quan-ly", "CUSTOMER_MANAGE");
        PATH_PERMISSIONS.put("/pages/longdtta00178/khach-hang.html", "CUSTOMER_MANAGE");
        // Voucher: áp mã ở quầy (chủ, nhân viên) / quản lý chiến dịch (chủ)
        PATH_PERMISSIONS.put("/api/ban-hang/voucher", "VOUCHER_APPLY");
        PATH_PERMISSIONS.put("/api/voucher", "VOUCHER_MANAGE");
        PATH_PERMISSIONS.put("/pages/voucher/voucher.html", "VOUCHER_MANAGE");
    }

    /** [Quyền quầy - hieulnmth08470] Có ít nhất 1 quyền trong chuỗi "A|B|C" (chuỗi 1 quyền vẫn như cũ). */
    private static boolean canAny(HttpSession session, String required) {
        for (String permission : required.split("\\|")) {
            if (AuthSession.can(session, permission.strip())) {
                return true;
            }
        }
        return false;
    }

    private static String requiredPermission(String path) {
        for (Map.Entry<String, String> e : PATH_PERMISSIONS.entrySet()) {
            String key = e.getKey();
            if (path.equals(key) || path.startsWith(key + "/")) {
                return e.getValue();
            }
        }
        return null;
    }

    private static boolean isPublic(String path) {
        return path.equals(LOGIN_PAGE)
                || path.startsWith("/assets/")
                // Trang khách quét QR sản phẩm (Trần Trọng Hiếu): /p/<token> và API /api/khach/*.
                // Không phụ thuộc thứ tự filter KhachCongVao (web.xml) với filter này (annotation).
                || path.equals("/p") || path.startsWith("/p/")
                || path.startsWith("/api/khach/")
                || path.equals("/pages/hieuttth08297/hieuttth08297.html")
                || path.equals("/api/auth")
                // Khách hàng thành viên (longdtta00178): trang /thanh-vien, API /api/thanh-vien/*, QR hóa đơn /hd/<token>.
                // Đây là phiên KHÁCH (CustomerSession), không phải phiên nhân viên; API tự kiểm tra đăng nhập khách.
                || path.equals("/thanh-vien") || path.startsWith("/thanh-vien/")
                || path.startsWith("/api/thanh-vien/")
                || path.startsWith("/hd/")
                || path.equals("/favicon.ico")
                || path.equals("/api/sepay/webhook")
                || path.equals("/lo.html")                  // trang thông tin lô khi quét QR bằng điện thoại
                // Actuator cho thầy đo thời gian chạy / test web: mở toàn bộ, không cần đăng nhập (chỉ đọc số liệu).
                || path.equals("/actuator") || path.startsWith("/actuator/");
    }

    /**
     * Khách quét QR lô: cho GET /api/lot-qr?code=... (ảnh / thông tin lô) không cần đăng nhập.
     * Các chức năng còn lại của /api/lot-qr (theo lotId, ZIP, in tem, tạo QR) vẫn bắt đăng nhập.
     */
    private static boolean isPublicLotQr(HttpServletRequest request, String path) {
        return path.equals("/api/lot-qr") && "GET".equals(request.getMethod())
                && request.getParameter("code") != null
                && request.getParameter("lotIds") == null
                && request.getParameter("lotId") == null;
    }

    /** Người dùng mở một trang (HTML) bằng trình duyệt. */
    private static boolean isPageView(HttpServletRequest request, String path) {
        return "GET".equals(request.getMethod())
                && (path.isEmpty() || path.endsWith("/") || path.endsWith(".html"));
    }

    private static boolean isManagerOnly(String path) {
        return path.equals("/pages/minhpvth08530/tai-khoan.html") || path.startsWith("/api/accounts");
    }

    private static void json(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        response.getWriter().write("{\"ok\":false,\"error\":\"" + message + "\"}");
    }
}