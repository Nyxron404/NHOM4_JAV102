package models.longdtta00178;

import java.math.BigDecimal;

/**
 * Hạng thành viên (Sắt -> Thách Đấu), xét theo chi tiêu 12 tháng.
 * <p>Bảng: membership_tiers</p>
 */
public class MembershipTier {

    public static final String TABLE = "membership_tiers";

    private Integer tierId;
    private String tierCode;
    private String tierName;
    /** Chi tiêu tối thiểu để đạt hạng (đồng) */
    private BigDecimal minSpend;
    private Integer sortOrder;
    private String colorHex;
    private String description;
    private Boolean isActive;

    public MembershipTier() {}

    public Integer getTierId() { return tierId; }
    public void setTierId(Integer tierId) { this.tierId = tierId; }
    public String getTierCode() { return tierCode; }
    public void setTierCode(String tierCode) { this.tierCode = tierCode; }
    public String getTierName() { return tierName; }
    public void setTierName(String tierName) { this.tierName = tierName; }
    public BigDecimal getMinSpend() { return minSpend; }
    public void setMinSpend(BigDecimal minSpend) { this.minSpend = minSpend; }
    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder; }
    public String getColorHex() { return colorHex; }
    public void setColorHex(String colorHex) { this.colorHex = colorHex; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public Boolean getIsActive() { return isActive; }
    public void setIsActive(Boolean isActive) { this.isActive = isActive; }
}
