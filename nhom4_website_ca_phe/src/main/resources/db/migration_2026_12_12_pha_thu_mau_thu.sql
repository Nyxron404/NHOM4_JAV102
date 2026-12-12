-- B3: Xuất pha thử / mẫu thử (12/12/2026)
-- Dùng chung phiếu xuất (disposals), lý do riêng, KHÔNG tính lỗ; báo cáo Hủy hàng hiện giá vốn theo lý do.
INSERT INTO disposal_reasons (reason_code, reason_name, counts_as_loss) VALUES
 ('TASTING', 'Pha thử cho khách', false),
 ('SAMPLE', 'Mẫu thử tặng khách', false)
ON CONFLICT (reason_code) DO NOTHING;
