package service.voucher;

import static service.voucher.Sql.exec;
import static service.voucher.Sql.insertId;
import static service.voucher.Sql.one;
import static service.voucher.Sql.rows;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import service.voucher.VoucherCalculator.Campaign;
import service.voucher.VoucherCalculator.Line;
import service.voucher.VoucherCalculator.Result;
import util.longdtta00178.CustomerSettings;

/**
 * Nghiệp vụ voucher dùng chung cho POS, đổi / trả, phần khách hàng.
 * Mọi hàm nhận Connection có sẵn để chạy chung transaction với bên gọi (không commit / rollback ở đây).
 * Lỗi nghiệp vụ ném IllegalArgumentException (câu báo cho nhân viên).
 */
public final class VoucherService {

    private static final Logger LOG = Logger.getLogger(VoucherService.class.getName());
    /** Bộ chữ sinh mã cá nhân: bỏ ký tự dễ nhầm 0/O, 1/I/L */
    private static final String ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private VoucherService() {}

    /** Đơn đã có mã khác: hỏi nhân viên "Thay mã cũ?" (controller trả 409 needConfirm) */
    public static class NeedReplace extends IllegalArgumentException {
        public NeedReplace(String message) { super(message); }
    }

    /* =====================================================================
       ÁP MÃ VÀO ĐƠN CHỜ
       ===================================================================== */

    /**
     * Kiểm mã theo thứ tự nghiệp vụ, đạt thì giữ mã trên đơn (HELD) và ghi phân bổ.
     * @param replace true = đơn đang có mã khác thì gỡ mã cũ, dùng mã mới
     * @return thông tin lần áp: code, campaignName, discount, basis
     */
    public static Map<String, Object> apply(Connection con, long invoiceId, String rawCode, boolean replace)
            throws SQLException {
        String code = normalize(rawCode);
        if (code.isEmpty()) throw new IllegalArgumentException("Nhập mã giảm giá");

        Map<String, Object> inv = one(con, """
                SELECT order_status, customer_id FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE
                """, invoiceId);
        if (inv == null) throw new IllegalArgumentException("Không tìm thấy đơn");
        if (!"DRAFT".equals(inv.get("orderStatus"))) {
            throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy, không áp mã được");
        }
        requireNotPaid(con, invoiceId);
        Long customerId = (Long) inv.get("customerId");

        // 1. Mã tồn tại, còn dùng được. Khóa dòng mã: 2 quầy không cùng giữ 1 mã cá nhân
        Map<String, Object> v = one(con, """
                SELECT voucher_id, campaign_id, customer_id, status, issue_reason,
                       now() >= valid_from AS started, now() < valid_until AS not_expired,
                       to_char(valid_from AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM HH24:MI') AS from_text
                FROM vouchers WHERE code = ? FOR UPDATE
                """, code);
        if (v == null) throw new IllegalArgumentException("Mã " + code + " không tồn tại");
        long voucherId = (Long) v.get("voucherId");
        switch ((String) v.get("status")) {
            case "USED" -> throw new IllegalArgumentException("Mã " + code + " đã được dùng");
            case "REVOKED" -> throw new IllegalArgumentException("Mã " + code + " đã bị thu hồi");
            default -> { }
        }

        // 2. Chiến dịch đang chạy, mã còn hạn. Khóa chiến dịch: đếm lượt không bị 2 quầy vượt cùng lúc
        int campaignId = (Integer) v.get("campaignId");
        // Mã bù (R9): cùng luật giảm của chiến dịch cũ, hạn riêng 30 ngày, không phụ thuộc trạng thái / thời gian / lượt
        // của chiến dịch cũ (thường đã kết thúc)
        boolean compensate = "COMPENSATE".equals(v.get("issueReason"));
        Map<String, Object> c = one(con, """
                SELECT campaign_name, code_type, source, status, total_limit, per_customer_limit, requires_member,
                       now() >= starts_at AS started, now() < ends_at AS not_ended
                FROM voucher_campaigns WHERE campaign_id = ? FOR UPDATE
                """, campaignId);
        if (!compensate) switch ((String) c.get("status")) {
            case "DRAFT" -> throw new IllegalArgumentException("Chương trình của mã chưa được kích hoạt");
            case "PAUSED" -> throw new IllegalArgumentException("Chương trình của mã đang tạm dừng");
            case "ENDED" -> throw new IllegalArgumentException("Chương trình của mã đã kết thúc");
            default -> { }
        }
        if (!(Boolean) v.get("started")) {
            throw new IllegalArgumentException("Mã " + code + " dùng được từ " + v.get("fromText"));
        }
        if (!compensate && !(Boolean) c.get("started")) {
            throw new IllegalArgumentException("Mã chưa tới ngày áp dụng");
        }
        if ((!compensate && !(Boolean) c.get("notEnded")) || !(Boolean) v.get("notExpired")) {
            throw new IllegalArgumentException("Mã đã hết hạn");
        }

        // 3. Mã cá nhân: đúng khách của đơn, không đang giữ ở giỏ khác
        Long owner = (Long) v.get("customerId");
        if (owner != null) {
            if (customerId == null) throw new IllegalArgumentException("Mã của thành viên, hãy gắn SĐT khách vào đơn");
            if (!owner.equals(customerId)) throw new IllegalArgumentException("Mã này thuộc thành viên khác");
            if (one(con, """
                    SELECT 1 FROM voucher_redemptions
                    WHERE voucher_id = ? AND status IN ('HELD','APPLIED') AND sales_invoice_id <> ?
                    """, voucherId, invoiceId) != null) {
                throw new IllegalArgumentException("Mã đang được giữ ở một đơn khác");
            }
        }
        // 4. Chỉ thành viên
        if (Boolean.TRUE.equals(c.get("requiresMember")) && customerId == null && !compensate) {
            throw new IllegalArgumentException("Chương trình chỉ dành cho thành viên, hãy gắn SĐT khách");
        }
        // 4b. Voucher lên hạng (mã chung theo hạng, Kai chốt 11/12): khách đạt hạng của voucher trở lên,
        //     ưu đãi hạng mới dùng được sau tier.reward_delay_days ngày kể từ lúc lên hạng (hết hạn đổi trả)
        boolean tierVoucher = !compensate && "TIER_REWARD".equals(c.get("source")) && "SHARED".equals(c.get("codeType"));
        if (tierVoucher) {
            if (customerId == null) throw new IllegalArgumentException("Voucher hạng chỉ dành cho thành viên, hãy gắn SĐT khách");
            requireTier(con, customerId, campaignId);
        }
        // 5. Giới hạn lượt
        Integer totalLimit = compensate ? null : (Integer) c.get("totalLimit");
        if (totalLimit != null && countUses(con, campaignId, null, invoiceId) >= totalLimit) {
            throw new IllegalArgumentException("Chương trình đã hết lượt dùng");
        }
        Integer perCustomer = compensate ? null : (Integer) c.get("perCustomerLimit");
        if (owner != null) {
            // 14/12 mã riêng: per_customer_limit = số lần dùng MỖI MÃ (trống = 1). Mã bù luôn 1 lần.
            int limit = compensate || perCustomer == null ? 1 : perCustomer;
            Map<String, Object> u = one(con, """
                    SELECT COUNT(*)::int AS n FROM voucher_redemptions
                    WHERE voucher_id = ? AND status IN ('HELD','APPLIED') AND sales_invoice_id <> ?
                    """, voucherId, invoiceId);
            if ((Integer) u.get("n") >= limit) {
                throw new IllegalArgumentException("Mã " + code + " đã dùng hết " + limit + " lần");
            }
            perCustomer = null;                                   // không đếm theo cả chiến dịch nữa
        }
        if (perCustomer != null) {
            if (customerId == null) throw new IllegalArgumentException("Chương trình giới hạn lượt theo khách, hãy gắn SĐT");
            if (countUses(con, campaignId, customerId, invoiceId, tierVoucher) >= perCustomer) {
                throw new IllegalArgumentException(tierVoucher
                        ? "Khách đã dùng hết " + perCustomer + " lượt của voucher hạng này trong kỳ 6 tháng"
                        : "Khách đã dùng hết lượt của chương trình này");
            }
        }
        // 6. Đơn đã có mã khác
        Map<String, Object> held = one(con, """
                SELECT vr.redemption_id, vr.voucher_id, v.code FROM voucher_redemptions vr
                JOIN vouchers v ON v.voucher_id = vr.voucher_id
                WHERE vr.sales_invoice_id = ? AND vr.status = 'HELD'
                """, invoiceId);
        if (held != null && !replace && !held.get("voucherId").equals(voucherId)) {
            throw new NeedReplace("Đơn đang dùng mã " + held.get("code") + ". Thay bằng mã " + code + "?");
        }
        // 7. Tính tiền giảm
        List<Line> basket = basket(con, invoiceId);
        if (basket.isEmpty()) throw new IllegalArgumentException("Đơn chưa có hàng, thêm hàng trước khi nhập mã");
        Result r = VoucherCalculator.compute(campaign(con, campaignId), basket);
        if (!r.ok()) throw new IllegalArgumentException(r.reason());

        if (held != null) release(con, (Long) held.get("redemptionId"), "Thay bằng mã " + code);
        long redemptionId = insertId(con, """
                INSERT INTO voucher_redemptions (voucher_id, sales_invoice_id, customer_id, basis_amount, discount_amount)
                VALUES (?, ?, ?, ?, ?) RETURNING redemption_id
                """, voucherId, invoiceId, customerId, r.basis(), r.discount());
        writeAllocations(con, redemptionId, basket, r);
        setDiscount(con, invoiceId, r.discount());
        cancelPendingQr(con, invoiceId);
        updateReclaim(con, invoiceId);

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("campaignName", c.get("campaignName"));
        out.put("discount", r.discount());
        out.put("basis", r.basis());
        return out;
    }

    /** Xem trước: chạy đủ bước kiểm như áp mã nhưng không lưu (nơi gọi rollback). */
    public static Map<String, Object> preview(Connection con, long invoiceId, String code) throws SQLException {
        return apply(con, invoiceId, code, true);
    }

    /** Gỡ mã khỏi đơn chờ */
    public static void remove(Connection con, long invoiceId) throws SQLException {
        Map<String, Object> inv = one(con,
                "SELECT order_status FROM sales_invoices WHERE sales_invoice_id = ? FOR UPDATE", invoiceId);
        if (inv == null) throw new IllegalArgumentException("Không tìm thấy đơn");
        if (!"DRAFT".equals(inv.get("orderStatus"))) {
            throw new IllegalArgumentException("Đơn đã xác nhận hoặc đã hủy, không gỡ mã được");
        }
        requireNotPaid(con, invoiceId);
        Map<String, Object> held = one(con,
                "SELECT redemption_id FROM voucher_redemptions WHERE sales_invoice_id = ? AND status = 'HELD'", invoiceId);
        if (held == null) return;
        release(con, (Long) held.get("redemptionId"), "Nhân viên gỡ mã");
        setDiscount(con, invoiceId, BigDecimal.ZERO);
        cancelPendingQr(con, invoiceId);
    }

    /* =====================================================================
       ĐIỂM NỐI PHẦN BÁN HÀNG
       ===================================================================== */

    /**
     * Giỏ đơn chờ vừa đổi (thêm / bớt / xóa hàng): tính lại tiền giảm.
     * Không còn đạt điều kiện thì gỡ mã (RELEASED) và trả câu báo; còn đạt trả null.
     * Đơn đổi hàng: tính lại phần ưu đãi phải thu hồi (discount_reclaim).
     */
    public static String onDraftChanged(Connection con, long invoiceId) throws SQLException {
        String note = null;
        Map<String, Object> held = one(con, """
                SELECT vr.redemption_id, vr.discount_amount, v.code, v.campaign_id
                FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                WHERE vr.sales_invoice_id = ? AND vr.status = 'HELD'
                """, invoiceId);
        if (held != null) {
            long redemptionId = (Long) held.get("redemptionId");
            List<Line> basket = basket(con, invoiceId);
            Result r = basket.isEmpty()
                    ? new Result(false, "Đơn không còn hàng", BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, Map.of())
                    : VoucherCalculator.compute(campaign(con, (Integer) held.get("campaignId")), basket);
            if (!r.ok()) {
                release(con, redemptionId, "Tự gỡ: " + r.reason());
                setDiscount(con, invoiceId, BigDecimal.ZERO);
                note = "Đã gỡ mã " + held.get("code") + ": " + r.reason();
            } else {
                exec(con, """
                        UPDATE voucher_redemptions SET basis_amount = ?, discount_amount = ?, updated_at = now()
                        WHERE redemption_id = ?
                        """, r.basis(), r.discount(), redemptionId);
                exec(con, "DELETE FROM voucher_line_allocations WHERE redemption_id = ?", redemptionId);
                writeAllocations(con, redemptionId, basket, r);
                setDiscount(con, invoiceId, r.discount());
            }
        }
        updateReclaim(con, invoiceId);
        return note;
    }

    /**
     * Xác nhận đơn (gọi trong transaction xác nhận, TRƯỚC khi tính tiền phải thu):
     * kiểm lại điều kiện, lần áp HELD -> APPLIED, mã cá nhân -> USED.
     * Đơn đổi: ghi kết quả thu hồi ưu đãi lên phiếu đổi.
     */
    public static void onInvoiceConfirmed(Connection con, long invoiceId) throws SQLException {
        Map<String, Object> held = one(con, """
                SELECT vr.redemption_id, v.voucher_id, v.code, v.customer_id, v.campaign_id
                FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                WHERE vr.sales_invoice_id = ? AND vr.status = 'HELD'
                FOR UPDATE OF vr, v
                """, invoiceId);
        if (held != null) {
            Result r = VoucherCalculator.compute(campaign(con, (Integer) held.get("campaignId")), basket(con, invoiceId));
            if (!r.ok()) {
                throw new IllegalArgumentException("Mã " + held.get("code") + " không còn đạt điều kiện ("
                        + r.reason() + "). Gỡ mã rồi xác nhận lại.");
            }
            onDraftChanged(con, invoiceId);                       // chốt số giảm theo giỏ cuối cùng
            exec(con, "UPDATE voucher_redemptions SET status = 'APPLIED', updated_at = now() WHERE redemption_id = ?",
                    held.get("redemptionId"));
            if (held.get("customerId") != null) {
                // Chỉ mã còn ACTIVE. Mã bị thu hồi lúc đang giữ ở đơn chờ vẫn REVOKED (đơn đó vẫn được giảm, xem
                // VoucherAdmin.revoke); đổi sang USED sẽ vi phạm ck_v_revoked và làm hỏng việc xác nhận / SePay tự xác nhận.
                // 14/12 mã dùng nhiều lần: chỉ chuyển USED khi đã đủ số lần dùng của mã
                exec(con, """
                        UPDATE vouchers v SET status = 'USED' WHERE voucher_id = ? AND status = 'ACTIVE'
                          AND (SELECT COUNT(*) FROM voucher_redemptions r WHERE r.voucher_id = v.voucher_id AND r.status = 'APPLIED')
                              >= (SELECT CASE WHEN v.issue_reason = 'COMPENSATE' THEN 1 ELSE COALESCE(c.per_customer_limit, 1) END
                                  FROM voucher_campaigns c WHERE c.campaign_id = v.campaign_id)
                        """, held.get("voucherId"));
            }
        } else {
            updateReclaim(con, invoiceId);
        }
        // Đơn đổi: phiếu đổi ghi lại có thu hồi ưu đãi không
        Map<String, Object> ex = one(con, """
                SELECT r.sales_return_id, si.discount_reclaim,
                       EXISTS (SELECT 1 FROM voucher_redemptions vr
                               WHERE vr.sales_invoice_id = r.sales_invoice_id AND vr.status = 'APPLIED') AS had_voucher
                FROM sales_returns r JOIN sales_invoices si ON si.sales_invoice_id = r.new_invoice_id
                WHERE r.new_invoice_id = ? AND r.request_type = 'EXCHANGE' AND r.status <> 'REJECTED'
                """, invoiceId);
        if (ex != null && Boolean.TRUE.equals(ex.get("hadVoucher"))) {
            BigDecimal reclaim = (BigDecimal) ex.get("discountReclaim");
            exec(con, "UPDATE sales_returns SET voucher_action = ?, voucher_clawback = ? WHERE sales_return_id = ?",
                    reclaim.signum() > 0 ? "CLAWBACK" : "KEEP", reclaim, ex.get("salesReturnId"));
        }
    }

    /** Hủy đơn chờ / tự hủy: nhả mã đang giữ */
    public static void onInvoiceCancelled(Connection con, long invoiceId) throws SQLException {
        Map<String, Object> held = one(con,
                "SELECT redemption_id FROM voucher_redemptions WHERE sales_invoice_id = ? AND status = 'HELD'", invoiceId);
        if (held == null) return;
        release(con, (Long) held.get("redemptionId"), "Đơn chờ bị hủy");
        setDiscount(con, invoiceId, BigDecimal.ZERO);
    }

    /* =====================================================================
       ĐỔI / TRẢ (chốt 10/12: pro-rata + kiểm lại điều kiện, R1–R10)
       ===================================================================== */

    /**
     * Gọi trong transaction lập phiếu đổi / trả, SAU khi ghi các dòng phiếu.
     * Ghi phần giảm của từng túi trả (sales_return_lines.discount_share) và với phiếu TRẢ:
     * kiểm giỏ khách giữ lại, ghi voucher_action / voucher_clawback (R1–R3, R8–R10).
     * Phiếu ĐỔI: phần thu hồi tính theo giỏ sau đổi khi lập đơn đổi (discount_reclaim, R4–R7).
     * Tiền hoàn của phiếu = Σ (giá gốc − phần giảm) các túi trả − voucher_clawback.
     */
    public static Map<String, Object> computeReturn(Connection con, long returnId) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("action", "NONE");
        out.put("clawback", BigDecimal.ZERO);
        Map<String, Object> sr = one(con, """
                SELECT sales_invoice_id, request_type, status FROM sales_returns WHERE sales_return_id = ?
                """, returnId);
        if (sr == null || "REJECTED".equals(sr.get("status"))) return out;
        long invoiceId = (Long) sr.get("salesInvoiceId");
        Map<String, Object> red = applied(con, invoiceId);
        if (red == null) return out;
        long redemptionId = (Long) red.get("redemptionId");

        // 1. Phần giảm của từng dòng phiếu (chia theo túi, túi cuối của dòng nhận phần còn lại)
        List<Map<String, Object>> lines = rows(con, """
                SELECT rl.return_line_id, rl.quantity, rl.item_condition, a.sales_line_id, l.unit_price
                FROM sales_return_lines rl
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                WHERE rl.sales_return_id = ? ORDER BY rl.return_line_id
                """, returnId);
        Map<Long, int[]> qtyBefore = new HashMap<>();
        Map<Long, BigDecimal> shareBefore = new HashMap<>();
        BigDecimal netResalable = BigDecimal.ZERO;
        boolean anyResalable = false;
        for (Map<String, Object> l : lines) {
            long lineId = (Long) l.get("salesLineId");
            Map<String, Object> alloc = one(con, """
                    SELECT amount, quantity FROM voucher_line_allocations WHERE redemption_id = ? AND sales_line_id = ?
                    """, redemptionId, lineId);
            if (!qtyBefore.containsKey(lineId)) {
                Map<String, Object> prev = one(con, """
                        SELECT COALESCE(SUM(rl.quantity), 0)::int AS q, COALESCE(SUM(rl.discount_share), 0) AS s
                        FROM sales_return_lines rl
                        JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
                        JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                        WHERE a.sales_line_id = ? AND r.status <> 'REJECTED' AND r.sales_return_id <> ?
                        """, lineId, returnId);
                qtyBefore.put(lineId, new int[] {(Integer) prev.get("q")});
                shareBefore.put(lineId, (BigDecimal) prev.get("s"));
            }
            int k = (Integer) l.get("quantity");
            BigDecimal share = alloc == null ? BigDecimal.ZERO : VoucherCalculator.returnShare(
                    (BigDecimal) alloc.get("amount"), (Integer) alloc.get("quantity"),
                    qtyBefore.get(lineId)[0], shareBefore.get(lineId), k);
            qtyBefore.get(lineId)[0] += k;
            shareBefore.merge(lineId, share, BigDecimal::add);
            exec(con, "UPDATE sales_return_lines SET discount_share = ? WHERE return_line_id = ?",
                    share, l.get("returnLineId"));
            if (!"DEFECTIVE".equals(l.get("itemCondition"))) {
                anyResalable = true;
                netResalable = netResalable.add(((BigDecimal) l.get("unitPrice"))
                        .multiply(BigDecimal.valueOf(k)).subtract(share));
            }
        }
        if ("EXCHANGE".equals(sr.get("requestType"))) {      // R4–R7: tính khi lập đơn đổi
            setReturnVoucher(con, returnId, "KEEP", BigDecimal.ZERO);
            out.put("action", "KEEP");
            return out;
        }

        // 2. Trả hết đơn (R3, R9)
        Map<String, Object> qty = one(con, """
                SELECT (SELECT COALESCE(SUM(quantity), 0) FROM sales_invoice_lines WHERE sales_invoice_id = ?)::int AS sold,
                       (SELECT COALESCE(SUM(rl.quantity), 0) FROM sales_return_lines rl
                          JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id
                         WHERE r.sales_invoice_id = ? AND r.status <> 'REJECTED')::int AS returned,
                       EXISTS (SELECT 1 FROM sales_return_lines rl JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id
                               WHERE r.sales_invoice_id = ? AND r.status <> 'REJECTED'
                                 AND rl.item_condition = 'DEFECTIVE') AS any_defect
                """, invoiceId, invoiceId, invoiceId);
        if ((Integer) qty.get("returned") >= (Integer) qty.get("sold")) {
            String action = restoreVoucher(con, red, Boolean.TRUE.equals(qty.get("anyDefect")), returnId);
            setReturnVoucher(con, returnId, action, BigDecimal.ZERO);
            out.put("action", action);
            return out;
        }
        // 3. Chỉ trả hàng lỗi: không truy thu (R6–R8)
        if (!anyResalable) {
            setReturnVoucher(con, returnId, "KEEP", BigDecimal.ZERO);
            out.put("action", "KEEP");
            return out;
        }
        // 4. Giỏ khách giữ lại (túi lỗi trả về vẫn coi như còn trong giỏ) còn đạt điều kiện? (R1 / R2)
        List<Line> kept = keptBasket(con, invoiceId, null);
        Result r = VoucherCalculator.compute(campaign(con, (Integer) red.get("campaignId")), kept);
        if (r.ok()) {
            setReturnVoucher(con, returnId, "KEEP", BigDecimal.ZERO);
            out.put("action", "KEEP");
            return out;
        }
        BigDecimal claw = keptDiscount(con, invoiceId, redemptionId, returnId).min(netResalable).max(BigDecimal.ZERO);
        setReturnVoucher(con, returnId, "CLAWBACK", claw);
        out.put("action", "CLAWBACK");
        out.put("clawback", claw);
        out.put("reason", r.reason());
        return out;
    }

    /** 1 dòng hàng mới của đơn đổi (xem trước): biến thể, số túi, giá gốc */
    public record NewLine(int variantId, int quantity, BigDecimal unitPrice) {}

    /**
     * Xem trước cho màn đổi / trả (không lưu): phần giảm, giá thực thu, cấn trừ, thu hồi, tiền hoàn / bù, voucher_action.
     * returnLines: allocationId -> {số túi, lỗi(0/1)}.
     * newLines: null = phiếu TRẢ; khác null = phiếu ĐỔI (rỗng = chưa chọn hàng mới, chỉ tính phần cấn trừ).
     * Khi lưu phiếu, SalesReturnDAO gọi {@link #computeReturn(Connection, long)} trong cùng transaction.
     */
    public static Map<String, Object> computeReturn(Connection con, long invoiceId, Map<Long, int[]> returnLines,
                                                    List<NewLine> newLines) throws SQLException {
        Map<String, Object> out = previewReturn(con, invoiceId, returnLines, newLines != null);
        // Số liệu trung gian: lấy ra, không trả về cho trình duyệt
        @SuppressWarnings("unchecked")
        Map<Integer, Integer> defectByVariant = (Map<Integer, Integer>) out.remove("defectByVariant");
        @SuppressWarnings("unchecked")
        Map<Integer, BigDecimal> defectShareByVariant = (Map<Integer, BigDecimal>) out.remove("defectShareByVariant");
        @SuppressWarnings("unchecked")
        Map<Long, Integer> returnedNonDefect = (Map<Long, Integer>) out.remove("returnedNonDefect");
        boolean anyResalable = Boolean.TRUE.equals(out.remove("anyResalable"));
        if (newLines == null || !Boolean.TRUE.equals(out.get("hasVoucher"))) return out;
        // Đổi hàng (R4–R7): giỏ sau đổi = túi khách giữ + túi lỗi trả + hàng mới; voucher không giảm cho hàng mới
        BigDecimal credit = (BigDecimal) out.get("net");
        BigDecimal newTotal = BigDecimal.ZERO;
        for (NewLine n : newLines) newTotal = newTotal.add(n.unitPrice().multiply(BigDecimal.valueOf(n.quantity())));
        BigDecimal reclaim = BigDecimal.ZERO, waived = BigDecimal.ZERO;
        if (newLines.isEmpty()) {
            // Lúc lập phiếu chưa chọn hàng mới: báo trước phần giảm còn lại (Y) và số sẽ thu lại nếu giỏ sau đổi rớt điều kiện
            BigDecimal kept = keptDiscount(con, invoiceId, (Long) applied(con, invoiceId).get("redemptionId"), null)
                    .subtract((BigDecimal) out.get("share")).max(BigDecimal.ZERO);
            out.put("action", "CHECK_ON_NEW_ORDER");
            out.put("credit", out.get("net"));
            out.put("discountAfter", kept);
            out.put("reclaimIfFail", anyResalable ? kept : BigDecimal.ZERO);
            return out;
        }
        // R6: túi lỗi đổi 1-1 cùng biến thể -> 0đ (phần giảm của túi lỗi do cửa hàng chịu)
        for (NewLine n : newLines) {
            int d = defectByVariant.getOrDefault(n.variantId(), 0);
            int matched = Math.min(d, n.quantity());
            if (matched > 0) {
                waived = waived.add(defectShareByVariant.get(n.variantId())
                        .multiply(BigDecimal.valueOf(matched)).divide(BigDecimal.valueOf(d), 0, java.math.RoundingMode.DOWN));
                defectByVariant.put(n.variantId(), d - matched);
            }
        }
        credit = credit.add(waived);
        if (anyResalable) {
            Map<String, Object> red = applied(con, invoiceId);
            List<Line> after = new ArrayList<>(keptBasket(con, invoiceId, returnedNonDefect));
            long fake = -1;
            for (NewLine n : newLines) {
                Map<String, Object> pv = one(con, "SELECT product_id FROM product_variants WHERE variant_id = ?", n.variantId());
                after.add(new Line(fake--, n.variantId(), pv == null ? 0 : (Integer) pv.get("productId"),
                        n.quantity(), n.unitPrice()));
            }
            Result r = VoucherCalculator.compute(campaign(con, (Integer) red.get("campaignId")), after);
            if (!r.ok()) {
                reclaim = keptDiscount(con, invoiceId, (Long) red.get("redemptionId"), null)
                        .subtract((BigDecimal) out.get("share")).max(BigDecimal.ZERO);
                out.put("reason", r.reason());
            }
        }
        BigDecimal kept = keptDiscount(con, invoiceId, (Long) applied(con, invoiceId).get("redemptionId"), null)
                .subtract((BigDecimal) out.get("share")).max(BigDecimal.ZERO);
        out.put("action", reclaim.signum() > 0 ? "CLAWBACK" : "KEEP");
        out.put("credit", credit);
        out.put("reclaim", reclaim);
        out.put("newTotal", newTotal);
        out.put("discountAfter", reclaim.signum() > 0 ? BigDecimal.ZERO : kept);   // "sau đổi: giảm Y"
        out.put("difference", newTotal.add(reclaim).subtract(credit));            // > 0 khách bù, < 0 hoàn khách
        return out;
    }

    private static Map<String, Object> previewReturn(Connection con, long invoiceId, Map<Long, int[]> bags,
                                                     boolean exchange) throws SQLException {
        Map<String, Object> out = new LinkedHashMap<>();
        Map<String, Object> red = applied(con, invoiceId);
        out.put("hasVoucher", red != null);
        if (red == null) return out;
        out.put("code", red.get("code"));
        out.put("discount", red.get("discountAmount"));
        long redemptionId = (Long) red.get("redemptionId");
        BigDecimal share = BigDecimal.ZERO, gross = BigDecimal.ZERO, netResalable = BigDecimal.ZERO;
        boolean anyResalable = false;
        Map<Long, Integer> returnedNonDefect = new HashMap<>();
        Map<Long, int[]> qtyBefore = new HashMap<>();
        Map<Long, BigDecimal> shareBefore = new HashMap<>();
        Map<Integer, Integer> defectByVariant = new HashMap<>();
        Map<Integer, BigDecimal> defectShareByVariant = new HashMap<>();
        int bagsNow = 0;
        for (Map.Entry<Long, int[]> e : bags.entrySet()) {
            Map<String, Object> l = one(con, """
                    SELECT a.sales_line_id, l.unit_price, l.variant_id FROM sales_line_allocations a
                    JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
                    WHERE a.allocation_id = ? AND l.sales_invoice_id = ?
                    """, e.getKey(), invoiceId);
            if (l == null) continue;
            long lineId = (Long) l.get("salesLineId");
            int k = e.getValue()[0];
            bagsNow += k;
            Map<String, Object> alloc = one(con,
                    "SELECT amount, quantity FROM voucher_line_allocations WHERE redemption_id = ? AND sales_line_id = ?",
                    redemptionId, lineId);
            if (!qtyBefore.containsKey(lineId)) {
                Map<String, Object> prev = one(con, """
                        SELECT COALESCE(SUM(rl.quantity), 0)::int AS q, COALESCE(SUM(rl.discount_share), 0) AS s
                        FROM sales_return_lines rl
                        JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
                        JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                        WHERE a.sales_line_id = ? AND r.status <> 'REJECTED'
                        """, lineId);
                qtyBefore.put(lineId, new int[] {(Integer) prev.get("q")});
                shareBefore.put(lineId, (BigDecimal) prev.get("s"));
            }
            BigDecimal s = alloc == null ? BigDecimal.ZERO : VoucherCalculator.returnShare(
                    (BigDecimal) alloc.get("amount"), (Integer) alloc.get("quantity"),
                    qtyBefore.get(lineId)[0], shareBefore.get(lineId), k);
            qtyBefore.get(lineId)[0] += k;
            shareBefore.merge(lineId, s, BigDecimal::add);
            BigDecimal g = ((BigDecimal) l.get("unitPrice")).multiply(BigDecimal.valueOf(k));
            share = share.add(s);
            gross = gross.add(g);
            if (e.getValue()[1] == 0) {
                anyResalable = true;
                netResalable = netResalable.add(g.subtract(s));
                returnedNonDefect.merge(lineId, k, Integer::sum);
            } else {
                defectByVariant.merge((Integer) l.get("variantId"), k, Integer::sum);
                defectShareByVariant.merge((Integer) l.get("variantId"), s, BigDecimal::add);
            }
        }
        out.put("anyResalable", anyResalable);
        out.put("returnedNonDefect", returnedNonDefect);
        out.put("defectByVariant", defectByVariant);
        out.put("defectShareByVariant", defectShareByVariant);
        out.put("gross", gross);
        out.put("share", share);
        out.put("net", gross.subtract(share));
        String action = "KEEP";
        BigDecimal claw = BigDecimal.ZERO;
        if (!exchange && anyResalable) {
            Map<String, Object> q = one(con, """
                    SELECT (SELECT COALESCE(SUM(quantity), 0) FROM sales_invoice_lines WHERE sales_invoice_id = ?)::int AS sold,
                           (SELECT COALESCE(SUM(rl.quantity), 0) FROM sales_return_lines rl
                              JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id
                             WHERE r.sales_invoice_id = ? AND r.status <> 'REJECTED')::int AS returned
                    """, invoiceId, invoiceId);
            if ((Integer) q.get("returned") + bagsNow >= (Integer) q.get("sold")) {
                action = "RESTORE";
            } else {
                Result r = VoucherCalculator.compute(campaign(con, (Integer) red.get("campaignId")),
                        keptBasket(con, invoiceId, returnedNonDefect));
                if (!r.ok()) {
                    action = "CLAWBACK";
                    claw = keptDiscount(con, invoiceId, redemptionId, null).subtract(share)
                            .min(netResalable).max(BigDecimal.ZERO);
                    out.put("reason", r.reason());
                }
            }
        }
        out.put("action", exchange ? "CHECK_ON_NEW_ORDER" : action);
        out.put("clawback", claw);
        out.put("refund", gross.subtract(share).subtract(claw).max(BigDecimal.ZERO));
        return out;
    }

    /** Chủ từ chối phiếu: hoàn tác trạng thái mã đã khôi phục / mã bù đã phát */
    public static void onReturnRejected(Connection con, long returnId) throws SQLException {
        Map<String, Object> sr = one(con, """
                SELECT sales_invoice_id, voucher_action FROM sales_returns WHERE sales_return_id = ?
                """, returnId);
        if (sr == null) return;
        String action = (String) sr.get("voucherAction");
        if ("RESTORE".equals(action) || "COMPENSATE".equals(action)) {
            Map<String, Object> red = one(con, """
                    SELECT vr.redemption_id, vr.note, v.voucher_id, v.customer_id, v.status
                    FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                    WHERE vr.sales_invoice_id = ? AND vr.status = 'RETURNED'
                    ORDER BY vr.redemption_id DESC LIMIT 1 FOR UPDATE OF vr, v
                    """, sr.get("salesInvoiceId"));
            if (red != null) {
                exec(con, "UPDATE voucher_redemptions SET status = 'APPLIED', note = NULL, updated_at = now() WHERE redemption_id = ?",
                        red.get("redemptionId"));
                boolean heldElsewhere = one(con, """
                        SELECT 1 FROM voucher_redemptions WHERE voucher_id = ? AND status IN ('HELD','APPLIED')
                          AND redemption_id <> ?
                        """, red.get("voucherId"), red.get("redemptionId")) != null;
                if (red.get("customerId") != null && "ACTIVE".equals(red.get("status")) && !heldElsewhere) {
                    exec(con, """
                            UPDATE vouchers v SET status = 'USED' WHERE voucher_id = ? AND status = 'ACTIVE'
                          AND (SELECT COUNT(*) FROM voucher_redemptions r WHERE r.voucher_id = v.voucher_id AND r.status = 'APPLIED')
                              >= (SELECT CASE WHEN v.issue_reason = 'COMPENSATE' THEN 1 ELSE COALESCE(c.per_customer_limit, 1) END
                                  FROM voucher_campaigns c WHERE c.campaign_id = v.campaign_id)
                            """, red.get("voucherId"));   // 14/12 đủ số lần dùng mới USED
                }
                String note = (String) red.get("note");
                if (note != null && note.startsWith("COMPENSATE:")) {
                    exec(con, """
                            UPDATE vouchers SET status = 'REVOKED', revoked_at = now(),
                                   revoke_note = 'Phiếu đổi / trả bị từ chối'
                            WHERE voucher_id = ? AND status = 'ACTIVE'
                            """, Long.valueOf(note.substring("COMPENSATE:".length())));
                }
            }
        }
        setReturnVoucher(con, returnId, "NONE", BigDecimal.ZERO);
        exec(con, "UPDATE sales_return_lines SET discount_share = 0 WHERE sales_return_id = ?", returnId);
    }

    /* =====================================================================
       PHÁT MÃ CÁ NHÂN (quà hạng, chào mừng, chủ phát tay, mã bù)
       ===================================================================== */

    /**
     * Phát mã cá nhân, dùng được ngay. valid_until = lúc phát + valid_days_after_issue, không quá ends_at của chiến dịch.
     * @return các mã mới
     */
    public static List<String> issuePersonal(Connection con, int campaignId, long customerId, String reason,
                                             Long tierHistoryId, Integer issuedBy, int quantity) throws SQLException {
        return issuePersonal(con, campaignId, customerId, reason, tierHistoryId, issuedBy, quantity, null);
    }

    /**
     * Phát mã cá nhân dùng được từ {@code validFrom} (null = ngay lúc phát).
     * valid_until = validFrom + valid_days_after_issue, không quá ends_at của chiến dịch.
     * @return các mã mới
     */
    public static List<String> issuePersonal(Connection con, int campaignId, long customerId, String reason,
                                             Long tierHistoryId, Integer issuedBy, int quantity,
                                             OffsetDateTime validFrom) throws SQLException {
        Map<String, Object> c = one(con, """
                SELECT code_type, status, ends_at > COALESCE(?::timestamptz, now()) AS open
                FROM voucher_campaigns WHERE campaign_id = ?
                """, validFrom, campaignId);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy chiến dịch");
        if (!"PERSONAL".equals(c.get("codeType"))) throw new IllegalArgumentException("Chiến dịch không phải loại mã cá nhân");
        if ("ENDED".equals(c.get("status")) || !(Boolean) c.get("open")) {
            throw new IllegalArgumentException("Chiến dịch đã kết thúc");
        }
        if (one(con, "SELECT 1 FROM customers WHERE customer_id = ? AND status = 'ACTIVE'", customerId) == null) {
            throw new IllegalArgumentException("Khách không tồn tại hoặc đang bị khóa");
        }
        List<String> codes = new ArrayList<>();
        for (int i = 0; i < Math.max(1, quantity); i++) {
            String code = uniqueCode(con);
            exec(con, """
                    INSERT INTO vouchers (campaign_id, code, customer_id, valid_from, valid_until, issue_reason,
                                          tier_history_id, issued_by)
                    SELECT c.campaign_id, ?, ?, f.t,
                           CASE WHEN c.valid_days_after_issue IS NULL THEN c.ends_at
                                ELSE LEAST(c.ends_at, f.t + make_interval(days => c.valid_days_after_issue)) END,
                           ?, ?::bigint, ?::int
                    FROM voucher_campaigns c, (SELECT COALESCE(?::timestamptz, now()) AS t) f
                    WHERE c.campaign_id = ?
                    """, code, customerId, reason, tierHistoryId, issuedBy, validFrom, campaignId);
            codes.add(code);
        }
        return codes;
    }

    /** Chữ ký thống nhất trong tài liệu: phát 1 mã */
    public static List<String> issuePersonal(Connection con, int campaignId, long customerId, String reason,
                                             Long tierHistoryId, Integer issuedBy) throws SQLException {
        return issuePersonal(con, campaignId, customerId, reason, tierHistoryId, issuedBy, 1);
    }

    /** Chủ phát tay cho 1 khách theo SĐT */
    public static List<String> issueByPhone(Connection con, int campaignId, String phone, int quantity, int userId)
            throws SQLException {
        Map<String, Object> c = one(con, "SELECT customer_id FROM customers WHERE phone = ? AND status = 'ACTIVE'", phone);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy thành viên có SĐT " + phone);
        return issuePersonal(con, campaignId, (Long) c.get("customerId"), "MANUAL", null, userId, quantity);
    }

    /**
     * Quà lên hạng (TierService gọi trong CÙNG transaction đổi hạng, dùng chính {@code con}, không commit / rollback).
     * <p>Phát quà của MỌI hạng từ trên hạng cũ tới hạng mới: nhảy nhiều bậc (VD Đồng lên thẳng Vàng) nhận cả quà
     * các hạng bỏ qua (Bạc) lẫn quà hạng mới (Kai chốt 11/12). Hạng thấp nhất không có quà lên hạng
     * (khách mới vào thẳng hạng đó, quà khách mới là Quà đăng ký).</p>
     * <p>Mã dùng được từ {@code usableFrom} (lúc lên hạng + 7 ngày đổi trả). Mọi mã của lần lên hạng này gắn cùng
     * historyId: trả hàng trong 7 ngày làm tụt hạng thì TierService thu hồi hết theo historyId.</p>
     * <p>Mỗi hạng không phát lại nếu 12 tháng qua khách đã nhận quà hạng đó từ một lần lên hạng chưa bị hoàn lại
     * (lần bị hoàn lại không tính); gọi lại cùng historyId cũng không phát trùng.</p>
     */
    /** @deprecated 11/12: lên hạng không phát mã riêng nữa (voucher hạng là mã chung), TierService không gọi hàm này. */
    @Deprecated
    public static void onTierUp(Connection con, long customerId, int toTierId, long historyId,
                                OffsetDateTime usableFrom) throws SQLException {
        if (usableFrom == null) usableFrom = OffsetDateTime.now();
        for (Map<String, Object> t : rows(con, """
                SELECT t.tier_id FROM membership_tiers t
                WHERE t.is_active
                  AND t.sort_order > COALESCE(
                        (SELECT f.sort_order FROM customer_tier_history h
                         JOIN membership_tiers f ON f.tier_id = h.from_tier_id WHERE h.history_id = ?),
                        (SELECT MIN(sort_order) FROM membership_tiers WHERE is_active))
                  AND t.sort_order <= (SELECT sort_order FROM membership_tiers WHERE tier_id = ?::smallint)
                ORDER BY t.sort_order
                """, historyId, toTierId)) {
            int tierId = ((Number) t.get("tierId")).intValue();
            if (tierRewarded(con, customerId, tierId, historyId)) continue;
            for (Map<String, Object> tr : rows(con, """
                    SELECT tr.campaign_id, tr.quantity FROM tier_rewards tr
                    JOIN voucher_campaigns c ON c.campaign_id = tr.campaign_id
                    WHERE tr.tier_id = ?::smallint AND tr.is_active AND c.status = 'ACTIVE' AND c.code_type = 'PERSONAL'
                      AND c.ends_at > ?::timestamptz
                    ORDER BY tr.tier_reward_id
                    """, tierId, usableFrom)) {
                issuePersonal(con, (Integer) tr.get("campaignId"), customerId, "TIER_UP", historyId, null,
                        ((Number) tr.get("quantity")).intValue(), usableFrom);
            }
        }
    }

    /**
     * Khách đã nhận quà của hạng {@code tierId}: ở chính lần lên hạng này, hoặc trong 12 tháng qua từ một lần
     * lên hạng chưa bị hoàn lại. Quà "thuộc hạng" = lần lên hạng đó tới đúng hạng này, hoặc chiến dịch đang gắn
     * vào hạng này (quà nhận bù khi nhảy bậc).
     */
    private static boolean tierRewarded(Connection con, long customerId, int tierId, long historyId) throws SQLException {
        return one(con, """
                SELECT 1 FROM vouchers v JOIN customer_tier_history h ON h.history_id = v.tier_history_id
                WHERE v.customer_id = ? AND v.issue_reason = 'TIER_UP'
                  AND (h.to_tier_id = ?::smallint
                       OR EXISTS (SELECT 1 FROM tier_rewards tr WHERE tr.campaign_id = v.campaign_id AND tr.tier_id = ?::smallint))
                  AND (v.tier_history_id = ?
                       OR (h.reverted_at IS NULL AND v.issued_at > now() - interval '12 months'))
                LIMIT 1
                """, customerId, tierId, tierId, historyId) != null;
    }

    /** Quà chào mừng khi khách đăng ký. Lỗi không làm hỏng việc đăng ký (savepoint). */
    public static void issueWelcome(Connection con, long customerId) {
        java.sql.Savepoint sp = null;
        try {
            sp = con.setSavepoint();
            for (Map<String, Object> c : rows(con, """
                    SELECT campaign_id FROM voucher_campaigns
                    WHERE source = 'WELCOME' AND status = 'ACTIVE' AND code_type = 'PERSONAL'
                      AND now() BETWEEN starts_at AND ends_at
                    """)) {
                issuePersonal(con, (Integer) c.get("campaignId"), customerId, "WELCOME", null, null, 1);
            }
            con.releaseSavepoint(sp);
        } catch (SQLException | RuntimeException e) {
            LOG.log(Level.WARNING, "Không phát được voucher chào mừng cho khách " + customerId, e);
            try {
                if (sp != null) con.rollback(sp);
            } catch (SQLException ignored) { /* transaction của nơi gọi tự xử lý */ }
        }
    }

    /* =====================================================================
       ĐỌC
       ===================================================================== */

    /** Mã đang giữ / đã dùng trên đơn (null nếu không có) */
    public static Map<String, Object> invoiceVoucher(Connection con, long invoiceId) throws SQLException {
        return one(con, """
                SELECT v.code, c.campaign_name, vr.discount_amount, vr.status, v.customer_id IS NOT NULL AS personal
                FROM voucher_redemptions vr
                JOIN vouchers v          ON v.voucher_id = vr.voucher_id
                JOIN voucher_campaigns c ON c.campaign_id = v.campaign_id
                WHERE vr.sales_invoice_id = ? AND vr.status IN ('HELD','APPLIED','RETURNED')
                ORDER BY (vr.status = 'RETURNED'), vr.redemption_id DESC LIMIT 1
                """, invoiceId);
    }

    /**
     * Mã cá nhân khách của đơn (POS bấm chọn). Mã chưa tới valid_from (quà lên hạng đang khóa 7 ngày) vẫn trả về
     * với locked = true và from_text "dd/MM HH:mm" để POS hiện dạng khóa, không cho bấm.
     */
    public static List<Map<String, Object>> codesForInvoice(Connection con, long invoiceId) throws SQLException {
        return rows(con, """
                SELECT v.code, c.campaign_name, c.discount_type, c.discount_value, c.max_discount, c.min_order,
                       v.valid_from, v.valid_until, v.valid_from > now() AS locked,
                       to_char(v.valid_from AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM HH24:MI') AS from_text
                FROM sales_invoices si
                JOIN vouchers v          ON v.customer_id = si.customer_id
                JOIN voucher_campaigns c ON c.campaign_id = v.campaign_id
                WHERE si.sales_invoice_id = ? AND v.status = 'ACTIVE' AND now() < v.valid_until
                  AND (v.issue_reason = 'COMPENSATE' OR (c.status = 'ACTIVE' AND now() BETWEEN c.starts_at AND c.ends_at))
                  AND NOT EXISTS (SELECT 1 FROM voucher_redemptions vr WHERE vr.voucher_id = v.voucher_id
                                  AND vr.status IN ('HELD','APPLIED') AND vr.sales_invoice_id <> si.sales_invoice_id)
                UNION ALL
                -- Voucher hạng (mã chung): khách đã hưởng hạng của voucher trở lên, còn lượt trong kỳ 6 tháng
                SELECT v.code, c.campaign_name, c.discount_type, c.discount_value, c.max_discount, c.min_order,
                       v.valid_from, v.valid_until, false AS locked, NULL AS from_text
                FROM sales_invoices si
                JOIN voucher_campaigns c ON c.source = 'TIER_REWARD' AND c.code_type = 'SHARED' AND c.status = 'ACTIVE'
                                        AND now() BETWEEN c.starts_at AND c.ends_at
                JOIN vouchers v          ON v.campaign_id = c.campaign_id AND v.customer_id IS NULL AND v.status = 'ACTIVE'
                                        AND now() BETWEEN v.valid_from AND v.valid_until
                WHERE si.sales_invoice_id = ? AND si.customer_id IS NOT NULL
                  AND fn_customer_benefit_order(si.customer_id) >= (SELECT MIN(t.sort_order) FROM tier_rewards tr
                        JOIN membership_tiers t ON t.tier_id = tr.tier_id WHERE tr.campaign_id = c.campaign_id)
                  AND (c.per_customer_limit IS NULL OR c.per_customer_limit > (
                        SELECT COUNT(*) FROM voucher_redemptions vr JOIN vouchers v2 ON v2.voucher_id = vr.voucher_id
                        WHERE v2.campaign_id = c.campaign_id AND vr.customer_id = si.customer_id
                          AND vr.status IN ('HELD','APPLIED') AND vr.sales_invoice_id <> si.sales_invoice_id
                          AND vr.created_at >= COALESCE(fn_tier_period_start(), '-infinity'::timestamptz)))
                UNION ALL
                -- 12/12 Quà ngày lễ (mã chung): mọi thành viên, mỗi khách 1 lượt
                SELECT v.code, c.campaign_name, c.discount_type, c.discount_value, c.max_discount, c.min_order,
                       v.valid_from, v.valid_until, false AS locked, NULL AS from_text
                FROM sales_invoices si
                JOIN voucher_campaigns c ON c.source = 'HOLIDAY' AND c.code_type = 'SHARED' AND c.status = 'ACTIVE'
                                        AND now() BETWEEN c.starts_at AND c.ends_at
                JOIN vouchers v          ON v.campaign_id = c.campaign_id AND v.customer_id IS NULL AND v.status = 'ACTIVE'
                                        AND now() BETWEEN v.valid_from AND v.valid_until
                WHERE si.sales_invoice_id = ? AND si.customer_id IS NOT NULL
                  AND COALESCE(c.per_customer_limit, 1) > (
                        SELECT COUNT(*) FROM voucher_redemptions vr JOIN vouchers v2 ON v2.voucher_id = vr.voucher_id
                        WHERE v2.campaign_id = c.campaign_id AND vr.customer_id = si.customer_id
                          AND vr.status IN ('HELD','APPLIED') AND vr.sales_invoice_id <> si.sales_invoice_id)
                ORDER BY 9, 8, 1
                """, invoiceId, invoiceId, invoiceId);
    }

    /**
     * Trang thành viên: "Ưu đãi của tôi" = mã riêng của khách + voucher hạng (mã chung) khách đủ hạng dùng.
     * Voucher hạng: hạng hiện tại đủ nhưng chưa qua thời hạn đổi trả -> LOCKED, dùng được từ tier_since + reward_delay_days.
     */
    public static List<Map<String, Object>> customerVouchers(Connection con, long customerId) throws SQLException {
        return rows(con, """
                SELECT * FROM (
                SELECT v.code, c.campaign_name, c.discount_type, c.discount_value, c.max_discount, c.min_order,
                       c.scope, gv.variant_name AS gift_variant_name, c.gift_quantity,
                       v.valid_from, v.valid_until, v.issue_reason, v.revoke_note,
                       CASE WHEN v.status = 'ACTIVE' AND (v.valid_until <= now()
                                 OR (c.ends_at <= now() AND v.issue_reason <> 'COMPENSATE')) THEN 'EXPIRED'
                            WHEN v.status = 'ACTIVE' AND v.valid_from > now() THEN 'LOCKED'
                            ELSE v.status END AS status,
                       (SELECT si.invoice_no FROM voucher_redemptions vr JOIN sales_invoices si
                          ON si.sales_invoice_id = vr.sales_invoice_id
                         WHERE vr.voucher_id = v.voucher_id AND vr.status = 'APPLIED' LIMIT 1) AS used_invoice_no,
                       NULL::varchar AS tier_name, NULL::int AS uses_left, v.voucher_id AS sort_id
                FROM vouchers v
                JOIN voucher_campaigns c ON c.campaign_id = v.campaign_id
                LEFT JOIN product_variants gv ON gv.variant_id = c.gift_variant_id
                WHERE v.customer_id = ?
                UNION ALL
                SELECT v.code, c.campaign_name, c.discount_type, c.discount_value, c.max_discount, c.min_order,
                       c.scope, gv.variant_name, c.gift_quantity,
                       CASE WHEN x.benefit >= x.need THEN v.valid_from
                            ELSE cu.tier_since + make_interval(days => x.delay) END,
                       LEAST(v.valid_until, c.ends_at), 'TIER' AS issue_reason, NULL,
                       CASE WHEN x.benefit >= x.need THEN 'ACTIVE' ELSE 'LOCKED' END,
                       NULL, x.need_name,
                       CASE WHEN c.per_customer_limit IS NULL THEN NULL ELSE GREATEST(c.per_customer_limit - (
                            SELECT COUNT(*) FROM voucher_redemptions vr JOIN vouchers v2 ON v2.voucher_id = vr.voucher_id
                            WHERE v2.campaign_id = c.campaign_id AND vr.customer_id = cu.customer_id
                              AND vr.status IN ('HELD','APPLIED')
                              AND vr.created_at >= COALESCE(fn_tier_period_start(), '-infinity'::timestamptz)), 0)::int END,
                       v.voucher_id
                FROM customers cu
                LEFT JOIN membership_tiers ct ON ct.tier_id = cu.tier_id
                JOIN voucher_campaigns c ON c.source = 'TIER_REWARD' AND c.code_type = 'SHARED' AND c.status = 'ACTIVE'
                                        AND now() BETWEEN c.starts_at AND c.ends_at
                JOIN vouchers v ON v.campaign_id = c.campaign_id AND v.customer_id IS NULL AND v.status = 'ACTIVE'
                               AND now() BETWEEN v.valid_from AND v.valid_until
                LEFT JOIN product_variants gv ON gv.variant_id = c.gift_variant_id
                CROSS JOIN LATERAL (
                    SELECT fn_customer_benefit_order(cu.customer_id) AS benefit,
                           (SELECT MIN(nt.sort_order) FROM tier_rewards tr JOIN membership_tiers nt ON nt.tier_id = tr.tier_id
                             WHERE tr.campaign_id = c.campaign_id) AS need,
                           (SELECT nt.tier_name FROM tier_rewards tr JOIN membership_tiers nt ON nt.tier_id = tr.tier_id
                             WHERE tr.campaign_id = c.campaign_id ORDER BY nt.sort_order LIMIT 1) AS need_name,
                           COALESCE((SELECT NULLIF(setting_value, '')::int FROM system_settings
                                     WHERE setting_key = 'tier.reward_delay_days'), 7) AS delay) x
                WHERE cu.customer_id = ? AND x.need IS NOT NULL AND ct.sort_order >= x.need
                UNION ALL
                -- 12/12 Quà ngày lễ (mã chung cho mọi thành viên, mỗi khách 1 lượt)
                SELECT v.code, c.campaign_name, c.discount_type, c.discount_value, c.max_discount, c.min_order,
                       c.scope, NULL, c.gift_quantity, v.valid_from, LEAST(v.valid_until, c.ends_at), 'HOLIDAY', NULL,
                       CASE WHEN u.used >= COALESCE(c.per_customer_limit, 1) THEN 'USED' ELSE 'ACTIVE' END,
                       u.invoice_no, NULL, GREATEST(COALESCE(c.per_customer_limit, 1) - u.used, 0)::int, v.voucher_id
                FROM customers cu
                JOIN voucher_campaigns c ON c.source = 'HOLIDAY' AND c.code_type = 'SHARED' AND c.status = 'ACTIVE'
                                        AND now() BETWEEN c.starts_at AND c.ends_at
                JOIN vouchers v ON v.campaign_id = c.campaign_id AND v.customer_id IS NULL AND v.status = 'ACTIVE'
                               AND now() BETWEEN v.valid_from AND v.valid_until
                CROSS JOIN LATERAL (
                    SELECT COUNT(*) AS used, MAX(si.invoice_no) AS invoice_no
                    FROM voucher_redemptions vr JOIN vouchers v2 ON v2.voucher_id = vr.voucher_id
                    JOIN sales_invoices si ON si.sales_invoice_id = vr.sales_invoice_id
                    WHERE v2.campaign_id = c.campaign_id AND vr.customer_id = cu.customer_id
                      AND vr.status IN ('HELD','APPLIED')) u
                WHERE cu.customer_id = ? AND cu.status = 'ACTIVE'
                ) q
                ORDER BY (q.status IN ('ACTIVE','LOCKED') AND q.valid_until > now()) DESC, (q.valid_from > now()),
                         q.valid_until, q.sort_id DESC
                """, customerId, customerId, customerId);
    }

    /* =====================================================================
       HÀM PHỤ
       ===================================================================== */

    public static String normalize(String raw) {
        return raw == null ? "" : raw.replaceAll("\\s+", "").toUpperCase();
    }

    /** Tiền giảm tối đa của Mức của hạng mà voucher theo hạng gắn vào (null = không phải voucher hạng / chưa đặt) */
    private static BigDecimal tierCapAmount(Connection con, int campaignId) throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT (to_jsonb(t) ->> 'max_discount_amount')::numeric AS cap
                FROM voucher_campaigns c
                JOIN tier_rewards tr ON tr.campaign_id = c.campaign_id
                JOIN membership_tiers t ON t.tier_id = tr.tier_id
                WHERE c.campaign_id = ? AND c.source = 'TIER_REWARD' AND c.code_type = 'SHARED'
                ORDER BY t.sort_order LIMIT 1
                """, campaignId);
        return m == null ? null : (BigDecimal) m.get("cap");
    }

    /** Luật giảm của chiến dịch cho VoucherCalculator */
    public static Campaign campaign(Connection con, int campaignId) throws SQLException {
        Map<String, Object> c = one(con, """
                SELECT discount_type, discount_value, max_discount, gift_variant_id, gift_quantity, min_order, scope
                FROM voucher_campaigns WHERE campaign_id = ?
                """, campaignId);
        Set<Integer> products = new HashSet<>(), variants = new HashSet<>();
        for (Map<String, Object> t : rows(con,
                "SELECT product_id, variant_id FROM voucher_campaign_targets WHERE campaign_id = ?", campaignId)) {
            if (t.get("productId") != null) products.add((Integer) t.get("productId"));
            if (t.get("variantId") != null) variants.add((Integer) t.get("variantId"));
        }
        Number gq = (Number) c.get("giftQuantity");
        // Voucher theo hạng: tiền giảm mỗi lần không vượt "tiền giảm tối đa" của Mức của hạng (hạng gắn với voucher),
        // áp cả voucher % lẫn voucher tiền. VD hạng Đồng tối đa 30.000đ, voucher 5% trên đơn 1 triệu (50.000đ) -> giảm 30.000đ.
        BigDecimal value = (BigDecimal) c.get("discountValue"), maxDiscount = (BigDecimal) c.get("maxDiscount");
        BigDecimal cap = tierCapAmount(con, campaignId);
        if (cap != null) {
            if ("PERCENT".equals(c.get("discountType"))) {
                maxDiscount = maxDiscount == null ? cap : maxDiscount.min(cap);
            } else if ("AMOUNT".equals(c.get("discountType")) && value != null) {
                value = value.min(cap);
            }
        }
        return new Campaign((String) c.get("discountType"), value,
                maxDiscount, (Integer) c.get("giftVariantId"), gq == null ? 0 : gq.intValue(),
                (BigDecimal) c.get("minOrder"), (String) c.get("scope"), products, variants);
    }

    /** Các dòng hiện có của đơn */
    static List<Line> basket(Connection con, long invoiceId) throws SQLException {
        List<Line> list = new ArrayList<>();
        for (Map<String, Object> m : rows(con, """
                SELECT l.sales_line_id, l.variant_id, v.product_id, l.quantity, l.unit_price
                FROM sales_invoice_lines l JOIN product_variants v ON v.variant_id = l.variant_id
                WHERE l.sales_invoice_id = ? AND l.quantity > 0 ORDER BY l.sales_line_id
                """, invoiceId)) {
            list.add(toLine(m, (Integer) m.get("quantity")));
        }
        return list;
    }

    private static Line toLine(Map<String, Object> m, int qty) {
        return new Line((Long) m.get("salesLineId"), (Integer) m.get("variantId"), (Integer) m.get("productId"),
                qty, (BigDecimal) m.get("unitPrice"));
    }

    /**
     * Giỏ khách giữ lại của đơn gốc: số túi bán − túi KHÔNG lỗi đã trả (phiếu chưa bị từ chối).
     * extraReturned: túi không lỗi định trả thêm (xem trước), theo sales_line_id.
     */
    private static List<Line> keptBasket(Connection con, long invoiceId, Map<Long, Integer> extraReturned)
            throws SQLException {
        List<Line> list = new ArrayList<>();
        for (Map<String, Object> m : rows(con, """
                SELECT l.sales_line_id, l.variant_id, v.product_id, l.unit_price,
                       l.quantity - COALESCE((SELECT SUM(rl.quantity) FROM sales_return_lines rl
                                               JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
                                               JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                                              WHERE a.sales_line_id = l.sales_line_id AND r.status <> 'REJECTED'
                                                AND rl.item_condition <> 'DEFECTIVE'), 0)::int AS kept
                FROM sales_invoice_lines l JOIN product_variants v ON v.variant_id = l.variant_id
                WHERE l.sales_invoice_id = ? ORDER BY l.sales_line_id
                """, invoiceId)) {
            int kept = (Integer) m.get("kept");
            if (extraReturned != null) kept -= extraReturned.getOrDefault((Long) m.get("salesLineId"), 0);
            if (kept > 0) list.add(toLine(m, kept));
        }
        return list;
    }

    /**
     * Phần giảm còn nằm trên túi khách giữ lại = tổng giảm − phần giảm đã gán cho túi trả (mọi phiếu chưa từ chối)
     * − tiền ưu đãi đã thu hồi ở các phiếu khác.
     */
    private static BigDecimal keptDiscount(Connection con, long invoiceId, long redemptionId, Long exceptReturnId)
            throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT (SELECT discount_amount FROM voucher_redemptions WHERE redemption_id = ?)
                     - (SELECT COALESCE(SUM(rl.discount_share), 0) FROM sales_return_lines rl
                          JOIN sales_returns r ON r.sales_return_id = rl.sales_return_id
                         WHERE r.sales_invoice_id = ? AND r.status <> 'REJECTED')
                     - (SELECT COALESCE(SUM(r.voucher_clawback), 0) FROM sales_returns r
                         WHERE r.sales_invoice_id = ? AND r.status <> 'REJECTED' AND r.sales_return_id <> ?) AS v
                """, redemptionId, invoiceId, invoiceId, exceptReturnId == null ? -1L : exceptReturnId);
        return ((BigDecimal) m.get("v")).max(BigDecimal.ZERO);
    }

    /** Lần áp APPLIED của đơn (kèm campaign_id) */
    private static Map<String, Object> applied(Connection con, long invoiceId) throws SQLException {
        return one(con, """
                SELECT vr.redemption_id, vr.discount_amount, v.voucher_id, v.code, v.customer_id, v.campaign_id,
                       v.valid_until > now() AS still_valid
                FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                WHERE vr.sales_invoice_id = ? AND vr.status = 'APPLIED'
                FOR UPDATE OF vr
                """, invoiceId);
    }

    /** Trả hết đơn: lần áp không còn tính lượt; mã cá nhân về ACTIVE nếu còn hạn, hết hạn + hàng lỗi thì phát mã bù */
    private static String restoreVoucher(Connection con, Map<String, Object> red, boolean defect, long returnId)
            throws SQLException {
        long redemptionId = (Long) red.get("redemptionId");
        exec(con, "UPDATE voucher_redemptions SET status = 'RETURNED', note = ?, updated_at = now() WHERE redemption_id = ?",
                "Trả hết đơn, phiếu #" + returnId, redemptionId);
        Long owner = (Long) red.get("customerId");
        if (owner == null) return "RESTORE";                               // mã chung: chỉ trả lại lượt
        if (Boolean.TRUE.equals(red.get("stillValid"))) {
            exec(con, "UPDATE vouchers SET status = 'ACTIVE' WHERE voucher_id = ? AND status = 'USED'", red.get("voucherId"));
            return "RESTORE";
        }
        if (!defect) return "KEEP";
        String code = uniqueCode(con);
        long newId = insertId(con, """
                INSERT INTO vouchers (campaign_id, code, customer_id, valid_from, valid_until, issue_reason)
                VALUES (?, ?, ?, now(), now() + interval '30 days', 'COMPENSATE') RETURNING voucher_id
                """, red.get("campaignId"), code, owner);
        exec(con, "UPDATE voucher_redemptions SET note = ? WHERE redemption_id = ?", "COMPENSATE:" + newId, redemptionId);
        return "COMPENSATE";
    }

    private static void setReturnVoucher(Connection con, long returnId, String action, BigDecimal clawback)
            throws SQLException {
        exec(con, "UPDATE sales_returns SET voucher_action = ?, voucher_clawback = ? WHERE sales_return_id = ?",
                action, clawback, returnId);
    }

    /**
     * Đơn đổi (R4, R5): giỏ sau đổi = túi khách giữ của đơn gốc + hàng mới (giá gốc). Không còn đạt điều kiện
     * thì thu lại phần giảm của túi giữ lại vào discount_reclaim của đơn đổi. Hàng lỗi không truy thu (R7).
     */
    private static void updateReclaim(Connection con, long invoiceId) throws SQLException {
        Map<String, Object> ex = one(con, """
                SELECT r.sales_return_id, r.sales_invoice_id, si.discount_reclaim, si.order_status,
                       EXISTS (SELECT 1 FROM sales_return_lines rl WHERE rl.sales_return_id = r.sales_return_id
                                 AND rl.item_condition <> 'DEFECTIVE') AS any_resalable
                FROM sales_returns r JOIN sales_invoices si ON si.sales_invoice_id = r.new_invoice_id
                WHERE r.new_invoice_id = ? AND r.request_type = 'EXCHANGE' AND r.status <> 'REJECTED'
                """, invoiceId);
        if (ex == null || !"DRAFT".equals(ex.get("orderStatus"))) return;
        BigDecimal reclaim = BigDecimal.ZERO;
        long origId = (Long) ex.get("salesInvoiceId");
        Map<String, Object> red = applied(con, origId);
        BigDecimal waived = red == null ? BigDecimal.ZERO
                : waiveDefectOneForOne(con, (Long) ex.get("salesReturnId"), (Long) red.get("redemptionId"), invoiceId);
        if (red != null && Boolean.TRUE.equals(ex.get("anyResalable"))) {
            List<Line> after = new ArrayList<>(keptBasket(con, origId, null));
            after.addAll(basket(con, invoiceId));
            Result r = VoucherCalculator.compute(campaign(con, (Integer) red.get("campaignId")), after);
            if (!r.ok()) {
                // phần giảm cửa hàng chịu ở túi lỗi đổi 1-1 (R6) không tính là "phần giảm của túi giữ lại"
                reclaim = keptDiscount(con, origId, (Long) red.get("redemptionId"), (Long) ex.get("salesReturnId"))
                        .subtract(waived).max(BigDecimal.ZERO);
            }
        }
        if (reclaim.compareTo((BigDecimal) ex.get("discountReclaim")) != 0) {
            exec(con, "UPDATE sales_invoices SET discount_reclaim = ? WHERE sales_invoice_id = ?", reclaim, invoiceId);
        }
    }

    /**
     * R6: túi lỗi đổi 1-1 sang CÙNG biến thể -> khách trả 0đ. Cấn trừ của túi đó tính theo giá gốc, tức phần giảm
     * của túi (sales_return_lines.discount_share) về 0 và cửa hàng chịu phần này như chi phí hàng lỗi.
     * Túi lỗi đổi sang món khác (R7) giữ nguyên phần giảm (cấn trừ = giá thực thu).
     * Tính lại mỗi lần đơn đổi thay đổi hàng. Trả về tổng phần giảm đã miễn.
     */
    private static BigDecimal waiveDefectOneForOne(Connection con, long returnId, long redemptionId, long newInvoiceId)
            throws SQLException {
        Map<Integer, Integer> newQty = new HashMap<>();
        for (Map<String, Object> m : rows(con, """
                SELECT variant_id, SUM(quantity)::int AS q FROM sales_invoice_lines WHERE sales_invoice_id = ? GROUP BY variant_id
                """, newInvoiceId)) {
            newQty.put((Integer) m.get("variantId"), (Integer) m.get("q"));
        }
        BigDecimal waived = BigDecimal.ZERO;
        for (Map<String, Object> l : rows(con, """
                SELECT rl.return_line_id, rl.quantity, rl.discount_share, a.sales_line_id, l.variant_id
                FROM sales_return_lines rl
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                JOIN sales_invoice_lines l    ON l.sales_line_id = a.sales_line_id
                WHERE rl.sales_return_id = ? AND rl.item_condition = 'DEFECTIVE' ORDER BY rl.return_line_id
                """, returnId)) {
            int k = (Integer) l.get("quantity");
            int variant = (Integer) l.get("variantId");
            BigDecimal full = fullShare(con, redemptionId, (Long) l.get("salesLineId"), returnId, k);
            int matched = Math.min(k, newQty.getOrDefault(variant, 0));
            newQty.merge(variant, -matched, Integer::sum);
            BigDecimal free = full.multiply(BigDecimal.valueOf(matched))
                    .divide(BigDecimal.valueOf(k), 0, java.math.RoundingMode.DOWN);
            BigDecimal share = full.subtract(free);
            if (share.compareTo((BigDecimal) l.get("discountShare")) != 0) {
                exec(con, "UPDATE sales_return_lines SET discount_share = ? WHERE return_line_id = ?",
                        share, l.get("returnLineId"));
            }
            waived = waived.add(free);
        }
        return waived;
    }

    /** Phần giảm đầy đủ của k túi trả (trước khi miễn R6), tính như lúc lập phiếu */
    private static BigDecimal fullShare(Connection con, long redemptionId, long salesLineId, long returnId, int k)
            throws SQLException {
        Map<String, Object> alloc = one(con,
                "SELECT amount, quantity FROM voucher_line_allocations WHERE redemption_id = ? AND sales_line_id = ?",
                redemptionId, salesLineId);
        if (alloc == null) return BigDecimal.ZERO;
        Map<String, Object> prev = one(con, """
                SELECT COALESCE(SUM(rl.quantity), 0)::int AS q, COALESCE(SUM(rl.discount_share), 0) AS s
                FROM sales_return_lines rl
                JOIN sales_returns r          ON r.sales_return_id = rl.sales_return_id
                JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
                WHERE a.sales_line_id = ? AND r.status <> 'REJECTED' AND r.sales_return_id < ?
                """, salesLineId, returnId);
        return VoucherCalculator.returnShare((BigDecimal) alloc.get("amount"), (Integer) alloc.get("quantity"),
                (Integer) prev.get("q"), (BigDecimal) prev.get("s"), k);
    }

    /**
     * Đơn chờ đã thu tiền (VD khách chuyển khoản SePay 1 phần) thì không áp / thay / gỡ mã nữa:
     * đổi tiền giảm lúc này làm số đã thu lệch với số phải thu (có thể thu thừa mà không có chỗ hoàn).
     */
    private static void requireNotPaid(Connection con, long invoiceId) throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT COALESCE(SUM(CASE WHEN payment_kind = 'CHARGE' THEN amount ELSE -amount END), 0) AS paid
                FROM payments WHERE sales_invoice_id = ? AND status = 'SUCCESS'
                """, invoiceId);
        BigDecimal paid = m == null ? BigDecimal.ZERO : (BigDecimal) m.get("paid");
        if (paid != null && paid.signum() > 0) {
            throw new IllegalArgumentException("Đơn đã thu " + VoucherCalculator.money(paid)
                    + ", không đổi mã giảm giá được nữa");
        }
    }

    private static int countUses(Connection con, int campaignId, Long customerId, long exceptInvoice) throws SQLException {
        return countUses(con, campaignId, customerId, exceptInvoice, false);
    }

    /** thisPeriod = chỉ đếm lượt từ đầu kỳ hạng hiện tại (voucher hạng: lượt mỗi khách tính lại sau mỗi lần reset 6 tháng) */
    private static int countUses(Connection con, int campaignId, Long customerId, long exceptInvoice, boolean thisPeriod)
            throws SQLException {
        Map<String, Object> m = one(con, """
                SELECT COUNT(*)::int AS n FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                WHERE v.campaign_id = ? AND vr.status IN ('HELD','APPLIED') AND vr.sales_invoice_id <> ?
                  AND (?::bigint IS NULL OR vr.customer_id = ?::bigint)
                  AND (NOT ? OR vr.created_at >= COALESCE(fn_tier_period_start(), '-infinity'::timestamptz))
                """, campaignId, exceptInvoice, customerId, customerId, thisPeriod);
        return (Integer) m.get("n");
    }

    /**
     * Voucher hạng: hạng hưởng ưu đãi của khách (fn_customer_benefit_order: hạng đã giữ đủ tier.reward_delay_days ngày)
     * phải từ hạng của voucher trở lên. Hạng cao dùng được voucher của mọi hạng thấp hơn.
     */
    private static void requireTier(Connection con, long customerId, int campaignId) throws SQLException {
        Map<String, Object> e = one(con, """
                SELECT fn_customer_benefit_order(c.customer_id) AS benefit, t.sort_order AS cur, t.tier_name AS cur_name,
                       to_char((c.tier_since + make_interval(days => COALESCE((SELECT NULLIF(setting_value, '')::int
                               FROM system_settings WHERE setting_key = 'tier.reward_delay_days'), 7)))
                               AT TIME ZONE 'Asia/Ho_Chi_Minh', 'DD/MM HH24:MI') AS usable_text,
                       (SELECT MIN(nt.sort_order) FROM tier_rewards tr JOIN membership_tiers nt ON nt.tier_id = tr.tier_id
                         WHERE tr.campaign_id = ?) AS need,
                       (SELECT nt.tier_name FROM tier_rewards tr JOIN membership_tiers nt ON nt.tier_id = tr.tier_id
                         WHERE tr.campaign_id = ? ORDER BY nt.sort_order LIMIT 1) AS need_name
                FROM customers c LEFT JOIN membership_tiers t ON t.tier_id = c.tier_id
                WHERE c.customer_id = ?
                """, campaignId, campaignId, customerId);
        if (e == null || e.get("need") == null) throw new IllegalArgumentException("Voucher hạng chưa gắn hạng nào");
        int need = ((Number) e.get("need")).intValue();
        Number benefit = (Number) e.get("benefit");
        if (benefit != null && benefit.intValue() >= need) return;
        Number cur = (Number) e.get("cur");
        if (cur != null && cur.intValue() >= need) {
            throw new IllegalArgumentException("Khách vừa lên hạng " + e.get("curName") + ": ưu đãi của hạng dùng được từ "
                    + e.get("usableText") + " (sau thời hạn đổi trả)");
        }
        throw new IllegalArgumentException("Voucher dành cho khách hạng " + e.get("needName") + " trở lên");
    }

    private static void writeAllocations(Connection con, long redemptionId, List<Line> basket, Result r)
            throws SQLException {
        for (Line l : basket) {
            BigDecimal amount = r.allocation().get(l.lineId());
            if (amount == null) continue;
            exec(con, """
                    INSERT INTO voucher_line_allocations (redemption_id, sales_line_id, quantity, amount)
                    VALUES (?, ?, ?, ?)
                    """, redemptionId, l.lineId(), l.quantity(), amount);
        }
    }

    private static void release(Connection con, long redemptionId, String note) throws SQLException {
        exec(con, """
                UPDATE voucher_redemptions SET status = 'RELEASED', note = ?, updated_at = now() WHERE redemption_id = ?
                """, note, redemptionId);
    }

    private static void setDiscount(Connection con, long invoiceId, BigDecimal discount) throws SQLException {
        exec(con, """
                UPDATE sales_invoices SET discount_amount = ?
                WHERE sales_invoice_id = ? AND discount_amount IS DISTINCT FROM ?
                """, discount, invoiceId, discount);
    }

    /** Số phải thu đổi -> QR SePay đang chờ không còn đúng số, hủy để nhân viên tạo QR mới */
    private static void cancelPendingQr(Connection con, long invoiceId) throws SQLException {
        exec(con, "UPDATE payments SET status = 'CANCELLED' WHERE sales_invoice_id = ? AND status = 'PENDING'", invoiceId);
    }

    static String uniqueCode(Connection con) throws SQLException {
        int len = Math.max(6, Math.min(20, CustomerSettings.getInt("voucher.code_length", 8)));
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < len; i++) sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
            String code = sb.toString();
            if (one(con, "SELECT 1 FROM vouchers WHERE code = ?", code) == null) return code;
        }
        throw new SQLException("Không sinh được mã voucher, hãy thử lại");
    }
}
