package models.minhpvth08530;

import models.enums.ActiveStatus;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Sản phẩm (trang QR chung, vd Cafe Robusta)
 * <p>Bảng: products</p>
 */
public class Product {

    public static final String TABLE = "products";
    public static final String[] PRIMARY_KEY = {"product_id"};

    private Integer productId;
    private String productCode;
    private String productName;
    private String description;
    /** Loài + vùng trồng của sản phẩm (tên mặc định = "Cà phê " + loài + vùng). Biến thể lấy vùng từ đây. */
    private Integer speciesId;
    /** 13/12 SINGLE = một vùng; BLEND = phối trộn (thành phần ở product_blend_components). */
    private String productType;
    /** 13/12 Mã ngắn, đầu mã biến thể (CD -> CD-01). */
    private String shortCode;
    /** 13/12 Số NCC dùng được (đủ thông tin, đúng vùng) đang gắn với sản phẩm. */
    private Integer supplierCount;
    private Integer regionId;
    private String speciesName;
    private String regionName;
    private String qrToken;
    private ActiveStatus status = ActiveStatus.ACTIVE;
    private OffsetDateTime createdAt;

    // Thông tin hiển thị (tính từ JOIN, không lưu DB)
    private Integer variantCount;
    private Integer activeVariantCount;
    /** Biến thể còn nháp. */
    private Integer draftVariantCount;
    /** Biến thể đang bán mà quầy bán được thật (có lô có giá, còn hàng, HSD sau fn_sell_cutoff()). */
    private Integer sellableVariantCount;
    /** Biến thể đang bán có khối lượng đã hết hàng. */
    private Integer outOfStockCount;
    /** Biến thể đang bán có khối lượng dưới mức "Báo khi còn ≤" (không tính biến thể đã hết). */
    private Integer lowStockCount;
    /** Lô còn hàng, còn hạn bán nhưng chưa có giá bán (quầy không bán được). */
    private Integer unpricedLotCount;
    /** Tổng túi còn hạn của mọi biến thể. */
    private Integer quantityOnHand;
    /** 13/12 Túi quầy bán được thật (v_variant_weight_stock.sellable_qty, như POS). */
    private Integer sellableQty;
    /** 13/12 Túi chờ xử lý: lô chưa có giá + lô chờ xuất hủy. */
    private Integer pendingQty;
    /** 13/12 Tổng khối lượng bán được (gram). */
    private Long sellableGrams;
    /** Sản phẩm "Hàng chờ phân loại" (CHO-PHAN-LOAI). */
    private Boolean holding;
    /** Biến thể khớp từ khóa tìm (chỉ có khi sản phẩm khớp nhờ biến thể). */
    private List<Map<String, Object>> matchedVariants = new ArrayList<>();
    /** Chỉ để Json xuất ra; giá trị luôn tính trong getIssueCount(). */
    @SuppressWarnings("unused")
    private int issueCount;

    public Product() {}

    public String getProductType() { return productType; }
    public void setProductType(String productType) { this.productType = productType; }
    public String getShortCode() { return shortCode; }
    public void setShortCode(String shortCode) { this.shortCode = shortCode; }
    public Integer getSupplierCount() { return supplierCount; }
    public void setSupplierCount(Integer supplierCount) { this.supplierCount = supplierCount; }

    public Integer getProductId() { return productId; }
    public void setProductId(Integer productId) { this.productId = productId; }
    public String getProductCode() { return productCode; }
    public void setProductCode(String productCode) { this.productCode = productCode; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getQrToken() { return qrToken; }
    public void setQrToken(String qrToken) { this.qrToken = qrToken; }
    public ActiveStatus getStatus() { return status; }
    public void setStatus(ActiveStatus status) { this.status = status; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public Integer getVariantCount() { return variantCount; }
    public void setVariantCount(Integer variantCount) { this.variantCount = variantCount; }
    public Integer getActiveVariantCount() { return activeVariantCount; }
    public void setActiveVariantCount(Integer activeVariantCount) { this.activeVariantCount = activeVariantCount; }

    public Integer getDraftVariantCount() { return draftVariantCount; }
    public void setDraftVariantCount(Integer draftVariantCount) { this.draftVariantCount = draftVariantCount; }
    public Integer getSellableVariantCount() { return sellableVariantCount; }
    public void setSellableVariantCount(Integer sellableVariantCount) { this.sellableVariantCount = sellableVariantCount; }
    public Integer getOutOfStockCount() { return outOfStockCount; }
    public void setOutOfStockCount(Integer outOfStockCount) { this.outOfStockCount = outOfStockCount; }
    public Integer getLowStockCount() { return lowStockCount; }
    public void setLowStockCount(Integer lowStockCount) { this.lowStockCount = lowStockCount; }
    public Integer getUnpricedLotCount() { return unpricedLotCount; }
    public void setUnpricedLotCount(Integer unpricedLotCount) { this.unpricedLotCount = unpricedLotCount; }
    public Integer getQuantityOnHand() { return quantityOnHand; }
    public Integer getSellableQty() { return sellableQty; }
    public void setSellableQty(Integer sellableQty) { this.sellableQty = sellableQty; }
    public Integer getPendingQty() { return pendingQty; }
    public void setPendingQty(Integer pendingQty) { this.pendingQty = pendingQty; }
    public Long getSellableGrams() { return sellableGrams; }
    public void setSellableGrams(Long sellableGrams) { this.sellableGrams = sellableGrams; }
    public void setQuantityOnHand(Integer quantityOnHand) { this.quantityOnHand = quantityOnHand; }
    public Boolean getHolding() { return holding; }
    public void setHolding(Boolean holding) { this.holding = holding; }
    public List<Map<String, Object>> getMatchedVariants() { return matchedVariants; }
    public void setMatchedVariants(List<Map<String, Object>> matchedVariants) { this.matchedVariants = matchedVariants; }

    /**
     * Số việc cần xử lý: hàng chờ phân loại = số biến thể đang chờ; sản phẩm đang kinh doanh =
     * hết hàng + tồn thấp + lô chưa giá + biến thể nháp; sản phẩm ngừng kinh doanh = 0.
     */
    public int getIssueCount() {
        if (Boolean.TRUE.equals(holding)) {
            return n(variantCount);
        }
        if (status != ActiveStatus.ACTIVE) {
            return 0;
        }
        // 13/12 sản phẩm chưa có NCC dùng được cũng là 1 việc cần xử lý
        return n(outOfStockCount) + n(lowStockCount) + n(unpricedLotCount) + n(draftVariantCount)
                + (supplierCount != null && supplierCount == 0 ? 1 : 0);
    }

    private static int n(Integer value) { return value == null ? 0 : value; }

    public Integer getSpeciesId() { return speciesId; }
    public void setSpeciesId(Integer speciesId) { this.speciesId = speciesId; }
    public Integer getRegionId() { return regionId; }
    public void setRegionId(Integer regionId) { this.regionId = regionId; }
    public String getSpeciesName() { return speciesName; }
    public void setSpeciesName(String speciesName) { this.speciesName = speciesName; }
    public String getRegionName() { return regionName; }
    public void setRegionName(String regionName) { this.regionName = regionName; }

    @Override
    public String toString() {
        return "Product{" + "productId=" + productId + ", productCode=" + productCode + ", productName=" + productName + ", description=" + description + ", qrToken=" + qrToken + ", status=" + status + ", createdAt=" + createdAt + "}";
    }
}
