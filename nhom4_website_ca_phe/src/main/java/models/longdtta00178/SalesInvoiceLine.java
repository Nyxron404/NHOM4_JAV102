package models.longdtta00178;

import java.math.BigDecimal;

/**
 * Chi tiết hóa đơn bán
 * <p>Bảng: sales_invoice_lines</p>
 */
public class SalesInvoiceLine {

    public static final String TABLE = "sales_invoice_lines";
    public static final String[] PRIMARY_KEY = {"sales_line_id"};

    /** sales_line_id | BIGINT | PK | tự tăng */
    private Long salesLineId;
    /** sales_invoice_id | BIGINT | FK → sales_invoices.sales_invoice_id | NOT NULL */
    private Long salesInvoiceId;
    /** variant_id | INT | FK → product_variants.variant_id | NOT NULL */
    private Integer variantId;
    /** quantity | INT | NOT NULL */
    private Integer quantity;
    /** unit_price | NUMERIC(14,0) | NOT NULL */
    private BigDecimal unitPrice;
        // ---- Thông tin hiển thị (tính từ JOIN, không lưu DB) ----
    private String variantCode;
    private String variantName;
    private Integer weightG;
    private Boolean wholeBean;
    /** Số lượng tối đa được bán = tồn các lô còn hạn của biến thể */
    private Integer maxQty;

    /** 12/12 % giá xả lô giảm hương đã áp (null = giá thường) */
    private Integer markdownPct;

    public SalesInvoiceLine() {}

    /** 12/12 Xay tại quầy: cỡ xay đã xay giúp khách (null = không xay). Đã xay thì không nhận đổi trả */
    private Integer counterGrindSizeId;
    private String counterGrindName;

    public Integer getCounterGrindSizeId() { return counterGrindSizeId; }
    public void setCounterGrindSizeId(Integer counterGrindSizeId) { this.counterGrindSizeId = counterGrindSizeId; }
    public String getCounterGrindName() { return counterGrindName; }
    public void setCounterGrindName(String counterGrindName) { this.counterGrindName = counterGrindName; }

    public Integer getMarkdownPct() { return markdownPct; }
    public void setMarkdownPct(Integer markdownPct) { this.markdownPct = markdownPct; }

    public Long getSalesLineId() { return salesLineId; }
    public void setSalesLineId(Long salesLineId) { this.salesLineId = salesLineId; }
    public Long getSalesInvoiceId() { return salesInvoiceId; }
    public void setSalesInvoiceId(Long salesInvoiceId) { this.salesInvoiceId = salesInvoiceId; }
    public Integer getVariantId() { return variantId; }
    public void setVariantId(Integer variantId) { this.variantId = variantId; }
    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) { this.quantity = quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = unitPrice; }
    public String getVariantCode() { return variantCode; }
    public void setVariantCode(String variantCode) { this.variantCode = variantCode; }
    public String getVariantName() { return variantName; }
    public void setVariantName(String variantName) { this.variantName = variantName; }
    public Integer getWeightG() { return weightG; }
    public void setWeightG(Integer weightG) { this.weightG = weightG; }
    /** grind_sizes.grind_name: Nguyên hạt, Xay vừa, Xay mịn... */
    private String grindName;
    public String getGrindName() { return grindName; }
    public void setGrindName(String grindName) { this.grindName = grindName; }
    public Boolean getWholeBean() { return wholeBean; }
    public void setWholeBean(Boolean wholeBean) { this.wholeBean = wholeBean; }
    public Integer getMaxQty() { return maxQty; }
    public void setMaxQty(Integer maxQty) { this.maxQty = maxQty; }
    /** Thành tiền = số lượng * đơn giá */
    public BigDecimal getLineAmount() {
        return unitPrice == null || quantity == null ? BigDecimal.ZERO : unitPrice.multiply(BigDecimal.valueOf(quantity));
    }
    @Override
    public String toString() {
        return "SalesInvoiceLine{" + "salesLineId=" + salesLineId + ", salesInvoiceId=" + salesInvoiceId + ", variantId=" + variantId + ", quantity=" + quantity + ", unitPrice=" + unitPrice + "}";
    }
}
