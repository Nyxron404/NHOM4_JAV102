/* =====================================================================
   TRANG ĐỔI / TRẢ HÀNG (longdtta00178)
   169 hoàn/đổi tại quầy · 181 yêu cầu sau rời cửa hàng · 182 kiểm bao bì từng túi + ảnh · 183 từ chối
   184 lịch sử + cảnh báo · 185 danh sách · 186 duyệt · 187 hoàn tiền · 188 hàng lỗi
   API: ../../api/doi-tra (SalesReturnController)

   Kiểm bao bì (06/12): mỗi túi kiểm theo danh sách tiêu chí lấy từ server, SalesReturnDAO.CRITERIA)
     PHOTO: 1 ảnh riêng cho tiêu chí · TEXT: không đạt thì ghi điểm khác lạ · AUTO: hệ thống tự tính (hiện không còn tiêu chí nào)
     Ảnh upload ngay khi chụp (action=uploadImage) -> token; tạo phiếu chỉ gửi token.
   ===================================================================== */

const API_RETURN = "../../api/doi-tra";

let me = {};              // {canCounter, canRequest, canApprove, canResolveDefect}
let current = null;       // {invoice, items, returns, rejectedCount, criteria}
let bagState = {};        // "allocationId-n" -> {allocationId, n, ok:{}, note:{}, img:{key:{token,url,status}}}
let bags = [];            // danh sách túi theo thứ tự hiển thị (tham chiếu tới bagState)
let camStream = null;
let camTarget = null;     // {bag, key}
let openKey = null;       // túi đang mở ở bước 3 ("allocationId-n"); các túi khác thu gọn
let lotEntries = {};      // allocationId -> [{entry: "SCAN" | "TYPED", qr}, ...] cách nhận mã lô từng túi (túi n = phần tử n-1)

const CHANNEL_TEXT = { COUNTER: "Đổi trả nhanh", AFTER_LEAVE: "Đổi trả có duyệt" };
const TYPE_TEXT = { RETURN: "Trả hàng", EXCHANGE: "Đổi hàng" };
const STATUS_TEXT = { PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };
const REFUND_PREF_TEXT = { WAIT: "Chờ tại quầy", CASH_LATER: "Quay lại lấy tiền mặt", TRANSFER: "Nhận chuyển khoản" };
const PICKUP_TEXT = { WAITING: "Chờ khách lấy lại", PICKED_UP: "Khách đã lấy lại", ABANDONED: "Khách bỏ lại", DESTROYED: "Đã tiêu hủy" };
const DEFECT_TEXT = { HOLD: "Đang giữ", DISPOSED: "Đã xuất hủy", RELEASED: "Đã trả về bán" };
const CRITERIA_LABEL = {
    lotMatch: "Mã lô trên túi trùng mã quét", sealIntact: "Niêm phong, đường hàn, zip", airTight: "Túi căng, van kín",
    labelLegible: "Nhãn còn đọc rõ", shelfLife: "Còn hạn bán",
    tamperSeal: "Tem niêm phong", heatSeal: "Đường hàn miệng túi", zipClosed: "Khóa zip",
    bodyIntact: "Thân túi", valveIntact: "Van một chiều", noOdor: "Ẩm, bẩn, mùi lạ", weightOk: "Khối lượng",
    defectSeen: "Mốc, vón, vụn lạ"
};
const REMOVED_CRITERIA = ["shelfLife"];     // tiêu chí đã bỏ (06/12): phiếu cũ chỉ hiện tên, không kèm ghi chú
const LEGACY_CHECK = { tearNotch: "Mép xé, zip", body: "Thân túi", seal: "Đường ép nhiệt", valve: "Van một chiều" };

/* ---------- Tiện ích ---------- */
function weightText(gram) {
    if (gram == null) return "";
    return gram >= 1000 ? (gram / 1000) + "kg" : gram + "g";
}

/** Tên hàng = tên biến thể + khối lượng của lô (07/12: khối lượng nằm ở lô) */
function itemName(name, gram) {
    const w = weightText(gram);
    return w ? name + " " + w : name;
}

function money(v) { return Number(v || 0).toLocaleString("vi-VN") + "đ"; }
function esc(t) {
    if (t === null || t === undefined) return "";
    return String(t).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}
function dt(iso) {
    if (!iso) return "";
    const d = new Date(iso);
    return d.toLocaleDateString("vi-VN") + " " + d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
}
const PHONE_RE = /^(\+84|0)[0-9]{9,10}$/;
function dateOnly(iso) { return iso ? new Date(iso).toLocaleDateString("vi-VN") : ""; }
function msg(id, text, ok) {
    const box = document.getElementById(id);
    box.textContent = text || "";
    box.style.display = text ? "block" : "none";
    box.classList.toggle("msg-ok", !!ok);
}
function criteria() {
    if (!current) return [];
    // 12/12 Lỗi sản phẩm / Nghi trộn: bộ tiêu chí riêng (ảnh chỗ lỗi, cân nếu thiếu)
    const code = document.getElementById("fReasonCode").value;
    if ((code === "DEFECT" || code === "ADULTERATION") && current.faultCriteria) return current.faultCriteria;
    return isCounter() ? current.counterCriteria || [] : current.criteria;
}
/** Ô "Khách nhận tiền" đang hiện (phiếu có duyệt, hoặc phiếu nhanh phải chờ chủ duyệt) */
function askRefundPref() { return document.getElementById("refundPrefField").style.display !== "none"; }
function rejectMode() { return document.getElementById("rejectBox").style.display !== "none"; }
/** Tại quầy (còn trong thời hạn, khách chưa rời quầy): không kiểm bao bì */
function isCounter() { return !!current && document.getElementById("fChannel").value === "COUNTER"; }
function crit(key) { return criteria().find(c => c.key === key); }

async function getJson(params) {
    const res = await fetch(API_RETURN + "?" + new URLSearchParams(params));
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || ("Lỗi " + res.status));
    return data;
}

async function postForm(form, silent) {
    // multipart, trình duyệt tự đặt header; silent = không hiện "Đang tải..." (upload ảnh)
    const res = await fetch(API_RETURN, { method: "POST", body: form, cmsSilent: !!silent });
    const data = await res.json();
    if (!res.ok) { const err = new Error(data.error || ("Lỗi " + res.status)); err.data = data; throw err; }
    return data;
}

/* =====================================================================
   TAB
   ===================================================================== */
function showTab(id) {
    ["tabCreate", "tabList", "tabRefund", "tabDefect"].forEach(t => {
        document.getElementById(t).style.display = t === id ? "" : "none";
    });
    document.querySelectorAll(".rt-tabs .btn").forEach(b => b.classList.toggle("active", b.dataset.tab === id));
    if (id === "tabList") loadList();
    if (id === "tabDefect") loadDefects();
    if (id === "tabRefund") loadRefundQueue();
    if (id !== "tabCreate") closeCamera();
}

/* =====================================================================
   10/12: MỞ ĐỔI / TRẢ BẰNG OTP CỦA KHÁCH
   Nhập SĐT -> gửi OTP về SĐT tài khoản -> khách đọc mã -> mở đổi / trả cho tài khoản đó (30 phút, theo phiên)
   -> hiện các đơn đã gắn tài khoản còn hạn đổi / trả để chọn. Chưa mở thì không tra được đơn.
   ===================================================================== */
let unlock = { unlocked: false };     // {unlocked, customer, orders, expiresAt}
let unlockTimer = null;
let pendingInvoiceId = null;          // mở từ trang hóa đơn (?invoice=) khi chưa xác thực OTP

async function postParams(params) {
    const form = new FormData();
    Object.entries(params).forEach(([k, v]) => form.append(k, v));
    return postForm(form);
}

async function loadUnlock() {
    try {
        unlock = await getJson({ action: "unlockState" });
    } catch (e) {
        unlock = { unlocked: false };
        msg("findMsg", e.message);
    }
    renderUnlock();
}

function renderUnlock() {
    const on = !!unlock.unlocked;
    document.getElementById("unlockBox").hidden = on;
    document.getElementById("unlockedBox").hidden = !on;
    clearTimeout(unlockTimer);
    if (!on) {
        if (current) closeInvoice();
        return;
    }
    const c = unlock.customer;
    const until = new Date(unlock.expiresAt);
    unlockTimer = setTimeout(() => { msg("findMsg", "Hết thời gian mở đổi / trả, gửi lại mã OTP cho khách"); loadUnlock(); },
        Math.max(0, until.getTime() - Date.now()) + 500);
    document.getElementById("custInfo").innerHTML = `
        <i class="bi bi-person-check-fill"></i>
        <span class="rt-cust-name">${esc(c.displayName)}</span>
        <span>${esc(c.phone)}</span>
        ${c.tierName ? `<span class="rt-cust-tier" style="background:${esc(c.tierColor || "#78716C")}"><i class="bi bi-gem"></i> ${esc(c.tierName)}</span>` : ""}
        <span class="rt-cust-until">Mở đến ${until.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" })}</span>
        <button type="button" class="btn" id="btnLock"><i class="bi bi-lock"></i> Xong khách này</button>`;
    document.getElementById("btnLock").addEventListener("click", async () => {
        try { await postParams({ action: "lock" }); } catch (e) { /* bỏ qua */ }
        unlock = { unlocked: false };
        document.getElementById("custPhone").value = "";
        document.getElementById("otpCode").value = "";
        document.getElementById("otpField").hidden = true;
        document.getElementById("otpBtnField").hidden = true;
        msg("findMsg", "");
        renderUnlock();
    });
    const orders = unlock.orders || [];
    const openId = current ? current.invoice.salesInvoiceId : null;
    document.getElementById("custOrders").innerHTML = orders.length === 0
        ? `<tr><td colspan="5" class="sub">Khách không có đơn nào đã gắn tài khoản còn trong hạn ${c.maxDays} ngày</td></tr>`
        : orders.map(o => `
            <tr class="${o.salesInvoiceId === openId ? "active" : ""}">
              <td>${esc(o.invoiceNo)}${o.fromExchange ? '<div class="sub">Đơn đổi</div>' : ""}
                  ${o.returnStatus && o.returnStatus !== "NONE" ? '<div class="sub">Đã có đổi / trả</div>' : ""}</td>
              <td>${dt(o.confirmedAt)}</td>
              <td class="num">${money(o.totalAmount)}</td>
              <td>${dt(o.returnUntil)}</td>
              <td><button type="button" class="btn btn-primary btn-sm" data-pick="${o.salesInvoiceId}">
                  <i class="bi bi-box-arrow-in-right"></i> Chọn</button></td>
            </tr>`).join("");
    if (pendingInvoiceId) {
        const id = pendingInvoiceId;
        pendingInvoiceId = null;
        findInvoice({ id: id });
    }
}

async function sendOtp() {
    msg("findMsg", "");
    const btn = document.getElementById("btnSendOtp");
    btn.disabled = true;
    try {
        const r = await postParams({ action: "sendOtp", phone: document.getElementById("custPhone").value.trim() });
        document.getElementById("otpField").hidden = false;
        document.getElementById("otpBtnField").hidden = false;
        document.getElementById("otpCode").value = "";
        document.getElementById("otpCode").focus();
        msg("findMsg", r.message, true);
        let wait = Number(r.waitSeconds || 60);
        btn.innerHTML = `<i class="bi bi-send"></i> Gửi lại sau ${wait}s`;
        const t = setInterval(() => {
            wait--;
            if (wait > 0) { btn.innerHTML = `<i class="bi bi-send"></i> Gửi lại sau ${wait}s`; return; }
            clearInterval(t);
            btn.disabled = false;
            btn.innerHTML = '<i class="bi bi-send"></i> Gửi lại mã';
        }, 1000);
    } catch (e) {
        btn.disabled = false;
        msg("findMsg", e.message);
    }
}

async function verifyOtp() {
    msg("findMsg", "");
    const btn = document.getElementById("btnVerifyOtp");
    btn.disabled = true;
    try {
        unlock = await postParams({ action: "verifyOtp", phone: document.getElementById("custPhone").value.trim(),
            code: document.getElementById("otpCode").value.trim() });
        msg("findMsg", unlock.message, true);
        renderUnlock();
    } catch (e) {
        msg("findMsg", e.message);
    } finally {
        btn.disabled = false;
    }
}

function closeInvoice() {
    resetForm();
    current = null;
    document.getElementById("formBox").style.display = "none";
    renderSteps();
}

/* =====================================================================
   [184] MỞ ĐƠN CỦA KHÁCH ĐÃ XÁC THỰC
   ===================================================================== */
async function findInvoice(params) {
    msg("findMsg", "");
    if (!unlock.unlocked) {
        msg("findMsg", "Nhập SĐT khách và mã OTP để mở đổi / trả");
        return;
    }
    let data;
    try {
        data = await getJson(Object.assign({ action: "invoice" }, params));
    } catch (e) {
        current = null;
        document.getElementById("formBox").style.display = "none";
        msg("findMsg", e.message);
        renderSteps();
        return;
    }
    resetForm();
    current = data;
    renderInvoice();
    renderUnlock();
    document.getElementById("formBox").style.display = "";
}

function renderInvoice() {
    const inv = current.invoice;
    const minutes = inv.minutesSince;
    const since = minutes < 60 ? minutes + " phút" : minutes < 1440 ? Math.floor(minutes / 60) + " giờ"
        : Math.floor(minutes / 1440) + " ngày";
    document.getElementById("iNo").innerHTML = `<a class="link" href="hoa-don.html?id=${inv.salesInvoiceId}" target="_blank" title="Mở chi tiết hóa đơn">${esc(inv.invoiceNo)} <i class="bi bi-box-arrow-up-right"></i></a>`;
    // Thông tin đơn: thời điểm + hạn đổi/trả, rồi tiền theo thứ tự tổng tiền -> đã thu -> trừ cấn trừ / hoàn -> còn giữ
    // Hạn 7 ngày tính từ đơn gốc đầu tiên: đơn đổi kế thừa hạn của đơn đã đổi
    const deadline = new Date(new Date(inv.rootAt || inv.confirmedAt).getTime() + inv.maxDays * 86400000);
    const credited = Number(inv.creditedAmount || 0), refunded = Number(inv.refundedAmount || 0);
    const cell = (label, value, cls) => `<div class="rt-inv-cell ${cls || ""}"><small>${label}</small><b>${value}</b></div>`;
    document.getElementById("iInfo").innerHTML = `
        <div class="rt-inv-time">Xác nhận lúc <b>${dt(inv.confirmedAt)}</b> · ${since} trước
            <span class="sep">|</span> Hạn đổi / trả <b>${dt(deadline.toISOString())}</b>${inv.fromExchange ? " · theo đơn gốc" : ""}</div>
        <div class="rt-inv-money">
          ${cell("Tổng tiền hàng", money(inv.totalAmount))}
          ${cell("Đã thu", money(inv.chargedAmount))}
          ${credited > 0 ? cell("Đã cấn trừ sang đơn đổi", "−" + money(credited), "minus") : ""}
          ${refunded > 0 ? cell("Đã hoàn tiền", "−" + money(refunded), "minus") : ""}
          ${cell("Doanh thu thực giữ", money(inv.paidAmount), "net")}
        </div>`;

    let warn = "";
    if (inv.orderStatus !== "COMPLETED") warn += `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn ${inv.orderStatus === "CANCELLED" ? "đã hủy" : "chưa xác nhận"}, không đổi / trả được.</span></div>`;
    else if (!inv.afterLeaveAllowed) warn += `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn đã quá ${inv.maxDays} ngày, không nhận đổi / trả.</span></div>`;
    if (current.rejectedCount > 0) {
        warn += `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn này đã từng bị từ chối đổi / trả ${current.rejectedCount} lần. Xem lịch sử bên dưới trước khi xử lý.</span></div>`;
    }
    const prior = current.priorRefunds || [];
    if (prior.length) warn += priorInfo(prior);
    document.getElementById("iWarn").innerHTML = warn;
    document.getElementById("phoneWarn").innerHTML = "";

    document.getElementById("iHistory").innerHTML = current.returns.length === 0 ? ""
        : `<div class="sub" style="margin-top: 8px"><b>Lịch sử đổi / trả</b></div>` + current.returns.map(r => `
            <div class="sub rt-clickable" data-open="${r.salesReturnId}">
              ${esc(r.returnNo)} · ${CHANNEL_TEXT[r.channel]} · ${TYPE_TEXT[r.requestType]}${r.newInvoiceNo ? " sang " + esc(r.newInvoiceNo) : ""} ·
              <span class="rt-status-${r.status}">${STATUS_TEXT[r.status]}</span> · ${dt(r.createdAt)} · ${esc(r.reason)}
              ${r.reviewNote ? " · Ghi chú: " + esc(r.reviewNote) : ""}
            </div>`).join("");

    // Kênh tự đặt theo thời gian (08/12): còn trong hạn = Đổi trả nhanh, hết hạn = Đổi trả có duyệt
    document.getElementById("fChannel").value = inv.counterAllowed ? "COUNTER" : "AFTER_LEAVE";
    startChannelClock(inv.counterAllowed ? Number(inv.counterSecondsLeft || 0) : 0);

    document.getElementById("itemRows").innerHTML = current.items.map((it, i) => `
        <tr>
          <td>${esc(itemName(it.variantName, it.weightG))}<div class="sub">${esc(it.grindName)} · ${esc(it.productName)}</div></td>
          <td>${esc(it.lotCode)}<div class="sub">HSD ${dateOnly(it.expiryDate)}</div>
              ${it.toDispose ? '<div class="sub text-danger">Lô chờ xuất hủy: nhận lại không bán nữa</div>' : ""}</td>
          <td class="num">${money(it.unitPrice)}</td>
          <td class="num">${it.soldQty}</td>
          <td class="num">${it.returnedQty}</td>
          <td class="num">${it.pendingQty}</td>
          <td class="num">${it.returnableQty > 0
                ? `<div class="rt-stepper">
                     <button type="button" class="btn" data-qstep="${i}|-1" title="Bớt 1 túi"><i class="bi bi-dash-lg"></i></button>
                     <input class="rt-qty" type="number" min="0" max="${it.returnableQty}" step="1" readonly
                            value="0" data-i="${i}" title="Quét / nhập mã lô trên túi để thêm, tối đa ${it.returnableQty} túi" />
                     <button type="button" class="btn" data-qstep="${i}|1" title="Chỉ dùng khi ghi nhận từ chối. Nhận hàng: quét / nhập mã lô trên túi"><i class="bi bi-plus-lg"></i></button>
                   </div>`
                : `<span class="sub">${it.counterGround ? "Đã xay tại quầy, không đổi trả" : "Đã trả hết"}</span>`}</td>
        </tr>`).join("");
    lotMsg("");
    rebuildBags();
    updateForm();
}

/* =====================================================================
   HÌNH THỨC ĐỔI TRẢ THEO THỜI GIAN (08/12)
   Không hỏi "khách đang ở đâu" (chủ không kiểm chứng được). Trong return.counter_minutes kể từ lúc xác nhận đơn:
   Đổi trả nhanh (COUNTER, kiểm nhanh 4 mục, hoàn ngay). Hết giờ: Đổi trả có duyệt (AFTER_LEAVE, kiểm đủ 9 mục,
   gửi chủ duyệt). Đồng hồ về 0 khi đang lập phiếu thì tự chuyển, giữ túi đã quét và kết quả kiểm trùng mục.
   ===================================================================== */
let channelTimer = null;
let channelDeadline = 0;

function startChannelClock(secondsLeft) {
    clearInterval(channelTimer);
    channelTimer = null;
    channelDeadline = secondsLeft > 0 ? Date.now() + secondsLeft * 1000 : 0;
    if (channelDeadline) channelTimer = setInterval(tickChannel, 1000);
    renderChannelState();
}

function tickChannel() {
    if (!current || isCounter() && Date.now() >= channelDeadline) {
        clearInterval(channelTimer);
        channelTimer = null;
        if (current && isCounter()) switchChannel("AFTER_LEAVE",
            "Đã quá " + current.invoice.counterMinutes + " phút sau khi xác nhận đơn: chuyển sang đổi trả có duyệt, kiểm đủ "
            + (current.criteria || []).length + " mục");
        return;
    }
    renderChannelState();
}

function renderChannelState() {
    const box = document.getElementById("channelState");
    const hint = document.getElementById("channelHint");
    if (!current) { box.innerHTML = ""; hint.textContent = ""; return; }
    const inv = current.invoice;
    if (isCounter()) {
        const left = Math.max(0, Math.ceil((channelDeadline - Date.now()) / 1000));
        const mm = Math.floor(left / 60), ss = String(left % 60).padStart(2, "0");
        box.className = "rt-mode fast";
        box.innerHTML = `<i class="bi bi-lightning-charge"></i><b>Đổi trả nhanh</b><span>còn ${mm}:${ss}</span>`;
        hint.textContent = "Trong " + inv.counterMinutes + " phút sau khi xác nhận đơn: kiểm nhanh 4 mục, hoàn ngay.";
    } else {
        box.className = "rt-mode approval";
        box.innerHTML = `<i class="bi bi-shield-check"></i><b>Đổi trả có duyệt</b><span>đơn xác nhận quá ${inv.counterMinutes} phút</span>`;
        hint.textContent = me.canApprove ? "Kiểm đủ " + (current.criteria || []).length + " mục, chủ lập phiếu thì duyệt luôn."
            : "Kiểm đủ " + (current.criteria || []).length + " mục, gửi chủ cửa hàng duyệt.";
    }
}

/** Đổi kênh giữa chừng (hết giờ / server báo): giữ túi và kết quả các mục trùng, vẽ lại bước 3 theo bộ tiêu chí mới */
function switchChannel(channel, message) {
    document.getElementById("fChannel").value = channel;
    if (channel !== "COUNTER") { clearInterval(channelTimer); channelTimer = null; channelDeadline = 0; }
    else if (current) {                              // server báo còn trong hạn (lệch giờ máy): chạy lại đồng hồ ngắn
        current.invoice.counterAllowed = true;
        startChannelClock(30);
    }
    openKey = firstOpenKey();
    renderBags();
    renderChannelState();
    updateForm();
    if (message) { cmsToast(message, "warn"); msg("submitMsg", message); }
}

/* =====================================================================
   BƯỚC 2: NHẬN TÚI BẰNG MÃ LÔ (08/12)
   Mỗi túi khách đưa phải quét QR (camera) hoặc gõ mã lô in trên túi thì mới được cộng vào số túi trả.
   So khớp tuyệt đối với lô đã bán trong đơn: chỉ bỏ khoảng trắng, phân biệt hoa thường.
   QR chỉ là QR của LÔ: không phân biệt túi 1 với túi 2 cùng lô, nên mỗi lần quét / gõ = 1 túi và mỗi túi
   có thẻ kiểm riêng ở bước 3. Nút + chỉ mở khi ghi nhận từ chối (nhãn rách vẫn ghi nhận được).
   ===================================================================== */
function lotMsg(text, ok) {
    const el = document.getElementById("lotMsg");
    el.innerHTML = text ? `<i class="bi ${ok ? "bi-check-circle" : "bi-exclamation-triangle"}"></i> ${text}` : "";
    el.className = "rt-lot-msg " + (text ? (ok ? "ok" : "bad") : "");
}

/**
 * 08/12 (2): QR lô có CHỮ KÝ của cửa hàng. Quét: server kiểm chữ ký (checkQr) rồi mới lấy mã lô; QR thiếu / sai
 * chữ ký bị từ chối. Gõ tay (tem hỏng): chỉ nhận mã lô, không nhận link; bỏ khoảng trắng, phân biệt hoa thường.
 */
async function addLotCode(raw, entry) {
    if (!current) return;
    let code;
    if (entry === "SCAN") {
        try { code = (await getJson({ action: "checkQr", qr: raw })).lotCode; }
        catch (e) { lotMsg(esc(e.message)); return; }
    } else {
        if (/:\/\/|[?&]code=/.test(String(raw || ""))) {
            lotMsg("Ô gõ tay chỉ nhận mã lô in trên túi. Tem QR thì bấm Quét QR trên túi");
            return;
        }
        code = String(raw || "").replace(/\s+/g, "");
    }
    if (!code) { lotMsg("Nhập mã lô in trên túi"); return; }
    const inv = current.invoice;
    const rows = current.items.map((it, i) => ({ it: it, i: i })).filter(x => x.it.lotCode === code);
    if (!rows.length) {
        const near = current.items.find(it => it.lotCode.toLowerCase() === code.toLowerCase());
        if (near) { lotMsg(`Mã <b>${esc(code)}</b> sai chữ hoa / thường: mã lô trên đơn là <b>${esc(near.lotCode)}</b>. Kiểm tra lại mã in trên túi`); return; }
        let lot = null;
        try { lot = await getJson({ action: "lotInfo", code: code }); } catch (e) { lot = null; }
        if (!lot || !lot.found) { lotMsg(`Không tìm thấy mã lô <b>${esc(code)}</b>`); return; }
        const name = itemName(lot.variantName, lot.weightG);
        const same = current.items.some(it => it.variantName === lot.variantName && Number(it.weightG) === Number(lot.weightG));
        lotMsg(same
            ? `Túi lô <b>${esc(code)}</b> cùng loại ${esc(name)} nhưng khác lô: túi này không mua theo đơn ${esc(inv.invoiceNo)}`
            : `Túi lô <b>${esc(code)}</b> (${esc(name)}) không thuộc đơn ${esc(inv.invoiceNo)}`);
        return;
    }
    const free = rows.find(x => qtyOf(x.i) < x.it.returnableQty);
    if (!free) {
        const it = rows[0].it;
        if (it.counterGround) { lotMsg(`Lô <b>${esc(code)}</b> đã xay tại quầy theo yêu cầu khách: không nhận đổi trả`); return; }
        lotMsg(`Lô <b>${esc(code)}</b>: bán ${it.soldQty}, đã trả ${it.returnedQty}, chờ duyệt ${it.pendingQty}, đã nhận ${qtyOf(rows[0].i)} túi. Không còn túi nào để trả`);
        return;
    }
    const input = document.querySelector(`#itemRows input.rt-qty[data-i="${free.i}"]`);
    const id = free.it.allocationId;
    (lotEntries[id] = lotEntries[id] || []).push({ entry: entry, qr: entry === "SCAN" ? raw : null });
    input.value = qtyOf(free.i) + 1;
    rebuildBags();
    updateForm();
    lotMsg(`Đã nhận túi ${bags.length} · ${esc(itemName(free.it.variantName, free.it.weightG))} · lô ${esc(code)} · ${entry === "SCAN" ? "quét QR" : "gõ tay"}`, true);
    const box = document.getElementById("lotCode");
    box.value = "";
}

/* ---------- Quét QR lô bằng camera: đọc được 1 mã thì đóng, mỗi lần quét = 1 túi ---------- */
let qrStream = null, qrTimer = null, qrDetector = null;
const JSQR_URL = "https://cdn.jsdelivr.net/npm/jsqr@1.4.0/dist/jsQR.js";

function loadScriptOnce(src) {
    return new Promise((ok, fail) => {
        if (document.querySelector(`script[src="${src}"]`)) return ok();
        const s = document.createElement("script");
        s.src = src; s.onload = ok; s.onerror = () => fail(new Error("Không tải được thư viện đọc QR"));
        document.head.appendChild(s);
    });
}

async function openQrScan() {
    if (!current) return;
    const box = document.getElementById("qrBox");
    const status = document.getElementById("qrStatus");
    box.style.display = "";
    status.textContent = "Đang mở camera…";
    if (!window.isSecureContext || !navigator.mediaDevices) {
        status.textContent = "Trình duyệt chỉ cho mở camera trên localhost hoặc https. Gõ mã lô in trên túi.";
        return;
    }
    try {
        qrDetector = null;
        if ("BarcodeDetector" in window) {
            const formats = await BarcodeDetector.getSupportedFormats();
            if (formats.includes("qr_code")) qrDetector = new BarcodeDetector({ formats: ["qr_code"] });
        }
        if (!qrDetector && !window.jsQR) await loadScriptOnce(JSQR_URL);
        qrStream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } });
        const video = document.getElementById("qrVideo");
        video.srcObject = qrStream;
        await video.play();
        status.textContent = "Đưa tem QR trên túi vào khung hình";
        qrTimer = setInterval(qrFrame, 250);
    } catch (e) {
        status.textContent = "Không mở được camera: " + e.message + ". Gõ mã lô in trên túi.";
        stopQrScan(false);
    }
}

async function qrFrame() {
    const video = document.getElementById("qrVideo");
    if (!qrStream || video.readyState < 2) return;
    let raw = null;
    try {
        if (qrDetector) {
            const found = await qrDetector.detect(video);
            if (found.length) raw = found[0].rawValue;
        } else if (window.jsQR) {
            const canvas = document.getElementById("qrCanvas");
            canvas.width = video.videoWidth;
            canvas.height = video.videoHeight;
            const ctx = canvas.getContext("2d", { willReadFrequently: true });
            ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
            const r = window.jsQR(ctx.getImageData(0, 0, canvas.width, canvas.height).data, canvas.width, canvas.height);
            if (r) raw = r.data;
        }
    } catch (e) { raw = null; }
    if (!raw) return;
    stopQrScan(true);
    addLotCode(raw, "SCAN");
}

function stopQrScan(hide) {
    clearInterval(qrTimer);
    qrTimer = null;
    if (qrStream) qrStream.getTracks().forEach(t => t.stop());
    qrStream = null;
    if (hide) document.getElementById("qrBox").style.display = "none";
}

/* =====================================================================
   BƯỚC 3: DANH SÁCH TÚI + 10 TIÊU CHÍ
   ===================================================================== */
function qtyOf(i) {
    const input = document.querySelector(`#itemRows input.rt-qty[data-i="${i}"]`);
    if (!input) return 0;
    const it = current.items[i];
    return Math.min(Math.max(Math.floor(Number(input.value) || 0), 0), it.returnableQty);
}

/** Số túi đổi -> dựng lại danh sách túi, giữ kết quả đã kiểm; túi bị bỏ thì xóa ảnh đã upload */
function rebuildBags() {
    const keep = {};
    const before = bags.map(x => x.allocationId + "-" + x.n).join(",");
    bags = [];
    current.items.forEach((it, i) => {
        const q = qtyOf(i);
        const input = document.querySelector(`#itemRows input.rt-qty[data-i="${i}"]`);
        if (input) {                                   // dòng có trả túi: tô nền, nút - khóa ở 0, + khóa ở tối đa
            input.closest("tr").classList.toggle("picked", q > 0);
            const [minus, plus] = input.parentElement.querySelectorAll("button");
            minus.disabled = q <= 0;
            plus.disabled = q >= it.returnableQty || !rejectMode();
        }
        const entries = lotEntries[it.allocationId] = (lotEntries[it.allocationId] || []).slice(0, q);
        for (let n = 1; n <= q; n++) {
            const key = it.allocationId + "-" + n;
            if (!bagState[key]) bagState[key] = { allocationId: it.allocationId, item: it, n: n, ok: {}, note: {}, img: {} };
            const en = entries[n - 1] || null;                     // null = chưa xác minh mã lô (chỉ phiếu từ chối)
            bagState[key].entry = en ? en.entry : null;
            bagState[key].qr = en ? en.qr : null;
            keep[key] = true;
            bags.push(bagState[key]);
        }
    });
    Object.keys(bagState).forEach(key => {
        if (keep[key]) return;
        Object.values(bagState[key].img).forEach(dropImage);
        delete bagState[key];
    });
    if (!bags.some(x => x.allocationId + "-" + x.n === openKey)) openKey = firstOpenKey();
    // Không đổi số túi thì không vẽ lại (rời ô số lượng bằng cú bấm vào nút trong thẻ túi vẫn ăn)
    if (before !== bags.map(x => x.allocationId + "-" + x.n).join(",") || !document.querySelector(".bag-card")) renderBags();
}

function autoOk(bag) { return true; }

function evalOf(bag, c) { return c.mode === "AUTO" ? autoOk(bag) : bag.ok[c.key]; }

/** {done, total, missing, failed} của 1 túi */
function bagProgress(bag) {
    let done = 0, failed = 0, opened = 0, openedOk = 0;
    const acceptOpened = openedAccepted(bag);
    criteria().forEach(c => {
        const v = evalOf(bag, c);
        if (v === false) failed++;
        // dấu hiệu đã mở -> không nhận; riêng xay sẵn khách báo lỗi hàng thì nhận vào hàng lỗi (12/12)
        if (v === false && c.fault === "CUSTOMER") { if (acceptOpened) openedOk++; else opened++; }
        if (c.mode === "AUTO") { done++; return; }
        if (v === undefined) return;
        if ((c.mode === "PHOTO" || (c.mode === "CHECK" && v === false))
            && !(bag.img[c.key] && bag.img[c.key].status === "done")) return;
        if (c.mode === "TEXT" && v === false && !(bag.note[c.key] || "").trim()) return;
        done++;
    });
    // Nghi trộn tạp chất: túi đạt bao bì vẫn vào hàng lỗi
    if (reasonCode() === "ADULTERATION" && !failed) failed = 1;
    return { done: done, total: criteria().length, failed: failed, opened: opened, openedOk: openedOk,
             ground: !bag.item.wholeBean };
}

function reasonCode() { return document.getElementById("fReasonCode").value; }

/** 12/12: xay sẵn đã mở chỉ nhận khi khách báo lỗi hàng (bột đã hở không bán lại được) */
function openedAccepted(bag) {
    return !bag.item.wholeBean && (reasonCode() === "DEFECT" || reasonCode() === "ADULTERATION");
}

/** Trạng thái 1 túi: blocked (đã mở, không nhận) | defect (lỗi sản phẩm) | ok | "" (chưa kiểm xong) */
function bagStatus(p) {
    if (p.opened) return { cls: "blocked", text: p.ground ? "Xay sẵn đã mở · chỉ nhận khi lỗi hàng" : "Không nhận · dấu hiệu đã mở" };
    if (p.done < p.total) return { cls: "", text: "Còn " + (p.total - p.done) + "/" + p.total + " mục" };
    if (p.openedOk) return { cls: "defect", text: "Xay sẵn đã mở · nhận vào hàng lỗi, chờ chủ duyệt" };
    if (reasonCode() === "ADULTERATION") return { cls: "defect", text: "Nghi trộn tạp chất · giữ hàng lỗi, chờ chủ duyệt" };
    if (p.failed) return { cls: "defect", text: isCounter() ? "Túi xì hơi · chờ chủ duyệt" : "Hàng lỗi · " + p.failed + " mục lỗi sản phẩm" };
    return { cls: "ok", text: "Đạt " + p.total + "/" + p.total };
}

const REASON_TEXT = { CHANGE_MIND: "Đổi ý, mua nhầm", EXPIRED: "Hàng hết hạn", DEFECT: "Khách báo lỗi sản phẩm",
                      WRONG_GRIND: "Sai cỡ xay", ADULTERATION: "Nghi trộn tạp chất", OTHER: "Khác" };

/** Gợi ý dưới ô lý do (12/12) */
const REASON_HINT = {
    WRONG_GRIND: "Chỉ túi xay sẵn còn niêm, chỉ đổi sang cỡ xay hợp dụng cụ pha của khách hoặc nguyên hạt. Tính vào lỗi tư vấn, không phải lỗi hàng.",
    ADULTERATION: "Túi giữ ở kho hàng lỗi, phiếu chờ chủ duyệt. Ghi rõ dấu hiệu: vụn lạ, màu lạ, mùi khét, tan nhanh trong nước.",
    DEFECT: "Túi xay sẵn đã mở vẫn nhận nếu khách báo lỗi hàng: mùi lạ, mốc, ẩm. Túi vào kho hàng lỗi."
};

/** Đổi lý do: trạng thái túi xay sẵn đã mở đổi theo, Sai cỡ xay chuyển sang Đổi hàng */
function onReasonChange() {
    if (reasonCode() === "WRONG_GRIND") document.getElementById("fType").value = "EXCHANGE";
    if (current && bags.length) renderBags();
    updateForm();
}

function bagLabel(bag) {
    return "Túi " + (bags.indexOf(bag) + 1);
}

function keyOf(bag) { return bag.allocationId + "-" + bag.n; }

/** Túi mở mặc định: túi đầu tiên chưa kiểm xong (hết thì túi đầu) */
function firstOpenKey() {
    const todo = bags.find(x => { const p = bagProgress(x); return !p.opened && p.done < p.total; });
    return todo ? keyOf(todo) : bags.length ? keyOf(bags[0]) : null;
}

function renderBags() {
    const box = document.getElementById("bagList");
    if (!bags.length) {
        box.innerHTML = '<div class="muted" style="margin-top: 8px">Chọn số túi trả ở bước 2.</div>';
        return;
    }
    box.innerHTML = bags.map((bag, b) => bagHtml(bag, b)).join("");
}

function renderBag(bag) {
    const b = bags.indexOf(bag);
    const el = document.querySelector(`.bag-card[data-bag="${b}"]`);
    if (el) el.outerHTML = bagHtml(bag, b);
}

/** Mở 1 túi, thu gọn túi đang mở */
function openBag(b) {
    const bag = bags[b];
    if (!bag || keyOf(bag) === openKey) return;
    const old = bags.find(x => keyOf(x) === openKey);
    openKey = keyOf(bag);
    if (old) renderBag(old);
    renderBag(bag);
}

/** Bấm thanh tiêu đề / mũi tên: túi đang mở thì thu gọn, đang gọn thì mở */
function toggleBag(b) {
    const bag = bags[b];
    if (!bag) return;
    if (keyOf(bag) === openKey) { openKey = null; renderBag(bag); }
    else openBag(b);
}

// Thanh tiêu đề nhóm: nói luôn hậu quả khi không đạt
const GROUP_NOTE = { CUSTOMER: "Không đạt: từ chối nhận", PRODUCT: "Không đạt: nhận vào kho hàng lỗi" };

function bagHtml(bag, b) {
    const it = bag.item;
    const p = bagProgress(bag);
    const st = bagStatus(p);
    const open = keyOf(bag) === openKey;
    const started = Object.keys(bag.ok).length > 0 || Object.keys(bag.img).length > 0;
    const badge = st.text + (st.cls === "ok" && it.toDispose ? " · về lô chờ xuất hủy" : "");
    let lastGroup = "";
    const rows = !open ? "" : criteria().map(c => {
        const v = evalOf(bag, c);
        let head = "";
        if (c.group !== lastGroup) {
            const g = c.fault === "PRODUCT" ? "g-product" : "g-customer";
            head = `<tr class="grp-row ${g}"><td colspan="3"><b>${esc(c.group)}</b><span>${GROUP_NOTE[c.fault] || ""}</span></td></tr>`;
        }
        lastGroup = c.group;
        let ev, proof;
        if (c.mode === "AUTO") {
            ev = `<span class="auto-chip ${v ? "ok" : "fail"}"><i class="bi ${v ? "bi-check-circle" : "bi-x-circle"}"></i>${v ? "Đạt" : "Không đạt"}</span>`;
            proof = `<span class="sub">Hệ thống tự kiểm</span>`;
        } else {
            ev = `<div class="seg">
                    <button type="button" class="${v === true ? "on-ok" : ""}" data-ev="${b}|${c.key}|1"><i class="bi bi-check-lg"></i>Đạt</button>
                    <button type="button" class="${v === false ? "on-fail" : ""}" data-ev="${b}|${c.key}|0"><i class="bi bi-x-lg"></i>Không đạt</button>
                  </div>`;
            if (c.mode === "PHOTO" || (c.mode === "CHECK" && (v === false || bag.img[c.key]))) {
                const im = bag.img[c.key];
                proof = !im
                    ? `<button type="button" class="shot-sq" data-shoot="${b}|${c.key}" title="Chụp ảnh: ${esc(c.hint)}"><i class="bi bi-camera"></i></button>`
                    : `<span class="shot-sq has-img ${im.status}" title="${im.status === "uploading" ? "Đang tải lên"
                            : im.status === "error" ? "Lỗi tải lên, chụp lại" : "Đã lưu, bấm để xem"}">
                         <img src="${esc(im.url)}" alt="${esc(c.label)}" data-zoom="${esc(im.url)}" />
                         ${im.status === "uploading" ? '<span class="spinner-border spinner-border-sm"></span>' : ""}
                         ${im.status === "error" ? '<i class="bi bi-exclamation-triangle-fill"></i>' : ""}
                       </span>
                       <button type="button" class="btn btn-sm shot-redo" data-shoot="${b}|${c.key}" title="Chụp lại"><i class="bi bi-arrow-repeat"></i></button>`;
            } else if (c.mode === "CHECK") {
                proof = `<span class="sub">Chụp khi không đạt</span>`;
            } else {
                // Tiêu chí không chụp được: chỉ mở ô ghi chú khi bấm Không đạt
                proof = v === false
                    ? `<input type="text" maxlength="200" data-note="${b}|${c.key}" value="${esc(bag.note[c.key] || "")}"
                              placeholder="Ghi điểm khác lạ: ẩm, mốc, mùi lạ..." />`
                    : `<span class="sub">Không cần chụp ảnh</span>`;
            }
        }
        return head + `<tr class="${v === false ? "fail" : ""}">
                  <td class="c-label"><b>${esc(c.label)}</b><div class="sub">${esc(c.hint)}</div></td>
                  <td class="c-eval">${ev}</td>
                  <td class="c-proof">${proof}</td>
                </tr>`;
    }).join("");
    return `<div class="bag-card ${st.cls} ${open ? "open" : "closed"}" data-bag="${b}">
        <div class="bag-head" data-togglebag="${b}" title="${open ? "Thu gọn túi này" : "Mở túi này"}">
          <div class="bag-title"><i class="bi ${open ? "bi-chevron-down" : "bi-chevron-right"} bag-caret"></i>
            <div><span class="bag-name">Túi ${b + 1} · ${esc(itemName(it.variantName, it.weightG))}</span>
               <div class="sub">${esc(it.grindName)} · Lô ${esc(it.lotCode)} · HSD ${dateOnly(it.expiryDate)}
                 · ${bag.entry === "SCAN" ? '<span class="rt-lot-ok"><i class="bi bi-qr-code"></i> Đã quét mã lô</span>'
                    : bag.entry === "TYPED" ? `<span class="rt-lot-typed"><i class="bi bi-keyboard"></i> Gõ tay mã lô${me.canApprove ? "" : " · cần chủ duyệt"}</span>`
                    : '<span class="text-danger"><i class="bi bi-exclamation-triangle"></i> Chưa xác minh mã lô</span>'}</div></div></div>
          <div class="bag-tools">
            <span class="bag-badge">${started ? badge : "Chưa kiểm"}</span>
            ${open ? `<button type="button" class="btn btn-sm" data-allok="${b}"><i class="bi bi-check2-all"></i> Tất cả đạt</button>
            <button type="button" class="btn btn-sm btn-primary" data-shootall="${b}"><i class="bi bi-camera"></i> Chụp lần lượt</button>` : ""}
          </div>
        </div>
        ${open ? `<table class="bag-table"><tbody>${rows}</tbody></table>` : ""}
      </div>`;
}

function setEval(b, key, value) {
    const bag = bags[b];
    bag.ok[key] = value;
    const c = crit(key);
    // Kiểm nhanh tại quầy: Đạt thì bỏ ảnh đã chụp; Không đạt thì mở camera chụp chỗ lỗi
    if (c.mode === "CHECK" && value === true && bag.img[key]) { dropImage(bag.img[key]); delete bag.img[key]; }
    renderBag(bag);
    updateForm();
    if (c.mode === "CHECK" && value === false && !bag.img[key]) openCamera(b, key);
    if (value === false && crit(key).mode === "TEXT") {
        const input = document.querySelector(`#bagList input[data-note="${b}|${key}"]`);
        if (input) input.focus();
    }
}

function allOk(b) {
    const bag = bags[b];
    criteria().forEach(c => {
        if (c.mode === "AUTO") return;
        bag.ok[c.key] = true;
        if (c.mode === "CHECK" && bag.img[c.key]) { dropImage(bag.img[c.key]); delete bag.img[c.key]; }
    });
    renderBag(bag);
    updateForm();
}

/* =====================================================================
   [182] CHỤP ẢNH TIÊU CHÍ: webcam hoặc chọn ảnh, nén JPEG, upload ngay
   Trình duyệt chỉ cho mở webcam trên https hoặc localhost; không mở được thì chọn ảnh từ máy.
   ===================================================================== */
/** Ảnh bắt buộc của 1 túi: tiêu chí PHOTO, và CHECK khi bấm Không đạt */
function photoKeysOf(bag) {
    return criteria().filter(c => c.mode === "PHOTO" || (c.mode === "CHECK" && bag.ok[c.key] === false)).map(c => c.key);
}

function nextMissing(fromBag, fromKey) {
    let started = fromKey === null;
    for (let b = fromBag; b < bags.length; b++) {
        for (const key of photoKeysOf(bags[b])) {
            if (!started) { if (key === fromKey) started = true; continue; }
            if (!bags[b].img[key]) return { bag: b, key: key };
        }
        started = true;
    }
    return null;
}

async function openCamera(b, key) {
    camTarget = { bag: b, key: key };
    openBag(b);
    await startCamera();
}

/** Mở hộp chụp (webcam, không có thì chọn ảnh từ máy) cho camTarget hiện tại */
async function startCamera() {
    const box = document.getElementById("camBox");
    box.style.display = "";
    renderCamTitle();
    if (!camStream) {
        try {
            camStream = await navigator.mediaDevices.getUserMedia({ video: { width: 1280, height: 720 }, audio: false });
            const video = document.getElementById("camVideo");
            video.srcObject = camStream;
            await video.play();
            box.classList.remove("no-cam");
        } catch (e) {
            camStream = null;
            box.classList.add("no-cam");
        }
    }
    document.getElementById(camStream ? "camShot" : "camClose").focus();
}

function renderCamTitle() {
    if (camTarget.proof) {
        const cash = refundState && refundState.method === "CASH";
        document.getElementById("camTitle").textContent = cash ? "Ảnh phiếu chi đã ký" : "Ảnh giao dịch chuyển khoản";
        document.getElementById("camHint").textContent = cash
            ? "Chụp rõ số tiền, chữ ký và họ tên người nhận" : "Chụp rõ số tiền, mã giao dịch, tài khoản nhận";
        document.getElementById("camLeft").textContent = "";
        return;
    }
    const c = crit(camTarget.key);
    const bag = bags[camTarget.bag];
    document.getElementById("camTitle").textContent = bagLabel(bag) + " · " + c.label;
    document.getElementById("camHint").textContent = c.hint + " · Lô " + bag.item.lotCode;
    let left = 0;
    bags.forEach(x => photoKeysOf(x).forEach(k => { if (!x.img[k]) left++; }));
    document.getElementById("camLeft").textContent = left ? "Còn " + left + " ảnh chưa chụp" : "Đã đủ ảnh";
}

function closeCamera() {
    if (camStream) camStream.getTracks().forEach(t => t.stop());
    camStream = null;
    const video = document.getElementById("camVideo");
    if (video) video.srcObject = null;
    const box = document.getElementById("camBox");
    if (box) box.style.display = "none";
    camTarget = null;
}

/** Vẽ nguồn ảnh lên canvas, cạnh dài tối đa 1600px, JPEG 0.82 (~200-400KB) */
function toJpeg(source, w, h) {
    const scale = Math.min(1, 1600 / Math.max(w, h));
    const canvas = document.getElementById("camCanvas");
    canvas.width = Math.round(w * scale);
    canvas.height = Math.round(h * scale);
    canvas.getContext("2d").drawImage(source, 0, 0, canvas.width, canvas.height);
    return new Promise(resolve => canvas.toBlob(resolve, "image/jpeg", 0.82));
}

let shooting = false;      // chống bấm chụp 2 lần vào cùng 1 ô khi ảnh đang nén

async function shoot() {
    if (!camTarget || !camStream || shooting) return;
    shooting = true;
    try {
        const video = document.getElementById("camVideo");
        const blob = await toJpeg(video, video.videoWidth, video.videoHeight);
        afterShot(blob);
    } finally {
        shooting = false;
    }
}

async function pickFile(file) {
    if (!file || !camTarget) return;
    const img = new Image();
    img.src = URL.createObjectURL(file);
    try { await img.decode(); } catch (e) { msg("submitMsg", "File không phải ảnh"); return; }
    const blob = await toJpeg(img, img.naturalWidth, img.naturalHeight);
    URL.revokeObjectURL(img.src);
    afterShot(blob);
}

/** Lưu ảnh vào ô tiêu chí, upload nền; chuyển sang ô còn thiếu tiếp theo */
function afterShot(blob) {
    if (camTarget.proof) { closeCamera(); uploadProof(blob); return; }
    const { bag: b, key } = camTarget;
    uploadImage(bags[b], key, blob);
    const next = nextMissing(b, key);
    if (next) {
        camTarget = next;
        openBag(next.bag);
        renderCamTitle();
    } else {
        closeCamera();
    }
}

async function uploadImage(bag, key, blob) {
    const old = bag.img[key];
    const im = { url: URL.createObjectURL(blob), status: "uploading", token: null, blob: blob };
    bag.img[key] = im;
    renderBag(bag);
    updateForm();
    const form = new FormData();
    form.append("action", "uploadImage");
    form.append("image", blob, key + ".jpg");
    try {
        const res = await postForm(form, true);
        im.token = res.token;
        im.status = "done";
    } catch (e) {
        im.status = "error";
        msg("submitMsg", "Ảnh " + crit(key).label + ": " + e.message);
    }
    if (old) dropImage(old);
    if (bag.img[key] !== im || !bags.includes(bag)) dropImage(im);   // bị chụp đè / bỏ túi trong lúc upload
    if (bags.includes(bag)) renderBag(bag);
    updateForm();
}

/** Bỏ ảnh: xóa bản upload trên server (nếu có) */
function dropImage(im) {
    if (!im) return;
    if (im.url && im.url.startsWith("blob:")) URL.revokeObjectURL(im.url);
    if (!im.token) return;
    const form = new FormData();
    form.append("action", "deleteImage");
    form.append("token", im.token);
    postForm(form, true).catch(() => {});
    im.token = null;
}

/* =====================================================================
   FORM: hiện / ẩn theo kênh, loại; tổng kết
   ===================================================================== */
function updateForm(e) {
    if (!current) return;
    // Chỉ sửa lại ô số lượng khi rời ô (change); lúc đang gõ (input) không ghi đè
    if (e && e.target && e.target.classList && e.target.classList.contains("rt-qty")) {
        if (e.type === "change") {
            const it = current.items[Number(e.target.dataset.i)];
            e.target.value = Math.min(Math.max(Math.floor(Number(e.target.value) || 0), 0), it.returnableQty);
        }
        rebuildBags();
    }
    const inv = current.invoice;
    const channel = document.getElementById("fChannel").value;
    const type = document.getElementById("fType").value;
    const afterLeave = channel === "AFTER_LEAVE";
    const canAct = inv.orderStatus === "COMPLETED" && (afterLeave ? inv.afterLeaveAllowed && me.canRequest
        : inv.counterAllowed && me.canCounter);

    const exchange = type === "EXCHANGE";
    // Đổi hàng: tiền hàng trả cấn trừ khi phiếu được duyệt ngay (tại quầy, hoặc chủ tự làm)
    const creditNow = !afterLeave || me.canApprove;
    document.getElementById("typeHint").textContent = !exchange ? ""
        : creditNow ? "Lập phiếu và đơn đổi, mở màn bán hàng chọn hàng mới. Tiền hàng trả cấn trừ vào đơn đổi."
        : "Phiếu chờ chủ duyệt: khách trả đủ đơn đổi, chủ duyệt xong hoàn tiền hàng trả riêng.";
    // Đổi hàng không hỏi cách nhận tiền: phần dư hoàn tiền mặt nếu khách có mặt lúc xác nhận đơn đổi, chuyển khoản nếu đã về
    // (hiện / ẩn ô "Khách nhận tiền" đặt sau khi biết phiếu nhanh có phải chờ duyệt không, xem askRefundPref)
    document.getElementById("btnReject").style.display = me.canRequest && inv.orderStatus === "COMPLETED" ? "" : "none";
    const faultReason = reasonCode() === "DEFECT" || reasonCode() === "ADULTERATION";   // 12/12 tiêu chí theo lý do
    document.getElementById("step3Hint").textContent = faultReason
        ? "Khách báo lỗi hàng: chụp mã lô và chỗ lỗi, cân khi khách báo thiếu. Xay sẵn đã mở vẫn nhận vào hàng lỗi."
        : afterLeave
        ? "Mỗi tiêu chí có ô camera chụp 1 ảnh riêng. Hàng hết hạn mà túi còn nguyên vẫn nhận."
        : "Kiểm nhanh tại quầy: chụp 1 ảnh mã lô in trên túi cùng tem QR. Các mục còn lại chỉ chụp khi không đạt. "
          + "Túi xì hơi không hoàn ngay: phiếu chờ chủ duyệt.";

    const s = stepState();
    const left = s.bags - s.checked - s.blocked;
    const moneyLabel = exchange ? (creditNow ? "Cấn trừ vào đơn đổi tối đa" : "Tiền hàng trả")
        : afterLeave ? "Tiền hoàn dự kiến" : "Tiền mặt trả lại khách";
    const typedWait = s.typed > 0 && !me.canApprove;            // nhân viên gõ tay mã lô -> chờ chủ duyệt
    const counterWait = !afterLeave && (s.defective > 0 || typedWait);   // tại quầy: túi xì hơi / gõ tay -> chờ chủ duyệt
    document.getElementById("manualReasonBox").hidden = s.typed === 0;
    const manualOk = s.typed === 0 || !!document.getElementById("fManualReason").value.trim();
    // Hỏi cách khách nhận tiền: phiếu có duyệt (trả hàng), hoặc phiếu nhanh phải chờ chủ duyệt (khách có thể không chờ được)
    const askPref = !exchange && (afterLeave || counterWait);
    document.getElementById("refundPrefField").style.display = askPref ? "" : "none";
    const moneyState = counterWait ? "Chờ chủ duyệt, " + (s.defective ? "có túi lỗi" : "có túi gõ tay mã lô")
        : exchange ? (creditNow ? "Cấn trừ ngay" : "Chờ chủ duyệt")
        : !afterLeave ? "Hoàn ngay tại quầy" : me.canApprove ? "Chủ duyệt luôn" : "Chờ chủ duyệt";
    document.getElementById("rtSummary").innerHTML = `
        <div class="kpi kpi-ok"><small>Hoàn về kho bán</small><b>${s.resalable} túi</b>
             ${s.toDispose ? `<small>${s.toDispose} túi về lô chờ xuất hủy</small>` : ""}</div>
        ${afterLeave || s.defective ? `<div class="kpi kpi-defect"><small>${afterLeave ? "Chuyển kho hàng lỗi" : "Túi lỗi, chờ chủ"}</small><b>${s.defective} túi</b></div>` : ""}
        ${s.blocked ? `<div class="kpi kpi-blocked"><small>Không nhận, đã mở</small><b>${s.blocked} túi</b></div>` : ""}
        ${(left > 0 || s.bags === 0
            ? `<div class="kpi kpi-wait"><small>Chưa kiểm xong</small><b>${left} túi</b></div>`
            : `<div class="kpi kpi-ok"><small>Kiểm bao bì</small><b><i class="bi bi-check-circle"></i> Đã kiểm đủ</b></div>`)}
        <div class="kpi kpi-money"><small>${moneyLabel}</small>
             <b>${money(Math.min(s.total, Number(inv.paidAmount)))}</b>
             <span class="kpi-state">${moneyState}</span></div>`;

    const submit = document.getElementById("btnSubmit");
    submit.innerHTML = exchange ? '<i class="bi bi-arrow-left-right"></i> Lập đơn đổi'
        : afterLeave ? (me.canApprove ? "Duyệt luôn và hoàn hàng về kho" : "Gửi yêu cầu cho chủ duyệt")
        : counterWait ? "Gửi chủ duyệt" : "Xác nhận hoàn tại quầy";
    submit.disabled = !canAct || s.bags === 0 || s.blocked > 0 || s.checked < s.bags || s.uploading > 0 || s.unverified > 0 || !manualOk;
    submit.title = s.unverified ? "Còn túi chưa quét / nhập mã lô ở bước 2"
        : s.blocked ? "Có túi đã mở: không nhận đổi / trả, bỏ túi đó hoặc ghi nhận từ chối"
        : s.uploading ? "Đang tải ảnh lên" : s.checked < s.bags ? "Kiểm xong tất cả túi ở bước 3" : "";
    document.getElementById("blockedNote").hidden = !s.blocked;
    document.getElementById("groundOpenNote").hidden = !s.groundOpened;
    // 12/12 Sai cỡ xay: chỉ đổi, chỉ túi xay sẵn
    const code = reasonCode();
    const reasonErr = code === "WRONG_GRIND" && !exchange ? "Sai cỡ xay: chỉ đổi hàng, chọn loại Đổi hàng"
        : code === "WRONG_GRIND" && s.wholeBean ? "Sai cỡ xay: bỏ túi nguyên hạt khỏi phiếu"
        : code === "ADULTERATION" && !document.getElementById("fReason").value.trim() ? "Nghi trộn tạp chất: ghi rõ dấu hiệu khách thấy"
        : code === "DEFECT" && !document.getElementById("fReason").value.trim() ? "Lỗi sản phẩm: ghi khách mô tả lỗi"
        : "";
    const hint = document.getElementById("reasonHint");
    hint.textContent = reasonErr || REASON_HINT[code] || "";
    hint.classList.toggle("text-danger", !!reasonErr);
    if (reasonErr) submit.disabled = true;

    // Dòng nhắc cạnh nút: còn thiếu bước nào
    const need = [];
    if (canAct) {
        if (s.bags === 0) need.push("Quét / nhập mã lô từng túi ở bước 2");
        if (s.unverified) need.push(s.unverified + " túi chưa quét / nhập mã lô");
        if (!manualOk) need.push("Ghi vì sao không quét được QR");
        if (left > 0) need.push("Còn " + left + " túi chưa kiểm xong");
        if (s.blocked) need.push("Bỏ túi đã mở ở bước 2");
        if (s.uploading) need.push("Đang tải " + s.uploading + " ảnh");
        if (askRefundPref() && !document.getElementById("fRefundPref").value) need.push("Chưa chọn cách khách nhận tiền");
        if (!document.getElementById("fReasonCode").value) need.push("Chưa chọn lý do đổi trả ở bước 1");
        if (reasonErr) need.push(reasonErr);
    }
    const needEl = document.getElementById("submitNeed");
    needEl.innerHTML = need.length ? '<i class="bi bi-exclamation-circle"></i>' + esc(need.join(" · ")) : "";
    needEl.hidden = need.length === 0;
    if (typeof voucherReturnPreview === "function") voucherReturnPreview();   // voucher đơn gốc
    renderSteps();
}

/* =====================================================================
   THANH 4 BƯỚC: 1 Tra đơn · 2 Chọn túi trả · 3 Kiểm bao bì · 4 Xác nhận
   ===================================================================== */
function stepState() {
    const s = { step: 1, bags: bags.length, total: 0, checked: 0, resalable: 0, defective: 0, blocked: 0, toDispose: 0,
                uploading: 0, photos: 0, unverified: 0, typed: 0, wholeBean: 0, groundOpened: 0 };
    if (!current) return s;
    const counter = isCounter();
    bags.forEach(bag => {
        s.total += Number(bag.item.unitPrice);
        if (!bag.entry) s.unverified++;
        if (bag.entry === "TYPED") s.typed++;
        const p = bagProgress(bag);
        if (bag.item.wholeBean) s.wholeBean++;
        if (p.opened && p.ground) s.groundOpened++;
        if (p.opened) s.blocked++;
        else if (p.done === p.total) {
            s.checked++;
            if (p.failed) s.defective++;
            else { s.resalable++; if (bag.item.toDispose) s.toDispose++; }
        }
        Object.values(bag.img).forEach(im => {
            if (im.status === "uploading") s.uploading++;
            if (im.status === "done") s.photos++;
        });
    });
    s.step = s.bags === 0 ? 2 : (s.checked < s.bags || s.blocked) ? 3 : 4;
    s.counter = counter;
    return s;
}

function renderSteps() {
    const s = stepState();
    const afterLeave = current && document.getElementById("fChannel").value === "AFTER_LEAVE";
    document.getElementById("st1").textContent = current ? current.invoice.invoiceNo : unlock.unlocked ? unlock.customer.displayName : "SĐT khách, mã OTP";
    document.getElementById("st2").textContent = s.bags ? s.bags + " túi · " + money(s.total) : "Chưa chọn";
    document.getElementById("st3").textContent = s.bags ? s.checked + "/" + s.bags + " túi · " + s.photos + " ảnh"
        : (s.counter ? "Kiểm nhanh " : "") + criteria().length + " tiêu chí mỗi túi";
    document.getElementById("st4").textContent = afterLeave && me.canApprove ? "Chủ duyệt luôn, rồi hoàn tiền"
        : afterLeave ? "Gửi chủ duyệt" : "Hoàn / đổi ngay tại quầy";
    document.querySelectorAll("#rtSteps li").forEach(li => {
        const n = Number(li.dataset.step);
        const skip = false;
        li.classList.toggle("active", n === s.step);
        li.classList.toggle("done", n < s.step && !skip);
        li.classList.toggle("skip", skip);
        li.classList.toggle("disabled", n > 1 && !current);
    });
}

function goStep(n) {
    if (n > 1 && !current) return;
    const target = document.getElementById("rtStep" + n);
    target.scrollIntoView({ behavior: "smooth", block: "start" });
    if (n === 1 && !unlock.unlocked) document.getElementById("custPhone").focus({ preventScroll: true });
    if (n === 2) document.getElementById("lotCode").focus({ preventScroll: true });

}

/** Thanh bước dính trên đầu: thêm viền đáy + bóng khi đã cuộn qua */
function watchSticky() {
    const bar = document.getElementById("rtSteps");
    const sentinel = document.getElementById("rtStepsSentinel");
    const onScroll = () => {
        const top = parseFloat(getComputedStyle(bar).top) || 0;
        bar.classList.toggle("stuck", sentinel.getBoundingClientRect().top < top);
    };
    window.addEventListener("scroll", onScroll, { passive: true });
    onScroll();
}

function resetForm() {
    closeCamera();
    Object.values(bagState).forEach(bag => Object.values(bag.img).forEach(dropImage));
    bagState = {};
    bags = [];
    lotEntries = {};
    openKey = null;
    clearInterval(channelTimer);
    channelTimer = null;
    stopQrScan(true);
    ["fReason", "fRejectReason", "fReasonCode", "fRefundPref", "fManualReason"].forEach(id => { document.getElementById(id).value = ""; });
    document.getElementById("phoneWarn").innerHTML = "";
    document.getElementById("fType").value = "RETURN";
    document.getElementById("rejectBox").style.display = "none";
    msg("submitMsg", "");
}

/* =====================================================================
   [169] [181] [183] GỬI PHIẾU
   bags: mỗi túi 1 dòng "a=<allocationId>&<tiêu chí>=1|0&<tiêu chí>_note=..&<tiêu chí>_img=<token>"
   ===================================================================== */
function buildForm(action, reason) {
    const form = new FormData();
    const channel = document.getElementById("fChannel").value;
    form.append("action", action);
    form.append("invoiceId", current.invoice.salesInvoiceId);
    form.append("channel", channel);
    form.append("requestType", document.getElementById("fType").value);
    form.append("reason", reason);
    form.append("reasonCode", action === "reject" ? "" : document.getElementById("fReasonCode").value);
    form.append("bags", bags.map(bag => {
        const q = new URLSearchParams({ a: bag.allocationId });
        if (bag.entry) {                           // mã lô đã xác minh từ túi; quét thì gửi nguyên QR để server kiểm chữ ký
            q.append("lot", bag.item.lotCode);
            q.append("entry", bag.entry);
            if (bag.qr) q.append("qr", bag.qr);
        }
        criteria().forEach(c => {
            if (c.mode === "AUTO") return;
            if (bag.ok[c.key] !== undefined) q.append(c.key, bag.ok[c.key] ? "1" : "0");
            if (c.mode === "TEXT" && bag.ok[c.key] === false && bag.note[c.key]) q.append(c.key + "_note", bag.note[c.key].trim());
            const im = bag.img[c.key];
            if (im && im.status === "done") q.append(c.key + "_img", im.token);
        });
        return q.toString();
    }).join("\n"));
    if (askRefundPref()) form.append("refundPref", document.getElementById("fRefundPref").value);
    form.append("manualReason", document.getElementById("fManualReason").value.trim());
    return form;
}

async function submit(action) {
    msg("submitMsg", "");
    // Voucher đơn gốc (R2): phiếu làm khách mất ưu đãi -> hỏi lại trước khi lưu
    if (action === "create" && typeof voucherConfirmBeforeSubmit === "function" && !(await voucherConfirmBeforeSubmit())) return;
    const channel = document.getElementById("fChannel").value;
    const s = stepState();
    let reason;
    if (action === "reject") {
        reason = document.getElementById("fRejectReason").value.trim();
        if (!reason) { msg("submitMsg", "Ghi cửa hàng từ chối vì sao"); document.getElementById("fRejectReason").focus(); return; }
        if (s.photos === 0) { msg("submitMsg", "Chụp ít nhất 1 ảnh bằng chứng ở bước 3"); goStep(3); return; }
    } else {
        if (askRefundPref() && !document.getElementById("fRefundPref").value) {
            msg("submitMsg", "Chọn cách khách nhận tiền");
            document.getElementById("fRefundPref").focus();
            return;
        }
        const code = document.getElementById("fReasonCode").value;
        if (!code) { msg("submitMsg", "Chọn lý do đổi trả ở bước 1"); goStep(1); document.getElementById("fReasonCode").focus(); return; }
        const note = document.getElementById("fReason").value.trim();
        if (code === "OTHER" && !note) { msg("submitMsg", "Lý do khác: ghi khách mô tả"); document.getElementById("fReason").focus(); return; }
        if (code === "DEFECT" && !note) { msg("submitMsg", "Lỗi sản phẩm: ghi khách mô tả lỗi"); document.getElementById("fReason").focus(); return; }
        if (code === "ADULTERATION" && !note) { msg("submitMsg", "Nghi trộn tạp chất: ghi rõ dấu hiệu khách thấy"); document.getElementById("fReason").focus(); return; }
        reason = REASON_TEXT[code] + (note ? ": " + note : "");
    }
    if (s.uploading) { msg("submitMsg", "Đợi tải xong " + s.uploading + " ảnh"); return; }
    if (action !== "reject" && s.unverified) { msg("submitMsg", "Còn " + s.unverified + " túi chưa quét / nhập mã lô"); goStep(2); return; }

    const refund = money(Math.min(s.total, Number(current.invoice.paidAmount)));
    const exchange = document.getElementById("fType").value === "EXCHANGE";
    const question = action === "reject"
        ? "Ghi nhận từ chối đổi / trả cho đơn này? Đơn sẽ bị gắn cờ cảnh báo."
        : exchange
            ? "Lập phiếu đổi " + s.bags + " túi và mở đơn đổi ở màn bán hàng?"
              + (channel === "COUNTER" || me.canApprove ? " Hàng trả nhập lại kho ngay, tiền hàng trả cấn trừ vào đơn đổi."
                 : " Phiếu chờ chủ duyệt, khách trả đủ đơn đổi.")
        : channel === "COUNTER" && (s.defective || (s.typed && !me.canApprove))
            ? (s.defective ? "Có " + s.defective + " túi xì hơi" : "Có " + s.typed + " túi gõ tay mã lô")
              + ": không hoàn ngay, phiếu gửi chủ duyệt. Khách chờ tại quầy, duyệt xong mới hoàn tiền. Gửi?"
        : channel === "COUNTER"
            ? "Hoàn " + s.bags + " túi tại quầy và trả khách " + refund + " tiền mặt?"
              + (s.defective ? " " + s.defective + " túi lỗi sẽ được giữ riêng." : "")
            : me.canApprove
                ? "Duyệt luôn phiếu và hoàn " + s.bags + " túi về kho?"
                : "Gửi yêu cầu cho chủ cửa hàng duyệt?";
    if (!(await cmsConfirm(question, { okText: action === "reject" ? "Từ chối" : "Xác nhận", danger: action === "reject" }))) return;

    const buttons = ["btnSubmit", "btnReject", "btnRejectOk"].map(id => document.getElementById(id));
    buttons.forEach(b => { b.disabled = true; });
    try {
        const res = await postForm(buildForm(action, reason));
        // Ảnh đã gắn phiếu: không xóa khi dọn form
        Object.values(bagState).forEach(bag => Object.values(bag.img).forEach(im => { im.token = null; }));
        cmsToast(res.message, "ok");
        if (res.newInvoiceId) {                       // đổi hàng: sang màn bán hàng chọn hàng cho đơn đổi
            location.href = "pos.html?open=" + res.newInvoiceId;
            return;
        }
        await findInvoice({ id: current.invoice.salesInvoiceId });
        loadCounts();
        if (res.cashNow) openRefundForReturn(res.id, "CASH");   // khách đang ở quầy: in phiếu chi, hoàn tiền mặt ngay
        else if (res.autoApproved) openDetail(res.id);          // chủ tự duyệt -> mở phiếu để hoàn tiền
    } catch (e) {
        if (e.data && e.data.channel) {            // vừa hết 10 phút: server trả kênh đúng, chuyển rồi kiểm tiếp
            switchChannel(e.data.channel, e.message);
            return;
        }
        msg("submitMsg", e.message);
        updateForm();
    } finally {
        buttons.forEach(b => { if (b.id !== "btnSubmit") b.disabled = false; });
    }
}

/* =====================================================================
   [185] DANH SÁCH PHIẾU
   Server lọc kênh + từ khóa; tab trạng thái và loại lọc ngay trên máy (đếm số phiếu mỗi tab).
   Không có cột thao tác: bấm dòng để mở chi tiết.
   ===================================================================== */
let listRows = [];
let listStatus = "";
// Phân trang danh sách phiếu: số phiếu / trang tự tính theo phần cửa sổ còn lại dưới đầu bảng.
// Chỉ tính lại lúc có dòng lần đầu và khi đổi cỡ cửa sổ, bấm trang thì giữ nguyên.
let listPage = 1;
let listPageSize = 10;
let listRowH = 0;

/** Khoảng đệm dưới thanh trang tới đáy trang: lề / viền / đệm dưới của thanh trang và các khung bọc ngoài */
function spaceBelow(el) {
    let sum = 0;
    for (let n = el; n && n !== document.documentElement; n = n.parentElement) {
        const cs = getComputedStyle(n);
        sum += parseFloat(cs.marginBottom) || 0;
        if (n !== el) sum += (parseFloat(cs.paddingBottom) || 0) + (parseFloat(cs.borderBottomWidth) || 0);
    }
    return sum;
}

function fitListSize() {
    const body = document.getElementById("listRows");
    if (!body.offsetParent) return listPageSize;             // tab đang ẩn: giữ nguyên
    const rows = body.querySelectorAll("tr[data-open]");
    if (rows.length) listRowH = Math.max(...Array.from(rows, r => r.getBoundingClientRect().height));
    if (!listRowH) return listPageSize;
    const pager = document.getElementById("lPager");
    const top = body.getBoundingClientRect().top + window.scrollY;
    const pagerH = pager ? pager.getBoundingClientRect().bottom - body.getBoundingClientRect().bottom + spaceBelow(pager) : 64;
    const avail = window.innerHeight - top - pagerH;
    return Math.min(50, Math.max(5, Math.floor(avail / listRowH)));
}

/** Tính lại số phiếu / trang, giữ phiếu đầu trang đang xem */
function refitList() {
    const size = fitListSize();
    if (size === listPageSize) return;
    const first = (listPage - 1) * listPageSize;
    listPageSize = size;
    listPage = Math.floor(first / listPageSize) + 1;
    renderList();
}

/** Chủ: đổi / trả tại quầy 7 ngày theo nhân viên lập phiếu. Tiền hoàn cao hơn hẳn mức chung thì tô vàng */
async function loadCounterStats() {
    const box = document.getElementById("counterStats");
    if (!me.canApprove) { box.hidden = true; return; }
    let rows;
    try { rows = await getJson({ action: "counterStats" }); } catch (e) { box.hidden = true; return; }
    box.hidden = false;
    if (!rows.length) {
        box.innerHTML = '<div class="section-title">Đổi / trả tại quầy 7 ngày</div><div class="sub">Chưa có phiếu tại quầy.</div>';
        return;
    }
    const avg = rows.reduce((n, r) => n + Number(r.refunded), 0) / rows.length;
    const high = r => rows.length > 1 && Number(r.refunded) > 0 && Number(r.refunded) >= avg * 2;
    box.innerHTML = `<div class="section-title">Đổi / trả tại quầy 7 ngày</div>
        <table class="table rt-stats">
          <thead><tr><th>Nhân viên lập phiếu</th><th class="num">Phiếu nhận hàng</th><th class="num">Túi</th>
                     <th class="num">Túi xì hơi</th><th class="num">Phiếu từ chối</th><th class="num">Đã hoàn</th></tr></thead>
          <tbody>${rows.map(r => `<tr class="${high(r) ? "rt-stat-high" : ""}">
              <td>${esc(r.staffName)}${high(r) ? ' <span class="b-warn">Cao bất thường</span>' : ""}</td>
              <td class="num">${r.slips}</td><td class="num">${r.bags}</td><td class="num">${r.defective}</td>
              <td class="num">${r.rejected}</td><td class="num">${money(r.refunded)}</td></tr>`).join("")}</tbody>
        </table>`;
}

async function loadList() {
    loadCounterStats();
    try {
        listRows = await getJson({
            action: "list",
            channel: document.getElementById("lChannel").value,
            keyword: document.getElementById("lKeyword").value.trim()
        });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    renderList();
}

function statusBadge(status) {
    const icon = { PENDING: "bi-hourglass-split", APPROVED: "bi-check-circle", REJECTED: "bi-x-circle" }[status];
    return `<span class="rt-badge rt-badge-${status}"><i class="bi ${icon}"></i>${STATUS_TEXT[status]}</span>`;
}

function renderList() {
    const type = document.getElementById("lType").value;
    const byType = listRows.filter(r => !type || r.requestType === type);
    const counts = { ALL: byType.length, PENDING: 0, APPROVED: 0, REJECTED: 0 };
    byType.forEach(r => { counts[r.status]++; });
    document.querySelectorAll("#lQuick [data-count]").forEach(el => { el.textContent = counts[el.dataset.count]; });
    document.querySelectorAll("#lQuick button").forEach(b => b.classList.toggle("active", b.dataset.status === listStatus));
    const all = byType.filter(r => !listStatus || r.status === listStatus);
    const pages = Math.max(1, Math.ceil(all.length / listPageSize));
    listPage = Math.min(Math.max(listPage, 1), pages);
    const rows = all.slice((listPage - 1) * listPageSize, listPage * listPageSize);
    document.getElementById("lPageInfo").textContent = "Trang " + listPage + " / " + pages;
    document.getElementById("lPrev").disabled = listPage <= 1;
    document.getElementById("lNext").disabled = listPage >= pages;

    document.getElementById("listRows").innerHTML = rows.length === 0
        ? '<tr><td colspan="8" class="muted rt-empty">Không có phiếu.</td></tr>'
        : rows.map(r => {
            const bags = r.resalableQty + r.defectiveQty;
            const exchange = r.requestType === "EXCHANGE";
            return `
        <tr class="rt-clickable" data-open="${r.salesReturnId}">
          <td><b>${esc(r.returnNo)}</b><div class="sub">${dt(r.createdAt)} · ${esc(r.createdByName)}</div></td>
          <td>${esc(r.invoiceNo)}</td>
          <td>${TYPE_TEXT[r.requestType]}
              <div class="sub">${CHANNEL_TEXT[r.channel]}${exchange && r.newInvoiceNo
                  ? " · Đơn đổi " + esc(r.newInvoiceNo) + (r.newInvoiceStatus === "DRAFT" ? ", đang lập" : r.newInvoiceStatus === "CANCELLED" ? ", đã hủy" : "") : ""}</div></td>
          <td>${esc(r.customerName || "")}<div class="sub">${esc(r.customerPhone || "")}</div></td>
          <td class="num">${bags ? bags : `<span class="sub">--</span>`}
              ${r.defectiveQty ? `<div class="sub text-danger">${r.defectiveQty} lỗi</div>` : ""}</td>
          <td class="num">${money(r.returnValue)}</td>
          <td>${moneyState(r)}</td>
          <td>${statusBadge(r.status)}
              ${r.defectHoldLines > 0 ? '<div class="sub">Hàng lỗi chờ xử lý</div>' : ""}</td>
        </tr>`;
        }).join("");
    if (!listRowH && rows.length) refitList();               // lần đầu thấy dòng: đo rồi vẽ lại cho vừa
}

/** Cột Tiền của danh sách: đã hoàn bao nhiêu, bằng gì, còn chờ hoàn, cấn trừ, khách bù; thiếu chứng từ thì báo */
function moneyState(r) {
    const value = Number(r.returnValue || 0), refunded = Number(r.refundedAmount || 0), credit = Number(r.creditAmount || 0);
    const exchange = r.requestType === "EXCHANGE";
    const out = [];
    if (refunded > 0) out.push(`<span class="b-ok">Đã hoàn ${money(refunded)}</span><div class="sub">${esc(r.refundMethods || "")}</div>`);
    if (credit > 0) out.push(`<span class="b-info">Cấn trừ ${money(credit)}</span>`);
    if (exchange && r.newInvoiceStatus === "COMPLETED" && Number(r.newInvoiceTotal) > value) {
        out.push(`<span class="b-neutral">Khách bù ${money(Number(r.newInvoiceTotal) - value)}</span>`);
    }
    if (r.status === "APPROVED") {
        const left = value - refunded - credit;
        if (exchange && r.newInvoiceStatus === "DRAFT") out.push('<span class="b-warn">Chờ cấn trừ</span>');
        else if (left > 0 && !(exchange && Number(r.newInvoiceTotal) >= value && r.newInvoiceStatus === "COMPLETED")) {
            out.push(`<span class="b-warn">Chờ hoàn ${money(left)}</span>`);
        }
    }
    if (r.refundsWithoutProof > 0) out.push('<div class="sub text-danger"><i class="bi bi-exclamation-triangle"></i> Thiếu chứng từ</div>');
    if (!out.length) return r.status === "PENDING" ? '<span class="sub">Chờ duyệt</span>'
        : r.status === "REJECTED" ? '<span class="sub">Không hoàn</span>' : '<span class="sub">--</span>';
    return out.join("");
}

/* =====================================================================
   [184] [186] [187] CHI TIẾT PHIẾU
   Thông tin chung · Tiền · Hàng trả · Kiểm bao bì từng túi (tiêu chí + ảnh, bấm ảnh để xem lớn) · Dòng tiền
   ===================================================================== */
let detailImages = [];      // ảnh theo thứ tự hiện trong hộp chi tiết, dùng cho lightbox

function kvRow(label, value) {
    return value === "" || value === null || value === undefined ? ""
        : `<div class="rt-kv"><span>${label}</span><span>${value}</span></div>`;
}

function imgThumb(img, caption) {
    const i = detailImages.length;
    detailImages.push({ url: img.imageUrl, caption: caption });
    return `<figure class="rt-shot"><img src="${esc(img.imageUrl)}" alt="${esc(caption)}" data-lb="${i}" loading="lazy" />
              <i class="bi bi-zoom-in rt-zoom"></i>
              <figcaption>${esc(caption)}</figcaption></figure>`;
}

/** Kết quả kiểm từng túi của 1 dòng hàng (checklist JSON trên dòng) + ảnh theo túi, tiêu chí */
function bagsHtml(line, crits, imgs, lineNo) {
    let bags = [];
    try { bags = line.checklist ? JSON.parse(line.checklist) : []; } catch (e) { bags = []; }
    if (!bags.length) return "";
    return bags.map(b => {
        const failed = crits.filter(c => b.criteria[c.key] && b.criteria[c.key].ok === false);
        const opened = failed.some(c => c.fault === "CUSTOMER");
        const chips = crits.map(c => {
            const r = b.criteria[c.key];
            if (!r) return "";
            const im = imgs.find(x => x.returnLineId === line.returnLineId && x.bagNo === b.bag && x.criterionKey === c.key);
            const proof = im ? imgThumb(im, "Túi " + b.bag + " · " + c.label + " · Lô " + line.lotCode)
                : `<div class="rt-noshot"><i class="bi ${r.ok ? "bi-check-circle" : "bi-x-circle"}"></i>
                     <span>${r.ok ? "Không yêu cầu ảnh · Đạt" : esc(r.note || "Không đạt")}</span></div>`;
            return `<li class="${r.ok ? "ok" : "fail"} ${c.fault === "PRODUCT" ? "g-product" : "g-customer"}">
                      <span class="lbl">${esc(c.label)}${r.note && im ? `<small>${esc(r.note)}</small>` : ""}</span>
                      ${proof}
                    </li>`;
        }).join("");
        return `<div class="rt-bag ${failed.length ? "defect" : "ok"}">
                  <div class="rt-bag-head"><b>Dòng ${lineNo} · Túi ${b.bag}</b> · ${esc(itemName(line.variantName, line.weightG))} · Lô ${esc(line.lotCode)}
                    ${b.lot ? `<span class="sub"> · ${b.entry === "SCAN" ? "quét QR" : "gõ tay"} mã lô</span>` : ""}
                    <span class="bag-badge">${opened ? "Dấu hiệu đã mở" : failed.length ? "Lỗi sản phẩm · " + failed.length + " mục" : "Đạt " + crits.length + "/" + crits.length}</span></div>
                  <ul class="rt-crit">${chips}</ul>
                </div>`;
    }).join("");
}

async function openDetail(id) {
    let d;
    try {
        d = await getJson({ action: "detail", id: id });
    } catch (e) {
        cmsToast(e.message, "error");
        return;
    }
    const h = d.header;
    lastDetail = d;
    const crits = d.criteria || [];
    const exchange = h.requestType === "EXCHANGE";
    const checklist = h.checklist ? JSON.parse(h.checklist) : null;
    const legacy = checklist && checklist.tearNotch !== undefined;     // phiếu cũ: 4 mục kiểm cho cả phiếu
    detailImages = [];

    document.getElementById("dNo").textContent = "Phiếu " + h.returnNo;
    document.getElementById("dBadges").innerHTML = statusBadge(h.status)
        + `<span class="rt-chip">${TYPE_TEXT[h.requestType]}</span><span class="rt-chip">${CHANNEL_TEXT[h.channel]}</span>`;

    // ---- Thông tin chung ----
    const newInv = h.newInvoiceNo
        ? (h.newInvoiceStatus === "DRAFT"
            ? `<a class="link" href="pos.html?open=${h.newInvoiceId}">${esc(h.newInvoiceNo)}</a> · Đang lập`
            : `<a class="link" href="hoa-don.html?id=${h.newInvoiceId}" target="_blank">${esc(h.newInvoiceNo)}</a> · `
              + (h.newInvoiceStatus === "COMPLETED" ? "Xác nhận" : "Đã hủy"))
        : "";
    const rejectNote = h.status === "REJECTED" ? (h.reviewNote || h.reason) : "";
    let html = `<div class="rt-sec"><div class="rt-sec-title">Thông tin chung</div><div class="rt-cards">
      <div class="rt-card"><div class="rt-card-title">Yêu cầu của khách</div>
        ${kvRow("Đơn gốc", `<a class="link" href="hoa-don.html?id=${h.salesInvoiceId}" target="_blank">${esc(h.invoiceNo)}</a>`)}
        ${kvRow("Người lập", dt(h.createdAt) + " · " + esc(h.createdByName))}
        ${kvRow("Khách", h.customerName ? esc(h.customerName) + " · " + esc(h.customerPhone || "") : "")}
        ${kvRow("Lý do đổi trả", h.status === "REJECTED" && !h.reviewNote ? "" : esc(h.reason))}
        ${kvRow("Khách nhận tiền", h.refundPref ? REFUND_PREF_TEXT[h.refundPref] : "")}
      </div>
      <div class="rt-card"><div class="rt-card-title">Kết quả xử lý</div>
        ${kvRow("Đơn đổi", newInv)}
        ${kvRow(h.status === "REJECTED" ? "Người từ chối" : "Người duyệt", h.reviewedAt ? dt(h.reviewedAt) + " · " + esc(h.reviewedByName || "") : "Chưa duyệt")}
        ${kvRow("Lý do từ chối", rejectNote ? `<span class="text-danger">${esc(rejectNote)}</span>` : "")}
        ${kvRow("Túi của khách", h.pickupStatus ? PICKUP_TEXT[h.pickupStatus]
            + (h.pickupAt ? " · " + dt(h.pickupAt) : "") + (h.pickupNote ? " · " + esc(h.pickupNote) : "") : "")}
        ${kvRow("Ghi chú duyệt", h.status === "APPROVED" && h.reviewNote ? esc(h.reviewNote) : "")}
        ${legacy ? kvRow("Kiểm bao bì", Object.keys(LEGACY_CHECK).map(k =>
            `<i class="bi ${checklist[k] ? "bi-check-circle text-success" : "bi-x-circle text-danger"}"></i> ${LEGACY_CHECK[k]}`).join(" · ")) : ""}
      </div>
    </div></div>`;

    // ---- Tiền: dải đối soát giá trị hàng trả -> tổng đơn đổi -> chênh lệch ----
    const value = Number(h.returnValue || 0), credit = Number(h.creditAmount || 0);
    const refunded = Number(h.refundedAmount || 0) - credit;               // hoàn thật (không tính cấn trừ)
    const refundable = Number(h.refundableAmount || 0);
    const exOpen = exchange && h.newInvoiceNo && h.newInvoiceStatus !== "CANCELLED";
    const newTotal = Number(h.newInvoiceTotal || 0);
    if (d.lines.length) {
        const cell = (label, val, cls, sub) => `<div class="rt-calc-cell ${cls || ""}"><small>${label}</small><b>${val}</b>${sub ? `<span>${sub}</span>` : ""}</div>`;
        let cells = cell("Giá trị hàng trả", money(value));
        if (exOpen) {
            cells += `<i class="bi bi-arrow-right rt-calc-op"></i>` + cell("Tổng đơn đổi " + esc(h.newInvoiceNo), money(newTotal), "",
                h.newInvoiceStatus === "DRAFT" ? "Đơn đang lập" : "");
            const delta = newTotal - value;
            cells += `<i class="bi bi-arrow-right rt-calc-op"></i>` + (delta >= 0
                ? cell("Khách trả thêm", money(delta), "hl", h.newInvoiceStatus === "COMPLETED" ? "Thu tại đơn " + esc(h.newInvoiceNo) : "")
                : cell("Cửa hàng hoàn", money(-delta), "hl",
                    refundable > 0 ? `Còn phải hoàn <span id="dRefundable">${money(refundable)}</span>` : refunded > 0 ? "Đã hoàn đủ" : ""));
        } else {
            if (refunded > 0) cells += cell("Đã hoàn tiền", money(refunded));
            if (h.status === "APPROVED" && refundable > 0) cells += cell("Còn phải hoàn", `<span id="dRefundable">${money(refundable)}</span>`, "hl");
        }
        html += `<div class="rt-sec"><div class="rt-sec-title">Tiền</div><div class="rt-calc">${cells}</div></div>`;
    }

    // ---- Hàng trả ----
    if (d.lines.length) {
        html += `<div class="rt-sec"><div class="rt-sec-title">Hàng trả · ${money(value)}</div>
          <table class="table table-sm rt-lines"><thead><tr>
            <th>#</th><th>Hàng</th><th>Lô</th><th class="num">SL</th><th class="num">Đơn giá</th><th class="num">Thành tiền</th><th>Tình trạng</th>
          </tr></thead><tbody>` + d.lines.map((l, i) => `
            <tr>
              <td>${i + 1}</td>
              <td>${esc(itemName(l.variantName, l.weightG))}<div class="sub">${esc(l.grindName)}</div></td>
              <td>${esc(l.lotCode)}<div class="sub">HSD ${dateOnly(l.expiryDate)}</div>${l.otherDefectReports > 0
                  ? `<div class="sub text-danger"><i class="bi bi-exclamation-triangle"></i> Lô còn ${l.otherDefectReports} phiếu khác báo lỗi</div>` : ""}</td>
              <td class="num">${l.quantity}</td>
              <td class="num">${money(l.unitPrice)}</td>
              <td class="num">${money(l.lineValue)}</td>
              <td>${l.itemCondition === "DEFECTIVE"
                  ? `<span class="rt-cond defect">Hàng lỗi</span>${l.defectStatus ? `<div class="sub">${DEFECT_TEXT[l.defectStatus] || ""}</div>` : ""}`
                  : l.toDispose ? `<span class="rt-cond hold">Về lô chờ xuất hủy</span><div class="sub">Không bán lại, chờ Kho xác nhận hủy</div>`
                  : `<span class="rt-cond ok">Bán lại được</span>`}</td>
            </tr>`).join("") + `</tbody></table></div>`;
    }

    // ---- Hàng đổi mới (theo đơn đổi) ----
    if (exOpen && d.newLines && d.newLines.length) {
        html += `<div class="rt-sec"><div class="rt-sec-title">Hàng đổi mới · theo đơn ${esc(h.newInvoiceNo)} · ${money(newTotal)}</div>
          <table class="table table-sm rt-lines"><thead><tr>
            <th>#</th><th>Hàng</th><th>Lô</th><th class="num">SL</th><th class="num">Đơn giá</th><th class="num">Thành tiền</th>
          </tr></thead><tbody>` + d.newLines.map((l, i) => `
            <tr>
              <td>${i + 1}</td>
              <td>${esc(itemName(l.variantName, l.weightG))}<div class="sub">${esc(l.grindName)}</div></td>
              <td>${l.lotCode ? esc(l.lotCode) + `<div class="sub">HSD ${dateOnly(l.expiryDate)}</div>` : '<span class="sub">Chưa chọn lô</span>'}</td>
              <td class="num">${l.quantity}</td>
              <td class="num">${money(l.unitPrice)}</td>
              <td class="num">${money(l.lineValue)}</td>
            </tr>`).join("") + `</tbody></table></div>`;
    }

    // ---- Kiểm bao bì từng túi + ảnh ----
    const bagBlocks = d.lines.map((l, i) => bagsHtml(l, crits, d.images, i + 1)).join("");
    const loose = d.images.filter(im => !d.lines.some(l => l.returnLineId === im.returnLineId && l.checklist));
    const critLabel = k => (crits.find(c => c.key === k) || {}).label || CRITERIA_LABEL[k] || "";
    if (bagBlocks || loose.length) {
        html += `<div class="rt-sec"><div class="rt-sec-title">Kiểm bao bì từng túi</div>
            <div class="rt-legend"><span class="g-customer">Dấu hiệu đã mở</span><span class="g-product">Lỗi sản phẩm</span></div>${bagBlocks}`
            + (loose.length ? `<div class="rt-loose">${loose.map(im => imgThumb(im,
                [im.bagNo ? "Túi " + im.bagNo : "", critLabel(im.criterionKey)].filter(Boolean).join(" · ") || "Ảnh bằng chứng")).join("")}</div>` : "")
            + `</div>`;
    } else if (h.channel === "COUNTER" && d.lines.length) {
        html += `<div class="rt-sec"><div class="rt-sec-title">Kiểm bao bì</div><div class="muted">Khách còn tại quầy, không cần kiểm.</div></div>`;
    }

    // ---- Dòng tiền ----
    if (d.refunds.length) {
        html += `<div class="rt-sec"><div class="rt-sec-title">Dòng tiền</div>
          <table class="table table-sm"><thead><tr><th>Thời gian</th><th>Phương thức</th><th>Người thực hiện</th>
            <th>Người nhận, chứng từ</th><th class="num">Số tiền</th></tr></thead><tbody>`
            + d.refunds.map(p => `<tr class="${p.methodCode === "EXCHANGE_CREDIT" ? "row-credit" : "row-refund"}">
                <td>${dt(p.paidAt)}</td><td>${p.methodCode === "EXCHANGE_CREDIT"
                    ? `Cấn trừ vào đơn đổi <span class="rt-chip">Cấn trừ nội bộ</span>` : "Hoàn " + esc(p.methodName).toLowerCase()}</td>
                <td>${esc(p.confirmedByName || "")}</td>
                <td>${p.methodCode === "EXCHANGE_CREDIT" ? '<span class="sub">--</span>' : proofCell(p, h)}</td>
                <td class="num">${money(p.amount)}</td></tr>`).join("")
            + `</tbody></table>`
            + (exOpen && h.newInvoiceStatus === "COMPLETED" && newTotal > value
                ? `<div class="sub">Khoản thu thêm ${money(newTotal - value)} ghi nhận tại đơn ${esc(h.newInvoiceNo)}.</div>` : "")
            + `</div>`;
    }
    document.getElementById("dBody").innerHTML = html;

    // ---- Thao tác ----
    let actions = "";
    if (me.canApprove && h.status === "PENDING") {
        const defective = d.lines.filter(l => l.itemCondition === "DEFECTIVE").reduce((n, l) => n + l.quantity, 0);
        const total = d.lines.reduce((n, l) => n + l.quantity, 0);
        const approveText = exchange ? "Duyệt đổi hàng"
            : defective === 0 ? "Duyệt, nhập " + total + " túi về kho"
            : defective === total ? "Duyệt, giữ " + total + " túi lỗi"
            : "Duyệt, nhập " + (total - defective) + " túi, giữ " + defective + " túi lỗi";
        const approveHint = exchange
            ? (h.newInvoiceStatus === "DRAFT" ? "Đơn đổi đang lập: duyệt xong tiền hàng trả tự cấn trừ khi xác nhận đơn."
                : "Đơn đổi đã thanh toán đủ: duyệt xong hoàn tiền hàng trả cho khách ở phiếu này.")
            : "Duyệt xong hàng nhập lại đúng lô, hàng lỗi giữ riêng chờ xử lý; liên hệ khách hoàn tiền.";
        actions = `
          <div class="rt-review">
            <div class="field"><label for="dNote">Ghi chú duyệt</label><input type="text" id="dNote" maxlength="500" placeholder="Không bắt buộc" /></div>
            <div class="field"><label for="dRejectNote">Lý do từ chối</label><textarea id="dRejectNote" rows="2" maxlength="500" placeholder="Bắt buộc khi từ chối"></textarea></div>
          </div>
          <div class="hint">${approveHint}</div>
          <div class="modal-actions">
            <button class="btn btn-outline-danger" data-act="rejectRequest" data-id="${h.salesReturnId}"><i class="bi bi-x-octagon"></i> Từ chối yêu cầu</button>
            <button class="btn btn-primary" data-act="approve" data-id="${h.salesReturnId}" data-label="${esc(approveText)}"><i class="bi bi-check2-circle"></i> ${esc(approveText)}</button>
          </div>`;
    } else if (h.status === "APPROVED" && Number(h.refundableAmount) > 0) {
        // Khách có mặt -> tiền mặt (nhân viên làm được); khách không quay lại -> chuyển khoản (chỉ chủ)
        const cashOk = h.refundMode !== "TRANSFER";
        const transferOk = h.refundMode !== "CASH" && me.canApprove;
        const staffCash = !me.canApprove && (me.canCounter || me.canRequest) && cashOk;
        if (exchange && h.newInvoiceStatus === "DRAFT") {
            actions = `<div class="hint">Đơn đổi ${esc(h.newInvoiceNo)} đang lập: tiền hàng trả sẽ cấn trừ khi xác nhận đơn.
                         Khách bỏ đổi thì hủy đơn đổi ở màn bán hàng rồi hoàn tiền tại đây.</div>`;
        } else if ((me.canApprove && (cashOk || transferOk)) || staffCash) {
            const label = exchange ? "Hoàn tiền phần chưa đổi" : "Hoàn tiền";
            // Đơn đổi bị hủy, chưa cấn trừ / hoàn đồng nào: khách vẫn muốn đổi -> lập lại đơn đổi
            const reopen = exchange && h.newInvoiceStatus === "CANCELLED" && Number(h.refundedAmount) === 0
                && (me.canApprove || me.canCounter);
            actions = `
              <div class="hint">${exchange ? "Phần giá trị hàng trả chưa cấn trừ hết vào đơn đổi." : "Đã duyệt nhưng chưa hoàn đủ tiền."}
                ${h.customerName ? " Liên hệ khách " + esc(h.customerName) + " " + esc(h.customerPhone || "") + "." : ""}</div>
              ${reopen ? `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn đổi ${esc(h.newInvoiceNo)} đã bị hủy.
                  Khách vẫn đổi thì lập lại đơn đổi, khách không đổi nữa thì hoàn tiền.</span></div>` : ""}
              <div class="modal-actions">
                ${reopen ? `<button class="btn btn-primary" data-act="reopenExchange" data-id="${h.salesReturnId}"><i class="bi bi-arrow-repeat"></i> Lập lại đơn đổi</button>` : ""}
                ${cashOk ? `<button class="btn ${reopen ? "" : "btn-primary"}" data-act="refund" data-method="CASH" data-id="${h.salesReturnId}"><i class="bi bi-cash"></i> ${label}: tiền mặt</button>` : ""}
                ${transferOk ? `<button class="btn ${cashOk ? "" : "btn-primary"}" data-act="refund" data-method="BANK_TRANSFER_MANUAL" data-id="${h.salesReturnId}"><i class="bi bi-bank"></i> ${label}: chuyển khoản</button>` : ""}
              </div>`;
        }
    }
    if (h.status === "REJECTED" && (h.pickupStatus === "WAITING" || h.pickupStatus === "ABANDONED")) {
        actions += `<div class="modal-actions">
            <button class="btn btn-success" data-act="pickedUp" data-id="${h.salesReturnId}"><i class="bi bi-bag-check"></i> Khách đã lấy lại hàng</button>
          </div>`;
    }
    document.getElementById("dActions").innerHTML = actions;
    msg("dMsg", "");
    location.hash = "#modal-phieu";
}

async function detailAction(button) {
    const act = button.dataset.act;
    const id = button.dataset.id;
    if (act === "refund") { openRefundForReturn(Number(id), button.dataset.method); return; }
    if (act === "reopenExchange") {
        if (!(await cmsConfirm("Lập đơn đổi mới cho phiếu này? Đơn đổi cũ đã hủy giữ nguyên."))) return;
        const f = new FormData();
        f.append("action", "reopenExchange");
        f.append("id", id);
        button.disabled = true;
        try {
            const res = await postForm(f);
            cmsToast(res.message, "ok");
            location.href = "pos.html?open=" + res.newInvoiceId;
        } catch (e) {
            cmsToast(e.message, "error");
            button.disabled = false;
        }
        return;
    }
    if (act === "attachProof") { openAttachProof(button.dataset.payment); return; }
    const noteBox = document.getElementById(act === "rejectRequest" ? "dRejectNote" : "dNote");
    const note = noteBox ? noteBox.value.trim() : "";
    const question = act === "pickedUp" ? "Xác nhận đã trả túi cho khách?"
        : act === "approve" ? button.dataset.label + "?"
        : act === "rejectRequest" ? "Từ chối yêu cầu này? Liên hệ khách đến lấy lại hàng."
        : "Xác nhận đã " + (button.dataset.method === "CASH" ? "đưa tiền mặt" : "chuyển khoản") + " hoàn "
          + (document.getElementById("dRefundable") ? document.getElementById("dRefundable").textContent : "") + " cho khách?";
    if (act === "rejectRequest" && !note) { msg("dMsg", "Nhập lý do từ chối"); noteBox.focus(); return; }
    if (!(await cmsConfirm(question, { danger: act === "rejectRequest" }))) return;

    const form = new FormData();
    form.append("action", act);
    form.append("id", id);
    form.append("note", note);
    if (button.dataset.method) form.append("methodCode", button.dataset.method);
    button.disabled = true;
    try {
        const res = await postForm(form);
        cmsToast(res.message, "ok");
        await openDetail(id);
        loadList();
        loadCounts();
        if (current) findInvoice({ id: current.invoice.salesInvoiceId });
    } catch (e) {
        msg("dMsg", e.message);
        button.disabled = false;
    }
}

/* ---------- Xem ảnh lớn ---------- */
let lbIndex = 0;
function openLightbox(i) {
    if (!detailImages.length) return;
    lbIndex = (i + detailImages.length) % detailImages.length;
    const im = detailImages[lbIndex];
    document.getElementById("lbImg").src = im.url;
    document.getElementById("lbCap").textContent = im.caption + " · " + (lbIndex + 1) + "/" + detailImages.length;
    document.getElementById("lightbox").style.display = "";
}
function closeLightbox() { document.getElementById("lightbox").style.display = "none"; }

/* =====================================================================
   [188] HÀNG LỖI ĐANG GIỮ
   ===================================================================== */
let defectView = "hold";      // hold | history | abandoned
let defectRows = [];
let resolving = null;          // {row, decision}

/** Tiêu chí không đạt của các túi trên dòng (từ checklist) -> "Van một chiều..., Không ẩm...: ẩm" */
function failedText(row) {
    try {
        const bags = row.checklist ? JSON.parse(row.checklist) : [];
        const out = [];
        bags.forEach(b => Object.keys(b.criteria).forEach(k => {
            const r = b.criteria[k];
            if (r.ok !== false) return;
            const note = r.note && !REMOVED_CRITERIA.includes(k) ? ": " + r.note : "";
            out.push((bags.length > 1 ? "Túi " + b.bag + " · " : "") + (CRITERIA_LABEL[k] || k) + note);
        }));
        if (out.length) return out.join("; ");
    } catch (e) { /* phiếu cũ: dùng ghi chú lỗi */ }
    return row.defectNote || "";
}

async function loadDefects() {
    if (!me.canResolveDefect) return;
    if (defectView === "abandoned") { loadAbandoned(); return; }
    try {
        defectRows = await getJson(defectView === "history" ? { action: "defects", view: "history" } : { action: "defects" });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    document.querySelectorAll("#dfQuick button").forEach(b => b.classList.toggle("active", b.dataset.view === defectView));
    if (defectView === "hold") {
        document.getElementById("defectBadge").textContent = defectRows.length;
        document.getElementById("dfHoldCount").textContent = defectRows.length;
    }
    const head = document.getElementById("defectHead");
    const body = document.getElementById("defectRows");
    const bags = defectRows.reduce((n, r) => n + r.quantity, 0);
    const loss = defectRows.reduce((n, r) => n + Number(r.lossAmount || 0), 0);

    if (defectView === "hold") {
        const oldest = defectRows.reduce((m, r) => Math.max(m, r.holdDays), 0);
        document.getElementById("dfSummary").innerHTML = `
            <div class="kpi kpi-wait"><small>Đang giữ</small><b>${bags} túi</b></div>
            <div class="kpi kpi-defect"><small>Giá trị giá nhập đang giữ</small><b>${money(loss)}</b></div>
            <div class="kpi ${oldest >= 7 ? "kpi-blocked" : ""}"><small>Giữ lâu nhất</small><b>${oldest} ngày</b></div>`;
        head.innerHTML = `<tr><th>Phiếu</th><th>Hàng</th><th>Lô · NCC</th><th class="num">Túi</th><th>Lỗi</th><th class="num">Giá nhập</th><th class="num">Đã giữ</th><th>Xử lý</th></tr>`;
        body.innerHTML = defectRows.length === 0
            ? '<tr><td colspan="8" class="muted rt-empty">Không có hàng lỗi đang giữ.</td></tr>'
            : defectRows.map((r, i) => `
            <tr>
              <td class="nowrap"><span class="rt-clickable link" data-open="${r.salesReturnId}"><b>${esc(r.returnNo)}</b></span><div class="sub">Đơn ${esc(r.invoiceNo)}</div></td>
              <td>${esc(itemName(r.variantName, r.weightG))}<div class="sub">${esc(r.grindName)}</div></td>
              <td>${esc(r.lotCode)}<div class="sub">HSD ${dateOnly(r.expiryDate)}</div>
                  <div class="sub">${esc(r.supplierName || "Tồn đầu kỳ")}</div></td>
              <td class="num">${r.quantity}</td>
              <td class="rt-fail-text">${esc(failedText(r))}</td>
              <td class="num">${r.lossAmount != null ? money(r.lossAmount) : "--"}</td>
              <td class="num ${r.holdDays >= 7 ? "text-danger" : ""}">${r.holdDays} ngày<div class="sub">${dateOnly(r.reviewedAt)}</div></td>
              <td class="rt-df-act">
                <button class="btn btn-sm df-btn df-dispose" data-resolve="${i}" data-decision="DISPOSE"><i class="bi bi-trash3"></i> Xuất hủy</button>
                <button class="btn btn-sm df-btn df-supplier" data-resolve="${i}" data-decision="SUPPLIER" ${r.supplierId ? "" : 'disabled title="Lô tồn đầu kỳ, không có nhà cung cấp"'}><i class="bi bi-truck"></i> Trả NCC</button>
                <button class="btn btn-sm df-btn df-release" data-resolve="${i}" data-decision="RELEASE"><i class="bi bi-arrow-counterclockwise"></i> Trả về bán</button>
              </td>
            </tr>`).join("");
    } else {
        const disposed = defectRows.filter(r => r.defectStatus === "DISPOSED");
        document.getElementById("dfSummary").innerHTML = `
            <div class="kpi kpi-blocked"><small>Đã xuất hủy</small><b>${disposed.reduce((n, r) => n + r.quantity, 0)} túi</b></div>
            <div class="kpi kpi-blocked"><small>Lỗ theo giá nhập</small><b>${money(disposed.reduce((n, r) => n + Number(r.lossAmount || 0), 0))}</b></div>
            <div class="kpi kpi-defect"><small>Trả nhà cung cấp</small><b>${defectRows.filter(r => r.defectStatus === "RETURNED").reduce((n, r) => n + r.quantity, 0)} túi</b></div>
            <div class="kpi kpi-ok"><small>Trả về bán</small><b>${defectRows.filter(r => r.defectStatus === "RELEASED").reduce((n, r) => n + r.quantity, 0)} túi</b></div>`;
        head.innerHTML = `<tr><th>Phiếu</th><th>Hàng</th><th>Lô</th><th class="num">Túi</th><th>Cách xử lý</th><th>Ghi chú</th><th>Người xử lý</th></tr>`;
        body.innerHTML = defectRows.length === 0
            ? '<tr><td colspan="7" class="muted rt-empty">Chưa xử lý hàng lỗi nào.</td></tr>'
            : defectRows.map(r => `
            <tr>
              <td><span class="rt-clickable link" data-open="${r.salesReturnId}"><b>${esc(r.returnNo)}</b></span><div class="sub">Đơn ${esc(r.invoiceNo)}</div></td>
              <td>${esc(itemName(r.variantName, r.weightG))}<div class="sub">${esc(r.grindName)}</div></td>
              <td>${esc(r.lotCode)}<div class="sub">HSD ${dateOnly(r.expiryDate)}</div></td>
              <td class="num">${r.quantity}</td>
              <td>${r.defectStatus === "DISPOSED"
                  ? `<span class="rt-cond defect">Xuất hủy</span><div class="sub">Lỗ ${money(r.lossAmount)}</div>`
                  : r.defectStatus === "RETURNED"
                  ? `<span class="rt-cond hold">Trả NCC</span><div class="sub">${esc(r.supplierReturnNo || "")} · ${esc(r.supplierName || "")}</div>
                     <div class="sub">${{ WAITING: "Chờ NCC quyết toán", REFUNDED: "NCC đã hoàn tiền", OFFSET: "Đã cấn trừ lần mua sau" }[r.supplierSettlement] || ""}</div>`
                  : `<span class="rt-cond ok">Trả về bán</span>`}</td>
              <td>${esc(r.resolveNote || "")}<div class="sub">Lỗi: ${esc(failedText(r))}</div></td>
              <td>${esc(r.resolvedByName || "")}<div class="sub">${dt(r.resolvedAt)}</div></td>
            </tr>`).join("");
    }
}

/* ---------- Khách bỏ lại: túi của phiếu bị từ chối, khách không lấy lại sau thời hạn ----------
   Không phải hàng của cửa hàng: không trả về bán, không trả NCC; tiêu hủy không trừ kho, không ghi lỗ */
let abandonedRows = [];

async function loadAbandoned() {
    try {
        abandonedRows = await getJson({ action: "defects", view: "abandoned" });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    document.querySelectorAll("#dfQuick button").forEach(b => b.classList.toggle("active", b.dataset.view === "abandoned"));
    document.getElementById("dfAbCount").textContent = abandonedRows.length;
    document.getElementById("dfSummary").innerHTML = `
        <div class="kpi kpi-wait"><small>Phiếu khách bỏ lại</small><b>${abandonedRows.length} phiếu</b></div>
        <div class="kpi"><small>Số túi</small><b>${abandonedRows.reduce((n, r) => n + r.bags, 0)} túi</b></div>`;
    document.getElementById("defectHead").innerHTML =
        `<tr><th>Phiếu</th><th>Khách</th><th>Hàng</th><th class="num">Túi</th><th>Bỏ lại từ</th><th>Xử lý</th></tr>`;
    document.getElementById("defectRows").innerHTML = abandonedRows.length === 0
        ? '<tr><td colspan="6" class="muted rt-empty">Không có túi khách bỏ lại.</td></tr>'
        : abandonedRows.map((r, i) => `
        <tr>
          <td class="nowrap"><span class="rt-clickable link" data-open="${r.salesReturnId}"><b>${esc(r.returnNo)}</b></span><div class="sub">Đơn ${esc(r.invoiceNo)}</div></td>
          <td>${esc(r.customerName || "")}<div class="sub">${esc(r.customerPhone || "")}</div></td>
          <td>${esc(r.items || "")}<div class="sub">Từ chối: ${esc(r.reviewNote || "")}</div></td>
          <td class="num">${r.bags}</td>
          <td>${dateOnly(r.abandonedAt)}</td>
          <td class="rt-df-act">
            <button class="btn btn-sm df-btn df-release" data-slip="${i}" data-decision="PICKUP" data-src="abandoned"><i class="bi bi-bag-check"></i> Khách đã lấy lại</button>
            <button class="btn btn-sm df-btn df-dispose" data-slip="${i}" data-decision="DESTROY" data-src="abandoned"><i class="bi bi-trash3"></i> Tiêu hủy</button>
          </td>
        </tr>`).join("");
}

/* ---------- Hộp xác nhận cho túi của khách: lấy lại (ghi chú tùy chọn) / tiêu hủy (bắt buộc) ---------- */
function openSlipAction(r, decision) {
    const destroy = decision === "DESTROY";
    resolving = { slip: r, decision: decision };
    document.getElementById("rsTitle").textContent = (destroy ? "Tiêu hủy túi khách bỏ lại · " : "Khách lấy lại hàng · ") + r.returnNo;
    document.getElementById("rsInfo").innerHTML = `
        <div class="rt-kv"><span>Khách</span><span>${esc(r.customerName || "")} · ${esc(r.customerPhone || "")}</span></div>
        <div class="rt-kv"><span>Hàng</span><span>${esc(r.items || "")}</span></div>
        <div class="rt-kv"><span>Số túi</span><span>${r.bags}</span></div>
        ${destroy ? `<div class="rt-kv"><span>Kho, tiền</span><span>Không trừ kho, không ghi lỗ</span></div>` : ""}`;
    document.getElementById("rsNoteLabel").textContent = destroy ? "Ghi chú tiêu hủy" : "Ghi chú";
    document.querySelector("#resolveBox .req").hidden = !destroy;
    document.getElementById("rsNote").placeholder = destroy ? "VD: Quá hạn, đã gọi khách 2 lần không nghe máy" : "Không bắt buộc";
    document.getElementById("rsNote").value = "";
    document.getElementById("rsWarn").hidden = true;
    document.getElementById("rsCheckBox").hidden = true;
    const ok = document.getElementById("rsOk");
    ok.className = "btn " + (destroy ? "btn-danger" : "btn-success");
    ok.innerHTML = destroy ? '<i class="bi bi-trash3"></i> Tiêu hủy' : '<i class="bi bi-bag-check"></i> Khách đã lấy lại';
    ok.disabled = false;
    msg("rsMsg", "");
    document.getElementById("resolveBox").style.display = "";
    document.getElementById("rsNote").focus();
}

/* ---------- Hộp xác nhận xử lý: ghi chú bắt buộc ---------- */
function openResolve(i, decision) {
    const r = defectRows[i];
    const dispose = decision === "DISPOSE";
    const supplier = decision === "SUPPLIER";
    resolving = { row: r, decision: decision };
    document.querySelector("#resolveBox .req").hidden = false;
    document.getElementById("rsTitle").textContent = (dispose ? "Xuất hủy " : supplier ? "Trả nhà cung cấp " : "Trả về bán ")
        + r.quantity + " túi lô " + r.lotCode;
    document.getElementById("rsInfo").innerHTML = `
        <div class="rt-kv"><span>Hàng</span><span>${esc(itemName(r.variantName, r.weightG))} · ${esc(r.grindName)}</span></div>
        <div class="rt-kv"><span>Phiếu</span><span>${esc(r.returnNo)} · đơn ${esc(r.invoiceNo)}</span></div>
        <div class="rt-kv"><span>Lỗi khi nhận</span><span class="text-danger">${esc(failedText(r))}</span></div>
        ${dispose ? `<div class="rt-kv"><span>Lỗ theo giá nhập</span><b class="text-danger">${r.lossAmount != null ? money(r.lossAmount) : "--"}</b></div>`
          : supplier ? `<div class="rt-kv"><span>Nhà cung cấp</span><span>${esc(r.supplierName)}</span></div>
                        <div class="rt-kv"><span>Giá trị đòi NCC</span><b>${r.lossAmount != null ? money(r.lossAmount) : "--"}</b></div>
                        <div class="rt-kv"><span>Sau khi lập</span><span>Phiếu trả NCC chờ quyết toán ở phần Kho</span></div>`
          : `<div class="rt-kv"><span>Sau khi trả về</span><span>Cộng lại ${r.quantity} túi vào tồn bán của lô</span></div>`}`;
    document.getElementById("rsNoteLabel").textContent = dispose ? "Ghi chú xuất hủy" : supplier ? "Lý do trả nhà cung cấp" : "Lý do trả về bán";
    document.getElementById("rsNote").placeholder = dispose ? "VD: Van hở, cà phê đã oxy hóa, không bán lại được"
        : supplier ? "VD: Van một chiều hỏng từ nhà sản xuất, túi còn nguyên niêm phong"
        : "VD: Kiểm tra lại van và mép hàn kín, chỉ trầy nhãn ngoài";
    document.getElementById("rsNote").value = "";
    const ok = document.getElementById("rsOk");
    const release = decision === "RELEASE";
    document.getElementById("rsWarn").hidden = !release;            // trả về bán: nhắc + bắt tick đã kiểm lại
    document.getElementById("rsCheckBox").hidden = !release;
    document.getElementById("rsCheck").checked = false;
    ok.className = "btn " + (dispose ? "btn-danger" : release ? "btn-success" : "btn-primary");
    ok.innerHTML = dispose ? '<i class="bi bi-trash3"></i> Xuất hủy'
        : supplier ? '<i class="bi bi-truck"></i> Lập phiếu trả NCC' : '<i class="bi bi-arrow-counterclockwise"></i> Trả về bán';
    ok.disabled = release;
    msg("rsMsg", "");
    document.getElementById("resolveBox").style.display = "";
    document.getElementById("rsNote").focus();
}

function closeResolve() {
    document.getElementById("resolveBox").style.display = "none";
    resolving = null;
}

async function resolveDefect() {
    if (!resolving) return;
    const note = document.getElementById("rsNote").value.trim();
    if (resolving.slip) {                               // túi của khách: lấy lại / tiêu hủy
        if (resolving.decision === "DESTROY" && !note) { msg("rsMsg", "Ghi chú tiêu hủy là bắt buộc"); return; }
        const f = new FormData();
        f.append("action", resolving.decision === "DESTROY" ? "destroyAbandoned" : "pickedUp");
        f.append("id", resolving.slip.salesReturnId);
        f.append("note", note);
        const ok = document.getElementById("rsOk");
        ok.disabled = true;
        try {
            const res = await postForm(f);
            cmsToast(res.message, "ok");
            closeResolve();
            loadCounts();
            if (defectView === "abandoned") loadAbandoned();
            if (document.getElementById("tabRefund").style.display !== "none") loadRefundQueue();
        } catch (e) {
            msg("rsMsg", e.message);
            ok.disabled = false;
        }
        return;
    }
    if (!note) { msg("rsMsg", document.getElementById("rsNoteLabel").textContent + " là bắt buộc"); document.getElementById("rsNote").focus(); return; }
    if (resolving.decision === "RELEASE" && !document.getElementById("rsCheck").checked) {
        msg("rsMsg", "Tick Đã kiểm tra lại túi trước khi trả về bán");
        return;
    }
    const form = new FormData();
    form.append("action", resolving.decision === "SUPPLIER" ? "returnSupplier" : "resolveDefect");
    form.append("lineId", resolving.row.returnLineId);
    form.append("decision", resolving.decision);
    form.append("note", note);
    const ok = document.getElementById("rsOk");
    ok.disabled = true;
    try {
        const res = await postForm(form);
        cmsToast(res.message, "ok");
        closeResolve();
        loadDefects();
    } catch (e) {
        msg("rsMsg", e.message);
        ok.disabled = false;
    }
}

/* =====================================================================
   CHỜ HOÀN TIỀN: phiếu đã duyệt còn tiền phải hoàn · đơn thu dư (chủ) · túi chờ khách lấy lại
   Nhân viên chỉ thấy và hoàn tiền mặt cho khách có mặt; chuyển khoản và đơn thu dư chỉ chủ.
   ===================================================================== */
let refundQueue = { refunds: [], pickups: [], overpaid: [] };

async function loadRefundQueue() {
    try {
        refundQueue = await getJson({ action: "refundQueue" });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    const q = refundQueue;
    document.getElementById("rqRows").innerHTML = q.refunds.length === 0
        ? '<tr><td colspan="5" class="muted rt-empty">Không có phiếu chờ hoàn tiền.</td></tr>'
        : q.refunds.map((r, i) => {
            const cashOk = r.refundMode !== "TRANSFER";
            const transferOk = r.refundMode !== "CASH" && me.canApprove;
            const how = r.channel === "COUNTER" ? "Tại quầy"
                : r.requestType === "EXCHANGE" ? (r.refundMode === "CASH" ? "Đổi hàng, khách tại quầy" : "Đổi hàng, khách đã về")
                : REFUND_PREF_TEXT[r.refundPref] || "Chưa chọn";
            return `<tr class="${r.refundMode === "CASH" ? "rq-wait" : ""}">
              <td class="nowrap"><span class="rt-clickable link" data-open="${r.salesReturnId}"><b>${esc(r.returnNo)}</b></span>
                  <div class="sub">${TYPE_TEXT[r.requestType]} · đơn ${esc(r.invoiceNo)}${r.newInvoiceNo ? " · đổi sang " + esc(r.newInvoiceNo) : ""}</div></td>
              <td>${esc(r.customerName || "Khách tại quầy")}<div class="sub">${esc(r.customerPhone || "")}</div></td>
              <td>${how}
                  <div class="sub">Duyệt ${dt(r.reviewedAt)}</div></td>
              <td class="num"><b>${money(r.refundableAmount)}</b></td>
              <td class="rt-df-act">
                ${cashOk ? `<button class="btn btn-sm df-btn df-release" data-rq="${i}" data-method="CASH"><i class="bi bi-cash"></i> Hoàn tiền mặt</button>` : ""}
                ${transferOk ? `<button class="btn btn-sm df-btn df-supplier" data-rq="${i}" data-method="BANK_TRANSFER_MANUAL"><i class="bi bi-bank"></i> Đã chuyển khoản</button>` : ""}
                ${!cashOk && !me.canApprove ? '<span class="sub">Chủ cửa hàng chuyển khoản</span>' : ""}
              </td>
            </tr>`;
        }).join("");

    document.getElementById("rqOverBox").style.display = me.canApprove ? "" : "none";
    document.getElementById("rqOverRows").innerHTML = q.overpaid.length === 0
        ? '<tr><td colspan="5" class="muted rt-empty">Không có đơn thu dư.</td></tr>'
        : q.overpaid.map((o, i) => `<tr>
              <td><a class="link" href="hoa-don.html?id=${o.salesInvoiceId}" target="_blank"><b>${esc(o.invoiceNo)}</b></a></td>
              <td class="num">${money(o.totalAmount)}</td>
              <td class="num">${money(o.paidAmount)}</td>
              <td class="num"><b>${money(o.overAmount)}</b></td>
              <td class="rt-df-act">
                <button class="btn btn-sm df-btn df-release" data-over="${i}" data-method="CASH"><i class="bi bi-cash"></i> Hoàn tiền mặt</button>
                <button class="btn btn-sm df-btn df-supplier" data-over="${i}" data-method="BANK_TRANSFER_MANUAL"><i class="bi bi-bank"></i> Đã chuyển khoản</button>
              </td>
            </tr>`).join("");

    document.getElementById("rqPickRows").innerHTML = q.pickups.length === 0
        ? '<tr><td colspan="6" class="muted rt-empty">Không có túi chờ khách lấy lại.</td></tr>'
        : q.pickups.map((r, i) => `<tr>
              <td class="nowrap"><span class="rt-clickable link" data-open="${r.salesReturnId}"><b>${esc(r.returnNo)}</b></span>
                  <div class="sub">Đơn ${esc(r.invoiceNo)}</div></td>
              <td>${esc(r.customerName || "")}<div class="sub">${esc(r.customerPhone || "")}</div></td>
              <td>${esc(r.items || "")}<div class="sub">Từ chối: ${esc(r.reviewNote || "")}</div></td>
              <td class="num">${r.bags}</td>
              <td class="num ${r.daysLeft <= 2 ? "text-danger" : ""}">${Math.max(r.daysLeft, 0)} ngày</td>
              <td class="rt-df-act"><button class="btn btn-sm df-btn df-release" data-slip="${i}" data-decision="PICKUP" data-src="pickups"><i class="bi bi-bag-check"></i> Khách đã lấy lại</button></td>
            </tr>`).join("");
    setRefundBadge();
}

function setRefundBadge() {
    const q = refundQueue;
    document.getElementById("refundBadge").textContent = q.refunds.length + q.overpaid.length + q.pickups.length;
}

function refundFromQueue(button) {
    const over = button.dataset.over !== undefined;
    if (over) openRefundOverpaid(refundQueue.overpaid[Number(button.dataset.over)], button.dataset.method);
    else openRefundForReturn(refundQueue.refunds[Number(button.dataset.rq)].salesReturnId, button.dataset.method);
}

/* =====================================================================
   HOÀN TIỀN + CHỨNG TỪ (08/12)
   Mọi lần hoàn tay đều lưu người nhận + ảnh chứng từ:
     tiền mặt  -> in phiếu chi 80mm, khách ký, chụp ảnh phiếu đã ký
     chuyển khoản -> ngân hàng, 4 số cuối TK, chủ TK, mã giao dịch, ảnh giao dịch
   Người nhận mặc định = chủ tài khoản của phiếu; nhận hộ thì ghi quan hệ (không bắt buộc, khách đã xác thực OTP). Đơn / SĐT đã từng hoàn: hiện cảnh báo kèm chứng từ cũ.
   ===================================================================== */
let refundState = null;     // {kind: return|over|attach, id, paymentId, invoiceId, invoiceNo, returnNo, method, amount, slipName, slipPhone, detail, proof}
let lastDetail = null;      // chi tiết phiếu đang mở (bổ sung chứng từ lấy khoản hoàn từ đây)
let storeInfo = null;       // thông tin in đầu phiếu chi (giống hóa đơn)

function normName(t) { return String(t || "").trim().toLowerCase().replace(/\s+/g, " "); }
function methodText(code) { return code === "CASH" ? "Tiền mặt" : "Chuyển khoản"; }

/** Khoản đã hoàn của CHÍNH đơn này: 1 dòng thông tin xám (không cảnh báo) - giải thích vì sao số còn hoàn nhỏ hơn.
    Tra theo SĐT khách chỉ ở ô "Tra cứu khoản đã hoàn" (tab Chờ hoàn tiền). */
function priorInfo(rows) {
    const sum = rows.reduce((n, p) => n + Number(p.amount), 0);
    return `<div class="rf-prior-info"><i class="bi bi-info-circle"></i> Đơn / tài khoản này đã hoàn ${money(sum)}: `
        + rows.map(p => `${esc(p.returnNo || "thu dư")} · ${esc(p.methodName).toLowerCase()} · ${money(p.amount)}`
            + (p.hasProof ? "" : " · chưa có chứng từ")).join("; ") + `</div>`;
}

/** Ô "Người nhận, chứng từ" của 1 khoản hoàn trong chi tiết phiếu */
function proofCell(p, h) {
    if (!p.hasProof) {
        return `<span class="text-danger"><i class="bi bi-exclamation-triangle"></i> Chưa có chứng từ</span>`
            + (me.canApprove ? ` <button class="btn btn-sm" data-act="attachProof" data-payment="${p.paymentId}" data-id="${h.salesReturnId}"><i class="bi bi-paperclip"></i> Bổ sung</button>` : "");
    }
    const lines = [`<b>${esc(p.receiverName)}</b> · ${esc(p.receiverPhone)}`];
    if (p.receiverNote) lines.push(`<span class="sub">Nhận hộ: ${esc(p.receiverNote)}</span>`);
    if (p.bankTxnRef) lines.push(`<span class="sub">${esc(p.bankName)} ••••${esc(p.accountLast4)} · ${esc(p.accountHolder)} · GD ${esc(p.bankTxnRef)}</span>`);
    if (p.isAuto) lines.push(`<span class="sub">${esc(p.proofNote || "Tự thối tại quầy")}</span>`);
    else if (p.proofNote) lines.push(`<span class="sub">${esc(p.proofNote)}</span>`);
    return `<div class="rf-proof-cell"><div>${lines.join("<br>")}</div>`
        + (p.proofImage ? `<div class="rt-thumbs">${imgThumb({ imageUrl: p.proofImage }, "Chứng từ hoàn " + money(p.amount))}</div>` : "")
        + `</div>`;
}

async function openRefundForReturn(returnId, method) {
    let d;
    try {
        d = await getJson({ action: "detail", id: returnId });
    } catch (e) {
        cmsToast(e.message, "error");
        return;
    }
    const h = d.header;
    if (!(Number(h.refundableAmount) > 0)) { cmsToast("Phiếu không còn tiền phải hoàn", "error"); return; }
    refundState = {
        kind: "return", id: returnId, invoiceId: h.salesInvoiceId, invoiceNo: h.invoiceNo, returnNo: h.returnNo,
        method: method, amount: Number(h.refundableAmount), slipName: h.customerName || "", slipPhone: h.customerPhone || "",
        detail: d, proof: null
    };
    showRefundBox();
}

function openRefundOverpaid(o, method) {
    refundState = {
        kind: "over", invoiceId: o.salesInvoiceId, invoiceNo: o.invoiceNo, method: method,
        amount: Number(o.overAmount), slipName: "", slipPhone: "", detail: null, proof: null
    };
    showRefundBox();
}

/** Chủ bổ sung chứng từ cho khoản hoàn cũ (trước 08/12) */
function openAttachProof(paymentId) {
    const p = lastDetail && lastDetail.refunds.find(x => String(x.paymentId) === String(paymentId));
    if (!p) return;
    const h = lastDetail.header;
    refundState = {
        kind: "attach", paymentId: p.paymentId, id: h.salesReturnId, invoiceId: h.salesInvoiceId, invoiceNo: h.invoiceNo,
        returnNo: h.returnNo, method: p.methodCode, amount: Number(p.amount),
        slipName: h.customerName || "", slipPhone: h.customerPhone || "", detail: lastDetail, proof: null
    };
    showRefundBox();
}

async function showRefundBox() {
    const st = refundState;
    const cash = st.method === "CASH";
    document.getElementById("rfTitle").textContent = st.kind === "attach" ? "Bổ sung chứng từ hoàn tiền"
        : st.kind === "over" ? "Hoàn tiền thu dư · đơn " + st.invoiceNo : "Hoàn tiền · phiếu " + st.returnNo;
    document.getElementById("rfSub").textContent = st.kind === "over" ? "Khách trả dư so với tổng đơn"
        : "Đơn " + st.invoiceNo + (st.slipName ? " · khách " + st.slipName + " " + st.slipPhone : "");
    document.getElementById("rfMethod").innerHTML = `<i class="bi ${cash ? "bi-cash" : "bi-bank"}"></i> ${methodText(st.method)}`;
    document.getElementById("rfAmount").textContent = money(st.amount);
    document.getElementById("rfName").value = st.slipName;
    document.getElementById("rfPhone").value = st.slipPhone;
    ["rfOther", "rfBank", "rfLast4", "rfHolder", "rfTxn", "rfNote"].forEach(id => { document.getElementById(id).value = ""; });
    document.getElementById("rfBankBox").hidden = cash;
    document.getElementById("rfPrint").hidden = !cash;
    document.getElementById("rfProofHint").textContent = cash
        ? "In phiếu chi, đưa tiền và cho người nhận ký, ghi rõ họ tên, rồi chụp ảnh phiếu đã ký."
        : "Chụp ảnh màn hình giao dịch đã chuyển: thấy rõ số tiền, mã giao dịch, tài khoản nhận.";
    document.getElementById("rfOk").innerHTML = st.kind === "attach" ? '<i class="bi bi-paperclip"></i> Lưu chứng từ'
        : `<i class="bi bi-check2-circle"></i> Xác nhận đã ${cash ? "đưa tiền" : "chuyển khoản"} ${money(st.amount)}`;
    renderProofShot();
    toggleOtherReceiver();
    msg("rfMsg", "");
    document.getElementById("rfPrior").innerHTML = "";
    document.getElementById("refundBox").style.display = "";
    document.getElementById(st.slipName ? (cash ? "rfPrint" : "rfBank") : "rfName").focus();

    // Khoản đã hoàn trước đó của chính đơn này (thông tin, không cảnh báo)
    try {
        const rows = (await getJson({ action: "priorRefunds", invoiceId: st.invoiceId }))
            .filter(p => String(p.paymentId) !== String(st.paymentId));
        if (refundState !== st || !rows.length) return;
        document.getElementById("rfPrior").innerHTML = priorInfo(rows);
    } catch (e) { /* bỏ qua */ }
}

function toggleOtherReceiver() {
    if (!refundState) return;
    const st = refundState;
    const name = document.getElementById("rfName").value, phone = document.getElementById("rfPhone").value.trim();
    const other = !!st.slipPhone && (phone !== st.slipPhone || normName(name) !== normName(st.slipName));
    document.getElementById("rfOtherBox").hidden = !other;
}

function renderProofShot() {
    const im = refundState && refundState.proof;
    document.getElementById("rfShot").innerHTML = !im
        ? '<i class="bi bi-image"></i><span>Chưa có ảnh</span>'
        : `<img src="${esc(im.url)}" alt="Ảnh chứng từ" title="Bấm để xem lớn" />`
          + (im.status === "uploading" ? '<span class="rf-shot-st">Đang tải lên…</span>'
             : im.status === "error" ? '<span class="rf-shot-st err">Tải lên lỗi, chụp lại</span>'
             : '<span class="rf-shot-st ok"><i class="bi bi-check-circle"></i> Đã tải lên</span>');
    document.getElementById("rfCam").innerHTML = im ? '<i class="bi bi-camera"></i> Chụp lại' : '<i class="bi bi-camera"></i> Chụp ảnh';
}

async function uploadProof(blob) {
    const st = refundState;
    if (!st) return;
    const old = st.proof;
    const im = { url: URL.createObjectURL(blob), status: "uploading", token: null };
    st.proof = im;
    renderProofShot();
    const form = new FormData();
    form.append("action", "uploadProof");
    form.append("image", blob, "chung-tu.jpg");
    try {
        const res = await postForm(form, true);
        im.token = res.token;
        im.status = "done";
        msg("rfMsg", "");
    } catch (e) {
        im.status = "error";
        msg("rfMsg", e.message);
    }
    if (old) dropImage(old);
    if (refundState !== st || st.proof !== im) dropImage(im);     // đã đóng hộp / chụp lại trong lúc tải
    else renderProofShot();
}

function closeRefund() {
    if (refundState && refundState.proof) dropImage(refundState.proof);
    refundState = null;
    document.getElementById("refundBox").style.display = "none";
}

async function submitRefund() {
    const st = refundState;
    if (!st) return;
    const cash = st.method === "CASH";
    const v = id => document.getElementById(id).value.trim();
    const need = (cond, text, id) => { if (cond) return false; msg("rfMsg", text); if (id) document.getElementById(id).focus(); return true; };
    if (need(v("rfName"), "Nhập tên người nhận tiền", "rfName")) return;
    if (need(PHONE_RE.test(v("rfPhone")), "Số điện thoại người nhận không hợp lệ (VD 0912345678)", "rfPhone")) return;
    // 10/12: khách đã xác thực OTP lúc lập phiếu -> người nhận hộ không bắt buộc ghi lý do
    if (!cash) {
        if (need(v("rfBank"), "Nhập ngân hàng nhận tiền", "rfBank")) return;
        if (need(/^[0-9]{4}$/.test(v("rfLast4")), "Nhập đúng 4 số cuối tài khoản nhận", "rfLast4")) return;
        if (need(v("rfHolder"), "Nhập tên chủ tài khoản nhận", "rfHolder")) return;
        if (need(/^[A-Za-z0-9._\/-]{4,60}$/.test(v("rfTxn")), "Nhập mã giao dịch chuyển khoản (4-60 ký tự chữ, số)", "rfTxn")) return;
    }
    if (need(st.proof && st.proof.status === "done",
        st.proof && st.proof.status === "uploading" ? "Đợi ảnh tải lên xong"
            : cash ? "Chụp ảnh phiếu chi đã có chữ ký người nhận" : "Chụp ảnh màn hình giao dịch chuyển khoản")) return;
    if (st.kind !== "attach" && !(await cmsConfirm("Xác nhận đã " + (cash ? "đưa tiền mặt " : "chuyển khoản ") + money(st.amount)
        + " cho " + v("rfName") + " · " + v("rfPhone") + "?"))) return;

    const form = new FormData();
    form.append("action", st.kind === "attach" ? "attachProof" : st.kind === "over" ? "refundOverpaid" : "refund");
    if (st.kind === "attach") form.append("paymentId", st.paymentId);
    else if (st.kind === "over") form.append("invoiceId", st.invoiceId);
    else form.append("id", st.id);
    form.append("methodCode", st.method);
    form.append("receiverName", v("rfName"));
    form.append("receiverPhone", v("rfPhone"));
    form.append("receiverNote", document.getElementById("rfOtherBox").hidden ? "" : v("rfOther"));
    if (!cash) {
        form.append("bankName", v("rfBank"));
        form.append("accountLast4", v("rfLast4"));
        form.append("accountHolder", v("rfHolder"));
        form.append("txnRef", v("rfTxn"));
    }
    form.append("proofToken", st.proof.token);
    form.append("proofNote", v("rfNote"));
    const ok = document.getElementById("rfOk");
    ok.disabled = true;
    try {
        const res = await postForm(form);
        st.proof = null;                    // ảnh đã gắn khoản hoàn: không xóa khi đóng hộp
        closeRefund();
        cmsToast(res.message, "ok");
        loadRefundQueue();
        loadCounts();
        if (document.getElementById("tabList").style.display !== "none") loadList();
        if (location.hash === "#modal-phieu" && st.id) openDetail(st.id);
        if (current && current.invoice.salesInvoiceId === st.invoiceId) findInvoice({ id: st.invoiceId });
        if (new URLSearchParams(location.search).get("from") === "pos") location.href = "pos.html";
    } catch (e) {
        msg("rfMsg", e.message);
    } finally {
        ok.disabled = false;
    }
}

/** Phiếu chi hoàn tiền khổ 80mm (cùng khung hóa đơn): khách ký, ghi rõ họ tên rồi chụp lại làm chứng từ */
async function printVoucher() {
    const st = refundState;
    if (!st) return;
    const name = document.getElementById("rfName").value.trim(), phone = document.getElementById("rfPhone").value.trim();
    if (!name || !PHONE_RE.test(phone)) { msg("rfMsg", "Nhập tên, SĐT người nhận trước khi in phiếu chi"); return; }
    if (storeInfo === null) {
        try {
            const r = await fetch("../../api/ban-hang/don?action=overview");
            storeInfo = r.ok ? await r.json() : {};
        } catch (e) { storeInfo = {}; }
    }
    const kv = (a, b, cls) => `<div class="bill-kv ${cls || ""}"><span>${a}</span><span>${b}</span></div>`;
    const now = new Date();
    let items = "", sums = "";
    if (st.detail && st.detail.lines.length) {
        const h = st.detail.header;
        items = `<table class="bill-items"><thead><tr><th>Hàng hoàn</th><th class="r">SL</th><th class="r">Thành tiền</th></tr></thead><tbody>`
            + st.detail.lines.map(l => `<tr class="bill-item-name"><td colspan="3">${esc(itemName(l.variantName, l.weightG))}</td></tr>
                <tr class="bill-item-nums"><td>${esc(l.grindName)} · Lô ${esc(l.lotCode)}</td><td class="r">${l.quantity}</td><td class="r">${money(l.lineValue)}</td></tr>`).join("")
            + `</tbody></table>`;
        const credit = Number(h.creditAmount || 0), before = Number(h.refundedAmount || 0) - credit;
        sums = kv("Giá trị hàng hoàn", money(h.returnValue))
            + (credit > 0 ? kv("Đã cấn trừ đơn đổi", "−" + money(credit)) : "")
            + (before > 0 ? kv("Đã hoàn trước", "−" + money(before)) : "");
    } else {
        sums = kv("Lý do", "Khách trả dư");
    }
    document.getElementById("rfVoucher").innerHTML = `
        <div class="bill-center">
          <div class="bill-store">${esc((storeInfo.storeName || "").toUpperCase())}</div>
          <div class="bill-sub">${esc(storeInfo.address || "")}</div>
          <div class="bill-sub">${storeInfo.phone ? "ĐT: " + esc(storeInfo.phone) : ""}</div>
          <div class="bill-title">PHIẾU CHI HOÀN TIỀN</div>
        </div>
        <div class="bill-meta">
          ${st.returnNo ? kv("Số phiếu", esc(st.returnNo)) : ""}
          ${kv("Đơn gốc", esc(st.invoiceNo))}
          ${kv("Ngày", now.toLocaleDateString("vi-VN") + " " + now.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" }))}
          ${kv("Người nhận", esc(name))}
          ${kv("SĐT", esc(phone))}
        </div>
        ${items}
        <div class="bill-sums">
          ${sums}
          ${kv("SỐ TIỀN HOÀN", money(st.amount), "bill-total")}
          ${kv("Hình thức", "Tiền mặt")}
        </div>
        <div class="rf-sign">
          <div><b>Người nhận tiền</b><small>Ký, ghi rõ họ tên</small></div>
          <div><b>Nhân viên chi</b><small>Ký, ghi rõ họ tên</small></div>
        </div>`;
    window.print();
}

/* ---------- Tra cứu khoản đã hoàn ---------- */
async function searchRefunds() {
    const box = document.getElementById("rhResult");
    const k = document.getElementById("rhKeyword").value.trim();
    if (k.length < 3) { box.innerHTML = '<div class="sub">Nhập ít nhất 3 ký tự</div>'; return; }
    let rows;
    try {
        rows = await getJson({ action: "refundHistory", keyword: k });
    } catch (e) {
        box.innerHTML = `<div class="order-msg" style="display:block">${esc(e.message)}</div>`;
        return;
    }
    box.innerHTML = rows.length === 0 ? '<div class="cfg-empty"><i class="bi bi-search"></i> Không tìm thấy khoản hoàn nào</div>'
        : `<table class="table rt-list"><thead><tr><th>Thời gian</th><th>Đơn, phiếu</th><th>Người nhận</th><th>Hình thức</th>
             <th class="num">Số tiền</th><th>Chứng từ</th></tr></thead><tbody>` + rows.map(p => `<tr>
              <td class="nowrap">${dt(p.paidAt)}<div class="sub">${esc(p.refundedByName || "")}</div></td>
              <td><a class="link" href="hoa-don.html?id=${p.salesInvoiceId}" target="_blank">${esc(p.invoiceNo)}</a>
                  ${p.returnNo ? `<div class="sub link rt-clickable" data-open="${p.salesReturnId}">${esc(p.returnNo)}</div>` : '<div class="sub">Hoàn thu dư</div>'}</td>
              <td>${p.hasProof ? esc(p.receiverName) + `<div class="sub">${esc(p.receiverPhone)}${p.receiverNote ? " · nhận hộ" : ""}</div>`
                  : esc(p.slipName || "") + `<div class="sub">${esc(p.slipPhone || "")}</div>`}</td>
              <td>${esc(p.methodName)}${p.bankTxnRef ? `<div class="sub">${esc(p.bankName)} ••••${esc(p.accountLast4)} · GD ${esc(p.bankTxnRef)}</div>` : ""}</td>
              <td class="num"><b>${money(p.amount)}</b></td>
              <td>${p.imageUrl ? `<a class="link" href="${esc(p.imageUrl)}" target="_blank"><i class="bi bi-image"></i> Xem ảnh</a>`
                  : p.isAuto ? '<span class="sub">Tự thối tại quầy</span>' : '<span class="text-danger">Chưa có chứng từ</span>'}</td>
            </tr>`).join("") + `</tbody></table>`;
}

/* ---------- Số đếm trên tab ---------- */
let knownWaitIds = null;       // phiếu "khách chờ tại quầy" đã biết: có phiếu mới được duyệt thì báo

async function loadCounts() {
    try {
        refundQueue = await getJson({ action: "refundQueue" });
        setRefundBadge();
        const waits = refundQueue.refunds.filter(r => r.refundPref === "WAIT").map(r => r.salesReturnId);
        if (knownWaitIds && waits.some(id => !knownWaitIds.includes(id))) {
            cmsToast("Có phiếu khách chờ tại quầy vừa được duyệt: hoàn tiền ở tab Chờ hoàn tiền", "ok");
        }
        knownWaitIds = waits;
    } catch (e) { /* bỏ qua */ }
    if (me.canResolveDefect) {
        try {
            const ab = await getJson({ action: "defects", view: "abandoned" });
            document.getElementById("dfAbCount").textContent = ab.length;
        } catch (e) { /* bỏ qua */ }
    }
    try {
        const pending = await getJson({ action: "list", status: "PENDING" });
        document.getElementById("pendingBadge").textContent = pending.length;
    } catch (e) { /* bỏ qua */ }
    if (me.canResolveDefect) {
        try {
            const defects = await getJson({ action: "defects" });
            document.getElementById("defectBadge").textContent = defects.length;
            document.getElementById("dfHoldCount").textContent = defects.length;
        } catch (e) { /* bỏ qua */ }
    }
}

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.querySelectorAll(".rt-tabs .btn").forEach(b => b.addEventListener("click", () => showTab(b.dataset.tab)));
    document.getElementById("btnSendOtp").addEventListener("click", sendOtp);
    document.getElementById("custPhone").addEventListener("keydown", e => {
        if (e.key === "Enter" && !document.getElementById("btnSendOtp").disabled) sendOtp();
    });
    document.getElementById("btnVerifyOtp").addEventListener("click", verifyOtp);
    document.getElementById("otpCode").addEventListener("keydown", e => { if (e.key === "Enter") verifyOtp(); });
    document.getElementById("custOrders").addEventListener("click", e => {
        const b = e.target.closest("[data-pick]");
        if (b) findInvoice({ id: b.dataset.pick });
    });
    document.getElementById("fType").addEventListener("change", updateForm);
    document.getElementById("itemRows").addEventListener("input", updateForm);
    document.getElementById("itemRows").addEventListener("change", updateForm);   // rời ô: chỉnh về 0..tối đa
    document.getElementById("itemRows").addEventListener("click", e => {
        const btn = e.target.closest("[data-qstep]");
        if (!btn) return;
        const [i, d] = btn.dataset.qstep.split("|").map(Number);
        const input = document.querySelector(`#itemRows input.rt-qty[data-i="${i}"]`);
        if (d > 0 && !rejectMode()) { lotMsg("Quét QR hoặc gõ mã lô in trên túi để thêm túi"); return; }
        input.value = qtyOf(i) + d;
        updateForm({ target: input, type: "change" });
    });
    document.getElementById("btnLotAdd").addEventListener("click", () => addLotCode(document.getElementById("lotCode").value, "TYPED"));
    document.getElementById("lotCode").addEventListener("keydown", e => {
        if (e.key === "Enter") { e.preventDefault(); addLotCode(e.target.value, "TYPED"); }
    });
    document.getElementById("btnLotScan").addEventListener("click", openQrScan);
    document.getElementById("qrClose").addEventListener("click", () => stopQrScan(true));
    document.getElementById("fReasonCode").addEventListener("change", onReasonChange);
    document.getElementById("fReason").addEventListener("input", updateForm);
    document.getElementById("fRefundPref").addEventListener("change", updateForm);
    document.getElementById("fManualReason").addEventListener("input", updateForm);

    // Hộp hoàn tiền + chứng từ
    document.getElementById("rfOk").addEventListener("click", submitRefund);
    document.getElementById("rfCancel").addEventListener("click", closeRefund);
    document.getElementById("rfClose").addEventListener("click", closeRefund);
    document.getElementById("rfCam").addEventListener("click", () => { camTarget = { proof: true }; startCamera(); });
    document.getElementById("rfPrint").addEventListener("click", printVoucher);
    ["rfName", "rfPhone"].forEach(id => document.getElementById(id).addEventListener("input", toggleOtherReceiver));
    document.getElementById("rfShot").addEventListener("click", e => {
        const img = e.target.closest("img");
        if (img) window.open(img.src, "_blank");
    });
    document.getElementById("btnRhSearch").addEventListener("click", searchRefunds);
    document.getElementById("rhKeyword").addEventListener("keydown", e => { if (e.key === "Enter") searchRefunds(); });

    // Bước 3: đánh giá, ghi chú, chụp ảnh
    const bagList = document.getElementById("bagList");
    bagList.addEventListener("click", e => {
        const ev = e.target.closest("[data-ev]");
        if (ev) { const [b, key, v] = ev.dataset.ev.split("|"); setEval(Number(b), key, v === "1"); return; }
        const shot = e.target.closest("[data-shoot]");
        if (shot) { const [b, key] = shot.dataset.shoot.split("|"); openCamera(Number(b), key); return; }
        const all = e.target.closest("[data-shootall]");
        if (all) {
            const next = nextMissing(Number(all.dataset.shootall), null);
            if (next && next.bag === Number(all.dataset.shootall)) openCamera(next.bag, next.key);
            else cmsToast("Túi này đã đủ ảnh", "ok");
            return;
        }
        const ok = e.target.closest("[data-allok]");
        if (ok) { allOk(Number(ok.dataset.allok)); return; }
        const head = e.target.closest("[data-togglebag]");
        if (head) { toggleBag(Number(head.dataset.togglebag)); return; }
        const zoom = e.target.closest("[data-zoom]");
        if (zoom) window.open(zoom.dataset.zoom, "_blank");
    });
    bagList.addEventListener("input", e => {
        const n = e.target.closest("[data-note]");
        if (!n) return;
        const [b, key] = n.dataset.note.split("|");
        bags[Number(b)].note[key] = n.value;
        const bag = bags[Number(b)];
        const p = bagProgress(bag);
        const card = n.closest(".bag-card");
        const st = bagStatus(p);
        ["ok", "defect", "blocked"].forEach(c => card.classList.toggle(c, st.cls === c));
        card.querySelector(".bag-badge").textContent = st.text;
        updateForm();
    });

    // Hộp chụp ảnh
    document.getElementById("camShot").addEventListener("click", shoot);
    document.getElementById("camClose").addEventListener("click", closeCamera);
    document.getElementById("camFile").addEventListener("change", e => { pickFile(e.target.files[0]); e.target.value = ""; });
    document.addEventListener("keydown", e => {
        if (document.getElementById("camBox").style.display === "none") return;
        if (e.key === "Escape") closeCamera();
        if ((e.key === " " || e.key === "Enter") && camStream && !e.target.closest("button, label, input")) {
            e.preventDefault();
            shoot();
        }
    });

    document.getElementById("btnSubmit").addEventListener("click", () => submit("create"));
    document.getElementById("rtSteps").addEventListener("click", e => {
        const li = e.target.closest("li[data-step]");
        if (li && !li.classList.contains("disabled")) goStep(Number(li.dataset.step));
    });
    document.getElementById("btnReject").addEventListener("click", () => {
        document.getElementById("rejectBox").style.display = "";
        rebuildBags();                              // từ chối: mở nút + (nhãn rách không quét được vẫn ghi nhận)
        document.getElementById("fRejectReason").focus();
    });
    document.getElementById("btnRejectCancel").addEventListener("click", () => {
        document.getElementById("rejectBox").style.display = "none";
        rebuildBags();
        updateForm();
    });
    document.getElementById("btnRejectOk").addEventListener("click", () => submit("reject"));

    // Đổi bộ lọc: về trang đầu. Tải lại sau thao tác (duyệt, hoàn tiền...) thì giữ trang đang xem
    document.getElementById("btnList").addEventListener("click", () => { listPage = 1; loadList(); });
    document.getElementById("lKeyword").addEventListener("keydown", e => { if (e.key === "Enter") { listPage = 1; loadList(); } });
    document.getElementById("lChannel").addEventListener("change", () => { listPage = 1; loadList(); });
    document.getElementById("lType").addEventListener("change", () => { listPage = 1; renderList(); });
    document.getElementById("lQuick").addEventListener("click", e => {
        const b = e.target.closest("button[data-status]");
        if (!b) return;
        listStatus = b.dataset.status;
        listPage = 1;
        renderList();
    });
    document.getElementById("lPrev").addEventListener("click", () => { listPage--; renderList(); });
    document.getElementById("lNext").addEventListener("click", () => { listPage++; renderList(); });
    let fitTimer = null;
    window.addEventListener("resize", () => { clearTimeout(fitTimer); fitTimer = setTimeout(refitList, 200); });
    document.getElementById("dBody").addEventListener("click", e => {
        const im = e.target.closest("img[data-lb]");
        if (im) openLightbox(Number(im.dataset.lb));
    });
    document.getElementById("lbClose").addEventListener("click", closeLightbox);
    document.getElementById("dfQuick").addEventListener("click", e => {
        const b = e.target.closest("button[data-view]");
        if (!b) return;
        defectView = b.dataset.view;
        loadDefects();
    });
    document.getElementById("rsOk").addEventListener("click", resolveDefect);
    document.getElementById("tabRefund").addEventListener("click", e => {
        const pay = e.target.closest("[data-rq], [data-over]");
        if (pay) { refundFromQueue(pay); return; }
        const slip = e.target.closest("[data-slip]");
        if (slip) openSlipAction(refundQueue.pickups[Number(slip.dataset.slip)], slip.dataset.decision);
    });
    document.getElementById("defectRows").addEventListener("click", e => {
        const slip = e.target.closest("[data-slip]");
        if (slip) openSlipAction(abandonedRows[Number(slip.dataset.slip)], slip.dataset.decision);
    });
    document.getElementById("rsCheck").addEventListener("change", e => { document.getElementById("rsOk").disabled = !e.target.checked; });
    document.getElementById("rsCancel").addEventListener("click", closeResolve);
    document.getElementById("rsClose").addEventListener("click", closeResolve);
    document.getElementById("rsNote").addEventListener("keydown", e => {
        if (e.key === "Enter" && (e.ctrlKey || e.metaKey)) resolveDefect();
    });
    document.addEventListener("keydown", e => {
        if (e.key === "Escape" && document.getElementById("resolveBox").style.display !== "none") closeResolve();
        if (e.key === "Escape" && document.getElementById("refundBox").style.display !== "none"
            && document.getElementById("camBox").style.display === "none") closeRefund();
    });
    document.getElementById("lbPrev").addEventListener("click", () => openLightbox(lbIndex - 1));
    document.getElementById("lbNext").addEventListener("click", () => openLightbox(lbIndex + 1));
    document.getElementById("lightbox").addEventListener("click", e => { if (e.target.id === "lightbox") closeLightbox(); });
    document.addEventListener("keydown", e => {
        if (document.getElementById("lightbox").style.display === "none") return;
        if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); closeLightbox(); }
        if (e.key === "ArrowLeft") openLightbox(lbIndex - 1);
        if (e.key === "ArrowRight") openLightbox(lbIndex + 1);
    }, true);
    window.addEventListener("hashchange", () => { if (location.hash !== "#modal-phieu") closeLightbox(); });
    document.body.addEventListener("click", e => {
        const open = e.target.closest("[data-open]");
        if (open) openDetail(open.dataset.open);
        const act = e.target.closest("button[data-act]");
        if (act) detailAction(act);
        const rs = e.target.closest("button[data-resolve]");
        if (rs) openResolve(Number(rs.dataset.resolve), rs.dataset.decision);
    });
    // Nút đóng là link href="#": bỏ :target nên hộp thoại tự đóng (CSS .modal:target)
    window.addEventListener("beforeunload", closeCamera);
}

document.addEventListener("DOMContentLoaded", async () => {
    bindEvents();
    try {
        me = await getJson({ action: "me" });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    if (!me.canCounter && !me.canRequest && !me.canApprove) {
        msg("pageMsg", "Tài khoản không có quyền đổi / trả hàng");
        return;
    }
    if (me.canResolveDefect) document.getElementById("tabDefectBtn").style.display = "";
    loadCounts();
    setInterval(() => { if (!document.hidden) loadCounts(); }, 30000);              // phiếu khách chờ được chủ duyệt từ xa: báo trong 30 giây
    renderSteps();
    watchSticky();

    // Mở từ trang hóa đơn: ?invoice=<id>  |  mở thẳng phiếu: ?return=<id>
    const params = new URLSearchParams(location.search);
    if (params.get("invoice")) pendingInvoiceId = params.get("invoice");   // mở sau khi khách xác thực OTP
    loadUnlock();
    if (params.get("return")) { showTab("tabList"); openDetail(params.get("return")); }
    // Màn bán hàng vừa xác nhận đơn đổi còn dư tiền hàng trả: làm phiếu chi hoàn tiền mặt ngay
    if (params.get("refund")) {
        showTab("tabRefund");
        openRefundForReturn(Number(params.get("refund")), "CASH");
    }
});