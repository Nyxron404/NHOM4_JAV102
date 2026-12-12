/* =====================================================================
   Trang thành viên - tab "Ưu đãi của tôi": mã voucher cá nhân + voucher hạng (mã chung) khách đủ hạng dùng.
   API: ../api/thanh-vien/tai-khoan?action=voucher (CustomerPortalController -> VoucherReads). Dùng tvApi, tvEsc, tvMoney, tvDate của thanh-vien-common.js
   ===================================================================== */
const VOUCHER_STATUS = {
    ACTIVE: ["Dùng được", "ok"], LOCKED: ["Chưa tới ngày dùng", "wait"], USED: ["Đã dùng", "muted"],
    REVOKED: ["Đã thu hồi", "muted"], EXPIRED: ["Hết hạn", "muted"]
};
const VOUCHER_BADGE = { ok: "text-bg-success", wait: "text-bg-warning", muted: "text-bg-secondary" };
const VOUCHER_REASON = {
    WELCOME: "Quà đăng ký", TIER_UP: "Quà lên hạng", TIER: "Ưu đãi hạng", MANUAL: "Cửa hàng tặng", COMPENSATE: "Mã bù", SHARED_CODE: "",
    HOLIDAY: "Quà ngày lễ cho mọi thành viên"
};

/** "dd/MM HH:mm" theo giờ máy khách */
function voucherFrom(value) {
    const d = new Date(value);
    const p = n => String(n).padStart(2, "0");
    return `${p(d.getDate())}/${p(d.getMonth() + 1)} ${p(d.getHours())}:${p(d.getMinutes())}`;
}

function voucherValue(v) {
    if (v.discountType === "PERCENT") return `Giảm ${Number(v.discountValue)}%, tối đa ${tvMoney(v.maxDiscount)}`;
    if (v.discountType === "AMOUNT") return "Giảm " + tvMoney(v.discountValue);
    return `Tặng ${v.giftQuantity || 1} túi ${tvEsc(v.giftVariantName || "")}`;
}

async function loadVouchers() {
    const box = document.getElementById("vouchers");
    box.innerHTML = '<div class="tv-state"><span class="spinner-border"></span></div>';
    try {
        const list = await tvApi("tai-khoan", { action: "voucher" });
        if (!list.length) {
            box.innerHTML = emptyView("bi-ticket-perforated", "Chưa có ưu đãi nào. Lên hạng để mở ưu đãi theo hạng.");
            return;
        }
        box.innerHTML = list.map(v => {
            let [label, cls] = VOUCHER_STATUS[v.status] || [v.status, "muted"];
            // Voucher hạng (mã chung): hết lượt trong kỳ 6 tháng
            if (v.issueReason === "TIER" && v.usesLeft === 0) [label, cls] = ["Hết lượt kỳ này", "muted"];
            const usable = (v.status === "ACTIVE" || v.status === "LOCKED") && !(v.issueReason === "TIER" && v.usesLeft === 0);
            let when = "Hạn đến " + tvDate(v.validUntil);
            if (v.status === "LOCKED") {
                when = `<span class="fw-bold" style="color:var(--c-accent)"><i class="bi bi-lock me-1"></i>Dùng được từ ${voucherFrom(v.validFrom)}</span> · ` + when;
            }
            if (v.status === "REVOKED") when = tvEsc(v.revokeNote || "Mã đã bị cửa hàng thu hồi");
            return `
              <div class="tv-row" style="${usable ? "" : "opacity:.6"}">
                <div class="main">
                  <div class="title"><span style="font-family:ui-monospace,Menlo,Consolas,monospace;letter-spacing:1px">${tvEsc(v.code)}</span>
                    · ${tvEsc(v.campaignName)}</div>
                  <div class="sub">${voucherValue(v)}${Number(v.minOrder) > 0 ? " · đơn từ " + tvMoney(v.minOrder) : ""}
                    ${v.scope && v.scope !== "ALL" ? " · áp dụng một số sản phẩm" : ""}</div>
                  <div class="sub">${v.issueReason === "TIER" ? "Ưu đãi hạng " + tvEsc(v.tierName || "") + " trở lên"
                        + (v.usesLeft != null ? " (còn " + v.usesLeft + " lượt kỳ này)" : "") + " · "
                        : VOUCHER_REASON[v.issueReason] ? VOUCHER_REASON[v.issueReason] + " · " : ""}${when}
                    ${v.usedInvoiceNo ? " · dùng cho đơn " + tvEsc(v.usedInvoiceNo) : ""}</div>
                </div>
                <span class="badge ${VOUCHER_BADGE[cls] || VOUCHER_BADGE.muted}">${label}</span>
              </div>`;
        }).join("");
    } catch (e) {
        box.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}
