package models.hieulnmth08470.catalog;

/**
 * Tỉnh/thành
 * <p>Bảng: provinces</p>
 */
public class Province {

    public static final String TABLE = "provinces";
    public static final String[] PRIMARY_KEY = {"province_id"};

    /** province_id | INT | PK | tự tăng */
    private Integer provinceId;
    /** province_name | d_name | NOT NULL */
    private String provinceName;
    /** 13/12 former_names | VARCHAR(200) | các tỉnh cũ sáp nhập vào từ 01/07/2025, null = giữ nguyên */
    private String formerNames;

    public Province() {}

    public Integer getProvinceId() { return provinceId; }
    public void setProvinceId(Integer provinceId) { this.provinceId = provinceId; }
    public String getProvinceName() { return provinceName; }
    public void setProvinceName(String provinceName) { this.provinceName = provinceName; }
    public String getFormerNames() { return formerNames; }
    public void setFormerNames(String formerNames) { this.formerNames = formerNames; }

    @Override
    public String toString() {
        return "Province{" + "provinceId=" + provinceId + ", provinceName=" + provinceName + "}";
    }
}
