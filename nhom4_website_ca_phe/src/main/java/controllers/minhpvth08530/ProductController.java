package controllers.minhpvth08530;

import dao.minhpvth08530.ProductDAO;
import dao.minhpvth08530.ProductSupplierDAO;
import dao.minhpvth08530.ProductVariantDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.enums.ActiveStatus;
import models.minhpvth08530.Product;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API sản phẩm — UC51..UC58.
 * <pre>
 * GET  /api/products?keyword=&amp;status=&amp;sort=  danh sách / tìm kiếm / lọc (UC51, UC52, UC53)
 *      status = ACTIVE | INACTIVE | ISSUE (cần xử lý); sort = new (mặc định) | name | issue
 * GET  /api/products?id=                         chi tiết + biến thể (UC54) + NCC của sản phẩm (suppliers),
 *                                                NCC thêm được (supplierChoices), thuộc tính được chọn (allowed), blend
 * POST /api/products action=addSupplier|removeSupplier &amp;id=&amp;supplierId=   NCC của sản phẩm (13/12)
 * POST /api/products action=blend &amp;id= regionId[] speciesId[] varietyId[] processId[] percent[] note[]  (13/12)
 * POST /api/products action=create|update|delete|deactivate|activate  (UC55..UC58)
 * POST /api/products action=regenerate-qr &amp;id=      tạo lại qr_token (trang qr.html)
 * </pre>
 */
@WebServlet("/api/products")
public class ProductController extends BaseController {

    private final ProductDAO productDAO = new ProductDAO();
    private final ProductVariantDAO variantDAO = new ProductVariantDAO();
    private final ProductSupplierDAO supplierDAO = new ProductSupplierDAO();

    /** Thêm / sửa / xóa cần quyền PRODUCT_MANAGE (chủ cửa hàng); nhân viên quầy chỉ xem. */
    @Override
    protected String writePermission() {
        return PRODUCT_MANAGE;
    }

    @Override
    protected String writeDeniedMessage() {
        return "Chỉ chủ cửa hàng (quyền quản lý sản phẩm) mới được thay đổi";
    }

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        Integer id = optionalInt(request, "id");
        if (id != null) {
            Product product = found(productDAO.findById(id), "sản phẩm");
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("product", product);
            body.put("variants", variantDAO.findByProduct(id, null));
            // 13/12 NCC của sản phẩm + thuộc tính biến thể được chọn (theo NCC đã khai) + thành phần blend
            body.put("suppliers", supplierDAO.findByProduct(id));
            body.put("supplierChoices", supplierDAO.choices(id));
            body.put("allowed", supplierDAO.allowed(id));
            body.put("blend", supplierDAO.findBlend(id));
            return body;
        }
        // status: ACTIVE | INACTIVE | ISSUE (sản phẩm có việc cần xử lý) | rỗng = tất cả
        String status = text(request, "status");
        boolean issueOnly = "ISSUE".equalsIgnoreCase(status == null ? "" : status.strip());
        return productDAO.findAll(text(request, "keyword"),
                issueOnly ? null : enumValue(request, "status", ActiveStatus.class),
                issueOnly, sort(text(request, "sort")));
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        String action = action(request);
        switch (action) {
            case "create" -> {
                int id = productDAO.insert(read(request));
                return ok("Đã thêm sản phẩm", "id", id);
            }
            case "update" -> {
                Product product = read(request);
                product.setProductId(requiredInt(request, "id", "mã sản phẩm"));
                found(productDAO.update(product), "sản phẩm");
                return ok("Đã cập nhật sản phẩm");
            }
            case "delete" -> {
                found(productDAO.delete(requiredInt(request, "id", "mã sản phẩm")), "sản phẩm");
                return ok("Đã xóa sản phẩm");
            }
            case "deactivate" -> {
                found(productDAO.deactivate(requiredInt(request, "id", "mã sản phẩm")),
                        "sản phẩm đang bán");
                return ok("Đã ngừng bán sản phẩm cùng các biến thể của nó");
            }
            case "activate" -> {
                found(productDAO.activate(requiredInt(request, "id", "mã sản phẩm")),
                        "sản phẩm đã ngừng bán");
                return ok("Sản phẩm đã bán lại");
            }
            case "addSupplier" -> {
                supplierDAO.add(requiredInt(request, "id", "mã sản phẩm"), requiredInt(request, "supplierId", "nhà cung cấp"));
                return ok("Đã thêm nhà cung cấp cho sản phẩm");
            }
            case "removeSupplier" -> {
                supplierDAO.remove(requiredInt(request, "id", "mã sản phẩm"), requiredInt(request, "supplierId", "nhà cung cấp"));
                return ok("Đã bỏ nhà cung cấp khỏi sản phẩm");
            }
            // TẠM TẮT 14/12: chỉ làm sản phẩm Một vùng; bật lại thì bỏ comment khối dưới
            // case "blend" -> {
            //     supplierDAO.setBlend(requiredInt(request, "id", "mã sản phẩm"), blendParts(request));
            //     return ok("Đã lưu thành phần blend");
            // }
            case "regenerate-qr" -> {
                String token = found(productDAO.regenerateQrToken(
                        requiredInt(request, "id", "mã sản phẩm")), "sản phẩm");
                return ok("Đã tạo lại mã QR, mã QR cũ không còn dùng được", "qrToken", token);
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ: " + action);
        }
    }

    private static ProductDAO.Sort sort(String value) {
        if (value == null) {
            return ProductDAO.Sort.NEW;
        }
        return switch (value.strip().toLowerCase()) {
            case "name" -> ProductDAO.Sort.NAME;
            case "issue" -> ProductDAO.Sort.ISSUE;
            default -> ProductDAO.Sort.NEW;
        };
    }

    private static Product read(HttpServletRequest request) {
        Product product = new Product();
        product.setProductCode(text(request, "productCode"));
        product.setProductName(text(request, "productName"));
        product.setDescription(text(request, "description"));
        product.setSpeciesId(optionalInt(request, "speciesId"));
        product.setRegionId(optionalInt(request, "regionId"));
        String type = text(request, "productType");
        if (type != null && !type.isBlank()) {
            if (!type.equals("SINGLE") && !type.equals("BLEND")) throw new IllegalArgumentException("Loại sản phẩm không hợp lệ");
            // TẠM TẮT 14/12: blend tạm tắt, chỉ nhận Một vùng (bỏ dòng dưới khi bật lại)
            if (type.equals("BLEND")) throw new IllegalArgumentException("Sản phẩm blend đang tạm tắt, chỉ tạo được sản phẩm một vùng");
            product.setProductType(type);
        }
        return product;
    }

    /** Các dòng thành phần blend gửi lên theo mảng cùng độ dài. */
    private static List<ProductSupplierDAO.BlendPart> blendParts(HttpServletRequest request) {
        List<ProductSupplierDAO.BlendPart> parts = new ArrayList<>();
        String[] percents = request.getParameterValues("percent");
        if (percents == null) return parts;
        String[] regions = request.getParameterValues("regionId");
        String[] species = request.getParameterValues("speciesId");
        String[] varieties = request.getParameterValues("varietyId");
        String[] processes = request.getParameterValues("processId");
        String[] notes = request.getParameterValues("note");
        for (int i = 0; i < percents.length; i++) {
            BigDecimal pct;
            try {
                pct = new BigDecimal(percents[i].strip().replace(',', '.'));
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Thành phần " + (i + 1) + ": tỉ lệ không hợp lệ");
            }
            String note = at(notes, i);
            parts.add(new ProductSupplierDAO.BlendPart(intAt(regions, i), intAt(species, i), intAt(varieties, i),
                    intAt(processes, i), pct, note == null || note.isBlank() ? null : note.strip()));
        }
        return parts;
    }

    private static String at(String[] values, int i) {
        return values == null || i >= values.length ? null : values[i];
    }

    private static Integer intAt(String[] values, int i) {
        String v = at(values, i);
        return v == null || v.isBlank() ? null : Integer.valueOf(v.strip());
    }
}
