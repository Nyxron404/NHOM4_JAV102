/* =====================================================================
   KHÁCH HÀNG Ở QUẦY (dùng chung trang Bán hàng + trang Hóa đơn) - longdtta00178
   - Ô khách của đơn đang lập: nhập SĐT -> tra -> khách xác nhận tên -> Gắn; đã gắn thì hiện tên, hạng.
     10/12: không có gỡ khách (gắn là cố định). Đổi / trả chỉ nhận đơn đã gắn tài khoản.
   - Hộp "Đã xác nhận": còn gắn được trong 10 phút sau xác nhận.
   - In hóa đơn: đơn chưa có khách thì in QR để khách tự lưu đơn vào tài khoản (in lại = QR mới).
   - 14/12: SĐT chưa có tài khoản thì nút "Tạo tài khoản cho khách" (tao-tai-khoan-khach.js), tạo xong tự gắn vào đơn.
     Hóa đơn của khách tạo tại quầy chưa đặt mật khẩu in thêm dòng nhắc đặt mật khẩu.
   API: ../../api/khach-hang (CustomerCounterController, quyền CUSTOMER_LOOKUP)
   ===================================================================== */
const posCustomer = (function () {
    const API = "../../api/khach-hang";
    let ready = Promise.resolve();

    function esc(text) {
        return String(text ?? "").replace(/[&<>"']/g, c =>
            ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    }

    async function call(params, post) {
        const url = post ? API : API + "?" + new URLSearchParams(params);
        const res = await fetch(url, post ? {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: new URLSearchParams(params)
        } : undefined);
        let data = {};
        try { data = await res.json(); } catch (e) { /* không phải JSON */ }
        if (!res.ok || data.ok === false) throw new Error(data.error || "Lỗi " + res.status);
        return data;
    }

    function tier(name, color) {
        return name ? `<span class="cust-tier" style="background:${esc(color || "#78716C")}"><i class="bi bi-gem"></i> ${esc(name)}</span>` : "";
    }

    /* ---------- Ô khách (box = phần tử chứa, invoiceId = đơn) ---------- */
    async function render(box, invoiceId) {
        if (!box) return;
        if (!invoiceId) { box.hidden = true; box.innerHTML = ""; return; }
        box.hidden = false;
        box.dataset.invoice = invoiceId;           // đánh dấu trước khi gọi API để renderOrder không gọi trùng
        let s;
        try {
            s = await call({ action: "ofInvoice", invoiceId });
        } catch (e) {
            box.innerHTML = `<div class="cust-row"><i class="bi bi-person"></i><span class="cust-err">${esc(e.message)}</span></div>`;
            return;
        }
        if (box.dataset.invoice !== String(invoiceId)) return;   // đã chuyển sang đơn khác trong lúc chờ
        if (s.linked) {
            box.innerHTML = `
              <div class="cust-row">
                <i class="bi bi-person-check-fill cust-ok"></i>
                <span class="cust-name">${esc(s.displayName)}</span>
                ${tier(s.tierName, s.tierColor)}
                <span class="cust-phone">${esc(s.phone)}</span>
                ${s.linkMethod === "QR_CLAIM" ? '<span class="cust-note">Khách tự nhận</span>' : ""}
              </div>`;
        } else if (s.canLink) {
            box.innerHTML = `
              <div class="cust-row">
                <i class="bi bi-person"></i>
                <input class="form-control form-control-sm cust-input" data-phone type="tel" inputmode="numeric"
                       maxlength="12" placeholder="SĐT khách thành viên">
                <button type="button" class="btn btn-sm cust-btn" data-find><i class="bi bi-search"></i> Tìm</button>
              </div>
              <div class="cust-found" data-found hidden></div>
              <div class="cust-note">Đơn chưa gắn tài khoản thành viên sẽ không đổi / trả được</div>`;
        } else {
            box.innerHTML = `<div class="cust-row"><i class="bi bi-person"></i><span class="cust-note">${
                s.exchangeInvoice ? "Đơn đổi lấy khách theo đơn gốc" : "Khách quét QR trên hóa đơn để lưu đơn"}</span></div>`;
        }
        bind(box, invoiceId);
    }

    function bind(box, invoiceId) {
        const phone = box.querySelector("[data-phone]");
        const find = box.querySelector("[data-find]");
        const found = box.querySelector("[data-found]");
        if (find) {
            const doFind = async () => {
                find.disabled = true;
                try {
                    const r = await call({ action: "lookup", phone: phone.value });
                    found.hidden = false;
                    if (!r.found) {
                        found.innerHTML = `<span class="cust-note">${esc(r.phone)} chưa có tài khoản.</span>
                          <button type="button" class="btn btn-sm cust-btn-ok" data-create>
                            <i class="bi bi-person-plus"></i> Tạo tài khoản cho khách</button>
                          <div class="cust-note">Hoặc khách tự quét QR trên hóa đơn để tạo</div>`;
                        found.querySelector("[data-create]").addEventListener("click", () => {
                            if (typeof customerCreate === "undefined") return;
                            customerCreate.open({
                                phone: r.phone, invoiceId,
                                onDone: res => {
                                    render(box, invoiceId);
                                    if (res.linked) document.dispatchEvent(new CustomEvent("pos:customer-changed"));
                                }
                            });
                        });
                    } else if (r.status !== "ACTIVE") {
                        found.innerHTML = `<span class="cust-err">Tài khoản ${esc(r.displayName)} đang bị khóa</span>`;
                    } else {
                        found.innerHTML = `
                          <span class="cust-name">${esc(r.displayName)}</span> ${tier(r.tierName, r.tierColor)}
                          <button type="button" class="btn btn-sm cust-btn-ok" data-link="${r.customerId}">
                            <i class="bi bi-person-plus"></i> Gắn vào đơn</button>
                          <div class="cust-note">Hỏi lại tên khách cho đúng: đã gắn thì không gỡ được</div>`;
                        found.querySelector("[data-link]").addEventListener("click", async e => {
                            e.currentTarget.disabled = true;
                            try {
                                await call({ action: "link", invoiceId, customerId: r.customerId }, true);
                                render(box, invoiceId);
                                document.dispatchEvent(new CustomEvent("pos:customer-changed"));   // mã cá nhân của khách
                            } catch (err) {
                                found.innerHTML = `<span class="cust-err">${esc(err.message)}</span>`;
                            }
                        });
                    }
                } catch (err) {
                    found.hidden = false;
                    found.innerHTML = `<span class="cust-err">${esc(err.message)}</span>`;
                } finally {
                    find.disabled = false;
                }
            };
            find.addEventListener("click", doFind);
            phone.addEventListener("keydown", e => {
                e.stopPropagation();                       // không để phím số lọt vào ô tiền mặt của POS
                if (e.key === "Enter") { e.preventDefault(); doFind(); }
            });
        }
    }

    /* ---------- QR nhận đơn trên hóa đơn in ----------
       Gắn vào cuối #billFooter (trước dòng cảm ơn). Trả Promise để nút In đợi ảnh QR xong mới in. */
    function billQr(invoiceId) {
        const footer = document.getElementById("billFooter");
        if (!footer) return Promise.resolve();
        footer.querySelectorAll(".bill-qr").forEach(x => x.remove());
        ready = call({ action: "claimQr", invoiceId }, true).then(r => {
            if (!r.qr && r.needPassword) {
                const div = document.createElement("div");
                div.className = "bill-qr";
                div.innerHTML = `<div>Tài khoản thành viên đã được tạo cho quý khách. Vào <b>${esc(r.loginUrl)}</b>,
                  chọn <b>Quên mật khẩu</b> để tự đặt mật khẩu bằng mã SMS.</div>`;
                footer.insertBefore(div, footer.querySelector(".bill-thanks"));
                return;
            }
            if (!r.qr) return;
            const div = document.createElement("div");
            div.className = "bill-qr";
            div.innerHTML = `<img src="${r.png}" alt="QR">
              <div>Quét mã để lưu hóa đơn vào tài khoản thành viên, xét hạng và nhận ưu đãi.
                <b>Đơn chưa lưu vào tài khoản không được đổi / trả.</b></div>`;
            const thanks = footer.querySelector(".bill-thanks");
            footer.insertBefore(div, thanks);
            const img = div.querySelector("img");
            return img.complete ? null : new Promise(res => { img.onload = res; img.onerror = res; });
        }).catch(e => console.warn("Không tạo được QR nhận đơn:", e.message));
        return ready;
    }

    return {
        render,
        billQr,
        /** Nút In gọi trước window.print() */
        whenReady: () => ready
    };
})();
