package controllers.longdtta00178;

import controllers.minhpvth08530.BaseController;
import controllers.minhpvth08530.InvoiceImageStorage;
import dao.longdtta00178.PurchaseDAO;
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
 * GET  /api/nhap-hang?action=mappings&amp;supplierId=
 * POST action=create   (multipart) phần đầu + các dòng itemName[], unit[], variantId[], quantity[], unitPrice[],
 *                      discount[], weightG[], expiryDate[], roastDate[] + image
 * POST action=updateLots  lotIds=1,2,3 variantId expiryDate roastDate salePrice (bỏ trống = giữ nguyên)
 * POST action=split       lotId quantity expiryDate roastDate
 * POST action=deleteMapping id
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
            case "mappings" -> dao.mappings(optionalInt(request, "supplierId"));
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
                        day(request, "roastDate"), amount(request, "salePrice"), userId);
                LotQrService.useRequest(request);
                try {
                    LotQrService.ensureForPurchaseInvoice(null);   // lô vừa có biến thể: tạo QR nếu chưa có
                } catch (Exception e) {
                    log("Không tạo được QR sau khi bổ sung lô: " + e.getMessage());
                } finally {
                    LotQrService.clearRequest();
                }
                return ok("Đã cập nhật " + n + " lô");
            }
            case "split" -> {
                LocalDate exp = day(request, "expiryDate");
                Map<String, Object> r = dao.splitLot(Long.parseLong(need(request, "lotId")),
                        requiredInt(request, "quantity", "số lượng tách"), exp, day(request, "roastDate"), userId);
                LotQrService.afterPurchaseConfirmed(((Number) r.get("invoiceId")).longValue(), request);
                return ok("Đã tách ra lô " + r.get("lotCode"), "lot", r);
            }
            case "deleteMapping" -> {
                found(dao.deleteMapping(requiredInt(request, "id", "ánh xạ")), "ánh xạ");
                return ok("Đã xóa ánh xạ");
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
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
        Part image = request.getPart("image");
        if (image != null && image.getSize() > 0) {
            String ext = InvoiceImageStorage.extension(image.getContentType());
            if (ext == null || image.getSize() > InvoiceImageStorage.MAX_BYTES) {
                throw new IllegalArgumentException("Ảnh hóa đơn phải là JPG, PNG hoặc WEBP, tối đa 10MB");
            }
            try (InputStream in = image.getInputStream()) {
                stored = storage.save(in.readAllBytes(), ext, request.getContextPath());
            }
        }
        PurchaseDAO.Created c;
        try {
            c = dao.create(h, lines, userId, stored == null ? null : stored.url(), stored == null ? null : stored.publicId());
        } catch (Exception e) {
            if (stored != null) storage.delete(stored.publicId());
            throw e;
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
                    parseDay(at(expiries, i), "hạn sử dụng " + n), parseDay(at(roasts, i), "ngày sản xuất " + n)));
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
