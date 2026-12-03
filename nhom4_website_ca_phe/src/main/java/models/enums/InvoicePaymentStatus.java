package models.enums;

/** Trạng thái tiền của hóa đơn (sales_invoices.payment_status), DB tự tính bằng trigger. */
public enum InvoicePaymentStatus {
    UNPAID,
    /** Thu chưa đủ (chuyển khoản thiếu, chờ thu thêm tiền mặt) */
    PARTIALLY_PAID,
    PAID,
    /** Khách trả dư, chủ hoàn phần dư ở trang Cấu hình bán hàng */
    OVERPAID
}