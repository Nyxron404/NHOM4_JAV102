package controllers.quangndth08631;

import jakarta.servlet.ServletException;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.math.BigDecimal;
import java.sql.*;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.Set;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import controllers.minhpvth08530.AuthSession;
import uri.DBConnect;

/**
 * API trang Thống kê &amp; báo cáo (quyền REPORT_VIEW, xem AuthFilter).
 * Mọi báo cáo nhận ?from=yyyy-MM-dd&amp;to=yyyy-MM-dd (mặc định: đầu tháng này đến hôm nay, giờ Việt Nam).
 *
 * Cách tính (dùng chung cho mọi bảng nên các con số khớp nhau):
 * - Doanh thu bán = Σ (số lượng × đơn giá − phần giảm voucher của dòng) của hóa đơn PAID, theo ngày tạo hóa đơn.
 * - Hàng trả = giá trị túi khách trả (đơn giá − phần giảm voucher của túi) của phiếu đổi/trả đã duyệt, theo ngày duyệt.
 * - Doanh thu thuần = doanh thu bán − hàng trả.
 * - Giá vốn = Σ số túi × giá nhập sau chiết khấu (net_unit_cost) của đúng lô đã xuất; túi khách trả được cộng lại.
 * - Lợi nhuận gộp = doanh thu thuần − giá vốn − lỗ xuất hủy.
 * Chỉ đọc dữ liệu, không ghi gì vào DB.
 *
 * Quyền (AuthFilter cho vào khi có REPORT_VIEW hoặc SALES_POS):
 * - Có REPORT_VIEW (chủ): xem mọi báo cáo, mọi khoảng ngày.
 * - Chỉ có SALES_POS (nhân viên quầy, trang Tổng quan): chỉ ngày hôm nay, chỉ phần doanh thu bán hàng;
 *   bỏ giá vốn, tiền lãi, nhập hàng, kho, khách hàng.
 */
@WebServlet(name = "ReportController", urlPatterns = {"/api/reports/*"})
public class ReportController extends HttpServlet {

    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Báo cáo nhân viên quầy được xem (luôn là hôm nay). */
    private static final Set<String> STAFF_PATHS = Set.of(
            "/summary", "/sales-by-time", "/payment-methods", "/top-products", "/returns");
    /** Trường số liệu nhân viên quầy không được thấy. */
    private static final Set<String> STAFF_HIDDEN = Set.of(
            "cogs", "grossProfit", "margin", "profit", "disposalLoss", "purchases");

    /** Ngày giờ Việt Nam của một cột timestamptz. */
    private static String d(String col) {
        return "(" + col + " AT TIME ZONE 'Asia/Ho_Chi_Minh')::date";
    }

    /**
     * Bảng tạm "lines": mỗi dòng hàng đã bán (số dương) và mỗi túi khách trả (số âm) trong kỳ.
     * Cần 4 tham số: from, to (bán) rồi from, to (trả).
     */
    private static final String LINES = """
            lines AS (
                SELECT si.sales_invoice_id, si.customer_id, si.created_at AS at, sil.variant_id,
                       sil.quantity::numeric AS qty,
                       sil.quantity * sil.unit_price - COALESCE(va.amount, 0) AS revenue,
                       COALESCE(ac.cost, 0) AS cost,
                       0 AS is_return
                FROM sales_invoice_lines sil
                JOIN sales_invoices si ON si.sales_invoice_id = sil.sales_invoice_id
                LEFT JOIN (SELECT va.sales_line_id, SUM(va.amount) AS amount
                           FROM voucher_line_allocations va
                           JOIN voucher_redemptions vr ON vr.redemption_id = va.redemption_id
                                AND vr.status IN ('APPLIED', 'RETURNED')
                           GROUP BY va.sales_line_id) va ON va.sales_line_id = sil.sales_line_id
                LEFT JOIN (SELECT a.sales_line_id, SUM(a.quantity * pil.net_unit_cost) AS cost
                           FROM sales_line_allocations a
                           JOIN lots l ON l.lot_id = a.lot_id
                           JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                           GROUP BY a.sales_line_id) ac ON ac.sales_line_id = sil.sales_line_id
                WHERE si.status = 'PAID' AND %s BETWEEN ? AND ?
                UNION ALL
                SELECT si.sales_invoice_id, si.customer_id, COALESCE(r.reviewed_at, r.created_at), sil.variant_id,
                       -rl.quantity::numeric,
                       -(rl.quantity * sil.unit_price - COALESCE(rl.discount_share, 0)),
                       -(rl.quantity * pil.net_unit_cost),
                       1
                FROM sales_return_lines rl
                JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                JOIN sales_invoice_lines sil ON sil.sales_line_id = a.sales_line_id
                JOIN sales_invoices si ON si.sales_invoice_id = sil.sales_invoice_id
                JOIN lots l ON l.lot_id = a.lot_id
                JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                WHERE %s BETWEEN ? AND ?
            )""".formatted(d("si.created_at"), d("COALESCE(r.reviewed_at, r.created_at)"));

    /** Cách nhóm sản phẩm cho tab Sản phẩm: bảng nối + cột tên. */
    private static final Map<String, String[]> DIMENSIONS = Map.of(
            "region", new String[]{"LEFT JOIN growing_regions x ON x.region_id = pv.region_id", "x.region_name"},
            "variety", new String[]{"LEFT JOIN coffee_varieties x ON x.variety_id = pv.variety_id", "x.variety_name"},
            "process", new String[]{"LEFT JOIN processing_methods x ON x.process_id = pv.process_id", "x.process_name"},
            "roast", new String[]{"LEFT JOIN roast_levels x ON x.roast_level_id = pv.roast_level_id", "x.roast_name"},
            // 12/12 tách nguyên hạt / xay sẵn, và theo cỡ xay
            "form", new String[]{"LEFT JOIN grind_sizes x ON x.grind_size_id = pv.grind_size_id",
                    "CASE WHEN x.grind_size_id IS NULL THEN NULL WHEN x.is_whole_bean THEN 'Nguyên hạt' ELSE 'Xay sẵn' END"},
            "grind", new String[]{"LEFT JOIN grind_sizes x ON x.grind_size_id = pv.grind_size_id", "x.grind_name"});

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException, IOException {
        resp.setContentType("application/json;charset=UTF-8");
        String path = req.getPathInfo() == null ? "" : req.getPathInfo();
        String json;
        try {
            LocalDate today = LocalDate.now(VN);
            boolean full = AuthSession.can(AuthSession.current(req), "REPORT_VIEW");
            if (!full && !STAFF_PATHS.contains(path)) {
                resp.setStatus(403);
                resp.getWriter().print("{\"error\":\"Chỉ chủ cửa hàng xem được báo cáo này\"}");
                return;
            }
            LocalDate from = full ? parseDate(req.getParameter("from"), today.withDayOfMonth(1)) : today;
            LocalDate to = full ? parseDate(req.getParameter("to"), today) : today;
            if (from.isAfter(to)) {
                resp.setStatus(400);
                resp.getWriter().print("{\"error\":\"Từ ngày phải trước đến ngày\"}");
                return;
            }
            try (Connection c = DBConnect.getConnection()) {
                json = switch (path) {
                    case "/summary" -> full ? summary(c, from, to, today) : staffSummary(c, today);
                    case "/sales-trend" -> salesTrend(c, from, to, req.getParameter("group"));
                    case "/sales-by-time" -> salesByTime(c, from, to, req.getParameter("by"));
                    case "/payment-methods" -> paymentMethods(c, from, to);
                    case "/revenue-book" -> revenueBook(c, from, to);      // 12/12 sổ doanh thu (chỉ chủ)
                    case "/top-products" -> topProducts(c, from, to,
                            full || "qty".equals(req.getParameter("sort")) ? req.getParameter("sort") : "revenue");
                    case "/returns" -> returnsByReason(c, from, to);
                    case "/by-dimension" -> byDimension(c, from, to, req.getParameter("dim"));
                    case "/inventory" -> inventory(c, from, to);
                    case "/near-expiry" -> nearExpiry(c);
                    case "/stock-age" -> stockAge(c);                    // 12/12
                    case "/wrong-grind" -> wrongGrind(c, from, to);      // 12/12
                    case "/disposals" -> disposals(c, from, to);
                    case "/purchases-by-supplier" -> purchasesBySupplier(c, from, to);
                    case "/purchase-invoices" -> purchaseInvoices(c, from, to);
                    case "/customers" -> customers(c, from, to);
                    case "/vouchers" -> vouchers(c, from, to);
                    default -> null;
                };
            }
            if (json == null) {
                resp.setStatus(404);
                json = "{\"error\":\"Báo cáo không tồn tại\"}";
            } else if (!full) {
                json = hideFields(JsonParser.parseString(json)).toString();
            }
        } catch (IllegalArgumentException e) {
            resp.setStatus(400);
            json = "{\"error\":\"" + esc(e.getMessage()) + "\"}";
        } catch (Exception e) {
            resp.setStatus(500);
            json = "{\"error\":\"" + esc(e.getMessage()) + "\"}";
        }
        resp.getWriter().print(json);
    }

    // ------------------------------------------------------------------ TỔNG QUAN

    /** Thẻ số liệu: kỳ đang xem + kỳ liền trước cùng số ngày để so sánh. */
    private String summary(Connection c, LocalDate from, LocalDate to, LocalDate today) throws SQLException {
        long days = ChronoUnit.DAYS.between(from, to) + 1;
        LocalDate prevTo = from.minusDays(1);
        LocalDate prevFrom = prevTo.minusDays(days - 1);

        String snapshot = one(c, """
                SELECT (SELECT COUNT(*) FROM v_lot_stock
                         WHERE quantity_on_hand > 0 AND expiry_date >= CURRENT_DATE
                           AND expiry_date <= CURRENT_DATE + (SELECT setting_value::int FROM system_settings
                                                              WHERE setting_key = 'inventory.near_expiry_days')) AS "nearExpiryLots",
                       (SELECT COUNT(*) FROM v_lot_stock
                         WHERE quantity_on_hand > 0 AND expiry_date < CURRENT_DATE) AS "expiredLots",
                       (SELECT COUNT(*) FROM v_variant_stock vs JOIN product_variants pv ON pv.variant_id = vs.variant_id
                         WHERE vs.is_low_stock AND pv.status = 'ACTIVE') AS "lowStockVariants",   -- 13/12 ngưỡng theo khối lượng
                       (SELECT COALESCE(SUM(quantity_on_hand * unit_cost), 0) FROM v_lot_stock
                         WHERE quantity_on_hand > 0) AS "stockValue"
                """);
        String todayJson = periodTotals(c, today, today);
        return "{\"full\":true,\"from\":\"" + from + "\",\"to\":\"" + to + "\",\"prevFrom\":\"" + prevFrom + "\",\"prevTo\":\"" + prevTo
                + "\",\"current\":" + periodTotals(c, from, to)
                + ",\"previous\":" + periodTotals(c, prevFrom, prevTo)
                + ",\"today\":" + todayJson
                + ",\"stock\":" + snapshot + "}";
    }

    /** Tổng quan của nhân viên quầy: chỉ số bán hàng của hôm nay. */
    private String staffSummary(Connection c, LocalDate today) throws SQLException {
        return "{\"full\":false,\"from\":\"" + today + "\",\"to\":\"" + today
                + "\",\"current\":" + periodTotals(c, today, today) + "}";
    }

    /** Bỏ các trường tiền vốn, tiền lãi khỏi kết quả trả cho nhân viên quầy. */
    private static JsonElement hideFields(JsonElement e) {
        if (e.isJsonArray()) {
            JsonArray out = new JsonArray();
            e.getAsJsonArray().forEach(x -> out.add(hideFields(x)));
            return out;
        }
        if (e.isJsonObject()) {
            JsonObject out = new JsonObject();
            e.getAsJsonObject().entrySet().forEach(en -> {
                if (!STAFF_HIDDEN.contains(en.getKey())) out.add(en.getKey(), hideFields(en.getValue()));
            });
            return out;
        }
        return e;
    }

    private String periodTotals(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return one(c, "WITH " + LINES + """
                , t AS (
                    SELECT COALESCE(SUM(revenue) FILTER (WHERE is_return = 0), 0) AS sales,
                           COALESCE(-SUM(revenue) FILTER (WHERE is_return = 1), 0) AS returns,
                           COALESCE(SUM(revenue), 0) AS net_revenue,
                           COALESCE(SUM(cost), 0) AS cogs,
                           COALESCE(SUM(qty) FILTER (WHERE is_return = 0), 0) AS items,
                           COUNT(DISTINCT sales_invoice_id) FILTER (WHERE is_return = 0) AS invoices
                    FROM lines
                ), x AS (
                    SELECT (SELECT COALESCE(SUM(loss_amount), 0) FROM v_disposal_losses
                             WHERE %s BETWEEN ? AND ?) AS disposal_loss,
                           (SELECT COALESCE(SUM(v.total_amount), 0) FROM purchase_invoices pi
                             JOIN v_purchase_invoice_totals v ON v.purchase_invoice_id = pi.purchase_invoice_id
                             WHERE pi.status = 'CONFIRMED' AND pi.invoice_date BETWEEN ? AND ?) AS purchases,
                           (SELECT COALESCE(SUM(si.discount_amount), 0) FROM sales_invoices si
                             WHERE si.status = 'PAID' AND %s BETWEEN ? AND ?) AS discounts,
                           (SELECT COUNT(*) FROM sales_returns r WHERE r.status = 'APPROVED'
                               AND %s BETWEEN ? AND ?) AS return_count
                )
                SELECT t.sales, t.returns, t.net_revenue AS "netRevenue", t.cogs, t.items, t.invoices,
                       CASE WHEN t.invoices > 0 THEN ROUND(t.sales / t.invoices) ELSE 0 END AS "avgInvoice",
                       x.disposal_loss AS "disposalLoss", x.purchases, x.discounts, x.return_count AS "returnCount",
                       t.net_revenue - t.cogs - x.disposal_loss AS "grossProfit",
                       CASE WHEN t.net_revenue > 0
                            THEN ROUND((t.net_revenue - t.cogs - x.disposal_loss) * 100 / t.net_revenue, 1)
                            ELSE 0 END AS margin
                FROM t CROSS JOIN x
                """.formatted(d("disposed_at"), d("si.created_at"), d("COALESCE(r.reviewed_at, r.created_at)")),
                from, to, from, to, from, to, from, to, from, to, from, to);
    }

    // ------------------------------------------------------------------ BÁN HÀNG

    private String salesTrend(Connection c, LocalDate from, LocalDate to, String group) throws SQLException {
        String grain = switch (group == null ? "day" : group) {
            case "day" -> "day";
            case "month" -> "month";
            case "year" -> "year";
            default -> throw new IllegalArgumentException("Cách nhóm không hợp lệ");
        };
        String fmt = switch (grain) { case "day" -> "DD/MM"; case "month" -> "MM/YYYY"; default -> "YYYY"; };
        return rows(c, "WITH " + LINES + """
                , b AS (
                    SELECT date_trunc('%1$s', (at AT TIME ZONE 'Asia/Ho_Chi_Minh'))::date AS k,
                           SUM(revenue) AS revenue, SUM(cost) AS cost,
                           COUNT(DISTINCT sales_invoice_id) FILTER (WHERE is_return = 0) AS invoices
                    FROM lines GROUP BY 1
                ), s AS (
                    SELECT generate_series(date_trunc('%1$s', ?::timestamp), ?::timestamp, interval '1 %1$s')::date AS k
                )
                SELECT to_char(s.k, '%2$s') AS label, s.k AS "date",
                       COALESCE(b.revenue, 0) AS revenue,
                       COALESCE(b.revenue, 0) - COALESCE(b.cost, 0) AS profit,
                       COALESCE(b.invoices, 0) AS invoices
                FROM s LEFT JOIN b ON b.k = s.k ORDER BY s.k
                """.formatted(grain, fmt), from, to, from, to, from, to);
    }

    private String salesByTime(Connection c, LocalDate from, LocalDate to, String by) throws SQLException {
        boolean weekday = "weekday".equals(by);
        String key = weekday ? "extract(isodow FROM at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int"
                             : "extract(hour FROM at AT TIME ZONE 'Asia/Ho_Chi_Minh')::int";
        String series = weekday ? "generate_series(1, 7)" : "generate_series(0, 23)";
        String label = weekday ? "CASE k WHEN 7 THEN 'CN' ELSE 'T' || (k + 1) END" : "lpad(k::text, 2, '0') || 'h'";
        return rows(c, "WITH " + LINES + """
                , b AS (
                    SELECT %s AS k, SUM(revenue) AS revenue, COUNT(DISTINCT sales_invoice_id) AS invoices
                    FROM lines WHERE is_return = 0 GROUP BY 1
                )
                SELECT %s AS label, COALESCE(b.revenue, 0) AS revenue, COALESCE(b.invoices, 0) AS invoices
                FROM %s AS s(k) LEFT JOIN b USING (k) ORDER BY k
                """.formatted(key, label, series), from, to, from, to);
    }

    /**
     * 12/12 Sổ doanh thu để chủ xuất Excel theo kỳ: không tính thuế, không hóa đơn điện tử.
     * days: mỗi ngày 1 dòng (số đơn, tiền hàng, giảm giá voucher, trả hàng, doanh thu thuần, tiền thu theo kênh).
     * invoices: từng hóa đơn đã thanh toán trong kỳ.
     */
    private String revenueBook(Connection c, LocalDate from, LocalDate to) throws SQLException {
        String days = rows(c, """
                WITH s AS (SELECT generate_series(?::date, ?::date, interval '1 day')::date AS k),
                inv AS (
                    SELECT %1$s AS k, si.sales_invoice_id,
                           SUM(sil.quantity * sil.unit_price) AS gross,
                           COALESCE(SUM(va.amount), 0) AS discount
                    FROM sales_invoices si
                    JOIN sales_invoice_lines sil ON sil.sales_invoice_id = si.sales_invoice_id
                    LEFT JOIN (SELECT va.sales_line_id, SUM(va.amount) AS amount
                               FROM voucher_line_allocations va
                               JOIN voucher_redemptions vr ON vr.redemption_id = va.redemption_id
                                    AND vr.status IN ('APPLIED', 'RETURNED')
                               GROUP BY va.sales_line_id) va ON va.sales_line_id = sil.sales_line_id
                    WHERE si.status = 'PAID' AND %1$s BETWEEN ? AND ?
                    GROUP BY 1, 2
                ), ret AS (
                    SELECT %2$s AS k, SUM(rl.quantity * sil.unit_price - COALESCE(rl.discount_share, 0)) AS amount
                    FROM sales_return_lines rl
                    JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
                    JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                    JOIN sales_invoice_lines sil ON sil.sales_line_id = a.sales_line_id
                    WHERE %2$s BETWEEN ? AND ?
                    GROUP BY 1
                ), pay AS (
                    SELECT %3$s AS k,
                           SUM(CASE WHEN p.payment_kind = 'REFUND' THEN -p.amount ELSE p.amount END)
                               FILTER (WHERE pm.method_code = 'CASH') AS cash,
                           SUM(CASE WHEN p.payment_kind = 'REFUND' THEN -p.amount ELSE p.amount END)
                               FILTER (WHERE pm.method_code IN ('SEPAY', 'BANK_TRANSFER_MANUAL')) AS bank,
                           SUM(CASE WHEN p.payment_kind = 'REFUND' THEN -p.amount ELSE p.amount END)
                               FILTER (WHERE pm.method_code = 'EXCHANGE_CREDIT') AS credit
                    FROM payments p
                    JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                    WHERE p.status = 'SUCCESS' AND %3$s BETWEEN ? AND ?
                    GROUP BY 1
                )
                SELECT s.k AS "date", COUNT(inv.sales_invoice_id) AS invoices,
                       COALESCE(SUM(inv.gross), 0) AS gross, COALESCE(SUM(inv.discount), 0) AS discount,
                       COALESCE(MAX(ret.amount), 0) AS returns,
                       COALESCE(SUM(inv.gross), 0) - COALESCE(SUM(inv.discount), 0) - COALESCE(MAX(ret.amount), 0) AS net,
                       COALESCE(MAX(pay.cash), 0) AS cash, COALESCE(MAX(pay.bank), 0) AS bank,
                       COALESCE(MAX(pay.credit), 0) AS credit
                FROM s
                LEFT JOIN inv ON inv.k = s.k
                LEFT JOIN ret ON ret.k = s.k
                LEFT JOIN pay ON pay.k = s.k
                GROUP BY s.k ORDER BY s.k
                """.formatted(d("si.created_at"), d("COALESCE(r.reviewed_at, r.created_at)"),
                d("COALESCE(p.paid_at, p.created_at)")), from, to, from, to, from, to, from, to);
        String invoices = rows(c, """
                SELECT si.invoice_no AS "invoiceNo",
                       to_char(si.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM/YYYY HH24:MI') AS "time",
                       COALESCE(cu.display_name, '') AS customer, COALESCE(cu.phone, '') AS phone,
                       COALESCE(u.full_name, '') AS staff,
                       g.gross, g.discount, g.gross - g.discount AS total,
                       COALESCE((SELECT string_agg(DISTINCT pm.method_name, ', ')
                                 FROM payments p JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                                 WHERE p.sales_invoice_id = si.sales_invoice_id AND p.status = 'SUCCESS'
                                   AND p.payment_kind = 'CHARGE'), '') AS methods,
                       COALESCE((SELECT SUM(rl.quantity * sil.unit_price - COALESCE(rl.discount_share, 0))
                                 FROM sales_return_lines rl
                                 JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id AND r.status = 'APPROVED'
                                 JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                                 JOIN sales_invoice_lines sil ON sil.sales_line_id = a.sales_line_id
                                 WHERE sil.sales_invoice_id = si.sales_invoice_id), 0) AS returned
                FROM sales_invoices si
                JOIN LATERAL (
                    SELECT SUM(sil.quantity * sil.unit_price) AS gross,
                           COALESCE((SELECT SUM(va.amount) FROM voucher_line_allocations va
                                     JOIN voucher_redemptions vr ON vr.redemption_id = va.redemption_id
                                          AND vr.status IN ('APPLIED', 'RETURNED')
                                     JOIN sales_invoice_lines x ON x.sales_line_id = va.sales_line_id
                                     WHERE x.sales_invoice_id = si.sales_invoice_id), 0) AS discount
                    FROM sales_invoice_lines sil WHERE sil.sales_invoice_id = si.sales_invoice_id
                ) g ON true
                LEFT JOIN customers cu ON cu.customer_id = si.customer_id
                LEFT JOIN users u ON u.user_id = si.created_by
                WHERE si.status = 'PAID' AND %s BETWEEN ? AND ?
                ORDER BY si.created_at
                """.formatted(d("si.created_at")), from, to);
        return "{\"days\":" + days + ",\"invoices\":" + invoices + "}";
    }

    private String paymentMethods(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                SELECT pm.method_name AS label,
                       COUNT(*) FILTER (WHERE p.payment_kind = 'CHARGE') AS times,
                       COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'CHARGE'), 0) AS charged,
                       COALESCE(SUM(p.amount) FILTER (WHERE p.payment_kind = 'REFUND'), 0) AS refunded,
                       COALESCE(SUM(CASE WHEN p.payment_kind = 'REFUND' THEN -p.amount ELSE p.amount END), 0) AS net
                FROM payments p
                JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
                WHERE p.status = 'SUCCESS' AND %s BETWEEN ? AND ?
                GROUP BY pm.method_name ORDER BY net DESC
                """.formatted(d("COALESCE(p.paid_at, p.created_at)")), from, to);
    }

    private String topProducts(Connection c, LocalDate from, LocalDate to, String sort) throws SQLException {
        String order = switch (sort == null ? "revenue" : sort) {
            case "revenue" -> "revenue";
            case "profit" -> "profit";
            case "qty" -> "qty";
            default -> throw new IllegalArgumentException("Cách sắp xếp không hợp lệ");
        };
        return rows(c, "WITH " + LINES + """
                SELECT pv.variant_code AS "variantCode", pv.variant_name AS name,
                       SUM(l.qty) AS qty, SUM(l.revenue) AS revenue,
                       SUM(l.revenue) - SUM(l.cost) AS profit,
                       CASE WHEN SUM(l.revenue) > 0
                            THEN ROUND((SUM(l.revenue) - SUM(l.cost)) * 100 / SUM(l.revenue), 1) ELSE 0 END AS margin
                FROM lines l JOIN product_variants pv ON pv.variant_id = l.variant_id
                GROUP BY pv.variant_code, pv.variant_name
                ORDER BY %s DESC LIMIT 20
                """.formatted(order), from, to, from, to);
    }

    private String returnsByReason(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                SELECT CASE r.reason_code WHEN 'CHANGE_MIND' THEN 'Đổi ý, mua nhầm'
                                          WHEN 'EXPIRED' THEN 'Hàng hết hạn'
                                          WHEN 'DEFECT' THEN 'Khách báo lỗi sản phẩm'
                                          WHEN 'WRONG_GRIND' THEN 'Sai cỡ xay'
                                          WHEN 'ADULTERATION' THEN 'Nghi trộn tạp chất'
                                          ELSE 'Khác' END AS label,
                       COUNT(DISTINCT r.sales_return_id) FILTER (WHERE r.request_type = 'RETURN') AS "returnCount",
                       COUNT(DISTINCT r.sales_return_id) FILTER (WHERE r.request_type = 'EXCHANGE') AS "exchangeCount",
                       COALESCE(SUM(rl.quantity), 0) AS qty,
                       COALESCE(SUM(rl.quantity * sil.unit_price - COALESCE(rl.discount_share, 0)), 0) AS value
                FROM sales_returns r
                JOIN sales_return_lines rl ON rl.sales_return_id = r.sales_return_id
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                JOIN sales_invoice_lines sil ON sil.sales_line_id = a.sales_line_id
                WHERE r.status = 'APPROVED' AND %s BETWEEN ? AND ?
                GROUP BY 1 ORDER BY value DESC
                """.formatted(d("COALESCE(r.reviewed_at, r.created_at)")), from, to);
    }

    // ------------------------------------------------------------------ SẢN PHẨM

    private String byDimension(Connection c, LocalDate from, LocalDate to, String dim) throws SQLException {
        String[] x = DIMENSIONS.get(dim == null ? "region" : dim);
        if (x == null) throw new IllegalArgumentException("Cách nhóm không hợp lệ");
        return rows(c, "WITH " + LINES + """
                SELECT COALESCE(%s, 'Chưa gán') AS label,
                       SUM(l.qty) AS qty, SUM(l.revenue) AS revenue, SUM(l.revenue) - SUM(l.cost) AS profit,
                       CASE WHEN SUM(l.revenue) > 0
                            THEN ROUND((SUM(l.revenue) - SUM(l.cost)) * 100 / SUM(l.revenue), 1) ELSE 0 END AS margin
                FROM lines l
                JOIN product_variants pv ON pv.variant_id = l.variant_id
                %s
                GROUP BY 1 ORDER BY revenue DESC
                """.formatted(x[1], x[0]), from, to, from, to);
    }

    // ------------------------------------------------------------------ KHO

    /** Tồn theo sản phẩm: số túi, giá trị theo giá vốn và giá bán, bán được bao nhiêu trong kỳ. */
    private String inventory(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, "WITH " + LINES + """
                , sold AS (SELECT variant_id, SUM(qty) AS qty FROM lines GROUP BY variant_id),
                stock AS (
                    SELECT variant_id, SUM(quantity_on_hand) AS qty,
                           SUM(quantity_on_hand * unit_cost) AS cost_value,
                           SUM(quantity_on_hand * COALESCE(sale_price, 0)) AS retail_value,
                           MIN(expiry_date) FILTER (WHERE quantity_on_hand > 0) AS nearest_expiry
                    FROM v_lot_stock GROUP BY variant_id
                )
                SELECT pv.variant_code AS "variantCode", pv.variant_name AS name,
                       -- 13/12 ngưỡng theo khối lượng (variant_weight_min_stock) và số bán được, bỏ cột cũ pv.min_stock_level
                       COALESCE(st.qty, 0) AS qty, vs.min_stock_level AS "minStock", vs.sellable_qty AS "sellableQty",
                       (pv.status = 'ACTIVE' AND vs.is_low_stock) AS "lowStock",
                       COALESCE(sold.qty, 0) AS "soldQty",
                       COALESCE(st.cost_value, 0) AS "costValue", COALESCE(st.retail_value, 0) AS "retailValue",
                       st.nearest_expiry AS "nearestExpiry"
                FROM product_variants pv
                JOIN v_variant_stock vs ON vs.variant_id = pv.variant_id
                LEFT JOIN stock st ON st.variant_id = pv.variant_id
                LEFT JOIN sold ON sold.variant_id = pv.variant_id
                WHERE COALESCE(st.qty, 0) > 0 OR COALESCE(sold.qty, 0) <> 0 OR pv.status = 'ACTIVE'
                ORDER BY "lowStock" DESC, qty ASC, pv.variant_code
                """, from, to, from, to);
    }

    /**
     * 12/12 Tuổi tồn kho theo độ tươi, tách nguyên hạt (tính từ ngày rang) / xay sẵn (tính từ ngày xay).
     * Không theo kỳ, tính tới hôm nay. Thứ tự theo nhóm rồi theo mức tươi.
     */
    private String stockAge(Connection c) throws SQLException {
        return rows(c, """
                SELECT CASE WHEN f.is_whole_bean THEN 'Nguyên hạt' ELSE 'Xay sẵn' END AS form,
                       f.freshness_label AS label, f.freshness AS freshness,
                       COUNT(*) AS lots, SUM(s.quantity_on_hand) AS qty,
                       SUM(s.quantity_on_hand * s.unit_cost) AS "costValue",
                       ROUND(AVG(f.age_days), 0) AS "avgAge", MAX(f.age_days) AS "maxAge"
                FROM v_lot_stock s
                JOIN v_lot_freshness f ON f.lot_id = s.lot_id
                WHERE s.quantity_on_hand > 0
                GROUP BY 1, 2, 3, f.is_whole_bean
                ORDER BY f.is_whole_bean DESC,
                         CASE f.freshness WHEN 'RESTING' THEN 1 WHEN 'PEAK' THEN 2 WHEN 'GOOD' THEN 3
                                          WHEN 'FADING' THEN 4 WHEN 'STALE' THEN 5 ELSE 6 END
                """);
    }

    /**
     * 12/12 Đổi trả "Sai cỡ xay" để đo chất lượng tư vấn: theo cỡ xay, số túi xay sẵn đã bán trong kỳ,
     * số túi khách đổi vì sai cỡ xay (phiếu đã duyệt trong kỳ), tỉ lệ %.
     */
    private String wrongGrind(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                WITH sold AS (
                    SELECT v.grind_size_id, SUM(sil.quantity) AS qty
                    FROM sales_invoice_lines sil
                    JOIN sales_invoices si ON si.sales_invoice_id = sil.sales_invoice_id AND si.status = 'PAID'
                    JOIN product_variants v ON v.variant_id = sil.variant_id
                    WHERE %s BETWEEN ? AND ?
                    GROUP BY v.grind_size_id
                ), wrong AS (
                    SELECT v.grind_size_id, SUM(rl.quantity) AS qty, COUNT(DISTINCT r.sales_return_id) AS slips
                    FROM sales_returns r
                    JOIN sales_return_lines rl ON rl.sales_return_id = r.sales_return_id
                    JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                    JOIN sales_invoice_lines sil ON sil.sales_line_id = a.sales_line_id
                    JOIN product_variants v ON v.variant_id = sil.variant_id
                    WHERE r.status = 'APPROVED' AND r.reason_code = 'WRONG_GRIND' AND %s BETWEEN ? AND ?
                    GROUP BY v.grind_size_id
                )
                SELECT g.grind_name AS label, COALESCE(sold.qty, 0) AS "soldQty",
                       COALESCE(wrong.slips, 0) AS slips, COALESCE(wrong.qty, 0) AS "wrongQty",
                       CASE WHEN COALESCE(sold.qty, 0) > 0
                            THEN ROUND(COALESCE(wrong.qty, 0) * 100.0 / sold.qty, 1) ELSE 0 END AS rate
                FROM grind_sizes g
                LEFT JOIN sold ON sold.grind_size_id = g.grind_size_id
                LEFT JOIN wrong ON wrong.grind_size_id = g.grind_size_id
                WHERE NOT g.is_whole_bean AND (sold.qty IS NOT NULL OR wrong.qty IS NOT NULL)
                ORDER BY rate DESC, g.grind_name
                """.formatted(d("si.created_at"), d("COALESCE(r.reviewed_at, r.created_at)")), from, to, from, to);
    }

    /** Lô cận hạn và đã quá hạn còn tồn (không theo kỳ, luôn tính tới hôm nay). */
    private String nearExpiry(Connection c) throws SQLException {
        return rows(c, """
                SELECT s.lot_code AS "lotCode", pv.variant_code AS "variantCode", pv.variant_name AS name,
                       s.expiry_date AS "expiryDate", (s.expiry_date - CURRENT_DATE) AS "daysLeft",
                       s.quantity_on_hand AS qty, s.quantity_on_hand * s.unit_cost AS "costValue"
                FROM v_lot_stock s JOIN product_variants pv ON pv.variant_id = s.variant_id
                WHERE s.quantity_on_hand > 0
                  AND s.expiry_date <= CURRENT_DATE + (SELECT setting_value::int FROM system_settings
                                                       WHERE setting_key = 'inventory.near_expiry_days')
                ORDER BY s.expiry_date ASC, s.lot_code
                """);
    }

    private String disposals(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                SELECT dr.reason_name AS label, dr.counts_as_loss AS "countsAsLoss",
                       COUNT(DISTINCT d.disposal_id) AS times, COALESCE(SUM(dl.quantity), 0) AS qty,
                       COALESCE(SUM(dl.quantity * pil.net_unit_cost), 0) AS value
                FROM disposals d
                JOIN disposal_reasons dr ON dr.disposal_reason_id = d.disposal_reason_id
                JOIN disposal_lines dl ON dl.disposal_id = d.disposal_id
                JOIN lots l ON l.lot_id = dl.lot_id
                JOIN purchase_invoice_lines pil ON pil.purchase_line_id = l.purchase_line_id
                WHERE %s BETWEEN ? AND ?
                GROUP BY dr.reason_name, dr.counts_as_loss ORDER BY value DESC
                """.formatted(d("d.disposed_at")), from, to);
    }

    // ------------------------------------------------------------------ NHẬP HÀNG

    private String purchasesBySupplier(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                WITH p AS (
                    SELECT pi.supplier_id, COUNT(*) AS invoices, SUM(v.total_amount) AS amount
                    FROM purchase_invoices pi
                    JOIN v_purchase_invoice_totals v ON v.purchase_invoice_id = pi.purchase_invoice_id
                    WHERE pi.status = 'CONFIRMED' AND pi.invoice_date BETWEEN ? AND ?
                    GROUP BY pi.supplier_id
                ), q AS (
                    SELECT pi.supplier_id, SUM(pil.quantity) AS qty
                    FROM purchase_invoices pi
                    JOIN purchase_invoice_lines pil ON pil.purchase_invoice_id = pi.purchase_invoice_id
                    WHERE pi.status = 'CONFIRMED' AND pi.invoice_date BETWEEN ? AND ?
                    GROUP BY pi.supplier_id
                ), r AS (
                    SELECT supplier_id, SUM(return_amount) AS amount
                    FROM v_supplier_return_values WHERE %s BETWEEN ? AND ?
                    GROUP BY supplier_id
                )
                SELECT s.supplier_name AS label, COALESCE(p.invoices, 0) AS invoices, COALESCE(q.qty, 0) AS qty,
                       COALESCE(p.amount, 0) AS amount, COALESCE(r.amount, 0) AS returned,
                       COALESCE(p.amount, 0) - COALESCE(r.amount, 0) AS net
                FROM suppliers s
                LEFT JOIN p ON p.supplier_id = s.supplier_id
                LEFT JOIN q ON q.supplier_id = s.supplier_id
                LEFT JOIN r ON r.supplier_id = s.supplier_id
                WHERE p.supplier_id IS NOT NULL OR r.supplier_id IS NOT NULL
                ORDER BY amount DESC
                """.formatted(d("created_at")), from, to, from, to, from, to);
    }

    private String purchaseInvoices(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                SELECT pi.invoice_no AS "invoiceNo", pi.invoice_date AS "invoiceDate", s.supplier_name AS supplier,
                       (SELECT COUNT(*) FROM purchase_invoice_lines pil
                         WHERE pil.purchase_invoice_id = pi.purchase_invoice_id) AS lines,
                       COALESCE(v.total_amount, 0) AS amount
                FROM purchase_invoices pi
                JOIN suppliers s ON s.supplier_id = pi.supplier_id
                LEFT JOIN v_purchase_invoice_totals v ON v.purchase_invoice_id = pi.purchase_invoice_id
                WHERE pi.status = 'CONFIRMED' AND pi.invoice_date BETWEEN ? AND ?
                ORDER BY pi.invoice_date DESC, pi.purchase_invoice_id DESC
                """, from, to);
    }

    // ------------------------------------------------------------------ KHÁCH HÀNG & VOUCHER

    private String customers(Connection c, LocalDate from, LocalDate to) throws SQLException {
        String totals = one(c, "WITH " + LINES + """
                SELECT (SELECT COUNT(*) FROM customers WHERE %s BETWEEN ? AND ?) AS "newCustomers",
                       COUNT(DISTINCT customer_id) FILTER (WHERE is_return = 0) AS "activeCustomers",
                       COALESCE(SUM(revenue) FILTER (WHERE customer_id IS NOT NULL), 0) AS "memberRevenue",
                       COALESCE(SUM(revenue) FILTER (WHERE customer_id IS NULL), 0) AS "guestRevenue"
                FROM lines
                """.formatted(d("created_at")), from, to, from, to, from, to);
        String byTier = rows(c, "WITH " + LINES + """
                SELECT COALESCE(mt.tier_name, CASE WHEN l.customer_id IS NULL THEN 'Khách lẻ' ELSE 'Chưa có hạng' END) AS label,
                       COUNT(DISTINCT l.customer_id) AS customers,
                       COUNT(DISTINCT l.sales_invoice_id) FILTER (WHERE l.is_return = 0) AS invoices,
                       SUM(l.revenue) AS revenue
                FROM lines l
                LEFT JOIN customers cu ON cu.customer_id = l.customer_id
                LEFT JOIN membership_tiers mt ON mt.tier_id = cu.tier_id
                GROUP BY 1, mt.sort_order ORDER BY mt.sort_order NULLS FIRST, 1
                """, from, to, from, to);
        String top = rows(c, "WITH " + LINES + """
                SELECT COALESCE(NULLIF(cu.display_name, ''), 'Khách') AS name,
                       left(cu.phone, 3) || '****' || right(cu.phone, 3) AS phone,
                       COALESCE(mt.tier_name, '') AS tier,
                       COUNT(DISTINCT l.sales_invoice_id) FILTER (WHERE l.is_return = 0) AS invoices,
                       SUM(l.revenue) AS revenue
                FROM lines l
                JOIN customers cu ON cu.customer_id = l.customer_id
                LEFT JOIN membership_tiers mt ON mt.tier_id = cu.tier_id
                WHERE cu.anonymized_at IS NULL
                GROUP BY cu.customer_id, cu.display_name, cu.phone, mt.tier_name
                ORDER BY revenue DESC LIMIT 10
                """, from, to, from, to);
        return "{\"totals\":" + totals + ",\"byTier\":" + byTier + ",\"top\":" + top + "}";
    }

    private String vouchers(Connection c, LocalDate from, LocalDate to) throws SQLException {
        return rows(c, """
                WITH used AS (
                    SELECT v.campaign_id, COUNT(*) AS uses, SUM(vr.discount_amount) AS discount,
                           SUM(t.net_amount) AS order_revenue
                    FROM voucher_redemptions vr
                    JOIN vouchers v ON v.voucher_id = vr.voucher_id
                    JOIN v_sales_invoice_totals t ON t.sales_invoice_id = vr.sales_invoice_id
                    WHERE vr.status = 'APPLIED' AND %s BETWEEN ? AND ?
                    GROUP BY v.campaign_id
                ), issued AS (
                    SELECT campaign_id, COUNT(*) AS issued FROM vouchers
                    WHERE %s BETWEEN ? AND ? GROUP BY campaign_id
                )
                SELECT vc.campaign_name AS label, COALESCE(issued.issued, 0) AS issued,
                       COALESCE(used.uses, 0) AS uses, COALESCE(used.discount, 0) AS discount,
                       COALESCE(used.order_revenue, 0) AS "orderRevenue"
                FROM voucher_campaigns vc
                LEFT JOIN used ON used.campaign_id = vc.campaign_id
                LEFT JOIN issued ON issued.campaign_id = vc.campaign_id
                WHERE used.campaign_id IS NOT NULL OR issued.campaign_id IS NOT NULL
                ORDER BY discount DESC, issued DESC
                """.formatted(d("vr.created_at"), d("issued_at")), from, to, from, to);
    }

    // ------------------------------------------------------------------ TIỆN ÍCH

    private static LocalDate parseDate(String s, LocalDate fallback) {
        if (s == null || s.isBlank()) return fallback;
        try {
            return LocalDate.parse(s.trim());
        } catch (Exception e) {
            throw new IllegalArgumentException("Ngày không hợp lệ: " + s);
        }
    }

    private static PreparedStatement prepare(Connection c, String sql, Object... params) throws SQLException {
        PreparedStatement ps = c.prepareStatement(sql);
        for (int i = 0; i < params.length; i++) {
            Object p = params[i];
            if (p instanceof LocalDate ld) ps.setDate(i + 1, Date.valueOf(ld));
            else ps.setObject(i + 1, p);
        }
        return ps;
    }

    /** Kết quả nhiều dòng -> mảng JSON, tên khóa = tên cột (alias). */
    private static String rows(Connection c, String sql, Object... params) throws SQLException {
        StringBuilder sb = new StringBuilder("[");
        try (PreparedStatement ps = prepare(c, sql, params); ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData md = rs.getMetaData();
            boolean first = true;
            while (rs.next()) {
                if (!first) sb.append(',');
                first = false;
                appendRow(sb, rs, md);
            }
        }
        return sb.append(']').toString();
    }

    /** Kết quả 1 dòng -> đối tượng JSON ({} nếu không có dòng). */
    private static String one(Connection c, String sql, Object... params) throws SQLException {
        StringBuilder sb = new StringBuilder();
        try (PreparedStatement ps = prepare(c, sql, params); ResultSet rs = ps.executeQuery()) {
            if (rs.next()) appendRow(sb, rs, rs.getMetaData());
            else sb.append("{}");
        }
        return sb.toString();
    }

    private static void appendRow(StringBuilder sb, ResultSet rs, ResultSetMetaData md) throws SQLException {
        sb.append('{');
        for (int i = 1; i <= md.getColumnCount(); i++) {
            if (i > 1) sb.append(',');
            sb.append('"').append(esc(md.getColumnLabel(i))).append("\":");
            Object v = rs.getObject(i);
            if (v == null) sb.append("null");
            else if (v instanceof BigDecimal bd) sb.append(bd.stripTrailingZeros().toPlainString());
            else if (v instanceof Number || v instanceof Boolean) sb.append(v);
            else sb.append('"').append(esc(v.toString())).append('"');
        }
        sb.append('}');
    }

    private static String esc(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (ch < 0x20) sb.append(String.format("\\u%04x", (int) ch));
                    else sb.append(ch);
                }
            }
        }
        return sb.toString();
    }
}
