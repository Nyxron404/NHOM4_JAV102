package service.voucher;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import uri.DBConnect;

/**
 * Hàm đọc (tự mở kết nối, không ghi gì) để controller của phần khác gọi gọn 1 dòng:
 * trang thành viên ("Ưu đãi của tôi") và màn đổi / trả (xem trước voucher).
 */
public final class VoucherReads {

    private VoucherReads() {}

    /** /api/thanh-vien/tai-khoan?action=voucher */
    public static List<Map<String, Object>> customerVouchers(long customerId) throws SQLException {
        try (Connection con = connect()) {
            return VoucherService.customerVouchers(con, customerId);
        }
    }

    /**
     * /api/doi-tra?action=voucher&amp;invoiceId=&amp;bags=allocId:soTui:loi(1/0),...&amp;type=RETURN|EXCHANGE
     *                               [&amp;newLines=variantId:soTui:donGia,...]
     * Chạy trong transaction rồi rollback (computeReturn khóa dòng lần áp để đọc nhất quán).
     */
    public static Map<String, Object> returnPreview(long invoiceId, String bags, String type, String newLines)
            throws SQLException {
        Map<Long, int[]> lines = new LinkedHashMap<>();
        if (bags != null) {
            for (String part : bags.split(",")) {
                String[] p = part.split(":");
                if (p.length < 2) continue;
                int[] cur = lines.computeIfAbsent(Long.valueOf(p[0].strip()), k -> new int[] {0, 0});
                cur[0] += Integer.parseInt(p[1].strip());
                if (p.length > 2 && "1".equals(p[2].strip())) cur[1] = 1;
            }
        }
        List<VoucherService.NewLine> news = null;
        if ("EXCHANGE".equals(type)) {
            news = new ArrayList<>();
            if (newLines != null) {
                for (String part : newLines.split(",")) {
                    String[] p = part.split(":");
                    if (p.length < 3) continue;
                    news.add(new VoucherService.NewLine(Integer.parseInt(p[0].strip()), Integer.parseInt(p[1].strip()),
                            new BigDecimal(p[2].strip())));
                }
            }
        }
        try (Connection con = connect()) {
            con.setAutoCommit(false);
            try {
                return VoucherService.computeReturn(con, invoiceId, lines, news);
            } finally {
                con.rollback();
            }
        }
    }

    private static Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}
