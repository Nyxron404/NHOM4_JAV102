package models.enums;

/**
 * Mức đổi/trả hoặc hoàn tiền của hóa đơn, DB tự tính bằng trigger.
 * Dùng cho sales_invoices.return_status (theo số túi) và refund_status (theo tiền).
 */
public enum InvoiceReturnStatus {
    NONE, PARTIAL, FULL
}