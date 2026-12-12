package controllers.common;

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import controllers.minhpvth08530.Json;
import controllers.minhpvth08530.AuthSession;
import dao.hieulnmth08470.InventoryDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import service.LotQrService;
import service.LotQrService.LotLabel;

/**
 * Mã QR của lô (dùng chung cho trang Kho, Nhập kho, Bán hàng và trang công khai lo.html).
 * <pre>
 * GET  /api/lot-qr?lotId=5  | ?code=LOT01          -> ảnh PNG (QR = URL lo.html?code=..., chữ: mã lô, SKU, HSD)
 *                       &amp;download=1               -> tải file QR_&lt;mã lô&gt;.png
 * GET  /api/lot-qr?code=LOT01&amp;s=SIG&amp;info=1         -> JSON thông tin lô, genuine = chữ ký QR đúng (công khai; đăng nhập thì thêm tồn, giá nhập...)
 * GET  /api/lot-qr?lotIds=1,2,3&amp;download=zip        -> ZIP nhiều ảnh QR            (cần đăng nhập)
 * GET  /api/lot-qr?lotIds=1,2,3&amp;print=1             -> trang HTML in tem A4         (cần đăng nhập)
 * POST action=generateMissing [purchaseInvoiceId]  -> tạo QR cho lô chưa có        (INVENTORY_MANAGE)
 * POST action=regenerate&amp;lotId=                    -> tạo lại, ghi đè Cloudinary    (INVENTORY_MANAGE)
 * POST action=regenerateAll                        -> tạo lại tất cả               (INVENTORY_MANAGE)
 * </pre>
 * AuthFilter cho phép GET có tham số code mà không cần đăng nhập (khách quét QR bằng điện thoại).
 */
@WebServlet("/api/lot-qr")
public class LotQrController extends HttpServlet {

    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final int MAX_BATCH = 200;
    private static final String MANAGE = InventoryDAO.MANAGE_PERMISSION;

    private final InventoryDAO inventory = new InventoryDAO();

    // ================================================================== GET

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        HttpSession session = AuthSession.current(req);
        try {
            String lotIds = req.getParameter("lotIds");
            if (lotIds != null && !lotIds.isBlank()) {
                if (session == null) {
                    json(resp, 401, error("Phiên đăng nhập đã hết, hãy đăng nhập lại"));
                    return;
                }
                List<Long> ids = parseIds(lotIds);
                List<LotLabel> lots = LotQrService.findByIds(ids);
                if (lots.isEmpty()) {
                    json(resp, 404, error("Không tìm thấy lô nào trong danh sách đã chọn"));
                    return;
                }
                if ("zip".equalsIgnoreCase(req.getParameter("download"))) {
                    zip(resp, lots);
                } else if ("1".equals(req.getParameter("print"))) {
                    printPage(req, resp, lots);
                } else {
                    json(resp, 400, error("Chọn download=zip hoặc print=1"));
                }
                return;
            }

            String code = LotQrService.extractLotCode(req.getParameter("code"));
            String lotIdText = req.getParameter("lotId");
            if (code == null && (lotIdText == null || lotIdText.isBlank())) {
                json(resp, 400, error("Thiếu mã lô (lotId hoặc code)"));
                return;
            }

            if ("1".equals(req.getParameter("info"))) {
                if (code == null) {
                    json(resp, 400, error("Thiếu mã lô (code)"));
                    return;
                }
                // Tem chính hãng: link QR có chữ ký đúng (lo.html gửi lại nguyên code + s)
                String sig = req.getParameter("s");
                boolean genuine = sig != null && LotQrService.isSigned(
                        "lo.html?code=" + java.net.URLEncoder.encode(code, java.nio.charset.StandardCharsets.UTF_8)
                        + "&s=" + java.net.URLEncoder.encode(sig, java.nio.charset.StandardCharsets.UTF_8));
                info(resp, session, code, genuine);
                return;
            }

            LotLabel lot;
            if (code != null) {
                lot = LotQrService.findByCode(code);
            } else {
                if (session == null) {
                    json(resp, 401, error("Phiên đăng nhập đã hết, hãy đăng nhập lại"));
                    return;
                }
                lot = LotQrService.findById(Long.parseLong(lotIdText.strip()));
            }
            if (lot == null) {
                json(resp, 404, error("Không tìm thấy lô" + (code != null ? " có mã " + code : "")));
                return;
            }
            byte[] png = LotQrService.labelPng(lot, 480);
            resp.setContentType("image/png");
            resp.setHeader("Cache-Control", "no-cache");
            if ("1".equals(req.getParameter("download"))) {
                resp.setHeader("Content-Disposition", "attachment; filename=\"" + LotQrService.fileNameOf(lot.lotCode()) + "\"");
            }
            resp.setContentLength(png.length);
            resp.getOutputStream().write(png);
        } catch (NumberFormatException e) {
            json(resp, 400, error("Mã lô không hợp lệ"));
        } catch (IllegalArgumentException e) {
            json(resp, 400, error(e.getMessage()));
        } catch (Exception e) {
            log("Lỗi API lot-qr", e);
            if (!resp.isCommitted()) json(resp, 500, error("Lỗi hệ thống khi đọc lô, vui lòng thử lại"));
        }
    }

    /** JSON thông tin lô. Chưa đăng nhập: chỉ thông tin cho khách; đã đăng nhập: thêm tồn, giá nhập, SKU, NCC, phiếu nhập. */
    private void info(HttpServletResponse resp, HttpSession session, String code, boolean genuine) throws Exception {
        Map<String, Object> row = inventory.lotInfoByCode(code);
        if (row == null) {
            json(resp, 404, error("Không tìm thấy lô có mã " + code));
            return;
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("lotCode", row.get("lotCode"));
        body.put("genuine", genuine);                     // QR có chữ ký đúng của cửa hàng
        body.put("productName", row.get("productName"));
        body.put("variantName", row.get("variantName"));
        body.put("regionName", row.get("regionName"));
        body.put("provinceName", row.get("provinceName"));
        body.put("varietyName", row.get("varietyName"));
        body.put("processName", row.get("processName"));
        body.put("roastName", row.get("roastName"));
        body.put("weightG", row.get("weightG"));
        body.put("grindName", row.get("grindName"));
        body.put("roastDate", row.get("roastDate"));
        // 12/12 độ tươi (công khai cho khách): nguyên hạt tính từ ngày rang, xay sẵn từ ngày xay
        body.put("grindDate", row.get("grindDate"));
        body.put("isWholeBean", row.get("isWholeBean"));
        body.put("ageDays", row.get("ageDays"));
        body.put("freshness", row.get("freshness"));
        body.put("freshnessLabel", row.get("freshnessLabel"));
        body.put("nextChangeDate", row.get("nextChangeDate"));
        body.put("expiryDate", row.get("expiryDate"));
        body.put("daysLeft", row.get("daysLeft"));
        body.put("nearExpiryDays", row.get("nearExpiryDays"));
        body.put("expiryStatus", row.get("expiryStatus"));
        // 12/12 hộ chiếu lô: nguồn nhân theo lô, mùa vụ, kiểm hàng khi nhập, blend, công thức pha
        body.put("sourceName", row.get("sourceName"));
        body.put("producerName", row.get("producerName"));
        body.put("sourceRegionName", row.get("sourceRegionName"));
        body.put("altitudeM", row.get("sourceAltitudeM"));
        body.put("altitudeMinM", row.get("altitudeMinM"));
        body.put("altitudeMaxM", row.get("altitudeMaxM"));
        body.put("harvestSeason", row.get("harvestSeason"));
        body.put("qcResult", row.get("qcResult"));
        body.put("qcCheckedAt", row.get("qcCheckedAt"));
        body.put("qcDefectPct", row.get("qcDefectPct"));
        if (row.get("packageId") != null && row.get("grindSizeId") != null) {
            Map<String, Object> passport = inventory.lotPassport(((Number) row.get("packageId")).intValue(),
                    ((Number) row.get("grindSizeId")).intValue(), !Boolean.FALSE.equals(row.get("isWholeBean")));
            body.put("blend", passport.get("blend"));
            body.put("brew", passport.get("brew"));
        }
        Object token = row.get("qrToken");
        body.put("productPageUrl", token == null ? null : LotQrService.baseUrl() + "/p/" + token);
        boolean loggedIn = session != null;
        body.put("loggedIn", loggedIn);
        if (loggedIn) {
            body.put("lotId", row.get("lotId"));
            body.put("sku", row.get("sku"));
            body.put("quantityOnHand", row.get("quantityOnHand"));
            body.put("unitCost", row.get("unitCost"));
            body.put("supplierName", row.get("supplierName"));
            body.put("purchaseInvoiceNo", row.get("purchaseInvoiceNo"));
            body.put("purchaseInvoiceDate", row.get("purchaseInvoiceDate"));
            body.put("qrUrl", row.get("qrUrl"));
            body.put("qrContent", LotQrService.qrContent(String.valueOf(row.get("lotCode"))));
            body.put("baseUrlConfigured", LotQrService.baseUrlConfigured());
            body.put("canManage", AuthSession.can(session, MANAGE));
        }
        json(resp, 200, body);
    }

    private void zip(HttpServletResponse resp, List<LotLabel> lots) throws IOException {
        resp.setContentType("application/zip");
        resp.setHeader("Cache-Control", "no-store");
        resp.setHeader("Content-Disposition", "attachment; filename=\"QR_lo_hang_" + LocalDate.now() + ".zip\"");
        Set<String> names = new HashSet<>();
        try (ZipOutputStream zip = new ZipOutputStream(resp.getOutputStream())) {
            for (LotLabel lot : lots) {
                String name = LotQrService.fileNameOf(lot.lotCode());
                if (!names.add(name)) name = lot.lotId() + "_" + name;
                zip.putNextEntry(new ZipEntry(name));
                zip.write(LotQrService.labelPng(lot, 480));
                zip.closeEntry();
            }
        }
    }

    /** Trang tem in: lưới 3 x 4 tem trên mỗi trang A4, có CSS @media print. */
    private void printPage(HttpServletRequest req, HttpServletResponse resp, List<LotLabel> lots) throws IOException {
        String ctx = req.getContextPath();
        resp.setCharacterEncoding("UTF-8");
        resp.setContentType("text/html;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        PrintWriter out = resp.getWriter();
        out.println("""
                <!DOCTYPE html>
                <html lang="vi"><head><meta charset="UTF-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>In tem QR lô hàng</title>
                <style>
                  * { box-sizing: border-box; }
                  body { margin: 0; font-family: Arial, Helvetica, sans-serif; color: #222; background: #f2efe9; }
                  .bar { position: sticky; top: 0; display: flex; gap: 12px; align-items: center; padding: 12px 20px;
                         background: #3b2a1e; color: #fff; z-index: 2; }
                  .bar b { flex: 1; }
                  .bar button { padding: 8px 18px; border: 0; border-radius: 6px; font-size: 15px; cursor: pointer;
                                background: #e7b86a; color: #3b2a1e; font-weight: bold; }
                  .sheet { width: 210mm; min-height: 297mm; margin: 16px auto; padding: 8mm; background: #fff;
                           display: grid; grid-template-columns: repeat(3, 1fr); grid-auto-rows: 68mm; gap: 4mm;
                           box-shadow: 0 2px 10px rgba(0,0,0,.15); }
                  .label { border: 1px dashed #bbb; border-radius: 4px; padding: 2mm; display: flex; flex-direction: column;
                           align-items: center; justify-content: center; text-align: center; break-inside: avoid; }
                  .label img { width: 44mm; height: 44mm; image-rendering: pixelated; }
                  .label .code { font-weight: bold; font-size: 11pt; margin-top: 1mm; word-break: break-all; }
                  .label .sub { font-size: 9pt; }
                  @page { size: A4; margin: 0; }
                  @media print {
                    body { background: #fff; }
                    .bar { display: none; }
                    .sheet { margin: 0; box-shadow: none; page-break-after: always; }
                    .sheet:last-child { page-break-after: auto; }
                  }
                </style></head><body>
                """);
        // [Minh 10/12] copies=stock: mỗi lô in số tem = số túi đang tồn (tối đa 600 tem / lần)
        int lotCount = lots.size();
        if ("stock".equals(req.getParameter("copies"))) {
            Map<Long, Integer> stock;
            try {
                stock = LotQrService.stockOf(lots.stream().map(LotLabel::lotId).toList());
            } catch (java.sql.SQLException e) {
                throw new IOException("Không đọc được tồn lô", e);
            }
            List<LotLabel> copies = new ArrayList<>();
            for (LotLabel lot : lots) {
                int n = Math.max(1, stock.getOrDefault(lot.lotId(), 1));
                for (int k = 0; k < n && copies.size() < 600; k++) copies.add(lot);
            }
            lots = copies;
        }
        out.println("<div class=\"bar\"><b>In tem QR: " + lotCount + " lô, " + lots.size() + " tem — "
                + (int) Math.ceil(lots.size() / 12.0) + " trang A4</b>"
                + "<button onclick=\"window.print()\">In tem</button>"
                + "<button onclick=\"window.close()\">Đóng</button></div>");
        final int perPage = 12;
        for (int i = 0; i < lots.size(); i += perPage) {
            out.println("<div class=\"sheet\">");
            for (LotLabel lot : lots.subList(i, Math.min(lots.size(), i + perPage))) {
                // dùng ảnh QR thuần (không chữ) để chữ HTML in rõ hơn
                String img = ctx + "/api/lot-qr?print=img&lotId=" + lot.lotId();
                out.println("<div class=\"label\"><img src=\"" + esc(img) + "\" alt=\"QR " + esc(lot.lotCode()) + "\">"
                        + "<div class=\"code\">" + esc(lot.lotCode()) + "</div>"
                        + "<div class=\"sub\">" + esc(lot.sku()) + "</div>"
                        + "<div class=\"sub\">HSD " + (lot.expiryDate() == null ? "" : lot.expiryDate().format(DMY)) + "</div></div>");
            }
            out.println("</div>");
        }
        out.println("""
                <script>
                  // chờ ảnh tải xong rồi mới mở hộp thoại in
                  window.addEventListener('load', function () { setTimeout(function () { window.print(); }, 300); });
                </script>
                </body></html>
                """);
    }

    // ================================================================== POST

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        HttpSession session = AuthSession.current(req);
        if (session == null) {
            json(resp, 401, error("Phiên đăng nhập đã hết, hãy đăng nhập lại"));
            return;
        }
        if (!AuthSession.can(session, MANAGE)) {
            json(resp, 403, error("Chỉ chủ cửa hàng (quyền quản lý kho) được tạo mã QR"));
            return;
        }
        String action = req.getParameter("action");
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("ok", true);
            body.put("cloud", LotQrService.cloudEnabled());
            switch (action == null ? "" : action) {
                case "generateMissing" -> {
                    String invoice = req.getParameter("purchaseInvoiceId");
                    int created = LotQrService.ensureForPurchaseInvoice(
                            invoice == null || invoice.isBlank() ? null : Long.valueOf(invoice.strip()));
                    body.put("created", created);
                    body.put("message", LotQrService.cloudEnabled()
                            ? "Đã tạo QR cho " + created + " lô"
                            : "Chưa cấu hình Cloudinary (CLOUDINARY_URL), ảnh QR vẫn xem / tải trực tiếp được");
                }
                case "regenerate" -> {
                    String lotId = req.getParameter("lotId");
                    if (lotId == null || lotId.isBlank()) {
                        json(resp, 400, error("Thiếu mã lô"));
                        return;
                    }
                    LotLabel lot = LotQrService.regenerate(Long.parseLong(lotId.strip()));
                    if (lot == null) {
                        json(resp, 404, error("Không tìm thấy lô #" + lotId));
                        return;
                    }
                    body.put("created", 1);
                    body.put("lotId", lot.lotId());
                    body.put("qrUrl", lot.qrUrl());
                    body.put("message", "Đã tạo lại QR cho lô " + lot.lotCode());
                }
                case "regenerateAll" -> {
                    int count = LotQrService.regenerateAll();
                    body.put("created", count);
                    body.put("message", "Đã tạo lại QR cho " + count + " lô");
                }
                default -> {
                    json(resp, 400, error("Thao tác không hợp lệ"));
                    return;
                }
            }
            json(resp, 200, body);
        } catch (NumberFormatException e) {
            json(resp, 400, error("Giá trị số không hợp lệ"));
        } catch (IllegalStateException e) {
            json(resp, 409, error(e.getMessage()));
        } catch (Exception e) {
            log("Lỗi tạo QR lô", e);
            json(resp, 500, error("Lỗi tạo QR: " + e.getMessage()));
        }
    }

    // ================================================================== tiện ích

    /** Ảnh QR thuần (không chữ) cho trang in tem: GET ?print=img&lotId= */
    @Override
    protected void service(HttpServletRequest req, HttpServletResponse resp)
            throws jakarta.servlet.ServletException, IOException {
        // Chưa cấu hình APP_BASE_URL thì nội dung QR lấy theo địa chỉ đang mở web (IP / tên miền), không dính localhost
        LotQrService.useRequest(req);
        try {
            serviceInner(req, resp);
        } finally {
            LotQrService.clearRequest();
        }
    }

    private void serviceInner(HttpServletRequest req, HttpServletResponse resp)
            throws jakarta.servlet.ServletException, IOException {
        if ("GET".equals(req.getMethod()) && "img".equals(req.getParameter("print"))) {
            if (AuthSession.current(req) == null) {
                json(resp, 401, error("Phiên đăng nhập đã hết, hãy đăng nhập lại"));
                return;
            }
            try {
                LotLabel lot = LotQrService.findById(Long.parseLong(req.getParameter("lotId")));
                if (lot == null) {
                    json(resp, 404, error("Không tìm thấy lô"));
                    return;
                }
                byte[] png = LotQrService.png(LotQrService.qrContent(lot.lotCode()), 360);
                resp.setContentType("image/png");
                resp.setHeader("Cache-Control", "private, max-age=600");
                OutputStream out = resp.getOutputStream();
                out.write(png);
            } catch (NumberFormatException e) {
                json(resp, 400, error("Mã lô không hợp lệ"));
            } catch (Exception e) {
                log("Lỗi ảnh tem QR", e);
                json(resp, 500, error("Lỗi tạo ảnh QR"));
            }
            return;
        }
        super.service(req, resp);
    }

    private static List<Long> parseIds(String text) {
        List<Long> ids = new ArrayList<>();
        for (String part : text.split(",")) {
            if (!part.isBlank()) {
                long id = Long.parseLong(part.strip());
                if (!ids.contains(id)) ids.add(id);
            }
        }
        if (ids.size() > MAX_BATCH) {
            throw new IllegalArgumentException("Tối đa " + MAX_BATCH + " lô mỗi lần, hãy chọn bớt");
        }
        return ids;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", message);
        return body;
    }

    private static void json(HttpServletResponse resp, int status, Object body) throws IOException {
        resp.setStatus(status);
        resp.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json;charset=UTF-8");
        resp.setHeader("Cache-Control", "no-store");
        resp.getWriter().write(Json.stringify(body));
    }

    private static String esc(String value) {
        if (value == null) return "";
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
