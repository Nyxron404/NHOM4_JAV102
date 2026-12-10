package controllers.minhpvth08530;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.MultipartConfig;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.Part;
import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.text.Normalizer;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import uri.DBConnect;

/**
 * Quét ảnh hóa đơn nhà cung cấp bằng AI (Ollama) rồi nhập kho.
 *
 *   GET                       -> chuyển sang trang Nhập hàng (pages/longdtta00178/nhap-hang.html)
 *   GET  ?action=lookups      -> NCC (kèm SĐT, địa chỉ), biến thể, ánh xạ tên hàng NCC -> biến thể
 *   POST action=scan  image   -> gửi ảnh cho Ollama, trả nguyên JSON của Ollama (message.content là JSON hóa đơn)
 *   POST action=confirm       -> lưu ảnh + tạo NCC (nếu mới) + phiếu nhập AI + dòng + lô LOTddMM-nnn,
 *                                ghi ánh xạ tên hàng -> biến thể, xác nhận phiếu (cộng tồn)
 *
 * Cấu hình: OLLAMA_URL (bắt buộc), OLLAMA_MODEL (mặc định qwen2.5vl:3b), OLLAMA_KEY (tùy chọn)
 *   - lấy từ -D, biến môi trường, hoặc file src/main/resources/ai.properties.
 * Chức năng AI nhập kho thuộc phần Minh; endpoint được chuyển sang URL của Minh.
 */
@WebServlet("/minhpvth08530/ai-stock-in")
@MultipartConfig(maxFileSize = 10 * 1024 * 1024, maxRequestSize = 12 * 1024 * 1024)
public class AiStockInServlet extends HttpServlet {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Pattern WEIGHT = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(kg|g|gr|gram)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern PHONE = Pattern.compile("^(\\+84|0)[0-9]{9,10}$");

    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    /** Câu lệnh cho AI: đọc hóa đơn theo đúng mẫu Nhà cung cấp / Địa chỉ / SĐT / bảng STT-Tên-ĐVT-SL-Giá-Thành tiền / Tổng */
    static final String PROMPT = """
            You read a photo of a Vietnamese supplier invoice (hóa đơn bán hàng / phiếu xuất kho).
            The photo may be tilted or handwritten. Typical layout:
              Header: supplier (shop) name, address, phone (Sđt / Điện thoại)
              Khách hàng / Địa chỉ / Số điện thoại: the BUYER (ignore, this is us)
              Nhân viên bán hàng: <seller name>(<seller phone>)
              Table columns: STT | Tên hàng | ĐVT | SL | Đơn giá | Chiết khấu | Thành tiền
              Cộng / Tổng: <total>
              Viết bằng chữ: <total in words>
              Ngày ... tháng ... năm ...: <invoice date>
            Return ONLY one JSON object, no markdown, with exactly these keys:
            {"supplierName":"","supplierAddress":"","supplierPhone":"","invoiceNo":"",
             "sellerName":"","sellerPhone":"",
             "items":[{"name":"","unit":"","quantity":1,"unitPrice":0,"discount":0,"lineTotal":0}],
             "total":0,"totalInWords":"","invoiceDate":"YYYY-MM-DD"}
            Rules:
            - One item per table row, in the same order as STT. name = column Tên hàng exactly as printed
              (keep things like "400g(20)"), unit = column ĐVT (gói, túi, kg...).
            - quantity, unitPrice, discount, lineTotal, total are plain integers: remove dots, commas and "đ" (34.000 -> 34000).
            - discount is money; if the column shows a percent, convert to money of that row; empty -> 0.
            - supplierPhone, sellerPhone: digits only, keep a leading 0 (e.g. 0912345678).
            - invoiceDate: convert "Ngày 04 tháng 11 năm 2026" to "2026-11-04".
            - invoiceNo: the invoice number (Số / No.) if printed, else "".
            - Copy Vietnamese text exactly, with diacritics.
            - If a value is not visible use "" for text and 0 for numbers (quantity at least 1).
            """;

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        if ("lookups".equals(req.getParameter("action"))) {
            resp.setContentType("application/json; charset=UTF-8");
            try {
                resp.getWriter().write(lookups());
            } catch (SQLException e) {
                resp.setStatus(500);
                resp.getWriter().write("{\"error\":" + json(e.getMessage()) + "}");
            }
            return;
        }
        // [Nhập hàng theo hóa đơn - longdtta00178, 10/12] trang nhập gộp (tay + AI) ở pages/longdtta00178/nhap-hang.html;
        // servlet này chỉ còn dùng để đọc ảnh (action=scan)
        resp.sendRedirect(req.getContextPath() + "/pages/longdtta00178/nhap-hang.html#nhap");
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setContentType("application/json; charset=UTF-8");
        String action = req.getParameter("action");
        if ("confirm".equals(action)) {
            handleConfirm(req, resp);
        } else if ("scan".equals(action)) {
            handleScan(req, resp);
        } else {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":\"Thao tác AI không hợp lệ\"}");
        }
    }

    // ------------------------------------------------------------------ Quét ảnh

    private void handleScan(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        String ollamaUrl = config("OLLAMA_URL");
        if (ollamaUrl == null) {
            resp.setStatus(HttpServletResponse.SC_SERVICE_UNAVAILABLE);
            resp.getWriter().write("{\"error\":\"Chưa cấu hình OLLAMA_URL. Bạn có thể nhập tay vào form.\"}");
            return;
        }
        Part image = req.getPart("image");
        if (image == null || image.getSize() == 0) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":\"Vui lòng chọn hoặc chụp ảnh hóa đơn\"}");
            return;
        }
        if (InvoiceImageStorage.extension(image.getContentType()) == null) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":\"Chỉ nhận ảnh JPG, PNG hoặc WEBP\"}");
            return;
        }
        String base64;
        try (InputStream in = image.getInputStream()) {
            base64 = Base64.getEncoder().encodeToString(in.readAllBytes());
        }
        try {
            resp.getWriter().write(callOllama(ollamaUrl, base64));
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            log("AiStockIn: gọi Ollama lỗi: " + e);
            resp.setStatus(HttpServletResponse.SC_BAD_GATEWAY);
            resp.getWriter().write("{\"error\":\"Mất kết nối với AI. Bạn có thể nhập tay.\",\"detail\":"
                    + json(e.getMessage()) + "}");
        }
    }

    private String callOllama(String baseUrl, String base64Image) throws IOException, InterruptedException {
        String base = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        String model = config("OLLAMA_MODEL");
        if (model == null) model = "qwen2.5vl:3b";
        String key = config("OLLAMA_KEY");

        String body = "{"
                + "\"model\":" + json(model) + ","
                + "\"stream\":false,"
                + "\"format\":\"json\","
                + "\"keep_alive\":-1,"
                + "\"options\":{\"temperature\":0},"
                + "\"messages\":[{\"role\":\"user\",\"content\":" + json(PROMPT) + ","
                + "\"images\":[" + json(base64Image) + "]}]}";

        HttpRequest.Builder b = HttpRequest.newBuilder()
                .uri(URI.create(base + "/api/chat"))
                .timeout(Duration.ofSeconds(180))
                .header("Content-Type", "application/json");
        if (key != null) b.header("X-Api-Key", key);

        HttpResponse<String> response = CLIENT.send(
                b.POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new IOException("HTTP " + response.statusCode());
        }
        return response.body();
    }

    // ------------------------------------------------------------------ Xác nhận nhập kho

    /** Một dòng hàng gửi lên từ form */
    private record Row(String name, String unit, int variantId, int quantity, long unitPrice,
                       Date roastDate, Date expiryDate) {}

    private void handleConfirm(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        HttpSession session = req.getSession(false);
        Object uid = session == null ? null : session.getAttribute("userId");
        if (!(uid instanceof Integer userId)) {
            resp.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            resp.getWriter().write("{\"error\":\"Phiên đăng nhập đã hết, vui lòng đăng nhập lại\"}");
            return;
        }

        List<Row> rows;
        Date invoiceDate;
        try {
            rows = readRows(req);
            invoiceDate = Date.valueOf(required(req.getParameter("invoiceDate"), "Ngày hóa đơn"));
        } catch (IllegalArgumentException e) {
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":" + json(e.getMessage()) + "}");
            return;
        }

        // Lưu ảnh trước (ngoài transaction); lỗi DB thì xóa lại ảnh
        InvoiceImageStorage storage = new InvoiceImageStorage(getServletContext());
        InvoiceImageStorage.Stored stored = null;
        Part image = req.getPart("image");
        if (image != null && image.getSize() > 0) {
            String ext = InvoiceImageStorage.extension(image.getContentType());
            if (ext == null || image.getSize() > InvoiceImageStorage.MAX_BYTES) {
                resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
                resp.getWriter().write("{\"error\":\"Ảnh hóa đơn phải là JPG/PNG/WEBP, tối đa 10MB\"}");
                return;
            }
            try (InputStream in = image.getInputStream()) {
                stored = storage.save(in.readAllBytes(), ext, req.getContextPath());
            }
        }

        long invoiceId;
        List<String> lotCodes = new ArrayList<>();
        try (Connection conn = DBConnect.getConnection()) {
            conn.setAutoCommit(false);
            try {
                int supplierId = resolveSupplier(conn, req);
                for (Row row : rows) {
                    if (!exists(conn, "SELECT 1 FROM product_variants WHERE variant_id = ? AND status <> 'INACTIVE'",
                            row.variantId())) {
                        throw new IllegalArgumentException("Biến thể ở dòng hàng không tồn tại hoặc đã ngừng kinh doanh");
                    }
                }
                String invoiceNo = text(req.getParameter("invoiceNo"));
                if (invoiceNo == null) {
                    invoiceNo = "AI-" + LocalDateTime.now(VN).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
                }
                if (exists(conn, "SELECT 1 FROM purchase_invoices WHERE supplier_id = ? AND lower(invoice_no) = lower(?) "
                        + "AND status <> 'CANCELLED'", supplierId, invoiceNo)) {
                    throw new IllegalArgumentException("Số hóa đơn " + invoiceNo + " của nhà cung cấp này đã được nhập");
                }
                invoiceId = insertInvoice(conn, supplierId, invoiceNo, invoiceDate, userId, stored);

                String day = LocalDate.now(VN).format(DateTimeFormatter.ofPattern("ddMM"));
                lockLotSequence(conn, day);
                int seq = lastLotSeq(conn, day);
                int lineNo = 0;
                for (Row row : rows) {
                    lineNo++;
                    String lotCode = String.format("LOT%s-%03d", day, ++seq);
                    long lineId = insertLine(conn, invoiceId, lineNo, row);
                    insertLot(conn, lineId, lotCode, row, userId);
                    saveMapping(conn, supplierId, row);
                    lotCodes.add(lotCode);
                }
                confirm(conn, invoiceId, userId);
                conn.commit();
            } catch (Exception e) {
                conn.rollback();
                throw e;
            }
        } catch (IllegalArgumentException e) {
            if (stored != null) storage.delete(stored.publicId());
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":" + json(e.getMessage()) + "}");
            return;
        } catch (Exception e) {
            if (stored != null) storage.delete(stored.publicId());
            log("AiStockIn: lưu phiếu nhập lỗi", e);
            resp.setStatus(HttpServletResponse.SC_BAD_REQUEST);
            resp.getWriter().write("{\"error\":" + json("Không lưu được phiếu nhập: " + e.getMessage()) + "}");
            return;
        }

        // Tạo QR cho các lô mới (giống luồng xác nhận phiếu nhập thường)
        service.LotQrService.afterPurchaseConfirmed(invoiceId, req);

        resp.getWriter().write("{\"success\":true,\"invoiceId\":" + invoiceId
                + ",\"message\":" + json("Đã nhập kho " + rows.size() + " lô: " + String.join(", ", lotCodes))
                + ",\"lotCodes\":[" + String.join(",", lotCodes.stream().map(AiStockInServlet::json).toList()) + "]}");
    }

    private List<Row> readRows(HttpServletRequest req) {
        String[] names = req.getParameterValues("itemName");
        if (names == null || names.length == 0) throw new IllegalArgumentException("Chưa có dòng hàng nào");
        String[] units = req.getParameterValues("unit");
        String[] variants = req.getParameterValues("variantId");
        String[] qtys = req.getParameterValues("quantity");
        String[] prices = req.getParameterValues("unitPrice");
        String[] roasts = req.getParameterValues("roastDate");
        String[] expiries = req.getParameterValues("expiryDate");
        List<Row> rows = new ArrayList<>();
        for (int i = 0; i < names.length; i++) {
            int n = i + 1;
            String name = required(names[i], "Tên hàng dòng " + n);
            String variant = at(variants, i);
            if (variant == null) throw new IllegalArgumentException("Dòng " + n + " (" + name + ") chưa chọn biến thể");
            int qty = parseInt(at(qtys, i), "Số lượng dòng " + n);
            if (qty <= 0) throw new IllegalArgumentException("Số lượng dòng " + n + " phải lớn hơn 0");
            long price = parseLong(at(prices, i), "Giá dòng " + n);
            if (price < 0) throw new IllegalArgumentException("Giá dòng " + n + " không được âm");
            String roast = at(roasts, i);
            Date expiry = Date.valueOf(required(at(expiries, i), "Hạn dùng dòng " + n));
            Date roastDate = roast == null ? null : Date.valueOf(roast);
            if (roastDate != null && roastDate.after(expiry)) {
                throw new IllegalArgumentException("Dòng " + n + ": ngày rang sau hạn dùng");
            }
            rows.add(new Row(nfc(name), nfc(at(units, i)), parseInt(variant, "Biến thể dòng " + n),
                    qty, price, roastDate, expiry));
        }
        return rows;
    }

    /** supplierId có sẵn, hoặc "NEW" -> tìm theo SĐT / tên, không có thì tạo NCC mới */
    private int resolveSupplier(Connection conn, HttpServletRequest req) throws SQLException {
        String idParam = text(req.getParameter("supplierId"));
        if (idParam != null && !"NEW".equals(idParam)) {
            int supplierId = parseInt(idParam, "Nhà cung cấp");
            if (!exists(conn, "SELECT 1 FROM suppliers WHERE supplier_id = ? AND status = 'ACTIVE'", supplierId)) {
                throw new IllegalArgumentException("Nhà cung cấp không tồn tại hoặc đã ngừng hợp tác");
            }
            return supplierId;
        }
        String name = nfc(required(req.getParameter("supplierName"), "Tên nhà cung cấp"));
        String address = nfc(req.getParameter("supplierAddress"));
        String phone = normalizePhone(req.getParameter("supplierPhone"));

        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT supplier_id FROM suppliers WHERE (? IS NOT NULL AND phone = ?) OR lower(supplier_name) = lower(?) "
                        + "ORDER BY (phone = ?) DESC NULLS LAST LIMIT 1")) {
            ps.setString(1, phone);
            ps.setString(2, phone);
            ps.setString(3, name);
            ps.setString(4, phone);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getInt(1);
            }
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO suppliers (supplier_code, supplier_name, address, phone, status) "
                        + "VALUES (?, ?, ?, ?, 'ACTIVE') RETURNING supplier_id")) {
            ps.setString(1, "NCC-AI-" + LocalDateTime.now(VN).format(DateTimeFormatter.ofPattern("yyMMddHHmmss")));
            ps.setString(2, name);
            ps.setString(3, address);
            ps.setString(4, phone);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private long insertInvoice(Connection conn, int supplierId, String invoiceNo, Date invoiceDate, int userId,
                               InvoiceImageStorage.Stored image) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO purchase_invoices (supplier_id, invoice_no, invoice_date, input_method, status, created_by,
                                               invoice_image_url, invoice_image_public_id)
                VALUES (?, ?, ?, 'AI', 'DRAFT', ?, ?, ?) RETURNING purchase_invoice_id
                """)) {
            ps.setInt(1, supplierId);
            ps.setString(2, invoiceNo);
            ps.setDate(3, invoiceDate);
            ps.setInt(4, userId);
            ps.setString(5, image == null ? null : image.url());
            ps.setString(6, image == null ? null : image.publicId());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Khóa theo ngày để 2 người nhập cùng lúc không trùng số thứ tự lô */
    private void lockLotSequence(Connection conn, String day) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT pg_advisory_xact_lock(hashtext(?))")) {
            ps.setString(1, "lot-seq-" + day);
            ps.execute();
        }
    }

    /** Số thứ tự lô lớn nhất đã có trong ngày (LOTddMM-nnn) */
    private int lastLotSeq(Connection conn, String day) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COALESCE(MAX(substring(lot_code FROM '^LOT[0-9]{4}-([0-9]+)$')::int), 0) "
                        + "FROM lots WHERE lot_code LIKE ?")) {
            ps.setString(1, "LOT" + day + "-%");
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private long insertLine(Connection conn, long invoiceId, int lineNo, Row row) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO purchase_invoice_lines (purchase_invoice_id, line_no, variant_id, supplier_item_code,
                                                    supplier_item_name, quantity, unit_cost)
                VALUES (?, ?, ?, ?, ?, ?, ?) RETURNING purchase_line_id
                """)) {
            ps.setLong(1, invoiceId);
            ps.setInt(2, lineNo);
            ps.setInt(3, row.variantId());
            ps.setString(4, itemCode(row.name()));
            ps.setString(5, row.name());
            ps.setInt(6, row.quantity());
            ps.setLong(7, row.unitPrice());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** Lô mới: khối lượng tách từ tên/ĐVT, giá bán kế thừa lô gần nhất cùng biến thể (giống nhập kho thường) */
    private void insertLot(Connection conn, long lineId, String lotCode, Row row, int userId) throws SQLException {
        Integer weight = parseWeight(row.name() + " " + (row.unit() == null ? "" : row.unit()));
        try (PreparedStatement ps = conn.prepareStatement("""
                INSERT INTO lots (purchase_line_id, lot_code, roast_date, expiry_date, weight_g, sale_price)
                VALUES (?, ?, ?, ?, ?, (
                    SELECT lo.sale_price FROM lots lo
                    JOIN purchase_invoice_lines pl ON pl.purchase_line_id = lo.purchase_line_id
                    WHERE pl.variant_id = ? AND lo.sale_price IS NOT NULL
                      AND lo.weight_g IS NOT DISTINCT FROM ?
                    ORDER BY lo.lot_id DESC LIMIT 1))
                RETURNING lot_id, sale_price
                """)) {
            ps.setLong(1, lineId);
            ps.setString(2, lotCode);
            if (row.roastDate() != null) ps.setDate(3, row.roastDate()); else ps.setNull(3, Types.DATE);
            ps.setDate(4, row.expiryDate());
            if (weight != null) ps.setInt(5, weight); else ps.setNull(5, Types.INTEGER);
            ps.setInt(6, row.variantId());
            if (weight != null) ps.setInt(7, weight); else ps.setNull(7, Types.INTEGER);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                BigDecimal price = rs.getBigDecimal("sale_price");
                if (price != null) {
                    try (PreparedStatement ph = conn.prepareStatement(
                            "INSERT INTO lot_price_histories (lot_id, sale_price, changed_by, note) "
                                    + "VALUES (?, ?, ?, 'Giá kế thừa từ lô gần nhất khi nhập kho')")) {
                        ph.setLong(1, rs.getLong("lot_id"));
                        ph.setBigDecimal(2, price);
                        ph.setInt(3, userId);
                        ph.executeUpdate();
                    }
                }
            }
        }
    }

    /** Nhớ tên hàng NCC -> biến thể để lần quét sau tự khớp */
    private void saveMapping(Connection conn, int supplierId, Row row) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO supplier_item_mappings (supplier_id, supplier_item_code, variant_id) VALUES (?, ?, ?) "
                        + "ON CONFLICT (supplier_id, supplier_item_code) DO UPDATE SET variant_id = EXCLUDED.variant_id")) {
            ps.setInt(1, supplierId);
            ps.setString(2, itemCode(row.name()));
            ps.setInt(3, row.variantId());
            ps.executeUpdate();
        }
    }

    /** Xác nhận phiếu: cộng tồn từng lô (giống PurchaseInvoiceController.confirmInvoice) */
    private void confirm(Connection conn, long invoiceId, int userId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE purchase_invoices SET status = 'CONFIRMED', confirmed_at = now() "
                        + "WHERE purchase_invoice_id = ? AND status = 'DRAFT'")) {
            ps.setLong(1, invoiceId);
            ps.executeUpdate();
        }
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO stock_movements (lot_id, movement_type, quantity_change, performed_by) "
                        + "SELECT l.lot_id, 'IMPORT', pil.quantity, ? FROM purchase_invoice_lines pil "
                        + "JOIN lots l ON l.purchase_line_id = pil.purchase_line_id WHERE pil.purchase_invoice_id = ?")) {
            ps.setInt(1, userId);
            ps.setLong(2, invoiceId);
            ps.executeUpdate();
        }
    }

    // ------------------------------------------------------------------ Danh mục cho form

    private String lookups() throws SQLException {
        StringBuilder sb = new StringBuilder("{");
        try (Connection conn = DBConnect.getConnection(); Statement st = conn.createStatement()) {
            sb.append("\"suppliers\":[");
            try (ResultSet rs = st.executeQuery("SELECT supplier_id, supplier_code, supplier_name, phone, address "
                    + "FROM suppliers WHERE status = 'ACTIVE' ORDER BY supplier_name")) {
                boolean first = true;
                while (rs.next()) {
                    if (!first) sb.append(',');
                    first = false;
                    sb.append("{\"id\":").append(rs.getInt(1))
                      .append(",\"code\":").append(json(rs.getString(2)))
                      .append(",\"name\":").append(json(rs.getString(3)))
                      .append(",\"phone\":").append(json(rs.getString(4)))
                      .append(",\"address\":").append(json(rs.getString(5))).append('}');
                }
            }
            sb.append("],\"variants\":[");
            try (ResultSet rs = st.executeQuery("SELECT variant_id, variant_code, variant_name, status "
                    + "FROM product_variants WHERE status <> 'INACTIVE' ORDER BY variant_name")) {
                boolean first = true;
                while (rs.next()) {
                    if (!first) sb.append(',');
                    first = false;
                    sb.append("{\"id\":").append(rs.getInt(1))
                      .append(",\"code\":").append(json(rs.getString(2)))
                      .append(",\"name\":").append(json(rs.getString(3)))
                      .append(",\"status\":").append(json(rs.getString(4))).append('}');
                }
            }
            sb.append("],\"mappings\":[");
            try (ResultSet rs = st.executeQuery("SELECT supplier_id, supplier_item_code, variant_id FROM supplier_item_mappings")) {
                boolean first = true;
                while (rs.next()) {
                    if (!first) sb.append(',');
                    first = false;
                    sb.append("{\"supplierId\":").append(rs.getInt(1))
                      .append(",\"itemCode\":").append(json(rs.getString(2)))
                      .append(",\"variantId\":").append(rs.getInt(3)).append('}');
                }
            }
            sb.append("]");
        }
        return sb.append('}').toString();
    }

    // ------------------------------------------------------------------ Tiện ích

    /** Mã hàng NCC dùng cho ánh xạ = tên hàng (tối đa 50 ký tự) */
    static String itemCode(String name) {
        String n = name.strip().replaceAll("\\s+", " ");
        return n.length() > 50 ? n.substring(0, 50) : n;
    }

    /** "Robusta Cầu Đất 500g" -> 500; "gói 1kg" -> 1000; không có -> null */
    static Integer parseWeight(String text) {
        Matcher m = WEIGHT.matcher(text == null ? "" : text);
        if (!m.find()) return null;
        double v = Double.parseDouble(m.group(1).replace(',', '.'));
        if (m.group(2).equalsIgnoreCase("kg")) v *= 1000;
        int g = (int) Math.round(v);
        return g > 0 ? g : null;
    }

    static String normalizePhone(String raw) {
        if (raw == null) return null;
        String p = raw.replaceAll("[^0-9+]", "");
        if (p.startsWith("84") && p.length() >= 11) p = "0" + p.substring(2);
        return PHONE.matcher(p).matches() ? p : null;
    }

    private static boolean exists(Connection conn, String sql, int id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static boolean exists(Connection conn, String sql, int a, String b) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, a);
            ps.setString(2, b);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    /** Thứ tự: -Dname -> biến môi trường -> file resources/ai.properties (dự phòng khi Tomcat chưa nhận biến môi trường) */
    private static String config(String name) {
        String v = System.getProperty(name);
        if (v == null || v.isBlank()) v = System.getenv(name);
        if (v == null || v.isBlank()) v = FILE_CONFIG.getProperty(name);
        return (v == null || v.isBlank()) ? null : v.trim();
    }

    private static final java.util.Properties FILE_CONFIG = new java.util.Properties();
    static {
        try (InputStream in = AiStockInServlet.class.getClassLoader().getResourceAsStream("ai.properties")) {
            if (in != null) FILE_CONFIG.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException ignored) {
            // không có file -> chỉ dùng biến môi trường
        }
    }

    private static String at(String[] a, int i) {
        return a != null && i < a.length ? text(a[i]) : null;
    }

    private static String text(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String required(String s, String label) {
        String t = text(s);
        if (t == null) throw new IllegalArgumentException("Thiếu " + label);
        return t;
    }

    private static String nfc(String s) {
        String t = text(s);
        return t == null ? null : Normalizer.normalize(t, Normalizer.Form.NFC);
    }

    private static int parseInt(String s, String label) {
        try {
            return Integer.parseInt(required(s, label).replaceAll("[.,\\s]", ""));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " không hợp lệ");
        }
    }

    private static long parseLong(String s, String label) {
        try {
            return Long.parseLong(required(s, label).replaceAll("[.,\\s]", ""));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(label + " không hợp lệ");
        }
    }

    static String json(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        return sb.append('"').toString();
    }
}