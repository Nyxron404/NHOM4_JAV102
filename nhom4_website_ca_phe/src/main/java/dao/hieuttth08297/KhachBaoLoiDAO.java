package dao.hieuttth08297;

import uri.DBConnect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class KhachBaoLoiDAO {

    private static final Set<String> REASONS = Set.of("NOT_FOUND", "INACTIVE", "WRONG_INFO", "OTHER");

    public long insert(String token, String reason, String note, String ipAddress) throws SQLException {
        String scannedToken = token == null || token.isBlank() ? "MISSING" : token.strip();
        if (scannedToken.length() > 64) scannedToken = scannedToken.substring(0, 64);
        if (!REASONS.contains(reason)) throw new IllegalArgumentException("Lý do báo cáo không hợp lệ");
        return createReport(scannedToken, null, reason, note, ipAddress, null);
    }

    public long reportProductQr(int productId, String note, String ipAddress, int reportedBy) throws SQLException {
        return createReport(null, productId, "WRONG_INFO", note, ipAddress, reportedBy);
    }

    private long createReport(String token, Integer productId, String reason, String note,
                              String ipAddress, Integer reportedBy) throws SQLException {
        try (Connection con = open()) {
            boolean originalAutoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                ProductInfo product = productId == null
                        ? findByToken(con, token)
                        : findById(con, productId);
                if (productId != null && product == null) {
                    throw new IllegalArgumentException("Không tìm thấy sản phẩm để báo QR lỗi.");
                }
                String scannedToken = token == null
                        ? product.qrToken()
                        : token;
                if (scannedToken == null || scannedToken.isBlank()) scannedToken = "MISSING";

                long reportId;
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO qr_invalid_reports
                            (scanned_token, product_id, reason, note, ip_address, reported_by)
                        VALUES (?, ?, ?, ?, CAST(? AS inet), ?)
                        RETURNING report_id""")) {
                    ps.setString(1, scannedToken);
                    if (product == null) ps.setNull(2, Types.INTEGER);
                    else ps.setInt(2, product.id());
                    ps.setString(3, reason);
                    ps.setString(4, note);
                    ps.setString(5, ipAddress);
                    if (reportedBy == null) ps.setNull(6, Types.INTEGER);
                    else ps.setInt(6, reportedBy);
                    try (ResultSet rs = ps.executeQuery()) {
                        if (!rs.next()) throw new SQLException("Không tạo được báo cáo QR");
                        reportId = rs.getLong("report_id");
                    }
                }

                String message = product == null
                        ? "Có báo cáo QR không hợp lệ cho mã " + scannedToken
                        : "Có báo cáo QR không hợp lệ cho sản phẩm " + product.name();
                try (PreparedStatement ps = con.prepareStatement("""
                        INSERT INTO notifications (notification_type, qr_report_id, message)
                        VALUES ('QR_REPORT', ?, ?)""")) {
                    ps.setLong(1, reportId);
                    ps.setString(2, message);
                    ps.executeUpdate();
                }
                con.commit();
                return reportId;
            } catch (SQLException | RuntimeException e) {
                try {
                    con.rollback();
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
                throw e;
            } finally {
                if (originalAutoCommit) con.setAutoCommit(true);
            }
        }
    }

    private static ProductInfo findByToken(Connection con, String token) throws SQLException {
        if (token == null) return null;
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT product_id, product_name, qr_token FROM products WHERE qr_token = ?")) {
            ps.setString(1, token);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next()
                        ? new ProductInfo(rs.getInt("product_id"), rs.getString("product_name"), rs.getString("qr_token"))
                        : null;
            }
        }
    }

    private static ProductInfo findById(Connection con, int productId) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT product_id, product_name, qr_token FROM products WHERE product_id = ?")) {
            ps.setInt(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next()
                        ? new ProductInfo(rs.getInt("product_id"), rs.getString("product_name"), rs.getString("qr_token"))
                        : null;
            }
        }
    }

    public List<Map<String, Object>> findAll(String status) throws SQLException {
        if (!Set.of("NEW", "RESOLVED", "ALL").contains(status)) {
            throw new IllegalArgumentException("Trạng thái báo cáo không hợp lệ");
        }
        try (Connection con = open();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT r.report_id, r.scanned_token, r.product_id,
                            COALESCE(p.product_name, 'Không tìm thấy sản phẩm') AS product_name,
                            r.reason, r.note, r.ip_address::text AS ip_address,
                            to_char(r.reported_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY HH24:MI') AS reported_at,
                            r.status, u.full_name AS resolved_by_name, reporter.full_name AS reported_by_name
                     FROM qr_invalid_reports r
                     LEFT JOIN products p ON p.product_id = r.product_id
                     LEFT JOIN users u ON u.user_id = r.resolved_by
                     LEFT JOIN users reporter ON reporter.user_id = r.reported_by
                     WHERE (? = 'ALL' OR r.status = ?)
                     ORDER BY r.reported_at DESC, r.report_id DESC""")) {
            ps.setString(1, status);
            ps.setString(2, status);
            List<Map<String, Object>> reports = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("reportId", rs.getLong("report_id"));
                    row.put("scannedToken", rs.getString("scanned_token"));
                    row.put("productId", rs.getObject("product_id"));
                    row.put("productName", rs.getString("product_name"));
                    row.put("reason", rs.getString("reason"));
                    row.put("note", rs.getString("note"));
                    row.put("ipAddress", rs.getString("ip_address"));
                    row.put("reportedAt", rs.getString("reported_at"));
                    row.put("status", rs.getString("status"));
                    row.put("resolvedByName", rs.getString("resolved_by_name"));
                    row.put("reportedByName", rs.getString("reported_by_name"));
                    reports.add(row);
                }
            }
            return reports;
        }
    }

    public void resolve(long reportId, int userId) throws SQLException {
        try (Connection con = open();
             PreparedStatement ps = con.prepareStatement("""
                     UPDATE qr_invalid_reports
                     SET status = 'RESOLVED', resolved_by = ?, resolved_at = now()
                     WHERE report_id = ? AND status = 'NEW'""")) {
            ps.setInt(1, userId);
            ps.setLong(2, reportId);
            if (ps.executeUpdate() != 1) {
                throw new IllegalStateException("Báo cáo không tồn tại hoặc đã được xử lý");
            }
        }
    }

    private static Connection open() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) {
            throw new SQLException("Không kết nối được cơ sở dữ liệu", "08001");
        }
        return con;
    }

    private record ProductInfo(int id, String name, String qrToken) {}
}