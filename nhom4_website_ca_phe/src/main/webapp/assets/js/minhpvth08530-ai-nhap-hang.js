/* Quét ảnh phiếu nhập bằng AI (Phạm Văn Minh - minhpvth08530)
   Ảnh -> POST ai-stock-in (action=scan) -> Ollama trả JSON hóa đơn -> điền form
   Form: Nhà cung cấp / Địa chỉ / SĐT / STT | Tên | ĐVT | SL | Giá | Thành tiền / Tổng / Tổng viết chữ / Ngày
   Xác nhận -> POST ai-stock-in (action=confirm) -> tạo phiếu nhập AI + lô LOTddMM-nnn + cộng tồn */
(function () {
    "use strict";

    const AI_URL = location.pathname;                                    // /<ctx>/minhpvth08530/ai-stock-in
    const CTX = AI_URL.replace(/\/quangndth08631\/ai-stock-in.*$/, "");
    
    const $ = (s) => document.querySelector(s);
    const state = { suppliers: [], variants: [], mappings: [], file: null, busy: false,
                    work: null,        // ảnh đã xoay / cắt (Blob) để gửi AI; null = dùng ảnh gốc
                    hash: null,        // SHA-256 ảnh gốc
                    duplicate: null,   // phiếu nhập cũ có cùng ảnh
                    xhr: null };       // yêu cầu quét đang chạy (để Hủy)

    const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (m) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[m]));
    const num = (v) => { const n = Number(String(v ?? "").replace(/[^\d-]/g, "")); return Number.isFinite(n) ? n : 0; };
    const money = (n) => Number(n || 0).toLocaleString("vi-VN") + " đ";
    const norm = (s) => String(s || "").normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/gi, "d").toLowerCase().replace(/\s+/g, " ").trim();
    const digits = (s) => { let d = String(s || "").replace(/\D/g, ""); if (d.startsWith("84") && d.length >= 11) d = "0" + d.slice(2); return d; };
    const itemCode = (name) => String(name || "").trim().replace(/\s+/g, " ").slice(0, 50).toLowerCase();
    const today = () => new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10);
    function setStatus(text, kind) {
        const el = $("#status");
        el.textContent = text || "";
        el.className = "status" + (kind ? " " + kind : "");
    }
    const toast = (m, t) => (window.cmsToast ? window.cmsToast(m, t) : console.log(m));

    /* ---------------- Đọc số thành chữ (kiểm tra "Tổng viết chữ") ---------------- */
    const DIGITS = ["không", "một", "hai", "ba", "bốn", "năm", "sáu", "bảy", "tám", "chín"];
    function readTriple(n, full) {
        const h = Math.floor(n / 100), t = Math.floor((n % 100) / 10), u = n % 10, out = [];
        if (full || h) out.push(DIGITS[h] + " trăm");
        if (t > 1) out.push(DIGITS[t] + " mươi");
        else if (t === 1) out.push("mười");
        else if (u && (full || h)) out.push("lẻ");
        if (u) out.push(u === 5 && t ? "lăm" : u === 1 && t > 1 ? "mốt" : u === 4 && t > 1 ? "tư" : DIGITS[u]);
        return out.join(" ");
    }
    function toWords(n) {
        n = Math.floor(Math.abs(n));
        if (!n) return "Không đồng";
        const units = ["", " nghìn", " triệu", " tỷ", " nghìn tỷ", " triệu tỷ"], parts = [];
        let i = 0;
        while (n > 0) {
            const g = n % 1000;
            n = Math.floor(n / 1000);
            if (g) parts.unshift(readTriple(g, n > 0) + units[i]);
            i++;
        }
        const s = parts.join(" ").replace(/\s+/g, " ").trim();
        return s.charAt(0).toUpperCase() + s.slice(1) + " đồng";
    }

    /* ---------------- Danh mục ---------------- */
    async function loadLookups() {
        const res = await fetch(AI_URL + "?action=lookups", { cache: "no-store" });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || "Không tải được danh mục");
        state.suppliers = data.suppliers || [];
        state.variants = data.variants || [];
        state.mappings = data.mappings || [];
        renderSupplierSelect();
    }

    function renderSupplierSelect(selected) {
        const sel = $("#supplierId");
        sel.innerHTML = `<option value="NEW">+ NCC mới, tạo khi nhập kho</option>` +
            state.suppliers.map((s) => `<option value="${s.id}">${esc(s.name)}${s.phone ? " · " + esc(s.phone) : ""}</option>`).join("");
        sel.value = selected != null ? String(selected) : "NEW";
        updateSupplierHint();
    }

    /** Tìm NCC theo SĐT, rồi theo tên (bỏ dấu) */
    function matchSupplier() {
        const phone = digits($("#supplierPhone").value);
        const name = norm($("#supplierName").value);
        let found = phone ? state.suppliers.find((s) => digits(s.phone) === phone) : null;
        if (!found && name) found = state.suppliers.find((s) => norm(s.name) === name);
        if (!found && name.length >= 4) found = state.suppliers.find((s) => norm(s.name).includes(name) || name.includes(norm(s.name)));
        $("#supplierId").value = found ? String(found.id) : "NEW";
        updateSupplierHint();
        applyMappings();
    }

    function updateSupplierHint() {
        const v = $("#supplierId").value;
        const hint = $("#supplierHint");
        if (v === "NEW") {
            hint.className = "hint warn";
            hint.textContent = "Chưa có trong hệ thống — sẽ tạo NCC mới từ tên, địa chỉ, SĐT ở trên.";
        } else {
            const s = state.suppliers.find((x) => String(x.id) === v);
            hint.className = "hint";
            hint.textContent = s ? `Mã ${s.code}${s.address ? " · " + s.address : ""}` : "";
        }
    }

    /* ---------------- Bảng dòng hàng ----------------
       Mỗi dòng hàng = 1 <tr class="main-row"> (STT | Tên | ĐVT | SL | Giá | Thành tiền | Chi tiết)
                     + 1 <tr class="detail-row"> "Chỉnh sửa thông tin chi tiết" (Biến thể, Ngày rang, Hạn sử dụng) */
    const mainRows = () => [...$("#rows").querySelectorAll("tr.main-row")];
    const detailOf = (tr) => tr.nextElementSibling;
    const field = (tr, n) => tr.querySelector(`[name=${n}]`) || detailOf(tr).querySelector(`[name=${n}]`);

    function variantOptions(selected) {
        return `<option value="">— Chọn biến thể —</option>`
            + state.variants.map((v) =>
                `<option value="${v.id}"${String(v.id) === String(selected) ? " selected" : ""}>${esc(v.name)}</option>`
            ).join("");
    }

    function addRow(item = {}) {
        const tr = document.createElement("tr");
        tr.className = "main-row";
        tr.innerHTML = `
            <td class="stt"></td>
            <td><input class="inp" name="itemName" value="${esc(item.name)}" placeholder="Tên hàng trên hóa đơn"></td>
            <td><input class="inp" name="unit" value="${esc(item.unit)}" placeholder="gói"></td>
            <td><input class="inp" name="quantity" inputmode="numeric" value="${num(item.quantity) > 0 ? num(item.quantity) : 1}"></td>
            <td><input class="inp" name="unitPrice" inputmode="numeric" value="${num(item.unitPrice)}"></td>
            <td class="num amount"></td>
            <td><button type="button" class="btn btn-sm btn-detail" title="Chỉnh sửa thông tin chi tiết"></button></td>
            <td><button type="button" class="btn btn-sm del" title="Xóa dòng"><i class="bi bi-x-lg"></i></button></td>`;
        const dt = document.createElement("tr");
        dt.className = "detail-row closed";
        dt.innerHTML = `
            <td colspan="8">
                <div class="detail-box">
                    <div class="detail-title">Chỉnh sửa thông tin chi tiết</div>
                    <div class="f">
                        <label>Biến thể trong kho</label>
                        <select class="inp" name="variantId">${variantOptions(item.variantId)}</select>
                        <span class="map-tag"></span>
                        <span class="hint">Chưa có biến thể? Tạo ở trang <a href="${CTX}/pages/minhpvth08530/minhpvth08530.html" target="_blank">Sản phẩm &amp; giá bán</a> — quay lại đây danh sách tự cập nhật</span>
                    </div>
                    <div class="f">
                        <label>Ngày rang</label>
                        <input class="inp" type="date" name="roastDate" value="${esc(validDate(item.roastDate))}">
                    </div>
                    <div class="f">
                        <label>Hạn sử dụng</label>
                        <input class="inp" type="date" name="expiryDate" value="${esc(validDate(item.expiryDate))}">
                    </div>
                </div>
            </td>`;
        tr.dataset.aiAmount = num(item.amount) || "";
        $("#rows").append(tr, dt);

        tr.querySelector(".del").onclick = () => { tr.remove(); dt.remove(); renumber(); recalc(); };
        tr.querySelector(".btn-detail").onclick = () => toggleDetail(tr);
        tr.querySelector("[name=itemName]").addEventListener("change", () => applyMappings(tr));
        tr.querySelectorAll("[name=quantity],[name=unitPrice]").forEach((i) => i.addEventListener("input", () => {
            tr.dataset.aiAmount = "";            // người dùng đã sửa -> bỏ so sánh với thành tiền AI đọc
            recalc();
        }));
        const sel = dt.querySelector("[name=variantId]");
        sel.dataset.prev = sel.value;
        sel.addEventListener("change", () => {
            markTag(tr, null);
            sel.dataset.prev = sel.value;
            updateDetailState(tr);
        });
        dt.querySelectorAll("[type=date]").forEach((i) => i.addEventListener("change", () => updateDetailState(tr)));
        renumber();
        updateDetailState(tr);
        return tr;
    }

    function renumber() {
        mainRows().forEach((tr, i) => { tr.querySelector(".stt").textContent = i + 1; });
    }

    /** Dòng đã đủ thông tin chi tiết chưa (biến thể + hạn sử dụng, ngày rang <= HSD) */
    function missingOf(tr) {
        const miss = [];
        if (!field(tr, "variantId").value) miss.push("biến thể");
        const exp = field(tr, "expiryDate").value, roast = field(tr, "roastDate").value;
        if (!exp) miss.push("hạn sử dụng");
        else if (roast && roast > exp) miss.push("ngày rang sau HSD");
        return miss;
    }

    function updateDetailState(tr) {
        const btn = tr.querySelector(".btn-detail");
        const open = !detailOf(tr).classList.contains("closed");
        const miss = missingOf(tr);
        btn.className = "btn btn-sm btn-detail " + (miss.length ? "miss" : "ok");
        btn.innerHTML = (miss.length ? '<i class="bi bi-exclamation-triangle"></i> Thiếu' : '<i class="bi bi-check-lg"></i> Đủ')
            + (open ? ' <i class="bi bi-chevron-up"></i>' : ' <i class="bi bi-chevron-down"></i>');
        btn.title = miss.length ? "Còn thiếu: " + miss.join(", ") : "Chỉnh sửa thông tin chi tiết";
    }

    function toggleDetail(tr, force) {
        const dt = detailOf(tr);
        const open = force ?? dt.classList.contains("closed");
        dt.classList.toggle("closed", !open);
        updateDetailState(tr);
    }

    function recalc() {
        let sum = 0;
        for (const tr of mainRows()) {
            const qty = num(field(tr, "quantity").value);
            const price = num(field(tr, "unitPrice").value);
            const amount = qty * price;
            sum += amount;
            const cell = tr.querySelector(".amount");
            cell.textContent = amount.toLocaleString("vi-VN");
            const ai = num(tr.dataset.aiAmount);
            const off = ai && ai !== amount;
            cell.title = off ? `Hóa đơn ghi ${ai.toLocaleString("vi-VN")} — kiểm tra lại SL / giá` : "";
            cell.style.color = off ? "#b54708" : "";
            cell.style.fontWeight = off ? "700" : "";
        }
        $("#sumAmount").textContent = money(sum);
        $("#sumWords").textContent = toWords(sum);
        const aiTotal = num($("#aiTotal").value);
        const chk = $("#totalCheck");
        if (!aiTotal) { chk.className = "hint"; chk.textContent = ""; $("#aiTotal").classList.remove("warn"); return; }
        const ok = aiTotal === sum;
        $("#aiTotal").classList.toggle("warn", !ok);
        chk.className = "hint" + (ok ? "" : " warn");
        chk.innerHTML = ok ? '<i class="bi bi-check-lg"></i> Khớp với tổng các dòng.'
            : `<i class="bi bi-exclamation-triangle"></i> Lệch ${money(Math.abs(aiTotal - sum))} so với tổng các dòng — kiểm tra lại.`;
    }

    function markTag(tr, kind) {
        const tag = detailOf(tr).querySelector(".map-tag");
        tag.innerHTML = kind === "map" ? `<span class="tag tag-map">tự khớp theo lần nhập trước</span>`
            : "";
    }

    /** Tự chọn biến thể theo ánh xạ (NCC, tên hàng) đã lưu */
    function applyMappings(onlyRow) {
        const sid = $("#supplierId").value;
        if (sid === "NEW") return;
        for (const tr of onlyRow ? [onlyRow] : mainRows()) {
            const sel = field(tr, "variantId");
            if (sel.value && !onlyRow) continue;
            const code = itemCode(field(tr, "itemName").value);
            const m = state.mappings.find((x) => String(x.supplierId) === sid && String(x.itemCode).toLowerCase() === code);
            if (m) { sel.value = String(m.variantId); sel.dataset.prev = sel.value; markTag(tr, "map"); }
            updateDetailState(tr);
        }
    }

    /* ---------------- Quét ảnh ---------------- */
    function setFile(file) {
        if (!file) return;
        if (!/^image\/(jpeg|png|webp)$/.test(file.type)) { setStatus("Chỉ nhận ảnh JPG, PNG hoặc WEBP.", "err"); return; }
        if (file.size > 10 * 1024 * 1024) { setStatus("Ảnh lớn hơn 10MB.", "err"); return; }
        state.file = file;
        state.work = null;
        cancelCrop();
        showPreview(file);
        $("#imgTools").hidden = false;
        $("#btnScan").disabled = false;
        setStatus("Bấm \"Đọc ảnh bằng AI\" để điền form, hoặc nhập tay bên phải. Ảnh nghiêng thì xoay / cắt trước.");
        checkDuplicate(file);
    }

    function showPreview(blob) {
        const prev = $("#preview");
        if (prev.dataset.url) URL.revokeObjectURL(prev.dataset.url);
        prev.dataset.url = URL.createObjectURL(blob);
        prev.src = prev.dataset.url;
        prev.style.display = "block";
    }

    /* ---------------- (2) Cảnh báo ảnh đã nhập kho ----------------
       Mã SHA-256 của ảnh gốc; server so với purchase_invoices.invoice_image_sha256 */
    async function sha256Hex(blob) {
        if (!window.crypto?.subtle) return null;   // trang không chạy HTTPS: bỏ qua, server vẫn kiểm tra lúc nhập kho
        const digest = await crypto.subtle.digest("SHA-256", await blob.arrayBuffer());
        return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
    }

    function duplicateText(d) {
        const status = d.status === "CONFIRMED" ? "đã nhập kho" : "đang nháp";
        return `Ảnh này đã dùng cho phiếu nhập ${d.invoiceNo} (${d.supplierName}, ngày HĐ ${d.invoiceDate ? d.invoiceDate.split("-").reverse().join("/") : "?"}, `
            + `${status}${d.createdBy ? ", " + d.createdBy : ""} lúc ${d.createdAt}).`;
    }

    async function checkDuplicate(file) {
        const box = $("#dupWarn");
        box.hidden = true;
        state.hash = null;
        state.duplicate = null;
        try {
            const hash = await sha256Hex(file);
            if (!hash || state.file !== file) return;
            state.hash = hash;
            const res = await fetch(AI_URL + "?action=checkImage&hash=" + hash, { cache: "no-store" });
            const data = await res.json().catch(() => ({}));
            if (state.file !== file || !data.duplicate) return;
            state.duplicate = data.duplicate;
            box.innerHTML = `<i class="bi bi-exclamation-triangle"></i> ${esc(duplicateText(data.duplicate))}
                <br>Kiểm tra kỹ để không nhập kho 2 lần.`;
            box.hidden = false;
        } catch (e) {
            /* không kiểm tra được thì thôi, server vẫn chặn lúc xác nhận */
        }
    }

    /* ---------------- (4) Xoay / cắt ảnh trước khi quét ----------------
       Chỉ đổi ảnh gửi cho AI; ảnh lưu kèm phiếu nhập vẫn là ảnh gốc. */
    function currentImage() { return state.work || state.file; }

    async function loadBitmap(blob) {
        if (window.createImageBitmap) return createImageBitmap(blob);
        return new Promise((resolve, reject) => {
            const img = new Image();
            img.onload = () => resolve(img);
            img.onerror = reject;
            img.src = URL.createObjectURL(blob);
        });
    }

    function canvasBlob(canvas) {
        return new Promise((resolve) => canvas.toBlob(resolve, "image/jpeg", 0.92));
    }

    async function rotate(deg) {
        if (!state.file || state.busy) return;
        const bmp = await loadBitmap(currentImage());
        const canvas = document.createElement("canvas");
        canvas.width = bmp.height;
        canvas.height = bmp.width;
        const ctx = canvas.getContext("2d");
        ctx.translate(canvas.width / 2, canvas.height / 2);
        ctx.rotate(deg * Math.PI / 180);
        ctx.drawImage(bmp, -bmp.width / 2, -bmp.height / 2);
        bmp.close?.();
        state.work = await canvasBlob(canvas);
        cancelCrop();
        showPreview(state.work);
    }

    function originalImage() {
        if (!state.file || state.busy) return;
        state.work = null;
        cancelCrop();
        showPreview(state.file);
    }

    const crop = { on: false, start: null, rect: null };

    /* Khung ảnh thật bên trong <img> (object-fit: contain có thể chừa viền trống) */
    function imageBox() {
        const img = $("#preview");
        const r = img.getBoundingClientRect();
        const scale = Math.min(r.width / img.naturalWidth, r.height / img.naturalHeight);
        const w = img.naturalWidth * scale, h = img.naturalHeight * scale;
        return { left: r.left + (r.width - w) / 2, top: r.top + (r.height - h) / 2, width: w, height: h, scale };
    }

    function startCrop() {
        if (!state.file || state.busy) return;
        crop.on = true;
        crop.rect = null;
        $("#scanBox").classList.add("cropping");
        $("#cropActions").hidden = false;
        $("#btnCropApply").disabled = true;
        setStatus("Kéo chuột (hoặc ngón tay) trên ảnh để chọn vùng hóa đơn, rồi bấm Áp dụng.");
    }

    function cancelCrop() {
        crop.on = false;
        crop.rect = null;
        crop.start = null;
        $("#scanBox")?.classList.remove("cropping");
        const sel = $("#cropRect");
        if (sel) sel.hidden = true;
        const actions = $("#cropActions");
        if (actions) actions.hidden = true;
    }

    function drawCropRect() {
        const sel = $("#cropRect");
        if (!crop.rect) { sel.hidden = true; return; }
        const host = $("#scanBox").getBoundingClientRect();
        const box = imageBox();
        Object.assign(sel.style, {
            left: (box.left - host.left + crop.rect.x * box.width) + "px",
            top: (box.top - host.top + crop.rect.y * box.height) + "px",
            width: (crop.rect.w * box.width) + "px",
            height: (crop.rect.h * box.height) + "px",
        });
        sel.hidden = false;
    }

    function cropPoint(e) {
        const box = imageBox();
        const clamp = (v) => Math.min(1, Math.max(0, v));
        return { x: clamp((e.clientX - box.left) / box.width), y: clamp((e.clientY - box.top) / box.height) };
    }

    function bindCrop() {
        const img = $("#preview");
        img.addEventListener("pointerdown", (e) => {
            if (!crop.on) return;
            e.preventDefault();
            img.setPointerCapture(e.pointerId);
            crop.start = cropPoint(e);
            crop.rect = null;
            drawCropRect();
        });
        img.addEventListener("pointermove", (e) => {
            if (!crop.on || !crop.start) return;
            const p = cropPoint(e);
            crop.rect = { x: Math.min(p.x, crop.start.x), y: Math.min(p.y, crop.start.y),
                          w: Math.abs(p.x - crop.start.x), h: Math.abs(p.y - crop.start.y) };
            drawCropRect();
        });
        img.addEventListener("pointerup", () => {
            if (!crop.on) return;
            crop.start = null;
            const ok = crop.rect && crop.rect.w > 0.05 && crop.rect.h > 0.05;
            if (!ok) { crop.rect = null; drawCropRect(); }
            $("#btnCropApply").disabled = !ok;
        });
        window.addEventListener("resize", () => { if (crop.on) drawCropRect(); });
    }

    async function applyCrop() {
        if (!crop.rect) return;
        const bmp = await loadBitmap(currentImage());
        const sx = Math.round(crop.rect.x * bmp.width), sy = Math.round(crop.rect.y * bmp.height);
        const sw = Math.max(1, Math.round(crop.rect.w * bmp.width)), sh = Math.max(1, Math.round(crop.rect.h * bmp.height));
        const canvas = document.createElement("canvas");
        canvas.width = sw;
        canvas.height = sh;
        canvas.getContext("2d").drawImage(bmp, sx, sy, sw, sh, 0, 0, sw, sh);
        bmp.close?.();
        state.work = await canvasBlob(canvas);
        cancelCrop();
        showPreview(state.work);
        setStatus("Đã cắt ảnh. Bấm \"Đọc ảnh bằng AI\" để điền form.");
    }

    function parseModel(data) {
        let text = data?.message?.content ?? "";
        text = String(text).trim().replace(/^```(?:json)?\s*/i, "").replace(/```$/, "").trim();
        const start = text.indexOf("{"), end = text.lastIndexOf("}");
        if (start < 0 || end < start) throw new Error("AI không trả về JSON");
        return JSON.parse(text.slice(start, end + 1));
    }

    function validDate(s) {
        return /^\d{4}-\d{2}-\d{2}$/.test(String(s || "")) && !Number.isNaN(Date.parse(s)) ? s : "";
    }

    /* ---------------- Thanh tiến trình ----------------
       0–15%: tải ảnh lên (số thật, theo XHR upload.onprogress).
       15–97%: AI đang đọc — ước lượng theo thời gian các lần quét trước (lưu localStorage), tiến chậm dần,
       không bao giờ đứng yên ở 95% như bản cũ; AI trả kết quả thì nhảy 100%. */
    const DURATION_KEY = "aiScanSeconds";
    function expectedSeconds() {
        try {
            const list = JSON.parse(localStorage.getItem(DURATION_KEY) || "[]").filter((n) => n > 0);
            if (list.length) return Math.max(10, list.reduce((a, b) => a + b, 0) / list.length);
        } catch (e) { /* bỏ qua */ }
        return 45;
    }
    function rememberSeconds(sec) {
        try {
            const list = JSON.parse(localStorage.getItem(DURATION_KEY) || "[]");
            list.push(Math.round(sec));
            localStorage.setItem(DURATION_KEY, JSON.stringify(list.slice(-5)));
        } catch (e) { /* bỏ qua */ }
    }

    const progress = { timer: 0, t0: 0, aiStart: 0, upload: 0, expected: 45, pct: 0 };
    function showPercent(pct, text) {
        progress.pct = Math.max(progress.pct, Math.min(100, pct));   // không bao giờ lùi
        const p = Math.floor(progress.pct);
        $("#scanBar").style.width = p + "%";
        $("#scanPct").textContent = p + "%";
        $("#scanBarText").textContent = text;
    }
    function tickProgress() {
        const now = Date.now();
        const total = Math.round((now - progress.t0) / 1000);
        if (!progress.aiStart && now - progress.t0 > 20_000) progress.aiStart = now;   // trình duyệt không báo % tải lên
        if (!progress.aiStart) {
            showPercent(progress.upload * 15, `Đang tải ảnh lên... (${total} giây)`);
            return;
        }
        const t = (now - progress.aiStart) / 1000;
        const tau = progress.expected / 2;   // tới thời gian thường mất thì được ~86% của đoạn AI
        const pct = 15 + 82 * (1 - Math.exp(-t / tau));
        const hint = t > progress.expected * 1.5 ? "lâu hơn thường lệ, vẫn đang chờ AI" : `thường mất ~${Math.round(progress.expected)} giây`;
        showPercent(pct, `AI đang đọc ảnh... ${total} giây (${hint})`);
    }
    function startProgress() {
        Object.assign(progress, { t0: Date.now(), aiStart: 0, upload: 0, expected: expectedSeconds(), pct: 0 });
        $("#scanProgress").hidden = false;
        $("#scanBox").classList.add("scanning");
        setStatus("");
        tickProgress();
        progress.timer = setInterval(tickProgress, 250);
    }
    function stopProgress(ok) {
        clearInterval(progress.timer);
        $("#scanBox").classList.remove("scanning");
        if (ok) {
            if (progress.aiStart) rememberSeconds((Date.now() - progress.aiStart) / 1000);
            showPercent(100, "Xong");
            setTimeout(() => { $("#scanProgress").hidden = true; }, 1200);
        } else {
            $("#scanProgress").hidden = true;
        }
    }

    /* Ảnh chụp điện thoại thường 3000–4000px: thu về tối đa 2000px cho AI đọc nhanh hơn, gửi nhẹ hơn.
       Ảnh lưu kèm phiếu nhập (lúc Xác nhận) vẫn là ảnh gốc. */
    async function scaledForAi(file) {
        const MAX = 2000;
        try {
            const bitmap = await createImageBitmap(file);
            const scale = Math.min(1, MAX / Math.max(bitmap.width, bitmap.height));
            if (scale === 1 && file.size <= 1.5 * 1024 * 1024) { bitmap.close?.(); return file; }
            const canvas = document.createElement("canvas");
            canvas.width = Math.round(bitmap.width * scale);
            canvas.height = Math.round(bitmap.height * scale);
            canvas.getContext("2d").drawImage(bitmap, 0, 0, canvas.width, canvas.height);
            bitmap.close?.();
            const blob = await new Promise((r) => canvas.toBlob(r, "image/jpeg", 0.9));
            return blob && blob.size < file.size ? new File([blob], "hoa-don.jpg", { type: "image/jpeg" }) : file;
        } catch (e) {
            return file;   // trình duyệt cũ không hỗ trợ: gửi ảnh gốc
        }
    }

    /* Gửi bằng XHR để có % tải ảnh lên thật */
    function postScan(fd) {
        return new Promise((resolve, reject) => {
            const xhr = new XMLHttpRequest();
            state.xhr = xhr;
            xhr.open("POST", AI_URL);
            xhr.responseType = "text";
            xhr.upload.onprogress = (e) => { if (e.lengthComputable) progress.upload = e.loaded / e.total; };
            xhr.upload.onload = () => { progress.upload = 1; progress.aiStart = Date.now(); };
            xhr.onload = () => {
                let data = {};
                try { data = JSON.parse(xhr.responseText || "{}"); } catch (e) { data = {}; }
                if (xhr.status === 423 && window.cmsLockScreen) { reject(new Error("Màn hình đang khóa, nhập PIN rồi bấm Đọc ảnh lại")); return; }
                resolve({ ok: xhr.status >= 200 && xhr.status < 300, status: xhr.status, data });
            };
            xhr.onerror = () => reject(new Error("Không gửi được ảnh lên máy chủ, kiểm tra mạng rồi thử lại"));
            xhr.onabort = () => reject(Object.assign(new Error("Đã hủy đọc ảnh"), { cancelled: true }));
            xhr.onloadend = () => { if (state.xhr === xhr) state.xhr = null; };
            xhr.send(fd);
        });
    }

    async function scan() {
        if (!state.file || state.busy) return;
        cancelCrop();
        state.busy = true;
        $("#btnScan").disabled = true;
        $("#btnCancelScan").hidden = false;
        try {
            startProgress();
            const fd = new FormData();
            fd.append("action", "scan");
            fd.append("image", await scaledForAi(currentImage()));
            const { ok, data } = await postScan(fd);
            if (!ok) throw new Error(data.error || "Không đọc được ảnh");
            const invoice = parseModel(data);
            stopProgress(true);
            const unsure = fillForm(invoice);
            setStatus(unsure
                ? `Đã điền form. ${unsure} ô tô vàng là chỗ AI để trống hoặc đọc không chắc — kiểm tra kỹ các ô đó, rồi bấm Xác nhận nhập kho.`
                : "Đã điền form. Kiểm tra từng dòng (SL, giá, biến thể, hạn dùng) rồi bấm Xác nhận nhập kho.", "ok");
        } catch (e) {
            stopProgress(false);
            if (e.cancelled) setStatus("Đã hủy đọc ảnh. Bạn có thể xoay / cắt ảnh rồi đọc lại, hoặc nhập tay.");
            else setStatus("Lỗi: " + e.message + " — bạn có thể nhập/sửa tay trên form.", "err");
        } finally {
            state.busy = false;
            $("#btnCancelScan").hidden = true;
            $("#btnScan").disabled = !state.file;
        }
    }

    /* ---------------- (5) Tô vàng ô AI để trống / đọc không chắc ----------------
       Người dùng sửa ô nào thì ô đó hết vàng. */
    function markUnsure(el, why) {
        el.classList.add("ai-unsure");
        el.title = why + " — kiểm tra lại với hóa đơn";
        el.addEventListener("input", () => { el.classList.remove("ai-unsure"); el.title = ""; }, { once: true });
        el.addEventListener("change", () => { el.classList.remove("ai-unsure"); el.title = ""; }, { once: true });
    }

    function markUnsureFields(inv) {
        document.querySelectorAll(".ai-unsure").forEach((el) => { el.classList.remove("ai-unsure"); el.title = ""; });
        let count = 0;
        const mark = (el, why) => { markUnsure(el, why); count++; };
        if (!String(inv.supplierName || "").trim()) mark($("#supplierName"), "AI không đọc được tên NCC");
        const phone = digits(inv.supplierPhone);
        if (!phone) mark($("#supplierPhone"), "AI không đọc được SĐT");
        else if (!/^0\d{9,10}$/.test(phone)) mark($("#supplierPhone"), "SĐT AI đọc không đúng dạng");
        if (!String(inv.supplierAddress || "").trim()) mark($("#supplierAddress"), "AI không đọc được địa chỉ");
        const date = validDate(inv.invoiceDate);
        const days = date ? (Date.parse(today()) - Date.parse(date)) / 86400000 : null;
        if (!date) mark($("#invoiceDate"), "AI không đọc được ngày, đang để ngày hôm nay");
        else if (days < 0) mark($("#invoiceDate"), "Ngày hóa đơn ở tương lai");
        else if (days > 60) mark($("#invoiceDate"), "Ngày hóa đơn cách đây hơn 60 ngày");
        if (!num(inv.total)) mark($("#aiTotal"), "AI không đọc được tổng tiền");
        const items = Array.isArray(inv.items) ? inv.items : [];
        mainRows().forEach((tr, i) => {
            const it = items[i] || {};
            if (!String(it.name || "").trim()) mark(field(tr, "itemName"), "AI không đọc được tên hàng");
            if (!String(it.unit || "").trim()) mark(field(tr, "unit"), "AI không đọc được ĐVT");
            if (!(num(it.quantity) > 0)) mark(field(tr, "quantity"), "AI không đọc được số lượng, đang để 1");
            if (!(num(it.unitPrice) > 0)) mark(field(tr, "unitPrice"), "AI không đọc được giá");
        });
        return count;
    }

    function fillForm(inv) {
        $("#supplierName").value = inv.supplierName || "";
        $("#supplierAddress").value = inv.supplierAddress || "";
        $("#supplierPhone").value = inv.supplierPhone || "";
        $("#invoiceNo").value = inv.invoiceNo || "";
        $("#invoiceDate").value = validDate(inv.invoiceDate) || today();
        $("#aiTotal").value = num(inv.total) ? num(inv.total) : "";
        $("#aiTotalWords").value = inv.totalInWords || "";
        $("#rows").innerHTML = "";
        const items = Array.isArray(inv.items) && inv.items.length ? inv.items : [{}];
        items.forEach((it) => addRow(it));
        matchSupplier();
        recalc();
        mainRows().forEach((tr) => { if (missingOf(tr).length) toggleDetail(tr, true); });
        return markUnsureFields(inv);
    }

    /* ---------------- Xác nhận nhập kho ---------------- */
    function validate() {
        const rows = mainRows();
        document.querySelectorAll(".inp.bad").forEach((el) => el.classList.remove("bad"));
        const bad = (el, msg) => { el.classList.add("bad"); el.focus(); toast(msg, "error"); return false; };
        if (!$("#supplierName").value.trim() && $("#supplierId").value === "NEW") return bad($("#supplierName"), "Nhập tên nhà cung cấp");
        if (!$("#invoiceDate").value) return bad($("#invoiceDate"), "Nhập ngày hóa đơn");
        if (!rows.length) { toast("Chưa có dòng hàng nào", "error"); return false; }
        for (const [i, tr] of rows.entries()) {
            const f = (n) => field(tr, n);
            if (!f("itemName").value.trim()) return bad(f("itemName"), `Dòng ${i + 1}: thiếu tên hàng`);
            if (num(f("quantity").value) <= 0) return bad(f("quantity"), `Dòng ${i + 1}: số lượng phải > 0`);
            if (num(f("unitPrice").value) < 0) return bad(f("unitPrice"), `Dòng ${i + 1}: giá không hợp lệ`);
            const miss = missingOf(tr);
            if (miss.length) {
                toggleDetail(tr, true);
                const target = !f("variantId").value ? f("variantId") : !f("expiryDate").value ? f("expiryDate") : f("roastDate");
                return bad(target, `Dòng ${i + 1}: chỉnh sửa thông tin chi tiết — thiếu ${miss.join(", ")}`);
            }
        }
        return true;
    }

    async function submit(e) {
        e.preventDefault();
        if (state.busy || !validate()) return;
        const rows = mainRows();
        const sum = rows.reduce((s, tr) => s + num(field(tr, "quantity").value) * num(field(tr, "unitPrice").value), 0);
        const aiTotal = num($("#aiTotal").value);
        let msg = `Nhập kho ${rows.length} dòng, tổng ${money(sum)}? Mỗi dòng sẽ tạo 1 lô và cộng tồn ngay.`;
        if (aiTotal && aiTotal !== sum) msg += `\nLưu ý: tổng trên hóa đơn (${money(aiTotal)}) khác tổng các dòng.`;
        if (!state.file) msg += "\n(Không có ảnh hóa đơn đính kèm.)";
        if (state.duplicate) msg += "\n⚠ " + duplicateText(state.duplicate) + " Chắc chắn nhập thêm?";
        const ok = window.cmsConfirm ? await window.cmsConfirm(msg) : confirm(msg);
        if (!ok) return;

        const fd = new FormData();
        fd.append("action", "confirm");
        fd.append("supplierId", $("#supplierId").value);
        fd.append("supplierName", $("#supplierName").value.trim());
        fd.append("supplierAddress", $("#supplierAddress").value.trim());
        fd.append("supplierPhone", $("#supplierPhone").value.trim());
        fd.append("invoiceNo", $("#invoiceNo").value.trim());
        fd.append("invoiceDate", $("#invoiceDate").value);
        for (const tr of rows) {
            for (const n of ["itemName", "unit", "variantId", "quantity", "unitPrice", "roastDate", "expiryDate"]) {
                const v = field(tr, n).value;
                fd.append(n, n === "quantity" || n === "unitPrice" ? String(num(v)) : v.trim());
            }
        }
        if (state.file) fd.append("image", state.file);   // lưu ảnh gốc (không phải ảnh đã xoay / cắt)
        if (state.duplicate) fd.append("force", "1");      // người dùng đã xác nhận ở hộp hỏi trên

        state.busy = true;
        $("#btnConfirm").disabled = true;
        try {
            let res = await fetch(AI_URL, { method: "POST", body: fd });
            let data = await res.json().catch(() => ({}));
            if (res.status === 409 && data.duplicate) {
                // Server phát hiện ảnh trùng (trình duyệt chưa kiểm tra được trước): hỏi lại
                state.duplicate = data.duplicate;
                const again = `⚠ ${duplicateText(data.duplicate)}\nVẫn nhập kho phiếu này?`;
                const yes = window.cmsConfirm ? await window.cmsConfirm(again, { okText: "Vẫn nhập", danger: true }) : confirm(again);
                if (!yes) return;
                fd.append("force", "1");
                res = await fetch(AI_URL, { method: "POST", body: fd });
                data = await res.json().catch(() => ({}));
            }
            if (!res.ok || !data.success) throw new Error(data.error || "Không lưu được phiếu nhập");
            const box = $("#result");
            box.innerHTML = `<i class="bi bi-check-circle"></i> ${esc(data.message)}. <a href="../pages/quangndth08631/nhap-kho.html#lots">Xem ở Quản lý lô hàng <i class="bi bi-arrow-right"></i></a>`;
            box.style.display = "block";
            toast("Đã nhập kho");
            resetForm(true);
            await loadLookups();
            box.scrollIntoView({ behavior: "smooth", block: "start" });
        } catch (err) {
            toast("Lỗi: " + err.message, "error");
        } finally {
            state.busy = false;
            $("#btnConfirm").disabled = false;
        }
    }

    function resetForm(keepResult) {
        ["supplierName", "supplierAddress", "supplierPhone", "invoiceNo", "aiTotal", "aiTotalWords"].forEach((id) => { $("#" + id).value = ""; });
        $("#invoiceDate").value = today();
        $("#rows").innerHTML = "";
        addRow();
        $("#supplierId").value = "NEW";
        updateSupplierHint();
        state.file = null;
        state.work = null;
        state.hash = null;
        state.duplicate = null;
        cancelCrop();
        $("#dupWarn").hidden = true;
        $("#imgTools").hidden = true;
        $("#imgInput").value = "";
        $("#preview").style.display = "none";
        $("#btnScan").disabled = true;
        setStatus("");
        if (!keepResult) $("#result").style.display = "none";
        recalc();
    }

    /* ---------------- Khởi tạo ---------------- */
    function init() {
        $("#invoiceDate").value = today();
        $("#imgInput").addEventListener("change", (e) => setFile(e.target.files[0]));
        const drop = $("#drop");
        ["dragenter", "dragover"].forEach((t) => drop.addEventListener(t, (e) => { e.preventDefault(); drop.classList.add("drag"); }));
        ["dragleave", "drop"].forEach((t) => drop.addEventListener(t, (e) => { e.preventDefault(); drop.classList.remove("drag"); }));
        drop.addEventListener("drop", (e) => setFile(e.dataTransfer.files[0]));
        $("#preview").onclick = () => {
            if (crop.on) return;   // đang cắt ảnh: không mở phóng to
            $("#zoomImg").src = $("#preview").src;
            $("#zoom").style.display = "flex";
        };
        bindCrop();
        $("#btnRotL").onclick = () => rotate(-90);
        $("#btnRotR").onclick = () => rotate(90);
        $("#btnCrop").onclick = startCrop;
        $("#btnOriginal").onclick = originalImage;
        $("#btnCropApply").onclick = applyCrop;
        $("#btnCropCancel").onclick = () => { cancelCrop(); setStatus(""); };
        $("#btnCancelScan").onclick = () => { if (state.xhr) state.xhr.abort(); };
        $("#zoom").onclick = () => { $("#zoom").style.display = "none"; };
        $("#btnScan").onclick = scan;
        $("#btnAddRow").onclick = () => { addRow(); recalc(); };
        $("#btnReset").onclick = () => resetForm(false);
        $("#aiTotal").addEventListener("input", recalc);
        $("#supplierId").addEventListener("change", () => { updateSupplierHint(); applyMappings(); });
        $("#supplierPhone").addEventListener("change", matchSupplier);
        $("#supplierName").addEventListener("change", matchSupplier);
        $("#invoiceForm").addEventListener("submit", submit);
        addRow();
        recalc();
        loadLookups().catch((e) => setStatus(e.message, "err"));
        // Nạp sẵn model AI ngay khi mở trang để lần quét đầu không chậm / lỗi kết nối (server tự bỏ qua nếu vừa nạp)
        const warm = new FormData();
        warm.append("action", "warmup");
        fetch(AI_URL, { method: "POST", body: warm }).catch(() => {});
        // Quay lại từ tab Sản phẩm (vừa tạo biến thể) -> nạp lại danh sách biến thể, giữ lựa chọn cũ
        window.addEventListener("focus", async () => {
            const keepSupplier = $("#supplierId").value;
            try { await loadLookups(); } catch (e) { return; }
            $("#supplierId").value = keepSupplier;
            updateSupplierHint();
            for (const tr of mainRows()) {
                const sel = field(tr, "variantId"), keep = sel.value;
                sel.innerHTML = variantOptions(keep);
            }
        });
    }

    init();
})();