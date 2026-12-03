/* =====================================================================
   TRANG HÓA ĐƠN (longdtta001782)
   147 in lại · 148–152 danh sách + lọc · 153 chi tiết · 154 hủy đơn đã xác nhận
   156/158 hoàn kho đúng lô · 157 trừ tiền (khoản hoàn tiền mặt)
   API: ../../api/hoa-don (SalesInvoiceController)
        ../../api/ban-hang/don?action=overview (thông tin cửa hàng in trên hóa đơn)
   ===================================================================== */

const API_INVOICE = "../../api/hoa-don";
const API_OVERVIEW = "../../api/ban-hang/don?action=overview";

const STATUS_TEXT = {
    DRAFT: ["Chờ thanh toán", "status-DRAFT"],
    COMPLETED: ["Đã xác nhận", "status-COMPLETED"],
    CANCELLED: ["Đã hủy", "status-cancel"]
};

let page = 1;
let totalPages = 1;
let selectedId = null;
let detail = null;        // {order:{invoice,lines,payments,allocations}, extra:{...}, canCancel}
let storeInfo = {};       // system_settings invoice.* (storeName, address, phone, footerNote, vatRate)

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
        status: document.getElementById("fStatus").value,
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

    document.getElementById("invRows").innerHTML = data.rows.length === 0
        ? `<tr><td colspan="6" class="muted">Không có hóa đơn phù hợp.</td></tr>`
        : data.rows.map(rowHtml).join("");
}

function rowHtml(r) {
        const [text, css] = STATUS_TEXT[r.orderStatus] || [r.orderStatus, ""];
    let sub = "";
    if (r.paymentStatus === "PARTIALLY_PAID") sub += '<span class="sub">Thu thiếu</span> ';
    if (r.paymentStatus === "OVERPAID") sub += '<span class="sub">Thu dư</span> ';
    if (r.returnStatus !== "NONE") sub += '<span class="sub">' + (r.returnStatus === "FULL" ? "Trả toàn bộ" : "Trả 1 phần") + '</span> ';
    if (r.hasExchange) sub += '<span class="sub">Có đổi hàng</span> ';
    if (r.refundStatus !== "NONE") sub += '<span class="sub">Đã hoàn tiền</span> ';
    if (r.hasRejectedReturn) sub += '<span class="sub" style="color:#B91C1C">⚠ Từng bị từ chối đổi/trả</span>';
    return `
        <tr data-id="${r.salesInvoiceId}" class="${r.salesInvoiceId === selectedId ? "row-selected" : ""}">
          <td><a href="#hoa-don" class="link">${esc(r.invoiceNo)}</a></td>
          <td>${dateTimeText(r.createdAt)}</td>
          <td>${esc(r.cashierName)}</td>
          <td class="num">${money(r.totalAmount)}</td>
          <td>${r.paymentMethods ? esc(r.paymentMethods) : '<span class="muted">—</span>'}</td>
          <td><span class="status ${css}">${text}</span> ${sub}</td>
        </tr>`;
}

/* =====================================================================
   [153] CHI TIẾT
   ===================================================================== */
let detailRequest = 0;    // số thứ tự lần bấm xem chi tiết, chỉ vẽ kết quả của lần bấm mới nhất

async function loadDetail(id) {
    const requestNo = ++detailRequest;
    selectedId = id;
    document.querySelectorAll("#invRows tr").forEach(tr =>
        tr.classList.toggle("row-selected", Number(tr.dataset.id) === id));
    try {
        const data = await getJson(API_INVOICE + "?id=" + id);
        if (requestNo !== detailRequest) return;          // đã bấm sang hóa đơn khác
        detail = data;
        renderDetail();
    } catch (error) {
        if (requestNo === detailRequest) showDetailMessage(error.message);
    }
}

function showDetailMessage(text) {
    const box = document.getElementById("detailMsg");
    box.textContent = text;
    box.style.display = text ? "block" : "none";
}

/* Nhãn tiếng Việt cho các mã trạng thái / thao tác */
const LABEL = {
    DRAFT: "Đơn chờ", COMPLETED: "Hoàn thành", CANCELLED: "Đã hủy",
    UNCOMPLETED: "Chưa thanh toán", PARTIALLY_COMPLETED: "Thanh toán thiếu", COMPLETED: "Đã thanh toán", OVERCOMPLETED: "Khách trả dư",
    CHARGE: "THU VÀO", REFUND: "CHI HOÀN",
    RETURN: "Hoàn hàng", EXCHANGE: "Đổi hàng", COUNTER: "Tại quầy", AFTER_LEAVE: "Sau khi rời quầy",
    DRAFT: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối",
    RESALABLE: "Cộng lại kho bán", DEFECTIVE: "Kho hàng lỗi",
    HOLD: "đang giữ", DISPOSED: "đã xuất hủy", RELEASED: "đã trả về kho bán",
    SUCCESS: "Thành công", FAILED: "Thất bại",
    CREATE_INVOICE: "Tạo đơn", PAYMENT_RECEIVED: "Nhận tiền", CONFIRM_INVOICE: "Xác nhận đơn",
    EXPORT_INVOICE: "In hóa đơn", REPRINT_INVOICE: "In lại hóa đơn",
    CANCEL_DRAFT_INVOICE: "Hủy đơn chờ", CANCEL_COMPLETED_INVOICE: "Hủy đơn đã xác nhận (cũ)", EDIT_COMPLETED_INVOICE: "Sửa đơn (cũ)",
    CLOSE_PAYMENT: "Đóng giao dịch", ACCEPT_LATE_PAYMENT: "Nhận tiền chuyển trễ", REFUND_OVERCOMPLETED: "Hoàn tiền trả dư",
    CREATE_RETURN: "Tạo phiếu đổi/trả", APPROVE_RETURN: "Duyệt đổi/trả", REJECT_RETURN: "Từ chối đổi/trả tại quầy",
    REJECT_RETURN_REQUEST: "Chủ từ chối đổi/trả", REFUND_RETURN: "Hoàn tiền đổi/trả",
    DISPOSE_RETURN_DEFECT: "Xuất hủy hàng lỗi", RELEASE_RETURN_DEFECT: "Trả hàng lỗi về kho bán"
};
const label = code => LABEL[code] || code || "";

function badge(text, color) {
    return `<span class="status" style="background:${color};color:#fff;margin:0 4px 4px 0;display:inline-block">${esc(text)}</span>`;
}

function kv(name, value) {
    return `<div class="kv"><span>${name}</span><span>${value}</span></div>`;
}

function renderDetail() {
    const g = detail.general;
    const inv = detail.order.invoice;

    document.getElementById("detailEmpty").style.display = "none";
    document.getElementById("detailBox").style.display = "block";
    showDetailMessage("");

    document.getElementById("dNo").textContent = g.invoiceNo;
    document.getElementById("dMeta").textContent = dateTimeText(g.createdAt);
    const status = document.getElementById("dStatus");
    status.textContent = label(g.orderStatus);
    status.className = "status " + ({ DRAFT: "status-DRAFT", COMPLETED: "status-COMPLETED", CANCELLED: "status-cancel" }[g.orderStatus] || "");

    // Nhãn: trạng thái tiền + đổi/trả + cờ cảnh báo
    let badges = badge(label(g.paymentStatus), g.paymentStatus === "COMPLETED" ? "#16A34A" : "#8B5A2B");
    if (g.returnStatus !== "NONE") badges += badge(g.returnStatus === "FULL" ? "Trả toàn bộ" : "Trả 1 phần", "#D97706");
    if (g.hasExchange) badges += badge("Có đổi hàng", "#D97706");
    if (g.hasReturn) badges += badge("Có hoàn hàng", "#D97706");
    if (g.hasDefect) badges += badge("Có hàng lỗi", "#B45309");
    if (g.refundStatus !== "NONE") badges += badge(g.refundStatus === "FULL" ? "Hoàn tiền toàn bộ" : "Hoàn tiền 1 phần", "#8B5A2B");
    if (g.hasRejectedReturn) badges += badge("⚠ Từng bị từ chối đổi/trả", "#B91C1C");
    document.getElementById("dBadges").innerHTML = badges;

    // KHỐI 1
    const deadlinePassed = g.returnDeadline && new Date(g.returnDeadline) < new Date();
    document.getElementById("dGeneral").innerHTML =
        (g.parentInvoiceNo ? kv("Đơn gốc", esc(g.parentInvoiceNo)) : "")
        + (g.childInvoiceNos ? kv("Đơn đổi mới", esc(g.childInvoiceNos)) : "")
        + kv("Tạo lúc", dateTimeText(g.createdAt))
        + (g.confirmedAt ? kv("Xác nhận lúc", dateTimeText(g.confirmedAt)) : "")
        + (g.returnDeadline ? kv("Hạn đổi/trả", dateTimeText(g.returnDeadline) + (deadlinePassed ? " (đã hết hạn)" : "")) : "")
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
        + kv("Tổng tiền (gồm VAT)", "<b>" + money(g.totalAmount) + "</b>")
        + kv("Trong đó thuế GTGT", money(g.vatAmount))
        + kv("Đã thu", money(g.COMPLETEDAmount))
        + kv("Đã hoàn lại", money(g.refundedAmount))
        + kv("Doanh thu thực giữ", "<b>" + money(g.netRevenue) + "</b>");

    // KHỐI 2a: hàng đã xuất theo lô
    document.getElementById("dLines").innerHTML = detail.lines.length === 0
        ? '<tr><td colspan="5" class="muted">Chưa có hàng.</td></tr>'
        : detail.lines.map(l => `
        <tr>
          <td>${esc(l.variantName)}
            <div class="sub">${weightText(l.weightG)} · ${esc(l.grindName)} · ${esc(l.sku)}</div>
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
            : r.status === "DRAFT" ? "Cửa hàng đang giữ, chờ chủ duyệt"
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
          <div class="sub">${dateTimeText(p.COMPLETEDAt || p.createdAt)}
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

    // In lại: đơn đã xác nhận
        document.getElementById("dPrintBox").style.display = g.orderStatus === "COMPLETED" ? "flex" : "none";
    document.getElementById("dReprintCount").textContent = "Đã in " + g.printCount + " lần";      // cập nhật số lần in + lịch sử thao tác

    // Đổi / trả: đơn đã xác nhận, còn hạn
    document.getElementById("dReturnBox").style.display =
        g.orderStatus === "COMPLETED" && !deadlinePassed ? "flex" : "none";
    document.getElementById("btnReturn").href = "longdtta001785.html?invoice=" + inv.salesInvoiceId;
}


/* =====================================================================
   [147] IN LẠI HÓA ĐƠN (giá đã gồm VAT, tách dòng thuế theo invoice.vat_rate)
   ===================================================================== */
async function loadStoreInfo() {
    try {
        storeInfo = await getJson(API_OVERVIEW);
    } catch (error) {
        console.error("Không tải được thông tin cửa hàng:", error);
    }
}

/** Tổng đã gồm VAT -> tiền chưa thuế + thuế (làm tròn đồng) */
function vatHtml(total) {
    const rate = Number(storeInfo.vatRate || 0);
    if (!rate) return "";
    const beforeTax = Math.round(Number(total) / (1 + rate / 100));
    return `<div class="kv"><span>Tiền hàng chưa thuế</span><span>${money(beforeTax)}</span></div>
            <div class="kv"><span>Thuế GTGT ${rate}%</span><span>${money(Number(total) - beforeTax)}</span></div>`;
}

function showReprint() {
    const { order, extra } = detail;
    const inv = order.invoice;

    document.getElementById("billStore").textContent = (storeInfo.storeName || "").toUpperCase();
    document.getElementById("billAddress").textContent = storeInfo.address || "";
        document.getElementById("billPhone").textContent = [
        storeInfo.phone ? "ĐT: " + storeInfo.phone : "",
        storeInfo.taxCode ? "MST: " + storeInfo.taxCode : ""
    ].filter(Boolean).join(" · ");
    document.getElementById("billReprint").textContent = "(BẢN IN LẠI lần " + (extra.reprintCount + 1) + ")"
        + (inv.orderStatus === "CANCELLED" ? " - ĐÃ HỦY" : "");
    document.getElementById("billNo").textContent = "Số: " + inv.invoiceNo;
    document.getElementById("billMeta").textContent =
        dateTimeText(inv.createdAt) + " · Thu ngân: " + (inv.cashierName || "");

    document.getElementById("billItems").innerHTML = order.lines.map(l => `
        <div class="bill-item">
          <div>${esc(l.variantName)} ${weightText(l.weightG)} ${l.wholeBean ? "nguyên hạt" : "xay sẵn"}</div>
          <div class="kv"><span>${l.quantity} x ${number(l.unitPrice)}</span><span>${number(l.lineAmount)}</span></div>
        </div>`).join("");
    document.getElementById("billVat").innerHTML = vatHtml(inv.totalAmount);
    document.getElementById("billTotal").textContent = money(inv.totalAmount);

    document.getElementById("billPayments").innerHTML = order.payments
        .filter(p => p.status === "SUCCESS")
        .map(p => `<div class="kv"><span>${p.paymentKind === "REFUND" ? "Hoàn tiền " : ""}${esc(p.methodName)}</span>
                     <span>${p.paymentKind === "REFUND" ? "−" : ""}${money(p.amount)}</span></div>`)
        .join("");

    document.getElementById("billFooter").innerHTML =
        esc(storeInfo.footerNote || "Cảm ơn quý khách!") + "<br />Quét mã QR trên túi để xem thông tin cà phê.";

    location.hash = "#modal-bill";
}

async function printReprint() {
    try {
        const result = await postInvoice({ action: "reprint", id: detail.order.invoice.salesInvoiceId });
        detail.extra.reprintCount = result.reprintCount;
        document.getElementById("billReprint").textContent = "(BẢN IN LẠI lần " + result.reprintCount + ")"
            + (detail.order.invoice.orderStatus === "CANCELLED" ? " - ĐÃ HỦY" : "");
        loadDetail(detail.order.invoice.salesInvoiceId);      // cập nhật số lần in + lịch sử thao tác
    } catch (error) {
        alert(error.message);
        return;
    }
    window.print();
}

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.getElementById("btnFilter").addEventListener("click", () => { page = 1; loadList(); });
    document.getElementById("fKeyword").addEventListener("keydown", e => {
        if (e.key === "Enter") { page = 1; loadList(); }
    });
    document.getElementById("btnClearFilter").addEventListener("click", () => {
        document.getElementById("fKeyword").value = "";
        document.getElementById("fFrom").value = "";
        document.getElementById("fTo").value = "";
        document.getElementById("fMethod").value = "";
        document.getElementById("fStatus").value = "";
        page = 1;
        loadList();
    });
    document.getElementById("btnPrev").addEventListener("click", () => { if (page > 1) { page--; loadList(); } });
    document.getElementById("btnNext").addEventListener("click", () => { if (page < totalPages) { page++; loadList(); } });

    // Bấm 1 dòng -> xem chi tiết
    document.getElementById("invRows").addEventListener("click", e => {
        const row = e.target.closest("tr[data-id]");
        if (row) loadDetail(Number(row.dataset.id));
    });

    document.getElementById("btnReprint").addEventListener("click", showReprint);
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
});