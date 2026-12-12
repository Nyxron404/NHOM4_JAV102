/* =====================================================================
   Trang thành viên (thanh-vien/index.html): hạng, đơn hàng, lô đã mua, tài khoản
   ===================================================================== */
const ACC = "tai-khoan";
const PAGE_SIZE = 10;
let me = null;
let orderPage = 0;
const loaded = {};

const RETURN_LABEL = { NONE: "", PARTIAL: "Đã đổi trả một phần", FULL: "Đã đổi trả toàn bộ" };
const REQUEST_LABEL = { RETURN: "Trả hàng", EXCHANGE: "Đổi hàng" };
const STATUS_LABEL = { PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };

/* ---------- Tab ---------- */
function showTab(name) {
    document.querySelectorAll("#tabs .nav-link").forEach(a => a.classList.toggle("active", a.dataset.tab === name));
    ["tier", "reserve", "orders", "vouchers", "lots", "account"].forEach(t => {
        const el = document.getElementById("tab-" + t);       // tab-reserve: đặt giữ đang tạm tắt (comment trong index.html)
        if (el) el.hidden = t !== name;
    });
    if (!loaded[name]) {
        loaded[name] = true;
        ({ tier: loadTier, reserve: loadReserve, orders: () => loadOrders(true), vouchers: loadVouchers, lots: loadLots, account: loadAccount })[name]();
    }
}
document.getElementById("tabs").addEventListener("click", e => {
    const a = e.target.closest("[data-tab]");
    if (!a) return;
    e.preventDefault();
    showTab(a.dataset.tab);
});

function emptyView(icon, text) {
    return `<div class="tv-empty"><i class="bi ${icon}"></i>${text}</div>`;
}

/* ---------- Đầu trang ---------- */
function renderMe() {
    document.getElementById("meName").textContent = me.displayName || "";
    document.getElementById("meTier").innerHTML = tvTierBadge(me.tierName, me.tierColor);
    document.getElementById("meIcon").style.background = me.tierColor || "var(--c-muted)";
}

/* ---------- Hạng ---------- */
async function loadTier() {
    try {
        const [t, tiers] = await Promise.all([tvApi(ACC, { action: "tier" }), tvApi(ACC, { action: "tiers" })]);
        document.getElementById("tierSpend").textContent = tvMoney(t.spend12m);
        document.getElementById("tierPending").textContent = t.rewardFrom
            ? "Ưu đãi lên hạng " + t.rewardTier + " dùng được từ " + tvDate(t.rewardFrom, true)
            : "";
        const next = document.getElementById("tierNext");
        if (t.next) {
            const from = Number(t.minSpend || 0), to = Number(t.next.minSpend), now = Number(t.spend12m);
            const pct = Math.max(0, Math.min(100, Math.round((now - from) * 100 / Math.max(1, to - from))));
            next.innerHTML = `
              <div class="d-flex justify-content-between mb-1">
                <span>Còn <b class="tv-money">${tvMoney(t.next.remaining)}</b> để lên</span>
                ${tvTierBadge(t.next.tierName, t.next.colorHex)}
              </div>
              <div class="tv-progress"><div style="width:${pct}%"></div></div>`;
        } else {
            next.innerHTML = '<div class="tv-msg ok"><i class="bi bi-trophy me-1"></i>Bạn đang ở hạng cao nhất</div>';
        }
        document.getElementById("tierUntil").textContent = t.tierUntil
            ? "Hạng được tính lại (reset 6 tháng) vào ngày " + tvDate(t.tierUntil) : "";
        document.getElementById("ladder").innerHTML = tiers.slice().reverse().map(x => `
          <li class="${x.tierCode === t.tierCode ? "me" : ""}">
            <span class="dot" style="background:${tvEsc(x.colorHex || "#78716C")}"></span>
            <span class="flex-grow-1">${tvEsc(x.tierName)}${x.tierCode === t.tierCode ? " <i class='bi bi-check2-circle'></i>" : ""}</span>
            <span class="tv-money">${Number(x.minSpend) > 0 ? "từ " + tvMoney(x.minSpend) : "Khởi đầu"}</span>
          </li>`).join("");
    } catch (e) {
        document.getElementById("tierNext").innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}

/* ---------- Đơn hàng ---------- */
async function loadOrders(reset) {
    const holder = document.getElementById("orders");
    const more = document.getElementById("btnMore");
    if (reset) { orderPage = 0; holder.innerHTML = ""; }
    try {
        const r = await tvApi(ACC, { action: "orders", page: orderPage, size: PAGE_SIZE });
        if (r.total === 0) {
            holder.innerHTML = emptyView("bi-receipt", "Chưa có đơn nào. Quét QR trên hóa đơn để lưu đơn vào tài khoản.");
        } else {
            holder.insertAdjacentHTML("beforeend", r.items.map(o => `
              <a href="#" class="tv-row" data-invoice="${o.salesInvoiceId}">
                <i class="bi ${o.isExchange ? "bi-arrow-left-right" : "bi-receipt"} fs-4" style="color:var(--c-brand)"></i>
                <div class="main">
                  <div class="title">${tvEsc(o.invoiceNo)}</div>
                  <div class="sub">${tvDate(o.confirmedAt, true)} · ${o.bagCount} túi${RETURN_LABEL[o.returnStatus] ? " · " + RETURN_LABEL[o.returnStatus] : ""}</div>
                </div>
                <div class="tv-money">${tvMoney(o.netAmount)}</div>
              </a>`).join(""));
        }
        orderPage++;
        more.hidden = orderPage * PAGE_SIZE >= r.total;
    } catch (e) {
        holder.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}
document.getElementById("btnMore").addEventListener("click", e => tvBusy(e.currentTarget, () => loadOrders(false)));
document.getElementById("orders").addEventListener("click", e => {
    const a = e.target.closest("[data-invoice]");
    if (!a) return;
    e.preventDefault();
    openInvoice(a.dataset.invoice);
});

async function openInvoice(id) {
    const body = document.getElementById("invBody");
    body.innerHTML = '<div class="tv-state"><span class="spinner-border"></span></div>';
    bootstrap.Modal.getOrCreateInstance(document.getElementById("invoiceModal")).show();
    try {
        const d = await tvApi(ACC, { action: "invoice", id });
        document.getElementById("invTitle").textContent = "Hóa đơn " + d.invoiceNo;
        const lines = d.lines.map(l => `
          <div class="tv-row">
            <div class="main">
              <div class="title">${tvEsc(l.variantName)}${l.weightG ? " " + l.weightG + "g" : ""}</div>
              <div class="sub">${l.quantity} x ${tvMoney(l.unitPrice)}${Number(l.discountAmount) > 0 ? " · giảm " + tvMoney(l.discountAmount) : ""}</div>
              ${l.lots ? `<div class="sub"><i class="bi bi-upc"></i> ${tvEsc(l.lots)}</div>` : ""}
            </div>
            <div class="tv-money">${tvMoney(l.netAmount)}</div>
          </div>`).join("");
        const pays = d.payments.map(p => `
          <div class="tv-kv"><span>${p.paymentKind === "REFUND" ? "Hoàn tiền" : tvEsc(p.methodName)}</span>
          <span class="tv-money">${p.paymentKind === "REFUND" ? "-" : ""}${tvMoney(p.amount)}</span></div>`).join("");
        const rets = d.returns.length ? `
          <h6 class="fw-bold mt-3">Đổi trả</h6>
          ${d.returns.map(r => `<div class="tv-kv"><span>${tvEsc(r.returnNo)} · ${REQUEST_LABEL[r.requestType] || tvEsc(r.requestType)}${r.newInvoiceNo ? " → " + tvEsc(r.newInvoiceNo) : ""}</span>
            <span>${STATUS_LABEL[r.status] || tvEsc(r.status)}</span></div>`).join("")}` : "";
        body.innerHTML = `
          <p class="tv-muted">${tvDate(d.confirmedAt, true)}</p>
          ${lines}
          <div class="tv-kv mt-2"><span>Tiền hàng</span><span class="tv-money">${tvMoney(d.totalAmount)}</span></div>
          ${Number(d.discountAmount) > 0 ? `<div class="tv-kv"><span>Giảm giá</span><span class="tv-money">-${tvMoney(d.discountAmount)}</span></div>` : ""}
          ${Number(d.discountReclaim) > 0 ? `<div class="tv-kv"><span>Thu lại giảm giá</span><span class="tv-money">${tvMoney(d.discountReclaim)}</span></div>` : ""}
          <div class="tv-kv total"><span>Thanh toán</span><span class="tv-money">${tvMoney(d.netAmount)}</span></div>
          ${pays ? `<h6 class="fw-bold mt-3">Thanh toán</h6>${pays}` : ""}
          ${rets}`;
    } catch (e) {
        body.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}

/* ---------- 12/12 Đặt giữ hàng ---------- */
let rsCatalog = [];
const rsQty = {};                                   // "variantId:weightG" -> số túi
const RS_STATUS = { DRAFT: "Đang giữ", COMPLETED: "Đã nhận", CANCELLED: "Đã hủy" };

function rsKey(it) { return it.variantId + ":" + it.weightG; }

function rsLocal(d) {
    const p = n => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

async function loadReserve() {
    const holder = document.getElementById("rsCatalog");
    try {
        const r = await tvApi(ACC, { action: "reserveCatalog" });
        rsCatalog = r.items;
        document.getElementById("rsHours").textContent = r.holdHours;
        const until = new Date();
        until.setHours(until.getHours() + Math.min(4, r.holdHours), 0, 0, 0);
        document.getElementById("rsUntil").value = rsLocal(until);
        renderRsCatalog();
    } catch (e) {
        holder.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
    loadMyReservations();
}

function renderRsCatalog() {
    const holder = document.getElementById("rsCatalog");
    if (!rsCatalog.length) { holder.innerHTML = emptyView("bi-cup-hot", "Hiện chưa có hàng để đặt giữ"); return; }
    holder.innerHTML = rsCatalog.map(it => {
        const k = rsKey(it);
        return `<div class="tv-row" data-k="${k}">
            <i class="bi ${it.wholeBean ? "bi-circle" : "bi-funnel"} fs-4" style="color:var(--c-brand)"></i>
            <div class="main">
              <div class="title">${tvEsc(it.productName)}</div>
              <div class="sub">${tvEsc(it.grindName)} · ${it.weightG}g · <b class="tv-money">${tvMoney(it.price)}</b> · còn ${it.qty} túi</div>
            </div>
            <div class="d-flex align-items-center gap-1">
              <button class="btn btn-sm btn-tv-line" type="button" data-d="-1" aria-label="Bớt"><i class="bi bi-dash"></i></button>
              <span class="fw-bold text-center" style="min-width:28px">${rsQty[k] || 0}</span>
              <button class="btn btn-sm btn-tv-line" type="button" data-d="1" aria-label="Thêm"><i class="bi bi-plus"></i></button>
            </div>
          </div>`;
    }).join("");
    let total = 0;
    rsCatalog.forEach(it => { total += (rsQty[rsKey(it)] || 0) * Number(it.price || 0); });
    document.getElementById("rsTotal").textContent = tvMoney(total);
}

document.getElementById("rsCatalog")?.addEventListener("click", e => {
    const b = e.target.closest("button[data-d]");
    if (!b) return;
    const k = b.closest("[data-k]").dataset.k;
    const it = rsCatalog.find(x => rsKey(x) === k);
    rsQty[k] = Math.max(0, Math.min(it ? it.qty : 20, (rsQty[k] || 0) + Number(b.dataset.d)));
    renderRsCatalog();
});

document.getElementById("btnRsParse")?.addEventListener("click", async e => {
    const b = e.currentTarget;
    b.disabled = true;
    tvMsg("rsParseMsg", "", "");
    try {
        const r = await tvApi(ACC, { action: "parseOrder", text: document.getElementById("rsText").value }, true);
        Object.keys(rsQty).forEach(k => delete rsQty[k]);
        r.items.forEach(it => { rsQty[rsKey(it)] = it.qty; });
        if (r.pickup) document.getElementById("rsUntil").value = r.pickup;
        renderRsCatalog();
        tvMsg("rsParseMsg", r.items.length ? "info" : "warn", r.items.length
            ? "Đã điền giỏ, bạn kiểm tra lại số túi và giờ lấy trước khi đặt."
              + (r.notFound.length ? " Chưa nhận ra: " + tvEsc(r.notFound.join("; ")) : "")
            : "Chưa nhận ra sản phẩm nào, bạn chọn trong danh sách bên dưới nhé.");
    } catch (err) {
        tvMsg("rsParseMsg", "bad", tvEsc(err.message));
    } finally {
        b.disabled = false;
    }
});

document.getElementById("btnRsSubmit")?.addEventListener("click", async e => {
    const items = Object.entries(rsQty).filter(([, q]) => q > 0).map(([k, q]) => k + ":" + q);
    if (!items.length) { tvMsg("rsMsg", "warn", "Chọn ít nhất 1 túi"); return; }
    const b = e.currentTarget;
    b.disabled = true;
    try {
        const r = await tvApi(ACC, { action: "reserve", items: items.join(","),
            until: document.getElementById("rsUntil").value, note: document.getElementById("rsNote").value }, true);
        tvMsg("rsMsg", "ok", tvEsc(r.message));
        Object.keys(rsQty).forEach(k => delete rsQty[k]);
        document.getElementById("rsText").value = "";
        loadReserve();
    } catch (err) {
        tvMsg("rsMsg", "bad", tvEsc(err.message));
    } finally {
        b.disabled = false;
    }
});

async function loadMyReservations() {
    const holder = document.getElementById("rsList");
    try {
        const list = await tvApi(ACC, { action: "reservations" });
        if (!list.length) { holder.innerHTML = emptyView("bi-bookmarks", "Chưa có đơn đặt giữ"); return; }
        holder.innerHTML = list.map(r => {
            const holding = r.orderStatus === "DRAFT" && r.reservedUntil;
            return `<div class="tv-row">
              <i class="bi ${holding ? "bi-bookmark-check" : "bi-bookmark"} fs-4" style="color:var(--c-brand)"></i>
              <div class="main">
                <div class="title">${tvEsc(r.invoiceNo)} · ${RS_STATUS[r.orderStatus] || ""}${r.orderStatus === "DRAFT" && !r.reservedUntil ? " (đang thanh toán)" : ""}</div>
                <div class="sub">${tvEsc(r.items || "")}</div>
                <div class="sub">${holding ? "Giữ đến " + tvDate(r.reservedUntil, true) : tvDate(r.createdAt, true)}
                  · <b class="tv-money">${tvMoney(r.amount)}</b>${r.cancelReason ? " · " + tvEsc(r.cancelReason) : ""}</div>
              </div>
              ${holding ? `<button class="btn btn-sm btn-tv-line" type="button" data-cancel="${r.salesInvoiceId}">Hủy</button>` : ""}
            </div>`;
        }).join("");
    } catch (e) {
        holder.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}

document.getElementById("rsList")?.addEventListener("click", async e => {
    const b = e.target.closest("button[data-cancel]");
    if (!b || !confirm("Hủy đơn đặt giữ này?")) return;
    b.disabled = true;
    try {
        const r = await tvApi(ACC, { action: "cancelReservation", id: b.dataset.cancel }, true);
        tvMsg("rsMsg", "ok", tvEsc(r.message));
        loadReserve();
    } catch (err) {
        tvMsg("rsMsg", "bad", tvEsc(err.message));
        b.disabled = false;
    }
});

/* ---------- Lô đã mua ---------- */
async function loadLots() {
    const holder = document.getElementById("lots");
    try {
        const list = await tvApi(ACC, { action: "lots" });
        if (!list.length) { holder.innerHTML = emptyView("bi-upc-scan", "Chưa có lô nào"); return; }
        const today = new Date().toISOString().slice(0, 10);
        holder.innerHTML = list.map(l => `
          <a class="tv-row" href="../lo.html?code=${encodeURIComponent(l.lotCode)}">
            <i class="bi bi-cup-hot fs-4" style="color:var(--c-brand)"></i>
            <div class="main">
              <div class="title">${tvEsc(l.variantName)}${l.weightG ? " " + l.weightG + "g" : ""}</div>
              <div class="sub"><span class="tv-lot">${tvEsc(l.lotCode)}</span> · ${l.quantity} túi</div>
              <div class="sub">Rang ${tvDate(l.roastDate)} · HSD
                <b style="color:${l.expiryDate < today ? "var(--c-bad)" : "inherit"}">${tvDate(l.expiryDate)}</b></div>
            </div>
            <i class="bi bi-chevron-right"></i>
          </a>`).join("");
    } catch (e) {
        holder.innerHTML = `<div class="tv-msg bad">${tvEsc(e.message)}</div>`;
    }
}

/* ---------- Tài khoản ---------- */
async function loadAccount() {
    document.getElementById("pfPhone").value = me.phone || "";
    document.getElementById("pfName").value = me.displayName || "";
    document.getElementById("pfEmail").value = me.email || "";
    document.getElementById("pfBirth").value = me.birthDate || "";
    try {
        const list = await tvApi(ACC, { action: "consents" });
        list.forEach(c => {
            const box = document.getElementById("cs" + c.purpose);
            if (box) box.checked = !!c.granted;
        });
    } catch (e) {
        tvMsg("csMsg", "bad", tvEsc(e.message));
    }
}

document.getElementById("formProfile").addEventListener("submit", e => {
    e.preventDefault();
    tvBusy(e.submitter || e.target.querySelector("button"), async () => {
        try {
            const r = await tvApi(ACC, {
                action: "updateProfile",
                displayName: document.getElementById("pfName").value,
                email: document.getElementById("pfEmail").value,
                birthDate: document.getElementById("pfBirth").value
            }, true);
            me = r.customer;
            renderMe();
            tvMsg("pfMsg", "ok", tvEsc(r.message));
        } catch (err) {
            tvMsg("pfMsg", "bad", tvEsc(err.message));
        }
    });
});

document.querySelectorAll("[data-purpose]").forEach(box => box.addEventListener("change", async () => {
    box.disabled = true;
    try {
        const r = await tvApi(ACC, { action: "consent", purpose: box.dataset.purpose, granted: String(box.checked) }, true);
        tvMsg("csMsg", "ok", tvEsc(r.message));
    } catch (err) {
        box.checked = !box.checked;
        tvMsg("csMsg", "bad", tvEsc(err.message));
    } finally {
        box.disabled = false;
    }
}));

document.getElementById("formPassword").addEventListener("submit", e => {
    e.preventDefault();
    tvBusy(e.submitter || e.target.querySelector("button"), async () => {
        try {
            const r = await tvApi(ACC, {
                action: "changePassword",
                currentPassword: document.getElementById("pwCurrent").value,
                password: document.getElementById("pwNew").value,
                confirmPassword: document.getElementById("pwConfirm").value
            }, true);
            e.target.reset();
            tvMsg("pwMsg", "ok", tvEsc(r.message));
        } catch (err) {
            tvMsg("pwMsg", "bad", tvEsc(err.message));
        }
    });
});

document.getElementById("btnLogout").addEventListener("click", async () => {
    try { await tvApi("auth", { action: "logout" }, true); } catch (e) { /* vẫn về trang đăng nhập */ }
    location.href = "dang-nhap.html";
});

/* ---------- Vào trang ---------- */
(async function init() {
    try {
        me = await tvApi("auth");
    } catch (e) {
        location.href = "dang-nhap.html";
        return;
    }
    renderMe();
    const claim = tvParam("claim"), msg = tvParam("msg");
    if (claim && msg) {
        tvMsg("topMsg", claim === "CLAIMED" || claim === "ALREADY_YOURS" ? "ok" : "warn",
            '<i class="bi bi-info-circle me-1"></i>' + tvEsc(msg));
        history.replaceState(null, "", "index.html");
    }
    showTab(claim ? "orders" : "tier");
})();
