package controllers.voucher;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import controllers.minhpvth08530.ApiException;
import controllers.minhpvth08530.AuthSession;
import controllers.minhpvth08530.BaseController;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServletRequest;
import service.voucher.HolidayVouchers;
import service.voucher.VoucherAdmin;
import service.voucher.VoucherService;

/**
 * Quản lý voucher (chủ cửa hàng, quyền VOUCHER_MANAGE - AuthFilter kiểm).
 * <pre>
 * GET  /api/voucher?action=list[&amp;status=]     danh sách chiến dịch + thống kê
 * GET  /api/voucher?action=detail&amp;id=          chiến dịch, phạm vi, mã, hạng gắn quà
 * GET  /api/voucher?action=options              sản phẩm, biến thể, hạng (cho form)
 * POST /api/voucher action=save                 tạo / sửa chiến dịch (các ô của form)
 * POST /api/voucher action=status  id, status   ACTIVE | PAUSED | ENDED
 * POST /api/voucher action=delete  id           xóa chiến dịch nháp
 * POST /api/voucher action=shared  id, code     tạo mã chung
 * POST /api/voucher action=issue   id, phone, quantity     phát mã cá nhân cho khách
 * POST /api/voucher action=revoke  voucherId, note         thu hồi mã chưa dùng
 * POST /api/voucher action=tierReward tierId, id, quantity, active
 * POST /api/voucher action=tierGiftCreate tierId, discountType, discountValue, maxDiscount, minOrder, quantity, validDays
 * POST /api/voucher action=tierGiftUpdate tierId, id, (các ô như trên)  sửa mức quà
 *                                    (đã phát mã thì tạo quà mới, tắt quà cũ: mã đã phát giữ mức cũ)
 * POST /api/voucher action=tierSave tierId, [minSpend], [caps=1 maxPercent, maxAmount (trống = không giới hạn)],
 *                                    rewards=campaignId:soMa:1/0:xoa(1/0),...
 *                                    sửa mốc / trần quyền lợi cần thêm quyền TIER_MANAGE
 * GET  /api/voucher?action=holidays            12/12 lịch lễ + ngày lần tới + chiến dịch năm đó
 * POST /api/voucher action=holidaySave id, leadDays, durationDays, discountType, discountValue, maxDiscount,
 *                                    minOrder, autoIssue, active        sửa mẫu quà của 1 lễ
 * POST /api/voucher action=holidayPrepare id   tạo chiến dịch Nháp cho lần tới của lễ
 * </pre>
 */
@WebServlet("/api/voucher")
public class VoucherAdminController extends BaseController {

    @Override
    protected String writePermission() {
        return "VOUCHER_MANAGE";
    }

    @Override
    protected Object handleGet(HttpServletRequest request) throws Exception {
        String action = text(request, "action");
        return switch (action == null ? "list" : action) {
            case "list" -> Tx.run(con -> VoucherAdmin.list(con, text(request, "status")), true);
            case "detail" -> found(Tx.run(con -> VoucherAdmin.detail(con, requiredInt(request, "id", "chiến dịch")), true),
                    "chiến dịch");
            case "options" -> {
                Map<String, Object> m = Tx.run(VoucherAdmin::options, true);
                m.put("canEditTier", AuthSession.can(AuthSession.current(request), "TIER_MANAGE"));
                yield m;
            }
            case "holidays" -> Tx.run(HolidayVouchers::calendar, true);
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ: " + action);
        };
    }

    @Override
    protected Object handlePost(HttpServletRequest request) throws Exception {
        int userId = currentUserId(request);
        switch (action(request)) {
            case "save" -> {
                VoucherAdmin.Form f = form(request);
                boolean isNew = f.campaignId == null;
                // 14/12 tạo voucher 1 bước: tích "Kích hoạt ngay" thì chạy luôn; voucher thường nhập SĐT thì phát luôn mã
                boolean activate = isNew && "true".equals(request.getParameter("activateNow"));
                String phone = isNew && text(request, "issuePhone") != null ? normalizePhone(text(request, "issuePhone")) : null;
                List<String> issued = new java.util.ArrayList<>();
                int id = Tx.run(con -> {
                    int cid = VoucherAdmin.save(con, f, userId);
                    if (activate || phone != null) VoucherAdmin.setStatus(con, cid, "ACTIVE");
                    if (phone != null && "MANUAL".equals(f.source)) {
                        issued.addAll(VoucherService.issueByPhone(con, cid, phone, 1, userId));
                    }
                    return cid;
                });
                String msg = isNew ? "Đã tạo voucher " + f.campaignCode : "Đã lưu voucher";
                if (activate || phone != null) msg += ", đang chạy";
                if (!issued.isEmpty()) msg += ". Đã phát mã " + String.join(", ", issued) + " cho khách " + phone;
                return ok(msg, "campaignId", id);
            }
            case "status" -> {
                int id = requiredInt(request, "id", "chiến dịch");
                String status = text(request, "status");
                Tx.run(con -> { VoucherAdmin.setStatus(con, id, status == null ? "" : status); return null; });
                return ok("Đã cập nhật trạng thái");
            }
            case "delete" -> {
                int id = requiredInt(request, "id", "chiến dịch");
                Tx.run(con -> { VoucherAdmin.deleteDraft(con, id); return null; });
                return ok("Đã xóa voucher nháp");
            }
            case "shared" -> {
                int id = requiredInt(request, "id", "chiến dịch");
                String code = Tx.run(con -> VoucherAdmin.createShared(con, id, text(request, "code"), userId));
                return ok("Đã tạo mã " + code, "code", code);
            }
            case "issue" -> {
                int id = requiredInt(request, "id", "chiến dịch");
                String phone = normalizePhone(text(request, "phone"));
                Integer q = optionalInt(request, "quantity");
                List<String> codes = Tx.run(con -> VoucherService.issueByPhone(con, id, phone, q == null ? 1 : q, userId));
                return ok("Đã phát " + codes.size() + " mã: " + String.join(", ", codes), "codes", codes);
            }
            case "revoke" -> {
                long voucherId = Long.parseLong(request.getParameter("voucherId"));
                String note = text(request, "note");
                Tx.run(con -> { VoucherAdmin.revoke(con, voucherId, note); return null; });
                return ok("Đã thu hồi mã");
            }
            case "holidaySave" -> {
                int id = requiredInt(request, "id", "ngày lễ");
                Integer lead = optionalInt(request, "leadDays");
                Integer dur = optionalInt(request, "durationDays");
                String type = text(request, "discountType");
                BigDecimal value = decimal(request, "discountValue");
                BigDecimal max = decimal(request, "maxDiscount");
                BigDecimal min = decimal(request, "minOrder");
                boolean auto = "true".equals(request.getParameter("autoIssue"));
                boolean active = !"false".equals(request.getParameter("active"));
                Tx.run(con -> { HolidayVouchers.save(con, id, lead == null ? 0 : lead, dur == null ? 0 : dur, type,
                        value, max, min, auto, active); return null; });
                return ok("Đã lưu quà ngày lễ");
            }
            case "holidayPrepare" -> {
                int id = requiredInt(request, "id", "ngày lễ");
                // 14/12 chủ bấm "Tạo voucher" = đã duyệt: tạo mã chung và cho chạy luôn (dùng được từ ngày mở của lễ)
                Integer cid = Tx.run(con -> {
                    Integer c = HolidayVouchers.prepare(con, id, userId);
                    if (c != null) VoucherAdmin.setStatus(con, c, "ACTIVE");
                    return c;
                });
                if (cid == null) throw new IllegalArgumentException("Lễ này năm nay đã có voucher (hoặc đã xóa)");
                String code = Tx.run(con -> {
                    java.util.List<java.util.Map<String, Object>> r = HolidayVouchers.calendar(con);
                    return r.stream().filter(h -> h.get("campaign") instanceof java.util.Map<?, ?> m && cid.equals(m.get("campaignId")))
                            .map(h -> String.valueOf(((java.util.Map<?, ?>) h.get("campaign")).get("sharedCode")))
                            .findFirst().orElse("");
                }, true);
                return ok("Đã tạo voucher " + code + ", khách dùng được từ ngày mở của lễ", "campaignId", cid);
            }
            case "tierReward" -> {
                int tierId = requiredInt(request, "tierId", "hạng");
                int id = requiredInt(request, "id", "chiến dịch");
                Integer q = optionalInt(request, "quantity");
                boolean active = !"false".equals(request.getParameter("active"));
                Tx.run(con -> { VoucherAdmin.setTierReward(con, tierId, id, q == null ? 1 : q, active); return null; });
                return ok("Đã lưu quà hạng");
            }
            case "tierGiftCreate" -> {
                int tierId = requiredInt(request, "tierId", "hạng");
                VoucherAdmin.TierGift g = gift(request);
                int id = Tx.run(con -> VoucherAdmin.createTierGift(con, tierId, g, userId));
                return ok("Đã thêm quà cho hạng", "campaignId", id);
            }
            case "tierGiftUpdate" -> {
                int tierId = requiredInt(request, "tierId", "hạng");
                int id = requiredInt(request, "id", "quà");
                VoucherAdmin.TierGift g = gift(request);
                Integer newId = Tx.run(con -> VoucherAdmin.updateTierGift(con, tierId, id, g, userId));
                return newId == null ? ok("Đã lưu quà")
                        : ok("Quà cũ đã phát mã nên đã tạo quà mới theo mức mới và tắt quà cũ. Mã đã phát giữ mức cũ",
                             "campaignId", newId);
            }
            case "tierSave" -> {
                int tierId = requiredInt(request, "tierId", "hạng");
                BigDecimal minSpend = decimal(request, "minSpend");
                if (minSpend != null && !AuthSession.can(AuthSession.current(request), "TIER_MANAGE")) {
                    throw new ApiException(403, "Bạn không có quyền sửa mốc chi tiêu của hạng");
                }
                VoucherAdmin.TierCaps caps = null;
                if ("1".equals(text(request, "caps"))) {
                    if (!AuthSession.can(AuthSession.current(request), "TIER_MANAGE")) {
                        throw new ApiException(403, "Bạn không có quyền sửa quyền lợi hạng");
                    }
                    caps = new VoucherAdmin.TierCaps(decimal(request, "maxPercent"), decimal(request, "maxAmount"));
                }
                VoucherAdmin.TierCaps capsF = caps;
                List<VoucherAdmin.TierRewardEdit> rewards = new ArrayList<>();
                String raw = text(request, "rewards");
                if (raw != null) for (String part : raw.split(",")) {
                    if (part.isBlank()) continue;
                    String[] f = part.strip().split(":");
                    if (f.length != 4) throw new IllegalArgumentException("Dữ liệu quà không hợp lệ");
                    rewards.add(new VoucherAdmin.TierRewardEdit(Integer.parseInt(f[0]), Integer.parseInt(f[1]),
                            "1".equals(f[2]), "1".equals(f[3])));
                }
                Tx.run(con -> { VoucherAdmin.saveTier(con, tierId, minSpend, capsF, rewards); return null; });
                return ok("Đã lưu hạng");
            }
            default -> throw new IllegalArgumentException("Thao tác không hợp lệ");
        }
    }

    private static VoucherAdmin.TierGift gift(HttpServletRequest r) {
        Integer q = optionalInt(r, "quantity");
        return new VoucherAdmin.TierGift(text(r, "discountType"), decimal(r, "discountValue"), decimal(r, "maxDiscount"),
                decimal(r, "minOrder"), q == null ? 1 : q, optionalInt(r, "validDays"));
    }

    private static VoucherAdmin.Form form(HttpServletRequest r) {
        VoucherAdmin.Form f = new VoucherAdmin.Form();
        f.campaignId = optionalInt(r, "campaignId");
        String code = text(r, "campaignCode");
        f.campaignCode = code == null ? null : code.strip().toUpperCase();
        f.campaignName = text(r, "campaignName") == null ? null : text(r, "campaignName").strip();
        f.codeType = text(r, "codeType");
        f.source = text(r, "source") == null ? "MANUAL" : text(r, "source");
        f.discountType = text(r, "discountType");
        f.scope = text(r, "scope") == null ? "ALL" : text(r, "scope");
        f.discountValue = decimal(r, "discountValue");
        f.maxDiscount = decimal(r, "maxDiscount");
        f.minOrder = decimal(r, "minOrder");
        f.giftVariantId = optionalInt(r, "giftVariantId");
        f.giftQuantity = optionalInt(r, "giftQuantity");
        f.validDaysAfterIssue = optionalInt(r, "validDaysAfterIssue");
        f.totalLimit = optionalInt(r, "totalLimit");
        f.perCustomerLimit = optionalInt(r, "perCustomerLimit");
        f.requiresMember = "true".equals(r.getParameter("requiresMember"));
        f.tierId = optionalInt(r, "tierId");
        f.startsAt = dateTime(r, "startsAt");
        f.endsAt = dateTime(r, "endsAt");
        f.promoNoticeNo = text(r, "promoNoticeNo");
        String nd = text(r, "promoNoticeDate");
        f.promoNoticeDate = nd == null ? null : LocalDate.parse(nd);
        f.productIds = ids(r, "productIds");
        f.variantIds = ids(r, "variantIds");
        return f;
    }

    private static BigDecimal decimal(HttpServletRequest r, String name) {
        String v = text(r, name);
        if (v == null) return null;
        String n = v.replace(" ", "").replace("đ", "");
        if (n.matches("\\d{1,3}([.,]\\d{3})+")) n = n.replace(".", "").replace(",", "");   // "50.000" -> 50000
        else n = n.replace(",", ".");                                                        // "8,5" -> 8.5
        return n.isEmpty() ? null : new BigDecimal(n);
    }

    private static List<Integer> ids(HttpServletRequest r, String name) {
        List<Integer> list = new ArrayList<>();
        String v = text(r, name);
        if (v != null) for (String p : v.split(",")) if (!p.isBlank()) list.add(Integer.valueOf(p.strip()));
        return list;
    }

    /** +84 / 84 / có khoảng trắng -> 0xxxxxxxxx */
    static String normalizePhone(String raw) {
        if (raw == null) throw new IllegalArgumentException("Nhập SĐT khách");
        String d = raw.replaceAll("\\D", "");
        if (d.startsWith("84") && d.length() == 11) d = "0" + d.substring(2);
        if (!d.matches("0\\d{9}")) throw new IllegalArgumentException("SĐT phải đủ 10 số");
        return d;
    }

}
