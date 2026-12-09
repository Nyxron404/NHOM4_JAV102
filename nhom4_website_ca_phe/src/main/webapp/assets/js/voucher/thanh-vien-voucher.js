/* =====================================================================
   Trang thành viên - tab "Ưu đãi của tôi": các mã voucher cá nhân của khách đang đăng nhập.
   API: ../api/thanh-vien/tai-khoan?action=voucher (CustomerPortalController -> VoucherReads). Dùng tvApi, tvEsc, tvMoney, tvDate của thanh-vien-common.js
   ===================================================================== */
const VOUCHER_STATUS = {
    ACTIVE: ["Dùng được", "ok"], USED: ["Đã dùng", "muted"], REVOKED: ["Đã thu hồi", "muted"], EXPIRED: ["Hết hạn", "muted"]
};
const VOUCHER_REASON = {
    WELCOME: "Quà đăng ký", TIER_UP: "Quà lên hạng", MANUAL: "Cửa hàng tặng", COMPENSATE: "Mã bù", SHARED_CODE: ""
};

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
            box.innerHTML = emptyView("bi-ticket-perforated", "Chưa có ưu đãi nào. Lên hạng để nhận quà tri ân.");
            return;
        }
        box.innerHTML = list.map(v => {
            const [label, cls] = VOUCHER_STATUS[v.status] || [v.status, "muted"];
            const usable = v.status === "ACTIVE";
            return `
              <div class="tv-row" style="${usable ? "" : "opacity:.6"}">
                <div class="main">
                  <div class="title"><span style="font-family:ui-monospace,Menlo,Consolas,monospace;letter-spacing:1px">${tvEsc(v.code)}</span>
                    · ${tvEsc(v.campaignName)}</div>
                  <div class="sub">${voucherValue(v)}${Number(v.minOrder) > 0 ? " · đơn từ " + tvMoney(v.minOrder) : ""}
                    ${v.scope && v.scope !== "ALL" ? " · áp dụng một số sản phẩm" : ""}</div>
                  <div class="sub">${VOUCHER_REASON[v.issueReason] ? VOUCHER_REASON[v.issueReason] + " · " : ""}Hạn đến ${tvDate(v.validUntil)}
                    ${v.usedInvoiceNo ? " · dùng cho đơn " + tvEsc(v.usedInvoiceNo) : ""}</div>
                </div>
                <span class="badge ${cls === "ok" ? "text-bg-success" : "text-bg-secondary"}">${label}</span>
              </div>`;
        }).join("");
    } catch (e) {
        box.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}
