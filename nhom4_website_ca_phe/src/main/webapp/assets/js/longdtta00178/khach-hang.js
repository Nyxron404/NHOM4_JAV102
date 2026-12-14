/* =====================================================================
   TRANG KHÁCH HÀNG THÀNH VIÊN (chủ cửa hàng) - longdtta00178
   API: ../../api/khach-hang-quan-ly (CustomerAdminController)
   ===================================================================== */
const API = "../../api/khach-hang-quan-ly";
const PAGE_SIZE = 20;
let page = 0, total = 0, tier = "";
let current = null;        // khách đang mở chi tiết

const STATUS = { ACTIVE: ["Hoạt động", "ok"], LOCKED: ["Đang khóa", "bad"] };
const REASON = { UP: "Lên hạng", DOWN: "Xuống hạng", KEEP: "Giữ hạng", MANUAL: "Chủ chỉnh", REVERT: "Hoàn hạng do trả hàng", RESET: "Reset 6 tháng" };
const LINK = { COUNTER: "Tại quầy", QR_CLAIM: "Khách quét QR" };

function esc(v) { return cmsEsc(v); }
function money(v) { return Number(v || 0).toLocaleString("vi-VN") + "đ"; }
function dt(v, time) {
    if (!v) return "";
    const d = new Date(v);
    const s = d.toLocaleDateString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric" });
    return time ? s + " " + d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" }) : s;
}
function tierBadge(name, color) {
    return name ? `<span class="cust-tier" style="background:${esc(color || "#78716C")}"><i class="bi bi-gem"></i> ${esc(name)}</span>` : "";
}
function statusBadge(s) {
    const x = STATUS[s] || [s, ""];
    return `<span class="kh-status ${x[1]}">${esc(x[0])}</span>`;
}

async function call(params, post) {
    const res = await fetch(post ? API : API + "?" + new URLSearchParams(params), post ? {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: new URLSearchParams(params)
    } : { cache: "no-store" });
    let d = {};
    try { d = await res.json(); } catch (e) { /* không phải JSON */ }
    if (!res.ok || d.ok === false) throw new Error(d.error || "Lỗi " + res.status);
    return d;
}

/* ---------- Danh sách ---------- */
async function load() {
    try {
        const r = await call({
            action: "list", q: document.getElementById("fQ").value.trim(),
            status: document.getElementById("fStatus").value, tier, page, size: PAGE_SIZE
        });
        total = r.total;
        const s = r.summary;
        document.getElementById("sTotal").textContent = s.total;
        document.getElementById("sNew").textContent = s.new30d;
        document.getElementById("sLocked").textContent = s.locked;
        document.getElementById("sTierRun").textContent = s.tierLastRun
            ? new Date(s.tierLastRun).toLocaleDateString("vi-VN") : "Chưa chạy";
        const all = r.tiers.reduce((n, t) => n + Number(t.customers), 0);
        document.getElementById("tierTabs").innerHTML =
            `<button type="button" data-tier="" class="${tier === "" ? "active" : ""}">Tất cả <span class="cnt">${all}</span></button>`
            + r.tiers.map(t => `<button type="button" data-tier="${esc(t.tierCode)}" class="${tier === t.tierCode ? "active" : ""}">
                 <span class="kh-dot" style="background:${esc(t.colorHex)}"></span>${esc(t.tierName)} <span class="cnt">${t.customers}</span></button>`).join("");
        document.getElementById("rows").innerHTML = r.items.length ? r.items.map(c => `
            <tr data-id="${c.customerId}">
              <td><b>${esc(c.displayName)}</b></td>
              <td class="mono">${esc(c.phone)}</td>
              <td>${tierBadge(c.tierName, c.colorHex)}</td>
              <td class="num">${money(c.spend12m)}</td>
              <td class="num">${c.invoiceCount}</td>
              <td>${dt(c.lastOrderAt, true)}</td>
              <td>${statusBadge(c.status)}</td>
            </tr>`).join("")
            : '<tr><td colspan="7" class="text-center text-muted py-4">Không có khách nào</td></tr>';
        const pages = Math.max(1, Math.ceil(total / PAGE_SIZE));
        document.getElementById("pageInfo").textContent = "Trang " + (page + 1) + " / " + pages;
        document.getElementById("btnPrev").disabled = page <= 0;
        document.getElementById("btnNext").disabled = page + 1 >= pages;
        document.getElementById("listInfo").textContent = total + " khách";
    } catch (e) {
        document.getElementById("listInfo").textContent = e.message;
        cmsToast(e.message, "error");
    }
}

/* ---------- 12/12 Khách quen sắp hết cà phê ---------- */
async function loadReorder() {
    const info = document.getElementById("reorderInfo");
    try {
        const list = await call({ action: "reorder" });
        info.textContent = list.length ? list.length + " khách" : "";
        document.getElementById("reorderRows").innerHTML = list.length ? list.map(c => {
            const left = Number(c.daysLeft);
            const due = left > 0 ? `còn ${left} ngày` : left === 0 ? "hôm nay" : `quá ${-left} ngày`;
            const phone = String(c.phone || "").replace(/\D/g, "");
            const contact = c.promotionOk
                ? `<a class="btn btn-sm" href="tel:${esc(phone)}"><i class="bi bi-telephone"></i> Gọi</a>
                   <a class="btn btn-sm" href="https://zalo.me/${esc(phone)}" target="_blank" rel="noopener"><i class="bi bi-chat-dots"></i> Zalo</a>`
                : `<span class="text-muted">Khách không nhận tin khuyến mãi</span>`;
            return `<tr data-id="${c.customerId}">
              <td><b>${esc(c.displayName)}</b><div class="text-muted small">${c.orders} đơn · khoảng ${Number(c.gramsPerDay).toLocaleString("vi-VN")} g/ngày</div></td>
              <td class="mono">${esc(c.phone)}</td>
              <td>${dt(c.lastDate)} · ${esc(c.lastInvoiceNo || "")}<div class="text-muted small">${esc(c.lastItems || "")}</div></td>
              <td><b>${dt(c.dueDate)}</b><div class="small ${left < 0 ? "text-danger" : "text-muted"}">${due}</div></td>
              <td class="text-nowrap">${contact}</td>
            </tr>`;
        }).join("")
            : '<tr><td colspan="5" class="text-center text-muted py-3">Chưa có khách nào sắp hết cà phê</td></tr>';
    } catch (e) {
        info.textContent = e.message;
    }
}

/* ---------- Chi tiết ---------- */
async function openDetail(id) {
    location.hash = "#modal-khach";
    document.getElementById("dName").textContent = "…";
    document.getElementById("dMsg").textContent = "";
    try {
        const c = current = await call({ action: "detail", id });
        document.getElementById("dName").innerHTML = esc(c.displayName) + " " + tierBadge(c.tierName, c.colorHex) + " " + statusBadge(c.status);
        const consent = p => {
            const x = c.consents.find(k => k.purpose === p);
            return x && x.granted ? '<i class="bi bi-check-circle-fill text-success"></i> Có' : '<i class="bi bi-dash-circle"></i> Không';
        };
        const kv = (k, v) => `<div class="kh-kv"><span>${k}</span><span>${v || "<span class='text-muted'>Chưa có</span>"}</span></div>`;
        document.getElementById("dInfo").innerHTML =
            kv("Số điện thoại", `<span class="mono">${esc(c.phone)}</span>`)
            + kv("Email", esc(c.email))
            + kv("Ngày sinh", dt(c.birthDate))
            + kv("Tham gia", dt(c.createdAt) + (c.createdByName ? " · tạo tại quầy bởi " + esc(c.createdByName) : ""))
            + (c.noPassword ? kv("Mật khẩu", "<span class='text-muted'>Chưa đặt, khách dùng Quên mật khẩu để đặt</span>") : "")
            + kv("Đăng nhập gần nhất", dt(c.lastLoginAt, true))
            + kv("Chi tiêu kỳ này", `<b class="num">${money(c.spend12m)}</b>`)
            + kv("Reset hạng ngày", c.tierUntil ? dt(c.tierUntil) : "Không (hạng thấp nhất)")
            + kv("Nhận khuyến mãi", consent("PROMOTION"))
            + kv("Nhận tin Zalo", consent("ZALO_MESSAGE"));
        document.getElementById("dLock").innerHTML = c.status === "LOCKED"
            ? `<button class="btn btn-primary w-100" id="btnUnlock"><i class="bi bi-unlock"></i> Mở khóa</button>`
            : `<label class="kh-label">Lý do khóa</label><input id="lockNote" class="kh-input" placeholder="VD: dùng SĐT người khác để nhận đơn">
               <button class="btn w-100 kh-btn-bad" id="btnLock"><i class="bi bi-lock"></i> Khóa tài khoản</button>`;
        document.getElementById("dOrders").innerHTML = c.orders.length ? c.orders.map(o => `
            <tr><td class="mono">${esc(o.invoiceNo)}</td><td>${dt(o.confirmedAt, true)}</td>
                <td>${esc(LINK[o.customerLinkMethod] || "")}</td><td class="num">${money(o.netAmount)}</td></tr>`).join("")
            : '<tr><td colspan="4" class="text-muted">Chưa có đơn</td></tr>';
        document.getElementById("dTiers").innerHTML = c.tierHistory.length ? c.tierHistory.map(h => `
            <tr><td>${dt(h.createdAt, true)}</td>
                <td>${esc(REASON[h.reason] || h.reason)}: ${esc(h.fromName || "Chưa có")} <i class="bi bi-arrow-right"></i> ${esc(h.toName)}${h.changedByName ? " · " + esc(h.changedByName) : ""}</td>
                <td class="num">${money(h.spend12m)}</td></tr>`).join("")
            : '<tr><td colspan="3" class="text-muted">Chưa có thay đổi</td></tr>';
        const lock = document.getElementById("btnLock");
        if (lock) lock.addEventListener("click", () => setLock(true));
        const unlock = document.getElementById("btnUnlock");
        if (unlock) unlock.addEventListener("click", () => setLock(false));
    } catch (e) {
        document.getElementById("dMsg").textContent = e.message;
    }
}

async function setLock(lock) {
    try {
        const note = lock ? document.getElementById("lockNote").value : "";
        const r = await call({ action: lock ? "lock" : "unlock", id: current.customerId, note }, true);
        cmsToast(r.message, "ok");
        openDetail(current.customerId);
        load();
    } catch (e) {
        document.getElementById("dMsg").textContent = e.message;
    }
}

/* ---------- Sự kiện ---------- */
document.getElementById("btnFilter").addEventListener("click", () => { page = 0; load(); });
document.getElementById("fQ").addEventListener("keydown", e => { if (e.key === "Enter") { page = 0; load(); } });
document.getElementById("btnClear").addEventListener("click", () => {
    document.getElementById("fQ").value = "";
    document.getElementById("fStatus").value = "";
    tier = "";
    page = 0;
    load();
});
document.getElementById("tierTabs").addEventListener("click", e => {
    const b = e.target.closest("button[data-tier]");
    if (!b) return;
    tier = b.dataset.tier;
    page = 0;
    load();
});
document.getElementById("btnPrev").addEventListener("click", () => { page--; load(); });
document.getElementById("btnNext").addEventListener("click", () => { page++; load(); });
document.getElementById("rows").addEventListener("click", e => {
    const tr = e.target.closest("tr[data-id]");
    if (tr) openDetail(tr.dataset.id);
});
document.getElementById("reorderRows").addEventListener("click", e => {
    if (e.target.closest("a")) return;          // bấm Gọi / Zalo thì không mở chi tiết
    const tr = e.target.closest("tr[data-id]");
    if (tr) openDetail(tr.dataset.id);
});
document.getElementById("btnRunTier").addEventListener("click", async e => {
    const b = e.currentTarget;
    b.disabled = true;
    try {
        const r = await call({ action: "runTier" }, true);
        cmsToast(r.message, "ok");
        load();
    } catch (err) {
        cmsToast(err.message, "error");
    } finally {
        b.disabled = false;
    }
});

document.getElementById("btnAddCustomer").addEventListener("click", () => {
    customerCreate.open({ onDone: r => { load(); if (r.customerId) openDetail(r.customerId); } });
});

load();
loadReorder();
