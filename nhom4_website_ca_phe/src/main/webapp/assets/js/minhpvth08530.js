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
    // 13/12 Trạng thái kinh doanh: Đang bán / Ngừng bán / Nháp (user duyệt đổi từ "Đang KD / Ngừng KD").
    // Số túi quầy bán được thật ghi riêng là "Bán được"; trạng thái lô có bộ riêng (Đang bán / Bán sau / Chưa có giá / Chờ hủy).
    const STATUS_TEXT = { ACTIVE: "Đang bán", INACTIVE: "Ngừng bán", DRAFT: "Nháp" };
    const ATTRS = [
        { field: "region", key: "regionId", list: "regions", label: "Vùng trồng", uc: "UC66", allowKey: "regionIds" },
        { field: "variety", key: "varietyId", list: "varieties", label: "Giống cà phê", uc: "UC67", allowKey: "varietyIds" },
        { field: "process", key: "processId", list: "processes", label: "Phương pháp sơ chế", uc: "UC68", allowKey: "processIds" },
        { field: "roastLevel", key: "roastLevelId", list: "roastLevels", label: "Mức rang", uc: "UC69", allowKey: "roastLevelIds" },
    ];
    // Thuộc tính nhập ở biến thể (vùng trồng lấy theo sản phẩm)
    const VATTRS = ATTRS.filter((a) => a.key !== "regionId");
    // 13/12 Loại NCC và trang Danh mục NCC (cập nhật thông tin cung cấp)
    const SUPPLIER_TYPE = { LOCAL: "Tại vùng", DISTRIBUTOR: "Trung gian" };
    const NCC_PAGE = "../hieulnmth08470/hieulnmth08470.html#nha-cung-cap";
    const isBlend = (p) => !!p && p.productType === "BLEND";
    // TẠM TẮT 14/12: chỉ làm sản phẩm Một vùng. Blend giữ nguyên code / DB, bật lại: đổi thành true
    // và bỏ comment các dòng có chữ "TẠM TẮT 14/12" (trang này + ProductController).
    const BLEND_ENABLED = false;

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
        suppliers: [],          // 13/12 NCC của sản phẩm đang chọn
        supplierChoices: { options: [], incomplete: [] },
        allowed: null,          // 13/12 giống / sơ chế / rang / dạng NCC của sản phẩm đã khai
        blend: [],              // 13/12 thành phần blend của sản phẩm (loại Blend)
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

    /**
     * 13/12 Thuộc tính nhập ở biến thể theo loại sản phẩm: một vùng = giống, sơ chế, mức rang, dạng;
     * blend = mức rang, dạng (vùng, giống, sơ chế nằm ở thành phần blend của sản phẩm).
     */
    function variantAttrs(product) {
        return isBlend(product)
            ? VATTRS.filter((a) => a.key === "roastLevelId").concat(PACK_ATTRS)
            : VATTRS.concat(PACK_ATTRS);
    }

    /** 13/12 Tên tự ghép, giống hàm DB fn_variant_auto_name: SP + giống + sơ chế + mức rang + ", " + dạng. */
    function autoVariantName(product, v) {
        const lower = (t) => (t ? t.toLowerCase() : null);
        const head = [product?.productName, lookupName("varieties", v.varietyId), lookupName("processes", v.processId),
            lower(lookupName("roastLevels", v.roastLevelId))].filter(Boolean).join(" ");
        const grind = lower(lookupName("grindSizes", v.grindSizeId));
        return head + (grind ? ", " + grind : "");
    }


    /** Tên hiển thị = variant_name (đã đầy đủ) — giống hệt POS, hóa đơn, kho, báo cáo. */
    function fullName(v) {
        return v.variantName || "";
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

    const LOCK_NOTE = `Biến thể đã có phiếu nhập / hóa đơn nên <b>khóa giống, sơ chế, mức rang và dạng</b>,
        chỉ sửa được tên hiển thị. Cần loại khác thì <b>thêm biến thể mới</b>.`;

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
        // 13/12 Gộp 4 cờ thành 1 nhãn "n việc cần xử lý"; rê chuột xem chi tiết (đầu sản phẩm cũng ghi rõ)
        const items = todoItems(p);
        if (!items.length) return "";
        const total = items.reduce((sum, [n]) => sum + n, 0);
        const bad = p.outOfStockCount > 0 || p.unpricedLotCount > 0;
        return `<span class="flag ${bad ? "flag-bad" : "flag-warn"}" title="${esc(items.map(([n, label]) => n + " " + label).join(" · "))}">`
            + `${total} việc cần xử lý</span>`;
    }

    /** 13/12 Danh sách việc cần xử lý của sản phẩm đang bán: [số, nhãn]. */
    function todoItems(p) {
        return [
            [p.unpricedLotCount, "lô chưa có giá"],
            [p.outOfStockCount, "biến thể hết hàng"],
            [p.lowStockCount, "biến thể sắp hết"],
            [p.draftVariantCount, "biến thể nháp"],
            [p.supplierCount === 0 ? 1 : 0, "chưa có nhà cung cấp"],   // 13/12
        ].filter(([n]) => n > 0);
    }

    /** 13/12 Dòng đếm: túi quầy bán được thật (như trang Bán hàng) và túi chờ xử lý (chưa giá / chờ hủy). */
    function productCounts(p) {
        if (p.holding) return `${p.variantCount} biến thể chờ phân loại`;
        const sell = p.sellableQty ?? 0;
        const pending = p.pendingQty ?? 0;
        return `<span class="${p.status === "ACTIVE" && !sell ? "warn-text" : ""}" title="Túi quầy bán được ngay">Bán được <b>${sell}</b> túi</span>`
            + (pending ? ` · <span title="Lô chưa có giá hoặc chờ xuất hủy">${pending} chờ xử lý</span>` : "");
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
            if (!BLEND_ENABLED) state.products = state.products.filter((p) => !isBlend(p));   // TẠM TẮT 14/12 ẩn sản phẩm blend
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
            el.onclick = () => selectProduct(Number(el.dataset.id)).then(scrollToDetailOnPhone);
        });
        $$(".matched-variant", list).forEach((el) => {
            el.onclick = (e) => {
                e.stopPropagation();
                state.variantId = Number(el.dataset.variant);
                state.variant = null;
                state.tab = "info";
                selectProduct(Number(el.dataset.product), true).then(scrollToDetailOnPhone);
            };
        });
    }

    // 14/12 Điện thoại: danh sách và chi tiết xếp chồng, bấm sản phẩm thì cuộn xuống phần chi tiết
    function scrollToDetailOnPhone() {
        if (window.matchMedia("screen and (max-width: 760px)").matches) {
            $("#mainPanel").scrollIntoView({ behavior: "smooth", block: "start" });
        }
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
            state.suppliers = data.suppliers || [];
            state.supplierChoices = data.supplierChoices || { options: [], incomplete: [] };
            state.allowed = data.allowed || null;
            state.blend = data.blend || [];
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

    /**
     * Thêm / sửa sản phẩm. 13/12 Loại: Một vùng (loài + vùng, tên "Cà phê + loài + vùng") hoặc Blend
     * (không chọn loài / vùng, khai thành phần sau). Loại chỉ đổi được khi sản phẩm chưa có biến thể.
     */
    function productForm(product) {
        const editing = !!product;
        const lk = state.lookups;
        const holding = product?.productCode === "CHO-PHAN-LOAI";
        const typeLocked = editing && (holding || product.variantCount > 0);
        const type = product?.productType || "SINGLE";
        const form = openModal({
            title: editing ? "Sửa sản phẩm" : "Thêm sản phẩm",
            submitText: editing ? "Lưu thay đổi" : "Thêm sản phẩm",
            body: `
              <div class="form-grid">
                ${BLEND_ENABLED ? `<div class="field full"><label>Loại sản phẩm</label>
                  <select name="productType" ${typeLocked ? "disabled" : ""}>
                    <option value="SINGLE" ${type === "SINGLE" ? "selected" : ""}>Một vùng</option>
                    <option value="BLEND" ${type === "BLEND" ? "selected" : ""}>Blend phối trộn nhiều vùng</option>
                  </select>
                  ${typeLocked && !holding ? '<span class="hint">Sản phẩm đã có biến thể nên không đổi loại được</span>' : ""}</div>`
                  : `<input type="hidden" name="productType" value="SINGLE">`}
                <div class="field origin-field"><label>Loài cà phê${holding ? "" : ' <span class="req">*</span>'}</label>
                  <select name="speciesId">${options(lk.species, product?.speciesId, "— Chọn —")}</select></div>
                <div class="field origin-field"><label>Vùng trồng${holding ? "" : ' <span class="req">*</span>'}</label>
                  <select name="regionId">${options(lk.regions, product?.regionId, "— Chọn —")}</select></div>
                <div class="field full"><label>Tên sản phẩm <span class="req">*</span></label>
                  <input name="productName" maxlength="200" required value="${esc(product?.productName)}">
                  <span class="hint">${editing ? `Mã ${esc(product.productCode)} giữ nguyên` : "Mã sản phẩm tự sinh theo tên khi lưu"}</span></div>
                <div class="field full"><label>Mô tả</label>
                  <textarea name="description" placeholder="Giới thiệu ngắn hiển thị trên trang QR">${esc(product?.description)}</textarea></div>
              </div>`,
            onSubmit: async (formData) => {
                const fields = formToObject(formData);
                const blend = (fields.productType || type) === "BLEND";
                if (blend) {
                    delete fields.speciesId;
                    delete fields.regionId;
                } else if (!holding && (!fields.speciesId || !fields.regionId)) {
                    throw new Error("Chọn loài cà phê và vùng trồng");
                }
                if (editing) fields.id = product.productId;
                const result = await post("products", editing ? "update" : "create", fields);
                await loadProducts();
                await selectProduct(editing ? product.productId : result.id, editing);
                return result;
            },
        });
        // Tên / mã tự tạo từ loài + vùng; người dùng sửa tay thì giữ nguyên
        const nameInput = $("[name=productName]", form);
        const typeSelect = $("[name=productType]", form);
        let nameTouched = editing;
        nameInput.addEventListener("input", () => { nameTouched = nameInput.value.trim() !== ""; });
        const autoFill = () => {
            const blend = typeSelect.value === "BLEND";
            $$(".origin-field", form).forEach((el) => { el.hidden = blend; });
            if (blend) {
                if (!nameTouched) nameInput.value = "Cà phê Blend ";
                return;
            }
            const species = lookupName("species", $("[name=speciesId]", form).value);
            const region = lookupName("regions", $("[name=regionId]", form).value);
            const name = ["Cà phê", species, region].filter(Boolean).join(" ");
            if (!nameTouched && species && region) nameInput.value = name;
        };
        $("[name=speciesId]", form).addEventListener("change", autoFill);
        $("[name=regionId]", form).addEventListener("change", autoFill);
        typeSelect.addEventListener("change", () => {
            if (!editing) nameTouched = false;
            autoFill();
        });
        $$(".origin-field", form).forEach((el) => { el.hidden = typeSelect.value === "BLEND"; });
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
            confirmBox("Ngừng bán sản phẩm",
                `Ngừng bán <b>${esc(p.productName)}</b>? Toàn bộ biến thể của sản phẩm cũng ngừng bán. Tồn kho và lịch sử bán vẫn giữ nguyên.`,
                "Ngừng bán", async () => {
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
            const [variant, lots, weightStock, flavorEstimate, tasteFits] = await Promise.all([
                api("variants", { params: { id: state.variantId } }),
                api("variants", { params: { lotsOf: state.variantId } }),
                api("variants", { params: { weightStockOf: state.variantId } }),
                api("variants", { params: { flavorEstimateOf: state.variantId } }).catch(() => null),   // 12/12
                api("variants", { params: { tasteFitOf: state.variantId } }).catch(() => []),          // 14/12
            ]);
            state.tasteFits = new Map((tasteFits || []).map((t) => [Number(t.brewMethodId), t.tasteFit]));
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
     * 13/12 Form biến thể dùng chung cho Thêm / Sửa / Hoàn thiện nháp (gộp Sửa + tab Thông tin cũ).
     * <ul>
     *   <li>Một vùng: Giống, Sơ chế, Mức rang, Dạng; Blend: Mức rang, Dạng. Chỉ hiện giá trị mà NCC của sản phẩm
     *       đã khai (allowed); giống lọc thêm theo loài. NCC không còn ở form biến thể (đã gắn ở cấp sản phẩm).</li>
     *   <li>Không nhập mã / tên: mã tự sinh (VD CD-01), tên tự ghép; ô Tên hiển thị tùy chọn.</li>
     *   <li>Biến thể đã nhập / bán: khóa thuộc tính, chỉ sửa tên hiển thị. Nháp: lưu xong đủ thông tin thì mở bán luôn.</li>
     *   <li>Biến thể ở "Hàng chờ phân loại": chọn sản phẩm đích, thuộc tính nạp theo NCC của sản phẩm đó.</li>
     * </ul>
     */
    function variantForm(v) {
        const editing = !!v;
        const lk = state.lookups;
        const holding = editing && !!state.product.holding;
        const locked = editing && !!v.traded;
        let target = holding ? null : state.product;
        let allowed = holding ? null : state.allowed;
        let usable = holding ? false : (state.suppliers || []).some((x) => x.usable);
        const products = (state.products || []).filter((x) => !x.holding)
            .map((x) => ({ id: x.productId, name: x.productName }));
        const form = openModal({
            title: !editing ? "Thêm biến thể" : v.status === "DRAFT" ? "Hoàn thiện biến thể" : "Sửa biến thể",
            submitText: !editing ? "Thêm biến thể" : v.status === "DRAFT" ? "Lưu và mở bán" : "Lưu thay đổi",
            wide: true,
            body: `
              ${locked ? `<div class="callout">${LOCK_NOTE}</div>` : ""}
              <div id="vfNote"></div>
              <div class="form-grid">
                ${holding ? `<div class="field full"><label>Chuyển sang sản phẩm <span class="req">*</span></label>
                  <select name="productId">${options(products, null, "— Chọn —")}</select>
                  <span class="hint">Tên trên hóa đơn nhập: ${esc(v.variantName)}</span></div>` : ""}
                <div id="vfAttrs" style="display:contents"></div>
                <div class="field full"><label>Tên hiển thị</label>
                  <input name="displayName" maxlength="200" value="${esc(v?.displayName || "")}" placeholder="Để trống thì dùng tên tự ghép">
                  <span class="hint">Chỉ điền khi muốn đặt tên bán hàng riêng</span></div>
                <div class="field full name-preview"><label>Tên sẽ lưu</label>
                  <div id="vfName" class="preview-name"></div>
                  <div class="muted small" id="vfCode"></div></div>
              </div>`,
            onSubmit: async (formData) => {
                const fields = formToObject(formData);
                if (holding && !fields.productId) throw new Error("Chọn sản phẩm cần chuyển sang");
                if (!usable) throw new Error("Sản phẩm chưa có nhà cung cấp đủ thông tin. Thêm NCC ở mục Nhà cung cấp trước.");
                if (locked) keepLocked(fields, v);
                const attrs = variantAttrs(target);
                const missing = attrs.filter((a) => !fields[a.key]).map((a) => a.label.toLowerCase());
                if (editing) {
                    if (v.status !== "DRAFT" && missing.length) throw new Error("Biến thể đang bán phải đủ " + missing.join(", "));
                    fields.id = v.variantId;
                    if (!holding) fields.productId = v.productId;
                    const result = await post("variants", "update", fields);
                    if (v.status === "DRAFT") {
                        if (!missing.length && target.status === "ACTIVE") {
                            try {
                                await post("variants", "activate", { id: v.variantId });
                                result.message = "Đã lưu và mở bán biến thể";
                            } catch (err) {
                                result.message = "Đã lưu, chưa mở bán được: " + err.message;
                            }
                        } else {
                            result.message = "Đã lưu nháp" + (missing.length ? ", còn thiếu " + missing.join(", ") : "");
                        }
                    }
                    state.productId = Number(fields.productId) || state.productId;
                    updateHash();
                    await afterVariantChange();
                    return result;
                }
                fields.productId = state.productId;
                const result = await post("variants", "create", fields);
                state.variantId = result.id;
                state.tab = "info";
                updateHash();
                await afterVariantChange();
                return result;
            },
        });
        const field = (name) => $(`[name=${name}]`, form);
        const current = () => {
            const val = {};
            variantAttrs(target).forEach((a) => {
                const el = field(a.key);
                val[a.key] = el ? (el.value || null) : null;
            });
            return val;
        };
        // Ô chọn theo NCC: chỉ giá trị NCC đã khai; giá trị cũ không còn hợp thì vẫn hiện để biết mà đổi
        const renderAttrs = () => {
            const box = $("#vfAttrs", form);
            const note = $("#vfNote", form);
            if (!target) {
                box.innerHTML = "";
                note.innerHTML = "";
                return;
            }
            note.innerHTML = usable ? "" : `<div class="callout"><i class="bi bi-exclamation-triangle"></i>
                Sản phẩm <b>${esc(target.productName)}</b> chưa có nhà cung cấp đủ thông tin nên chưa chọn được giống, sơ chế,
                mức rang, dạng. Thêm NCC ở mục <b>Nhà cung cấp</b> của sản phẩm trước.</div>`;
            box.innerHTML = variantAttrs(target).map((a) => {
                const ids = new Set(((allowed || {})[a.allowKey] || []).map(Number));
                const base = a.key === "varietyId" ? varietiesFor(target) : (lk[a.list] || []);
                const list = base.filter((x) => ids.has(Number(x.id)));
                const cur = v ? v[a.key] : null;
                if (cur != null && !list.some((x) => Number(x.id) === Number(cur))) {
                    const name = lookupName(a.list, cur);
                    if (name) list.unshift({ id: cur, name: name + " - NCC chưa khai" });
                }
                const lock = locked && cur != null ? "disabled" : "";
                return `<div class="field"><label>${a.label} <span class="req">*</span></label>
                    <select name="${a.key}" ${lock}>${options(list, cur, list.length ? "— Chọn —" : "— NCC chưa khai —")}</select></div>`;
            }).join("");
        };
        const preview = () => {
            if (!target) {
                $("#vfName", form).textContent = "Chọn sản phẩm trước";
                $("#vfCode", form).textContent = "";
                return;
            }
            const display = field("displayName").value.trim();
            $("#vfName", form).textContent = display || autoVariantName(target, current()) || "—";
            const moved = holding || (editing && Number(v.productId) !== Number(target.productId));
            $("#vfCode", form).textContent = editing && !moved && !/^(VAR_)?DRAFT/i.test(v.variantCode)
                ? "Mã " + v.variantCode
                : "Mã tự sinh khi lưu: " + (target.shortCode || "SP") + "-01, -02...";
        };
        if (holding) {
            field("productId").addEventListener("change", async (e) => {
                target = null;
                allowed = null;
                usable = false;
                if (e.target.value) {
                    try {
                        const data = await api("products", { params: { id: e.target.value } });
                        target = data.product;
                        allowed = data.allowed;
                        usable = (data.suppliers || []).some((x) => x.usable);
                    } catch (err) {
                        toast(err.message, "error");
                    }
                }
                renderAttrs();
                preview();
            });
        }
        form.addEventListener("input", preview);
        form.addEventListener("change", preview);
        renderAttrs();
        preview();
    }

    /** 13/12 Thêm nhà cung cấp cho sản phẩm: chỉ NCC đang hợp tác, đủ thông tin, đúng vùng + loài. */
    /**
     * 13/12 Rà soát 3.1: gợi ý NCC tại vùng có khai vùng của sản phẩm trước, rồi NCC trung gian có khai vùng đó.
     * NCC khác vùng ẩn, bấm Hiện tất cả mới thấy và có cảnh báo. NCC thiếu thông tin không chọn được.
     */
    function addSupplierForm() {
        const p = state.product;
        const opts = state.supplierChoices.options || [];
        const where = isBlend(p) ? "vùng của thành phần blend" : `vùng ${p.regionName || ""}`;
        const group = (label, list) => list.length ? `<optgroup label="${esc(label)}">${list.map((o) =>
            `<option value="${o.supplierId}" data-fits="${o.fits ? 1 : 0}">${esc(o.supplierName)}${o.regions ? " · " + esc(o.regions) : ""}</option>`).join("")}</optgroup>` : "";
        const local = opts.filter((o) => o.fits && o.supplierType !== "DISTRIBUTOR");
        const dist = opts.filter((o) => o.fits && o.supplierType === "DISTRIBUTOR");
        const other = opts.filter((o) => !o.fits);
        const form = openModal({
            title: "Thêm nhà cung cấp",
            submitText: "Thêm",
            body: `<p class="muted" style="line-height:1.6">Gợi ý NCC có khai <b>${esc(where)}</b> ở Thông tin cung cấp.
                     NCC tại vùng đứng trước, NCC trung gian đứng sau. Chỉ hiện NCC đang hợp tác và đã khai đủ thông tin.</p>
                   <div class="field"><label>Nhà cung cấp</label>
                     <select name="supplierId" required></select></div>
                   ${other.length ? `<label class="check-line"><input type="checkbox" name="showAll"> Hiện tất cả, gồm ${other.length} NCC khác vùng</label>` : ""}
                   <div class="callout warn" data-off-region hidden><i class="bi bi-exclamation-triangle"></i>
                     NCC này không khai ${esc(where)}. Kiểm tra lại trước khi thêm: hàng nhập từ NCC này sẽ ghi vùng của sản phẩm.</div>`,
            onSubmit: async (data) => {
                if (!data.get("supplierId")) throw new Error("Chọn nhà cung cấp");
                const result = await post("products", "addSupplier", { id: p.productId, supplierId: data.get("supplierId") });
                await refreshAll();
                return result;
            },
        });
        const select = $("[name=supplierId]", form);
        const showAll = $("[name=showAll]", form);
        const warn = $("[data-off-region]", form);
        const fill = () => {
            const keep = select.value;
            const all = showAll?.checked;
            const html = group("Tại vùng", local) + group("Trung gian", dist) + (all ? group("Khác vùng", other) : "");
            select.innerHTML = html || `<option value="">Không có NCC đúng vùng, bấm Hiện tất cả</option>`;
            if (keep && $(`option[value="${keep}"]`, select)) select.value = keep;
            const opt = select.selectedOptions[0];
            warn.hidden = !(opt && opt.dataset.fits === "0");
        };
        select.addEventListener("change", fill);
        showAll?.addEventListener("change", fill);
        fill();
    }

    function removeSupplier(supplierId) {
        const p = state.product;
        const s = (state.suppliers || []).find((x) => x.supplierId === supplierId);
        confirmBox("Bỏ nhà cung cấp", `Bỏ <b>${esc(s ? s.supplierName : "")}</b> khỏi <b>${esc(p.productName)}</b>?
            Phiếu nhập sau này của NCC này cho sản phẩm sẽ có cảnh báo. Hàng đã nhập vẫn giữ.`, "Bỏ NCC", async () => {
            const result = await post("products", "removeSupplier", { id: p.productId, supplierId });
            await refreshAll();
            return result;
        });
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
     * 13/12 Thành phần blend của sản phẩm loại Blend: vùng (bắt buộc), loài, giống, sơ chế, tỉ lệ %, tổng 100%.
     * Điểm vị ước tính của biến thể = trung bình theo tỉ lệ. Hiện trên trang QR của lô cho khách.
     */
    function blendForm() {
        const p = state.product;
        const parts = state.blend || [];
        const row = (b = {}) => `
            <div class="blend-row">
              <select name="regionId">${options(state.lookups.regions, b.regionId, "Vùng trồng")}</select>
              <select name="speciesId">${options(state.lookups.species, b.speciesId, "Loài")}</select>
              <select name="varietyId">${options(state.lookups.varieties, b.varietyId, "Giống")}</select>
              <select name="processId">${options(state.lookups.processes, b.processId, "Sơ chế")}</select>
              <input type="number" name="percent" min="1" max="100" step="0.5" placeholder="%" value="${b.percent ?? ""}" class="num" />
              <input type="text" name="note" maxlength="150" placeholder="Ghi chú" value="${esc(b.note || "")}" />
              <button type="button" class="btn btn-sm" data-del-blend title="Bỏ dòng"><i class="bi bi-x-lg"></i></button>
            </div>`;
        const form = openModal({
            title: "Thành phần blend",
            wide: true,
            body: `<p style="font-size:14px;line-height:1.6"><b>${esc(p.productName)}</b> phối trộn từ những nguồn nào.
                     Mỗi thành phần chọn vùng trồng, tổng tỉ lệ phải bằng 100%. Sau đó thêm NCC của các vùng đó.</p>
                   <div id="blendRows">${(parts.length ? parts : [{}, {}]).map(row).join("")}</div>
                   <div style="display:flex;justify-content:space-between;align-items:center;margin-top:6px">
                     <button type="button" class="btn btn-sm" id="blendAdd">+ Thêm thành phần</button>
                     <b id="blendTotal" style="font-variant-numeric:tabular-nums"></b>
                   </div>`,
            submitText: "Lưu thành phần",
            onSubmit: async (data) => {
                const result = await post("products", "blend", {
                    id: p.productId,
                    regionId: data.getAll("regionId"), speciesId: data.getAll("speciesId"),
                    varietyId: data.getAll("varietyId"), processId: data.getAll("processId"),
                    percent: data.getAll("percent"), note: data.getAll("note"),
                });
                await refreshAll();
                return result;
            },
        });
        const rowsBox = form.querySelector("#blendRows");
        const total = () => {
            const sum = [...form.querySelectorAll("[name=percent]")].reduce((n, i) => n + (Number(i.value) || 0), 0);
            const box = form.querySelector("#blendTotal");
            box.textContent = "Tổng " + sum + "%";
            box.style.color = sum === 100 ? "" : "var(--c-bad)";
        };
        form.querySelector("#blendAdd").onclick = () => {
            rowsBox.insertAdjacentHTML("beforeend", row());
            total();
        };
        rowsBox.addEventListener("click", (e) => {
            const del = e.target.closest("[data-del-blend]");
            if (del) { del.closest(".blend-row").remove(); total(); }
        });
        rowsBox.addEventListener("input", total);
        total();
    }

    function deactivateVariant() {
        const v = state.variant;
        confirmBox("Ngừng bán biến thể",
            `Ngừng bán <b>${esc(fullName(v))}</b>? Quầy sẽ không bán được loại túi này; tồn kho, lô và lịch sử giá vẫn giữ.`,
            "Ngừng bán", async () => {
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

    // ------------------------------------------------------------------ lô & giá bán theo lô

    // 4 lý do + "Khác" — trùng danh sách LotPriceDAO.REASONS phía server.
    // 14/12 bỏ "xả hàng tồn" và "lô cận hạn": lô giảm hương đã tự giảm giá ở quầy, lô quá độ tươi bị chặn bán.
    const PRICE_REASONS = ["Giá nhập thay đổi", "Giá thị trường thay đổi", "Chi phí vận chuyển, đóng gói thay đổi",
        "Sửa giá đặt nhầm", "Khác"];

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
              ${lot.markdownPct > 0 ? `<div class="callout warn"><i class="bi bi-info-circle"></i> Lô đang giảm hương: quầy đã tự bán giá xả
                −${esc(lot.markdownPct)}% (${money(lot.sellPrice)}). Không cần hạ giá ở đây; giá nhập ở đây là giá gốc, giá xả tính tiếp trên giá gốc.</div>` : ""}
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
                  <input name="note" maxlength="480" placeholder="VD: Giá nhân Robusta vụ mới tăng"></div>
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
        main.innerHTML = renderProductHead() + renderBlendPanel() + renderSupplierPanel() + renderVariantTable()
            + (state.variant ? renderVariantPanel() : "");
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

    /**
     * 13/12 Ba ô số đầu sản phẩm: Bán được (túi, kg) | Chờ xử lý (túi) | Cần làm (việc).
     * Thay cho "biến thể / đang KD / quầy bán được" (thường chỉ là 1 / 1 / 1).
     */
    function productStats(p) {
        const kg = (Number(p.sellableGrams || 0) / 1000).toLocaleString("vi-VN", { maximumFractionDigits: 2 });
        const todo = p.status === "ACTIVE" ? todoItems(p) : [];
        const todoCount = todo.reduce((sum, [n]) => sum + n, 0);
        return `
              <div class="stats">
                <div class="stat stat-ok" title="Quầy bán được ngay: lô có giá, còn hạn bán, chưa quá độ tươi, đã trừ túi đang giữ cho đơn chờ">
                  <b>${p.sellableQty ?? 0}</b><span>túi bán được · ${kg} kg</span></div>
                <div class="stat ${p.pendingQty ? "stat-warn" : ""}" title="Lô chưa có giá, hoặc chờ xuất hủy (hết hạn, sát hạn, quá độ tươi)">
                  <b>${p.pendingQty ?? 0}</b><span>túi chờ xử lý</span></div>
                <div class="stat ${todoCount ? "stat-warn" : ""}">
                  <b>${todoCount}</b><span>${todo.length ? esc(todo.map(([n, label]) => n + " " + label).join(" · ")) : "việc cần làm"}</span></div>
              </div>`;
    }

    function renderProductHead() {
        const p = state.product;
        return `
          <div class="panel product-head">
            <div>
              <h2>${esc(p.productName)} ${badge(p.status)}</h2>
              <div class="meta"><span class="chip-code">${esc(p.productCode)}</span>
                ${isBlend(p) ? `<span class="badge badge-type">Blend</span><span>${esc((state.blend || []).map((b) => b.regionName).filter(Boolean).join(" · ") || "chưa khai thành phần")}</span>`
                    : p.speciesName || p.regionName ? `<span>${esc([p.speciesName, p.regionName].filter(Boolean).join(" · "))}</span>` : ""}
                <span>Tạo lúc ${dateTime(p.createdAt)}</span>
                <a class="link" href="../../qr.html" title="Xem / in mã QR của sản phẩm"><i class="bi bi-qr-code"></i> Xem QR</a></div>
              ${p.description ? `<div class="desc">${esc(p.description)}</div>` : ""}
              ${productStats(p)}
            </div>
            <div class="actions">
              <button class="btn" data-act="edit-product">Sửa</button>
              ${p.status === "ACTIVE"
                ? '<button class="btn btn-danger" data-act="toggle-product">Ngừng bán</button>'
                : '<button class="btn btn-success" data-act="toggle-product">Bán lại</button>'}
              <button class="btn btn-danger" data-act="delete-product">Xóa</button>
            </div>
          </div>`;
    }

    /** 13/12 Mục Nhà cung cấp của sản phẩm: NCC đã gắn (loại, vùng), thêm / bỏ, nhắc NCC cùng vùng còn thiếu thông tin. */
    function renderSupplierPanel() {
        const p = state.product;
        if (p.holding) return "";
        const list = state.suppliers || [];
        const choices = state.supplierChoices || { options: [], incomplete: [] };
        const inc = choices.incomplete || [];
        const rows = list.map((s) => `
            <div class="supplier-row">
              <div><b>${esc(s.supplierName)}</b> <span class="badge badge-type">${esc(SUPPLIER_TYPE[s.supplierType] || s.supplierType)}</span>
                <div class="muted small">${esc(s.regions || "")}${!s.usable
                    ? ` · <span class="warn-text">không dùng được: ${esc(s.missing ? "thiếu " + s.missing : "ngừng hợp tác")}</span>`
                    : !s.fits ? ` · <span class="warn-text"><i class="bi bi-exclamation-triangle"></i> khác vùng sản phẩm</span>` : ""}</div></div>
              <button type="button" class="btn btn-sm" data-remove-supplier="${s.supplierId}">Bỏ</button>
            </div>`).join("");
        return `
          <div class="panel">
            <div class="section-head">
              <div class="left"><h3>Nhà cung cấp</h3></div>
              <button class="btn btn-primary btn-sm" data-act="add-supplier" ${choices.options.length ? "" : "disabled title='Không còn NCC đủ thông tin để thêm'"}>+ Thêm NCC</button>
            </div>
            ${list.length ? `<div class="supplier-list">${rows}</div>`
                : `<div class="callout"><i class="bi bi-exclamation-triangle"></i> Sản phẩm chưa có nhà cung cấp nên chưa thêm biến thể, chưa mở bán và chưa nhập hàng được.</div>`}
            <div class="muted small" style="margin-top:8px">Biến thể chỉ chọn được giống, sơ chế, mức rang, dạng mà các NCC này đã khai. Phiếu nhập từ NCC ngoài danh sách sẽ được cảnh báo.</div>
            ${inc.length ? `<div class="muted small" style="margin-top:6px"><i class="bi bi-info-circle"></i> ${inc.length} NCC cùng vùng chưa đủ thông tin nên chưa chọn được:
                ${inc.map((x) => `${esc(x.supplierName)} thiếu ${esc(x.missing)}`).join("; ")}. <a class="link" href="${NCC_PAGE}">Cập nhật ở Danh mục NCC</a></div>` : ""}
          </div>`;
    }

    /** 13/12 Mục Thành phần blend (chỉ sản phẩm loại Blend). */
    function renderBlendPanel() {
        const p = state.product;
        if (!BLEND_ENABLED || !isBlend(p)) return "";   // TẠM TẮT 14/12
        const parts = state.blend || [];
        return `
          <div class="panel">
            <div class="section-head">
              <div class="left"><h3>Thành phần blend</h3></div>
              <button class="btn btn-sm" data-act="blend">Sửa thành phần</button>
            </div>
            ${parts.length ? `<div class="table-wrap"><table class="grid grid-compact">
                <thead><tr><th>Vùng trồng</th><th>Loài · giống</th><th>Sơ chế</th><th class="num">Tỉ lệ</th><th>Ghi chú</th></tr></thead>
                <tbody>${parts.map((b) => `<tr><td>${esc(b.regionName || "")}</td>
                    <td>${esc([b.speciesName, b.varietyName].filter(Boolean).join(" · ") || "—")}</td>
                    <td>${esc(b.processName || "—")}</td><td class="num">${esc(Number(b.percent))}%</td><td>${esc(b.note || "")}</td></tr>`).join("")}</tbody>
              </table></div>
              <div class="muted small" style="margin-top:6px">Điểm vị ước tính của biến thể = trung bình theo tỉ lệ các thành phần.</div>`
            : `<div class="callout">Chưa khai thành phần. Khai ít nhất 2 thành phần (vùng, tỉ lệ) rồi thêm NCC của các vùng đó.</div>`}
          </div>`;
    }

    function renderVariantTable() {
        const list = state.variantStatus
            ? state.variants.filter((v) => v.status === state.variantStatus) : state.variants;
        const seg = [["", "Tất cả"], ["DRAFT", "Nháp"], ["ACTIVE", "Đang bán"], ["INACTIVE", "Ngừng bán"]]
            .map(([value, label]) => `<button type="button" data-vstatus="${value}" class="${state.variantStatus === value ? "active" : ""}">${label}</button>`).join("");
        const rows = list.map((v) => {
            const form = v.grindName ?? lookupName("grindSizes", v.grindSizeId);
            return `
            <tr class="clickable ${v.variantId === state.variantId ? "selected" : ""}" data-variant="${v.variantId}">
              <td><b>${esc(fullName(v))}</b>
                <div class="muted small">${form ? esc(form) : "Chưa chọn dạng nguyên hạt / cỡ xay"} · <span class="code-small">${esc(v.variantCode)}</span></div></td>
              <td class="num nowrap">${stockBadge(v)}<b>${esc(v.sellableQty ?? 0)}</b>
                ${v.pendingQty ? `<div class="muted small" title="Chưa có giá hoặc chờ xuất hủy">+${esc(v.pendingQty)} chờ xử lý</div>` : ""}</td>
              <td class="num nowrap">${priceCell(v)}</td>
              <td class="nowrap">${badge(v.status)}</td>
            </tr>`;
        }).join("");
        return `
          <div class="panel">
            <div class="section-head">
              <div class="left"><h3>Biến thể</h3><div class="seg">${seg}</div></div>
              <button class="btn btn-primary btn-sm" data-act="add-variant" ${state.product.status !== "ACTIVE" ? "disabled title='Sản phẩm đã ngừng bán'"
                  : !state.product.holding && !(state.suppliers || []).some((x) => x.usable) ? "disabled title='Thêm nhà cung cấp cho sản phẩm trước'" : ""}>+ Thêm biến thể</button>
            </div>
            ${list.length ? `
              <div class="table-wrap"><table class="grid grid-compact">
                <thead><tr><th>Biến thể</th><th class="num" title="Túi quầy bán được ngay (mọi khối lượng); chi tiết ở trang Tồn kho">Bán được</th><th class="num" title="Giá quầy đang bán theo từng khối lượng: lô còn hàng, có giá, chưa tới hạn chặn bán, hạn sớm nhất bán trước">Giá bán</th><th>Trạng thái</th></tr></thead>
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

        const required = isBlend(state.product) ? variantAttrs(state.product) : ATTRS.concat(PACK_ATTRS);
        const missing = required.map((a) => `<span class="${v[a.key] ? "ok" : "no"}">${v[a.key] ? '<i class="bi bi-check-lg"></i>' : '<i class="bi bi-x-lg"></i>'} ${a.label}</span>`).join("");
        const complete = required.every((a) => v[a.key]);
        return `
          <div class="panel" id="variantPanel">
            <div class="section-head">
              <div>
                <div class="variant-title">${esc(fullName(v))} ${badge(v.status)}</div>
                <div class="muted" style="margin-top:4px">${esc(subLine(v))}</div>
              </div>
              <div class="actions">
                <button class="btn btn-sm" data-act="edit-variant">Sửa</button>
                ${v.status !== "INACTIVE" ? '<button class="btn btn-sm" data-act="add-form" title="Cùng loại cà phê, bán ở dạng nguyên hạt hoặc cỡ xay khác">+ Thêm dạng khác</button>' : ""}
                ${v.status === "DRAFT" ? `<button class="btn btn-sm btn-success" data-act="${complete ? "activate-variant" : "complete-variant"}">Hoàn thiện và mở bán</button>` : ""}
                ${v.status === "INACTIVE" ? '<button class="btn btn-sm btn-success" data-act="activate-variant">Bán lại</button>' : ""}
                <details class="more-menu">
                  <summary class="btn btn-sm" title="Thao tác khác"><i class="bi bi-three-dots"></i> Thêm</summary>
                  <div class="more-list">
                    ${v.status !== "INACTIVE" ? '<button type="button" class="danger" data-act="deactivate-variant"><i class="bi bi-pause-circle"></i> Ngừng bán</button>' : ""}
                    <button type="button" class="danger" data-act="delete-variant"><i class="bi bi-trash"></i> Xóa biến thể</button>
                  </div>
                </details>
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

    /** 13/12 Tab Thông tin chỉ để xem; sửa giống, sơ chế, mức rang, dạng, tên hiển thị bằng nút Sửa. */
    function renderInfoTab() {
        const v = state.variant;
        const p = state.product;
        const val = (x, empty = "chưa chọn") => (x ? esc(x) : `<span class="missing">${empty}</span>`);
        const origin = isBlend(p)
            ? `<div><span>Thành phần</span><b>${val((state.blend || []).map((b) => `${b.regionName} ${Number(b.percent)}%`).join(", "), "chưa khai")}</b></div>`
            : `<div><span>Vùng trồng</span><b>${val(v.regionName, "theo sản phẩm")}</b></div>
               <div><span>Giống</span><b>${val(v.varietyName)}</b></div>
               <div><span>Sơ chế</span><b>${val(v.processName)}</b></div>`;
        return `
          ${v.traded ? `<div class="callout">${LOCK_NOTE}</div>` : ""}
          <div class="info-list">
            ${origin}
            <div><span>Mức rang</span><b>${val(v.roastName)}</b></div>
            <div><span>Dạng</span><b>${val(v.grindName)}</b></div>
            <div><span>Tên</span><b>${v.displayName ? "Tên hiển thị tự đặt" : "Tự ghép từ thuộc tính"}</b></div>
            <div><span>Mã biến thể</span><b><span class="chip-code">${esc(v.variantCode)}</span></b></div>
            <div><span>Ngày tạo</span><b>${dateTime(v.createdAt)}</b></div>
          </div>
          <div class="muted small" style="margin-top:8px">Sửa thông tin bằng nút <b>Sửa</b> ở trên.</div>`;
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
    // 14/12 Độ hợp vị hạt với cách pha (fn_taste_fit, cùng nhãn với quầy bán)
    const TASTE_FIT = {
        GREAT: ["badge-ACTIVE", "Rất hợp vị", 0],
        GOOD: ["badge-DRAFT", "Hợp vị", 1],
        POOR: ["badge-INACTIVE", "Ít hợp vị", 2],
    };

    function renderBrewTab() {
        const v = state.variant;
        const current = new Map(v.brewMethods.map((b) => [b.brewMethodId, b.note]));
        const whole = isWholeBeanGrind(v.grindSizeId);
        const taste = (m) => (state.tasteFits && state.tasteFits.get(Number(m.id))) || null;
        const rank = (m) => (TASTE_FIT[taste(m)] || [null, null, 3])[2] * 2 + (!whole && brewFit(m.id, v.grindSizeId) === "best" ? 0 : 1);
        // Xếp: rất hợp vị + hợp cỡ xay lên đầu
        const methods = (state.lookups.brewMethods || []).filter((m) => whole || brewFit(m.id, v.grindSizeId))
            .sort((a, b) => rank(a) - rank(b) || String(a.name).localeCompare(String(b.name), "vi"));
        const fitTag = (m) => {
            const t = TASTE_FIT[taste(m)];
            let html = t ? `<span class="badge ${t[0]}" style="margin-left:6px">${t[1]}</span>` : "";
            if (whole) return html;
            const fit = brewFit(m.id, v.grindSizeId);
            html += fit === "best" ? `<span class="badge badge-ACTIVE" style="margin-left:6px">Hợp ${esc(v.grindName || "")}</span>`
                : `<span class="badge badge-INACTIVE" style="margin-left:6px">Dùng được</span>`;
            return html;
        };
        // Gợi ý: tối đa 3 cách "Rất hợp vị" (xay sẵn thì ưu tiên hợp cỡ xay)
        const suggested = methods.filter((m) => taste(m) === "GREAT").slice(0, 3);
        if (!v.grindSizeId) {
            return `<div class="callout">Biến thể chưa có độ xay. Chọn độ xay ở nút <b>Sửa</b> trước.</div>`;
        }
        const auto = whole
            ? "Nguyên hạt: khách tự xay khi pha nên hợp mọi cách pha."
            : `Xay sẵn <b>${esc(v.grindName || "")}</b>: hệ thống tự gợi ý ${methods.length} cách pha hợp cỡ xay này.`;
        return `
          <form id="brewForm">
            <div class="callout">${auto} Ở đây chọn <b>tối đa 3</b> cách pha hợp khẩu vị nhất để đưa lên đầu ở quầy và trang khách. Không bắt buộc.
              <br>Nhãn <b>Rất hợp vị / Hợp vị / Ít hợp vị</b> tự tính từ thân, độ chua, mức rang của hạt so với cách pha (cùng nhãn ở quầy bán).
              ${suggested.length ? `<div style="margin-top:8px"><button type="button" class="btn btn-sm" id="btnBrewSuggest"
                  data-ids="${suggested.map((m) => m.id).join(",")}">Dùng gợi ý: ${esc(suggested.map((m) => m.name).join(", "))}</button></div>` : ""}</div>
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
        // 13/12 Bốn trạng thái lô dùng chung với trang Tồn kho
        const lotState = (l) => selling.has(l.lotId) ? '<span class="badge badge-ACTIVE">Đang bán</span>'
            : l.sellable ? '<span class="badge badge-INACTIVE" title="Quầy bán lô hết hạn sớm hơn trước">Bán sau</span>'
            : (l.toDispose || l.expired) ? '<span class="badge badge-LOW" title="Hết hạn, sát hạn hoặc quá độ tươi: quầy không bán, xuất hủy ở trang Tồn kho">Chờ hủy</span>'
            : '<span class="badge badge-DRAFT">Chưa có giá</span>';
        const freshTag = (l) => l.freshness ? `<span class="fresh-tag fresh-${esc(l.freshness)}">${esc(l.freshnessLabel)}</span>` : "";
        const profit = (l) => {
            if (l.salePrice == null || l.unitCost == null) return '<span class="muted">—</span>';
            const gain = Number(l.salePrice) - Number(l.unitCost);
            const pct = Number(l.salePrice) > 0 ? Math.round(gain * 100 / Number(l.salePrice)) : 0;
            return `<b class="${gain < 0 ? "text-red" : ""}">${money(gain)}</b><div class="muted small" title="Lãi so với giá bán">${pct}%</div>`;
        };
        const unpriced = all.filter((l) => l.quantityOnHand > 0 && l.salePrice == null).length;
        const rows = lots.map((l) => `
            <tr class="${l.quantityOnHand <= 0 ? "lot-empty" : ""}">
              <td class="nowrap"><span class="chip-code">${esc(l.lotCode)}</span><div style="margin-top:4px">${lotState(l)}</div></td>
              <td class="nowrap"><b>${weightLabel(l.weightG)}</b></td>
              <td class="nowrap">rang ${shortDate(l.roastDate)}<div style="margin-top:4px">${freshTag(l)}</div></td>
              <td class="nowrap">${shortDate(l.expiryDate)}</td>
              <td class="num"><b>${esc(l.quantityOnHand)}</b></td>
              <td class="num nowrap">${l.unitCost != null ? money(l.unitCost) : '<span class="muted">—</span>'}</td>
              <td class="num nowrap">${l.salePrice != null ? `<b>${money(l.salePrice)}</b>` : '<span class="missing">chưa có giá</span>'}
                ${l.markdownPct > 0 && l.sellPrice != null ? `<div class="small" style="color:var(--c-warn)" title="Lô giảm hương: quầy tự bán giá xả">xả −${esc(l.markdownPct)}%: ${money(l.sellPrice)}</div>` : ""}
                ${l.pendingPrice != null ? `<div class="muted small" title="Giá hẹn giờ" style="white-space:normal;min-width:120px"><i class="bi bi-alarm"></i> ${money(l.pendingPrice)} từ ${dateTime(l.pendingAt)}</div>` : ""}</td>
              <td class="num nowrap">${profit(l)}</td>
              <td><div class="row-actions">
                <button class="btn-link" data-lot="price" data-id="${l.lotId}">Đổi giá</button>
                <button class="btn-link" data-lot="history" data-id="${l.lotId}">Lịch sử</button>
              </div></td>
            </tr>`).join("");
        // 13/12 Tồn và mức báo sắp hết chỉ sửa ở trang Tồn kho; ở đây chỉ tóm tắt theo khối lượng
        const ws = state.weightStock || [];
        const stockLink = `../hieulnmth08470/kho-hang.html?keyword=${encodeURIComponent(v.variantCode)}`;
        const weightLine = ws.map((w) => {
            const cls = w.outOfStock ? "flag-bad" : w.lowStock ? "flag-warn" : "flag-muted";
            return `<span class="flag ${cls}" title="Mức báo sắp hết: ${esc(w.minStockLevel)} túi">${weightLabel(w.weightG)}: bán được <b>${esc(w.sellableQty)}</b>`
                + (w.pendingQty ? ` · ${esc(w.pendingQty)} chờ xử lý` : "") + `</span>`;
        }).join(" ");
        return `
          ${ws.length ? `<div class="weight-line">${weightLine}
              <a class="link" href="${stockLink}"><i class="bi bi-box-seam"></i> Tồn và mức báo ở trang Tồn kho</a></div>` : ""}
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
              <thead><tr><th>Lô · trạng thái</th><th>Khối lượng</th><th>Ngày rang · độ tươi</th><th>HSD</th><th class="num">Còn</th><th class="num">Giá vốn</th><th class="num">Giá bán</th><th class="num">Lãi / túi</th><th></th></tr></thead>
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
            "add-variant": () => variantForm(null),
            "edit-variant": () => variantForm(state.variant),
            "complete-variant": () => variantForm(state.variant),
            "add-supplier": addSupplierForm,
            "activate-variant": activateVariant,
            "deactivate-variant": deactivateVariant,
            "add-form": addFormVariant,
            // blend: blendForm,   // TẠM TẮT 14/12
            "delete-variant": deleteVariant,
        };
        $$("[data-act]", main).forEach((el) => {
            el.onclick = () => {
                const menu = el.closest("details");   // 13/12 đóng menu "Thêm" sau khi chọn
                if (menu) menu.removeAttribute("open");
                actions[el.dataset.act]();
            };
        });
        $$("[data-remove-supplier]", main).forEach((el) => {
            el.onclick = () => removeSupplier(Number(el.dataset.removeSupplier));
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
            // 14/12 nút "Dùng gợi ý": chọn các cách pha rất hợp vị (chưa lưu, bấm Lưu để lưu)
            const suggestBtn = $("#btnBrewSuggest", brewForm);
            if (suggestBtn) suggestBtn.onclick = () => {
                const ids = suggestBtn.dataset.ids.split(",");
                $$("input[type=checkbox]", brewForm).forEach((box) => {
                    box.checked = ids.includes(box.value);
                    $(`[name=note_${box.value}]`, brewForm).disabled = !box.checked;
                });
            };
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
