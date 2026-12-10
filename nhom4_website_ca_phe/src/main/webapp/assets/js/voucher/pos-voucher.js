/* =====================================================================
   MÃ GIẢM GIÁ Ở QUẦY (màn Bán hàng)
   - Nhập mã -> áp vào đơn chờ; đơn đã có mã khác thì hỏi "Thay mã cũ?".
   - Đơn đã gắn khách: hiện các mã cá nhân của khách để bấm chọn.
   - Thêm / bớt hàng làm đơn không còn đạt điều kiện: server tự gỡ mã, ở đây báo nhân viên.
   API: ../../api/ban-hang/voucher (quyền VOUCHER_APPLY)
   ===================================================================== */
const posVoucher = (function () {
    const API = "../../api/ban-hang/voucher";
    let lastInvoice = null;      // đơn đang vẽ
    let lastCode = null;         // mã của đơn ở lần vẽ trước (phát hiện tự gỡ)
    let removing = false;        // nhân viên tự bấm gỡ -> không báo "tự gỡ"
    let codesKey = null;         // "invoiceId|customer" đã tải danh sách mã cá nhân
    let codes = [];

    function esc(text) {
        return String(text ?? "").replace(/[&<>"']/g, c =>
            ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    }
    function money(v) { return Number(v || 0).toLocaleString("vi-VN") + "đ"; }

    async function call(params, post) {
        const url = post ? API : API + "?" + new URLSearchParams(params);
        const res = await fetch(url, post ? {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: new URLSearchParams(params)
        } : undefined);
        let data = {};
        try { data = await res.json(); } catch (e) { /* không phải JSON */ }
        if (!res.ok || data.ok === false) {
            const err = new Error(data.error || "Lỗi " + res.status);
            err.status = res.status;
            throw err;
        }
        return data;
    }

    function describe(c) {
        const t = c.discountType === "PERCENT" ? `−${Number(c.discountValue)}% (tối đa ${money(c.maxDiscount)})`
            : c.discountType === "AMOUNT" ? "−" + money(c.discountValue) : "Tặng túi";
        return t + (Number(c.minOrder) > 0 ? ` · đơn từ ${money(c.minOrder)}` : "");
    }

    /** Vẽ lại ô mã theo đơn hiện tại. inv = currentOrder.invoice (null = chưa có đơn) */
    async function render(box, inv, reload) {
        if (!box) return;
        if (!inv || inv.orderStatus !== "DRAFT") {
            box.hidden = true; box.innerHTML = "";
            lastInvoice = null; lastCode = null;
            return;
        }
        box.hidden = false;
        const id = inv.salesInvoiceId;
        // Mã tự gỡ (giỏ không còn đạt điều kiện)
        if (lastInvoice === id && lastCode && !inv.voucherCode && !removing && typeof showOrderMessage === "function") {
            showOrderMessage(`Đã gỡ mã ${lastCode}: đơn không còn đạt điều kiện của mã`, true);
        }
        removing = false;
        lastInvoice = id;
        lastCode = inv.voucherCode || null;

        if (inv.voucherCode) {
            box.innerHTML = `
              <div class="vc-row">
                <i class="bi bi-ticket-perforated"></i>
                <span class="vc-applied"><i class="bi bi-check2"></i> ${esc(inv.voucherCode)}</span>
                <span class="vc-amount">−${money(inv.discountAmount)}</span>
                <button type="button" class="btn btn-sm vc-btn-x" data-remove title="Gỡ mã"><i class="bi bi-x-lg"></i></button>
              </div>`;
            box.querySelector("[data-remove]").addEventListener("click", () => remove(box, id));
            return;
        }
        const keepTyped = box.querySelector("[data-code]")?.value || "";
        box.innerHTML = `
          <div class="vc-row">
            <i class="bi bi-ticket-perforated"></i>
            <input class="form-control form-control-sm vc-input" data-code placeholder="Mã giảm giá" maxlength="20"
                   autocomplete="off" value="${esc(keepTyped)}">
            <button type="button" class="btn btn-sm vc-btn" data-apply>Áp mã</button>
          </div>
          <div class="vc-codes" data-codes hidden></div>
          <div class="vc-err" data-err hidden></div>`;
        const input = box.querySelector("[data-code]");
        box.querySelector("[data-apply]").addEventListener("click", () => apply(box, id, input.value));
        input.addEventListener("keydown", e => {
            e.stopPropagation();                       // không để phím lọt vào ô tiền mặt / máy quét của POS
            if (e.key === "Enter") { e.preventDefault(); apply(box, id, input.value); }
        });

        // Mã cá nhân của khách đã gắn (tải lại khi đổi đơn / đổi khách)
        if (reload || codesKey !== String(id)) {
            codesKey = String(id);
            try {
                const r = await call({ action: "ma-ca-nhan", invoiceId: id });
                codes = r.codes || [];
            } catch (e) { codes = []; }
            if (lastInvoice !== id) return;
        }
        const list = box.querySelector("[data-codes]");
        if (list && codes.length) {
            list.hidden = false;
            list.innerHTML = '<span class="vc-note">Mã của khách:</span>' + codes.map(c => c.locked
                ? `<button type="button" class="vc-chip" disabled title="${esc(c.campaignName)} · quà lên hạng, khóa qua hạn đổi trả">
                     <i class="bi bi-lock"></i> ${esc(c.code)} · Dùng được từ ${esc(c.fromText)}</button>`
                : `<button type="button" class="vc-chip" data-pick="${esc(c.code)}" title="${esc(c.campaignName)} · ${esc(describe(c))}">
                   ${esc(c.code)} · ${esc(describe(c))}</button>`).join("");
            list.querySelectorAll("[data-pick]").forEach(b =>
                b.addEventListener("click", () => apply(box, id, b.dataset.pick)));
        }
    }

    function showError(box, text) {
        const err = box.querySelector("[data-err]");
        if (!err) { alert(text); return; }
        err.hidden = false;
        err.textContent = text;
    }

    async function apply(box, invoiceId, code, replace) {
        if (!code || !code.trim()) { showError(box, "Nhập mã giảm giá"); return; }
        try {
            if (typeof settlePendingQty === "function") await settlePendingQty();   // chốt số lượng đang gõ trước
            await call({ action: "ap", invoiceId, code: code.trim(), replace: replace ? "true" : "false" }, true);
            await reloadOrder();
        } catch (e) {
            if (e.status === 409 && !replace) {
                if (confirm(e.message)) apply(box, invoiceId, code, true);
                return;
            }
            showError(box, e.message);
        }
    }

    async function remove(box, invoiceId) {
        removing = true;
        try {
            await call({ action: "go", invoiceId }, true);
            await reloadOrder();
        } catch (e) {
            removing = false;
            alert(e.message);
        }
    }

    /** Lấy lại đơn từ server để POS vẽ lại tổng tiền (hàm của pos.js) */
    async function reloadOrder() {
        if (typeof loadCurrentOrder === "function") await loadCurrentOrder();
    }

    // Gắn / gỡ khách -> danh sách mã cá nhân đổi
    document.addEventListener("pos:customer-changed", () => {
        codesKey = null;
        reloadOrder();
    });

    return { render };
})();
