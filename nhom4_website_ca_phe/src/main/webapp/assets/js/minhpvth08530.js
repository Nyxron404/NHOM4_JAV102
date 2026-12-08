/* =====================================================================
 * Trang quản lý sản phẩm — phần Phạm Văn Minh (UC51 – UC80)
 * Gọi API: ../api/products, ../api/variants, ../api/variant-images,
 *          ../api/product-lookups
 * Mô hình 3 lớp: Sản phẩm → Biến thể (= 1 loại túi: thuộc tính + độ xay + khối lượng) → Lô.
 * Giá bán chỉ nằm ở lô (lots.sale_price), đổi giá ở tab "Lô & giá bán" của biến thể.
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
    const STATUS_TEXT = { ACTIVE: "Đang bán", INACTIVE: "Ngừng KD", DRAFT: "Nháp" };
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
        productStatus: "",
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
        lotSort: "new",        // "new" | "old" (FIFO)
        lotShowEmpty: false,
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

    async function loadProducts() {
        const list = $("#productList");
        if (!state.products || !state.products.length) {
            list.innerHTML = `<div class="empty loading">Đang tải...</div>`;
            $("#productCount").textContent = "";
        }
        try {
            state.products = await api("products", {
                params: { keyword: state.keyword, status: state.productStatus },
            });
        } catch (e) {
            list.innerHTML = `<div class="empty error"><i class="bi bi-exclamation-triangle"></i> ${esc(e.message)}
                <div style="margin-top:10px"><button type="button" class="btn btn-sm" id="btnRetryProducts">Thử lại</button></div></div>`;
            $("#btnRetryProducts").onclick = () => loadProducts();
            return;
        }
        $("#productCount").textContent = `${state.products.length} sản phẩm`;
        if (!state.products.length) {
            list.innerHTML = `<div class="empty"><div class="big"><i class="bi bi-cup-hot"></i></div>Không có sản phẩm phù hợp</div>`;
            return;
        }
        list.innerHTML = state.products.map((p) => `
            <div class="product-item ${p.productId === state.productId ? "selected" : ""}" data-id="${p.productId}">
              <div class="row"><span class="name">${esc(p.productName)}</span>${badge(p.status)}</div>
              <div class="code">${esc(p.productCode)}</div>
              <div class="counts">${p.variantCount} biến thể · ${p.activeVariantCount} đang bán</div>
            </div>`).join("");
        $$(".product-item", list).forEach((el) => {
            el.onclick = () => selectProduct(Number(el.dataset.id));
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
            const [variant, lots, weightStock] = await Promise.all([
                api("variants", { params: { id: state.variantId } }),
                api("variants", { params: { lotsOf: state.variantId } }),
                api("variants", { params: { weightStockOf: state.variantId } }),
            ]);
            state.variant = variant;
            state.lots = lots;
            state.weightStock = weightStock;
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
                  <input name="variantCode" maxlength="40"></div>
                <div class="field full" style="border:1px dashed #d9b98f;background:#fffaf3;border-radius:10px;padding:10px 14px">
                  <label>Tên biến thể sẽ lưu <span class="muted small">(POS, hóa đơn, kho, báo cáo hiện đúng tên này)</span></label>
                  <div id="pvName" style="font-size:17px;font-weight:700"></div>
                  <div class="muted small" id="pvSub"></div>
                  <div class="muted small" id="pvStatus" style="margin-top:4px"></div></div>
              </div>`,
            onSubmit: async (formData) => {
                const fields = formToObject(formData);
                delete fields.supplierId;
                delete fields.baseName;
                fields.productId = state.productId;
                fields.variantName = storedName(current());
                if (!fields.variantName) throw new Error("Tên gốc không được để trống");
                if (!codeTouched) fields.variantCode = "";   // server sinh mã từ tên, trùng thì thêm -2, -3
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
            if (!codeTouched) field("variantCode").value = autoCode(storedName(v));
            const ready = VATTRS.concat(PACK_ATTRS).every((a) => v[a.key]) && p.regionId && p.status === "ACTIVE";
            $("#pvStatus", form).innerHTML = `Khi lưu: ${badge(ready ? "ACTIVE" : "DRAFT")}`;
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
                  <input name="variantCode" maxlength="40" value="${esc(v.variantCode)}"></div>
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
                  <input name="variantCode" maxlength="40" value="${/^(VAR_)?DRAFT/i.test(v.variantCode) ? "" : esc(v.variantCode)}"></div>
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
        };
        form.addEventListener("input", preview);
        form.addEventListener("change", preview);
        preview();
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
                <div class="stat"><b>${p.activeVariantCount}</b><span>đang bán</span></div>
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
        const seg = [["", "Tất cả"], ["DRAFT", "Nháp"], ["ACTIVE", "Đang bán"], ["INACTIVE", "Ngừng KD"]]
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
              <td class="num nowrap">${v.currentPrice != null ? money(v.currentPrice) : '<span class="muted">—</span>'}</td>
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
                <thead><tr><th>Biến thể <span class="muted small">(vùng · rang · độ xay)</span></th><th>Mã</th><th class="num" title="Tổng túi còn bán được (mọi khối lượng); chi tiết ở tab Lô &amp; giá bán">Tồn</th><th class="num" title="Giá của lô còn hàng sẽ bán trước (FIFO theo hạn dùng)">Giá bán</th><th>Trạng thái</th></tr></thead>
                <tbody>${rows}</tbody></table></div>`
            : `<div class="empty">Chưa có biến thể${state.variantStatus ? " ở trạng thái này" : ""}.</div>`}
          </div>`;
    }

    function renderVariantPanel() {
        const v = state.variant;
        const tabs = [
            ["info", "Thông tin"],
            ["flavor", "Hương vị"],
            ["brew", "Phương pháp pha", v.brewMethods.length],
            ["images", "Ảnh", v.images.length],
            ["lots", "Lô & giá bán", state.lots.length],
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
            <div><span>Giá bán hiện tại</span><b>${v.currentPrice != null ? money(v.currentPrice) : "—"}</b></div>
            <div><span>Ngày tạo</span><b>${dateTime(v.createdAt)}</b></div>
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

    function renderBrewTab() {
        const v = state.variant;
        const current = new Map(v.brewMethods.map((b) => [b.brewMethodId, b.note]));
        const methods = state.lookups.brewMethods || [];
        const suggested = methods.filter((m) => brewFit(m.id, v.grindSizeId) === "best");
        // Chưa gán phương pháp nào -> tự tick sẵn các phương pháp khuyên dùng cho độ xay (chưa lưu)
        const autoTick = v.brewMethods.length === 0 && suggested.length > 0;
        const checked = (m) => current.has(m.id) || (autoTick && brewFit(m.id, v.grindSizeId) === "best");
        const fitTag = (m) => {
            const fit = brewFit(m.id, v.grindSizeId);
            if (fit === "best") return `<span class="badge badge-ACTIVE" style="margin-left:6px">Hợp ${esc(v.grindName || "")}</span>`;
            if (fit === "ok") return `<span class="badge badge-INACTIVE" style="margin-left:6px">Dùng được</span>`;
            return "";
        };
        let hint;
        if (!v.grindSizeId) {
            hint = "Biến thể chưa có độ xay nên chưa gợi ý được. Chọn độ xay ở nút <b>Sửa</b> để có gợi ý.";
        } else if (!suggested.length) {
            hint = `Danh mục chưa có phương pháp nào khai báo hợp với <b>${esc(v.grindName || "độ xay này")}</b>`
                + " (VD nguyên hạt: khách tự xay) — hãy chọn tay.";
        } else if (autoTick) {
            hint = `Đã <b>tự tick sẵn</b> phương pháp hợp với <b>${esc(v.grindName)}</b> theo danh mục. Xem lại rồi bấm <b>Lưu</b> (chưa lưu).`;
        } else {
            hint = `Nhãn xanh = phương pháp khuyên dùng cho <b>${esc(v.grindName)}</b> theo danh mục.
                <button type="button" class="btn btn-sm" id="brewSuggest">Chọn theo độ xay</button>`;
        }
        return `
          <form id="brewForm">
            <p class="muted">Gán phương pháp pha cho biến thể: chọn từ danh mục phương pháp pha (phần Danh mục quản lý),
              có thể ghi chú riêng cho biến thể (liều, nhiệt độ, thời gian…).</p>
            <div class="callout">${hint}</div>
            ${methods.length ? methods.map((m) => `
              <div class="brew-row">
                <input type="checkbox" name="brewMethodId" value="${m.id}" ${checked(m) ? "checked" : ""}>
                <div class="bname"><b>${esc(m.name)}</b>${fitTag(m)}<span>${esc(m.detail || "")}</span></div>
                <input type="text" name="note_${m.id}" maxlength="500" placeholder="Ghi chú gợi ý (liều, nhiệt độ, thời gian...)"
                       value="${esc(current.get(m.id) || "")}" ${checked(m) ? "" : "disabled"}>
              </div>`).join("") : '<p class="muted">Chưa có phương pháp pha trong danh mục.</p>'}
            <div class="form-foot"><button type="submit" class="btn btn-primary">Lưu phương pháp pha</button></div>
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
        let lots = all.filter((l) => state.lotShowEmpty || l.quantityOnHand > 0);
        lots = lots.slice().sort((a, b) => {
            const diff = String(a.importDate).localeCompare(String(b.importDate)) || (a.lotId - b.lotId);
            return state.lotSort === "old" ? diff : -diff;
        });
        const hidden = all.filter((l) => l.quantityOnHand <= 0).length;
        const unpriced = all.filter((l) => l.quantityOnHand > 0 && l.salePrice == null).length;
        const rows = lots.map((l) => `
            <tr class="${l.quantityOnHand <= 0 ? "lot-empty" : ""}">
              <td><span class="chip-code">${esc(l.lotCode)}</span>${l.expired ? ' <span class="badge badge-LOW">hết hạn</span>' : ""}</td>
              <td class="nowrap"><b>${weightLabel(l.weightG)}</b></td>
              <td class="nowrap">${shortDate(l.importDate)}</td>
              <td class="nowrap">${shortDate(l.roastDate)}</td>
              <td class="nowrap">${shortDate(l.expiryDate)}</td>
              <td class="num"><b>${esc(l.quantityOnHand)}</b></td>
              <td class="num">${l.salePrice != null ? `<b>${money(l.salePrice)}</b>` : '<span class="missing">chưa có giá</span>'}
                ${l.pendingPrice != null ? `<div class="muted small" title="Giá hẹn giờ"><i class="bi bi-alarm"></i> ${money(l.pendingPrice)} từ ${dateTime(l.pendingAt)}</div>` : ""}</td>
              <td><div class="row-actions">
                <button class="btn-link" data-lot="price" data-id="${l.lotId}">Đổi giá</button>
                <button class="btn-link" data-lot="history" data-id="${l.lotId}">Lịch sử</button>
              </div></td>
            </tr>`).join("");
        const ws = state.weightStock || [];
        const stockRows = ws.map((w) => {
            const status = w.outOfStock ? '<span class="badge badge-LOW">Hết hàng</span>'
                : w.lowStock ? '<span class="badge badge-LOW">Tồn thấp</span>'
                : '<span class="badge badge-ACTIVE">Đủ hàng</span>';
            return `
            <tr>
              <td><b>${weightLabel(w.weightG)}</b></td>
              <td class="muted small">${esc(w.lotBreakdown || "—")}</td>
              <td class="num"><b>${esc(w.quantityOnHand)}</b></td>
              <td class="num nowrap"><input class="min-input" type="number" min="0" data-wmin="${w.weightG}" value="${esc(w.minStockLevel)}" style="width:70px;text-align:right">
                <div class="muted small">${w.isAutoMin ? "tự động"
                    : `đã sửa · <a href="#" data-wreset="${w.weightG}"><i class="bi bi-arrow-counterclockwise"></i> tự động (${esc(w.autoMin)})</a>`}</div></td>
              <td>${status}</td>
            </tr>`;
        }).join("");
        return `
          <h4 style="margin:4px 0 8px">Tồn theo khối lượng</h4>
          ${ws.length ? `
            <div class="table-wrap"><table class="grid compact">
              <thead><tr><th>Khối lượng</th><th>Các lô còn hàng</th><th class="num">Tồn</th><th class="num">Tối thiểu</th><th>Trạng thái</th></tr></thead>
              <tbody>${stockRows}</tbody></table></div>`
            : '<div class="empty">Chưa có lô nào.</div>'}
          <h4 style="margin:16px 0 8px">Lô &amp; giá bán</h4>
          ${unpriced ? `<div class="callout">Có <b>${unpriced}</b> lô còn hàng <b>chưa có giá</b> — lô chưa có giá thì quầy không bán được.</div>` : ""}
          <div class="lot-panel-head">
            <b>Lô của ${esc(fullName(v))}</b>
            <div class="seg">
              <button type="button" data-lotsort="new" class="${state.lotSort === "new" ? "active" : ""}">Mới nhất trên cùng</button>
              <button type="button" data-lotsort="old" class="${state.lotSort === "old" ? "active" : ""}">Cũ nhất trên cùng (FIFO)</button>
            </div>
            <label class="lot-empty-toggle"><input type="checkbox" data-lotempty ${state.lotShowEmpty ? "checked" : ""}>
              Hiện lô đã hết${hidden ? ` (${hidden})` : ""}</label>
          </div>
          ${lots.length ? `
            <div class="table-wrap"><table class="grid compact lot-table">
              <thead><tr><th>Mã lô</th><th>Khối lượng</th><th>Ngày nhập</th><th>Ngày rang</th><th>HSD</th><th class="num">Còn</th><th class="num">Giá bán</th><th></th></tr></thead>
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
                    const note = $(`[name=note_${box.value}]`, brewForm);
                    note.disabled = !box.checked;
                    if (box.checked) note.focus();
                };
            });
            const suggestBtn = $("#brewSuggest", brewForm);
            if (suggestBtn) suggestBtn.onclick = () => {
                // Tick các phương pháp khuyên dùng cho độ xay; giữ nguyên các ô đã tick
                $$("input[type=checkbox]", brewForm).forEach((box) => {
                    if (brewFit(box.value, state.variant.grindSizeId) === "best" && !box.checked) {
                        box.checked = true;
                        $(`[name=note_${box.value}]`, brewForm).disabled = false;
                    }
                });
                toast("Đã tick theo độ xay — bấm Lưu để lưu");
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
        $$("[data-lotempty]", body).forEach((box) => {
            box.onchange = () => {
                state.lotShowEmpty = box.checked;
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
