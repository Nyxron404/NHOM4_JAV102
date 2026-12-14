package controllers.minhpvth08530;

import dao.minhpvth08530.LotPriceDAO;
import dao.minhpvth08530.ProductVariantDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import models.enums.VariantStatus;
import models.minhpvth08530.ProductVariant;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API biến thể — UC59..UC71.
 * <pre>
 * GET  /api/variants?productId=&amp;status=   danh sách biến thể (UC59)
 * GET  /api/variants?id=                      chi tiết kèm phương pháp pha, nốt hương, ảnh
 * GET  /api/variants?weightStockOf=           tồn theo khối lượng + tồn tối thiểu + cờ tồn thấp / hết hàng
 * GET  /api/variants?lotsOf=                  danh sách lô của biến thể + giá bán từng lô
 * GET  /api/variants?lotHistoryOf=            lịch sử giá của lô
 * GET  /api/variants?flavorEstimateOf=        điểm vị ước tính theo loài, giống, sơ chế, rang, độ cao (12/12)
 * GET  /api/variants?tasteFitOf=              độ hợp vị hạt với từng cách pha GREAT / GOOD / POOR (14/12)
 * POST /api/variants action=
 *      create (UC60) | update (UC61) | delete (UC62) | complete (UC63)
 *      activate (UC64) | deactivate (UC65)
 *      assign field=variety|process|roastLevel valueId= (vùng trồng lấy theo sản phẩm)
 *      addForm id=&lt;variant_id&gt;&amp;grindSizeId=   thêm dạng nguyên hạt / cỡ xay khác, chép thuộc tính (12/12)
 *      brewMethods brewMethodId=..&amp;note_{id}=.. (UC70)
 *      flavorProfile aromaScore..aftertasteScore, flavorNoteId=.. (UC71)
 *      lotPrice id=&lt;lot_id&gt;&amp;salePrice=&amp;reason=&amp;note=&amp;effectiveAt=   đổi giá / hẹn giờ đổi giá lô
 *      lotPriceCancel id=&lt;lot_price_id&gt;                     hủy giá hẹn giờ chưa đến hạn
 * create / update / complete nhận varietyId, processId, roastLevelId, grindSizeId, displayName (13/12: không nhận mã / tên,
 * DB tự sinh; thuộc tính phải được NCC của sản phẩm khai). Thành phần blend nay ở cấp sản phẩm (/api/products action=blend).
 * Khối lượng nằm ở lots.weight_g; tồn tối thiểu lưu theo variant_id + weight_g.
 * </pre>
 */
@WebServlet("/api/variants")
public class VariantController extends BaseController {

    private final ProductVariantDAO variantDAO = new ProductVariantDAO();
    private final LotPriceDAO lotPriceDAO = new LotPriceDAO();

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
        Integer weightStockOf = optionalInt(request, "weightStockOf");
        if (weightStockOf != null) {
            return variantDAO.findWeightStock(weightStockOf);
        }
        Integer lotsOf = optionalInt(request, "lotsOf");
        if (lotsOf != null) {
            found(variantDAO.findById(lotsOf), "biến thể");
            return lotPriceDAO.findByVariant(lotsOf);
        }
        Integer tasteFitOf = optionalInt(request, "tasteFitOf");   // 14/12 độ hợp vị theo cách pha
        if (tasteFitOf != null) {
            found(variantDAO.findById(tasteFitOf), "biến thể");
            return variantDAO.tasteFits(tasteFitOf);
        }
        Integer flavorEstimateOf = optionalInt(request, "flavorEstimateOf");   // 12/12 hương vị ước tính
        if (flavorEstimateOf != null) {
            found(variantDAO.findById(flavorEstimateOf), "biến thể");
            return variantDAO.flavorEstimate(flavorEstimateOf);
        }
        String lotHistory = text(request, "lotHistoryOf");
        if (lotHistory != null) {
            return lotPriceDAO.findPriceHistory(Long.parseLong(lotHistory));
        }
        Integer id = optionalInt(request, "id");
        if (id != null) {
            return found(variantDAO.findById(id), "biến thể");
        }
        return variantDAO.findByProduct(optionalInt(request, "productId"),
                enumValue(request, "status", VariantStatus.class));
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        String action = action(request);
        if ("create".equals(action)) {
            ProductVariant variant = read(request);
            variant.setProductId(requiredInt(request, "productId", "sản phẩm"));
            int id = variantDAO.insert(variant);
            ProductVariant created = variantDAO.findById(id);
            String message = created.getStatus() == VariantStatus.ACTIVE
                    ? "Đã thêm biến thể và mở bán"
                    : "Đã thêm biến thể ở trạng thái nháp";
            return ok(message, "id", id);
        }

        if ("lotPrice".equals(action)) {
            // id = mã lô (lot_id); effectiveAt = "yyyy-MM-ddTHH:mm" giờ VN, trống = áp dụng ngay
            String lotId = text(request, "id");
            if (lotId == null) {
                throw new IllegalArgumentException("Thiếu mã lô");
            }
            String at = text(request, "effectiveAt");
            java.time.LocalDateTime effective;
            try {
                effective = at == null ? null : java.time.LocalDateTime.parse(at);
            } catch (java.time.format.DateTimeParseException e) {
                throw new IllegalArgumentException("Ngày giờ áp dụng không hợp lệ");
            }
            boolean applied = lotPriceDAO.updatePrice(Long.parseLong(lotId), money(request, "salePrice", "Giá bán"),
                    currentUserId(request), text(request, "reason"), text(request, "note"), effective);
            return ok(applied ? "Đã đổi giá bán của lô" : "Đã hẹn giờ đổi giá, tự áp dụng khi đến giờ");
        }
        if ("lotPriceCancel".equals(action)) {
            String priceId = text(request, "id");
            if (priceId == null) {
                throw new IllegalArgumentException("Thiếu mã giá hẹn giờ");
            }
            lotPriceDAO.cancelScheduled(Long.parseLong(priceId));
            return ok("Đã hủy giá hẹn giờ");
        }

        int id = requiredInt(request, "id", "mã biến thể");
        if ("weightMin".equals(action)) {
            // minStockLevel trống = về mức tự động theo khối lượng
            found(variantDAO.findById(id), "biến thể");
            variantDAO.setWeightMinStock(id, requiredInt(request, "weightG", "khối lượng"),
                    optionalInt(request, "minStockLevel"));
            return ok("Đã lưu tồn tối thiểu");
        }
        switch (action) {
            case "update" -> {
                ProductVariant variant = read(request);
                variant.setVariantId(id);
                variant.setProductId(optionalInt(request, "productId"));   // chuyển sản phẩm (không bắt buộc)
                found(variantDAO.update(variant), "biến thể");
                return ok("Đã cập nhật biến thể");
            }
            case "delete" -> {
                List<String> publicIds = found(variantDAO.delete(id), "biến thể");
                ImageStorage storage = new ImageStorage(getServletContext());
                publicIds.forEach(storage::delete);
                return ok("Đã xóa biến thể");
            }
            case "complete" -> {
                ProductVariant variant = read(request);
                variant.setVariantId(id);
                variant.setProductId(optionalInt(request, "productId"));   // chuyển khỏi sản phẩm "Hàng chờ phân loại"
                variantDAO.completeDraft(variant);
                return ok("Đã hoàn thiện thông tin biến thể nháp");
            }
            case "activate" -> {
                found(variantDAO.activate(id), "biến thể");
                return ok("Đã kích hoạt biến thể");
            }
            case "deactivate" -> {
                found(variantDAO.deactivate(id), "biến thể đang bán");
                return ok("Đã ngừng bán biến thể");
            }
            case "assign" -> {
                return assign(request, id);
            }
            case "addForm" -> {
                // 12/12 Thêm dạng khác (nguyên hạt / cỡ xay khác) của cùng loại cà phê
                int newId = variantDAO.addForm(id, requiredInt(request, "grindSizeId", "dạng hạt / cỡ xay"));
                ProductVariant created = variantDAO.findById(newId);
                return ok("Đã thêm dạng " + created.getGrindName()
                        + (created.getStatus() == VariantStatus.ACTIVE ? " và mở bán" : " ở trạng thái nháp"), "id", newId);
            }
            case "brewMethods" -> {
                Map<Integer, String> notes = new LinkedHashMap<>();
                String[] ids = request.getParameterValues("brewMethodId");
                if (ids != null) {
                    for (String value : ids) {
                        int brewMethodId = Integer.parseInt(value.strip());
                        notes.put(brewMethodId, text(request, "note_" + brewMethodId));
                    }
                }
                found(variantDAO.findById(id), "biến thể");
                variantDAO.setBrewMethods(id, notes);
                return ok("Đã lưu " + notes.size() + " phương pháp pha cho biến thể");
            }
            case "flavorProfile" -> {
                ProductVariant scores = new ProductVariant();
                scores.setVariantId(id);
                scores.setAromaScore(optionalInt(request, "aromaScore"));
                scores.setAcidityScore(optionalInt(request, "acidityScore"));
                scores.setSweetnessScore(optionalInt(request, "sweetnessScore"));
                scores.setBitternessScore(optionalInt(request, "bitternessScore"));
                scores.setBodyScore(optionalInt(request, "bodyScore"));
                scores.setAftertasteScore(optionalInt(request, "aftertasteScore"));
                List<Integer> noteIds = new ArrayList<>();
                String[] values = request.getParameterValues("flavorNoteId");
                if (values != null) {
                    for (String value : values) {
                        noteIds.add(Integer.parseInt(value.strip()));
                    }
                }
                found(variantDAO.updateFlavorProfile(scores, noteIds), "biến thể");
                return ok("Đã cập nhật hồ sơ hương vị");
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ: " + action);
        }
    }

    private Object assign(HttpServletRequest request, int id) throws Exception {
        String field = text(request, "field");
        int valueId = requiredInt(request, "valueId", "giá trị cần gán");
        boolean changed;
        String label;
        switch (field == null ? "" : field) {
            case "region" -> {
                changed = variantDAO.assignRegion(id, valueId);
                label = "vùng trồng";
            }
            case "variety" -> {
                changed = variantDAO.assignVariety(id, valueId);
                label = "giống";
            }
            case "process" -> {
                changed = variantDAO.assignProcessingMethod(id, valueId);
                label = "phương pháp sơ chế";
            }
            case "roastLevel" -> {
                changed = variantDAO.assignRoastLevel(id, valueId);
                label = "mức rang";
            }
            default -> throw new IllegalArgumentException("Thuộc tính cần gán không hợp lệ");
        }
        found(changed, "biến thể");
        return ok("Đã gán " + label + " cho biến thể");
    }

    /**
     * Trường chung của create / update / complete (13/12): giống, sơ chế, mức rang, dạng, tên hiển thị.
     * Mã và tên do DB tự sinh. Khối lượng và tồn tối thiểu quản lý theo lô.
     */
    private static ProductVariant read(HttpServletRequest request) {
        ProductVariant variant = new ProductVariant();
        variant.setVarietyId(optionalInt(request, "varietyId"));
        variant.setProcessId(optionalInt(request, "processId"));
        variant.setRoastLevelId(optionalInt(request, "roastLevelId"));
        variant.setGrindSizeId(optionalInt(request, "grindSizeId"));
        variant.setDisplayName(text(request, "displayName"));
        return variant;
    }
}
