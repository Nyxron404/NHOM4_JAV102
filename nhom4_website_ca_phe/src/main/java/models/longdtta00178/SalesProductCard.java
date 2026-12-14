package models.longdtta00178;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 1 hàng ở màn bán hàng = 1 biến thể ACTIVE (đã gồm độ xay + khối lượng), kèm các lô bán được.
 * Không phải bảng DB: kết quả câu SELECT có JOIN (product_variants + products + danh mục + lô còn hạn).
 * Giá bán lấy theo lô (lots.sale_price).
 */
public class SalesProductCard {

    private Integer variantId;
    private String variantCode;
    private String variantName;
    private String productName;
    private String speciesName;
    private String regionName;
    private String processName;
    private String roastName;
    private String imageUrl;
    /** Nốt hương, cách nhau bằng dấu phẩy, VD "Cam, Hoa nhài, Mật ong". */
    private String flavorNotes;

    private Integer weightG;
    private String grindName;
    private Boolean wholeBean;
    private Integer minStockLevel;
    /** Giá của lô chọn sẵn (lô có giá, hạn gần nhất); null = không còn lô có giá. */
    private BigDecimal salePrice;
    /** Tồn bán được = tổng tồn các lô CÒN HẠN. */
    private Integer sellableQty;
    /** Có lô còn hàng sắp hết hạn. */
    private Boolean nearExpiry;
    /** Lô còn hạn, còn hàng: {lotId, lotCode, expiryDate, qty, nearExpiry, salePrice}, hạn gần nhất trước */
    private List<Map<String, Object>> lots = new ArrayList<>();
    /** Lô khớp từ khóa tìm kiếm (tìm theo mã lô) -> ô chọn lô chọn sẵn lô này */
    private Long matchedLotId;
    /** Lô khớp từ khóa nhưng không bán được (hết hàng / hết hạn) -> nhắc người bán */
    private String matchedLotNote;

    public SalesProductCard() {}

    /** Tồn còn > 0 nhưng <= mức tồn tối thiểu. */
    public Boolean getLowStock() {
        return sellableQty != null && minStockLevel != null && sellableQty > 0 && sellableQty <= minStockLevel;
    }

    /** Bán được: có giá và còn hàng. */
    public Boolean getCanSell() {
        return salePrice != null && sellableQty != null && sellableQty > 0;
    }

    public Integer getVariantId() { return variantId; }
    public void setVariantId(Integer variantId) { this.variantId = variantId; }
    public String getVariantCode() { return variantCode; }
    public void setVariantCode(String variantCode) { this.variantCode = variantCode; }
    public String getVariantName() { return variantName; }
    public void setVariantName(String variantName) { this.variantName = variantName; }
    public String getProductName() { return productName; }
    public void setProductName(String productName) { this.productName = productName; }
    public String getSpeciesName() { return speciesName; }
    public void setSpeciesName(String speciesName) { this.speciesName = speciesName; }
    public String getRegionName() { return regionName; }
    public void setRegionName(String regionName) { this.regionName = regionName; }
    public String getProcessName() { return processName; }
    public void setProcessName(String processName) { this.processName = processName; }
    public String getRoastName() { return roastName; }
    public void setRoastName(String roastName) { this.roastName = roastName; }
    public String getImageUrl() { return imageUrl; }
    public void setImageUrl(String imageUrl) { this.imageUrl = imageUrl; }
    public String getFlavorNotes() { return flavorNotes; }
    public void setFlavorNotes(String flavorNotes) { this.flavorNotes = flavorNotes; }

    /** Khóa dòng bán ở POS: "biến thể-khối lượng" (khối lượng nằm ở lô, 1 biến thể có thể nhiều khối lượng) */
    public static String key(Integer variantId, Integer weightG) { return variantId + "-" + (weightG == null ? 0 : weightG); }
    public String getCardKey() { return key(variantId, weightG); }
    public Integer getWeightG() { return weightG; }
    public void setWeightG(Integer weightG) { this.weightG = weightG; }
    public String getGrindName() { return grindName; }
    public void setGrindName(String grindName) { this.grindName = grindName; }
    public Boolean getWholeBean() { return wholeBean; }
    public void setWholeBean(Boolean wholeBean) { this.wholeBean = wholeBean; }
    public Integer getMinStockLevel() { return minStockLevel; }
    public void setMinStockLevel(Integer minStockLevel) { this.minStockLevel = minStockLevel; }
    public BigDecimal getSalePrice() { return salePrice; }
    public void setSalePrice(BigDecimal salePrice) { this.salePrice = salePrice; }
    public Integer getSellableQty() { return sellableQty; }
    public void setSellableQty(Integer sellableQty) { this.sellableQty = sellableQty; }
    public Boolean getNearExpiry() { return nearExpiry; }
    /** 12/12 độ hợp với dụng cụ pha đang chọn: BEST (cỡ khuyên dùng), OK, WHOLE (nguyên hạt), NO; null = chưa chọn */
    private String brewFit;
    public String getBrewFit() { return brewFit; }
    public void setBrewFit(String brewFit) { this.brewFit = brewFit; }
    /** 12/12 Độ hợp vị hạt với cách pha khách dùng: GREAT / GOOD / POOR / null (fn_taste_fit). */
    private String tasteFit;
    public String getTasteFit() { return tasteFit; }
    public void setTasteFit(String tasteFit) { this.tasteFit = tasteFit; }
    /** 14/12 6 chỉ số vị (điểm nhập hoặc ước tính), estimated, noteGroups (nhóm nốt hương, cách nhau dấu phẩy). */
    private Map<String, Object> taste;
    public Map<String, Object> getTaste() { return taste; }
    public void setTaste(Map<String, Object> taste) { this.taste = taste; }
    public void setNearExpiry(Boolean nearExpiry) { this.nearExpiry = nearExpiry; }
    public List<Map<String, Object>> getLots() { return lots; }
    public Long getMatchedLotId() { return matchedLotId; }
    public void setMatchedLotId(Long matchedLotId) { this.matchedLotId = matchedLotId; }
    public String getMatchedLotNote() { return matchedLotNote; }
    public void setMatchedLotNote(String matchedLotNote) { this.matchedLotNote = matchedLotNote; }
}
