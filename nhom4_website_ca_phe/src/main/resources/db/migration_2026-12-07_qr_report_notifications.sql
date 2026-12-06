BEGIN;

ALTER TABLE qr_invalid_reports
    ADD COLUMN IF NOT EXISTS reported_by integer;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'qr_invalid_reports_reported_by_fkey'
          AND conrelid = 'public.qr_invalid_reports'::regclass
    ) THEN
        ALTER TABLE qr_invalid_reports
            ADD CONSTRAINT qr_invalid_reports_reported_by_fkey
            FOREIGN KEY (reported_by) REFERENCES users(user_id) ON DELETE SET NULL;
    END IF;
END;
$$;

ALTER TABLE notifications
    ADD COLUMN IF NOT EXISTS qr_report_id bigint;

DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'notifications_qr_report_id_fkey'
          AND conrelid = 'public.notifications'::regclass
    ) THEN
        ALTER TABLE notifications
            ADD CONSTRAINT notifications_qr_report_id_fkey
            FOREIGN KEY (qr_report_id) REFERENCES qr_invalid_reports(report_id);
    END IF;
END;
$$;

ALTER TABLE notifications DROP CONSTRAINT IF EXISTS ck_notif_target;
ALTER TABLE notifications
    ADD CONSTRAINT ck_notif_target CHECK (
        (notification_type = 'LOW_STOCK' AND variant_id IS NOT NULL AND lot_id IS NULL AND sales_return_id IS NULL AND qr_report_id IS NULL)
        OR (notification_type IN ('NEAR_EXPIRY', 'EXPIRED') AND lot_id IS NOT NULL AND variant_id IS NULL AND sales_return_id IS NULL AND qr_report_id IS NULL)
        OR (notification_type IN ('RETURN_REQ', 'DEFECT_ITEM') AND sales_return_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL AND qr_report_id IS NULL)
        OR (notification_type = 'QR_REPORT' AND qr_report_id IS NOT NULL AND lot_id IS NULL AND variant_id IS NULL AND sales_return_id IS NULL)
    );

ALTER TABLE notifications DROP CONSTRAINT IF EXISTS ck_notif_type;
ALTER TABLE notifications
    ADD CONSTRAINT ck_notif_type CHECK (
        notification_type IN ('NEAR_EXPIRY', 'EXPIRED', 'LOW_STOCK', 'RETURN_REQ', 'DEFECT_ITEM', 'QR_REPORT')
    );

DROP INDEX IF EXISTS ux_notif_once_per_day;
CREATE UNIQUE INDEX ux_notif_once_per_day ON notifications (
    notification_type,
    COALESCE(lot_id, 0),
    COALESCE(variant_id, 0),
    COALESCE(sales_return_id, 0),
    COALESCE(qr_report_id, 0),
    ((created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date)
);

COMMIT;
