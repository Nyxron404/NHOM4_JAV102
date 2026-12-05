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
            { title: "Tỉnh/thành", html: (r, c) => esc((c.data.provinces || []).find(p => p.provinceId === r.provinceId)?.provinceName) },
            // Cột độ cao: hiện khoảng thấp - cao, hoặc chỉ 1 đầu
            {
                title: "Độ cao (m)", html: r => {
                    const lo = r.altitudeMinM, hi = r.altitudeMaxM;
                    if (lo != null && hi != null) return `${lo} – ${hi}`;
                    if (lo != null) return `từ ${lo}`;
                    if (hi != null) return `đến ${hi}`;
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
                title: `Độ xay phù hợp <span class="hl-muted">(★ khuyến nghị)</span>`, raw: true,
                html: (r, c) => {
                    const names = (c.data.grindNames || {})[r.brewMethodId] || [];
                    if (!names.length) return muted("Chưa gán");
                    return names.map(n => `<span class="hl-badge ${n.startsWith("★") ? "hl-badge-rec" : ""}">${esc(n)}</span>`).join("");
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
            { title: "Gói bán", cls: "hl-num", html: (r, c) => c.used },
        ],
        blocked: "Đang được dùng bởi gói bán, không thể xóa",
    },

    // UC47-UC50 Nhà cung cấp
    "nha-cung-cap": {
        title: "Nhà cung cấp",
        sub: "NCC đã có hóa đơn nhập không xóa được (giữ lịch sử) - dùng “Ngừng hợp tác”.",
        label: "nhà cung cấp", idKey: "supplierId", nameKey: "supplierName",
        search: "Tìm tên, mã, MST, số điện thoại",
        // Bộ lọc theo trạng thái hợp tác
        filters: [{ name: "status", all: "Tất cả trạng thái", options: () => STATUS_OPTIONS }],
        fields: [
            { name: "supplierCode", label: "Mã NCC", required: true, max: 40, upper: true, placeholder: "VD: NCC_CAUDAT", hint: "Chữ IN HOA không dấu, số, _ - ." },
            { name: "supplierName", label: "Tên nhà cung cấp", required: true, max: 200, placeholder: "VD: Công ty TNHH Cà phê Cầu Đất" },
            { name: "taxCode", label: "Mã số thuế", max: 14, placeholder: "0312345678 hoặc 0312345678-001" },
            { name: "phone", label: "Số điện thoại", max: 20, placeholder: "VD: 0912345678" },
            { name: "email", label: "Email", type: "email", max: 255, placeholder: "VD: lienhe@ncc.vn" },
            { name: "status", label: "Trạng thái", type: "select", options: () => STATUS_OPTIONS, default: "ACTIVE" },
            { name: "address", label: "Địa chỉ", max: 255, span2: true },
        ],
        columns: [
            { title: "Mã", html: r => `<span class="hl-code">${esc(r.supplierCode)}</span>` },
            { title: "Nhà cung cấp", html: r => nameWithNote(r.supplierName, r.address) },
            { title: "MST", html: r => dash(r.taxCode) },
            {
                title: "Liên hệ", html: r => (r.phone || r.email)
                    ? (r.phone ? `<div>${esc(r.phone)}</div>` : "") + (r.email ? `<div class="hl-muted">${esc(r.email)}</div>` : "")
                    : muted("—")
            },
            {
                title: "Trạng thái", html: r => r.status === "ACTIVE"
                    ? `<span class="hl-status on">Đang hợp tác</span>` : `<span class="hl-status off">Ngừng hợp tác</span>`
            },
            { title: "Hóa đơn nhập", cls: "hl-num", html: (r, c) => c.used },
        ],
        // NCC ngừng hợp tác: dòng hiện mờ
        rowClass: r => r.status === "INACTIVE" ? "is-inactive" : "",
        // Nút đổi trạng thái: đang hợp tác -> Ngừng, ngừng -> Hợp tác lại
        // [Gán độ xay theo biến thể] nút "Mặt hàng" mở danh sách mặt hàng NCC chào bán
        extraActions: r => `<a class="hl-btn hl-btn-sm" href="#nha-cung-cap/mat-hang?id=${r.supplierId}">Mặt hàng</a>`
            + `<button type="button" class="hl-btn hl-btn-sm" data-act="status" data-id="${r.supplierId}"
                data-status="${r.status === "ACTIVE" ? "INACTIVE" : "ACTIVE"}">${r.status === "ACTIVE" ? "Ngừng hợp tác" : "Hợp tác lại"}</button>`,
        blocked: "Đã có hóa đơn nhập, hãy dùng Ngừng hợp tác",
    },
};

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
        const cells = cat.columns.map(c => `<td class="${c.cls || ""}">${c.html(r, ctx)}</td>`).join("");
        // Cột thao tác: nút riêng + Sửa + Xóa (Xóa bị khóa nếu đang được dùng)
        const actions = (cat.extraActions ? cat.extraActions(r) : "")
            + `<button type="button" class="hl-btn hl-btn-sm" data-act="edit" data-id="${id}">Sửa</button>`
            + `<button type="button" class="hl-btn hl-btn-sm hl-btn-danger" data-act="delete" data-id="${id}"
                 ${used > 0 ? "disabled" : ""} title="${used > 0 ? esc(cat.blocked) : "Xóa"}">Xóa</button>`;
        return `<tr class="${classes}">${cells}<td class="hl-act">${actions}</td></tr>`;
    }).join("");

    // Không có dòng: báo không tìm thấy (đang lọc) hoặc chưa có dữ liệu
    if (!items.length) {
        const filtered = Object.values(state.filters).some(Boolean);
        $("#list-body").innerHTML = `<tr><td colspan="${cat.columns.length + 1}" class="hl-empty">${filtered
            ? "Không tìm thấy " + esc(cat.label) + " phù hợp."
            : "Chưa có " + esc(cat.label) + " nào. Bấm “+ Thêm " + esc(cat.label) + "” để bắt đầu."}</td></tr>`;
    }
    // Số bản ghi trên tiêu đề bảng
    $("#list-count").textContent = items.length + " " + cat.label;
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
    $("#form-panel").scrollIntoView({ behavior: "smooth", block: "start" });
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
        closeForm();
        showAlert("success", body.message);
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
    }).join("") : `<tr><td colspan="5" class="hl-empty">Chưa có độ xay nào. Hãy <a class="hl-link" href="#do-xay">thêm độ xay</a> trước.</td></tr>`;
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

// ===================================================== [Gán độ xay theo biến thể]
// Gợi ý = PHÙ HỢP (cách pha của biến thể) ∩ LÀM ĐƯỢC (dạng hàng NCC giao) - server tính sẵn trong từng dòng độ xay.
// Người dùng tick / bỏ tick tùy ý; dòng khác gợi ý hiện nhãn "chỉnh tay". Độ xay NCC không làm được thì khóa.

// Tên hiển thị của dạng hàng NCC giao (supplier_offerings.supply_form)
const SUPPLY_FORMS = { GREEN: "Nhân xanh", ROASTED_WHOLE: "Rang nguyên hạt", ROASTED_GROUND: "Rang xay sẵn" };

// Danh sách biến thể, lọc theo loài + từ khóa (#gan-do-xay?q=..&speciesId=..)
async function openVariantGrindList(params) {
    $("#vg-q").value = params.q || "";
    const { status, body } = await api("gan-do-xay", { q: params.q, speciesId: params.speciesId });
    if (status !== 200) { showAlert("error", body.message); return; }
    $("#vg-species").innerHTML = optionsHtml(speciesOptions(body), params.speciesId, "Tất cả loài");
    const items = body.items || [];
    $("#vg-body").innerHTML = items.length ? items.map(v => `<tr>
            <td>${dash(v.speciesName)}</td>
            <td><strong>${esc(v.variantName)}</strong> <span class="hl-code">${esc(v.variantCode)}</span>
                <div class="hl-muted">${esc(v.productName)}</div></td>
            <td>${dash(v.regionName)}</td><td>${dash(v.processName)}</td><td>${dash(v.roastName)}</td>
            <td class="hl-num">${v.brewCount}</td><td class="hl-num">${v.offerCount}</td>
            <td class="hl-num">${v.optionCount ? v.optionCount : muted("Chưa gán")}</td>
            <td class="hl-act"><a class="hl-btn hl-btn-sm" href="#gan-do-xay/bien-the?id=${v.variantId}">Gán độ xay</a></td>
        </tr>`).join("")
        : `<tr><td colspan="9" class="hl-empty">Không có biến thể nào phù hợp.</td></tr>`;
    $("#vg-count").textContent = items.length + " biến thể";
}

// Tìm kiếm: ghi bộ lọc lên địa chỉ để bấm Back vẫn giữ
$("#vg-search").addEventListener("submit", (e) => {
    e.preventDefault();
    const params = new URLSearchParams();
    for (const [k, v] of new FormData(e.target)) if (v.trim()) params.append(k, v.trim());
    const hash = "#gan-do-xay" + ([...params].length ? "?" + params : "");
    if (location.hash === hash) route(); else location.hash = hash;
});

// Dữ liệu biến thể đang mở: {variant, grinds, brews, offers, packages}
let vgData = null;

async function openVariantGrind(id) {
    const { status, body } = await api("gan-do-xay", { id });
    if (status !== 200) {
        flash = { type: "error", message: body.message };
        location.hash = "#gan-do-xay";
        return;
    }
    vgData = body;
    const v = body.variant;
    $("#vg-title").textContent = `Gán độ xay cho “${v.variantName}”`;
    $("#vg-info").textContent = [v.productName, v.speciesName, v.varietyName, v.regionName, v.processName, v.roastName]
        .filter(Boolean).join(" · ");
    // Căn cứ PHÙ HỢP: cách pha đã gán ở trang Sản phẩm
    $("#vg-brews").innerHTML = body.brews.length
        ? body.brews.map(b => `<span class="hl-badge">${esc(b.methodName)}</span>`).join("")
        : muted("Chưa gán cách pha cho biến thể (trang Sản phẩm) nên chỉ gợi ý được Nguyên hạt");
    // Căn cứ LÀM ĐƯỢC: mặt hàng NCC
    $("#vg-offers").innerHTML = body.offers.length
        ? body.offers.map(o => `<span class="hl-badge">${esc(o.supplierName)}: ${esc(SUPPLY_FORMS[o.supplyForm])}${o.grindName ? " – " + esc(o.grindName) : ""}</span>`).join("")
        : muted("Chưa khai báo mặt hàng NCC nên không giới hạn dạng hàng");
    // Chưa lưu lần nào -> tick sẵn theo gợi ý; đã lưu -> hiện đúng phần đã lưu
    renderVariantGrinds(!body.grinds.some(g => g.selected));
}

/** Độ xay mặc định khi theo gợi ý: ưu tiên xay sẵn khuyến nghị ★, rồi nguyên hạt, rồi cái đầu tiên. */
function vgSuggestedDefault() {
    const s = vgData.grinds.filter(g => g.suggested);
    return (s.find(g => g.recommended && !g.isWholeBean) || s.find(g => g.isWholeBean) || s[0] || {}).grindSizeId;
}

/** Vẽ 2 bảng Nguyên hạt / Xay sẵn. useSuggestion = tick theo gợi ý thay vì theo phần đã lưu. */
function renderVariantGrinds(useSuggestion) {
    const def = useSuggestion ? vgSuggestedDefault() : (vgData.grinds.find(g => g.isDefault) || {}).grindSizeId;
    const row = (g) => {
        // Độ xay NCC không làm được thì luôn bỏ tick và khóa
        const checked = g.feasible && (useSuggestion ? g.suggested : g.selected);
        const lock = g.feasible ? "" : "disabled";
        return `<tr data-id="${g.grindSizeId}">
            <td class="hl-choice"><input type="checkbox" name="grind" value="${g.grindSizeId}" ${checked ? "checked" : ""} ${lock} aria-label="Bán" /></td>
            <td class="hl-choice"><input type="radio" name="defaultGrind" value="${g.grindSizeId}" ${checked && g.grindSizeId === def ? "checked" : ""} aria-label="Mặc định" /></td>
            <td><strong>${esc(g.grindName)}</strong> <span class="hl-code">${esc(g.grindCode)}</span></td>
            <td>${g.isWholeBean ? muted("Khách tự xay tại nhà") : (g.brewNames.length ? esc(g.brewNames.join(", ")) : muted("—"))}</td>
            <td class="vg-tags"></td>
        </tr>`;
    };
    const empty = (text) => `<tr><td colspan="5" class="hl-empty">${text}</td></tr>`;
    const whole = vgData.grinds.filter(g => g.isWholeBean);
    const ground = vgData.grinds.filter(g => !g.isWholeBean);
    $("#vg-whole").innerHTML = whole.length ? whole.map(row).join("") : empty("Chưa có độ xay loại “Nguyên hạt” trong danh mục Độ xay.");
    $("#vg-ground").innerHTML = ground.length ? ground.map(row).join("") : empty("Chưa có độ xay nào.");
    refreshVariantGrindTags();
}

/** Cập nhật nhãn từng dòng (Khuyến nghị / Gợi ý / chỉnh tay / NCC không làm được) + cảnh báo gói. */
function refreshVariantGrindTags() {
    const chosen = new Set();
    document.querySelectorAll("#vg-form tr[data-id]").forEach(tr => {
        const g = vgData.grinds.find(x => x.grindSizeId === Number(tr.dataset.id));
        const box = tr.querySelector('input[name="grind"]');
        const radio = tr.querySelector('input[name="defaultGrind"]');
        if (box.checked) chosen.add(g.grindSizeId);
        const tags = [];
        if (g.suggested) tags.push(g.recommended ? `<span class="hl-badge hl-badge-rec">★ Khuyến nghị</span>` : `<span class="hl-badge">Gợi ý</span>`);
        if (!g.feasible) tags.push(`<span class="hl-badge hl-badge-off">NCC chỉ giao hàng xay sẵn cỡ khác</span>`);
        else if (box.checked !== g.suggested) tags.push(`<span class="hl-badge hl-badge-manual">chỉnh tay</span>`);
        tr.querySelector(".vg-tags").innerHTML = tags.join(" ");
        // Chỉ chọn làm mặc định được khi đang bán độ xay đó
        radio.disabled = !box.checked;
        if (!box.checked) radio.checked = false;
    });
    // Gói đang có: gói nào dùng độ xay không còn được chọn thì tô đỏ + cảnh báo
    const pk = vgData.packages;
    const bad = pk.filter(p => p.status === "ACTIVE" && !chosen.has(p.grindSizeId));
    $("#vg-packages").innerHTML = (pk.length
        ? pk.map(p => `<span class="hl-badge ${chosen.has(p.grindSizeId) ? "" : "hl-badge-off"}">${esc(p.sku)} · ${esc(p.weightG)} g · ${esc(p.grindName)}</span>`).join(" ")
        : muted("Biến thể chưa có gói nào"))
        + (bad.length ? `<div class="hl-alert hl-alert-err">${bad.length} gói đang bán dùng độ xay không được chọn. Hãy ngừng gói đó ở trang Sản phẩm hoặc chọn lại độ xay.</div>` : "");
}

$("#vg-form").addEventListener("change", refreshVariantGrindTags);
// Nút "Áp dụng gợi ý": bỏ hết chỉnh tay, tick lại theo gợi ý (chưa lưu cho tới khi bấm Lưu)
$("#vg-apply").addEventListener("click", () => renderVariantGrinds(true));

// Lưu: gửi nhiều ô "grind" cùng tên nên tự dựng URLSearchParams (hàm api() chỉ nhận 1 giá trị / tên)
$("#vg-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const params = new URLSearchParams(new FormData(e.target));
    params.append("action", "save");
    params.append("id", vgData.variant.variantId);
    let status = 0, body;
    try {
        const res = await fetch(API + "gan-do-xay", {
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
        flash = { type: "success", message: body.message };
        location.hash = "#gan-do-xay";
    } else {
        showAlert("error", body.message);
    }
});

// ---------- Mặt hàng NCC chào bán (#nha-cung-cap/mat-hang?id=..)
let offerSupplierId = null;

async function openOffers(id) {
    const { status, body } = await api("nha-cung-cap", { action: "offers", id });
    if (status !== 200) {
        flash = { type: "error", message: body.message };
        location.hash = "#nha-cung-cap";
        return;
    }
    offerSupplierId = body.supplier.supplierId;
    $("#of-title").textContent = `Mặt hàng của “${body.supplier.supplierName}”`;
    // Ô chọn biến thể: "Sản phẩm – Biến thể (Vùng)"
    $("#of-variant").innerHTML = optionsHtml(body.variants.map(v => ({
        value: v.variantId,
        text: `${v.productName} – ${v.variantName}${v.regionName ? " (" + v.regionName + ")" : ""}`,
    })), "", "— Chọn biến thể —");
    $("#of-grind").innerHTML = optionsHtml(body.grindSizes.map(g => ({ value: g.grindSizeId, text: g.grindName })), "", "— Độ xay NCC giao —");
    toggleOfferGrind();
    $("#of-body").innerHTML = body.offers.length ? body.offers.map(o => `<tr>
            <td><strong>${esc(o.variantName)}</strong> <span class="hl-code">${esc(o.variantCode)}</span>
                <div class="hl-muted">${esc(o.productName)}</div></td>
            <td>${dash(o.regionName)}</td>
            <td><span class="hl-badge hl-form-${o.supplyForm.toLowerCase()}">${esc(SUPPLY_FORMS[o.supplyForm])}</span>${o.grindName ? " " + esc(o.grindName) : ""}</td>
            <td class="hl-muted">${esc(o.note)}</td>
            <td class="hl-act"><a class="hl-btn hl-btn-sm" href="#gan-do-xay/bien-the?id=${o.variantId}">Gán độ xay</a>
                <button type="button" class="hl-btn hl-btn-sm hl-btn-danger" data-offer="${o.offeringId}">Xóa</button></td>
        </tr>`).join("")
        : `<tr><td colspan="5" class="hl-empty">Nhà cung cấp chưa có mặt hàng nào. Thêm ở khung phía trên.</td></tr>`;
    $("#of-count").textContent = body.offers.length + " mặt hàng";
}

// Chỉ hiện ô "Độ xay NCC giao" khi dạng hàng là Rang xay sẵn
function toggleOfferGrind() {
    const ground = $("#of-form").elements.supplyForm.value === "ROASTED_GROUND";
    $("#of-grind-wrap").hidden = !ground;
    $("#of-grind").required = ground;
}
$("#of-form").elements.supplyForm.addEventListener("change", toggleOfferGrind);

$("#of-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const { status, body } = await api("nha-cung-cap", formParams(e.target, { action: "addOffer", id: offerSupplierId }), "POST");
    showAlert(status === 200 ? "success" : "error", body.message);
    if (status === 200) {
        e.target.reset();
        openOffers(offerSupplierId);
    }
});

$("#of-body").addEventListener("click", async (e) => {
    const btn = e.target.closest("button[data-offer]");
    if (!btn || !confirm("Xóa mặt hàng này của nhà cung cấp?")) return;
    const { status, body } = await api("nha-cung-cap",
        { action: "deleteOffer", id: offerSupplierId, offeringId: btn.dataset.offer }, "POST");
    showAlert(status === 200 ? "success" : "error", body.message);
    openOffers(offerSupplierId);
});

// Điều hướng theo phần # của địa chỉ: chọn màn hình và tab
function route() {
    // Tách đường dẫn và tham số, VD #vung-trong?q=cau
    const [rawPath, query = ""] = location.hash.slice(1).split("?");
    const path = decodeURIComponent(rawPath);
    const params = Object.fromEntries(new URLSearchParams(query));   // tự giải mã %xx và dấu +

    hideAlert();
    // Có thông báo chờ thì hiện ra
    if (flash) { showAlert(flash.type, flash.message); flash = null; }

    let tab = "tong-quan", view = "view-home";
    // #phuong-phap-pha/gan-do-xay -> màn hình gán độ xay
    if (path === "phuong-phap-pha/gan-do-xay") {
        tab = "phuong-phap-pha"; view = "view-grind";
        openGrind(params.id);
    // Tên danh mục hợp lệ -> màn hình danh sách
    } else if (path === "gan-do-xay") {
        // [Gán độ xay theo biến thể] danh sách biến thể
        tab = "gan-do-xay"; view = "view-vg-list";
        openVariantGrindList(params);
    } else if (path === "gan-do-xay/bien-the") {
        // [Gán độ xay theo biến thể] màn hình gán của 1 biến thể
        tab = "gan-do-xay"; view = "view-vg";
        openVariantGrind(params.id);
    } else if (path === "nha-cung-cap/mat-hang") {
        // [Gán độ xay theo biến thể] mặt hàng NCC chào bán
        tab = "nha-cung-cap"; view = "view-offers";
        openOffers(params.id);
    } else if (CATALOGS[path]) {
        tab = path; view = "view-list";
        openList(path, params);
    }
    // Hiện đúng 1 màn hình, tô tab đang chọn, đổi tiêu đề trang
    for (const id of ["view-home", "view-list", "view-grind", "view-vg-list", "view-vg", "view-offers"]) $("#" + id).hidden = id !== view;
    document.querySelectorAll(".hl-tab").forEach(a => a.classList.toggle("active", a.dataset.tab === tab));
    document.title = (tab === "tong-quan" ? "Tổng quan" : tab === "gan-do-xay" ? "Gán độ xay" : CATALOGS[tab].title) + " - Danh mục";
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
