/* =====================================================================
   TRANG NHẬP HÀNG THEO HÓA ĐƠN - longdtta00178 (10/12/2026)
   API: ../../api/nhap-hang (PurchaseController)
   Đọc ảnh AI: ../../minhpvth08530/ai-stock-in (action=scan, phần Minh)
   Tab theo hash: #phieu, #nhap, #cho, #anh-xa. Modal: #m-phieu, #m-lo, #m-tach
   ===================================================================== */
const API = "../../api/nhap-hang";
const AI_URL = "../../minhpvth08530/ai-stock-in";
const TABS = ["phieu", "nhap", "cho", "anh-xa"];
const METHOD = { AI: "Quét ảnh AI", MANUAL: "Nhập tay", QR: "Quét QR", LOOKUP: "Tra cứu", OPENING: "Tồn đầu kỳ" };

const st = { suppliers: [], variants: [], mappings: [], file: null, busy: false, tab: "phieu",
             pending: [], editLots: [], splitLot: null };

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
function variantLabel(v) { return v.name + (v.weightG ? ` · ${v.weightG}g` : "") + ` · ${v.code}`; }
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
    if (st.tab === "anh-xa") loadMappings();
}
function closeModal() { location.hash = "#" + st.tab; }

/* ============================== DANH MỤC ============================== */
async function loadLookups() {
    const d = await call({ action: "lookups" });
    st.suppliers = d.suppliers || [];
    st.variants = d.variants || [];
    st.mappings = d.mappings || [];
    $("#cntPending").textContent = d.pendingLots || 0;
    const sup = st.suppliers.map((s) => `<option value="${s.id}">${esc(s.name)}${s.phone ? " · " + esc(s.phone) : ""}</option>`).join("");
    ["#fSupplier", "#pSupplier", "#mSupplier"].forEach((id) => {
        const keep = $(id).value;
        $(id).innerHTML = `<option value="">Tất cả</option>` + sup;
        $(id).value = keep;
    });
    const keep = $("#supplierId").value;
    $("#supplierId").innerHTML = `<option value="NEW">Nhà cung cấp mới, tạo khi nhập</option>` + sup;
    $("#supplierId").value = st.suppliers.some((s) => String(s.id) === keep) ? keep : "NEW";
    const opts = `<option value="">Chưa chọn, bổ sung sau</option>`
        + st.variants.map((v) => `<option value="${v.id}">${esc(variantLabel(v))}</option>`).join("");
    $$("select[name=variantId]").forEach((sel) => { const k = sel.value; sel.innerHTML = opts; sel.value = k; });
    $("#bVariant").innerHTML = `<option value="">Giữ nguyên</option>` + st.variants.map((v) => `<option value="${v.id}">${esc(variantLabel(v))}</option>`).join("");
    $("#eVariant").innerHTML = `<option value="">Chưa chọn</option>` + st.variants.map((v) => `<option value="${v.id}">${esc(variantLabel(v))}</option>`).join("");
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
        $("#dInfo").innerHTML = kv("Nhà cung cấp", esc(p.supplierName))
            + kv("SĐT nhà cung cấp", esc(p.supplierPhone)) + kv("Địa chỉ", esc(p.supplierAddress))
            + kv("Nhân viên bán", esc([p.sellerName, p.sellerPhone].filter(Boolean).join(" · ")))
            + kv("Ngày hóa đơn", day(p.invoiceDate))
            + kv("Tổng các dòng", `<span class="money">${money(sum)}</span>`)
            + (p.paperTotal != null ? kv("Tổng trên hóa đơn", `<span class="money ${Number(p.paperTotal) !== sum ? "nh-bad" : ""}">${money(p.paperTotal)}</span>`) : "")
            + kv("Cách nhập", esc(METHOD[p.inputMethod] || p.inputMethod))
            + kv("Người nhập", esc(p.createdByName)) + kv("Ghi chú", esc(p.note));
        $("#dImgLink").hidden = !p.invoiceImageUrl;
        if (p.invoiceImageUrl) { $("#dImg").src = p.invoiceImageUrl; $("#dImgLink").href = p.invoiceImageUrl; }
        $("#dLines").innerHTML = p.lines.map((l) => `
            <tr>
              <td>${l.lineNo}</td><td><b>${esc(l.itemName)}</b></td><td>${esc(l.unit || "")}</td>
              <td class="num">${l.quantity}</td><td class="num money">${money(l.unitPrice)}</td>
              <td class="num money">${Number(l.discountAmount) ? money(l.discountAmount) : ""}</td>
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
    if (lo.salePrice == null) m.push("giá bán");
    return m;
}

function lotRow(lo, line) {
    const miss = lotMissing(lo, line.variantId);
    return `<tr class="nh-lotrow">
        <td></td>
        <td colspan="5"><i class="bi bi-arrow-return-right"></i> <span class="mono fw-bold">${esc(lo.lotCode)}</span>
          ${lo.weightG ? ` · ${lo.weightG}g` : ""} · tồn <b>${lo.quantityOnHand}</b>
          · HSD ${lo.expiryDate ? day(lo.expiryDate) : "<i>chưa có</i>"}
          ${lo.salePrice != null ? ` · giá bán <span class="money">${money(lo.salePrice)}</span>` : ""}
          ${lo.splitFromLotId ? ` · <span class="muted">tách từ lô khác</span>` : ""}</td>
        <td colspan="2" class="text-end">
          ${miss.length ? `<span class="nh-tag-wait">Thiếu ${miss.join(", ")}</span>` : `<span class="nh-tag-ok">Bán được</span>`}
          <button class="btn btn-sm" data-edit="${lo.lotId}" data-line='${esc(JSON.stringify({ itemName: line.itemName, variantId: line.variantId }))}'
                  data-lot='${esc(JSON.stringify(lo))}'><i class="bi bi-pencil"></i> Bổ sung</button>
          ${lo.quantityOnHand > 1 ? `<button class="btn btn-sm" data-split='${esc(JSON.stringify(lo))}'><i class="bi bi-scissors"></i> Tách</button>` : ""}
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
    sel.innerHTML = `<option value="">Chưa chọn, bổ sung sau</option>`
        + st.variants.map((v) => `<option value="${v.id}">${esc(variantLabel(v))}</option>`).join("");
    f(tr, "itemName").value = it.name || "";
    f(tr, "unit").value = it.unit || "";
    f(tr, "quantity").value = it.quantity || "";
    f(tr, "unitPrice").value = num(it.unitPrice) ? num(it.unitPrice).toLocaleString("vi-VN") : "";
    f(tr, "discount").value = num(it.discount) ? num(it.discount).toLocaleString("vi-VN") : "";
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
    const w = num(f(tr, "weightG").value) || null;
    const box = sub.querySelector(".nh-lot-state");
    if (v && v.weightG && w && v.weightG !== w) {
        box.innerHTML = `<span class="nh-bad"><i class="bi bi-exclamation-triangle"></i> Khối lượng ${w}g khác biến thể ${v.weightG}g</span>`;
        return;
    }
    const miss = [];
    if (!v) miss.push("biến thể");
    if (!f(tr, "expiryDate").value) miss.push("HSD");
    box.innerHTML = (f(tr, "variantId").dataset.auto === "1" ? `<span class="nh-tag-map">Tự khớp lần nhập trước</span> ` : "")
        + (miss.length ? `<span class="nh-tag-wait">Chờ bổ sung ${miss.join(", ")}</span>` : `<span class="nh-tag-ok">Đủ biến thể và HSD</span>`);
}

function recalc() {
    let qty = 0, total = 0;
    lineRows().forEach((tr) => {
        const q = num(f(tr, "quantity").value), p = num(f(tr, "unitPrice").value), d = num(f(tr, "discount").value);
        const t = q * p - d;
        tr.querySelector(".lineTotal").textContent = money(t);
        tr.querySelector(".lineTotal").classList.toggle("nh-bad", t < 0);
        qty += q;
        total += t;
    });
    $("#sumQty").textContent = qty;
    $("#sumTotal").textContent = money(total);
    const paper = num($("#paperTotal").value);
    $("#totalWarn").innerHTML = paper && paper !== total
        ? `<i class="bi bi-exclamation-triangle"></i> Tổng các dòng ${money(total)} khác tổng trên hóa đơn ${money(paper)}. Kiểm tra lại số lượng, đơn giá, chiết khấu.`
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
        ? `<span class="nh-tag-ok"><i class="bi bi-check2"></i> Đã có: ${esc(s.name)}</span> ${esc([s.phone, s.address].filter(Boolean).join(" · "))}`
        : `<span class="nh-tag-wait"><i class="bi bi-plus"></i> Sẽ tạo nhà cung cấp mới</span> từ tên, SĐT, địa chỉ ở trên`;
}

function onSupplierPicked() {
    const s = st.suppliers.find((x) => String(x.id) === $("#supplierId").value);
    if (s) {
        if (!$("#supplierName").value.trim()) $("#supplierName").value = s.name;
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
    $("#preview").removeAttribute("src");
    $("#preview").style.display = "none";
    $("#dropText").style.display = "";
    $("#btnScan").disabled = true;
    setStatus("Có ảnh thì bấm đọc để điền sẵn form, hoặc nhập tay.");
    addLine();
    updateSupplierHint();
    recalc();
}

/* --- ảnh + AI --- */
function setStatus(t, cls) { const el = $("#scanStatus"); el.textContent = t; el.className = "nh-status " + (cls || ""); }
function setFile(file) {
    if (!file) return;
    if (!/^image\/(jpeg|png|webp)$/.test(file.type)) { setStatus("Chỉ nhận ảnh JPG, PNG hoặc WEBP.", "nh-bad"); return; }
    if (file.size > 10 * 1024 * 1024) { setStatus("Ảnh lớn hơn 10MB.", "nh-bad"); return; }
    st.file = file;
    $("#preview").src = URL.createObjectURL(file);
    $("#preview").style.display = "block";
    $("#dropText").style.display = "none";
    $("#btnScan").disabled = false;
    setStatus("Bấm Đọc ảnh bằng AI để điền form, hoặc nhập tay.");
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
    const t0 = Date.now();
    const timer = setInterval(() => setStatus(`Đang đọc ảnh… ${Math.round((Date.now() - t0) / 1000)} giây`), 500);
    try {
        const fd = new FormData();
        fd.append("action", "scan");
        fd.append("image", st.file);
        const res = await fetch(AI_URL, { method: "POST", body: fd });
        const data = await res.json().catch(() => ({}));
        if (!res.ok) throw new Error(data.error || "Không đọc được ảnh");
        fillForm(parseModel(data));
        st.ai = true;
        setStatus("Đã điền form. Kiểm tra từng dòng rồi bấm Nhập hàng.", "nh-ok");
    } catch (e) {
        setStatus("Lỗi: " + e.message + ". Bạn có thể nhập tay.", "nh-bad");
    } finally {
        clearInterval(timer);
        st.busy = false;
        $("#btnScan").disabled = !st.file;
    }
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
        if (f(tr, "unitPrice").value.trim() === "") return bad(f(tr, "unitPrice"), `Dòng ${i + 1}: nhập đơn giá`);
        const v = variantById(f(tr, "variantId").value), w = num(f(tr, "weightG").value);
        if (v && v.weightG && w && v.weightG !== w) return bad(f(tr, "weightG"), `Dòng ${i + 1}: khối lượng khác biến thể`);
        if (!v || !f(tr, "expiryDate").value) pending++;
    }
    const total = recalc(), paper = num($("#paperTotal").value);
    let msg = `Nhập ${rows.length} dòng, tổng ${money(total)}. Mỗi dòng tạo 1 lô và cộng tồn ngay.`;
    if (paper && paper !== total) msg += `\nTổng trên hóa đơn là ${money(paper)}, khác tổng các dòng.`;
    if (pending) msg += `\n${pending} lô thiếu biến thể hoặc HSD sẽ ở trạng thái chờ bổ sung, chưa bán được.`;
    if (!st.file) msg += "\nKhông có ảnh hóa đơn đính kèm.";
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
     "invoiceNo", "invoiceDate", "paperTotal", "note"].forEach((id) => fd.append(id, $("#" + id).value.trim()));
    fd.append("ai", st.ai ? "1" : "0");
    rows.forEach((tr) => {
        ["itemName", "unit", "variantId", "quantity", "unitPrice", "discount", "weightG", "expiryDate", "roastDate"]
            .forEach((n) => fd.append(n, f(tr, n).value.trim()));
    });
    if (st.file) fd.append("image", st.file);

    st.busy = true;
    $("#btnSubmit").disabled = true;
    try {
        const res = await fetch(API, { method: "POST", body: fd });
        const d = await res.json().catch(() => ({}));
        if (!res.ok || d.ok === false) throw new Error(d.error || "Lỗi " + res.status);
        toast(d.message, "success");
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
    $("#pendRows").innerHTML = `<tr><td colspan="9" class="muted">Đang tải…</td></tr>`;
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
              <td class="num">${p.salePrice != null ? `<span class="money">${money(p.salePrice)}</span>` : `<span class="nh-tag-wait">Thiếu</span>`}</td>
              <td class="text-end text-nowrap">
                <button class="btn btn-sm" data-pedit="${p.lotId}"><i class="bi bi-pencil"></i> Bổ sung</button>
                ${p.quantityOnHand > 1 ? `<button class="btn btn-sm" data-psplit="${p.lotId}"><i class="bi bi-scissors"></i> Tách</button>` : ""}
              </td>
            </tr>`).join("") : `<tr><td colspan="9" class="muted">Không có lô nào chờ bổ sung</td></tr>`;
        $("#chkAll").checked = false;
        updateBulk();
    } catch (e) {
        $("#pendRows").innerHTML = `<tr><td colspan="9" class="nh-bad">${esc(e.message)}</td></tr>`;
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
                expiryDate: $("#bExpiry").value, roastDate: $("#bRoast").value, salePrice: digits($("#bPrice").value) };
    if (!p.variantId && !p.expiryDate && !p.roastDate && !p.salePrice) return toast("Nhập ít nhất một thông tin để gán", "error");
    try {
        const d = await call(p, true);
        toast(d.message, "success");
        ["#bVariant", "#bExpiry", "#bRoast", "#bPrice"].forEach((s) => { $(s).value = ""; });
        await loadLookups();
        loadPending();
    } catch (e) { toast(e.message, "error"); }
}

/* --- sửa 1 lô (dùng ở tab chờ bổ sung và chi tiết phiếu) --- */
function openEdit(lot, itemName, variantId) {
    st.editLots = [lot.lotId];
    st.editBack = location.hash;
    $("#eCode").textContent = lot.lotCode;
    $("#eItem").textContent = itemName + (lot.weightG ? ` · ${lot.weightG}g` : "");
    $("#eVariant").value = variantId || "";
    $("#eExpiry").value = lot.expiryDate || "";
    $("#eRoast").value = lot.roastDate || "";
    $("#ePrice").value = lot.salePrice != null ? Number(lot.salePrice).toLocaleString("vi-VN") : "";
    location.hash = "#m-lo";
}
async function saveEdit() {
    try {
        const d = await call({ action: "updateLots", lotIds: st.editLots.join(","), variantId: $("#eVariant").value,
                               expiryDate: $("#eExpiry").value, roastDate: $("#eRoast").value,
                               salePrice: digits($("#ePrice").value) }, true);
        toast(d.message, "success");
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
async function afterLotChange() {
    await loadLookups();
    const openId = st.detailId;
    if (st.editBack === "#m-phieu" && openId) { await openInvoice(openId); }
    else { closeModal(); }
    if (st.tab === "cho") loadPending();
    loadInvoices();
}

/* ============================== ÁNH XẠ ============================== */
async function loadMappings() {
    try {
        const list = await call({ action: "mappings", supplierId: $("#mSupplier").value });
        $("#mapRows").innerHTML = list.length ? list.map((m) => `
            <tr><td>${esc(m.supplierName)}</td><td>${esc(m.itemKey)}</td>
                <td>${esc(m.variantName)}${m.weightG ? ` ${m.weightG}g` : ""} <span class="muted small mono">${esc(m.variantCode)}</span></td>
                <td class="text-end"><button class="btn btn-sm" data-delmap="${m.id}"><i class="bi bi-trash"></i> Xóa</button></td></tr>`).join("")
            : `<tr><td colspan="4" class="muted">Chưa có ánh xạ nào</td></tr>`;
    } catch (e) {
        $("#mapRows").innerHTML = `<tr><td colspan="4" class="nh-bad">${esc(e.message)}</td></tr>`;
    }
}

/* ============================== GẮN SỰ KIỆN ============================== */
function bind() {
    window.addEventListener("hashchange", route);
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
        if (ed) { const line = JSON.parse(ed.dataset.line); openEdit(JSON.parse(ed.dataset.lot), line.itemName, line.variantId); }
        if (sp) openSplit(JSON.parse(sp.dataset.split));
    });

    // form nhập
    $("#fileImage").addEventListener("change", (e) => setFile(e.target.files[0]));
    $("#scanBox").addEventListener("dragover", (e) => e.preventDefault());
    $("#scanBox").addEventListener("drop", (e) => { e.preventDefault(); setFile(e.dataTransfer.files[0]); });
    $("#btnScan").addEventListener("click", scan);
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
        if (e.target.name === "expiryDate") lotState(tr);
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
        if (["unitPrice", "discount"].includes(e.target.name) && e.target.value.trim()) {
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
        const ed = e.target.closest("[data-pedit]"), sp = e.target.closest("[data-psplit]");
        const p = (ed || sp) && st.pending.find((x) => String(x.lotId) === (ed || sp).dataset[ed ? "pedit" : "psplit"]);
        if (!p) return;
        st.detailId = null;
        if (ed) openEdit(p, p.itemName, p.variantId);
        else openSplit(p);
    });
    $("#btnBulk").addEventListener("click", bulkSave);
    $("#btnSaveLot").addEventListener("click", saveEdit);
    $("#btnSplit").addEventListener("click", doSplit);

    // ánh xạ
    $("#mSupplier").addEventListener("change", loadMappings);
    $("#mapRows").addEventListener("click", async (e) => {
        const b = e.target.closest("[data-delmap]");
        if (!b || !(await ask("Xóa ánh xạ này? Lần sau form sẽ không tự chọn biến thể cho tên hàng này."))) return;
        try { await call({ action: "deleteMapping", id: b.dataset.delmap }, true); await loadLookups(); loadMappings(); }
        catch (err) { toast(err.message, "error"); }
    });
}

(async function init() {
    bind();
    $("#invoiceDate").value = today();
    try { await loadLookups(); } catch (e) { toast(e.message, "error"); }
    addLine();
    route();
    loadInvoices();
})();
