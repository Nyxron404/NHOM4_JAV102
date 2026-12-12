package controllers.longdtta00178;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.BaseController;
import controllers.minhpvth08530.InvoiceImageStorage;
import dao.longdtta00178.PurchaseDAO;
import dao.minhpvth08530.InvoiceImageHashDAO;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import service.LotQrService;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Nhập hàng theo hóa đơn (longdtta00178, 10/12/2026) — quyền INVENTORY_MANAGE (AuthFilter + writePermission).
 * Trang: pages/longdtta00178/nhap-hang.html. Đọc ảnh bằng AI vẫn gọi /minhpvth08530/ai-stock-in (action=scan).
 * <pre>
 * GET  /api/nhap-hang?action=lookups                        NCC, biến thể, ánh xạ, số lô chờ bổ sung
 * GET  /api/nhap-hang?action=list&amp;q=&amp;supplierId=&amp;from=&amp;to=   danh sách phiếu nhập
 * GET  /api/nhap-hang?action=detail&amp;id=                     phiếu + dòng + lô
 * GET  /api/nhap-hang?action=similar&amp;supplierId=&amp;date=&amp;total=  hóa đơn giống (cảnh báo nhập trùng)
 * GET  /api/nhap-hang?action=pending&amp;q=&amp;supplierId=&amp;missing=VARIANT|EXPIRY|PRICE
 * POST action=create   (multipart) phần đầu + các dòng itemName[], unit[], variantId[], quantity[], unitPrice[],
 *                      discount[] (form đã bỏ, vẫn nhận), salePrice[] (>= giá vốn), weightG[], expiryDate[], roastDate[] + image
 *                      Ảnh đã dùng cho phiếu khác -> 409 "Ảnh hóa đơn này đã dùng..." (gửi lại force=1 để vẫn nhập)
 * POST action=updateLots  lotIds=1,2,3 variantId expiryDate roastDate salePrice (bỏ trống = giữ nguyên)
 * POST action=split       lotId quantity expiryDate roastDate
 * POST action=origin      lotIds sourceId | (sourceName regionId producerName altitudeM) harvestSeason (12/12)
 * GET  action=qcHistory   lotId: các lần kiểm hàng của lô (12/12)
 * POST action=qc          lotId ok_<key>=1|0 note_<key> defectPct note: phiếu kiểm hàng khi nhập (12/12)
 * </pre>
 */
@WebServlet("/api/nhap-hang")
@MultipartConfig(maxFileSize = 10 * 1024 * 1024, maxRequestSize = 12 * 1024 * 1024)
public class PurchaseController extends BaseController {

    private final PurchaseDAO dao = new PurchaseDAO();

    @Override
    protected String writePermission() {
        return "INVENTORY_MANAGE";
    }

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        return switch (action(request)) {
            case "lookups" -> dao.lookups();
            case "list" -> dao.list(text(request, "q"), optionalInt(request, "supplierId"),
                    day(request, "from"), day(request, "to"));
            case "detail" -> found(dao.detail(Long.parseLong(need(request, "id"))), "phiếu nhập");
            case "similar" -> dao.similar(optionalInt(request, "supplierId"), day(request, "date"), amount(request, "total"));
            case "pending" -> dao.pendingLots(text(request, "q"), optionalInt(request, "supplierId"), text(request, "missing"));
            case "qcHistory" -> dao.qualityHistory(Long.parseLong(need(request, "lotId")));
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        };
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        int userId = currentUserId(request);
        switch (action(request)) {
            case "create" -> {
                return create(request, userId);
            }
            case "updateLots" -> {
                List<Long> ids = new ArrayList<>();
                for (String s : need(request, "lotIds").split(",")) {
                    if (!s.isBlank()) ids.add(Long.parseLong(s.strip()));
                }
                int n = dao.updateLots(ids, optionalInt(request, "variantId"), day(request, "expiryDate"),
                        day(request, "roastDate"), day(request, "grindDate"), amount(request, "salePrice"), userId);
                // [Minh 10/12] lô vừa đủ điều kiện bán: tạo / vẽ lại QR (tên, HSD trên tem có thể đổi), trả về để in tem
                List<Long> ready;
                LotQrService.useRequest(request);
                try {
                    ready = LotQrService.refreshLots(ids);
                } finally {
                    LotQrService.clearRequest();
                }
                return ok("Đã cập nhật " + n + " lô" + (ready.isEmpty() ? "" : ", " + ready.size() + " lô đủ điều kiện bán đã có QR"),
                        "readyLotIds", ready);
            }
            case "split" -> {
                LocalDate exp = day(request, "expiryDate");
                Map<String, Object> r = dao.splitLot(Long.parseLong(need(request, "lotId")),
                        requiredInt(request, "quantity", "số lượng tách"), exp, day(request, "roastDate"), userId);
                LotQrService.afterPurchaseConfirmed(((Number) r.get("invoiceId")).longValue(), request);
                return ok("Đã tách ra lô " + r.get("lotCode"), "lot", r);
            }
            case "origin" -> {      // 12/12 nguồn gốc theo lô
                List<Long> ids = new ArrayList<>();
                for (String s : need(request, "lotIds").split(",")) {
                    if (!s.isBlank()) ids.add(Long.parseLong(s.strip()));
                }
                int n = dao.setOrigin(ids, optionalInt(request, "sourceId"), text(request, "sourceName"),
                        optionalInt(request, "regionId"), text(request, "producerName"), optionalInt(request, "altitudeM"),
                        text(request, "harvestSeason"));
                return ok("Đã ghi nguồn gốc cho " + n + " lô");
            }
            case "qc" -> {
                long lotId = Long.parseLong(need(request, "lotId"));
                Map<String, Boolean> ok = new LinkedHashMap<>();
                Map<String, String> notes = new LinkedHashMap<>();
                for (PurchaseDAO.QcCriterion c : PurchaseDAO.QC_WHOLE) readQc(request, c.key(), ok, notes);
                for (PurchaseDAO.QcCriterion c : PurchaseDAO.QC_GROUND) readQc(request, c.key(), ok, notes);
                Map<String, Object> r = dao.qualityCheck(lotId, ok, notes, amount(request, "defectPct"),
                        text(request, "note"), userId);
                List<Long> ready = List.of();
                if ("PASSED".equals(r.get("result"))) {     // lô vừa đủ điều kiện bán: tạo QR để in tem
                    LotQrService.useRequest(request);
                    try {
                        ready = LotQrService.refreshLots(List.of(lotId));
                    } finally {
                        LotQrService.clearRequest();
                    }
                }
                return ok("PASSED".equals(r.get("result")) ? "Lô " + r.get("lotCode") + " đạt kiểm hàng"
                                + (ready.isEmpty() ? ", còn thiếu thông tin khác nên chưa bán" : ", đã mở bán")
                                : "Lô " + r.get("lotCode") + " không đạt, giữ ở Chờ bổ sung",
                        "check", Map.of("result", r.get("result"), "readyLotIds", ready));
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
    }

    private static void readQc(HttpServletRequest request, String key, Map<String, Boolean> ok, Map<String, String> notes) {
        String v = request.getParameter("ok_" + key);
        if ("1".equals(v)) ok.put(key, true);
        else if ("0".equals(v)) ok.put(key, false);
        String n = request.getParameter("note_" + key);
        if (n != null) notes.put(key, n);
    }

    private Object create(HttpServletRequest request, int userId) throws Exception {
        String sid = text(request, "supplierId");
        PurchaseDAO.Header h = new PurchaseDAO.Header(
                sid == null || "NEW".equals(sid) ? null : Integer.valueOf(sid.strip()),
                text(request, "supplierName"), text(request, "supplierPhone"), text(request, "supplierAddress"),
                text(request, "invoiceNo"), day(request, "invoiceDate"), amount(request, "paperTotal"),
                text(request, "sellerName"), text(request, "sellerPhone"), text(request, "note"),
                "1".equals(text(request, "ai")));
        List<PurchaseDAO.Line> lines = readLines(request);

        // Ảnh hóa đơn lưu trước (ngoài transaction); lỗi DB thì xóa lại ảnh
        InvoiceImageStorage storage = new InvoiceImageStorage(getServletContext());
        InvoiceImageStorage.Stored stored = null;
        String imageHash = null;   // SHA-256 ảnh gốc (phần Minh): cảnh báo nhập lại ảnh hóa đơn cũ
        Part image = request.getPart("image");
        if (image != null && image.getSize() > 0) {
            String ext = InvoiceImageStorage.extension(image.getContentType());
            if (ext == null || image.getSize() > InvoiceImageStorage.MAX_BYTES) {
                throw new IllegalArgumentException("Ảnh hóa đơn phải là JPG, PNG hoặc WEBP, tối đa 10MB");
            }
            byte[] bytes;
            try (InputStream in = image.getInputStream()) {
                bytes = in.readAllBytes();
            }
            imageHash = InvoiceImageHashDAO.sha256(bytes);
            if (!"1".equals(text(request, "force"))) {
                String duplicate = InvoiceImageHashDAO.duplicateMessage(imageHash);
                if (duplicate != null) {
                    throw new ApiException(409, duplicate);
                }
            }
            stored = storage.save(bytes, ext, request.getContextPath());
        }
        PurchaseDAO.Created c;
        try {
            c = dao.create(h, lines, userId, stored == null ? null : stored.url(), stored == null ? null : stored.publicId());
        } catch (Exception e) {
            if (stored != null) storage.delete(stored.publicId());
            throw e;
        }
        try {
            InvoiceImageHashDAO.save(c.invoiceId(), imageHash);
        } catch (Exception e) {
            log("Không lưu được mã ảnh hóa đơn: " + e.getMessage());   // phiếu đã lưu, chỉ mất cảnh báo trùng
        }
        LotQrService.afterPurchaseConfirmed(c.invoiceId(), request);

        Map<String, Object> body = ok("Đã nhập " + c.lotCodes().size() + " lô: " + String.join(", ", c.lotCodes())
                + (c.pendingLots() > 0 ? ". " + c.pendingLots() + " lô chờ bổ sung biến thể / HSD / giá bán." : ""));
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("invoiceId", c.invoiceId());
        r.put("invoiceNo", c.invoiceNo());
        r.put("supplierId", c.supplierId());
        r.put("newSupplier", c.newSupplier());
        r.put("lotCodes", c.lotCodes());
        r.put("pendingLots", c.pendingLots());
        try {
            r.put("qrLotIds", LotQrService.readyLotIdsOfInvoice(c.invoiceId()));   // [Minh] lô có QR, in tem ngay
        } catch (Exception e) {
            r.put("qrLotIds", List.of());
        }
        body.put("result", r);
        return body;
    }

    private static List<PurchaseDAO.Line> readLines(HttpServletRequest request) {
        String[] names = request.getParameterValues("itemName");
        if (names == null || names.length == 0) throw new IllegalArgumentException("Chưa có dòng hàng nào");
        if (names.length > 100) throw new IllegalArgumentException("Một phiếu tối đa 100 dòng");
        String[] units = request.getParameterValues("unit");
        String[] variants = request.getParameterValues("variantId");
        String[] qtys = request.getParameterValues("quantity");
        String[] prices = request.getParameterValues("unitPrice");
        String[] discounts = request.getParameterValues("discount");
        String[] weights = request.getParameterValues("weightG");
        String[] expiries = request.getParameterValues("expiryDate");
        String[] roasts = request.getParameterValues("roastDate");
        String[] grinds = request.getParameterValues("grindDate");  // 12/12 ngày xay (xay sẵn), trống được
        String[] sales = request.getParameterValues("salePrice");   // giá bán / đơn vị (Minh 10/12), trống = bổ sung sau
        List<PurchaseDAO.Line> lines = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            String n = "dòng " + (i + 1);
            String v = at(variants, i), w = at(weights, i), q = at(qtys, i);
            if (q == null) throw new IllegalArgumentException("Chưa nhập số lượng " + n);
            BigDecimal price = parseAmount(at(prices, i), "đơn giá " + n);
            if (price == null) throw new IllegalArgumentException("Chưa nhập đơn giá " + n);
            lines.add(new PurchaseDAO.Line(names[i], at(units, i),
                    v == null ? null : Integer.valueOf(v),
                    Integer.parseInt(q.replaceAll("[^0-9-]", "")),
                    price, parseAmount(at(discounts, i), "chiết khấu " + n),
                    w == null ? null : Integer.valueOf(w.replaceAll("[^0-9]", "")),
                    parseDay(at(expiries, i), "hạn sử dụng " + n), parseDay(at(roasts, i), "ngày rang " + n),
                    parseAmount(at(sales, i), "giá bán " + n), parseDay(at(grinds, i), "ngày xay " + n)));
        }
        return lines;
    }

    private static String at(String[] a, int i) {
        if (a == null || i >= a.length || a[i] == null || a[i].isBlank()) return null;
        return a[i].strip();
    }

    private static String need(HttpServletRequest request, String name) {
        String v = text(request, name);
        if (v == null) throw new IllegalArgumentException("Thiếu " + name);
        return v.strip();
    }

    private static LocalDate day(HttpServletRequest request, String name) {
        return parseDay(text(request, name), name);
    }

    private static LocalDate parseDay(String v, String label) {
        if (v == null || v.isBlank()) return null;
        try {
            return LocalDate.parse(v.strip());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("Ngày không hợp lệ: " + label);
        }
    }

    private static BigDecimal amount(HttpServletRequest request, String name) {
        return parseAmount(text(request, name), name);
    }

    /** "34.000" / "34,000" / "34000" -> 34000 (tiền Việt, không có phần lẻ). */
    private static BigDecimal parseAmount(String v, String label) {
        if (v == null || v.isBlank()) return null;
        String d = v.replaceAll("[^0-9]", "");
        if (d.isEmpty()) throw new IllegalArgumentException("Số tiền không hợp lệ: " + label);
        return new BigDecimal(d);
    }
}
