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
    for (const [k, v] of new FormData(form)) params[k] = v;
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
const provinceOptions = (data) => (data.provinces || []).map(p => ({ value: p.provinceId, text: p.provinceName }));
// Danh sách loài cho ô chọn
const speciesOptions = (data) => (data.speciesList || []).map(s => ({ value: s.speciesId, text: s.speciesName }));
// 2 trạng thái hợp tác của nhà cung cấp
const STATUS_OPTIONS = [{ value: "ACTIVE", text: "Đang hợp tác" }, { value: "INACTIVE", text: "Ngừng hợp tác" }];
// Ô Mô tả dùng chung cho nhiều danh mục
const descriptionField = { name: "description", label: "Mô tả", type: "textarea", span2: true };

// Khai báo 8 danh mục: mỗi khóa là tên trên địa chỉ (#vung-trong) và tên API
// title/sub: tiêu đề, idKey/nameKey: tên thuộc tính mã và tên, fields: ô form, columns: cột bảng
const CATALOGS = {
    // UC18-UC21 Vùng trồng
    "vung-trong": {
        title: "Vùng trồng",
        sub: "Nơi trồng cà phê (Cầu Đất, Khe Sanh...) - dùng khi khai báo sản phẩm.",
        label: "vùng trồng", idKey: "regionId", nameKey: "regionName",
        search: "Tìm tên vùng trồng",
        // Bộ lọc theo tỉnh
        filters: [{ name: "provinceId", all: "Tất cả tỉnh/thành", options: provinceOptions }],
        fields: [
            { name: "provinceId", label: "Tỉnh/thành", type: "select", required: true, options: provinceOptions, placeholder: "-- Chọn tỉnh/thành --" },
            { name: "regionName", label: "Tên vùng trồng", required: true, max: 200, placeholder: "VD: Cầu Đất" },
            { name: "altitudeMinM", label: "Độ cao thấp nhất (m)", type: "number", min: 0, max: 9000, placeholder: "VD: 1500" },
            { name: "altitudeMaxM", label: "Độ cao cao nhất (m)", type: "number", min: 0, max: 9000, placeholder: "VD: 1650" },
            { name: "soil", label: "Thổ nhưỡng", type: "textarea", rows: 2, placeholder: "VD: Đất đỏ bazan" },
            { name: "climate", label: "Khí hậu", type: "textarea", rows: 2, placeholder: "VD: Mát mẻ quanh năm, 18-22°C" },
            descriptionField,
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
            { title: "Thổ nhưỡng / Khí hậu", cls: "hl-muted", html: r => [r.soil, r.climate].filter(Boolean).map(esc).join(" · ") },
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
        fields: [
            { name: "speciesName", label: "Tên loài", required: true, max: 200, placeholder: "VD: Arabica" },
            descriptionField,
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Tên loài", html: r => `<strong>${esc(r.speciesName)}</strong>` },
            { title: "Mô tả", cls: "hl-muted hl-clip", html: r => esc(r.description) },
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
        // Bộ lọc theo loài
        filters: [{ name: "speciesId", all: "Tất cả loài", options: speciesOptions }],
        fields: [
            { name: "speciesId", label: "Loài", type: "select", required: true, options: speciesOptions, placeholder: "-- Chọn loài --", fromFilter: true },
            { name: "varietyName", label: "Tên giống", required: true, max: 200, placeholder: "VD: Bourbon" },
            descriptionField,
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Tên giống", html: r => `<strong>${esc(r.varietyName)}</strong>` },
            { title: "Loài", html: (r, c) => `<span class="hl-badge">${esc((c.data.speciesList || []).find(s => s.speciesId === r.speciesId)?.speciesName)}</span>` },
            { title: "Mô tả", cls: "hl-muted hl-clip", html: r => esc(r.description) },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC30-UC33 Phương pháp sơ chế
    "so-che": {
        title: "Phương pháp sơ chế",
        sub: "Washed, Natural, Honey, Anaerobic...",
        label: "phương pháp sơ chế", idKey: "processId", nameKey: "processName",
        search: "Tìm tên phương pháp",
        fields: [
            { name: "processName", label: "Tên phương pháp", required: true, max: 200, placeholder: "VD: Honey" },
            descriptionField,
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Tên phương pháp", html: r => `<strong>${esc(r.processName)}</strong>` },
            { title: "Mô tả", cls: "hl-muted hl-clip", html: r => esc(r.description) },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC34-UC37 Mức rang
    "muc-rang": {
        title: "Mức rang",
        sub: "Sắp theo thứ tự từ rang nhạt đến rang đậm. Thứ tự không được trùng nhau.",
        label: "mức rang", idKey: "roastLevelId", nameKey: "roastName",
        search: "Tìm tên mức rang",
        fields: [
            { name: "roastName", label: "Tên mức rang", required: true, max: 200, placeholder: "VD: Rang vừa (Medium)" },
            { name: "sortOrder", label: "Thứ tự (1 = nhạt nhất)", type: "number", min: 1, max: 32767, hint: "Để trống sẽ tự xếp cuối danh sách." },
            descriptionField,
        ],
        columns: [
            { title: "Thứ tự", cls: "hl-num", html: r => `<span class="hl-order">${esc(r.sortOrder)}</span>` },
            { title: "Tên mức rang", html: r => `<strong>${esc(r.roastName)}</strong>` },
            { title: "Mô tả", cls: "hl-muted hl-clip", html: r => esc(r.description) },
            { title: "Sản phẩm", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi sản phẩm, không thể xóa",
    },

    // UC38-UC41 Phương pháp pha (+ UC46 gán độ xay)
    "phuong-phap-pha": {
        title: "Phương pháp pha",
        sub: "Phin, Pour-over V60, Espresso, French Press... kèm thông số pha và độ xay phù hợp.",
        label: "phương pháp pha", idKey: "brewMethodId", nameKey: "methodName",
        search: "Tìm tên phương pháp pha",
        deleteNote: " Các độ xay đã gán cũng bị bỏ.",
        fields: [
            { name: "methodName", label: "Tên phương pháp", required: true, max: 200, placeholder: "VD: Pour-over V60", span2: true },
            { name: "coffeeWaterRatio", label: "Tỉ lệ cà phê : nước", max: 20, placeholder: "VD: 1:15" },
            { name: "waterTempC", label: "Nhiệt độ nước (°C)", max: 20, placeholder: "VD: 92-96" },
            { name: "brewTime", label: "Thời gian pha", max: 30, placeholder: "VD: 2:30 - 3:00 phút" },
            { name: "guide", label: "Hướng dẫn pha", type: "textarea", rows: 4, span2: true, placeholder: "Các bước pha..." },
        ],
        columns: [
            { title: "#", cls: "hl-num", html: (r, c) => c.index + 1 },
            { title: "Phương pháp", html: r => nameWithNote(r.methodName, r.guide) },
            { title: "Tỉ lệ", html: r => dash(r.coffeeWaterRatio) },
            { title: "Nhiệt độ", html: r => dash(r.waterTempC) },
            { title: "Thời gian", html: r => dash(r.brewTime) },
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
            { name: "supplierCode", label: "Mã NCC", required: true, max: 40, upper: true, placeholder: "VD: NCC_CAUDAT", hint: "Chữ IN HOA không dấu, số, _ - ." },
            { name: "supplierName", label: "Tên nhà cung cấp", required: true, max: 200, placeholder: "VD: Công ty TNHH Cà phê Cầu Đất" },
            // [Bỏ MST] bỏ ô mã số thuế (cửa hàng không quản lý thuế)
            { name: "phone", label: "Số điện thoại", max: 20, placeholder: "VD: 0912345678" },
            { name: "email", label: "Email", type: "email", max: 255, placeholder: "VD: lienhe@ncc.vn" },
            { name: "status", label: "Trạng thái", type: "select", options: () => STATUS_OPTIONS, default: "ACTIVE" },
            { name: "address", label: "Địa chỉ", max: 255, span2: true },
        ],
        columns: [
            { title: "Mã", html: r => `<span class="hl-code">${esc(r.supplierCode)}</span>` },
            { title: "Nhà cung cấp", cls: "hl-wide", html: r => nameWithNote(r.supplierName, r.address) },   // [Giao diện gọn] cột tên rộng hơn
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
for (const key of ["so-che", "muc-rang", "do-xay"]) delete CATALOGS[key];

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
    // Đổi sang danh mục khác thì đóng form đang mở
    if (state.key !== key) closeForm();
    state.key = key;
    state.filters = filters;

    // Đổi tiêu đề, nút Thêm, ô tìm kiếm theo danh mục
    $("#list-title").textContent = cat.title;
    $("#list-sub").textContent = cat.sub;
    $("#btn-add").textContent = "+ Thêm " + cat.label;
    $("#search-q").placeholder = cat.search;
    $("#search-q").value = filters.q || "";
    // Có bộ lọc thì hiện nút Xóa lọc
    $("#clear-filter").hidden = !Object.values(filters).some(Boolean);
    // Vẽ dòng tiêu đề bảng theo khai báo columns
    $("#list-head").innerHTML = "<tr>" + cat.columns.map(c =>
        `<th class="${c.cls && c.cls.includes("hl-num") ? "hl-num" : ""}">${c.title}</th>`).join("")
        + `<th class="hl-act">Thao tác</th></tr>`;

    await loadList();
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
        const ctx = { data: state.data, index, used };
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
function renderForm(item) {
    const cat = CATALOGS[state.key];
    $("#form-fields").innerHTML = cat.fields.map(f => {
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
                + (type === "number" ? ` min="${f.min}" max="${f.max}"` : "");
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

    // Ô có upper: tự đổi chữ in hoa ngay khi gõ, giữ vị trí con trỏ
    $("#form-fields").querySelectorAll("input.hl-upper").forEach(input =>
        input.addEventListener("input", () => {
            const pos = input.selectionStart;
            input.value = input.value.toUpperCase();
            input.setSelectionRange(pos, pos);
        }));
}

// UC Thêm (id = null) / UC Sửa (có id): mở form
async function openForm(id) {
    const cat = CATALOGS[state.key];
    hideAlert();
    // Thêm mới: hỏi Servlet giá trị mặc định (VD thứ tự kế tiếp). Sửa: tải bản ghi mới nhất.
    // Thêm: hỏi Servlet giá trị mặc định; Sửa: tải bản ghi mới nhất
    const { status, body } = await api(state.key, id ? { id } : { action: "new" });
    // Lỗi -> báo; 404 (đã bị xóa) thì tải lại danh sách
    if (status !== 200) {
        showAlert("error", body.message);
        if (status === 404) loadList();
        return;
    }
    // Ghi nhớ id đang sửa, đổi tiêu đề form
    state.editingId = id;
    $("#form-title").textContent = (id ? "Sửa " : "Thêm ") + cat.label;
    renderForm(body.item);
    clearErrors();
    // Hiện form, cuộn tới và đặt con trỏ vào ô đầu tiên
    $("#form-panel").hidden = false;
    renderRows();
    // [Giao diện mới] form là hộp thoại nổi nên không cần cuộn tới nữa
    const first = $("#form-fields input:not([type=checkbox]), #form-fields select");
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
    document.querySelectorAll("#form-fields .hl-field").forEach(f => {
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
        const newSupplierCode = state.key === "nha-cung-cap" && !state.editingId
            ? $("#item-form").elements.supplierCode.value.trim().toUpperCase() : null;
        closeForm();
        showAlert("success", body.message);
        if (newSupplierCode) {
            const found = await api("nha-cung-cap", { q: newSupplierCode });
            const created = (found.body.items || []).find(x => x.supplierCode === newSupplierCode);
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

// ===================================================== 5. ĐIỀU HƯỚNG THEO # TRÊN ĐỊA CHỈ

// ===================================================== [Thông tin cung cấp NCC]
// NCC cung cấp những gì: chọn từ danh mục có sẵn (chip bấm chọn nhiều), bấm nút Lưu để ghi.
// Dạng hàng giao chọn 1 hoặc cả 2. Chưa bấm Lưu thì chưa có gì thay đổi trong CSDL.
// Độ xay chỉ hiện khi NCC có giao "Xay sẵn". Giống chỉ hiện của các loài đã chọn.

// Tên, biểu tượng và thứ tự các phần trên màn hình
const CAP_PARTS = [["REGION", "Vùng trồng", '<i class="bi bi-geo-alt"></i>'], ["SPECIES", "Loài cà phê", '<i class="bi bi-flower1"></i>'], ["VARIETY", "Giống cà phê", '<i class="bi bi-tree"></i>'],
    ["PROCESS", "Phương pháp sơ chế", '<i class="bi bi-droplet"></i>'], ["ROAST", "Mức rang", '<i class="bi bi-fire"></i>'], ["GRIND", "Độ xay", '<i class="bi bi-gear"></i>']];

/** Ô tóm tắt ở danh sách NCC: dạng hàng + số mục từng phần; còn trống thì nhắc "Chưa khai báo". */
function capSummary(s) {
    if (!s) return muted("Chưa khai báo");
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
    setCapDirty(false);
    renderCaps();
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
        if (part === "VARIETY") {
            // Giống: chỉ hiện giống của loài đã chọn, nhóm theo loài
            items = items.filter(o => sel.SPECIES.has(Number(o.groupId)));
            if (!sel.SPECIES.size) empty = "Chọn loài cà phê trước để hiện danh sách giống.";
        }
        const count = sel[part].size;
        const chips = (list) => `<div class="hl-chips">${list.map(o => chip(part, o.id, o.name, sel[part].has(Number(o.id)))).join("")}</div>`;
        const body = !items.length ? `<p class="cap-empty">${empty}</p>`
            : part === "VARIETY"
                ? [...new Set(items.map(o => o.groupName))].map(g =>
                    `<div class="hl-chip-group"><small>${esc(g)}</small>${chips(items.filter(o => o.groupName === g))}</div>`).join("")
                : chips(items);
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
    if (!CATALOGS[path] && path !== "nha-cung-cap/thong-tin" && path !== "phuong-phap-pha/gan-do-xay") {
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
    } else if (path === "phuong-phap-pha/gan-do-xay") {
        tab = "phuong-phap-pha"; view = "view-grind";
        openGrind(params.id);
    // Tên danh mục hợp lệ -> màn hình danh sách
    } else if (CATALOGS[path]) {
        tab = path; view = "view-list";
        openList(path, params);
    }
    // Hiện đúng 1 màn hình, tô tab đang chọn, đổi tiêu đề trang
    for (const id of ["view-home", "view-list", "view-grind", "view-caps"]) $("#" + id).hidden = id !== view;
    document.querySelectorAll(".hl-tab").forEach(a => a.classList.toggle("active", a.dataset.tab === tab));
    document.title = (tab === "tong-quan" ? "Tổng quan" : CATALOGS[tab].title) + " - Danh mục";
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
