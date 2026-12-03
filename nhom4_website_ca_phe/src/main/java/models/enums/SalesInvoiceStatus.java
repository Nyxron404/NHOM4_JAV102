package models.enums;

/** Trạng thái đơn (sales_invoices.order_status). Tên hằng trùng đúng giá trị lưu trong DB. */
public enum SalesInvoiceStatus {
    /** Đơn chờ: đang lập / chờ thanh toán, chưa trừ kho */
    DRAFT,
    /** Hoàn thành: đã thu tiền, đã trừ kho (confirmed_at) */
    COMPLETED,
    /** Đã hủy: chỉ hủy được khi còn DRAFT */
    CANCELLED
}