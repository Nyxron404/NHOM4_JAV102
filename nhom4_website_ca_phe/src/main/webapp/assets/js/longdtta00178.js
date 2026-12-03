/* =====================================================================
   TRANG BÁN HÀNG (longdtta00178) — Bước 1: tải thẻ cà phê + gói bán từ DB
   API: ../api/ban-hang/san-pham   (SalesProductController)
   ===================================================================== */

const API_PRODUCTS = "../../api/ban-hang/san-pham";

// Trạng thái bộ lọc hiện tại
const filter = {
    q: "",
    species: "",       // "" = tất cả
    form: "",          // "" | "WB" | "GROUND"
    regionId: "",
    roastLevelId: "",
    inStock: false
};

/* ---------- Tiện ích ---------- */
function money(value) {
    return Number(value).toLocaleString("vi-VN") + "đ";
}

function weightText(gram) {
    return gram >= 1000 ? (gram / 1000) + "kg" : gram + "g";
}

// Chống chèn mã HTML từ dữ liệu DB
function esc(text) {
    if (text === null || text === undefined) return "";
    return String(text)
        .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

/* ---------- Gọi API ---------- */
async function getJson(url) {
    const response = await fetch(url);
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || ("Lỗi " + response.status));
    return data;
}

async function loadFilterOptions() {
    const data = await getJson(API_PRODUCTS + "?action=filters");

    fillSelect("regionSelect", data.regions, "Mọi vùng trồng");
    fillSelect("roastSelect", data.roastLevels, "Mọi mức rang");

        // Chip loài: "Tất cả" + từng loài trong DB
    const box = document.getElementById("speciesChips");
    box.innerHTML = '<span class="filter-label">Loài</span>'
        + '<button type="button" class="chip active" data-species="">Tất cả</button>'
        + data.species.map(s =>
            `<button type="button" class="chip" data-species="${esc(s.name)}">${esc(s.name)}</button>`).join("");
}

function fillSelect(id, items, firstText) {
    const select = document.getElementById(id);
    select.innerHTML = `<option value="">${firstText}</option>`
        + items.map(i => `<option value="${i.id}">${esc(i.name)}</option>`).join("");
}

async function loadProducts() {
    const grid = document.getElementById("productGrid");
    grid.innerHTML = '<div class="empty">Đang tải sản phẩm…</div>';

    const params = new URLSearchParams();
    if (filter.q) params.set("q", filter.q);
    if (filter.species) params.set("species", filter.species);
    if (filter.form) params.set("form", filter.form);
    if (filter.regionId) params.set("regionId", filter.regionId);
    if (filter.roastLevelId) params.set("roastLevelId", filter.roastLevelId);
    if (filter.inStock) params.set("inStock", "true");

    try {
        const cards = await getJson(API_PRODUCTS + "?" + params.toString());
        renderCards(cards);
    } catch (error) {
        grid.innerHTML = `<div class="empty empty-error">${esc(error.message)}</div>`;
        document.getElementById("productCount").innerHTML = "";
    }
}

/* ---------- Vẽ giao diện ---------- */
function renderCards(cards) {
    const grid = document.getElementById("productGrid");
    const packageCount = cards.reduce((sum, c) => sum + c.packages.length, 0);
    document.getElementById("productCount").innerHTML =
        `<b>${cards.length}</b> loại cà phê · ${packageCount} gói bán`;

    if (cards.length === 0) {
        grid.innerHTML = '<div class="empty">Không có cà phê phù hợp bộ lọc.</div>';
        return;
    }
    grid.innerHTML = cards.map(cardHtml).join("");
}

function cardHtml(card) {
    const species = card.speciesName || "";
    const meta = [card.regionName, card.processName, card.roastName].filter(Boolean).map(esc).join(" · ");
    const notes = (card.flavorNotes || "").split(",").map(n => n.trim()).filter(Boolean).join(", ");
    // Ảnh túi cà phê chạy dọc bên trái thẻ; bấm vào để xem ảnh lớn. Lỗi / chưa có ảnh -> khung ☕
    const image = card.imageUrl
        ? `<a class="pc-media" href="${esc(card.imageUrl)}" target="_blank" title="Bấm để xem ảnh lớn">
             <img class="pc-img" src="${esc(card.imageUrl)}" alt="${esc(card.variantName)}" loading="lazy" onerror="imgFallback(this)" />
           </a>`
        : '<div class="pc-media"><div class="pc-img pc-img-empty">☕</div></div>';

    return `
      <div class="pos-card">
        ${image}
        <div class="pc-body">
          <div class="pc-head">
            <div class="pc-name" title="${esc(card.productName)}${notes ? " · Hương vị: " + esc(notes) : ""}">${esc(card.variantName)}</div>
            <div class="pc-meta">
              ${species ? `<span class="badge badge-${esc(species.toLowerCase())}">${esc(species)}</span>` : ""}
              <span class="text-truncate">${meta}</span>
            </div>
          </div>
          <div class="pkg-list">
            ${card.packages.map(packageHtml).join("")}
          </div>
        </div>
      </div>`;
}

// Ảnh lỗi: thay bằng khung ☕, bỏ link xem ảnh lớn
function imgFallback(img) {
    const media = img.closest(".pc-media");
    const box = document.createElement("div");
    box.className = "pc-media";
    box.innerHTML = '<div class="pc-img pc-img-empty">☕</div>';
    media.replaceWith(box);
}

// Mỗi quy cách 2 dòng: [tên quy cách · giá · tồn] / [chọn lô + Thêm]. SKU chỉ hiện khi rê chuột
// Mỗi quy cách 3 hàng: [quy cách · giá · tổng tồn] / [chọn mã lô + Thêm] / [HSD của lô đang chọn]
function packageHtml(p) {
    const form = p.wholeBean ? "Nguyên hạt" : "Xay sẵn";
    let rowClass = "pkg";
    let stockClass = "stock-ok";
    let stockText = "Còn " + p.sellableQty;

    if (p.salePrice === null) {
        rowClass += " pkg-off";
        stockClass = "stock-off";
        stockText = "Chưa có giá";
    } else if (p.sellableQty <= 0) {
        rowClass += " pkg-off";
        stockClass = "stock-off";
        stockText = "Hết hàng";
    } else if (p.lowStock) {
        rowClass += " pkg-low";
        stockClass = "stock-low";
        stockText = "Sắp hết · " + p.sellableQty;
    }

    // Ô chọn lô: lô còn hạn, còn hàng, hạn gần nhất đứng đầu (chọn sẵn); tìm theo mã lô thì chọn sẵn lô đó.
    // Giá bán theo LÔ: mỗi lô hiện giá riêng; lô chưa có giá thì không chọn được.
    const lots = p.lots || [];
    const firstPriced = lots.find(l => l.salePrice != null);
    // Lô đang tìm không bán được (hết hàng / hết hạn): không chọn sẵn lô khác, bắt người bán tự chọn
    const selected = p.matchedLotNote ? null : (p.matchedLotId || (firstPriced && firstPriced.lotId));
    const selectedLot = lots.find(l => l.lotId === selected) || null;
    const prices = [...new Set(lots.filter(l => l.salePrice != null).map(l => Number(l.salePrice)))];
    const shownPrice = selectedLot && selectedLot.salePrice != null ? selectedLot.salePrice : p.salePrice;

    const lotBox = lots.length === 0
        ? '<span class="lot-none">Không có lô bán được</span>'
        : `<select class="lot-select form-select form-select-sm" title="Chọn đúng lô của túi giao cho khách">
             ${p.matchedLotNote ? '<option value="" selected disabled>— Chọn lô khác —</option>' : ""}
             ${lots.map(l => `<option value="${l.lotId}" title="${esc(l.lotCode)}"
                       data-expiry="${esc(l.expiryDate)}" data-qty="${l.qty}" data-near="${l.nearExpiry ? 1 : 0}"
                       data-price="${l.salePrice == null ? "" : l.salePrice}"
                       ${l.salePrice == null ? "disabled" : ""} ${l.lotId === selected ? "selected" : ""}>
               ${l.nearExpiry ? "⚠ " : ""}Lô ${esc(shortLot(l.lotCode, p.sku))} · ${l.salePrice == null ? "chưa có giá" : money(l.salePrice)}
             </option>`).join("")}
           </select>`;

    return `
          <div class="${rowClass}" title="SKU: ${esc(p.sku)}${p.grindName ? " · " + esc(p.grindName) : ""}">
            <div class="pkg-row">
              <span class="pkg-name">${weightText(p.weightG)} · ${form}</span>
              <span class="pkg-price" title="${prices.length > 1 ? "Các lô có giá khác nhau, giá theo lô đang chọn" : "Giá của lô đang chọn"}">${shownPrice == null ? "—" : money(shownPrice)}${prices.length > 1 ? '<small class="pkg-multi">nhiều giá</small>' : ""}</span>
              <span class="pkg-stock ${stockClass}">${stockText}</span>
            </div>
            ${p.matchedLotNote ? `<div class="pkg-note">⚠ ${esc(p.matchedLotNote)}</div>` : ""}
            <div class="pkg-row">
              ${lotBox}
              <button class="pkg-add" title="Thêm 1 túi của lô đang chọn"
                      ${p.canSell && lots.length ? "" : "disabled"}>+ Thêm</button>
            </div>
            ${lots.length ? lotInfoHtml(selectedLot) : ""}
          </div>`;
}

// Hàng 3: HSD + số túi của lô đang chọn
function lotInfoHtml(lot) {
    if (!lot) return '<div class="pkg-lot-info">📅 Chọn lô để xem HSD</div>';
    return `<div class="pkg-lot-info${lot.nearExpiry ? " near" : ""}">
              📅 HSD: <b>${dateShort(lot.expiryDate)}</b> (Còn ${lot.qty} túi)${lot.nearExpiry ? " · cận hạn" : ""}
            </div>`;
}

// Mã lô = "L" + ngày rang + "-" + SKU -> bỏ phần SKU (đã hiện ở trên) cho gọn: L261108-CD-MOKA-WS-250-WB -> L261108
function shortLot(lotCode, sku) {
    return lotCode.endsWith("-" + sku) ? lotCode.slice(0, -(sku.length + 1)) : lotCode;
}

// "2027-11-08" -> 08/11/27
function dateShort(iso) {
    const [y, m, d] = String(iso).split("-");
    return d + "/" + m + "/" + y.slice(2);
}

/* ---------- Sự kiện bộ lọc ---------- */
function setActiveChip(container, clicked) {
    container.querySelectorAll(".chip").forEach(c => c.classList.remove("active"));
    clicked.classList.add("active");
}

function bindFilters() {
    // Ô tìm kiếm: chờ người dùng ngừng gõ 300ms mới tải
    let timer = null;
    document.getElementById("searchInput").addEventListener("input", e => {
        clearTimeout(timer);
        timer = setTimeout(() => { filter.q = e.target.value.trim(); loadProducts(); }, 300);
    });

    document.getElementById("speciesChips").addEventListener("click", e => {
        const chip = e.target.closest(".chip");
        if (!chip) return;
        e.preventDefault();
        setActiveChip(e.currentTarget, chip);
        filter.species = chip.dataset.species;
        loadProducts();
    });

    document.getElementById("formChips").addEventListener("click", e => {
        const chip = e.target.closest(".chip");
        if (!chip) return;
        e.preventDefault();
        setActiveChip(e.currentTarget, chip);
        filter.form = chip.dataset.form;
        loadProducts();
    });

    document.getElementById("regionSelect").addEventListener("change", e => {
        filter.regionId = e.target.value; loadProducts();
    });
    document.getElementById("roastSelect").addEventListener("change", e => {
        filter.roastLevelId = e.target.value; loadProducts();
    });
    document.getElementById("inStockCheck").addEventListener("change", e => {
        filter.inStock = e.target.checked; loadProducts();
    });

        // Nút + : thêm gói vào đơn (UC 130 + 132)
    document.getElementById("productGrid").addEventListener("click", e => {
                const button = e.target.closest(".pkg-add");
        if (!button || button.disabled) return;
                const select = button.closest(".pkg").querySelector(".lot-select");
        if (!select || !select.value) {
            showOrderMessage("Chọn lô trước khi bấm +");
            return;
        }
        addToOrder({ lotId: Number(select.value) });
    });
        // Đổi lô -> cập nhật dòng HSD bên dưới
    document.getElementById("productGrid").addEventListener("change", e => {
        const select = e.target.closest(".lot-select");
        if (!select) return;
        const o = select.selectedOptions[0];
        const pkg = select.closest(".pkg");
        const info = pkg.querySelector(".pkg-lot-info");
        if (!o || !info || !o.value) return;
        // Giá theo lô vừa chọn
        const priceBox = pkg.querySelector(".pkg-price");
        const multi = priceBox.querySelector(".pkg-multi");
        priceBox.textContent = o.dataset.price ? money(o.dataset.price) : "—";
        if (multi) priceBox.appendChild(multi);
        info.outerHTML = lotInfoHtml({
            expiryDate: o.dataset.expiry,
            qty: Number(o.dataset.qty),
            nearExpiry: o.dataset.near === "1"
        });
    });
}

/* =====================================================================
   ĐƠN ĐANG LẬP (UC 130 tạo đơn, 132 thêm gói / đổi SL, 134 xóa gói)
   API: ../api/ban-hang/don   (SalesOrderController)
   Mã đơn đang lập lưu ở localStorage để F5 trang không mất đơn.
   ===================================================================== */

const API_ORDER = "../../api/ban-hang/don";
const ORDER_KEY = "pos.currentInvoiceId";
let currentOrder = null;          // {invoice:{...}, lines:[...]} hoặc null = chưa có đơn

const STATUS_TEXT = {
    DRAFT: ["Chờ thanh toán", "status-pending"],
    COMPLETED: ["Đã xác nhận", "status-paid"],
    CANCELLED: ["Đã hủy", "status-cancel"]
};

/* ---------- Gọi API ---------- */
// Gửi POST dạng form (servlet đọc bằng req.getParameter)
async function postOrder(data) {
    const response = await fetch(API_ORDER, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: new URLSearchParams(data)
    });
    const json = await response.json();
    if (!response.ok) throw new Error(json.error || ("Lỗi " + response.status));
    return json;
}

function saveOrder(order) {
    currentOrder = order;
    if (order && order.invoice.orderStatus === "DRAFT") {
        localStorage.setItem(ORDER_KEY, order.invoice.salesInvoiceId);
    } else {
        localStorage.removeItem(ORDER_KEY);
    }
        renderOrder();
    updatePayUI();
    // Đổi sang đơn khác / đơn mới: thôi theo dõi QR của đơn cũ
        if (sepPayment && (!order || order.invoice.salesInvoiceId !== sepPayment.invoiceId)) detachSepay();
    if (!sepPayment && order && order.invoice.orderStatus === "DRAFT") resumeSepay(order.invoice.salesInvoiceId);
}

// Mở trang: lấy lại đơn đang lập (nếu có)
async function loadCurrentOrder() {
    const id = localStorage.getItem(ORDER_KEY);
    if (!id) { saveOrder(null); return; }
    try {
        const order = await getJson(API_ORDER + "?id=" + id);
        saveOrder(order.invoice.orderStatus === "DRAFT" ? order : null);   // đơn đã đóng -> bắt đầu đơn mới
    } catch (error) {
        saveOrder(null);
    }
}

// Bấm + ở gói: chưa có đơn thì tạo đơn trước (130), rồi thêm gói (132)
/* Các thao tác sửa đơn chạy lần lượt (xếp hàng).
   Bấm + nhanh nhiều lần: lần sau đợi lần trước xong -> chỉ tạo 1 đơn, số lượng cộng dồn đúng. */
let orderQueue = Promise.resolve();

function runInOrder(task) {
    const run = orderQueue.then(task, task);
    orderQueue = run.catch(() => {});
    return run;
}

/* Thêm 1 túi theo lô (bán theo mã lô):
   {lotId}                     chọn ở ô thả xuống
   {lotCode, scanned: true}    quét QR (máy quét / camera) -> được bán vượt tồn, chủ duyệt sau
   {lotCode, scanned: false}   gõ tay mã lô -> không được vượt tồn */
function addToOrder(lot) {
    return runInOrder(() => addToOrderNow(lot));
}

async function addToOrderNow(lot) {
    try {
        if (!currentOrder) {
            saveOrder(await postOrder({ action: "create" }));
        }
        const data = { action: "addLot", invoiceId: currentOrder.invoice.salesInvoiceId };
        if (lot.lotId) data.lotId = lot.lotId;
        if (lot.lotCode) data.lotCode = lot.lotCode;
        data.scanned = lot.scanned === true;
        const order = await postOrder(data);
        saveOrder(order);
        showOrderMessage(order.warning || "", !!order.warning);
    } catch (error) {
        showOrderMessage(error.message);
    }
}

function changeLotQty(lineId, lotId, quantity) {
    return runInOrder(() => changeLotQtyNow(lineId, lotId, quantity));
}

async function changeLotQtyNow(lineId, lotId, quantity) {
    try {
        saveOrder(await postOrder({
            action: "updateLotQty",
            invoiceId: currentOrder.invoice.salesInvoiceId,
            lineId: lineId,
            lotId: lotId,
            quantity: quantity
        }));
        showOrderMessage("");
    } catch (error) {
        showOrderMessage(error.message);
        renderOrder();                       // trả ô số lượng về giá trị cũ
    }
}

function removeLine(lineId) {
    return runInOrder(() => removeLineNow(lineId));
}

async function removeLineNow(lineId) {
    try {
        saveOrder(await postOrder({
            action: "removeLine",
            invoiceId: currentOrder.invoice.salesInvoiceId,
            lineId: lineId
        }));
        showOrderMessage("");
    } catch (error) {
        showOrderMessage(error.message);
    }
}

/* ---------- Vẽ đơn ---------- */
// warn = true: cảnh báo màu cam (VD quét lô vượt tồn), mặc định: lỗi màu đỏ
function showOrderMessage(text, warn) {
    const box = document.getElementById("orderMsg");
    box.textContent = text;
    box.style.display = text ? "block" : "none";
    box.classList.toggle("msg-warn", !!warn);
}

function dateTimeText(iso) {
    const d = new Date(iso);
    return d.toLocaleDateString("vi-VN") + " " +
        d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
}

function renderOrder() {
    const linesBox = document.getElementById("orderLines");

    if (!currentOrder) {
        document.getElementById("orderNo").textContent = "Đơn mới";
                document.getElementById("orderTime").textContent = "Quét mã lô hoặc bấm + Thêm ở gói để bắt đầu";
        document.getElementById("orderCashier").textContent = "";
        document.getElementById("orderStatus").innerHTML = "";
        linesBox.innerHTML = '<div class="order-empty">Chưa có gói nào trong đơn</div>';
        setSummary(0, 0, 0, 0, 0);
        renderSteps();
        return;
    }

    const inv = currentOrder.invoice;
    const lines = currentOrder.lines;
    const [statusText, statusClass] = STATUS_TEXT[inv.orderStatus] || [inv.orderStatus, ""];

    document.getElementById("orderNo").textContent = inv.invoiceNo;
        document.getElementById("orderTime").textContent = dateTimeText(inv.createdAt);
    document.getElementById("orderCashier").textContent = "Thu ngân: " + (inv.cashierName || "");
    document.getElementById("orderStatus").innerHTML =
        `<span class="status ${statusClass}">${statusText}</span>`;

    linesBox.innerHTML = lines.length === 0
        ? '<div class="order-empty">Chưa có gói nào trong đơn</div>'
        : lines.map(lineHtml).join("");

    const totalQty = lines.reduce((sum, l) => sum + l.quantity, 0);
    setSummary(totalQty, lines.length, inv.totalAmount, inv.paidAmount, inv.dueAmount);
    renderSteps();
}

/* =====================================================================
   THANH 4 BƯỚC: 1 Chọn hàng · 2 Kiểm giỏ · 3 Thu tiền · 4 Hoàn tất
   Bước hiện tại tính từ trạng thái đơn (không lưu riêng), nên đổi đơn / tải lại trang vẫn đúng.
   ===================================================================== */
function currentStep() {
    const hash = location.hash;
    if (lastConfirmed && (hash === "#modal-xac-nhan" || hash === "#modal-bill")) return 4;
    if (!currentOrder || currentOrder.lines.length === 0) return 1;
    const paid = Number(currentOrder.invoice.paidAmount) || 0;
    const typingCash = document.getElementById("cashGiven").value.trim() !== "";
    if (paid > 0 || typingCash || hash === "#modal-sepay") return 3;
    return 2;
}

function renderSteps() {
    const step = currentStep();
    const hasLines = !!currentOrder && currentOrder.lines.length > 0;
    document.querySelectorAll("#posSteps li").forEach(li => {
        const n = Number(li.dataset.step);
        li.classList.toggle("active", n === step);
        li.classList.toggle("done", n < step);
        // Bước 2, 3 cần đơn có hàng; bước 4 chỉ khi vừa xác nhận xong
        li.classList.toggle("disabled", (n === 2 || n === 3) ? !hasLines : n === 4 ? !lastConfirmed : false);
    });
}

function goStep(n) {
    if (n === 1) {
        if (location.hash.startsWith("#modal")) location.hash = "#ban-hang";
        document.getElementById("searchInput").focus();
    } else if (n === 2) {
        const box = document.getElementById("orderLines");
        box.scrollIntoView({ block: "nearest" });
        box.classList.remove("flash");
        void box.offsetWidth;                    // chạy lại hiệu ứng
        box.classList.add("flash");
    } else if (n === 3) {
        document.getElementById("cashGiven").focus();
    } else if (n === 4 && lastConfirmed) {
        showConfirmModal();
    }
    renderSteps();
}

function bindStepEvents() {
    document.getElementById("posSteps").addEventListener("click", e => {
        const li = e.target.closest("li[data-step]");
        if (li && !li.classList.contains("disabled")) goStep(Number(li.dataset.step));
    });
    window.addEventListener("hashchange", renderSteps);
}

function lineHtml(l) {
    const form = l.wholeBean ? "Nguyên hạt" : "Xay sẵn";
    const allocations = (currentOrder.allocations || []).filter(a => a.salesLineId === l.salesLineId);
    const allocated = allocations.reduce((sum, a) => sum + a.quantity, 0);

    const lotRows = allocations.map(a => {
        const over = a.quantity - Math.max(a.lotStock, 0);          // số túi vượt tồn hệ thống
        return `
        <div class="lot-row">
          <div class="lot-info">
            <span class="lot-code">${esc(a.lotCode)}</span>
            <span class="sub">HSD ${dateShort(a.expiryDate)}${a.scannedQty ? " · 📷 quét " + a.scannedQty : ""}</span>
            ${over > 0 ? `<span class="sub text-warn">Vượt tồn ${over} túi → bán âm, chủ duyệt sau</span>` : ""}
          </div>
          <div class="qty">
            <button data-action="lot-minus" data-line-id="${l.salesLineId}" data-lot-id="${a.lotId}">−</button>
            <input class="qty-input lot-qty-input" type="number" min="0" value="${a.quantity}"
                   data-line-id="${l.salesLineId}" data-lot-id="${a.lotId}" />
            <button data-action="lot-plus" data-line-id="${l.salesLineId}" data-lot-id="${a.lotId}">+</button>
          </div>
        </div>`;
    }).join("");

    return `
      <div class="line">
        <div class="line-top">
          <div>
            <div class="line-name">${esc(l.variantName)}</div>
            <div class="sub">${weightText(l.weightG)} · ${form} · ${money(l.unitPrice)} · ${l.quantity} túi</div>
          </div>
          <div class="line-right">
            <span class="line-amount">${money(l.lineAmount)}</span>
            <button class="icon-btn" title="Bỏ khỏi đơn" data-action="remove" data-line-id="${l.salesLineId}">✕</button>
          </div>
        </div>
        ${lotRows}
        ${allocated < l.quantity
            ? '<div class="sub text-warn">Gói này chưa chọn lô (đơn tạo trước khi bán theo lô). Bỏ gói rồi thêm lại theo lô.</div>'
            : ""}
      </div>`;
}

function setSummary(qty, packageCount, total, paid, due) {
    document.getElementById("sumQty").textContent = qty + " túi · " + packageCount + " gói";
    document.getElementById("sumTotal").textContent = money(total);
    document.getElementById("sumPaid").textContent = money(paid);
    document.getElementById("sumDue").textContent = money(due);
}

/* ---------- Sự kiện trong đơn ---------- */
function bindOrderEvents() {
    const linesBox = document.getElementById("orderLines");

    // Nút −, + của từng lô; ✕ bỏ cả gói
    linesBox.addEventListener("click", e => {
        const button = e.target.closest("button[data-action]");
        if (!button || button.disabled || !currentOrder) return;
        const lineId = Number(button.dataset.lineId);

        if (button.dataset.action === "remove") {
            removeLine(lineId);
            return;
        }
        const lotId = Number(button.dataset.lotId);
        const a = currentOrder.allocations.find(x => x.salesLineId === lineId && x.lotId === lotId);
        if (!a) return;
        if (button.dataset.action === "lot-minus") changeLotQty(lineId, lotId, a.quantity - 1);
        if (button.dataset.action === "lot-plus") changeLotQty(lineId, lotId, a.quantity + 1);
    });

    // Gõ số túi của lô rồi Enter / rời ô (0 = bỏ lô đó)
    linesBox.addEventListener("change", e => {
        if (!e.target.classList.contains("lot-qty-input")) return;
        const quantity = parseInt(e.target.value, 10);
        if (isNaN(quantity) || quantity < 0) { renderOrder(); return; }
        changeLotQty(Number(e.target.dataset.lineId), Number(e.target.dataset.lotId), quantity);
    });

    // Đơn mới: để đơn hiện tại ở trạng thái chờ (xem lại ở tab Hóa đơn), bắt đầu đơn trống
    document.getElementById("btnNewOrder").addEventListener("click", () => {
        saveOrder(null);
        showOrderMessage("");
        loadOverview();                  // cập nhật số đơn chờ
    });
}

/* =====================================================================
   THU TIỀN MẶT + XÁC NHẬN ĐƠN (138, 140, 142, 143) · HỦY ĐƠN (135)
   IN HÓA ĐƠN (145, 146) · CHỈ SỐ TRONG NGÀY
   ===================================================================== */

let storeInfo = {};          // thông tin in hóa đơn (system_settings invoice.*)
let lastConfirmed = null;    // đơn vừa xác nhận: {order, cashGiven, change} -> hộp thoại + in hóa đơn

/* ---------- Tiền ---------- */
// "500.000" -> 500000
function parseMoney(text) {
    const digits = String(text || "").replace(/[^0-9]/g, "");
    return digits ? Number(digits) : 0;
}

function dueAmount() {
    return currentOrder ? Number(currentOrder.invoice.dueAmount) : 0;
}

// Gợi ý tiền khách đưa: đủ tiền, làm tròn lên 50k / 100k / 500k
function cashSuggestions(due) {
    if (due <= 0) return [];
    const list = [due];
    [50000, 100000, 500000].forEach(step => {
        const value = Math.ceil(due / step) * step;
        if (!list.includes(value)) list.push(value);
    });
    return list.slice(0, 4);
}

/* ---------- Chỉ số trong ngày + thông tin cửa hàng ---------- */
async function loadOverview() {
    try {
        const data = await getJson(API_ORDER + "?action=overview");
                document.getElementById("pendingBadge").textContent = data.pendingCount;
        storeInfo = data;
        updatePayUI();
    } catch (error) {
        console.error("Không tải được chỉ số:", error);
    }
}

/* ---------- Khu thanh toán: bật/tắt nút, tiền thối ---------- */
function updatePayUI() {
    const hasLines = currentOrder && currentOrder.lines.length > 0;
    const due = dueAmount();
    const given = parseMoney(document.getElementById("cashGiven").value);

    // Nút gợi ý tiền
    document.getElementById("quickCash").innerHTML = cashSuggestions(due)
        .map((v, i) => `<button class="btn btn-sm" data-cash="${v}">${i === 0 ? "Đủ tiền" : money(v)}</button>`)
        .join("");

    // Tiền thối
    const change = given - due;
    const changeBox = document.getElementById("cashChange");
    if (due <= 0) {
        changeBox.textContent = "0đ";
    } else if (given === 0) {
        changeBox.textContent = "—";
    } else if (change < 0) {
        changeBox.textContent = "Còn thiếu " + money(-change);
    } else {
        changeBox.textContent = money(change);
    }
    changeBox.parentElement.classList.toggle("kv-short", given > 0 && change < 0);

    document.getElementById("btnCancelOrder").disabled = !currentOrder;
        const sepayOff = storeInfo.sepayActive === false;
    document.getElementById("btnSepay").disabled = !hasLines || due <= 0 || sepayOff;
    document.getElementById("btnSepay").title = sepayOff ? "SePay đang tắt (trang Cấu hình)" : "";
    document.getElementById("btnConfirm").disabled = !hasLines || (due > 0 && given < due);
    renderSteps();
}

/* ---------- Xác nhận đơn ---------- */
async function confirmOrder() {
    if (!currentOrder) return;
    const due = dueAmount();
    const given = parseMoney(document.getElementById("cashGiven").value);
    const button = document.getElementById("btnConfirm");
    button.disabled = true;                      // chống bấm 2 lần
    try {
        const order = await postOrder({
            action: "confirm",
            invoiceId: currentOrder.invoice.salesInvoiceId,
            cashGiven: due > 0 ? given : ""
        });
        lastConfirmed = { order: order, cashGiven: due > 0 ? given : 0, change: due > 0 ? given - due : 0 };

        document.getElementById("cashGiven").value = "";
        saveOrder(null);                         // đơn đã đóng -> khung đơn trở về trống
        showOrderMessage("");
        showConfirmModal();
        loadProducts();                          // tồn đã đổi
        loadOverview();                          // thu hôm nay đã đổi
    } catch (error) {
        showOrderMessage(error.message);
        updatePayUI();
    }
}

function showConfirmModal() {
    const { order, cashGiven, change } = lastConfirmed;
    document.getElementById("confirmTitle").textContent = "✅ Đã xác nhận đơn " + order.invoice.invoiceNo;
    document.getElementById("confirmTotal").textContent = money(order.invoice.totalAmount);
    document.getElementById("confirmCash").textContent = money(cashGiven);
    document.getElementById("confirmChange").textContent = money(change);
        document.getElementById("confirmMethod").textContent = order.payments
        .filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE")
        .map(p => p.methodName).join(" + ");
    document.getElementById("confirmCashRow").style.display = cashGiven > 0 ? "" : "none";
    document.getElementById("confirmChangeRow").style.display = cashGiven > 0 ? "" : "none";

    const rows = order.allocations.map(a => `
        <tr>
          <td>${esc(a.variantName)} ${weightText(a.weightG)} ${a.wholeBean ? "" : "xay"}</td>
          <td>${esc(a.lotCode)} ${a.nearExpiry ? '<span class="tag-near">Cận hạn</span>' : ""}</td>
          <td>${new Date(a.expiryDate).toLocaleDateString("vi-VN")}</td>
          <td class="num">${a.quantity}</td>
        </tr>`).join("");
    document.getElementById("confirmLots").innerHTML = `
        <table class="table table-sm">
          <tr><th>Gói</th><th>Lô</th><th>Hạn dùng</th><th class="num">SL</th></tr>
          ${rows}
        </table>`;

    const hasNear = order.allocations.some(a => a.nearExpiry);
    document.getElementById("confirmHint").textContent = hasNear
        ? "Có lô cận hạn: lấy đúng túi thuộc lô cận hạn giao cho khách."
        : "Lấy đúng túi thuộc các lô trên giao cho khách.";

    location.hash = "#modal-xac-nhan";
}

/* ---------- Hủy đơn chưa xác nhận ---------- */
function openCancelModal() {
    if (!currentOrder) return;
    document.getElementById("cancelTitle").textContent = "Hủy đơn " + currentOrder.invoice.invoiceNo + "?";
    document.getElementById("cancelNote").value = "";
    document.getElementById("cancelMsg").style.display = "none";
    location.hash = "#modal-huy";
}

async function cancelOrder() {
    if (!currentOrder) return;
    const reason = document.getElementById("cancelReason").value;
    const note = document.getElementById("cancelNote").value.trim();
    try {
        await postOrder({
            action: "cancel",
            invoiceId: currentOrder.invoice.salesInvoiceId,
            reason: note ? reason + " - " + note : reason
        });
        saveOrder(null);
        location.hash = "#ban-hang";
        loadOverview();
    } catch (error) {
        const box = document.getElementById("cancelMsg");
        box.textContent = error.message;
        box.style.display = "block";
    }
}

/** Giá đã gồm VAT -> tách tiền chưa thuế + thuế theo invoice.vat_rate */
function vatHtml(total) {
    const rate = Number(storeInfo.vatRate || 0);
    if (!rate) return "";
    const beforeTax = Math.round(Number(total) / (1 + rate / 100));
    return `<div class="kv"><span>Tiền hàng chưa thuế</span><span>${money(beforeTax)}</span></div>
            <div class="kv"><span>Thuế GTGT ${rate}%</span><span>${money(Number(total) - beforeTax)}</span></div>`;
}

/* ---------- In hóa đơn ---------- */
function showBill() {
    if (!lastConfirmed) return;
    const { order, cashGiven, change } = lastConfirmed;
    const inv = order.invoice;

    document.getElementById("billStore").textContent = (storeInfo.storeName || "").toUpperCase();
    document.getElementById("billAddress").textContent = storeInfo.address || "";
        document.getElementById("billPhone").textContent = [
        storeInfo.phone ? "ĐT: " + storeInfo.phone : "",
        storeInfo.taxCode ? "MST: " + storeInfo.taxCode : ""
    ].filter(Boolean).join(" · ");
    document.getElementById("billNo").textContent = "Số: " + inv.invoiceNo;
    document.getElementById("billMeta").textContent =
        dateTimeText(new Date().toISOString()) + " · Thu ngân: " + (inv.cashierName || "");

    document.getElementById("billItems").innerHTML = order.lines.map(l => `
        <div class="bill-item">
          <div>${esc(l.variantName)} ${weightText(l.weightG)} ${l.wholeBean ? "nguyên hạt" : "xay sẵn"}</div>
          <div class="kv"><span>${l.quantity} x ${Number(l.unitPrice).toLocaleString("vi-VN")}</span>
            <span>${Number(l.lineAmount).toLocaleString("vi-VN")}</span></div>
        </div>`).join("");
            document.getElementById("billVat").innerHTML = vatHtml(inv.totalAmount);
    document.getElementById("billTotal").textContent = money(inv.totalAmount);

    // Các khoản đã thu; tiền mặt thì in số khách đưa + tiền thối
    document.getElementById("billPayments").innerHTML = order.payments
        .filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE")
        .map(p => p.methodCode === "CASH" && cashGiven > 0
            ? `<div class="kv"><span>Tiền mặt</span><span>${money(cashGiven)}</span></div>
               <div class="kv"><span>Tiền thối</span><span>${money(change)}</span></div>`
            : `<div class="kv"><span>${esc(p.methodName)}</span><span>${money(p.amount)}</span></div>`)
        .join("");

    document.getElementById("billFooter").innerHTML =
        esc(storeInfo.footerNote || "Cảm ơn quý khách!") + "<br />Quét mã QR trên túi để xem thông tin cà phê.";

    location.hash = "#modal-bill";
}

async function printBill() {
    if (!lastConfirmed) return;
    try {
        await postOrder({ action: "printLog", invoiceId: lastConfirmed.order.invoice.salesInvoiceId });
    } catch (error) {
        console.error("Không ghi được nhật ký xuất hóa đơn:", error);
    }
    window.print();
}

/* ---------- Sự kiện ---------- */
function bindPayEvents() {
    const cashInput = document.getElementById("cashGiven");

    // Gõ tiền: tự thêm dấu chấm ngăn cách, tính lại tiền thối
    cashInput.addEventListener("input", () => {
        const value = parseMoney(cashInput.value);
        cashInput.value = value ? value.toLocaleString("vi-VN") : "";
        updatePayUI();
    });

    // Nút gợi ý tiền
    document.getElementById("quickCash").addEventListener("click", e => {
        const button = e.target.closest("button[data-cash]");
        if (!button) return;
        cashInput.value = Number(button.dataset.cash).toLocaleString("vi-VN");
        updatePayUI();
    });

    document.getElementById("btnConfirm").addEventListener("click", confirmOrder);
    document.getElementById("btnCancelOrder").addEventListener("click", openCancelModal);
    document.getElementById("btnDoCancel").addEventListener("click", cancelOrder);
    document.getElementById("btnShowBill").addEventListener("click", showBill);
    document.getElementById("btnDoPrint").addEventListener("click", printBill);
}

/* =====================================================================
   THANH TOÁN Sepay (133 tạo QR, 160 theo dõi trạng thái)
   Khách trả đủ -> máy chủ tự xác nhận đơn (139, 140, 142); màn này hỏi trạng thái mỗi 3 giây.
   ===================================================================== */

let sepPayment = null;       // {paymentId, invoiceId, qrImage, amount, txnRef, invoiceNo, expireAt}
let sepPollTimer = null;
let sepCountdownTimer = null;
const sep_KEY = "pos.sepPayments";    // QR đang chờ của từng đơn -> đổi đơn / tải lại trang vẫn đếm tiếp

// Bấm nút Sepay: đơn này còn QR đang chờ (chưa hết hạn, đúng số tiền) thì mở lại QR đó, không tạo mới
async function openSepay() {
    if (!currentOrder || currentOrder.lines.length === 0) return;
    if (sepPayment
            && sepPayment.invoiceId === currentOrder.invoice.salesInvoiceId
            && Date.now() < sepPayment.expireAt
            && Number(sepPayment.amount) === dueAmount()) {
        showSepayModal();
        return;
    }
    await createSepay();
}

// Tạo QR mới (máy chủ tự hủy QR cũ còn chờ của đơn)
async function createSepay() {
    if (!currentOrder || currentOrder.lines.length === 0) return;
    let data;
    try {
        data = await postOrder({ action: "sepayCreate", invoiceId: currentOrder.invoice.salesInvoiceId });
    } catch (error) {
        showOrderMessage(error.message);
        return;
    }
    showOrderMessage("");

    sepPayment = Object.assign(data, {
        invoiceId: currentOrder.invoice.salesInvoiceId,
        expireAt: Date.now() + data.expireMinutes * 60 * 1000
    });
    storeSepay();
    fillSepayModal();
    setsepStatus("⏳ Đang chờ khách thanh toán…", "");
    startSepayPolling();
    showSepayModal();
}

function fillSepayModal() {
    const p = sepPayment;
    document.getElementById("sepTitle").textContent = "Chuyển khoản QR · " + p.invoiceNo;
    document.getElementById("sepAmount").textContent = money(p.amount);
    document.getElementById("sepTxn").textContent = "Nội dung CK: " + p.txnRef;
    document.getElementById("sepQr").src = p.qrImage;
    document.getElementById("sepOpen").href = p.qrImage;
    document.getElementById("sepOpen").textContent = "Mở ảnh QR";
    document.getElementById("sepHint").textContent =
        "Khách quét QR bằng app ngân hàng, GIỮ NGUYÊN nội dung chuyển khoản. Nhận đủ tiền đơn tự xác nhận.";
}

function showSepayModal() {
    location.hash = "#modal-sepay";
    tickSepay();
}

function setsepStatus(text, cssClass) {
    const box = document.getElementById("sepStatus");
    box.textContent = text;
    box.className = "wait " + cssClass;
}

function startSepayPolling() {
    stopSepayPolling();
    tickSepay();
    sepCountdownTimer = setInterval(tickSepay, 1000);
    sepPollTimer = setInterval(checkSepayStatus, 3000);
}

function stopSepayPolling() {
    clearInterval(sepPollTimer);
    clearInterval(sepCountdownTimer);
    sepPollTimer = null;
    sepCountdownTimer = null;
}

// Đếm theo giờ hết hạn thật: đóng hộp thoại vẫn đếm ngầm, mở lại không bị đếm từ đầu
function tickSepay() {
    if (!sepPayment) { updateSepayButton(""); return; }
    const secondsLeft = Math.max(0, Math.round((sepPayment.expireAt - Date.now()) / 1000));
    if (secondsLeft <= 0) {
        clearSepay();
        setsepStatus("⌛ QR đã hết hạn, bấm Tạo lại QR", "wait-fail");
        return;
    }
    const time = Math.floor(secondsLeft / 60) + ":" + String(secondsLeft % 60).padStart(2, "0");
    const box = document.getElementById("sepStatus");
    if (box.className === "wait ") box.textContent = "⏳ Đang chờ khách thanh toán… · hết hạn sau " + time;
    updateSepayButton(time);
}

// Có QR đang chờ: nút Sepay sáng viền + hiện giờ còn lại; không có: quay về Tiền mặt
function updateSepayButton(time) {
    const btn = document.getElementById("btnSepay");
    const cash = document.querySelector(".pay-methods span.pay-method");
    const waiting = !!sepPayment;
    btn.classList.toggle("active", waiting);
    if (cash) cash.classList.toggle("active", !waiting);
    btn.textContent = waiting && time ? "📱 SePay (QR) · " + time : "📱 SePay (QR)";
}

// Đọc / ghi danh sách QR đang chờ theo từng đơn: { "<invoiceId>": payment }
function loadsepMap() {
    try { return JSON.parse(localStorage.getItem(sep_KEY) || "{}") || {}; } catch (e) { return {}; }
}

function savesepMap(map) {
    try { localStorage.setItem(sep_KEY, JSON.stringify(map)); } catch (e) { /* bỏ qua */ }
}

// Tạm thôi theo dõi QR (đổi sang đơn khác): QR vẫn được nhớ, quay lại đơn sẽ đếm tiếp
function detachSepay() {
    stopSepayPolling();
    sepPayment = null;
    updateSepayButton("");
}

// Bỏ hẳn QR hiện tại (đã trả / hết hạn / bị hủy)
function clearSepay() {
    if (sepPayment) {
        const map = loadsepMap();
        delete map[sepPayment.invoiceId];
        savesepMap(map);
    }
    detachSepay();
}

function storeSepay() {
    const map = loadsepMap();
    map[sepPayment.invoiceId] = sepPayment;
    savesepMap(map);
}

// Đơn đang lập có QR còn hạn thì theo dõi tiếp (mở lại đơn chờ, tải lại trang)
function resumeSepay(invoiceId) {
    const map = loadsepMap();
    Object.keys(map).forEach(id => { if (Date.now() >= map[id].expireAt) delete map[id]; });   // dọn QR hết hạn
    savesepMap(map);

    const saved = map[invoiceId];
    if (!saved) return;
    sepPayment = saved;
    fillSepayModal();
    setsepStatus("⏳ Đang chờ khách thanh toán…", "");
    startSepayPolling();
}

async function checkSepayStatus() {
    const payment = sepPayment;
    if (!payment) return;
    let status;
    try {
        status = await getJson(API_ORDER + "?action=paymentStatus&paymentId=" + payment.paymentId);
    } catch (error) {
        return;                                    // lỗi mạng tạm thời: lần sau hỏi lại
    }
    if (sepPayment !== payment) return;            // trong lúc hỏi đã tạo QR khác / đổi đơn

    if (status.invoiceStatus === "COMPLETED") {
        // Đã thu đủ và hệ thống đã xác nhận đơn (kể cả khi hộp thoại QR đang đóng)
        clearSepay();
        const order = await getJson(API_ORDER + "?id=" + status.salesInvoiceId);
        lastConfirmed = { order: order, cashGiven: 0, change: 0 };
        saveOrder(null);
        showConfirmModal();
        loadProducts();
        loadOverview();
        } else if (status.paymentStatus === "SUCCESS") {
        // Đã nhận tiền chuyển khoản nhưng đơn chưa xác nhận: chuyển thiếu hoặc hết tồn
        clearSepay();
        const due = Number(status.due);
        setsepStatus(due > 0
            ? "⚠️ Khách chuyển thiếu " + money(due) + ". Thu thêm tiền mặt rồi bấm Xác nhận đơn."
            : "✅ Đã nhận đủ tiền nhưng chưa xác nhận được đơn. Kiểm tra số lượng rồi bấm Xác nhận đơn.",
            "wait-fail");
        saveOrder(await getJson(API_ORDER + "?id=" + status.salesInvoiceId));
        location.hash = "#modal-sepay";
    } else if (status.paymentStatus === "FAILED") {
        clearSepay();
        setsepStatus("❌ Thanh toán không thành công hoặc QR đã bị đóng. Tạo lại QR hoặc thu tiền mặt.", "wait-fail");
    } else if (status.paymentStatus === "CANCELLED") {
        clearSepay();
        setsepStatus("QR này đã bị hủy (đã tạo QR mới hoặc đơn bị hủy).", "wait-fail");
    }
}

function bindSepayEvents() {
    document.getElementById("btnSepay").addEventListener("click", openSepay);
    document.getElementById("btnsepRenew").addEventListener("click", createSepay);
    // Đóng hộp thoại (✕ / Đóng) chỉ ẩn QR: vẫn đếm giờ + hỏi trạng thái ngầm
}

/* =====================================================================
   MỞ LẠI ĐƠN CHỜ THANH TOÁN
   Đơn để chờ (bấm "+ Đơn mới") vẫn nằm ở DB với trạng thái PENDING.
   Mở lại -> đơn thành đơn đang lập: thêm/bớt gói, thu tiền mặt / Sepay, xác nhận, hủy như bình thường.
   Danh sách lấy từ API trang hóa đơn: ../../api/hoa-don?action=list&status=PENDING
   ===================================================================== */

const API_PENDING = "../../api/hoa-don";
let pendingPage = 1;

async function openPendingList() {
    pendingPage = 1;
    document.getElementById("pendingSearch").value = "";
    location.hash = "#modal-don-cho";
    await loadPendingList(false);
    document.getElementById("pendingSearch").focus();
}

// append = true: bấm "Xem thêm" (nối thêm trang sau)
async function loadPendingList(append) {
    const params = new URLSearchParams({
        action: "list",
        status: "DRAFT",
        keyword: document.getElementById("pendingSearch").value.trim(),
        page: pendingPage
    });
    const list = document.getElementById("pendingList");
    let data;
    try {
        data = await getJson(API_PENDING + "?" + params);
    } catch (error) {
        document.getElementById("pendingInfo").textContent = "Lỗi: " + error.message;
        return;
    }

    const currentId = currentOrder ? currentOrder.invoice.salesInvoiceId : null;
    const html = data.rows.map(r => `
        <div class="pending-item ${r.salesInvoiceId === currentId ? "pending-current" : ""}" data-id="${r.salesInvoiceId}">
          <div>
            <b>${esc(r.invoiceNo)}</b>
            <div class="sub">${dateTimeText(r.createdAt)} · ${esc(r.cashierName)}</div>
          </div>
          <div class="pending-right">
            <b>${money(r.totalAmount)}</b>
            ${r.salesInvoiceId === currentId
                ? '<span class="sub">Đang mở</span>'
                : '<button class="btn btn-sm btn-primary">Mở đơn</button>'}
          </div>
        </div>`).join("");
    list.innerHTML = append ? list.innerHTML + html : html;

    if (!append && data.rows.length === 0) {
        list.innerHTML = '<div class="order-empty">Không có đơn chờ thanh toán.</div>';
    }
    document.getElementById("pendingInfo").textContent = data.total + " đơn đang chờ · mới nhất trước";
    if (!document.getElementById("pendingSearch").value.trim()) {
        document.getElementById("pendingBadge").textContent = data.total;
    }
    document.getElementById("btnPendingMore").style.display =
        pendingPage * data.pageSize < data.total ? "" : "none";
}

// Mở 1 đơn chờ thành đơn đang lập
async function openPendingOrder(id) {
    try {
        const order = await getJson(API_ORDER + "?id=" + id);
        if (order.invoice.orderStatus !== "DRAFT") {
            alert("Đơn " + order.invoice.invoiceNo + " đã được xác nhận hoặc hủy ở máy khác.");
            loadPendingList(false);
            return;
        }                           // QR của đơn cũ (nếu đang mở) ngừng theo dõi
        document.getElementById("cashGiven").value = "";
        saveOrder(order);
        showOrderMessage("");
        location.hash = "#ban-hang";
    } catch (error) {
        alert("Không mở được đơn: " + error.message);
    }
}

function bindPendingEvents() {
    document.getElementById("btnPendingList").addEventListener("click", openPendingList);

    document.getElementById("pendingList").addEventListener("click", e => {
        const item = e.target.closest(".pending-item");
        if (item && !item.classList.contains("pending-current")) openPendingOrder(Number(item.dataset.id));
    });

    // Gõ tìm: đợi 300ms sau phím cuối mới gọi API
    let timer = null;
    document.getElementById("pendingSearch").addEventListener("input", () => {
        clearTimeout(timer);
        timer = setTimeout(() => { pendingPage = 1; loadPendingList(false); }, 300);
    });

    document.getElementById("btnPendingMore").addEventListener("click", () => {
        pendingPage++;
        loadPendingList(true);
    });
}

/* =====================================================================
   QUÉT MÃ LÔ: máy quét USB / camera
   Máy quét USB gõ cả mã rất nhanh rồi tự nhấn Enter -> đo tốc độ gõ để biết là quét hay gõ tay.
   Camera đọc QR rồi đưa mã vào đúng hàm xử lý như máy quét (scanned = true).
   Quét = có túi thật -> được bán vượt tồn (chủ duyệt sau). Gõ tay = không được vượt tồn.
   ===================================================================== */

const SCAN_MAX_MS_PER_CHAR = 35;      // máy quét: < 35ms / ký tự; người gõ thường > 80ms
let scanKeyTimes = [];

function handleLotCode(code, scanned) {
    code = (code || "").trim();
    if (!code) return;
    addToOrder({ lotCode: code, scanned: scanned });
}

function bindScanEvents() {
    const input = document.getElementById("scanInput");

    input.addEventListener("keydown", e => {
        if (e.key === "Enter") {
            e.preventDefault();
            const times = scanKeyTimes;
            const avg = times.length > 1 ? (times[times.length - 1] - times[0]) / (times.length - 1) : 999;
            const scanned = input.value.trim().length >= 4 && avg < SCAN_MAX_MS_PER_CHAR;
            handleLotCode(input.value, scanned);
            input.value = "";
            scanKeyTimes = [];
            return;
        }
        if (e.key.length === 1) scanKeyTimes.push(performance.now());
    });
    input.addEventListener("input", () => {
        if (!input.value) scanKeyTimes = [];
    });

    // Máy quét gõ khi chưa bấm vào ô nào -> chuyển vào ô quét
    document.addEventListener("keydown", e => {
        if (e.key.length !== 1 || e.ctrlKey || e.altKey || e.metaKey) return;
        if (e.target.closest("input, select, textarea") || location.hash.startsWith("#modal")) return;
        input.focus();
        scanKeyTimes.push(performance.now());
    });

    document.getElementById("btnCamera").addEventListener("click", openCamera);
    window.addEventListener("hashchange", () => {
        if (location.hash !== "#modal-camera") stopCamera();
    });
}

/* ---------- Camera ---------- */
let camStream = null;
let camTimer = null;
let camDetector = null;          // BarcodeDetector (Chrome / Edge hỗ trợ sẵn) hoặc null -> dùng jsQR

const JSQR_URL = "https://cdn.jsdelivr.net/npm/jsqr@1.4.0/dist/jsQR.js";

function setCamStatus(text, error) {
    const box = document.getElementById("camStatus");
    box.textContent = text;
    box.classList.toggle("wait-fail", !!error);
}

async function openCamera() {
    location.hash = "#modal-camera";
    if (!window.isSecureContext || !navigator.mediaDevices) {
        setCamStatus("Trình duyệt chỉ cho mở camera trên localhost hoặc https.", true);
        return;
    }
    setCamStatus("Đang mở camera…");
    try {
        if ("BarcodeDetector" in window) {
            const formats = await BarcodeDetector.getSupportedFormats();
            camDetector = formats.includes("qr_code")
                ? new BarcodeDetector({ formats: formats.filter(f => ["qr_code", "code_128"].includes(f)) })
                : null;
        }
        if (!camDetector && !window.jsQR) await loadScript(JSQR_URL);

        camStream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: "environment" } });
        const video = document.getElementById("camVideo");
        video.srcObject = camStream;
        await video.play();
        setCamStatus("Đưa mã QR trên nhãn lô vào khung hình");
        camTimer = setInterval(scanFrame, 250);
    } catch (error) {
        setCamStatus("Không mở được camera: " + error.message, true);
        stopCamera();
    }
}

async function scanFrame() {
    const video = document.getElementById("camVideo");
    if (!camStream || video.readyState < 2) return;
    let code = null;
    try {
        if (camDetector) {
            const found = await camDetector.detect(video);
            if (found.length) code = found[0].rawValue;
        } else if (window.jsQR) {
            const canvas = document.getElementById("camCanvas");
            canvas.width = video.videoWidth;
            canvas.height = video.videoHeight;
            const ctx = canvas.getContext("2d", { willReadFrequently: true });
            ctx.drawImage(video, 0, 0, canvas.width, canvas.height);
            const image = ctx.getImageData(0, 0, canvas.width, canvas.height);
            const found = window.jsQR(image.data, image.width, image.height);
            if (found) code = found.data;
        }
    } catch (error) {
        return;                                   // khung hình lỗi: bỏ qua, đọc khung sau
    }
    if (code) {
        stopCamera();
        location.hash = "#ban-hang";
        handleLotCode(code, true);                // giống máy quét
    }
}

function stopCamera() {
    clearInterval(camTimer);
    camTimer = null;
    if (camStream) camStream.getTracks().forEach(t => t.stop());
    camStream = null;
}

function loadScript(url) {
    return new Promise((resolve, reject) => {
        const s = document.createElement("script");
        s.src = url;
        s.onload = resolve;
        s.onerror = () => reject(new Error("không tải được thư viện đọc QR (cần mạng)"));
        document.head.appendChild(s);
    });
}

/* ---------- Khởi động ---------- */
document.addEventListener("DOMContentLoaded", async () => {
    bindFilters();
    bindOrderEvents();
    bindPayEvents();
    bindStepEvents();
    renderSteps();
        // Đến từ trang cấu hình (?open=id): mở đơn chờ đó
    const openId = new URLSearchParams(location.search).get("open");
        loadCurrentOrder().then(() => {
        if (openId) {
            history.replaceState(null, "", location.pathname);
            openPendingOrder(Number(openId));
        }
    });
    loadOverview();
    bindSepayEvents();
        bindPendingEvents();
            bindScanEvents();
    try {
        await loadFilterOptions();
    } catch (error) {
        console.error("Không tải được bộ lọc:", error);
    }
    loadProducts();
});
