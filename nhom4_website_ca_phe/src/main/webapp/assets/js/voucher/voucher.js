/* =====================================================================
   QUẢN LÝ VOUCHER (pages/voucher/voucher.html) - chủ cửa hàng
   Danh sách chiến dịch + thống kê, form tạo / sửa, kích hoạt / tạm dừng / kết thúc,
   tạo mã chung, phát mã cá nhân theo SĐT, thu hồi mã, gắn quà cho từng hạng thành viên.
   API: ../../api/voucher
   ===================================================================== */
const VC_API = "../../api/voucher";
const VC_STATUS = { DRAFT: "Nháp", ACTIVE: "Đang chạy", PAUSED: "Tạm dừng", ENDED: "Đã kết thúc",
                    USED: "Đã dùng", REVOKED: "Thu hồi" };
const VC_SOURCE = { MANUAL: "Chủ tạo", TIER_REWARD: "Quà hạng", WELCOME: "Quà đăng ký" };
const VC_REASON = { MANUAL: "Phát tay", SHARED_CODE: "Mã chung", TIER_UP: "Lên hạng", WELCOME: "Đăng ký", COMPENSATE: "Mã bù" };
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
          <tr data-id="${c.campaignId}" style="cursor:pointer" class="${c.campaignId === vcCurrent ? "table-active" : ""}">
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
            : '<tr><td colspan="9" class="text-center text-muted py-4">Chưa có chiến dịch nào</td></tr>';
        body.querySelectorAll("tr[data-id]").forEach(tr =>
            tr.addEventListener("click", () => vcShowDetail(Number(tr.dataset.id))));
    } catch (e) {
        body.innerHTML = `<tr><td colspan="9" class="text-danger">${vcEsc(e.message)}</td></tr>`;
    }
}

/* ---------- Chi tiết ---------- */
async function vcShowDetail(id) {
    vcCurrent = id;
    const box = document.getElementById("detail");
    box.hidden = false;
    box.innerHTML = '<div class="text-muted">Đang tải…</div>';
    let c;
    try {
        c = await vcCall({ action: "detail", id });
    } catch (e) {
        box.innerHTML = `<div class="text-danger">${vcEsc(e.message)}</div>`;
        return;
    }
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
            ${c.perCustomerLimit ? " · " + c.perCustomerLimit + " lượt / khách" : ""}
</div>
          ${targets}
          ${c.tiers.length ? `<div class="small mt-1">Quà của hạng: ${c.tiers.map(t => vcEsc(t.tierName) + " (" + t.quantity + " mã)").join(", ")}</div>` : ""}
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
        if (act === "edit") { vcOpenForm(c); return; }
        try {
            if (act === "delete") {
                if (!confirm("Xóa chiến dịch nháp này?")) return;
                await vcCall({ action: "delete", id }, true);
                document.getElementById("detail").hidden = true;
                vcCurrent = null;
            } else {
                if (act === "ENDED" && !confirm("Kết thúc chiến dịch? Mã chưa dùng không áp được nữa, không mở lại được.")) return;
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
            alert(r.message);
        } catch (e) { err(e.message); }
    });
    box.querySelectorAll("[data-revoke]").forEach(b => b.addEventListener("click", async () => {
        const note = prompt("Lý do thu hồi mã?");
        if (!note) return;
        try {
            await vcCall({ action: "revoke", voucherId: b.dataset.revoke, note }, true);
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
    const personal = f.codeType.value === "PERSONAL";
    f.querySelector("[data-personal]").hidden = !personal;
    const scope = type === "GIFT_ITEM" ? "ALL" : f.scope.value;
    document.getElementById("targetsBox").hidden = scope === "ALL";
    document.getElementById("targetsLabel").textContent = scope === "PRODUCT" ? "sản phẩm" : "biến thể";
    vcRenderTargets();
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
    f.scope.value = "ALL";
    document.getElementById("formErr").textContent = "";
    f.giftVariantId.innerHTML = '<option value="">Chọn biến thể</option>'
        + opt.variants.map(v => `<option value="${v.id}">${vcEsc(v.name)}</option>`).join("");
    vcChecked = { PRODUCT: new Set(), VARIANT: new Set() };
    const locked = !!(c && (Number(c.usedCount) > 0 || Number(c.heldCount) > 0));
    document.getElementById("formLocked").hidden = !locked;
    document.getElementById("formTitle").textContent = c ? "Sửa chiến dịch" : "Tạo chiến dịch";
    if (c) {
        ["campaignId", "campaignCode", "campaignName", "codeType", "source", "discountType", "scope",
         "validDaysAfterIssue", "totalLimit", "perCustomerLimit", "giftQuantity"]
            .forEach(k => {
                if (!f[k]) return;
                // Chiến dịch cũ có giá trị đã bỏ khỏi form (mã chung, Chủ tạo, Tặng túi): thêm tạm lựa chọn để không mất
                if (f[k].tagName === "SELECT" && c[k] && ![...f[k].options].some(o => o.value === c[k])) {
                    f[k].insertAdjacentHTML("beforeend", `<option value="${vcEsc(c[k])}" data-old>${vcEsc(VC_SOURCE[c[k]] || (c[k] === "GIFT_ITEM" ? "Tặng túi" : c[k]))} - cũ</option>`);
                }
                f[k].value = c[k] ?? "";
            });
        f.discountValue.value = c.discountValue != null ? Number(c.discountValue) : "";
        f.maxDiscount.value = c.maxDiscount != null ? Number(c.maxDiscount) : "";
        f.minOrder.value = Number(c.minOrder || 0);
        f.giftVariantId.value = c.giftVariantId ?? "";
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
        f.endsAt.value = vcLocal(new Date(now.getTime() + 30 * 86400000));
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
    data.productIds = [...vcChecked.PRODUCT].join(",");
    data.variantIds = [...vcChecked.VARIANT].join(",");
    data.action = "save";
    try {
        const r = await vcCall(data, true);
        bootstrap.Modal.getInstance(document.getElementById("formModal")).hide();
        await vcLoadList();
        vcShowDetail(r.campaignId);
    } catch (err) {
        document.getElementById("formErr").textContent = err.message;
    }
}

/* ---------- Quà theo hạng ---------- */
async function vcOpenTiers() {
    vcOptions = null;
    const opt = await vcLoadOptions();
    const body = document.getElementById("tierBody");
    body.innerHTML = `
      <table class="table table-sm align-middle">
        <thead><tr><th>Hạng</th><th>Mốc chi tiêu</th><th>Quà của hạng</th><th></th></tr></thead>
        <tbody>${opt.tiers.map(t => {
            const rewards = JSON.parse(t.rewards || "[]");
            return `<tr>
              <td><a href="#" class="cust-tier text-decoration-none" data-edit-tier="${t.tierId}" title="Sửa mốc chi tiêu và quà"
                     style="background:${vcEsc(t.colorHex || "#78716C")};color:#fff;padding:2px 8px">${vcEsc(t.tierName)}
                     <i class="bi bi-pencil-square ms-1"></i></a></td>
              <td style="font-variant-numeric:tabular-nums">${vcMoney(t.minSpend)}</td>
              <td>${rewards.length ? rewards.map(r => `<div>${vcEsc(r.campaignName)} × ${r.quantity}
                   ${r.active ? "" : '<span class="text-muted small">đang tắt</span>'}
                   ${r.status !== "ACTIVE" ? `<span class="text-warning small">chiến dịch ${VC_STATUS[r.status] || r.status}</span>` : ""}
                   <a href="#" class="small ms-1" data-gift="${t.tierId}|${r.campaignId}"><i class="bi bi-pencil"></i> Sửa</a>
                   <a href="#" class="small ms-1" data-toggle="${t.tierId}|${r.campaignId}|${r.quantity}|${r.active ? "false" : "true"}">${r.active ? "Tắt" : "Bật"}</a></div>`).join("")
                  : '<span class="text-muted">Chưa có</span>'}</td>
              <td class="text-end"><button class="btn btn-sm btn-primary text-nowrap" data-new-gift="${t.tierId}">
                <i class="bi bi-plus-lg me-1"></i>Thêm quà</button></td>
            </tr>`;
        }).join("")}</tbody>
      </table>
      <div class="text-danger" id="tierErr"></div>`;
    const err = t => { document.getElementById("tierErr").textContent = t; };
    const findTier = id => opt.tiers.find(t => String(t.tierId) === String(id));
    body.querySelectorAll("[data-new-gift]").forEach(b => b.addEventListener("click", () => vcGiftForm(findTier(b.dataset.newGift), null)));
    body.querySelectorAll("[data-gift]").forEach(a => a.addEventListener("click", e => {
        e.preventDefault();
        const [tierId, campId] = a.dataset.gift.split("|");
        const t = findTier(tierId);
        vcGiftForm(t, JSON.parse(t.rewards || "[]").find(r => String(r.campaignId) === campId));
    }));
    body.querySelectorAll("[data-toggle]").forEach(a => a.addEventListener("click", async e => {
        e.preventDefault();
        const [tierId, id, quantity, active] = a.dataset.toggle.split("|");
        try {
            await vcCall({ action: "tierReward", tierId, id, quantity, active }, true);
            vcOpenTiers();
        } catch (ex) { err(ex.message); }
    }));
    body.querySelectorAll("[data-edit-tier]").forEach(a => a.addEventListener("click", e => {
        e.preventDefault();
        vcEditTier(opt, opt.tiers.find(t => String(t.tierId) === a.dataset.editTier));
    }));
    bootstrap.Modal.getOrCreateInstance(document.getElementById("tierModal")).show();
}

/* Thêm quà cho hạng (r = null) hoặc sửa mức quà r đã gắn. Quà mới thuộc luôn hạng này, hạng khác không chọn được. */
function vcGiftForm(t, r) {
    const body = document.getElementById("tierBody");
    const type = r ? r.discountType : "AMOUNT";
    const num = v => v == null ? "" : Number(v).toLocaleString("vi-VN");
    body.innerHTML = `
      <div class="d-flex align-items-center gap-2 mb-3">
        <a href="#" class="btn btn-sm btn-outline-secondary" data-back><i class="bi bi-arrow-left"></i> Quay lại</a>
        <span class="cust-tier" style="background:${vcEsc(t.colorHex || "#78716C")};color:#fff;padding:4px 10px;font-size:1rem">${vcEsc(t.tierName)}</span>
        <span class="fw-bold">${r ? "Sửa quà" : "Thêm quà"}</span>
      </div>
      ${r && r.used ? '<div class="alert alert-warning py-2">Quà này đã có khách dùng nên không sửa mức được. Hãy thêm quà mới cho hạng rồi tắt quà này.</div>' : ""}
      <div class="row g-2 mb-3" id="giftForm">
        <div class="col-md-4"><label class="form-label">Loại giảm</label>
          <select class="form-select" name="discountType">
            <option value="AMOUNT" ${type === "AMOUNT" ? "selected" : ""}>Giảm số tiền</option>
            <option value="PERCENT" ${type === "PERCENT" ? "selected" : ""}>Giảm %</option>
          </select></div>
        <div class="col-md-4"><label class="form-label" data-value-label>Số tiền giảm đ</label>
          <input class="form-control" name="discountValue" inputmode="decimal"
                 value="${r ? (type === "PERCENT" ? Number(r.discountValue) : num(r.discountValue)) : ""}"></div>
        <div class="col-md-4" data-max><label class="form-label">Giảm tối đa đ</label>
          <input class="form-control" name="maxDiscount" inputmode="numeric" value="${r ? num(r.maxDiscount) : ""}"></div>
        <div class="col-md-4"><label class="form-label">Đơn tối thiểu đ</label>
          <input class="form-control" name="minOrder" inputmode="numeric" value="${r ? num(r.minOrder) : "0"}"></div>
        <div class="col-md-4"><label class="form-label">Số mã mỗi lần lên hạng</label>
          <input class="form-control" name="quantity" type="number" min="1" max="20" value="${r ? r.quantity : 1}"></div>
        <div class="col-md-4"><label class="form-label">Số ngày dùng mã</label>
          <input class="form-control" name="validDays" type="number" min="1" value="${r && r.validDays ? r.validDays : 90}"></div>
      </div>
      <div class="text-danger mb-2" id="giftErr"></div>
      <div class="d-flex gap-2">
        <button class="btn btn-primary" data-save ${r && r.used ? "disabled" : ""}><i class="bi bi-check2 me-1"></i>Lưu</button>
        <a href="#" class="btn btn-outline-secondary" data-back>Hủy</a>
      </div>`;
    const box = document.getElementById("giftForm");
    const sync = () => {
        const pct = box.querySelector("[name=discountType]").value === "PERCENT";
        box.querySelector("[data-max]").hidden = !pct;
        box.querySelector("[data-value-label]").textContent = pct ? "Mức giảm %" : "Số tiền giảm đ";
    };
    box.querySelector("[name=discountType]").addEventListener("change", sync);
    sync();
    if (r && r.used) box.querySelectorAll("input,select").forEach(el => { el.disabled = true; });
    body.querySelectorAll("[data-back]").forEach(b => b.addEventListener("click", e => {
        e.preventDefault();
        vcOpenTiers().catch(ex => alert(ex.message));
    }));
    body.querySelector("[data-save]").addEventListener("click", async () => {
        const err = document.getElementById("giftErr");
        err.textContent = "";
        const params = { action: r ? "tierGiftUpdate" : "tierGiftCreate", tierId: t.tierId };
        if (r) params.id = r.campaignId;
        box.querySelectorAll("input,select").forEach(el => { params[el.name] = el.value; });
        if (params.discountType !== "PERCENT") delete params.maxDiscount;
        try {
            await vcCall(params, true);
            await vcOpenTiers();
        } catch (ex) { err.textContent = ex.message; }
    });
}

/* Bấm tên hạng: sửa mốc chi tiêu + số mã / bật tắt / bỏ gắn quà đang gắn (lưu 1 lần) */
function vcEditTier(opt, t) {
    const body = document.getElementById("tierBody");
    const rewards = JSON.parse(t.rewards || "[]");
    const idx = opt.tiers.indexOf(t);
    const below = opt.tiers[idx - 1], above = opt.tiers[idx + 1];
    const lowest = idx === 0;
    const hint = lowest ? "Hạng thấp nhất luôn là 0đ"
        : `Lớn hơn ${vcMoney(below.minSpend)} hạng ${vcEsc(below.tierName)}` + (above ? `, nhỏ hơn ${vcMoney(above.minSpend)} hạng ${vcEsc(above.tierName)}` : "");
    body.innerHTML = `
      <div class="d-flex align-items-center gap-2 mb-3">
        <a href="#" class="btn btn-sm btn-outline-secondary" data-back><i class="bi bi-arrow-left"></i> Quay lại</a>
        <span class="cust-tier" style="background:${vcEsc(t.colorHex || "#78716C")};color:#fff;padding:4px 10px;font-size:1rem">${vcEsc(t.tierName)}</span>
      </div>
      <div class="mb-3">
        <div class="form-label fw-bold">Mốc chi tiêu 12 tháng</div>
        <div class="input-group" style="max-width:280px">
          <input class="form-control" id="tierMinSpend" inputmode="numeric" style="font-variant-numeric:tabular-nums"
                 value="${Number(t.minSpend).toLocaleString("vi-VN")}" ${lowest || !opt.canEditTier ? "disabled" : ""}>
          <span class="input-group-text">đ</span>
        </div>
        <div class="form-text">${opt.canEditTier ? hint : "Cần quyền quản lý hạng để sửa mốc"}</div>
      </div>
      <div class="form-label fw-bold">Quà đang gắn</div>
      ${rewards.length ? `<table class="table table-sm align-middle">
        <thead><tr><th>Chiến dịch</th><th style="width:90px">Số mã</th><th style="width:80px">Bật</th><th style="width:90px">Bỏ gắn</th></tr></thead>
        <tbody>${rewards.map(r => `<tr data-reward="${r.campaignId}">
            <td>${vcEsc(r.campaignName)}
              ${r.status !== "ACTIVE" ? `<div class="text-warning small">Chiến dịch ${VC_STATUS[r.status] || r.status}</div>` : ""}</td>
            <td><input class="form-control form-control-sm" type="number" min="1" max="20" value="${r.quantity}" data-q></td>
            <td><div class="form-check form-switch"><input class="form-check-input" type="checkbox" data-on ${r.active ? "checked" : ""}></div></td>
            <td><div class="form-check"><input class="form-check-input" type="checkbox" data-rm></div></td>
          </tr>`).join("")}</tbody></table>`
        : '<div class="text-muted mb-3">Chưa có quà. Quay lại để gắn chiến dịch.</div>'}
      <div class="text-danger mb-2" id="tierEditErr"></div>
      <div class="d-flex gap-2">
        <button class="btn btn-primary" data-save><i class="bi bi-check2 me-1"></i>Lưu</button>
        <a href="#" class="btn btn-outline-secondary" data-back>Hủy</a>
      </div>`;
    body.querySelectorAll("[data-back]").forEach(b => b.addEventListener("click", e => {
        e.preventDefault();
        vcOpenTiers().catch(ex => alert(ex.message));
    }));
    body.querySelectorAll("[data-rm]").forEach(c => c.addEventListener("change", () => {
        c.closest("tr").style.opacity = c.checked ? ".5" : "";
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
        params.rewards = [...body.querySelectorAll("[data-reward]")].map(tr =>
            [tr.dataset.reward, tr.querySelector("[data-q]").value || "1",
             tr.querySelector("[data-on]").checked ? 1 : 0, tr.querySelector("[data-rm]").checked ? 1 : 0].join(":")).join(",");
        try {
            await vcCall(params, true);
            await vcOpenTiers();
        } catch (ex) { err.textContent = ex.message; }
    });
}

/* ---------- Khởi động ---------- */
document.getElementById("fStatus").addEventListener("change", vcLoadList);
document.getElementById("btnNew").addEventListener("click", () => vcOpenForm(null));
document.getElementById("btnTiers").addEventListener("click", () => vcOpenTiers().catch(e => alert(e.message)));
document.getElementById("form").addEventListener("submit", vcSave);
["discountType", "source"].forEach(n =>
    document.getElementById("form")[n].addEventListener("change", vcFormSync));
document.getElementById("targetsFilter").addEventListener("input", vcRenderTargets);
vcLoadList();
