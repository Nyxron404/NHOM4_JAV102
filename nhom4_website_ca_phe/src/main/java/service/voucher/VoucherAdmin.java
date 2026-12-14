package service.voucher;

import static service.voucher.Sql.exec;
import static service.voucher.Sql.insertId;
import static service.voucher.Sql.one;
import static service.voucher.Sql.rows;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Quản lý chiến dịch, mã, quà hạng (trang chủ cửa hàng, quyền VOUCHER_MANAGE). */
public final class VoucherAdmin {

    private VoucherAdmin() {}

    /** Dữ liệu form chiến dịch */
    public static class Form {
        public Integer campaignId;
        public String campaignCode, campaignName, codeType, source, discountType, scope;
        public BigDecimal discountValue, maxDiscount, minOrder;
        public Integer giftVariantId, giftQuantity, validDaysAfterIssue, totalLimit, perCustomerLimit;
        public boolean requiresMember;
        /** Tạo mới Voucher lên hạng (mã chung theo hạng, 11/12): hạng của voucher, khách hạng này trở lên dùng được */
        public Integer tierId;
        public OffsetDateTime startsAt, endsAt;
        public String promoNoticeNo;
        public java.time.LocalDate promoNoticeDate;
        public List<Integer> productIds = new ArrayList<>(), variantIds = new ArrayList<>();
    }

    private static final String STATS = """
            (SELECT COUNT(*) FROM vouchers v WHERE v.campaign_id = c.campaign_id) AS code_count,
            (SELECT COUNT(*) FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
              WHERE v.campaign_id = c.campaign_id AND vr.status = 'APPLIED') AS used_count,
            (SELECT COUNT(*) FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
              WHERE v.campaign_id = c.campaign_id AND vr.status = 'HELD') AS held_count,
            (SELECT COALESCE(SUM(vr.discount_amount), 0) FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
              WHERE v.campaign_id = c.campaign_id AND vr.status = 'APPLIED') AS discount_total,
            (SELECT COALESCE(SUM(t.net_amount), 0) FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
               JOIN v_sales_invoice_totals t ON t.sales_invoice_id = vr.sales_invoice_id
              WHERE v.campaign_id = c.campaign_id AND vr.status = 'APPLIED') AS revenue
            """;

    public static List<Map<String, Object>> list(Connection con, String status) throws SQLException {
        return rows(con, "SELECT c.*, u.full_name AS created_by_name, " + STATS + """
                FROM voucher_campaigns c JOIN users u ON u.user_id = c.created_by
                WHERE (?::text IS NULL OR c.status = ?::text)
                ORDER BY (c.status = 'ACTIVE') DESC, c.created_at DESC
                """, status, status);
    }

    public static Map<String, Object> detail(Connection con, int campaignId) throws SQLException {
        Map<String, Object> c = one(con, "SELECT c.*, gv.variant_name AS gift_variant_name, " + STATS + """
                FROM voucher_campaigns c LEFT JOIN product_variants gv ON gv.variant_id = c.gift_variant_id
                WHERE c.campaign_id = ?
                """, campaignId);
        if (c == null) return null;
        c.put("targets", rows(con, """
                SELECT t.product_id, t.variant_id, COALESCE(p.product_name, v.variant_name) AS name
                FROM voucher_campaign_targets t
                LEFT JOIN products p ON p.product_id = t.product_id
                LEFT JOIN product_variants v ON v.variant_id = t.variant_id
                WHERE t.campaign_id = ? ORDER BY t.target_id
                """, campaignId));
        c.put("codes", rows(con, """
                SELECT v.voucher_id, v.code, v.status, v.valid_from, v.valid_until, v.issue_reason, v.issued_at,
                       v.revoke_note, cu.display_name AS customer_name,
                       CASE WHEN cu.phone IS NULL THEN NULL
                            ELSE left(cu.phone, 3) || '••••' || right(cu.phone, 3) END AS customer_phone,
                       (SELECT COUNT(*) FROM voucher_redemptions vr WHERE vr.voucher_id = v.voucher_id
                          AND vr.status = 'APPLIED') AS used_count
                FROM vouchers v LEFT JOIN customers cu ON cu.customer_id = v.customer_id
                WHERE v.campaign_id = ? ORDER BY v.voucher_id DESC LIMIT 500
                """, campaignId));
        c.put("redemptions", rows(con, """
                SELECT vr.redemption_id, si.invoice_no, si.sales_invoice_id, v.code, vr.discount_amount, vr.basis_amount,
                       vr.status, vr.created_at, vr.note, t.net_amount
                FROM voucher_redemptions vr
                JOIN vouchers v        ON v.voucher_id = vr.voucher_id
                JOIN sales_invoices si ON si.sales_invoice_id = vr.sales_invoice_id
                JOIN v_sales_invoice_totals t ON t.sales_invoice_id = si.sales_invoice_id
                WHERE v.campaign_id = ? AND vr.status IN ('HELD','APPLIED','RETURNED')
                ORDER BY vr.redemption_id DESC LIMIT 200
                """, campaignId));
        c.put("tiers", rows(con, """
                SELECT tr.tier_reward_id, tr.tier_id, t.tier_name, tr.quantity, tr.is_active
                FROM tier_rewards tr JOIN membership_tiers t ON t.tier_id = tr.tier_id
                WHERE tr.campaign_id = ? ORDER BY t.sort_order
                """, campaignId));
        return c;
    }

    /** Danh mục cho form: sản phẩm, biến thể, hạng + quà hạng đang cài */
    public static Map<String, Object> options(Connection con) throws SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("products", rows(con, "SELECT product_id AS id, product_name AS name FROM products ORDER BY product_name"));
        m.put("variants", rows(con, """
                SELECT variant_id AS id, variant_name AS name, product_id   -- 14/12 bỏ weight_g (cột đã xóa 13/12, khối lượng nằm ở lô)
                FROM product_variants WHERE status <> 'DRAFT' ORDER BY variant_name
                """));
        m.put("tiers", rows(con, """
                SELECT t.tier_id, t.tier_name, t.color_hex, t.min_spend, t.sort_order,
                       (to_jsonb(t) ->> 'max_discount_percent')::numeric AS max_percent,
                       (to_jsonb(t) ->> 'max_discount_amount')::numeric  AS max_amount,
                       (to_jsonb(t) ->> 'reset_drop')::int AS reset_drop,
                       COALESCE((SELECT json_agg(json_build_object('campaignId', c.campaign_id, 'campaignName', c.campaign_name,
                                   'quantity', tr.quantity, 'active', tr.is_active, 'status', c.status,
                                   'discountType', c.discount_type, 'discountValue', c.discount_value,
                                   'maxDiscount', c.max_discount, 'minOrder', c.min_order,
                                   'validDays', c.valid_days_after_issue,
                                   'endsAt', c.ends_at,
                                   'issued', EXISTS (SELECT 1 FROM vouchers v WHERE v.campaign_id = c.campaign_id),
                                   'used', EXISTS (SELECT 1 FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                                                   WHERE v.campaign_id = c.campaign_id AND vr.status IN ('HELD','APPLIED','RETURNED'))
                                   ) ORDER BY c.campaign_id)::text
                                 FROM tier_rewards tr JOIN voucher_campaigns c ON c.campaign_id = tr.campaign_id
                                 WHERE tr.tier_id = t.tier_id), '[]') AS rewards
                FROM membership_tiers t WHERE t.is_active ORDER BY t.sort_order
                """));
        // Quà lên hạng dùng được sau ngần này ngày (TierService): chiến dịch phải còn chạy tới lúc đó mới phát được
        m.put("rewardDelayDays", util.longdtta00178.CustomerSettings.getInt("tier.reward_delay_days", 7));
        m.put("tierCapsReady", hasCapColumns(con));
        return m;
    }

    public static int save(Connection con, Form f, int userId) throws SQLException {
        // Voucher theo hạng giảm %: để trống "Giảm tối đa" = lấy tiền giảm tối đa của Mức của hạng
        if ("TIER_REWARD".equals(f.source) && "PERCENT".equals(f.discountType) && f.maxDiscount == null) {
            Integer tid = f.tierId;
            if (tid == null && f.campaignId != null) {
                Map<String, Object> g = one(con, "SELECT tier_id FROM tier_rewards WHERE campaign_id = ? LIMIT 1", f.campaignId);
                if (g != null) tid = ((Number) g.get("tierId")).intValue();
            }
            if (tid != null && hasCapColumns(con)) f.maxDiscount = (BigDecimal) capsRow(con, tid).get("maxAmount");
        }
        autoCode(con, f);
        validate(f);
        if (f.campaignId == null) {
            int id = (int) insertId(con, """
                    INSERT INTO voucher_campaigns (campaign_code, campaign_name, code_type, source, discount_type,
                        discount_value, max_discount, gift_variant_id, gift_quantity, min_order, scope, starts_at, ends_at,
                        valid_days_after_issue, total_limit, per_customer_limit, requires_member, promo_notice_no,
                        promo_notice_date, created_by)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?::int, ?::smallint, ?, ?, ?, ?, ?::smallint, ?::int, ?::int, ?, ?, ?::date, ?)
                    RETURNING campaign_id
                    """, f.campaignCode, f.campaignName, f.codeType, f.source, f.discountType, f.discountValue,
                    f.maxDiscount, f.giftVariantId, f.giftQuantity, f.minOrder, f.scope, f.startsAt, f.endsAt,
                    f.validDaysAfterIssue, f.totalLimit, f.perCustomerLimit, f.requiresMember, f.promoNoticeNo,
                    f.promoNoticeDate, userId);
            writeTargets(con, id, f);
            // Voucher lên hạng: gắn luôn vào hạng đã chọn và tạo sẵn 1 mã chung (= mã chiến dịch bỏ ký tự - _)
            if ("TIER_REWARD".equals(f.source)) {
                checkGiftCaps(con, f.tierId, f.discountType, f.discountValue, f.maxDiscount);
                setTierReward(con, f.tierId, id, 1, true);
                String shared = f.campaignCode.replaceAll("[^A-Z0-9]", "");
                if (shared.length() > 20) shared = shared.substring(0, 20);
                if (shared.length() >= 4 && one(con, "SELECT 1 FROM vouchers WHERE code = ?", shared) == null) {
                    createShared(con, id, shared, userId);
                }
            }
            return id;
        }
        Map<String, Object> cur = one(con, """
                SELECT status, EXISTS (SELECT 1 FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                                       WHERE v.campaign_id = c.campaign_id AND vr.status IN ('HELD','APPLIED','RETURNED')) AS used
                FROM voucher_campaigns c WHERE campaign_id = ? FOR UPDATE
                """, f.campaignId);
        if (cur == null) throw new IllegalArgumentException("Không tìm thấy voucher");
        if ("ENDED".equals(cur.get("status"))) throw new IllegalArgumentException("Chiến dịch đã kết thúc, không sửa được");
        if (Boolean.TRUE.equals(cur.get("used"))) {
            // Đã có đơn dùng: chỉ sửa tên, thời gian kết thúc, giới hạn, thông báo khuyến mại (luật giảm giữ nguyên để đối soát)
            exec(con, """
                    UPDATE voucher_campaigns SET campaign_name = ?, ends_at = ?, total_limit = ?::int,
                           per_customer_limit = ?::int, promo_notice_no = COALESCE(?, promo_notice_no), promo_notice_date = COALESCE(?::date, promo_notice_date), updated_at = now()
                    WHERE campaign_id = ?
                    """, f.campaignName, f.endsAt, f.totalLimit, f.perCustomerLimit, f.promoNoticeNo,
                    f.promoNoticeDate, f.campaignId);
            return f.campaignId;
        }
        Map<String, Object> giftOf = one(con, "SELECT tier_id FROM tier_rewards WHERE campaign_id = ? LIMIT 1", f.campaignId);
        if (giftOf != null) {
            checkGiftCaps(con, ((Number) giftOf.get("tierId")).intValue(), f.discountType, f.discountValue, f.maxDiscount);
        }
        exec(con, """
                UPDATE voucher_campaigns SET campaign_code = ?, campaign_name = ?, code_type = ?, source = ?,
                    discount_type = ?, discount_value = ?, max_discount = ?, gift_variant_id = ?::int,
                    gift_quantity = ?::smallint, min_order = ?, scope = ?, starts_at = ?, ends_at = ?,
                    valid_days_after_issue = ?::smallint, total_limit = ?::int, per_customer_limit = ?::int,
                    requires_member = ?, promo_notice_no = COALESCE(?, promo_notice_no), promo_notice_date = COALESCE(?::date, promo_notice_date), updated_at = now()
                WHERE campaign_id = ?
                """, f.campaignCode, f.campaignName, f.codeType, f.source, f.discountType, f.discountValue,
                f.maxDiscount, f.giftVariantId, f.giftQuantity, f.minOrder, f.scope, f.startsAt, f.endsAt,
                f.validDaysAfterIssue, f.totalLimit, f.perCustomerLimit, f.requiresMember, f.promoNoticeNo,
                f.promoNoticeDate, f.campaignId);
        exec(con, "DELETE FROM voucher_campaign_targets WHERE campaign_id = ?", f.campaignId);
        writeTargets(con, f.campaignId, f);
        return f.campaignId;
    }

    /**
     * 14/12 Mã voucher tự sinh: chủ chỉ đặt tên. Mã = tên bỏ dấu, viết hoa, chỉ chữ + số (tối đa 16 ký tự),
     * VD "Quà Tết hạng Vàng" -> QUATETHANGVANG; trùng thì thêm _2, _3...
     * Voucher lên hạng tạo sẵn mã chung = mã này nên khách nhập được. Sửa mà để trống thì giữ mã cũ.
     */
    private static void autoCode(Connection con, Form f) throws SQLException {
        if (f.campaignCode != null && !f.campaignCode.isBlank()) return;
        if (f.campaignId != null) {
            Map<String, Object> cur = one(con, "SELECT campaign_code FROM voucher_campaigns WHERE campaign_id = ?", f.campaignId);
            if (cur != null) { f.campaignCode = (String) cur.get("campaignCode"); return; }
        }
        String base = java.text.Normalizer.normalize(f.campaignName == null ? "" : f.campaignName, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replace('đ', 'd').replace('Đ', 'D')
                .toUpperCase().replaceAll("[^A-Z0-9]", "");
        if (base.length() > 16) base = base.substring(0, 16);
        if (base.length() < 2) base = "VOUCHER";
        String code = base;
        for (int n = 2; one(con, "SELECT 1 FROM voucher_campaigns WHERE campaign_code = ?", code) != null
                || one(con, "SELECT 1 FROM vouchers WHERE code = ?", code.replace("_", "")) != null; n++) {
            code = base + "_" + n;
        }
        f.campaignCode = code;
    }

    private static void validate(Form f) {
        if (f.campaignCode == null || !f.campaignCode.matches("[A-Z0-9_-]{2,30}")) {
            throw new IllegalArgumentException("Mã voucher 2–30 ký tự: chữ in hoa, số, - hoặc _");
        }
        if (f.campaignName == null || f.campaignName.isBlank()) throw new IllegalArgumentException("Nhập tên voucher");
        if (f.campaignId == null) {
            // Từ 11/12: Voucher lên hạng = MÃ CHUNG gắn 1 hạng (khách hạng đó trở lên nhập mã, mỗi khách
            // perCustomerLimit lượt mỗi kỳ 6 tháng, mặc định 1). Voucher thường = mã riêng từng khách (phát tay / khi đăng ký).
            // Giảm tiền hoặc %, cả đơn.
            f.codeType = "TIER_REWARD".equals(f.source) ? "SHARED" : "PERSONAL";
            f.scope = "ALL";
            f.totalLimit = null;
            if ("TIER_REWARD".equals(f.source)) {
                if (f.perCustomerLimit == null) f.perCustomerLimit = 1;
                if (f.perCustomerLimit < 1 || f.perCustomerLimit > 100) throw new IllegalArgumentException("Lượt dùng mỗi khách từ 1 đến 100");
                f.validDaysAfterIssue = null;
            } else {
                // 14/12 voucher thường (mã riêng): per_customer_limit = số lần dùng MỖI MÃ, mặc định 1.
                // Bỏ "số ngày dùng mã": mã dùng được trong Bắt đầu -> Kết thúc của voucher.
                if (f.perCustomerLimit == null) f.perCustomerLimit = 1;
                if (f.perCustomerLimit < 1 || f.perCustomerLimit > 100) throw new IllegalArgumentException("Số lần dùng mỗi mã từ 1 đến 100");
                f.validDaysAfterIssue = null;
            }
            // Voucher lên hạng (TIER_REWARD) | Voucher thường: chủ phát tay (MANUAL) hoặc tự phát khi đăng ký (WELCOME)
            if (!in(f.source, "TIER_REWARD", "MANUAL", "WELCOME")) {
                throw new IllegalArgumentException("Nguồn chỉ là Voucher lên hạng hoặc Voucher thường");
            }
            if (!in(f.discountType, "AMOUNT", "PERCENT")) throw new IllegalArgumentException("Loại giảm chỉ là Giảm số tiền hoặc Giảm %");
            f.requiresMember = true;                       // voucher hạng / mã cá nhân luôn gắn thành viên
            if ("TIER_REWARD".equals(f.source) && f.tierId == null) throw new IllegalArgumentException("Chọn hạng của voucher");
        }
        if (!in(f.codeType, "SHARED", "PERSONAL")) throw new IllegalArgumentException("Chọn loại mã");
        if (!in(f.source, "MANUAL", "TIER_REWARD", "WELCOME", "HOLIDAY")) throw new IllegalArgumentException("Chọn nguồn");
        if ("HOLIDAY".equals(f.source)) {                  // 12/12 quà ngày lễ: mã chung cho mọi thành viên, mỗi khách 1 lượt
            f.codeType = "SHARED";
            f.totalLimit = null;
            f.validDaysAfterIssue = null;
            f.scope = "ALL";
            f.requiresMember = true;
            f.perCustomerLimit = 1;
        }
        if ("WELCOME".equals(f.source) && !"PERSONAL".equals(f.codeType)) {
            throw new IllegalArgumentException("Voucher tự phát khi đăng ký phải là mã cá nhân");
        }
        if (!in(f.scope, "ALL", "PRODUCT", "VARIANT")) f.scope = "ALL";
        if (f.minOrder == null) f.minOrder = BigDecimal.ZERO;
        if (f.startsAt == null || f.endsAt == null || !f.endsAt.isAfter(f.startsAt)) {
            throw new IllegalArgumentException("Thời gian kết thúc phải sau thời gian bắt đầu");
        }
        switch (f.discountType == null ? "" : f.discountType) {
            case "PERCENT" -> {
                if (f.discountValue == null || f.discountValue.signum() <= 0 || f.discountValue.compareTo(BigDecimal.valueOf(100)) > 0) {
                    throw new IllegalArgumentException("Phần trăm giảm từ 1 đến 100");
                }
                if (f.maxDiscount == null || f.maxDiscount.signum() <= 0) {
                    throw new IllegalArgumentException("Giảm theo % phải có mức giảm tối đa");
                }
                f.giftVariantId = null;
                f.giftQuantity = null;
            }
            case "AMOUNT" -> {
                if (f.discountValue == null || f.discountValue.signum() <= 0) throw new IllegalArgumentException("Nhập số tiền giảm");
                f.maxDiscount = null;
                f.giftVariantId = null;
                f.giftQuantity = null;
            }
            case "GIFT_ITEM" -> {
                if (f.giftVariantId == null) throw new IllegalArgumentException("Chọn túi quà tặng");
                if (f.giftQuantity == null || f.giftQuantity <= 0) f.giftQuantity = 1;
                f.discountValue = null;
                f.maxDiscount = null;
                f.scope = "ALL";
            }
            default -> throw new IllegalArgumentException("Chọn loại giảm");
        }
        if ("PRODUCT".equals(f.scope) && f.productIds.isEmpty()) throw new IllegalArgumentException("Chọn sản phẩm áp dụng");
        if ("VARIANT".equals(f.scope) && f.variantIds.isEmpty()) throw new IllegalArgumentException("Chọn biến thể áp dụng");
    }

    private static boolean in(String v, String... options) {
        return v != null && Set.of(options).contains(v);
    }

    private static void writeTargets(Connection con, int campaignId, Form f) throws SQLException {
        if ("PRODUCT".equals(f.scope)) {
            for (Integer p : f.productIds) {
                exec(con, "INSERT INTO voucher_campaign_targets (campaign_id, product_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                        campaignId, p);
            }
        } else if ("VARIANT".equals(f.scope)) {
            for (Integer v : f.variantIds) {
                exec(con, "INSERT INTO voucher_campaign_targets (campaign_id, variant_id) VALUES (?, ?) ON CONFLICT DO NOTHING",
                        campaignId, v);
            }
        }
    }

    /** Kích hoạt / tạm dừng / kết thúc */
    public static void setStatus(Connection con, int campaignId, String status) throws SQLException {
        Map<String, Object> c = one(con, "SELECT status, ends_at > now() AS open FROM voucher_campaigns WHERE campaign_id = ? FOR UPDATE",
                campaignId);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy voucher");
        String cur = (String) c.get("status");
        boolean allowed = switch (status) {
            case "ACTIVE" -> ("DRAFT".equals(cur) || "PAUSED".equals(cur)) && (Boolean) c.get("open");
            case "PAUSED" -> "ACTIVE".equals(cur);
            case "ENDED" -> !"ENDED".equals(cur);
            default -> false;
        };
        if (!allowed) {
            throw new IllegalArgumentException("ACTIVE".equals(status) && !(Boolean) c.get("open")
                    ? "Chiến dịch đã quá thời gian kết thúc, sửa ngày kết thúc trước" : "Không chuyển được trạng thái");
        }
        exec(con, "UPDATE voucher_campaigns SET status = ?, updated_at = now() WHERE campaign_id = ?", status, campaignId);
        // Tạm dừng / kết thúc: KHÔNG nhả mã đang giữ ở đơn chờ. Khách đã thấy giá sau giảm, có thể đang quét QR
        // chuyển khoản đúng số đó; gỡ mã lúc này làm đơn thiếu tiền. Đơn chờ đó xác nhận bình thường, mã mới thì không áp được.
    }

    public static void deleteDraft(Connection con, int campaignId) throws SQLException {
        Map<String, Object> c = one(con, """
                SELECT status, EXISTS (SELECT 1 FROM vouchers WHERE campaign_id = c.campaign_id) AS has_codes,
                       EXISTS (SELECT 1 FROM tier_rewards WHERE campaign_id = c.campaign_id) AS has_tier
                FROM voucher_campaigns c WHERE campaign_id = ?
                """, campaignId);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy voucher");
        if (!"DRAFT".equals(c.get("status")) || Boolean.TRUE.equals(c.get("hasCodes")) || Boolean.TRUE.equals(c.get("hasTier"))) {
            throw new IllegalArgumentException("Chỉ xóa được voucher nháp chưa có mã, chưa gắn quà hạng");
        }
        exec(con, "DELETE FROM voucher_campaigns WHERE campaign_id = ?", campaignId);
    }

    /** Tạo mã chung (khách nào cũng nhập được) */
    public static String createShared(Connection con, int campaignId, String rawCode, int userId) throws SQLException {
        String code = VoucherService.normalize(rawCode);
        if (!code.matches("[A-Z0-9]{4,20}")) throw new IllegalArgumentException("Mã 4–20 ký tự, chỉ chữ và số");
        Map<String, Object> c = one(con, "SELECT code_type FROM voucher_campaigns WHERE campaign_id = ?", campaignId);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy voucher");
        if (!"SHARED".equals(c.get("codeType"))) throw new IllegalArgumentException("Chiến dịch mã cá nhân: dùng Phát mã cho khách");
        if (one(con, "SELECT 1 FROM vouchers WHERE code = ?", code) != null) throw new IllegalArgumentException("Mã " + code + " đã tồn tại");
        exec(con, """
                INSERT INTO vouchers (campaign_id, code, valid_from, valid_until, issue_reason, issued_by)
                SELECT campaign_id, ?, starts_at, ends_at, 'SHARED_CODE', ? FROM voucher_campaigns WHERE campaign_id = ?
                """, code, userId, campaignId);
        return code;
    }

    public static void revoke(Connection con, long voucherId, String note) throws SQLException {
        if (note == null || note.isBlank()) throw new IllegalArgumentException("Nhập lý do thu hồi");
        if (exec(con, """
                UPDATE vouchers SET status = 'REVOKED', revoked_at = now(), revoke_note = ?
                WHERE voucher_id = ? AND status = 'ACTIVE'
                """, note.strip(), voucherId) == 0) {
            throw new IllegalArgumentException("Chỉ thu hồi được mã chưa dùng");
        }
        // Mã đang giữ ở đơn chờ: giữ nguyên (cùng lý do như tạm dừng chiến dịch); lần áp đã APPLIED không đổi
    }

    /** Gắn / sửa / tắt quà của 1 hạng */
    public static void setTierReward(Connection con, int tierId, int campaignId, int quantity, boolean active)
            throws SQLException {
        Map<String, Object> c = one(con, "SELECT code_type, source FROM voucher_campaigns WHERE campaign_id = ?", campaignId);
        if (c == null) throw new IllegalArgumentException("Không tìm thấy voucher");
        if (!"TIER_REWARD".equals(c.get("source"))) {
            throw new IllegalArgumentException("Chỉ gắn hạng cho voucher nguồn Voucher lên hạng");
        }
        if (quantity < 1 || quantity > 20) quantity = 1;
        if (active && isLowestTier(con, tierId)) {
            throw new IllegalArgumentException("Hạng thấp nhất là hạng khi mới đăng ký: dùng voucher thường tự phát khi đăng ký, không gắn quà lên hạng");
        }
        // Quà gắn chặt với hạng tạo ra nó: hạng khác (vd Đồng) không gắn được quà của hạng Kim Cương
        Map<String, Object> other = one(con, """
                SELECT t.tier_name FROM tier_rewards tr JOIN membership_tiers t ON t.tier_id = tr.tier_id
                WHERE tr.campaign_id = ? AND tr.tier_id <> ?::smallint LIMIT 1
                """, campaignId, tierId);
        if (other != null) {
            throw new IllegalArgumentException("Đây là quà của hạng " + other.get("tierName") + ", hạng khác không gắn được");
        }
        exec(con, """
                INSERT INTO tier_rewards (tier_id, campaign_id, quantity, is_active) VALUES (?::smallint, ?, ?::smallint, ?)
                ON CONFLICT (tier_id, campaign_id) DO UPDATE SET quantity = EXCLUDED.quantity, is_active = EXCLUDED.is_active
                """, tierId, campaignId, quantity, active);
    }

    /** Hạng thấp nhất (Sắt): khách mới vào thẳng hạng này, quà của khách mới là Quà đăng ký */
    static boolean isLowestTier(Connection con, int tierId) throws SQLException {
        return one(con, """
                SELECT 1 WHERE ?::smallint = (SELECT tier_id FROM membership_tiers WHERE is_active ORDER BY sort_order LIMIT 1)
                """, tierId) != null;
    }

    /* =====================================================================
       QUYỀN LỢI HẠNG: trần giảm của từng hạng (membership_tiers.max_discount_percent / max_discount_amount; 11/12 bỏ max_codes)
       - null = chưa đặt trần (hoặc chưa chạy SQL bước 8): không giới hạn
       - Trần tăng dần theo hạng; quà của hạng không được vượt trần (kiểm tra khi thêm / sửa / bật quà)
       - Hạ trần thấp hơn quà đang có: chỉ cảnh báo đỏ ở màn Quyền lợi hạng, không tự sửa quà / mã đã phát
       ===================================================================== */

    /** Mức của hạng (11/12: bỏ số mã): % giảm tối đa, số tiền giảm tối đa (áp cả voucher % lẫn voucher tiền) */
    public record TierCaps(BigDecimal maxPercent, BigDecimal maxAmount) {}

    /** Đã chạy SQL bước 8 (3 cột trần trên membership_tiers) chưa */
    static boolean hasCapColumns(Connection con) throws SQLException {
        return one(con, """
                SELECT 1 FROM information_schema.columns
                WHERE table_schema = current_schema() AND table_name = 'membership_tiers' AND column_name = 'max_discount_percent'
                """) != null;
    }

    private static Map<String, Object> capsRow(Connection con, int tierId) throws SQLException {
        Map<String, Object> t = one(con, """
                SELECT tier_name,
                       (to_jsonb(t) ->> 'max_discount_percent')::numeric AS max_percent,
                       (to_jsonb(t) ->> 'max_discount_amount')::numeric  AS max_amount
                FROM membership_tiers t WHERE tier_id = ?::smallint
                """, tierId);
        if (t == null) throw new IllegalArgumentException("Không tìm thấy hạng");
        return t;
    }

    private static String pct(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString() + "%";
    }

    /** Mức giảm của 1 quà phải nằm trong trần của hạng */
    static void checkGiftCaps(Connection con, int tierId, String discountType, BigDecimal value, BigDecimal maxDiscount)
            throws SQLException {
        Map<String, Object> t = capsRow(con, tierId);
        String name = (String) t.get("tierName");
        BigDecimal capPct = (BigDecimal) t.get("maxPercent");
        BigDecimal capAmt = (BigDecimal) t.get("maxAmount");
        if ("PERCENT".equals(discountType)) {
            if (capPct != null && value != null && value.compareTo(capPct) > 0) {
                throw new IllegalArgumentException("Hạng " + name + " giảm tối đa " + pct(capPct) + " (Mức của hạng)");
            }
            if (capAmt != null && maxDiscount != null && maxDiscount.compareTo(capAmt) > 0) {
                throw new IllegalArgumentException("Hạng " + name + ": mức giảm tối đa mỗi mã không quá " + money(capAmt) + " (Mức của hạng)");
            }
        } else if ("AMOUNT".equals(discountType)) {
            if (capAmt != null && value != null && value.compareTo(capAmt) > 0) {
                throw new IllegalArgumentException("Hạng " + name + ": mỗi mã giảm không quá " + money(capAmt) + " (Mức của hạng)");
            }
        }
    }

    /**
     * Lưu trần quyền lợi 1 hạng. Hạng thấp nhất không có quà lên hạng nên không có trần.
     * Trần phải tăng dần theo hạng: không thấp hơn trần của hạng dưới, không cao hơn trần của hạng trên
     * (bỏ qua hạng chưa đặt trần ô đó).
     */
    private static void saveCaps(Connection con, List<Map<String, Object>> tiers, int pos, TierCaps caps) throws SQLException {
        if (!hasCapColumns(con)) {
            throw new IllegalArgumentException("Chưa chạy SQL bước 8 (thêm cột mức của hạng vào membership_tiers) trên Supabase");
        }
        int tierId = ((Number) tiers.get(pos).get("tierId")).intValue();
        if (pos == 0) {
            if (caps.maxPercent() != null || caps.maxAmount() != null) {
                throw new IllegalArgumentException("Hạng thấp nhất không có quà lên hạng nên không đặt mức");
            }
            return;
        }
        BigDecimal p = caps.maxPercent(), a = caps.maxAmount();
        if (p != null && (p.signum() <= 0 || p.compareTo(BigDecimal.valueOf(100)) > 0 || p.stripTrailingZeros().scale() > 2)) {
            throw new IllegalArgumentException("% giảm tối đa từ 0,01 đến 100");
        }
        if (a != null && (a.signum() <= 0 || a.stripTrailingZeros().scale() > 0)) {
            throw new IllegalArgumentException("Số tiền giảm tối đa là số đồng chẵn lớn hơn 0");
        }

        Map<String, Map<String, Object>> caps0 = new LinkedHashMap<>();
        for (Map<String, Object> r : rows(con, """
                SELECT tier_id::text AS id, max_discount_percent, max_discount_amount
                FROM membership_tiers WHERE is_active
                """)) caps0.put((String) r.get("id"), r);
        String[] cols = {"maxDiscountPercent", "maxDiscountAmount"};
        String[] labels = {"% giảm tối đa", "Số tiền giảm tối đa"};
        Object[] vals = {p, a};
        for (int k = 0; k < 2; k++) {
            if (vals[k] == null) continue;
            BigDecimal v = new BigDecimal(vals[k].toString());
            for (int i = 0; i < tiers.size(); i++) {
                if (i == pos || i == 0) continue;
                Object o = caps0.get(String.valueOf(tiers.get(i).get("tierId"))).get(cols[k]);
                if (o == null) continue;
                BigDecimal other = new BigDecimal(o.toString());
                String fmt = k == 0 ? pct(other) : money(other);
                if (i < pos && v.compareTo(other) < 0) {
                    throw new IllegalArgumentException(labels[k] + " không được thấp hơn hạng " + tiers.get(i).get("tierName") + " (" + fmt + ")");
                }
                if (i > pos && v.compareTo(other) > 0) {
                    throw new IllegalArgumentException(labels[k] + " không được cao hơn hạng " + tiers.get(i).get("tierName") + " (" + fmt + ")");
                }
            }
        }
        exec(con, """
                UPDATE membership_tiers SET max_discount_percent = ?, max_discount_amount = ?
                WHERE tier_id = ?::smallint
                """, p, a, tierId);
    }

    /** 1 dòng quà trong hộp sửa hạng: remove = bỏ gắn hẳn */
    public record TierRewardEdit(int campaignId, int quantity, boolean active, boolean remove) {}

    /**
     * Sửa 1 hạng trong hộp "Sửa hạng": mốc chi tiêu (null = giữ nguyên) và các quà đang gắn, trong 1 transaction.
     * <p>Mốc phải tăng dần theo thứ tự hạng: hạng thấp nhất luôn 0đ, các hạng khác lớn hơn hạng ngay dưới
     * và nhỏ hơn hạng ngay trên. Khách được xét lại theo mốc mới ở giao dịch kế tiếp hoặc lần xét hạng ban đêm.</p>
     */
    public static void saveTier(Connection con, int tierId, BigDecimal minSpend, List<TierRewardEdit> rewards)
            throws SQLException {
        saveTier(con, tierId, minSpend, null, rewards);
    }

    /** caps = null: giữ nguyên trần quyền lợi; khác null: lưu cả 3 trần (ô null = không giới hạn) */
    public static void saveTier(Connection con, int tierId, BigDecimal minSpend, TierCaps caps, List<TierRewardEdit> rewards)
            throws SQLException {
        // Khóa cả bảng hạng theo thứ tự: 2 người sửa cùng lúc không làm mốc chéo nhau
        List<Map<String, Object>> tiers = rows(con, """
                SELECT tier_id, tier_name, min_spend, sort_order FROM membership_tiers
                WHERE is_active ORDER BY sort_order FOR UPDATE
                """);
        int pos = -1;
        for (int i = 0; i < tiers.size(); i++) {
            if (((Number) tiers.get(i).get("tierId")).intValue() == tierId) pos = i;
        }
        if (pos < 0) throw new IllegalArgumentException("Không tìm thấy hạng");

        if (minSpend != null) {
            if (minSpend.signum() < 0) throw new IllegalArgumentException("Mốc chi tiêu không được âm");
            if (minSpend.stripTrailingZeros().scale() > 0) throw new IllegalArgumentException("Mốc chi tiêu là số đồng chẵn");
            if (pos == 0 && minSpend.signum() != 0) {
                throw new IllegalArgumentException("Hạng thấp nhất luôn có mốc 0đ");
            }
            if (pos > 0) {
                Map<String, Object> below = tiers.get(pos - 1);
                if (minSpend.compareTo((BigDecimal) below.get("minSpend")) <= 0) {
                    throw new IllegalArgumentException("Mốc phải lớn hơn mốc hạng " + below.get("tierName")
                            + " (" + money((BigDecimal) below.get("minSpend")) + ")");
                }
            }
            if (pos < tiers.size() - 1) {
                Map<String, Object> above = tiers.get(pos + 1);
                if (minSpend.compareTo((BigDecimal) above.get("minSpend")) >= 0) {
                    throw new IllegalArgumentException("Mốc phải nhỏ hơn mốc hạng " + above.get("tierName")
                            + " (" + money((BigDecimal) above.get("minSpend")) + ")");
                }
            }
            exec(con, "UPDATE membership_tiers SET min_spend = ? WHERE tier_id = ?::smallint", minSpend, tierId);
        }
        // Trần lưu trước quà: số mã / bật quà trong cùng lần lưu được kiểm theo trần mới
        if (caps != null) saveCaps(con, tiers, pos, caps);

        if (rewards != null) {
            for (TierRewardEdit r : rewards) {
                if (r.remove()) {
                    exec(con, "DELETE FROM tier_rewards WHERE tier_id = ?::smallint AND campaign_id = ?", tierId, r.campaignId());
                } else {
                    setTierReward(con, tierId, r.campaignId(), r.quantity(), r.active());
                }
            }
        }
    }

    private static String money(BigDecimal v) {
        return String.format("%,d", v.longValue()).replace(',', '.') + "đ";
    }

    /* =====================================================================
       QUÀ THEO HẠNG: tạo / sửa quà ngay tại dòng hạng (mỗi quà = 1 chiến dịch thuộc đúng 1 hạng)
       ===================================================================== */

    /** Mức quà: giảm số tiền hoặc %, đơn tối thiểu, số mã phát mỗi lần lên hạng, số ngày dùng mã */
    public record TierGift(String discountType, BigDecimal discountValue, BigDecimal maxDiscount, BigDecimal minOrder,
                           int quantity, Integer validDays) {}

    private static void checkGift(TierGift g) {
        if (!in(g.discountType(), "AMOUNT", "PERCENT")) throw new IllegalArgumentException("Chọn Giảm số tiền hoặc Giảm %");
        if (g.discountValue() == null || g.discountValue().signum() <= 0) throw new IllegalArgumentException("Nhập mức giảm");
        if ("PERCENT".equals(g.discountType())) {
            if (g.discountValue().compareTo(BigDecimal.valueOf(100)) > 0) throw new IllegalArgumentException("Phần trăm giảm từ 1 đến 100");
            if (g.maxDiscount() == null || g.maxDiscount().signum() <= 0) throw new IllegalArgumentException("Giảm theo % phải có mức giảm tối đa");
        }
        if (g.minOrder() != null && g.minOrder().signum() < 0) throw new IllegalArgumentException("Đơn tối thiểu không được âm");
        if (g.quantity() < 1 || g.quantity() > 20) throw new IllegalArgumentException("Số mã mỗi lần từ 1 đến 20");
        if (g.validDays() != null && (g.validDays() < 1 || g.validDays() > 3650)) throw new IllegalArgumentException("Số ngày dùng mã không hợp lệ");
    }

    /** "Quà hạng Đồng: giảm 20.000đ cho đơn từ 200.000đ" / "Quà hạng Vàng: giảm 8%, tối đa 80.000đ" */
    private static String giftName(String tierName, TierGift g) {
        String v = "PERCENT".equals(g.discountType())
                ? "giảm " + g.discountValue().stripTrailingZeros().toPlainString() + "%, tối đa " + money(g.maxDiscount())
                : "giảm " + money(g.discountValue());
        if (g.minOrder() != null && g.minOrder().signum() > 0) v += " cho đơn từ " + money(g.minOrder());
        return "Quà hạng " + tierName + ": " + v;
    }

    /** Thêm quà cho 1 hạng: tạo chiến dịch mã cá nhân, nguồn Quà lên hạng, đang chạy 12 tháng, gắn luôn vào hạng. */
    public static int createTierGift(Connection con, int tierId, TierGift g, int userId) throws SQLException {
        checkGift(g);
        Map<String, Object> t = one(con, "SELECT tier_code, tier_name FROM membership_tiers WHERE tier_id = ?::smallint AND is_active",
                tierId);
        if (t == null) throw new IllegalArgumentException("Không tìm thấy hạng");
        String base = ("QUA_" + t.get("tierCode")).toUpperCase().replaceAll("[^A-Z0-9_-]", "_");
        if (base.length() > 24) base = base.substring(0, 24);
        String code = base;
        for (int n = 2; one(con, "SELECT 1 FROM voucher_campaigns WHERE campaign_code = ?", code) != null; n++) {
            code = base + "_" + n;
        }
        Form f = new Form();
        f.campaignCode = code;
        f.campaignName = giftName((String) t.get("tierName"), g);
        f.source = "TIER_REWARD";
        f.tierId = tierId;
        f.discountType = g.discountType();
        f.discountValue = g.discountValue();
        f.maxDiscount = g.maxDiscount();
        f.minOrder = g.minOrder();
        f.validDaysAfterIssue = g.validDays() == null ? 90 : g.validDays();
        f.startsAt = OffsetDateTime.now();
        f.endsAt = f.startsAt.plusMonths(12);
        int id = save(con, f, userId);
        setStatus(con, id, "ACTIVE");
        setTierReward(con, tierId, id, g.quantity(), true);
        return id;
    }

    /**
     * Sửa mức quà của 1 hạng.
     * <ul>
     *   <li>Chưa phát mã nào: sửa thẳng chiến dịch, trả null.</li>
     *   <li>Đã phát mã (dù chưa ai dùng): KHÔNG sửa chiến dịch cũ, vì mã đã phát đọc luật giảm từ chiến dịch,
     *       sửa sẽ đổi luôn quà khách đang cầm. Tạo quà mới với mức mới gắn vào hạng, tắt quà cũ ở hạng
     *       (chiến dịch cũ vẫn chạy để mã đã phát dùng được tới hạn). Trả id quà mới.</li>
     * </ul>
     */
    public static Integer updateTierGift(Connection con, int tierId, int campaignId, TierGift g, int userId)
            throws SQLException {
        checkGift(g);
        Map<String, Object> c = one(con, """
                SELECT t.tier_name, c.status, tr.is_active,
                       EXISTS (SELECT 1 FROM tier_rewards o WHERE o.campaign_id = c.campaign_id AND o.tier_id <> tr.tier_id) AS shared,
                       EXISTS (SELECT 1 FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                               WHERE v.campaign_id = c.campaign_id AND vr.status IN ('HELD','APPLIED','RETURNED')) AS used,
                       EXISTS (SELECT 1 FROM vouchers v WHERE v.campaign_id = c.campaign_id) AS issued
                FROM tier_rewards tr
                JOIN voucher_campaigns c ON c.campaign_id = tr.campaign_id
                JOIN membership_tiers t  ON t.tier_id = tr.tier_id
                WHERE tr.tier_id = ?::smallint AND tr.campaign_id = ?
                FOR UPDATE OF c
                """, tierId, campaignId);
        if (c == null) throw new IllegalArgumentException("Quà này không thuộc hạng đã chọn");
        if ("ENDED".equals(c.get("status"))) throw new IllegalArgumentException("Quà đã kết thúc, không sửa được");
        if (Boolean.TRUE.equals(c.get("shared"))) throw new IllegalArgumentException("Quà đang gắn cho nhiều hạng, hãy tạo quà mới cho hạng này");
        if (Boolean.TRUE.equals(c.get("used")) || Boolean.TRUE.equals(c.get("issued"))) {
            // Tắt quà cũ TRƯỚC khi tạo quà mới: số mã của quà cũ không bị tính 2 lần vào trần số mã
            exec(con, "UPDATE tier_rewards SET is_active = false WHERE tier_id = ?::smallint AND campaign_id = ?",
                    tierId, campaignId);
            return createTierGift(con, tierId, g, userId);
        }
        checkGiftCaps(con, tierId, g.discountType(), g.discountValue(), g.maxDiscount());
        exec(con, """
                UPDATE voucher_campaigns SET campaign_name = ?, discount_type = ?, discount_value = ?, max_discount = ?,
                       min_order = ?, valid_days_after_issue = COALESCE(?::smallint, valid_days_after_issue), updated_at = now()
                WHERE campaign_id = ?
                """, giftName((String) c.get("tierName"), g), g.discountType(), g.discountValue(),
                "PERCENT".equals(g.discountType()) ? g.maxDiscount() : null,
                g.minOrder() == null ? BigDecimal.ZERO : g.minOrder(), g.validDays(), campaignId);
        setTierReward(con, tierId, campaignId, g.quantity(), Boolean.TRUE.equals(c.get("isActive")));
        return null;
    }
}
