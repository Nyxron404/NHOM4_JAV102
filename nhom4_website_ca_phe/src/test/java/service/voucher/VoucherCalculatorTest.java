package service.voucher;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import org.junit.Test;

import service.voucher.VoucherCalculator.Campaign;
import service.voucher.VoucherCalculator.Line;
import service.voucher.VoucherCalculator.Result;

/** Ca kiểm thử theo tài liệu "Voucher: nghiệp vụ và cách thực hiện" */
public class VoucherCalculatorTest {

    private static BigDecimal m(long v) { return BigDecimal.valueOf(v); }

    private static Campaign percent(long pct, long max, long min) {
        return new Campaign("PERCENT", m(pct), m(max), null, 0, m(min), "ALL", Set.of(), Set.of());
    }

    private static Campaign amount(long value, long min) {
        return new Campaign("AMOUNT", m(value), null, null, 0, m(min), "ALL", Set.of(), Set.of());
    }

    private static Line line(long id, int variant, int qty, long price) {
        return new Line(id, variant, variant, qty, m(price));
    }

    @Test  // ca 4: 8% tối đa 80.000 trên 285.000 -> 22.000, phân bổ 15.439 + 6.561
    public void percentRoundAndProrate() {
        Result r = VoucherCalculator.compute(percent(8, 80_000, 0), List.of(line(1, 1, 2, 100_000), line(2, 2, 1, 85_000)));
        assertTrue(r.ok());
        assertEquals(m(22_000), r.discount());
        assertEquals(m(15_439), r.allocation().get(1L));
        assertEquals(m(6_561), r.allocation().get(2L));
    }

    @Test  // ca 5: giảm 50.000, phạm vi chỉ 30.000 -> giảm 30.000
    public void amountCappedByBasis() {
        Campaign c = new Campaign("AMOUNT", m(50_000), null, null, 0, m(0), "VARIANT", Set.of(), Set.of(7));
        Result r = VoucherCalculator.compute(c, List.of(line(1, 7, 1, 30_000), line(2, 8, 1, 200_000)));
        assertTrue(r.ok());
        assertEquals(m(30_000), r.discount());
        assertEquals(m(30_000), r.allocation().get(1L));
        assertEquals(null, r.allocation().get(2L));
    }

    @Test
    public void belowMinOrder() {
        Result r = VoucherCalculator.compute(amount(50_000, 500_000), List.of(line(1, 1, 1, 250_000)));
        assertFalse(r.ok());
    }

    @Test
    public void noProductInScope() {
        Campaign c = new Campaign("PERCENT", m(10), m(50_000), null, 0, m(0), "PRODUCT", Set.of(99), Set.of());
        Result r = VoucherCalculator.compute(c, List.of(line(1, 1, 1, 250_000)));
        assertFalse(r.ok());
        assertEquals("Đơn không có sản phẩm áp dụng", r.reason());
    }

    @Test  // tặng túi rẻ nhất trước
    public void giftCheapestFirst() {
        Campaign c = new Campaign("GIFT_ITEM", null, null, 5, 1, m(0), "ALL", Set.of(), Set.of());
        Result r = VoucherCalculator.compute(c, List.of(line(1, 5, 1, 120_000), line(2, 5, 2, 110_000), line(3, 6, 1, 90_000)));
        assertTrue(r.ok());
        assertEquals(m(110_000), r.discount());
        assertEquals(m(110_000), r.allocation().get(2L));
        assertFalse(VoucherCalculator.compute(c, List.of(line(3, 6, 1, 90_000))).ok());
    }

    @Test  // đơn 190.000 + 20.000, giảm 50.000: túi 20.000 thực thu 15.239, phần giảm túi giữ lại 45.239
    public void returnShareExample() {
        Result r = VoucherCalculator.compute(amount(50_000, 200_000), List.of(line(1, 1, 1, 190_000), line(2, 2, 1, 20_000)));
        assertEquals(m(45_239), r.allocation().get(1L));
        assertEquals(m(4_761), r.allocation().get(2L));
    }

    @Test  // 2 gói 250.000 cùng dòng, giảm 50.000: trả 1 gói -> phần giảm 25.000; gói cuối nhận phần còn lại
    public void returnShareLastBagTakesRest() {
        assertEquals(m(25_000), VoucherCalculator.returnShare(m(50_000), 2, 0, m(0), 1));
        assertEquals(m(25_000), VoucherCalculator.returnShare(m(50_000), 2, 1, m(25_000), 1));
        assertEquals(m(3_333), VoucherCalculator.returnShare(m(10_000), 3, 0, m(0), 1));
        assertEquals(m(3_334), VoucherCalculator.returnShare(m(10_000), 3, 2, m(6_666), 1));
    }

    @Test  // R2: giữ 1 gói 250.000 < 500.000 -> rớt điều kiện
    public void keptBasketFails() {
        assertFalse(VoucherCalculator.compute(amount(50_000, 500_000), List.of(line(1, 1, 1, 250_000))).ok());
        // R4: đổi sang gói 250.000, giỏ sau đổi 500.000 -> vẫn đạt
        assertTrue(VoucherCalculator.compute(amount(50_000, 500_000),
                List.of(line(1, 1, 1, 250_000), line(9, 2, 1, 250_000))).ok());
    }
}
