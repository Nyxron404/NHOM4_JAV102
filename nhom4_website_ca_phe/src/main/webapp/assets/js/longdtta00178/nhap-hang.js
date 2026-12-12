/* =====================================================================
   TRANG NHẬP HÀNG THEO HÓA ĐƠN - longdtta00178 (10/12/2026)
   API: ../../api/nhap-hang (PurchaseController)
   Đọc ảnh AI: ../../minhpvth08530/ai-stock-in (action=scan, phần Minh)
   Thanh %, nút Hủy, xoay/cắt ảnh, tô vàng ô AI không chắc, cảnh báo ảnh trùng: dùng
   window.MinhAiScan (assets/js/minhpvth08530-ai-quet-anh.js, phần Minh, 10/12/2026)
   Tab theo hash: #phieu, #nhap, #cho. Modal: #m-phieu, #m-lo, #m-tach, #m-kiem (kiểm hàng 12/12)
   Sửa 10/12 (minhpvth08530, theo yêu cầu Kai): ô chọn biến thể có lọc (window.MinhVariantPicker),
   nút phóng to ảnh, bỏ Ghi chú + Chiết khấu, tách Giá vốn / Giá bán (giá bán không thấp hơn giá vốn).
   ===================================================================== */
const API = "../../api/nhap-hang";
/** [Minh 10/12] Trang in tem QR lô: mỗi lô in số tem = số túi đang tồn */
const QR_PRINT = "../../api/lot-qr";
function qrPrintUrl(ids) { return `${QR_PRINT}?print=1&copies=stock&lotIds=${ids.join(",")}`; }
const AI_URL = "../../minhpvth08530/ai-stock-in";
const TABS = ["phieu", "nhap", "cho"];
/** Trang Quản lý nhà cung cấp của Hiếu (danh mục, quyền CATALOG_MANAGE) */
const NCC_PAGE = "../hieulnmth08470/hieulnmth08470.html";
function nccLink(s) { return `${NCC_PAGE}#nha-cung-cap?q=${encodeURIComponent(s.code || s.name)}`; }
const METHOD = { AI: "Quét ảnh AI", MANUAL: "Nhập tay", QR: "Quét QR", LOOKUP: "Tra cứu", OPENING: "Tồn đầu kỳ" };

const st = { suppliers: [], variants: [], mappings: [], file: null, busy: false, tab: "phieu",
             pending: [], editLots: [], splitLot: null,
             edited: null, edit: null, dup: null, scanJob: null };   // ảnh đã xoay/cắt (chỉ gửi AI), ảnh trùng, lần quét đang chạy
/** Server trả 409 với câu bắt đầu như này khi ảnh hóa đơn đã dùng cho phiếu khác (PurchaseController) */
const DUP_PREFIX = "Ảnh hóa đơn này đã dùng";

const $ = (s, el = document) => el.querySelector(s);
const $$ = (s, el = document) => Array.from(el.querySelectorAll(s));
function esc(v) { return cmsEsc(v); }
function num(v) { return Number(String(v ?? "").replace(/[^\d]/g, "")) || 0; }
function money(v) { return Number(v || 0).toLocaleString("vi-VN") + "đ"; }
function digits(v) { return String(v || "").replace(/\D/g, ""); }
function day(v) {
    if (!v) return "";
    const [y, m, d] = String(v).slice(0, 10).split("-");
    return `${d}/${m}/${y}`;
}
function today() {
    const d = new Date(Date.now() + 7 * 3600 * 1000);
    return d.toISOString().slice(0, 10);
}
/** bỏ dấu, viết thường, gộp khoảng trắng (so tên NCC) */
function plain(s) {
    return String(s || "").normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "d")
        .toLowerCase().replace(/\s+/g, " ").trim();
}
/** Khóa ánh xạ: giống PurchaseDAO.itemKey (viết thường, gộp khoảng trắng, 50 ký tự) */
function itemKey(s) { return String(s || "").normalize("NFC").trim().replace(/\s+/g, " ").toLowerCase().slice(0, 50); }
/** "Lương khô hạt điều 400g(20)" -> 400, "1kg" -> 1000 (giống PurchaseDAO.parseWeight) */
function parseWeight(s) {
    const m = /(\d+(?:[.,]\d+)?)\s*(kg|g|gr|gram)(?![\p{L}])/iu.exec(String(s || ""));
    if (!m) return null;
    let v = parseFloat(m[1].replace(",", "."));
    if (m[2].toLowerCase() === "kg") v *= 1000;
    v = Math.round(v);
    return v > 0 ? v : null;
}
function variantLabel(v) {
    return [v.name, v.roastName, v.grindName, v.weightG ? v.weightG + "g" : null].filter(Boolean).join(" · ") + ` · ${v.code}`;
}
/** <option> biến thể: có đủ data-* cho ô chọn có lọc của Minh; không có module đó thì là option thường */
function variantOptions() {
    return st.variants.map((v) => window.MinhVariantPicker ? MinhVariantPicker.option(v)
        : `<option value="${v.id}">${esc(variantLabel(v))}</option>`).join("");
}
function pickVariant(sel, hint) { if (window.MinhVariantPicker) MinhVariantPicker.enhance(sel, { hint }); }
function variantById(id) { return st.variants.find((v) => String(v.id) === String(id)); }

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
function toast(msg, type) { window.cmsToast ? cmsToast(msg, type) : alert(msg); }
async function ask(msg) { return window.cmsConfirm ? cmsConfirm(msg) : confirm(msg); }

/* ============================== TAB + HASH ============================== */
function route() {
    const h = location.hash.replace("#", "");
    if (TABS.includes(h)) st.tab = h;
    else if (!h.startsWith("m-")) st.tab = "phieu";
    $$("#tabs button").forEach((b) => b.classList.toggle("active", b.dataset.tab === st.tab));
    TABS.forEach((t) => { $("#tab-" + t).hidden = t !== st.tab; });
    if (st.tab === "cho" && !h.startsWith("m-")) loadPending();
}
function closeModal() { location.hash = "#" + st.tab; }

/* ============================== DANH MỤC ============================== */
async function loadLookups() {
    const d = await call({ action: "lookups" });
    st.suppliers = d.suppliers || [];
    st.variants = d.variants || [];
    st.mappings = d.mappings || [];
    st.sources = d.sources || [];
    st.regions = d.regions || [];
    $("#eSource").innerHTML = `<option value="">Theo vùng trồng của biến thể</option>`
        + st.sources.map((x) => `<option value="${x.id}">${esc(x.name)}${x.regionName ? " · " + esc(x.regionName) : ""}</option>`).join("")
        + `<option value="NEW">Nguồn mới…</option>`;
    $("#eSrcRegion").innerHTML = `<option value="">Chọn vùng</option>`
        + st.regions.map((x) => `<option value="${x.id}">${esc(x.name)}${x.provinceName ? " · " + esc(x.provinceName) : ""}</option>`).join("");
    st.qcWhole = d.qcWhole || [];
    st.qcGround = d.qcGround || [];
    st.qcMaxDefect = d.qcMaxDefectPct;
    $("#cntPending").textContent = d.pendingLots || 0;
    const sup = st.suppliers.map((s) => `<option value="${s.id}">${esc(s.name)}${s.phone ? " · " + esc(s.phone) : ""}</option>`).join("");
    ["#fSupplier", "#pSupplier"].forEach((id) => {
        const keep = $(id).value;
        $(id).innerHTML = `<option value="">Tất cả</option>` + sup;
        $(id).value = keep;
    });
    const keep = $("#supplierId").value;
    $("#supplierId").innerHTML = `<option value="NEW">Chưa có, nhập thông tin bên dưới</option>` + sup;
    $("#supplierId").value = st.suppliers.some((s) => String(s.id) === keep) ? keep : "NEW";
    const list = variantOptions();
    const opts = `<option value="">Chưa chọn, bổ sung sau</option>` + list;
    $$("select[name=variantId]").forEach((sel) => { const k = sel.value; sel.innerHTML = opts; sel.value = k; });
    ["#bVariant", "#eVariant"].forEach((id) => { const k = $(id).value; $(id).innerHTML = `<option value="">${id === "#bVariant" ? "Giữ nguyên" : "Chưa chọn"}</option>` + list; $(id).value = k; });
    updateSupplierHint();
}

/* ============================== PHIẾU NHẬP ============================== */
async function loadInvoices() {
    $("#invRows").innerHTML = `<tr><td colspan="8" class="muted">Đang tải…</td></tr>`;
    try {
        const list = await call({ action: "list", q: $("#fQ").value.trim(), supplierId: $("#fSupplier").value,
                                  from: $("#fFrom").value, to: $("#fTo").value });
        $("#invRows").innerHTML = list.length ? list.map((p) => `
            <tr class="clickable" data-id="${p.id}">
              <td>${day(p.invoiceDate)}</td>
              <td class="mono">${esc(p.invoiceNo)}</td>
              <td><b>${esc(p.supplierName)}</b>${p.supplierPhone ? `<div class="muted small">${esc(p.supplierPhone)}</div>` : ""}</td>
              <td class="num">${p.lineCount}</td>
              <td class="num money fw-bold">${money(p.totalAmount)}${p.paperTotal != null && Number(p.paperTotal) !== Number(p.totalAmount)
                    ? `<div class="nh-bad small">Giấy ${money(p.paperTotal)}</div>` : ""}</td>
              <td>${p.pendingLots > 0 ? `<span class="nh-tag-wait">${p.pendingLots} lô</span>` : `<span class="nh-tag-ok">Đủ</span>`}</td>
              <td>${esc(METHOD[p.inputMethod] || p.inputMethod)}${p.invoiceImageUrl ? ` <i class="bi bi-image" title="Có ảnh hóa đơn"></i>` : ""}</td>
              <td>${esc(p.createdByName || "")}</td>
            </tr>`).join("") : `<tr><td colspan="8" class="muted">Chưa có phiếu nhập nào</td></tr>`;
    } catch (e) {
        $("#invRows").innerHTML = `<tr><td colspan="8" class="nh-bad">${esc(e.message)}</td></tr>`;
    }
}

async function openInvoice(id) {
    st.detailId = id;
    location.hash = "#m-phieu";
    $("#dTitle").textContent = "Đang tải…";
    try {
        const p = await call({ action: "detail", id });
        const sum = p.lines.reduce((s, l) => s + Number(l.lineTotal || 0), 0);
        $("#dTitle").innerHTML = `Phiếu nhập <span class="mono">${esc(p.invoiceNo)}</span>`;
        const kv = (k, v) => v ? `<div class="nh-kv"><span>${k}</span><b>${v}</b></div>` : "";
        $("#dInfo").innerHTML = kv("Nhà cung cấp", `<a href="${nccLink({ code: p.supplierCode, name: p.supplierName })}" target="_blank" rel="noopener">${esc(p.supplierName)}</a>`)
            + kv("SĐT nhà cung cấp", esc(p.supplierPhone)) + kv("Địa chỉ", esc(p.supplierAddress))
            + kv("Nhân viên bán", esc([p.sellerName, p.sellerPhone].filter(Boolean).join(" · ")))
            + kv("Ngày hóa đơn", day(p.invoiceDate))
            + kv("Tổng các dòng", `<span class="money">${money(sum)}</span>`)
            + (p.paperTotal != null ? kv("Tổng trên hóa đơn", `<span class="money ${Number(p.paperTotal) !== sum ? "nh-bad" : ""}">${money(p.paperTotal)}</span>`) : "")
            + kv("Cách nhập", esc(METHOD[p.inputMethod] || p.inputMethod))
            + kv("Người nhập", esc(p.createdByName)) + kv("Ghi chú", esc(p.note));
        showDetailImage(p.invoiceImageUrl);
        // [Minh] Tóm tắt QR: lô đủ điều kiện bán đã có QR, lô thiếu thông tin tạo QR khi bổ sung xong
        const allLots = p.lines.flatMap((l) => l.lots.map((lo) => ({ lo, ready: !lotMissing(lo, l.variantId).length })));
        const readyIds = allLots.filter((x) => x.ready).map((x) => x.lo.lotId);
        const waiting = allLots.length - readyIds.length;
        $("#dInfo").insertAdjacentHTML("beforeend", allLots.length ? `<div class="nh-qr-sum">
            <i class="bi bi-qr-code"></i> <span>QR: <b>${readyIds.length}</b> lô đã có tem${waiting ? `, <b>${waiting}</b> lô chờ bổ sung (tạo QR khi đủ biến thể, HSD, giá bán)` : ""}</span>
            ${readyIds.length ? `<a class="btn btn-sm btn-primary" href="${qrPrintUrl(readyIds)}" target="_blank" rel="noopener"><i class="bi bi-printer"></i> In tất cả tem</a>` : ""}
          </div>` : "");
        $("#dLines").innerHTML = p.lines.map((l) => `
            <tr>
              <td>${l.lineNo}</td><td><b>${esc(l.itemName)}</b></td><td>${esc(l.unit || "")}</td>
              <td class="num">${l.quantity}</td><td class="num money">${money(l.netUnitCost ?? l.unitPrice)}</td>
              <td class="num money fw-bold">${money(l.lineTotal)}</td>
              <td>${l.variantName ? esc(l.variantName) + (l.variantWeightG ? ` ${l.variantWeightG}g` : "") : `<span class="nh-tag-wait">Chưa gán</span>`}</td>
            </tr>
            ${l.lots.map((lo) => lotRow(lo, l)).join("")}`).join("");
    } catch (e) {
        $("#dTitle").textContent = e.message;
    }
}

function lotMissing(lo, variantId) {
    const m = [];
    if (!variantId) m.push("biến thể");
    if (!lo.expiryDate) m.push("HSD");
    if (!lo.roastDate) m.push("ngày rang");      // 12/12 độ tươi tính từ ngày rang
    if (lo.salePrice == null) m.push("giá bán");
    if (lo.qcStatus && lo.qcStatus !== "PASSED") m.push(lo.qcStatus === "FAILED" ? "kiểm hàng đạt" : "kiểm hàng");   // 12/12
    return m;
}

function lotRow(lo, line) {
    const miss = lotMissing(lo, line.variantId);
    return `<tr class="nh-lotrow">
        <td></td>
        <td colspan="4"><i class="bi bi-arrow-return-right"></i> <span class="mono fw-bold">${esc(lo.lotCode)}</span>
          ${lo.weightG ? ` · ${lo.weightG}g` : ""} · tồn <b>${lo.quantityOnHand}</b>
          · HSD ${lo.expiryDate ? day(lo.expiryDate) : "<i>chưa có</i>"}
          · rang ${lo.roastDate ? day(lo.roastDate) : "<i>chưa có</i>"}${lo.grindDate ? ` · xay ${day(lo.grindDate)}` : ""}
          ${lo.salePrice != null ? ` · giá bán <span class="money">${money(lo.salePrice)}</span>` : ""}
          ${lo.splitFromLotId ? ` · <span class="muted">tách từ lô khác</span>` : ""}</td>
        <td colspan="2" class="text-end">
          ${miss.length ? `<span class="nh-tag-wait">Thiếu ${miss.join(", ")}</span>` : `<span class="nh-tag-ok">Bán được</span>
            <a class="btn btn-sm" href="${qrPrintUrl([lo.lotId])}" target="_blank" rel="noopener" title="In tem QR (số tem = số túi đang tồn)"><i class="bi bi-qr-code"></i> In tem</a>`}
          <button class="btn btn-sm" data-edit="${lo.lotId}" data-line='${esc(JSON.stringify({ itemName: line.itemName, variantId: line.variantId, unitCost: line.netUnitCost ?? line.unitPrice }))}'
                  data-lot='${esc(JSON.stringify(lo))}'><i class="bi bi-pencil"></i> Bổ sung</button>
          ${lo.quantityOnHand > 1 ? `<button class="btn btn-sm" data-split='${esc(JSON.stringify(lo))}'><i class="bi bi-scissors"></i> Tách</button>` : ""}
          ${lo.qcStatus && lo.qcStatus !== "PASSED" ? `<button class="btn btn-sm" data-qc='${esc(JSON.stringify({ ...lo, itemName: line.itemName, variantId: line.variantId, variantName: line.variantName }))}'><i class="bi bi-clipboard-check"></i> Kiểm hàng</button>` : ""}
        </td></tr>`;
}

/* ============================== FORM NHẬP ============================== */
function lineRows() { return $$("#lineRows tr.nh-line"); }
function subOf(tr) { return tr.nextElementSibling; }
function f(tr, name) { return tr.querySelector(`[name=${name}]`) || subOf(tr).querySelector(`[name=${name}]`); }

function addLine(it = {}) {
    const frag = $("#tplLine").content.cloneNode(true);
    const [tr, sub] = frag.querySelectorAll("tr");
    $("#lineRows").appendChild(frag);
    const sel = sub.querySelector("[name=variantId]");
    sel.innerHTML = `<option value="">Chưa chọn, bổ sung sau</option>` + variantOptions();
    pickVariant(sel, () => f(tr, "itemName").value);   // gợi ý biến thể theo tên hàng trên hóa đơn
    f(tr, "itemName").value = it.name || "";
    f(tr, "unit").value = it.unit || "";
    f(tr, "quantity").value = it.quantity || "";
    // Hóa đơn có chiết khấu dòng: tính luôn vào giá vốn / đơn vị (form không còn ô chiết khấu)
    const q = num(it.quantity), d = num(it.discount);
    const cost = num(it.unitPrice) && q && d ? Math.round((num(it.unitPrice) * q - d) / q) : num(it.unitPrice);
    f(tr, "unitPrice").value = cost ? cost.toLocaleString("vi-VN") : "";
    onNameChange(tr);
    renumber();
    recalc();
    return tr;
}

function renumber() { lineRows().forEach((tr, i) => { tr.querySelector(".stt").textContent = i + 1; }); }

/** Tên đổi: cắt khối lượng, tự chọn biến thể theo ánh xạ đã lưu */
function onNameChange(tr) {
    const w = parseWeight(f(tr, "itemName").value);
    const wi = f(tr, "weightG");
    if (!wi.dataset.manual) wi.value = w || "";
    applyMapping(tr);
    lotState(tr);
}

function applyMapping(tr) {
    const sid = $("#supplierId").value;
    const sel = f(tr, "variantId");
    if (sid === "NEW" || (sel.value && !sel.dataset.auto)) return;
    const key = itemKey(f(tr, "itemName").value);
    const m = st.mappings.find((x) => String(x.supplierId) === sid && x.itemKey === key);
    sel.value = m ? String(m.variantId) : "";
    sel.dataset.auto = m ? "1" : "";
    lotState(tr);
}

function lotState(tr) {
    const sub = subOf(tr);
    const v = variantById(f(tr, "variantId").value);
    groundState(tr, v);
    const w = num(f(tr, "weightG").value) || null;
    const box = sub.querySelector(".nh-lot-state");
    if (v && v.weightG && w && v.weightG !== w) {
        box.innerHTML = `<span class="nh-bad"><i class="bi bi-exclamation-triangle"></i> Khối lượng ${w}g khác biến thể ${v.weightG}g</span>`;
        return;
    }
    const cost = num(f(tr, "unitPrice").value), price = num(f(tr, "salePrice").value);
    const priceInput = f(tr, "salePrice");
    priceInput.classList.toggle("nh-invalid", !!(price && cost && price < cost));
    if (price && cost && price < cost) {
        box.innerHTML = `<span class="nh-bad"><i class="bi bi-exclamation-triangle"></i> Giá bán ${money(price)} thấp hơn giá vốn ${money(cost)}</span>`;
        return;
    }
    const miss = [];
    if (!v) miss.push("biến thể");
    if (!f(tr, "expiryDate").value) miss.push("HSD");
    if (!f(tr, "roastDate").value) miss.push("ngày rang");
    box.innerHTML = (f(tr, "variantId").dataset.auto === "1" ? `<span class="nh-tag-map">Tự khớp lần nhập trước</span> ` : "")
        + (miss.length ? `<span class="nh-tag-wait">Chờ bổ sung ${miss.join(", ")}</span>` : `<span class="nh-tag-ok">Đủ biến thể, HSD, ngày rang</span>`)
        + (price && cost ? ` <span class="nh-margin">Lãi ${money(price - cost)} (${Math.round((price - cost) * 100 / cost)}%)</span>` : "");
}

/**
 * 12/12 Ngày xay chỉ dành cho biến thể xay sẵn: biến thể nguyên hạt thì khóa ô ngày xay và xóa giá trị.
 * Chưa chọn biến thể thì để mở (chưa biết dạng hạt).
 */
function groundState(tr, v) {
    const grind = f(tr, "grindDate");
    if (!grind) return;
    const whole = !!(v && v.wholeBean);
    grind.disabled = whole;
    if (whole) grind.value = "";
    grind.title = whole ? "Nguyên hạt không có ngày xay" : "Trống = coi như ngày rang";
}

function recalc() {
    let qty = 0, total = 0;
    lineRows().forEach((tr) => {
        const q = num(f(tr, "quantity").value), p = num(f(tr, "unitPrice").value);
        const t = q * p;
        tr.querySelector(".lineTotal").textContent = money(t);
        tr.querySelector(".lineTotal").classList.toggle("nh-bad", t < 0);
        qty += q;
        total += t;
    });
    $("#sumQty").textContent = qty;
    $("#sumTotal").textContent = money(total);
    const paper = num($("#paperTotal").value);
    $("#totalWarn").innerHTML = paper && paper !== total
        ? `<i class="bi bi-exclamation-triangle"></i> Tổng các dòng ${money(total)} khác tổng trên hóa đơn ${money(paper)}. Kiểm tra lại số lượng, giá vốn.`
        : "";
    return total;
}

/* --- nhà cung cấp: tìm theo SĐT rồi theo tên --- */
function matchSupplier() {
    const phone = digits($("#supplierPhone").value);
    const name = plain($("#supplierName").value);
    let found = phone ? st.suppliers.find((s) => digits(s.phone) === phone) : null;
    if (!found && name) found = st.suppliers.find((s) => plain(s.name) === name);
    if (!found && name.length >= 4) found = st.suppliers.find((s) => plain(s.name).includes(name) || name.includes(plain(s.name)));
    $("#supplierId").value = found ? String(found.id) : "NEW";
    updateSupplierHint();
    lineRows().forEach(applyMapping);
}

function updateSupplierHint() {
    const v = $("#supplierId").value;
    const s = st.suppliers.find((x) => String(x.id) === v);
    $("#supplierHint").innerHTML = s
        ? `<span class="nh-tag-ok"><i class="bi bi-check2"></i> Phiếu gắn vào ${esc(s.name)}</span> ${esc([s.phone, s.address].filter(Boolean).join(" · "))}
           <a href="${nccLink(s)}" target="_blank" rel="noopener"><i class="bi bi-pencil-square"></i> Sửa NCC</a>
           <a href="${NCC_PAGE}#nha-cung-cap/thong-tin?id=${s.id}" target="_blank" rel="noopener"><i class="bi bi-card-checklist"></i> Thông tin cung cấp</a>`
        : `<span class="nh-tag-wait"><i class="bi bi-plus"></i> Nhà cung cấp mới</span> tạo từ tên, SĐT, địa chỉ khi bấm Nhập hàng. Gõ tên hoặc SĐT, nếu trùng NCC đã có thì tự chọn, chọn lại được ở ô trên.
           <a href="${NCC_PAGE}#nha-cung-cap" target="_blank" rel="noopener"><i class="bi bi-box-arrow-up-right"></i> Quản lý nhà cung cấp</a>`;
}

function onSupplierPicked() {
    const s = st.suppliers.find((x) => String(x.id) === $("#supplierId").value);
    if (s) {
        $("#supplierName").value = s.name;
        if (!$("#supplierPhone").value.trim()) $("#supplierPhone").value = s.phone || "";
        if (!$("#supplierAddress").value.trim()) $("#supplierAddress").value = s.address || "";
    }
    updateSupplierHint();
    lineRows().forEach(applyMapping);
}

function resetForm() {
    $("#formNhap").reset();
    $("#lineRows").innerHTML = "";
    $("#invoiceDate").value = today();
    $("#supplierId").value = "NEW";
    st.file = null;
    st.edited = null;
    st.edit = null;
    st.dup = null;
    showPreview(null);
    $("#imgTools").hidden = true;
    $("#scanBox").classList.remove("has-image");
    $("#dupWarn").textContent = "";
    if (window.MinhAiScan) MinhAiScan.clearUnsure();
    $("#btnScan").disabled = true;
    setStatus("Có ảnh thì bấm đọc để điền sẵn form, hoặc nhập tay.");
    addLine();
    updateSupplierHint();
    recalc();
}

/* --- ảnh + AI --- */
function setStatus(t, cls) { const el = $("#scanStatus"); el.textContent = t; el.className = "nh-status " + (cls || ""); }
function showPreview(blob) {
    const img = $("#preview");
    if (img.dataset.url) URL.revokeObjectURL(img.dataset.url);
    if (!blob) {
        delete img.dataset.url;
        img.removeAttribute("src");
        img.style.display = "none";
        $("#dropText").style.display = "";
        return;
    }
    img.dataset.url = URL.createObjectURL(blob);
    img.src = img.dataset.url;
    img.style.display = "block";
    $("#dropText").style.display = "none";
    $("#scanBox").classList.add("has-image");
}
function setFile(file) {
    if (!file) return;
    if (!/^image\/(jpeg|png|webp)$/.test(file.type)) { setStatus("Chỉ nhận ảnh JPG, PNG hoặc WEBP.", "nh-bad"); return; }
    if (file.size > 10 * 1024 * 1024) { setStatus("Ảnh lớn hơn 10MB.", "nh-bad"); return; }
    st.file = file;
    st.edited = null;
    st.edit = null;
    showPreview(file);
    $("#imgTools").hidden = false;
    $("#btnScan").disabled = false;
    setStatus("Ảnh nghiêng hoặc thừa viền thì bấm Chỉnh ảnh, rồi bấm Đọc ảnh bằng AI. Hoặc nhập tay.");
    checkDuplicate(file);
}
/** Cảnh báo ngay khi chọn ảnh đã dùng cho phiếu nhập khác (server vẫn kiểm tra lại lúc nhập) */
async function checkDuplicate(file) {
    st.dup = null;
    $("#dupWarn").textContent = "";
    if (!window.MinhAiScan) return;
    try {
        const hash = await MinhAiScan.sha256Hex(file);
        const d = await MinhAiScan.checkImage(AI_URL, hash);
        if (!d || st.file !== file) return;
        st.dup = d;
        $("#dupWarn").innerHTML = `<i class="bi bi-exclamation-triangle-fill"></i><span>${esc(MinhAiScan.duplicateText(d))} Kiểm tra kỹ để không nhập hàng 2 lần.</span>`;
    } catch (e) { /* bỏ qua */ }
}
/** Xoay / cắt: chỉ đổi ảnh gửi cho AI, ảnh lưu kèm phiếu vẫn là ảnh gốc */
async function editImage() {
    if (!st.file || st.busy || !window.MinhAiScan) return;
    try {
        const r = await MinhAiScan.editImage(st.file, st.edit);
        if (!r) return;   // bấm Hủy
        st.edited = r.file;
        st.edit = r.edit;
        showPreview(st.edited || st.file);
        setStatus(st.edited ? "Đã chỉnh ảnh. Bấm Đọc ảnh bằng AI. Ảnh gốc vẫn được lưu kèm phiếu." : "Đang dùng ảnh gốc.");
    } catch (e) {
        setStatus(e.message, "nh-bad");
    }
}
function parseModel(data) {
    let t = String(data?.message?.content ?? "").trim().replace(/^```(?:json)?\s*/i, "").replace(/```$/, "").trim();
    const a = t.indexOf("{"), b = t.lastIndexOf("}");
    if (a < 0 || b < a) throw new Error("AI không trả về JSON");
    return JSON.parse(t.slice(a, b + 1));
}
async function scan() {
    if (!st.file || st.busy) return;
    st.busy = true;
    $("#btnScan").disabled = true;
    $("#btnEditImg").disabled = true;
    $("#btnCancelScan").hidden = false;
    $("#scanBox").classList.add("scanning");
    setStatus("");
    try {
        const fd = new FormData();
        fd.append("action", "scan");
        fd.append("image", await MinhAiScan.scaledForAi(st.edited || st.file));
        st.scanJob = MinhAiScan.scan(AI_URL, fd, $("#scanProgress"));
        const data = await st.scanJob.promise;
        const inv = parseModel(data);
        fillForm(inv);
        st.ai = true;
        const unsure = markUnsureFields(inv);
        setStatus(unsure
            ? `Đã điền form. ${unsure} ô tô vàng là chỗ AI để trống hoặc đọc không chắc, kiểm tra kỹ các ô đó rồi bấm Nhập hàng.`
            : "Đã điền form. Kiểm tra từng dòng rồi bấm Nhập hàng.", "nh-ok");
    } catch (e) {
        if (e.cancelled) setStatus("Đã hủy đọc ảnh. Bạn có thể chỉnh ảnh rồi đọc lại, hoặc nhập tay.");
        else setStatus("Lỗi: " + e.message + ". Bạn có thể nhập tay.", "nh-bad");
    } finally {
        st.scanJob = null;
        st.busy = false;
        $("#scanBox").classList.remove("scanning");
        $("#btnCancelScan").hidden = true;
        $("#btnEditImg").disabled = false;
        $("#btnScan").disabled = !st.file;
    }
}
function validDate(v) { return /^\d{4}-\d{2}-\d{2}$/.test(v || "") && !isNaN(Date.parse(v)) ? v : null; }
/** Tô vàng ô AI để trống / đọc không chắc; người dùng sửa ô nào thì ô đó hết vàng. Trả số ô tô vàng. */
function markUnsureFields(inv) {
    MinhAiScan.clearUnsure();
    let count = 0;
    const mark = (el, why) => { MinhAiScan.markUnsure(el, why); count++; };
    if (!String(inv.supplierName || "").trim()) mark($("#supplierName"), "AI không đọc được tên nhà cung cấp");
    const phone = digits(inv.supplierPhone);
    if (phone && !/^0\d{9,10}$/.test(phone)) mark($("#supplierPhone"), "Số điện thoại AI đọc không đúng dạng");
    const date = validDate(inv.invoiceDate);
    const days = date ? (Date.parse(today()) - Date.parse(date)) / 86400000 : null;
    if (!date) mark($("#invoiceDate"), "AI không đọc được ngày, đang để ngày hôm nay");
    else if (days < 0) mark($("#invoiceDate"), "Ngày hóa đơn ở tương lai");
    else if (days > 60) mark($("#invoiceDate"), "Ngày hóa đơn cách đây hơn 60 ngày");
    if (!num(inv.total)) mark($("#paperTotal"), "AI không đọc được tổng tiền");
    const items = Array.isArray(inv.items) ? inv.items : [];
    lineRows().forEach((tr, i) => {
        const it = items[i] || {};
        if (!String(it.name || "").trim()) mark(f(tr, "itemName"), "AI không đọc được tên hàng");
        if (!String(it.unit || "").trim()) mark(f(tr, "unit"), "AI không đọc được đơn vị tính");
        if (!(num(it.quantity) > 0)) mark(f(tr, "quantity"), "AI không đọc được số lượng");
        if (!(num(it.unitPrice) > 0)) mark(f(tr, "unitPrice"), "AI không đọc được đơn giá");
    });
    // Tổng các dòng khác tổng trên hóa đơn: tô ô tổng để kiểm tra
    const paper = num(inv.total);
    if (paper && items.length && recalc() !== paper && !$("#paperTotal").classList.contains("ai-unsure")) {
        mark($("#paperTotal"), "Tổng các dòng khác tổng AI đọc trên hóa đơn");
    }
    return count;
}
function fillForm(inv) {
    $("#supplierName").value = inv.supplierName || "";
    $("#supplierPhone").value = digits(inv.supplierPhone);
    $("#supplierAddress").value = inv.supplierAddress || "";
    $("#sellerName").value = inv.sellerName || "";
    $("#sellerPhone").value = digits(inv.sellerPhone);
    $("#invoiceNo").value = inv.invoiceNo || "";
    if (/^\d{4}-\d{2}-\d{2}$/.test(inv.invoiceDate || "")) $("#invoiceDate").value = inv.invoiceDate;
    $("#paperTotal").value = num(inv.total) ? num(inv.total).toLocaleString("vi-VN") : "";
    matchSupplier();
    $("#lineRows").innerHTML = "";
    const items = Array.isArray(inv.items) && inv.items.length ? inv.items : [{}];
    items.forEach((it) => addLine(it));
}

/* --- gửi --- */
async function submit(e) {
    e.preventDefault();
    if (st.busy) return;
    const rows = lineRows();
    const sid = $("#supplierId").value;
    if (sid === "NEW" && !$("#supplierName").value.trim()) return bad($("#supplierName"), "Nhập tên nhà cung cấp");
    if (!$("#invoiceDate").value) return bad($("#invoiceDate"), "Chọn ngày hóa đơn");
    if (!rows.length) return toast("Chưa có dòng hàng nào", "error");
    let pending = 0;
    for (const [i, tr] of rows.entries()) {
        if (!f(tr, "itemName").value.trim()) return bad(f(tr, "itemName"), `Dòng ${i + 1}: nhập tên hàng`);
        if (num(f(tr, "quantity").value) <= 0) return bad(f(tr, "quantity"), `Dòng ${i + 1}: số lượng phải lớn hơn 0`);
        if (f(tr, "unitPrice").value.trim() === "") return bad(f(tr, "unitPrice"), `Dòng ${i + 1}: nhập giá vốn`);
        const cost = num(f(tr, "unitPrice").value), price = num(f(tr, "salePrice").value);
        if (price && price < cost) return bad(f(tr, "salePrice"), `Dòng ${i + 1}: giá bán ${money(price)} thấp hơn giá vốn ${money(cost)}`);
        const v = variantById(f(tr, "variantId").value), w = num(f(tr, "weightG").value);
        if (v && v.weightG && w && v.weightG !== w) return bad(f(tr, "weightG"), `Dòng ${i + 1}: khối lượng khác biến thể`);
        const roast = f(tr, "roastDate").value, grind = f(tr, "grindDate").value;
        if (grind && roast && grind < roast) return bad(f(tr, "grindDate"), `Dòng ${i + 1}: ngày xay trước ngày rang`);
        if (!v || !f(tr, "expiryDate").value || !roast) pending++;
    }
    const total = recalc(), paper = num($("#paperTotal").value);
    let msg = `Nhập ${rows.length} dòng, tổng ${money(total)}. Mỗi dòng tạo 1 lô và cộng tồn ngay.`;
    if (paper && paper !== total) msg += `\nTổng trên hóa đơn là ${money(paper)}, khác tổng các dòng.`;
    if (pending) msg += `\n${pending} lô thiếu biến thể, HSD hoặc ngày rang sẽ ở trạng thái chờ bổ sung, chưa bán được.`;
    if (!st.file) msg += "\nKhông có ảnh hóa đơn đính kèm.";
    if (st.dup && window.MinhAiScan) msg += "\n⚠ " + MinhAiScan.duplicateText(st.dup) + " Vẫn nhập thì bấm đồng ý.";
    if (sid !== "NEW" && paper) {
        try {
            const same = await call({ action: "similar", supplierId: sid, date: $("#invoiceDate").value, total: paper });
            if (same.length) msg += `\nCảnh báo: đã có phiếu ${same.map((x) => x.invoiceNo).join(", ")} cùng nhà cung cấp, cùng ngày, cùng tổng tiền. Có thể đang nhập trùng.`;
        } catch (err) { /* bỏ qua */ }
    }
    if (!(await ask(msg))) return;

    const fd = new FormData();
    fd.append("action", "create");
    ["supplierId", "supplierName", "supplierPhone", "supplierAddress", "sellerName", "sellerPhone",
     "invoiceNo", "invoiceDate", "paperTotal"].forEach((id) => fd.append(id, $("#" + id).value.trim()));
    fd.append("ai", st.ai ? "1" : "0");
    rows.forEach((tr) => {
        ["itemName", "unit", "variantId", "quantity", "unitPrice", "salePrice", "weightG", "expiryDate", "roastDate", "grindDate"]
            .forEach((n) => fd.append(n, f(tr, n).value.trim()));
    });
    if (st.file) fd.append("image", st.file);   // lưu ảnh gốc, không phải ảnh đã xoay / cắt
    if (st.dup) fd.append("force", "1");         // đã hỏi ở hộp xác nhận trên

    st.busy = true;
    $("#btnSubmit").disabled = true;
    try {
        let res = await fetch(API, { method: "POST", body: fd });
        let d = await res.json().catch(() => ({}));
        if (res.status === 409 && String(d.error || "").startsWith(DUP_PREFIX)) {
            // Trình duyệt chưa kiểm tra được ảnh trùng trước (trang không HTTPS...): server báo thì hỏi lại
            if (!(await ask("⚠ " + d.error + "\nVẫn nhập phiếu này?"))) return;
            fd.append("force", "1");
            res = await fetch(API, { method: "POST", body: fd });
            d = await res.json().catch(() => ({}));
        }
        if (!res.ok || d.ok === false) throw new Error(d.error || "Lỗi " + res.status);
        toast(d.message + (d.result.newSupplier ? " Đã tạo nhà cung cấp mới, bổ sung thông tin ở trang Quản lý nhà cung cấp." : ""), "success");
        st.ai = false;
        resetForm();
        await loadLookups();
        await loadInvoices();
        openInvoice(d.result.invoiceId);
    } catch (err) {
        toast(err.message, "error");
    } finally {
        st.busy = false;
        $("#btnSubmit").disabled = false;
    }
}
function bad(el, msg) { toast(msg, "error"); el.focus(); return false; }

/* ============================== LÔ CHỜ BỔ SUNG ============================== */
async function loadPending() {
    $("#pendRows").innerHTML = `<tr><td colspan="12" class="muted">Đang tải…</td></tr>`;
    try {
        st.pending = await call({ action: "pending", q: $("#pQ").value.trim(), supplierId: $("#pSupplier").value,
                                  missing: $("#pMissing").value });
        $("#cntPending").textContent = st.pending.length;
        $("#pendRows").innerHTML = st.pending.length ? st.pending.map((p) => `
            <tr>
              <td><input type="checkbox" class="chkLot" value="${p.lotId}" /></td>
              <td class="mono fw-bold">${esc(p.lotCode)}${p.weightG ? `<div class="muted small">${p.weightG}g</div>` : ""}</td>
              <td>${esc(p.itemName)}<div class="muted small">HĐ ${esc(p.invoiceNo)} · ${day(p.invoiceDate)}</div></td>
              <td>${esc(p.supplierName)}</td>
              <td class="num fw-bold">${p.quantityOnHand}${p.unit ? ` <span class="muted small">${esc(p.unit)}</span>` : ""}</td>
              <td>${p.variantName ? esc(p.variantName) : `<span class="nh-tag-wait">Thiếu</span>`}</td>
              <td>${p.expiryDate ? day(p.expiryDate) : `<span class="nh-tag-wait">Thiếu</span>`}</td>
              <td>${p.roastDate ? day(p.roastDate) : `<span class="nh-tag-wait">Thiếu</span>`}${p.grindDate ? `<div class="muted small">xay ${day(p.grindDate)}</div>` : ""}</td>
              <td class="num muted">${p.unitCost != null ? money(p.unitCost) : ""}</td>
              <td class="num">${p.salePrice != null ? `<span class="money">${money(p.salePrice)}</span>` : `<span class="nh-tag-wait">Thiếu</span>`}</td>
              <td>${qcTag(p.qcStatus)}</td>
              <td class="text-end text-nowrap">
                ${p.missingQc ? `<button class="btn btn-sm" data-pqc="${p.lotId}"><i class="bi bi-clipboard-check"></i> Kiểm hàng</button>` : ""}
                <button class="btn btn-sm" data-pedit="${p.lotId}"><i class="bi bi-pencil"></i> Bổ sung</button>
                ${p.quantityOnHand > 1 ? `<button class="btn btn-sm" data-psplit="${p.lotId}"><i class="bi bi-scissors"></i> Tách</button>` : ""}
              </td>
            </tr>`).join("") : `<tr><td colspan="12" class="muted">Không có lô nào chờ bổ sung</td></tr>`;
        $("#chkAll").checked = false;
        updateBulk();
    } catch (e) {
        $("#pendRows").innerHTML = `<tr><td colspan="12" class="nh-bad">${esc(e.message)}</td></tr>`;
    }
}
function checkedLots() { return $$(".chkLot:checked").map((c) => c.value); }
function updateBulk() {
    const n = checkedLots().length;
    $("#bulkCount").textContent = n;
    $("#bulkBar").classList.toggle("on", n > 0);
}
async function bulkSave() {
    const ids = checkedLots();
    if (!ids.length) return toast("Tick chọn lô trước", "error");
    const p = { action: "updateLots", lotIds: ids.join(","), variantId: $("#bVariant").value,
                expiryDate: $("#bExpiry").value, roastDate: $("#bRoast").value, grindDate: $("#bGrind").value,
                salePrice: digits($("#bPrice").value) };
    if (!p.variantId && !p.expiryDate && !p.roastDate && !p.grindDate && !p.salePrice) return toast("Nhập ít nhất một thông tin để gán", "error");
    if (p.salePrice) {
        const low = st.pending.filter((x) => ids.includes(String(x.lotId)) && x.unitCost != null && Number(p.salePrice) < Number(x.unitCost));
        if (low.length) return toast(`Giá bán thấp hơn giá vốn của lô ${low.map((x) => x.lotCode).join(", ")}`, "error");
    }
    try {
        const d = await call(p, true);
        toast(d.message, "success");
        showQrReady(d.readyLotIds, st.pending);
        ["#bVariant", "#bExpiry", "#bRoast", "#bGrind", "#bPrice"].forEach((s) => { $(s).value = ""; });
        await loadLookups();
        loadPending();
    } catch (e) { toast(e.message, "error"); }
}

/* --- sửa 1 lô (dùng ở tab chờ bổ sung và chi tiết phiếu) --- */
function openEdit(lot, itemName, variantId, unitCost) {
    st.editCost = unitCost != null ? Number(unitCost) : (lot.unitCost != null ? Number(lot.unitCost) : null);
    $("#eCost").value = st.editCost != null ? money(st.editCost) : "";
    st.editLots = [lot.lotId];
    st.editBack = location.hash;
    $("#eCode").textContent = lot.lotCode;
    $("#eItem").textContent = itemName + (lot.weightG ? ` · ${lot.weightG}g` : "");
    $("#eVariant").value = variantId || "";
    $("#eExpiry").value = lot.expiryDate || "";
    $("#eRoast").value = lot.roastDate || "";
    $("#eGrind").value = lot.grindDate || "";
    $("#ePrice").value = lot.salePrice != null ? Number(lot.salePrice).toLocaleString("vi-VN") : "";
    // 12/12 nguồn gốc
    st.editOrigin = { sourceId: lot.sourceId ? String(lot.sourceId) : "", harvest: lot.harvestSeason || "" };
    $("#eSource").value = st.editOrigin.sourceId;
    $("#eHarvest").value = st.editOrigin.harvest;
    ["#eSrcName", "#eSrcRegion", "#eSrcProducer", "#eSrcAlt"].forEach((s) => { $(s).value = ""; });
    $("#eNewSource").hidden = true;
    editMargin();
    location.hash = "#m-lo";
}
/** Lãi / cảnh báo giá bán thấp hơn giá vốn ở hộp Bổ sung lô */
function editMargin() {
    const price = num($("#ePrice").value), cost = st.editCost;
    const el = $("#eMargin");
    if (!price || cost == null) { el.textContent = ""; el.className = "nh-sub mt-1"; return true; }
    const ok = price >= cost;
    el.className = "nh-sub mt-1 " + (ok ? "nh-ok" : "nh-bad");
    el.textContent = ok ? `Lãi ${money(price - cost)} / đơn vị (${cost ? Math.round((price - cost) * 100 / cost) : 0}%)`
        : `Giá bán thấp hơn giá vốn ${money(cost)}`;
    return ok;
}
async function saveEdit() {
    if (!editMargin()) return toast("Giá bán không được thấp hơn giá vốn", "error");
    try {
        // 12/12 nguồn gốc: chỉ gửi khi đổi
        const src = $("#eSource").value, harvest = $("#eHarvest").value.trim();
        if (src !== st.editOrigin.sourceId || harvest !== st.editOrigin.harvest) {
            await call({ action: "origin", lotIds: st.editLots.join(","), sourceId: src === "NEW" ? "" : src,
                         sourceName: src === "NEW" ? $("#eSrcName").value.trim() : "",
                         regionId: $("#eSrcRegion").value, producerName: $("#eSrcProducer").value.trim(),
                         altitudeM: $("#eSrcAlt").value, harvestSeason: harvest }, true);
            st.editOrigin = { sourceId: src, harvest: harvest };
        }
        const nothing = !$("#eVariant").value && !$("#eExpiry").value && !$("#eRoast").value && !$("#eGrind").value
            && !digits($("#ePrice").value);
        if (nothing) { toast("Đã ghi nguồn gốc", "success"); await afterLotChange(); return; }
        const d = await call({ action: "updateLots", lotIds: st.editLots.join(","), variantId: $("#eVariant").value,
                               expiryDate: $("#eExpiry").value, roastDate: $("#eRoast").value,
                               grindDate: $("#eGrind").value,
                               salePrice: digits($("#ePrice").value) }, true);
        toast(d.message, "success");
        if (st.editBack !== "#m-phieu") showQrReady(d.readyLotIds, st.pending);
        await afterLotChange();
    } catch (e) { toast(e.message, "error"); }
}
function openSplit(lot) {
    st.splitLot = lot;
    st.editBack = location.hash;
    $("#sCode").textContent = lot.lotCode;
    $("#sStock").textContent = `Lô đang tồn ${lot.quantityOnHand}. HSD hiện tại: ${lot.expiryDate ? day(lot.expiryDate) : "chưa có"}.`;
    $("#sQty").value = "";
    $("#sQty").max = lot.quantityOnHand - 1;
    $("#sExpiry").value = "";
    $("#sRoast").value = lot.roastDate || "";
    location.hash = "#m-tach";
}
async function doSplit() {
    try {
        const d = await call({ action: "split", lotId: st.splitLot.lotId, quantity: $("#sQty").value,
                               expiryDate: $("#sExpiry").value, roastDate: $("#sRoast").value }, true);
        toast(d.message, "success");
        await afterLotChange();
    } catch (e) { toast(e.message, "error"); }
}
/* ============================== KIỂM HÀNG KHI NHẬP (12/12) ==============================
   Nguyên hạt và xay sẵn có bộ tiêu chí riêng (server trả trong lookups). Lô chưa kiểm / không đạt: không bán. */
function qcTag(status) {
    return status === "PASSED" ? `<span class="nh-tag-ok">Đạt</span>`
        : status === "FAILED" ? `<span class="nh-tag-bad">Không đạt</span>`
        : `<span class="nh-tag-wait">Chưa kiểm</span>`;
}
async function openQc(lot) {
    const v = lot.variantId ? variantById(lot.variantId) : null;
    if (!lot.variantId) { toast("Lô chưa gán biến thể: bổ sung biến thể trước để biết kiểm theo nguyên hạt hay xay sẵn", "error"); return; }
    const whole = lot.wholeBean != null ? lot.wholeBean : !(v && v.wholeBean === false);
    st.qcLot = { ...lot, whole: whole };
    st.editBack = location.hash;
    $("#qCode").textContent = lot.lotCode;
    $("#qInfo").innerHTML = `${esc(lot.variantName || (v && v.name) || lot.itemName || "")}
        · <b>${whole ? "Nguyên hạt" : "Xay sẵn"}</b>
        · rang ${lot.roastDate ? day(lot.roastDate) : "<i>chưa có</i>"}${lot.grindDate ? ` · xay ${day(lot.grindDate)}` : ""}`;
    let group = "";
    $("#qcRows").innerHTML = (whole ? st.qcWhole : st.qcGround).map((c) => {
        const head = c.group !== group ? `<tr class="nh-qc-group"><td colspan="2">${esc(c.group)}</td></tr>` : "";
        group = c.group;
        return head + `<tr>
            <td><div class="fw-bold">${esc(c.label)}</div><div class="muted small">${esc(c.how)}</div>
                <input type="text" class="nh-qc-note" name="note_${c.key}" maxlength="200" placeholder="Không đạt: ghi điểm khác lạ" hidden /></td>
            <td class="text-nowrap">
              <label class="nh-qc-pick"><input type="radio" name="ok_${c.key}" value="1" /> Đạt</label>
              <label class="nh-qc-pick"><input type="radio" name="ok_${c.key}" value="0" /> Không đạt</label>
            </td></tr>`;
    }).join("");
    $("#qDefectBox").hidden = !whole;
    $("#qDefect").value = "";
    $("#qDefectHint").textContent = st.qcMaxDefect != null ? "Đạt khi không quá " + st.qcMaxDefect + "%" : "";
    $("#qNote").value = "";
    $("#qHistory").innerHTML = "";
    qcState();
    location.hash = "#m-kiem";
    try {
        const h = await call({ action: "qcHistory", lotId: lot.lotId });
        $("#qHistory").innerHTML = h.length ? `<div class="fw-bold mb-1">Các lần kiểm trước</div>` + h.map((x) => `
            <div class="nh-qc-hist">${qcTag(x.result)} ${day(x.checkedAt)} · ${esc(x.checkedByName || "")}
              ${x.lotId !== lot.lotId ? ` · <span class="muted">lô gốc ${esc(x.lotCode)}</span>` : ""}
              ${x.defectPct != null ? ` · hạt lỗi ${x.defectPct}%` : ""}${x.note ? `<div class="muted small">${esc(x.note)}</div>` : ""}</div>`).join("") : "";
    } catch (e) { /* lịch sử không bắt buộc */ }
}
/** Kết quả dự kiến khi đang đánh giá: hiện ô ghi chú mục không đạt */
function qcState() {
    let total = 0, done = 0, failed = 0;
    $$("#qcRows tr").forEach((tr) => {
        const pick = tr.querySelector("input[type=radio]:checked");
        const note = tr.querySelector(".nh-qc-note");
        if (!note) return;
        total++;
        if (pick) done++;
        if (pick && pick.value === "0") failed++;
        note.hidden = !(pick && pick.value === "0");
    });
    const d = $("#qDefect").value.trim();
    const overDefect = st.qcLot && st.qcLot.whole && d !== "" && st.qcMaxDefect != null && Number(d) > Number(st.qcMaxDefect);
    const fail = failed > 0 || overDefect;
    $("#qResult").innerHTML = done < total ? `<span class="nh-tag-wait">Còn ${total - done}/${total} mục</span>`
        : fail ? `<span class="nh-tag-bad">Không đạt</span> Lô giữ ở Chờ bổ sung, không bán. Ghi kết luận, cách xử lý.`
        : `<span class="nh-tag-ok">Đạt</span> Lô được bán khi đủ thông tin khác.`;
}
async function saveQc() {
    const p = { action: "qc", lotId: st.qcLot.lotId, defectPct: $("#qDefect").value.trim(), note: $("#qNote").value.trim() };
    $$("#qcRows input[type=radio]:checked").forEach((r) => { p[r.name] = r.value; });
    $$("#qcRows .nh-qc-note").forEach((n) => { if (!n.hidden && n.value.trim()) p[n.name] = n.value.trim(); });
    try {
        const d = await call(p, true);
        toast(d.message, d.check && d.check.result === "PASSED" ? "success" : "warn");
        const ready = d.check ? d.check.readyLotIds : [];
        await afterLotChange();
        if (ready && ready.length) showQrReady(ready, [st.qcLot]);
    } catch (e) { toast(e.message, "error"); }
}

/** [Minh 10/12] Tab Chờ bổ sung: lô vừa đủ điều kiện bán -> thanh "đã có QR" + nút In tem (bấm tay nên không bị chặn popup) */
function showQrReady(ids, lots) {
    const box = $("#qrReady");
    if (!box) return;
    if (!ids || !ids.length) { box.hidden = true; return; }
    const codes = ids.map((id) => (lots || []).find((x) => String(x.lotId) === String(id))?.lotCode).filter(Boolean);
    box.innerHTML = `<i class="bi bi-qr-code"></i>
        <span><b>${ids.length}</b> lô vừa đủ điều kiện bán, đã có QR${codes.length ? `: <span class="mono">${esc(codes.join(", "))}</span>` : ""}.
        Lô này đã sang mục Sản phẩm để quầy bán.</span>
        <a class="btn btn-sm btn-primary" href="${qrPrintUrl(ids)}" target="_blank" rel="noopener"><i class="bi bi-printer"></i> In tem</a>
        <button type="button" class="btn btn-sm" aria-label="Đóng" onclick="this.parentElement.hidden = true">×</button>`;
    box.hidden = false;
}
async function afterLotChange() {
    await loadLookups();
    const openId = st.detailId;
    if (st.editBack === "#m-phieu" && openId) { await openInvoice(openId); }
    else { closeModal(); }
    if (st.tab === "cho") loadPending();
    loadInvoices();
}

/* ============================== GẮN SỰ KIỆN ============================== */
function bind() {
    window.addEventListener("hashchange", route);
    // Sửa / thêm NCC ở tab Quản lý nhà cung cấp rồi quay lại: tải lại danh sách NCC
    window.addEventListener("focus", () => { if (!st.busy) loadLookups().catch(() => {}); });
    $$("#tabs button").forEach((b) => b.addEventListener("click", () => { location.hash = "#" + b.dataset.tab; }));
    $$("[data-close]").forEach((a) => a.addEventListener("click", (e) => { e.preventDefault(); location.hash = st.editBack || "#" + st.tab; }));

    $("#btnFilter").addEventListener("click", loadInvoices);
    $("#fQ").addEventListener("keydown", (e) => { if (e.key === "Enter") loadInvoices(); });
    $("#btnClear").addEventListener("click", () => { ["#fQ", "#fSupplier", "#fFrom", "#fTo"].forEach((s) => { $(s).value = ""; }); loadInvoices(); });
    $("#invRows").addEventListener("click", (e) => {
        const tr = e.target.closest("tr[data-id]");
        if (tr) { st.detailId = tr.dataset.id; openInvoice(tr.dataset.id); }
    });
    $("#dLines").addEventListener("click", (e) => {
        const ed = e.target.closest("[data-edit]"), sp = e.target.closest("[data-split]");
        if (ed) { const line = JSON.parse(ed.dataset.line); openEdit(JSON.parse(ed.dataset.lot), line.itemName, line.variantId, line.unitCost); }
        if (sp) openSplit(JSON.parse(sp.dataset.split));
        const qc = e.target.closest("[data-qc]");
        if (qc) openQc(JSON.parse(qc.dataset.qc));
    });

    // form nhập
    $("#fileImage").addEventListener("change", (e) => setFile(e.target.files[0]));
    $("#scanBox").addEventListener("dragover", (e) => e.preventDefault());
    $("#scanBox").addEventListener("drop", (e) => { e.preventDefault(); setFile(e.dataTransfer.files[0]); });
    $("#btnScan").addEventListener("click", scan);
    $("#btnEditImg").addEventListener("click", editImage);
    $("#btnCancelScan").addEventListener("click", () => st.scanJob?.abort());
    $("#btnAddLine").addEventListener("click", () => f(addLine(), "itemName").focus());
    $("#btnReset").addEventListener("click", async () => { if (await ask("Xóa hết thông tin đang nhập?")) { st.ai = false; resetForm(); } });
    $("#formNhap").addEventListener("submit", submit);
    $("#supplierPhone").addEventListener("change", matchSupplier);
    $("#supplierName").addEventListener("change", matchSupplier);
    $("#supplierId").addEventListener("change", onSupplierPicked);
    $("#paperTotal").addEventListener("input", recalc);
    $("#lineRows").addEventListener("input", (e) => {
        const tr = e.target.closest("tr.nh-line") || e.target.closest("tr.nh-line-sub")?.previousElementSibling;
        if (!tr) return;
        if (e.target.name === "itemName") onNameChange(tr);
        if (e.target.name === "weightG") { e.target.dataset.manual = e.target.value ? "1" : ""; lotState(tr); }
        if (["expiryDate", "roastDate", "salePrice", "unitPrice"].includes(e.target.name)) lotState(tr);
        recalc();
    });
    $("#lineRows").addEventListener("change", (e) => {
        const tr = e.target.closest("tr.nh-line-sub")?.previousElementSibling;
        if (tr && e.target.name === "variantId") {
            e.target.dataset.auto = "";
            const v = variantById(e.target.value), wi = f(tr, "weightG");
            if (v && v.weightG && !wi.value) wi.value = v.weightG;
            lotState(tr);
        }
    });
    $("#lineRows").addEventListener("focusout", (e) => {
        if (["unitPrice", "salePrice"].includes(e.target.name) && e.target.value.trim()) {
            e.target.value = num(e.target.value).toLocaleString("vi-VN");
        }
    });
    $("#paperTotal").addEventListener("blur", (e) => { if (e.target.value.trim()) e.target.value = num(e.target.value).toLocaleString("vi-VN"); });
    $("#lineRows").addEventListener("click", (e) => {
        const del = e.target.closest(".btnDel");
        if (!del) return;
        const tr = del.closest("tr");
        subOf(tr).remove();
        tr.remove();
        if (!lineRows().length) addLine();
        renumber();
        recalc();
    });

    // chờ bổ sung
    $("#btnPFilter").addEventListener("click", loadPending);
    $("#pQ").addEventListener("keydown", (e) => { if (e.key === "Enter") loadPending(); });
    $("#chkAll").addEventListener("change", (e) => { $$(".chkLot").forEach((c) => { c.checked = e.target.checked; }); updateBulk(); });
    $("#pendRows").addEventListener("change", (e) => { if (e.target.classList.contains("chkLot")) updateBulk(); });
    $("#pendRows").addEventListener("click", (e) => {
        const qc = e.target.closest("[data-pqc]");
        if (qc) {
            const q = st.pending.find((x) => String(x.lotId) === qc.dataset.pqc);
            st.detailId = null;
            if (q) openQc(q);
            return;
        }
        const ed = e.target.closest("[data-pedit]"), sp = e.target.closest("[data-psplit]");
        const p = (ed || sp) && st.pending.find((x) => String(x.lotId) === (ed || sp).dataset[ed ? "pedit" : "psplit"]);
        if (!p) return;
        st.detailId = null;
        if (ed) openEdit(p, p.itemName, p.variantId, p.unitCost);
        else openSplit(p);
    });
    $("#btnBulk").addEventListener("click", bulkSave);
    $("#btnSaveLot").addEventListener("click", saveEdit);
    $("#eSource").addEventListener("change", (e) => { $("#eNewSource").hidden = e.target.value !== "NEW"; });
    $("#ePrice").addEventListener("input", editMargin);
    $("#ePrice").addEventListener("blur", (e) => { if (e.target.value.trim()) e.target.value = num(e.target.value).toLocaleString("vi-VN"); });
    $("#bPrice").addEventListener("blur", (e) => { if (e.target.value.trim()) e.target.value = num(e.target.value).toLocaleString("vi-VN"); });
    // Ô chọn biến thể có lọc (gán hàng loạt + bổ sung 1 lô)
    pickVariant($("#bVariant"));
    pickVariant($("#eVariant"), () => $("#eItem").textContent);
    // Nút phóng to ảnh (góc trên bên phải): ảnh đang chọn ở form nhập và ảnh trong chi tiết phiếu
    if (window.MinhAiScan && MinhAiScan.addZoomButton) {
        MinhAiScan.addZoomButton($("#dropWrap"), () => st.edited || st.file, "Ảnh hóa đơn đang nhập");
        MinhAiScan.addZoomButton($("#dImgLink"), () => $("#dImg").dataset.src, "Ảnh hóa đơn của phiếu");
    }
    $("#btnSplit").addEventListener("click", doSplit);
    $("#btnQc").addEventListener("click", saveQc);
    $("#qcRows").addEventListener("change", (e) => { if (e.target.name && e.target.name.startsWith("ok_")) qcState(); });
    $("#qDefect").addEventListener("input", qcState);

}

(async function init() {
    bind();
    if (window.MinhAiScan) MinhAiScan.warmup(AI_URL);   // nạp sẵn model AI để lần quét đầu không chậm / lỗi kết nối
    $("#invoiceDate").value = today();
    try { await loadLookups(); } catch (e) { toast(e.message, "error"); }
    addLine();
    route();
    loadInvoices();
})();

/* Ảnh hóa đơn trong chi tiết phiếu: bấm ảnh hoặc nút góc phải để phóng to; ảnh không tải được thì báo rõ
   (thường do phiếu nhập trên máy chưa đặt CLOUDINARY_URL nên ảnh nằm trên ổ máy đó) - minhpvth08530 10/12 */
function showDetailImage(url) {
    const box = $("#dImgLink"), img = $("#dImg"), miss = $("#dImgMissing");
    box.hidden = !url;
    miss.hidden = true;
    img.hidden = false;
    img.dataset.src = url || "";
    const zoom = box.querySelector(".mai-zoom-btn");
    if (zoom) zoom.hidden = false;
    if (!url) { img.removeAttribute("src"); return; }
    img.onerror = () => {
        img.hidden = true;
        if (zoom) zoom.hidden = true;
        miss.hidden = false;
        miss.querySelector("span").textContent = /^https?:\/\/res\.cloudinary\.com\//.test(url)
            ? "Không tải được ảnh từ Cloudinary (ảnh có thể đã bị xóa)."
            : "Không tìm thấy ảnh. Phiếu này lưu ảnh trên ổ của máy chủ (lúc đó chưa đặt CLOUDINARY_URL) nên ảnh đã mất khi chạy lại / deploy.";
    };
    img.onclick = () => { if (window.MinhAiScan && MinhAiScan.viewImage) MinhAiScan.viewImage(url, "Ảnh hóa đơn của phiếu"); else window.open(url, "_blank", "noopener"); };
    img.src = url;
}
