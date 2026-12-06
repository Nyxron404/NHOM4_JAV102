package service;

import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.client.j2se.MatrixToImageWriter;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import uri.DBConnect;

/**
 * Mã QR của LÔ HÀNG (dùng chung: nhập kho tạo, kho xem / xuất ảnh / in tem, bán hàng quét, khách quét bằng điện thoại).
 *
 * - Nội dung QR = URL {APP_BASE_URL}/lo.html?code=&lt;lot_code&gt; (điện thoại quét mở thẳng trang thông tin lô).
 *   APP_BASE_URL lấy từ biến môi trường / System property; chưa cấu hình thì lấy theo địa chỉ đang mở web
 *   (VD http://192.168.1.10:8080/nhom4_website_ca_phe), cuối cùng mới dùng http://localhost:8080/nhom4_website_ca_phe.
 * - Màn bán hàng đọc được cả QR cũ (chỉ chứa mã lô) lẫn QR mới (URL) nhờ {@link #extractLotCode(String)}.
 * - Ảnh lưu trên Cloudinary (thư mục coffee-shop/lot-qr, public_id = mã lô, overwrite + invalidate),
 *   link lưu ở lots.qr_url, lots.qr_public_id. Cần biến CLOUDINARY_URL; chưa cấu hình thì không upload,
 *   ảnh vẫn xem / tải được qua /api/lot-qr (tạo trực tiếp).
 */
public final class LotQrService {

    public static final String FOLDER = "coffee-shop/lot-qr";
    private static final String DEFAULT_BASE_URL = "http://localhost:8080/nhom4_website_ca_phe";
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    /** Mã lô hợp lệ theo domain d_code. */
    private static final Pattern LOT_CODE = Pattern.compile("^[A-Z0-9][A-Z0-9_.-]*$");
    private static final Pattern CODE_PARAM = Pattern.compile("[?&]code=([^&#]+)");

    static {
        System.setProperty("java.awt.headless", "true");     // vẽ ảnh trên server không có màn hình
    }

    private LotQrService() {}

    /** Thông tin tối thiểu để vẽ tem QR của 1 lô. */
    public record LotLabel(long lotId, String lotCode, String sku, LocalDate expiryDate,
                           String qrUrl, String qrPublicId) {
        public String[] captions() {
            return new String[] {lotCode, sku, "HSD " + (expiryDate == null ? "" : expiryDate.format(DMY))};
        }
    }

    // ================================================================== URL / mã lô

    /**
     * Gốc URL lấy từ request đang xử lý (đặt bởi controller qua {@link #useRequest}).
     * Dùng khi chưa cấu hình APP_BASE_URL, để QR không bị dính "localhost" khi mở web bằng IP / tên miền.
     */
    private static final ThreadLocal<String> REQUEST_BASE = new ThreadLocal<>();

    /** Ghi nhớ gốc URL của request hiện tại (scheme://host:port/context) cho luồng đang chạy. */
    public static void useRequest(jakarta.servlet.http.HttpServletRequest request) {
        if (request == null) return;
        String proto = request.getHeader("X-Forwarded-Proto");
        String host = request.getHeader("X-Forwarded-Host");
        String scheme = proto == null || proto.isBlank() ? request.getScheme() : proto.split(",")[0].strip();
        String authority;
        if (host != null && !host.isBlank()) {
            authority = host.split(",")[0].strip();
        } else {
            int port = request.getServerPort();
            boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
            authority = request.getServerName() + (defaultPort || port <= 0 ? "" : ":" + port);
        }
        REQUEST_BASE.set(scheme + "://" + authority + request.getContextPath());
    }

    /** Xóa gốc URL đã ghi nhớ (gọi trong finally sau khi xử lý xong request). */
    public static void clearRequest() {
        REQUEST_BASE.remove();
    }

    /** true = đã cấu hình APP_BASE_URL (System property hoặc biến môi trường). */
    public static boolean baseUrlConfigured() {
        String url = System.getProperty("APP_BASE_URL");
        if (url == null || url.isBlank()) url = System.getenv("APP_BASE_URL");
        return url != null && !url.isBlank();
    }

    /**
     * Gốc URL của ứng dụng (không có dấu / ở cuối). Thứ tự ưu tiên:
     * APP_BASE_URL → địa chỉ của request đang xử lý → http://localhost:8080/nhom4_website_ca_phe.
     */
    public static String baseUrl() {
        String url = System.getProperty("APP_BASE_URL");
        if (url == null || url.isBlank()) url = System.getenv("APP_BASE_URL");
        if (url == null || url.isBlank()) url = REQUEST_BASE.get();
        if (url == null || url.isBlank()) url = DEFAULT_BASE_URL;
        url = url.strip();
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url;
    }

    /** Nội dung mã QR của lô: {APP_BASE_URL}/lo.html?code=<lot_code>. */
    public static String qrContent(String lotCode) {
        return baseUrl() + "/lo.html?code=" + URLEncoder.encode(lotCode, StandardCharsets.UTF_8);
    }

    /**
     * Lấy mã lô từ chuỗi quét được: QR cũ (chỉ có mã lô, VD "LOT-2611-A") hoặc
     * QR mới (URL ".../lo.html?code=LOT-2611-A"). Trả null nếu chuỗi rỗng.
     */
    public static String extractLotCode(String scanned) {
        if (scanned == null) return null;
        String text = scanned.strip();
        if (text.isEmpty()) return null;
        Matcher m = CODE_PARAM.matcher(text);
        if (m.find()) {
            text = URLDecoder.decode(m.group(1), StandardCharsets.UTF_8).strip();
        }
        return text.isEmpty() ? null : text;
    }

    public static boolean isValidLotCode(String code) {
        return code != null && LOT_CODE.matcher(code).matches();
    }

    /** public_id trên Cloudinary (không có thư mục). */
    public static String publicIdOf(String lotCode) {
        return lotCode.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    public static String fileNameOf(String lotCode) {
        return "QR_" + lotCode.replaceAll("[^A-Za-z0-9_.-]", "_") + ".png";
    }

    // ================================================================== vẽ ảnh

    /** Ảnh QR (PNG) chứa content, bên dưới in các dòng chữ chú thích (VD mã lô, SKU, HSD). */
    public static byte[] png(String content, int size, String... captions) throws IOException {
        BufferedImage qr;
        try {
            BitMatrix matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, Map.of(
                    EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M,
                    EncodeHintType.MARGIN, 2,
                    EncodeHintType.CHARACTER_SET, "UTF-8"));
            qr = MatrixToImageWriter.toBufferedImage(matrix);
        } catch (WriterException e) {
            throw new IOException("Không tạo được mã QR cho " + content, e);
        }

        int lineHeight = Math.max(16, size / 14);
        int height = size + (captions.length == 0 ? 0 : captions.length * lineHeight + lineHeight / 2);
        BufferedImage image = new BufferedImage(size, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, size, height);
            g.drawImage(qr, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setColor(Color.BLACK);
            int y = size;
            for (int i = 0; i < captions.length; i++) {
                Font font = new Font(Font.SANS_SERIF, i == 0 ? Font.BOLD : Font.PLAIN, lineHeight - 4);
                g.setFont(font);
                FontMetrics fm = g.getFontMetrics();
                String text = captions[i] == null ? "" : captions[i];
                while (fm.stringWidth(text) > size - 8 && font.getSize() > 8) {      // chữ dài thì thu nhỏ
                    font = font.deriveFont(font.getSize2D() - 1);
                    g.setFont(font);
                    fm = g.getFontMetrics();
                }
                y += lineHeight;
                g.drawString(text, (size - fm.stringWidth(text)) / 2, y - 4);
            }
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    /** Ảnh tem của 1 lô: QR = URL trang lô, chữ dưới = mã lô, SKU, HSD. */
    public static byte[] labelPng(LotLabel lot, int size) throws IOException {
        return png(qrContent(lot.lotCode()), size, lot.captions());
    }

    // ================================================================== đọc lô

    private static final String LABEL_SQL = """
            SELECT lo.lot_id, lo.lot_code, lo.expiry_date, lo.qr_url, lo.qr_public_id,
                   v.variant_name || COALESCE(' ' || v.weight_g || 'g', '') AS sku
            FROM lots lo
            JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
            -- [3 lớp] bảng packages đã bỏ: dòng chữ thứ 2 trên tem = tên biến thể + khối lượng (thay SKU)
            JOIN product_variants v ON v.variant_id = pil.variant_id
            """;

    public static LotLabel findById(long lotId) throws SQLException {
        List<LotLabel> rows = query(LABEL_SQL + " WHERE lo.lot_id = ?", lotId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Tìm theo mã lô (không phân biệt hoa thường). */
    public static LotLabel findByCode(String lotCode) throws SQLException {
        List<LotLabel> rows = query(LABEL_SQL + " WHERE upper(lo.lot_code) = upper(?)", lotCode);
        return rows.isEmpty() ? null : rows.get(0);
    }

    /** Nhiều lô theo id, giữ thứ tự id truyền vào; id không tồn tại thì bỏ qua. */
    public static List<LotLabel> findByIds(List<Long> lotIds) throws SQLException {
        List<LotLabel> result = new ArrayList<>();
        if (lotIds == null || lotIds.isEmpty()) return result;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(LABEL_SQL
                     + " WHERE lo.lot_id = ANY (CAST(? AS BIGINT[])) ORDER BY array_position(CAST(? AS BIGINT[]), lo.lot_id)")) {
            java.sql.Array ids = con.createArrayOf("bigint", lotIds.toArray(new Long[0]));
            ps.setArray(1, ids);
            ps.setArray(2, ids);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(map(rs));
            }
        }
        return result;
    }

    private static List<LotLabel> query(String sql, Object param) throws SQLException {
        List<LotLabel> result = new ArrayList<>();
        try (Connection con = connect(); PreparedStatement ps = con.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) result.add(map(rs));
            }
        }
        return result;
    }

    private static LotLabel map(ResultSet rs) throws SQLException {
        return new LotLabel(rs.getLong("lot_id"), rs.getString("lot_code"), rs.getString("sku"),
                rs.getObject("expiry_date", LocalDate.class), rs.getString("qr_url"), rs.getString("qr_public_id"));
    }

    // ================================================================== Cloudinary

    /** true = đã cấu hình Cloudinary */
    public static boolean cloudEnabled() {
        return cloudinary() != null;
    }

    /**
     * Tạo + upload QR cho các lô CHƯA có qr_url. purchaseInvoiceId = null -> mọi lô.
     * Gọi SAU khi commit phiếu nhập (upload mạng không nằm trong transaction).
     * @return số lô đã tạo QR (0 nếu chưa cấu hình Cloudinary)
     */
    public static int ensureForPurchaseInvoice(Long purchaseInvoiceId) throws SQLException, IOException {
        if (cloudinary() == null) return 0;
        List<Long> ids = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT lo.lot_id
                     FROM lots lo
                     JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
                     JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                     WHERE lo.qr_url IS NULL
                       AND pi.status = 'CONFIRMED'
                       AND (CAST(? AS BIGINT) IS NULL OR pil.purchase_invoice_id = CAST(? AS BIGINT))
                     ORDER BY lo.lot_id
                     """)) {
            ps.setObject(1, purchaseInvoiceId, java.sql.Types.BIGINT);
            ps.setObject(2, purchaseInvoiceId, java.sql.Types.BIGINT);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.add(rs.getLong(1));
            }
        }
        int created = 0;
        for (LotLabel lot : findByIds(ids)) {
            upload(lot);
            created++;
        }
        return created;
    }

    /**
     * Gọi ngay sau khi commit xác nhận phiếu nhập: lỗi mạng / Cloudinary KHÔNG làm hỏng phiếu nhập,
     * chỉ ghi log (lô vẫn tạo lại QR được ở trang Kho).
     */
    public static void afterPurchaseConfirmed(long purchaseInvoiceId) {
        try {
            ensureForPurchaseInvoice(purchaseInvoiceId);
        } catch (Exception e) {
            System.err.println("[LotQrService] Không tạo được QR cho phiếu nhập #" + purchaseInvoiceId + ": " + e.getMessage());
        }
    }

    /** Như {@link #afterPurchaseConfirmed(long)} nhưng lấy gốc URL của QR theo request (khi chưa cấu hình APP_BASE_URL). */
    public static void afterPurchaseConfirmed(long purchaseInvoiceId, jakarta.servlet.http.HttpServletRequest request) {
        useRequest(request);
        try {
            afterPurchaseConfirmed(purchaseInvoiceId);
        } finally {
            clearRequest();
        }
    }

    /** Tạo lại QR 1 lô và ghi đè trên Cloudinary. */
    public static LotLabel regenerate(long lotId) throws SQLException, IOException {
        requireCloud();
        LotLabel lot = findById(lotId);
        if (lot == null) return null;
        return upload(lot);
    }

    /** Tạo lại QR cho mọi lô (của phiếu nhập đã xác nhận). @return số lô */
    public static int regenerateAll() throws SQLException, IOException {
        requireCloud();
        List<Long> ids = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("""
                     SELECT lo.lot_id FROM lots lo
                     JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
                     JOIN purchase_invoices pi ON pi.purchase_invoice_id = pil.purchase_invoice_id
                     WHERE pi.status = 'CONFIRMED'
                     ORDER BY lo.lot_id
                     """);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) ids.add(rs.getLong(1));
        }
        int count = 0;
        for (LotLabel lot : findByIds(ids)) {
            upload(lot);
            count++;
        }
        return count;
    }

    /** Upload ảnh tem lên Cloudinary (ghi đè + xóa cache CDN) rồi lưu qr_url, qr_public_id. */
    private static LotLabel upload(LotLabel lot) throws SQLException, IOException {
        Cloudinary cloudinary = requireCloud();
        Map<?, ?> result = cloudinary.uploader().upload(labelPng(lot, 480), ObjectUtils.asMap(
                "folder", FOLDER,
                "public_id", publicIdOf(lot.lotCode()),
                "overwrite", true,
                "invalidate", true,
                "resource_type", "image"));
        String url = String.valueOf(result.get("secure_url"));
        String publicId = String.valueOf(result.get("public_id"));
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "UPDATE lots SET qr_url = ?, qr_public_id = ? WHERE lot_id = ?")) {
            ps.setString(1, url);
            ps.setString(2, publicId);
            ps.setLong(3, lot.lotId());
            ps.executeUpdate();
        }
        // secure_url đã chứa /v<version>/ nên trình duyệt nhận ảnh mới ngay sau khi tạo lại
        return new LotLabel(lot.lotId(), lot.lotCode(), lot.sku(), lot.expiryDate(), url, publicId);
    }

    private static Cloudinary requireCloud() {
        Cloudinary cloudinary = cloudinary();
        if (cloudinary == null) {
            throw new IllegalStateException("Chưa cấu hình Cloudinary (biến môi trường CLOUDINARY_URL). "
                    + "Ảnh QR vẫn xem / tải / in trực tiếp được.");
        }
        return cloudinary;
    }

    private static Cloudinary cloudinary() {
        String url = System.getProperty("CLOUDINARY_URL");
        if (url == null || url.isBlank()) url = System.getenv("CLOUDINARY_URL");
        return url == null || url.isBlank() ? null : new Cloudinary(url.strip());
    }

    private static Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được cơ sở dữ liệu", "08001");
        return con;
    }
}
