package models.longdtta00178;

import java.time.OffsetDateTime;

import models.enums.SalesInvoiceStatus;

import java.math.BigDecimal;
import models.enums.InvoicePaymentStatus;
import models.enums.InvoiceReturnStatus;
/**
 * Hóa đơn bán tại quầy
 * <p>Bảng: sales_invoices</p>
 */
public class SalesInvoice {

    public static final String TABLE = "sales_invoices";
    public static final String[] PRIMARY_KEY = {"sales_invoice_id"};

    /** sales_invoice_id | BIGINT | PK | tự tăng */
    private Long salesInvoiceId;
    /** invoice_no | d_code | NOT NULL */
    private String invoiceNo;
    /** created_by | INT | FK → users.user_id | NOT NULL */
    private Integer createdBy;
    /** created_at | TIMESTAMPTZ | NOT NULL */
    private OffsetDateTime createdAt;
        /** order_status | VARCHAR(16) | NOT NULL | DRAFT -> COMPLETED | CANCELLED */
    private SalesInvoiceStatus orderStatus = SalesInvoiceStatus.DRAFT;
    /** payment_status | VARCHAR(16) | NOT NULL | DB tự tính (trigger) */
    private InvoicePaymentStatus paymentStatus = InvoicePaymentStatus.UNPAID;
    /** return_status | VARCHAR(8) | NOT NULL | DB tự tính (trigger) */
    private InvoiceReturnStatus returnStatus = InvoiceReturnStatus.NONE;
    /** refund_status | VARCHAR(8) | NOT NULL | DB tự tính (trigger) */
    private InvoiceReturnStatus refundStatus = InvoiceReturnStatus.NONE;
    /** cancelled_by | INT | FK → users.user_id */
    private Integer cancelledBy;
    /** cancelled_at | TIMESTAMPTZ */
    private OffsetDateTime cancelledAt;
    /** cancel_reason | d_note */
    private String cancelReason;
    /** is_restocked | BOOLEAN */
    private Boolean isRestocked;

    // ---- Thông tin hiển thị (tính từ JOIN / SUM, không lưu DB) ----
    /** users.full_name của người tạo đơn */
    private String cashierName;
    /** operators.operator_code / full_name của người lập đơn (created_operator_id) */
    private String createdOperatorCode;
    private String createdOperatorName;
    /** Tổng tiền = SUM(quantity * unit_price) các dòng */
    private BigDecimal totalAmount = BigDecimal.ZERO;
    /** Voucher: tiền giảm tính vào đơn, ưu đãi cũ thu lại khi đổi hàng, mã đang áp */
    private BigDecimal discountAmount = BigDecimal.ZERO;
    private BigDecimal discountReclaim = BigDecimal.ZERO;
    private String voucherCode;
    /** Đã thu = SUM(payments.amount) các giao dịch SUCCESS */
    private BigDecimal paidAmount = BigDecimal.ZERO;
    /** Đơn chờ: còn bao nhiêu giây thì tự hủy (last_activity_at + pos.draft_expire_minutes - now); null nếu đã đóng */
    private Integer expireInSeconds;
    // Đơn đổi hàng (lập từ trang đổi / trả): phiếu gắn đơn + số cấn trừ được lúc này
    private BigDecimal exchangeCredit = BigDecimal.ZERO;
    private Long exchangeReturnId;
    private String exchangeReturnNo;
    private String exchangeStatus;
    private Long exchangeInvoiceId;
    private String exchangeInvoiceNo;
    /** pos.draft_expire_minutes (30) */
    private Integer expireMinutes;

    public SalesInvoice() {}

    public Long getSalesInvoiceId() { return salesInvoiceId; }
    public void setSalesInvoiceId(Long salesInvoiceId) { this.salesInvoiceId = salesInvoiceId; }
    public String getInvoiceNo() { return invoiceNo; }
    public void setInvoiceNo(String invoiceNo) { this.invoiceNo = invoiceNo; }
    public Integer getCreatedBy() { return createdBy; }
    public void setCreatedBy(Integer createdBy) { this.createdBy = createdBy; }
    public OffsetDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(OffsetDateTime createdAt) { this.createdAt = createdAt; }
        public SalesInvoiceStatus getOrderStatus() { return orderStatus; }
    public void setOrderStatus(SalesInvoiceStatus orderStatus) { this.orderStatus = orderStatus; }
    public InvoicePaymentStatus getPaymentStatus() { return paymentStatus; }
    public void setPaymentStatus(InvoicePaymentStatus paymentStatus) { this.paymentStatus = paymentStatus; }
    public InvoiceReturnStatus getReturnStatus() { return returnStatus; }
    public void setReturnStatus(InvoiceReturnStatus returnStatus) { this.returnStatus = returnStatus; }
    public InvoiceReturnStatus getRefundStatus() { return refundStatus; }
    public void setRefundStatus(InvoiceReturnStatus refundStatus) { this.refundStatus = refundStatus; }
    public Integer getCancelledBy() { return cancelledBy; }
    public void setCancelledBy(Integer cancelledBy) { this.cancelledBy = cancelledBy; }
    public OffsetDateTime getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(OffsetDateTime cancelledAt) { this.cancelledAt = cancelledAt; }
    public String getCancelReason() { return cancelReason; }
    public void setCancelReason(String cancelReason) { this.cancelReason = cancelReason; }
    public Boolean getIsRestocked() { return isRestocked; }
    public void setIsRestocked(Boolean isRestocked) { this.isRestocked = isRestocked; }
        public String getCashierName() { return cashierName; }
    public void setCashierName(String cashierName) { this.cashierName = cashierName; }
    public String getCreatedOperatorCode() { return createdOperatorCode; }
    public void setCreatedOperatorCode(String createdOperatorCode) { this.createdOperatorCode = createdOperatorCode; }
    public String getCreatedOperatorName() { return createdOperatorName; }
    public void setCreatedOperatorName(String createdOperatorName) { this.createdOperatorName = createdOperatorName; }
    public BigDecimal getTotalAmount() { return totalAmount; }
    public void setTotalAmount(BigDecimal totalAmount) { this.totalAmount = totalAmount; }
    public BigDecimal getPaidAmount() { return paidAmount; }
    public void setPaidAmount(BigDecimal paidAmount) { this.paidAmount = paidAmount; }
    /** Còn phải thu = tổng tiền - đã thu */
    // 12/12 đơn giữ hàng cho khách (reserved_until còn hạn = đang giữ)
    private OffsetDateTime reservedUntil;
    private String reserveName;
    private String reservePhone;
    private String reserveNote;
    private String reserveSource;
    public OffsetDateTime getReservedUntil() { return reservedUntil; }
    public void setReservedUntil(OffsetDateTime reservedUntil) { this.reservedUntil = reservedUntil; }
    public String getReserveName() { return reserveName; }
    public void setReserveName(String reserveName) { this.reserveName = reserveName; }
    public String getReservePhone() { return reservePhone; }
    public void setReservePhone(String reservePhone) { this.reservePhone = reservePhone; }
    public String getReserveNote() { return reserveNote; }
    public void setReserveNote(String reserveNote) { this.reserveNote = reserveNote; }
    public String getReserveSource() { return reserveSource; }
    public void setReserveSource(String reserveSource) { this.reserveSource = reserveSource; }

    public Integer getExpireInSeconds() { return expireInSeconds; }
    public void setExpireInSeconds(Integer expireInSeconds) { this.expireInSeconds = expireInSeconds; }
    public Integer getExpireMinutes() { return expireMinutes; }
    public void setExpireMinutes(Integer expireMinutes) { this.expireMinutes = expireMinutes; }
    /** Còn phải thu = tổng - đã thu - cấn trừ đổi hàng (chỉ đơn đổi đang lập, phiếu đã duyệt) */
    public BigDecimal getDueAmount() { return getNetAmount().subtract(paidAmount).subtract(exchangeCredit); }
    /** Phải thu = tổng dòng - giảm giá + ưu đãi thu hồi */
    public BigDecimal getNetAmount() { return totalAmount.subtract(discountAmount).add(discountReclaim); }
    public BigDecimal getDiscountAmount() { return discountAmount; }
    public void setDiscountAmount(BigDecimal v) { this.discountAmount = v == null ? BigDecimal.ZERO : v; }
    public BigDecimal getDiscountReclaim() { return discountReclaim; }
    public void setDiscountReclaim(BigDecimal v) { this.discountReclaim = v == null ? BigDecimal.ZERO : v; }
    public String getVoucherCode() { return voucherCode; }
    public void setVoucherCode(String v) { this.voucherCode = v; }
    public BigDecimal getExchangeCredit() { return exchangeCredit; }
    public void setExchangeCredit(BigDecimal v) { this.exchangeCredit = v == null ? BigDecimal.ZERO : v; }
    public Long getExchangeReturnId() { return exchangeReturnId; }
    public void setExchangeReturnId(Long v) { this.exchangeReturnId = v; }
    public String getExchangeReturnNo() { return exchangeReturnNo; }
    public void setExchangeReturnNo(String v) { this.exchangeReturnNo = v; }
    public String getExchangeStatus() { return exchangeStatus; }
    public void setExchangeStatus(String v) { this.exchangeStatus = v; }
    public Long getExchangeInvoiceId() { return exchangeInvoiceId; }
    public void setExchangeInvoiceId(Long v) { this.exchangeInvoiceId = v; }
    public String getExchangeInvoiceNo() { return exchangeInvoiceNo; }
    public void setExchangeInvoiceNo(String v) { this.exchangeInvoiceNo = v; }
    @Override
    public String toString() {
        return "SalesInvoice{" + "salesInvoiceId=" + salesInvoiceId + ", invoiceNo=" + invoiceNo + ", createdBy=" + createdBy + ", createdAt=" + createdAt + ", orderStatus=" + orderStatus + ", paymentStatus=" + paymentStatus + ", cancelledBy=" + cancelledBy + ", cancelledAt=" + cancelledAt + ", cancelReason=" + cancelReason + ", isRestocked=" + isRestocked + "}";
    }
}
