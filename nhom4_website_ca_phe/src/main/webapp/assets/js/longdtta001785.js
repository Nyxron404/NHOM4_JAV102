/* =====================================================================
   TRANG ĐỔI / TRẢ HÀNG (longdtta001785) - giao diện tạm, tập trung luồng nghiệp vụ
   169 hoàn/đổi tại quầy · 181 yêu cầu sau rời cửa hàng · 182 checklist + ảnh webcam · 183 từ chối
   184 lịch sử + cảnh báo · 185 danh sách · 186 duyệt · 187 hoàn tiền · 188 hàng lỗi
   API: ../../api/doi-tra (SalesReturnController)
   ===================================================================== */

const API_RETURN = "../../api/doi-tra";

let me = {};              // {canCounter, canRequest, canApprove, canResolveDefect}
let current = null;       // {invoice, items, returns, rejectedCount}
let photos = [];          // [{blob, url}]
let camStream = null;

const CHANNEL_TEXT = { COUNTER: "Tại quầy", AFTER_LEAVE: "Sau khi rời cửa hàng" };
const TYPE_TEXT = { RETURN: "Trả hàng", EXCHANGE: "Đổi hàng" };
const STATUS_TEXT = { PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };
const DEFECT_TEXT = { HOLD: "Đang giữ", DISPOSED: "Đã xuất hủy", RELEASED: "Đã trả về bán" };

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

async function getJson(params) {
    const res = await fetch(API_RETURN + "?" + new URLSearchParams(params));
    const data = await res.json();
    if (!res.ok) throw new Error(data.error || ("Lỗi " + res.status));
    return data;
}

async function postForm(form) {
    const res = await fetch(API_RETURN, { method: "POST", body: form });   // multipart, trình duyệt tự đặt header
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
    if (id !== "tabCreate") stopCamera();
}

/* =====================================================================
   [184] TÌM ĐƠN GỐC
   ===================================================================== */
async function findInvoice(params) {
    msg("findMsg", "");
    try {
        current = await getJson(Object.assign({ action: "invoice" }, params));
    } catch (e) {
        current = null;
        document.getElementById("formBox").style.display = "none";
        msg("findMsg", e.message);
        renderSteps();
        return;
    }
    document.getElementById("invNo").value = current.invoice.invoiceNo;
    resetForm();
    renderInvoice();
    document.getElementById("formBox").style.display = "";
}

function renderInvoice() {
    const inv = current.invoice;
    document.getElementById("iNo").textContent = inv.invoiceNo;
    const minutes = inv.minutesSince;
    const since = minutes < 60 ? minutes + " phút" : minutes < 1440 ? Math.floor(minutes / 60) + " giờ"
        : Math.floor(minutes / 1440) + " ngày";
    document.getElementById("iNo").innerHTML = `<a class="link" href="longdtta001782.html?id=${inv.salesInvoiceId}" target="_blank" title="Mở chi tiết hóa đơn">${esc(inv.invoiceNo)} ↗</a>`;
    document.getElementById("iInfo").textContent = "Xác nhận lúc " + dt(inv.confirmedAt) + " (" + since + " trước) · Tổng "
        + money(inv.totalAmount) + " · Đã thu thực tế " + money(inv.paidAmount);

    let warn = "";
    if (inv.orderStatus !== "COMPLETED") warn += `<div class="rt-warn">Đơn ${inv.orderStatus === "CANCELLED" ? "đã hủy" : "chưa xác nhận"}, không đổi / trả được.</div>`;
    else if (!inv.afterLeaveAllowed) warn += `<div class="rt-warn">Đơn đã quá ${inv.maxDays} ngày, không nhận đổi / trả.</div>`;
    if (current.rejectedCount > 0) {
        warn += `<div class="rt-warn">⚠️ Đơn này đã từng bị TỪ CHỐI đổi / trả ${current.rejectedCount} lần. Xem lịch sử bên dưới trước khi xử lý.</div>`;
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
          <td class="num">${it.returnedQty} / ${it.pendingQty}</td>
          <td class="num">${it.returnableQty > 0
                ? `<input class="rt-qty" type="number" inputmode="numeric" min="0" max="${it.returnableQty}" step="1"
                          value="0" data-i="${i}" /><div class="sub">tối đa ${it.returnableQty}</div>`
                : `<span class="sub">Đã trả hết</span>`}</td>
          <td><select data-cond="${i}"><option value="RESALABLE">Bán lại được</option><option value="DEFECTIVE">Hàng lỗi</option></select></td>
          <td><input type="text" data-note="${i}" maxlength="200" placeholder="Xì van, hở mép ép..." /></td>
        </tr>`).join("");
    updateForm();
}

/* ---------- Form: hiện / ẩn theo kênh, loại; tính tiền hoàn ---------- */
function updateForm(e) {
    if (!current) return;
    // Chỉ sửa lại ô số lượng khi rời ô (change); lúc đang gõ (input) không ghi đè, tránh xung đột bộ gõ tiếng Việt
    const fixQty = !e || e.type !== "input";
    const inv = current.invoice;
    const channel = document.getElementById("fChannel").value;
    const type = document.getElementById("fType").value;
    const afterLeave = channel === "AFTER_LEAVE";
    const canAct = inv.orderStatus === "COMPLETED" && (afterLeave ? inv.afterLeaveAllowed && me.canRequest
        : inv.counterAllowed && me.canCounter);

    document.getElementById("newInvoiceBox").style.display = type === "EXCHANGE" ? "" : "none";
    document.getElementById("checkBox").style.display = afterLeave ? "" : "none";
    document.getElementById("btnReject").style.display = afterLeave && me.canRequest && inv.orderStatus === "COMPLETED" ? "" : "none";
    if (!afterLeave) stopCamera();

    // Tiền hoàn = Σ số túi trả x đơn giá
    let total = 0;
    document.querySelectorAll("#itemRows input.rt-qty").forEach(input => {
        const it = current.items[Number(input.dataset.i)];
        let q = Math.floor(Number(input.value) || 0);
        if (q < 0) q = 0;
        if (q > it.returnableQty) q = it.returnableQty;
        if (fixQty && String(q) !== input.value) input.value = q;
        total += q * Number(it.unitPrice);
    });
    document.getElementById("refundTotal").textContent = (afterLeave ? "Tiền hoàn dự kiến (chủ duyệt rồi hoàn): " : "Tiền mặt trả lại khách: ")
        + money(Math.min(total, Number(inv.paidAmount)));

    const allChecked = [...document.querySelectorAll("[data-chk]")].every(c => c.checked);
    const submit = document.getElementById("btnSubmit");
    submit.textContent = afterLeave
        ? (me.canApprove ? "Duyệt luôn và hoàn hàng về kho" : "Gửi yêu cầu cho chủ duyệt")
        : (type === "EXCHANGE" ? "Xác nhận đổi tại quầy" : "Xác nhận hoàn tại quầy");
    submit.disabled = !canAct || total <= 0 || (afterLeave && !allChecked);
    submit.title = afterLeave && !allChecked ? "Bao bì chưa đạt đủ 4 điều kiện: chỉ được Ghi nhận từ chối" : "";
    renderSteps();
}

/* =====================================================================
   THANH 4 BƯỚC: 1 Tra đơn · 2 Chọn hàng trả · 3 Kiểm bao bì + ảnh · 4 Xác nhận
   Bước 3 chỉ cần khi khách đã rời cửa hàng (AFTER_LEAVE); tại quầy thì bỏ qua.
   ===================================================================== */
function stepState() {
    const s = { step: 1, qty: 0, total: 0, afterLeave: false, checked: 0, photos: photos.length };
    if (!current) return s;
    s.afterLeave = document.getElementById("fChannel").value === "AFTER_LEAVE";
    document.querySelectorAll("#itemRows input.rt-qty").forEach(input => {
        const it = current.items[Number(input.dataset.i)];
        const q = Math.min(Math.max(Math.floor(Number(input.value) || 0), 0), it.returnableQty);
        s.qty += q;
        s.total += q * Number(it.unitPrice);
    });
    s.checked = [...document.querySelectorAll("[data-chk]")].filter(c => c.checked).length;
    s.step = s.qty === 0 ? 2 : s.afterLeave && (s.checked < 4 || s.photos === 0) ? 3 : 4;
    return s;
}

function renderSteps() {
    const s = stepState();
    document.getElementById("st1").textContent = current ? current.invoice.invoiceNo : "Nhập / quét mã hóa đơn";
    document.getElementById("st2").textContent = s.qty ? s.qty + " túi · " + money(s.total) : "Chưa chọn";
    document.getElementById("st3").textContent = !current ? "Chỉ khi khách đã rời quầy"
        : s.afterLeave ? s.checked + "/4 mục · " + s.photos + " ảnh" : "Không cần (khách còn tại quầy)";
    document.getElementById("st4").textContent = s.afterLeave && me.canApprove ? "Chủ duyệt luôn, rồi hoàn tiền"
        : s.afterLeave ? "Gửi chủ duyệt" : "Hoàn / đổi ngay tại quầy";
    document.querySelectorAll("#rtSteps li").forEach(li => {
        const n = Number(li.dataset.step);
        const skip = n === 3 && current && !s.afterLeave;
        li.classList.toggle("active", n === s.step);
        li.classList.toggle("done", n < s.step && !skip);
        li.classList.toggle("skip", !!skip);
        li.classList.toggle("disabled", n > 1 && !current);
    });
}

function goStep(n) {
    if (n > 1 && !current) return;
    if (n === 3 && document.getElementById("fChannel").value !== "AFTER_LEAVE") n = 4;   // tại quầy: không có bước 3
    const target = document.getElementById(n === 3 ? "checkBox" : "rtStep" + n);
    target.scrollIntoView({ behavior: "smooth", block: "start" });
    if (n === 1) document.getElementById("invNo").focus();
    if (n === 2) { const q = document.querySelector("#itemRows input.rt-qty"); if (q) q.focus({ preventScroll: true }); }
    if (n === 4) document.getElementById("fReason").focus({ preventScroll: true });
}

function resetForm() {
    stopCamera();
    photos.forEach(p => URL.revokeObjectURL(p.url));
    photos = [];
    renderThumbs();
    document.querySelectorAll("[data-chk]").forEach(c => { c.checked = false; });
    ["fNewInvoice", "fCustomerName", "fCustomerPhone", "fReason"].forEach(id => { document.getElementById(id).value = ""; });
    document.getElementById("fType").value = "RETURN";
    msg("submitMsg", "");
}

/* =====================================================================
   [182] WEBCAM: bật, chụp (JPEG), xóa ảnh
   Trình duyệt chỉ cho mở camera trên https hoặc localhost.
   ===================================================================== */
async function startCamera() {
    try {
        camStream = await navigator.mediaDevices.getUserMedia({ video: { width: 1280, height: 720 }, audio: false });
    } catch (e) {
        msg("submitMsg", "Không mở được webcam: " + e.message);
        return;
    }
    const video = document.getElementById("camVideo");
    video.srcObject = camStream;
    video.style.display = "";
    await video.play();
    document.getElementById("btnShot").disabled = false;
    document.getElementById("btnCamOff").disabled = false;
    document.getElementById("btnCamOn").disabled = true;
}

function stopCamera() {
    if (camStream) camStream.getTracks().forEach(t => t.stop());
    camStream = null;
    const video = document.getElementById("camVideo");
    if (video) { video.srcObject = null; video.style.display = "none"; }
    ["btnShot", "btnCamOff"].forEach(id => { const b = document.getElementById(id); if (b) b.disabled = true; });
    const on = document.getElementById("btnCamOn");
    if (on) on.disabled = false;
}

function takePhoto() {
    if (photos.length >= 4) { msg("submitMsg", "Tối đa 4 ảnh"); return; }
    const video = document.getElementById("camVideo");
    const canvas = document.getElementById("camCanvas");
    canvas.width = video.videoWidth;
    canvas.height = video.videoHeight;
    canvas.getContext("2d").drawImage(video, 0, 0);
    canvas.toBlob(blob => {
        photos.push({ blob: blob, url: URL.createObjectURL(blob) });
        renderThumbs();
        renderSteps();
    }, "image/jpeg", 0.85);
}

function renderThumbs() {
    document.getElementById("thumbs").innerHTML = photos.map((p, i) => `
        <div><img src="${p.url}" alt="Ảnh ${i + 1}" /><button class="btn btn-sm" data-del="${i}">✕</button></div>`).join("");
}

/* =====================================================================
   [169] [181] [183] GỬI PHIẾU
   ===================================================================== */
function buildForm(action) {
    const form = new FormData();
    const channel = document.getElementById("fChannel").value;
    form.append("action", action);
    form.append("invoiceId", current.invoice.salesInvoiceId);
    form.append("channel", channel);
    form.append("requestType", document.getElementById("fType").value);
    form.append("reason", document.getElementById("fReason").value);
    form.append("newInvoiceNo", document.getElementById("fNewInvoice").value);
    document.querySelectorAll("#itemRows input.rt-qty").forEach(input => {
        const i = input.dataset.i;
        const q = Number(input.value) || 0;
        if (q <= 0) return;
        form.append("itemAllocationId", current.items[i].allocationId);
        form.append("itemQty", q);
        form.append("itemCondition", document.querySelector(`[data-cond="${i}"]`).value);
        form.append("itemNote", document.querySelector(`[data-note="${i}"]`).value);
    });
    if (channel === "AFTER_LEAVE") {
        document.querySelectorAll("[data-chk]").forEach(c => form.append("chk_" + c.dataset.chk, c.checked));
        form.append("customerName", document.getElementById("fCustomerName").value);
        form.append("customerPhone", document.getElementById("fCustomerPhone").value);
        photos.forEach((p, i) => form.append("images", p.blob, "anh-" + (i + 1) + ".jpg"));
    }
    return form;
}

async function submit(action) {
    const channel = document.getElementById("fChannel").value;
    const reason = document.getElementById("fReason").value.trim();
    if (!reason) { msg("submitMsg", "Nhập lý do"); return; }
    if (channel === "AFTER_LEAVE" && photos.length === 0) { msg("submitMsg", "Chụp ít nhất 1 ảnh bao bì"); return; }

    const question = action === "reject"
        ? "Ghi nhận TỪ CHỐI đổi / trả cho đơn này? Đơn sẽ bị gắn cảnh báo."
        : channel === "COUNTER"
            ? "Hoàn hàng tại quầy và trả khách " + document.getElementById("refundTotal").textContent.split(": ")[1] + " tiền mặt?"
            : me.canApprove
                ? "Duyệt luôn phiếu đổi / trả này và hoàn hàng về kho?"
                : "Gửi yêu cầu cho chủ cửa hàng duyệt?";
    if (!confirm(question)) return;

    const buttons = [document.getElementById("btnSubmit"), document.getElementById("btnReject")];
    buttons.forEach(b => { b.disabled = true; });
    try {
        const res = await postForm(buildForm(action));
        alert(res.message);
        await findInvoice({ id: current.invoice.salesInvoiceId });
        loadCounts();
        if (res.autoApproved) openDetail(res.id);      // chủ tự duyệt -> mở phiếu để chọn cách hoàn tiền
    } catch (e) {
        msg("submitMsg", e.message);
        buttons.forEach(b => { b.disabled = false; });
        updateForm();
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

    let html = `
      <div class="kv"><span>Đơn gốc</span><span>${esc(h.invoiceNo)}${h.newInvoiceNo ? " → đơn mới " + esc(h.newInvoiceNo) : ""}</span></div>
      <div class="kv"><span>Kênh / loại</span><span>${CHANNEL_TEXT[h.channel]} · ${TYPE_TEXT[h.requestType]}</span></div>
      <div class="kv"><span>Trạng thái</span><span class="rt-status-${h.status}">${STATUS_TEXT[h.status]}</span></div>
      <div class="kv"><span>Lập</span><span>${dt(h.createdAt)} · ${esc(h.createdByName)}</span></div>
      ${h.reviewedAt ? `<div class="kv"><span>Xử lý</span><span>${dt(h.reviewedAt)} · ${esc(h.reviewedByName || "")}</span></div>` : ""}
      <div class="kv"><span>Lý do</span><span>${esc(h.reason)}</span></div>
      ${h.reviewNote ? `<div class="kv"><span>Ghi chú xử lý</span><span>${esc(h.reviewNote)}</span></div>` : ""}
      ${h.customerName ? `<div class="kv"><span>Khách</span><span>${esc(h.customerName)} · ${esc(h.customerPhone || "")}</span></div>` : ""}
      ${checklist ? `<div class="kv"><span>Kiểm tra bao bì</span><span>${["tearNotch", "body", "seal", "valve"]
            .map(k => (checklist[k] ? "✅" : "❌")).join(" ")}</span></div>` : ""}
      <div class="kv"><span>Giá trị hàng trả</span><span>${money(h.returnValue)}</span></div>
      <div class="kv"><span>Đã hoàn</span><span>${money(h.refundedAmount)}</span></div>`;

    if (d.lines.length) {
        html += `<table class="table table-sm"><thead><tr><th>Hàng</th><th>Lô</th><th class="num">SL</th><th>Tình trạng</th></tr></thead><tbody>`
            + d.lines.map(l => `
              <tr>
                <td>${esc(l.variantName)}<div class="sub">${l.weightG}g · ${money(l.unitPrice)}</div></td>
                <td>${esc(l.lotCode)}${l.otherDefectReports > 0
                    ? `<div class="sub" style="color:#991B1B">⚠️ Lô này còn ${l.otherDefectReports} phiếu khác báo lỗi</div>` : ""}</td>
                <td class="num">${l.quantity}</td>
                <td>${l.itemCondition === "DEFECTIVE" ? "Hàng lỗi" + (l.defectNote ? ": " + esc(l.defectNote) : "")
                    + (l.defectStatus ? `<div class="sub">${DEFECT_TEXT[l.defectStatus]}</div>` : "") : "Bán lại được"}</td>
              </tr>`).join("") + `</tbody></table>`;
    }
    if (d.images.length) {
        html += `<div class="rt-thumbs">` + d.images.map(img =>
            `<a href="${esc(img.imageUrl)}" target="_blank"><img src="${esc(img.imageUrl)}" alt="Ảnh bằng chứng" /></a>`).join("") + `</div>`;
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
          <div class="field"><label>Ghi chú (bắt buộc khi từ chối)</label><input type="text" id="dNote" maxlength="500" /></div>
          <div class="modal-actions">
            <button class="btn btn-danger" data-act="rejectRequest" data-id="${h.salesReturnId}">Từ chối yêu cầu</button>
            <button class="btn btn-primary" data-act="approve" data-id="${h.salesReturnId}">Duyệt, nhập hàng về kho</button>
          </div>`;
    } else if (me.canApprove && h.status === "APPROVED" && Number(h.refundedAmount) === 0 && Number(h.returnValue) > 0) {
        actions = `
          <div class="hint">Đã duyệt nhưng chưa hoàn tiền. Liên hệ khách ${esc(h.customerName || "")} ${esc(h.customerPhone || "")}, hoàn xong thì ghi nhận.</div>
          <div class="modal-actions">
            <button class="btn" data-act="refund" data-method="CASH" data-id="${h.salesReturnId}">Đã hoàn tiền mặt</button>
            <button class="btn btn-primary" data-act="refund" data-method="BANK_TRANSFER_MANUAL" data-id="${h.salesReturnId}">Đã chuyển khoản hoàn</button>
          </div>`;
    }
    document.getElementById("dActions").innerHTML = actions;
    msg("dMsg", "");
    location.hash = "#modal-phieu";
}

async function detailAction(button) {
    const act = button.dataset.act;
    const id = button.dataset.id;
    const noteBox = document.getElementById("dNote");
    const note = noteBox ? noteBox.value.trim() : "";
    const question = act === "approve" ? "Duyệt yêu cầu? Hàng sẽ được nhập lại đúng lô (hàng lỗi giữ riêng)."
        : act === "rejectRequest" ? "Từ chối yêu cầu này?"
        : "Xác nhận đã " + (button.dataset.method === "CASH" ? "đưa tiền mặt" : "chuyển khoản") + " hoàn cho khách?";
    if (act === "rejectRequest" && !note) { msg("dMsg", "Nhập lý do từ chối"); return; }
    if (!confirm(question)) return;

    const form = new FormData();
    form.append("action", act);
    form.append("id", id);
    form.append("note", note);
    if (button.dataset.method) form.append("methodCode", button.dataset.method);
    button.disabled = true;
    try {
        const res = await postForm(form);
        alert(res.message);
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
    document.getElementById("checkBox").addEventListener("change", updateForm);
    document.getElementById("btnCamOn").addEventListener("click", startCamera);
    document.getElementById("btnCamOff").addEventListener("click", stopCamera);
    document.getElementById("btnShot").addEventListener("click", takePhoto);
    document.getElementById("thumbs").addEventListener("click", e => {
        const b = e.target.closest("button[data-del]");
        if (!b) return;
        const i = Number(b.dataset.del);
        URL.revokeObjectURL(photos[i].url);
        photos.splice(i, 1);
        renderThumbs();
        renderSteps();
    });
    document.getElementById("btnSubmit").addEventListener("click", () => submit("create"));
    document.getElementById("rtSteps").addEventListener("click", e => {
        const li = e.target.closest("li[data-step]");
        if (li && !li.classList.contains("disabled")) goStep(Number(li.dataset.step));
    });
    document.getElementById("btnReject").addEventListener("click", () => submit("reject"));

    document.getElementById("btnList").addEventListener("click", loadList);
    document.body.addEventListener("click", e => {
        const open = e.target.closest("[data-open]");
        if (open) openDetail(open.dataset.open);
        const act = e.target.closest("button[data-act]");
        if (act) detailAction(act);
        const defect = e.target.closest("button[data-defect]");
        if (defect) resolveDefect(defect);
    });
    // ✕ là link href="#": bỏ :target nên hộp thoại tự đóng (CSS .modal:target)
    window.addEventListener("beforeunload", stopCamera);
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

    // Mở từ trang hóa đơn: ?invoice=<id>  |  mở thẳng phiếu: ?return=<id>
    const params = new URLSearchParams(location.search);
    if (params.get("invoice")) findInvoice({ id: params.get("invoice") });
    if (params.get("return")) { showTab("tabList"); openDetail(params.get("return")); }
});