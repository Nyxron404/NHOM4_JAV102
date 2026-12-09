/* Quét ảnh phiếu nhập bằng AI (Nguyễn Đăng Quang - quangndth08631)
   Ảnh -> POST ai-stock-in (action=scan) -> Ollama trả JSON hóa đơn -> điền form
   Form: Nhà cung cấp / Địa chỉ / SĐT / STT | Tên | ĐVT | SL | Giá | Thành tiền / Tổng / Tổng viết chữ / Ngày
   Xác nhận -> POST ai-stock-in (action=confirm) -> tạo phiếu nhập AI + lô LOTddMM-nnn + cộng tồn */
(function () {
    "use strict";

    const AI_URL = location.pathname;                                    // /<ctx>/quangndth08631/ai-stock-in
    const CTX = AI_URL.replace(/\/quangndth08631\/ai-stock-in.*$/, "");
    
    const $ = (s) => document.querySelector(s);
    const state = { suppliers: [], variants: [], mappings: [], file: null, busy: false };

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
        const prev = $("#preview");
        prev.src = URL.createObjectURL(file);
        prev.style.display = "block";
        $("#btnScan").disabled = false;
        setStatus("Bấm \"Đọc ảnh bằng AI\" để điền form, hoặc nhập tay bên phải.");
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

    /* % chỉ là ước lượng theo thời gian, dừng ở 95% cho tới khi AI trả kết quả */
    let stopProgress = () => {};
    function startProgress(expected = 90) {
        const t0 = Date.now();
        const tick = () => {
            const s = Math.round((Date.now() - t0) / 1000);
            const pct = Math.min(95, Math.round((s / expected) * 100));
            setStatus(`Đang đọc ảnh... khoảng ${pct}% (${s} giây)`);
        };
        tick();
        const timer = setInterval(tick, 500);
        $("#scanBox").classList.add("scanning");
        stopProgress = () => { clearInterval(timer); $("#scanBox").classList.remove("scanning"); };
    }

    async function scan() {
        if (!state.file || state.busy) return;
        state.busy = true;
        $("#btnScan").disabled = true;
        setStatus("Đang đọc ảnh… (có thể mất 20–60 giây)");
        try {
            startProgress();
            const fd = new FormData();
            fd.append("action", "scan");
            fd.append("image", state.file);
            const res = await fetch(AI_URL, { method: "POST", body: fd });
            const data = await res.json().catch(() => ({}));
            if (!res.ok) throw new Error((data.error || "Không đọc được ảnh") + (data.detail ? ` (${data.detail})` : ""));
            stopProgress();
            fillForm(parseModel(data));
            setStatus("Đã điền form. Kiểm tra từng dòng (SL, giá, biến thể, hạn dùng) rồi bấm Xác nhận nhập kho.", "ok");
        } catch (e) {
            stopProgress();
            setStatus("Lỗi: " + e.message + " — bạn có thể nhập/sửa tay trên form.", "err");
        } finally {
            state.busy = false;
            $("#btnScan").disabled = !state.file;
        }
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
        if (state.file) fd.append("image", state.file);

        state.busy = true;
        $("#btnConfirm").disabled = true;
        try {
            const res = await fetch(AI_URL, { method: "POST", body: fd });
            const data = await res.json().catch(() => ({}));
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
        $("#preview").onclick = () => { $("#zoomImg").src = $("#preview").src; $("#zoom").style.display = "flex"; };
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
