/* =====================================================================
   TRANG ĐỔI / TRẢ HÀNG (longdtta001785)
   169 hoàn/đổi tại quầy · 181 yêu cầu sau rời cửa hàng · 182 kiểm bao bì từng túi + ảnh · 183 từ chối
   184 lịch sử + cảnh báo · 185 danh sách · 186 duyệt · 187 hoàn tiền · 188 hàng lỗi
   API: ../../api/doi-tra (SalesReturnController)

   Kiểm bao bì (06/12): mỗi túi 10 tiêu chí (danh sách lấy từ server, SalesReturnDAO.CRITERIA)
     PHOTO: 1 ảnh riêng cho tiêu chí · TEXT: không đạt thì ghi điểm khác lạ · AUTO: còn hạn bán, hệ thống tính
     Ảnh upload ngay khi chụp (action=uploadImage) -> token; tạo phiếu chỉ gửi token.
   ===================================================================== */

const API_RETURN = "../../api/doi-tra";

let me = {};              // {canCounter, canRequest, canApprove, canResolveDefect}
let current = null;       // {invoice, items, returns, rejectedCount, criteria}
let bagState = {};        // "allocationId-n" -> {allocationId, n, ok:{}, note:{}, img:{key:{token,url,status}}}
let bags = [];            // danh sách túi theo thứ tự hiển thị (tham chiếu tới bagState)
let camStream = null;
let camTarget = null;     // {bag, key}

const CHANNEL_TEXT = { COUNTER: "Tại quầy", AFTER_LEAVE: "Sau khi rời cửa hàng" };
const TYPE_TEXT = { RETURN: "Trả hàng", EXCHANGE: "Đổi hàng" };
const STATUS_TEXT = { PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };
const DEFECT_TEXT = { HOLD: "Đang giữ", DISPOSED: "Đã xuất hủy", RELEASED: "Đã trả về bán" };
const CRITERIA_LABEL = {
    lotMatch: "Đúng mã lô", labelLegible: "Nhãn còn đọc rõ", shelfLife: "Còn hạn bán",
    tamperSeal: "Tem niêm phong", heatSeal: "Đường hàn miệng túi", zipClosed: "Khóa zip",
    bodyIntact: "Thân túi", valveIntact: "Van một chiều", noOdor: "Ẩm, bẩn, mùi lạ", weightOk: "Khối lượng"
};
const LEGACY_CHECK = { tearNotch: "Mép xé, zip", body: "Thân túi", seal: "Đường ép nhiệt", valve: "Van một chiều" };

/* ---------- Tiện ích ---------- */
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
function dateOnly(iso) { return iso ? new Date(iso).toLocaleDateString("vi-VN") : ""; }
function msg(id, text, ok) {
    const box = document.getElementById(id);
    box.textContent = text || "";
    box.style.display = text ? "block" : "none";
    box.classList.toggle("msg-ok", !!ok);
}
function criteria() { return current ? current.criteria : []; }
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
    if (!res.ok) throw new Error(data.error || ("Lỗi " + res.status));
    return data;
}

/* =====================================================================
   TAB
   ===================================================================== */
function showTab(id) {
    ["tabCreate", "tabList", "tabDefect"].forEach(t => {
        document.getElementById(t).style.display = t === id ? "" : "none";
    });
    document.querySelectorAll(".rt-tabs .btn").forEach(b => b.classList.toggle("active", b.dataset.tab === id));
    if (id === "tabList") loadList();
    if (id === "tabDefect") loadDefects();
    if (id !== "tabCreate") closeCamera();
}

/* =====================================================================
   [184] TÌM ĐƠN GỐC
   ===================================================================== */
async function findInvoice(params) {
    msg("findMsg", "");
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
    document.getElementById("invNo").value = current.invoice.invoiceNo;
    renderInvoice();
    document.getElementById("formBox").style.display = "";
}

function renderInvoice() {
    const inv = current.invoice;
    const minutes = inv.minutesSince;
    const since = minutes < 60 ? minutes + " phút" : minutes < 1440 ? Math.floor(minutes / 60) + " giờ"
        : Math.floor(minutes / 1440) + " ngày";
    document.getElementById("iNo").innerHTML = `<a class="link" href="longdtta001782.html?id=${inv.salesInvoiceId}" target="_blank" title="Mở chi tiết hóa đơn">${esc(inv.invoiceNo)} <i class="bi bi-box-arrow-up-right"></i></a>`;
    document.getElementById("iInfo").textContent = "Xác nhận lúc " + dt(inv.confirmedAt) + ", " + since + " trước · Tổng "
        + money(inv.totalAmount) + " · Đã thu thực tế " + money(inv.paidAmount);

    let warn = "";
    if (inv.orderStatus !== "COMPLETED") warn += `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn ${inv.orderStatus === "CANCELLED" ? "đã hủy" : "chưa xác nhận"}, không đổi / trả được.</span></div>`;
    else if (!inv.afterLeaveAllowed) warn += `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn đã quá ${inv.maxDays} ngày, không nhận đổi / trả.</span></div>`;
    if (current.rejectedCount > 0) {
        warn += `<div class="rt-warn"><i class="bi bi-exclamation-triangle"></i><span>Đơn này đã từng bị từ chối đổi / trả ${current.rejectedCount} lần. Xem lịch sử bên dưới trước khi xử lý.</span></div>`;
    }
    document.getElementById("iWarn").innerHTML = warn;

    document.getElementById("iHistory").innerHTML = current.returns.length === 0 ? ""
        : `<div class="sub" style="margin-top: 8px"><b>Lịch sử đổi / trả</b></div>` + current.returns.map(r => `
            <div class="sub rt-clickable" data-open="${r.salesReturnId}">
              ${esc(r.returnNo)} · ${CHANNEL_TEXT[r.channel]} · ${TYPE_TEXT[r.requestType]} ·
              <span class="rt-status-${r.status}">${STATUS_TEXT[r.status]}</span> · ${dt(r.createdAt)} · ${esc(r.reason)}
              ${r.reviewNote ? " · Ghi chú: " + esc(r.reviewNote) : ""}
            </div>`).join("");

    // Kênh được phép
    const channel = document.getElementById("fChannel");
    channel.options[0].disabled = !(inv.counterAllowed && me.canCounter);
    channel.options[1].disabled = !(inv.afterLeaveAllowed && me.canRequest);
    channel.value = !channel.options[0].disabled ? "COUNTER" : "AFTER_LEAVE";
    document.getElementById("channelHint").textContent = inv.counterAllowed
        ? "Còn trong " + inv.counterMinutes + " phút sau xác nhận: nhân viên hoàn ngay tại quầy."
        : "Quá " + inv.counterMinutes + " phút: chỉ tạo yêu cầu gửi chủ cửa hàng duyệt.";

    document.getElementById("itemRows").innerHTML = current.items.map((it, i) => `
        <tr>
          <td>${esc(it.productName)} · ${esc(it.variantName)}<div class="sub">${it.weightG}g · ${esc(it.grindName)}</div></td>
          <td>${esc(it.lotCode)}<div class="sub">HSD ${dateOnly(it.expiryDate)}</div></td>
          <td class="num">${money(it.unitPrice)}</td>
          <td class="num">${it.soldQty}</td>
          <td class="num">${it.returnedQty}</td>
          <td class="num">${it.pendingQty}</td>
          <td class="num">${it.returnableQty > 0
                ? `<input class="rt-qty" type="number" inputmode="numeric" min="0" max="${it.returnableQty}" step="1"
                          value="0" data-i="${i}" title="Tối đa ${it.returnableQty} túi" />`
                : `<span class="sub">Đã trả hết</span>`}</td>
        </tr>`).join("");
    rebuildBags();
    updateForm();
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
        for (let n = 1; n <= q; n++) {
            const key = it.allocationId + "-" + n;
            if (!bagState[key]) bagState[key] = { allocationId: it.allocationId, item: it, n: n, ok: {}, note: {}, img: {} };
            keep[key] = true;
            bags.push(bagState[key]);
        }
    });
    Object.keys(bagState).forEach(key => {
        if (keep[key]) return;
        Object.values(bagState[key].img).forEach(dropImage);
        delete bagState[key];
    });
    // Không đổi số túi thì không vẽ lại (rời ô số lượng bằng cú bấm vào nút trong thẻ túi vẫn ăn)
    if (before !== bags.map(x => x.allocationId + "-" + x.n).join(",") || !document.querySelector(".bag-card")) renderBags();
}

function autoOk(bag) { return Number(bag.item.daysLeft) >= Number(current.invoice.minShelfDays); }

function evalOf(bag, c) { return c.mode === "AUTO" ? autoOk(bag) : bag.ok[c.key]; }

/** {done, total, missing, failed} của 1 túi */
function bagProgress(bag) {
    let done = 0, failed = 0;
    criteria().forEach(c => {
        const v = evalOf(bag, c);
        if (v === false) failed++;
        if (c.mode === "AUTO") { done++; return; }
        if (v === undefined) return;
        if (c.mode === "PHOTO" && !(bag.img[c.key] && bag.img[c.key].status === "done")) return;
        if (c.mode === "TEXT" && v === false && !(bag.note[c.key] || "").trim()) return;
        done++;
    });
    return { done: done, total: criteria().length, failed: failed };
}

function bagLabel(bag) {
    return "Túi " + (bags.indexOf(bag) + 1);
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

function bagHtml(bag, b) {
    const it = bag.item;
    const p = bagProgress(bag);
    const complete = p.done === p.total;
    const cls = complete ? (p.failed ? "defect" : "ok") : "";
    const badge = complete ? (p.failed ? "Hàng lỗi · " + p.failed + " mục không đạt" : "Bán lại được")
        : "Còn " + (p.total - p.done) + "/" + p.total + " mục";
    let lastGroup = "";
    const rows = criteria().map(c => {
        const v = evalOf(bag, c);
        const group = c.group !== lastGroup ? esc(c.group) : "";
        lastGroup = c.group;
        let ev, proof;
        if (c.mode === "AUTO") {
            ev = `<span class="auto-chip ${v ? "ok" : "fail"}"><i class="bi ${v ? "bi-check-circle" : "bi-x-circle"}"></i>${v ? "Đạt" : "Không đạt"}</span>`;
            proof = `<span class="sub">Còn ${it.daysLeft} ngày đến HSD, cần tối thiểu ${current.invoice.minShelfDays} ngày</span>`;
        } else {
            ev = `<div class="seg">
                    <button type="button" class="${v === true ? "on-ok" : ""}" data-ev="${b}|${c.key}|1"><i class="bi bi-check-lg"></i>Đạt</button>
                    <button type="button" class="${v === false ? "on-fail" : ""}" data-ev="${b}|${c.key}|0"><i class="bi bi-x-lg"></i>Không đạt</button>
                  </div>`;
            if (c.mode === "PHOTO") {
                const im = bag.img[c.key];
                proof = !im ? `<button type="button" class="btn-shot" data-shoot="${b}|${c.key}"><i class="bi bi-camera"></i> Chụp ảnh</button>`
                    : `<span class="shot"><img src="${esc(im.url)}" alt="${esc(c.label)}" data-zoom="${esc(im.url)}" />
                         <span class="shot-state ${im.status === "error" ? "err" : ""}">${im.status === "uploading" ? "Đang tải lên"
                            : im.status === "error" ? "Lỗi tải lên" : "Đã lưu"}</span>
                         <button type="button" class="btn btn-sm" data-shoot="${b}|${c.key}" title="Chụp lại"><i class="bi bi-arrow-repeat"></i></button></span>`;
            } else {
                proof = `<input type="text" maxlength="200" data-note="${b}|${c.key}" value="${esc(bag.note[c.key] || "")}"
                           placeholder="${v === false ? "Ghi điểm khác lạ: ẩm, mốc, mùi lạ..." : "Không đạt thì ghi điểm khác lạ"}"
                           ${v === false ? "" : "disabled"} />`;
            }
        }
        return `<tr class="${v === false ? "fail" : ""}">
                  <td class="c-group">${group}</td>
                  <td class="c-label"><b>${esc(c.label)}</b><div class="sub">${esc(c.hint)}</div></td>
                  <td class="c-eval">${ev}</td>
                  <td class="c-proof">${proof}</td>
                </tr>`;
    }).join("");
    return `<div class="bag-card ${cls}" data-bag="${b}">
        <div class="bag-head">
          <div><span class="bag-name">Túi ${b + 1} · ${esc(it.productName)} · ${esc(it.variantName)}</span>
               <div class="sub">${it.weightG}g · ${esc(it.grindName)} · Lô ${esc(it.lotCode)} · HSD ${dateOnly(it.expiryDate)}</div></div>
          <div class="bag-tools">
            <span class="bag-badge">${badge}</span>
            <button type="button" class="btn btn-sm" data-allok="${b}"><i class="bi bi-check2-all"></i> Tất cả đạt</button>
            <button type="button" class="btn btn-sm btn-primary" data-shootall="${b}"><i class="bi bi-camera"></i> Chụp lần lượt</button>
          </div>
        </div>
        <table class="bag-table"><tbody>${rows}</tbody></table>
      </div>`;
}

function setEval(b, key, value) {
    const bag = bags[b];
    bag.ok[key] = value;
    renderBag(bag);
    updateForm();
}

function allOk(b) {
    const bag = bags[b];
    criteria().forEach(c => { if (c.mode !== "AUTO") bag.ok[c.key] = true; });
    renderBag(bag);
    updateForm();
}

/* =====================================================================
   [182] CHỤP ẢNH TIÊU CHÍ: webcam hoặc chọn ảnh, nén JPEG, upload ngay
   Trình duyệt chỉ cho mở webcam trên https hoặc localhost; không mở được thì chọn ảnh từ máy.
   ===================================================================== */
function nextMissing(fromBag, fromKey) {
    const photoKeys = criteria().filter(c => c.mode === "PHOTO").map(c => c.key);
    let started = fromKey === null;
    for (let b = fromBag; b < bags.length; b++) {
        for (const key of photoKeys) {
            if (!started) { if (key === fromKey) started = true; continue; }
            if (!bags[b].img[key]) return { bag: b, key: key };
        }
        started = true;
    }
    return null;
}

async function openCamera(b, key) {
    camTarget = { bag: b, key: key };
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
    const c = crit(camTarget.key);
    const bag = bags[camTarget.bag];
    document.getElementById("camTitle").textContent = bagLabel(bag) + " · " + c.label;
    document.getElementById("camHint").textContent = c.hint + " · Lô " + bag.item.lotCode;
    let left = 0;
    bags.forEach(x => criteria().forEach(cc => { if (cc.mode === "PHOTO" && !x.img[cc.key]) left++; }));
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
    const { bag: b, key } = camTarget;
    uploadImage(bags[b], key, blob);
    const next = nextMissing(b, key);
    if (next) {
        camTarget = next;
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
    document.getElementById("customerBox").style.display = afterLeave ? "" : "none";
    document.getElementById("btnReject").style.display = afterLeave && me.canRequest && inv.orderStatus === "COMPLETED" ? "" : "none";
    document.getElementById("rtStep3").style.display = afterLeave ? "" : "none";
    if (!afterLeave) closeCamera();
    if (!afterLeave) document.getElementById("rejectBox").style.display = "none";

    const s = stepState();
    document.getElementById("rtSummary").innerHTML = `
        <div><small>Bán lại được</small><b>${s.resalable} túi</b></div>
        <div><small>Hàng lỗi</small><b>${s.defective} túi</b></div>
        <div><small>Chưa kiểm xong</small><b>${s.bags - s.checked} túi</b></div>
        <div><small>${exchange ? (creditNow ? "Cấn trừ vào đơn đổi tối đa" : "Hoàn sau khi chủ duyệt")
                     : afterLeave ? "Tiền hoàn dự kiến, chủ duyệt rồi hoàn" : "Tiền mặt trả lại khách"}</small>
             <b class="money-big">${money(Math.min(s.total, Number(inv.paidAmount)))}</b></div>`;

    const submit = document.getElementById("btnSubmit");
    submit.innerHTML = exchange ? '<i class="bi bi-arrow-left-right"></i> Lập đơn đổi'
        : afterLeave ? (me.canApprove ? "Duyệt luôn và hoàn hàng về kho" : "Gửi yêu cầu cho chủ duyệt")
        : "Xác nhận hoàn tại quầy";
    submit.disabled = !canAct || s.bags === 0 || s.checked < s.bags || (afterLeave && s.uploading > 0);
    submit.title = s.uploading && afterLeave ? "Đang tải ảnh lên" : s.checked < s.bags ? "Kiểm xong tất cả túi ở bước 3" : "";
    renderSteps();
}

/* =====================================================================
   THANH 4 BƯỚC: 1 Tra đơn · 2 Chọn túi trả · 3 Kiểm bao bì · 4 Xác nhận
   ===================================================================== */
function stepState() {
    const s = { step: 1, bags: bags.length, total: 0, checked: 0, resalable: 0, defective: 0, uploading: 0, photos: 0 };
    if (!current) return s;
    const counter = isCounter();
    bags.forEach(bag => {
        s.total += Number(bag.item.unitPrice);
        if (counter) { s.checked++; s.resalable++; return; }     // tại quầy: không kiểm, nhập lại bán được
        const p = bagProgress(bag);
        if (p.done === p.total) {
            s.checked++;
            if (p.failed) s.defective++; else s.resalable++;
        }
        Object.values(bag.img).forEach(im => {
            if (im.status === "uploading") s.uploading++;
            if (im.status === "done") s.photos++;
        });
    });
    s.step = s.bags === 0 ? 2 : s.checked < s.bags ? 3 : 4;
    s.counter = counter;
    return s;
}

function renderSteps() {
    const s = stepState();
    const afterLeave = current && document.getElementById("fChannel").value === "AFTER_LEAVE";
    document.getElementById("st1").textContent = current ? current.invoice.invoiceNo : "Nhập / quét mã hóa đơn";
    document.getElementById("st2").textContent = s.bags ? s.bags + " túi · " + money(s.total) : "Chưa chọn";
    document.getElementById("st3").textContent = s.counter ? "Không cần, khách còn tại quầy"
        : s.bags ? s.checked + "/" + s.bags + " túi · " + s.photos + " ảnh" : "10 tiêu chí mỗi túi";
    document.getElementById("st4").textContent = afterLeave && me.canApprove ? "Chủ duyệt luôn, rồi hoàn tiền"
        : afterLeave ? "Gửi chủ duyệt" : "Hoàn / đổi ngay tại quầy";
    document.querySelectorAll("#rtSteps li").forEach(li => {
        const n = Number(li.dataset.step);
        const skip = n === 3 && !!s.counter;
        li.classList.toggle("active", n === s.step);
        li.classList.toggle("done", n < s.step && !skip);
        li.classList.toggle("skip", skip);
        li.classList.toggle("disabled", n > 1 && !current);
    });
}

function goStep(n) {
    if (n > 1 && !current) return;
    if (n === 3 && isCounter()) n = 4;          // tại quầy: không có bước kiểm bao bì
    const target = document.getElementById("rtStep" + n);
    target.scrollIntoView({ behavior: "smooth", block: "start" });
    if (n === 1) document.getElementById("invNo").focus();
    if (n === 2) { const q = document.querySelector("#itemRows input.rt-qty"); if (q) q.focus({ preventScroll: true }); }
    if (n === 4) document.getElementById("fReason").focus({ preventScroll: true });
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
    ["fCustomerName", "fCustomerPhone", "fReason", "fRejectReason"].forEach(id => { document.getElementById(id).value = ""; });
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
    const counter = channel === "COUNTER";
    form.append("bags", bags.map(bag => {
        const q = new URLSearchParams({ a: bag.allocationId });
        if (counter) return q.toString();       // tại quầy: chỉ gửi túi, không kết quả kiểm
        criteria().forEach(c => {
            if (c.mode === "AUTO") return;
            if (bag.ok[c.key] !== undefined) q.append(c.key, bag.ok[c.key] ? "1" : "0");
            if (c.mode === "TEXT" && bag.ok[c.key] === false && bag.note[c.key]) q.append(c.key + "_note", bag.note[c.key].trim());
            const im = bag.img[c.key];
            if (im && im.status === "done") q.append(c.key + "_img", im.token);
        });
        return q.toString();
    }).join("\n"));
    if (channel === "AFTER_LEAVE") {
        form.append("customerName", document.getElementById("fCustomerName").value);
        form.append("customerPhone", document.getElementById("fCustomerPhone").value);
    }
    return form;
}

async function submit(action) {
    msg("submitMsg", "");
    const channel = document.getElementById("fChannel").value;
    const s = stepState();
    let reason;
    if (action === "reject") {
        reason = document.getElementById("fRejectReason").value.trim();
        if (!reason) { msg("submitMsg", "Nhập lý do từ chối"); document.getElementById("fRejectReason").focus(); return; }
        if (s.photos === 0) { msg("submitMsg", "Chụp ít nhất 1 ảnh bằng chứng ở bước 3"); goStep(3); return; }
    } else {
        reason = document.getElementById("fReason").value.trim();
        if (!reason) { msg("submitMsg", "Nhập lý do khách đổi / trả"); document.getElementById("fReason").focus(); return; }
    }
    if (s.uploading && channel !== "COUNTER") { msg("submitMsg", "Đợi tải xong " + s.uploading + " ảnh"); return; }

    const refund = money(Math.min(s.total, Number(current.invoice.paidAmount)));
    const exchange = document.getElementById("fType").value === "EXCHANGE";
    const question = action === "reject"
        ? "Ghi nhận từ chối đổi / trả cho đơn này? Đơn sẽ bị gắn cờ cảnh báo."
        : exchange
            ? "Lập phiếu đổi " + s.bags + " túi và mở đơn đổi ở màn bán hàng?"
              + (channel === "COUNTER" || me.canApprove ? " Hàng trả nhập lại kho ngay, tiền hàng trả cấn trừ vào đơn đổi."
                 : " Phiếu chờ chủ duyệt, khách trả đủ đơn đổi.")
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
            location.href = "longdtta00178.html?open=" + res.newInvoiceId;
            return;
        }
        await findInvoice({ id: current.invoice.salesInvoiceId });
        loadCounts();
        if (res.autoApproved) openDetail(res.id);      // chủ tự duyệt -> mở phiếu để chọn cách hoàn tiền
    } catch (e) {
        msg("submitMsg", e.message);
        updateForm();
    } finally {
        buttons.forEach(b => { if (b.id !== "btnSubmit") b.disabled = false; });
    }
}

/* =====================================================================
   [185] DANH SÁCH PHIẾU
   ===================================================================== */
async function loadList() {
    let rows;
    try {
        rows = await getJson({
            action: "list",
            status: document.getElementById("lStatus").value,
            channel: document.getElementById("lChannel").value,
            keyword: document.getElementById("lKeyword").value.trim()
        });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    document.getElementById("listRows").innerHTML = rows.length === 0
        ? '<tr><td colspan="7" class="muted">Không có phiếu.</td></tr>'
        : rows.map(r => `
        <tr class="rt-clickable" data-open="${r.salesReturnId}">
          <td><b>${esc(r.returnNo)}</b><div class="sub">${dt(r.createdAt)} · ${esc(r.createdByName)}</div></td>
          <td>${esc(r.invoiceNo)}${r.newInvoiceNo ? `<div class="sub">Đơn mới ${esc(r.newInvoiceNo)}</div>` : ""}</td>
          <td>${CHANNEL_TEXT[r.channel]}<div class="sub">${TYPE_TEXT[r.requestType]}</div></td>
          <td>${esc(r.customerName || "")}<div class="sub">${esc(r.customerPhone || "")}</div></td>
          <td class="num">${money(r.returnValue)}</td>
          <td class="num">${money(r.refundedAmount)}</td>
          <td><span class="rt-status-${r.status}">${STATUS_TEXT[r.status]}</span>
              ${r.defectHoldLines > 0 ? '<div class="sub">Có hàng lỗi chờ xử lý</div>' : ""}</td>
        </tr>`).join("");
}

/* =====================================================================
   [184] [186] [187] CHI TIẾT PHIẾU + THAO TÁC CỦA CHỦ
   ===================================================================== */
async function openDetail(id) {
    let d;
    try {
        d = await getJson({ action: "detail", id: id });
    } catch (e) {
        alert(e.message);
        return;
    }
    const h = d.header;
    document.getElementById("dNo").textContent = h.returnNo;
    const checklist = h.checklist ? JSON.parse(h.checklist) : null;
    const legacy = checklist && checklist.tearNotch !== undefined;     // phiếu cũ: 4 mục kiểm cho cả phiếu

    let html = `
      <div class="kv"><span>Đơn gốc</span><span>${esc(h.invoiceNo)}</span></div>
      ${h.newInvoiceNo ? `<div class="kv"><span>Đơn đổi</span><span>${h.newInvoiceStatus === "DRAFT"
            ? `<a class="link" href="longdtta00178.html?open=${h.newInvoiceId}">${esc(h.newInvoiceNo)}</a> · Đang lập`
            : `<a class="link" href="longdtta001782.html?id=${h.newInvoiceId}" target="_blank">${esc(h.newInvoiceNo)}</a> · `
              + (h.newInvoiceStatus === "COMPLETED" ? "Đã xác nhận" : "Đã hủy")}</span></div>` : ""}
      <div class="kv"><span>Kênh / loại</span><span>${CHANNEL_TEXT[h.channel]} · ${TYPE_TEXT[h.requestType]}</span></div>
      <div class="kv"><span>Trạng thái</span><span class="rt-status-${h.status}">${STATUS_TEXT[h.status]}</span></div>
      <div class="kv"><span>Lập</span><span>${dt(h.createdAt)} · ${esc(h.createdByName)}</span></div>
      ${h.reviewedAt ? `<div class="kv"><span>Xử lý</span><span>${dt(h.reviewedAt)} · ${esc(h.reviewedByName || "")}</span></div>` : ""}
      <div class="kv"><span>${h.status === "REJECTED" && !h.reviewNote ? "Lý do từ chối" : "Lý do"}</span><span>${esc(h.reason)}</span></div>
      ${h.reviewNote ? `<div class="kv"><span>${h.status === "REJECTED" ? "Lý do từ chối" : "Ghi chú duyệt"}</span><span>${esc(h.reviewNote)}</span></div>` : ""}
      ${h.customerName ? `<div class="kv"><span>Khách</span><span>${esc(h.customerName)} · ${esc(h.customerPhone || "")}</span></div>` : ""}
      ${legacy ? `<div class="kv"><span>Kiểm tra bao bì</span><span>${Object.keys(LEGACY_CHECK)
            .map(k => `<i class="bi ${checklist[k] ? "bi-check-circle text-success" : "bi-x-circle text-danger"}"></i> ${LEGACY_CHECK[k]}`).join(" · ")}</span></div>` : ""}
      <div class="kv"><span>Giá trị hàng trả</span><span>${money(h.returnValue)}</span></div>
      ${Number(h.creditAmount) > 0 ? `<div class="kv"><span>Đã cấn trừ vào đơn đổi</span><span>${money(h.creditAmount)}</span></div>` : ""}
      <div class="kv"><span>Đã hoàn tiền</span><span>${money(Number(h.refundedAmount) - Number(h.creditAmount || 0))}</span></div>
      ${h.status === "APPROVED" && Number(h.refundableAmount) > 0
        ? `<div class="kv"><span>Còn phải hoàn</span><b id="dRefundable">${money(h.refundableAmount)}</b></div>` : ""}`;

    if (d.lines.length) {
        html += `<table class="table table-sm"><thead><tr><th>Hàng</th><th>Lô</th><th class="num">SL</th><th>Tình trạng</th></tr></thead><tbody>`
            + d.lines.map(l => `
              <tr>
                <td>${esc(l.variantName)}<div class="sub">${l.weightG}g · ${esc(l.grindName)} · ${money(l.unitPrice)}</div></td>
                <td>${esc(l.lotCode)}${l.otherDefectReports > 0
                    ? `<div class="sub text-danger"><i class="bi bi-exclamation-triangle"></i> Lô này còn ${l.otherDefectReports} phiếu khác báo lỗi</div>` : ""}</td>
                <td class="num">${l.quantity}</td>
                <td>${l.itemCondition === "DEFECTIVE" ? "Hàng lỗi" + (l.defectNote ? `<div class="sub">${esc(l.defectNote)}</div>` : "")
                    + (l.defectStatus ? `<div class="sub">${DEFECT_TEXT[l.defectStatus]}</div>` : "") : "Bán lại được"}</td>
              </tr>`).join("") + `</tbody></table>`;
    }
    if (d.images.length) {
        const lineNo = {};
        d.lines.forEach((l, i) => { lineNo[l.returnLineId] = l; });
        html += `<div class="rt-thumbs">` + d.images.map(img => {
            const l = lineNo[img.returnLineId];
            const cap = [l ? l.lotCode + (l.itemCondition === "DEFECTIVE" ? " lỗi" : "") : "",
                         img.bagNo ? "Túi " + img.bagNo : "",
                         img.criterionKey ? (CRITERIA_LABEL[img.criterionKey] || img.criterionKey) : ""].filter(Boolean).join(" · ");
            return `<figure><a href="${esc(img.imageUrl)}" target="_blank"><img src="${esc(img.imageUrl)}" alt="Ảnh bằng chứng" /></a>
                      ${cap ? `<figcaption>${esc(cap)}</figcaption>` : ""}</figure>`;
        }).join("") + `</div>`;
    }
    if (d.refunds.length) {
        html += `<div class="sub" style="margin-top: 8px">` + d.refunds.map(p =>
            `Hoàn ${money(p.amount)} · ${esc(p.methodName)} · ${dt(p.paidAt)} · ${esc(p.confirmedByName || "")}`).join("<br>") + `</div>`;
    }
    document.getElementById("dBody").innerHTML = html;

    // Thao tác của chủ
    let actions = "";
    if (me.canApprove && h.status === "PENDING") {
        actions = `
          <div class="field"><label for="dNote">Ghi chú duyệt</label><input type="text" id="dNote" maxlength="500" placeholder="Không bắt buộc" /></div>
          <div class="field"><label for="dRejectNote">Lý do từ chối</label><textarea id="dRejectNote" rows="2" maxlength="500" placeholder="Bắt buộc khi từ chối"></textarea></div>
          <div class="modal-actions">
            <button class="btn btn-danger" data-act="rejectRequest" data-id="${h.salesReturnId}">Từ chối yêu cầu</button>
            <button class="btn btn-primary" data-act="approve" data-id="${h.salesReturnId}">Duyệt, nhập hàng về kho</button>
          </div>`;
    } else if (h.status === "APPROVED" && Number(h.refundableAmount) > 0) {
        const exchange = h.requestType === "EXCHANGE";
        const staffCash = !me.canApprove && me.canCounter && h.channel === "COUNTER";
        if (exchange && h.newInvoiceStatus === "DRAFT") {
            actions = `<div class="hint">Đơn đổi ${esc(h.newInvoiceNo)} đang lập: tiền hàng trả sẽ cấn trừ khi xác nhận đơn.
                         Khách bỏ đổi thì hủy đơn đổi ở màn bán hàng rồi hoàn tiền tại đây.</div>`;
        } else if (me.canApprove || staffCash) {
            const label = exchange ? "Hoàn tiền phần chưa đổi" : "Hoàn tiền";
            actions = `
              <div class="hint">${exchange ? "Phần giá trị hàng trả chưa cấn trừ hết vào đơn đổi." : "Đã duyệt nhưng chưa hoàn tiền."}
                ${h.customerName ? " Liên hệ khách " + esc(h.customerName) + " " + esc(h.customerPhone || "") + "." : ""}</div>
              <div class="modal-actions">
                <button class="btn" data-act="refund" data-method="CASH" data-id="${h.salesReturnId}"><i class="bi bi-cash"></i> ${label}: tiền mặt</button>
                ${me.canApprove ? `<button class="btn btn-primary" data-act="refund" data-method="BANK_TRANSFER_MANUAL" data-id="${h.salesReturnId}"><i class="bi bi-bank"></i> ${label}: chuyển khoản</button>` : ""}
              </div>`;
        }
    }
    document.getElementById("dActions").innerHTML = actions;
    msg("dMsg", "");
    location.hash = "#modal-phieu";
}

async function detailAction(button) {
    const act = button.dataset.act;
    const id = button.dataset.id;
    const noteBox = document.getElementById(act === "rejectRequest" ? "dRejectNote" : "dNote");
    const note = noteBox ? noteBox.value.trim() : "";
    const question = act === "approve" ? "Duyệt yêu cầu? Hàng sẽ được nhập lại đúng lô (hàng lỗi giữ riêng)."
        : act === "rejectRequest" ? "Từ chối yêu cầu này?"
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

/* =====================================================================
   [188] HÀNG LỖI ĐANG GIỮ
   ===================================================================== */
async function loadDefects() {
    if (!me.canResolveDefect) return;
    let rows;
    try {
        rows = await getJson({ action: "defects" });
    } catch (e) {
        msg("pageMsg", e.message);
        return;
    }
    document.getElementById("defectBadge").textContent = rows.length;
    document.getElementById("defectRows").innerHTML = rows.length === 0
        ? '<tr><td colspan="6" class="muted">Không có hàng lỗi đang giữ.</td></tr>'
        : rows.map(r => `
        <tr>
          <td><span class="rt-clickable" data-open="${r.salesReturnId}"><b>${esc(r.returnNo)}</b></span><div class="sub">Đơn ${esc(r.invoiceNo)}</div></td>
          <td>${esc(r.variantName)}<div class="sub">${r.weightG}g · ${esc(r.grindName)}</div></td>
          <td>${esc(r.lotCode)}<div class="sub">HSD ${dateOnly(r.expiryDate)}</div></td>
          <td class="num">${r.quantity}</td>
          <td>${esc(r.defectNote || "")}</td>
          <td>
            <button class="btn btn-sm btn-danger" data-defect="${r.returnLineId}" data-decision="DISPOSE">Xuất hủy</button>
            <button class="btn btn-sm" data-defect="${r.returnLineId}" data-decision="RELEASE">Trả về bán</button>
          </td>
        </tr>`).join("");
}

async function resolveDefect(button) {
    const dispose = button.dataset.decision === "DISPOSE";
    const note = prompt(dispose ? "Ghi chú xuất hủy (có thể để trống):" : "Lý do trả về bán (VD kiểm tra lại thấy dùng được):", "");
    if (note === null) return;
    const form = new FormData();
    form.append("action", "resolveDefect");
    form.append("lineId", button.dataset.defect);
    form.append("decision", button.dataset.decision);
    form.append("note", note);
    button.disabled = true;
    try {
        const res = await postForm(form);
        alert(res.message);
        loadDefects();
    } catch (e) {
        alert(e.message);
        button.disabled = false;
    }
}

/* ---------- Số đếm trên tab ---------- */
async function loadCounts() {
    try {
        const pending = await getJson({ action: "list", status: "PENDING" });
        document.getElementById("pendingBadge").textContent = pending.length;
    } catch (e) { /* bỏ qua */ }
    if (me.canResolveDefect) {
        try {
            const defects = await getJson({ action: "defects" });
            document.getElementById("defectBadge").textContent = defects.length;
        } catch (e) { /* bỏ qua */ }
    }
}

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.querySelectorAll(".rt-tabs .btn").forEach(b => b.addEventListener("click", () => showTab(b.dataset.tab)));
    document.getElementById("btnFind").addEventListener("click", () => {
        const no = document.getElementById("invNo").value.trim();
        if (no) findInvoice({ no: no });
    });
    document.getElementById("invNo").addEventListener("keydown", e => {
        if (e.key === "Enter") document.getElementById("btnFind").click();
    });
    ["fChannel", "fType"].forEach(id => document.getElementById(id).addEventListener("change", updateForm));
    document.getElementById("itemRows").addEventListener("input", updateForm);
    document.getElementById("itemRows").addEventListener("change", updateForm);   // rời ô: chỉnh về 0..tối đa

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
        const complete = p.done === p.total;
        card.classList.toggle("ok", complete && !p.failed);
        card.classList.toggle("defect", complete && p.failed > 0);
        card.querySelector(".bag-badge").textContent = complete ? (p.failed ? "Hàng lỗi · " + p.failed + " mục không đạt" : "Bán lại được")
            : "Còn " + (p.total - p.done) + "/" + p.total + " mục";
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
        document.getElementById("fRejectReason").focus();
    });
    document.getElementById("btnRejectCancel").addEventListener("click", () => {
        document.getElementById("rejectBox").style.display = "none";
    });
    document.getElementById("btnRejectOk").addEventListener("click", () => submit("reject"));

    document.getElementById("btnList").addEventListener("click", loadList);
    document.body.addEventListener("click", e => {
        const open = e.target.closest("[data-open]");
        if (open) openDetail(open.dataset.open);
        const act = e.target.closest("button[data-act]");
        if (act) detailAction(act);
        const defect = e.target.closest("button[data-defect]");
        if (defect) resolveDefect(defect);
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
    renderSteps();
    watchSticky();

    // Mở từ trang hóa đơn: ?invoice=<id>  |  mở thẳng phiếu: ?return=<id>
    const params = new URLSearchParams(location.search);
    if (params.get("invoice")) findInvoice({ id: params.get("invoice") });
    if (params.get("return")) { showTab("tabList"); openDetail(params.get("return")); }
});