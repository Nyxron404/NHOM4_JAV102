package models.minhpvth08530;

import models.enums.VariantStatus;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * Biến thể = dòng cà phê theo vùng (kế thừa từ sản phẩm), giống, sơ chế, mức rang và độ xay.
 * Khối lượng túi nằm ở từng lô (lots.weight_g); giá bán cũng nằm ở lô (lots.sale_price).
 * <p>Bảng: product_variants</p>
 */
public class ProductVariant {

    public static final String TABLE = "product_variants";
    public static final String[] PRIMARY_KEY = {"variant_id"};

    private Integer variantId;
    private Integer productId;
    private String variantCode;
    private String variantName;
    private Integer regionId;
    private Integer varietyId;
    private Integer processId;
    private Integer roastLevelId;
    private Integer aromaScore;
    private Integer acidityScore;
    private Integer sweetnessScore;
    private Integer bitternessScore;
    private Integer bodyScore;
    private Integer aftertasteScore;
    private Integer grindSizeId;
    private Integer weightG;
    private Integer minStockLevel;
    private Integer displayOrder;
    private VariantStatus status = VariantStatus.DRAFT;
    private OffsetDateTime createdAt;

    // Thông tin hiển thị (tính từ JOIN, không lưu DB)
    private String productName;
    private String regionName;
    private String varietyName;
    private String processName;
    private String roastName;
    private String grindName;
    /** Đã có phiếu nhập / hóa đơn: khóa vùng, giống, sơ chế, mức rang và độ xay. */
    private Boolean traded;
    /** 13/12 Tên bán hàng tự đặt; null = tên tự ghép (variant_name do trigger variant_rules sinh). */
    private String displayName;
    /** 13/12 Loại sản phẩm cha: SINGLE (một vùng) / BLEND. */
    private String productType;
    private Boolean wholeBean;
    /** Tồn hiện tại (túi), từ v_variant_stock. */
    private Integer quantityOnHand;
    /** 13/12 Túi quầy bán được thật (như POS). */
    private Integer sellableQty;
    /** 13/12 Túi chờ xử lý: chưa có giá + chờ xuất hủy. */
    private Integer pendingQty;
    private Boolean lowStock;
    /** Có khối lượng (loại túi) đã hết hàng. */
    private Boolean outOfStock;
    /** Số lô đã nhập (không tính phiếu nhập đã hủy). */
    private Integer lotCount;
    /** Số lô còn hàng nhưng chưa có giá bán (không bán được ở POS). */
    private Integer unpricedLotCount;
    /** Giá của lô còn hàng sẽ bán trước (FIFO theo hạn dùng). */
    private java.math.BigDecimal currentPrice;
    /** Giá quầy đang bán theo khối lượng, dạng "250:120000,500:230000" (lô bán trước của mỗi khối lượng). */
    private String priceByWeight;
    private List<VariantBrewMethod> brewMethods = new ArrayList<>();
    private List<FlavorNote> flavorNotes = new ArrayList<>();
    private List<VariantImage> images = new ArrayList<>();

    public ProductVariant() {}

    /** Đủ 4 thuộc tính chuyên môn (CHECK product_variants_check). */
    public boolean hasCoffeeInfo() {
        return regionId != null && varietyId != null && processId != null && roastLevelId != null;
    }

    /** Có độ xay (CHECK ck_variant_grind). Khối lượng nay nằm ở lô. */
    public boolean hasPackInfo() {
        return grindSizeId != null;
    }

    /**
     * Đủ thông tin để rời trạng thái DRAFT: SP một vùng = vùng (từ sản phẩm), giống, sơ chế, rang + dạng;
     * 13/12 SP blend = rang + dạng (vùng, giống, sơ chế nằm ở thành phần blend của sản phẩm).
     */
    public boolean isComplete() {
        if ("BLEND".equals(productType)) {
            return roastLevelId != null && hasPackInfo();
        }
        return hasCoffeeInfo() && hasPackInfo();
    }

    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getProductType() { return productType; }
    public void setProductType(String productType) { this.productType = productType; }

    public Integer getVariantId() { return variantId; }
    public void setVariantId(Integer variantId) { this.variantId = variantId; }
    public Integer getProductId() { return productId; }
    public void setProductId(Integer productId) { this.productId = productId; }
    public String getVariantCode() { return variantCode; }
    public void setVariantCode(String variantCode) { this.variantCode = variantCode; }
    public String getVariantName() { return variantName; }
    public void setVariantName(String variantName) { this.variantName = variantName; }
    public Integer getRegionId() { return regionId; }
    public void setRegionId(Integer regionId) { this.regionId = regionId; }
    public Integer getVarietyId() { return varietyId; }
    public void setVarietyId(Integer varietyId) { this.varietyId = varietyId; }
    public Integer getProcessId() { return processId; }
    public void setProcessId(Integer processId) { this.processId = processId; }
    public Integer getRoastLevelId() { return roastLevelId; }
    public void setRoastLevelId(Integer roastLevelId) { this.roastLevelId = roastLevelId; }
    public Integer getAromaScore() { return aromaScore; }
    public void setAromaScore(Integer aromaScore) { this.aromaScore = aromaScore; }
    public Integer getAcidityScore() { return acidityScore; }
    public void setAcidityScore(Integer acidityScore) { this.acidityScore = acidityScore; }
    public Integer getSweetnessScore() { return sweetnessScore; }
    public void setSweetnessScore(Integer sweetnessScore) { this.sweetnessScore = sweetnessScore; }
    public Integer getBitternessScore() { return bitternessScore; }
    public void setBitternessScore(Integer bitternessScore) { this.bitternessScore = bitternessScore; }
    public Integer getBodyScore() { return bodyScore; }
    public void setBodyScore(Integer bodyScore) { this.bodyScore = bodyScore; }
    public Integer getAftertasteScore() { return aftertasteScore; }
    public void setAftertasteScore(Integer aftertasteScore) { this.aftertasteScore = aftertasteScore; }
    public Integer getDisplayOrder() { return displayOrder; }
    public void setDisplayOrder(Integer displayOrder) { this.displayOrder = displayOrder; }
    public VariantStatus getStatus() { return status; }
    public void setStatus(VariantStatus status) { this.status = status; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getRegionName() { return regionName; }
    public void setRegionName(String regionName) { this.regionName = regionName; }
    public String getVarietyName() { return varietyName; }
    public void setVarietyName(String varietyName) { this.varietyName = varietyName; }
    public String getProcessName() { return processName; }
    public void setProcessName(String processName) { this.processName = processName; }
    public String getRoastName() { return roastName; }
    public void setRoastName(String roastName) { this.roastName = roastName; }
    public Integer getGrindSizeId() { return grindSizeId; }
    public void setGrindSizeId(Integer grindSizeId) { this.grindSizeId = grindSizeId; }
    public Integer getWeightG() { return weightG; }
    public void setWeightG(Integer weightG) { this.weightG = weightG; }
    public Integer getMinStockLevel() { return minStockLevel; }
    public void setMinStockLevel(Integer minStockLevel) { this.minStockLevel = minStockLevel; }
    public Boolean getTraded() { return traded; }
    public void setTraded(Boolean traded) { this.traded = traded; }
    public String getGrindName() { return grindName; }
    public void setGrindName(String grindName) { this.grindName = grindName; }
    public Boolean getWholeBean() { return wholeBean; }
    public void setWholeBean(Boolean wholeBean) { this.wholeBean = wholeBean; }
    public Integer getQuantityOnHand() { return quantityOnHand; }
    public Integer getSellableQty() { return sellableQty; }
    public void setSellableQty(Integer sellableQty) { this.sellableQty = sellableQty; }
    public Integer getPendingQty() { return pendingQty; }
    public void setPendingQty(Integer pendingQty) { this.pendingQty = pendingQty; }
    public void setQuantityOnHand(Integer quantityOnHand) { this.quantityOnHand = quantityOnHand; }
    public Boolean getOutOfStock() { return outOfStock; }
    public void setOutOfStock(Boolean outOfStock) { this.outOfStock = outOfStock; }
    public Boolean getLowStock() { return lowStock; }
    public void setLowStock(Boolean lowStock) { this.lowStock = lowStock; }
    public Integer getLotCount() { return lotCount; }
    public void setLotCount(Integer lotCount) { this.lotCount = lotCount; }
    public Integer getUnpricedLotCount() { return unpricedLotCount; }
    public void setUnpricedLotCount(Integer unpricedLotCount) { this.unpricedLotCount = unpricedLotCount; }
    public java.math.BigDecimal getCurrentPrice() { return currentPrice; }
    public void setCurrentPrice(java.math.BigDecimal currentPrice) { this.currentPrice = currentPrice; }
    public String getPriceByWeight() { return priceByWeight; }
    public void setPriceByWeight(String priceByWeight) { this.priceByWeight = priceByWeight; }

    /** Dòng mô tả: vùng · mức rang · độ xay; khối lượng được hiển thị theo từng lô. */
    public String getSubLine() {
        List<String> parts = new ArrayList<>();
        if (regionName != null) parts.add(regionName);
        if (roastName != null) parts.add(roastName);
        if (grindName != null) parts.add(grindName);
        return String.join(" · ", parts);
    }
    public List<VariantBrewMethod> getBrewMethods() { return brewMethods; }
    public void setBrewMethods(List<VariantBrewMethod> brewMethods) { this.brewMethods = brewMethods; }
    public List<FlavorNote> getFlavorNotes() { return flavorNotes; }
    public void setFlavorNotes(List<FlavorNote> flavorNotes) { this.flavorNotes = flavorNotes; }
    public List<VariantImage> getImages() { return images; }
    public void setImages(List<VariantImage> images) { this.images = images; }

    @Override
    public String toString() {
        return "ProductVariant{" + "variantId=" + variantId + ", productId=" + productId + ", variantCode=" + variantCode + ", variantName=" + variantName + ", regionId=" + regionId + ", varietyId=" + varietyId + ", processId=" + processId + ", roastLevelId=" + roastLevelId + ", grindSizeId=" + grindSizeId + ", weightG=" + weightG + ", minStockLevel=" + minStockLevel + ", aromaScore=" + aromaScore + ", acidityScore=" + acidityScore + ", sweetnessScore=" + sweetnessScore + ", bitternessScore=" + bitternessScore + ", bodyScore=" + bodyScore + ", aftertasteScore=" + aftertasteScore + ", displayOrder=" + displayOrder + ", status=" + status + ", createdAt=" + createdAt + "}";
    }
}
