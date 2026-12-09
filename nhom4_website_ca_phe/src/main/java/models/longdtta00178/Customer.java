package models.longdtta00178;

import java.time.LocalDate;
import java.time.OffsetDateTime;

/**
 * Khách hàng thành viên (tự đăng ký bằng SĐT + OTP).
 * <p>Bảng: customers. Khi xóa tài khoản: status = DELETED, phone/tên/email/ngày sinh = NULL (ẩn danh hóa).</p>
 */
public class Customer {

    public static final String TABLE = "customers";
    public static final String ACTIVE = "ACTIVE";
    public static final String LOCKED = "LOCKED";
    public static final String DELETED = "DELETED";

    private Long customerId;
    private String phone;
    private String displayName;
    private String email;
    private LocalDate birthDate;
    private Integer tierId;
    private OffsetDateTime tierSince;
    private OffsetDateTime tierUntil;
    private String status;
    private OffsetDateTime createdAt;
    private OffsetDateTime updatedAt;
    private OffsetDateTime anonymizedAt;

    /* Đọc kèm khi JOIN membership_tiers (không phải cột của customers) */
    private String tierCode;
    private String tierName;
    private String tierColor;

    public Customer() {}

    public Long getCustomerId() { return customerId; }
    public void setCustomerId(Long customerId) { this.customerId = customerId; }
    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }
    public String getDisplayName() { return displayName; }
    public void setDisplayName(String displayName) { this.displayName = displayName; }
    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }
    public LocalDate getBirthDate() { return birthDate; }
    public void setBirthDate(LocalDate birthDate) { this.birthDate = birthDate; }
    public Integer getTierId() { return tierId; }
    public void setTierId(Integer tierId) { this.tierId = tierId; }
    public OffsetDateTime getTierSince() { return tierSince; }
    public void setTierSince(OffsetDateTime tierSince) { this.tierSince = tierSince; }
    public OffsetDateTime getTierUntil() { return tierUntil; }
    public void setTierUntil(OffsetDateTime tierUntil) { this.tierUntil = tierUntil; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
    public OffsetDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(OffsetDateTime updatedAt) { this.updatedAt = updatedAt; }
    public OffsetDateTime getAnonymizedAt() { return anonymizedAt; }
    public void setAnonymizedAt(OffsetDateTime anonymizedAt) { this.anonymizedAt = anonymizedAt; }
    public String getTierCode() { return tierCode; }
    public void setTierCode(String tierCode) { this.tierCode = tierCode; }
    public String getTierName() { return tierName; }
    public void setTierName(String tierName) { this.tierName = tierName; }
    public String getTierColor() { return tierColor; }
    public void setTierColor(String tierColor) { this.tierColor = tierColor; }
}
