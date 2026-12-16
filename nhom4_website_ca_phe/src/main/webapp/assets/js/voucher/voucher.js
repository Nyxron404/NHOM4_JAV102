/* =====================================================================
   QUẢN LÝ VOUCHER (pages/voucher/voucher.html) - chủ cửa hàng
   Danh sách chiến dịch + thống kê, form tạo / sửa, kích hoạt / tạm dừng / kết thúc,
   tạo mã chung, phát mã cá nhân theo SĐT, thu hồi mã, gắn quà cho từng hạng thành viên.
   API: ../../api/voucher
   ===================================================================== */
const VC_API = "../../api/voucher";
const VC_STATUS = { DRAFT: "Nháp", ACTIVE: "Đang chạy", PAUSED: "Tạm dừng", ENDED: "Đã kết thúc",
                    USED: "Đã dùng", REVOKED: "Thu hồi" };
const VC_SOURCE = { MANUAL: "Voucher thường", TIER_REWARD: "Voucher lên hạng", WELCOME: "Voucher thường (tự phát khi đăng ký)",
                    HOLIDAY: "Quà ngày lễ" };
const VC_REASON = { MANUAL: "Phát tay", SHARED_CODE: "Mã chung", TIER_UP: "Lên hạng", WELCOME: "Đăng ký", COMPENSATE: "Mã bù", HOLIDAY: "Quà lễ" };
let vcOptions = null;
let vcCurrent = null;            // id chiến dịch đang xem chi tiết

function vcEsc(t) {
    return String(t ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}
function vcMoney(v) { return v == null ? "" : Number(v).toLocaleString("vi-VN") + "đ"; }
function vcDate(v) {
    return v ? new Date(v).toLocaleString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric", hour: "2-digit", minute: "2-digit" }) : "";
}
/** ISO -> giá trị ô datetime-local theo giờ máy */
function vcLocal(v) {
    if (!v) return "";
    const d = new Date(v);
    const p = n => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

async function vcCall(params, post) {
    const url = post ? VC_API : VC_API + "?" + new URLSearchParams(params);
    const res = await fetch(url, post ? {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: new URLSearchParams(params)
    } : undefined);
    let data = {};
    try { data = await res.json(); } catch (e) { /* không phải JSON */ }
    if (!res.ok || data.ok === false) throw new Error(data.error || "Lỗi " + res.status);
    return data;
}

function vcValue(c) {
    if (c.discountType === "PERCENT") return `${Number(c.discountValue)}% (tối đa ${vcMoney(c.maxDiscount)})`;
    if (c.discountType === "AMOUNT") return vcMoney(c.discountValue);
    return `Tặng ${c.giftQuantity || 1} túi${c.giftVariantName ? " " + vcEsc(c.giftVariantName) : ""}`;
}

/* ---------- Danh sách ---------- */
async function vcLoadList() {
    const body = document.getElementById("list");
    try {
        const list = await vcCall({ action: "list", status: document.getElementById("fStatus").value });
        body.innerHTML = list.length ? list.map(c => `
          <tr data-id="${c.campaignId}" tabindex="0" role="button" style="cursor:pointer" class="${c.campaignId === vcCurrent ? "table-active" : ""}">
            <td><div class="fw-bold">${vcEsc(c.campaignName)}</div><div class="small text-muted vc-mono">${vcEsc(c.campaignCode)}</div></td>
            <td>${c.codeType === "SHARED" ? "Mã chung" : "Mã cá nhân"}<div class="small text-muted">${VC_SOURCE[c.source] || ""}</div></td>
            <td>${vcValue(c)}${Number(c.minOrder) > 0 ? `<div class="small text-muted">Đơn từ ${vcMoney(c.minOrder)}</div>` : ""}</td>
            <td class="small">${vcDate(c.startsAt)}<br>${vcDate(c.endsAt)}</td>
            <td><span class="vc-status s-${c.status}">${VC_STATUS[c.status]}</span></td>
            <td class="text-end">${c.codeCount}</td>
            <td class="text-end">${c.usedCount}${c.totalLimit ? " / " + c.totalLimit : ""}${Number(c.heldCount) ? `<div class="small text-muted">${c.heldCount} đang giữ</div>` : ""}</td>
            <td class="text-end">${vcMoney(c.discountTotal)}</td>
            <td class="text-end">${vcMoney(c.revenue)}</td>
          </tr>`).join("")
            : '<tr><td colspan="9" class="text-center text-muted py-4">Chưa có voucher nào</td></tr>';
        body.querySelectorAll("tr[data-id]").forEach(tr => {
            tr.addEventListener("click", () => vcShowDetail(Number(tr.dataset.id)));
            tr.addEventListener("keydown", e => {
                if (e.key === "Enter" || e.key === " ") {
                    e.preventDefault();
                    vcShowDetail(Number(tr.dataset.id));
                }
            });
        });
    } catch (e) {
        body.innerHTML = `<tr><td colspan="9" class="text-danger">${vcEsc(e.message)}</td></tr>`;
    }
}

function vcDetailOffcanvas() {
    return bootstrap.Offcanvas.getOrCreateInstance(document.getElementById("detailOffcanvas"));
}

/* ---------- Chi tiết ---------- */
async function vcShowDetail(id) {
    vcCurrent = id;
    const box = document.getElementById("detail");
    const title = document.getElementById("detailTitle");
    if (title) title.textContent = "Chi tiết voucher";
    box.innerHTML = '<div class="text-muted">Đang tải…</div>';
    vcDetailOffcanvas().show();
    let c;
    try {
        c = await vcCall({ action: "detail", id });
    } catch (e) {
        box.innerHTML = `<div class="text-danger">${vcEsc(e.message)}</div>`;
        return;
    }
    if (title) title.textContent = c.campaignName || "Chi tiết voucher";
    document.querySelectorAll("#list tr[data-id]").forEach(tr => tr.classList.toggle("table-active", Number(tr.dataset.id) === id));
    const actions = [];
    if (c.status !== "ENDED") actions.push(`<button class="btn btn-sm btn-outline-secondary" data-act="edit"><i class="bi bi-pencil"></i> Sửa</button>`);
    if (c.status === "DRAFT" || c.status === "PAUSED") actions.push(`<button class="btn btn-sm btn-success" data-act="ACTIVE"><i class="bi bi-play-fill"></i> Kích hoạt</button>`);
    if (c.status === "ACTIVE") actions.push(`<button class="btn btn-sm btn-warning" data-act="PAUSED"><i class="bi bi-pause-fill"></i> Tạm dừng</button>`);
    if (c.status !== "ENDED") actions.push(`<button class="btn btn-sm btn-outline-danger" data-act="ENDED"><i class="bi bi-stop-fill"></i> Kết thúc</button>`);
    if (c.status === "DRAFT" && Number(c.codeCount) === 0) actions.push(`<button class="btn btn-sm btn-outline-danger" data-act="delete"><i class="bi bi-trash"></i> Xóa nháp</button>`);

    const issueBox = c.status === "ENDED" ? "" : c.codeType === "SHARED" ? `
        <div class="d-flex gap-2 align-items-center flex-wrap">
          <input class="form-control form-control-sm vc-mono" id="sharedCode" placeholder="Mã chung, VD KHAITRUONG" style="max-width:240px;text-transform:uppercase" />
          <button class="btn btn-sm btn-primary" id="btnShared"><i class="bi bi-plus-lg"></i> Tạo mã chung</button>
        </div>` : `
        <div class="d-flex gap-2 align-items-center flex-wrap">
          <input class="form-control form-control-sm" id="issuePhone" placeholder="SĐT thành viên" inputmode="numeric" style="max-width:180px" />
          <input class="form-control form-control-sm" id="issueQty" type="number" min="1" max="20" value="1" style="max-width:80px" title="Số mã" />
          <button class="btn btn-sm btn-primary" id="btnIssue"><i class="bi bi-send"></i> Phát mã cho khách</button>
          <span class="small text-muted">Mã sinh ngẫu nhiên, khách thấy ở trang thành viên.</span>
        </div>`;
    const targets = c.scope !== "ALL" && c.discountType !== "GIFT_ITEM"
        ? `<div class="small mt-1">Áp dụng: ${c.targets.map(t => vcEsc(t.name)).join(", ")}</div>` : "";
    box.innerHTML = `
      <div class="d-flex flex-wrap gap-2 align-items-start">
        <div class="me-auto">
          <h5 class="m-0">${vcEsc(c.campaignName)} <span class="vc-status s-${c.status}">${VC_STATUS[c.status]}</span></h5>
          <div class="small text-muted"><span class="vc-mono">${vcEsc(c.campaignCode)}</span> ·
            ${c.codeType === "SHARED" ? "Mã chung" : "Mã cá nhân"} · ${VC_SOURCE[c.source]} ·
            ${vcValue(c)}${Number(c.minOrder) > 0 ? " · đơn từ " + vcMoney(c.minOrder) : ""} ·
            ${vcDate(c.startsAt)} → ${vcDate(c.endsAt)}
            ${c.validDaysAfterIssue ? " · mã dùng trong " + c.validDaysAfterIssue + " ngày" : ""}
            ${c.requiresMember ? " · chỉ thành viên" : ""}
            ${c.codeType === "PERSONAL" ? " · mỗi mã dùng " + (c.perCustomerLimit || 1) + " lần"
              : c.perCustomerLimit ? " · " + c.perCustomerLimit + " lượt / khách" : ""}
</div>
          ${targets}
          ${c.tiers.length ? `<div class="small mt-1">Voucher theo hạng: khách hạng ${c.tiers.map(t => vcEsc(t.tierName)).join(", ")} trở lên dùng được</div>` : ""}
        </div>
        <div class="d-flex gap-1 flex-wrap">${actions.join("")}</div>
      </div>
      <ul class="nav nav-tabs mt-2" id="vcTabs">
        <li class="nav-item"><a class="nav-link active" href="#" data-tab="codes">Mã (${c.codes.length})</a></li>
        <li class="nav-item"><a class="nav-link" href="#" data-tab="stats">Thống kê</a></li>
      </ul>
      <div data-pane="codes" class="pt-2">
      ${issueBox}
      <div class="text-danger small mt-1" id="detailErr"></div>
      <table class="table table-sm mt-2 align-middle">
        <thead><tr><th>Mã</th><th>Khách</th><th>Lý do phát</th><th>Hạn dùng</th><th>Trạng thái</th><th class="text-end">Lượt dùng</th><th></th></tr></thead>
        <tbody>${c.codes.length ? c.codes.map(v => `
          <tr>
            <td class="vc-mono">${vcEsc(v.code)}</td>
            <td>${v.customerName ? vcEsc(v.customerName) + ` <span class="text-muted">${vcEsc(v.customerPhone || "")}</span>` : '<span class="text-muted">—</span>'}</td>
            <td>${VC_REASON[v.issueReason] || vcEsc(v.issueReason)}</td>
            <td class="small">${vcDate(v.validFrom)} → ${vcDate(v.validUntil)}</td>
            <td><span class="vc-status s-${v.status}">${VC_STATUS[v.status] || v.status}</span>
              ${v.revokeNote ? `<div class="small text-muted">${vcEsc(v.revokeNote)}</div>` : ""}</td>
            <td class="text-end">${v.usedCount}</td>
            <td class="text-end">${v.status === "ACTIVE" ? `<button class="btn btn-sm btn-outline-danger" data-revoke="${v.voucherId}">Thu hồi</button>` : ""}</td>
          </tr>`).join("") : '<tr><td colspan="7" class="text-muted">Chưa có mã</td></tr>'}</tbody>
      </table>
      </div>
      <div data-pane="stats" class="pt-2" hidden>
        <div class="row g-3 mb-2">
          <div class="col-auto">Lượt dùng: <b>${c.usedCount}</b>${c.totalLimit ? " / " + c.totalLimit : ""}</div>
          <div class="col-auto">Đang giữ ở đơn chờ: <b>${c.heldCount}</b></div>
          <div class="col-auto">Tổng tiền giảm: <b>${vcMoney(c.discountTotal)}</b></div>
          <div class="col-auto">Doanh thu đơn có mã: <b>${vcMoney(c.revenue)}</b></div>
        </div>
        <table class="table table-sm align-middle">
          <thead><tr><th>Thời gian</th><th>Hóa đơn</th><th>Mã</th><th class="text-end">Nền tính giảm</th><th class="text-end">Giảm</th><th class="text-end">Phải thu</th><th>Trạng thái</th></tr></thead>
          <tbody>${(c.redemptions || []).length ? c.redemptions.map(x => `
            <tr><td class="small">${vcDate(x.createdAt)}</td>
              <td><a href="../longdtta00178/hoa-don.html?id=${x.salesInvoiceId}" target="_blank">${vcEsc(x.invoiceNo)}</a></td>
              <td class="vc-mono">${vcEsc(x.code)}</td>
              <td class="text-end">${vcMoney(x.basisAmount)}</td><td class="text-end">${vcMoney(x.discountAmount)}</td>
              <td class="text-end">${vcMoney(x.netAmount)}</td>
              <td>${{ HELD: "Đang giữ", APPLIED: "Đã dùng", RETURNED: "Trả hết đơn" }[x.status] || x.status}</td></tr>`).join("")
            : '<tr><td colspan="7" class="text-muted">Chưa có đơn dùng mã</td></tr>'}</tbody>
        </table>
      </div>`;
    box.querySelectorAll("#vcTabs [data-tab]").forEach(a => a.addEventListener("click", e => {
        e.preventDefault();
        box.querySelectorAll("#vcTabs .nav-link").forEach(x => x.classList.toggle("active", x === a));
        box.querySelectorAll("[data-pane]").forEach(p => { p.hidden = p.dataset.pane !== a.dataset.tab; });
    }));

    const err = text => { document.getElementById("detailErr").textContent = text; };
    box.querySelectorAll("[data-act]").forEach(b => b.addEventListener("click", async () => {
        const act = b.dataset.act;
        if (act === "edit") { vcOpenForm(c).catch(e => cmsToast(e.message, "error")); return; }
        try {
            if (act === "delete") {
                if (!(await cmsConfirm("Xóa voucher nháp này?", { okText: "Xóa", danger: true }))) return;
                await vcCall({ action: "delete", id }, true);
                vcDetailOffcanvas().hide();
                vcCurrent = null;
            } else {
                if (act === "ENDED" && !(await cmsConfirm("Kết thúc voucher? Mã chưa dùng không áp được nữa, không mở lại được.", { okText: "Kết thúc", danger: true }))) return;
                await vcCall({ action: "status", id, status: act }, true);
                await vcShowDetail(id);
            }
            vcLoadList();
        } catch (e) { err(e.message); }
    }));
    const btnShared = document.getElementById("btnShared");
    if (btnShared) btnShared.addEventListener("click", async () => {
        try {
            await vcCall({ action: "shared", id, code: document.getElementById("sharedCode").value }, true);
            await vcShowDetail(id); vcLoadList();
        } catch (e) { err(e.message); }
    });
    const btnIssue = document.getElementById("btnIssue");
    if (btnIssue) btnIssue.addEventListener("click", async () => {
        try {
            const r = await vcCall({ action: "issue", id, phone: document.getElementById("issuePhone").value,
                                     quantity: document.getElementById("issueQty").value }, true);
            await vcShowDetail(id); vcLoadList();
            err("");
            cmsToast(r.message, "ok");
        } catch (e) { err(e.message); }
    });
    box.querySelectorAll("[data-revoke]").forEach(b => b.addEventListener("click", async () => {
        const note = await cmsPrompt("Lý do thu hồi mã?", { okText: "Thu hồi", danger: true, placeholder: "Nhập lý do..." });
        if (!note || !note.trim()) return;
        try {
            await vcCall({ action: "revoke", voucherId: b.dataset.revoke, note: note.trim() }, true);
            await vcShowDetail(id); vcLoadList();
        } catch (e) { err(e.message); }
    }));
}

/* ---------- Form ---------- */
async function vcLoadOptions() {
    if (!vcOptions) vcOptions = await vcCall({ action: "options" });
    return vcOptions;
}

function vcFormSync() {
    const f = document.getElementById("form");
    const type = f.discountType.value;
    f.querySelectorAll("[data-show]").forEach(el => { el.hidden = !el.dataset.show.split(" ").includes(type); });
    document.getElementById("valueLabel").textContent = type === "PERCENT" ? "Mức giảm (%)" : "Số tiền giảm (đ)";
    const isNew = !f.campaignId.value;
    const tierGift = f.source.value === "TIER_REWARD";
    // 11/12: voucher theo hạng = MÃ CHUNG (khách đủ hạng nhập mã / chọn ở quầy); voucher thường = mã riêng từng khách
    f.codeType.value = tierGift ? "SHARED" : "PERSONAL";
    document.getElementById("limitLabel").textContent = tierGift ? "Lượt mỗi khách trong 6 tháng" : "Số lần dùng mỗi mã";
    // Mã cá nhân luôn gắn thành viên, voucher hạng tự kiểm hạng: ô "Chỉ thành viên" không có tác dụng
    // Bootstrap .d-flex có !important nên thuộc tính hidden không ẩn được: dùng d-none / d-flex
    const rm = document.getElementById("reqMemberBox");
    rm.classList.toggle("d-none", true);
    rm.classList.toggle("d-flex", false);
    document.getElementById("tierBox").hidden = !tierGift;
    f.tierId.disabled = !(isNew && tierGift);
    const capHint = document.getElementById("tierCapHint");
    const tier = vcOptions && vcOptions.tiers.find(t => String(t.tierId) === f.tierId.value);
    capHint.hidden = !(tierGift && tier);
    if (tier) capHint.innerHTML = "Mức của hạng " + vcEsc(tier.tierName) + ": " + vcCapsText(tier)
        + (vcCaps(tier).amt != null ? ". Mỗi lần dùng giảm không quá " + vcMoney(vcCaps(tier).amt) + " (để trống Giảm tối đa = lấy mức này)." : "");
    document.getElementById("welcomeBox").hidden = tierGift;
    // 14/12 Kích hoạt ngay: chỉ khi tạo mới. Phát ngay cho SĐT: voucher thường phát tay (không tích tự phát khi đăng ký)
    document.getElementById("activateBox").classList.toggle("d-none", !isNew);
    document.getElementById("activateBox").classList.toggle("d-flex", isNew);
    document.getElementById("issueNowBox").hidden = !(isNew && !tierGift && !document.getElementById("autoWelcome").checked);
    vcEndsHint();
    const scope = type === "GIFT_ITEM" ? "ALL" : f.scope.value;
    document.getElementById("targetsBox").hidden = scope === "ALL";
    document.getElementById("targetsLabel").textContent = scope === "PRODUCT" ? "sản phẩm" : "biến thể";
    vcRenderTargets();
}

/** Voucher theo hạng: khách vừa lên hạng chỉ dùng được sau số ngày đổi trả (tier.reward_delay_days) */
function vcEndsHint() {
    const f = document.getElementById("form");
    const hint = document.getElementById("endsHint");
    const delay = vcOptions ? Number(vcOptions.rewardDelayDays || 7) : 7;
    const ends = f.endsAt.value ? new Date(f.endsAt.value) : null;
    if (f.source.value !== "TIER_REWARD" || !ends) { hint.hidden = true; return; }
    const last = new Date(ends.getTime() - delay * 86400000);
    hint.hidden = false;
    hint.className = "form-text" + (last.getTime() < Date.now() ? " text-danger" : "");
    hint.textContent = `Khách vừa lên hạng dùng được ưu đãi hạng sau ${delay} ngày (hết hạn đổi trả): lên hạng sau ${last.toLocaleDateString("vi-VN")} sẽ không kịp dùng voucher này.`;
}

let vcChecked = { PRODUCT: new Set(), VARIANT: new Set() };
function vcRenderTargets() {
    const f = document.getElementById("form");
    const scope = f.scope.value;
    if (scope === "ALL" || !vcOptions) return;
    const items = scope === "PRODUCT" ? vcOptions.products : vcOptions.variants;
    const q = document.getElementById("targetsFilter").value.trim().toLowerCase();
    const set = vcChecked[scope];
    document.getElementById("targets").innerHTML = items
        .filter(i => !q || String(i.name).toLowerCase().includes(q) || set.has(i.id))
        .map(i => `<div class="form-check"><input class="form-check-input" type="checkbox" value="${i.id}" id="t${scope}${i.id}"
                    ${set.has(i.id) ? "checked" : ""}><label class="form-check-label" for="t${scope}${i.id}">${vcEsc(i.name)}</label></div>`)
        .join("");
    document.querySelectorAll("#targets input").forEach(cb => cb.addEventListener("change", () => {
        const v = Number(cb.value);
        cb.checked ? set.add(v) : set.delete(v);
    }));
}

async function vcOpenForm(c) {
    const opt = await vcLoadOptions();
    const f = document.getElementById("form");
    f.reset();
    f.querySelectorAll("option[data-old]").forEach(o => o.remove());
    f.codeType.value = "PERSONAL";      // ô ẩn: reset() không trả lại giá trị mặc định
    f.campaignId.value = "";            // ô ẩn: sửa xong bấm Tạo mới vẫn còn id cũ -> lưu đè chiến dịch cũ
    document.getElementById("autoWelcome").checked = false;
    f.scope.value = "ALL";
    document.getElementById("formErr").textContent = "";
    f.giftVariantId.innerHTML = '<option value="">Chọn biến thể</option>'
        + opt.variants.map(v => `<option value="${v.id}">${vcEsc(v.name)}</option>`).join("");
    // Hạng nhận quà: bỏ hạng thấp nhất (khách mới, dùng Quà đăng ký)
    f.tierId.innerHTML = '<option value="">Chọn hạng</option>'
        + opt.tiers.slice(1).map(t => `<option value="${t.tierId}">${vcEsc(t.tierName)} (từ ${vcMoney(t.minSpend)})</option>`).join("");
    vcChecked = { PRODUCT: new Set(), VARIANT: new Set() };
    const locked = !!(c && (Number(c.usedCount) > 0 || Number(c.heldCount) > 0));
    document.getElementById("formLocked").hidden = !locked;
    document.getElementById("formTitle").textContent = c ? "Sửa voucher " + c.campaignCode : "Tạo voucher";
    document.getElementById("codeHint").hidden = !!c;
    if (c) {
        ["campaignId", "campaignCode", "campaignName", "codeType", "source", "discountType", "scope",
         "validDaysAfterIssue", "totalLimit", "perCustomerLimit", "giftQuantity"]
            .forEach(k => {
                if (!f[k]) return;
                // Chiến dịch cũ có giá trị đã bỏ khỏi form (mã chung, Chủ tạo, Tặng túi): thêm tạm lựa chọn để không mất
                if (f[k].tagName === "SELECT" && c[k] && ![...f[k].options].some(o => o.value === c[k])) {
                    f[k].insertAdjacentHTML("beforeend", `<option value="${vcEsc(c[k])}" data-old>${vcEsc(VC_SOURCE[c[k]] || (c[k] === "GIFT_ITEM" ? "Tặng túi" : c[k]))}${c[k] === "HOLIDAY" ? "" : " - cũ"}</option>`);
                }
                f[k].value = c[k] ?? "";
            });
        // Voucher thường tự phát khi đăng ký (WELCOME) = Voucher thường + ô "Tự phát khi đăng ký"
        if (c.source === "WELCOME") {
            f.querySelectorAll("select[name=source] option[data-old]").forEach(o => o.remove());
            f.source.value = "MANUAL";
            document.getElementById("autoWelcome").checked = true;
        }
        if (!f.perCustomerLimit.value) f.perCustomerLimit.value = 1;   // 14/12 voucher cũ để trống = 1 lần
        f.discountValue.value = c.discountValue != null ? Number(c.discountValue) : "";
        f.maxDiscount.value = c.maxDiscount != null ? Number(c.maxDiscount) : "";
        f.minOrder.value = Number(c.minOrder || 0);
        f.giftVariantId.value = c.giftVariantId ?? "";
        if (c.tiers && c.tiers.length) {
            const tid = String(c.tiers[0].tierId);
            if (![...f.tierId.options].some(o => o.value === tid)) {
                f.tierId.insertAdjacentHTML("beforeend", `<option value="${vcEsc(tid)}" data-old>${vcEsc(c.tiers[0].tierName)}</option>`);
            }
            f.tierId.value = tid;
        }
        f.requiresMember.checked = !!c.requiresMember;
        f.startsAt.value = vcLocal(c.startsAt);
        f.endsAt.value = vcLocal(c.endsAt);
        (c.targets || []).forEach(t => {
            if (t.productId) vcChecked.PRODUCT.add(t.productId);
            if (t.variantId) vcChecked.VARIANT.add(t.variantId);
        });
    } else {
        const now = new Date();
        f.startsAt.value = vcLocal(now);
        const ends = new Date(now);
        ends.setMonth(ends.getMonth() + 6);               // mặc định 1 kỳ hạng (6 tháng)
        f.endsAt.value = vcLocal(ends);
    }
    f.querySelectorAll("input,select").forEach(el => {
        const editable = ["campaignName", "endsAt", "totalLimit", "perCustomerLimit"];
        el.disabled = locked && el.name && !editable.includes(el.name) && el.type !== "hidden";
    });
    vcFormSync();
    bootstrap.Modal.getOrCreateInstance(document.getElementById("formModal")).show();
}

async function vcSave(e) {
    e.preventDefault();
    const f = document.getElementById("form");
    const data = {};
    new FormData(f).forEach((v, k) => { data[k] = v; });
    // Ô bị khóa (disabled) không gửi -> lấy giá trị hiện có
    f.querySelectorAll("input:disabled,select:disabled").forEach(el => { if (el.name) data[el.name] = el.type === "checkbox" ? (el.checked ? "true" : "") : el.value; });
    data.requiresMember = f.requiresMember.checked ? "true" : "false";
    if (data.source === "MANUAL" && document.getElementById("autoWelcome").checked) data.source = "WELCOME";
    data.productIds = [...vcChecked.PRODUCT].join(",");
    data.variantIds = [...vcChecked.VARIANT].join(",");
    data.action = "save";
    data.activateNow = document.getElementById("activateNow").checked ? "true" : "";
    if (document.getElementById("issueNowBox").hidden) delete data.issuePhone;
    if (!data.campaignId && data.source === "TIER_REWARD" && vcOptions) {
        const tier = vcOptions.tiers.find(t => String(t.tierId) === String(data.tierId));
        const capErr = tier ? vcTierCapCheck(tier, data) : "";
        if (capErr) { document.getElementById("formErr").textContent = capErr; return; }
    }
    try {
        const r = await vcCall(data, true);
        bootstrap.Modal.getInstance(document.getElementById("formModal")).hide();
        await vcLoadList();
        await vcShowDetail(r.campaignId);
        if (!data.campaignId && r.message) cmsToast(r.message, "ok");      // 14/12 báo mã vừa sinh / mã đã phát
    } catch (err) {
        document.getElementById("formErr").textContent = err.message;
    }
}

/* ---------- Mức của hạng: trần % và trần tiền giảm của voucher theo hạng (null = không giới hạn). 11/12 bỏ số mã ---------- */
function vcPct(v) { return Number(v).toLocaleString("vi-VN", { maximumFractionDigits: 2 }) + "%"; }
function vcCaps(t) {
    return {
        pct: t.maxPercent == null ? null : Number(t.maxPercent),
        amt: t.maxAmount == null ? null : Number(t.maxAmount)
    };
}
/** "giảm ≤ 8% · tối đa 50.000đ" (tiền tối đa áp cho cả voucher % lẫn voucher tiền) */
function vcCapsText(t) {
    const c = vcCaps(t);
    if (c.pct == null && c.amt == null) return '<span class="text-muted">Chưa đặt mức</span>';
    return [c.pct == null ? "% không giới hạn" : "giảm ≤ " + vcPct(c.pct),
            c.amt == null ? "tiền không giới hạn" : "tối đa " + vcMoney(c.amt)].join(" · ");
}
/** Quà vượt trần (do hạ trần sau khi tạo quà): chỉ cảnh báo, không tự sửa quà / mã đã phát */
function vcGiftOver(c, r) {
    const out = [];
    if (r.discountType === "PERCENT") {
        if (c.pct != null && Number(r.discountValue) > c.pct) out.push(`giảm ${vcPct(r.discountValue)} > trần ${vcPct(c.pct)}`);
        if (c.amt != null && r.maxDiscount != null && Number(r.maxDiscount) > c.amt) out.push(`tối đa ${vcMoney(r.maxDiscount)} > trần ${vcMoney(c.amt)}`);
    } else if (r.discountType === "AMOUNT" && c.amt != null && Number(r.discountValue) > c.amt) {
        out.push(`giảm ${vcMoney(r.discountValue)} > trần ${vcMoney(c.amt)}`);
    }
    return out;
}
function vcTierBadge(t, big) {
    return `<span class="cust-tier" style="background:${vcEsc(t.colorHex || "#78716C")};color:#fff;padding:${big ? "4px 10px;font-size:1rem" : "2px 8px"}">${vcEsc(t.tierName)}</span>`;
}

/** Số voucher theo hạng đang bật vượt mức của hạng (do hạ mức sau khi tạo) */
function vcTierOver(t) {
    const c = vcCaps(t);
    const rewards = JSON.parse(t.rewards || "[]").filter(r => r.active && r.status !== "ENDED");
    return { gifts: rewards.filter(r => vcGiftOver(c, r).length).length };
}
function vcDropText(t, lowest) {
    const d = t.resetDrop == null ? null : Number(t.resetDrop);
    if (lowest || d === 0) return "giữ hạng";
    return d == null ? "" : "hạ " + d + " bậc";
}

/* Mức của hạng: chỉ hiện mốc + mức tối đa, không liệt kê voucher. Tạo voucher cho hạng ở form Tạo chiến dịch. */
async function vcOpenTiers() {
    vcOptions = null;
    const opt = await vcLoadOptions();
    const body = document.getElementById("tierBody");
    body.innerHTML = `
      ${opt.tierCapsReady ? "" : '<div class="alert alert-warning py-2 small">Chưa chạy SQL bước 8 trên Supabase nên chưa đặt được mức của hạng (voucher lên hạng chưa bị giới hạn).</div>'}
      <table class="table table-sm align-middle">
        <thead><tr><th>Hạng</th><th>Mốc chi tiêu</th><th>Reset 6 tháng</th><th>Mức của hạng</th><th></th></tr></thead>
        <tbody>${opt.tiers.map((t, idx) => {
            const lowest = idx === 0;
            const c = vcCaps(t);
            const o = vcTierOver(t);
            const warn = o.gifts ? `${o.gifts} voucher vượt mức` : "";
            return `<tr>
              <td>${vcTierBadge(t)}</td>
              <td style="font-variant-numeric:tabular-nums">${vcMoney(t.minSpend)}</td>
              <td class="small">${vcDropText(t, lowest)}</td>
              <td>${lowest ? '<span class="text-muted">Khách mới: dùng voucher thường tự phát khi đăng ký</span>'
                  : `<div>${vcCapsText(t)}</div>
                     ${warn ? `<div class="small text-danger">${warn}</div>` : ""}`}</td>
              <td class="text-end"><button class="btn btn-sm btn-outline-secondary text-nowrap" data-benefit="${t.tierId}">
                <i class="bi bi-sliders me-1"></i>Sửa mức</button></td>
            </tr>`;
        }).join("")}</tbody>
      </table>`;
    const findTier = id => opt.tiers.find(t => String(t.tierId) === String(id));
    body.querySelectorAll("[data-benefit]").forEach(b => b.addEventListener("click", () =>
        vcTierBenefit(opt, findTier(b.dataset.benefit))));
    bootstrap.Modal.getOrCreateInstance(document.getElementById("tierModal")).show();
}

/* Sửa mức của hạng: mốc chi tiêu + 2 mức tối đa (% giảm / tiền giảm tối đa), lưu 1 lần.
   Mức tăng dần theo hạng. Hạ mức thấp hơn voucher đang có: chỉ cảnh báo đỏ, voucher và mã đã phát giữ nguyên. */
function vcTierBenefit(opt, t) {
    const body = document.getElementById("tierBody");
    const rewards = JSON.parse(t.rewards || "[]").filter(r => r.active && r.status !== "ENDED");
    const idx = opt.tiers.indexOf(t);
    const below = opt.tiers[idx - 1], above = opt.tiers[idx + 1];
    const lowest = idx === 0;
    const c = vcCaps(t);
    const canCaps = opt.canEditTier && opt.tierCapsReady && !lowest;
    const hint = lowest ? "Hạng thấp nhất luôn là 0đ"
        : `Lớn hơn ${vcMoney(below.minSpend)} hạng ${vcEsc(below.tierName)}` + (above ? `, nhỏ hơn ${vcMoney(above.minSpend)} hạng ${vcEsc(above.tierName)}` : "");
    // Khoảng hợp lệ của từng trần theo hạng dưới / trên gần nhất đã đặt trần
    const range = key => {
        let lo = null, hi = null;
        for (let i = idx - 1; i >= 1 && lo == null; i--) lo = vcCaps(opt.tiers[i])[key];
        for (let i = idx + 1; i < opt.tiers.length && hi == null; i++) hi = vcCaps(opt.tiers[i])[key];
        const f = key === "pct" ? vcPct : vcMoney;
        // Gợi ý khoảng ĐẶT ĐƯỢC (mức tăng dần theo hạng), không phải mức đang áp
        const parts = [lo != null ? "không thấp hơn " + f(lo) + " (hạng dưới)" : "", hi != null ? "không cao hơn " + f(hi) + " (hạng trên)" : ""].filter(Boolean);
        return parts.length ? "Đặt được: " + parts.join(", ") : "Để trống = không giới hạn";
    };
    const num = v => v == null ? "" : Number(v).toLocaleString("vi-VN");
    body.innerHTML = `
      <div class="d-flex align-items-center gap-2 mb-3">
        <a href="#" class="btn btn-sm btn-outline-secondary" data-back><i class="bi bi-arrow-left"></i> Quay lại</a>
        ${vcTierBadge(t, true)}<span class="fw-bold">Mức của hạng</span>
      </div>
      <div class="mb-3">
        <div class="form-label fw-bold">Mốc chi tiêu (mỗi kỳ 6 tháng)</div>
        <div class="input-group" style="max-width:280px">
          <input class="form-control" id="tierMinSpend" inputmode="numeric" style="font-variant-numeric:tabular-nums"
                 value="${Number(t.minSpend).toLocaleString("vi-VN")}" ${lowest || !opt.canEditTier ? "disabled" : ""}>
          <span class="input-group-text">đ</span>
        </div>
        <div class="form-text">${opt.canEditTier ? hint : "Cần quyền quản lý hạng để sửa mốc"}</div>
      </div>
      ${lowest ? '<div class="alert alert-light border py-2 small">Hạng thấp nhất là hạng khi mới đăng ký: không có voucher theo hạng nên không có mức. Khách mới nhận voucher thường tự phát khi đăng ký.</div>' : `
      <div class="form-label fw-bold">Mức tối đa của voucher theo hạng <span class="fw-normal text-muted small">(chặn khi tạo / sửa voucher của hạng này)</span></div>
      ${opt.tierCapsReady ? "" : '<div class="alert alert-warning py-2 small">Chưa chạy SQL bước 8 trên Supabase: chưa lưu được mức.</div>'}
      <div class="row g-2 mb-1" id="capBox">
        <div class="col-md-6"><label class="form-label small">% giảm tối đa</label>
          <div class="input-group input-group-sm"><input class="form-control" name="maxPercent" inputmode="decimal"
            value="${c.pct == null ? "" : String(c.pct).replace(".", ",")}" ${canCaps ? "" : "disabled"}><span class="input-group-text">%</span></div>
          <div class="form-text">${range("pct")}</div></div>
        <div class="col-md-6"><label class="form-label small">Số tiền giảm tối đa (cả voucher % lẫn voucher tiền)</label>
          <div class="input-group input-group-sm"><input class="form-control" name="maxAmount" inputmode="numeric"
            value="${num(c.amt)}" ${canCaps ? "" : "disabled"}><span class="input-group-text">đ</span></div>
          <div class="form-text">${range("amt")}</div></div>
      </div>
      <div class="small mb-3" id="capCost"></div>`}
      <div class="text-danger mb-2" id="tierEditErr"></div>
      <div class="d-flex gap-2">
        <button class="btn btn-primary" data-save><i class="bi bi-check2 me-1"></i>Lưu</button>
        <a href="#" class="btn btn-outline-secondary" data-back>Hủy</a>
      </div>`;
    const capBox = document.getElementById("capBox");
    const readCaps = () => {
        if (!capBox) return { pct: null, amt: null };
        const v = n => capBox.querySelector(`[name=${n}]`).value.trim();
        return {
            pct: v("maxPercent") === "" ? null : Number(v("maxPercent").replace(",", ".")),
            amt: v("maxAmount") === "" ? null : Number(v("maxAmount").replace(/\D/g, ""))
        };
    };
    // Cảnh báo voucher theo hạng đang bật vượt mức đang nhập
    const refresh = () => {
        const cc = readCaps();
        const cost = document.getElementById("capCost");
        if (!cost) return;
        const over = rewards.filter(r => vcGiftOver(cc, r).length);
        cost.innerHTML = over.length
            ? `<div class="text-danger">${over.length} voucher đang bật vượt mức này: ${over.map(r => vcEsc(r.campaignName)).join("; ")}.
                Tạm dừng / kết thúc / sửa voucher đó ở danh sách voucher.</div>`
            : "";
    };
    body.querySelectorAll("#capBox input").forEach(el => el.addEventListener("input", refresh));
    refresh();
    body.querySelectorAll("[data-back]").forEach(b => b.addEventListener("click", e => {
        e.preventDefault();
        vcOpenTiers().catch(ex => cmsToast(ex.message, "error"));
    }));
    body.querySelector("[data-save]").addEventListener("click", async () => {
        const err = document.getElementById("tierEditErr");
        err.textContent = "";
        const params = { action: "tierSave", tierId: t.tierId };
        const ms = document.getElementById("tierMinSpend");
        if (!ms.disabled) {
            const v = ms.value.replace(/\D/g, "");
            if (!v) { err.textContent = "Nhập mốc chi tiêu"; return; }
            if (Number(v) !== Number(t.minSpend)) params.minSpend = v;
        }
        if (canCaps) {
            const cc = readCaps();
            if (cc.pct != null && !(cc.pct > 0 && cc.pct <= 100)) { err.textContent = "% giảm tối đa từ 0,01 đến 100"; return; }
            if (cc.amt != null && !(cc.amt > 0)) { err.textContent = "Số tiền giảm tối đa phải lớn hơn 0"; return; }
            if (cc.pct !== c.pct || cc.amt !== c.amt) {
                Object.assign(params, { caps: 1, maxPercent: cc.pct ?? "", maxAmount: cc.amt ?? "" });
            }
        }
        try {
            await vcCall(params, true);
            await vcOpenTiers();
        } catch (ex) { err.textContent = ex.message; }
    });
}

/** Kiểm tra voucher theo hạng mới theo mức của hạng trước khi gửi (server kiểm tra lại) */
function vcTierCapCheck(t, p) {
    const c = vcCaps(t);
    const n = v => Number(String(v ?? "").replace(/\./g, "").replace(",", "."));
    if (p.discountType === "PERCENT") {
        if (c.pct != null && n(p.discountValue) > c.pct) return `Hạng ${t.tierName} giảm tối đa ${vcPct(c.pct)}`;
        if (c.amt != null && n(p.maxDiscount) > c.amt) return `Hạng ${t.tierName}: mức giảm tối đa mỗi mã không quá ${vcMoney(c.amt)}`;
    } else if (p.discountType === "AMOUNT" && c.amt != null && n(p.discountValue) > c.amt) {
        return `Hạng ${t.tierName}: mỗi mã giảm không quá ${vcMoney(c.amt)}`;
    }
    return "";
}

/* ---------- Quà ngày lễ (12/12) ---------- */
const VC_HOLIDAY_STATUS = { DRAFT: "Nháp, chờ kích hoạt", ACTIVE: "Đang chạy", PAUSED: "Tạm dừng", ENDED: "Đã kết thúc" };
let vcHolidays = [];
function vcDay(iso) {
    const [y, m, d] = String(iso).split("-");
    return `${d}/${m}/${y}`;
}
async function vcOpenHolidays() {
    const body = document.getElementById("holidayBody");
    body.innerHTML = '<div class="text-muted">Đang tải…</div>';
    bootstrap.Modal.getOrCreateInstance(document.getElementById("holidayModal")).show();
    vcHolidays = await vcCall({ action: "holidays" });
    vcRenderHolidays();
}
function vcRenderHolidays(editId) {
    const body = document.getElementById("holidayBody");
    body.innerHTML = `
      <div class="text-danger small mb-2" id="holidayErr"></div>
      <div class="table-responsive"><table class="table table-sm align-middle">
        <thead><tr><th>Lễ</th><th>Ngày lễ tới</th><th>Thời gian dùng</th><th>Quà</th><th>Tự kích hoạt</th><th>Voucher</th><th></th></tr></thead>
        <tbody>${vcHolidays.map(h => editId === h.holidayId ? vcHolidayForm(h) : vcHolidayRow(h)).join("")}</tbody>
      </table></div>`;
    body.querySelectorAll("[data-hedit]").forEach(b => b.addEventListener("click", () => vcRenderHolidays(Number(b.dataset.hedit))));
    body.querySelectorAll("[data-hcancel]").forEach(b => b.addEventListener("click", () => vcRenderHolidays()));
    body.querySelectorAll("[data-hsave]").forEach(b => b.addEventListener("click", () => vcSaveHoliday(Number(b.dataset.hsave))));
    body.querySelectorAll("[data-hprepare]").forEach(b => b.addEventListener("click", async () => {
        try {
            const r = await vcCall({ action: "holidayPrepare", id: b.dataset.hprepare }, true);
            vcHolidays = await vcCall({ action: "holidays" });
            vcRenderHolidays();
            vcLoadList();
            cmsToast(r.message, "ok");
        } catch (e) { document.getElementById("holidayErr").textContent = e.message; }
    }));
    // 14/12 bản nháp hệ thống tự tạo: kích hoạt ngay tại bảng lễ
    body.querySelectorAll("[data-hactivate]").forEach(b => b.addEventListener("click", async () => {
        try {
            await vcCall({ action: "status", id: b.dataset.hactivate, status: "ACTIVE" }, true);
            vcHolidays = await vcCall({ action: "holidays" });
            vcRenderHolidays();
            vcLoadList();
        } catch (e) { document.getElementById("holidayErr").textContent = e.message; }
    }));
    body.querySelectorAll("[data-hopen]").forEach(a => a.addEventListener("click", e => {
        e.preventDefault();
        bootstrap.Modal.getOrCreateInstance(document.getElementById("holidayModal")).hide();
        vcShowDetail(Number(a.dataset.hopen));
    }));
}
function vcHolidayRow(h) {
    const c = h.campaign;
    const camp = !c ? '<span class="text-muted small">Chưa tạo</span>'
        : c.deleted ? '<span class="text-muted small">Đã xóa nháp năm nay</span>'
        : `<a href="#" data-hopen="${c.campaignId}" class="vc-mono small">${vcEsc(c.sharedCode || c.campaignCode)}</a>
           <div class="small text-muted">${VC_HOLIDAY_STATUS[c.status] || c.status}</div>`;
    return `<tr class="${h.isActive ? "" : "text-muted"}">
      <td>${vcEsc(h.holidayName)}${h.calendar === "LUNAR" ? `<div class="small text-muted">${h.day}/${h.month} âm lịch</div>` : ""}
        ${h.isActive ? "" : '<div class="small">Tắt</div>'}</td>
      <td>${vcDay(h.nextDate)}</td>
      <td class="small">${vcDay(h.startDate)} → ${vcDay(h.endDate)}</td>
      <td class="small">${vcValue(h)}${Number(h.minOrder) > 0 ? "<br>đơn từ " + vcMoney(h.minOrder) : ""}</td>
      <td>${h.autoIssue ? "Có" : "Không"}</td>
      <td>${camp}</td>
      <td class="text-nowrap text-end">
        <button class="btn btn-sm btn-outline-secondary" data-hedit="${h.holidayId}"><i class="bi bi-pencil"></i> Sửa</button>
        ${!c && h.isActive ? `<button class="btn btn-sm btn-outline-primary" data-hprepare="${h.holidayId}"><i class="bi bi-plus-lg"></i> Tạo voucher</button>` : ""}
        ${c && !c.deleted && c.status === "DRAFT" ? `<button class="btn btn-sm btn-outline-primary" data-hactivate="${c.campaignId}"><i class="bi bi-play-fill"></i> Kích hoạt</button>` : ""}
      </td></tr>`;
}
function vcHolidayForm(h) {
    const id = h.holidayId;
    return `<tr class="table-active"><td colspan="7">
      <div class="fw-semibold mb-2">${vcEsc(h.holidayName)} · ngày lễ tới ${vcDay(h.nextDate)}</div>
      <div class="row g-2" id="hform">
        <div class="col-6 col-md-2"><label class="form-label small">Mở trước lễ (ngày)</label>
          <input class="form-control form-control-sm" name="leadDays" type="number" min="0" max="60" value="${h.leadDays}"></div>
        <div class="col-6 col-md-2"><label class="form-label small">Dùng thêm sau lễ (ngày)</label>
          <input class="form-control form-control-sm" name="durationDays" type="number" min="0" max="30" value="${h.durationDays}"></div>
        <div class="col-6 col-md-2"><label class="form-label small">Loại giảm</label>
          <select class="form-select form-select-sm" name="discountType">
            <option value="PERCENT" ${h.discountType === "PERCENT" ? "selected" : ""}>Giảm %</option>
            <option value="AMOUNT" ${h.discountType === "AMOUNT" ? "selected" : ""}>Giảm tiền</option></select></div>
        <div class="col-6 col-md-2"><label class="form-label small">Mức giảm</label>
          <input class="form-control form-control-sm" name="discountValue" value="${Number(h.discountValue)}"></div>
        <div class="col-6 col-md-2"><label class="form-label small">Giảm tối đa (khi %)</label>
          <input class="form-control form-control-sm" name="maxDiscount" value="${h.maxDiscount != null ? Number(h.maxDiscount) : ""}"></div>
        <div class="col-6 col-md-2"><label class="form-label small">Đơn tối thiểu</label>
          <input class="form-control form-control-sm" name="minOrder" value="${Number(h.minOrder || 0)}"></div>
        <div class="col-12 d-flex gap-3 flex-wrap align-items-center">
          <label class="form-check small m-0"><input class="form-check-input" type="checkbox" name="autoIssue" ${h.autoIssue ? "checked" : ""}>
            Tự kích hoạt khi tới ngày (không chờ chủ duyệt)</label>
          <label class="form-check small m-0"><input class="form-check-input" type="checkbox" name="active" ${h.isActive ? "checked" : ""}> Dùng lễ này</label>
          <span class="ms-auto"></span>
          <button class="btn btn-sm btn-outline-secondary" data-hcancel="1">Hủy</button>
          <button class="btn btn-sm btn-primary" data-hsave="${id}"><i class="bi bi-check-lg"></i> Lưu</button>
        </div>
        <div class="col-12 small text-muted">Mức mới áp cho voucher tạo sau. Voucher năm nay đã tạo thì sửa trong voucher đó.</div>
      </div></td></tr>`;
}
async function vcSaveHoliday(id) {
    const box = document.getElementById("hform");
    const v = n => box.querySelector(`[name=${n}]`);
    try {
        await vcCall({ action: "holidaySave", id, leadDays: v("leadDays").value, durationDays: v("durationDays").value,
                       discountType: v("discountType").value, discountValue: v("discountValue").value,
                       maxDiscount: v("maxDiscount").value, minOrder: v("minOrder").value,
                       autoIssue: v("autoIssue").checked, active: v("active").checked }, true);
        vcHolidays = await vcCall({ action: "holidays" });
        vcRenderHolidays();
    } catch (e) { document.getElementById("holidayErr").textContent = e.message; }
}

/* ---------- Khởi động ---------- */
document.getElementById("fStatus").addEventListener("change", vcLoadList);
document.getElementById("btnNew").addEventListener("click", () => vcOpenForm(null).catch(e => cmsToast(e.message, "error")));   // 14/12 lỗi thì báo, không im lặng
document.getElementById("btnTiers").addEventListener("click", () => vcOpenTiers().catch(e => cmsToast(e.message, "error")));
document.getElementById("btnHolidays").addEventListener("click", () => vcOpenHolidays().catch(e => cmsToast(e.message, "error")));
document.getElementById("detailOffcanvas").addEventListener("hidden.bs.offcanvas", () => {
    vcCurrent = null;
    document.querySelectorAll("#list tr[data-id]").forEach(tr => tr.classList.remove("table-active"));
});
document.getElementById("form").addEventListener("submit", vcSave);
["discountType", "source"].forEach(n =>
    document.getElementById("form")[n].addEventListener("change", vcFormSync));
document.getElementById("form").endsAt.addEventListener("change", vcEndsHint);
document.getElementById("autoWelcome").addEventListener("change", vcFormSync);
document.getElementById("form").tierId.addEventListener("change", vcFormSync);
document.getElementById("targetsFilter").addEventListener("input", vcRenderTargets);
vcLoadList();
