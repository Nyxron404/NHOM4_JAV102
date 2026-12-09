package service.voucher;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Tính tiền giảm của 1 chiến dịch trên 1 giỏ và chia xuống từng dòng (pro-rata). Lớp thuần, không đụng DB:
 * POS, đổi / trả và kiểm thử dùng chung.
 * <ol>
 *   <li>Tổng giỏ = Σ số túi × giá gốc mọi dòng, nhỏ hơn min_order thì không đạt.</li>
 *   <li>Nền tính giảm = Σ các dòng trong phạm vi, bằng 0 thì không đạt.</li>
 *   <li>PERCENT: nền × %, tối đa max_discount, làm tròn xuống bội số 1.000đ. AMOUNT: tối đa bằng nền.
 *       GIFT_ITEM: giá gift_quantity túi quà có trong giỏ, túi rẻ nhất trước.</li>
 *   <li>Phân bổ theo tỷ lệ tiền dòng, làm tròn xuống tới đồng, phần lẻ dồn vào dòng tiền lớn nhất.
 *       GIFT_ITEM chỉ phân vào dòng túi quà.</li>
 * </ol>
 */
public final class VoucherCalculator {

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private VoucherCalculator() {}

    /** Luật giảm của chiến dịch (đọc từ voucher_campaigns + voucher_campaign_targets) */
    public record Campaign(String discountType, BigDecimal discountValue, BigDecimal maxDiscount,
                           Integer giftVariantId, int giftQuantity, BigDecimal minOrder,
                           String scope, Set<Integer> productIds, Set<Integer> variantIds) {

        boolean inScope(Line l) {
            if ("GIFT_ITEM".equals(discountType)) return giftVariantId != null && giftVariantId == l.variantId();
            return switch (scope == null ? "ALL" : scope) {
                case "PRODUCT" -> productIds.contains(l.productId());
                case "VARIANT" -> variantIds.contains(l.variantId());
                default -> true;
            };
        }
    }

    /** 1 dòng của giỏ: số túi còn giữ, giá gốc lúc bán */
    public record Line(long lineId, int variantId, int productId, int quantity, BigDecimal unitPrice) {
        BigDecimal amount() {
            return unitPrice.multiply(BigDecimal.valueOf(quantity));
        }
    }

    /**
     * ok = false thì reason là câu báo cho nhân viên.
     * allocation: sales_line_id -> tiền giảm của dòng (tổng = discount).
     */
    public record Result(boolean ok, String reason, BigDecimal total, BigDecimal basis, BigDecimal discount,
                         Map<Long, BigDecimal> allocation) {

        static Result fail(String reason, BigDecimal total, BigDecimal basis) {
            return new Result(false, reason, total, basis, BigDecimal.ZERO, Map.of());
        }
    }

    public static Result compute(Campaign c, List<Line> basket) {
        BigDecimal total = BigDecimal.ZERO;
        for (Line l : basket) total = total.add(l.amount());
        BigDecimal minOrder = c.minOrder() == null ? BigDecimal.ZERO : c.minOrder();
        if (total.compareTo(minOrder) < 0) {
            return Result.fail("Đơn chưa đạt tối thiểu " + money(minOrder) + " (đang " + money(total) + ")",
                    total, BigDecimal.ZERO);
        }

        if ("GIFT_ITEM".equals(c.discountType())) return gift(c, basket, total);

        List<Line> scoped = new ArrayList<>();
        BigDecimal basis = BigDecimal.ZERO;
        for (Line l : basket) {
            if (l.quantity() > 0 && c.inScope(l)) {
                scoped.add(l);
                basis = basis.add(l.amount());
            }
        }
        if (basis.signum() <= 0) return Result.fail("Đơn không có sản phẩm áp dụng", total, basis);

        BigDecimal discount;
        if ("PERCENT".equals(c.discountType())) {
            discount = basis.multiply(c.discountValue()).divide(HUNDRED, 0, RoundingMode.DOWN);
            if (c.maxDiscount() != null && discount.compareTo(c.maxDiscount()) > 0) discount = c.maxDiscount();
            discount = discount.divide(THOUSAND, 0, RoundingMode.DOWN).multiply(THOUSAND);   // bội số 1.000đ
        } else {
            discount = c.discountValue().setScale(0, RoundingMode.DOWN).min(basis);
        }
        if (discount.signum() <= 0) return Result.fail("Tiền giảm dưới 1.000đ", total, basis);
        return new Result(true, null, total, basis, discount, prorate(scoped, discount));
    }

    private static Result gift(Campaign c, List<Line> basket, BigDecimal total) {
        List<Line> giftLines = new ArrayList<>();
        for (Line l : basket) if (l.quantity() > 0 && c.inScope(l)) giftLines.add(l);
        if (giftLines.isEmpty()) return Result.fail("Thêm túi quà vào đơn", total, BigDecimal.ZERO);
        giftLines.sort(Comparator.comparing(Line::unitPrice).thenComparing(Line::lineId));
        int left = Math.max(1, c.giftQuantity());
        Map<Long, BigDecimal> alloc = new LinkedHashMap<>();
        BigDecimal discount = BigDecimal.ZERO;
        BigDecimal basis = BigDecimal.ZERO;
        for (Line l : giftLines) {
            basis = basis.add(l.amount());
            if (left == 0) continue;
            int take = Math.min(left, l.quantity());
            BigDecimal amount = l.unitPrice().multiply(BigDecimal.valueOf(take)).setScale(0, RoundingMode.DOWN);
            alloc.merge(l.lineId(), amount, BigDecimal::add);
            discount = discount.add(amount);
            left -= take;
        }
        return new Result(true, null, total, basis, discount, alloc);
    }

    /** Chia tiền giảm theo tỷ lệ tiền dòng, làm tròn xuống tới đồng, phần lẻ vào dòng tiền lớn nhất */
    static Map<Long, BigDecimal> prorate(List<Line> lines, BigDecimal discount) {
        BigDecimal basis = BigDecimal.ZERO;
        for (Line l : lines) basis = basis.add(l.amount());
        Map<Long, BigDecimal> alloc = new LinkedHashMap<>();
        BigDecimal sum = BigDecimal.ZERO;
        Line largest = null;
        for (Line l : lines) {
            BigDecimal part = l.amount().multiply(discount).divide(basis, 0, RoundingMode.DOWN);
            alloc.put(l.lineId(), part);
            sum = sum.add(part);
            if (largest == null || l.amount().compareTo(largest.amount()) > 0) largest = l;
        }
        if (largest != null) alloc.merge(largest.lineId(), discount.subtract(sum), BigDecimal::add);
        return alloc;
    }

    /**
     * Phần giảm của k túi trả trên 1 dòng: phần giảm dòng × k / q, làm tròn xuống tới đồng;
     * túi cuối cùng của dòng nhận phần còn lại để tổng luôn khớp.
     *
     * @param lineDiscount  phần giảm của dòng lúc bán
     * @param lineQty       số túi của dòng lúc bán
     * @param returnedBefore số túi của dòng đã trả ở các phiếu trước (không tính phiếu bị từ chối)
     * @param sharedBefore  tổng phần giảm đã gán cho các túi trả trước đó
     * @param k             số túi trả lần này
     */
    public static BigDecimal returnShare(BigDecimal lineDiscount, int lineQty, int returnedBefore,
                                         BigDecimal sharedBefore, int k) {
        if (lineDiscount == null || lineDiscount.signum() <= 0 || lineQty <= 0 || k <= 0) return BigDecimal.ZERO;
        if (returnedBefore + k >= lineQty) return lineDiscount.subtract(sharedBefore).max(BigDecimal.ZERO);
        return lineDiscount.multiply(BigDecimal.valueOf(k)).divide(BigDecimal.valueOf(lineQty), 0, RoundingMode.DOWN);
    }

    public static String money(BigDecimal value) {
        return String.format("%,.0fđ", value).replace(',', '.');
    }
}
