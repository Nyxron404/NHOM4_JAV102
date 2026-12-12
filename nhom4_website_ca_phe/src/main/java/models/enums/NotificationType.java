package models.enums;

/** Loại thông báo cho chủ cửa hàng. Tên hằng trùng đúng giá trị lưu trong DB. */
public enum NotificationType {
    NEAR_EXPIRY, EXPIRED, LOW_STOCK, OUT_OF_STOCK, RETURN_REQ, DEFECT_ITEM, QR_REPORT, LATE_PAYMENT,
    /** [10/12] Thông báo hoạt động: mọi thao tác trong web, do trigger DB ghi (cột category cho biết nhóm). */
    ACTIVITY,
    /** 12/12 Lô cà phê giảm hương / quá mốc ngừng bán đặc sản (theo ngày rang / ngày xay). */
    FADING, STALE
}
