/* =====================================================================
 * Trang quản lý sản phẩm — phần Phạm Văn Minh (UC51 – UC80)
 * Gọi API: ../api/products, ../api/variants, ../api/variant-images,
 *          ../api/product-lookups
 * Mô hình 3 lớp: Sản phẩm → Biến thể (= 1 loại túi: thuộc tính + độ xay + khối lượng) → Lô.
 * Giá bán chỉ nằm ở lô (lots.sale_price), đổi giá ở tab "Giá bán theo lô" của biến thể.
 * ===================================================================== */
(function () {
    "use strict";

    const API = "../../api";
    const SCORE_FIELDS = [
        ["aromaScore", "Hương thơm"],
        ["acidityScore", "Độ chua"],
        ["sweetnessScore", "Độ ngọt"],
        ["bitternessScore", "Độ đắng"],
        ["bodyScore", "Độ đậm"],
        ["aftertasteScore", "Hậu vị"],
    ];
    // Độ xay: bắt buộc khi biến thể rời trạng thái nháp (ck_variant_grind). Khối lượng nằm ở lô.
    const PACK_ATTRS = [
        { key: "grindSizeId", list: "grindSizes", label: "Độ xay", allowKey: "grindSizeIds" },
    ];
    // "Đang KD" = trạng thái kinh doanh; chữ "Đang bán" để dành cho lô / biến thể quầy bán được thật.
    const STATUS_TEXT = { ACTIVE: "Đang KD", INACTIVE: "Ngừng KD", DRAFT: "Nháp" };
    const ATTRS = [
        { field: "region", key: "regionId", list: "regions", label: "Vùng trồng", uc: "UC66", allowKey: "regionIds" },
        { field: "variety", key: "varietyId", list: "varieties", label: "Giống cà phê", uc: "UC67", allowKey: "varietyIds" },
        { field: "process", key: "processId", list: "processes", label: "Phương pháp sơ chế", uc: "UC68", allowKey: "processIds" },
        { field: "roastLevel", key: "roastLevelId", list: "roastLevels", label: "Mức rang", uc: "UC69", allowKey: "roastLevelIds" },
    ];
    // Thuộc tính nhập ở biến thể (vùng trồng lấy theo sản phẩm)
    const VATTRS = ATTRS.filter((a) => a.key !== "regionId");

    const state = {
        lookups: null,
        keyword: "",
        productStatus: "",     // "" | "ISSUE" (cần xử lý) | "INACTIVE"
        productSort: "new",    // "new" | "name" | "issue"
        products: [],
        productId: null,
        product: null,
        variants: [],
        variantStatus: "",
        variantId: null,
        variant: null,
        tab: "info",
        // Lô của biến thể đang chọn (giá bán theo lô)
        lots: [],
        weightStock: [],   // tồn theo khối lượng của biến thể đang chọn
        lotSort: "sell",       // "sell" (thứ tự quầy bán: HSD sớm trước) | "new" (mới nhập trên cùng)
    };

    const $ = (selector, root = document) => root.querySelector(selector);
    const $$ = (selector, root = document) => Array.from(root.querySelectorAll(selector));

    // ------------------------------------------------------------------ tiện ích

    function esc(value) {
        return String(value ?? "").replace(/[&<>"']/g, (ch) => ({
            "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;",
        }[ch]));
    }

    function money(value) {
        if (value === null || value === undefined || value === "") return "—";
        return new Intl.NumberFormat("vi-VN").format(Number(value)) + " ₫";
    }

    function dateTime(value) {
        if (!value) return "—";
        return new Date(value).toLocaleString("vi-VN", {
            timeZone: "Asia/Ho_Chi_Minh", day: "2-digit", month: "2-digit", year: "numeric",
            hour: "2-digit", minute: "2-digit",
        });
    }

    function shortDate(value) {
        if (!value) return "—";
        const [y, m, d] = String(value).slice(0, 10).split("-");
        return `${d}/${m}/${y.slice(2)}`;
    }

    /** Tồn tối thiểu mặc định theo khối lượng túi (đã chốt): ≤100g 10; 101–250g 6; 251–500g 4; trên 500g 3. */
    function defaultMinStock(weight) {
        const w = Number(weight);
        if (!w || w <= 0) return "";
        if (w <= 100) return 10;
        if (w <= 250) return 6;
        if (w <= 500) return 4;
        return 3;
    }

    function lookupName(list, id) {
        const item = (state.lookups[list] || []).find((x) => String(x.id) === String(id ?? ""));
        return item ? item.name : null;
    }

    // ---- Tên biến thể (phương án "lưu tên đầy đủ"): variant_name = tên gốc + giống + sơ chế, ghép sẵn khi lưu.
    // Cùng thuật toán với dao/minhpvth08530/VariantNames.java.
    const normText = (t) => String(t ?? "").normalize("NFC").toLowerCase().trim().replace(/\s+/g, " ");

    /** Tên lưu = tên gốc + giống + sơ chế; phần đã có thì không thêm, nối chồng "Robusta" + "Robusta TR4". */
    function composeName(base, varietyName, processName) {
        let name = String(base ?? "").trim().replace(/\s+/g, " ");
        for (const part of [varietyName, processName]) {
            if (!part || normText(name).includes(normText(part))) continue;
            const nw = name ? name.split(" ") : [];
            const pw = part.trim().split(/\s+/);
            let k = Math.min(nw.length, pw.length);
            while (k > 0 && normText(nw.slice(-k).join(" ")) !== normText(pw.slice(0, k).join(" "))) k--;
            const rest = pw.slice(k);
            if (rest.length) name = (name + " " + rest.join(" ")).trim();
        }
        return name;
    }

    /** Tách tên gốc: bỏ đuôi "giống sơ chế" / "giống" / "sơ chế". */
    function baseOfName(name, varietyName, processName) {
        const text = String(name ?? "").trim().replace(/\s+/g, " ");
        const suffixes = [];
        if (varietyName && processName) suffixes.push(varietyName + " " + processName);
        if (varietyName) suffixes.push(varietyName);
        if (processName) suffixes.push(processName);
        for (const suffix of suffixes) {
            const s = suffix.trim().replace(/\s+/g, " ");
            if (normText(text).endsWith(" " + normText(s))) return text.slice(0, text.length - s.length).trim();
        }
        return text;
    }

    /** Tên còn đúng là tên tự sinh (người dùng chưa tự sửa)? */
    function isAutoName(name, varietyName, processName) {
        const current = String(name ?? "").trim().replace(/\s+/g, " ");
        return composeName(baseOfName(current, varietyName, processName), varietyName, processName) === current;
    }

    /** Tên gốc để sinh lại: cắt từ chữ giống / sơ chế đầu tiên trở đi (VD "Cà phê Cầu Đất Bourbon Đặc Biệt" -> "Cà phê Cầu Đất"). */
    function stripAttrs(name) {
        const text = String(name ?? "").trim().replace(/\s+/g, " ");
        const lower = normText(text);
        let cut = text.length;
        [...(state.lookups.varieties || []), ...(state.lookups.processes || [])].forEach((item) => {
            const i = (" " + lower + " ").indexOf(" " + normText(item.name) + " ");
            if (i >= 0 && i < cut) cut = i;
        });
        const base = text.slice(0, cut).trim();
        return base || text;
    }

    const varietyOf = (v) => v.varietyName ?? lookupName("varieties", v.varietyId);
    const processOf = (v) => v.processName ?? lookupName("processes", v.processId);

    /** Tên hiển thị = variant_name (đã đầy đủ) — giống hệt POS, hóa đơn, kho, báo cáo. */
    function fullName(v) {
        return v.variantName || "";
    }

    /** Tên do người dùng tự đặt, không còn khớp giống / sơ chế hiện tại. */
    function nameMismatch(v) {
        return !!(varietyOf(v) || processOf(v)) && !isAutoName(v.variantName, varietyOf(v), processOf(v));
    }

    /** Dòng mô tả = vùng · mức rang · độ xay (khối lượng nằm ở từng lô). */
    function subLine(v) {
        return [v.regionName ?? lookupName("regions", v.regionId),
                v.roastName ?? lookupName("roastLevels", v.roastLevelId),
                v.grindName ?? lookupName("grindSizes", v.grindSizeId)].filter(Boolean).join(" · ");
    }

    /** Khối lượng hiển thị: 250g, 1kg, 1,5kg. */
    function weightLabel(w) {
        const n = Number(w);
        if (!n) return "—";
        return n >= 1000 ? (n / 1000).toLocaleString("vi-VN") + "kg" : n + "g";
    }

    /** Giống thuộc loài của sản phẩm (sản phẩm chưa có loài thì hiện tất cả). */
    function varietiesFor(product) {
        const all = state.lookups.varieties || [];
        if (!product || !product.speciesId) return all;
        const speciesOf = new Map((state.lookups.varietySpecies || []).map((r) => [Number(r.id), Number(r.name)]));
        return all.filter((x) => speciesOf.get(Number(x.id)) === Number(product.speciesId));
    }

    const LOCK_NOTE = `Biến thể đã có phiếu nhập / hóa đơn nên <b>khóa giống, sơ chế, mức rang và độ xay</b>.
        Cần loại khác thì <b>thêm biến thể mới</b>.`;

    /** Ô độ xay dùng chung cho form sửa / hoàn thiện biến thể. */
    function packFields(v, { required = false, locked = false } = {}) {
        const req = required ? ' <span class="req">*</span>' : "";
        const lock = locked ? "disabled" : "";
        return `
          <div class="field"><label>Độ xay${req}</label>
            <select name="grindSizeId" ${lock}>${options(state.lookups.grindSizes, v?.grindSizeId, "— Chọn —")}</select></div>`;
    }

    /** Ô bị khóa (disabled) không có trong FormData -> gửi lại giá trị cũ của biến thể. */
    function keepLocked(fields, v) {
        ["varietyId", "processId", "roastLevelId", "grindSizeId"].forEach((key) => {
            if (!(key in fields) && v[key] != null) fields[key] = v[key];
        });
        return fields;
    }

    function badge(status) {
        return `<span class="badge badge-${esc(status)}">${esc(STATUS_TEXT[status] || status)}</span>`;
    }

    function orDash(value, suffix = "") {
        return value === null || value === undefined || value === ""
            ? '<span class="missing">chưa có</span>'
            : esc(value) + suffix;
    }

    function debounce(fn, wait) {
        let timer;
        return (...args) => {
            clearTimeout(timer);
            timer = setTimeout(() => fn(...args), wait);
        };
    }

    async function api(path, { params, body, method, contentType } = {}) {
        let url = `${API}/${path}`;
        if (params) {
            const query = new URLSearchParams();
            Object.entries(params).forEach(([key, value]) => {
                if (value !== null && value !== undefined && value !== "") query.append(key, value);
            });
            const text = query.toString();
            if (text) url += (url.includes("?") ? "&" : "?") + text;
        }
        const options = { method: method || (body ? "POST" : "GET"), headers: {} };
        if (body instanceof URLSearchParams) {
            options.body = body;
            options.headers["Content-Type"] = "application/x-www-form-urlencoded;charset=UTF-8";
        } else if (body) {
            options.body = body;
            options.headers["Content-Type"] = contentType;
        }
        let response;
        try {
            response = await fetch(url, options);
        } catch (e) {
            throw new Error("Không kết nối được máy chủ. Kiểm tra mạng hoặc server rồi thử lại.");
        }
        let data = null;
        try {
            data = await response.json();
        } catch (e) {
            data = null;
        }
        if (!response.ok) {
            throw new Error((data && data.error) || `Lỗi ${response.status}`);
        }
        return data;
    }

    function post(path, action, fields = {}) {
        const body = new URLSearchParams();
        body.append("action", action);
        Object.entries(fields).forEach(([key, value]) => {
            if (Array.isArray(value)) value.forEach((v) => body.append(key, v));
            else if (value !== null && value !== undefined) body.append(key, value);
        });
        return api(path, { body });
    }

    function toast(message, type = "ok") {
        const el = document.createElement("div");
        el.className = "toast" + (type === "error" ? " error" : "");
        el.textContent = message;
        $("#toastRoot").appendChild(el);
        setTimeout(() => el.remove(), 3600);
    }

    async function run(task, successMessage) {
        try {
            const result = await task();
            toast(successMessage || (result && result.message) || "Đã lưu");
            return result;
        } catch (e) {
            toast(e.message, "error");
            return undefined;
        }
    }

    function options(list, selected, placeholder) {
        const head = placeholder !== undefined ? `<option value="">${esc(placeholder)}</option>` : "";
        return head + (list || []).map((item) =>
            `<option value="${item.id}" ${String(item.id) === String(selected ?? "") ? "selected" : ""}>`
            + `${esc(item.name)}${item.detail ? " — " + esc(item.detail) : ""}</option>`).join("");
    }

    // ------------------------------------------------------------------ modal

    function openModal({ title, body, submitText = "Lưu", wide = false, onSubmit, danger = false }) {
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
        const form = $("form", root);
        const close = () => { root.innerHTML = ""; };
        $(".modal-close", root).onclick = close;
        $("[data-close]", root).onclick = close;
        $(".modal-backdrop", root).addEventListener("mousedown", (e) => {
            if (e.target.classList.contains("modal-backdrop")) close();
        });
        form.addEventListener("submit", async (e) => {
            e.preventDefault();
            if (!onSubmit) return;
            const button = $("button[type=submit]", form);
            button.disabled = true;
            const errorBox = $(".form-error", form);
            errorBox.classList.remove("show");
            try {
                const result = await onSubmit(new FormData(form), form);
                close();
                if (result && result.message) toast(result.message);
            } catch (err) {
                errorBox.textContent = err.message;
                errorBox.classList.add("show");
                button.disabled = false;
            }
        });
        const first = $("input:not([type=hidden]), select, textarea", form);
        if (first) setTimeout(() => first.focus(), 30);
        return form;
    }

    function confirmBox(title, message, submitText, onConfirm) {
        openModal({
            title,
            body: `<p style="font-size:14px;line-height:1.6">${message}</p>`,
            submitText,
            danger: true,
            onSubmit: () => onConfirm(),
        });
    }

    /**
     * Tạo mã tự động từ tên: bỏ dấu, viết hoa, khoảng trắng -> "-", bỏ chữ "CÀ PHÊ"/"CAFE" ở đầu.
     * VD "Cà phê Arabica Cầu Đất" -> "ARABICA-CAU-DAT". Server cũng tự tạo + chống trùng nếu để trống.
     */
    function autoCode(text) {
        return String(text || "")
            .normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/[đĐ]/g, "D")
            .toUpperCase()
            .replace(/^\s*(CA\s+PHE|CAFE|COFFEE)\s+/, "")
            .replace(/[^A-Z0-9]+/g, "-").replace(/^-+|-+$/g, "")
            .slice(0, 40).replace(/-+$/, "");
    }

    /**
     * Mã biến thể theo quy tắc (Kai chốt 10/12): <SP>-<giống><sơ chế>-<R><X>, VD "CD-BW-12".
     * SP = chữ đầu mỗi phần mã sản phẩm; giống = chữ đầu mỗi từ, giữ số (TR4 -> T4); sơ chế = chữ đầu;
     * R = mức rang (đếm từ 1 theo danh mục), X = độ xay (đếm từ 0: 0 nguyên hạt ... 3 xay mịn).
     * Cùng thuật toán với dao/minhpvth08530/VariantCodes.java. Chưa đủ thông tin -> "".
     */
    function initials(text, max) {
        return String(text || "")
            .normalize("NFD").replace(/[\u0300-\u036f]/g, "").replace(/[đĐ]/g, "D").toUpperCase()
            .split(/[^A-Z0-9]+/).filter(Boolean)
            .map((w) => w[0] + w.slice(1).replace(/[^0-9]/g, "")).join("").slice(0, max);
    }

    function ruleCode(productCode, v) {
        const rank = (list, id) => (state.lookups[list] || []).findIndex((x) => String(x.id) === String(id ?? ""));
        const r = rank("roastLevels", v.roastLevelId);
        const x = rank("grindSizes", v.grindSizeId);
        const sp = initials(productCode, 4);
        const attrs = initials(lookupName("varieties", v.varietyId), 3) + initials(lookupName("processes", v.processId), 1);
        if (!sp || !v.varietyId || !v.processId || r < 0 || x < 0) return "";
        return `${sp}-${attrs}-${r + 1}${x}`;
    }

    /** Ô mã tự điền theo ô tên cho đến khi người dùng tự sửa mã. */
    function bindAutoCode(form, nameField, codeField, build) {
        const name = $(`[name=${nameField}]`, form);
        const code = $(`[name=${codeField}]`, form);
        if (!name || !code) return;
        let touched = code.value.trim() !== "";
        code.addEventListener("input", () => { touched = code.value.trim() !== ""; });
        const fill = () => { if (!touched) code.value = (build ? build() : autoCode(name.value)); };
        name.addEventListener("input", fill);
        form.addEventListener("change", fill);
    }

    function formToObject(formData) {
        const data = {};
        for (const [key, value] of formData.entries()) {
            if (key in data) data[key] = [].concat(data[key], value);
            else data[key] = typeof value === "string" ? value.trim() : value;
        }
        return data;
    }

    // ------------------------------------------------------------------ sản phẩm (UC51–UC58)

    /** Nhãn việc cần xử lý của một sản phẩm (chỉ sản phẩm đang kinh doanh). */
    function productFlags(p) {
        if (p.holding) {
            return p.variantCount ? `<span class="flag flag-warn" title="Biến thể chờ chuyển sang đúng sản phẩm">${p.variantCount} chờ phân loại</span>` : "";
        }
        if (p.status !== "ACTIVE") return "";
        return [
            [p.outOfStockCount, "flag-bad", "hết hàng", "Biến thể đang KD có khối lượng đã hết hàng"],
            [p.lowStockCount, "flag-warn", "tồn thấp", "Biến thể đang KD có khối lượng dưới mức Báo khi còn ≤"],
            [p.unpricedLotCount, "flag-bad", "lô chưa giá", "Lô còn hàng, còn hạn bán nhưng chưa có giá: quầy không bán được"],
            [p.draftVariantCount, "flag-muted", "nháp", "Biến thể còn nháp, chưa mở bán"],
        ].filter(([n]) => n > 0)
            .map(([n, cls, label, title]) => `<span class="flag ${cls}" title="${title}">${n} ${label}</span>`).join("");
    }

    /** Dòng đếm: số biến thể quầy bán được thật / tổng biến thể, và tổng túi còn hạn. */
    function productCounts(p) {
        if (p.holding || p.status !== "ACTIVE") return `${p.variantCount} biến thể · ${p.quantityOnHand ?? 0} túi`;
        const none = p.activeVariantCount > 0 && !p.sellableVariantCount;
        return `<span class="${none ? "warn-text" : ""}" title="Biến thể quầy bán được: đang KD, có lô có giá, còn hàng, chưa tới hạn chặn bán">`
            + `<b>${p.sellableVariantCount}</b>/${p.variantCount} biến thể bán được</span> · ${p.quantityOnHand ?? 0} túi`;
    }

    /** Biến thể khớp từ khóa (khi tìm theo mã / giống / sơ chế / rang của biến thể). */
    function matchedVariants(p) {
        if (!p.matchedVariants || !p.matchedVariants.length) return "";
        return `<div class="matched">${p.matchedVariants.map((v) => `
            <button type="button" class="matched-variant" data-product="${p.productId}" data-variant="${v.variantId}"
                    title="Mở biến thể này"><span class="chip-code">${esc(v.variantCode)}</span> ${esc(v.variantName || "")}</button>`).join("")}
          </div>`;
    }

    async function loadProducts() {
        const list = $("#productList");
        if (!state.products || !state.products.length) {
            list.innerHTML = `<div class="empty loading">Đang tải...</div>`;
            $("#productCount").textContent = "";
        }
        try {
            state.products = await api("products", {
                params: { keyword: state.keyword, status: state.productStatus, sort: state.productSort },
            });
        } catch (e) {
            list.innerHTML = `<div class="empty error"><i class="bi bi-exclamation-triangle"></i> ${esc(e.message)}
                <div style="margin-top:10px"><button type="button" class="btn btn-sm" id="btnRetryProducts">Thử lại</button></div></div>`;
            $("#btnRetryProducts").onclick = () => loadProducts();
            return;
        }
        const normal = state.products.filter((p) => !p.holding).length;
        $("#productCount").textContent = `${normal} sản phẩm${state.productStatus === "ISSUE" ? " cần xử lý" : ""}`;
        if (!state.products.length) {
            list.innerHTML = `<div class="empty"><div class="big"><i class="bi bi-cup-hot"></i></div>${state.productStatus === "ISSUE" && !state.keyword
                ? "Không có sản phẩm nào cần xử lý" : "Không có sản phẩm phù hợp"}</div>`;
            return;
        }
        list.innerHTML = state.products.map((p) => `
            <div class="product-item ${p.productId === state.productId ? "selected" : ""} ${p.holding ? "holding" : ""}" data-id="${p.productId}">
              <div class="row"><span class="name">${p.holding ? '<i class="bi bi-inbox"></i> ' : ""}${esc(p.productName)}</span>
                ${p.holding ? '<span class="badge badge-DRAFT">Chờ phân loại</span>' : badge(p.status)}</div>
              <div class="code">${esc(p.productCode)}</div>
              <div class="counts">${productCounts(p)}</div>
              ${productFlags(p) ? `<div class="flags">${productFlags(p)}</div>` : ""}
              ${matchedVariants(p)}
            </div>`).join("");
        $$(".product-item", list).forEach((el) => {
            el.onclick = () => selectProduct(Number(el.dataset.id));
        });
        $$(".matched-variant", list).forEach((el) => {
            el.onclick = (e) => {
                e.stopPropagation();
                state.variantId = Number(el.dataset.variant);
                state.variant = null;
                state.tab = "info";
                selectProduct(Number(el.dataset.product), true);
            };
        });
    }

    async function selectProduct(productId, keepVariant = false) {
        state.productId = productId;
        if (!keepVariant) {
            state.variantId = null;
            state.variant = null;
            state.tab = "info";
        }
        $$(".product-item").forEach((el) =>
            el.classList.toggle("selected", Number(el.dataset.id) === productId));
        updateHash();
        await loadProductDetail();
    }

    async function loadProductDetail() {
        if (!state.productId) {
            renderMain();
            return;
        }
        if (!state.product || state.product.productId !== state.productId) {
            $("#mainPanel").innerHTML = `<div class="panel empty loading">Đang tải...</div>`;
        }
        try {
            const data = await api("products", { params: { id: state.productId } });
            state.product = data.product;
            state.variants = data.variants;
        } catch (e) {
            state.productId = null;
            state.product = null;
            toast(e.message, "error");
        }
        if (state.variantId && !state.variants.some((v) => v.variantId === state.variantId)) {
            state.variantId = null;
            state.variant = null;
        }
        if (state.variantId) await loadVariant(false);
        renderMain();
    }

    /** Thêm / sửa sản phẩm: Tên | Loài | Vùng trồng | Mã | Mô tả. Tên = "Cà phê + loài + vùng", mã = "LOÀI-VÙNG". */
    function productForm(product) {
        const editing = !!product;
        const lk = state.lookups;
        const holding = product?.productCode === "CHO-PHAN-LOAI";
        const req = holding ? "" : ' <span class="req">*</span>';
        const form = openModal({
            title: editing ? "Sửa sản phẩm" : "Thêm sản phẩm",
            submitText: editing ? "Lưu thay đổi" : "Thêm sản phẩm",
            body: `
              <div class="form-grid">
                <div class="field"><label>Loài cà phê${req}</label>
                  <select name="speciesId">${options(lk.species, product?.speciesId, "— Chọn —")}</select></div>
                <div class="field"><label>Vùng trồng${req}</label>
                  <select name="regionId">${options(lk.regions, product?.regionId, "— Chọn —")}</select></div>
                <div class="field"><label>Tên sản phẩm <span class="req">*</span></label>
                  <input name="productName" maxlength="200" required value="${esc(product?.productName)}"></div>
                <div class="field"><label>Mã sản phẩm</label>
                  <input name="productCode" maxlength="40" value="${esc(product?.productCode)}"></div>
                <div class="field full"><label>Mô tả</label>
                  <textarea name="description" placeholder="Giới thiệu ngắn hiển thị trên trang QR">${esc(product?.description)}</textarea></div>
              </div>`,
            onSubmit: async (formData) => {
                const fields = formToObject(formData);
                if (!holding && (!fields.speciesId || !fields.regionId)) throw new Error("Chọn loài cà phê và vùng trồng");
                if (editing) fields.id = product.productId;
                const result = await post("products", editing ? "update" : "create", fields);
                await loadProducts();
                await selectProduct(editing ? product.productId : result.id, editing);
                return result;
            },
        });
        // Tên / mã tự tạo từ loài + vùng; người dùng sửa tay thì giữ nguyên
        const nameInput = $("[name=productName]", form);
        const codeInput = $("[name=productCode]", form);
        let nameTouched = editing, codeTouched = editing;
        nameInput.addEventListener("input", () => { nameTouched = nameInput.value.trim() !== ""; });
        codeInput.addEventListener("input", () => { codeTouched = codeInput.value.trim() !== ""; });
        const autoFill = () => {
            const species = lookupName("species", $("[name=speciesId]", form).value);
            const region = lookupName("regions", $("[name=regionId]", form).value);
            const name = ["Cà phê", species, region].filter(Boolean).join(" ");
            if (!nameTouched && species && region) nameInput.value = name;
            if (!codeTouched && species && region) codeInput.value = autoCode(`${species} ${region}`);
        };
        $("[name=speciesId]", form).addEventListener("change", autoFill);
        $("[name=regionId]", form).addEventListener("change", autoFill);
    }

    function deleteProduct() {
        const p = state.product;
        confirmBox("Xóa sản phẩm", `Xóa sản phẩm <b>${esc(p.productName)}</b>? Chỉ xóa được khi sản phẩm chưa có biến thể.`,
            "Xóa sản phẩm", async () => {
                const result = await post("products", "delete", { id: p.productId });
                state.productId = null;
                state.product = null;
                updateHash();
                await loadProducts();
                renderMain();
                return result;
            });
    }

    function toggleProduct() {
        const p = state.product;
        if (p.status === "ACTIVE") {
            confirmBox("Ngừng kinh doanh sản phẩm",
                `Ngừng kinh doanh <b>${esc(p.productName)}</b>? Toàn bộ biến thể của sản phẩm cũng ngừng bán. Tồn kho và lịch sử bán vẫn giữ nguyên.`,
                "Ngừng kinh doanh", async () => {
                    const result = await post("products", "deactivate", { id: p.productId });
                    await refreshAll();
                    return result;
                });
        } else {
            run(async () => {
                const result = await post("products", "activate", { id: p.productId });
                await refreshAll();
                return result;
            });
        }
    }

    async function refreshAll() {
        await loadProducts();
        await loadProductDetail();
    }

    // ------------------------------------------------------------------ biến thể (UC59–UC71)

    async function loadVariant(render = true) {
        try {
            const [variant, lots, weightStock, flavorEstimate] = await Promise.all([
                api("variants", { params: { id: state.variantId } }),
                api("variants", { params: { lotsOf: state.variantId } }),
                api("variants", { params: { weightStockOf: state.variantId } }),
                api("variants", { params: { flavorEstimateOf: state.variantId } }).catch(() => null),   // 12/12
            ]);
            state.variant = variant;
            state.lots = lots;
            state.weightStock = weightStock;
            state.flavorEstimate = flavorEstimate;
        } catch (e) {
            toast(e.message, "error");
            state.variantId = null;
            state.variant = null;
            state.lots = [];
        }
        if (render) renderMain();
    }

    async function selectVariant(variantId) {
        state.variantId = variantId;
        state.tab = state.variant && state.variant.variantId === variantId ? state.tab : "info";
        updateHash();
        await loadVariant();
        const panel = $("#variantPanel");
        if (panel) panel.scrollIntoView({ behavior: "smooth", block: "start" });
    }

    async function afterVariantChange() {
        await loadProducts();
        await loadProductDetail();
    }

    /**
     * UC60 - Thêm biến thể (luồng đã chốt):
     * sản phẩm truyền ngầm; NCC chỉ để lọc gợi ý; tên tự điền bằng tên sản phẩm;
     * tên hiển thị + dòng mô tả tự tính; mã tự sinh từ tên hiển thị; tồn tối thiểu theo khối lượng.
     */
    function variantCreateForm() {
        const lk = state.lookups;
        const p = state.product;
        const form = openModal({
            title: "Thêm biến thể",
            submitText: "Thêm biến thể",
            wide: true,
            body: `
              <div class="callout">Thêm vào sản phẩm <b>${esc(p.productName)}</b>${p.regionName ? ` (vùng ${esc(p.regionName)})` : ""}.
                Chọn đủ giống, sơ chế, mức rang và độ xay thì biến thể được mở bán ngay${p.status !== "ACTIVE" ? " <i>(sản phẩm đang ngừng kinh doanh nên sẽ lưu nháp)</i>" : ""};
                thiếu thì lưu <b>nháp</b>. Khối lượng, giá bán và tồn tối thiểu theo từng lô khi nhập kho.</div>
              <div class="form-grid">
                <div class="field full"><label>Nhà cung cấp <span class="muted small">(tùy chọn — chỉ để lọc gợi ý)</span></label>
                  <select name="supplierId" data-nosend>${options(lk.suppliers, null, "— Tất cả —")}</select>
                  <span class="hint" id="supplierHint"></span></div>
                ${VATTRS.concat(PACK_ATTRS).map((a) => `
                  <div class="field"><label>${a.label}</label>
                    <select name="${a.key}"></select></div>`).join("")}
                <div class="field"><label>Tên gốc <span class="req">*</span></label>
                  <input name="baseName" maxlength="200" value="${esc(p.productName)}"></div>
                <div class="field"><label>Mã biến thể</label>
                  <input name="variantCode" maxlength="40">
                  <span class="hint">Để trống = mã theo quy tắc, VD CD-BW-12 (rang 1-4, xay 0 nguyên hạt … 3 mịn)</span></div>
                <div class="field full" style="border:1px dashed #d9b98f;background:#fffaf3;border-radius:10px;padding:10px 14px">
                  <label>Tên biến thể sẽ lưu <span class="muted small">(POS, hóa đơn, kho, báo cáo hiện đúng tên này)</span></label>
                  <div id="pvName" style="font-size:17px;font-weight:700"></div>
                  <div class="muted small" id="pvSub"></div>
                  <div class="muted small" id="pvStatus" style="margin-top:4px"></div></div>
                <div class="field full" id="altWarn"></div>
              </div>`,
            onSubmit: async (formData) => {
                const fields = formToObject(formData);
                delete fields.supplierId;
                delete fields.baseName;
                fields.productId = state.productId;
                fields.variantName = storedName(current());
                if (!fields.variantName) throw new Error("Tên gốc không được để trống");
                if (!codeTouched) fields.variantCode = "";   // server sinh mã theo quy tắc CD-BW-12, trùng thì thêm -2, -3
                const result = await post("variants", "create", fields);
                state.variantId = result.id;
                state.tab = "info";
                updateHash();
                await afterVariantChange();
                return result;
            },
        });
        const field = (name) => $(`[name=${name}]`, form);
        let codeTouched = false;
        let allowed = null;   // giá trị gợi ý theo NCC; null = hiện tất cả

        const storedName = (v) => composeName(v.baseName, lookupName("varieties", v.varietyId),
                lookupName("processes", v.processId));
        const current = () => {
            const v = { baseName: field("baseName").value.trim(), regionId: p.regionId };
            VATTRS.concat(PACK_ATTRS).forEach((a) => { v[a.key] = field(a.key).value || null; });
            return v;
        };
        const refresh = () => {
            const v = current();
            $("#pvName", form).textContent = storedName(v) || "—";
            $("#pvSub", form).textContent = subLine(v) || "(chưa đủ thông tin)";
            if (!codeTouched) field("variantCode").value = ruleCode(p.productCode, v) || autoCode(storedName(v));
            const ready = VATTRS.concat(PACK_ATTRS).every((a) => v[a.key]) && p.regionId && p.status === "ACTIVE";
            $("#pvStatus", form).innerHTML = `Khi lưu: ${badge(ready ? "ACTIVE" : "DRAFT")}`;
            checkAltitude(v.varietyId);
        };
        // 12/12 Cảnh báo lệch độ cao: giống (hoặc loài) có khoảng độ cao phù hợp, vùng của sản phẩm nằm ngoài -> nhắc (không chặn)
        let lastAltKey = null;
        const checkAltitude = async (varietyId) => {
            const key = varietyId + "/" + p.regionId;
            if (key === lastAltKey) return;
            lastAltKey = key;
            const box = $("#altWarn", form);
            box.innerHTML = "";
            if (!varietyId || !p.regionId) return;
            try {
                const res = await fetch(`${API}/danh-muc/thu-tinh?varietyId=${encodeURIComponent(varietyId)}&regionId=${encodeURIComponent(p.regionId)}`);
                const data = await res.json();
                if (lastAltKey === key && data.altitudeWarning) {
                    box.innerHTML = `<div class="callout"><i class="bi bi-exclamation-triangle"></i> ${esc(data.altitudeWarning)}</div>`;
                }
            } catch (err) { /* chỉ là nhắc nhở, lỗi mạng thì bỏ qua */ }
        };
        // Giống: chỉ giống thuộc loài của sản phẩm; giống / sơ chế / rang / độ xay lọc thêm theo NCC
        const fillAttrs = () => {
            VATTRS.concat(PACK_ATTRS).forEach((a) => {
                const select = field(a.key);
                const ids = allowed ? new Set(allowed[a.allowKey] || []) : null;
                const base = a.key === "varietyId" ? varietiesFor(p) : (lk[a.list] || []);
                const list = ids ? base.filter((x) => ids.has(Number(x.id))) : base;
                const keep = select.value && list.some((x) => String(x.id) === select.value) ? select.value : null;
                select.innerHTML = options(list, keep, "— Chọn —");   // giá trị không còn -> về "Chọn"
            });
        };

        field("supplierId").addEventListener("change", async (e) => {
            const id = e.target.value;
            const hint = $("#supplierHint", form);
            allowed = null;
            hint.textContent = "";
            if (id) {
                try {
                    const data = await api("variants", { params: { supplierAttrs: id } });
                    if (data.count > 0) {
                        allowed = data;
                        hint.textContent = `Đang lọc theo ${data.count} biến thể nhà cung cấp này đã cung cấp.`;
                    } else {
                        hint.textContent = "Nhà cung cấp này chưa có mã hàng nào → hiện tất cả giá trị.";
                    }
                } catch (err) {
                    toast(err.message, "error");
                }
            }
            fillAttrs();
            refresh();
        });
        field("variantCode").addEventListener("input", (e) => { codeTouched = e.target.value.trim() !== ""; });
        form.addEventListener("input", refresh);
        form.addEventListener("change", refresh);
        fillAttrs();
        refresh();
    }

    function variantEditForm() {
        const v = state.variant;
        const locked = !!v.traded;
        const form = openModal({
            title: "Sửa biến thể",
            submitText: "Lưu thay đổi",
            body: `
              ${locked ? `<div class="callout">${LOCK_NOTE}</div>` : ""}
              <div class="form-grid">
                <div class="field"><label>Mã biến thể</label>
                  <input name="variantCode" maxlength="40" value="${esc(v.variantCode)}">
                  <span class="hint">Xóa trống = mã theo quy tắc${ruleCode(productCodeOf(v.productId), v) ? ` (${esc(ruleCode(productCodeOf(v.productId), v))})` : ""}</span></div>
                <div class="field"><label>Tên biến thể <span class="req">*</span></label>
                  <input name="variantName" maxlength="200" value="${esc(v.variantName)}">
                  <div id="nameWarn"></div></div>
                <div class="field full"><label>Thuộc sản phẩm</label>
                  <select name="productId">${state.products.map((p) =>
                      `<option value="${p.productId}" ${p.productId === v.productId ? "selected" : ""}>${esc(p.productName)} (${esc(p.productCode)})</option>`).join("")}</select></div>
                ${packFields(v, { required: v.status !== "DRAFT", locked })}
              </div>`,
            onSubmit: async (formData) => {
                const fields = keepLocked(formToObject(formData), v);
                if (v.status !== "DRAFT" && !fields.grindSizeId) {
                    throw new Error("Biến thể đang bán phải có độ xay");
                }
                fields.id = v.variantId;
                const result = await post("variants", "update", fields);
                state.productId = Number(fields.productId) || state.productId;
                updateHash();
                await afterVariantChange();
                return result;
            },
        });
        // Cảnh báo tên không khớp giống / sơ chế + nút sinh lại
        const nameInput = $("[name=variantName]", form);
        const warn = () => {
            const name = nameInput.value;
            const ok = !(varietyOf(v) || processOf(v)) || isAutoName(name, varietyOf(v), processOf(v));
            $("#nameWarn", form).innerHTML = ok ? "" : `<div class="callout" style="margin-top:6px"><i class="bi bi-exclamation-triangle"></i> Tên không còn khớp giống / sơ chế
                (${esc([varietyOf(v), processOf(v)].filter(Boolean).join(" "))}).
                <button type="button" class="btn btn-sm" id="regenName">Sinh lại tên</button></div>`;
            const btn = $("#regenName", form);
            if (btn) btn.onclick = () => {
                nameInput.value = composeName(stripAttrs(nameInput.value), varietyOf(v), processOf(v));
                warn();
            };
        };
        nameInput.addEventListener("input", warn);
        warn();
    }

    function completeDraftForm() {
        const v = state.variant;
        const lk = state.lookups;
        const draftName = (base, varietyId, processId) =>
            composeName(base, lookupName("varieties", varietyId), lookupName("processes", processId));
        // Biến thể nháp do nhập kho tạo đã có giao dịch: ô đã có giá trị thì khóa, ô trống vẫn điền được
        const lockOf = (key) => (v.traded && v[key] != null ? "disabled" : "");
        const form = openModal({
            title: "Hoàn thiện biến thể nháp",
            submitText: "Hoàn thiện",
            wide: true,
            body: `
              <div class="callout">Biến thể nháp thường do phiên nhập kho tự tạo. Bổ sung đủ thông tin
                bên dưới rồi bấm <b>Kích hoạt</b> để mở bán.${v.traded ? " Biến thể đã có phiếu nhập nên các ô đã có giá trị bị khóa." : ""}</div>
              <div class="form-grid">
                <div class="field full"><label>Tên gốc <span class="req">*</span></label>
                  <input name="baseName" maxlength="200" value="${esc(stripAttrs(v.variantName))}">
                  <div class="muted small">Tên sẽ lưu: <b id="pvDraftName"></b></div></div>
                <div class="field"><label>Thuộc sản phẩm <span class="req">*</span></label>
                  <select name="productId">${state.products.map((p) =>
                      `<option value="${p.productId}" ${p.productId === v.productId ? "selected" : ""}>${esc(p.productName)} (${esc(p.productCode)})</option>`).join("")}</select></div>
                <div class="field"><label>Mã biến thể</label>
                  <input name="variantCode" maxlength="40" value="${/^(VAR_)?DRAFT/i.test(v.variantCode) ? "" : esc(v.variantCode)}">
                  <span class="hint">Để trống = mã theo quy tắc: <b id="pvDraftCode"></b></span></div>
                ${VATTRS.map((a) => `
                  <div class="field"><label>${a.label} <span class="req">*</span></label>
                    <select name="${a.key}" ${lockOf(a.key)}>${options(a.key === "varietyId"
                        ? varietiesFor(state.products.find((x) => x.productId === v.productId)) : lk[a.list], v[a.key], "— Chọn —")}</select></div>`).join("")}
                ${packFields(v, { required: true, locked: v.traded && v.grindSizeId != null })}
              </div>`,
            onSubmit: async (formData) => {
                const fields = keepLocked(formToObject(formData), v);
                const missing = VATTRS.concat(PACK_ATTRS).filter((a) => !fields[a.key]).map((a) => a.label.toLowerCase());
                if (missing.length) throw new Error("Chưa chọn " + missing.join(", "));
                fields.id = v.variantId;
                fields.variantName = draftName(fields.baseName, fields.varietyId, fields.processId);
                delete fields.baseName;
                if (!fields.variantName) throw new Error("Tên gốc không được để trống");
                if (!fields.variantCode) fields.variantCode = "";   // server sinh mã từ tên
                const result = await post("variants", "complete", fields);
                state.productId = Number(fields.productId) || state.productId;
                updateHash();
                await afterVariantChange();
                return result;
            },
        });
        // Đổi sản phẩm -> ô Giống chỉ còn giống thuộc loài của sản phẩm mới
        const productSelect = $("[name=productId]", form);
        const varietySelect = $("[name=varietyId]", form);
        productSelect.addEventListener("change", () => {
            if (varietySelect.disabled) return;
            const list = varietiesFor(state.products.find((x) => x.productId === Number(productSelect.value)));
            const keep = list.some((x) => String(x.id) === varietySelect.value) ? varietySelect.value : null;
            varietySelect.innerHTML = options(list, keep, "— Chọn —");
        });
        const preview = () => {
            const val = (k) => $(`[name=${k}]`, form).value || v[k];
            $("#pvDraftName", form).textContent =
                draftName($("[name=baseName]", form).value, val("varietyId"), val("processId")) || "—";
            const draft = {};
            ["varietyId", "processId", "roastLevelId", "grindSizeId"].forEach((k) => { draft[k] = val(k); });
            $("#pvDraftCode", form).textContent =
                ruleCode(productCodeOf(Number(productSelect.value)), draft) || "(chọn đủ giống, sơ chế, rang, xay)";
        };
        form.addEventListener("input", preview);
        form.addEventListener("change", preview);
        preview();
    }

    function productCodeOf(productId) {
        const p = (state.products || []).find((x) => x.productId === Number(productId));
        return p ? p.productCode : "";
    }

    function regenPreview(v) {
        return composeName(stripAttrs(v.variantName), varietyOf(v), processOf(v));
    }

    /** Sinh lại tên = tên gốc + giống + sơ chế hiện tại; các trường khác gửi lại nguyên giá trị. */
    function regenName() {
        const v = state.variant;
        run(async () => {
            const result = await post("variants", "update", {
                id: v.variantId, variantName: regenPreview(v), variantCode: v.variantCode,
                productId: v.productId, grindSizeId: v.grindSizeId,
            });
            await afterVariantChange();
            return result;
        }, "Đã sinh lại tên biến thể");
    }

    function activateVariant() {
        run(async () => {
            const result = await post("variants", "activate", { id: state.variantId });
            await afterVariantChange();
            return result;
        });
    }

    /**
     * 12/12 Thêm dạng khác: cùng loại cà phê (giống, sơ chế, mức rang, vùng) bán ở dạng nguyên hạt / cỡ xay khác.
     * Máy chủ chép tên, điểm vị, nốt hương; cách pha chỉ giữ cái hợp cỡ xay mới. Khối lượng vẫn nhập theo lô.
     */
    function addFormVariant() {
        const v = state.variant;
        const forms = (state.lookups.grindSizes || []).filter((g) => Number(g.id) !== Number(v.grindSizeId));
        openModal({
            title: "Thêm dạng khác",
            body: `<p style="font-size:14px;line-height:1.6">Tạo biến thể mới của <b>${esc(fullName(v))}</b>
                     (hiện là <b>${esc(v.grindName || "chưa có độ xay")}</b>). Giữ nguyên giống, sơ chế, mức rang,
                     điểm vị và nốt hương. Cách pha chỉ giữ cái hợp dạng mới.</p>
                   <div class="field"><label>Dạng mới</label>
                     <select name="grindSizeId" required>${options(forms, null, "— Chọn —")}</select></div>`,
            submitText: "Thêm dạng",
            onSubmit: async (data) => {
                if (!data.get("grindSizeId")) throw new Error("Chọn dạng nguyên hạt hoặc cỡ xay");
                const result = await post("variants", "addForm", { id: v.variantId, grindSizeId: data.get("grindSizeId") });
                state.variantId = result.id;
                updateHash();
                await afterVariantChange();
                return result;
            },
        });
    }

    /**
     * 12/12 Thành phần blend: biến thể phối trộn nhiều nguồn (vùng, giống, sơ chế, %), tổng 100%.
     * Không có dòng nào = cà phê đơn nguồn. Hiện trên trang QR của lô cho khách.
     */
    async function blendForm() {
        const v = state.variant;
        let parts = [];
        try {
            parts = await api("variants", { params: { blendOf: v.variantId } });
        } catch (e) {
            toast(e.message, "error");
            return;
        }
        const row = (p = {}) => `
            <div class="blend-row" style="display:grid;grid-template-columns:1.3fr 1fr 1fr 90px 1fr 36px;gap:6px;margin-bottom:6px">
              <select name="regionId">${options(state.lookups.regions, p.regionId, "Vùng trồng")}</select>
              <select name="varietyId">${options(state.lookups.varieties, p.varietyId, "Giống")}</select>
              <select name="processId">${options(state.lookups.processes, p.processId, "Sơ chế")}</select>
              <input type="number" name="percent" min="1" max="100" step="0.5" placeholder="%" value="${p.percent ?? ""}" class="num" />
              <input type="text" name="note" maxlength="150" placeholder="Ghi chú" value="${esc(p.note || "")}" />
              <button type="button" class="btn btn-sm" data-del-blend title="Bỏ dòng">×</button>
            </div>`;
        const form = openModal({
            title: "Thành phần blend",
            wide: true,
            body: `<p style="font-size:14px;line-height:1.6">Cà phê <b>${esc(fullName(v))}</b> phối trộn từ những nguồn nào.
                     Tổng tỉ lệ phải bằng 100%. Để trống hết nếu là cà phê đơn nguồn.</p>
                   <div id="blendRows">${parts.map(row).join("")}</div>
                   <div style="display:flex;justify-content:space-between;align-items:center;margin-top:6px">
                     <button type="button" class="btn btn-sm" id="blendAdd">+ Thêm thành phần</button>
                     <b id="blendTotal" style="font-variant-numeric:tabular-nums"></b>
                   </div>`,
            submitText: "Lưu thành phần",
            onSubmit: async (data) => post("variants", "blend", {
                id: v.variantId,
                regionId: data.getAll("regionId"), varietyId: data.getAll("varietyId"),
                processId: data.getAll("processId"), percent: data.getAll("percent"), note: data.getAll("note"),
            }),
        });
        const rowsBox = form.querySelector("#blendRows");
        const total = () => {
            const rows = form.querySelectorAll(".blend-row");
            const sum = [...form.querySelectorAll("[name=percent]")].reduce((n, i) => n + (Number(i.value) || 0), 0);
            const box = form.querySelector("#blendTotal");
            box.textContent = rows.length ? "Tổng " + sum + "%" : "Đơn nguồn";
            box.style.color = !rows.length || sum === 100 ? "" : "var(--c-bad)";
        };
        form.querySelector("#blendAdd").onclick = () => {
            rowsBox.insertAdjacentHTML("beforeend", row());
            if (form.querySelectorAll(".blend-row").length === 1) rowsBox.insertAdjacentHTML("beforeend", row());
            total();
        };
        rowsBox.addEventListener("click", (e) => {
            const del = e.target.closest("[data-del-blend]");
            if (del) { del.parentElement.outerHTML = ""; total(); }
        });
        rowsBox.addEventListener("input", total);
        total();
    }

    function deactivateVariant() {
        const v = state.variant;
        confirmBox("Ngừng kinh doanh biến thể",
            `Ngừng kinh doanh <b>${esc(fullName(v))}</b>? Quầy sẽ không bán được loại túi này; tồn kho, lô và lịch sử giá vẫn giữ.`,
            "Ngừng kinh doanh", async () => {
                const result = await post("variants", "deactivate", { id: v.variantId });
                await afterVariantChange();
                return result;
            });
    }

    function deleteVariant() {
        const v = state.variant;
        confirmBox("Xóa biến thể",
            `Xóa <b>${esc(fullName(v))}</b> cùng ảnh, nốt hương và phương pháp pha? Chỉ xóa được khi biến thể chưa có phiếu nhập / hóa đơn.`,
            "Xóa biến thể", async () => {
                const result = await post("variants", "delete", { id: v.variantId });
                state.variantId = null;
                state.variant = null;
                updateHash();
                await afterVariantChange();
                return result;
            });
    }

    async function assignAttribute(attr, valueId, select) {
        if (!valueId) return;
        select.disabled = true;
        await run(async () => {
            const result = await post("variants", "assign", {
                id: state.variantId, field: attr.field, valueId,
            });
            await afterVariantChange();
            return result;
        });
        select.disabled = false;
    }

    // ------------------------------------------------------------------ lô & giá bán theo lô

    // 4 lý do + "Khác" — trùng danh sách LotPriceDAO.REASONS phía server
    const PRICE_REASONS = ["Giá nhập thay đổi", "Giảm giá để xả hàng tồn kho", "Lô cận hạn sử dụng",
        "Chi phí vận chuyển tăng", "Khác"];

    /** "yyyy-MM-ddTHH:mm" theo giờ máy (giờ Việt Nam) cho ô datetime-local. */
    function localInputValue(date) {
        const pad = (n) => String(n).padStart(2, "0");
        return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${pad(date.getHours())}:${pad(date.getMinutes())}`;
    }

    function lotPriceForm(lot) {
        const v = state.variant;
        const now = new Date();
        const form = openModal({
            title: `Đổi giá bán — lô ${lot.lotCode}`,
            submitText: "Cập nhật giá",
            body: `
              <div class="callout">${esc(fullName(v))} · giá hiện tại của lô: <b>${money(lot.salePrice)}</b>.
                ${lot.unitCost != null ? `<br>Giá vốn (giá nhập 1 ${esc(lot.unit || "đơn vị")}): <b>${money(lot.unitCost)}</b>. Giá bán không được thấp hơn giá vốn.` : ""}
                Giá cũ được lưu trong lịch sử, không ghi đè.
                ${lot.pendingPrice != null ? `<br>Đang có giá hẹn giờ: <b>${money(lot.pendingPrice)}</b> từ ${dateTime(lot.pendingAt)}.` : ""}</div>
              <div class="form-grid">
                <div class="field"><label>Giá mới (đồng) <span class="req">*</span></label>
                  <input name="salePrice" type="number" min="0" step="1000" value="${esc(lot.salePrice ?? "")}"></div>
                <div class="field"><label>Lý do đổi giá <span class="req">*</span></label>
                  <select name="reason"><option value="">— Chọn lý do —</option>
                    ${PRICE_REASONS.map((r) => `<option>${esc(r)}</option>`).join("")}</select></div>
                <div class="field"><label>Thời điểm áp dụng</label>
                  <div class="seg" style="margin-bottom:6px">
                    <button type="button" data-when="now" class="active">Áp dụng ngay</button>
                    <button type="button" data-when="later">Hẹn ngày giờ</button></div>
                  <input name="effectiveAt" type="datetime-local" min="${localInputValue(now)}"
                    value="${localInputValue(new Date(now.getTime() + 60 * 60 * 1000))}" disabled style="display:none">
                  <span class="hint" id="whenHint">Giá mới có hiệu lực ngay khi bấm Cập nhật.</span></div>
                <div class="field full"><label>Ghi chú <span class="req" id="noteReq" style="display:none">*</span></label>
                  <input name="note" maxlength="480" placeholder="VD: Tăng giá vụ mới"></div>
              </div>`,
            onSubmit: async (formData) => {
                const fields = formToObject(formData);
                if (!fields.reason) throw new Error("Chọn lý do đổi giá");
                if (lot.unitCost != null && Number(fields.salePrice) < Number(lot.unitCost)) {
                    throw new Error(`Giá bán không được thấp hơn giá vốn ${money(lot.unitCost)}`);
                }
                if (fields.reason === "Khác" && !fields.note) throw new Error("Lý do \"Khác\" cần ghi chú cụ thể");
                if (later) {
                    if (!fields.effectiveAt) throw new Error("Chọn ngày giờ áp dụng");
                    if (new Date(fields.effectiveAt) <= new Date()) throw new Error("Ngày giờ hẹn phải ở tương lai");
                } else {
                    delete fields.effectiveAt;
                }
                fields.id = lot.lotId;
                const result = await post("variants", "lotPrice", fields);
                await afterVariantChange();
                return result;
            },
        });
        let later = false;
        const at = $("[name=effectiveAt]", form);
        $$("[data-when]", form).forEach((btn) => {
            btn.onclick = () => {
                later = btn.dataset.when === "later";
                $$("[data-when]", form).forEach((b) => b.classList.toggle("active", b === btn));
                at.disabled = !later;
                at.style.display = later ? "" : "none";
                $("#whenHint", form).textContent = later
                    ? "Giá hiện tại giữ nguyên tới giờ hẹn, sau đó hệ thống tự đổi (trễ tối đa ~1 phút). Có thể hủy trong Lịch sử."
                    : "Giá mới có hiệu lực ngay khi bấm Cập nhật.";
            };
        });
        $("[name=reason]", form).addEventListener("change", (e) => {
            $("#noteReq", form).style.display = e.target.value === "Khác" ? "" : "none";
        });
    }

    const PRICE_STATUS = {
        SCHEDULED: '<span class="badge badge-DRAFT">Hẹn giờ</span>',
        CURRENT: '<span class="badge badge-ACTIVE">Đang áp dụng</span>',
        REPLACED: '<span class="badge badge-INACTIVE">Đã thay</span>',
    };

    async function lotPriceHistory(lot) {
        let rows;
        try {
            rows = await api("variants", { params: { lotHistoryOf: lot.lotId } });
        } catch (e) {
            toast(e.message, "error");
            return;
        }
        const form = openModal({
            title: `Lịch sử giá bán — lô ${lot.lotCode}`,
            wide: true,
            body: rows.length ? `
              <div class="table-wrap"><table class="grid">
                <thead><tr><th>Áp dụng từ</th><th class="num">Giá bán</th><th>Trạng thái</th><th>Lý do</th><th>Ghi chú</th><th>Người đổi</th><th></th></tr></thead>
                <tbody>${rows.map((h) => `
                  <tr><td class="nowrap">${dateTime(h.changedAt)}</td>
                    <td class="num"><b>${money(h.salePrice)}</b></td>
                    <td>${PRICE_STATUS[h.status] || ""}${h.scheduled && h.status !== "SCHEDULED" ? ' <span class="muted small">(đã hẹn)</span>' : ""}</td>
                    <td>${esc(h.reason || "—")}</td>
                    <td>${esc(h.note || "")}</td>
                    <td>${esc(h.changedByName || "Hệ thống")}</td>
                    <td>${h.status === "SCHEDULED" ? `<button type="button" class="btn-link" data-cancel="${h.lotPriceId}">Hủy hẹn</button>` : ""}</td></tr>`).join("")}
                </tbody></table></div>`
              : '<div class="empty">Lô chưa có lịch sử giá.</div>',
        });
        $$("[data-cancel]", form).forEach((btn) => {
            btn.onclick = async () => {
                btn.disabled = true;
                try {
                    const result = await post("variants", "lotPriceCancel", { id: btn.dataset.cancel });
                    toast(result.message || "Đã hủy giá hẹn giờ");
                    await afterVariantChange();
                    lotPriceHistory(lot);
                } catch (e) {
                    toast(e.message, "error");
                    btn.disabled = false;
                }
            };
        });
    }

    // ------------------------------------------------------------------ ảnh (UC72–UC73)

    async function uploadImages(files) {
        for (const file of files) {
            if (file.size > 5 * 1024 * 1024) {
                toast(`${file.name}: ảnh tối đa 5 MB`, "error");
                continue;
            }
            await run(() => api("variant-images", {
                params: { variantId: state.variantId },
                body: file,
                contentType: file.type || "application/octet-stream",
            }));
        }
        await loadVariant();
    }

    function deleteImage(image) {
        confirmBox("Xóa ảnh", "Xóa ảnh này khỏi biến thể?", "Xóa ảnh", async () => {
            const result = await post("variant-images", "delete", { id: image.imageId });
            await loadVariant();
            return result;
        });
    }

    // ------------------------------------------------------------------ render

    function renderMain() {
        const main = $("#mainPanel");
        if (!state.product) {
            main.innerHTML = `<div class="panel empty"><div class="big"><i class="bi bi-cup-hot"></i></div>
                Chọn một sản phẩm bên trái để xem biến thể, lô và giá bán,<br>hoặc bấm <b>+ Thêm sản phẩm</b>.</div>`;
            return;
        }
        main.innerHTML = renderProductHead() + renderVariantTable() + (state.variant ? renderVariantPanel() : "");
        bindMain();
    }

    /** "250:235000,500:410000" -> [{w:250, price:235000}, ...] (giá quầy đang bán theo khối lượng). */
    function pricesByWeight(v) {
        if (!v.priceByWeight) return [];
        return v.priceByWeight.split(",").map((part) => {
            const [w, price] = part.split(":");
            return { w: Number(w), price: Number(price) };
        });
    }

    /** Giá quầy đang bán: một dòng mỗi khối lượng; không có lô bán được thì "—". */
    function priceCell(v, sep = "<br>") {
        const list = pricesByWeight(v);
        if (!list.length) {
            return v.currentPrice != null ? money(v.currentPrice) : '<span class="muted">—</span>';
        }
        return list.map((x) => `<span class="muted small">${weightLabel(x.w)}</span> ${money(x.price)}`).join(sep);
    }

    function renderProductHead() {
        const p = state.product;
        return `
          <div class="panel product-head">
            <div>
              <h2>${esc(p.productName)} ${badge(p.status)}</h2>
              <div class="meta"><span class="chip-code">${esc(p.productCode)}</span>
                ${p.speciesName || p.regionName ? `<span>${esc([p.speciesName, p.regionName].filter(Boolean).join(" · "))}</span>` : ""}
                <span>Tạo lúc ${dateTime(p.createdAt)}</span>
                <a class="link" href="../../qr.html" title="Xem / in mã QR của sản phẩm"><i class="bi bi-qr-code"></i> Xem QR</a></div>
              ${p.description ? `<div class="desc">${esc(p.description)}</div>` : ""}
              <div class="stats">
                <div class="stat"><b>${p.variantCount}</b><span>biến thể</span></div>
                <div class="stat"><b>${p.activeVariantCount}</b><span>đang KD</span></div>
                <div class="stat" title="Đang KD, có lô có giá, còn hàng, chưa tới hạn chặn bán"><b>${p.sellableVariantCount ?? 0}</b><span>quầy bán được</span></div>
              </div>
            </div>
            <div class="actions">
              <button class="btn" data-act="edit-product">Sửa</button>
              ${p.status === "ACTIVE"
                ? '<button class="btn btn-danger" data-act="toggle-product">Ngừng kinh doanh</button>'
                : '<button class="btn btn-success" data-act="toggle-product">Kinh doanh lại</button>'}
              <button class="btn btn-danger" data-act="delete-product">Xóa</button>
            </div>
          </div>`;
    }

    function renderVariantTable() {
        const list = state.variantStatus
            ? state.variants.filter((v) => v.status === state.variantStatus) : state.variants;
        const seg = [["", "Tất cả"], ["DRAFT", "Nháp"], ["ACTIVE", "Đang KD"], ["INACTIVE", "Ngừng KD"]]
            .map(([value, label]) => `<button type="button" data-vstatus="${value}" class="${state.variantStatus === value ? "active" : ""}">${label}</button>`).join("");
        const rows = list.map((v) => {
            const sub = subLine(v);
            return `
            <tr class="clickable ${v.variantId === state.variantId ? "selected" : ""}" data-variant="${v.variantId}">
              <td><b>${esc(fullName(v))}</b>
                <div class="muted small">${sub ? esc(sub) : "Chưa đủ thông tin rang / độ xay"}</div>
                ${nameMismatch(v) ? '<div class="small" style="color:#b26a00"><i class="bi bi-exclamation-triangle"></i> tên không khớp giống / sơ chế</div>' : ""}</td>
              <td class="nowrap"><span class="chip-code">${esc(v.variantCode)}</span></td>
              <td class="num nowrap">${stockBadge(v)}<b>${esc(v.quantityOnHand ?? 0)}</b></td>
              <td class="num nowrap">${priceCell(v)}</td>
              <td class="nowrap">${badge(v.status)}</td>
            </tr>`;
        }).join("");
        return `
          <div class="panel">
            <div class="section-head">
              <div class="left"><h3>Biến thể</h3><div class="seg">${seg}</div></div>
              <button class="btn btn-primary btn-sm" data-act="add-variant" ${state.product.status !== "ACTIVE" ? "disabled title='Sản phẩm đã ngừng kinh doanh'" : ""}>+ Thêm biến thể</button>
            </div>
            ${list.length ? `
              <div class="table-wrap"><table class="grid grid-compact">
                <thead><tr><th>Biến thể <span class="muted small">(vùng · rang · độ xay)</span></th><th>Mã</th><th class="num" title="Tổng túi còn bán được (mọi khối lượng); chi tiết ở tab Lô &amp; giá bán">Tồn</th><th class="num" title="Giá quầy đang bán theo từng khối lượng: lô còn hàng, có giá, chưa tới hạn chặn bán, hạn sớm nhất bán trước">Giá bán</th><th>Trạng thái</th></tr></thead>
                <tbody>${rows}</tbody></table></div>`
            : `<div class="empty">Chưa có biến thể${state.variantStatus ? " ở trạng thái này" : ""}.</div>`}
          </div>`;
    }

    function renderVariantPanel() {
        const v = state.variant;
        const tabs = [
            ["info", "Thông tin"],
            ["flavor", "Hương vị"],
            ["brew", "Gợi ý nổi bật", v.brewMethods.length],
            ["images", "Ảnh", v.images.length],
            ["lots", "Giá bán theo lô", state.lots.length],
        ].map(([key, label, count]) => `<button type="button" data-tab="${key}" class="${state.tab === key ? "active" : ""}">${label}${count !== undefined ? `<span class="count">${count}</span>` : ""}</button>`).join("");

        const required = ATTRS.concat(PACK_ATTRS);
        const missing = required.map((a) => `<span class="${v[a.key] ? "ok" : "no"}">${v[a.key] ? '<i class="bi bi-check-lg"></i>' : '<i class="bi bi-x-lg"></i>'} ${a.label}</span>`).join("");
        const complete = required.every((a) => v[a.key]);
        return `
          <div class="panel" id="variantPanel">
            <div class="section-head">
              <div>
                <div class="variant-title">${esc(fullName(v))} ${badge(v.status)}</div>
                <div class="muted" style="margin-top:4px">${esc(subLine(v))}</div>
                <div class="meta muted" style="margin-top:6px"><span class="chip-code">${esc(v.variantCode)}</span>
                  · thuộc ${esc(v.productName)}</div>
              </div>
              <div class="actions">
                <button class="btn btn-sm" data-act="edit-variant">Sửa</button>
                ${v.status !== "INACTIVE" ? '<button class="btn btn-sm" data-act="add-form" title="Cùng loại cà phê, bán ở dạng nguyên hạt hoặc cỡ xay khác">+ Thêm dạng khác</button>' : ""}
                <button class="btn btn-sm" data-act="blend" title="Cà phê phối trộn từ nhiều vùng, giống, sơ chế">Thành phần blend</button>
                ${v.status === "DRAFT" ? '<button class="btn btn-sm" data-act="complete-variant">Hoàn thiện nháp</button>' : ""}
                ${v.status !== "ACTIVE" ? `<button class="btn btn-sm btn-success" data-act="activate-variant" ${complete ? "" : "disabled title='Cần đủ 4 thuộc tính, độ xay và khối lượng'"}>Kích hoạt</button>` : ""}
                ${v.status !== "INACTIVE" ? '<button class="btn btn-sm btn-danger" data-act="deactivate-variant">Ngừng kinh doanh</button>' : ""}
                <button class="btn btn-sm btn-danger" data-act="delete-variant">Xóa</button>
              </div>
            </div>
            ${v.status === "DRAFT" ? `<div class="draft-hint"><b>Biến thể nháp</b>${missing}</div>` : ""}
            <div class="tabs">${tabs}</div>
            <div id="tabBody">${renderTab()}</div>
          </div>`;
    }

    function renderTab() {
        switch (state.tab) {
            case "flavor": return renderFlavorTab();
            case "brew": return renderBrewTab();
            case "images": return renderImageTab();
            case "lots": return renderLotTab();
            default: return renderInfoTab();
        }
    }

    /** Nhãn cảnh báo tồn: có khối lượng hết hàng / tồn thấp (chỉ biến thể đang bán). */
    function stockBadge(v) {
        if (v.status !== "ACTIVE") return "";
        if (v.outOfStock) return '<span class="badge badge-LOW" title="Có khối lượng đã hết hàng">hết</span> ';
        if (v.lowStock) return '<span class="badge badge-LOW" title="Có khối lượng dưới tồn tối thiểu">thấp</span> ';
        return "";
    }

    function renderInfoTab() {
        const v = state.variant;
        // Đã có phiếu nhập / hóa đơn: khóa ô đã có giá trị (ô trống của nháp vẫn gán được). Vùng trồng theo sản phẩm.
        const lockOf = (a) => (a.key === "regionId" || (v.traded && v[a.key] != null) ? "disabled" : "");
        const lockLabel = (a) => (a.key === "regionId" ? "theo sản phẩm" : lockOf(a) ? "đã khóa" : "chọn để gán");
        return `
          ${v.traded ? `<div class="callout">${LOCK_NOTE}</div>` : ""}
          ${nameMismatch(v) ? `<div class="callout"><i class="bi bi-exclamation-triangle"></i> Tên biến thể <b>${esc(v.variantName)}</b> không còn khớp giống / sơ chế
              (${esc([varietyOf(v), processOf(v)].filter(Boolean).join(" "))}) vì đã được đặt tay.
              <button type="button" class="btn btn-sm" data-act="regen-name">Sinh lại tên: ${esc(regenPreview(v))}</button></div>` : ""}
          <div class="attr-grid">
            ${ATTRS.map((a) => `
              <div class="attr-card">
                <label>${a.label}<span class="uc">${lockLabel(a)}</span></label>
                <select data-assign="${a.field}" ${lockOf(a)}>${options(a.key === "varietyId"
                    ? varietiesFor(state.product) : state.lookups[a.list], v[a.key], "— Chưa gán —")}</select>
              </div>`).join("")}
          </div>
          <div class="info-list">
            <div><span>Độ xay</span><b>${v.grindName ? esc(v.grindName) : '<span class="missing">chưa có độ xay</span>'}</b></div>
            <div><span>Tồn (mọi khối lượng)</span><b>${esc(v.quantityOnHand ?? 0)} túi</b> ${stockBadge(v)}</div>
            <div><span>Giá quầy đang bán</span><b>${priceCell(v, " · ")}</b></div>
            <div><span>Ngày tạo</span><b>${dateTime(v.createdAt)}</b></div>
          </div>`;
    }

    /**
     * 12/12 Hương vị ước tính: 5 điểm gốc, cộng trừ theo loài, giống, sơ chế, mức rang, độ cao vùng trồng
     * (bảng flavor_modifiers). Bấm "Điền ước tính" rồi chỉnh tay nếu đã nếm thử.
     */
    function flavorEstimateBox(v) {
        const e = state.flavorEstimate;
        if (!e || e.aromaScore == null) return "";
        const same = SCORE_FIELDS.every(([key]) => Number(v[key]) === Number(e[key]));
        const unset = SCORE_FIELDS.every(([key]) => v[key] == null);
        const state_ = unset ? "Chưa chấm điểm." : same ? "Điểm đang lưu là điểm ước tính." : "Điểm đang lưu đã chỉnh tay.";
        return `<div class="callout">
            <b>Ước tính:</b> ${SCORE_FIELDS.map(([key, label]) => `${esc(label)} ${esc(e[key])}`).join(" · ")}
            <div class="muted">Tính từ ${esc(e.detail || "điểm gốc 5")}. ${state_}</div>
            <button type="button" class="btn btn-sm" id="flavorEstimateFill" style="margin-top:6px">Điền ước tính</button>
          </div>`;
    }

    function renderFlavorTab() {
        const v = state.variant;
        const selected = new Set(v.flavorNotes.map((n) => n.flavorNoteId));
        const groups = {};
        (state.lookups.flavorNotes || []).forEach((n) => {
            (groups[n.detail] = groups[n.detail] || []).push(n);
        });
        return `
          <form id="flavorForm">
            <div class="flavor-layout">
              <div>
                <h4 class="muted" style="margin-bottom:12px">ĐIỂM CẢM QUAN (1 – 10)</h4>
                ${flavorEstimateBox(v)}
                ${SCORE_FIELDS.map(([key, label]) => `
                  <div class="score-row ${v[key] == null ? "unset" : ""}">
                    <span>${label}</span>
                    <input type="range" min="1" max="10" step="1" name="${key}" value="${v[key] ?? 5}" data-set="${v[key] == null ? "0" : "1"}">
                    <span class="val">${v[key] ?? "—"}</span>
                  </div>`).join("")}
                <p class="muted">Kéo thanh trượt để chấm; "—" là chưa chấm.</p>
              </div>
              <div>
                <h4 class="muted" style="margin-bottom:12px">NỐT HƯƠNG</h4>
                ${Object.keys(groups).length ? Object.entries(groups).map(([cat, notes]) => `
                  <div class="note-group"><h4>${esc(cat)}</h4><div class="chips">
                    ${notes.map((n) => `<button type="button" class="chip ${selected.has(n.id) ? "on" : ""}" data-note="${n.id}">${esc(n.name)}</button>`).join("")}
                  </div></div>`).join("") : '<p class="muted">Chưa có nốt hương trong danh mục.</p>'}
              </div>
            </div>
            <div class="form-foot"><button type="submit" class="btn btn-primary">Lưu hồ sơ hương vị</button></div>
          </form>`;
    }

    /**
     * Độ phù hợp của phương pháp pha với độ xay của biến thể, theo danh mục brew_method_grind_sizes của Hiếu:
     * "best" = khuyên dùng, "ok" = dùng được, null = không khai báo.
     */
    function brewFit(methodId, grindSizeId) {
        const row = (state.lookups.brewGrinds || []).find((r) =>
            Number(r.id) === Number(methodId) && Number(r.name) === Number(grindSizeId));
        if (!row) return null;
        return row.detail === "true" ? "best" : "ok";
    }

    /** 12/12 Nguyên hạt: khách xay khi pha nên hợp mọi cách pha */
    function isWholeBeanGrind(grindSizeId) {
        const g = (state.lookups.grindSizes || []).find((x) => Number(x.id) === Number(grindSizeId));
        return !!(g && g.detail);
    }

    /**
     * 12/12 Tab "Gợi ý nổi bật". Cách pha của biến thể tự suy ra:
     * xay sẵn = các cách pha hợp cỡ xay (danh mục brew_method_grind_sizes), nguyên hạt = mọi cách pha.
     * Ở đây chỉ chọn tối đa 3 cách để nhấn mạnh theo khẩu vị (không bắt buộc). POS và trang khách hiện cách này lên đầu.
     */
    function renderBrewTab() {
        const v = state.variant;
        const current = new Map(v.brewMethods.map((b) => [b.brewMethodId, b.note]));
        const whole = isWholeBeanGrind(v.grindSizeId);
        const methods = (state.lookups.brewMethods || []).filter((m) => whole || brewFit(m.id, v.grindSizeId));
        const fitTag = (m) => {
            if (whole) return "";
            const fit = brewFit(m.id, v.grindSizeId);
            if (fit === "best") return `<span class="badge badge-ACTIVE" style="margin-left:6px">Hợp ${esc(v.grindName || "")}</span>`;
            return `<span class="badge badge-INACTIVE" style="margin-left:6px">Dùng được</span>`;
        };
        if (!v.grindSizeId) {
            return `<div class="callout">Biến thể chưa có độ xay. Chọn độ xay ở nút <b>Sửa</b> trước.</div>`;
        }
        const auto = whole
            ? "Nguyên hạt: khách tự xay khi pha nên hợp mọi cách pha."
            : `Xay sẵn <b>${esc(v.grindName || "")}</b>: hệ thống tự gợi ý ${methods.length} cách pha hợp cỡ xay này.`;
        return `
          <form id="brewForm">
            <div class="callout">${auto} Ở đây chọn <b>tối đa 3</b> cách pha hợp khẩu vị nhất để đưa lên đầu ở quầy và trang khách. Không bắt buộc.</div>
            ${methods.length ? methods.map((m) => `
              <div class="brew-row">
                <input type="checkbox" name="brewMethodId" value="${m.id}" ${current.has(m.id) ? "checked" : ""}>
                <div class="bname"><b>${esc(m.name)}</b>${fitTag(m)}<span>${esc(m.detail || "")}</span></div>
                <input type="text" name="note_${m.id}" maxlength="500" placeholder="Ghi chú riêng: liều, nhiệt độ, thời gian"
                       value="${esc(current.get(m.id) || "")}" ${current.has(m.id) ? "" : "disabled"}>
              </div>`).join("") : '<p class="muted">Danh mục chưa có cách pha hợp cỡ xay này.</p>'}
            <div class="form-foot"><button type="submit" class="btn btn-primary">Lưu gợi ý nổi bật</button></div>
          </form>`;
    }

    function renderImageTab() {
        const v = state.variant;
        return `
          <div class="image-grid">
            ${v.images.map((img, i) => `
              <div class="image-tile">
                <img src="${esc(img.imageUrl)}" alt="Ảnh ${i + 1} của ${esc(v.variantName)}" loading="lazy">
                <button class="del" data-image="${img.imageId}" title="Xóa ảnh">×</button>
              </div>`).join("")}
            <label class="upload-tile">
              <span class="plus">+</span><span>Tải ảnh lên</span><span class="muted">JPG, PNG, WEBP ≤ 5 MB</span>
              <input type="file" id="imageInput" accept="image/jpeg,image/png,image/webp,image/gif" multiple hidden>
            </label>
          </div>`;
    }

    function renderLotTab() {
        const v = state.variant;
        const all = state.lots;
        // Chỉ hiện lô còn hàng (bỏ ô "Hiện lô đã hết" theo yêu cầu Kai 10/12)
        let lots = all.filter((l) => l.quantityOnHand > 0);
        // Thứ tự quầy bán (trang Bán hàng): HSD sớm nhất trước, cùng HSD thì lô nhập trước
        const sellOrder = (a, b) => String(a.expiryDate || "9999").localeCompare(String(b.expiryDate || "9999")) || (a.lotId - b.lotId);
        lots = lots.slice().sort(state.lotSort === "new"
            ? (a, b) => String(b.importDate).localeCompare(String(a.importDate)) || (b.lotId - a.lotId)
            : sellOrder);
        // Lô quầy đang bán = lô bán được đầu tiên của mỗi khối lượng theo thứ tự trên
        const selling = new Set();
        const seenWeight = new Set();
        lots.filter((l) => l.sellable).sort(sellOrder).forEach((l) => {
            const key = String(l.weightG ?? "");
            if (!seenWeight.has(key)) { seenWeight.add(key); selling.add(l.lotId); }
        });
        const lotState = (l) => selling.has(l.lotId) ? '<span class="badge badge-ACTIVE">Đang bán</span>'
            : l.sellable ? '<span class="badge badge-INACTIVE">Bán sau</span>'
            : l.salePrice == null ? '<span class="badge badge-DRAFT">Chưa có giá</span>'
            : '<span class="badge badge-LOW" title="Hết hạn hoặc sát hạn: quầy không bán, chờ xuất hủy">Sát hạn, ngừng bán</span>';
        const profit = (l) => {
            if (l.salePrice == null || l.unitCost == null) return '<span class="muted">—</span>';
            const gain = Number(l.salePrice) - Number(l.unitCost);
            const pct = Number(l.salePrice) > 0 ? Math.round(gain * 100 / Number(l.salePrice)) : 0;
            return `<b class="${gain < 0 ? "text-red" : ""}">${money(gain)}</b><div class="muted small" title="Lãi so với giá bán">${pct}%</div>`;
        };
        const unpriced = all.filter((l) => l.quantityOnHand > 0 && l.salePrice == null).length;
        const rows = lots.map((l) => `
            <tr class="${l.quantityOnHand <= 0 ? "lot-empty" : ""}">
              <td class="nowrap"><span class="chip-code">${esc(l.lotCode)}</span><div style="margin-top:4px">${l.expired ? '<span class="badge badge-LOW">Hết hạn</span>' : lotState(l)}</div></td>
              <td class="nowrap"><b>${weightLabel(l.weightG)}</b></td>
              <td class="nowrap">${shortDate(l.importDate)}<div class="muted small">rang ${shortDate(l.roastDate)}</div></td>
              <td class="nowrap">${shortDate(l.expiryDate)}</td>
              <td class="num"><b>${esc(l.quantityOnHand)}</b></td>
              <td class="num nowrap">${l.unitCost != null ? money(l.unitCost) : '<span class="muted">—</span>'}</td>
              <td class="num nowrap">${l.salePrice != null ? `<b>${money(l.salePrice)}</b>` : '<span class="missing">chưa có giá</span>'}
                ${l.pendingPrice != null ? `<div class="muted small" title="Giá hẹn giờ" style="white-space:normal;min-width:120px"><i class="bi bi-alarm"></i> ${money(l.pendingPrice)} từ ${dateTime(l.pendingAt)}</div>` : ""}</td>
              <td class="num nowrap">${profit(l)}</td>
              <td><div class="row-actions">
                <button class="btn-link" data-lot="price" data-id="${l.lotId}">Đổi giá</button>
                <button class="btn-link" data-lot="history" data-id="${l.lotId}">Lịch sử</button>
              </div></td>
            </tr>`).join("");
        const ws = state.weightStock || [];
        const stockRows = ws.map((w) => {
            const status = w.outOfStock ? '<span class="badge badge-LOW">Hết hàng</span>'
                : w.lowStock ? '<span class="badge badge-DRAFT">Sắp hết</span>'
                : '<span class="badge badge-ACTIVE">Đủ hàng</span>';
            return `
            <tr>
              <td><b>${weightLabel(w.weightG)}</b></td>
              <td class="muted small">${esc(w.lotBreakdown || "—")}</td>
              <td class="num"><b>${esc(w.quantityOnHand)}</b></td>
              <td class="nowrap">
                <div class="seg min-seg">
                  <button type="button" class="${w.isAutoMin ? "active" : ""}" ${w.isAutoMin ? "" : `data-wreset="${w.weightG}"`}
                    title="Hệ thống tự tính theo khối lượng túi">Tự động (${esc(w.autoMin)})</button>
                  <button type="button" class="${w.isAutoMin ? "" : "active"}" data-wcustom="${w.weightG}">Tự đặt</button>
                </div>
                <input class="min-input" type="number" min="0" data-wmin="${w.weightG}" value="${esc(w.minStockLevel)}"
                  ${w.isAutoMin ? "hidden" : ""} aria-label="Báo khi còn ≤ (túi)"><span class="muted small" ${w.isAutoMin ? "hidden" : ""}> túi</span></td>
              <td>${status}</td>
            </tr>`;
        }).join("");
        return `
          <h4 style="margin:4px 0 2px">Tồn kho &amp; mức báo sắp hết</h4>
          <div class="muted small" style="margin-bottom:8px">Còn ít hơn hoặc bằng mức này thì hệ thống báo <b>Sắp hết</b> để nhập thêm.</div>
          ${ws.length ? `
            <div class="table-wrap"><table class="grid compact">
              <thead><tr><th>Khối lượng</th><th>Các lô còn hàng</th><th class="num">Tồn</th><th>Báo khi còn ≤</th><th>Trạng thái</th></tr></thead>
              <tbody>${stockRows}</tbody></table></div>`
            : '<div class="empty">Chưa có lô nào.</div>'}
          <h4 style="margin:18px 0 2px">Giá bán theo từng lô</h4>
          <div class="muted small" style="margin-bottom:8px">Mỗi lô có giá riêng. Quầy bán lô <b>hết hạn sớm nhất</b> trước (nhãn <b>Đang bán</b>); lô sát hạn không được bán.</div>
          ${unpriced ? `<div class="callout">Có <b>${unpriced}</b> lô còn hàng <b>chưa có giá</b> — lô chưa có giá thì quầy không bán được.</div>` : ""}
          <div class="lot-panel-head">
            <div class="seg">
              <button type="button" data-lotsort="sell" class="${state.lotSort !== "new" ? "active" : ""}">Theo thứ tự quầy bán</button>
              <button type="button" data-lotsort="new" class="${state.lotSort === "new" ? "active" : ""}">Mới nhập trên cùng</button>
            </div>
          </div>
          ${lots.length ? `
            <div class="table-wrap"><table class="grid compact lot-table">
              <thead><tr><th>Lô · trạng thái</th><th>Khối lượng</th><th>Ngày nhập</th><th>HSD</th><th class="num">Còn</th><th class="num">Giá vốn</th><th class="num">Giá bán</th><th class="num">Lãi / túi</th><th></th></tr></thead>
              <tbody>${rows}</tbody></table></div>`
            : `<div class="empty">${all.length ? "Các lô của biến thể đã bán hết." : "Biến thể chưa có lô nào. Lô được tạo khi nhập kho."}</div>`}`;
    }

    // ------------------------------------------------------------------ sự kiện

    function bindMain() {
        const main = $("#mainPanel");
        const actions = {
            "edit-product": () => productForm(state.product),
            "toggle-product": toggleProduct,
            "delete-product": deleteProduct,
            "add-variant": variantCreateForm,
            "edit-variant": variantEditForm,
            "complete-variant": completeDraftForm,
            "activate-variant": activateVariant,
            "deactivate-variant": deactivateVariant,
            "add-form": addFormVariant,
            blend: blendForm,
            "delete-variant": deleteVariant,
            "regen-name": regenName,
        };
        $$("[data-act]", main).forEach((el) => {
            el.onclick = () => actions[el.dataset.act]();
        });
        $$("[data-vstatus]", main).forEach((el) => {
            el.onclick = () => {
                state.variantStatus = el.dataset.vstatus;
                renderMain();
            };
        });
        $$("tr[data-variant]", main).forEach((el) => {
            el.onclick = () => selectVariant(Number(el.dataset.variant));
        });
        $$("[data-tab]", main).forEach((el) => {
            el.onclick = () => {
                state.tab = el.dataset.tab;
                renderMain();
            };
        });
        bindTab();
    }

    function bindTab() {
        const body = $("#tabBody");
        if (!body) return;

        $$("select[data-assign]", body).forEach((select) => {
            select.onchange = () => {
                const attr = ATTRS.find((a) => a.field === select.dataset.assign);
                assignAttribute(attr, select.value, select);
            };
        });

        const flavorForm = $("#flavorForm", body);
        if (flavorForm) {
            $$("input[type=range]", flavorForm).forEach((range) => {
                range.oninput = () => {
                    range.dataset.set = "1";
                    range.closest(".score-row").classList.remove("unset");
                    range.nextElementSibling.textContent = range.value;
                };
            });
            $$(".chip", flavorForm).forEach((chip) => {
                chip.onclick = () => chip.classList.toggle("on");
            });
            const fillBtn = $("#flavorEstimateFill", flavorForm);   // 12/12 điền điểm ước tính, chưa lưu
            if (fillBtn) fillBtn.onclick = () => {
                const e = state.flavorEstimate || {};
                $$("input[type=range]", flavorForm).forEach((range) => {
                    if (e[range.name] == null) return;
                    range.value = e[range.name];
                    range.dataset.set = "1";
                    range.closest(".score-row").classList.remove("unset");
                    range.nextElementSibling.textContent = range.value;
                });
                toast("Đã điền điểm ước tính. Chỉnh nếu cần rồi bấm Lưu");
            };
            flavorForm.onsubmit = (e) => {
                e.preventDefault();
                const fields = { id: state.variantId };
                $$("input[type=range]", flavorForm).forEach((range) => {
                    if (range.dataset.set === "1") fields[range.name] = range.value;
                });
                fields.flavorNoteId = $$(".chip.on", flavorForm).map((c) => c.dataset.note);
                run(async () => {
                    const result = await post("variants", "flavorProfile", fields);
                    await loadVariant();
                    return result;
                });
            };
        }

        const brewForm = $("#brewForm", body);
        if (brewForm) {
            $$("input[type=checkbox]", brewForm).forEach((box) => {
                box.onchange = () => {
                    // 12/12 tối đa 3 gợi ý nổi bật
                    if (box.checked && $$("input[type=checkbox]:checked", brewForm).length > 3) {
                        box.checked = false;
                        toast("Gợi ý nổi bật tối đa 3 cách pha", "error");
                        return;
                    }
                    const note = $(`[name=note_${box.value}]`, brewForm);
                    note.disabled = !box.checked;
                    if (box.checked) note.focus();
                };
            });
            brewForm.onsubmit = (e) => {
                e.preventDefault();
                const fields = formToObject(new FormData(brewForm));
                fields.id = state.variantId;
                fields.brewMethodId = [].concat(fields.brewMethodId || []);
                run(async () => {
                    const result = await post("variants", "brewMethods", fields);
                    await loadVariant();
                    return result;
                });
            };
        }

        const imageInput = $("#imageInput", body);
        if (imageInput) {
            imageInput.onchange = () => uploadImages(Array.from(imageInput.files));
        }
        $$("[data-image]", body).forEach((btn) => {
            btn.onclick = () => deleteImage(state.variant.images.find((i) => i.imageId === Number(btn.dataset.image)));
        });

        $$("[data-lot]", body).forEach((btn) => {
            const lot = state.lots.find((l) => l.lotId === Number(btn.dataset.id));
            btn.onclick = () => (btn.dataset.lot === "price" ? lotPriceForm(lot) : lotPriceHistory(lot));
        });
        $$("[data-lotsort]", body).forEach((btn) => {
            btn.onclick = () => {
                state.lotSort = btn.dataset.lotsort;
                renderMain();
            };
        });
        // Tồn tối thiểu theo khối lượng: sửa trong ô (Enter / rời ô) hoặc về mức tự động
        $$("[data-wmin]", body).forEach((input) => {
            input.onchange = () => run(async () => {
                const value = input.value.trim();
                if (value !== "" && (!/^\d+$/.test(value))) throw new Error("Tồn tối thiểu phải là số nguyên ≥ 0");
                const result = await post("variants", "weightMin",
                    { id: state.variantId, weightG: input.dataset.wmin, minStockLevel: value });
                await afterVariantChange();
                return result;
            }, "Đã lưu tồn tối thiểu");
        });
        // "Tự đặt": hiện ô nhập (điền sẵn mức hiện tại), lưu khi đổi số
        $$("[data-wcustom]", body).forEach((btn) => {
            btn.onclick = () => {
                const input = $(`[data-wmin="${btn.dataset.wcustom}"]`, body);
                if (!input) return;
                input.hidden = false;
                if (input.nextElementSibling) input.nextElementSibling.hidden = false;
                btn.classList.add("active");
                if (btn.previousElementSibling) btn.previousElementSibling.classList.remove("active");
                input.focus();
                input.select();
            };
        });
        $$("[data-wreset]", body).forEach((link) => {
            link.onclick = (e) => {
                e.preventDefault();
                run(async () => {
                    const result = await post("variants", "weightMin", { id: state.variantId, weightG: link.dataset.wreset });
                    await afterVariantChange();
                    return result;
                }, "Đã về mức tự động");
            };
        });
    }

    function updateHash() {
        const parts = [];
        if (state.productId) parts.push("p=" + state.productId);
        if (state.variantId) parts.push("v=" + state.variantId);
        history.replaceState(null, "", parts.length ? "#" + parts.join("&") : location.pathname + location.search);
    }

    async function init() {
        $("#btnAddProduct").onclick = () => productForm(null);
        $("#searchInput").addEventListener("input", debounce((e) => {
            state.keyword = e.target.value.trim();
            loadProducts();
        }, 250));
        $$("#productStatusFilter button").forEach((btn) => {
            btn.onclick = () => {
                $$("#productStatusFilter button").forEach((b) => b.classList.toggle("active", b === btn));
                state.productStatus = btn.dataset.status;
                loadProducts();
            };
        });
        $("#productSort").onchange = (e) => {
            state.productSort = e.target.value;
            loadProducts();
        };
        document.addEventListener("keydown", (e) => {
            if (e.key === "Escape") $("#modalRoot").innerHTML = "";
        });

        renderMain();
        try {
            state.lookups = await api("product-lookups");
        } catch (e) {
            toast("Không tải được danh mục: " + e.message, "error");
            state.lookups = {};
        }
        await loadProducts();

        const hash = new URLSearchParams(location.hash.slice(1));
        const productId = Number(hash.get("p"));
        if (productId) {
            state.variantId = Number(hash.get("v")) || null;
            await selectProduct(productId, true);
        }
    }

    init();
})();
