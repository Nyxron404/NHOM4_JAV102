/* =====================================================================
   TRANG BÁN HÀNG (longdtta00178) — Bước 1: tải biến thể + lô bán được từ DB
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
    inStock: false,
    brewMethodId: "",  // 12/12 dụng cụ pha của khách: xay sẵn hợp cỡ lên đầu, cảnh báo bán lệch cỡ
    near: false,       // lọc nhanh "Cận hạn": chỉ biến thể có lô cận hạn (lọc ở trình duyệt)
    taste: [],         // 14/12 khẩu vị khách thích (khóa TASTE_PREFS), lọc ở trình duyệt, phải đạt hết
    noteGroup: ""      // 14/12 nhóm nốt hương (Ngọt, Hoa...), "" = tất cả
};

/* 14/12 Khẩu vị khách hay nói tại quầy -> điều kiện trên 6 chỉ số vị (thang 1–10, điểm nhập hoặc ước tính).
   off = lựa chọn ngược lại, chọn cái này thì bỏ cái kia. */
const TASTE_PREFS = [
    { key: "STRONG", label: "Đắng đậm", off: "MILD", hint: "Đắng từ 7, thân từ 7",
      test: t => t.bitterness >= 7 && t.body >= 7 },
    { key: "MILD", label: "Ít đắng", off: "STRONG", hint: "Đắng tới 6", test: t => t.bitterness <= 6 },
    { key: "BRIGHT", label: "Chua thanh", off: "LOWACID", hint: "Chua từ 7", test: t => t.acidity >= 7 },
    { key: "LOWACID", label: "Ít chua", off: "BRIGHT", hint: "Chua tới 5", test: t => t.acidity <= 5 },
    { key: "SWEET", label: "Ngọt hậu", hint: "Ngọt từ 7", test: t => t.sweetness >= 7 },
    { key: "AROMA", label: "Thơm nhiều", hint: "Hương thơm từ 8", test: t => t.aroma >= 8 }
];
const TASTE_AXES = [
    ["aroma", "Hương thơm"], ["acidity", "Độ chua"], ["sweetness", "Độ ngọt"],
    ["bitterness", "Độ đắng"], ["body", "Thân, độ đậm"], ["aftertaste", "Hậu vị"]
];

function tasteMatch(v) {
    const t = v.taste;
    if (filter.taste.length && !t) return false;
    if (!filter.taste.every(k => {
        const pref = TASTE_PREFS.find(x => x.key === k);
        return !pref || pref.test(t);
    })) return false;
    if (filter.noteGroup) {
        const groups = String((t && t.noteGroups) || "").split(",");
        if (!groups.includes(filter.noteGroup)) return false;
    }
    return true;
}
let lastCards = [];
let grindSizes = [], brewGrinds = [];   // 12/12 xay tại quầy
let brewMethods = [];  // 12/12 [{id, name, detail: "1:8 · 92–96°C · 4–5 phút · Xay vừa"}]    // kết quả tải gần nhất, để lọc "Cận hạn" / vẽ lại số túi đã thêm không phải gọi API

/* ---------- Tiện ích ---------- */
function money(value) {
    return Number(value).toLocaleString("vi-VN") + "đ";
}

function weightText(gram) {
    if (gram == null) return "";
    return gram >= 1000 ? (gram / 1000) + "kg" : gram + "g";
}

/** Tên hàng = tên biến thể + khối lượng của lô (07/12: khối lượng nằm ở lô, không còn ở biến thể) */
function itemName(name, gram) {
    const w = weightText(gram);
    return w ? name + " " + w : name;
}

// Chống chèn mã HTML từ dữ liệu DB
function esc(text) {
    if (text === null || text === undefined) return "";
    return String(text)
        .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

/* ---------- Gọi API ---------- */
// silent = true: lệnh tự chạy nền (đồng bộ 3 giây, hỏi trạng thái QR) -> không hiện "Đang tải..."
async function getJson(url, silent) {
    const response = await fetch(url, silent ? { cmsSilent: true } : undefined);
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || ("Lỗi " + response.status));
    return data;
}

async function loadFilterOptions() {
    const data = await getJson(API_PRODUCTS + "?action=filters");

    fillSelect("regionSelect", data.regions, "Mọi vùng trồng");
    fillSelect("roastSelect", data.roastLevels, "Mọi mức rang");
    brewMethods = data.brewMethods || [];
    grindSizes = data.grindSizes || [];          // 12/12 xay tại quầy
    brewGrinds = data.brewGrinds || [];
    fillSelect("brewSelect", brewMethods, "Chưa hỏi khách");

    // 14/12 chip khẩu vị + nốt hương
    document.getElementById("tasteChips").innerHTML = TASTE_PREFS.map(p =>
        `<button type="button" class="chip" data-taste="${p.key}" title="${esc(p.hint)}">${esc(p.label)}</button>`).join("");
    document.getElementById("noteChips").innerHTML = '<button type="button" class="chip active" data-note="">Tất cả</button>'
        + (data.noteGroups || []).map(g =>
            `<button type="button" class="chip" data-note="${esc(g.name)}">${esc(g.name)}</button>`).join("");

        // Chip loài: "Tất cả" + từng loài trong DB
    const box = document.getElementById("speciesChips");
    box.innerHTML = '<button type="button" class="chip active" data-species="">Tất cả</button>'
        + data.species.map(s =>
            `<button type="button" class="chip" data-species="${esc(s.name)}">${esc(s.name)}</button>`).join("");
}

function fillSelect(id, items, firstText) {
    const select = document.getElementById(id);
    select.innerHTML = `<option value="">${firstText}</option>`
        + items.map(i => `<option value="${i.id}">${esc(i.name)}</option>`).join("");
}

// silent = true: đồng bộ 3 giây / sau khi sửa đơn -> không hiện "Đang tải", giữ lô đang chọn từng hàng
async function loadProducts(silent) {
    const body = document.getElementById("productRows");
    keptLots = {};
    if (silent) {
        body.querySelectorAll("tr[data-card-key]").forEach(tr => {
            const select = tr.querySelector(".lot-select");
            if (select && select.value) keptLots[tr.dataset.cardKey] = Number(select.value);
        });
    } else {
        productPage = 1;                               // đổi bộ lọc / tìm kiếm: về trang đầu
        body.innerHTML = '<tr><td colspan="6" class="empty">Đang tải sản phẩm…</td></tr>';
    }

    const params = new URLSearchParams();
    if (filter.q) params.set("q", filter.q);
    if (filter.species) params.set("species", filter.species);
    if (filter.form) params.set("form", filter.form);
    if (filter.regionId) params.set("regionId", filter.regionId);
    if (filter.roastLevelId) params.set("roastLevelId", filter.roastLevelId);
    if (filter.inStock) params.set("inStock", "true");
    if (filter.brewMethodId) params.set("brewMethodId", filter.brewMethodId);

    try {
        lastCards = await getJson(API_PRODUCTS + "?" + params.toString(), silent);
        renderRows();
    } catch (error) {
        if (!silent) body.innerHTML = `<tr><td colspan="6" class="empty empty-error">${esc(error.message)}</td></tr>`;
    }
}

/* ---------- Vẽ bảng hàng: mỗi hàng 1 biến thể (độ xay + khối lượng), chọn lô ở cột Lô ---------- */
const LOW_STOCK = 3;           // còn bán ≤ 3 túi: tô đỏ
// Số sản phẩm mỗi trang: tự tính theo chiều cao khung bảng để luôn đầy trang, không thừa khoảng trống
// (bỏ ảnh làm hàng thấp đi, màn to / nhỏ khác nhau). Chỉ ảnh hưởng hiển thị, không đổi dữ liệu.
let pageSize = 6;
let productPage = 1;
let rowHeight = 0;             // chiều cao 1 hàng đo được lần vẽ trước

function fitPageSize() {
    const wrap = document.getElementById("productGrid");
    if (!wrap) return pageSize;
    const head = wrap.querySelector("thead");
    const avail = wrap.clientHeight - (head ? head.getBoundingClientRect().height : 44);
    return avail > 0 ? Math.min(30, Math.max(4, Math.floor(avail / (rowHeight || 84)))) : pageSize;
}

/** Đo lại chiều cao hàng rồi tính số sản phẩm / trang. Chỉ gọi lúc có hàng lần đầu và khi đổi cỡ cửa sổ,
 *  không gọi khi bấm trang, để số sản phẩm / trang không đổi giữa các trang. */
function refitPage() {
    const rows = document.querySelectorAll("#productRows tr[data-card-key]");
    if (rows.length) rowHeight = Math.max(...Array.from(rows, r => r.getBoundingClientRect().height));
    const size = fitPageSize();
    if (size === pageSize) return;
    const first = (productPage - 1) * pageSize;          // giữ sản phẩm đầu trang
    pageSize = size;
    productPage = Math.floor(first / pageSize) + 1;
    renderRows();
}
let keptLots = {};             // {"biến thể-khối lượng": lotId} lô đang chọn trước khi tải lại ngầm

// Hạn của lô cận hạn sớm nhất còn bán được (null = không có lô cận hạn)
function nearestNearExpiry(v) {
    const lot = (v.lots || []).find(l => l.nearExpiry && l.salePrice != null);
    return lot ? lot.expiryDate : null;
}

function renderRows() {
    const body = document.getElementById("productRows");
    // Hàng có lô cận hạn luôn lên đầu, hạn sớm nhất trước; các hàng khác giữ thứ tự cũ
    const list = lastCards
        .filter(v => (!filter.near || nearestNearExpiry(v)) && tasteMatch(v))
        .map((v, i) => ({ v, i, near: nearestNearExpiry(v) }))
        .sort((a, b) => {
            if (a.near && b.near) return a.near < b.near ? -1 : a.near > b.near ? 1 : a.i - b.i;
            if (a.near) return -1;
            if (b.near) return 1;
            return a.i - b.i;
        });
    // Phân trang: tải lại ngầm giữ trang đang xem, trang vượt quá thì lùi về trang cuối
    const pages = Math.max(1, Math.ceil(list.length / pageSize));
    productPage = Math.min(Math.max(productPage, 1), pages);
    const rows = list.slice((productPage - 1) * pageSize, productPage * pageSize).map(x => rowHtml(x.v));
    body.innerHTML = rows.length ? rows.join("")
        : '<tr><td colspan="6" class="empty">Không có cà phê phù hợp bộ lọc.</td></tr>';
    renderPager(list.length, pages);
    // Lần đầu có hàng: đo chiều cao hàng thật rồi vẽ lại cho vừa khung
    if (!rowHeight && rows.length) refitPage();
}

/** Thanh trang: ‹ 1 2 3 › · x sản phẩm. Nhiều trang thì hiện trang đầu, cuối và 2 trang quanh trang đang xem */
function renderPager(total, pages) {
    const pager = document.getElementById("productPager");
    pager.hidden = total === 0;
    pager.querySelector('[data-page="prev"]').disabled = productPage <= 1;
    pager.querySelector('[data-page="next"]').disabled = productPage >= pages;
    const nums = [];
    for (let n = 1; n <= pages; n++) {
        if (n === 1 || n === pages || Math.abs(n - productPage) <= 1) nums.push(n);
        else if (nums[nums.length - 1] !== "…") nums.push("…");
    }
    document.getElementById("pgNums").innerHTML = nums.map(n => n === "…"
        ? '<span class="pg-gap">…</span>'
        : `<button type="button" class="btn pg-btn ${n === productPage ? "active" : ""}" data-page="${n}">${n}</button>`).join("");
    document.getElementById("pgInfo").textContent = total + " sản phẩm";
}

function goPage(page) {
    productPage = page;
    renderRows();
    document.getElementById("productGrid").scrollTop = 0;
}

function isOwner() {
    return !!(window.currentUser && window.currentUser.roleCode === "OWNER");
}

function lotExpiryKey(l) {
    return String((l && (l.sellByDate || l.expiryDate)) || "9999-12-31");
}

// Lô chọn sẵn (FEFO): lô đang tìm theo mã > (lọc Cận hạn: lô cận hạn đầu tiên) > lô còn bán được hạn gần nhất
function defaultLot(p) {
    const lots = p.lots || [];
    if (p.matchedLotNote && isOwner()) return null;    // lô đang tìm không bán được: chủ cửa hàng chọn lô khác
    const kept = isOwner() && lots.find(l => l.lotId === keptLots[p.cardKey] && l.salePrice != null);
    if (kept) return kept;                             // tải lại ngầm: giữ lô chủ đang chọn
    if (p.matchedLotId) {
        const matched = lots.find(l => l.lotId === p.matchedLotId);
        if (matched) return matched;
    }
    const sellable = lots.filter(l => l.salePrice != null && Number(l.qty) > 0)
        .slice().sort((a, b) => lotExpiryKey(a).localeCompare(lotExpiryKey(b)));
    if (filter.near) {
        const near = sellable.find(l => l.nearExpiry === true);
        if (near) return near;
    }
    if (sellable.length) return sellable[0];
    return lots.find(l => l.salePrice != null) || null;
}

/**
 * 14/12 Tên ở bảng quầy: bỏ đuôi ", xay mịn" / ", nguyên hạt" vì nhãn màu bên dưới đã ghi dạng hàng
 * (tên đầy đủ vẫn dùng ở giỏ, hóa đơn, tem).
 */
function shortName(p) {
    const name = String(p.variantName || "");
    const form = (p.wholeBean ? "nguyên hạt" : String(p.grindName || "")).toLowerCase();
    return form && name.toLowerCase().endsWith(", " + form) ? name.slice(0, name.length - form.length - 2) : name;
}

function lotExpMetaHtml(lot) {
    if (!lot) return "";
    const exp = lot.sellByDate || lot.expiryDate;
    const expHtml = exp ? `<span class="prod-exp" title="HSD ${dateShort(lot.expiryDate)}">Bán đến ${dateShort(exp)}</span>` : "";
    const fresh = freshTagHtml(lot);
    return expHtml + fresh;
}

function rowHtml(p) {
    const lots = p.lots || [];
    const lot = defaultLot(p);
    const owner = isOwner();
    const formBadge = p.wholeBean
        ? '<span class="badge badge-wb">Nguyên hạt</span>'
        : `<span class="badge badge-ground">${esc(p.grindName || "Xay sẵn")}</span>`;

    // Không còn lô bán được: khóa bán, ghi Hết hàng đỏ. Nhân viên chỉ xem mã lô FEFO tự chọn; chủ cửa hàng được đổi lô.
    let lotCell;
    if (lots.length === 0 || (!owner && !lot)) {
        lotCell = owner
            ? `<select class="lot-select lot-out form-select form-select-sm" aria-label="Hết hàng" disabled>
                 <option value="" selected>Hết hàng</option>
               </select>`
            : `<span class="lot-readonly lot-out">Hết hàng</span>`;
    } else if (owner) {
        lotCell = `<select class="lot-select form-select form-select-sm" aria-label="Chọn lô">
             ${p.matchedLotNote ? '<option value="" selected disabled>Chọn lô khác</option>' : ""}
             ${lots.map(l => `<option value="${l.lotId}" ${l.salePrice == null ? "disabled" : ""}
                 ${lot && l.lotId === lot.lotId ? "selected" : ""}>${esc(l.lotCode)}</option>`).join("")}
           </select>`;
    } else {
        lotCell = `<span class="lot-readonly" title="Hệ thống tự chọn lô theo FEFO">${esc(lot.lotCode)}</span>`;
    }
    if (p.matchedLotNote) lotCell += `<div class="row-note">${esc(p.matchedLotNote)}</div>`;

    return `
      <tr data-card-key="${esc(p.cardKey)}" data-lot-id="${lot ? lot.lotId : ""}" class="${lots.length ? "" : "row-off"} ${lot && lot.nearExpiry === true ? "row-near" : ""}">
        <td class="col-prod">
          <!-- 08/12: bỏ ảnh sản phẩm cho thoáng, tên không bị chèn -->
          <button type="button" class="prod-name btn-taste" title="Xem vị: ${esc(itemName(p.variantName, p.weightG))}">${esc(itemName(shortName(p), p.weightG))} <i class="bi bi-info-circle"></i></button>
          <div class="prod-meta">${formBadge}${brewFitHtml(p)}</div>
          <div class="prod-lot-meta">${lotExpMetaHtml(lot)}</div>
        </td>
        <td class="col-lot">${lotCell}</td>
        ${lotCellsHtml(p, lot)}
        <td class="col-act text-end">
          <button type="button" class="btn btn-sm btn-add" title="Thêm 1 túi vào đơn" aria-label="Thêm"
              ${p.canSell && lot && lot.qty > 0 ? "" : "disabled"}><i class="bi bi-plus-lg"></i></button>
        </td>
      </tr>`;
}

/* 12/12 Xay tại quầy: dòng nguyên hạt chọn cỡ xay giúp khách (cả dòng). Đã xay thì không nhận đổi trả.
   Chỉ hiện ở lô đầu tiên của dòng. Có chọn "Khách pha bằng" thì gợi ý cỡ xay khuyên dùng. */
function counterGrindHtml(l, r) {
    if (!l.wholeBean || !grindSizes.length) return "";
    const first = (currentOrder.allocations || []).find(x => x.salesLineId === l.salesLineId);
    if (first && r && r.a && first.lotId !== r.a.lotId) return "";
    const hint = filter.brewMethodId && brewGrinds.find(x => String(x.id) === String(filter.brewMethodId));
    return `<select class="form-select form-select-sm counter-grind" data-line-id="${l.salesLineId}"
                title="Xay tại quầy: đã xay thì không nhận đổi trả">
              <option value="">Không xay</option>
              ${grindSizes.map(g => `<option value="${g.id}" ${String(l.counterGrindSizeId) === String(g.id) ? "selected" : ""}>Xay giúp: ${esc(g.name)}${hint && String(hint.name) === String(g.id) ? " (hợp " + esc(brewName()) + ")" : ""}</option>`).join("")}
            </select>`;
}

/* 12/12 Giá xả lô giảm hương: giá gốc gạch ngang + % giảm */
function markdownHtml(lot) {
    if (!lot.markdownPct || lot.listPrice == null) return "";
    return `<span class="price-was" title="Giá xả lô giảm hương">${money(lot.listPrice)}</span>
            <span class="badge text-bg-warning price-off">-${lot.markdownPct}%</span> `;
}

/* ---------- 12/12 Tư vấn theo dụng cụ pha ---------- */
const BREW_FIT = {
    FEATURED: ["fit-best", "Gợi ý nổi bật"],
    BEST: ["fit-best", "Đúng cỡ xay"],
    OK: ["fit-ok", "Dùng được"],
    WHOLE: ["fit-whole", "Xay khi pha"],
    NO: ["fit-no", "Không hợp"]
};
function brewName() {
    const b = brewMethods.find(x => String(x.id) === String(filter.brewMethodId));
    return b ? b.name : "";
}
// 12/12 Độ hợp VỊ hạt với cách pha (khác cỡ xay): so thân, độ chua, mức rang của hạt với cách pha
const TASTE_FIT = {
    GREAT: ["fit-best", "Rất hợp vị", "Thân, độ chua và mức rang của hạt hợp cách pha này"],
    POOR: ["fit-no", "Ít hợp vị", "Hạt có vị không hợp cách pha này, nên tư vấn loại khác"]
};
function brewFitHtml(p) {
    const f = filter.brewMethodId && BREW_FIT[p.brewFit];
    if (!f) return "";
    const t = TASTE_FIT[p.tasteFit];
    return ` <span class="fit-tag ${f[0]}" title="${esc(brewName())}">${f[1]}</span>`
        + (t ? ` <span class="fit-tag ${t[0]}" title="${esc(t[2])}">${t[1]}</span>` : "");
}
// Dải công thức pha: "Phin · 1:8 · 92–96°C · 4–5 phút · Xay vừa". Nguyên hạt thì nhắc khách xay đúng cỡ đó.
function renderBrewBar() {
    const bar = document.getElementById("brewBar");
    const b = brewMethods.find(x => String(x.id) === String(filter.brewMethodId));
    bar.hidden = !b;
    bar.innerHTML = b
        ? `<i class="bi bi-cup-hot"></i> <b>${esc(b.name)}</b> · ${esc(b.detail || "")}
           <span class="brew-tip">Nguyên hạt: dặn khách xay đúng cỡ này ngay trước khi pha.</span>`
        : "";
    rowHeight = 0;                                       // khung bảng đổi chiều cao: đo lại số hàng / trang
}
// Thêm túi xay sẵn lệch cỡ với dụng cụ của khách: nhắc nhân viên (không chặn)
function brewWarning(lot) {
    if (!filter.brewMethodId) return "";
    const card = lastCards.find(c => (c.lots || []).some(l =>
        (lot.lotId && l.lotId === lot.lotId) || (lot.lotCode && String(l.lotCode).toUpperCase() === String(lot.lotCode).toUpperCase())));
    if (!card || card.brewFit !== "NO") return "";
    return `${card.grindName || "Cỡ xay này"} không hợp ${brewName()}. Hỏi lại khách hoặc đổi sang cỡ đúng / nguyên hạt.`;
}

// 3 ô theo lô đang chọn: Còn bán · Giữ (đơn chờ đang giữ) · Đơn giá (Bán đến & độ tươi đã gộp vào cột Sản phẩm)
const LOT_CELLS = ".col-stock, .col-held, .col-price";

function lotCellsHtml(p, lot) {
    if (!lot) {
        return `<td class="col-stock text-center"><span class="stock stock-low">0</span></td>
                <td class="col-held text-center text-muted">—</td>
                <td class="col-price text-end money">${p.salePrice == null ? "—" : money(p.salePrice)}</td>`;
    }
    return `<td class="col-stock text-center"><span class="stock ${lot.qty <= LOW_STOCK ? "stock-low" : ""}">${lot.qty}</span></td>
            <td class="col-held text-center ${lot.reserved > 0 ? "held-on" : "text-muted"}">${lot.reserved}</td>
            <td class="col-price text-end money">${lot.salePrice == null ? "—" : markdownHtml(lot) + money(lot.salePrice)}</td>`;
}

/**
 * Nhãn độ tươi của lô (12/12): tính từ ngày rang, xay sẵn tính từ ngày xay.
 * Ngon nhất / Còn tốt / Đang nghỉ / Giảm hương / Chưa có ngày rang. Lô Ngừng bán không lên quầy.
 * Rê chuột xem ngày rang và số ngày.
 */
function freshTagHtml(lot) {
    if (!lot || !lot.freshness) return "";
    const parts = [];
    if (lot.roastDate) parts.push("Rang " + dateShort(lot.roastDate));
    if (lot.grindDate) parts.push("Xay " + dateShort(lot.grindDate));
    if (lot.ageDays != null) parts.push(lot.ageDays + " ngày");
    if (lot.nextChangeDate) parts.push("Đổi trạng thái " + dateShort(lot.nextChangeDate));
    return `<div><span class="fresh-tag fresh-${esc(lot.freshness)}" title="${esc(parts.join(" · "))}">${esc(lot.freshnessLabel)}</span></div>`;
}

function findCard(cardKey) {
    return lastCards.find(v => v.cardKey === cardKey) || null;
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
    // Ô tìm kiếm (tên / mã biến thể / mã lô): chờ ngừng gõ 300ms mới tải. Gõ mã lô chỉ lọc + chọn sẵn lô, không tự thêm
    let timer = null;
    const search = document.getElementById("searchInput");
    search.addEventListener("input", () => {
        clearTimeout(timer);
        timer = setTimeout(() => { filter.q = search.value.trim(); loadProducts(); }, 300);
    });
    search.addEventListener("keydown", e => {
        if (e.key === "Enter") { e.preventDefault(); clearTimeout(timer); filter.q = search.value.trim(); loadProducts(); }
    });

    // Lọc nhanh: Tất cả · Nguyên hạt · Xay sẵn · Cận hạn
    document.getElementById("quickFilter").addEventListener("click", e => {
        const btn = e.target.closest("button[data-quick]");
        if (!btn || btn.classList.contains("active")) return;
        e.currentTarget.querySelectorAll("button").forEach(b => b.classList.toggle("active", b === btn));
        const q = btn.dataset.quick;
        const nearChanged = filter.near !== (q === "NEAR");
        const formChanged = filter.form !== (q === "NEAR" ? "" : q);
        filter.near = q === "NEAR";
        filter.form = q === "NEAR" ? "" : q;
        if (formChanged) loadProducts(); else if (nearChanged) { productPage = 1; renderRows(); }
    });

    // Menu Lọc: loài, vùng, mức rang, chỉ còn hàng
    document.getElementById("speciesChips").addEventListener("click", e => {
        const chip = e.target.closest(".chip");
        if (!chip) return;
        e.preventDefault();
        setActiveChip(e.currentTarget, chip);
        filter.species = chip.dataset.species;
        filterChanged();
    });
    // 14/12 Khách thích vị: chọn nhiều, cặp ngược nhau tự bỏ nhau; lọc ở trình duyệt, không tải lại
    document.getElementById("tasteChips").addEventListener("click", e => {
        const chip = e.target.closest(".chip");
        if (!chip) return;
        e.preventDefault();
        const key = chip.dataset.taste;
        const pref = TASTE_PREFS.find(x => x.key === key);
        if (filter.taste.includes(key)) {
            filter.taste = filter.taste.filter(k => k !== key);
        } else {
            filter.taste = filter.taste.filter(k => k !== pref.off).concat(key);
        }
        e.currentTarget.querySelectorAll(".chip").forEach(c =>
            c.classList.toggle("active", filter.taste.includes(c.dataset.taste)));
        filterChanged(true);
    });
    document.getElementById("noteChips").addEventListener("click", e => {
        const chip = e.target.closest(".chip");
        if (!chip) return;
        e.preventDefault();
        setActiveChip(e.currentTarget, chip);
        filter.noteGroup = chip.dataset.note;
        filterChanged(true);
    });
    document.getElementById("regionSelect").addEventListener("change", e => {
        filter.regionId = e.target.value; filterChanged();
    });
    document.getElementById("roastSelect").addEventListener("change", e => {
        filter.roastLevelId = e.target.value; filterChanged();
    });
    document.getElementById("brewSelect").addEventListener("change", e => {
        filter.brewMethodId = e.target.value; renderBrewBar(); filterChanged();
    });
    document.getElementById("inStockCheck").addEventListener("change", e => {
        filter.inStock = e.target.checked; filterChanged();
    });
    document.getElementById("btnClearFilter").addEventListener("click", () => {
        filter.species = filter.regionId = filter.roastLevelId = filter.brewMethodId = "";
        filter.inStock = false;
        filter.taste = [];
        filter.noteGroup = "";
        document.querySelectorAll("#tasteChips .chip").forEach(c => c.classList.remove("active"));
        const allNotes = document.querySelector('#noteChips .chip[data-note=""]');
        if (allNotes) setActiveChip(document.getElementById("noteChips"), allNotes);
        document.getElementById("brewSelect").value = "";
        renderBrewBar();
        document.getElementById("regionSelect").value = "";
        document.getElementById("roastSelect").value = "";
        document.getElementById("inStockCheck").checked = false;
        const all = document.querySelector('#speciesChips .chip[data-species=""]');
        if (all) setActiveChip(document.getElementById("speciesChips"), all);
        filterChanged();
    });

    // Đổi cỡ cửa sổ: tính lại số sản phẩm / trang
    let fitTimer = null;
    window.addEventListener("resize", () => {
        clearTimeout(fitTimer);
        fitTimer = setTimeout(refitPage, 200);
    });
    document.getElementById("productPager").addEventListener("click", e => {
        const btn = e.target.closest("[data-page]");
        if (!btn || btn.disabled) return;
        const v = btn.dataset.page;
        goPage(v === "prev" ? productPage - 1 : v === "next" ? productPage + 1 : Number(v));
    });

    const rows = document.getElementById("productRows");
    // 14/12 Bấm tên cà phê: xem nhanh vị để tư vấn khách
    rows.addEventListener("click", e => {
        const name = e.target.closest(".btn-taste");
        if (!name) return;
        const p = findCard(name.closest("tr").dataset.cardKey);
        if (p) openTaste(p);
    });
    // Nút Thêm: thêm 1 túi của lô đang chọn (UC 130 + 132)
    rows.addEventListener("click", e => {
        const button = e.target.closest(".btn-add");
        if (!button || button.disabled) return;
        const tr = button.closest("tr");
        const select = tr.querySelector(".lot-select");
        const lotId = select ? Number(select.value) : Number(tr.dataset.lotId || 0);
        if (!lotId) {
            showOrderMessage("Chọn lô trước khi bấm Thêm");
            return;
        }
        addToOrder({ lotId });
    });
    // Đổi lô (chủ cửa hàng) -> cập nhật Bán đến, Còn bán, Giữ, Đơn giá + màu cận hạn của hàng đó
    rows.addEventListener("change", e => {
        const select = e.target.closest(".lot-select");
        if (!select || !select.value) return;
        const tr = select.closest("tr");
        const p = findCard(tr.dataset.cardKey);
        const lot = p && p.lots.find(l => l.lotId === Number(select.value));
        if (!lot) return;
        tr.dataset.lotId = String(lot.lotId);
        const lotMeta = tr.querySelector(".prod-lot-meta");
        if (lotMeta) lotMeta.innerHTML = lotExpMetaHtml(lot);
        tr.querySelectorAll(LOT_CELLS).forEach(td => td.remove());
        select.closest("td").insertAdjacentHTML("afterend", lotCellsHtml(p, lot));
        tr.classList.toggle("row-near", lot.nearExpiry === true);
        const btn = tr.querySelector(".btn-add");
        btn.disabled = !(p.canSell && lot.salePrice != null && lot.qty > 0);
    });
}

// Menu Lọc đổi: tải lại + hiện số bộ lọc đang bật trên nút Lọc
// localOnly = true (khẩu vị, nốt hương): lọc trên dữ liệu đã tải, không gọi lại máy chủ
function filterChanged(localOnly) {
    const n = [filter.species, filter.regionId, filter.roastLevelId, filter.inStock, filter.brewMethodId, filter.noteGroup]
        .filter(Boolean).length + filter.taste.length;
    const badge = document.getElementById("filterCount");
    badge.textContent = n;
    badge.hidden = n === 0;
    if (localOnly === true) { productPage = 1; renderRows(); } else loadProducts();
}

/* 14/12 Xem nhanh vị: 6 thanh điểm, nốt hương, nguồn gốc, khẩu vị hợp */
function openTaste(p) {
    const t = p.taste || {};
    document.getElementById("tasteTitle").textContent = itemName(p.variantName, p.weightG);
    const bars = TASTE_AXES.map(([k, label]) => {
        const v = t[k];
        const pct = v == null ? 0 : Math.max(0, Math.min(10, v)) * 10;
        return `<div class="taste-row">
                  <span class="taste-label">${label}</span>
                  <span class="taste-bar"><span style="width:${pct}%"></span></span>
                  <span class="taste-num">${v == null ? "–" : v}</span>
                </div>`;
    }).join("");
    const fits = TASTE_PREFS.filter(x => p.taste && x.test(t)).map(x => `<span class="fit-tag fit-ok">${esc(x.label)}</span>`).join(" ");
    const origin = [p.speciesName, p.regionName, p.processName, p.roastName].filter(Boolean).map(esc).join(" · ");
    document.getElementById("tasteBody").innerHTML = `
        ${origin ? `<div class="taste-origin">${origin}</div>` : ""}
        <div class="taste-bars">${bars}</div>
        ${t.estimated ? '<div class="taste-note"><i class="bi bi-info-circle"></i> Có chỉ số là điểm ước tính theo loài, giống, vùng, sơ chế, mức rang.</div>' : ""}
        <div class="taste-sub">Nốt hương</div>
        <div>${p.flavorNotes ? esc(p.flavorNotes) : '<span class="text-muted">Chưa khai nốt hương</span>'}</div>
        ${fits ? `<div class="taste-sub">Hợp khách thích</div><div class="d-flex flex-wrap gap-1">${fits}</div>` : ""}`;
    location.hash = "#modal-taste";
}

/* =====================================================================
   ĐƠN ĐANG LẬP (UC 130 tạo đơn, 132 thêm theo lô / đổi SL, 134 xóa dòng)
   API: ../api/ban-hang/don   (SalesOrderController)
   Mã đơn đang lập lưu ở localStorage để F5 trang không mất đơn.
   ===================================================================== */

const API_ORDER = "../../api/ban-hang/don";
const ORDER_KEY = "pos.currentInvoiceId";
let currentOrder = null;          // {invoice:{...}, lines:[...]} hoặc null = chưa có đơn

/* ---------- Gọi API ---------- */
// Gửi POST dạng form (servlet đọc bằng req.getParameter)
async function postOrder(data) {
    const response = await fetch(API_ORDER, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: new URLSearchParams(data)
    });
    const json = await response.json();
    if (!response.ok) {
        const error = new Error(json.error || ("Lỗi " + response.status));
        error.needConfirm = json.needConfirm === true;           // 409: quét lô vượt tồn, cần hỏi lại
        throw error;
    }
    return json;
}

function saveOrder(order) {
    // Đổi sang đơn khác: đóng ô tiền mặt, xóa số tiền khách đưa của đơn cũ
    const oldId = currentOrder ? currentOrder.invoice.salesInvoiceId : null;
    const newId = order ? order.invoice.salesInvoiceId : null;
    if (oldId !== newId) {
        dropPendingQty();
        document.getElementById("cashPanel").hidden = true;
        document.getElementById("cashGiven").value = "";
    }
    currentOrder = order;
    setOrderExpiry(order);
    if (order && order.invoice.orderStatus === "DRAFT") {
        localStorage.setItem(ORDER_KEY, order.invoice.salesInvoiceId);
    } else {
        localStorage.removeItem(ORDER_KEY);
    }
        renderOrder();
    updatePayUI();
    refreshDraftTabs();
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

// Bấm Thêm: chưa có đơn thì tạo đơn trước (130), rồi thêm theo lô (132)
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
        if (lot.overConfirmed) data.overConfirmed = true;
        const order = await postOrder(data);
        saveOrder(order);
        const warn = [order.warning, brewWarning(lot)].filter(Boolean).join(" ");
        showOrderMessage(warn, !!warn);
        flashLot(lot);
        syncNow();                           // số còn bán giảm ngay
    } catch (error) {
        if (error.needConfirm) { askOverStock(lot, error.message); return; }
        showOrderMessage(error.message);
    }
}

/* ---------- Quét lô vượt tồn: hỏi "Vẫn bán?" rồi mới thêm (bán âm, chủ kiểm kê sau) ---------- */
let overPending = null;

function askOverStock(lot, message) {
    overPending = lot;
    document.getElementById("overMsg").textContent = message;
    location.hash = "#modal-over";
    setTimeout(() => document.getElementById("btnOverNo").focus(), 50);   // mặc định chọn "Không bán"
}

function bindOverStock() {
    document.getElementById("btnOverYes").addEventListener("click", () => {
        const lot = overPending;
        overPending = null;
        location.hash = "#ban-hang";
        if (lot) addToOrder(Object.assign({}, lot, { overConfirmed: true }));
    });
    window.addEventListener("hashchange", () => {
        if (location.hash !== "#modal-over") overPending = null;
    });
}

function changeLotQty(lineId, lotId, quantity) {
    return runInOrder(() => changeLotQtyNow(lineId, lotId, quantity));
}

async function changeLotQtyNow(lineId, lotId, quantity) {
    if (!currentOrder) return true;
    const a = (currentOrder.allocations || []).find(x => x.salesLineId === lineId && x.lotId === lotId);
    if ((a ? a.quantity : 0) === quantity) { renderOrder(); return true; }   // không đổi: khỏi gọi server
    try {
        saveOrder(await postOrder({
            action: "updateLotQty",
            invoiceId: currentOrder.invoice.salesInvoiceId,
            lineId: lineId,
            lotId: lotId,
            quantity: quantity
        }));
        showOrderMessage("");
        syncNow();
        return true;
    } catch (error) {
        showOrderMessage(error.message);
        renderOrder();                       // trả ô số lượng về giá trị cũ
        return false;
    }
}

/* Bấm −/+ liên tục: số túi đổi ngay trên màn hình, ngừng bấm 350 ms mới gửi 1 lần với số cuối cùng.
   wantedQty giữ "số người bán muốn" của từng lô cho tới khi server lưu xong đúng số đó:
   - bấm tiếp trong lúc đang gửi: cộng / trừ tiếp từ số đang hiện, không lấy lại số cũ của server
   - kết quả server / đồng bộ 3 giây về giữa chừng: màn hình vẫn giữ số đang muốn, không nhảy lui
   - server báo lỗi (VD vượt tồn): bỏ số đang muốn, trả về số server */
const QTY_DEBOUNCE_MS = 350;
const wantedQty = {};            // "lineId:lotId" -> {lineId, lotId, quantity, timer, sending}

function stepLotQty(lineId, lotId, delta) {
    const key = lineId + ":" + lotId;
    let w = wantedQty[key];
    if (!w) {
        const a = currentOrder.allocations.find(x => x.salesLineId === lineId && x.lotId === lotId);
        if (!a) return;
        w = wantedQty[key] = { lineId: lineId, lotId: lotId, quantity: a.quantity, timer: null, sending: 0 };
    }
    const a0 = currentOrder.allocations.find(x => x.salesLineId === lineId && x.lotId === lotId);
    const max = maxOf(a0);
    if (delta > 0 && w.quantity >= max) {
        showOrderMessage("Lô " + (a0 ? a0.lotCode : "") + " chỉ còn bán được " + max + " túi. Quét QR trên túi nếu có hàng thật.", true);
        return;
    }
    w.quantity = Math.max(0, Math.min(max, w.quantity + delta));
    clearTimeout(w.timer);
    w.timer = setTimeout(() => sendWantedQty(key), QTY_DEBOUNCE_MS);
    applyWantedQty();
}

function sendWantedQty(key) {
    const w = wantedQty[key];
    if (!w) return Promise.resolve();
    clearTimeout(w.timer);
    w.timer = null;
    const quantity = w.quantity;
    w.sending++;
    return changeLotQty(w.lineId, w.lotId, quantity).then(ok => {
        if (wantedQty[key] !== w) return;            // đã bỏ (gõ số / bấm X / đổi đơn)
        w.sending--;
        // Lỗi: bỏ hẳn. Thành công: xong khi không còn bấm thêm và không còn lần gửi nào đang chạy
        if (!ok || (!w.timer && w.sending === 0 && w.quantity === quantity)) {
            if (!ok) clearTimeout(w.timer);
            delete wantedQty[key];
            renderOrder();
        }
    });
}

function hasWantedQty() {
    return Object.keys(wantedQty).length > 0;
}

// Xác nhận đơn / tạo QR khi vừa bấm −/+: gửi ngay số đang chờ rồi đợi server cập nhật xong
async function settlePendingQty() {
    Object.keys(wantedQty).forEach(k => { if (wantedQty[k].timer) sendWantedQty(k); });
    await orderQueue;
}

// Gõ số / bấm X / đổi đơn: bỏ số đang muốn của lô đó (hoặc tất cả)
function dropPendingQty(key) {
    Object.keys(wantedQty).forEach(k => {
        if (key && k !== key) return;
        clearTimeout(wantedQty[k].timer);
        delete wantedQty[k];
    });
}

// Mỗi lần vẽ lại đơn: lô nào đang có số muốn thì hiện số đó (cả thành tiền), không hiện số cũ của server
function applyWantedQty() {
    if (!currentOrder) return;
    Object.values(wantedQty).forEach(w => {
        const sel = `[data-line-id="${w.lineId}"][data-lot-id="${w.lotId}"]`;
        const input = document.querySelector("#orderLines .lot-qty-input" + sel);
        if (input && document.activeElement !== input) input.value = w.quantity;
        const minus = document.querySelector('#orderLines button[data-action="lot-minus"]' + sel);
        if (minus) minus.disabled = w.quantity <= 0;
        const plus = document.querySelector('#orderLines button[data-action="lot-plus"]' + sel);
        const a = currentOrder.allocations.find(x => x.salesLineId === w.lineId && x.lotId === w.lotId);
        if (plus) {
            plus.disabled = w.quantity >= maxOf(a);
            plus.title = plus.disabled ? "Tối đa " + maxOf(a) + " túi" : "";
        }
        const line = currentOrder.lines.find(l => l.salesLineId === w.lineId);
        const amount = document.querySelector("#orderLines .oline" + sel + " .oline-amount");
        if (line && amount) amount.textContent = money(w.quantity * line.unitPrice);
    });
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
        syncNow();                           // trả lại số còn bán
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

    renderDraftTabs();
    if (!currentOrder) {
        document.getElementById("orderInfo").textContent = "Đơn mới";
        linesBox.innerHTML = '<div class="order-empty">Chưa có hàng nào trong đơn</div>';
        setSummary(0, 0, 0, 0, 0);
        renderExchangeNote(null);
        posCustomer.render(document.getElementById("customerBar"), null);       // khách thành viên
        posVoucher.render(document.getElementById("voucherBar"), null);         // mã giảm giá
        updateLinesMore();
            return;
    }

    const inv = currentOrder.invoice;
    const lines = currentOrder.lines;
    // Đầu đơn: mã đơn · giờ tạo · người lập (mã NV)
    const time = new Date(inv.createdAt).toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
    const creator = inv.createdOperatorCode || inv.cashierName || "";
    document.getElementById("orderInfo").innerHTML = `<b>${esc(inv.invoiceNo)}</b>`
        + `<span class="info-sep"></span>${time}`
        + (creator ? `<span class="info-sep"></span>Lập: ${esc(creator)}` : "");
    document.getElementById("orderInfo").title = inv.createdOperatorName
        ? "Lập: " + inv.createdOperatorCode + " - " + inv.createdOperatorName : "";

    const rows = orderRows();
    const missing = missingLotLines();
    linesBox.innerHTML = lines.length === 0
        ? '<div class="order-empty">Chưa có hàng nào trong đơn</div>'
        : rows.map(rowHtmlOrder).join("") + missing.map(missingLotHtml).join("");

    const totalQty = lines.reduce((sum, l) => sum + l.quantity, 0);
    setSummary(rows.length + missing.length, totalQty, inv.netAmount ?? inv.totalAmount, inv.paidAmount, inv.dueAmount, inv);
    renderExchangeNote(inv);
    posVoucher.render(document.getElementById("voucherBar"), inv);           // mã giảm giá
    // Khách thành viên: chỉ tải lại khi đổi sang đơn khác (không gọi API mỗi lần sửa số lượng)
    const custBar = document.getElementById("customerBar");
    if (custBar.dataset.invoice !== String(inv.salesInvoiceId) || custBar.hidden) {
        posCustomer.render(custBar, inv.salesInvoiceId);
    }
    applyWantedQty();
    updateLinesMore();
}

/* =====================================================================
   ĐƠN ĐỔI HÀNG (lập từ trang Đổi / trả, sales_returns.new_invoice_id)
   Phiếu đã duyệt: còn phải thu = tổng - cấn trừ tiền hàng trả (server tính, fn_exchange_credit).
   Phiếu chờ chủ duyệt: khách trả đủ, chủ duyệt xong hoàn tiền riêng. Chủ duyệt trong lúc đang lập
   thì lần đồng bộ 3 giây kế tiếp tự hiện dòng cấn trừ (duyệt sinh phiếu nhập kho -> đổi phiên bản).
   ===================================================================== */
function renderExchangeNote(inv) {
    const box = document.getElementById("exchangeNote");
    if (!inv || !inv.exchangeReturnId) { box.hidden = true; return; }
    const pending = inv.exchangeStatus === "PENDING";
    const rejected = inv.exchangeStatus === "REJECTED";
    box.className = "exchange-note" + (pending ? " is-pending" : rejected ? " is-rejected" : "");
    box.innerHTML = `<i class="bi ${pending ? "bi-hourglass-split" : rejected ? "bi-x-octagon" : "bi-arrow-left-right"}"></i>
        <span>Đơn đổi của phiếu <b>${esc(inv.exchangeReturnNo)}</b>, đơn gốc ${esc(inv.exchangeInvoiceNo)}.
        ${pending ? "Phiếu chờ chủ duyệt: khách trả đủ đơn này, hoàn tiền hàng trả sau khi duyệt."
          : rejected ? "Phiếu đã bị từ chối: không cấn trừ, khách trả đủ đơn này."
          : "Tiền hàng trả cấn trừ vào đơn này."}</span>`;
    box.hidden = false;
}

/* =====================================================================
   BỘ ĐẾM TỰ HỦY ĐƠN CHỜ (đầu đơn, cạnh nút xóa)
   Server tự hủy đơn chờ không thao tác quá pos.draft_expire_minutes (10) phút.
   Dừng thao tác được nửa thời hạn mới hiện thời gian còn lại; thao tác lại (thêm / sửa / xóa hàng, tạo QR) thì ẩn.
   Còn dưới 2 phút thì tô đỏ.
   ===================================================================== */
const TIMER_URGENT_SEC = 2 * 60;
let orderExpireAt = null;        // giờ máy này lúc đơn tự hủy (ms)
let orderExpireMs = 10 * 60 * 1000;
let orderExpiredSynced = false;

function setOrderExpiry(order) {
    const inv = order && order.invoice;
    if (inv && inv.orderStatus === "DRAFT" && inv.expireInSeconds != null) {
        orderExpireAt = Date.now() + inv.expireInSeconds * 1000;    // tính theo giờ server, không lệch đồng hồ máy
        orderExpireMs = (inv.expireMinutes || 10) * 60 * 1000;
    } else {
        orderExpireAt = null;
    }
    orderExpiredSynced = false;
    tickOrderTimer();
}

function tickOrderTimer() {
    const box = document.getElementById("orderTimer");
    if (!orderExpireAt) { box.hidden = true; return; }
    const left = orderExpireAt - Date.now();
    const idle = orderExpireMs - left;                   // đã dừng thao tác bao lâu
    if (idle < orderExpireMs / 2) { box.hidden = true; return; }
    const sec = Math.max(0, Math.ceil(left / 1000));
    document.getElementById("orderTimerText").textContent = sec > 0
        ? "Tự hủy sau " + Math.floor(sec / 60) + ":" + String(sec % 60).padStart(2, "0")
        : "Đang tự hủy";
    box.classList.toggle("is-urgent", sec <= TIMER_URGENT_SEC);
    box.hidden = false;
    if (sec <= 0 && !orderExpiredSynced) {               // hết hạn: hỏi server để dọn đơn khỏi màn hình
        orderExpiredSynced = true;
        setTimeout(syncNow, 3000);
    }
}

/* =====================================================================
   TAB ĐƠN CHỜ (đầu cột phải): các đơn DRAFT tạo hôm nay, tối đa 5 tab, cũ bên trái mới bên phải.
   Đơn đang mở luôn có tab (kể cả đơn ngày trước mở từ danh sách đầy đủ).
   Chưa có đơn (đơn trống chưa thêm hàng) -> tab "Mới" đang chọn.
   ===================================================================== */
const MAX_DRAFTS = 5;
let draftTabs = [];              // [{id, no}] mọi đơn DRAFT, cũ trước
let draftTabsKey = "";
let draftTabsReq = 0;            // chỉ nhận kết quả của lần gọi mới nhất

async function loadDraftTabs() {
    const req = ++draftTabsReq;
    try {
        const data = await getJson("../../api/hoa-don?" + new URLSearchParams({ action: "list", status: "DRAFT", page: 1 }), true);
        if (req !== draftTabsReq) return;
        draftTabs = data.rows.map(r => ({ id: r.salesInvoiceId, no: r.invoiceNo }));
        const rc = document.getElementById("reserveCount");          // 12/12 đặt giữ (đang tạm tắt: không có ô này)
        if (rc) rc.textContent = (data.counts && data.counts.RESERVED) || 0;
    } catch (error) {
        if (req !== draftTabsReq) return;
        draftTabs = [];
    }
    renderDraftTabs();
}

function renderDraftTabs() {
    const box = document.getElementById("draftTabs");
    const currentId = currentOrder && currentOrder.invoice.orderStatus === "DRAFT" ? currentOrder.invoice.salesInvoiceId : null;
    let tabs = draftTabs.slice();
    // Đơn vừa tạo, danh sách chưa tải lại kịp
    if (currentId && !tabs.some(t => t.id === currentId)) tabs.push({ id: currentId, no: currentOrder.invoice.invoiceNo });
    tabs.sort((a, b) => a.id - b.id);

    const full = tabs.length >= MAX_DRAFTS;
    const short = no => no.slice(no.lastIndexOf("-") + 1);       // HD261205-0003 -> 0003
    let html = tabs.map(t => `<button type="button" class="order-tab ${t.id === currentId ? "active" : ""}"
        data-id="${t.id}" title="${esc(t.no)}">${esc(short(t.no))}</button>`).join("");
    if (!currentId && !full) html += '<button type="button" class="order-tab active" data-id="new">Mới</button>';
    box.innerHTML = html;

    const btnNew = document.getElementById("btnNewOrder");
    btnNew.disabled = full;
    btnNew.title = full ? "Đã đủ " + MAX_DRAFTS + " đơn chờ" : "";
}

function refreshDraftTabs() {
    const key = currentOrder ? currentOrder.invoice.salesInvoiceId + ":" + currentOrder.invoice.orderStatus : "none";
    if (key === draftTabsKey) return;
    draftTabsKey = key;
    loadDraftTabs();
}

/* ---------- Dòng món: mỗi lô 1 dòng gọn 2 hàng ----------
   Hàng trên: STT + tên biến thể · quy cách | nút × (bỏ lô này)
   Hàng dưới: mã lô + đơn giá | − số túi + | thành tiền */
function orderRows() {
    if (!currentOrder) return [];
    const lineById = {};
    currentOrder.lines.forEach(l => { lineById[l.salesLineId] = l; });
    return (currentOrder.allocations || [])
        .filter(a => lineById[a.salesLineId])
        .map(a => ({ a: a, line: lineById[a.salesLineId] }));
}

// Dòng hàng cũ chưa gắn lô (đơn tạo trước khi bán theo lô)
/** Số túi tối đa của lô trong đơn này = còn bán (tồn - đơn chờ khác giữ) + số túi đã quét. Không có số: không giới hạn */
function maxOf(a) {
    return a && a.maxQty != null ? Math.max(Number(a.maxQty), 0) : Infinity;
}

function missingLotLines() {
    return currentOrder.lines.filter(l => {
        const n = (currentOrder.allocations || []).filter(a => a.salesLineId === l.salesLineId)
            .reduce((sum, a) => sum + a.quantity, 0);
        return n < l.quantity;
    });
}

function rowHtmlOrder(r, i) {
    const a = r.a, l = r.line;
    const form = l.grindName || (l.wholeBean ? "Nguyên hạt" : "Xay sẵn");
    const over = a.quantity - Math.max(a.lotStock, 0);           // số túi vượt tồn hệ thống
    const ids = `data-line-id="${l.salesLineId}" data-lot-id="${a.lotId}"`;
    return `
      <div class="oline" ${ids}>
        <div class="oline-main">
          <div class="oline-name text-truncate" title="${esc(itemName(l.variantName, l.weightG))}"><span class="oline-no">${i + 1}.</span>${esc(itemName(l.variantName, l.weightG))}</div>
          <div class="oline-meta">
            <span class="oline-spec">${esc(form)}</span>
            <span class="badge lot-badge">${esc(a.lotCode)}</span>
            ${l.markdownPct ? `<span class="badge text-bg-warning" title="Lô giảm hương, giá đã trừ ${l.markdownPct}%">Giá xả -${l.markdownPct}%</span>` : ""}
            ${counterGrindHtml(l, r)}
            ${a.scannedQty ? `<i class="bi bi-qr-code-scan oline-scan" title="Quét ${a.scannedQty} túi"></i>` : ""}
            ${over > 0 ? `<span class="badge text-bg-danger oline-over" title="Vượt tồn hệ thống, chủ kiểm kê sau">Vượt tồn ${over}</span>` : ""}
          </div>
        </div>
        <div class="oline-side">
          <span class="qty">
            <button type="button" data-action="lot-minus" ${ids} aria-label="Bớt 1 túi"><i class="bi bi-dash"></i></button>
            <input class="qty-input lot-qty-input" type="number" min="0" ${a.maxQty != null ? `max="${a.maxQty}"` : ""} value="${a.quantity}" ${ids} aria-label="Số túi" />
            <button type="button" data-action="lot-plus" ${ids} aria-label="Thêm 1 túi"
                ${a.quantity >= maxOf(a) ? `disabled title="Tối đa ${a.maxQty} túi"` : ""}><i class="bi bi-plus"></i></button>
          </span>
          <span class="oline-amount money" title="${money(l.unitPrice)} / túi">${money(a.quantity * l.unitPrice)}</span>
        </div>
        <button type="button" class="oline-remove" title="Bỏ lô này khỏi đơn" data-action="lot-remove" ${ids}><i class="bi bi-x-lg"></i></button>
      </div>`;
}

function missingLotHtml(l) {
    return `
      <div class="oline oline-warn">
        <div class="oline-main">
          <div class="oline-name text-truncate">${esc(itemName(l.variantName, l.weightG))}</div>
          <div class="oline-meta small text-warn">Dòng chưa chọn lô. Bỏ dòng rồi thêm lại theo lô.</div>
        </div>
        <div class="oline-side"></div>
        <button type="button" class="oline-remove" title="Bỏ dòng" data-action="remove" data-line-id="${l.salesLineId}"><i class="bi bi-x-lg"></i></button>
      </div>`;
}

function setSummary(rows, bags, total, paid, due, inv) {
    const credit = inv ? Number(inv.exchangeCredit || 0) : 0;
    // Đơn đổi: tiền hàng trả có thể cấn trừ = cấn trừ vào đơn này + phần dư hoàn lại khách
    const back = inv && currentOrder ? Number(currentOrder.exchangeCashBack || 0) : 0;
    document.getElementById("paidRows").hidden = !(Number(paid) > 0 || credit > 0 || back > 0);
    document.getElementById("availRow").hidden = !(credit > 0 || back > 0);
    document.getElementById("creditRow").hidden = !(credit > 0 || back > 0);
    document.getElementById("backRow").hidden = !(back > 0);
    document.getElementById("paidRow").hidden = !(Number(paid) > 0);
    document.getElementById("availLabel").textContent = "Tiền hàng trả" + (inv && inv.exchangeReturnNo ? " " + inv.exchangeReturnNo : "");
    document.getElementById("sumAvail").textContent = money(credit + back);
    document.getElementById("sumCredit").textContent = "−" + money(credit);
    document.getElementById("sumBack").textContent = money(back);
    // Voucher: tiền hàng - giảm giá (+ thu lại ưu đãi đơn gốc khi đổi hàng) -> tổng thanh toán
    const discount = inv ? Number(inv.discountAmount || 0) : 0;
    const reclaim = inv ? Number(inv.discountReclaim || 0) : 0;
    document.getElementById("discountRows").hidden = !(discount > 0 || reclaim > 0);
    document.getElementById("discountRow").hidden = !(discount > 0);
    document.getElementById("reclaimRow").hidden = !(reclaim > 0);
    document.getElementById("sumGross").textContent = money(inv ? inv.totalAmount : 0);
    document.getElementById("discountLabel").textContent = "Giảm giá" + (inv && inv.voucherCode ? " (" + inv.voucherCode + ")" : "");
    document.getElementById("sumDiscount").textContent = "−" + money(discount);
    document.getElementById("sumReclaim").textContent = money(reclaim);
    document.getElementById("sumRows").textContent = rows + " dòng";
    document.getElementById("sumBags").textContent = bags + " túi";
    document.getElementById("sumTotal").textContent = money(total);
    document.getElementById("sumPaid").textContent = money(paid);
    document.getElementById("sumDue").textContent = money(due);
    updateMobileOrderBar(bags, total);
}

/* ---------- Tablet/Điện thoại (< 1024px): thanh đơn dính đáy (số túi + tổng), bấm để mở ngăn kéo ---------- */
function isDrawerViewport() {
    return window.matchMedia("(max-width: 1023px)").matches;
}
function setOrderDrawer(open) {
    const order = document.querySelector(".pos-page .order");
    const backdrop = document.getElementById("orderDrawerBackdrop");
    if (!order) return;
    const active = !!open && isDrawerViewport();
    order.classList.toggle("drawer-open", active);
    if (backdrop) backdrop.hidden = !active;
}
function updateMobileOrderBar(bags, total) {
    const bar = document.getElementById("mOrderBar");
    if (!bar) return;
    if (bags != null) {
        bar.dataset.bags = bags;
        document.getElementById("mOrderBags").textContent = bags + " túi";
        document.getElementById("mOrderTotal").textContent = money(total);
    }
    bar.hidden = !isDrawerViewport();
}
(function bindMobileOrderBar() {
    const bar = document.getElementById("mOrderBar");
    const order = document.querySelector(".pos-page .order");
    const closeBtn = document.getElementById("btnCloseDrawer");
    const backdrop = document.getElementById("orderDrawerBackdrop");
    if (!bar || !order) return;
    bar.addEventListener("click", () => setOrderDrawer(!order.classList.contains("drawer-open")));
    if (closeBtn) closeBtn.addEventListener("click", () => setOrderDrawer(false));
    if (backdrop) backdrop.addEventListener("click", () => setOrderDrawer(false));
    document.addEventListener("keydown", e => {
        if (e.key === "Escape" && order.classList.contains("drawer-open")) setOrderDrawer(false);
    });
    window.addEventListener("resize", () => {
        if (!isDrawerViewport()) setOrderDrawer(false);
        updateMobileOrderBar();
    });
})();

/* ---------- Chống sót: nhắc còn dòng bị khuất + nháy dòng vừa thêm ---------- */
function updateLinesMore() {
    const box = document.getElementById("orderLines");
    const bottom = box.scrollTop + box.clientHeight;
    let hidden = 0;
    box.querySelectorAll(".oline").forEach(el => {
        if (el.offsetTop + el.offsetHeight / 2 > bottom) hidden++;
    });
    const more = document.getElementById("linesMore");
    more.hidden = hidden === 0;
    document.getElementById("linesMoreText").textContent = "Còn " + hidden + " sản phẩm bên dưới";
}

// Cuộn tới dòng của lô vừa thêm và nháy nền vàng nhạt 0.8 giây
function flashLot(lot) {
    if (!currentOrder || !lot) return;
    const a = (currentOrder.allocations || []).find(x =>
        lot.lotId ? x.lotId === lot.lotId : x.lotCode === lot.lotCode);
    if (!a) return;
    const el = document.querySelector(`#orderLines .oline[data-lot-id="${a.lotId}"]`);
    if (!el) return;
    el.scrollIntoView({ block: "nearest", behavior: "smooth" });
    el.classList.remove("flash");
    void el.offsetWidth;
    el.classList.add("flash");
}

/* ---------- Sự kiện trong đơn ---------- */
function bindOrderEvents() {
    const linesBox = document.getElementById("orderLines");

    // Nút −, + của từng lô; nút X bỏ lô / bỏ dòng
    linesBox.addEventListener("click", e => {
        const button = e.target.closest("button[data-action]");
        if (!button || button.disabled || !currentOrder) return;
        const lineId = Number(button.dataset.lineId);

        if (button.dataset.action === "remove") {
            removeLine(lineId);
            return;
        }
        const lotId = Number(button.dataset.lotId);
        if (button.dataset.action === "lot-remove") {
            dropPendingQty(lineId + ":" + lotId);
            changeLotQty(lineId, lotId, 0);
            return;
        }
        if (button.dataset.action === "lot-minus") stepLotQty(lineId, lotId, -1);
        if (button.dataset.action === "lot-plus") stepLotQty(lineId, lotId, 1);
    });

    // Nhắc "Còn n sản phẩm bên dưới": cập nhật khi cuộn / đổi cỡ màn hình; bấm thì cuộn xuống cuối
    linesBox.addEventListener("scroll", updateLinesMore, { passive: true });
    window.addEventListener("resize", updateLinesMore);
    document.getElementById("linesMore").addEventListener("click", () => {
        linesBox.scrollTo({ top: linesBox.scrollHeight, behavior: "smooth" });
    });

    // 12/12 Xay tại quầy: chọn cỡ xay cho cả dòng nguyên hạt
    linesBox.addEventListener("change", async e => {
        if (!e.target.classList.contains("counter-grind")) return;
        const v = e.target.value;
        if (v && !confirm("Xay giúp khách? Túi đã xay tại quầy sẽ không nhận đổi trả.")) { renderOrder(); return; }
        try {
            saveOrder(await postOrder({ action: "counterGrind", invoiceId: currentOrder.invoice.salesInvoiceId,
                                        lineId: e.target.dataset.lineId, grindSizeId: v }));
            showOrderMessage(v ? "Đã ghi xay tại quầy. Nhắc khách: bột dùng trong 2 tuần, không nhận đổi trả." : "");
        } catch (error) {
            showOrderMessage(error.message, true);
            renderOrder();
        }
    });

    // Gõ số túi của lô rồi Enter / rời ô (0 = bỏ lô đó)
    linesBox.addEventListener("change", e => {
        if (!e.target.classList.contains("lot-qty-input")) return;
        const quantity = parseInt(e.target.value, 10);
        const lineId = Number(e.target.dataset.lineId), lotId = Number(e.target.dataset.lotId);
        dropPendingQty(lineId + ":" + lotId);
        if (isNaN(quantity) || quantity < 0) { renderOrder(); return; }
        const a = currentOrder.allocations.find(x => x.salesLineId === lineId && x.lotId === lotId);
        const max = maxOf(a);
        if (quantity > max) {
            e.target.value = max;
            showOrderMessage("Lô " + a.lotCode + " chỉ còn bán được " + max + " túi, đã đưa về " + max + ".", true);
            if (max === a.quantity) return;
            changeLotQty(lineId, lotId, max);
            return;
        }
        changeLotQty(lineId, lotId, quantity);
    });

    // Đơn mới: để đơn hiện tại ở trạng thái chờ (vẫn nằm ở tab đơn chờ), bắt đầu đơn trống
    document.getElementById("btnNewOrder").addEventListener("click", () => {
        document.getElementById("cashGiven").value = "";
        saveOrder(null);
        showOrderMessage("");
        loadOverview();                  // cập nhật số đơn chờ
    });

    // Bấm tab đơn chờ: chuyển sang đơn đó
    document.getElementById("draftTabs").addEventListener("click", e => {
        const tab = e.target.closest("button[data-id]");
        if (!tab || tab.classList.contains("active")) return;
        if (tab.dataset.id === "new") document.getElementById("btnNewOrder").click();
        else openPendingOrder(Number(tab.dataset.id));
    });
}

/* =====================================================================
   THU TIỀN MẶT + XÁC NHẬN ĐƠN (138, 140, 142, 143) · HỦY ĐƠN (135)
   IN HÓA ĐƠN (145, 146) · CHỈ SỐ TRONG NGÀY
   ===================================================================== */

let storeInfo = {};          // thông tin in hóa đơn (system_settings invoice.*)
let lastConfirmed = null;    // đơn vừa xác nhận: {order, cashGiven, change, transfer} -> hộp thoại + in hóa đơn
                             // transfer = true: SePay chuyển dư, cashGiven = số khách chuyển, change = thối tiền mặt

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

/* ---------- Số đơn chờ + trạng thái SePay + thông tin cửa hàng ---------- */
async function loadOverview() {
    try {
        const data = await getJson(API_ORDER + "?action=overview");
        loadDraftTabs();                 // đơn chờ có thể đổi ở máy khác
        storeInfo = data;
        updatePayUI();
    } catch (error) {
        console.error("Không tải được chỉ số:", error);
    }
}

/* ---------- Khu thanh toán: bật/tắt nút, tiền thối ----------
   Nút Tiền mặt 2 bước: bấm lần 1 mở ô "Khách đưa"; đủ tiền thì nút thành "Xác nhận" (hoặc Enter).
   Đơn đã thu đủ (SePay...) thì nút là "Xác nhận đơn", không cần nhập tiền. */
function cashOpen() {
    return !document.getElementById("cashPanel").hidden;
}

function openCash(open) {
    const panel = document.getElementById("cashPanel");
    panel.hidden = !open;
    if (!open) document.getElementById("cashGiven").value = "";
    updatePayUI();
    if (open) document.getElementById("cashGiven").focus();
}

function updatePayUI() {
    const hasLines = currentOrder && currentOrder.lines.length > 0;
    const due = dueAmount();
    if (cashOpen() && (!hasLines || due <= 0)) {
        document.getElementById("cashPanel").hidden = true;      // đơn đổi / đã thu đủ -> đóng ô tiền mặt
        document.getElementById("cashGiven").value = "";
    }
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
    const btnReserve = document.getElementById("btnReserve");          // 12/12 giữ hàng (đang tạm tắt)
    if (btnReserve) btnReserve.disabled = !hasLines || !currentOrder
        || currentOrder.invoice.paymentStatus !== "UNPAID";
        const sepayOff = storeInfo.sepayActive === false;
    document.getElementById("btnSepay").disabled = !hasLines || due <= 0 || sepayOff;
    document.getElementById("btnSepay").title = sepayOff ? "SePay đang tắt (trang Cấu hình)" : "";
    const confirmBtn = document.getElementById("btnConfirm");
    const confirmText = document.getElementById("btnConfirmText");
    if (hasLines && due <= 0) {
        confirmText.textContent = "Xác nhận đơn";
        confirmBtn.disabled = false;
    } else if (cashOpen()) {
        confirmText.textContent = "Xác nhận";
        confirmBtn.disabled = given < due;
    } else {
        confirmText.textContent = "Tiền mặt";
        confirmBtn.disabled = !hasLines;
    }
    confirmBtn.classList.toggle("is-confirm", hasLines && (due <= 0 || cashOpen()));
}

/* ---------- Xác nhận đơn ---------- */
async function confirmOrder() {
    await settlePendingQty();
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
        // Đơn đổi rẻ hơn: phần hàng trả chưa cấn trừ hết -> chưa ghi hoàn, đóng hộp thì sang làm phiếu chi tiền mặt
        const back = Number(order.exchangeCashBack || 0);
        lastConfirmed = { order: order, cashGiven: due > 0 ? given : 0, change: due > 0 ? given - due : 0, back: back };

        document.getElementById("cashGiven").value = "";
        document.getElementById("cashPanel").hidden = true;
        saveOrder(null);                         // đơn đã đóng -> khung đơn trở về trống
        showOrderMessage("");
        showConfirmModal();
        loadProducts();                          // tồn đã đổi
        loadOverview();                          // số đơn chờ đã đổi
    } catch (error) {
        showOrderMessage(error.message);
        updatePayUI();
    }
}

function showConfirmModal() {
    const { order, cashGiven, change, transfer } = lastConfirmed;
    document.querySelector("#confirmCashRow span").textContent = transfer ? "Khách chuyển" : "Khách đưa";
    document.querySelector("#confirmChangeRow span").textContent = transfer ? "Thối tiền mặt" : "Tiền thối lại";
    document.getElementById("confirmTitle").innerHTML =
        '<i class="bi bi-check-circle-fill text-success"></i> Đã xác nhận đơn ' + esc(order.invoice.invoiceNo);
    document.getElementById("confirmTotal").textContent = money(order.invoice.netAmount ?? order.invoice.totalAmount);
    // Đơn đổi: tách số cấn trừ từ hàng hoàn và số khách thực trả
    const credit = order.payments
        .filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE" && p.methodCode === "EXCHANGE_CREDIT")
        .reduce((t, p) => t + Number(p.amount), 0);
    document.getElementById("confirmCreditRow").style.display = credit > 0 ? "" : "none";
    document.getElementById("confirmDueRow").style.display = credit > 0 ? "" : "none";
    document.getElementById("confirmCredit").textContent = "−" + money(credit);
    document.getElementById("confirmDue").textContent = money(Math.max(0, Number(order.invoice.netAmount ?? order.invoice.totalAmount) - credit));
    document.getElementById("confirmCash").textContent = money(cashGiven);
    document.getElementById("confirmChange").textContent = money(change);
    document.getElementById("confirmMethod").textContent = order.payments
        .filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE")
        .map(p => p.methodName).join(" + ");
    document.getElementById("confirmCashRow").style.display = cashGiven > 0 ? "" : "none";
    const backBtn = document.querySelector('#modal-xac-nhan .modal-actions a.btn-primary');
    backBtn.innerHTML = order.invoice.exchangeInvoiceId
        ? '<i class="bi bi-arrow-left-right"></i> Về đổi / trả' : '<i class="bi bi-plus-lg"></i> Đơn mới';
    document.getElementById("confirmChangeRow").style.display = cashGiven > 0 || change > 0 ? "" : "none";
    const back = Number(lastConfirmed.back || 0);
    document.getElementById("confirmBackNote").hidden = !(back > 0);
    document.getElementById("confirmBack").textContent = money(back);
    if (back > 0) backBtn.innerHTML = '<i class="bi bi-receipt"></i> Làm phiếu chi ' + money(back);

    const rows = order.allocations.map(a => `
        <tr>
          <td>${esc(itemName(a.variantName, a.weightG))}</td>
          <td>${esc(a.grindName || (a.wholeBean ? "Nguyên hạt" : "Xay sẵn"))}</td>
          <td class="mono">${esc(a.lotCode)}</td>
          <td class="num">${new Date(a.expiryDate).toLocaleDateString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric" })}</td>
          <td class="num">${a.quantity}</td>
        </tr>`).join("");
    document.getElementById("confirmLots").innerHTML = `
        <table class="table table-sm confirm-lots">
          <thead><tr><th>Hàng</th><th>Loại</th><th>Lô</th><th class="num">Hạn dùng</th><th class="num">SL</th></tr></thead>
          <tbody>${rows}</tbody>
        </table>`;

    // Khách thành viên: còn gắn được trong 10 phút sau xác nhận
    posCustomer.render(document.getElementById("confirmCustomer"), order.invoice.salesInvoiceId);

    location.hash = "#modal-xac-nhan";
}

/* ---------- 12/12 Giữ hàng cho khách ----------
   Đơn chờ chuyển sang "giữ hàng": lô vẫn giữ, không chiếm tab, quá giờ giữ thì tự hủy.
   Khách đến lấy: mở từ danh sách Giữ -> thành đơn chờ thường rồi thu tiền như mọi đơn. */
function localInput(d) {
    const p = n => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}T${p(d.getHours())}:${p(d.getMinutes())}`;
}

function openReserveModal(prefill) {
    if (!currentOrder) return;
    const inv = currentOrder.invoice;
    const pre = prefill && prefill.phone !== undefined ? prefill : {};
    document.getElementById("reserveTitle").textContent = "Giữ hàng đơn " + inv.invoiceNo;
    document.getElementById("reservePhone").value = pre.phone || inv.reservePhone || "";
    document.getElementById("reserveName").value = inv.reserveName || "";
    document.getElementById("reserveNote").value = pre.note || inv.reserveNote || "";
    const until = new Date();
    until.setHours(until.getHours() + 4, 0, 0, 0);                        // mặc định giữ khoảng 4 giờ
    document.getElementById("reserveUntil").value = pre.pickup || localInput(until);
    document.getElementById("reserveMsg").style.display = "none";
    location.hash = "#modal-giu";
}

async function doReserve() {
    if (!currentOrder) return;
    const btn = document.getElementById("btnDoReserve");
    btn.disabled = true;
    try {
        await postOrder({
            action: "reserve",
            invoiceId: currentOrder.invoice.salesInvoiceId,
            phone: document.getElementById("reservePhone").value.trim(),
            name: document.getElementById("reserveName").value.trim(),
            until: document.getElementById("reserveUntil").value,
            note: document.getElementById("reserveNote").value.trim()
        });
        saveOrder(null);                     // đơn rời tab, quầy lập đơn mới
        loadDraftTabs();
        location.hash = "#ban-hang";
        showOrderMessage("Đã giữ hàng. Xem lại ở nút Giữ trên đầu đơn.");
    } catch (error) {
        const box = document.getElementById("reserveMsg");
        box.textContent = error.message;
        box.style.display = "block";
    } finally {
        btn.disabled = false;
    }
}

/* 12/12 Dán tin khách: đọc thành giỏ nháp (AI nếu có cấu hình, không thì đối chiếu tên), xem lại rồi thêm */
let pasted = null;

function openPasteModal() {
    document.getElementById("pasteText").value = "";
    document.getElementById("pasteResult").innerHTML = "";
    document.getElementById("pasteMsg").style.display = "none";
    document.getElementById("btnPasteAdd").disabled = true;
    pasted = null;
    location.hash = "#modal-dan-tin";
    setTimeout(() => document.getElementById("pasteText").focus(), 50);
}

async function parsePastedMessage() {
    const btn = document.getElementById("btnParseMsg");
    const msg = document.getElementById("pasteMsg");
    msg.style.display = "none";
    btn.disabled = true;
    try {
        pasted = await postOrder({ action: "parseMessage", text: document.getElementById("pasteText").value });
        const fmt = v => v ? new Date(v).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit" }) : "";
        document.getElementById("pasteResult").innerHTML = (pasted.items.length ? `
            <table class="table table-sm align-middle">
              <thead><tr><th></th><th>Hàng</th><th class="num">Giá</th><th class="num">Còn</th><th class="num">Số túi</th></tr></thead>
              <tbody>${pasted.items.map((it, i) => `<tr>
                <td><input type="checkbox" class="form-check-input" data-i="${i}" checked></td>
                <td>${esc(it.label)}</td><td class="num">${money(it.price)}</td><td class="num">${it.available}</td>
                <td class="num"><input type="number" class="form-control form-control-sm text-end" style="width:70px" min="1" max="20" value="${it.qty}" data-q="${i}"></td>
              </tr>`).join("")}</tbody></table>`
            : '<div class="order-empty">Không nhận ra sản phẩm nào đang bán trong tin này</div>')
            + `<div class="hint">${pasted.engine === "AI" ? "Đọc bằng AI" : "Đọc bằng đối chiếu tên sản phẩm"}`
            + (pasted.phone ? ` · SĐT ${esc(pasted.phone)}` : "")
            + (pasted.pickup ? ` · Lấy lúc ${fmt(pasted.pickup)}` : "")
            + (pasted.notFound.length ? `<br>Chưa nhận ra: ${pasted.notFound.map(esc).join("; ")}` : "") + "</div>";
        document.getElementById("btnPasteAdd").disabled = !pasted.items.length;
    } catch (error) {
        msg.textContent = error.message;
        msg.style.display = "block";
    } finally {
        btn.disabled = false;
    }
}

async function addPastedItems() {
    if (!pasted) return;
    const items = [];
    document.querySelectorAll("#pasteResult input[data-i]").forEach(box => {
        if (!box.checked) return;
        const it = pasted.items[Number(box.dataset.i)];
        const qty = Number(document.querySelector(`#pasteResult input[data-q="${box.dataset.i}"]`).value) || 1;
        items.push(`${it.variantId}:${it.weightG}:${qty}`);
    });
    const msg = document.getElementById("pasteMsg");
    if (!items.length) { msg.textContent = "Chọn ít nhất 1 dòng hàng"; msg.style.display = "block"; return; }
    const btn = document.getElementById("btnPasteAdd");
    btn.disabled = true;
    try {
        if (!currentOrder) saveOrder(await postOrder({ action: "create" }));
        const order = await postOrder({ action: "addItems", invoiceId: currentOrder.invoice.salesInvoiceId, items: items.join(",") });
        saveOrder(order);
        syncNow();
        openReserveModal({ phone: pasted.phone || "", pickup: pasted.pickup || "", note: "Khách nhắn tin đặt" });
    } catch (error) {
        msg.textContent = error.message;
        msg.style.display = "block";
    } finally {
        btn.disabled = false;
    }
}

async function openReserveList() {
    location.hash = "#modal-ds-giu";
    const box = document.getElementById("reserveList");
    const msg = document.getElementById("reserveListMsg");
    msg.style.display = "none";
    box.innerHTML = '<div class="hint">Đang tải…</div>';
    try {
        const list = await getJson(API_ORDER + "?action=reservations");
        const fmt = v => new Date(v).toLocaleString("vi-VN", { hour: "2-digit", minute: "2-digit", day: "2-digit", month: "2-digit" });
        box.innerHTML = list.length ? `<table class="table table-sm align-middle">
            <thead><tr><th>Đơn</th><th>Khách</th><th>Hàng</th><th class="num">Tiền</th><th>Giữ đến</th><th></th></tr></thead>
            <tbody>${list.map(r => {
                const late = new Date(r.reservedUntil).getTime() - Date.now() < 60 * 60 * 1000;
                return `<tr data-id="${r.salesInvoiceId}">
                  <td><b>${esc(r.invoiceNo)}</b><div class="hint">${r.reserveSource === "MEMBER" ? "Khách tự đặt" : "Quầy lập"}</div></td>
                  <td>${esc(r.reserveName || "")}<div class="mono">${esc(r.reservePhone || "")}</div>
                      ${r.reserveNote ? `<div class="hint">${esc(r.reserveNote)}</div>` : ""}</td>
                  <td>${esc(r.items || "")}</td>
                  <td class="num">${money(r.amount)}</td>
                  <td class="${late ? "text-danger fw-bold" : ""}">${fmt(r.reservedUntil)}</td>
                  <td class="text-nowrap">
                    <button type="button" class="btn btn-sm btn-primary" data-act="pickup"><i class="bi bi-bag-check"></i> Khách đến lấy</button>
                    <button type="button" class="btn btn-sm" data-act="drop" title="Hủy đơn giữ, nhả hàng"><i class="bi bi-x-lg"></i></button>
                  </td></tr>`;
            }).join("")}</tbody></table>`
            : '<div class="order-empty">Không có đơn nào đang giữ hàng</div>';
        document.getElementById("reserveCount").textContent = list.length;
    } catch (error) {
        box.innerHTML = "";
        msg.textContent = error.message;
        msg.style.display = "block";
    }
}

async function onReserveListClick(e) {
    const btn = e.target.closest("button[data-act]");
    if (!btn) return;
    const id = Number(btn.closest("tr").dataset.id);
    const msg = document.getElementById("reserveListMsg");
    btn.disabled = true;
    try {
        if (btn.dataset.act === "pickup") {
            const order = await postOrder({ action: "unreserve", invoiceId: id });
            document.getElementById("cashGiven").value = "";
            saveOrder(order);
            loadDraftTabs();
            location.hash = "#ban-hang";
            showOrderMessage("");
        } else {
            if (!confirm("Hủy đơn giữ này và nhả hàng?")) { btn.disabled = false; return; }
            await postOrder({ action: "cancel", invoiceId: id, reason: "Khách không lấy hàng đã giữ" });
            syncNow();
            openReserveList();
        }
    } catch (error) {
        msg.textContent = error.message;
        msg.style.display = "block";
        btn.disabled = false;
    }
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
        syncNow();                           // nhả lô đơn vừa hủy
    } catch (error) {
        const box = document.getElementById("cancelMsg");
        box.textContent = error.message;
        box.style.display = "block";
    }
}


/* ---------- In hóa đơn (khổ 80mm) ---------- */
function billMoney(value) {
    return Number(value).toLocaleString("vi-VN");
}

function billRow(label, value, cls) {
    return `<div class="bill-kv ${cls || ""}"><span>${label}</span><span>${value}</span></div>`;
}

function showBill() {
    if (!lastConfirmed) return;
    const { order, cashGiven, change, transfer } = lastConfirmed;
    const inv = order.invoice;
    const now = new Date();

    document.getElementById("billStore").textContent = (storeInfo.storeName || "").toUpperCase();
    document.getElementById("billAddress").textContent = storeInfo.address || "";
    document.getElementById("billPhone").textContent = storeInfo.phone ? "ĐT: " + storeInfo.phone : "";
    document.getElementById("billMeta").innerHTML =
        billRow("Số HĐ", esc(inv.invoiceNo))
        + billRow("Ngày", now.toLocaleDateString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric" })
                  + " " + now.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" }))
        + billRow("Thu ngân", esc(inv.createdOperatorName
            ? (inv.createdOperatorCode ? inv.createdOperatorCode + " · " : "") + inv.createdOperatorName
            : inv.cashierName || ""));

    // Mỗi hàng 2 dòng: tên đủ chiều ngang; dòng dưới: loại xay · SL · thành tiền
    document.getElementById("billItems").innerHTML = order.lines.map(l => `
        <tr class="bill-item-name"><td colspan="3">${esc(itemName(l.variantName, l.weightG))}</td></tr>
        <tr class="bill-item-nums">
          <td>${esc(l.grindName || (l.wholeBean ? "Nguyên hạt" : "Xay sẵn"))}${l.counterGrindName ? ", xay tại quầy: " + esc(l.counterGrindName) : ""}${l.markdownPct ? " · giá xả -" + l.markdownPct + "%" : ""}</td>
          <td class="r">${l.quantity}</td>
          <td class="r">${billMoney(l.lineAmount)}</td>
        </tr>`).join("");

    const bags = order.lines.reduce((n, l) => n + l.quantity, 0);
    const paid = order.payments.filter(p => p.status === "SUCCESS" && p.paymentKind === "CHARGE");
    document.getElementById("billSums").innerHTML =
        billRow("Tổng số lượng", bags)
        + (Number(inv.discountAmount) > 0 || Number(inv.discountReclaim) > 0
            ? billRow("Tiền hàng", billMoney(inv.totalAmount))
              + (Number(inv.discountAmount) > 0 ? billRow("Giảm giá" + (inv.voucherCode ? " (" + esc(inv.voucherCode) + ")" : ""), "−" + billMoney(inv.discountAmount)) : "")
              + (Number(inv.discountReclaim) > 0 ? billRow("Thu lại ưu đãi", billMoney(inv.discountReclaim)) : "")
            : "")
        + billRow("TỔNG CỘNG", billMoney(inv.netAmount ?? inv.totalAmount), "bill-total")
        + paid.map(p => billRow(esc(p.methodName), billMoney(p.amount))).join("")
        + (cashGiven > 0 ? billRow(transfer ? "Khách chuyển" : "Khách đưa", billMoney(cashGiven)) : "")
        + (cashGiven > 0 || change > 0 ? billRow("Tiền thối", billMoney(change)) : "");

    const exNote = inv.exchangeReturnId
        ? `<div>Đơn đổi hàng, phiếu ${esc(inv.exchangeReturnNo)}, đơn gốc ${esc(inv.exchangeInvoiceNo)}.`
          + (inv.exchangeStatus === "PENDING" ? " Tiền hàng trả hoàn sau khi cửa hàng duyệt.</div>" : "</div>")
        : "";
    // 12/12 Công thức pha: nhân viên đã hỏi khách pha bằng gì thì in tỉ lệ, nhiệt độ, thời gian, cỡ xay
    const brew = filter.brewMethodId && brewMethods.find(x => String(x.id) === String(filter.brewMethodId));
    const brewNote = brew ? `<div class="bill-brew"><b>Gợi ý pha ${esc(brew.name)}:</b> ${esc(brew.detail || "")}</div>` : "";
    // 12/12 Xay tại quầy: nhắc bảo quản + không đổi trả
    const groundNote = order.lines.some(l => l.counterGrindName)
        ? "<div><b>Cà phê đã xay tại quầy theo yêu cầu:</b> dùng trong 2 tuần, đóng kín túi. Hàng đã xay không nhận đổi trả.</div>" : "";
    document.getElementById("billFooter").innerHTML = exNote + brewNote + groundNote +
        (storeInfo.footerNote ? `<div>${esc(storeInfo.footerNote)}</div>` : "")
        + "<div>Quét mã QR trên túi để xem thông tin cà phê.</div>"
        + '<div class="bill-thanks">CẢM ƠN QUÝ KHÁCH, HẸN GẶP LẠI!</div>';
    posCustomer.billQr(inv.salesInvoiceId);      // đơn chưa có khách: in QR để khách tự lưu đơn

    location.hash = "#modal-bill";
}

async function printBill() {
    if (!lastConfirmed) return;
    try {
        await postOrder({ action: "printLog", invoiceId: lastConfirmed.order.invoice.salesInvoiceId });
    } catch (error) {
        console.error("Không ghi được nhật ký xuất hóa đơn:", error);
    }
    await posCustomer.whenReady();               // đợi ảnh QR nhận đơn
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
        cashInput.focus();                        // Enter để xác nhận luôn
    });

    // Nút Tiền mặt: lần 1 mở ô khách đưa, lần 2 xác nhận
    document.getElementById("btnConfirm").addEventListener("click", () => {
        if (dueAmount() > 0 && !cashOpen()) { openCash(true); return; }
        confirmOrder();
    });
    document.getElementById("btnCloseCash").addEventListener("click", () => openCash(false));
    // Chỉ nhận chữ số (và phím điều khiển); dán chữ thì bỏ ký tự không phải số ở sự kiện input
    cashInput.addEventListener("keydown", e => {
        if (e.ctrlKey || e.metaKey || e.altKey) return;
        if (e.key.length === 1 && !/[0-9]/.test(e.key)) e.preventDefault();
    });
    // Ô tiền mặt đang mở: gõ số bằng bàn phím ở bất kỳ đâu trên màn cũng vào ô Khách đưa
    document.addEventListener("keydown", e => {
        if (!cashOpen() || location.hash.startsWith("#modal") || e.ctrlKey || e.metaKey || e.altKey) return;
        if (!/^[0-9]$/.test(e.key) || e.target === cashInput) return;
        if (e.target.closest("input, select, textarea")) return;
        e.preventDefault();
        cashInput.focus();
        cashInput.value = (parseMoney(cashInput.value) * 10 + Number(e.key)).toLocaleString("vi-VN");
        updatePayUI();
    });
    cashInput.addEventListener("keydown", e => {
        if (e.key === "Enter") {
            e.preventDefault();
            if (!document.getElementById("btnConfirm").disabled) confirmOrder();
        }
    });
    // Esc: đóng ô tiền mặt (khi không mở hộp thoại nào)
    document.addEventListener("keydown", e => {
        if (e.key === "Escape" && cashOpen() && !location.hash.startsWith("#modal")) openCash(false);
    });
    document.getElementById("btnCancelOrder").addEventListener("click", openCancelModal);
    // 12/12 đặt giữ đơn: TẠM TẮT (nút đã comment trong pos.html), code giữ lại để phát triển sau
    document.getElementById("btnReserve")?.addEventListener("click", () => openReserveModal());
    document.getElementById("btnDoReserve")?.addEventListener("click", doReserve);
    document.getElementById("btnReservations")?.addEventListener("click", openReserveList);
    document.getElementById("btnPasteMsg")?.addEventListener("click", openPasteModal);
    document.getElementById("btnParseMsg")?.addEventListener("click", parsePastedMessage);
    document.getElementById("btnPasteAdd")?.addEventListener("click", addPastedItems);
    document.getElementById("reserveList")?.addEventListener("click", onReserveListClick);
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
    await settlePendingQty();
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
    setSepStatus("wait", "Đang chờ khách chuyển khoản");
    startSepayPolling();
    showSepayModal();
}

function fillSepayModal() {
    const p = sepPayment;
    document.getElementById("sepNo").textContent = p.invoiceNo;
    document.getElementById("sepAmount").textContent = money(p.amount);
    document.getElementById("sepTxn").textContent = p.txnRef;
    document.getElementById("sepQr").src = p.qrImage;
    document.getElementById("sepOpen").href = p.qrImage;
}

function showSepayModal() {
    location.hash = "#modal-sepay";
    tickSepay();
}

// kind: wait (đang chờ) | ok | fail
const SEP_ICONS = { wait: "bi-hourglass-split", ok: "bi-check-circle-fill", fail: "bi-exclamation-triangle-fill" };
function setSepStatus(kind, text) {
    const box = document.getElementById("sepStatus");
    box.className = "sepay-status is-" + kind;
    box.innerHTML = `<i class="bi ${SEP_ICONS[kind]}"></i><span>${esc(text)}</span>`;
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
        setSepStatus("fail", "Đơn quá hạn nên đã tự hủy, QR hết hiệu lực");
        return;
    }
    updateSepayButton("");
}

// Có QR đang chờ: nút Sepay sáng viền + hiện giờ còn lại; không có: quay về Tiền mặt
function updateSepayButton(time) {
    const btn = document.getElementById("btnSepay");
    const waiting = !!sepPayment;
    btn.classList.toggle("active", waiting);
    document.getElementById("btnSepayText").textContent = "Chuyển khoản";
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
    setSepStatus("wait", "Đang chờ khách chuyển khoản");
    startSepayPolling();
}

async function checkSepayStatus() {
    const payment = sepPayment;
    if (!payment) return;
    let status;
    try {
        status = await getJson(API_ORDER + "?action=paymentStatus&paymentId=" + payment.paymentId, true);
    } catch (error) {
        return;                                    // lỗi mạng tạm thời: lần sau hỏi lại
    }
    if (sepPayment !== payment) return;            // trong lúc hỏi đã tạo QR khác / đổi đơn

    if (status.invoiceStatus === "COMPLETED") {
        // Đã thu đủ và hệ thống đã xác nhận đơn (kể cả khi hộp thoại QR đang đóng)
        clearSepay();
        const order = await getJson(API_ORDER + "?id=" + status.salesInvoiceId);
        // Khách chuyển dư: hộp xác nhận hiện số khách chuyển + số phải thối tiền mặt
        const change = Number(status.changeAmount || 0);
        lastConfirmed = { order: order, cashGiven: change > 0 ? Number(status.transferred) : 0, change: change, transfer: change > 0 };
        saveOrder(null);
        showConfirmModal();
        loadProducts();
        loadOverview();
        } else if (status.paymentStatus === "SUCCESS") {
        // Đã nhận tiền chuyển khoản nhưng đơn chưa xác nhận: chuyển thiếu hoặc hết tồn
        clearSepay();
        const due = Number(status.due);
        if (due > 0) setSepStatus("fail", "Khách chuyển thiếu " + money(due) + ". Thu thêm tiền mặt rồi bấm Xác nhận đơn.");
        else setSepStatus("ok", "Đã nhận đủ tiền nhưng chưa xác nhận được đơn. Kiểm tra số lượng rồi bấm Xác nhận đơn.");
        saveOrder(await getJson(API_ORDER + "?id=" + status.salesInvoiceId));
        location.hash = "#modal-sepay";
    } else if (status.paymentStatus === "FAILED") {
        clearSepay();
        setSepStatus("fail", "Thanh toán không thành công hoặc QR đã bị đóng. Tạo lại QR hoặc thu tiền mặt.");
    } else if (status.paymentStatus === "CANCELLED") {
        clearSepay();
        setSepStatus("fail", "QR này đã bị hủy do đã tạo QR mới hoặc đơn bị hủy.");
    }
}

function bindSepayEvents() {
    document.getElementById("btnSepay").addEventListener("click", openSepay);
    document.getElementById("btnsepRenew").addEventListener("click", createSepay);
    // Đóng hộp thoại chỉ ẩn QR: vẫn hỏi trạng thái ngầm
}

/* =====================================================================
   MỞ ĐƠN CHỜ (bấm tab): đơn thành đơn đang lập, thêm/bớt hàng, thu tiền, xác nhận, hủy như bình thường
   ===================================================================== */

// Mở 1 đơn chờ thành đơn đang lập
async function openPendingOrder(id) {
    try {
        const order = await getJson(API_ORDER + "?id=" + id);
        if (order.invoice.orderStatus !== "DRAFT") {
            alert("Đơn " + order.invoice.invoiceNo + " đã được xác nhận hoặc hủy ở máy khác.");
            loadDraftTabs();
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

/* =====================================================================
   QUÉT MÃ LÔ: máy quét USB / camera
   Máy quét USB gõ cả mã rất nhanh rồi tự nhấn Enter -> đo tốc độ gõ để biết là quét hay gõ tay.
   Camera đọc QR rồi đưa mã vào đúng hàm xử lý như máy quét (scanned = true).
   Quét = có túi thật -> được bán vượt tồn (chủ duyệt sau). Gõ tay = không được vượt tồn.
   ===================================================================== */


function handleLotCode(code, scanned) {
    code = (code || "").trim();
    if (!code) return;
    addToOrder({ lotCode: code, scanned: scanned });
}

function bindScanEvents() {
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

/* =====================================================================
   ĐỒNG BỘ GIỮA CÁC QUẦY (3 giây)
   Hỏi "phiên bản" tồn kho + đơn chờ; khác lần trước thì tải lại ngầm: số còn bán, tab đơn chờ,
   và đơn đang mở (bị máy khác sửa / xác nhận / hủy, hoặc tự hủy khi quá hạn không thao tác).
   Chỉ để HIỂN THỊ: chặn bán trùng là việc của server (khóa lô khi thêm hàng).
   ===================================================================== */
const SYNC_MS = 5000;            // 08/12: 3s -> 5s, giảm tải server
let syncVersion = null;
let syncBusy = false;
let syncForce = false;

// Sau thao tác của chính quầy này: tải lại ngay, không chờ 3 giây
function syncNow() {
    syncTick(true);
}

async function syncTick(force) {
    if (force) syncForce = true;
    if (syncBusy) return;                                    // lần đang chạy xong sẽ chạy bù
    if (!syncForce && document.hidden) return;               // tab ẩn: thôi hỏi
    if (!syncForce && hasWantedQty()) return;                // đang bấm +/− chờ gửi: để lần sau
    syncBusy = true;
    try {
        const data = await getJson(API_PRODUCTS + "?action=version", true);
        const changed = data.version !== syncVersion;
        if (!changed && !syncForce) return;
        // Đang mở ô chọn lô: để lần sau, tránh danh sách bị vẽ lại dưới tay nhân viên
        if (!syncForce && document.activeElement && document.activeElement.closest("#productRows .lot-select")) return;
        const first = syncVersion === null;
        syncVersion = data.version;
        syncForce = false;
        if (first && !force) return;                         // lần đầu: trang vừa tải xong dữ liệu
        await loadProducts(true);
        loadDraftTabs();
        await runInOrder(checkCurrentOrder);
    } catch (error) {
        // mất mạng / màn khóa (423): lần sau hỏi lại
    } finally {
        syncBusy = false;
        if (syncForce) syncTick(false);
    }
}

// Đơn đang mở còn là đơn chờ không; máy khác sửa thì vẽ lại
async function checkCurrentOrder() {
    if (!currentOrder || currentOrder.invoice.orderStatus !== "DRAFT") return;
    if (hasWantedQty()) return;                                   // đang bấm −/+ dở: lần đồng bộ sau hỏi lại
    const id = currentOrder.invoice.salesInvoiceId;
    let order;
    try {
        order = await getJson(API_ORDER + "?id=" + id, true);
    } catch (error) {
        return;
    }
    if (!currentOrder || currentOrder.invoice.salesInvoiceId !== id) return;   // trong lúc hỏi đã đổi đơn
    if (order.invoice.orderStatus === "DRAFT") {
        if (JSON.stringify(order) !== JSON.stringify(currentOrder)) saveOrder(order);
        return;
    }
    if (sepPayment && sepPayment.invoiceId === id && order.invoice.orderStatus === "COMPLETED") return;  // màn QR tự xử lý
    saveOrder(null);
    showOrderMessage("Đơn " + order.invoice.invoiceNo + (order.invoice.orderStatus === "CANCELLED"
        ? " đã bị hủy (quá thời gian chờ hoặc hủy ở máy khác)."
        : " đã được xác nhận ở máy khác."), true);
}

/* ---------- Đơn đổi hàng: đóng hộp xác nhận / hóa đơn in -> quay về trang Đổi / trả, điền sẵn đơn gốc ---------- */
function bindExchangeReturn() {
    window.addEventListener("hashchange", () => {
        const inv = lastConfirmed && lastConfirmed.order.invoice;
        if (!inv || !inv.exchangeInvoiceId) return;
        if (location.hash === "#modal-xac-nhan" || location.hash === "#modal-bill") return;
        const id = inv.exchangeInvoiceId;
        const back = Number(lastConfirmed.back || 0);
        lastConfirmed = null;
        // Còn tiền hàng trả dư: sang hộp hoàn tiền mặt (in phiếu chi, khách ký, chụp ảnh), xong quay lại bán hàng
        location.href = back > 0 ? "doi-tra.html?refund=" + inv.exchangeReturnId + "&from=pos" : "doi-tra.html?invoice=" + id;
    });
}

/* ---------- Khởi động ---------- */
document.body.classList.add("cms-collapsed");
document.addEventListener("cms:user", () => {
    if (lastCards.length) renderRows();
});
document.addEventListener("DOMContentLoaded", async () => {
    document.body.classList.add("cms-collapsed");
    updateMobileOrderBar();
    bindFilters();
    bindOrderEvents();
    bindPayEvents();
    bindOverStock();
    bindExchangeReturn();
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
            bindScanEvents();
    try {
        await loadFilterOptions();
    } catch (error) {
        console.error("Không tải được bộ lọc:", error);
    }
    await loadProducts();
    syncTick(false);                     // lấy phiên bản đầu tiên
    setInterval(() => syncTick(false), SYNC_MS);
    setInterval(tickOrderTimer, 1000);
});
