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

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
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
 * - 08/12: QR có CHỮ KÝ: URL thêm &amp;s=&lt;HMAC-SHA256(LOT_QR_SECRET, mã lô), 10 ký tự base32&gt;.
 *   Bán hàng / đổi trả chỉ coi là "đã quét" khi chữ ký đúng ({@link #verifiedCode(String)}); QR không có chữ ký
 *   hoặc sai chữ ký bị từ chối. LOT_QR_SECRET đặt trong biến môi trường, mọi máy và Render dùng CÙNG giá trị.
 *   Chữ ký chặn QR tự in với mã bịa, KHÔNG chặn chụp lại / bóc tem thật dán sang túi khác.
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
    private static final Pattern SIG_PARAM = Pattern.compile("[?&]s=([^&#]+)");
    private static final char[] BASE32 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567".toCharArray();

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

    /** Nội dung mã QR của lô: {APP_BASE_URL}/lo.html?code=<lot_code>&s=<chữ ký>. */
    public static String qrContent(String lotCode) {
        String sig = sign(lotCode);
        return baseUrl() + "/lo.html?code=" + URLEncoder.encode(lotCode, StandardCharsets.UTF_8)
                + (sig == null ? "" : "&s=" + sig);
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

    // ================================================================== Chữ ký QR

    /** Khóa ký QR (System property / biến môi trường LOT_QR_SECRET); null = chưa cấu hình. */
    private static String secret() {
        String s = System.getProperty("LOT_QR_SECRET");
        if (s == null || s.isBlank()) s = System.getenv("LOT_QR_SECRET");
        return s == null || s.isBlank() ? null : s.strip();
    }

    /** true = đã cấu hình LOT_QR_SECRET */
    public static boolean signingConfigured() {
        return secret() != null;
    }

    /** Chữ ký của mã lô: 6 byte đầu HMAC-SHA256 -> 10 ký tự base32. null nếu chưa cấu hình khóa. */
    public static String sign(String lotCode) {
        String key = secret();
        if (key == null || lotCode == null) return null;
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] h = mac.doFinal(lotCode.getBytes(StandardCharsets.UTF_8));
            long bits = 0;
            for (int i = 0; i < 6; i++) bits = (bits << 8) | (h[i] & 0xFF);
            char[] out = new char[10];
            for (int i = 9; i >= 0; i--) { out[i] = BASE32[(int) (bits & 31)]; bits >>>= 5; }
            return new String(out);
        } catch (java.security.GeneralSecurityException e) {
            throw new IllegalStateException("Không tạo được chữ ký QR", e);
        }
    }

    /** true = chuỗi quét được là link QR lô có chữ ký đúng (so sánh thời gian hằng) */
    public static boolean isSigned(String scanned) {
        if (scanned == null) return false;
        String code = extractLotCode(scanned);
        Matcher m = SIG_PARAM.matcher(scanned.strip());
        if (code == null || !m.find() || !CODE_PARAM.matcher(scanned).find()) return false;
        String expect = sign(code);
        return expect != null && java.security.MessageDigest.isEqual(
                expect.getBytes(StandardCharsets.UTF_8), m.group(1).strip().getBytes(StandardCharsets.UTF_8));
    }

    /** true = chuỗi là link QR (có tham số code=), dù đúng hay sai chữ ký */
    public static boolean isQrLink(String scanned) {
        return scanned != null && CODE_PARAM.matcher(scanned).find();
    }

    /**
     * Mã lô từ QR ĐÃ KÝ của cửa hàng; QR thiếu / sai chữ ký thì báo lỗi (IllegalArgumentException).
     * Dùng cho bán hàng (quét = được bán vượt tồn) và đổi / trả (quét = đã xác minh túi).
     */
    public static String verifiedCode(String scanned) {
        if (!signingConfigured()) {
            throw new IllegalArgumentException("Chưa cấu hình LOT_QR_SECRET trên server: chưa kiểm được chữ ký QR lô");
        }
        String code = extractLotCode(scanned);
        if (code == null) throw new IllegalArgumentException("Không đọc được mã QR");
        if (!isQrLink(scanned)) throw new IllegalArgumentException("Đây không phải tem QR lô của cửa hàng");
        if (!isSigned(scanned)) {
            throw new IllegalArgumentException("QR lô " + code + " không phải của cửa hàng (thiếu hoặc sai chữ ký). In lại tem QR");
        }
        return code;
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
                   COALESCE(v.variant_name || COALESCE(' · ' || g.grind_name, '')
                            || COALESCE(' · ' || COALESCE(lo.weight_g, v.weight_g) || 'g', ''),
                            pil.supplier_item_name) AS sku
            FROM lots lo
            JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id
            -- [Minh 10/12] dòng 2 thêm độ xay (tên biến thể giống nhau giữa các độ xay), khối lượng lấy theo lô
            LEFT JOIN grind_sizes g ON g.grind_size_id = (SELECT grind_size_id FROM product_variants WHERE variant_id = pil.variant_id)
            -- [3 lớp] bảng packages đã bỏ: dòng chữ thứ 2 trên tem = tên biến thể + khối lượng (thay SKU)
            -- [Nhập hàng theo hóa đơn - longdtta00178] lô chưa gán biến thể vẫn có tem: in tên hàng trên hóa đơn
            LEFT JOIN product_variants v ON v.variant_id = pil.variant_id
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

    /** [Minh 10/12] Lô đủ điều kiện bán = đã gán biến thể, có HSD và giá bán. Chỉ lô này mới tạo QR / in tem. */
    // 12/12: thêm ngày rang (thiếu ngày rang = chờ bổ sung, chưa in tem)
    private static final String READY_SQL = "pil.variant_id IS NOT NULL AND lo.expiry_date IS NOT NULL AND lo.sale_price IS NOT NULL"
            + " AND lo.roast_date IS NOT NULL AND lo.qc_status = 'PASSED'";

    /** Trong các lô truyền vào, lô nào đã đủ điều kiện bán (giữ thứ tự lot_id). */
    public static List<Long> readyLotIds(List<Long> lotIds) throws SQLException {
        List<Long> ids = new ArrayList<>();
        if (lotIds == null || lotIds.isEmpty()) return ids;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("SELECT lo.lot_id FROM lots lo "
                     + "JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id "
                     + "WHERE lo.lot_id = ANY (CAST(? AS BIGINT[])) AND " + READY_SQL + " ORDER BY lo.lot_id")) {
            ps.setArray(1, con.createArrayOf("bigint", lotIds.toArray(new Long[0])));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    /** Lô đủ điều kiện bán của 1 phiếu nhập (sau khi lưu phiếu: hiện nút In tem). */
    public static List<Long> readyLotIdsOfInvoice(long purchaseInvoiceId) throws SQLException {
        List<Long> ids = new ArrayList<>();
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement("SELECT lo.lot_id FROM lots lo "
                     + "JOIN purchase_invoice_lines pil ON pil.purchase_line_id = lo.purchase_line_id "
                     + "WHERE pil.purchase_invoice_id = ? AND " + READY_SQL + " ORDER BY lo.lot_id")) {
            ps.setLong(1, purchaseInvoiceId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) ids.add(rs.getLong(1));
            }
        }
        return ids;
    }

    /** Tồn hiện tại của từng lô (số tem cần in = số túi). */
    public static Map<Long, Integer> stockOf(List<Long> lotIds) throws SQLException {
        Map<Long, Integer> stock = new java.util.HashMap<>();
        if (lotIds == null || lotIds.isEmpty()) return stock;
        try (Connection con = connect();
             PreparedStatement ps = con.prepareStatement(
                     "SELECT lot_id, quantity_on_hand FROM v_lot_stock WHERE lot_id = ANY (CAST(? AS BIGINT[]))")) {
            ps.setArray(1, con.createArrayOf("bigint", lotIds.toArray(new Long[0])));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) stock.put(rs.getLong(1), rs.getInt(2));
            }
        }
        return stock;
    }

    /**
     * Sau khi Bổ sung lô: tạo (hoặc vẽ lại vì tên / HSD trên tem đổi) QR cho các lô vừa đủ điều kiện bán.
     * Lỗi mạng / Cloudinary chỉ ghi log. @return danh sách lô đủ điều kiện bán
     */
    public static List<Long> refreshLots(List<Long> lotIds) {
        try {
            List<Long> ready = readyLotIds(lotIds);
            if (cloudinary() != null) {
                for (LotLabel lot : findByIds(ready)) upload(lot);
            }
            return ready;
        } catch (Exception e) {
            System.err.println("[LotQrService] Không tạo được QR sau khi bổ sung lô: " + e.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * Tạo + upload QR cho các lô CHƯA có qr_url. purchaseInvoiceId = null -> mọi lô.
     * [Minh 10/12] Chỉ lô đủ điều kiện bán (có biến thể, HSD, giá bán); lô chờ bổ sung tạo QR khi bổ sung xong.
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
                       AND pil.variant_id IS NOT NULL AND lo.expiry_date IS NOT NULL AND lo.sale_price IS NOT NULL
                       AND lo.roast_date IS NOT NULL
                       AND lo.qc_status = 'PASSED'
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
        // [Minh 10/12] đọc CLOUDINARY_URL chung với ảnh hóa đơn (bỏ tiền tố "CLOUDINARY_URL=", dấu nháy)
        String url = controllers.minhpvth08530.InvoiceImageStorage.cloudinaryUrl();
        return url == null ? null : new Cloudinary(url);
    }

    private static Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được cơ sở dữ liệu", "08001");
        return con;
    }
}
