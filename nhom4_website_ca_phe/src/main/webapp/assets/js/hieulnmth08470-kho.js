/* =====================================================================
 * Tồn kho, kiểm kê và thông báo — phần Lê Nguyễn Minh Hiếu (UC105 – UC129)
 * Dùng cho 3 trang (chọn theo <body data-page>):
 *   stock         : pages/hieulnmth08470/kho-hang.html  — UC105..UC116 tồn theo gói, lô, lịch sử, xuất hủy, ngưỡng
 *   counts        : pages/hieulnmth08470/kiem-ke.html   — UC117..UC124 phiếu kiểm kê / điều chỉnh tồn
 *   notifications : pages/hieulnmth08470/thong-bao.html — UC127..UC129 thông báo (UC113, UC125, UC126 chạy nền)
 * Gọi API: ../../api/kho, ../../api/kiem-ke, ../../api/thong-bao
 * Cách viết giống assets/js/minhpvth08530-tai-khoan.js (api(), openModal(), bảng mở dòng chi tiết).
 * ===================================================================== */
// Bọc toàn bộ trong 1 hàm tự chạy để biến không lẫn với file JS khác
(function () {
    "use strict";

    // Gốc địa chỉ API: ../../api/kho, ../../api/kiem-ke, ../../api/thong-bao
    const API = "../../api";
    // Viết tắt tìm 1 phần tử / nhiều phần tử
    const $ = (selector, root = document) => root.querySelector(selector);
    const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

    // Nhãn tiếng Việt cho mã trạng thái tồn (UC107)
    const STOCK_TEXT = { OUT_OF_STOCK: "Hết hàng", LOW_STOCK: "Sắp hết", IN_STOCK: "Đủ hàng" };   // 13/12 tính trên số Bán được
    // Nhãn trạng thái hạn sử dụng (UC109)
    const EXPIRY_TEXT = { EXPIRED: "Hết hạn", NEAR_EXPIRY: "Cận hạn", VALID: "Còn hạn" };
    // Nhãn loại biến động trong lịch sử kho (UC111), gồm cả giữ / bỏ giữ hàng lỗi và trả NCC
    const MOVE_TEXT = { IMPORT: "Nhập hàng", SALE: "Bán hàng", SALE_RETURN: "Hoàn bán", DEFECT_HOLD: "Giữ hàng lỗi", DEFECT_RELEASE: "Bỏ giữ hàng lỗi",
        DISPOSAL: "Xuất hủy", ADJUSTMENT: "Điều chỉnh", SUPPLIER_RETURN: "Trả NCC", LOT_SPLIT: "Tách lô" };
    // Nhãn trạng thái thanh toán của phiếu trả NCC (UC-K05)
    const SETTLE_TEXT = { WAITING: "Chờ NCC hoàn", REFUNDED: "NCC đã hoàn tiền", OFFSET: "Đã cấn trừ" };
    // Nhãn trạng thái và loại phiếu kiểm kê (UC120)
    const COUNT_STATUS = { DRAFT: "Nháp", PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };
    const COUNT_TYPE = { COUNT: "Kiểm kê", ADJUSTMENT: "Điều chỉnh lô" };
    // Nhãn loại thông báo (UC127)
    const NOTIFY_TYPE = { EXPIRED: "Lô hết hạn", NEAR_EXPIRY: "Lô cận hạn", LOW_STOCK: "Tồn thấp", OUT_OF_STOCK: "Hết hàng", RETURN_REQ: "Yêu cầu đổi/trả", DEFECT_ITEM: "Hàng lỗi khách trả", QR_REPORT: "Báo cáo QR không hợp lệ", LATE_PAYMENT: "Tiền về QR đã đóng", ACTIVITY: "Hoạt động", FADING: "Lô giảm hương", STALE: "Lô quá độ tươi" };
    // [10/12] Nhóm của thông báo hoạt động (cột category, trigger DB ghi)
    const ACTIVITY_CATEGORY = { BAN_HANG: "Bán hàng", DOI_TRA: "Đổi / trả", THANH_TOAN: "Thanh toán", NHAP_HANG: "Nhập hàng",
        KHO: "Kho", SAN_PHAM: "Sản phẩm", GIA: "Giá bán", TAI_KHOAN: "Tài khoản", DANG_NHAP: "Đăng nhập",
        KHACH_HANG: "Khách hàng", VOUCHER: "Voucher", NCC: "Nhà cung cấp", CAU_HINH: "Cấu hình" };

    // Các biểu tượng SVG dùng trên nút
    const ICON = {
        edit: '<svg viewBox="0 0 24 24"><path d="M4 17.2V20h2.8l8.3-8.3-2.8-2.8L4 17.2Zm13.7-7.5a1 1 0 0 0 0-1.4L15.7 6.3a1 1 0 0 0-1.4 0l-1.1 1.1 2.8 2.8 1.7-1.5ZM14 18h6v2h-6v-2Z"/></svg>',
        history: '<svg viewBox="0 0 24 24"><path d="M13 3a9 9 0 0 0-9 9H1l4 4 4-4H6a7 7 0 1 1 2.1 5l-1.4 1.4A9 9 0 1 0 13 3Zm-1 5v5l4.3 2.5.7-1.2-3.5-2.1V8H12Z"/></svg>',
        box: '<svg viewBox="0 0 24 24"><path d="M12 2 3 7v10l9 5 9-5V7l-9-5Zm0 2.3L18.6 8 12 11.7 5.4 8 12 4.3Z"/></svg>',
        check: '<svg viewBox="0 0 24 24"><path d="m9 16.2-4.2-4.2-1.4 1.4L9 19 21 7l-1.4-1.4L9 16.2Z"/></svg>',
        close: '<svg viewBox="0 0 24 24"><path d="M18.3 5.7 12 12l6.3 6.3-1.4 1.4L10.6 13.4 4.3 19.7 2.9 18.3 9.2 12 2.9 5.7 4.3 4.3l6.3 6.3 6.3-6.3 1.4 1.4Z"/></svg>',
        trash: '<svg viewBox="0 0 24 24"><path d="M9 3h6l1 2h4v2H4V5h4l1-2Zm-3 6h12l-1 12H7L6 9Zm4 2v8h1.5v-8H10Zm3.5 0v8H15v-8h-1.5Z"/></svg>',
        save: '<svg viewBox="0 0 24 24"><path d="M17 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V7l-4-4Zm-5 16a3 3 0 1 1 0-6 3 3 0 0 1 0 6Zm3-10H5V5h10v4Z"/></svg>',
        send: '<svg viewBox="0 0 24 24"><path d="M2 21 23 12 2 3v7l15 2-15 2v7Z"/></svg>',
        count: '<svg viewBox="0 0 24 24"><path d="M9 2h6v2h4v18H5V4h4V2Zm0 4H7v14h10V6h-2v2H9V6Z"/></svg>',
    };

    // ------------------------------------------------------------------ tiện ích

    // Thoát ký tự HTML để dữ liệu không chạy thành mã (chống XSS)
    function esc(value) {
        return String(value ?? "").replace(/[&<>"']/g, (ch) => ({
            "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
        }[ch]));
    }

    // Ngày giờ theo giờ Việt Nam, dạng dd/mm/yyyy hh:mm
    function dateTime(value) {
        if (!value) return "—";
        return new Date(value).toLocaleString("vi-VN", {
            timeZone: "Asia/Ho_Chi_Minh", day: "2-digit", month: "2-digit", year: "numeric",
            hour: "2-digit", minute: "2-digit",
        });
    }

    /** "2026-11-19" -> "19/11/2026" (không đổi múi giờ). */
    // Ngày dạng dd/mm/yyyy, cắt chuỗi trực tiếp để không bị lệch múi giờ
    function day(value) {
        if (!value) return "—";
        const [y, m, d] = String(value).slice(0, 10).split("-");
        return `${d}/${m}/${y}`;
    }

    // Số có dấu phân cách hàng nghìn
    function num(value) {
        if (value === null || value === undefined || value === "") return "—";
        return Number(value).toLocaleString("vi-VN");
    }

    // Số tiền kèm đơn vị đ
    function money(value) {
        if (value === null || value === undefined) return "—";
        return Number(value).toLocaleString("vi-VN") + " đ";
    }

    // Số lượng thay đổi: + xanh, - đỏ, 0 xám
    function signed(value) {
        const n = Number(value) || 0;
        if (n === 0) return '<span class="muted">0</span>';
        return n > 0 ? `<span class="qty-plus">+${num(n)}</span>` : `<span class="qty-minus">${num(n)}</span>`;
    }

    // Nhãn màu theo mã trạng thái
    function badge(code, texts) {
        return code ? `<span class="badge badge-${esc(code)}">${esc(texts[code] || code)}</span>` : "";
    }

    // Số ngày còn lại tới hạn: âm = quá hạn
    function daysLeft(n) {
        if (n === null || n === undefined) return "—";
        if (n < 0) return `<span class="qty-minus">quá ${-n} ngày</span>`;
        if (n === 0) return '<span class="qty-minus">hôm nay</span>';
        return `${n} ngày`;
    }

    // Gọi API: params -> GET trên URL, form -> POST dạng form
    async function api(path, { params, form } = {}) {
        let url = `${API}/${path}`;
        // Chỉ đưa tham số có giá trị lên URL
        if (params) {
            const query = new URLSearchParams();
            Object.entries(params).forEach(([key, value]) => {
                if (value !== null && value !== undefined && value !== "") query.append(key, value);
            });
            if (query.toString()) url += "?" + query;
        }
        const options = { method: form ? "POST" : "GET", headers: {} };
        // POST gửi dạng x-www-form-urlencoded
        if (form) {
            options.body = form instanceof URLSearchParams ? form : new URLSearchParams(form);
            options.headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
        }
        let response;
        // Lỗi mạng -> báo không kết nối được
        try {
            response = await fetch(url, options);
        } catch (e) {
            throw new Error("Không kết nối được máy chủ");
        }
        let data = null;
        // Đọc JSON trả về (lỗi thì để null)
        try { data = await response.json(); } catch (e) { data = null; }
        // 401 = hết phiên: chuyển sang trang đăng nhập, quay lại trang này sau khi đăng nhập
        if (response.status === 401) {
            location.href = "../minhpvth08530/dang-nhap.html?next=" + encodeURIComponent(location.pathname + location.search);
            throw new Error("Phiên đăng nhập đã hết");
        }
        // Mã lỗi khác -> ném lỗi kèm câu báo của server
        if (!response.ok) throw new Error((data && data.error) || `Lỗi ${response.status}`);
        return data;
    }

    // Đọc mọi ô của 1 form thành object, bỏ khoảng trắng 2 đầu
    function formData(form) {
        const data = {};
        new FormData(form).forEach((value, key) => { data[key] = typeof value === "string" ? value.trim() : value; });
        return data;
    }

    // Hiện thông báo nhỏ ở góc màn hình, tự tắt sau 3,6 giây
    function toast(message, type = "ok") {
        const root = $("#toastRoot");
        if (!root) return;
        const el = document.createElement("div");
        el.className = "toast" + (type === "error" ? " error" : "");
        el.textContent = message;
        root.appendChild(el);
        setTimeout(() => el.remove(), 3600);
    }

    // Hiện / ẩn dòng lỗi trong hộp thoại
    function showError(box, message) {
        box.textContent = message || "";
        box.classList.toggle("show", !!message);
    }

    // Mở hộp thoại dùng chung: tiêu đề, nội dung, nút xác nhận, hàm xử lý khi bấm
    function openModal({ title, body, submitText = "Lưu", onSubmit, danger = false, wide = false, onOpen }) {
        const root = $("#modalRoot");
        root.innerHTML = `
          <div class="modal-backdrop">
            <form class="modal ${wide ? "wide" : ""}" novalidate>
              <div class="modal-head"><h3>${esc(title)}</h3>
                <button type="button" class="modal-close" aria-label="Đóng">×</button></div>
              <div class="modal-body"><div class="form-error"></div>${body}</div>
              <div class="modal-foot">
                <button type="button" class="btn" data-close>${onSubmit ? "Hủy" : "Đóng"}</button>
                ${onSubmit ? `<button type="submit" class="btn ${danger ? "btn-danger" : "btn-primary"}">${esc(submitText)}</button>` : ""}
              </div>
            </form>
          </div>`;
        // Gắn các cách đóng hộp thoại: nút X, nút Hủy, bấm ra ngoài
        const form = $("form", root);
        const close = () => { root.innerHTML = ""; };
        $(".modal-close", root).onclick = close;
        $("[data-close]", root).onclick = close;
        $(".modal-backdrop", root).addEventListener("mousedown", (e) => {
            if (e.target.classList.contains("modal-backdrop")) close();
        });
        // Bấm nút xác nhận: khóa nút, gọi onSubmit, lỗi thì hiện trong hộp thoại
        form.addEventListener("submit", async (e) => {
            e.preventDefault();
            if (!onSubmit) return;
            const button = $("button[type=submit]", form);
            button.disabled = true;
            showError($(".form-error", form), "");
            try {
                // onSubmit trả true thì giữ hộp thoại mở
                const keepOpen = await onSubmit(formData(form), form);
                if (!keepOpen) close();
            } catch (err) {
                showError($(".form-error", form), err.message);
                button.disabled = false;
            }
        });
        // Cho phép làm thêm việc khi vừa mở (VD gắn sự kiện cho ô nhập)
        if (onOpen) onOpen(form);
        // Đặt con trỏ vào ô nhập đầu tiên
        const first = $("input:not([type=hidden]):not([readonly]), select, textarea", form);
        if (first) setTimeout(() => first.focus(), 30);
        return form;
    }

    // Chờ người dùng ngừng gõ một lúc mới chạy (tránh gọi API mỗi phím)
    function debounce(fn, wait) {
        let timer;
        return (...args) => { clearTimeout(timer); timer = setTimeout(() => fn(...args), wait); };
    }

    /** Lọc ngay khi gõ / đổi ô. */
    // Bộ lọc: ô tìm kiếm lọc sau 300ms, ô khác lọc ngay khi đổi
    function bindFilter(form, reload) {
        const later = debounce(reload, 300);
        form.addEventListener("input", (e) => (e.target.type === "search" ? later() : null));
        form.addEventListener("change", (e) => (e.target.type !== "search" ? reload() : null));
        form.addEventListener("submit", (e) => { e.preventDefault(); reload(); });
    }

    // Vẽ bảng; không có dòng thì hiện câu báo trống
    function table(head, rows, empty) {
        return rows
            ? `<div class="scroll"><table class="staff"><thead><tr>${head}</tr></thead><tbody>${rows}</tbody></table></div>`
            : `<div class="staff-empty">${esc(empty)}</div>`;
    }

    // Khung chi tiết mở ra dưới 1 dòng của bảng
    function detailBox(title, rowsHtml, buttons) {
        return `<div class="detail-box">
            <div class="detail-tabs"><span class="active">${esc(title)}</span></div>
            ${rowsHtml}
            ${buttons ? `<div class="detail-buttons">${buttons}</div>` : ""}
          </div>`;
    }

    /** Bảng 4 cột "nhãn | giá trị | nhãn | giá trị" như chi tiết nhân viên. */
    // Bảng chi tiết 4 cột: nhãn | giá trị | nhãn | giá trị
    function pairs(items) {
        let html = '<table class="detail-table">';
        for (let i = 0; i < items.length; i += 2) {
            const a = items[i];
            const b = items[i + 1];
            html += `<tr><th>${esc(a[0])}</th><td>${a[1]}</td>${b ? `<th>${esc(b[0])}</th><td>${b[1]}</td>` : "<th></th><td></td>"}</tr>`;
        }
        return html + "</table>";
    }

    // Nút lớn có data-act để gắn sự kiện
    function button(act, cls, icon, text, extra = "") {
        return `<button type="button" class="btn-big ${cls}" data-act="${act}" ${extra}>${icon} ${esc(text)}</button>`;
    }

    // ================================================================== TRANG KHO HÀNG (UC105..UC116)

    // TRANG KHO HÀNG (kho-hang.html): UC105-UC116 và UC-K01..K09
    function initStock() {
        // Tham số trên địa chỉ trang (mở từ link khác)
        const params = new URLSearchParams(location.search);
        // Vùng vẽ bảng chính
        const box = $("#tableBox");
        // Form lọc của từng tab
        const filters = {
            packages: $("#packageFilter"),
            lots: $("#lotFilter"),
            movements: $("#movementFilter"),
            disposals: $("#disposalFilter"),
            supplierReturns: $("#supplierReturnFilter"),
            ledger: $("#ledgerFilter"),
        };
        // Trạng thái trang: tab đang mở, dòng đang mở chi tiết, quyền, nhãn mã lô / SKU
        const state = { tab: "packages", open: null, canManage: false, labels: {} };

        // Mở từ link khác: ?tab=lots&keyword=LOT01 | ?keyword=SKU | ?tab=disposals
        // Tab mở đầu tiên và các bộ lọc điền sẵn lấy từ địa chỉ
        const startTab = filters[params.get("tab")] ? params.get("tab") : "packages";
        if (params.get("keyword") && filters[startTab].keyword) filters[startTab].keyword.value = params.get("keyword");
        if (params.get("expiryStatus")) filters.lots.expiryStatus.value = params.get("expiryStatus");
        if (params.get("stockStatus")) filters.packages.stockStatus.value = params.get("stockStatus");

        // Đổi tab: tô nút tab, hiện đúng form lọc, ô thống kê chỉ hiện ở tab Tồn theo gói
        function setTab(tab) {
            state.tab = tab;
            state.open = null;
            const shown = tab === "ledger" ? "movements" : tab;   // 13/12 Sổ kho = movements | ledger
            $$("#mainTabs button").forEach((b) => b.classList.toggle("active", b.dataset.tab === shown));
            Object.entries(filters).forEach(([name, form]) => { form.hidden = name !== tab; });
            load();
        }
        // Gắn sự kiện cho nút tab và các form lọc
        $$("#mainTabs button").forEach((b) => { b.onclick = () => setTab(b.dataset.tab); });
        Object.values(filters).forEach((form) => bindFilter(form, () => { state.open = null; load(); }));

        // Chip "đang lọc theo gói / lô" cho tab Lô hàng và Lịch sử
        // Chip "Đang xem riêng gói / lô ..." kèm nút bỏ lọc
        function renderChip() {
            const chip = $("#chipBox");
            const form = filters[state.tab];
            const lotId = form.lotId?.value;
            const packageId = form.packageId?.value;
            const weightG = form.weightG?.value;   // [Tồn theo khối lượng]
            if (!lotId && !packageId) { chip.innerHTML = ""; return; }
            const label = lotId ? `lô ${state.labels["lot" + lotId] || "#" + lotId}`
                : `biến thể ${state.labels["pkg" + packageId] || "#" + packageId}${weightG ? " · " + num(weightG) + " g" : ""}`;
            chip.innerHTML = `<span class="filter-chip">Đang xem riêng ${esc(label)} <button type="button" title="Bỏ lọc">×</button></span>`;
            $("button", chip).onclick = () => {
                if (form.lotId) form.lotId.value = "";
                if (form.packageId) form.packageId.value = "";
                if (form.weightG) form.weightG.value = "";
                load();
            };
        }

        // Tải lại tab hiện tại
        function load() {
            renderChip();
            $("#expiredBox").innerHTML = "";
            box.innerHTML = '<div class="staff-empty">Đang tải...</div>';
            // Chọn hàm tải theo tab
            const run = { packages: loadPackages, lots: loadLots, movements: loadMovements, disposals: loadDisposals,
                supplierReturns: loadSupplierReturns, ledger: loadLedger }[state.tab];
            run().catch((err) => { box.innerHTML = `<div class="staff-empty">${esc(err.message)}</div>`; });
        }

        // UC105, UC106, UC107: tồn theo gói
        // ---------- UC105, UC106, UC107: tồn theo gói
        async function loadPackages() {
            // GET /api/kho?view=packages + từ khóa + trạng thái
            const data = await api("kho", { params: { view: "packages", ...formData(filters.packages) } });
            state.canManage = data.canManage;
            // [Quyền quầy] quầy chỉ xem tồn: ẩn các tab chỉ quản lý dùng
            $$('button[data-tab="disposals"], button[data-tab="supplierReturns"], button[data-tab="ledger"]')
                .forEach((b) => { b.hidden = !data.canManage; });
            $("#tabGroupOps").hidden = !data.canManage;   // [Nhóm tab] quầy không thấy cụm Nghiệp vụ
            // [Mốc cố định] bỏ nút đổi ngưỡng: cận hạn 7 ngày, xuất hủy 3 ngày set sẵn trong CSDL
            // Nút Tồn đầu kỳ chỉ hiện với chủ cửa hàng (UC-K08)
            $("#btnOpening").hidden = !data.canManage;
            // Giữ danh sách gói cho form khai báo tồn đầu kỳ
            state.packages = data.rows;
            // Vẽ các ô thống kê
            // [Tồn theo khối lượng] mỗi dòng = 1 biến thể + 1 khối lượng túi; thêm cột tổng khối lượng (kg)
            const kg = (g) => (Number(g || 0) / 1000).toLocaleString("vi-VN", { maximumFractionDigits: 2 }) + " kg";
            // [Giao diện mới] gộp "Nhóm sản phẩm" + "Sản phẩm" vào 1 cột (tên đậm, nhóm chữ nhỏ bên dưới)
            // 13/12 Bán được = như quầy (lô có giá, còn hạn bán, chưa quá độ tươi, trừ đang giữ); Chờ xử lý = chưa giá + chờ hủy
            const head = `<th></th><th>Mã biến thể</th><th>Biến thể</th><th class="num">Khối lượng</th>
                <th>Dạng</th><th class="num" title="Quầy bán được ngay">Bán được</th><th class="num" title="Lô chưa có giá hoặc chờ xuất hủy">Chờ xử lý</th>
                <th class="num" title="Bán được còn bằng hoặc ít hơn mức này thì báo Sắp hết">Mức báo</th><th class="num">Giá trị tồn</th><th>Trạng thái</th>`;
            // Mỗi gói 1 dòng; dòng đang mở thì thêm khung chi tiết (giá trị tồn, số đang giữ...)
            const rows = data.rows.map((p) => {
                state.labels["pkg" + p.packageId] = p.sku;
                state.labels["w" + p.rowId] = p.sku + " · " + num(p.weightG) + " g";
                const open = state.open === p.rowId;   // [Tồn theo khối lượng] khóa dòng = biến thể + khối lượng
                // [Giao diện gọn] gắn class theo trạng thái tồn để tô nhẹ dòng tồn thấp / hết hàng; mã biến thể không bẻ dòng
                return `<tr class="row-main st-${esc(p.stockStatus)} ${open ? "open" : ""}" data-id="${p.rowId}">
                    <td class="caret"><span>▶</span></td>
                    <td class="cell-code" title="${esc(p.sku)}">${esc(p.sku)}</td><td class="cell-name"><b>${esc(p.variantName)}</b><small>${esc(p.productName)}</small></td>
                    <td class="num">${num(p.weightG)} g</td><td><span class="grind-chip ${/nguyên/i.test(p.grindName || "") ? "whole" : ""}">${esc(p.grindName)}</span></td>
                    <td class="num"><b>${num(p.sellableQty)}</b><br><span class="acc-hint">${kg(p.totalWeightG)}</span></td>
                    <td class="num">${Number(p.pendingQty) > 0 ? `<b class="qty-minus">${num(p.pendingQty)}</b>` : '<span class="muted">0</span>'}</td>
                    <td class="num"><span class="min-pill">${num(p.minStockLevel)}${p.isAutoMin ? " tự động" : ""}</span></td><td class="num">${money(p.stockValue)}</td>
                    <td>${badge(p.stockStatus, STOCK_TEXT)}</td>
                  </tr>
                  ${open ? `<tr class="row-detail"><td colspan="10">${detailBox("Chi tiết " + esc(p.sku) + " · " + num(p.weightG) + " g", pairs([
                        ["Tổng còn trong kho", `<b>${num(p.totalQty)}</b> túi ở ${num(p.lotCount)} lô`],
                        ["Đang giữ cho đơn chờ", `${num(p.reservedQty)} túi`],
                        ["Chưa có giá", Number(p.unpricedQty) > 0 ? `<b class="qty-minus">${num(p.unpricedQty)}</b> túi, đặt giá ở trang Sản phẩm` : "0"],
                        ["Chờ xuất hủy", Number(p.disposeQty) > 0 ? `<b class="qty-minus">${num(p.disposeQty)}</b> túi, xem tab Xuất hủy` : "0"],
                        ["Mức báo sắp hết", num(p.minStockLevel) + (p.isAutoMin ? " túi, tự động theo khối lượng" : " túi, chủ cửa hàng đặt")],
                    ]), button("lots", "light", ICON.box, "Xem các lô")
                        + button("history", "light", ICON.history, "Sổ kho")
                        + `<a class="btn-big light" href="kiem-ke.html?create=${p.packageId}">${ICON.count} Kiểm kê biến thể này</a>`
                        + (data.canManage ? button("min", "primary", ICON.edit, "Đặt mức báo sắp hết") : ""))}</td></tr>` : ""}`;
            }).join("");
            // Vẽ bảng và cho phép bấm dòng để mở chi tiết
            box.innerHTML = table(head, rows, "Không có biến thể nào phù hợp.");
            bindRows(() => loadPackages());
            const pkg = data.rows.find((p) => p.rowId === state.open);
            // Nút trong chi tiết gói: xem lô, xem lịch sử, đặt ngưỡng
            $$("[data-act]", box).forEach((btn) => {
                btn.onclick = () => {
                    if (btn.dataset.act === "lots") {
                        filters.lots.packageId.value = pkg.packageId;
                        filters.lots.weightG.value = pkg.weightG;   // [Tồn theo khối lượng] chỉ lô đúng khối lượng
                        setTab("lots");
                    }
                    if (btn.dataset.act === "history") {
                        filters.movements.lotId.value = ""; filters.movements.packageId.value = pkg.packageId; setTab("movements");
                    }
                    if (btn.dataset.act === "min") editMinStock(pkg);
                };
            });
        }

        /** Bấm dòng để mở / đóng chi tiết. */
        // Bấm 1 dòng: mở chi tiết, bấm lại thì đóng
        function bindRows(rerender) {
            $$("tr.row-main", box).forEach((tr) => {
                tr.onclick = () => {
                    const id = Number(tr.dataset.id);
                    state.open = state.open === id ? null : id;
                    rerender().catch((err) => toast(err.message, "error"));
                };
            });
        }

        // ---------- UC115: đặt ngưỡng tồn thấp
        // UC115 Hộp thoại đặt ngưỡng tồn thấp
        function editMinStock(pkg) {
            const form = openModal({
                title: "Đặt mức báo sắp hết — " + pkg.sku + " · " + num(pkg.weightG) + " g",
                body: `<div class="callout">Khi số túi <b>bán được</b> còn bằng hoặc ít hơn mức này, hệ thống báo "Sắp hết" (tối đa 1 lần/ngày).
                         Bán được hiện tại: <b>${num(pkg.sellableQty)}</b> túi.</div>
                       <div class="acc-field"><label>Mức báo sắp hết (túi)</label>
                         <input name="minStockLevel" type="number" min="0" step="1" value="${pkg.minStockLevel}">
                         <span class="acc-hint">Mức tự động theo khối lượng túi: <b>${num(pkg.autoMin)}</b>
                           ${pkg.isAutoMin ? "(đang dùng)" : `<button type="button" class="link-btn" id="useAutoMin">Dùng mức tự động</button>`}</span></div>`,
                onSubmit: async (data) => {
                    // POST action=minStock rồi tải lại bảng và số thông báo
                    const result = await api("kho", { form: { action: "minStock", packageId: pkg.packageId, weightG: pkg.weightG, ...data } });
                    toast(result.message);
                    load();
                    window.refreshNotifyCount && window.refreshNotifyCount();
                },
            });
            // 13/12 về mức tự động = lưu đúng mức tự động (server xóa dòng tự đặt)
            const auto = form && form.querySelector ? form.querySelector("#useAutoMin") : null;
            if (auto) auto.onclick = () => {
                form.querySelector("[name=minStockLevel]").value = pkg.autoMin;
                form.requestSubmit ? form.requestSubmit() : form.submit();
            };
        }

        // ---------- UC116: ngưỡng cận hạn
        // UC116 Nút Ngưỡng cận hạn: đọc giá trị hiện tại rồi mở hộp thoại sửa
        // [Mốc cố định] đã bỏ hộp thoại đổi ngưỡng cận hạn / xuất hủy (cận hạn 7 ngày, xuất hủy 3 ngày)

        // UC108, UC109, UC110: lô hàng
        // ---------- UC108, UC109, UC110: lô hàng
        // Ảnh QR của lô: dùng ảnh Cloudinary nếu có, chưa có thì lấy ảnh tạo trực tiếp từ /api/lot-qr
        // Khung ảnh QR trong chi tiết lô
        function qrBlock(d) {
            const src = d.qrUrl || `${API}/lot-qr?lotId=${d.lotId}`;
            // QR chứa link trang thông tin lô (lo.html?code=...), không chỉ mã lô
            const link = new URL(`../../lo.html?code=${encodeURIComponent(d.lotCode)}`, location.href).href;
            return `<div class="lot-qr-box">
                <img src="${esc(src)}" alt="QR ${esc(d.lotCode)}">
                <div><b>Mã QR lô ${esc(d.lotCode)}</b><br><span class="acc-hint">Quét mở trang:
                <a href="${esc(link)}" target="_blank" rel="noopener">${esc(link)}</a></span></div>
              </div>`;
        }

        // Lô đang tick chọn (giữ qua các lần tải lại bảng) để "Tải ZIP QR" / "In tem"
        // Các lô đang tick chọn (để tải ZIP / in tem nhiều lô)
        state.picked = state.picked || new Set();

        // Đường dẫn ảnh QR: ảnh Cloudinary nếu có, không thì ảnh tạo trực tiếp
        function qrSrc(lot, bust) {
            if (lot.qrUrl) return lot.qrUrl;
            return `${API}/lot-qr?lotId=${lot.lotId}${bust ? "&t=" + Date.now() : ""}`;
        }

        // 12/12 Độ tươi theo ngày rang (xay sẵn: ngày xay). Lớp .fresh-tag ở shared.css
        function freshTag(l) {
            if (!l || !l.freshness) return "";
            return `<br><span class="fresh-tag fresh-${esc(l.freshness)}">${esc(l.freshnessLabel)}</span>`;
        }
        function freshText(d) {
            if (!d || !d.freshness) return "";
            const age = d.ageDays != null ? ` · ${num(d.ageDays)} ngày sau ${d.isWholeBean === false ? "rang / xay" : "rang"}` : "";
            const next = d.nextChangeDate ? ` · đổi trạng thái ngày ${day(d.nextChangeDate)}` : "";
            return `<span class="fresh-tag fresh-${esc(d.freshness)}">${esc(d.freshnessLabel)}</span>${age}${next}`;
        }

        // UC108, UC109 Tải danh sách lô theo bộ lọc
        async function loadLots() {
            const data = await api("kho", { params: { view: "lots", ...formData(filters.lots) } });
            state.canManage = data.canManage;
            // [Mốc cố định] bỏ nút đổi ngưỡng: cận hạn 7 ngày, xuất hủy 3 ngày set sẵn trong CSDL
            const nearDays = data.setting ? data.setting.nearExpiryDays : "";
            // Bỏ khỏi danh sách tick các lô không còn hiện
            const visibleIds = new Set(data.rows.map((l) => l.lotId));
            state.picked.forEach((id) => { if (!visibleIds.has(id)) state.picked.delete(id); });
            const head = `<th class="pick"><input type="checkbox" id="lotPickAll" title="Chọn tất cả"></th>
                <th></th><th>Mã lô</th><th>Mã biến thể</th><th>Ngày rang</th><th>Hạn sử dụng</th>
                <th class="num">Còn lại</th><th class="num">Tồn</th><th>Hạn (cận hạn: ${esc(nearDays)} ngày)</th><th>Thao tác</th>`;
            // UC110 Đang mở 1 lô thì tải thêm chi tiết lô đó
            let detail = null;
            if (state.open) {
                try { detail = await api("kho", { params: { view: "lot", id: state.open } }); } catch (err) { toast(err.message, "error"); }
            }
            // Mỗi lô 1 dòng; nút QR, Hủy hỏng (lô còn hạn), Hủy hết hạn (lô hết hạn)
            const rows = data.rows.map((l) => {
                state.labels["lot" + l.lotId] = l.lotCode;
                const open = state.open === l.lotId && detail;
                const expired = l.expiryStatus === "EXPIRED";
                const actions = `<button type="button" class="btn-mini" data-row-act="qr" data-lot="${l.lotId}" title="Xem mã QR">QR</button>`
                    + (state.canManage && !expired && l.quantityOnHand > 0
                        ? `<button type="button" class="btn-mini" data-row-act="tasting" data-lot="${l.lotId}" title="Xuất túi để pha mời khách thử hoặc tặng mẫu">Pha thử</button>`
                          + `<button type="button" class="btn-mini warn" data-row-act="damage" data-lot="${l.lotId}" title="Hủy một phần lô bị hỏng">Hủy hỏng</button>` : "")
                    + (state.canManage && expired && l.quantityOnHand > 0
                        ? `<button type="button" class="btn-mini danger" data-row-act="expired" data-lot="${l.lotId}" title="Hủy toàn bộ tồn của lô hết hạn">Hủy hết hạn</button>` : "");
                return `<tr class="row-main ${open ? "open" : ""}" data-id="${l.lotId}">
                    <td class="pick"><input type="checkbox" class="lot-pick" value="${l.lotId}" ${state.picked.has(l.lotId) ? "checked" : ""}></td>
                    <td class="caret"><span>▶</span></td>
                    <td class="cell-code">${esc(l.lotCode)}</td><td class="cell-code">${esc(l.sku)}${l.weightG ? ` <span class="acc-hint">· ${num(l.weightG)} g</span>` : ""}</td><td>${day(l.roastDate)}${freshTag(l)}</td><td>${day(l.expiryDate)}</td>
                    <td class="num">${daysLeft(l.daysLeft)}</td><td class="num"><b>${num(l.quantityOnHand)}</b>${Number(l.reservedQty) > 0 ? `<br><span class="acc-hint">giữ ${num(l.reservedQty)}</span>` : ""}</td>
                    <td>${badge(l.expiryStatus, EXPIRY_TEXT)}</td>
                    <td class="row-actions">${actions}</td>
                  </tr>
                  ${open ? `<tr class="row-detail"><td colspan="10">${detailBox("Chi tiết lô", pairs([
                        ["Mã lô", esc(detail.lotCode)], ["Tình trạng hạn", badge(l.expiryStatus, EXPIRY_TEXT)],
                        ["Mã biến thể", esc(detail.sku)], ["Sản phẩm", `${esc(detail.productName)} · ${esc(detail.variantName)} · ${num(detail.weightG)} g`],
                        ["Ngày rang", day(detail.roastDate)], ["Hạn sử dụng", `${day(detail.expiryDate)} (${daysLeft(detail.daysLeft)})`],
                        ["Dạng", detail.isWholeBean === false ? "Xay sẵn" : "Nguyên hạt"],
                        ["Ngày xay", detail.isWholeBean === false ? (detail.grindDate ? day(detail.grindDate) : "Theo ngày rang") : "Không áp dụng"],
                        ["Độ tươi", freshText(detail)],
                        ["Số lượng nhập", num(detail.importedQty)], ["Tồn hiện tại", `<b>${num(detail.quantityOnHand)}</b>`],
                        ["Giá nhập / túi", money(detail.unitCost)], ["Giá trị tồn", money(detail.unitCost * detail.quantityOnHand)],
                        ["Hóa đơn nhập", `${esc(detail.invoiceNo)} · ${day(detail.invoiceDate)}`], ["Nhà cung cấp", esc(detail.supplierName || "")],
                    ]) + qrBlock(detail), button("history", "light", ICON.history, "Lịch sử biến động")
                        + button("adjust", "primary", ICON.edit, "Điều chỉnh tồn")
                        + button("qr-download", "light", ICON.box, "Tải ảnh QR")
                        + button("qr-print", "light", ICON.box, "In tem QR")
                        + (state.canManage && !detail.qrUrl ? button("qr-create", "light", ICON.check, "Lưu QR lên Cloudinary") : ""))}</td></tr>` : ""}`;
            }).join("");

            // Thanh công cụ: tải ZIP QR, in tem, tạo lại tất cả QR
            const toolbar = `<div class="lot-toolbar">
                  <span class="lot-picked" id="lotPicked"></span>
                  <button type="button" class="btn-big light" id="btnLotZip" disabled>${ICON.box} Tải ZIP QR</button>
                  <button type="button" class="btn-big light" id="btnLotPrint" disabled>${ICON.box} In tem</button>
                  ${state.canManage ? `<button type="button" class="btn-big light" id="btnLotQrAll" title="Tạo lại QR mọi lô, ghi đè trên Cloudinary">${ICON.history} Tạo lại tất cả QR</button>` : ""}
                </div>`;
            box.innerHTML = toolbar + table(head, rows, "Không có lô nào còn tồn phù hợp.");
            bindRows(() => loadLots());

            // --- checkbox chọn nhiều lô
            // Checkbox chọn nhiều lô
            const picks = $$("input.lot-pick", box);
            // Cập nhật số lô đã chọn và bật / tắt nút
            const refreshPicked = () => {
                const n = state.picked.size;
                $("#lotPicked").textContent = n ? `Đã chọn ${n} lô` : "Tick ô đầu dòng để chọn nhiều lô";
                $("#btnLotZip").disabled = n === 0;
                $("#btnLotPrint").disabled = n === 0;
                const all = $("#lotPickAll");
                if (all) all.checked = picks.length > 0 && picks.every((p) => p.checked);
            };
            picks.forEach((p) => {
                p.onclick = (e) => e.stopPropagation();
                p.closest("td").onclick = (e) => e.stopPropagation();
                p.onchange = () => {
                    const id = Number(p.value);
                    if (p.checked) state.picked.add(id); else state.picked.delete(id);
                    refreshPicked();
                };
            });
            // Ô chọn tất cả
            const pickAll = $("#lotPickAll");
            if (pickAll) {
                pickAll.onchange = () => {
                    picks.forEach((p) => {
                        p.checked = pickAll.checked;
                        if (p.checked) state.picked.add(Number(p.value)); else state.picked.delete(Number(p.value));
                    });
                    refreshPicked();
                };
            }
            refreshPicked();
            // Tải ZIP ảnh QR các lô đã chọn
            $("#btnLotZip").onclick = () => {
                const ids = Array.from(state.picked).join(",");
                toast(`Đang tạo file ZIP cho ${state.picked.size} lô...`);
                location.href = `${API}/lot-qr?download=zip&lotIds=${ids}`;
            };
            // Mở trang in tem các lô đã chọn
            $("#btnLotPrint").onclick = () => {
                const ids = Array.from(state.picked).join(",");
                const w = window.open(`${API}/lot-qr?print=1&lotIds=${ids}`, "_blank");
                if (!w) toast("Trình duyệt chặn cửa sổ mới, hãy cho phép popup để in tem", "error");
            };
            // Tạo lại QR cho mọi lô (chủ cửa hàng)
            const qrAll = $("#btnLotQrAll");
            if (qrAll) {
                qrAll.onclick = () => openModal({
                    title: "Tạo lại QR cho tất cả lô",
                    submitText: "Tạo lại tất cả",
                    body: `<div class="callout">Tạo lại ảnh QR (nội dung mới: link trang thông tin lô) cho <b>mọi lô</b>
                             và ghi đè ảnh cũ trên Cloudinary. Tem đã in vẫn quét được ở quầy. Có thể mất vài phút.</div>`,
                    onSubmit: async () => {
                        const r = await api("lot-qr", { form: { action: "regenerateAll" } });
                        toast(r.message);
                        loadLots();
                    },
                });
            }

            // --- nút trên từng dòng
            // Nút trên từng dòng: QR / Hủy hỏng / Hủy hết hạn
            $$("[data-row-act]", box).forEach((btn) => {
                btn.onclick = (e) => {
                    e.stopPropagation();
                    const lot = data.rows.find((l) => l.lotId === Number(btn.dataset.lot));
                    if (!lot) return;
                    if (btn.dataset.rowAct === "qr") showLotQr(lot);
                    if (btn.dataset.rowAct === "damage") disposeDamaged(lot);
                    if (btn.dataset.rowAct === "tasting") disposeDamaged(lot, true);
                    if (btn.dataset.rowAct === "expired") disposeExpiredLot(lot);
                };
            });

            // --- mở từ trang lo.html (?action=damage|qr): tự mở form của đúng lô
            // Mở từ trang lo.html kèm ?action=damage|qr: tự mở đúng form của lô đó
            if (state.pendingAction) {
                const act = state.pendingAction;
                state.pendingAction = null;
                const wanted = (params.get("keyword") || "").trim().toUpperCase();
                const lot = data.rows.find((l) => String(l.lotCode).toUpperCase() === wanted)
                    || (data.rows.length === 1 ? data.rows[0] : null);
                if (!lot) toast("Không tìm thấy lô còn tồn để thao tác", "error");
                else if (act === "damage") {
                    if (lot.expiryStatus === "EXPIRED") disposeExpiredLot(lot);
                    else if (state.canManage) disposeDamaged(lot);
                    else toast("Chỉ chủ cửa hàng (quyền quản lý kho) mới hủy hàng được", "error");
                } else if (act === "qr") showLotQr(lot);
            }

            // --- nút trong chi tiết lô
            // Nút trong chi tiết lô: lịch sử, điều chỉnh tồn, tải / in / tạo QR
            $$("[data-act]", box).forEach((btn) => {
                btn.onclick = () => {
                    if (btn.dataset.act === "history") {
                        filters.movements.packageId.value = ""; filters.movements.lotId.value = detail.lotId; setTab("movements");
                    }
                    if (btn.dataset.act === "adjust") adjustLot(detail);
                    if (btn.dataset.act === "qr-download") {
                        location.href = `${API}/lot-qr?lotId=${detail.lotId}&download=1`;
                    }
                    if (btn.dataset.act === "qr-print") {
                        const w = window.open(`${API}/lot-qr?print=1&lotIds=${detail.lotId}`, "_blank");
                        if (!w) toast("Trình duyệt chặn cửa sổ mới, hãy cho phép popup để in tem", "error");
                    }
                    if (btn.dataset.act === "qr-create") {
                        // chỉ tạo QR cho đúng lô đang mở (trước đây tạo cho mọi lô thiếu QR)
                        api("lot-qr", { form: { action: "regenerate", lotId: detail.lotId } })
                            .then((r) => { toast(r.message); loadLots(); })
                            .catch((err) => toast(err.message, "error"));
                    }
                };
            });
        }

        // ---------- Popup xem QR của lô: ảnh Cloudinary (nếu có) + Tải PNG + Tạo lại
        // Hộp thoại xem QR của 1 lô: ảnh, in tem, tạo lại
        function showLotQr(lot) {
            const form = openModal({
                title: "Mã QR lô " + lot.lotCode,
                body: `<div class="qr-popup">
                        <div class="qr-img-wrap"><div class="qr-loading">Đang tải ảnh QR...</div>
                          <img id="qrPopupImg" alt="QR ${esc(lot.lotCode)}" hidden></div>
                        <div class="acc-hint">Quét bằng điện thoại sẽ mở trang thông tin lô. ${esc(lot.sku)} · HSD ${day(lot.expiryDate)}</div>
                        <div class="qr-popup-buttons">
                          <a class="btn-big light" href="${API}/lot-qr?lotId=${lot.lotId}&download=1">${ICON.box} Tải PNG</a>
                          <button type="button" class="btn-big light" id="qrPopupPrint">${ICON.box} In tem</button>
                          ${state.canManage ? `<button type="button" class="btn-big primary" id="qrPopupRegen">${ICON.history} Tạo lại</button>` : ""}
                        </div>
                      </div>`,
            });
            const img = $("#qrPopupImg", form);
            const loading = $(".qr-loading", form);
            // Hiện ảnh; ảnh Cloudinary lỗi thì chuyển sang ảnh tạo trực tiếp
            const show = (src) => {
                img.hidden = true;
                loading.hidden = false;
                loading.textContent = "Đang tải ảnh QR...";
                img.onload = () => { loading.hidden = true; img.hidden = false; };
                img.onerror = () => {
                    if (src !== `${API}/lot-qr?lotId=${lot.lotId}`) { show(`${API}/lot-qr?lotId=${lot.lotId}`); return; }  // Cloudinary lỗi -> ảnh trực tiếp
                    loading.textContent = "Không tải được ảnh QR";
                };
                img.src = src;
            };
            // Hiện ảnh QR ban đầu
            show(qrSrc(lot));
            // In tem QR của lô này
            $("#qrPopupPrint", form).onclick = () => {
                const w = window.open(`${API}/lot-qr?print=1&lotIds=${lot.lotId}`, "_blank");
                if (!w) toast("Trình duyệt chặn cửa sổ mới, hãy cho phép popup để in tem", "error");
            };
            // Nút Tạo lại (chỉ chủ cửa hàng có)
            const regen = $("#qrPopupRegen", form);
            if (regen) {
                regen.onclick = async () => {
                    regen.disabled = true;
                    regen.textContent = "Đang tạo lại...";
                    try {
                        // Gọi API tạo lại QR, thêm ?t= để trình duyệt không dùng ảnh cũ
                        const r = await api("lot-qr", { form: { action: "regenerate", lotId: lot.lotId } });
                        lot.qrUrl = r.qrUrl;
                        show(r.qrUrl + (r.qrUrl.includes("?") ? "&" : "?") + "t=" + Date.now());
                        toast(r.message);
                    } catch (err) {
                        toast(err.message, "error");
                    } finally {
                        regen.disabled = false;
                        regen.innerHTML = `${ICON.history} Tạo lại`;
                    }
                };
            }
        }

        // ---------- Hủy hỏng một phần lô còn hạn
        // Hủy hàng hỏng: hủy 1 phần lô còn hạn
        // 12/12 tasting = true: xuất pha thử / mẫu thử (dùng chung phiếu xuất, lý do TASTING / SAMPLE, không tính lỗ)
        async function disposeDamaged(lot, tasting) {
            let reasons;
            try {
                // Lấy các lý do dùng được cho hủy hỏng (DAMAGED, DEFECTIVE) hoặc pha thử (TASTING, SAMPLE)
                reasons = (await api("kho", { params: { view: "disposalReasons" } }))
                    .filter((r) => (tasting ? r.forTasting : r.forDamage));
            } catch (err) { toast(err.message, "error"); return; }
            // Chưa có lý do trong CSDL -> nhắc chạy migration
            if (!reasons.length) {
                toast(tasting ? "Chưa có lý do TASTING / SAMPLE, hãy chạy file migration SQL"
                    : "Chưa có lý do DAMAGED / DEFECTIVE, hãy chạy file migration SQL", "error");
                return;
            }
            // Hộp thoại nhập số lượng, lý do, ghi chú
            openModal({
                title: (tasting ? "Xuất pha thử / mẫu thử — lô " : "Hủy hàng hỏng — lô ") + lot.lotCode,
                submitText: tasting ? "Xác nhận xuất" : "Xác nhận hủy",
                danger: !tasting,
                body: (tasting
                    ? `<div class="callout">Ghi nhận các túi mở ra để <b>pha mời khách thử</b> hoặc <b>tặng mẫu</b>. Tồn của lô bị trừ ngay,
                         giá vốn tính vào chi phí pha thử, không tính là hàng lỗ.</div>`
                    : `<div class="callout">Tạo phiếu xuất hủy và <b>trừ ngay</b> khỏi tồn của lô. Sổ kho chỉ được ghi thêm,
                         không xóa được, nên hãy kiểm tra kỹ số lượng.</div>`) + `
                       <div class="acc-field"><label>Tồn hiện tại của lô</label>
                         <input value="${num(lot.quantityOnHand)} túi · ${esc(lot.sku)} · HSD ${day(lot.expiryDate)}" readonly></div>
                       <div class="acc-field"><label>Số lượng hủy (túi) <span class="req">*</span></label>
                         <input name="quantity" type="number" min="1" max="${lot.quantityOnHand}" step="1" value="${tasting ? 1 : ""}" required>
                         <span class="acc-hint" id="damageHint">Từ 1 đến ${num(lot.quantityOnHand)} túi</span></div>
                       <div class="acc-field"><label>Lý do <span class="req">*</span></label>
                         <select name="reasonCode">${reasons.map((r) => `<option value="${esc(r.reasonCode)}">${esc(r.reasonName)}</option>`).join("")}</select></div>
                       <div class="acc-field"><label>Ghi chú ${tasting ? "" : `<span class="req">*</span>`}</label>
                         <textarea name="note" maxlength="500" placeholder="${tasting ? "VD: mở 1 túi pha mời khách thử dòng mới" : "VD: 3 túi rách bao bì khi xếp kệ"}"></textarea></div>`,
                // Khi gõ số lượng: báo tồn còn lại sau hủy và giá trị lỗ
                onOpen: (form) => {
                    const qty = $("input[name=quantity]", form);
                    qty.addEventListener("input", () => {
                        const n = Number(qty.value);
                        const hint = $("#damageHint", form);
                        if (!qty.value) { hint.textContent = `Từ 1 đến ${num(lot.quantityOnHand)} túi`; return; }
                        if (n > lot.quantityOnHand) hint.innerHTML = `<span class="qty-minus">Vượt tồn hiện tại (${num(lot.quantityOnHand)} túi)</span>`;
                        else if (n >= 1) hint.textContent = `Sau khi hủy còn ${num(lot.quantityOnHand - n)} túi`
                            + (lot.unitCost != null ? ` · ${tasting ? "giá vốn" : "giá trị lỗ"} ${money(n * lot.unitCost)}` : "");
                    });
                },
                // Kiểm tra ở trình duyệt trước khi gửi: số nguyên >= 1, không vượt tồn, có ghi chú
                onSubmit: async (data) => {
                    const n = Number(data.quantity);
                    if (!data.quantity || !Number.isInteger(n) || n < 1) throw new Error("Số lượng hủy phải là số nguyên từ 1 trở lên");
                    if (n > lot.quantityOnHand) throw new Error(`Số lượng hủy vượt tồn hiện tại (${num(lot.quantityOnHand)} túi)`);
                    if (!data.note && !tasting) throw new Error("Nhập ghi chú lý do hủy");
                    // POST action=disposeDamaged rồi tải lại bảng
                    const result = await api("kho", { form: { action: "disposeDamaged", lotId: lot.lotId, ...data } });
                    toast(result.message);
                    load();
                    window.refreshNotifyCount && window.refreshNotifyCount();
                },
            });
        }

        // ---------- Hủy toàn bộ tồn 1 lô hết hạn (dùng chung action dispose / disposeExpired)
        // UC112 Xuất hủy toàn bộ tồn của 1 lô hết hạn
        function disposeExpiredLot(lot) {
            // Giá trị lỗ = tồn x giá nhập
            const loss = lot.unitCost != null ? lot.unitCost * lot.quantityOnHand : null;
            openModal({
                title: "Xuất hủy lô hết hạn " + lot.lotCode,
                submitText: "Xuất hủy",
                danger: true,
                body: `<div class="callout">Lô đã hết hạn ngày <b>${day(lot.expiryDate)}</b>. Hủy <b>toàn bộ ${num(lot.quantityOnHand)}</b> túi
                         còn lại (lý do: Hết hạn sử dụng)${loss != null ? `, giá trị lỗ <b>${money(loss)}</b>` : ""}.</div>
                       <div class="acc-field"><label>Ghi chú</label><textarea name="note" maxlength="500"></textarea></div>`,
                onSubmit: async (data) => {
                    // POST action=dispose với 1 lô
                    const result = await api("kho", { form: { action: "dispose", lotIds: String(lot.lotId), ...data } });
                    toast(result.message);
                    state.picked.delete(lot.lotId);
                    load();
                    window.refreshNotifyCount && window.refreshNotifyCount();
                },
            });
        }

        // Mở thẳng form từ trang lo.html: kho-hang.html?tab=lots&keyword=LOT01&action=damage
        // Ghi nhớ thao tác cần mở sẵn khi trang được mở từ lo.html
        state.pendingAction = params.get("action");

        // ---------- UC124: điều chỉnh tồn theo lô (tạo phiếu chờ duyệt)
        // UC124 Hộp thoại điều chỉnh tồn 1 lô (tạo phiếu chờ duyệt)
        function adjustLot(lot) {
            openModal({
                title: "Điều chỉnh tồn lô " + lot.lotCode,
                submitText: "Gửi yêu cầu điều chỉnh",
                body: `<div class="callout">Hệ thống tạo phiếu <b>Điều chỉnh lô</b> ở trạng thái <b>Chờ duyệt</b>.
                         Tồn chỉ thay đổi sau khi chủ cửa hàng xác nhận ở trang Kiểm kê.</div>
                       <div class="acc-field"><label>Tồn hệ thống hiện tại</label><input value="${num(lot.quantityOnHand)}" readonly></div>
                       <div class="acc-field"><label>Số lượng đúng thực tế <span class="req">*</span></label>
                         <input name="newQty" type="number" min="0" step="1" value="${lot.quantityOnHand}">
                         <span class="acc-hint">Lớn hơn tồn hệ thống (thừa hàng) thì chỉ chủ cửa hàng được tạo, kèm lý do.</span></div>
                       <div class="acc-field"><label>Lý do <span class="req">*</span></label>
                         <textarea name="reason" maxlength="500" placeholder="VD: rách bao bì 2 túi, đếm thiếu..."></textarea></div>`,
                onSubmit: async (data) => {
                    // POST /api/kiem-ke action=adjust
                    const result = await api("kiem-ke", { form: { action: "adjust", lotId: lot.lotId, ...data } });
                    toast(result.message);
                },
            });
        }

        // 13/12 Sổ kho: 2 chế độ "Từng phát sinh" (movements) | "Tổng theo kỳ" (ledger, chỉ chủ cửa hàng)
        function bookSwitch(current) {
            if (!state.canManage) return "";
            return `<div class="book-switch seg">
                <button type="button" class="${current === "movements" ? "active" : ""}" data-book="movements">Từng phát sinh</button>
                <button type="button" class="${current === "ledger" ? "active" : ""}" data-book="ledger">Tổng theo kỳ</button>
              </div>`;
        }
        box.addEventListener("click", (e) => {
            const btn = e.target.closest("[data-book]");
            if (btn && btn.dataset.book !== state.tab) setTab(btn.dataset.book);
        });

        // ---------- UC111: lịch sử biến động
        // UC111 Lịch sử biến động tồn
        async function loadMovements() {
            // GET view=movements theo khoảng ngày / lô / gói
            const rowsData = await api("kho", { params: { view: "movements", ...formData(filters.movements) } });
            const head = `<th>Thời gian</th><th>Lô</th><th>Mã biến thể</th><th>Loại</th><th class="num">Thay đổi</th>
                <th class="num">Tồn lô sau</th><th>Chứng từ</th><th>Người thực hiện</th>`;
            // Mỗi biến động 1 dòng
            const rows = rowsData.map((m) => {
                // Chứng từ: hóa đơn bán, phiếu trả NCC, hóa đơn nhập / tồn đầu kỳ, phiếu hủy, phiếu kiểm
                const doc = m.invoiceNo ? `Hóa đơn ${esc(m.invoiceNo)}`
                    : m.supplierReturnId ? `Phiếu trả NCC ${esc(m.supplierReturnNo)}`
                    : m.movementType === "IMPORT" ? (m.purchaseInputMethod === "OPENING"
                        ? `Tồn đầu kỳ ${esc(m.purchaseInvoiceNo)}` : `Hóa đơn nhập ${esc(m.purchaseInvoiceNo)}`)
                    : m.disposalId ? `Phiếu xuất hủy #${m.disposalId}`
                    : m.stockCountId ? `<a href="kiem-ke.html?id=${m.stockCountId}">Phiếu kiểm #${m.stockCountId}</a>` : "";
                return `<tr><td>${dateTime(m.occurredAt)}</td><td>${esc(m.lotCode)}</td><td>${esc(m.sku)}</td>
                    <td>${badge(m.movementType, MOVE_TEXT)}</td><td class="num">${signed(m.quantityChange)}</td>
                    <td class="num">${num(m.balanceAfter)}</td><td>${doc}</td><td>${esc(m.performedByName || "")}</td></tr>`;
            }).join("");
            // Chỉ hiện tối đa 500 dòng mới nhất
            box.innerHTML = bookSwitch("movements") + table(head, rows, "Chưa có biến động tồn nào phù hợp.")
                + (rowsData.length >= 500 ? '<div class="staff-empty">Chỉ hiện 500 dòng mới nhất — hãy lọc theo ngày, biến thể hoặc lô.</div>' : "");
        }

        // ---------- UC112, UC114: lô hết hạn chờ xuất + danh sách phiếu xuất hủy
        // UC112, UC114 Tab Xuất hủy: lô hết hạn chờ hủy + danh sách phiếu xuất hủy
        async function loadDisposals() {
            // Tải song song 2 danh sách
            const [expired, list] = await Promise.all([
                api("kho", { params: { view: "expired" } }),
                api("kho", { params: { view: "disposals", ...formData(filters.disposals) } }),
            ]);
            // Chưa biết quyền thì hỏi qua view=settings
            if (!state.canManage) {
                try { state.canManage = (await api("kho", { params: { view: "settings" } })).canManage; } catch (e) { /* giữ nguyên */ }
            }
            // Vẽ khung lô hết hạn chờ xuất hủy
            renderExpired(expired);

            // Đang mở 1 phiếu thì tải các lô của phiếu
            let lines = null;
            if (state.open) {
                try { lines = await api("kho", { params: { view: "disposal", id: state.open } }); } catch (err) { toast(err.message, "error"); }
            }
            // Tổng giá trị lỗ và tổng số gói của các phiếu đang hiện
            const totalLoss = list.reduce((sum, d) => sum + Number(d.lossAmount || 0), 0);
            const totalQty = list.reduce((sum, d) => sum + Number(d.quantity || 0), 0);
            const head = `<th></th><th>Mã phiếu</th><th>Ngày xuất</th><th>Lý do</th><th class="num">Số lô</th>
                <th class="num">Số túi</th><th class="num">Giá trị lỗ</th><th>Người lập</th><th>Ghi chú</th>`;
            // Mỗi phiếu 1 dòng, mở ra thấy các lô
            const rows = list.map((d) => {
                const open = state.open === d.disposalId && lines;
                return `<tr class="row-main ${open ? "open" : ""}" data-id="${d.disposalId}">
                    <td class="caret"><span>▶</span></td><td>#${d.disposalId}</td><td>${dateTime(d.disposedAt)}</td>
                    <td>${esc(d.reasonName)}</td><td class="num">${num(d.lineCount)}</td><td class="num">${num(d.quantity)}</td>
                    <td class="num">${money(d.lossAmount)}</td><td>${esc(d.createdByName || "")}</td><td>${esc(d.note || "")}</td>
                  </tr>
                  ${open ? `<tr class="row-detail"><td colspan="9">${detailBox("Các lô trong phiếu", table(
                        "<th>Mã lô</th><th>Mã biến thể</th><th>Hạn sử dụng</th><th class='num'>Số lượng</th><th class='num'>Giá nhập</th><th class='num'>Giá trị lỗ</th>",
                        lines.map((l) => `<tr><td>${esc(l.lotCode)}</td><td>${esc(l.sku)}</td><td>${day(l.expiryDate)}</td>
                            <td class="num">${num(l.quantity)}</td><td class="num">${money(l.unitCost)}</td><td class="num">${money(l.lossAmount)}</td></tr>`).join(""),
                        "Phiếu không có dòng nào."))}</td></tr>` : ""}`;
            }).join("");
            // Dòng tiêu đề ghi lý do đang lọc và các tổng
            const reasonSel = filters.disposals.reasonCode;
            const reasonText = reasonSel && reasonSel.value ? " · lý do: " + reasonSel.options[reasonSel.selectedIndex].text : "";
            box.innerHTML = `<div class="section-label" style="margin:12px 16px 0">Danh sách phiếu xuất hủy${esc(reasonText)}
                  — ${num(list.length)} phiếu · ${num(totalQty)} túi · tổng giá trị lỗ <b class="qty-minus">${money(totalLoss)}</b></div>`
                + table(head, rows, "Chưa có phiếu xuất hủy nào.");
            bindRows(() => loadDisposals());
        }

        // ---------- Trả hàng cho nhà cung cấp
        // UC-K03 Tab Trả NCC: danh sách phiếu trả nhà cung cấp
        async function loadSupplierReturns() {
            const data = await api("kho", { params: { view: "supplierReturns", ...formData(filters.supplierReturns) } });
            state.canManage = data.canManage;
            let lines = null;
            // UC-K04 Đang mở 1 phiếu thì tải các dòng của phiếu
            if (state.open) {
                try { lines = await api("kho", { params: { view: "supplierReturn", id: state.open } }); } catch (err) { toast(err.message, "error"); }
            }
            // Tổng tiền NCC còn phải hoàn (phiếu WAITING)
            const waiting = data.rows.filter((r) => r.settlement === "WAITING")
                .reduce((sum, r) => sum + Number(r.returnAmount || 0), 0);
            const head = `<th></th><th>Mã phiếu</th><th>Ngày trả</th><th>Nhà cung cấp</th><th class="num">Số túi</th>
                <th class="num">Giá trị NCC phải hoàn</th><th>Thanh toán</th><th>Người lập</th><th>Lý do</th>`;
            // Mỗi phiếu 1 dòng; mở ra thấy các lô và nút ghi nhận thanh toán
            const rows = data.rows.map((r) => {
                const open = state.open === r.supplierReturnId && lines;
                return `<tr class="row-main ${open ? "open" : ""}" data-id="${r.supplierReturnId}">
                    <td class="caret"><span>▶</span></td><td>${esc(r.returnNo)}</td><td>${dateTime(r.createdAt)}</td>
                    <td>${esc(r.supplierName)}</td><td class="num">${num(r.quantity)}</td><td class="num">${money(r.returnAmount)}</td>
                    <td>${badge(r.settlement, SETTLE_TEXT)}</td><td>${esc(r.createdByName || "")}</td><td>${esc(r.reason || "")}</td>
                  </tr>
                  ${open ? `<tr class="row-detail"><td colspan="9">${detailBox("Các lô trả trong phiếu", table(
                        "<th>Mã lô</th><th>Mã biến thể</th><th>Hạn sử dụng</th><th>Nguồn</th><th class='num'>Số lượng</th><th class='num'>Giá nhập</th><th class='num'>Thành tiền</th>",
                        lines.map((l) => `<tr><td>${esc(l.lotCode)}</td><td>${esc(l.sku)}</td><td>${day(l.expiryDate)}</td>
                            <td>${l.fromCustomerReturn ? `Hàng lỗi khách trả (${esc(l.customerReturnNo || "")})` : "Trong kho"}</td>
                            <td class="num">${num(l.quantity)}</td><td class="num">${money(l.unitCost)}</td><td class="num">${money(l.amount)}</td></tr>`).join(""),
                        "Phiếu không có dòng nào."),
                    data.canManage && r.settlement === "WAITING"
                        ? button("refunded", "primary", ICON.check, "NCC đã hoàn tiền") + button("offset", "light", ICON.check, "Đã cấn trừ vào lần mua sau")
                        : (r.settledAt ? `<span class="acc-hint">Ghi nhận lúc ${dateTime(r.settledAt)}</span>` : ""))}</td></tr>` : ""}`;
            }).join("");
            // Thanh trên bảng: tổng còn phải hoàn + nút Lập phiếu trả NCC
            box.innerHTML = `<div class="lot-toolbar">
                  <span class="section-label">${num(data.rows.length)} phiếu · NCC còn phải hoàn <b>${money(waiting)}</b></span>
                  ${data.canManage ? `<button type="button" class="btn-big primary" id="btnNewReturn">${ICON.send} Lập phiếu trả NCC</button>` : ""}
                </div>` + table(head, rows, "Chưa có phiếu trả hàng nhà cung cấp nào.");
            bindRows(() => loadSupplierReturns());
            // Nút Lập phiếu (UC-K01)
            if ($("#btnNewReturn")) $("#btnNewReturn").onclick = () => createSupplierReturn();
            // UC-K05 Nút NCC đã hoàn tiền / Đã cấn trừ
            $$("[data-act]", box).forEach((btn) => {
                btn.onclick = async () => {
                    const settlement = btn.dataset.act === "refunded" ? "REFUNDED" : "OFFSET";
                    btn.disabled = true;
                    try {
                        // POST action=settleReturn
                        const result = await api("kho", { form: { action: "settleReturn", id: state.open, settlement } });
                        toast(result.message);
                        loadSupplierReturns();
                    } catch (err) { toast(err.message, "error"); btn.disabled = false; }
                };
            });
        }

        // UC-K01, K02 Hộp thoại lập phiếu trả NCC
        async function createSupplierReturn() {
            let suppliers;
            // Lấy danh sách NCC đã từng nhập hàng
            try { suppliers = await api("kho", { params: { view: "returnSuppliers" } }); } catch (err) { toast(err.message, "error"); return; }
            if (!suppliers.length) { toast("Chưa có nhà cung cấp nào đã nhập hàng", "error"); return; }
            openModal({
                title: "Lập phiếu trả hàng cho nhà cung cấp",
                submitText: "Lập phiếu và trừ kho",
                danger: true,
                wide: true,
                body: `<div class="callout">Hàng trả bị <b>trừ khỏi kho ngay</b> và ghi sổ "Trả NCC" (không tính vào lỗ như xuất hủy).
                         Hàng lỗi khách trả đang giữ riêng đã bị trừ tồn từ trước nên chỉ chuyển trạng thái sang "Đã trả NCC".</div>
                       <div class="acc-field"><label>Nhà cung cấp <span class="req">*</span></label>
                         <select name="supplierId"><option value="">— Chọn nhà cung cấp —</option>
                           ${suppliers.map((s) => `<option value="${s.supplierId}">${esc(s.supplierName)}</option>`).join("")}</select></div>
                       <div id="returnItems"><div class="acc-hint">Chọn nhà cung cấp để hiện các lô nhập từ NCC đó.</div></div>
                       <div class="acc-field"><label>Lý do trả <span class="req">*</span></label>
                         <textarea name="reason" maxlength="500" placeholder="VD: 3 túi rách van khi mở thùng, NCC giao nhầm loại"></textarea></div>
                       <div class="acc-hint" id="returnSum"></div>`,
                onOpen: (form) => {
                    const holder = $("#returnItems", form);
                    // Tính tổng gói và tiền NCC phải hoàn mỗi khi đổi số lượng / tick hàng lỗi
                    const updateSum = () => {
                        let qty = 0, amount = 0;
                        $$("input.ret-qty", form).forEach((i) => { const n = Number(i.value) || 0; qty += n; amount += n * Number(i.dataset.cost); });
                        $$("input.ret-defect:checked", form).forEach((i) => { qty += Number(i.dataset.qty); amount += Number(i.dataset.qty) * Number(i.dataset.cost); });
                        $("#returnSum", form).innerHTML = qty ? `Tổng trả <b>${num(qty)}</b> túi · NCC phải hoàn <b>${money(amount)}</b>` : "";
                    };
                    // Chọn NCC -> tải các lô còn tồn và hàng lỗi khách trả của NCC đó
                    form.supplierId.onchange = async () => {
                        if (!form.supplierId.value) { holder.innerHTML = ""; updateSum(); return; }
                        holder.innerHTML = '<div class="acc-hint">Đang tải...</div>';
                        try {
                            const d = await api("kho", { params: { view: "returnable", supplierId: form.supplierId.value } });
                            const lotRows = d.lots.map((l) => {
                                // Trả tối đa = tồn - số đơn chờ đang giữ
                                const max = Math.max(l.quantityOnHand - l.reservedQty, 0);
                                return `<tr><td>${esc(l.lotCode)}</td><td>${esc(l.sku)}</td><td>${day(l.expiryDate)}</td>
                                    <td>${esc(l.invoiceNo)}</td><td class="num">${num(l.quantityOnHand)}${l.reservedQty > 0 ? ` <span class="acc-hint">(giữ ${num(l.reservedQty)})</span>` : ""}</td>
                                    <td class="num">${money(l.unitCost)}</td>
                                    <td class="num"><input type="number" class="ret-qty" data-lot="${l.lotId}" data-cost="${l.unitCost}"
                                         min="0" max="${max}" step="1" placeholder="0" style="width:80px" ${max ? "" : "disabled"}></td></tr>`;
                            }).join("");
                            // Hàng lỗi khách trả: tick để trả nguyên dòng
                            const defectRows = d.defects.map((x) => `<tr><td><input type="checkbox" class="ret-defect" value="${x.returnLineId}"
                                    data-qty="${x.quantity}" data-cost="${x.unitCost}"></td><td>${esc(x.lotCode)}</td><td>${esc(x.sku)}</td>
                                    <td>${esc(x.returnNo)}</td><td class="num">${num(x.quantity)}</td><td>${esc(x.defectNote || "")}</td></tr>`).join("");
                            // Vẽ 2 bảng: lô trong kho và hàng lỗi khách trả
                            holder.innerHTML = `<div class="section-label">Lô đang trong kho</div>`
                                + table("<th>Mã lô</th><th>Mã biến thể</th><th>HSD</th><th>Hóa đơn nhập</th><th class='num'>Tồn</th><th class='num'>Giá nhập</th><th class='num'>SL trả</th>",
                                    lotRows, "NCC này không còn lô nào tồn.")
                                + `<div class="section-label">Hàng lỗi khách trả đang giữ riêng</div>`
                                + table("<th></th><th>Mã lô</th><th>Mã biến thể</th><th>Phiếu đổi/trả</th><th class='num'>SL</th><th>Mô tả lỗi</th>",
                                    defectRows, "Không có hàng lỗi khách trả nào của NCC này.");
                            // Gắn sự kiện tính lại tổng
                            $$("input.ret-qty, input.ret-defect", holder).forEach((i) => { i.oninput = updateSum; i.onchange = updateSum; });
                            updateSum();
                        } catch (err) { holder.innerHTML = `<div class="form-error show">${esc(err.message)}</div>`; }
                    };
                },
                // Bấm Lập phiếu: kiểm tra rồi gửi
                onSubmit: async (data, form) => {
                    if (!data.supplierId) throw new Error("Chọn nhà cung cấp");
                    // Gom các lô có nhập số lượng thành chuỗi mãLô:sốLượng
                    const lots = [];
                    for (const i of $$("input.ret-qty", form)) {
                        if (!i.value) continue;
                        const n = Number(i.value);
                        if (!Number.isInteger(n) || n < 0) throw new Error("Số lượng trả phải là số nguyên không âm");
                        if (n > Number(i.max)) throw new Error(`Số lượng trả vượt số trả được của lô (${i.max} túi)`);
                        if (n > 0) lots.push(`${i.dataset.lot}:${n}`);
                    }
                    // Gom mã các dòng hàng lỗi đã tick
                    const defects = $$("input.ret-defect:checked", form).map((i) => i.value);
                    if (!lots.length && !defects.length) throw new Error("Nhập số lượng trả cho ít nhất một lô hoặc chọn hàng lỗi");
                    if (!data.reason) throw new Error("Nhập lý do trả hàng");
                    // POST action=supplierReturn
                    const result = await api("kho", { form: { action: "supplierReturn", supplierId: data.supplierId,
                        lots: lots.join(","), defects: defects.join(","), reason: data.reason } });
                    toast(result.message);
                    state.open = null;
                    load();
                    window.refreshNotifyCount && window.refreshNotifyCount();
                },
            });
        }

        // ---------- Báo cáo xuất – nhập – tồn theo kỳ
        // UC-K09 Tab Xuất – nhập – tồn
        async function loadLedger() {
            const f = filters.ledger;
            // GET view=ledger theo khoảng ngày (mặc định đầu tháng đến hôm nay)
            const data = await api("kho", { params: { view: "ledger", ...formData(f) } });
            // Lần đầu: điền ngày server đã dùng vào ô lọc
            if (!f.from.value) f.from.value = data.from;
            if (!f.to.value) f.to.value = data.to;
            // Dòng tổng cộng do server tính
            const t = data.total;
            // Ô số: 0 hiện xám cho dễ nhìn
            const cell = (n, cls = "") => `<td class="num ${cls}">${Number(n) ? num(n) : '<span class="muted">0</span>'}</td>`;
            // [XNT thu gọn] Ô có dấu: +N / -N cho các cột tăng giảm hai chiều (Khác, Điều chỉnh, Hàng lỗi)
            const sCell = (n) => `<td class="num">${Number(n) ? signed(n) : '<span class="muted">0</span>'}</td>`;
            // Nhập = nhập mua + khai báo tồn đầu kỳ (gộp theo yêu cầu, chi tiết vẫn tách)
            const imported = (r) => Number(r.purchased) + Number(r.declared);
            // Khác (±) = khách trả ± hàng lỗi − xuất hủy ± điều chỉnh − trả NCC
            // -> Tồn đầu + Nhập − Bán + Khác = Tồn cuối, nhìn bảng thu gọn vẫn cộng trừ khớp
            const other = (r) => Number(r.customerReturned) + Number(r.defectNet) - Number(r.disposed)
                + Number(r.adjusted) - Number(r.supplierReturned);
            // Tiêu đề có tooltip giải thích từng cột (rê chuột vào để xem)
            const th = (text, tip) => `<th class="num" title="${tip}">${text}</th>`;
            const head = `<th></th><th>Mã biến thể</th><th>Sản phẩm</th>`
                + th("Tồn đầu kỳ", "Số túi còn trong kho tại đầu ngày bắt đầu kỳ (tính từ sổ kho trước kỳ)")
                + th("Nhập", "Số túi nhập thêm trong kỳ = nhập mua từ NCC + khai báo tồn đầu kỳ")
                + th("Bán", "Số túi đã bán trong kỳ")
                + th("Khác (±)", "Khách trả ± hàng lỗi − xuất hủy ± điều chỉnh kiểm kê − trả NCC. Bấm Chi tiết để xem từng loại")
                + th("Tồn cuối kỳ", "Tồn đầu kỳ + Nhập − Bán + Khác")
                + th("Giá trị tồn cuối", "Tồn cuối của từng lô × giá nhập của lô đó");
            // Bảng thu gọn: 7 cột số
            const row = (r) => `${cell(r.openingQty)}${cell(imported(r), "qty-plus")}${cell(r.sold, "qty-minus")}${sCell(other(r))}
                <td class="num"><b>${num(r.closingQty)}</b></td><td class="num">${money(r.closingValue)}</td>`;
            // Dòng chi tiết (ẩn, mở bằng nút Chi tiết): đủ các loại biến động, số lượng (túi)
            const detail = (r) => `<div class="xnt-detail">${[
                ["Nhập mua từ NCC", num(r.purchased)], ["Khai báo tồn đầu kỳ", num(r.declared)],
                ["Khách trả (còn bán được)", num(r.customerReturned)], ["Hàng lỗi (giữ − / bỏ giữ +)", signed(r.defectNet)],
                ["Xuất hủy", num(r.disposed)], ["Điều chỉnh kiểm kê (số lượng)", signed(r.adjusted)],
                ["Trả NCC", num(r.supplierReturned)],
            ].map(([k, v]) => `<span><small>${k}</small><b>${v}</b></span>`).join("")}</div>`;
            const rows = data.rows.map((r, i) => `<tr><td><button type="button" class="link-btn" data-xnt="${i}">Chi tiết</button></td>
                <td>${esc(r.sku)}</td><td>${esc(r.variantName)} · ${num(r.weightG)} g · ${esc(r.grindName)}</td>${row(r)}</tr>
                <tr class="xnt-more" data-xnt-row="${i}" hidden><td></td><td colspan="8">${detail(r)}</td></tr>`).join("");
            // Dòng TỔNG: tổng số lượng tồn cuối + tổng giá trị tồn cuối (và các cột khác)
            const foot = data.rows.length ? `<tr class="row-total"><td></td><td colspan="2"><b>TỔNG</b></td>${row(t)}</tr>
                <tr class="row-total"><td></td><td colspan="8">${detail(t)}</td></tr>` : "";
            box.innerHTML = bookSwitch("ledger") + table(head, rows + foot, "Không có biến thể nào phát sinh trong kỳ.");
            // Nút Chi tiết: mở / đóng dòng chi tiết ngay dưới
            $$("button[data-xnt]", box).forEach((b) => {
                b.onclick = () => {
                    const more = $(`tr[data-xnt-row="${b.dataset.xnt}"]`, box);
                    more.hidden = !more.hidden;
                    b.textContent = more.hidden ? "Chi tiết" : "Thu gọn";
                };
            });
        }

        // ---------- Khai báo tồn đầu kỳ
        // UC-K08 Nút Tồn đầu kỳ: hộp thoại khai báo hàng có sẵn trên kệ
        $("#btnOpening").onclick = () => {
            // Danh sách gói lấy từ lần tải tab Tồn theo gói
            // [Tồn theo khối lượng] bảng tồn có nhiều dòng / biến thể (mỗi khối lượng 1 dòng) -> lọc trùng biến thể
            const pkgs = (state.packages || []).filter((p, i, a) => a.findIndex((x) => x.packageId === p.packageId) === i);
            openModal({
                title: "Khai báo tồn đầu kỳ",
                submitText: "Khai báo",
                body: `<div class="callout">Dùng khi bắt đầu đưa hàng <b>đang có sẵn trên kệ</b> vào hệ thống. Hệ thống tạo 1 lô mới
                         (hóa đơn nhập loại "Tồn đầu kỳ") và cộng tồn. Khoản này <b>không</b> tính là tiền mua hàng trong báo cáo chi phí.</div>
                       <div class="acc-field"><label>Biến thể <span class="req">*</span></label>
                         <select name="packageId"><option value="">— Chọn biến thể —</option>
                           ${pkgs.map((p) => `<option value="${p.packageId}">${esc(p.sku)} · ${esc(p.variantName)}</option>`).join("")}</select></div>
                       <div class="acc-field"><label>Khối lượng túi (g) <span class="req">*</span></label><input name="weightG" type="number" min="1" step="1" placeholder="VD: 250"></div>
                       <div class="acc-field"><label>Số lượng (túi) <span class="req">*</span></label><input name="quantity" type="number" min="1" step="1"></div>
                       <div class="acc-field"><label>Giá vốn mỗi túi (giá nhập) <span class="req">*</span></label><input name="unitCost" type="number" min="0" step="1000"></div>
                       <div class="acc-field"><label>Giá bán mỗi túi</label><input name="salePrice" type="number" min="0" step="1000">
                         <span class="acc-hint">Bỏ trống = lấy giá lô gần nhất của biến thể</span></div>
                       <div class="acc-field"><label>Ngày rang</label><input name="roastDate" type="date"></div>
                       <div class="acc-field"><label>Hạn sử dụng <span class="req">*</span></label><input name="expiryDate" type="date"></div>
                       <div class="acc-field"><label>Mã lô</label><input name="lotCode" maxlength="40" placeholder="Bỏ trống = tự tạo TDK-…"></div>`,
                // Kiểm tra ở trình duyệt: có gói, SL >= 1, giá vốn >= 0, có hạn sử dụng
                onSubmit: async (data) => {
                    if (!data.packageId) throw new Error("Chọn biến thể");
                    // [Tồn theo khối lượng] khối lượng túi nằm ở lô -> bắt buộc nhập
                    if (!Number.isInteger(Number(data.weightG)) || Number(data.weightG) < 1) throw new Error("Nhập khối lượng túi (gram)");
                    const n = Number(data.quantity);
                    if (!Number.isInteger(n) || n < 1) throw new Error("Số lượng phải là số nguyên từ 1 trở lên");
                    if (data.unitCost === "" || Number(data.unitCost) < 0) throw new Error("Nhập giá vốn từ 0 trở lên");
                    // [Giá bán > giá vốn] có nhập giá bán thì phải cao hơn giá vốn
                    if (data.salePrice !== "" && data.salePrice != null && Number(data.salePrice) <= Number(data.unitCost))
                        throw new Error("Giá bán phải cao hơn giá vốn");
                    if (!data.expiryDate) throw new Error("Nhập hạn sử dụng");
                    // POST action=opening
                    const result = await api("kho", { form: { action: "opening", ...data } });
                    toast(result.message);
                    load();
                },
            });
        };

        // UC112-B1 Khung lô hết hạn còn tồn, có tick chọn để xuất hủy
        function renderExpired(expired) {
            const holder = $("#expiredBox");
            // Không có lô hết hạn -> báo trống
            if (!expired.length) {
                holder.innerHTML = '<div class="expired-box"><div class="expired-head"><h2>Không có lô nào chờ xuất hủy</h2></div></div>';
                return;
            }
            const manage = state.canManage;
            // Tổng giá trị lỗ nếu hủy hết
            const totalLoss = expired.reduce((sum, l) => sum + Number(l.lossAmount || 0), 0);
            holder.innerHTML = `<div class="expired-box">
                <div class="expired-head"><h2>Lô chờ xuất hủy (hết hạn / sát hạn): ${expired.length} lô · ${money(totalLoss)}</h2>
                  ${manage ? `<button type="button" class="btn-big danger" id="btnDispose" disabled>${ICON.trash} Xuất hủy các lô đã chọn</button>`
                           : '<span class="acc-hint">Chỉ chủ cửa hàng được xuất hủy</span>'}</div>
                ${table(`${manage ? '<th class="pick"><input type="checkbox" id="pickAll" title="Chọn tất cả"></th>' : ""}
                    <th>Mã lô</th><th>Mã biến thể</th><th>Hạn sử dụng</th><th class="num">Tình trạng hạn</th><th class="num">Tồn</th>
                    <th class="num">Giá nhập</th><th class="num">Giá trị lỗ</th>`,
                    expired.map((l) => `<tr>${manage ? `<td class="pick"><input type="checkbox" value="${l.lotId}"></td>` : ""}
                        <td>${esc(l.lotCode)}</td><td>${esc(l.sku)}</td><td>${day(l.expiryDate)}</td>
                        <td class="num qty-minus">${l.stale ? "Quá độ tươi " + num(l.ageDays) + " ngày sau " + (l.isWholeBean === false ? "xay" : "rang")
                            : Number(l.daysLeft) < 0 ? "Quá hạn " + num(l.daysOver) + " ngày"
                            : Number(l.daysLeft) === 0 ? "Hết hạn hôm nay" : "Còn " + num(l.daysLeft) + " ngày"}</td><td class="num"><b>${num(l.quantityOnHand)}</b></td>
                        <td class="num">${money(l.unitCost)}</td><td class="num">${money(l.lossAmount)}</td></tr>`).join(""), "")}
              </div>`;
            // Nhân viên không có quyền: chỉ xem, không gắn sự kiện
            if (!manage) return;
            const picks = $$("td.pick input", holder);
            const btn = $("#btnDispose");
            // Bật nút Xuất hủy khi có ít nhất 1 lô được chọn
            const refresh = () => {
                const n = picks.filter((p) => p.checked).length;
                btn.disabled = n === 0;
                $("#pickAll").checked = n === picks.length;
            };
            picks.forEach((p) => { p.onchange = refresh; });
            // Ô chọn tất cả
            $("#pickAll").onchange = (e) => { picks.forEach((p) => { p.checked = e.target.checked; }); refresh(); };
            // UC112-B2 Bấm Xuất hủy: xác nhận số gói và giá trị lỗ rồi gửi
            btn.onclick = () => {
                const chosen = expired.filter((l) => picks.find((p) => p.checked && Number(p.value) === l.lotId));
                const qty = chosen.reduce((s, l) => s + Number(l.quantityOnHand), 0);
                const loss = chosen.reduce((s, l) => s + Number(l.lossAmount || 0), 0);
                openModal({
                    title: "Xuất hủy lô hết hạn / sát hạn",
                    submitText: "Xuất hủy",
                    danger: true,
                    body: `<div class="callout">Tạo 1 phiếu xuất hủy (lý do: Hết hạn sử dụng) cho <b>${chosen.length}</b> lô,
                             trừ hết <b>${num(qty)}</b> túi khỏi tồn kho. Giá trị lỗ: <b>${money(loss)}</b>.<br>
                             Sổ kho chỉ được ghi thêm, không xóa được, nên hãy kiểm tra kỹ.</div>
                           <div class="acc-field"><label>Ghi chú</label><textarea name="note" maxlength="500"></textarea></div>`,
                    onSubmit: async (data) => {
                        // POST action=dispose với danh sách lô đã chọn
                        const result = await api("kho", { form: { action: "dispose", lotIds: chosen.map((l) => l.lotId).join(","), ...data } });
                        toast(result.message);
                        state.open = null;
                        load();
                        window.refreshNotifyCount && window.refreshNotifyCount();
                    },
                });
            };
        }

        // Lý do xuất hủy cho ô lọc báo cáo phiếu xuất hủy
        // Nạp danh sách lý do vào ô lọc của tab Xuất hủy
        api("kho", { params: { view: "disposalReasons" } }).then((reasons) => {
            const select = filters.disposals.reasonCode;
            if (!select) return;
            const current = params.get("reasonCode") || select.value;
            select.innerHTML = '<option value="">Tất cả lý do</option>'
                + reasons.map((r) => `<option value="${esc(r.reasonCode)}">${esc(r.reasonName)}</option>`).join("");
            select.value = current || "";
        }).catch(() => { /* không có lý do thì giữ "Tất cả" */ });

        // mở tab ban đầu
        // Mở tab ban đầu khi vào trang
        setTab(startTab);
    }

    // ================================================================== TRANG KIỂM KÊ (UC117..UC124)

    // TRANG KIỂM KÊ (kiem-ke.html): UC117-UC124
    function initCounts() {
        const params = new URLSearchParams(location.search);
        const box = $("#tableBox");
        // Form lọc danh sách phiếu
        const filter = $("#countFilter");
        // Quyền và mã người dùng (server trả về cùng danh sách)
        let me = { canManage: false };
        // Phiếu đang mở
        let current = null;   // phiếu đang mở

        // Đổi bộ lọc thì tải lại danh sách
        bindFilter(filter, loadList);

        // ---------- UC120: danh sách phiếu
        // UC120 Danh sách phiếu kiểm kê
        async function loadList() {
            box.innerHTML = '<div class="staff-empty">Đang tải...</div>';
            let data;
            // GET /api/kiem-ke?view=list theo trạng thái / loại phiếu
            try { data = await api("kiem-ke", { params: { view: "list", ...formData(filter) } }); } catch (err) {
                box.innerHTML = `<div class="staff-empty">${esc(err.message)}</div>`;
                return;
            }
            // Ghi nhớ quyền để hiện nút Duyệt / Từ chối
            me = { canManage: data.canManage, userId: data.userId };
            const head = `<th>Mã phiếu</th><th>Loại</th><th>Trạng thái</th><th>Ngày tạo</th><th>Người tạo</th>
                <th class="num">Số lô</th><th class="num">Dòng lệch</th><th class="num">Tổng lệch</th><th>Người duyệt</th><th>Ghi chú</th>`;
            // Mỗi phiếu 1 dòng, bấm vào để mở chi tiết
            const rows = data.rows.map((c) => `<tr class="row-main" data-id="${c.stockCountId}">
                <td><b>#${c.stockCountId}</b></td><td>${badge(c.countType, COUNT_TYPE)}</td><td>${badge(c.status, COUNT_STATUS)}</td>
                <td>${dateTime(c.createdAt)}</td><td>${esc(c.createdByName)}</td><td class="num">${num(c.lineCount)}</td>
                <td class="num">${num(c.diffLineCount)}</td><td class="num">${signed(c.diffQty)}</td>
                <td>${c.reviewedByName ? esc(c.reviewedByName) + `<span class="sub-line">${dateTime(c.reviewedAt)}</span>` : "—"}</td>
                <td>${esc(c.note || "")}</td></tr>`).join("");
            box.innerHTML = table(head, rows, "Chưa có phiếu kiểm kê nào.");
            $$("tr.row-main", box).forEach((tr) => { tr.onclick = () => openCount(Number(tr.dataset.id)); });
        }

        // ---------- UC117: tạo phiếu kiểm kê
        // UC117 Hộp thoại tạo phiếu kiểm kê (chọn 1 gói hoặc tất cả)
        async function createCount(packageId) {
            let packages = [];
            // Lấy danh sách gói cho ô chọn
            try { packages = (await api("kho", { params: { view: "packages" } })).rows; } catch (err) { toast(err.message, "error"); return; }
            // [Tồn theo khối lượng] gộp các dòng khối lượng của cùng biến thể (phiếu kiểm theo biến thể), cộng số lô
            packages = Object.values(packages.reduce((m, p) => {
                const k = p.packageId;
                m[k] = m[k] ? { ...m[k], lotCount: Number(m[k].lotCount) + Number(p.lotCount) } : { ...p };
                return m;
            }, {}));
            openModal({
                title: "Tạo phiếu kiểm kê",
                submitText: "Tạo phiếu",
                body: `<div class="callout">Hệ thống chụp lại tồn hệ thống của từng lô còn hàng. Số lượng thực tế mặc định
                         bằng tồn hệ thống — bạn chỉ cần sửa các lô bị lệch rồi gửi báo cáo.</div>
                       <div class="acc-field"><label>Kiểm biến thể</label>
                         <select name="packageId"><option value="">Tất cả biến thể còn hàng</option>
                           ${packages.filter((p) => Number(p.lotCount) > 0).map((p) => `<option value="${p.packageId}" ${String(p.packageId) === String(packageId) ? "selected" : ""}>
                             ${esc(p.sku)} — ${esc(p.productName)} · ${esc(p.variantName)} (${num(p.lotCount)} lô)</option>`).join("")}</select>
                         <span class="acc-hint" id="previewHint"></span></div>
                       <!-- [Thời gian tạo] bỏ ô ghi chú nhập tay: thời gian tạo do server tự ghi (created_at = lúc bấm Tạo phiếu) -->
                       <div class="acc-field"><label>Thời gian tạo</label>
                         <input value="${dateTime(new Date().toISOString())} (tự ghi khi bấm Tạo phiếu)" readonly></div>`,
                onOpen: (form) => {
                    // UC117-B1 Xem trước số lô, số gói sẽ kiểm mỗi khi đổi gói
                    const preview = async () => {
                        try {
                            const lots = await api("kiem-ke", { params: { view: "preview", packageId: form.packageId.value } });
                            const qty = lots.reduce((s, l) => s + Number(l.quantityOnHand), 0);
                            $("#previewHint").textContent = `Sẽ kiểm ${lots.length} lô, tổng tồn hệ thống ${num(qty)} túi.`;
                        } catch (err) { $("#previewHint").textContent = err.message; }
                    };
                    form.packageId.onchange = preview;
                    preview();
                },
                // UC117-B2 POST action=create rồi mở luôn phiếu vừa tạo
                onSubmit: async (data) => {
                    const result = await api("kiem-ke", { form: { action: "create", ...data } });
                    toast(result.message);
                    openCount(result.stockCountId);
                },
            });
        }
        // Nút Tạo phiếu kiểm kê
        $("#btnCreate").onclick = () => createCount("");

        // ---------- UC121 chi tiết + UC118 nhập SL thực tế
        // UC121 Mở chi tiết phiếu (và UC118 nhập số đếm nếu phiếu còn nháp)
        async function openCount(id) {
            let data;
            try { data = await api("kiem-ke", { params: { view: "detail", id } }); } catch (err) { toast(err.message, "error"); return; }
            current = data;
            // Ghi ?id= lên địa chỉ để F5 vẫn mở đúng phiếu
            history.replaceState(null, "", "?id=" + id);
            // Ẩn danh sách, hiện màn hình phiếu
            $("#listView").hidden = true;
            $("#editView").hidden = false;
            $(".staff-side").style.visibility = "hidden";
            renderCount();
            window.scrollTo(0, 0);
        }

        // Đóng phiếu, quay về danh sách
        function closeCount() {
            current = null;
            history.replaceState(null, "", location.pathname);
            $("#editView").hidden = true;
            $("#listView").hidden = false;
            $(".staff-side").style.visibility = "";
            loadList();
        }
        $("#btnBack").onclick = closeCount;

        // Vẽ màn hình phiếu: đầu phiếu, các dòng, nút theo trạng thái
        function renderCount() {
            const c = current;
            // Phiếu nháp thì sửa được số đếm; phiếu chờ duyệt thì chủ cửa hàng duyệt / từ chối
            const draft = c.status === "DRAFT";
            const pending = c.status === "PENDING";
            $("#countTitle").textContent = `${COUNT_TYPE[c.countType] || "Phiếu"} #${c.stockCountId}`;
            const items = [
                ["Mã phiếu", "#" + c.stockCountId], ["Trạng thái", badge(c.status, COUNT_STATUS)],
                ["Loại phiếu", badge(c.countType, COUNT_TYPE)], ["Người tạo", `${esc(c.createdByName)} · ${dateTime(c.createdAt)}`],
                ["Người duyệt", c.reviewedByName ? `${esc(c.reviewedByName)} · ${dateTime(c.reviewedAt)}` : "—"],
                ["Ghi chú", esc(c.note || "")],
            ];
            // Phiếu bị từ chối: hiện lý do
            if (c.rejectReason) items.push(["Lý do từ chối", `<span class="qty-minus">${esc(c.rejectReason)}</span>`]);
            $("#countHead").innerHTML = pairs(items);

            const head = `<th>Mã lô</th><th>Mã biến thể</th><th>Hạn sử dụng</th><th class="num">SL hệ thống</th>
                <th class="num">SL thực tế</th><th class="num">Chênh lệch</th><th class="num">Giá trị lệch</th><th style="min-width:380px">Lý do thiếu / Ghi chú</th>
                ${pending ? '<th class="num">Tồn hiện tại</th>' : ""}`;
            // Mỗi lô 1 dòng: SL hệ thống, ô nhập SL thực tế (khi nháp), chênh lệch, giá trị lệch
            const rows = c.lines.map((l) => `<tr data-line="${l.countLineId}" class="${l.diffQty ? "diff" : ""}">
                <td>${esc(l.lotCode)}</td><td>${esc(l.sku)}</td><td>${day(l.expiryDate)}</td>
                <td class="num">${num(l.systemQty)}</td>
                <td class="num">${draft ? `<input class="qty-input" type="number" min="0" max="${l.systemQty}" step="1" value="${l.countedQty}">` : num(l.countedQty)}</td>
                <td class="num" data-diff>${signed(l.diffQty)}</td>
                <td class="num" data-value>${money(l.diffValue)}</td>
                <td>${draft ? reasonCell(l) : esc(l.note || "")}</td>
                ${pending ? `<td class="num">${Number(l.currentQty) !== Number(l.systemQty)
                    ? `<span class="qty-minus" title="Tồn đã thay đổi từ lúc kiểm">${num(l.currentQty)}</span>` : num(l.currentQty)}</td>` : ""}
              </tr>`).join("");
            $("#lineBox").innerHTML = table(head, rows, "Phiếu không có dòng nào.");

            // Thanh nút: Lưu nháp / Gửi (phiếu nháp), Duyệt / Từ chối (chủ cửa hàng, phiếu chờ duyệt)
            const bar = $("#countBar");
            const buttons = draft
                // [Quản lý duyệt luôn] quản lý: 1 nút chốt & điều chỉnh luôn; nhân viên: gửi chờ duyệt
                ? button("save", "light", ICON.save, "Lưu nháp")
                  + button("submit", "primary", c.canManage ? ICON.check : ICON.send, c.canManage ? "Chốt & điều chỉnh tồn" : "Gửi báo cáo chênh lệch")
                : pending && c.canManage
                    ? button("reject", "warn", ICON.close, "Từ chối") + button("approve", "success", ICON.check, "Xác nhận điều chỉnh")
                    : pending ? '<span class="acc-hint">Đang chờ chủ cửa hàng duyệt</span>' : "";
            bar.innerHTML = `<div class="sum" id="diffSum"></div><div class="title-actions">${buttons}</div>`;
            updateSum();

            // Phiếu nháp: gõ số đếm thì tính lại chênh lệch và giá trị lệch ngay trên dòng
            if (draft) {
                $$("#lineBox tr[data-line]").forEach((tr) => {
                    const input = $(".qty-input", tr);
                    // Chọn lý do -> bỏ viền đỏ nhắc
                    const reasonBox = $(".reason-select", tr);
                    reasonBox.addEventListener("change", () => {
                        reasonBox.classList.toggle("missing", !reasonBox.value);
                        // [Lý do thiếu - mở rộng] chọn "Khác" thì nhắc ghi rõ lý do
                        $(".note-input", tr).placeholder = reasonBox.value === "KHAC"
                            ? "Ghi rõ lý do (bắt buộc khi chọn Khác)" : "Ghi chú thêm (không bắt buộc)";
                    });
                    input.addEventListener("input", () => {
                        const line = c.lines.find((l) => String(l.countLineId) === tr.dataset.line);
                        // Ô trống coi như bằng SL hệ thống (không lệch)
                        let counted = input.value === "" ? line.systemQty : Number(input.value);
                        // [Kiểm kê] Không cho đếm vượt tồn sổ sách: báo ngay và đưa về số sổ sách
                        if (counted > line.systemQty) {
                            toast(`Lô ${line.lotCode}: số đếm không được vượt tồn sổ sách (${line.systemQty}). `
                                + "Thừa hàng thì chủ cửa hàng dùng Điều chỉnh lô (tăng) ở tab Lô hàng.", "error");
                            counted = line.systemQty;
                            input.value = counted;
                        }
                        const diff = counted - line.systemQty;
                        line.countedQty = counted;
                        line.diffQty = diff;
                        // Giá trị lệch = chênh lệch x giá nhập của lô
                        line.diffValue = diff * Number(line.unitCost || 0);
                        $("[data-diff]", tr).innerHTML = signed(diff);
                        $("[data-value]", tr).innerHTML = money(line.diffValue);
                        tr.classList.toggle("diff", diff !== 0);
                        // Thiếu hàng -> hiện ô chọn lý do (bắt buộc); không lệch -> ẩn
                        $(".reason-select", tr).hidden = diff >= 0;
                        $(".reason-select", tr).classList.toggle("missing", !$(".reason-select", tr).value);
                        updateSum();
                    });
                });
            }
            // Gắn hàm cho các nút: Lưu nháp / Gửi / Duyệt / Từ chối
            $$("[data-act]", bar).forEach((btn) => {
                btn.onclick = () => ({ save: saveDraft, submit: submitCount, approve: approveCount, reject: rejectCount })[btn.dataset.act](btn);
            });
        }

        // [Kiểm kê] Lý do thiếu cố định (khớp StockCountDAO.SHORTAGE_REASONS)
        // [Lý do thiếu - mở rộng] thêm lý do sát thực tế; giữ 4 nhãn cũ để đọc được phiếu cũ
        const SHORTAGE_REASONS = {
            RACH_BAO: "Rách / xì bao bì", AM_MOC: "Ẩm mốc / biến chất", HONG: "Hỏng", HAO_HUT: "Hao hụt",
            PHA_MAU: "Pha mẫu / thử nếm", NOI_BO: "Dùng nội bộ", TANG: "Tặng / khuyến mãi chưa ghi",
            BAN_SOT: "Bán chưa ghi hóa đơn", MAT: "Mất", DEM_NHAM: "Đếm nhầm trước đó", KHAC: "Khác",
        };

        /** Ô lý do của 1 dòng phiếu nháp: ô chọn lý do (chỉ hiện khi thiếu) + ghi chú tự do. */
        function reasonCell(l) {
            // Ghi chú đã lưu dạng "Hỏng – rách bao": tách lại thành mã lý do + phần ghi chú
            const saved = l.note || "";
            const code = Object.keys(SHORTAGE_REASONS).find((k) => saved.startsWith(SHORTAGE_REASONS[k])) || "";
            const text = code ? saved.slice(SHORTAGE_REASONS[code].length).replace(/^\s*–\s*/, "") : saved;
            const short = Number(l.countedQty) < Number(l.systemQty);
            // Lý do + ghi chú nằm ngang 1 hàng; chưa chọn lý do -> viền đỏ (class missing)
            return `<div class="reason-cell"><select class="reason-select ${code ? "" : "missing"}" ${short ? "" : "hidden"}
                        title="Bắt buộc khi thiếu hàng">
                      <option value="">Chọn lý do thiếu *</option>
                      ${Object.entries(SHORTAGE_REASONS).map(([k, v]) => `<option value="${k}" ${k === code ? "selected" : ""}>${v}</option>`).join("")}
                    </select>
                    <input class="note-input" maxlength="400" value="${esc(text)}"
                      placeholder="${code === "KHAC" ? "Ghi rõ lý do (bắt buộc khi chọn Khác)" : "Ghi chú thêm (không bắt buộc)"}"></div>`;
        }

        // Dòng tổng: số lô, số lô lệch, tổng SL lệch, tổng giá trị lệch
        function updateSum() {
            const lines = current.lines;
            const diffLines = lines.filter((l) => Number(l.diffQty) !== 0);
            const qty = diffLines.reduce((s, l) => s + Number(l.diffQty), 0);
            const value = diffLines.reduce((s, l) => s + Number(l.diffValue || 0), 0);
            $("#diffSum").innerHTML = `<b>${lines.length}</b> lô · <b>${diffLines.length}</b> dòng lệch · tổng lệch ${signed(qty)} túi · giá trị ${money(value)}`;
        }

        /** UC118: gửi toàn bộ SL thực tế + ghi chú của phiếu nháp. */
        // UC118 Gửi số đếm + ghi chú của mọi dòng (các ô lặp lại lineId / countedQty / lineNote)
        async function saveLines() {
            const body = new URLSearchParams({ action: "save", id: current.stockCountId });
            $$("#lineBox tr[data-line]").forEach((tr) => {
                body.append("lineId", tr.dataset.line);
                body.append("countedQty", $(".qty-input", tr).value.trim());
                body.append("lineNote", $(".note-input", tr).value.trim());
                // [Kiểm kê] mã lý do thiếu (rỗng nếu không thiếu)
                const reason = $(".reason-select", tr);
                body.append("lineReason", reason.hidden ? "" : reason.value);
            });
            return api("kiem-ke", { form: body });
        }

        // Nút Lưu nháp: lưu rồi mở lại phiếu
        async function saveDraft(btn) {
            btn.disabled = true;
            try {
                const result = await saveLines();
                toast(result.message);
                openCount(current.stockCountId);
            } catch (err) { toast(err.message, "error"); btn.disabled = false; }
        }

        // ---------- UC119: gửi báo cáo chênh lệch
        // UC119 Gửi báo cáo chênh lệch: lưu số đếm trước rồi chuyển phiếu sang chờ duyệt
        function submitCount() {
            const diffLines = current.lines.filter((l) => Number(l.diffQty) !== 0).length;
            const manager = current.canManage;   // [Quản lý duyệt luôn]
            openModal({
                title: manager ? "Chốt phiếu kiểm kê" : "Gửi báo cáo chênh lệch",
                submitText: manager ? "Chốt & điều chỉnh" : "Gửi báo cáo",
                body: manager
                    ? `<div class="callout">Phiếu #${current.stockCountId} có <b>${diffLines}</b> dòng lệch.
                         Bạn là quản lý nên phiếu được <b>duyệt ngay</b>: tồn kho các lô lệch được điều chỉnh luôn, không sửa lại được.</div>`
                    : `<div class="callout">Phiếu #${current.stockCountId} có <b>${diffLines}</b> dòng lệch.
                         Sau khi gửi, phiếu chuyển sang <b>Chờ duyệt</b> và không sửa được nữa.</div>`,
                onSubmit: async () => {
                    // Lưu số đếm, sau đó POST action=submit
                    await saveLines();
                    const result = await api("kiem-ke", { form: { action: "submit", id: current.stockCountId } });
                    toast(result.message);
                    openCount(current.stockCountId);
                },
            });
        }

        // ---------- UC122: xác nhận điều chỉnh
        // UC122 Xác nhận điều chỉnh (chủ cửa hàng)
        function approveCount() {
            const diffLines = current.lines.filter((l) => Number(l.diffQty) !== 0);
            // Đếm lô có tồn đã thay đổi kể từ lúc kiểm để cảnh báo trước khi duyệt
            const changed = current.lines.filter((l) => Number(l.currentQty) !== Number(l.systemQty)).length;
            openModal({
                title: "Xác nhận điều chỉnh tồn",
                submitText: "Xác nhận",
                body: `<div class="callout">Ghi sổ <b>Điều chỉnh</b> cho <b>${diffLines.length}</b> lô theo chênh lệch của phiếu.
                         Sổ kho chỉ được ghi thêm, không xóa được.
                         ${changed ? `<br><span class="qty-minus">Có ${changed} lô đã thay đổi tồn từ lúc kiểm — chênh lệch vẫn được cộng/trừ vào tồn hiện tại.</span>` : ""}</div>`,
                onSubmit: async () => {
                    // POST action=approve: ghi sổ ADJUSTMENT cho các lô lệch
                    const result = await api("kiem-ke", { form: { action: "approve", id: current.stockCountId } });
                    toast(result.message);
                    openCount(current.stockCountId);
                    window.refreshNotifyCount && window.refreshNotifyCount();
                },
            });
        }

        // ---------- UC123: từ chối
        // UC123 Từ chối phiếu, bắt buộc nhập lý do
        function rejectCount() {
            openModal({
                title: "Từ chối phiếu #" + current.stockCountId,
                submitText: "Từ chối",
                danger: true,
                body: `<div class="acc-field"><label>Lý do từ chối <span class="req">*</span></label>
                         <textarea name="reason" maxlength="500" placeholder="VD: đếm lại khu kệ B"></textarea></div>`,
                onSubmit: async (data) => {
                    // POST action=reject
                    const result = await api("kiem-ke", { form: { action: "reject", id: current.stockCountId, ...data } });
                    toast(result.message);
                    openCount(current.stockCountId);
                },
            });
        }

        // Vào trang: tải danh sách; có ?id= thì mở phiếu, có ?create= thì mở form tạo phiếu
        loadList();
        if (params.get("id")) openCount(Number(params.get("id")));
        else if (params.has("create")) createCount(params.get("create"));
    }

    // ================================================================== TRANG THÔNG BÁO (UC127..UC129)

    // TRANG THÔNG BÁO (thong-bao.html): UC127-UC129
    // [10/12] Thông báo mọi hoạt động: tab Tất cả / Cần xử lý (cảnh báo) / Hoạt động (thao tác trong web)
    // Đường dẫn trang liên quan chỉ nhận dạng "pages/abc/xyz.html?a=1" (không cho http:, javascript:...)
    const SAFE_LINK = /^[a-z0-9_\-\/.]+(\?[a-zA-Z0-9_=&\-]*)?$/i;
    function initNotifications() {
        const box = $("#tableBox");
        const filter = $("#notifyFilter");
        // Trang hiện tại, số dòng mỗi trang, thông báo đang mở
        const state = { page: 1, size: 20, open: null };

        // Đổi bộ lọc thì về trang 1
        bindFilter(filter, () => { state.page = 1; state.open = null; load(); });

        // Tab nhóm: hiện / ẩn ô lọc chỉ dùng cho nhóm đó
        function showGroupFields() {
            const group = filter.elements.group.value;
            $$("[data-for]", filter).forEach((field) => {
                const show = !group || field.dataset.for === group;
                field.style.display = show ? "" : "none";   // không dùng hidden: CSS .acc-field đặt display
                if (!show) $$("select", field).forEach((select) => { select.value = ""; });
            });
        }
        function selectTab(tab) {
            $$("#notifyTabs button[data-group]").forEach((b) => b.classList.toggle("active", b === tab));
            filter.elements.group.value = tab.dataset.group;
            showGroupFields();
        }
        $$("#notifyTabs button[data-group]").forEach((tab) => {
            tab.onclick = () => {
                selectTab(tab);
                state.page = 1; state.open = null;
                load();
            };
        });
        // Mở trang với ?group=ACTIVITY / ?group=ALERT thì chọn sẵn tab đó
        const startGroup = new URLSearchParams(location.search).get("group");
        const startTab = $$("#notifyTabs button[data-group]").find((b) => b.dataset.group === startGroup);
        if (startTab) selectTab(startTab); else showGroupFields();

        // Ô lọc "Người thực hiện": người đã có thao tác
        api("thong-bao", { params: { view: "actors" } }).then((rows) => {
            const select = filter.elements.actor;
            (rows || []).forEach((u) => select.insertAdjacentHTML("beforeend",
                `<option value="${esc(u.userId)}">${esc(u.fullName)} (${esc(u.username)})</option>`));
        }).catch(() => {});

        // Nhãn loại: thông báo hoạt động hiện theo nhóm (Bán hàng, Tài khoản...)
        function typeBadge(n) {
            if (n.notificationType !== "ACTIVITY") return badge(n.notificationType, NOTIFY_TYPE);
            const cat = n.category || "";
            return `<span class="badge badge-ACT badge-ACT-${esc(cat)}">${esc(ACTIVITY_CATEGORY[cat] || "Hoạt động")}</span>`;
        }

        // Số chưa đọc trên tiêu đề và trên từng tab
        function showCounts(data) {
            $("#unreadText").textContent = data.unread ? `(${data.unread} chưa đọc)` : "";
            $$("#notifyTabs [data-count]").forEach((el) => {
                const n = Number(data[el.dataset.count] || 0);
                el.textContent = n ? (n > 99 ? "99+" : String(n)) : "";
            });
        }

        // UC127 Tải danh sách thông báo theo bộ lọc và trang
        async function load() {
            let data;
            try {
                data = await api("thong-bao", { params: { view: "list", ...formData(filter), page: state.page, size: state.size } });
            // Lỗi (VD không có quyền) -> báo lỗi, ẩn các nút
            } catch (err) {
                box.innerHTML = `<div class="staff-empty">${esc(err.message)}</div>`;
                $("#btnReadAll").hidden = true;
                $("#btnScan").hidden = true;
                return;
            }
            showCounts(data);
            // [11/12] Vào trang bằng chuông (?seen=1): danh sách vẫn hiện chấm "chưa đọc" cho lần xem này,
            // rồi đánh dấu tất cả đã đọc để chuông về 0
            if (state.markSeen) {
                state.markSeen = false;
                history.replaceState(null, "", location.pathname);
                try {
                    await api("thong-bao", { form: { action: "readAll", group: "" } });
                    window.refreshNotifyCount && window.refreshNotifyCount();
                } catch (err) { /* không đánh dấu được thì để chuông như cũ */ }
            }
            let detail = null;
            // UC128 Đang mở 1 thông báo thì tải chi tiết
            if (state.open) {
                try { detail = await api("thong-bao", { params: { view: "detail", id: state.open } }); } catch (err) { toast(err.message, "error"); }
            }
            const head = "<th></th><th>Loại</th><th>Nội dung</th><th>Người thực hiện</th><th>Thời gian</th>";
            // Mỗi thông báo 1 dòng (bỏ sự kiện đăng nhập — đã có ở tab Lịch sử đăng nhập trang Nhân viên); chưa đọc thì in đậm
            const rowsData = (data.rows || []).filter((n) => !(n.notificationType === "ACTIVITY" && n.category === "DANG_NHAP"));
            const rows = rowsData.map((n) => {
                const open = state.open === n.notificationId && detail;
                const who = n.actorName ? esc(n.actorName) : (n.notificationType === "ACTIVITY" ? "Hệ thống / khách" : "—");
                return `<tr class="row-main ${n.isRead ? "" : "unread"} ${open ? "open" : ""}" data-id="${n.notificationId}">
                    <td class="caret"><span class="dot ${n.isRead ? "read" : ""}" title="${n.isRead ? "Đã đọc" : "Chưa đọc"}"></span></td>
                    <td>${typeBadge(n)}</td><td>${esc(n.message)}</td><td class="actor">${who}</td><td>${dateTime(n.createdAt)}</td>
                  </tr>
                  ${open ? `<tr class="row-detail"><td colspan="5">${notifyDetail(detail)}</td></tr>` : ""}`;
            }).join("");
            box.innerHTML = table(head, rows, "Không có thông báo nào.");
            // Thanh phân trang dưới bảng
            box.appendChild(pager(data));
            // Bấm 1 thông báo: mở / đóng chi tiết
            $$("tr.row-main", box).forEach((tr) => {
                tr.onclick = async () => {
                    const id = Number(tr.dataset.id);
                    state.open = state.open === id ? null : id;
                    if (state.open && tr.classList.contains("unread")) {
                        // UC129: mở chi tiết là đánh dấu đã đọc
                        try { await api("thong-bao", { form: { action: "read", id } }); } catch (err) { toast(err.message, "error"); }
                        window.refreshNotifyCount && window.refreshNotifyCount();
                    }
                    load();
                };
            });
        }

        /** UC128: thông tin lô / gói tại thời điểm xem. */
        // UC128 Nội dung chi tiết thông báo theo loại
        function notifyDetail(d) {
            const items = [["Loại", badge(d.notificationType, NOTIFY_TYPE)], ["Thời gian", dateTime(d.createdAt)]];
            let link = "";
            // [10/12] Thông báo hoạt động: nhóm, người thực hiện, nội dung, nút mở trang liên quan
            if (d.notificationType === "ACTIVITY") {
                items.push(["Nhóm", esc(ACTIVITY_CATEGORY[d.category] || d.category || "")],
                    ["Người thực hiện", d.actorName ? `${esc(d.actorName)} (${esc(d.actorUsername || "")})` : "Hệ thống / khách"],
                    ["Nội dung", esc(d.message)]);
                // link_url tính từ gốc web (trigger DB ghi); trang này nằm ở pages/hieulnmth08470/
                if (d.linkUrl && SAFE_LINK.test(d.linkUrl)) {
                    link = `<a class="btn-big primary" href="../../${esc(d.linkUrl)}">${ICON.box} Mở trang liên quan</a>`;
                }
            } else if (d.qrReportId) {
                const QR_STATUS = { NEW: "Chưa xử lý", RESOLVED: "Đã xử lý" };
                const QR_REASON = { NOT_FOUND: "Không tìm thấy QR", INACTIVE: "Sản phẩm ngừng kinh doanh",
                    WRONG_INFO: "Thông tin sai", OTHER: "Khác" };
                items.push(["Mã báo cáo QR", esc(d.qrReportId)], ["Sản phẩm", esc(d.qrProductName || "Không xác định")],
                    ["Mã QR", esc(d.qrScannedToken || "")], ["Lý do", esc(QR_REASON[d.qrReportReason] || d.qrReportReason || "")],
                    ["Người báo", esc(d.qrReporterName || "Khách hàng")],
                    ["Trạng thái", badge(d.qrReportStatus, QR_STATUS)], ["Ghi chú", esc(d.qrReportNote || "—")]);
                link = `<a class="btn-big primary" href="../../qr.html?report=${encodeURIComponent(d.qrReportId)}">${ICON.box} Mở báo cáo QR</a>`;
            // Tiền SePay về cho QR đã đóng (bán hàng, 08/12): mở trang Cấu hình bán hàng để xử lý
            } else if (d.paymentId) {
                items.push(["Đơn", esc(d.paymentInvoiceNo || "")], ["Số tiền", `<b>${num(d.paymentAmount)}đ</b>`]);
                link = `<a class="btn-big primary" href="../longdtta00178/cau-hinh-ban-hang.html">${ICON.box} Xử lý thanh toán ngoại lệ</a>`;
            // Thông báo đổi/trả (RETURN_REQ, DEFECT_ITEM): mã phiếu, trạng thái, nút mở phiếu đổi/trả
            } else if (d.salesReturnId) {
                const RETURN_STATUS = { PENDING: "Chờ duyệt", APPROVED: "Đã duyệt", REJECTED: "Từ chối" };
                items.push(["Mã phiếu đổi/trả", esc(d.returnNo || "")], ["Trạng thái phiếu", badge(d.returnStatus, RETURN_STATUS)]);
                link = `<a class="btn-big primary" href="../longdtta00178/doi-tra.html?return=${encodeURIComponent(d.salesReturnId)}">${ICON.box} Mở phiếu đổi/trả</a>`;
            // Thông báo về lô (hết hạn / cận hạn): hạn, tồn lô; lô hết hạn còn tồn thì có nút xuất hủy
            } else if (d.lotId) {
                items.push(["Mã lô", esc(d.lotCode)], ["Hạn sử dụng", `${day(d.expiryDate)} (${daysLeft(d.daysLeft)})`],
                    ["Tồn lô hiện tại", `<b>${num(d.lotQty)}</b>`], ["Biến thể", esc(d.sku || "")]);
                // 12/12 lô giảm hương: nhắc cách xử lý
                if (d.notificationType === "FADING") items.push(["Gợi ý", "Đưa lên đầu quầy, giới thiệu cho khách pha phin / cold brew, hoặc giảm giá lô"]);
                if (d.notificationType === "STALE") items.push(["Gợi ý", "Quầy đã chặn bán lô này. Xuất hủy ở tab Xuất hủy, hoặc dùng pha thử"]);
                link = (d.notificationType === "EXPIRED" || d.notificationType === "STALE") && Number(d.lotQty) > 0
                    ? `<a class="btn-big danger" href="kho-hang.html?tab=disposals">${ICON.trash} Xuất hủy lô hết hạn</a>`
                    : `<a class="btn-big primary" href="kho-hang.html?tab=lots&keyword=${encodeURIComponent(d.lotCode || "")}">${ICON.box} Xem lô trong kho</a>`;
            // Thông báo tồn thấp: gói, ngưỡng, tồn hiện tại
            } else {
                // [Tồn theo khối lượng] tồn thấp / hết hàng theo từng khối lượng túi
                items.push(["Biến thể", esc(d.sku || "") + (d.weightG ? ` · túi ${num(d.weightG)} g` : "")],
                    ["Ngưỡng tồn thấp", num(d.minStockLevel)], ["Tồn hiện tại", `<b>${num(d.packageQty)}</b> túi`]);
                link = `<a class="btn-big primary" href="kho-hang.html?keyword=${encodeURIComponent(d.sku || "")}">${ICON.box} Xem tồn trong kho</a>`;
            }
            items.push(["Đã đọc lúc", dateTime(d.readAt)]);
            return detailBox("Chi tiết thông báo", pairs(items), link);
        }

        // Thanh phân trang: trang trước / sau và chọn số dòng mỗi trang
        function pager(result) {
            const pages = Math.max(1, Math.ceil(result.total / result.size));
            const from = result.total ? (result.page - 1) * result.size + 1 : 0;
            const to = Math.min(result.total, result.page * result.size);
            const wrap = document.createElement("div");
            wrap.className = "staff-pager";
            wrap.innerHTML = `
                <button type="button" data-go="1" ${result.page <= 1 ? "disabled" : ""} title="Trang đầu"><i class="bi bi-chevron-double-left"></i></button>
                <button type="button" data-go="${result.page - 1}" ${result.page <= 1 ? "disabled" : ""} title="Trang trước">◀</button>
                <span class="cur">${result.page}</span>
                <button type="button" data-go="${result.page + 1}" ${result.page >= pages ? "disabled" : ""} title="Trang sau">▶</button>
                <button type="button" data-go="${pages}" ${result.page >= pages ? "disabled" : ""} title="Trang cuối"><i class="bi bi-chevron-double-right"></i></button>
                <select>${[10, 20, 50, 100].map((n) => `<option ${n === result.size ? "selected" : ""}>${n}</option>`).join("")}</select>
                <span>dòng mỗi trang</span>
                <span class="info">${from} - ${to} / ${result.total} dòng</span>`;
            $$("button", wrap).forEach((b) => { b.onclick = () => { state.page = Number(b.dataset.go); state.open = null; load(); }; });
            $("select", wrap).onchange = (e) => { state.size = Number(e.target.value); state.page = 1; load(); };
            return wrap;
        }

        // Nút đánh dấu tất cả đã đọc
        $("#btnReadAll").onclick = async () => {
            try {
                const result = await api("thong-bao", { form: { action: "readAll", group: filter.elements.group.value } });
                toast(result.message);
                load();
                window.refreshNotifyCount && window.refreshNotifyCount();
            } catch (err) { toast(err.message, "error"); }
        };

        // Chạy ngay UC113 + UC125 + UC126 (bình thường job nền tự chạy mỗi giờ)
        // Nút Làm mới: quét lại cảnh báo kho rồi tải lại danh sách
        $("#btnScan").onclick = async (e) => {
            const btn = e.currentTarget;
            btn.disabled = true;
            try {
                const result = await api("thong-bao", { form: { action: "scan" } });
                toast(result.message);
                state.page = 1;
                load();
                window.refreshNotifyCount && window.refreshNotifyCount();
            } catch (err) { toast(err.message, "error"); }
            btn.disabled = false;
        };

        // Vào trang thì tải danh sách (bấm chuông -> ?seen=1 -> xem xong coi như đã đọc hết)
        state.markSeen = new URLSearchParams(location.search).get("seen") === "1";
        load();
    }

    // ------------------------------------------------------------------ khởi động

    // Bấm Esc thì đóng hộp thoại
    document.addEventListener("keydown", (e) => { if (e.key === "Escape") $("#modalRoot").innerHTML = ""; });
    // Chọn hàm khởi động theo data-page trên thẻ body
    const page = document.body.dataset.page;
    if (page === "stock") initStock();
    if (page === "counts") initCounts();
    if (page === "notifications") initNotifications();
})();
