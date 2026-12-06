/* =====================================================================
   TRANG HÓA ĐƠN (longdtta001782)
   147 in lại · 148–152 danh sách + lọc · 153 chi tiết · 154 hủy đơn đã xác nhận
   156/158 hoàn kho đúng lô · 157 trừ tiền (khoản hoàn tiền mặt)
   API: ../../api/hoa-don (SalesInvoiceController)
        ../../api/ban-hang/don?action=overview (thông tin cửa hàng in trên hóa đơn)
   ===================================================================== */

const API_INVOICE = "../../api/hoa-don";
const API_OVERVIEW = "../../api/ban-hang/don?action=overview";

const API_ORDER = "../../api/ban-hang/don";

/* 3 trạng thái chính, dùng chung bảng ngoài + hộp chi tiết */
const STATUS_TEXT = {
    DRAFT: ["Chờ thanh toán", "st-draft"],
    COMPLETED: ["Hoàn thành", "st-done"],
    CANCELLED: ["Đã hủy", "st-cancel"]
};

let quickStatus = "";     // tab lọc nhanh đang chọn ("" = tất cả)

let page = 1;
let totalPages = 1;
let selectedId = null;
let rowIds = [];          // thứ tự hóa đơn trên trang hiện tại -> nút ‹ › trong hộp thoại chi tiết
let detail = null;        // {order:{invoice,lines,payments,allocations}, extra:{...}, canCancel}
let storeInfo = {};       // system_settings invoice.* (storeName, address, phone, footerNote)

/* ---------- Tiện ích ---------- */
function money(value) {
    return Number(value).toLocaleString("vi-VN") + "đ";
}

function number(value) {
    return Number(value).toLocaleString("vi-VN");
}

function weightText(gram) {
    return gram >= 1000 ? (gram / 1000) + "kg" : gram + "g";
}

function esc(text) {
    if (text === null || text === undefined) return "";
    return String(text)
        .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

function dateTimeText(iso) {
    const d = new Date(iso);
    return d.toLocaleDateString("vi-VN") + " " +
        d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
}

function dateText(iso) {               // "2026-12-08" -> 08/12/2026
    const [y, m, d] = iso.split("-");
    return d + "/" + m + "/" + y;
}

function shortDateTime(iso) {          // 05/12 23:09
    const d = new Date(iso);
    return String(d.getDate()).padStart(2, "0") + "/" + String(d.getMonth() + 1).padStart(2, "0") + " "
        + d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
}

function shortDate(iso) {              // 12/12
    const d = new Date(iso);
    return String(d.getDate()).padStart(2, "0") + "/" + String(d.getMonth() + 1).padStart(2, "0");
}

/* Trạng thái chính + tối đa 1 nhãn phụ (bảng ngoài và hộp chi tiết dùng chung) */
function statusBadge(orderStatus) {
    const [text, css] = STATUS_TEXT[orderStatus] || [orderStatus, ""];
    return `<span class="st-badge ${css}">${text}</span>`;
}

function subLabel(r) {
    if (r.orderStatus === "DRAFT") return r.paymentStatus === "PARTIALLY_PAID" ? "Thu thiếu" : "";
    if (r.orderStatus !== "COMPLETED") return "";
    if (r.hasExchange) return "Đổi hàng";
    if (r.returnStatus === "FULL") return "Trả toàn bộ";
    if (r.returnStatus === "PARTIAL") return "Trả một phần";
    if (r.paymentStatus === "OVERPAID") return "Thu dư";
    return "";
}

function subBadge(r) {
    const text = subLabel(r);
    return text ? `<span class="st-sub">${text}</span>` : "";
}

function todayIso() {
    const d = new Date();
    return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
}

/* ---------- Gọi API ---------- */
async function getJson(url) {
    const response = await fetch(url);
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || ("Lỗi " + response.status));
    return data;
}

async function postInvoice(data) {
    const response = await fetch(API_INVOICE, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: new URLSearchParams(data)
    });
    const json = await response.json();
    if (!response.ok) throw new Error(json.error || ("Lỗi " + response.status));
    return json;
}

/* =====================================================================
   [148–152] DANH SÁCH + LỌC
   ===================================================================== */
async function loadMethods() {
    try {
        const methods = await getJson(API_INVOICE + "?action=methods");
        document.getElementById("fMethod").innerHTML = '<option value="">Tất cả</option>' +
            methods.map(m => `<option value="${m.id}">${esc(m.name)}</option>`).join("");
    } catch (error) {
        console.error("Không tải được phương thức thanh toán:", error);
    }
}

async function loadList() {
    const from = document.getElementById("fFrom").value;
    const to = document.getElementById("fTo").value;
    if (from && to && from > to) {
        document.getElementById("listInfo").textContent = "Từ ngày phải trước Đến ngày";
        return;
    }
    const params = new URLSearchParams({
        action: "list",
        keyword: document.getElementById("fKeyword").value.trim(),
        from: from,
        to: to,
        methodId: document.getElementById("fMethod").value,
        status: document.getElementById("fStatus").value || quickStatus,
        page: page
    });

    let data;
    try {
        data = await getJson(API_INVOICE + "?" + params);
    } catch (error) {
        document.getElementById("listInfo").textContent = "Lỗi: " + error.message;
        document.getElementById("invRows").innerHTML = "";
        return;
    }

    totalPages = Math.max(1, Math.ceil(data.total / data.pageSize));
    let range = "";
    if (from || to) range = " · " + (from ? dateText(from) : "…") + " – " + (to ? dateText(to) : "…");
    document.getElementById("listInfo").innerHTML = `<b>${data.total}</b> hóa đơn${range}`;
    document.getElementById("pageInfo").textContent = "Trang " + data.page + " / " + totalPages;
    document.getElementById("btnPrev").disabled = data.page <= 1;
    document.getElementById("btnNext").disabled = data.page >= totalPages;

    // Số đơn trên các tab lọc nhanh (cùng bộ lọc mã / ngày / thanh toán)
    const counts = data.counts || {};
    document.querySelectorAll("#quickTabs .cnt").forEach(el => { el.textContent = counts[el.dataset.cnt] ?? 0; });

    rowIds = data.rows.map(r => r.salesInvoiceId);
    rowById = {};
    data.rows.forEach(r => { rowById[r.salesInvoiceId] = r; });
    updateNav();
    document.getElementById("invRows").innerHTML = data.rows.length === 0
        ? `<tr><td colspan="7" class="muted">Không có hóa đơn phù hợp.</td></tr>`
        : data.rows.map(rowHtml).join("");
}

let rowById = {};

// Tab lọc nhanh đang sáng: theo tab đã bấm, hoặc theo ô Trạng thái nếu trùng giá trị
function syncQuickTabs() {
    const status = document.getElementById("fStatus").value || quickStatus;
    document.querySelectorAll("#quickTabs button").forEach(b => b.classList.toggle("active", b.dataset.status === status));
}

function rowHtml(r) {
    const warn = r.hasRejectedReturn
        ? '<i class="bi bi-exclamation-octagon-fill st-warn" title="Từng bị từ chối đổi/trả"></i>' : "";
    return `
        <tr data-id="${r.salesInvoiceId}" class="${r.salesInvoiceId === selectedId ? "row-selected" : ""}">
          <td><span class="link">${esc(r.invoiceNo)}</span></td>
          <td>${dateTimeText(r.createdAt)}</td>
          <td>${esc(r.cashierName)}</td>
          <td class="num">${money(r.totalAmount)}</td>
          <td>${r.paymentMethods ? esc(r.paymentMethods) : '<span class="muted">—</span>'}</td>
          <td class="col-status">${statusBadge(r.orderStatus)}${subBadge(r)}${warn}</td>
          <td class="col-act">${actionsHtml(r)}</td>
        </tr>`;
}

/* Cột Thao tác: chờ thanh toán -> Thu tiền + Hủy · hoàn thành -> In lại + Đổi / trả · đã hủy -> Xem */
function returnBlock(r) {
    if (r.returnStatus === "FULL") return "Đã trả toàn bộ";
    if (!r.inReturnWindow) return "Hết hạn đổi/trả";
    return "";
}

function actionsHtml(r) {
    const id = r.salesInvoiceId;
    if (r.orderStatus === "DRAFT") {
        // Đơn đã thu 1 phần thì không hủy ở quầy (phải hoàn tiền, chủ xử lý) -> ẩn nút Hủy
        return `<a class="btn btn-sm btn-act btn-act-pay" href="longdtta00178.html?open=${id}" data-act="pay"><i class="bi bi-cash-coin"></i> Thu tiền</a>`
            + (r.paymentStatus === "UNPAID"
                ? `<button type="button" class="btn btn-sm btn-act btn-act-icon btn-act-danger" data-act="cancel" title="Hủy đơn"><i class="bi bi-x-circle"></i></button>` : "");
    }
    if (r.orderStatus === "COMPLETED") {
        const block = returnBlock(r);
        return `<button type="button" class="btn btn-sm btn-act btn-act-icon" data-act="reprint" title="In lại"><i class="bi bi-printer"></i></button>
                <a class="btn btn-sm btn-act ${block ? "disabled" : ""}" data-act="return" title="${block}"
                   ${block ? 'aria-disabled="true" tabindex="-1"' : `href="longdtta001785.html?invoice=${id}"`}><i class="bi bi-arrow-left-right"></i> Đổi / trả</a>`;
    }
    return `<button type="button" class="btn btn-sm btn-act btn-act-icon" data-act="view" title="Xem chi tiết"><i class="bi bi-eye"></i></button>`;
}

/* =====================================================================
   [153] CHI TIẾT
   ===================================================================== */
let detailRequest = 0;    // số thứ tự lần bấm xem chi tiết, chỉ vẽ kết quả của lần bấm mới nhất

/**
 * Mở hộp thoại chi tiết. refresh = true: chỉ tải lại dữ liệu (sau khi in lại), không đổi màn đang mở.
 * Tài khoản quầy mở đơn ngoài phạm vi (quá hạn đổi/trả) -> server trả 403, hiện lời nhắn trong hộp thoại.
 */
async function loadDetail(id, refresh) {
    const requestNo = ++detailRequest;
    selectedId = id;
    document.querySelectorAll("#invRows tr").forEach(tr =>
        tr.classList.toggle("row-selected", Number(tr.dataset.id) === id));
    updateNav();
    if (!refresh) {
        detail = null;
        showDetailMessage("");
        document.getElementById("detailBox").style.visibility = "hidden";   // giữ khung, tránh nháy dữ liệu đơn cũ
        document.getElementById("dNo").textContent = "Đang tải…";
        location.hash = "#modal-detail";
    }
    try {
        const data = await getJson(API_INVOICE + "?id=" + id);
        if (requestNo !== detailRequest) return;          // đã bấm sang hóa đơn khác
        detail = data;
        renderDetail();
    } catch (error) {
        if (requestNo !== detailRequest) return;
        document.getElementById("dNo").textContent = "Không xem được hóa đơn";
        ["dStatus", "dSub", "dSteps", "dReprintCount"].forEach(x => { document.getElementById(x).innerHTML = ""; });
        document.getElementById("dWarn").hidden = true;
        document.getElementById("btnReprint").style.display = "none";
        document.getElementById("btnReturn").style.display = "none";
        showDetailMessage(error.message);
    }
}

/* Nút ‹ › trong hộp thoại: đi qua các hóa đơn của trang danh sách hiện tại */
function updateNav() {
    const i = rowIds.indexOf(selectedId);
    document.getElementById("btnPrevInv").disabled = i <= 0;
    document.getElementById("btnNextInv").disabled = i < 0 || i >= rowIds.length - 1;
}

function moveDetail(step) {
    const i = rowIds.indexOf(selectedId);
    const next = rowIds[i + step];
    if (i >= 0 && next != null) loadDetail(next);
}

function showTab(name) {
    document.querySelectorAll("#invTabs button").forEach(b => b.classList.toggle("active", b.dataset.tab === name));
    document.querySelectorAll(".inv-pane").forEach(p => { p.hidden = p.dataset.pane !== name; });
}

function showDetailMessage(text) {
    const box = document.getElementById("detailMsg");
    box.textContent = text;
    box.style.display = text ? "block" : "none";
}

/* Nhãn tiếng Việt cho các mã trạng thái / thao tác */
const LABEL = {
    DRAFT: "Đơn chờ", COMPLETED: "Hoàn thành", CANCELLED: "Đã hủy",
    UNPAID: "Chưa thanh toán", PARTIALLY_PAID: "Thanh toán thiếu", PAID: "Đã thanh toán", OVERPAID: "Khách trả dư",
    CHARGE: "THU VÀO", REFUND: "CHI HOÀN",
    RETURN: "Hoàn hàng", EXCHANGE: "Đổi hàng", COUNTER: "Tại quầy", AFTER_LEAVE: "Sau khi rời quầy",
    PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối",
    RESALABLE: "Cộng lại kho bán", DEFECTIVE: "Kho hàng lỗi",
    HOLD: "đang giữ", DISPOSED: "đã xuất hủy", RELEASED: "đã trả về kho bán",
    SUCCESS: "Thành công", FAILED: "Thất bại",
    CREATE_INVOICE: "Tạo đơn", PAYMENT_RECEIVED: "Nhận tiền", CONFIRM_INVOICE: "Xác nhận đơn",
    EXPORT_INVOICE: "In hóa đơn", REPRINT_INVOICE: "In lại hóa đơn",
    CANCEL_PENDING_INVOICE: "Hủy đơn chờ", CANCEL_PAID_INVOICE: "Hủy đơn đã xác nhận (cũ)", EDIT_PAID_INVOICE: "Sửa đơn (cũ)",
    CLOSE_PAYMENT: "Đóng giao dịch", ACCEPT_LATE_PAYMENT: "Nhận tiền chuyển trễ", REFUND_OVERPAID: "Hoàn tiền trả dư",
    CREATE_RETURN: "Tạo phiếu đổi/trả", APPROVE_RETURN: "Duyệt đổi/trả", REJECT_RETURN: "Từ chối đổi/trả tại quầy",
    REJECT_RETURN_REQUEST: "Chủ từ chối đổi/trả", REFUND_RETURN: "Hoàn tiền đổi/trả",
    DISPOSE_RETURN_DEFECT: "Xuất hủy hàng lỗi", RELEASE_RETURN_DEFECT: "Trả hàng lỗi về kho bán"
};
const label = code => LABEL[code] || code || "";

function kv(name, value) {
    return `<div class="kv"><span>${name}</span><span>${value}</span></div>`;
}

function renderDetail() {
    const g = detail.general;
    const inv = detail.order.invoice;

    document.getElementById("detailBox").style.visibility = "visible";
    showDetailMessage("");

    document.getElementById("dNo").textContent = g.invoiceNo;
    document.getElementById("dStatus").innerHTML = statusBadge(g.orderStatus);
    document.getElementById("dSub").innerHTML = subBadge(g);
    document.getElementById("dWarn").hidden = !g.hasRejectedReturn;

    const deadlinePassed = g.returnDeadline && new Date(g.returnDeadline) < new Date();
    document.getElementById("dSteps").innerHTML = stepsHtml(g, deadlinePassed);

    // KHỐI 1
    document.getElementById("dGeneral").innerHTML =
        (g.parentInvoiceNo ? kv("Đơn gốc", esc(g.parentInvoiceNo)) : "")
        + (g.childInvoiceNos ? kv("Đơn đổi mới", esc(g.childInvoiceNos)) : "")
        + kv("Tạo lúc", dateTimeText(g.createdAt))
        + (g.confirmedAt ? kv("Xác nhận lúc", dateTimeText(g.confirmedAt)) : "")
        + (g.returnDeadline ? kv("Hạn đổi/trả", dateTimeText(g.returnDeadline) + (deadlinePassed ? " · đã hết hạn" : "")) : "")
        + kv("Số lần in", g.printCount)
        + kv("Tài khoản", esc(g.accountUsername))
        + kv("Người tạo đơn", esc(g.createdOperatorName || "—"))
        + kv("Người thu tiền", esc(g.confirmedOperatorName || "—"))
        + (g.orderStatus === "CANCELLED"
            ? kv("Hủy lúc", g.cancelledAt ? dateTimeText(g.cancelledAt) : "")
              + kv("Người hủy", esc(g.cancelledOperatorName || detail.extra.cancelledByName || ""))
              + kv("Lý do hủy", esc(g.cancelReason))
            : "")
        + '<div style="border-top:1px dashed #EAE2D6;margin:6px 0"></div>'
        + kv("Tổng tiền", "<b>" + money(g.totalAmount) + "</b>")
        + kv("Đã thu", money(g.paidAmount))
        + kv("Đã hoàn lại", money(g.refundedAmount))
        + kv("Doanh thu thực giữ", "<b>" + money(g.netRevenue) + "</b>");

    // KHỐI 2a: hàng đã xuất theo lô
    document.getElementById("dLines").innerHTML = detail.lines.length === 0
        ? '<tr><td colspan="5" class="muted">Chưa có hàng.</td></tr>'
        : detail.lines.map(l => `
        <tr>
          <td>${esc(l.variantName)}
            <div class="sub">${weightText(l.weightG)} · ${esc(l.grindName)}</div>
            <div class="sub">Lô ${esc(l.lotCode)} · HSD ${dateText(l.expiryDate)}</div></td>
          <td class="num">${l.quantity}</td>
          <td class="num">${l.returnedQty > 0 ? "<b>" + l.returnedQty + "</b>" : "0"}</td>
          <td class="num">${money(l.unitPrice)}</td>
          <td class="num">${money(l.amount)}</td>
        </tr>`).join("") + `
        <tr class="row-total"><td colspan="4">Tổng tiền</td><td class="num">${money(g.totalAmount)}</td></tr>`;

    // KHỐI 2b: hàng nhận về (mỗi dòng = 1 dòng phiếu đổi/trả)
    document.getElementById("dReturnsBox").style.display = detail.returns.length ? "block" : "none";
    document.getElementById("dReturns").innerHTML = detail.returns.map(r => {
        const target = r.status === "REJECTED" ? "Không nhận hàng"
            : r.status === "PENDING" ? "Cửa hàng đang giữ, chờ chủ duyệt"
            : label(r.itemCondition) + (r.defectStatus ? " (" + label(r.defectStatus) + ")" : "");
        return `
        <tr>
          <td>${esc(r.returnNo)}
            <div class="sub">${label(r.requestType)} · ${label(r.channel)} · ${label(r.status)}</div>
            ${r.newInvoiceNo ? `<div class="sub">Đơn mới: ${esc(r.newInvoiceNo)}</div>` : ""}
            <div class="sub">${esc(r.createdOperatorName || "")}${r.reviewedOperatorName ? " / duyệt: " + esc(r.reviewedOperatorName) : ""}</div></td>
          <td>${r.variantName ? esc(r.variantName) + " " + weightText(r.weightG) : ""}
            <div class="sub">${r.lotCode ? "Lô " + esc(r.lotCode) : ""}</div>
            <div class="sub">${esc(r.reason)}${r.reviewNote ? " · " + esc(r.reviewNote) : ""}</div></td>
          <td class="num">${r.quantity == null ? "" : r.quantity}</td>
          <td>${target}</td>
        </tr>`;
    }).join("");
    document.getElementById("dReturnImages").innerHTML = detail.returnImages.map(i =>
        `<a href="${esc(i.imageUrl)}" target="_blank" title="${esc(i.returnNo)}"><img src="${esc(i.imageUrl)}" height="70" style="margin:4px;border:1px solid #EAE2D6;border-radius:4px"></a>`).join("");

    // KHỐI 3: dòng tiền (cả giao dịch chờ / thất bại để đối soát)
    document.getElementById("dPayments").innerHTML = detail.payments.length === 0
        ? '<div class="muted">Chưa có giao dịch.</div>'
        : detail.payments.map(p => `
        <div style="border-bottom:1px solid #EAE2D6;padding:4px 0">
          <div class="kv"><span><b>${label(p.paymentKind)}</b> · ${esc(p.methodName)} · ${label(p.status)}</span>
            <b>${p.paymentKind === "REFUND" ? "−" : ""}${money(p.amount)}</b></div>
          <div class="sub">${dateTimeText(p.paidAt || p.createdAt)}
            ${p.operatorName ? " · " + esc(p.operatorName) : ""}
            ${p.returnNo ? " · Phiếu " + esc(p.returnNo) : ""}</div>
          ${p.cashReceived != null ? `<div class="sub">Khách đưa ${money(p.cashReceived)} · Thối lại ${money(p.changeAmount)}</div>` : ""}
          ${p.referenceCode || p.gatewayTxnNo ? `<div class="sub">Mã GD: ${esc(p.referenceCode || p.gatewayTxnNo)}${p.bankCode ? " · " + esc(p.bankCode) : ""}</div>` : ""}
        </div>`).join("");

    // KHỐI 4: lịch sử thao tác
    document.getElementById("dTimeline").innerHTML = detail.timeline.map(t => `
        <div style="border-left:3px solid #D97706;padding:2px 0 6px 8px;margin-left:4px">
          <div><b>${esc(label(t.action))}</b>${t.amount != null ? " · " + money(t.amount) : ""}${t.note ? " · " + esc(t.note) : ""}</div>
          <div class="sub">${t.at ? dateTimeText(t.at) : ""}
            ${t.operatorName ? " · " + esc(t.operatorName) : ""}${t.accountUsername ? " (TK " + esc(t.accountUsername) + ")" : ""}</div>
        </div>`).join("");

    // Số dòng trên từng tab
    document.getElementById("cntGoods").textContent = detail.lines.length + (detail.returns.length ? " · " + detail.returns.length + " nhận về" : "");
    document.getElementById("cntMoney").textContent = detail.payments.length;
    document.getElementById("cntLog").textContent = detail.timeline.length;

    // In lại: đơn đã xác nhận
    document.getElementById("btnReprint").style.display = g.orderStatus === "COMPLETED" ? "" : "none";
    document.getElementById("dReprintCount").textContent = g.orderStatus === "COMPLETED" ? "Đã in " + g.printCount + " lần" : "";

    // Đổi / trả: hiện với đơn hoàn thành; đã trả toàn bộ hoặc hết hạn thì khóa kèm lý do
    const btnReturn = document.getElementById("btnReturn");
    const block = g.returnStatus === "FULL" ? "Đã trả toàn bộ" : deadlinePassed ? "Hết hạn đổi/trả" : "";
    btnReturn.style.display = g.orderStatus === "COMPLETED" ? "" : "none";
    btnReturn.classList.toggle("disabled", !!block);
    if (block) {
        btnReturn.removeAttribute("href");
        btnReturn.setAttribute("aria-disabled", "true");
    } else {
        btnReturn.href = "longdtta001785.html?invoice=" + inv.salesInvoiceId;
        btnReturn.removeAttribute("aria-disabled");
    }
    document.getElementById("btnReturnText").textContent = block || "Đổi / trả hàng";
}

/* Thanh tiến trình 4 chặng. state: done | warn | current | cancel | idle */
function stepsHtml(g, deadlinePassed) {
    const paidMethods = [...new Set(detail.payments
        .filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE").map(p => p.methodName))].join(" + ");
    const steps = [];

    // 1. Tạo đơn
    steps.push({ title: "Tạo đơn", state: "done",
        text: shortDateTime(g.createdAt) + " · " + esc(g.createdOperatorName || g.accountUsername || "") });

    // 2. Thanh toán
    const paid = Number(g.paidAmount), total = Number(g.totalAmount);
    if (g.paymentStatus === "PARTIALLY_PAID") {
        steps.push({ title: "Thanh toán", state: "warn", text: "Thu thiếu · đã thu " + money(paid) + " / " + money(total) });
    } else if (paid > 0 && paid >= total) {
        steps.push({ title: "Thanh toán", state: "done",
            text: "Đã thu đủ " + money(paid) + (paidMethods ? " · " + esc(paidMethods) : "")
                  + (g.paymentStatus === "OVERPAID" ? " · khách trả dư" : "") });
    } else {
        steps.push({ title: "Thanh toán", state: g.orderStatus === "DRAFT" ? "current" : "idle", text: "Chưa thu" });
    }

    // 3. Hoàn thành / Hủy
    if (g.orderStatus === "COMPLETED") {
        steps.push({ title: "Hoàn thành", state: "done",
            text: "Xác nhận " + new Date(g.confirmedAt).toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" })
                  + (g.returnDeadline ? " · " + (deadlinePassed ? "Hết hạn đổi/trả " : "Hạn đổi/trả ") + shortDate(g.returnDeadline) : "") });
    } else if (g.orderStatus === "CANCELLED") {
        steps.push({ title: "Đã hủy", state: "cancel",
            text: (g.cancelledAt ? shortDateTime(g.cancelledAt) : "") + (g.cancelReason ? " · " + esc(g.cancelReason) : "") });
    } else {
        steps.push({ title: "Hoàn thành", state: "idle", text: "Chờ xác nhận" });
    }

    // 4. Hậu mãi: tóm tắt đổi / trả
    const returnNos = [...new Set(detail.returns.map(r => r.returnNo))];
    const pending = detail.returns.some(r => r.status === "PENDING");
    if (g.orderStatus === "COMPLETED" && (returnNos.length || g.returnStatus !== "NONE" || g.hasExchange)) {
        const parts = [];
        if (g.hasExchange) parts.push("Đổi hàng");
        else if (g.returnStatus === "FULL") parts.push("Trả toàn bộ");
        else if (g.returnStatus === "PARTIAL") parts.push("Trả một phần");
        if (pending) parts.push("Chờ chủ duyệt");
        if (!parts.length && detail.returns.every(r => r.status === "REJECTED")) parts.push("Từ chối đổi/trả");
        if (Number(g.refundedAmount) > 0) parts.push("Hoàn " + money(g.refundedAmount));
        if (g.hasDefect) parts.push("Có hàng lỗi");
        if (returnNos.length) parts.push("Phiếu " + returnNos.map(esc).join(", "));
        steps.push({ title: "Hậu mãi", state: "after", text: parts.join(" · ") });
    } else {
        steps.push({ title: "Hậu mãi", state: "idle", text: "Không phát sinh đổi / trả" });
    }

    return steps.map((s, i) => `
        <li class="inv-step is-${s.state}">
          <span class="inv-step-dot">${s.state === "cancel" ? '<i class="bi bi-x-lg"></i>'
              : s.state === "done" || s.state === "after" ? '<i class="bi bi-check-lg"></i>'
              : s.state === "warn" ? '<i class="bi bi-exclamation-lg"></i>' : i + 1}</span>
          <div class="inv-step-body">
            <div class="inv-step-title">${s.title}</div>
            <div class="inv-step-text">${s.text}</div>
          </div>
        </li>`).join("");
}


/* =====================================================================
   [147] IN LẠI HÓA ĐƠN (không có thuế)
   ===================================================================== */
async function loadStoreInfo() {
    try {
        storeInfo = await getJson(API_OVERVIEW);
    } catch (error) {
        console.error("Không tải được thông tin cửa hàng:", error);
    }
}


function billRow(label, value, cls) {
    return `<div class="bill-kv ${cls || ""}"><span>${label}</span><span>${value}</span></div>`;
}

function showReprint() {
    const { order, extra } = detail;
    const inv = order.invoice;
    const g = detail.general;

    document.getElementById("billStore").textContent = (storeInfo.storeName || "").toUpperCase();
    document.getElementById("billAddress").textContent = storeInfo.address || "";
    document.getElementById("billPhone").textContent = storeInfo.phone ? "ĐT: " + storeInfo.phone : "";
    document.getElementById("billReprint").textContent = reprintText(extra.reprintCount + 1, inv.orderStatus);
    const at = new Date(g.confirmedAt || inv.createdAt);
    document.getElementById("billMeta").innerHTML =
        billRow("Số HĐ", esc(inv.invoiceNo))
        + billRow("Ngày", at.toLocaleDateString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric" })
                  + " " + at.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" }))
        + billRow("Thu ngân", esc(g.confirmedOperatorName || inv.createdOperatorName || inv.cashierName || ""));

    document.getElementById("billItems").innerHTML = order.lines.map(l => `
        <tr class="bill-item-name"><td colspan="3">${esc(l.variantName)} ${weightText(l.weightG)}</td></tr>
        <tr class="bill-item-nums">
          <td>${esc(l.grindName || (l.wholeBean ? "Nguyên hạt" : "Xay sẵn"))}</td>
          <td class="r">${l.quantity}</td>
          <td class="r">${number(l.lineAmount)}</td>
        </tr>`).join("");

    const bags = order.lines.reduce((n, l) => n + l.quantity, 0);
    const cash = detail.payments.find(p => p.paymentKind === "CHARGE" && p.status === "SUCCESS" && p.cashReceived != null);
    document.getElementById("billSums").innerHTML =
        billRow("Tổng số lượng", bags)
        + billRow("TỔNG CỘNG", number(inv.totalAmount), "bill-total")
        + order.payments.filter(p => p.status === "SUCCESS")
            .map(p => billRow((p.paymentKind === "REFUND" ? "Hoàn tiền " : "") + esc(p.methodName),
                              (p.paymentKind === "REFUND" ? "−" : "") + number(p.amount))).join("")
        + (cash ? billRow("Khách đưa", number(cash.cashReceived)) + billRow("Tiền thối", number(cash.changeAmount)) : "");

    document.getElementById("billFooter").innerHTML =
        (storeInfo.footerNote ? `<div>${esc(storeInfo.footerNote)}</div>` : "")
        + "<div>Quét mã QR trên túi để xem thông tin cà phê.</div>"
        + '<div class="bill-thanks">CẢM ƠN QUÝ KHÁCH, HẸN GẶP LẠI!</div>';

    location.hash = "#modal-bill";
}

function reprintText(n, orderStatus) {
    return "BẢN IN LẠI lần " + n + (orderStatus === "CANCELLED" ? " · ĐÃ HỦY" : "");
}

async function printReprint() {
    try {
        const result = await postInvoice({ action: "reprint", id: detail.order.invoice.salesInvoiceId });
        detail.extra.reprintCount = result.reprintCount;
        document.getElementById("billReprint").textContent = reprintText(result.reprintCount, detail.order.invoice.orderStatus);
        loadDetail(detail.order.invoice.salesInvoiceId, true);  // cập nhật số lần in + lịch sử thao tác
    } catch (error) {
        alert(error.message);
        return;
    }
    window.print();
}

/* ---------- Thao tác nhanh ở danh sách ---------- */
let cancelId = null;

function openCancel(id) {
    const r = rowById[id];
    cancelId = id;
    document.getElementById("cancelTitle").textContent = "Hủy đơn " + (r ? r.invoiceNo : "") + "?";
    document.getElementById("cancelNote").value = "";
    document.getElementById("cancelMsg").style.display = "none";
    location.hash = "#modal-huy";
}

async function cancelDraft() {
    if (!cancelId) return;
    const reason = document.getElementById("cancelReason").value;
    const note = document.getElementById("cancelNote").value.trim();
    try {
        const response = await fetch(API_ORDER, {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: new URLSearchParams({ action: "cancel", invoiceId: cancelId, reason: note ? reason + " - " + note : reason })
        });
        const json = await response.json();
        if (!response.ok) throw new Error(json.error || ("Lỗi " + response.status));
        cancelId = null;
        location.hash = "#hoa-don";
        loadList();
    } catch (error) {
        const box = document.getElementById("cancelMsg");
        box.textContent = error.message;
        box.style.display = "block";
    }
}

// In lại ngay từ danh sách: tải chi tiết rồi mở bản xem trước
async function reprintFromList(id) {
    await loadDetail(id);
    if (detail && detail.general && detail.general.salesInvoiceId === id) showReprint();
}

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.getElementById("btnFilter").addEventListener("click", () => { page = 1; syncQuickTabs(); loadList(); });
    // Tab lọc nhanh: bấm 1 chạm, bỏ chọn ô Trạng thái chuyên sâu
    document.getElementById("quickTabs").addEventListener("click", e => {
        const b = e.target.closest("button[data-status]");
        if (!b) return;
        quickStatus = b.dataset.status;
        document.getElementById("fStatus").value = "";
        page = 1;
        syncQuickTabs();
        loadList();
    });
    document.getElementById("fStatus").addEventListener("change", () => {
        quickStatus = "";
        page = 1;
        syncQuickTabs();
        loadList();
    });
    document.getElementById("fKeyword").addEventListener("keydown", e => {
        if (e.key === "Enter") { page = 1; loadList(); }
    });
    document.getElementById("btnClearFilter").addEventListener("click", () => {
        document.getElementById("fKeyword").value = "";
        document.getElementById("fFrom").value = "";
        document.getElementById("fTo").value = "";
        document.getElementById("fMethod").value = "";
        document.getElementById("fStatus").value = "";
        quickStatus = "";
        page = 1;
        syncQuickTabs();
        loadList();
    });
    document.getElementById("btnPrev").addEventListener("click", () => { if (page > 1) { page--; loadList(); } });
    document.getElementById("btnNext").addEventListener("click", () => { if (page < totalPages) { page++; loadList(); } });

    // Bấm 1 dòng -> xem chi tiết; nút ở cột Thao tác làm việc riêng của nó
    document.getElementById("invRows").addEventListener("click", e => {
        const row = e.target.closest("tr[data-id]");
        if (!row) return;
        const id = Number(row.dataset.id);
        const act = e.target.closest("[data-act]");
        if (act) {
            if (act.classList.contains("disabled")) { e.preventDefault(); return; }
            if (act.dataset.act === "cancel") { openCancel(id); return; }
            if (act.dataset.act === "reprint") { reprintFromList(id); return; }
            if (act.dataset.act === "pay" || act.dataset.act === "return") return;      // link sang trang khác
        }
        loadDetail(id);
    });
    document.getElementById("btnDoCancel").addEventListener("click", cancelDraft);

    document.getElementById("btnReprint").addEventListener("click", showReprint);
    document.getElementById("btnPrevInv").addEventListener("click", () => moveDetail(-1));
    document.getElementById("btnNextInv").addEventListener("click", () => moveDetail(1));
    document.getElementById("invTabs").addEventListener("click", e => {
        const b = e.target.closest("button[data-tab]");
        if (b) showTab(b.dataset.tab);
    });
    // Phím tắt khi đang mở chi tiết: ← → chuyển hóa đơn, Esc đóng
    document.addEventListener("keydown", e => {
        if (location.hash !== "#modal-detail" || e.target.closest("input, select, textarea")) return;
        if (e.key === "ArrowLeft") moveDetail(-1);
        if (e.key === "ArrowRight") moveDetail(1);
        if (e.key === "Escape") location.hash = "#hoa-don";
    });
    document.getElementById("btnDoPrint").addEventListener("click", printReprint);
}


/* ---------- Khởi động: mặc định xem hóa đơn hôm nay ---------- */
document.addEventListener("DOMContentLoaded", () => {
    document.getElementById("fFrom").value = todayIso();
    document.getElementById("fTo").value = todayIso();
    bindEvents();
    loadMethods();
    loadStoreInfo();
    loadList();
    // Mở thẳng 1 hóa đơn (?id=...), ví dụ từ trang Đổi / trả
    const openId = new URLSearchParams(location.search).get("id");
    if (openId) loadDetail(Number(openId));
    else if (location.hash.startsWith("#modal")) location.hash = "#hoa-don";   // tải lại trang khi đang mở hộp thoại
});