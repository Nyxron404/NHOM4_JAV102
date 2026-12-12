-- =====================================================================
-- 12/12/2026  Bước 12: thông báo lô sang "Giảm hương" (FADING) / "Ngừng bán đặc sản" (STALE)
--   Lô còn tồn, đang bán được, tính theo v_lot_freshness (nguyên hạt từ ngày rang, xay sẵn từ ngày xay).
--   Mỗi lô báo 1 lần cho mỗi mức (NotificationDAO.detectFreshness).
-- Chạy lại được nhiều lần.
-- =====================================================================
ALTER TABLE notifications DROP CONSTRAINT IF EXISTS ck_notif_type;
ALTER TABLE notifications ADD CONSTRAINT ck_notif_type CHECK (notification_type IN
    ('NEAR_EXPIRY', 'EXPIRED', 'LOW_STOCK', 'OUT_OF_STOCK', 'RETURN_REQ', 'DEFECT_ITEM', 'QR_REPORT',
     'LATE_PAYMENT', 'ACTIVITY', 'FADING', 'STALE'));

ALTER TABLE notifications DROP CONSTRAINT IF EXISTS ck_notif_target;
ALTER TABLE notifications ADD CONSTRAINT ck_notif_target CHECK (
    (notification_type IN ('LOW_STOCK', 'OUT_OF_STOCK') AND variant_id IS NOT NULL AND lot_id IS NULL
        AND sales_return_id IS NULL AND qr_report_id IS NULL AND payment_id IS NULL)
 OR (notification_type IN ('NEAR_EXPIRY', 'EXPIRED', 'FADING', 'STALE') AND lot_id IS NOT NULL AND variant_id IS NULL
        AND sales_return_id IS NULL AND qr_report_id IS NULL AND payment_id IS NULL)
 OR (notification_type IN ('RETURN_REQ', 'DEFECT_ITEM') AND sales_return_id IS NOT NULL AND lot_id IS NULL
        AND variant_id IS NULL AND qr_report_id IS NULL AND payment_id IS NULL)
 OR (notification_type = 'QR_REPORT' AND qr_report_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL
        AND sales_return_id IS NULL AND payment_id IS NULL)
 OR (notification_type = 'LATE_PAYMENT' AND payment_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL
        AND sales_return_id IS NULL AND qr_report_id IS NULL)
 OR (notification_type = 'ACTIVITY' AND category IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL
        AND sales_return_id IS NULL AND qr_report_id IS NULL AND payment_id IS NULL));
