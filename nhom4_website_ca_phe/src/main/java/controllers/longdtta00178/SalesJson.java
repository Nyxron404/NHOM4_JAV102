package controllers.longdtta00178;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
// import java.util.Map;
import models.longdtta00178.Payment;
import models.longdtta00178.SalesLineAllocation;
import models.longdtta00178.SalesProductCard;
import models.longdtta00178.SalesInvoice;
import models.longdtta00178.SalesInvoiceLine;

/**
 * Tự ghép chuỗi JSON cho phần bán hàng (dự án chưa có thư viện Gson/Jackson).
 * Viết tay từng trường để dễ đọc: object Java -> chuỗi JSON gửi về cho JavaScript.
 *
 * VD 1 thẻ:
 * {"variantId":13,"variantCode":"KHE-SANH-ROBUSTA-HONEY-250-NH","variantName":"Khe Sanh Robusta Honey","weightG":250,...,"lots":[...]}
 */
public final class SalesJson {

    private SalesJson() {}

    /** Danh sách thẻ cà phê -> mảng JSON [ {...}, {...} ] */
    public static String cards(List<SalesProductCard> cards) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) sb.append(',');
            card(sb, cards.get(i));
        }
        return sb.append(']').toString();
    }

    private static void card(StringBuilder sb, SalesProductCard c) {
        sb.append('{');
        field(sb, "variantId", c.getVariantId()).append(',');
        field(sb, "variantCode", c.getVariantCode()).append(',');
        field(sb, "variantName", c.getVariantName()).append(',');
        field(sb, "productName", c.getProductName()).append(',');
        field(sb, "speciesName", c.getSpeciesName()).append(',');
        field(sb, "regionName", c.getRegionName()).append(',');
        field(sb, "processName", c.getProcessName()).append(',');
        field(sb, "roastName", c.getRoastName()).append(',');
        field(sb, "imageUrl", c.getImageUrl()).append(',');
        field(sb, "flavorNotes", c.getFlavorNotes()).append(',');
        field(sb, "cardKey", c.getCardKey()).append(',');
        field(sb, "weightG", c.getWeightG()).append(',');
        field(sb, "grindName", c.getGrindName()).append(',');
        field(sb, "wholeBean", c.getWholeBean()).append(',');
        field(sb, "minStockLevel", c.getMinStockLevel()).append(',');
        field(sb, "salePrice", c.getSalePrice()).append(',');
        field(sb, "sellableQty", c.getSellableQty()).append(',');
        field(sb, "nearExpiry", c.getNearExpiry()).append(',');
        field(sb, "brewFit", c.getBrewFit()).append(',');
        field(sb, "tasteFit", c.getTasteFit()).append(',');   // 12/12 độ hợp vị
        sb.append("\"taste\":").append(c.getTaste() == null ? "null" : object(c.getTaste())).append(',');   // 14/12
        field(sb, "lowStock", c.getLowStock()).append(',');
        field(sb, "canSell", c.getCanSell()).append(',');
        field(sb, "matchedLotId", c.getMatchedLotId()).append(',');
        field(sb, "matchedLotNote", c.getMatchedLotNote()).append(",\"lots\":[");
        for (int i = 0; i < c.getLots().size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(object(c.getLots().get(i)));
        }
        sb.append("]}");
    }

    /**
     * Danh mục ô lọc -> {"species":[{"id":1,"name":"Arabica"},...],"regions":[...],"roastLevels":[...]}
     */
    public static String filters(Map<String, List<Map<String, Object>>> options) {
        StringBuilder sb = new StringBuilder("{");
        boolean firstGroup = true;
        for (Map.Entry<String, List<Map<String, Object>>> group : options.entrySet()) {
            if (!firstGroup) sb.append(',');
            firstGroup = false;
            text(sb, group.getKey());
            sb.append(":[");
            List<Map<String, Object>> items = group.getValue();
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append('{');
                field(sb, "id", items.get(i).get("id")).append(',');
                field(sb, "name", items.get(i).get("name"));
                if (items.get(i).containsKey("detail")) {                  // 12/12 công thức pha
                    sb.append(',');
                    field(sb, "detail", items.get(i).get("detail"));
                }
                sb.append('}');
            }
            sb.append(']');
        }
        return sb.append('}').toString();
    }

        /**
     * Đơn đang lập -> {"invoice":{...},"lines":[{...},...]}
     */
        /**
     * Đơn đang lập -> {"invoice":{...},"lines":[...],"payments":[...],"allocations":[...]}
     */
    public static String order(SalesInvoice inv, List<SalesInvoiceLine> lines,
                               List<Payment> payments, List<SalesLineAllocation> allocations) {
        StringBuilder sb = new StringBuilder("{\"invoice\":{");
        field(sb, "salesInvoiceId", inv.getSalesInvoiceId()).append(',');
        field(sb, "invoiceNo", inv.getInvoiceNo()).append(',');
                field(sb, "orderStatus", inv.getOrderStatus()).append(',');     // DRAFT | COMPLETED | CANCELLED
        field(sb, "paymentStatus", inv.getPaymentStatus()).append(','); // UNPAID | PARTIALLY_PAID | PAID | OVERPAID
        field(sb, "createdAt", inv.getCreatedAt()).append(',');     // 2026-11-18T01:30:12+07:00
        field(sb, "cashierName", inv.getCashierName()).append(',');
        field(sb, "createdOperatorCode", inv.getCreatedOperatorCode()).append(',');
        field(sb, "createdOperatorName", inv.getCreatedOperatorName()).append(',');
        field(sb, "totalAmount", inv.getTotalAmount()).append(',');
        field(sb, "discountAmount", inv.getDiscountAmount()).append(',');     // voucher
        field(sb, "discountReclaim", inv.getDiscountReclaim()).append(',');
        field(sb, "voucherCode", inv.getVoucherCode()).append(',');
        field(sb, "netAmount", inv.getNetAmount()).append(',');
        field(sb, "paidAmount", inv.getPaidAmount()).append(',');
        field(sb, "dueAmount", inv.getDueAmount()).append(',');
        field(sb, "expireInSeconds", inv.getExpireInSeconds()).append(',');   // đơn chờ: còn n giây thì tự hủy
        field(sb, "reservedUntil", inv.getReservedUntil()).append(',');       // 12/12 đơn giữ hàng
        field(sb, "reserveName", inv.getReserveName()).append(',');
        field(sb, "reservePhone", inv.getReservePhone()).append(',');
        field(sb, "reserveNote", inv.getReserveNote()).append(',');
        field(sb, "reserveSource", inv.getReserveSource()).append(',');
        field(sb, "expireMinutes", inv.getExpireMinutes()).append(',');
        // Đơn đổi hàng: phiếu gắn đơn, trạng thái phiếu, đơn gốc, số đang cấn trừ được
        field(sb, "exchangeCredit", inv.getExchangeCredit()).append(',');
        field(sb, "exchangeReturnId", inv.getExchangeReturnId()).append(',');
        field(sb, "exchangeReturnNo", inv.getExchangeReturnNo()).append(',');
        field(sb, "exchangeStatus", inv.getExchangeStatus()).append(',');
        field(sb, "exchangeInvoiceId", inv.getExchangeInvoiceId()).append(',');
        field(sb, "exchangeInvoiceNo", inv.getExchangeInvoiceNo());
        sb.append("},\"lines\":[");
        for (int i = 0; i < lines.size(); i++) {
            SalesInvoiceLine l = lines.get(i);
            if (i > 0) sb.append(',');
            sb.append('{');
            field(sb, "salesLineId", l.getSalesLineId()).append(',');
            field(sb, "variantId", l.getVariantId()).append(',');
            field(sb, "variantCode", l.getVariantCode()).append(',');
            field(sb, "variantName", l.getVariantName()).append(',');
            field(sb, "weightG", l.getWeightG()).append(',');
            field(sb, "wholeBean", l.getWholeBean()).append(',');
            field(sb, "grindName", l.getGrindName()).append(',');
            field(sb, "quantity", l.getQuantity()).append(',');
            field(sb, "unitPrice", l.getUnitPrice()).append(',');
            field(sb, "markdownPct", l.getMarkdownPct()).append(',');
            field(sb, "counterGrindSizeId", l.getCounterGrindSizeId()).append(',');
            field(sb, "counterGrindName", l.getCounterGrindName()).append(',');
            field(sb, "lineAmount", l.getLineAmount()).append(',');
            field(sb, "maxQty", l.getMaxQty());
            sb.append('}');
        }
        sb.append("],\"payments\":[");
        for (int i = 0; i < payments.size(); i++) {
            Payment p = payments.get(i);
            if (i > 0) sb.append(',');
            sb.append('{');
            field(sb, "paymentId", p.getPaymentId()).append(',');
            field(sb, "methodCode", p.getMethodCode()).append(',');
            field(sb, "methodName", p.getMethodName()).append(',');
            field(sb, "amount", p.getAmount()).append(',');
            field(sb, "status", p.getStatus()).append(',');          // PENDING | SUCCESS | FAILED | CANCELLED
            field(sb, "paymentKind", p.getPaymentKind()).append(','); // CHARGE | REFUND
            field(sb, "paidAt", p.getPaidAt());
            sb.append('}');
        }
        sb.append("],\"allocations\":[");
        for (int i = 0; i < allocations.size(); i++) {
            SalesLineAllocation a = allocations.get(i);
            if (i > 0) sb.append(',');
            sb.append('{');
            field(sb, "salesLineId", a.getSalesLineId()).append(',');
                        field(sb, "lotId", a.getLotId()).append(',');
            field(sb, "scannedQty", a.getScannedQty()).append(',');
            field(sb, "lotStock", a.getLotStock()).append(',');
            field(sb, "maxQty", a.getMaxQty()).append(',');
            field(sb, "variantName", a.getVariantName()).append(',');
            field(sb, "weightG", a.getWeightG()).append(',');
            field(sb, "wholeBean", a.getWholeBean()).append(',');
            field(sb, "grindName", a.getGrindName()).append(',');
            field(sb, "lotCode", a.getLotCode()).append(',');
            field(sb, "expiryDate", a.getExpiryDate()).append(',');   // 2026-12-08
            field(sb, "nearExpiry", a.getNearExpiry()).append(',');
            field(sb, "quantity", a.getQuantity());
            sb.append('}');
        }
        return sb.append("]}").toString();
    }

    /** Map phẳng -> {"key":value,...}  (dùng cho chỉ số trong ngày) */
    public static String object(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            field(sb, e.getKey(), e.getValue());
        }
        return sb.append('}').toString();
    }

    /** 12/12 Danh sách map phẳng -> [{...},{...}] */
    public static String list(List<Map<String, Object>> rows) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(object(rows.get(i)));
        }
        return sb.append(']').toString();
    }

    /** {"error":"..."} */
    public static String error(String message) {
        StringBuilder sb = new StringBuilder("{");
        field(sb, "error", message);
        return sb.append('}').toString();
    }

    /* ---------- Ghi 1 cặp "tên":giá trị ---------- */
    private static StringBuilder field(StringBuilder sb, String name, Object value) {
        text(sb, name);
        sb.append(':');
        if (value == null) {
            sb.append("null");
        } else if (value instanceof BigDecimal number) {
            sb.append(number.toPlainString());          // 120000 thay vì 1.2E+5
        } else if (value instanceof Number || value instanceof Boolean) {
            sb.append(value);                           // số, true/false: không có ngoặc kép
        } else {
            text(sb, value.toString());                 // chuỗi: có ngoặc kép
        }
        return sb;
    }

    /** Ghi chuỗi trong ngoặc kép, thoát các ký tự đặc biệt của JSON. */
    private static void text(StringBuilder sb, String s) {
        sb.append('"');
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
        sb.append('"');
    }
}
