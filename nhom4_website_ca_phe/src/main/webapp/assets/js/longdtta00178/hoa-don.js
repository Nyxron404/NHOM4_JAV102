/* =====================================================================
   TRANG HÓA ĐƠN (longdtta00178)
   147 in lại · 148–152 danh sách + lọc · 153 chi tiết · 154 hủy đơn đã xác nhận
   156/158 hoàn kho đúng lô · 157 trừ tiền (khoản hoàn tiền mặt)
   API: ../../api/hoa-don (SalesInvoiceController)
        ../../api/ban-hang/don?action=overview (thông tin cửa hàng in trên hóa đơn)
   ===================================================================== */

const API_INVOICE = "../../api/hoa-don";
const API_OVERVIEW = "../../api/ban-hang/don?action=overview";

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
    if (gram == null) return "";
    return gram >= 1000 ? (gram / 1000) + "kg" : gram + "g";
}

/** Tên hàng = tên biến thể + khối lượng của lô (07/12: khối lượng nằm ở lô) */
function itemName(name, gram) {
    const w = weightText(gram);
    return w ? name + " " + w : name;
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
        ? `<tr><td colspan="6" class="muted">Không có hóa đơn phù hợp.</td></tr>`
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
        </tr>`;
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
    CANCEL_PENDING_INVOICE: "Hủy đơn chờ", AUTO_CANCEL_DRAFT: "Tự hủy đơn chờ quá hạn",
    EXCHANGE_CREDIT: "Cấn trừ tiền hàng hoàn", DISPOSE: "Xuất hủy hàng",
    ATTACH_REFUND_PROOF: "Bổ sung chứng từ hoàn tiền",
    REFUND_PAID: "Chi hoàn tiền", REFUND_AUTO: "Thối tiền mặt tại quầy", CREDIT_TO_EXCHANGE: "Cấn trừ sang đơn đổi",
    ENABLE_PAYMENT_METHOD: "Bật phương thức thanh toán", DISABLE_PAYMENT_METHOD: "Tắt phương thức thanh toán", CANCEL_PAID_INVOICE: "Hủy đơn đã xác nhận (cũ)", EDIT_PAID_INVOICE: "Sửa đơn (cũ)",
    CLOSE_PAYMENT: "Đóng giao dịch", ACCEPT_LATE_PAYMENT: "Nhận tiền chuyển trễ", REFUND_OVERPAID: "Hoàn tiền trả dư",
    CREATE_RETURN: "Tạo phiếu đổi/trả", APPROVE_RETURN: "Duyệt đổi/trả", REJECT_RETURN: "Từ chối đổi/trả tại quầy",
    REJECT_RETURN_REQUEST: "Chủ từ chối đổi/trả", REFUND_RETURN: "Hoàn tiền đổi/trả",
    DISPOSE_RETURN_DEFECT: "Xuất hủy hàng lỗi", RELEASE_RETURN_DEFECT: "Trả hàng lỗi về kho bán"
};
const label = code => LABEL[code] || code || "";

// Thao tác do hệ thống tự chạy (job nền), không có người bấm
const SYSTEM_ACTIONS = ["AUTO_CANCEL_DRAFT"];
const autoCancelled = () => (detail.timeline || []).some(t => t.action === "AUTO_CANCEL_DRAFT");

function kv(name, value) {
    return `<div class="kv"><span>${name}</span><span>${value}</span></div>`;
}

/* Tiền của 1 phiếu đã duyệt: giá trị hàng hoàn -> cấn trừ đơn đổi -> hoàn khách phần dư / khách bù thêm */
function slipMoneyHtml(slip) {
    if (slip.status !== "APPROVED") return "";
    const value = Number(slip.returnValue), credit = Number(slip.creditAmount), back = Number(slip.cashBackAmount);
    const rows = [["Giá trị hàng hoàn", money(value)]];
    if (slip.requestType === "EXCHANGE") {
        if (slip.newInvoiceStatus === "DRAFT") {
            rows.push(["Đơn đổi " + esc(slip.newInvoiceNo || ""), "Đang lập, chưa cấn trừ"]);
        } else if (slip.newInvoiceStatus === "COMPLETED") {
            rows.push(["Cấn trừ vào " + esc(slip.newInvoiceNo || "đơn đổi"), "−" + money(credit)]);
            const topUp = Number(slip.newInvoiceTotal) - credit;
            if (topUp > 0) rows.push(["Khách bù thêm", money(topUp)]);
        }
    }
    const left = value - credit - back;
    if (left > 0 && (slip.requestType !== "EXCHANGE" || slip.newInvoiceStatus === "COMPLETED")) {
        rows.push([slip.requestType === "EXCHANGE" ? "Chờ hoàn phần dư" : "Chờ hoàn tiền", money(left)]);
    }
    return `<table class="table table-sm ret-money"><tbody>${rows.map(([k, v]) =>
        `<tr><td>${k}</td><td class="num">${v}</td></tr>`).join("")}</tbody></table>`;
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
    document.getElementById("dSteps").innerHTML = stepsHtml(g);

    // KHỐI 1
    document.getElementById("dGeneral").innerHTML =
        (g.parentInvoiceNo ? kv("Đơn gốc", esc(g.parentInvoiceNo)) : "")
        + (g.parentReturnNo ? kv("Phiếu đổi", esc(g.parentReturnNo)) : "")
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
              + kv("Người hủy", autoCancelled() ? "Hệ thống"
                    : esc(g.cancelledOperatorName || detail.extra.cancelledByName || ""))
              + kv("Lý do hủy", esc(g.cancelReason))
            : "")
        + '<div style="border-top:1px dashed #EAE2D6;margin:6px 0"></div>'
        + kv("Tổng tiền", "<b>" + money(g.totalAmount) + "</b>")
        + (Number(g.exchangeCreditUsed) > 0
            ? kv("Cấn trừ từ hàng hoàn", "−" + money(g.exchangeCreditUsed))
              + kv("Khách bù thêm", money(Number(g.paidAmount) - Number(g.exchangeCreditUsed)))
            : "")
        + kv("Đã thu", money(g.paidAmount))
        + kv("Đã hoàn lại", money(g.refundedAmount))
        + kv("Doanh thu thực giữ", "<b>" + money(g.netRevenue) + "</b>");

    // KHỐI 2a: hàng đã xuất theo lô. Đơn đổi: mọi dòng là hàng đổi.
    // Cột "Đã hoàn về": số túi đã hoàn, kèm phiếu và loại (túi đi theo phiếu đổi vẫn là hoàn hàng)
    const isExchangeOrder = !!g.parentInvoiceNo;
    const slipsOf = l => !l.returnSlips ? "" : l.returnSlips.split(",").map(x => {
        const [no, type, qty] = x.split("|");
        return `<div><button type="button" class="ret-jump" data-goto-ret="${esc(no)}" title="Xem phiếu ở tab Đổi / trả">${qty} · ${esc(no)} · ${type === "EXCHANGE" ? "đổi" : "trả"}</button></div>`;
    }).join("");
    document.getElementById("dLines").innerHTML = detail.lines.length === 0
        ? '<tr><td colspan="6" class="muted">Chưa có hàng.</td></tr>'
        : detail.lines.map(l => `
        <tr>
          <td>${esc(itemName(l.variantName, l.weightG))}${isExchangeOrder ? ' <span class="tag-ex">Hàng đổi</span>' : ""}
            <div class="sub">${esc(l.grindName)} · HSD ${dateText(l.expiryDate)}</div></td>
          <td><span class="lot-code">${esc(l.lotCode)}</span></td>
          <td class="num">${l.quantity}</td>
          <td class="num">${l.returnedQty > 0 ? "<b>" + l.returnedQty + "</b>" + slipsOf(l) : "0"}</td>
          <td class="num">${money(l.unitPrice)}</td>
          <td class="num">${money(l.amount)}</td>
        </tr>`).join("") + `
        <tr class="row-total"><td colspan="5">Tổng tiền</td><td class="num">${money(g.totalAmount)}</td></tr>`;

    // KHỐI 2b → tab Đổi / trả: mỗi phiếu 1 thẻ, ai làm gì (lập · duyệt · hoàn / cấn trừ · người nhận) + hàng + ảnh thu gọn
    const slips = [];
    detail.returns.forEach(r => {
        let slip = slips.find(x => x.returnNo === r.returnNo);
        if (!slip) { slip = Object.assign({ items: [] }, r); slips.push(slip); }
        if (r.variantName) slip.items.push(r);
    });
    document.getElementById("tabReturnsBtn").hidden = slips.length === 0;
    document.getElementById("dReturns").innerHTML = slips.map(slipCard).join("");

    // KHỐI 3: dòng tiền, mỗi dòng 1 giao dịch. Chi tiết gọn: thu = khách đưa / thối hoặc mã GD; hoàn = phiếu + người nhận (bấm xem chứng từ)
    document.getElementById("dPayments").innerHTML = detail.payments.length === 0
        ? '<div class="muted">Chưa có giao dịch.</div>'
        : `<table class="table table-sm inv-money">
            <thead><tr><th>Thời gian</th><th>Loại</th><th>Phương thức</th><th class="num">Số tiền</th>
                       <th>Người thực hiện</th><th>Chi tiết</th></tr></thead>
            <tbody>${detail.payments.map(p => {
                const refund = p.paymentKind === "REFUND";
                const credit = p.methodCode === "EXCHANGE_CREDIT";
                return `<tr class="${refund ? (credit ? "row-credit" : "row-refund") : "row-charge"} ${p.status === "SUCCESS" ? "" : "row-dim"}">
                  <td class="nowrap">${shortDateTime(p.paidAt || p.createdAt)}</td>
                  <td>${refund ? (credit ? "Cấn trừ" : "Chi hoàn") : "Thu vào"}
                      ${p.status === "SUCCESS" ? "" : `<div><span class="b-neutral">${label(p.status)}</span></div>`}</td>
                  <td>${credit ? "Cấn trừ nội bộ" : esc(p.methodName)}</td>
                  <td class="num nowrap"><b>${refund ? "−" : ""}${money(p.amount)}</b></td>
                  <td class="wrap">${esc(p.operatorName || "—")}</td>
                  <td class="sub-cell">${paymentDetail(p)}</td>
                </tr>`;
            }).join("")}</tbody>
          </table>`;

    // KHỐI 4: lịch sử thao tác, dưới tên thao tác là chi tiết (số tiền · phương thức · phiếu · người nhận)
    document.getElementById("dTimeline").innerHTML = detail.timeline.length === 0
        ? '<div class="muted">Chưa có thao tác.</div>'
        : `<table class="table table-sm inv-log">
            <thead><tr><th>Thời gian</th><th>Thao tác</th><th>Người thực hiện</th><th>Tài khoản</th></tr></thead>
            <tbody>${detail.timeline.map(t => {
                const info = [t.amount != null ? money(t.amount) : "", t.methodName || "", t.note || ""].filter(Boolean);
                return `<tr>
                  <td class="nowrap">${t.at ? shortDateTime(t.at) : NO_TIME}</td>
                  <td><b>${esc(label(t.action))}</b>${info.length ? `<div class="sub">${esc(info.join(" · "))}</div>` : ""}</td>
                  <td>${SYSTEM_ACTIONS.includes(t.action) ? "Hệ thống" : esc(t.operatorName || "—")}</td>
                  <td>${SYSTEM_ACTIONS.includes(t.action) ? "Tự động" : esc(t.accountUsername || "—")}</td>
                </tr>`;
            }).join("")}</tbody>
          </table>`;

    // Số dòng trên từng tab
    document.getElementById("cntGoods").textContent = detail.lines.length;
    document.getElementById("cntReturns").textContent = slips.length;
    document.getElementById("cntMoney").textContent = detail.payments.length;
    document.getElementById("cntLog").textContent = detail.timeline.length;
    const active = document.querySelector("#invTabs button.active");
    if (active && active.hidden) showTab("goods");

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
        btnReturn.href = "doi-tra.html?invoice=" + inv.salesInvoiceId;
        btnReturn.removeAttribute("aria-disabled");
    }
    document.getElementById("btnReturnText").textContent = block || "Đổi / trả hàng";
}

/* Thẻ 1 phiếu đổi / trả: đầu thẻ · khách · ai làm gì · hàng · tiền của phiếu · ảnh thu gọn */
function slipCard(slip) {
    const images = detail.returnImages.filter(i => i.returnNo === slip.returnNo);
    const pays = detail.payments.filter(p => p.salesReturnId === slip.salesReturnId && p.paymentKind === "REFUND" && p.status === "SUCCESS");
    const step = (icon, title, who, state) => `<div class="ret-step ${state || ""}"><i class="bi ${icon}"></i>
        <div><small>${title}</small><div>${who}</div></div></div>`;
    const steps = [];
    steps.push(step("bi-pencil-square", "Lập phiếu",
        esc(slip.createdOperatorName || "—") + (slip.createdAt ? " · " + shortDateTime(slip.createdAt) : "")));
    if (slip.status === "PENDING") steps.push(step("bi-hourglass-split", "Duyệt", "Chờ chủ duyệt", "wait"));
    else if (slip.status === "REJECTED") steps.push(step("bi-x-circle", "Từ chối",
        esc(slip.reviewedOperatorName || "—") + (slip.reviewedAt ? " · " + shortDateTime(slip.reviewedAt) : "")
        + (slip.reviewNote ? `<div class="sub">${esc(slip.reviewNote)}</div>` : ""), "bad"));
    else steps.push(step("bi-check2-circle", slip.channel === "COUNTER" ? "Duyệt tại quầy" : "Duyệt",
        esc(slip.reviewedOperatorName || slip.createdOperatorName || "—") + (slip.reviewedAt ? " · " + shortDateTime(slip.reviewedAt) : "")));
    pays.forEach(p => {
        if (p.methodCode === "EXCHANGE_CREDIT") {
            steps.push(step("bi-arrow-left-right", "Cấn trừ sang " + esc(slip.newInvoiceNo || "đơn đổi"),
                money(p.amount) + " · " + shortDateTime(p.paidAt)));
            return;
        }
        steps.push(step(p.methodCode === "CASH" ? "bi-cash" : "bi-bank", p.isAuto ? "Thối tiền mặt tại quầy" : "Hoàn tiền",
            `<b>${money(p.amount)}</b> · ${esc(p.methodName)} · ${esc(p.operatorName || "—")} · ${shortDateTime(p.paidAt)}`));
        steps.push(step("bi-person-check", "Người nhận", receiverHtml(p), p.hasProof ? "" : "bad"));
    });
    if (slip.status === "APPROVED") {
        const left = Number(slip.returnValue) - Number(slip.creditAmount) - Number(slip.cashBackAmount);
        if (slip.requestType === "EXCHANGE" && slip.newInvoiceStatus === "DRAFT") steps.push(step("bi-hourglass-split", "Cấn trừ", "Đơn đổi đang lập", "wait"));
        else if (left > 0 && !(slip.requestType === "EXCHANGE" && Number(slip.newInvoiceTotal) >= Number(slip.returnValue))) {
            steps.push(step("bi-hourglass-split", "Hoàn tiền", "Chờ hoàn " + money(left), "wait"));
        }
    }
    return `
    <div class="ret-card" id="ret-${esc(slip.returnNo)}">
      <div class="ret-head">
        <b>${esc(slip.returnNo)}</b>
        <span class="st-sub">${label(slip.requestType)}</span>
        <span class="st-sub">${returnTiming(slip)}</span>
        <span class="ret-status is-${(slip.status || "").toLowerCase()}">${label(slip.status)}</span>
        <a class="link ret-open" href="doi-tra.html?return=${slip.salesReturnId}" target="_blank"><i class="bi bi-box-arrow-up-right"></i> Mở phiếu</a>
      </div>
      <div class="ret-cust">${slip.customerName ? `<i class="bi bi-person"></i> ${esc(slip.customerName)} · ${esc(slip.customerPhone || "")} · ` : ""}${esc(slip.reason || "")}</div>
      <div class="ret-flow">${steps.join("")}</div>
      <table class="table table-sm ret-items">
        <thead><tr><th>Hàng hoàn</th><th>Lô</th><th class="num">SL</th><th>Kho đích</th></tr></thead>
        <tbody>${slip.items.map(r => {
            const target = r.status === "REJECTED" ? "Không nhận hàng"
                : r.status === "PENDING" ? "Cửa hàng đang giữ, chờ chủ duyệt"
                : label(r.itemCondition) + (r.defectStatus ? " · " + label(r.defectStatus) : "");
            return `<tr>
              <td>${esc(itemName(r.variantName, r.weightG))}</td>
              <td><span class="lot-code">${esc(r.lotCode || "")}</span></td>
              <td class="num">${r.quantity == null ? "" : r.quantity}</td>
              <td>${target}</td>
            </tr>`;
        }).join("") || '<tr><td colspan="4" class="muted">Không có dòng hàng.</td></tr>'}</tbody>
      </table>
      ${slipMoneyHtml(slip)}
      ${images.length ? `<details class="ret-photos"><summary><i class="bi bi-images"></i> ${images.length} ảnh kiểm bao bì</summary>
          <div class="ret-images">${images.map(i =>
            `<a href="${esc(i.imageUrl)}" target="_blank"><img src="${esc(i.imageUrl)}" alt="Ảnh phiếu ${esc(i.returnNo)}" loading="lazy"></a>`).join("")}</div>
        </details>` : ""}
    </div>`;
}

/** Người nhận tiền + chứng từ của 1 khoản hoàn */
function receiverHtml(p) {
    if (!p.hasProof) {
        return `<span class="text-danger"><i class="bi bi-exclamation-triangle"></i> Chưa có chứng từ</span>`
            + (p.salesReturnId ? ` · <a class="link" href="doi-tra.html?return=${p.salesReturnId}" target="_blank">Bổ sung</a>` : "");
    }
    const parts = [`<b>${esc(p.receiverName)}</b> · ${esc(p.receiverPhone)}`];
    if (p.receiverNote) parts.push("nhận hộ: " + esc(p.receiverNote));
    if (p.bankTxnRef) parts.push(esc(p.bankName) + " ••••" + esc(p.accountLast4) + " · " + esc(p.accountHolder) + " · GD " + esc(p.bankTxnRef));
    if (p.proofImage) parts.push(`<a class="link" href="${esc(p.proofImage)}" target="_blank"><i class="bi bi-image"></i> Chứng từ</a>`);
    else if (p.isAuto) parts.push("tự thối tại quầy");
    return parts.join(" · ");
}

/** Cột Chi tiết của tab Dòng tiền */
function paymentDetail(p) {
    if (p.paymentKind === "CHARGE") {
        const out = [];
        if (p.referenceCode || p.gatewayTxnNo) out.push("Mã GD " + esc(p.referenceCode || p.gatewayTxnNo) + (p.bankCode ? " · " + esc(p.bankCode) : ""));
        if (p.cashReceived != null) {
            out.push((p.methodCode === "CASH" ? "Khách đưa " : "Khách chuyển ") + money(p.cashReceived)
                + (Number(p.changeAmount) > 0 ? " · thối " + money(p.changeAmount) : ""));
        }
        return out.join("<br>") || "—";
    }
    if (p.methodCode === "EXCHANGE_CREDIT") {
        const slip = detail.returns.find(r => r.salesReturnId === p.salesReturnId);
        return esc(p.returnNo || "") + (slip && slip.newInvoiceNo ? " · sang " + esc(slip.newInvoiceNo) : "");
    }
    const head = p.returnNo
        ? `<button type="button" class="ret-jump" data-goto-ret="${esc(p.returnNo)}">${esc(p.returnNo)}</button>` : "Hoàn thu dư";
    if (!p.hasProof) return head + ` · <span class="text-danger">Chưa có chứng từ</span>`;
    return `<details class="pay-proof"><summary>${head} · ${esc(p.receiverName)} <i class="bi bi-paperclip"></i></summary>
        <div>${receiverHtml(p)}</div></details>`;
}

/* Thời điểm đổi/trả so với lúc mua: COUNTER = khách chưa rời quầy (≤ 30 phút), AFTER_LEAVE = khách quay lại sau */
function returnTiming(slip) {
    const g = detail.general;
    let gap = "";
    if (g.confirmedAt && slip.createdAt) {
        const minutes = Math.max(0, Math.round((new Date(slip.createdAt) - new Date(g.confirmedAt)) / 60000));
        gap = minutes < 60 ? minutes + " phút"
            : minutes < 24 * 60 ? Math.floor(minutes / 60) + " giờ"
            : Math.floor(minutes / (24 * 60)) + " ngày";
    }
    if (slip.channel === "COUNTER") return "Ngay sau khi mua" + (gap ? " · " + gap : "");
    if (slip.channel === "AFTER_LEAVE") return "Khách quay lại" + (gap ? " · " + gap + " sau" : "");
    return label(slip.channel);
}

/* Thanh tiến trình 4 chặng: dưới mỗi chặng chỉ có ngày giờ (chưa tới: --/-- --:--).
   state: done | warn | unpaid | current | cancel | after | idle
   Đơn hủy: chặng 2 tô vàng, "Chưa thanh toán" (chưa thu đồng nào, không có giờ)
            hoặc "Thu một phần" (có tiền vào, giờ = lần nhận tiền cuối) */
const NO_TIME = "--/-- --:--";

function stepsHtml(g) {
    const charges = detail.payments.filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE");
    const lastPaid = charges.map(p => p.paidAt || p.createdAt).filter(Boolean).sort().pop();
    const firstReturn = detail.returns.map(r => r.createdAt).filter(Boolean).sort()[0];
    const hasAfterSale = g.orderStatus === "COMPLETED"
        && (detail.returns.length > 0 || g.returnStatus !== "NONE" || g.hasExchange);
    const paid = Number(g.paidAmount), total = Number(g.totalAmount);

    const cancelled = g.orderStatus === "CANCELLED";
    const payStep = cancelled
        ? (paid > 0 ? { title: "Thu một phần", state: "warn", at: lastPaid }
                    : { title: "Chưa thanh toán", state: "unpaid", at: null })
        : { title: "Thanh toán", at: lastPaid,
            state: g.paymentStatus === "PARTIALLY_PAID" ? "warn"
                 : paid > 0 && paid >= total ? "done"
                 : g.orderStatus === "DRAFT" ? "current" : "idle" };
    if (payStep.state === "current") payStep.title = "Chờ thanh toán";      // đơn chờ chưa thu đồng nào

    const steps = [
        { title: "Tạo đơn", state: "done", at: g.createdAt },
        payStep,
        g.orderStatus === "CANCELLED"
            ? { title: "Đã hủy", state: "cancel", at: g.cancelledAt }
            : { title: "Hoàn thành", state: g.orderStatus === "COMPLETED" ? "done" : "idle", at: g.confirmedAt },
        { title: "Hậu mãi", state: hasAfterSale ? "after" : "idle", at: hasAfterSale ? firstReturn : null }
    ];

    // Vạch nối sang chặng sau: xanh khi chặng sau đã xong, vàng khi chờ thanh toán / thu thiếu / chưa thu,
    // đỏ khi chặng sau là hủy, còn lại xám
    const lineOf = next => !next ? "" : next.state === "cancel" ? "line-cancel"
        : next.state === "warn" || next.state === "unpaid" || next.state === "current" ? "line-warn"
        : next.state === "done" || next.state === "after" ? "line-done" : "line-plain";
    return steps.map((s, i) => `
        <li class="inv-step is-${s.state} ${lineOf(steps[i + 1])}">
          <span class="inv-step-dot">${s.state === "cancel" ? '<i class="bi bi-x-lg"></i>'
              : s.state === "done" || s.state === "after" ? '<i class="bi bi-check-lg"></i>'
              : s.state === "warn" ? '<i class="bi bi-exclamation-lg"></i>'
              : s.state === "unpaid" ? '<i class="bi bi-dash-lg"></i>' : i + 1}</span>
          <div class="inv-step-title">${s.title}</div>
          <div class="inv-step-text">${s.at ? shortDateTime(s.at) : NO_TIME}</div>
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
        <tr class="bill-item-name"><td colspan="3">${esc(itemName(l.variantName, l.weightG))}</td></tr>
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
        + (cash ? billRow(cash.methodCode === "CASH" ? "Khách đưa" : "Khách chuyển", number(cash.cashReceived))
                + billRow("Tiền thối", number(cash.changeAmount)) : "");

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

    // Bấm 1 dòng -> xem chi tiết
    document.getElementById("invRows").addEventListener("click", e => {
        const row = e.target.closest("tr[data-id]");
        if (row) loadDetail(Number(row.dataset.id));
    });

    document.getElementById("btnReprint").addEventListener("click", showReprint);
    document.getElementById("btnPrevInv").addEventListener("click", () => moveDetail(-1));
    document.getElementById("btnNextInv").addEventListener("click", () => moveDetail(1));
    document.getElementById("invTabs").addEventListener("click", e => {
        const b = e.target.closest("button[data-tab]");
        if (b) showTab(b.dataset.tab);
    });
    // Nhãn phiếu ở tab Hàng / Dòng tiền: nhảy sang tab Đổi / trả, cuộn tới thẻ phiếu
    document.getElementById("detailBox").addEventListener("click", e => {
        const j = e.target.closest("[data-goto-ret]");
        if (!j) return;
        showTab("returns");
        const card = document.getElementById("ret-" + j.dataset.gotoRet);
        if (card) {
            card.scrollIntoView({ behavior: "smooth", block: "start" });
            card.classList.remove("flash");
            void card.offsetWidth;
            card.classList.add("flash");
        }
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