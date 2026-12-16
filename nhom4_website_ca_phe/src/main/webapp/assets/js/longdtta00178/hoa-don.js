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
    COMPLETED: ["Xác nhận", "st-done"],
    CANCELLED: ["Đã hủy", "st-cancel"]
};

let quickStatus = "";     // tab lọc nhanh đang chọn ("" = tất cả)

let page = 1;
let totalPages = 1;
// Số đơn mỗi trang: tự tính theo phần cửa sổ còn lại dưới đầu bảng để vừa màn hình, không thừa khoảng trống.
// Chỉ tính lại lúc có dòng lần đầu và khi đổi cỡ cửa sổ, bấm trang thì giữ nguyên.
let pageSize = 15;
let invRowH = 0;          // chiều cao dòng cao nhất đo được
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

let userChangedDate = false;

function todayIso() {
    const d = new Date();
    return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
}

function daysAgoIso(days) {
    const d = new Date();
    d.setDate(d.getDate() - days);
    return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-" + String(d.getDate()).padStart(2, "0");
}

function monthStartIso() {
    const d = new Date();
    return d.getFullYear() + "-" + String(d.getMonth() + 1).padStart(2, "0") + "-01";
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

function fitPageSize() {
    const body = document.getElementById("invRows");
    if (!body.offsetParent) return pageSize;                 // bảng đang ẩn: giữ nguyên
    const rows = body.querySelectorAll("tr[data-id]");
    if (rows.length) invRowH = Math.max(...Array.from(rows, r => r.getBoundingClientRect().height));
    const pager = document.querySelector(".inv-list .pager");
    const top = body.getBoundingClientRect().top + window.scrollY;
    const pagerH = pager ? pager.getBoundingClientRect().bottom - body.getBoundingClientRect().bottom + spaceBelow(pager) : 64;
    const avail = window.innerHeight - top - pagerH;
    return Math.min(50, Math.max(5, Math.floor(avail / (invRowH || 44))));
}

/** Tính lại số đơn / trang, giữ đơn đầu trang đang xem rồi tải lại */
function refitPage() {
    const size = fitPageSize();
    if (size === pageSize) return;
    const first = (page - 1) * pageSize;
    pageSize = size;
    page = Math.floor(first / pageSize) + 1;
    loadList();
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
        page: page,
        size: pageSize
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
        ? `<tr><td colspan="6" class="text-center py-4 text-muted">
             <div class="mb-2"><i class="bi bi-receipt fs-3"></i></div>
             <div class="mb-2">Không có hóa đơn trong khoảng này</div>
             <button type="button" class="btn btn-sm btn-outline-primary" id="btnViewThisMonth">Xem tháng này</button>
           </td></tr>`
        : data.rows.map(rowHtml).join("");
    const btnMonth = document.getElementById("btnViewThisMonth");
    if (btnMonth) {
        btnMonth.addEventListener("click", () => {
            document.getElementById("fFrom").value = monthStartIso();
            document.getElementById("fTo").value = todayIso();
            userChangedDate = true;
            page = 1;
            loadList();
        });
    }
    if (!invRowH && data.rows.length) refitPage();          // lần đầu: đo dòng thật rồi tải lại cho vừa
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
    DRAFT: "Đơn chờ", COMPLETED: "Xác nhận", CANCELLED: "Đã hủy",
    UNPAID: "Chưa thanh toán", PARTIALLY_PAID: "Thanh toán thiếu", PAID: "Đã thanh toán", OVERPAID: "Khách trả dư",
    CHARGE: "THU VÀO", REFUND: "CHI HOÀN",
    RETURN: "Hoàn hàng", EXCHANGE: "Đổi hàng", COUNTER: "Đổi trả nhanh", AFTER_LEAVE: "Đổi trả có duyệt",
    PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối",
    RESALABLE: "Cộng lại kho bán", DEFECTIVE: "Kho hàng lỗi",
    HOLD: "đang giữ", DISPOSED: "đã xuất hủy", RELEASED: "đã trả về kho bán",
    SUCCESS: "Thành công", FAILED: "Thất bại",
    CREATE_INVOICE: "Tạo đơn", PAYMENT_RECEIVED: "Nhận tiền", CONFIRM_INVOICE: "Xác nhận đơn",
    EXPORT_INVOICE: "In hóa đơn", REPRINT_INVOICE: "In lại hóa đơn",
    CANCEL_PENDING_INVOICE: "Hủy đơn chờ", AUTO_CANCEL_DRAFT: "Tự hủy đơn chờ quá hạn",
    EXCHANGE_CREDIT: "Cấn trừ tiền hàng hoàn", DISPOSE: "Xuất hủy hàng",
    ATTACH_REFUND_PROOF: "Bổ sung chứng từ hoàn tiền", REOPEN_EXCHANGE: "Lập lại đơn đổi",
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

/* 10/12: khách thành viên của đơn (tên, SĐT, hạng lấy từ tài khoản). Chưa gắn = không đổi / trả được */
function customerText(g) {
    if (!g.customerId) {
        return g.orderStatus === "COMPLETED"
            ? '<span class="text-danger">Chưa gắn tài khoản · không đổi / trả được</span>' : "Chưa gắn tài khoản";
    }
    const how = g.customerLinkMethod === "QR_CLAIM" ? "khách tự quét QR" : "gắn tại quầy";
    const tier = g.customerTier
        ? ` <span class="badge" style="background:${esc(g.customerTierColor || "#78716C")}">${esc(g.customerTier)}</span>` : "";
    const state = g.customerStatus && g.customerStatus !== "ACTIVE" ? ' <span class="text-danger">(tài khoản bị khóa / đã xóa)</span>' : "";
    return `<b>${esc(g.customerName || "")}</b> · ${esc(g.customerPhone || "")}${tier}${state}`
        + `<div class="small text-muted">${how}${g.customerLinkedAt ? " · " + dateTimeText(g.customerLinkedAt) : ""}</div>`;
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
        + kv("Khách", customerText(g))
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
        + (Number(g.discountAmount) > 0
            ? kv("Giảm giá" + (g.voucherCode ? " (" + esc(g.voucherCode) + ")" : ""), "−" + money(g.discountAmount))
            : "")
        + (Number(g.discountReclaim) > 0 ? kv("Thu lại ưu đãi đơn gốc", money(g.discountReclaim)) : "")
        + (Number(g.discountAmount) > 0 || Number(g.discountReclaim) > 0
            ? kv("Phải thu", "<b>" + money(g.netAmount) + "</b>") : "")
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
    const kept = l => (Number(l.quantity) - Number(l.returnedQty || 0)) * Number(l.unitPrice);
    const keptTotal = detail.lines.reduce((n, l) => n + kept(l), 0);
    document.getElementById("dLines").innerHTML = detail.lines.length === 0
        ? '<tr><td colspan="6" class="muted">Chưa có hàng.</td></tr>'
        : detail.lines.map(l => `
        <tr class="${Number(l.returnedQty) >= Number(l.quantity) ? "row-dim" : ""}">
          <td>${esc(itemName(l.variantName, l.weightG))}${isExchangeOrder ? ' <span class="tag-ex">Hàng đổi</span>' : ""}
            <div class="sub">${esc(l.grindName)} · HSD ${dateText(l.expiryDate)}</div></td>
          <td><span class="lot-code">${esc(l.lotCode)}</span></td>
          <td class="num">${l.quantity}</td>
          <td class="num">${l.returnedQty > 0 ? "<b>" + l.returnedQty + "</b>" : "0"}</td>
          <td class="num">${money(l.unitPrice)}</td>
          <td class="num">${money(kept(l))}</td>
        </tr>`).join("") + `
        <tr class="row-total"><td colspan="5">Tổng tiền hàng giữ lại</td><td class="num">${money(keptTotal)}</td></tr>`;

    // KHỐI 2b → tab Đổi / trả: mỗi phiếu 1 thẻ, ai làm gì (lập · duyệt · hoàn / cấn trừ · người nhận) + hàng + ảnh thu gọn
    const slips = [];
    detail.returns.forEach(r => {
        let slip = slips.find(x => x.returnNo === r.returnNo);
        if (!slip) { slip = Object.assign({ items: [] }, r); slips.push(slip); }
        if (r.variantName) slip.items.push(r);
    });
    document.getElementById("tabReturnsBtn").hidden = slips.length === 0;
    document.getElementById("dReturns").innerHTML = slips.map(slipCard).join("");

    // KHỐI 3: dòng tiền - chỉ thông tin tiền (người thực hiện đã có ở Thông tin chung / tab Đổi / trả)
    document.getElementById("dPayments").innerHTML = detail.payments.length === 0
        ? '<div class="muted">Chưa có giao dịch.</div>'
        : `<table class="table table-sm inv-money">
            <thead><tr><th>Thời gian</th><th>Loại</th><th>Phương thức</th><th class="num">Số tiền</th>
                       <th class="num">Khách đưa</th><th class="num">Thối</th><th>Theo phiếu</th></tr></thead>
            <tbody>${detail.payments.map(p => {
                const refund = p.paymentKind === "REFUND";
                const credit = p.methodCode === "EXCHANGE_CREDIT";
                return `<tr class="${refund ? (credit ? "row-credit" : "row-refund") : "row-charge"} ${p.status === "SUCCESS" ? "" : "row-dim"}">
                  <td>${shortDateTime(p.paidAt || p.createdAt)}</td>
                  <td>${refund ? (credit ? "Cấn trừ" : "Chi hoàn") : "Thu vào"}${p.status === "SUCCESS" ? "" : ` <span class="b-neutral">${label(p.status)}</span>`}</td>
                  <td>${credit ? "Nội bộ" : esc(p.methodName)}</td>
                  <td class="num"><b>${refund ? "−" : ""}${money(p.amount)}</b></td>
                  <td class="num">${p.cashReceived != null ? money(p.cashReceived) : "—"}</td>
                  <td class="num">${p.changeAmount != null && Number(p.changeAmount) > 0 ? money(p.changeAmount) : "—"}</td>
                  <td>${slipOfPayment(p)}</td>
                </tr>`;
            }).join("")}</tbody>
          </table>`;

    // KHỐI 4: lịch sử thao tác, dưới tên thao tác là chi tiết (số tiền · phương thức · phiếu · người nhận)
    document.getElementById("dTimeline").innerHTML = detail.timeline.length === 0
        ? '<div class="muted">Chưa có thao tác.</div>'
        : `<table class="table table-sm inv-log">
            <thead><tr><th>Thời gian</th><th>Thao tác</th><th>Chi tiết</th><th>Người thực hiện</th><th>Tài khoản</th></tr></thead>
            <tbody>${detail.timeline.map(t => {
                return `<tr>
                  <td>${t.at ? shortDateTime(t.at) : NO_TIME}</td>
                  <td><b>${esc(label(t.action))}</b></td>
                  <td>${t.note ? esc(t.note) : '<span class="sub">—</span>'}</td>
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

/* Thẻ 1 phiếu đổi / trả: mỗi bước 1 dòng theo thứ tự Người yêu cầu → Lập phiếu → Duyệt → Hoàn tiền → Người nhận,
   dưới cùng: hàng hoàn, tiền của phiếu, ảnh kiểm bao bì + chứng từ hoàn tiền */
function slipCard(slip) {
    const images = detail.returnImages.filter(i => i.returnNo === slip.returnNo);
    const pays = detail.payments.filter(p => p.salesReturnId === slip.salesReturnId && p.paymentKind === "REFUND" && p.status === "SUCCESS");
    const row = (icon, title, body, state) => `<div class="ret-step ${state || ""}"><span class="ret-step-t"><i class="bi ${icon}"></i> ${title}</span><span class="ret-step-b">${body}</span></div>`;
    const rows = [];
    rows.push(row("bi-person", "Khách (tài khoản)", slip.customerName
        ? `${esc(slip.customerName)} · ${esc(slip.customerPhone || "")} · ${esc(slip.reason || "")}`
        : esc(slip.reason || "—")));
    rows.push(row("bi-pencil-square", "Lập phiếu", esc(slip.createdOperatorName || "—")));
    if (slip.status === "PENDING") rows.push(row("bi-hourglass-split", "Duyệt", "Chờ chủ duyệt", "wait"));
    else if (slip.status === "REJECTED") rows.push(row("bi-x-circle", "Từ chối", esc(slip.reviewedOperatorName || "—")
        + (slip.reviewNote ? " · " + esc(slip.reviewNote) : ""), "bad"));
    else rows.push(row("bi-check2-circle", slip.channel === "COUNTER" ? "Duyệt ngay" : "Duyệt",
        esc(slip.reviewedOperatorName || slip.createdOperatorName || "—")));
    const proofs = [];
    pays.forEach(p => {
        if (p.methodCode === "EXCHANGE_CREDIT") {
            rows.push(row("bi-arrow-left-right", "Cấn trừ", "Sang " + esc(slip.newInvoiceNo || "đơn đổi")));
            return;
        }
        rows.push(row(p.methodCode === "CASH" ? "bi-cash" : "bi-bank", p.isAuto ? "Thối tại quầy" : "Hoàn tiền",
            `${esc(p.methodName)} · ${esc(p.operatorName || "—")}`));
        rows.push(row("bi-person-check", "Người nhận", !p.hasProof
            ? `<span class="text-danger"><i class="bi bi-exclamation-triangle"></i> Chưa có chứng từ</span> · <a class="link" href="doi-tra.html?return=${slip.salesReturnId}" target="_blank">Bổ sung</a>`
            : `${esc(p.receiverName)} · ${esc(p.receiverPhone)}${p.receiverNote ? " · nhận hộ: " + esc(p.receiverNote) : ""}`
              + (p.bankTxnRef ? ` · ${esc(p.bankName)} ••••${esc(p.accountLast4)} · GD ${esc(p.bankTxnRef)}` : ""),
            p.hasProof ? "" : "bad"));
        if (p.proofImage) proofs.push(p);
    });
    if (slip.status === "APPROVED") {
        const left = Number(slip.returnValue) - Number(slip.creditAmount) - Number(slip.cashBackAmount);
        if (slip.requestType === "EXCHANGE" && slip.newInvoiceStatus === "DRAFT") rows.push(row("bi-hourglass-split", "Cấn trừ", "Đơn đổi đang lập", "wait"));
        else if (left > 0 && !(slip.requestType === "EXCHANGE" && Number(slip.newInvoiceTotal) >= Number(slip.returnValue))) {
            rows.push(row("bi-hourglass-split", "Hoàn tiền", "Chờ hoàn " + money(left), "wait"));
        }
    }
    const attach = [];
    if (images.length) attach.push(`<details class="ret-photos"><summary><i class="bi bi-images"></i> ${images.length} ảnh kiểm bao bì</summary>
          <div class="ret-images">${images.map(i =>
            `<a href="${esc(i.imageUrl)}" target="_blank"><img src="${esc(i.imageUrl)}" alt="Ảnh phiếu ${esc(i.returnNo)}" loading="lazy"></a>`).join("")}</div>
        </details>`);
    proofs.forEach(p => attach.push(`<a class="ret-proof" href="${esc(p.proofImage)}" target="_blank"><i class="bi bi-receipt"></i> Chứng từ hoàn ${money(p.amount)}</a>`));
    return `
    <div class="ret-card" id="ret-${esc(slip.returnNo)}">
      <div class="ret-head">
        <b>${esc(slip.returnNo)}</b>
        <span class="st-sub">${label(slip.requestType)}</span>
        <span class="st-sub">${returnTiming(slip)}</span>
        <span class="ret-status is-${(slip.status || "").toLowerCase()}">${label(slip.status)}</span>
        <a class="link ret-open" href="doi-tra.html?return=${slip.salesReturnId}" target="_blank"><i class="bi bi-box-arrow-up-right"></i> Mở phiếu</a>
      </div>
      <div class="ret-flow">${rows.join("")}</div>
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
      ${attach.length ? `<div class="ret-attach">${attach.join("")}</div>` : ""}
    </div>`;
}

/** Cột Theo phiếu: khoản tiền ra vì phiếu nào */
function slipOfPayment(p) {
    if (p.paymentKind !== "REFUND") return '<span class="sub">—</span>';
    if (p.methodCode === "EXCHANGE_CREDIT") {
        const slip = detail.returns.find(r => r.salesReturnId === p.salesReturnId);
        return esc(p.returnNo || "") + (slip && slip.newInvoiceNo ? " → " + esc(slip.newInvoiceNo) : "");
    }
    return p.returnNo ? esc(p.returnNo) : "Hoàn thu dư";
}

/* Thời điểm đổi/trả so với lúc xác nhận đơn: COUNTER = Đổi trả nhanh (trong 10 phút), AFTER_LEAVE = Đổi trả có duyệt */
function returnTiming(slip) {
    const g = detail.general;
    let gap = "";
    if (g.confirmedAt && slip.createdAt) {
        const minutes = Math.max(0, Math.round((new Date(slip.createdAt) - new Date(g.confirmedAt)) / 60000));
        gap = minutes < 60 ? minutes + " phút"
            : minutes < 24 * 60 ? Math.floor(minutes / 60) + " giờ"
            : Math.floor(minutes / (24 * 60)) + " ngày";
    }
    if (slip.channel === "COUNTER") return "Đổi trả nhanh" + (gap ? " · " + gap + " sau xác nhận" : "");
    if (slip.channel === "AFTER_LEAVE") return "Đổi trả có duyệt" + (gap ? " · " + gap + " sau xác nhận" : "");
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
    const paid = Number(g.paidAmount), total = Number(g.netAmount ?? g.totalAmount);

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
            : { title: "Xác nhận", state: g.orderStatus === "COMPLETED" ? "done" : "idle", at: g.confirmedAt },
        hasAfterSale ? afterSaleStep(firstReturn) : { title: "Hậu mãi", state: "idle", at: null }
    ];

    // Vạch nối sang chặng sau: xanh khi chặng sau đã xong, vàng khi chờ thanh toán / thu thiếu / chưa thu,
    // đỏ khi chặng sau là hủy, còn lại xám
    const lineOf = next => !next ? "" : next.state === "cancel" ? "line-cancel"
        : next.state === "warn" || next.state === "unpaid" || next.state === "current" || next.state === "pending" ? "line-warn"
        : next.state === "done" || next.state === "after" ? "line-done" : "line-plain";
    return steps.map((s, i) => `
        <li class="inv-step is-${s.state} ${lineOf(steps[i + 1])}">
          <span class="inv-step-dot">${s.state === "cancel" ? '<i class="bi bi-x-lg"></i>'
              : s.state === "done" || s.state === "after" ? '<i class="bi bi-check-lg"></i>'
              : s.state === "warn" ? '<i class="bi bi-exclamation-lg"></i>'
              : s.state === "pending" ? '<i class="bi bi-hourglass-split"></i>'
              : s.state === "unpaid" ? '<i class="bi bi-dash-lg"></i>' : i + 1}</span>
          <div class="inv-step-title">${s.title}</div>
          <div class="inv-step-text">${s.note ? esc(s.note) : s.at ? shortDateTime(s.at) : NO_TIME}</div>
        </li>`).join("");
}


/* Chặng Hậu mãi: chỉ tích xanh khi MỌI yêu cầu đổi / trả đã xử lý xong (duyệt, cấn trừ, hoàn đủ tiền, khách lấy lại túi).
   Còn việc dở -> đồng hồ cát vàng "Đang xử lý", dưới ghi việc còn lại. Xong hết -> giờ của thao tác cuối. */
function afterSaleStep(firstReturn) {
    const slips = [];
    detail.returns.forEach(r => { if (!slips.some(x => x.returnNo === r.returnNo)) slips.push(r); });
    const todo = [];
    slips.forEach(s => {
        const exchange = s.requestType === "EXCHANGE";
        if (s.status === "PENDING") { todo.push("Chờ duyệt " + s.returnNo); return; }
        if (s.status === "REJECTED") { if (s.pickupStatus === "WAITING") todo.push("Chờ khách lấy lại túi"); return; }
        if (exchange && s.newInvoiceStatus === "DRAFT") { todo.push("Đơn đổi đang lập"); return; }
        const left = Number(s.returnValue) - Number(s.creditAmount) - Number(s.cashBackAmount);
        const coveredByExchange = exchange && s.newInvoiceStatus === "COMPLETED" && Number(s.newInvoiceTotal) >= Number(s.returnValue);
        if (left > 0 && !coveredByExchange) todo.push("Chờ hoàn " + money(left));
    });
    if (todo.length) {
        return { title: "Hậu mãi · đang xử lý", state: "pending", at: firstReturn,
                 note: todo[0] + (todo.length > 1 ? " · +" + (todo.length - 1) : "") };
    }
    const times = [firstReturn];
    slips.forEach(s => times.push(s.reviewedAt));
    detail.payments.filter(p => p.paymentKind === "REFUND" && p.status === "SUCCESS").forEach(p => times.push(p.paidAt));
    return { title: "Hậu mãi", state: "done", at: times.filter(Boolean).sort().pop() };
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
        + (Number(inv.discountAmount) > 0 || Number(inv.discountReclaim) > 0
            ? billRow("Tiền hàng", number(inv.totalAmount))
              + (Number(inv.discountAmount) > 0 ? billRow("Giảm giá" + (inv.voucherCode ? " (" + esc(inv.voucherCode) + ")" : ""), "−" + number(inv.discountAmount)) : "")
              + (Number(inv.discountReclaim) > 0 ? billRow("Thu lại ưu đãi", number(inv.discountReclaim)) : "")
            : "")
        + billRow("TỔNG CỘNG", number(inv.netAmount ?? inv.totalAmount), "bill-total")
        + order.payments.filter(p => p.status === "SUCCESS")
            .map(p => billRow((p.paymentKind === "REFUND" ? "Hoàn tiền " : "") + esc(p.methodName),
                              (p.paymentKind === "REFUND" ? "−" : "") + number(p.amount))).join("")
        + (cash ? billRow(cash.methodCode === "CASH" ? "Khách đưa" : "Khách chuyển", number(cash.cashReceived))
                + billRow("Tiền thối", number(cash.changeAmount)) : "");

    document.getElementById("billFooter").innerHTML =
        (storeInfo.footerNote ? `<div>${esc(storeInfo.footerNote)}</div>` : "")
        + "<div>Quét mã QR trên túi để xem thông tin cà phê.</div>"
        + '<div class="bill-thanks">CẢM ƠN QUÝ KHÁCH, HẸN GẶP LẠI!</div>';
    if (inv.orderStatus === "COMPLETED") posCustomer.billQr(inv.salesInvoiceId);   // in lại = QR nhận đơn mới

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
    await posCustomer.whenReady();
    window.print();
}

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.getElementById("fFrom").addEventListener("change", () => { userChangedDate = true; });
    document.getElementById("fTo").addEventListener("change", () => { userChangedDate = true; });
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
    // Phím tắt khi đang mở chi tiết: ← → chuyển hóa đơn, Esc đóng
    document.addEventListener("keydown", e => {
        if (location.hash !== "#modal-detail" || e.target.closest("input, select, textarea")) return;
        if (e.key === "ArrowLeft") moveDetail(-1);
        if (e.key === "ArrowRight") moveDetail(1);
        if (e.key === "Escape") location.hash = "#hoa-don";
    });
    document.getElementById("btnDoPrint").addEventListener("click", printReprint);
    let fitTimer = null;
    window.addEventListener("resize", () => { clearTimeout(fitTimer); fitTimer = setTimeout(refitPage, 200); });
    window.addEventListener("hashchange", () => { if (location.hash === "#modal-cash") loadCash(); });
    document.getElementById("cashDate").addEventListener("change", loadCash);
}


/* ---------- Đối chiếu tiền mặt cuối ngày (08/12): chủ chọn ngày, nhân viên chỉ xem hôm nay ---------- */
async function loadCash() {
    const input = document.getElementById("cashDate");
    const body = document.getElementById("cashBody");
    body.innerHTML = '<div class="muted">Đang tải…</div>';
    let data;
    try {
        data = await getJson(API_INVOICE + "?action=cashDay&date=" + encodeURIComponent(input.value || ""));
    } catch (error) {
        body.innerHTML = `<div class="muted">Lỗi: ${esc(error.message)}</div>`;
        return;
    }
    input.value = data.date;
    input.disabled = !data.canPickDate;
    input.max = todayIso();
    document.getElementById("cashNote").textContent = data.canPickDate ? "" : "Nhân viên chỉ xem được hôm nay";
    const rows = data.rows || [];
    if (!rows.length) { body.innerHTML = '<div class="muted">Không có giao dịch trong ngày.</div>'; return; }
    const sum = k => rows.reduce((n, r) => n + Number(r[k] || 0), 0);
    const tr = (r, total) => `<tr class="${total ? "row-total" : ""}">
        <td>${total ? "Tổng" : esc(r.staffName)}</td>
        <td class="num">${money(r.cashIn)}<div class="sub">${r.cashInCount} lần</div></td>
        <td class="num">${Number(r.cashRefund) ? "−" + money(r.cashRefund) : "—"}<div class="sub">${r.cashRefundCount} lần</div></td>
        <td class="num">${Number(r.cashBack) ? "−" + money(r.cashBack) : "—"}</td>
        <td class="num"><b>${money(r.cashNet)}</b></td>
        <td class="num">${money(r.transferIn)}</td>
        <td class="num">${Number(r.transferRefund) ? "−" + money(r.transferRefund) : "—"}</td></tr>`;
    const total = { cashIn: sum("cashIn"), cashInCount: sum("cashInCount"), cashRefund: sum("cashRefund"),
        cashRefundCount: sum("cashRefundCount"), cashBack: sum("cashBack"), cashNet: sum("cashNet"),
        transferIn: sum("transferIn"), transferRefund: sum("transferRefund") };
    body.innerHTML = `<table class="table cash-table">
        <thead><tr><th>Nhân viên</th><th class="num">Thu tiền mặt</th><th class="num">Hoàn tiền mặt</th>
          <th class="num">Thối CK dư</th><th class="num">Tiền mặt phải có</th><th class="num">Thu chuyển khoản</th>
          <th class="num">Hoàn chuyển khoản</th></tr></thead>
        <tbody>${rows.map(r => tr(r)).join("")}${rows.length > 1 ? tr(total, true) : ""}</tbody></table>`;
}

/* ---------- Khởi động: chủ cửa hàng mặc định 7 ngày qua, nhân viên giữ hôm nay ---------- */
document.addEventListener("cms:user", e => {
    const me = e.detail;
    if (!userChangedDate && me && me.roleCode === "OWNER") {
        const fFrom = document.getElementById("fFrom");
        const fTo = document.getElementById("fTo");
        if (fFrom && fTo) {
            fFrom.value = daysAgoIso(7);
            fTo.value = todayIso();
            page = 1;
            loadList();
        }
    }
});

document.addEventListener("DOMContentLoaded", () => {
    const isOwner = window.currentUser && window.currentUser.roleCode === "OWNER";
    document.getElementById("fFrom").value = isOwner ? daysAgoIso(7) : todayIso();
    document.getElementById("fTo").value = todayIso();
    bindEvents();
    loadMethods();
    loadStoreInfo();
    pageSize = fitPageSize();                                // ước lượng trước lần tải đầu
    loadList();
    // Mở thẳng 1 hóa đơn (?id=...), ví dụ từ trang Đổi / trả
    const openId = new URLSearchParams(location.search).get("id");
    if (openId) loadDetail(Number(openId));
    else if (location.hash.startsWith("#modal")) location.hash = "#hoa-don";   // tải lại trang khi đang mở hộp thoại
});