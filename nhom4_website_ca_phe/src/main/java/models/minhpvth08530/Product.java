package models.minhpvth08530;

import models.enums.ActiveStatus;
import java.time.OffsetDateTime;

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
    private Integer regionId;
    private String speciesName;
    private String regionName;
    private String qrToken;
    private ActiveStatus status = ActiveStatus.ACTIVE;
    private OffsetDateTime createdAt;

    // Thông tin hiển thị (tính từ JOIN, không lưu DB)
    private Integer variantCount;
    private Integer activeVariantCount;

    public Product() {}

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
