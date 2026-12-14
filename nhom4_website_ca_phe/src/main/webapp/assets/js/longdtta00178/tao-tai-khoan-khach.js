/* =====================================================================
   TẠO TÀI KHOẢN HỘ KHÁCH TẠI QUẦY (14/12) - longdtta00178
   Dùng chung: trang Bán hàng (ô khách của đơn) + trang Khách hàng (nút Thêm tài khoản khách).
   1. Nhân viên nhập SĐT + tên, bấm Gửi mã: SMS OTP gửi tới SĐT khách.
   2. Khách đọc mã 6 số, nhân viên nhập; tích "Khách đã đồng ý điều khoản" (bắt buộc),
      "Nhận khuyến mãi" chỉ tích khi khách đồng ý.
   3. Tạo xong: tài khoản CHƯA có mật khẩu, khách tự đặt bằng "Quên mật khẩu" ở trang thành viên.
      Có invoiceId thì gắn luôn vào đơn.
   API: ../../api/khach-hang action=createOtp / create (CustomerCounterController, quyền CUSTOMER_LOOKUP)
   Gọi: customerCreate.open({ phone, invoiceId, onDone(result) })
   ===================================================================== */
const customerCreate = (function () {
    const API = "../../api/khach-hang";
    let box = null;
    let timer = null;
    let opts = {};

    function esc(text) {
        return String(text ?? "").replace(/[&<>"']/g, c =>
            ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    }

    async function post(params) {
        const res = await fetch(API, {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: new URLSearchParams(params)
        });
        let data = {};
        try { data = await res.json(); } catch (e) { /* không phải JSON */ }
        if (!res.ok || data.ok === false) throw new Error(data.error || "Lỗi " + res.status);
        return data;
    }

    function build() {
        box = document.createElement("div");
        box.className = "cc-overlay";
        box.hidden = true;
        box.innerHTML = `
          <div class="cc-box" role="dialog" aria-modal="true">
            <div class="cc-head">
              <div class="cc-title"><i class="bi bi-person-plus"></i> Tạo tài khoản thành viên cho khách</div>
              <button type="button" class="cc-x" data-close title="Đóng"><i class="bi bi-x-lg"></i></button>
            </div>
            <div class="cc-body">
              <label class="cc-label">Số điện thoại khách</label>
              <input class="form-control cc-input" data-f="phone" type="tel" inputmode="numeric" maxlength="12" placeholder="VD: 0912345678">
              <label class="cc-label">Họ tên khách</label>
              <input class="form-control cc-input" data-f="name" maxlength="100" placeholder="VD: Nguyễn Văn An">
              <div class="cc-row">
                <button type="button" class="btn cc-btn" data-send><i class="bi bi-send"></i> Gửi mã</button>
                <span class="cc-note" data-sendinfo>Mã gửi bằng SMS tới SĐT khách, khách đọc mã cho bạn nhập</span>
              </div>
              <label class="cc-label">Mã khách đọc</label>
              <input class="form-control cc-input cc-code" data-f="code" inputmode="numeric" maxlength="6" placeholder="6 số" disabled>
              <label class="cc-check"><input type="checkbox" data-f="terms"> Khách đã đồng ý điều khoản thành viên và xử lý dữ liệu cá nhân</label>
              <label class="cc-check"><input type="checkbox" data-f="promo"> Khách đồng ý nhận tin khuyến mãi</label>
              <div class="cc-note">Tài khoản chưa có mật khẩu. Dặn khách vào trang thành viên, bấm Quên mật khẩu để tự đặt.</div>
              <div class="cc-msg" data-msg></div>
            </div>
            <div class="cc-actions">
              <button type="button" class="btn cc-btn" data-close>Hủy</button>
              <button type="button" class="btn cc-btn-ok" data-create disabled><i class="bi bi-person-check"></i> Tạo tài khoản</button>
            </div>
          </div>`;
        document.body.appendChild(box);

        box.querySelectorAll("[data-close]").forEach(b => b.addEventListener("click", close));
        box.addEventListener("click", e => { if (e.target === box) close(); });
        // Không để phím số lọt vào ô tiền mặt / phím tắt của màn bán hàng
        box.addEventListener("keydown", e => {
            e.stopPropagation();
            if (e.key === "Escape") close();
        });
        f("phone").addEventListener("input", () => { f("code").value = ""; f("code").disabled = true; refresh(); });
        f("code").addEventListener("input", refresh);
        f("terms").addEventListener("change", refresh);
        f("name").addEventListener("input", refresh);
        box.querySelector("[data-send]").addEventListener("click", send);
        box.querySelector("[data-create]").addEventListener("click", create);
        f("code").addEventListener("keydown", e => { if (e.key === "Enter") create(); });
    }

    function f(name) { return box.querySelector(`[data-f="${name}"]`); }

    function msg(text, bad) {
        const m = box.querySelector("[data-msg]");
        m.textContent = text || "";
        m.className = "cc-msg" + (bad ? " cc-bad" : " cc-ok");
    }

    function refresh() {
        box.querySelector("[data-create]").disabled =
            !(/^\d{6}$/.test(f("code").value.trim()) && f("terms").checked && f("name").value.trim().length >= 2);
    }

    function countdown(seconds) {
        const b = box.querySelector("[data-send]");
        clearInterval(timer);
        let left = seconds;
        b.disabled = true;
        const tick = () => {
            if (left <= 0) { clearInterval(timer); b.disabled = false; b.innerHTML = '<i class="bi bi-send"></i> Gửi lại mã'; return; }
            b.textContent = "Gửi lại sau " + left + "s";
            left--;
        };
        tick();
        timer = setInterval(tick, 1000);
    }

    async function send() {
        const b = box.querySelector("[data-send]");
        b.disabled = true;
        msg("");
        try {
            const r = await post({ action: "createOtp", phone: f("phone").value });
            box.querySelector("[data-sendinfo]").textContent = r.message;
            f("code").disabled = false;
            f("code").focus();
            countdown(r.waitSeconds || 60);
        } catch (e) {
            msg(e.message, true);
            b.disabled = false;
        }
        refresh();
    }

    async function create() {
        const b = box.querySelector("[data-create]");
        if (b.disabled) return;
        b.disabled = true;
        msg("");
        const params = {
            action: "create",
            phone: f("phone").value,
            displayName: f("name").value,
            code: f("code").value.trim(),
            agreeTerms: f("terms").checked,
            promotion: f("promo").checked
        };
        if (opts.invoiceId) params.invoiceId = opts.invoiceId;
        try {
            const r = await post(params);
            close();
            if (typeof cmsToast === "function") cmsToast(r.message, "ok");
            if (opts.onDone) opts.onDone(r);
        } catch (e) {
            msg(e.message, true);
            refresh();
        }
    }

    function open(options) {
        opts = options || {};
        if (!box) build();
        clearInterval(timer);
        f("phone").value = opts.phone || "";
        ["name", "code"].forEach(k => { f(k).value = ""; });
        f("code").disabled = true;
        f("terms").checked = false;
        f("promo").checked = false;
        const b = box.querySelector("[data-send]");
        b.disabled = false;
        b.innerHTML = '<i class="bi bi-send"></i> Gửi mã';
        box.querySelector("[data-sendinfo]").textContent = "Mã gửi bằng SMS tới SĐT khách, khách đọc mã cho bạn nhập";
        msg("");
        refresh();
        box.hidden = false;
        (opts.phone ? f("name") : f("phone")).focus();
    }

    function close() {
        if (!box) return;
        clearInterval(timer);
        box.hidden = true;
    }

    return { open, close };
})();
