// =====================================================================
// Danh mục phân loại & Nhà cung cấp - Lê Nguyễn Minh Hiếu (hieulnmth08470)
// Trang: pages/hieulnmth08470.html   |   API: Servlet /api/danh-muc/<ten-danh-muc> (trả JSON)
//
// Cấu trúc file:
//   1. Tiện ích (gọi API, chống chèn HTML, thông báo)
//   2. CATALOGS: khai báo từng danh mục (ô nhập, cột bảng, bộ lọc)
//   3. Màn hình danh sách + form thêm/sửa/xóa (dùng chung cho mọi danh mục)
//   4. Màn hình gán độ xay cho phương pháp pha
//   5. Điều hướng theo # trên địa chỉ
// =====================================================================

// Gốc địa chỉ API danh mục, VD ../../api/danh-muc/vung-trong
const API = "../../api/danh-muc/";

// ===================================================== 1. TIỆN ÍCH

// Viết tắt document.querySelector
const $ = (selector) => document.querySelector(selector);

/** Chống chèn HTML: mọi dữ liệu từ CSDL đều đi qua hàm này trước khi đưa vào innerHTML. */
// Thoát ký tự HTML để dữ liệu người dùng nhập không chạy thành mã (chống XSS)
function esc(value) {
    if (value === null || value === undefined) return "";
    return String(value)
        .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

/**
 * Gọi Servlet. GET: params nằm trên URL. POST: gửi dạng form (Servlet đọc bằng req.getParameter).
 * Trả về { status, body } - body là JSON Servlet trả về.
 */
// Gọi Servlet danh mục, trả về {status, body}
async function api(name, params = {}, method = "GET") {
    const query = new URLSearchParams();
    // Chỉ gửi các tham số có giá trị
    for (const [k, v] of Object.entries(params)) {
        if (v !== null && v !== undefined && v !== "") query.append(k, v);
    }
    let url = API + name;
    const options = { method, headers: {} };
    // GET: tham số nằm trên URL
    if (method === "GET") {
        if ([...query].length) url += "?" + query;
    } else {
        // POST: gửi dạng form để Servlet đọc bằng getParameter
        options.headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
        options.body = query;
    }
    try {
        // Gửi yêu cầu và đọc JSON; JSON hỏng thì tạo thông báo lỗi chung
        const res = await fetch(url, options);
        const body = await res.json().catch(() => ({ ok: false, message: "Máy chủ trả về dữ liệu không hợp lệ" }));
        return { status: res.status, body };
    } catch (e) {
        // Mất mạng / server tắt -> status 0
        return { status: 0, body: { ok: false, message: "Không kết nối được máy chủ" } };
    }
}

/** Gửi nguyên 1 thẻ <form> (kể cả ô ẩn) lên Servlet. */
// Đọc toàn bộ ô trong 1 form thành object, gộp thêm tham số extra
function formParams(form, extra = {}) {
    const params = {};
    // 12/12 ô chọn nhiều (cùng tên) gộp thành "1,3,4"
    for (const [k, v] of new FormData(form)) params[k] = k in params ? params[k] + "," + v : v;
    return Object.assign(params, extra);
}

// Thông báo được giữ lại để hiện sau khi đổi màn hình (VD sau khi lưu gán độ xay)
let flash = null;   // thông báo chờ hiện sau khi đổi màn hình

// Hiện hộp thông báo xanh (thành công) hoặc đỏ (lỗi)
function showAlert(type, message) {
    const box = $("#alert");
    box.className = "hl-alert " + (type === "success" ? "hl-alert-ok" : "hl-alert-err");
    box.textContent = message;
    box.hidden = false;
    box.scrollIntoView({ behavior: "smooth", block: "nearest" });
}

// Ẩn hộp thông báo
function hideAlert() {
    $("#alert").hidden = true;
}

/** Danh sách lựa chọn cho thẻ <select>: [{value, text}] */
// Sinh các thẻ option cho ô chọn, đánh dấu lựa chọn hiện tại
function optionsHtml(options, selected, placeholder) {
    let html = placeholder !== undefined ? `<option value="">${esc(placeholder)}</option>` : "";
    for (const o of options) {
        const sel = String(o.value) === String(selected ?? "") ? " selected" : "";
        html += `<option value="${esc(o.value)}"${sel}>${esc(o.text)}</option>`;
    }
    return html;
}

// Chữ xám nhạt
const muted = (text) => `<span class="hl-muted">${esc(text)}</span>`;
// Giá trị trống thì hiện dấu gạch
const dash = (value) => (value === null || value === undefined || value === "") ? muted("—") : esc(value);
// Tên in đậm, có ghi chú nhỏ phía dưới nếu có
const nameWithNote = (name, note) =>
    `<strong>${esc(name)}</strong>` + (note ? `<div class="hl-muted hl-clip">${esc(note)}</div>` : "");

// ===================================================== 2. KHAI BÁO DANH MỤC
//  fields : ô nhập trong form   (name trùng tên tham số Servlet đọc trong bind())
//  columns: cột bảng            (html(item, ctx) trả về nội dung ô; ctx = {data, index, used})
//  filters: ô lọc cạnh ô tìm kiếm

// Danh sách tỉnh cho ô chọn (lấy từ dữ liệu Servlet trả về)
// 13/12 tỉnh sau sáp nhập 2025: kèm tên tỉnh cũ để dễ tìm, VD "Lâm Đồng - gồm Đắk Nông, Bình Thuận"
const formerOf = (p) => (p.formerNames || "").split(",").map(x => x.trim()).filter(x => x && x !== p.provinceName).join(", ");
const provinceOptions = (data) => (data.provinces || []).map(p => ({ value: p.provinceId,
    text: p.provinceName + (formerOf(p) ? " - gồm " + formerOf(p) : "") }));
// Danh sách loài cho ô chọn
const speciesOptions = (data) => (data.speciesList || []).map(s => ({ value: s.speciesId, text: s.speciesName }));
// 2 trạng thái hợp tác của nhà cung cấp
const STATUS_OPTIONS = [{ value: "ACTIVE", text: "Đang hợp tác" }, { value: "INACTIVE", text: "Ngừng hợp tác" }];
// 13/12 Loại NCC (form thêm / sửa NCC)
const SUPPLIER_TYPE_OPTIONS = [{ value: "LOCAL", text: "Tại vùng" }, { value: "DISTRIBUTOR", text: "Trung gian" }];
// Ô Mô tả dùng chung cho nhiều danh mục
const descriptionField = { name: "description", label: "Mô tả", type: "textarea", span2: true };

// ===================================================== 12/12 THÔNG TIN ĐẶC TRƯNG + ẢNH HƯỞNG HƯƠNG VỊ
// Danh sách lựa chọn cố định (mã lưu trong CSDL -> chữ hiện ra)
const opts = (pairs) => pairs.map(([value, text]) => ({ value, text }));
const SHAPE = opts([["LONG_FLAT", "Dài, dẹt - kiểu Arabica"], ["ROUND_SMALL", "Tròn, nhỏ - kiểu Robusta"], ["LARGE_LONG", "To, dài - kiểu Liberica"], ["OTHER", "Khác"]]);
const LINEAGE = opts([["TYPICA", "Typica"], ["BOURBON", "Bourbon"], ["TIMOR_HYBRID", "Lai Timor - Catimor, Sarchimor"],
    ["LANDRACE", "Bản địa, hoang dã - Geisha..."], ["SELECTED", "Dòng chọn lọc - TR4, TR9..."], ["OTHER", "Khác"]]);
const QUALITY = opts([["HIGH", "Cao"], ["MEDIUM", "Trung bình"], ["LOW", "Thấp"]]);
const SOIL = opts([["BASALT", "Đất đỏ bazan"], ["FERALIT", "Đất feralit đỏ vàng"], ["GREY", "Đất xám"], ["ALLUVIAL", "Đất phù sa"], ["OTHER", "Khác"]]);
const PROCESS_GROUP = opts([["WASHED", "Ướt - Washed"], ["NATURAL", "Khô - Natural"], ["SEMI", "Bán ướt - Honey, Semi-washed"], ["CONTROLLED", "Lên men kiểm soát"]]);
const FERMENT = opts([["NONE", "Không lên men"], ["AEROBIC", "Hiếu khí, có oxy"], ["ANAEROBIC", "Yếm khí, thùng kín"],
    ["CARBONIC", "Ủ nguyên quả với CO2"], ["YEAST", "Cấy men chủ động"]]);
const MUCILAGE = opts([["NONE", "Bỏ hết"], ["LOW", "Ít - White, Yellow Honey"], ["MEDIUM", "Vừa - Honey"], ["HIGH", "Nhiều - Red Honey"],
    ["FULL", "Gần hết - Black Honey"], ["WHOLE_CHERRY", "Phơi cả quả"]]);
const PRESSURE = opts([["NONE", "Không"], ["MANUAL", "Ép tay"], ["STEAM", "Hơi nước"], ["PUMP", "Máy bơm 9 bar"]]);
const FILTER = opts([["PHIN", "Phin kim loại"], ["PAPER", "Giấy lọc"], ["METAL_MESH", "Lưới kim loại"], ["CLOTH", "Vải"], ["NONE", "Không lọc"]]);
const LEVEL = opts([["LOW", "Thấp"], ["MID", "Vừa"], ["HIGH", "Cao"]]);
const BODY_LEVEL = opts([["LOW", "Mỏng"], ["MID", "Vừa"], ["HIGH", "Dày"]]);
const MONTHS = Array.from({ length: 12 }, (_, i) => ({ value: i + 1, text: "Tháng " + (i + 1) }));
// Danh sách mức rang cho ô "Mức rang hợp" của phương pháp pha
const roastOptions = (data) => (data.roastLevels || []).map(r => ({ value: r.roastLevelId, text: r.roastName }));

// 6 tiêu chí điểm hương vị: [tên ô, chữ]
const CRITERIA = [["aroma", "Hương"], ["acidity", "Chua"], ["sweetness", "Ngọt"], ["bitterness", "Đắng"], ["body", "Thân"], ["aftertaste", "Hậu vị"]];

// Chữ của 1 mã trong danh sách lựa chọn
const textOf = (list, value) => (list.find(o => String(o.value) === String(value)) || {}).text || "";
// Tên các mục theo danh sách mã, VD loài chủ lực
const namesOf = (list, idKey, nameKey, ids) =>
    (ids || []).map(id => ((list || []).find(x => x[idKey] === id) || {})[nameKey]).filter(Boolean).join(", ");
// Khoảng "a–b đơn vị" (bỏ trống thì trả "")
function rangeText(a, b, unit) {
    const f = (x) => String(x).replace(".", ",");
    if (a == null && b == null) return "";
    if (a == null || b == null || String(a) === String(b)) return f(a ?? b) + unit;
    return f(a) + "–" + f(b) + unit;
}
// Số có dấu: +2, -1, 0
const signed = (n) => (n > 0 ? "+" : "") + n;

/** Ô bảng "Ảnh hưởng hương vị": các tiêu chí khác 0, hoặc nhãn Chưa khai báo / Trung tính. */
function flavorChips(fl, emptyText) {
    if (!fl) return emptyText ? muted(emptyText) : `<span class="hl-badge hl-badge-off">Chưa khai báo</span>`;
    const parts = CRITERIA.filter(([k]) => fl[k]).map(([k, label]) =>
        `<span class="hl-fl ${fl[k] > 0 ? "up" : "down"}">${label} ${signed(fl[k])}</span>`);
    return (parts.length ? parts.join("") : `<span class="hl-fl">Trung tính</span>`)
        + (fl.note ? `<div class="hl-muted hl-clip">${esc(fl.note)}</div>` : "");
}

/** Phần "Ảnh hưởng hương vị" trong form: 6 ô số -limit..+limit và ô lý do. */
function flavorFieldHtml(f, fl, required) {
    const v = fl || {};
    return `<div class="hl-field hl-span-2 hl-flavor-box" data-field="flavor">
        <span>${esc(f.label)}${required ? " <b>*</b>" : ""}</span>
        <small class="hl-hint">${esc(f.hint || `Cộng trừ từ -${f.limit} đến +${f.limit} so với điểm gốc 5 cho từng tiêu chí, 0 là không ảnh hưởng. Ghi lý do để người sau hiểu vì sao.`)}</small>
        <div class="hl-flavor-grid">
            ${CRITERIA.map(([k, label]) => `<label class="hl-flavor-cell" data-field="fl_${k}">
                <span>${label}</span>
                ${scoreSelect("fl_" + k, v[k], f.limit)}
                <small class="hl-err"></small></label>`).join("")}
        </div>
        <label class="hl-field" data-field="fl_note"><span>Lý do${required ? " <b>*</b>" : ""}</span>
            <input type="text" name="fl_note" maxlength="200" value="${esc(v.note)}" placeholder="VD: chua thanh, thơm hoa nhờ trồng cao" />
            <small class="hl-err"></small></label>
        <div class="hl-suggest" id="flavor-suggest" data-limit="${f.limit}"></div>
    </div>`;
}

/** Ô "từ - đến" (độ cao, nhiệt độ...): 2 ô số trên 1 dòng. */
function rangeFieldHtml(f, item) {
    const num = (name) => `<input type="number" name="${name}" id="f-${name}" min="${f.min}" max="${f.max}" step="${f.step || 1}" value="${esc(item[name])}" />`;
    return `<div class="hl-field ${f.span2 ? "hl-span-2" : ""}" data-field="${f.name}">
        <span>${esc(f.label)}</span>
        <div class="hl-range">${num(f.name)}<span>đến</span>${num(f.name2)}<span class="hl-unit">${esc(f.unit)}</span></div>
        ${f.hint ? `<small class="hl-hint">${esc(f.hint)}</small>` : ""}
        <small class="hl-err"></small>
        <span data-field="${f.name2}"><small class="hl-err"></small></span>
    </div>`;
}

/** Mùa thu hoạch: 2 ô chọn tháng. */
function monthRangeHtml(f, item) {
    const sel = (name) => `<select name="${name}" id="f-${name}">${optionsHtml(MONTHS, item[name], "--")}</select>`;
    return `<div class="hl-field" data-field="${f.name}"><span>${esc(f.label)}</span>
        <div class="hl-range">${sel(f.name)}<span>đến</span>${sel(f.name2)}</div>
        <small class="hl-err"></small><span data-field="${f.name2}"><small class="hl-err"></small></span></div>`;
}

/** Chọn nhiều (loài chủ lực, mức rang hợp): các ô tick dạng chip. */
function multiFieldHtml(f, item, data) {
    const chosen = new Set((item[f.name] || []).map(Number));
    const list = f.options(data);
    return `<div class="hl-field ${f.span2 ? "hl-span-2" : ""}" data-field="${f.name}"><span>${esc(f.label)}</span>
        <div class="hl-chips">${list.length ? list.map(o => `<label class="hl-chip ${chosen.has(Number(o.value)) ? "on" : ""}">
            <input type="checkbox" name="${f.name}" value="${esc(o.value)}" ${chosen.has(Number(o.value)) ? "checked" : ""} hidden />${esc(o.text)}</label>`).join("")
            : `<small class="hl-hint">Chưa có dữ liệu để chọn.</small>`}</div>
        ${f.hint ? `<small class="hl-hint">${esc(f.hint)}</small>` : ""}<small class="hl-err"></small></div>`;
}

/** Thời gian chiết: nhập theo giây / phút / giờ, gửi lên server dạng giây (2 ô ẩn). */
const DUR_UNITS = [[1, "giây"], [60, "phút"], [3600, "giờ"]];
function durationFieldHtml(f, item) {
    const a = item[f.name], b = item[f.name2];
    const top = Math.max(Number(a) || 0, Number(b) || 0);
    const unit = top >= 7200 ? 3600 : top >= 120 ? 60 : 1;
    const shown = (x) => x == null || x === "" ? "" : String(Math.round(x / unit * 10) / 10);
    return `<div class="hl-field" data-field="${f.name}"><span>${esc(f.label)}</span>
        <div class="hl-range hl-duration">
            <input type="number" min="0" step="any" data-dur="${f.name}" value="${shown(a)}" /><span>đến</span>
            <input type="number" min="0" step="any" data-dur="${f.name2}" value="${shown(b)}" />
            <select data-dur-unit>${DUR_UNITS.map(([s, t]) => `<option value="${s}" ${s === unit ? "selected" : ""}>${t}</option>`).join("")}</select>
        </div>
        <input type="hidden" name="${f.name}" value="${esc(a)}" /><input type="hidden" name="${f.name2}" value="${esc(b)}" />
        <small class="hl-err"></small><span data-field="${f.name2}"><small class="hl-err"></small></span></div>`;
}

/** Đổi số nhập theo đơn vị sang giây cho các ô ẩn (gọi khi gõ / đổi đơn vị). */
function syncDurations(root) {
    root.querySelectorAll(".hl-duration").forEach(box => {
        const unit = Number(box.querySelector("[data-dur-unit]").value);
        box.querySelectorAll("input[data-dur]").forEach(inp => {
            const hidden = box.parentElement.querySelector(`input[type=hidden][name="${inp.dataset.dur}"]`);
            hidden.value = inp.value === "" ? "" : String(Math.round(Number(inp.value) * unit));
        });
    });
}


// ===================================================== 13/12 BẢNG ĐIỂM THAM KHẢO + GỢI Ý TỰ TÍNH
// Mỗi ô thông tin đặc trưng có 1 bảng điểm (lưu ở CSDL, sửa được ở màn Bảng điểm, nút "Bảng điểm" trên mọi trang danh mục).
// Form khai báo đọc các bảng này: giá trị đang nhập rơi vào dòng nào thì lấy cộng trừ của dòng đó.
// Tổng các dòng (giữ trong biên -3..+3, vùng -2..+2) là gợi ý; bấm "Dùng gợi ý" để điền vào 6 ô, vẫn sửa tay được.

const num = (v) => v === "" || v == null ? null : Number(String(v).replace(",", "."));
// Trung bình 2 đầu khoảng (thiếu 1 đầu thì lấy đầu còn lại)
const mid = (a, b) => { a = num(a); b = num(b); return a == null && b == null ? null : ((a ?? b) + (b ?? a)) / 2; };
// Số kiểu Việt Nam: 1,5
const vn = (n) => String(Math.round(n * 10) / 10).replace(".", ",");

/**
 * Khai báo các bảng điểm: code = table_code trong CSDL, cat = danh mục dùng bảng.
 * Bảng theo khoảng số: unit + value(v) lấy số từ form. Bảng theo lựa chọn: codes + value(v) lấy mã.
 */
const SCORE_TABLES = [
    { code: "SPECIES_CAFFEINE", cat: "loai-ca-phe", title: "Bảng Caffeine", unit: "%", by: "Caffeine trung bình",
        value: (v) => mid(v.caffeineMinPct, v.caffeineMaxPct) },
    { code: "SPECIES_ALTITUDE", cat: "loai-ca-phe", title: "Bảng độ cao phù hợp", unit: " m", by: "Độ cao phù hợp trung bình",
        value: (v) => mid(v.altitudeMinM, v.altitudeMaxM) },
    { code: "SPECIES_SHAPE", cat: "loai-ca-phe", title: "Bảng hình dạng hạt", codes: SHAPE, by: "Hình dạng hạt", value: (v) => v.beanShape },
    { code: "VARIETY_LINEAGE", cat: "giong-ca-phe", title: "Bảng dòng gốc", codes: LINEAGE, by: "Dòng gốc", value: (v) => v.lineage },
    { code: "VARIETY_QUALITY", cat: "giong-ca-phe", title: "Bảng tiềm năng chất lượng", codes: QUALITY, by: "Tiềm năng chất lượng", value: (v) => v.qualityPotential },
    { code: "REGION_TEMP", cat: "vung-trong", title: "Bảng nhiệt độ", unit: "°C", by: "Nhiệt độ trung bình",
        value: (v) => mid(v.tempMinC, v.tempMaxC) },
    { code: "REGION_SOIL", cat: "vung-trong", title: "Bảng loại đất", codes: SOIL, by: "Loại đất", value: (v) => v.soilType },
    { code: "REGION_RAIN", cat: "vung-trong", title: "Bảng lượng mưa", unit: " mm/năm", by: "Lượng mưa", value: (v) => num(v.rainfallMm) },
    { code: "PROCESS_MUCILAGE", cat: "so-che", title: "Bảng lớp nhớt giữ lại", codes: MUCILAGE, by: "Lớp nhớt", value: (v) => v.mucilage },
    { code: "PROCESS_FERMENT", cat: "so-che", title: "Bảng kiểu lên men", codes: FERMENT, by: "Lên men", value: (v) => v.fermentation },
    { code: "PROCESS_FERMENT_HOURS", cat: "so-che", title: "Bảng thời gian lên men", unit: " giờ", by: "Lên men lâu nhất",
        value: (v) => num(v.fermentHoursMax) ?? num(v.fermentHoursMin) },
    { code: "PROCESS_DRYING_DAYS", cat: "so-che", title: "Bảng thời gian phơi", unit: " ngày", by: "Phơi lâu nhất",
        value: (v) => num(v.dryingDaysMax) ?? num(v.dryingDaysMin) },
    { code: "ROAST_END_TEMP", cat: "muc-rang", title: "Bảng nhiệt độ kết thúc rang", unit: "°C", by: "Nhiệt độ kết thúc trung bình",
        value: (v) => mid(v.endTempMinC, v.endTempMaxC) },
];

let scoreData = null;   // {rules, bands} tải từ /api/danh-muc/bang-diem, tải lại sau khi lưu
async function loadScoreData(force) {
    if (scoreData && !force) return scoreData;
    const { status, body } = await api("bang-diem");
    if (status !== 200) { showAlert("error", body.message); return null; }
    scoreData = body;
    return scoreData;
}
const rulesOf = (code) => (scoreData ? scoreData.rules : []).filter(r => r.table === code);

/** Chữ của khoảng [min, max): "dưới 0,7%", "0,7 đến dưới 1,1%", "từ 2%". */
function rangeLabel(r, unit) {
    if (r.min == null) return "Dưới " + vn(r.max) + unit;
    if (r.max == null) return "Từ " + vn(r.min) + unit;
    return vn(r.min) + " đến dưới " + vn(r.max) + unit;
}

/** Dòng bảng điểm khớp với giá trị đang nhập (null nếu chưa nhập / không dòng nào khớp). */
function matchRule(t, value) {
    if (value == null || value === "") return null;
    return rulesOf(t.code).find(r => t.codes ? r.code === value
        : (r.min == null || value >= Number(r.min)) && (r.max == null || value < Number(r.max))) || null;
}

/** Tính gợi ý từ form đang mở: {rows:[{text, d}], total} (total đã giữ trong biên). */
function computeSuggest(key, values, limit) {
    const rows = [];
    for (const t of SCORE_TABLES.filter(x => x.cat === key)) {
        const value = t.value(values);
        const r = matchRule(t, value);
        if (!r) continue;
        const shown = t.codes ? textOf(t.codes, value) : vn(value) + t.unit;
        const d = {};
        for (const [k] of CRITERIA) if (r[k]) d[k] = r[k];
        rows.push({ text: `${t.by} ${shown}: ${r.note || "trung tính"}`, d, table: t.title });
    }
    const total = {};
    for (const [k] of CRITERIA) {
        const sum = rows.reduce((s, r) => s + (r.d[k] || 0), 0);
        total[k] = Math.max(-limit, Math.min(limit, sum));
    }
    return { rows, total };
}

/** Vẽ khung "Gợi ý tự tính" dưới phần ảnh hưởng hương vị. */
function renderSuggest() {
    const box = document.getElementById("flavor-suggest");
    if (!box) return;
    const form = $("#item-form");
    const values = {};
    for (const [k, v] of new FormData(form)) values[k] = v;
    const limit = Number(box.dataset.limit);
    const { rows, total } = computeSuggest(state.key, values, limit);
    const chips = (d) => CRITERIA.filter(([k]) => d[k]).map(([k, label]) =>
        `<span class="hl-fl ${d[k] > 0 ? "up" : "down"}">${label} ${signed(d[k])}</span>`).join("") || `<span class="hl-fl">0</span>`;
    const link = `<a class="hl-link" href="#bang-diem?muc=${state.key}" target="_blank"><i class="bi bi-table"></i> Xem bảng điểm</a>`;
    if (!rows.length) {
        box.innerHTML = `<div class="hl-muted"><i class="bi bi-magic"></i> Điền các ô thông tin đặc trưng ở trên để hệ thống tự tính gợi ý cộng trừ theo bảng điểm. ${link}</div>`;
        return;
    }
    const same = CRITERIA.every(([k]) => Number(form.elements["fl_" + k].value || 0) === total[k]);
    box.innerHTML = `<div class="hl-suggest-head"><b><i class="bi bi-magic"></i> Gợi ý tự tính theo bảng điểm</b> ${link}
            ${same ? `<span class="hl-fl up">Đang dùng gợi ý</span>` : `<button type="button" class="hl-btn hl-btn-sm" id="use-suggest">Dùng gợi ý</button>`}</div>
        <table class="hl-suggest-table"><tbody>
            ${rows.map(r => `<tr><td>${esc(r.text)}<div class="hl-muted">${esc(r.table)}</div></td><td>${chips(r.d)}</td></tr>`).join("")}
            <tr class="is-total"><td><b>Cộng lại</b>${rows.length > 1 ? ` <span class="hl-muted">giữ trong khoảng -${limit} đến +${limit}</span>` : ""}</td><td>${chips(total)}</td></tr>
        </tbody></table>`;
    const btn = document.getElementById("use-suggest");
    if (btn) btn.addEventListener("click", () => {
        for (const [k] of CRITERIA) form.elements["fl_" + k].value = total[k];
        // Lý do: ghép các ý ngắn (phần sau dấu ":") của các dòng có cộng trừ
        const note = rows.filter(r => Object.keys(r.d).length).map(r => r.text.split(":").pop().trim()).join("; ");
        if (!form.elements.fl_note.value.trim()) form.elements.fl_note.value = note.slice(0, 200);
        renderSuggest();
    });
}

/** Ô chọn điểm -limit..+limit (dùng ô chọn thay ô số để số âm luôn hiện đúng "-1"). */
function scoreSelect(name, value, limit, cls) {
    const v = Number(value || 0);
    let html = "";
    for (let n = limit; n >= -limit; n--) html += `<option value="${n}" ${n === v ? "selected" : ""}>${signed(n)}</option>`;
    return `<select name="${name}" class="hl-score ${cls || ""}">${html}</select>`;
}

// Khai báo 8 danh mục: mỗi khóa là tên trên địa chỉ (#vung-trong) và tên API
// title/sub: tiêu đề, idKey/nameKey: tên thuộc tính mã và tên, fields: ô form, columns: cột bảng
const CATALOGS = {
    // UC18-UC21 Vùng trồng
    "vung-trong": {
        title: "Vùng trồng",
        sub: "Nơi trồng cà phê (Cầu Đất, Khe Sanh...) - dùng khi khai báo sản phẩm.",
        label: "vùng trồng", idKey: "regionId", nameKey: "regionName",
        search: "Tìm tên vùng trồng",
        // 12/12 Cách tính; 13/12 nút Bảng điểm (gồm cả bậc độ cao)
        howto: `<b>Cách tính điểm:</b> độ cao trung bình của vùng xếp vào một <b>bậc độ cao</b>, mỗi bậc có mức cộng trừ riêng
            (trồng càng cao, quả chín càng chậm nên chua sáng, thơm hơn). Vùng có thể thêm <b>điều chỉnh riêng</b> từ -2 đến +2
            cho nét đặc trưng, VD Cầu Đất sương mù thêm hương hoa. Nhiệt độ, loại đất, lượng mưa tra theo <b>Bảng điểm</b> để gợi ý điều chỉnh riêng.`,
        headExtra: `<a class="hl-btn" href="#bang-diem?muc=vung-trong"><i class="bi bi-table"></i> Bảng điểm</a>
            <a class="hl-btn" href="#thu-tinh"><i class="bi bi-calculator"></i> Thử tính điểm</a>`,
        // Bộ lọc theo tỉnh
        filters: [{ name: "provinceId", all: "Tất cả tỉnh/thành", options: provinceOptions }],
        fields: [
            { type: "section", label: "Thông tin chung" },
            { name: "provinceId", label: "Tỉnh/thành", type: "select", required: true, options: provinceOptions, placeholder: "-- Chọn tỉnh/thành --" },
            { name: "regionName", label: "Tên vùng trồng", required: true, max: 200, placeholder: "VD: Cầu Đất" },
            { type: "section", label: "Thông tin đặc trưng" },
            { type: "range", name: "altitudeMinM", name2: "altitudeMaxM", label: "Độ cao", unit: "m", min: 0, max: 9000, hint: "Dùng để xếp bậc độ cao tính điểm." },
            { name: "soilType", label: "Loại đất", type: "select", options: () => SOIL, placeholder: "-- Chọn loại đất --" },
            { type: "range", name: "tempMinC", name2: "tempMaxC", label: "Nhiệt độ trung bình", unit: "°C", min: -10, max: 50, step: "0.1" },
            { name: "rainfallMm", label: "Lượng mưa mm/năm", type: "number", min: 0, max: 10000, placeholder: "VD: 1800" },
            { type: "monthRange", name: "harvestFromMonth", name2: "harvestToMonth", label: "Mùa thu hoạch" },
            { type: "multi", name: "mainSpeciesIds", label: "Loài chủ lực", span2: true, options: speciesOptions },
            { name: "soil", label: "Ghi chú thổ nhưỡng", type: "textarea", rows: 2, placeholder: "VD: Đất đỏ bazan tơi xốp" },
            { name: "climate", label: "Ghi chú khí hậu", type: "textarea", rows: 2, placeholder: "VD: Mát quanh năm, sương mù buổi sáng" },
            descriptionField,
            { type: "flavor", label: "Điều chỉnh riêng của vùng", limit: 2,
              hint: "Không bắt buộc. Để trống cả 6 ô nếu vùng không có nét riêng, điểm chỉ tính theo bậc độ cao." },
        ],
        columns: [
            // Các cột của bảng danh sách vùng trồng
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Vùng trồng", html: r => nameWithNote(r.regionName, r.description) },
            // [Giao diện mới] tỉnh hiện dạng nhãn
            { title: "Tỉnh/thành", html: (r, c) => `<span class="hl-chip-sm">${esc((c.data.provinces || []).find(p => p.provinceId === r.provinceId)?.provinceName)}</span>` },
            // Cột độ cao: hiện khoảng thấp - cao, hoặc chỉ 1 đầu
            {
                title: "Độ cao (m)", cls: "hl-tnum", html: r => {   // [Quy chuẩn giao diện] số thẳng cột
                    const lo = r.altitudeMinM, hi = r.altitudeMaxM;
                    // [Giao diện mới] độ cao hiện dạng nhãn "▲ 450 – 650 m"
                    if (lo != null && hi != null) return `<span class="hl-alt">▲ ${lo} – ${hi} m</span>`;
                    if (lo != null) return `<span class="hl-alt">▲ từ ${lo} m</span>`;
                    if (hi != null) return `<span class="hl-alt">▲ đến ${hi} m</span>`;
                    return muted("—");
                }
            },
            // 12/12 thông tin đặc trưng có cấu trúc
            {
                title: "Đất · khí hậu · mùa vụ", cls: "hl-muted", html: (r, c) => [
                    textOf(SOIL, c.ex.soilType), rangeText(c.ex.tempMinC, c.ex.tempMaxC, "°C"),
                    c.ex.rainfallMm != null ? c.ex.rainfallMm + " mm/năm" : "",
                    c.ex.harvestFromMonth ? "thu hoạch T" + c.ex.harvestFromMonth + (c.ex.harvestToMonth ? "–T" + c.ex.harvestToMonth : "") : "",
                    namesOf(c.data.speciesList, "speciesId", "speciesName", c.ex.mainSpeciesIds)].filter(Boolean).map(esc).join(" · ") || "—"
            },
            { title: "Điều chỉnh riêng", raw: true, html: (r, c) => flavorChips(c.fl, "Không có") },
            // c.used = số sản phẩm đang dùng (từ usage)
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        // Câu hiện khi rê chuột vào nút Xóa bị khóa
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC22-UC25 Loài cà phê
    "loai-ca-phe": {
        title: "Loài cà phê",
        sub: "Arabica, Robusta, Liberica, Excelsa... Mỗi loài gồm nhiều giống.",
        label: "loài cà phê", idKey: "speciesId", nameKey: "speciesName",
        search: "Tìm tên loài",
        howto: `<b>Cách tính điểm:</b> mỗi loài cộng trừ từ -3 đến +3 cho 6 tiêu chí so với điểm gốc 5. Đây là phần lớn nhất của điểm,
            VD Arabica thơm, chua thanh: +2 Hương, +2 Chua; Robusta đắng, thân dày: +2 Đắng, +2 Thân.
            <b>Độ cao phù hợp</b> dùng để cảnh báo khi tạo sản phẩm ở vùng lệch độ cao.`,
        headExtra: `<a class="hl-btn" href="#bang-diem?muc=loai-ca-phe"><i class="bi bi-table"></i> Bảng điểm</a>
            <a class="hl-btn" href="#thu-tinh"><i class="bi bi-calculator"></i> Thử tính điểm</a>`,
        fields: [
            { type: "section", label: "Thông tin chung" },
            { name: "speciesName", label: "Tên loài", required: true, max: 200, placeholder: "VD: Arabica" },
            { name: "beanShape", label: "Hình dạng hạt", type: "select", options: () => SHAPE, placeholder: "-- Chọn --" },
            { type: "section", label: "Thông tin đặc trưng" },
            { type: "range", name: "caffeineMinPct", name2: "caffeineMaxPct", label: "Caffeine % khối lượng hạt", unit: "%", min: 0, max: 5, step: "0.1", hint: "VD Arabica 1,2–1,5; Robusta 2,2–2,7." },
            { type: "range", name: "altitudeMinM", name2: "altitudeMaxM", label: "Độ cao phù hợp", unit: "m", min: 0, max: 9000 },
            descriptionField,
            { type: "flavor", label: "Ảnh hưởng hương vị", limit: 3 },
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Tên loài", html: r => nameWithNote(r.speciesName, r.description) },
            {
                title: "Caffeine · độ cao", cls: "hl-muted", html: (r, c) => [rangeText(c.ex.caffeineMinPct, c.ex.caffeineMaxPct, "% caffeine"),
                    rangeText(c.ex.altitudeMinM, c.ex.altitudeMaxM, " m"), textOf(SHAPE, c.ex.beanShape)].filter(Boolean).map(esc).join(" · ") || "—"
            },
            { title: "Ảnh hưởng hương vị", raw: true, html: (r, c) => flavorChips(c.fl) },
            // Số giống là link mở tab Giống, lọc sẵn theo loài
            {
                title: "Số giống", cls: "hl-num",
                html: (r, c) => c.used > 0 ? `<a class="hl-link" href="#giong-ca-phe?speciesId=${r.speciesId}">${c.used}</a>` : "0"
            },
        ],
        blocked: "Còn giống thuộc loài này, không thể xóa",
    },

    // UC26-UC29 Giống cà phê
    "giong-ca-phe": {
        title: "Giống cà phê",
        sub: "Typica, Bourbon, Catimor, TR4... Mỗi giống thuộc một loài.",
        label: "giống cà phê", idKey: "varietyId", nameKey: "varietyName",
        search: "Tìm tên giống",
        howto: `<b>Cách tính điểm:</b> giống chỉ cộng <b>phần khác biệt so với loài</b> của nó, không lặp lại điểm của loài.
            VD loài Arabica đã +2 Chua, giống Geisha chỉ cộng thêm +2 Hương vì nổi hương hoa, trà. Giống không khác loài thì để 0 và ghi "như loài".
            Độ cao phù hợp để trống thì lấy theo loài.`,
        headExtra: `<a class="hl-btn" href="#bang-diem?muc=giong-ca-phe"><i class="bi bi-table"></i> Bảng điểm</a>
            <a class="hl-btn" href="#thu-tinh"><i class="bi bi-calculator"></i> Thử tính điểm</a>`,
        // Bộ lọc theo loài
        filters: [{ name: "speciesId", all: "Tất cả loài", options: speciesOptions }],
        fields: [
            { type: "section", label: "Thông tin chung" },
            { name: "speciesId", label: "Loài", type: "select", required: true, options: speciesOptions, placeholder: "-- Chọn loài --", fromFilter: true },
            { name: "varietyName", label: "Tên giống", required: true, max: 200, placeholder: "VD: Bourbon" },
            { type: "section", label: "Thông tin đặc trưng" },
            { name: "lineage", label: "Dòng gốc", type: "select", options: () => LINEAGE, placeholder: "-- Chọn --" },
            { name: "qualityPotential", label: "Tiềm năng chất lượng", type: "select", options: () => QUALITY, placeholder: "-- Chọn --" },
            { type: "range", name: "altitudeMinM", name2: "altitudeMaxM", label: "Độ cao phù hợp", unit: "m", min: 0, max: 9000, span2: true, hint: "Để trống thì lấy theo loài." },
            descriptionField,
            { type: "flavor", label: "Ảnh hưởng hương vị, bù thêm so với loài", limit: 3 },
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Tên giống", html: r => nameWithNote(r.varietyName, r.description) },
            { title: "Loài", html: (r, c) => `<span class="hl-badge">${esc((c.data.speciesList || []).find(s => s.speciesId === r.speciesId)?.speciesName)}</span>` },
            { title: "Dòng · chất lượng", cls: "hl-muted", html: (r, c) => [textOf(LINEAGE, c.ex.lineage),
                c.ex.qualityPotential ? "tiềm năng " + textOf(QUALITY, c.ex.qualityPotential).toLowerCase() : "",
                rangeText(c.ex.altitudeMinM, c.ex.altitudeMaxM, " m")].filter(Boolean).map(esc).join(" · ") || "—" },
            { title: "Ảnh hưởng hương vị", raw: true, html: (r, c) => flavorChips(c.fl) },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC30-UC33 Phương pháp sơ chế (12/12 mở lại, cho sửa)
    "so-che": {
        title: "Phương pháp sơ chế",
        sub: "Cách xử lý quả cà phê sau thu hoạch ở nông trại: Washed, Natural, Honey, Anaerobic... Khác với phương pháp pha.",
        label: "phương pháp sơ chế", idKey: "processId", nameKey: "processName",
        search: "Tìm tên phương pháp sơ chế",
        howto: `<b>Cách tính điểm:</b> mỗi sơ chế cộng trừ từ -3 đến +3. Lớp nhớt giữ lại khi phơi càng nhiều thì càng ngọt, thân dày;
            lên men càng lâu hoặc yếm khí thì hương càng mạnh; Washed rửa sạch nên vị sạch, chua rõ.
            Sơ chế là khâu ở nông trại, <b>không liên quan</b> tới phương pháp pha.`,
        headExtra: `<a class="hl-btn" href="#bang-diem?muc=so-che"><i class="bi bi-table"></i> Bảng điểm</a>
            <a class="hl-btn" href="#thu-tinh"><i class="bi bi-calculator"></i> Thử tính điểm</a>`,
        fields: [
            { type: "section", label: "Thông tin chung" },
            { name: "processName", label: "Tên phương pháp sơ chế", required: true, max: 200, placeholder: "VD: Honey" },
            { name: "processGroup", label: "Nhóm", type: "select", options: () => PROCESS_GROUP, placeholder: "-- Chọn nhóm --" },
            { type: "section", label: "Thông tin đặc trưng" },
            { name: "fermentation", label: "Kiểu lên men", type: "select", options: () => FERMENT, placeholder: "-- Chọn --" },
            { type: "range", name: "fermentHoursMin", name2: "fermentHoursMax", label: "Thời gian lên men", unit: "giờ", min: 0, max: 1000 },
            { name: "mucilage", label: "Lớp nhớt giữ lại khi phơi", type: "select", options: () => MUCILAGE, placeholder: "-- Chọn --" },
            { type: "range", name: "dryingDaysMin", name2: "dryingDaysMax", label: "Thời gian phơi", unit: "ngày", min: 0, max: 365 },
            descriptionField,
            { type: "flavor", label: "Ảnh hưởng hương vị", limit: 3 },
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Phương pháp sơ chế", html: r => nameWithNote(r.processName, r.description) },
            { title: "Nhóm", html: (r, c) => c.ex.processGroup ? `<span class="hl-badge">${esc(textOf(PROCESS_GROUP, c.ex.processGroup))}</span>` : muted("—") },
            { title: "Lên men · nhớt · phơi", cls: "hl-muted", html: (r, c) => [textOf(FERMENT, c.ex.fermentation),
                rangeText(c.ex.fermentHoursMin, c.ex.fermentHoursMax, " giờ"), c.ex.mucilage ? "nhớt: " + textOf(MUCILAGE, c.ex.mucilage).toLowerCase() : "",
                rangeText(c.ex.dryingDaysMin, c.ex.dryingDaysMax, " ngày phơi")].filter(Boolean).map(esc).join(" · ") || "—" },
            { title: "Ảnh hưởng hương vị", raw: true, html: (r, c) => flavorChips(c.fl) },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC34-UC37 Mức rang (12/12 mở lại, cho sửa)
    "muc-rang": {
        title: "Mức rang",
        sub: "Sắp theo thứ tự từ rang nhạt đến rang đậm. Thứ tự không được trùng nhau.",
        label: "mức rang", idKey: "roastLevelId", nameKey: "roastName",
        search: "Tìm tên mức rang",
        howto: `<b>Cách tính điểm:</b> rang càng đậm thì Đắng và Thân tăng, Chua và hương hoa giảm. Mỗi mức rang cộng trừ từ -3 đến +3.
            Mức rang còn dùng để chấm độ hợp với phương pháp pha (VD pour-over hợp rang sáng, phin hợp rang đậm).`,
        headExtra: `<a class="hl-btn" href="#bang-diem?muc=muc-rang"><i class="bi bi-table"></i> Bảng điểm</a>
            <a class="hl-btn" href="#thu-tinh"><i class="bi bi-calculator"></i> Thử tính điểm</a>`,
        fields: [
            { type: "section", label: "Thông tin chung" },
            { name: "roastName", label: "Tên mức rang", required: true, max: 200, placeholder: "VD: Rang vừa" },
            { name: "sortOrder", label: "Thứ tự, 1 là nhạt nhất", type: "number", min: 1, max: 32767, hint: "Để trống sẽ tự xếp cuối danh sách." },
            { type: "section", label: "Thông tin đặc trưng" },
            { type: "range", name: "endTempMinC", name2: "endTempMaxC", label: "Nhiệt độ hạt khi kết thúc rang", unit: "°C", min: 100, max: 300, span2: true },
            descriptionField,
            { type: "flavor", label: "Ảnh hưởng hương vị", limit: 3 },
        ],
        columns: [
            { title: "Thứ tự", cls: "hl-num", html: r => `<span class="hl-order">${esc(r.sortOrder)}</span>` },
            { title: "Tên mức rang", html: r => nameWithNote(r.roastName, r.description) },
            { title: "Nhiệt độ kết thúc", cls: "hl-tnum", html: (r, c) => esc(rangeText(c.ex.endTempMinC, c.ex.endTempMaxC, "°C")) || muted("—") },
            { title: "Ảnh hưởng hương vị", raw: true, html: (r, c) => flavorChips(c.fl) },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC38-UC41 Phương pháp pha (+ UC46 gán độ xay)
    "phuong-phap-pha": {
        title: "Phương pháp pha",
        headExtra: `<a class="hl-btn" href="#bang-diem?muc=phuong-phap-pha"><i class="bi bi-table"></i> Bảng điểm</a>`,
        sub: "Cách pha ly cà phê: Phin, Pour-over V60, Espresso, French Press... kèm thông số pha và độ xay phù hợp.",
        label: "phương pháp pha", idKey: "brewMethodId", nameKey: "methodName",
        search: "Tìm tên phương pháp pha",
        deleteNote: " Các độ xay đã gán cũng bị bỏ.",
        howto: `<b>Phương pháp pha không cộng trừ điểm của hạt.</b> Hệ thống so <b>đặc điểm ly pha ra</b> (thân, độ chua) và <b>mức rang hợp</b>
            với điểm của từng sản phẩm để chấm <b>Rất hợp / Hợp / Không khuyên</b>, hiện ở quầy bán và trang khách.
            VD pour-over cần ly trong, chua rõ nên hợp hạt chua cao, rang sáng; phin cần thân dày nên hợp hạt thân dày, rang đậm.
            Tỉ lệ, nhiệt độ, thời gian nhập bằng số, chữ hiển thị tự sinh.`,
        fields: [
            { type: "section", label: "Thông tin chung" },
            { name: "methodName", label: "Tên phương pháp pha", required: true, max: 200, placeholder: "VD: Pour-over V60", span2: true },
            { type: "section", label: "Thông số pha" },
            { name: "ratioWater", label: "Tỉ lệ: gam nước cho 1 gam cà phê", type: "number", min: 1, max: 100, step: "0.5", placeholder: "VD: 15 nghĩa là 1:15" },
            { name: "isCold", label: "Pha bằng nước lạnh", type: "checkbox" },
            { type: "range", name: "tempMinC", name2: "tempMaxC", label: "Nhiệt độ nước", unit: "°C", min: 0, max: 100 },
            { type: "duration", name: "extractSecondsMin", name2: "extractSecondsMax", label: "Thời gian chiết" },
            { name: "pressure", label: "Áp suất", type: "select", options: () => PRESSURE, placeholder: "-- Chọn --" },
            { name: "filterType", label: "Bộ lọc", type: "select", options: () => FILTER, placeholder: "-- Chọn --" },
            { type: "section", label: "Ly pha ra, dùng để chấm độ hợp với hạt" },
            { name: "cupBody", label: "Thân của ly", type: "select", options: () => BODY_LEVEL, placeholder: "-- Chọn --" },
            { name: "cupAcidity", label: "Độ chua nổi rõ", type: "select", options: () => LEVEL, placeholder: "-- Chọn --" },
            { name: "cupClarity", label: "Độ trong của ly", type: "select", options: () => LEVEL, placeholder: "-- Chọn --" },
            { type: "multi", name: "roastLevelIds", label: "Mức rang hợp", options: roastOptions, hint: "Không chọn thì hợp mọi mức rang." },
            { name: "guide", label: "Hướng dẫn pha", type: "textarea", rows: 4, span2: true, placeholder: "Các bước pha..." },
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Phương pháp", html: r => nameWithNote(r.methodName, r.guide) },
            { title: "Tỉ lệ · nhiệt độ · thời gian", html: r => [r.coffeeWaterRatio, r.waterTempC && r.waterTempC !== "Nước lạnh" ? r.waterTempC + "°C" : r.waterTempC, r.brewTime]
                .filter(Boolean).map(esc).join(" · ") || muted("—") },
            { title: "Ly pha ra", cls: "hl-muted", html: (r, c) => [c.ex.cupBody ? "thân " + textOf(BODY_LEVEL, c.ex.cupBody).toLowerCase() : "",
                c.ex.cupAcidity ? "chua " + textOf(LEVEL, c.ex.cupAcidity).toLowerCase() : "",
                c.ex.cupClarity ? "trong " + textOf(LEVEL, c.ex.cupClarity).toLowerCase() : "",
                (c.ex.roastLevelIds || []).length ? "hợp " + namesOf(c.data.roastLevels, "roastLevelId", "roastName", c.ex.roastLevelIds).toLowerCase() : ""]
                .filter(Boolean).map(esc).join(" · ") || "Chưa khai báo" },
            // Cột độ xay đã gán; ★ là độ xay khuyến nghị
            {
                title: `Độ xay phù hợp <span class="hl-muted"><i class="bi bi-star-fill"></i> khuyến nghị</span>`, raw: true,
                html: (r, c) => {
                    const names = (c.data.grindNames || {})[r.brewMethodId] || [];
                    if (!names.length) return muted("Chưa gán");
                    return names.map(n => n.startsWith("★")
                        ? `<span class="hl-badge hl-badge-rec"><i class="bi bi-star-fill"></i> ${esc(n.replace(/^★\s*/, ""))}</span>`
                        : `<span class="hl-badge">${esc(n)}</span>`).join("");
                }
            },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        // Nút riêng mở màn hình UC46 Gán độ xay
        extraActions: r => `<a class="hl-btn hl-btn-sm" href="#phuong-phap-pha/gan-do-xay?id=${r.brewMethodId}">Gán độ xay</a>`,
        blocked: "Đang được gợi ý cho sản phẩm, không thể xóa",
    },

    // UC42-UC45 Độ xay
    "do-xay": {
        title: "Độ xay",
        sub: "Dạng sản phẩm khi bán: Nguyên hạt, xay thô, xay vừa, xay mịn... Sắp từ thô đến mịn.",
        label: "độ xay", idKey: "grindSizeId", nameKey: "grindName",
        search: "Tìm theo tên hoặc mã",
        deleteNote: " Phần gán cho phương pháp pha cũng bị bỏ.",
        fields: [
            // upper: tự đổi chữ in hoa khi gõ
            { name: "grindCode", label: "Mã", required: true, max: 40, upper: true, placeholder: "VD: MEDIUM_FINE", hint: "Chữ IN HOA không dấu, số, _ - ." },
            { name: "grindName", label: "Tên độ xay", required: true, max: 200, placeholder: "VD: Xay vừa mịn" },
            { name: "sortOrder", label: "Thứ tự (1 = thô nhất)", type: "number", min: 1, max: 32767, hint: "Để trống sẽ tự xếp cuối danh sách." },
            { name: "isWholeBean", label: "Đây là dạng Nguyên hạt (không xay)", type: "checkbox" },
            descriptionField,
        ],
        columns: [
            { title: "Thứ tự", cls: "hl-num", html: r => `<span class="hl-order">${esc(r.sortOrder)}</span>` },
            { title: "Mã", html: r => `<span class="hl-code">${esc(r.grindCode)}</span>` },
            { title: "Tên độ xay", html: r => `<strong>${esc(r.grindName)}</strong>` + (r.isWholeBean ? ` <span class="hl-badge hl-badge-rec">Nguyên hạt</span>` : "") },
            { title: "Mô tả", cls: "hl-muted hl-clip", html: r => esc(r.description) },
            { title: "Biến thể", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi biến thể, không thể xóa",
    },

    // UC47-UC50 Nhà cung cấp
    "nha-cung-cap": {
        title: "Nhà cung cấp",
        sub: "NCC đã có hóa đơn nhập không xóa được (giữ lịch sử) - dùng “Ngừng hợp tác”.",
        label: "nhà cung cấp", idKey: "supplierId", nameKey: "supplierName",
        search: "Tìm tên, mã, số điện thoại",
        // Bộ lọc theo trạng thái hợp tác
        filters: [{ name: "status", all: "Tất cả trạng thái", options: () => STATUS_OPTIONS }],
        fields: [
            // 13/12 Mã NCC tự sinh khi lưu (NCC-001, NCC-002...), không nhập tay
            { name: "supplierName", label: "Tên nhà cung cấp", required: true, max: 200, placeholder: "VD: Công ty TNHH Cà phê Cầu Đất" },
            // [Bỏ MST] bỏ ô mã số thuế (cửa hàng không quản lý thuế)
            { name: "phone", label: "Số điện thoại", max: 20, placeholder: "VD: 0912345678" },
            { name: "email", label: "Email", type: "email", max: 255, placeholder: "VD: lienhe@ncc.vn" },
            { name: "status", label: "Trạng thái", type: "select", options: () => STATUS_OPTIONS, default: "ACTIVE" },
            // 13/12 Loại NCC: tại vùng chỉ khai vùng trồng trong 1 tỉnh; trung gian (công ty mua lại) khai được nhiều tỉnh
            { name: "supplierType", label: "Loại NCC", type: "select", options: () => SUPPLIER_TYPE_OPTIONS, default: "LOCAL",
              hint: "Tại vùng: HTX / cơ sở ở vùng trồng, chỉ chọn vùng trồng cùng tỉnh với địa chỉ. Trung gian: công ty mua lại, chọn vùng ở nhiều tỉnh" },
            // 13/12 Địa chỉ: chọn tỉnh/thành -> phường/xã (3.321 đơn vị sau sắp xếp 01/07/2025), nhập tay số nhà / đường
            { name: "provinceId", label: "Tỉnh/thành", type: "select", required: true, options: provinceOptions, placeholder: "-- Chọn tỉnh/thành --" },
            { name: "wardCode", label: "Phường/xã", type: "select", required: true, options: () => [], placeholder: "-- Chọn tỉnh/thành trước --" },
            { name: "streetAddress", label: "Số nhà, đường, thôn", max: 200, span2: true, placeholder: "VD: 12 Nguyễn Văn Linh, thôn 3" },
        ],
        columns: [
            { title: "Mã", html: r => `<span class="hl-code">${esc(r.supplierCode)}</span>` },
            { title: "Nhà cung cấp", cls: "hl-wide", html: r => nameWithNote(r.supplierName, r.address) },   // [Giao diện gọn] cột tên rộng hơn
            { title: "Loại", html: r => `<span class="hl-badge">${esc(SUPPLIER_TYPE_TEXT[r.supplierType] || "Tại vùng")}</span>` },
            {
                title: "Liên hệ", html: r => (r.phone || r.email)
                    ? (r.phone ? `<div>${esc(r.phone)}</div>` : "") + (r.email ? `<div class="hl-muted">${esc(r.email)}</div>` : "")
                    : muted("—")
            },
            {
                title: "Trạng thái", html: r => r.status === "ACTIVE"
                    ? `<span class="hl-status on">Đang hợp tác</span>` : `<span class="hl-status off">Ngừng hợp tác</span>`
            },
            // [Thông tin cung cấp NCC] tóm tắt NCC cung cấp những gì; phần trống hiện "Chưa khai báo"
            { title: "Cung cấp", cls: "hl-cap", raw: true, html: (r, c) => capSummary((c.data.caps || {})[r.supplierId]) },
            { title: "Hóa đơn nhập", cls: "hl-num", html: (r, c) => c.used },
        ],
        // NCC ngừng hợp tác: dòng hiện mờ
        rowClass: r => r.status === "INACTIVE" ? "is-inactive" : "",
        // Nút đổi trạng thái: đang hợp tác -> Ngừng, ngừng -> Hợp tác lại
        // [Thông tin cung cấp NCC] nút mở màn hình chọn thông tin cung cấp
        extraActions: r => `<a class="hl-btn hl-btn-sm" href="#nha-cung-cap/thong-tin?id=${r.supplierId}">Thông tin cung cấp</a>`
            + `<button type="button" class="hl-btn hl-btn-sm" data-act="status" data-id="${r.supplierId}"
                data-status="${r.status === "ACTIVE" ? "INACTIVE" : "ACTIVE"}">${r.status === "ACTIVE" ? "Ngừng hợp tác" : "Hợp tác lại"}</button>`,
        blocked: "Đã có hóa đơn nhập, hãy dùng Ngừng hợp tác",
    },
};

// [Danh mục cố định] Sơ chế, Mức rang, Độ xay: bỏ màn hình quản lý (dữ liệu cố định trong CSDL,
// server cũng chặn ghi). Vẫn dùng ở trang Thông tin cung cấp NCC và Gán độ xay cho phương pháp pha.
// 12/12 Sơ chế và Mức rang mở lại (tham gia tính điểm hương vị), chỉ Độ xay giữ cố định
for (const key of ["do-xay"]) delete CATALOGS[key];

// ===================================================== 3. DANH SÁCH + FORM THÊM/SỬA/XÓA

// Trạng thái màn hình hiện tại
const state = {
    key: null,        // danh mục đang mở, VD "vung-trong"
    filters: {},      // {q, provinceId, ...} lấy từ địa chỉ #vung-trong?q=...
    data: {},         // JSON danh sách vừa tải
    editingId: null,  // id đang sửa (null = đang thêm mới / form đóng)
};

// UC Xem danh sách: mở 1 danh mục với bộ lọc lấy từ địa chỉ
async function openList(key, filters) {
    const cat = CATALOGS[key];
    // 13/12 #nha-cung-cap?edit=5: mở thẳng form sửa (từ màn Thông tin cung cấp)
    const editId = Number(filters.edit) || null;
    delete filters.edit;
    // Đổi sang danh mục khác thì đóng form đang mở
    if (state.key !== key) closeForm();
    state.key = key;
    state.filters = filters;

    // Đổi tiêu đề, nút Thêm, ô tìm kiếm theo danh mục
    $("#list-title").textContent = cat.title;
    $("#list-sub").textContent = cat.sub;
    $("#btn-add").textContent = "+ Thêm " + cat.label;
    // 12/12 ô Cách tính + nút riêng của danh mục
    $("#list-howto").innerHTML = cat.howto ? `<i class="bi bi-info-circle"></i><div>${cat.howto}</div>` : "";
    $("#list-howto").hidden = !cat.howto;
    $("#head-extra").innerHTML = cat.headExtra || "";
    $("#search-q").placeholder = cat.search;
    $("#search-q").value = filters.q || "";
    // Có bộ lọc thì hiện nút Xóa lọc
    $("#clear-filter").hidden = !Object.values(filters).some(Boolean);
    // Vẽ dòng tiêu đề bảng theo khai báo columns
    $("#list-head").innerHTML = "<tr>" + cat.columns.map(c =>
        `<th class="${c.cls && c.cls.includes("hl-num") ? "hl-num" : ""}">${c.title}</th>`).join("")
        + `<th class="hl-act">Thao tác</th></tr>`;

    await loadList();
    if (editId) {
        history.replaceState(null, "", "#" + key);
        openForm(editId);
    }
}

// Tải danh sách từ Servlet rồi vẽ bảng
async function loadList() {
    const cat = CATALOGS[state.key];
    const body = $("#list-body");
    // Hiện "Đang tải..." trong lúc chờ
    body.innerHTML = `<tr><td colspan="${cat.columns.length + 1}" class="hl-empty">Đang tải...</td></tr>`;

    // GET /api/danh-muc/<tên>?q=...&bộ lọc
    const { status, body: data } = await api(state.key, state.filters);
    // Lỗi -> hiện thông báo trong bảng và hộp thông báo
    if (status !== 200) {
        body.innerHTML = `<tr><td colspan="${cat.columns.length + 1}" class="hl-empty">${esc(data.message)}</td></tr>`;
        showAlert("error", data.message);
        return;
    }
    // Lưu dữ liệu vừa tải để vẽ bảng / form
    state.data = data;

    // Ô lọc (tỉnh, loài, trạng thái): lựa chọn lấy từ dữ liệu vừa tải
    $("#search-filters").innerHTML = (cat.filters || []).map(f =>
        `<select name="${f.name}">${optionsHtml(f.options(data), state.filters[f.name], f.all)}</select>`).join("");

    // Nạp lại ô chọn trong form (nếu đang mở) rồi vẽ các dòng
    refreshFormSelects();
    renderRows();
}

/** Form đang mở thì nạp lại các ô chọn (tỉnh, loài...) theo dữ liệu mới, giữ nguyên lựa chọn cũ. */
// Cập nhật các ô chọn của form đang mở theo dữ liệu mới, giữ lựa chọn cũ
function refreshFormSelects() {
    const cat = CATALOGS[state.key];
    for (const f of (cat.fields || [])) {
        if (f.type !== "select") continue;
        const select = document.getElementById("f-" + f.name);
        if (!select) continue;
        const opts = f.options(state.data);
        select.innerHTML = optionsHtml(opts, select.value, f.placeholder);
        const hint = [...select.parentElement.querySelectorAll(".hl-hint")]
            .find(h => h.textContent === "Chưa có dữ liệu để chọn.");
        if (opts.length && hint) hint.remove();
    }
}

// Vẽ các dòng của bảng
function renderRows() {
    const cat = CATALOGS[state.key];
    const items = state.data.items || [];
    const usage = state.data.usage || {};

    $("#list-body").innerHTML = items.map((r, index) => {
        // Mã bản ghi và số nơi đang dùng (để khóa nút Xóa)
        const id = r[cat.idKey];
        const used = usage[id] || 0;
        // 12/12 ex = thông tin đặc trưng, fl = ảnh hưởng hương vị của dòng này
        const ctx = { data: state.data, index, used, ex: (state.data.extra || {})[id] || {}, fl: (state.data.flavor || {})[id] };
        // Dòng đang sửa được tô nổi
        const classes = [cat.rowClass ? cat.rowClass(r) : "", state.editingId === id ? "is-editing" : ""].join(" ");
        // Các ô theo khai báo columns
        // [Giao diện gọn] cột mô tả (hl-clip): bọc nội dung trong div để cắt 2 dòng mà ô bảng vẫn là ô bảng
        // (trước đây ô td bị đổi kiểu hiển thị nên đường kẻ dưới bị đứt, cột bị hẹp lại)
        const cells = cat.columns.map(c => (c.cls || "").includes("hl-clip")
            ? `<td class="${c.cls}"><div class="hl-clip-in">${c.html(r, ctx)}</div></td>`
            // [Giao diện mới] số đếm (sản phẩm, giống, hóa đơn...) hiện trong ô vuông nhỏ; cột "#" giữ chữ thường
            : (c.cls || "").includes("hl-num") && c.title !== "#" && c.title !== "Thứ tự"
                ? `<td class="${c.cls}"><span class="hl-count-pill">${c.html(r, ctx)}</span></td>`
                : `<td class="${c.cls || ""}">${c.html(r, ctx)}</td>`).join("");
        // Cột thao tác: nút riêng + Sửa + Xóa
        // [Ẩn nút Xóa] đã có sản phẩm/nơi dùng -> không hiện nút Xóa nữa (trước là nút mờ);
        // server vẫn chặn xóa (409) nên không lo xóa nhầm qua request trực tiếp
        const actions = (cat.extraActions ? cat.extraActions(r) : "")
            + `<button type="button" class="hl-btn hl-btn-sm" data-act="edit" data-id="${id}">Sửa</button>`
            + (used > 0 ? "" : `<button type="button" class="hl-btn hl-btn-sm hl-btn-danger" data-act="delete" data-id="${id}" title="Xóa">Xóa</button>`);
        // [Giao diện gọn] nút thao tác nằm trong 1 khung xếp ngang, thiếu chỗ thì xuống dòng gọn, không tràn khỏi bảng
        return `<tr class="${classes}">${cells}<td class="hl-act"><div class="hl-act-in">${actions}</div></td></tr>`;
    }).join("");

    // Không có dòng: báo không tìm thấy (đang lọc) hoặc chưa có dữ liệu
    if (!items.length) {
        const filtered = Object.values(state.filters).some(Boolean);
        $("#list-body").innerHTML = `<tr><td colspan="${cat.columns.length + 1}" class="hl-empty">${filtered
            ? "Không tìm thấy " + esc(cat.label) + " phù hợp."
            : "Chưa có " + esc(cat.label) + " nào. Bấm “+ Thêm " + esc(cat.label) + "” để bắt đầu."}</td></tr>`;
    }
    // Số bản ghi trên tiêu đề bảng
    // [Giao diện mới] dòng tổng cuối bảng: "Tổng cộng 4 vùng trồng"
    $("#list-count").innerHTML = "Tổng cộng <b>" + items.length + "</b> " + esc(cat.label);
}

/** Tạo các ô nhập theo khai báo fields, điền sẵn giá trị của item. */
// Vẽ form thêm / sửa theo khai báo fields
function renderForm(item, flavor, flavorRequired) {
    const cat = CATALOGS[state.key];
    $("#form-fields").innerHTML = cat.fields.map(f => {
        // 12/12 các kiểu ô mới: tiêu đề nhóm, từ - đến, tháng, chọn nhiều, thời gian, ảnh hưởng hương vị
        if (f.type === "section") return `<h3 class="hl-section hl-span-2">${esc(f.label)}</h3>`;
        if (f.type === "range") return rangeFieldHtml(f, item);
        if (f.type === "monthRange") return monthRangeHtml(f, item);
        if (f.type === "multi") return multiFieldHtml(f, item, state.data);
        if (f.type === "duration") return durationFieldHtml(f, item);
        if (f.type === "flavor") return flavorFieldHtml(f, flavor, flavorRequired);
        // Giá trị ban đầu: của bản ghi, nếu trống thì lấy mặc định hoặc theo bộ lọc đang chọn
        let value = item[f.name];
        if ((value === null || value === undefined) && f.default !== undefined) value = f.default;
        if ((value === null || value === undefined) && f.fromFilter) value = state.filters[f.name];
        // Ô bắt buộc có dấu *
        const req = f.required ? " <b>*</b>" : "";
        const common = `name="${f.name}" id="f-${f.name}"`;
        let input;
        // Ô chọn (select)
        if (f.type === "select") {
            const opts = f.options(state.data);
            input = `<select ${common}>${optionsHtml(opts, value, f.placeholder)}</select>`;
            if (!opts.length) input += `<small class="hl-hint">Chưa có dữ liệu để chọn.</small>`;
        // Ô nhiều dòng
        } else if (f.type === "textarea") {
            input = `<textarea ${common} rows="${f.rows || 3}" placeholder="${esc(f.placeholder)}">${esc(value)}</textarea>`;
        // Ô tick
        } else if (f.type === "checkbox") {
            return `<label class="hl-field hl-check"><input type="checkbox" ${common} ${value ? "checked" : ""} />
                    <span>${esc(f.label)}</span></label>`;
        // Ô nhập thường / số / email, kèm giới hạn độ dài hoặc min-max
        } else {
            const type = f.type || "text";
            const limits = (f.max && type !== "number" ? ` maxlength="${f.max}"` : "")
                + (type === "number" ? ` min="${f.min}" max="${f.max}" step="${f.step || 1}"` : "");
            input = `<input ${common} type="${type}"${limits} value="${esc(value)}" placeholder="${esc(f.placeholder)}"
                     class="${f.upper ? "hl-upper" : ""}" />`;
        }
        return `<label class="hl-field ${f.span2 ? "hl-span-2" : ""}" data-field="${f.name}">
                    <span>${esc(f.label)}${req}</span>
                    ${input}
                    ${f.hint ? `<small class="hl-hint">${esc(f.hint)}</small>` : ""}
                    <small class="hl-err"></small>
                </label>`;
    }).join("");

    // 12/12 chip chọn nhiều: tô màu theo ô tick; thời gian chiết: đổi sang giây khi gõ
    const fields = $("#form-fields");
    fields.querySelectorAll(".hl-chip input[type=checkbox]").forEach(box =>
        box.addEventListener("change", () => box.parentElement.classList.toggle("on", box.checked)));
    fields.querySelectorAll(".hl-duration input, .hl-duration select").forEach(el =>
        el.addEventListener("input", () => syncDurations(fields)));
    // 12/12 gợi ý tự tính cộng trừ: vẽ lần đầu và cập nhật khi sửa bất kỳ ô nào
    if (fields.querySelector("#flavor-suggest")) {
        renderSuggest();
        fields.addEventListener("input", renderSuggest);
        fields.addEventListener("change", renderSuggest);
    }
    // Pha lạnh thì khóa ô nhiệt độ nước
    const cold = fields.querySelector("#f-isCold");
    if (cold) {
        const toggle = () => ["tempMinC", "tempMaxC"].forEach(n => { const i = fields.querySelector(`[name=${n}]`); if (i) i.disabled = cold.checked; });
        cold.addEventListener("change", toggle);
        toggle();
    }

    // 13/12 Form NCC: phường/xã tải theo tỉnh đã chọn
    setupWardSelect(fields, item);

    // Ô có upper: tự đổi chữ in hoa ngay khi gõ, giữ vị trí con trỏ
    $("#form-fields").querySelectorAll("input.hl-upper").forEach(input =>
        input.addEventListener("input", () => {
            const pos = input.selectionStart;
            input.value = input.value.toUpperCase();
            input.setSelectionRange(pos, pos);
        }));
}

/**
 * 13/12 Ô Phường/xã của form NCC: đổi tỉnh thì tải danh sách phường/xã của tỉnh đó (dữ liệu cứng trong bảng wards).
 * NCC cũ chưa chọn tỉnh: địa chỉ chữ cũ chép sang ô số nhà để người dùng sửa lại cho đúng.
 */
const wardCache = {};
function setupWardSelect(fields, item) {
    const province = fields.querySelector("#f-provinceId");
    const ward = fields.querySelector("#f-wardCode");
    if (!province || !ward) return;
    ward.closest("[data-field]").querySelector(".hl-hint")?.remove();   // bỏ chữ "Chưa có dữ liệu" của ô chọn rỗng
    const street = fields.querySelector("#f-streetAddress");
    if (street && !item.provinceId && !item.streetAddress && item.address) {
        street.value = item.address;
        const box = street.closest("[data-field]");
        box.querySelector(".hl-hint")?.remove();
        box.insertAdjacentHTML("beforeend", `<small class="hl-hint">Địa chỉ cũ chép vào đây. Chọn tỉnh, phường/xã rồi chỉ giữ số nhà, đường.</small>`);
    }
    const load = async (keep) => {
        const pid = province.value;
        if (!pid) {
            ward.innerHTML = `<option value="">-- Chọn tỉnh/thành trước --</option>`;
            ward.disabled = true;
            return;
        }
        ward.disabled = true;
        ward.innerHTML = `<option value="">Đang tải...</option>`;
        if (!wardCache[pid]) {
            const { status, body } = await api(state.key, { action: "wards", provinceId: pid });
            if (status !== 200) {
                ward.innerHTML = `<option value="">Không tải được phường/xã</option>`;
                return;
            }
            wardCache[pid] = body.items || [];
        }
        if (province.value !== pid) return;   // đã đổi tỉnh khác trong lúc tải
        ward.innerHTML = optionsHtml(wardCache[pid], keep, `-- Chọn phường/xã (${wardCache[pid].length}) --`);
        ward.disabled = false;
    };
    province.addEventListener("change", () => load(""));
    load(item.wardCode || "");
}

// UC Thêm (id = null) / UC Sửa (có id): mở form
async function openForm(id) {
    const cat = CATALOGS[state.key];
    hideAlert();
    // Thêm mới: hỏi Servlet giá trị mặc định (VD thứ tự kế tiếp). Sửa: tải bản ghi mới nhất.
    // Thêm: hỏi Servlet giá trị mặc định; Sửa: tải bản ghi mới nhất
    const { status, body } = await api(state.key, id ? { id } : { action: "new" });
    // 13/12 form có phần hương vị: tải bảng điểm để gợi ý tự tính
    if (cat.fields.some(f => f.type === "flavor")) await loadScoreData();
    // Lỗi -> báo; 404 (đã bị xóa) thì tải lại danh sách
    if (status !== 200) {
        showAlert("error", body.message);
        if (status === 404) loadList();
        return;
    }
    // Ghi nhớ id đang sửa, đổi tiêu đề form
    state.editingId = id;
    $("#form-title").textContent = (id ? "Sửa " : "Thêm ") + cat.label;
    // 12/12 gộp thông tin đặc trưng (extra) vào bản ghi để điền form
    renderForm(Object.assign({}, body.item, body.extra || {}), body.flavor, body.flavorRequired);
    clearErrors();
    // Hiện form, cuộn tới và đặt con trỏ vào ô đầu tiên
    $("#form-panel").hidden = false;
    renderRows();
    // [Giao diện mới] form là hộp thoại nổi nên không cần cuộn tới nữa
    const first = $("#form-fields input:not([type=checkbox]):not([type=hidden]), #form-fields select");
    if (first) first.focus({ preventScroll: true });
}

// Đóng form, bỏ trạng thái đang sửa
function closeForm() {
    state.editingId = null;
    $("#form-panel").hidden = true;
    $("#form-fields").innerHTML = "";
}

// Xóa các lỗi đang hiện trên form
function clearErrors() {
    $("#form-global").hidden = true;
    document.querySelectorAll("#form-fields [data-field]").forEach(f => {
        f.classList.remove("has-error");
        const err = f.querySelector(".hl-err");
        if (err) err.textContent = "";
    });
}

/** Hiện lỗi Servlet trả về (400): mỗi lỗi nằm dưới đúng ô nhập. */
// Hiện lỗi từng ô do Servlet trả về (400)
function showErrors(errors) {
    clearErrors();
    // _global là lỗi chung không gắn với ô nào
    let global = errors._global;
    for (const [field, message] of Object.entries(errors)) {
        // Tìm ô có data-field trùng tên lỗi, tô đỏ và ghi câu lỗi
        const box = document.querySelector(`#form-fields [data-field="${field}"]`);
        if (box) {
            box.classList.add("has-error");
            box.querySelector(".hl-err").textContent = message;
        } else if (field !== "_global") {
            global = global || message;
        }
    }
    // Hộp lỗi chung ở đầu form
    $("#form-global").textContent = global || "Vui lòng kiểm tra lại các ô được đánh dấu đỏ.";
    $("#form-global").hidden = false;
    // Đặt con trỏ vào ô lỗi đầu tiên
    const firstBad = document.querySelector("#form-fields .has-error input, #form-fields .has-error select");
    if (firstBad) firstBad.focus();
}

// UC Thêm / Sửa: lưu form
async function saveForm(event) {
    event.preventDefault();
    // action=save, có id nghĩa là sửa
    const extra = { action: "save" };
    if (state.editingId) extra.id = state.editingId;
    // POST toàn bộ ô của form
    const { status, body } = await api(state.key, formParams($("#item-form"), extra), "POST");
    // Thành công -> đóng form, báo xanh, tải lại danh sách
    if (status === 200) {
        // [Thông tin cung cấp NCC] vừa THÊM NCC mới -> tìm NCC theo mã rồi mở thẳng màn hình chọn thông tin cung cấp
        // 13/12 mã NCC tự sinh nên tìm theo tên, lấy NCC mới nhất trùng tên
        const newSupplierName = state.key === "nha-cung-cap" && !state.editingId
            ? $("#item-form").elements.supplierName.value.trim() : null;
        closeForm();
        showAlert("success", body.message);
        if (newSupplierName) {
            const found = await api("nha-cung-cap", { q: newSupplierName });
            const created = (found.body.items || []).filter(x => x.supplierName === newSupplierName)
                .sort((a, b) => b.supplierId - a.supplierId)[0];
            if (created) {
                flash = { type: "success", message: body.message + ". Hãy chọn những gì NCC này cung cấp rồi bấm Lưu." };
                location.hash = "#nha-cung-cap/thong-tin?id=" + created.supplierId;
                return;
            }
        }
        loadList();
    // Lỗi nhập (400) -> hiện lỗi dưới từng ô
    } else if (status === 400 && body.errors) {
        showErrors(body.errors);
    // Lỗi khác -> báo đỏ
    } else {
        showAlert("error", body.message);
        if (status === 404) { closeForm(); loadList(); }
    }
}

// UC Xóa: hỏi xác nhận rồi gửi action=delete
async function deleteItem(id) {
    const cat = CATALOGS[state.key];
    const item = (state.data.items || []).find(r => r[cat.idKey] === id);
    const name = item ? item[cat.nameKey] : "";
    // Hộp xác nhận của trình duyệt; bấm Hủy thì dừng
    if (!confirm(`Xóa ${cat.label} "${name}"?${cat.deleteNote || ""}`)) return;

    // Đang sửa đúng bản ghi vừa xóa thì đóng form
    const { status, body } = await api(state.key, { action: "delete", id }, "POST");
    if (status === 200 && state.editingId === id) closeForm();
    showAlert(status === 200 ? "success" : "error", body.message);
    loadList();
}

// Đổi trạng thái hợp tác của nhà cung cấp
async function changeSupplierStatus(id, newStatus) {
    const { status, body } = await api("nha-cung-cap", { action: "status", id, status: newStatus }, "POST");
    showAlert(status === 200 ? "success" : "error", body.message);
    loadList();
}

// Bấm nút trong bảng (Sửa / Xóa / Ngừng hợp tác) - 1 hàm nghe cho cả bảng
// 1 hàm nghe click cho cả bảng: Sửa / Xóa / đổi trạng thái
$("#list-body").addEventListener("click", (e) => {
    const btn = e.target.closest("button[data-act]");
    if (!btn) return;
    const id = Number(btn.dataset.id);
    if (btn.dataset.act === "edit") openForm(id);
    else if (btn.dataset.act === "delete") deleteItem(id);
    else if (btn.dataset.act === "status") changeSupplierStatus(id, btn.dataset.status);
});

// Nút Thêm, nút Hủy, nút Lưu của form
$("#btn-add").addEventListener("click", () => openForm(null));
$("#btn-cancel").addEventListener("click", () => { closeForm(); renderRows(); });
$("#item-form").addEventListener("submit", saveForm);

// Tìm kiếm: ghi bộ lọc lên địa chỉ (#vung-trong?q=...) để F5 / gửi link vẫn giữ nguyên
// Tìm kiếm: ghi từ khóa và bộ lọc lên địa chỉ để F5 hoặc gửi link vẫn giữ
$("#search-form").addEventListener("submit", (e) => {
    e.preventDefault();
    const params = new URLSearchParams();
    for (const [k, v] of new FormData(e.target)) if (v.trim()) params.append(k, v.trim());
    const hash = "#" + state.key + ([...params].length ? "?" + params : "");
    // Địa chỉ không đổi thì tải lại, có đổi thì route() sẽ tự tải
    if (location.hash === hash) loadList(); else location.hash = hash;
});

// Xóa lọc: quay về địa chỉ không có tham số
$("#clear-filter").addEventListener("click", (e) => {
    e.preventDefault();
    location.hash = "#" + state.key;
});

// ===================================================== 4. GÁN ĐỘ XAY CHO PHƯƠNG PHÁP PHA (UC 46)

// Mã phương pháp pha đang gán độ xay
let grindMethodId = null;

// UC46-B1 Mở màn hình gán độ xay
async function openGrind(id) {
    // GET ?action=grind&id=...: phương pháp, danh sách độ xay, lựa chọn hiện tại
    const { status, body } = await api("phuong-phap-pha", { action: "grind", id });
    // Lỗi -> quay về danh sách phương pháp pha và báo lỗi
    if (status !== 200) {
        flash = { type: "error", message: body.message };
        location.hash = "#phuong-phap-pha";
        return;
    }
    grindMethodId = body.method.brewMethodId;
    $("#grind-title").textContent = `Gán độ xay cho “${body.method.methodName}”`;
    // Dòng phụ: tỉ lệ · nhiệt độ · thời gian
    $("#grind-params").textContent = [body.method.coffeeWaterRatio, body.method.waterTempC, body.method.brewTime]
        .filter(Boolean).join(" · ");

    // 3 lựa chọn cho mỗi độ xay: không dùng / phù hợp / khuyến nghị
    const choices = [["", "Không dùng"], ["OK", "Phù hợp"], ["REC", "Khuyến nghị"]];
    // Vẽ mỗi độ xay 1 dòng với 3 nút radio
    $("#grind-body").innerHTML = body.grindSizes.length ? body.grindSizes.map(g => {
        const sel = body.selected[g.grindSizeId] || "";
        return `<tr>
            <td class="hl-num">${esc(g.sortOrder)}</td>
            <td><strong>${esc(g.grindName)}</strong> <span class="hl-code">${esc(g.grindCode)}</span>
                ${g.description ? `<div class="hl-muted hl-clip">${esc(g.description)}</div>` : ""}</td>
            ${choices.map(([v, text]) => `<td class="hl-choice"><input type="radio" name="grind_${g.grindSizeId}"
                value="${v}" ${sel === v ? "checked" : ""} aria-label="${text}" /></td>`).join("")}
        </tr>`;
    }).join("") : `<tr><td colspan="5" class="hl-empty">Chưa có độ xay nào trong dữ liệu cố định.</td></tr>`;
}

// UC46-B2 Lưu gán độ xay rồi quay về danh sách phương pháp pha
$("#grind-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const { status, body } = await api("phuong-phap-pha",
        formParams(e.target, { action: "saveGrind", id: grindMethodId }), "POST");
    flash = { type: status === 200 ? "success" : "error", message: body.message };
    location.hash = "#phuong-phap-pha";
});


// ===================================================== 12/12 THỬ TÍNH ĐIỂM HƯƠNG VỊ (#thu-tinh)

const FACTOR_TEXT = { SPECIES: "Loài", VARIETY: "Giống", ALTITUDE: "Bậc độ cao", REGION: "Điều chỉnh vùng", PROCESS: "Sơ chế", ROAST: "Mức rang" };
let previewLists = null;   // danh sách loài, giống, vùng, sơ chế, mức rang (tải 1 lần)

// Ô điểm: +2 xanh, -1 đỏ, 0 xám
const scoreCell = (n) => `<td class="hl-num"><span class="hl-fl ${n > 0 ? "up" : n < 0 ? "down" : ""}">${signed(n)}</span></td>`;

async function openPreview() {
    if (!previewLists) {
        const keys = ["loai-ca-phe", "giong-ca-phe", "vung-trong", "so-che", "muc-rang"];
        const res = await Promise.all(keys.map(k => api(k)));
        const bad = res.find(r => r.status !== 200);
        if (bad) { showAlert("error", bad.body.message); return; }
        const [sp, va, re, pr, ro] = res.map(r => r.body.items || []);
        previewLists = {
            species: sp.map(x => ({ value: x.speciesId, text: x.speciesName })),
            varieties: va.map(x => ({ value: x.varietyId, text: x.varietyName, speciesId: x.speciesId })),
            regions: re.map(x => ({ value: x.regionId, text: x.regionName + (x.altitudeMinM != null || x.altitudeMaxM != null
                ? " · " + rangeText(x.altitudeMinM, x.altitudeMaxM, " m") : "") })),
            processes: pr.map(x => ({ value: x.processId, text: x.processName })),
            roasts: ro.map(x => ({ value: x.roastLevelId, text: x.roastName })),
        };
    }
    const L = previewLists;
    const sel = (name, label, list) => `<label class="hl-field"><span>${label}</span>
        <select name="${name}">${optionsHtml(list, "", "-- Không chọn --")}</select></label>`;
    $("#preview-form").innerHTML = sel("speciesId", "Loài", L.species) + sel("varietyId", "Giống", L.varieties)
        + sel("regionId", "Vùng trồng", L.regions) + sel("processId", "Sơ chế", L.processes) + sel("roastLevelId", "Mức rang", L.roasts);
    calcPreview();
}

// Chọn loài thì chỉ hiện giống của loài đó; chọn giống thì tự chọn loài
$("#preview-form").addEventListener("change", (e) => {
    const form = $("#preview-form");
    if (e.target.name === "speciesId") {
        const sp = form.speciesId.value, keep = form.varietyId.value;
        const list = previewLists.varieties.filter(v => !sp || String(v.speciesId) === sp);
        form.varietyId.innerHTML = optionsHtml(list, list.some(v => String(v.value) === keep) ? keep : "", "-- Không chọn --");
    } else if (e.target.name === "varietyId" && form.varietyId.value) {
        const v = previewLists.varieties.find(x => String(x.value) === form.varietyId.value);
        if (v) form.speciesId.value = v.speciesId;
    }
    calcPreview();
});

async function calcPreview() {
    const params = formParams($("#preview-form"));
    const { status, body } = await api("thu-tinh", params);
    if (status !== 200) { showAlert("error", body.message); return; }
    const base = `<tr class="is-base"><td><strong>Điểm gốc</strong></td>${CRITERIA.map(() => `<td class="hl-num">5</td>`).join("")}
        <td class="hl-muted">Mọi tiêu chí bắt đầu từ 5</td></tr>`;
    const rows = body.rows.map(r => `<tr><td><strong>${esc(FACTOR_TEXT[r.factor] || r.factor)}</strong><div class="hl-muted">${esc(r.name)}</div></td>
        ${CRITERIA.map(([k]) => scoreCell(r[k])).join("")}
        <td>${r.declared ? esc(r.note) : `<span class="hl-badge hl-badge-off">${esc(r.note)}</span>`}</td></tr>`).join("");
    const total = `<tr class="is-total"><td><strong>Kết quả ước tính</strong></td>
        ${CRITERIA.map(([k]) => `<td class="hl-num"><strong>${body.total[k]}</strong></td>`).join("")}
        <td class="hl-muted">Cộng dồn, giữ trong khoảng 1 đến 10</td></tr>`;
    $("#preview-body").innerHTML = base + (rows || `<tr><td colspan="8" class="hl-empty">Chọn ít nhất 1 thuộc tính ở trên.</td></tr>`) + total;
    $("#preview-warn").innerHTML = body.altitudeWarning
        ? `<div class="hl-alert hl-alert-err"><i class="bi bi-exclamation-triangle"></i> ${esc(body.altitudeWarning)}</div>` : "";
}

// ===================================================== 13/12 BẢNG ĐIỂM (#bang-diem?muc=...)
// Mỗi tab là 1 danh mục, gồm các bảng điểm của nó. Sửa điểm, lý do, khoảng số rồi bấm Lưu (lưu riêng từng tab).
// Không thêm / xóa dòng: các mã lựa chọn cố định theo form khai báo.

const SCORE_TABS = [["vung-trong", "Vùng trồng"], ["loai-ca-phe", "Loài cà phê"], ["giong-ca-phe", "Giống cà phê"],
    ["so-che", "Sơ chế"], ["muc-rang", "Mức rang"], ["phuong-phap-pha", "Phương pháp pha"]];
let scoreTab = "vung-trong";

// Hàng tiêu đề chung của các bảng
const scoreHead = (first) => `<thead><tr><th>${first}</th>${CRITERIA.map(([, l]) => `<th>${l}</th>`).join("")}<th>Lý do</th></tr></thead>`;
// 6 ô chọn điểm + ô lý do của 1 dòng (tiền tố p, VD rule_12_)
const scoreCells = (p, r) => CRITERIA.map(([k]) => `<td>${scoreSelect(p + k, r[k], 3)}</td>`).join("")
    + `<td><input type="text" name="${p}note" maxlength="200" value="${esc(r.note)}" class="hl-input-wide" /></td>`;

async function openScoreTables(muc) {
    scoreTab = SCORE_TABS.some(([k]) => k === muc) ? muc : "vung-trong";
    $("#score-tabs").innerHTML = SCORE_TABS.map(([k, t]) =>
        `<a href="#bang-diem?muc=${k}" class="hl-subtab ${k === scoreTab ? "active" : ""}">${t}</a>`).join("");
    $("#score-back").href = "#" + scoreTab;
    $("#score-back-text").textContent = CATALOGS[scoreTab].title;
    $("#score-global").hidden = true;
    const data = await loadScoreData(true);
    if (!data) return;
    let html = "";
    if (scoreTab === "vung-trong") html += bandsTableHtml(data.bands);
    for (const t of SCORE_TABLES.filter(x => x.cat === scoreTab)) html += scoreTableHtml(t);
    if (scoreTab === "phuong-phap-pha") html += brewFitHtml();
    $("#score-tables").innerHTML = html;
    $("#score-actions").hidden = scoreTab === "phuong-phap-pha";
}

/** Bậc độ cao: bảng duy nhất tính THẲNG vào điểm sản phẩm (không qua điều chỉnh riêng của vùng). */
function bandsTableHtml(bands) {
    return `<section class="hl-panel hl-score-card">
        <h2><i class="bi bi-bar-chart-steps"></i> Bảng độ cao <span class="hl-badge">Tính thẳng vào điểm</span></h2>
        <p class="hl-hint">Lấy trung bình độ cao thấp nhất và cao nhất của vùng, xếp vào bậc tương ứng. Trồng càng cao, quả chín càng chậm nên thường chua sáng, thơm hơn.
            Bậc này được cộng thẳng vào điểm sản phẩm, không cần điền vào điều chỉnh riêng của vùng.</p>
        <div class="hl-table-wrap"><table class="hl-table hl-table-compact hl-flavor-table">${scoreHead("Từ độ cao")}<tbody>
        ${bands.map((b, i) => {
            const p = "band_" + b.bandId + "_";
            return `<tr><td data-field="${p}minM">${i === 0 ? `<strong>0 m</strong>`
                : `<input type="text" inputmode="numeric" name="${p}minM" value="${b.minM}" class="hl-input-sm" /> m`}<small class="hl-err"></small></td>
                ${scoreCells(p, b)}</tr>`;
        }).join("")}</tbody></table></div></section>`;
}

/** 1 bảng điểm tham khảo: dòng theo mã thì hiện chữ, dòng theo khoảng thì 2 ô Từ / Dưới. */
function scoreTableHtml(t) {
    const rows = rulesOf(t.code);
    const first = t.codes ? t.by : t.by + " " + t.unit.trim();
    return `<section class="hl-panel hl-score-card">
        <h2><i class="bi bi-table"></i> ${esc(t.title)}</h2>
        <p class="hl-hint">${t.codes ? `Theo ô "${esc(t.by)}" khi khai báo.`
            : `Theo ô "${esc(t.by)}" khi khai báo. Mỗi dòng tính từ giá trị Từ đến dưới giá trị Dưới, bỏ trống 1 đầu là không giới hạn.`}</p>
        <div class="hl-table-wrap"><table class="hl-table hl-table-compact hl-flavor-table">${scoreHead(esc(first))}<tbody>
        ${rows.map(r => {
            const p = "rule_" + r.ruleId + "_";
            const key = t.codes ? `<strong>${esc(textOf(t.codes, r.code) || r.code)}</strong>`
                : `<div class="hl-range hl-range-sm" data-field="${p}min">
                    <span>Từ</span><input type="text" inputmode="decimal" name="${p}min" value="${r.min == null ? "" : vn(r.min)}" class="hl-input-xs" />
                    <span>dưới</span><input type="text" inputmode="decimal" name="${p}max" value="${r.max == null ? "" : vn(r.max)}" class="hl-input-xs" />
                  </div><small class="hl-err"></small><span data-field="${p}max"><small class="hl-err"></small></span>`;
            return `<tr><td>${key}</td>${scoreCells(p, r)}</tr>`;
        }).join("")}</tbody></table></div></section>`;
}

/** Phương pháp pha không cộng điểm hạt: chỉ giải thích cách chấm độ hợp (fn_taste_fit). */
function brewFitHtml() {
    return `<section class="hl-panel hl-score-card">
        <h2><i class="bi bi-cup-hot"></i> Bảng độ hợp hạt với cách pha</h2>
        <p class="hl-hint">Cách pha không làm đổi điểm của hạt. Hệ thống so hạt với cách pha để chấm Rất hợp, Hợp hoặc Ít hợp,
            dựa trên 3 ô khai báo của phương pháp pha.</p>
        <div class="hl-table-wrap"><table class="hl-table hl-table-compact">
            <thead><tr><th>Ô khai báo</th><th>Cộng 1 khi</th><th>Trừ 1 khi</th></tr></thead><tbody>
            <tr><td><strong>Mức rang hợp</strong></td><td>Hạt có mức rang nằm trong danh sách</td><td>Mức rang không nằm trong danh sách</td></tr>
            <tr><td><strong>Ly pha ra làm nổi chua: Cao</strong></td><td>Điểm Chua của hạt từ 6</td><td>Điểm Chua từ 4 trở xuống</td></tr>
            <tr><td><strong>Ly pha ra làm nổi chua: Thấp</strong></td><td>Điểm Chua từ 5 trở xuống</td><td>Điểm Chua từ 7</td></tr>
            <tr><td><strong>Thân ly pha ra: Dày</strong></td><td>Điểm Thân của hạt từ 6</td><td>Điểm Thân từ 4 trở xuống</td></tr>
            <tr><td><strong>Thân ly pha ra: Mỏng</strong></td><td>Điểm Thân từ 5 trở xuống</td><td>Điểm Thân từ 7</td></tr>
            </tbody></table></div>
        <p class="hl-hint">Cộng lại: từ 2 là <b>Rất hợp</b>, từ 0 đến 1 là <b>Hợp</b>, dưới 0 là <b>Ít hợp</b>.
            Ô để trống hoặc Vừa thì không cộng trừ. Các mốc này cố định trong hệ thống.</p>
    </section>`;
}

$("#score-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const form = e.target;
    form.querySelectorAll(".hl-err").forEach(x => x.textContent = "");
    form.querySelectorAll(".is-invalid").forEach(x => x.classList.remove("is-invalid"));
    const { status, body } = await api("bang-diem", formParams(form, { action: "save" }), "POST");
    if (status === 200) {
        $("#score-global").hidden = true;
        showAlert("success", body.message);
        openScoreTables(scoreTab);
        return;
    }
    $("#score-global").textContent = body.message;
    $("#score-global").hidden = false;
    for (const [field, msg] of Object.entries(body.errors || {})) {
        const box = form.querySelector(`[data-field="${field}"]`);
        const input = form.querySelector(`[name="${field}"]`);
        if (input) input.classList.add("is-invalid");
        const err = box && (box.querySelector(".hl-err") || box.parentElement.querySelector(".hl-err"));
        if (err) err.textContent = msg;
    }
});

// ===================================================== 5. ĐIỀU HƯỚNG THEO # TRÊN ĐỊA CHỈ

// ===================================================== [Thông tin cung cấp NCC]
// NCC cung cấp những gì: chọn từ danh mục có sẵn (chip bấm chọn nhiều), bấm nút Lưu để ghi.
// Dạng hàng giao chọn 1 hoặc cả 2. Chưa bấm Lưu thì chưa có gì thay đổi trong CSDL.
// Độ xay chỉ hiện khi NCC có giao "Xay sẵn". Giống chỉ hiện của các loài đã chọn.

// Tên, biểu tượng và thứ tự các phần trên màn hình
const CAP_PARTS = [["REGION", "Vùng trồng", '<i class="bi bi-geo-alt"></i>'], ["SPECIES", "Loài cà phê", '<i class="bi bi-flower1"></i>'], ["VARIETY", "Giống cà phê", '<i class="bi bi-tree"></i>'],
    ["PROCESS", "Phương pháp sơ chế", '<i class="bi bi-droplet"></i>'], ["ROAST", "Mức rang", '<i class="bi bi-fire"></i>'], ["GRIND", "Độ xay", '<i class="bi bi-gear"></i>']];

// 13/12 Loại NCC
const SUPPLIER_TYPE_TEXT = { LOCAL: "Tại vùng", DISTRIBUTOR: "Trung gian" };

/**
 * Ô tóm tắt ở danh sách NCC: dạng hàng + số mục từng phần; còn trống thì nhắc "Chưa khai báo".
 * 13/12 Nhãn Đủ thông tin / Thiếu ...: NCC thiếu thông tin chưa gắn được vào sản phẩm, chưa nhập hàng được.
 */
function capSummary(s) {
    if (!s) return muted("Chưa khai báo");
    const state = s.missing
        ? `<div><span class="hl-badge hl-badge-warn" title="Chưa gắn được vào sản phẩm, chưa nhập hàng được">Thiếu ${esc(s.missing)}</span></div>`
        : `<div><span class="hl-badge hl-badge-ok">Đủ thông tin</span></div>`;
    return state + capSummaryBody(s);
}

function capSummaryBody(s) {
    const forms = [s.wholeBean ? "Nguyên hạt" : "", s.ground ? "Xay sẵn" : ""].filter(Boolean).join(", ");
    const parts = [[s.regions, "vùng"], [s.species, "loài"], [s.varieties, "giống"], [s.processes, "sơ chế"], [s.roasts, "mức rang"]]
        .filter(([n]) => Number(n) > 0).map(([n, t]) => `${n} ${t}`);
    if (!forms && !parts.length) return muted("Chưa khai báo");
    return (forms ? `<div><strong>${esc(forms)}</strong></div>` : "") + `<div class="hl-muted">${esc(parts.join(" · ") || "Chưa chọn thuộc tính")}</div>`;
}

let capData = null;   // dữ liệu màn hình đang mở: {supplier, forms, options, selected}
let capDirty = false; // có thay đổi chưa lưu

async function openCaps(id) {
    const { status, body } = await api("nha-cung-cap", { action: "caps", id });
    if (status !== 200) {
        flash = { type: "error", message: body.message };
        location.hash = "#nha-cung-cap";
        return;
    }
    capData = body;
    // selected: đổi sang Set để tra nhanh
    for (const k of Object.keys(capData.selected)) capData.selected[k] = new Set(capData.selected[k].map(Number));
    $("#cap-title").textContent = `Thông tin cung cấp của “${body.supplier.supplierName}”`;
    // 13/12 NCC tại vùng: bỏ các vùng đã chọn nằm ngoài tỉnh của địa chỉ (lưu lại mới có hiệu lực)
    const outside = (capData.options.REGION || []).filter(o => !regionAllowed(o) && capData.selected.REGION.has(Number(o.id)));
    outside.forEach(o => capData.selected.REGION.delete(Number(o.id)));
    capData.droppedRegions = outside.map(o => o.name);
    setCapDirty(outside.length > 0);
    renderCaps();
}

/** 13/12 NCC tại vùng có tỉnh trong địa chỉ: chỉ chọn vùng trồng của tỉnh đó. */
function regionAllowed(o) {
    const rule = capData.regionRule || {};
    return !rule.locked || String(o.provinceId) === String(rule.provinceId);
}

/** Dòng giải thích trên thẻ Vùng trồng theo loại NCC. */
function regionNote(count) {
    const rule = capData.regionRule || {};
    const edit = `<a href="#nha-cung-cap" data-edit-supplier>sửa địa chỉ hoặc loại NCC</a>`;
    let note;
    if (rule.type !== "LOCAL") note = "NCC trung gian: chọn được vùng trồng ở nhiều tỉnh.";
    else if (!rule.provinceId) note = `NCC tại vùng chưa có tỉnh trong địa chỉ nên chưa lọc được vùng trồng. Hãy ${edit}.`;
    else if (!count) note = `${esc(rule.provinceName)} chưa có vùng trồng nào. NCC tại vùng chỉ chọn vùng trồng cùng tỉnh với địa chỉ.
        Nếu NCC mua cà phê từ tỉnh khác thì ${edit} sang Trung gian; nếu tỉnh có vùng trồng mới thì thêm ở mục Vùng trồng.`;
    else note = `NCC tại vùng ở ${esc(rule.provinceName)}: chỉ hiện vùng trồng của ${esc(rule.provinceName)}.`;
    const dropped = (capData.droppedRegions || []).length
        ? `<div class="cap-warn"><i class="bi bi-exclamation-triangle"></i> Đã bỏ ${capData.droppedRegions.map(esc).join(", ")} vì khác tỉnh với địa chỉ. Bấm Lưu để cập nhật.</div>` : "";
    return `<p class="cap-note">${note}</p>${dropped}`;
}

/** 1 chip bấm chọn: data-part / data-id để biết lưu vào đâu. */
const chip = (part, id, name, on) =>
    `<button type="button" class="hl-chip ${on ? "on" : ""}" data-part="${part}" data-id="${id}" aria-pressed="${on}">${esc(name)}</button>`;

function renderCaps() {
    const f = capData.forms, sel = capData.selected, opt = capData.options;
    // Các phần đang hiện (độ xay chỉ hiện khi NCC giao hàng xay sẵn) + số phần đã khai báo
    const parts = CAP_PARTS.filter(([p]) => p !== "GRIND" || f.GROUND);
    const done = parts.filter(([p]) => sel[p].size).length + (f.WHOLE || f.GROUND ? 1 : 0);
    const total = parts.length + 1;

    // Thanh tiến độ: đã khai báo bao nhiêu phần
    let html = `<div class="cap-progress"><div><b>${done}/${total}</b> phần đã khai báo</div>
        <div class="cap-bar"><span style="width:${Math.round(done * 100 / total)}%"></span></div></div>`;

    // Dạng hàng giao: 2 thẻ lựa chọn lớn, chọn 1 hoặc cả 2
    const formCard = (key, icon, title, hint, on) => `<button type="button" class="cap-form ${on ? "on" : ""}"
            data-part="FORM" data-id="${key}" aria-pressed="${on}">
            <span class="cap-form-icon">${icon}</span><span><b>${title}</b><small>${hint}</small></span>
            <span class="cap-check">${on ? '<i class="bi bi-check-lg"></i>' : ""}</span></button>`;
    html += `<section class="cap-card cap-wide"><header><h3><i class="bi bi-box-seam"></i> Dạng hàng giao</h3><span class="cap-hint">Chọn 1 hoặc cả 2</span></header>
        <div class="cap-forms">${formCard("WHOLE", '<i class="bi bi-circle-half"></i>', "Nguyên hạt", "Cửa hàng bán nguyên hạt hoặc tự xay", f.WHOLE)}
        ${formCard("GROUND", '<i class="bi bi-cup-hot"></i>', "Xay sẵn", "NCC xay sẵn - khai báo thêm độ xay", f.GROUND)}</div></section>`;

    // Mỗi phần 1 thẻ trong lưới 2 cột: tiêu đề + số đã chọn + các chip
    html += `<div class="cap-grid">`;
    for (const [part, label, icon] of parts) {
        let items = opt[part] || [];
        let empty = "Danh mục chưa có dữ liệu.";
        if (part === "REGION") {
            items = items.filter(regionAllowed);
            empty = "";
        }
        if (part === "VARIETY") {
            // Giống: chỉ hiện giống của loài đã chọn, nhóm theo loài
            items = items.filter(o => sel.SPECIES.has(Number(o.groupId)));
            if (!sel.SPECIES.size) empty = "Chọn loài cà phê trước để hiện danh sách giống.";
        }
        const count = sel[part].size;
        const chips = (list) => `<div class="hl-chips">${list.map(o => chip(part, o.id, o.name, sel[part].has(Number(o.id)))).join("")}</div>`;
        const body = (part === "REGION" ? regionNote(items.length) : "") + (!items.length ? (empty ? `<p class="cap-empty">${empty}</p>` : "")
            : part === "VARIETY"
                ? [...new Set(items.map(o => o.groupName))].map(g =>
                    `<div class="hl-chip-group"><small>${esc(g)}</small>${chips(items.filter(o => o.groupName === g))}</div>`).join("")
                : chips(items));
        html += `<section class="cap-card ${count ? "" : "is-empty"}"><header><h3>${icon} ${label}</h3>
            <span class="cap-count ${count ? "on" : ""}">${count ? `Đã chọn ${count}` : "Chưa khai báo"}</span></header>${body}</section>`;
    }
    html += `</div>`;
    $("#cap-body").innerHTML = html;
    updateCapSaveBar();
}

/** Đánh dấu có / không có thay đổi chưa lưu: bật tắt nút Lưu, Hủy và dòng nhắc. */
function setCapDirty(dirty) {
    capDirty = dirty;
    updateCapSaveBar();
}

/** [Bắt buộc đủ 7/7] Các phần còn trống (độ xay chỉ tính khi có giao "Xay sẵn"). */
function capMissing() {
    if (!capData) return [];
    const f = capData.forms, sel = capData.selected;
    const missing = f.WHOLE || f.GROUND ? [] : ["Dạng hàng giao"];
    for (const [part, label] of CAP_PARTS) {
        if (part === "GRIND" && !f.GROUND) continue;
        if (!sel[part].size) missing.push(label);
    }
    return missing;
}

/** Nút Lưu chỉ bật khi có thay đổi VÀ đã chọn đủ mọi phần; dòng nhắc nêu rõ phần còn thiếu. */
function updateCapSaveBar() {
    const missing = capMissing();
    $("#cap-save").disabled = !capDirty || missing.length > 0;
    $("#cap-reset").disabled = !capDirty;
    $("#cap-state").textContent = missing.length
        ? "Chưa đủ thông tin, còn thiếu: " + missing.join(", ")
        : capDirty ? "Có thay đổi chưa lưu" : "";
}

// Bấm chip / thẻ dạng hàng: chỉ đổi trên màn hình (chưa lưu), rồi vẽ lại
$("#cap-body").addEventListener("click", (e) => {
    // 13/12 link "sửa địa chỉ hoặc loại NCC" ở thẻ Vùng trồng
    const edit = e.target.closest("[data-edit-supplier]");
    if (edit) {
        e.preventDefault();
        location.hash = "#nha-cung-cap?edit=" + capData.supplier.supplierId;
        return;
    }
    const b = e.target.closest("button.hl-chip, button.cap-form");
    if (!b) return;
    const part = b.dataset.part, id = Number(b.dataset.id), sel = capData.selected;
    if (part === "FORM") {
        // Bật / tắt từng thẻ, chọn được cả 2
        capData.forms[b.dataset.id] = !capData.forms[b.dataset.id];
        if (!capData.forms.GROUND) sel.GRIND.clear();                // không xay sẵn -> bỏ độ xay
    } else if (sel[part].has(id)) {
        sel[part].delete(id);
        if (part === "SPECIES") {
            // Bỏ loài -> bỏ các giống thuộc loài đó
            for (const v of capData.options.VARIETY) if (Number(v.groupId) === id) sel.VARIETY.delete(Number(v.id));
        }
    } else {
        sel[part].add(id);
    }
    setCapDirty(true);
    renderCaps();
});

// Nút Lưu: gửi dạng hàng + toàn bộ lựa chọn của mọi phần (mỗi id 1 tham số lặp lại)
$("#cap-save").addEventListener("click", async () => {
    const params = new URLSearchParams({ action: "saveCaps", id: capData.supplier.supplierId });
    for (const k of ["WHOLE", "GROUND"]) if (capData.forms[k]) params.append("form", k);   // 0, 1 hoặc 2 giá trị
    for (const [part] of CAP_PARTS) for (const id of capData.selected[part]) params.append(part, id);
    $("#cap-save").disabled = true;
    let status = 0, body;
    try {
        const res = await fetch(API + "nha-cung-cap", {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: params,
        });
        status = res.status;
        body = await res.json().catch(() => ({ message: "Máy chủ trả về dữ liệu không hợp lệ" }));
    } catch (err) {
        body = { message: "Không kết nối được máy chủ" };
    }
    if (status === 200) {
        showAlert("success", body.message);
        openCaps(capData.supplier.supplierId);   // tải lại đúng dữ liệu đã lưu
    } else {
        showAlert("error", body.message);
        $("#cap-save").disabled = false;
    }
});

// Nút Hủy thay đổi: tải lại dữ liệu đã lưu
$("#cap-reset").addEventListener("click", () => openCaps(capData.supplier.supplierId));

// Rời màn hình khi còn thay đổi chưa lưu -> hỏi lại
window.addEventListener("beforeunload", (e) => { if (capDirty) { e.preventDefault(); e.returnValue = ""; } });

// Điều hướng theo phần # của địa chỉ: chọn màn hình và tab
let capStay = false;  // [Thông tin cung cấp NCC] bỏ qua 1 lần điều hướng khi người dùng chọn ở lại
function route() {
    if (capStay) { capStay = false; return; }
    // Tách đường dẫn và tham số, VD #vung-trong?q=cau
    const [rawPath, query = ""] = location.hash.slice(1).split("?");
    const path = decodeURIComponent(rawPath);
    const params = Object.fromEntries(new URLSearchParams(query));   // tự giải mã %xx và dấu +

    hideAlert();
    // Có thông báo chờ thì hiện ra
    if (flash) { showAlert(flash.type, flash.message); flash = null; }

    // [Menu con] bỏ trang Tổng quan: không có # (hoặc #tong-quan) thì mở thẳng Vùng trồng
    if (!CATALOGS[path] && !["nha-cung-cap/thong-tin", "phuong-phap-pha/gan-do-xay", "thu-tinh", "bang-diem", "vung-trong/bac-do-cao"].includes(path)) {
        location.replace("#vung-trong");
        return;
    }
    let tab = "tong-quan", view = "view-home";
    // #phuong-phap-pha/gan-do-xay -> màn hình gán độ xay
    // [Thông tin cung cấp NCC] đang có thay đổi chưa lưu mà rời màn hình -> hỏi lại
    if (capDirty && path !== "nha-cung-cap/thong-tin"
        && !confirm("Thông tin cung cấp có thay đổi chưa lưu. Rời trang và bỏ thay đổi?")) {
        capStay = true;      // quay lại địa chỉ cũ nhưng KHÔNG tải lại (giữ thay đổi đang chọn)
        history.back();
        return;
    }
    capDirty = false;
    if (path === "nha-cung-cap/thong-tin") {
        // [Thông tin cung cấp NCC]
        tab = "nha-cung-cap"; view = "view-caps";
        openCaps(params.id);
    } else if (path === "thu-tinh") {
        // 12/12 Thử tính điểm hương vị
        tab = "thu-tinh"; view = "view-preview";
        openPreview();
    } else if (path === "vung-trong/bac-do-cao") {
        // 13/12 màn Bậc độ cao cũ chuyển vào Bảng điểm
        location.replace("#bang-diem?muc=vung-trong");
        return;
    } else if (path === "bang-diem") {
        // 13/12 Bảng điểm tham khảo
        tab = params.muc || "vung-trong"; view = "view-score";
        openScoreTables(params.muc);
    } else if (path === "phuong-phap-pha/gan-do-xay") {
        tab = "phuong-phap-pha"; view = "view-grind";
        openGrind(params.id);
    // Tên danh mục hợp lệ -> màn hình danh sách
    } else if (CATALOGS[path]) {
        tab = path; view = "view-list";
        openList(path, params);
    }
    // Hiện đúng 1 màn hình, tô tab đang chọn, đổi tiêu đề trang
    for (const id of ["view-home", "view-list", "view-grind", "view-caps", "view-preview", "view-score"]) $("#" + id).hidden = id !== view;
    document.querySelectorAll(".hl-tab").forEach(a => a.classList.toggle("active", a.dataset.tab === tab));
    document.title = (path === "bang-diem" ? "Bảng điểm" : tab === "tong-quan" ? "Tổng quan" : tab === "thu-tinh" ? "Thử tính điểm" : CATALOGS[tab].title) + " - Danh mục";
}

// Đổi # trên địa chỉ thì điều hướng lại; chạy 1 lần khi mở trang
window.addEventListener("hashchange", route);
route();

// Menu tài khoản trên header chung (shared.js gọi toggleMenu() nhưng không định nghĩa)
// Mở / đóng menu tài khoản trên header
function toggleMenu() {
    const menu = document.getElementById("accountMenu");
    if (menu) menu.classList.toggle("show");
}
// Bấm ra ngoài menu thì đóng menu
document.addEventListener("click", (e) => {
    const menu = document.getElementById("accountMenu");
    if (menu && !e.target.closest(".account")) menu.classList.remove("show");
});

// [Giao diện mới] đóng hộp thoại thêm / sửa: nút ×, bấm ra ngoài, phím Esc (đều = bấm "Hủy")
$("#btn-x").addEventListener("click", () => $("#btn-cancel").click());
$("#form-wrap").addEventListener("mousedown", (e) => { if (e.target.id === "form-wrap") $("#btn-cancel").click(); });
document.addEventListener("keydown", (e) => { if (e.key === "Escape" && !$("#form-panel").hidden) $("#btn-cancel").click(); });
