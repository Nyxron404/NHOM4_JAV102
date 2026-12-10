/* =====================================================================
   KHÓA MÀN HÌNH BẰNG PIN CÁ NHÂN — Phạm Văn Minh (minhpvth08530), 10/12/2026
   - Nhân viên (không phải chủ) phải đặt PIN 4-6 số ngay lần đầu đăng nhập.
   - Chủ cửa hàng KHÔNG dùng PIN: không có nút khóa, không có mục Đổi mã PIN (Kai chốt 10/12).
   - Không thao tác quá pos.lock_idle_minutes phút (mặc định 15) thì khóa màn hình, nhập PIN để mở.
   - Nút "Khóa màn hình" trên thanh trên: khóa ngay khi rời quầy.
   - Sai PIN 5 lần liên tiếp: server khóa tài khoản, chỉ chủ cửa hàng mở lại.
   - Quên PIN: bấm Đăng xuất, đăng nhập lại bằng mật khẩu rồi đặt PIN mới ở Hồ sơ cá nhân.
   Trạng thái khóa nằm ở server (AuthSession), file này chỉ vẽ giao diện và báo "đang thao tác".
   Được nạp tự động từ shared.js (dùng AUTH_API, LOGIN_URL, PROFILE_URL, logout của shared.js).
   ===================================================================== */
(function () {
    // chỉ chạy ở trang quản trị có thanh trên (không chạy ở trang đăng nhập / trang khách)
    if (window.__cmsPinLock || !document.getElementById("header")) return;
    window.__cmsPinLock = true;

    const PING_EVERY_MS = 60_000;     // báo server "đang thao tác" tối đa 1 lần / phút
    const CHECK_EVERY_MS = 15_000;    // kiểm tra rảnh tay mỗi 15 giây
    const STORAGE_KEY = "cmsScreenLock";

    let me = null;
    let lastActivity = Date.now();
    let lastPing = Date.now();
    let overlay = null;               // màn khóa hoặc hộp đặt PIN đang hiện
    const nativeFetch = window.fetch.bind(window);

    // ------------------------------------------------------------------ gọi API /api/auth
    async function auth(params, post) {
        const options = post
            ? { method: "POST", body: new URLSearchParams(params),
                headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" } }
            : { cache: "no-store" };
        const url = post ? AUTH_API : AUTH_API + "?" + new URLSearchParams(params);
        let response;
        try {
            response = await nativeFetch(url, options);
        } catch (e) {
            throw Object.assign(new Error("Không kết nối được máy chủ"), { status: 0 });
        }
        let data = null;
        try { data = await response.json(); } catch (e) { data = null; }
        if (!response.ok) {
            throw Object.assign(new Error((data && data.error) || "Lỗi " + response.status), { status: response.status });
        }
        return data || {};
    }

    function esc(value) {
        return String(value == null ? "" : value).replace(/[&<>"']/g, (c) =>
            ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    }

    function toast(message, type) {
        if (window.cmsToast) window.cmsToast(message, type);
    }

    function goLogin() {
        location.href = LOGIN_URL;
    }

    // ------------------------------------------------------------------ giao diện
    function injectStyle() {
        if (document.getElementById("cmsPinStyle")) return;
        const style = document.createElement("style");
        style.id = "cmsPinStyle";
        style.textContent = `
.pin-lock-backdrop{position:fixed;inset:0;z-index:100000;display:flex;align-items:center;justify-content:center;
  background:rgba(20,14,10,.55);backdrop-filter:blur(10px);-webkit-backdrop-filter:blur(10px);font-family:inherit}
.pin-lock-box{width:min(360px,calc(100vw - 32px));background:#fff;border-radius:16px;padding:28px 26px 22px;
  box-shadow:0 20px 60px rgba(0,0,0,.35);text-align:center;color:#2b1d14}
.pin-lock-icon{width:56px;height:56px;margin:0 auto 10px;border-radius:50%;display:flex;align-items:center;
  justify-content:center;background:#f3ebe4;color:#6f4e37;font-size:26px}
.pin-lock-box h2{margin:0 0 4px;font-size:20px}
.pin-lock-sub{margin:0 0 16px;color:#7a6a5f;font-size:14px}
.pin-lock-box input{width:100%;box-sizing:border-box;padding:12px 14px;margin-bottom:10px;border:1px solid #d9cbbf;
  border-radius:10px;font-size:22px;letter-spacing:10px;text-align:center}
.pin-lock-box input:focus{outline:none;border-color:#6f4e37;box-shadow:0 0 0 3px rgba(111,78,55,.15)}
.pin-lock-box input.pin-text{font-size:15px;letter-spacing:normal;text-align:left}
.pin-lock-error{min-height:20px;margin:0 0 10px;color:#c0392b;font-size:13px}
.pin-lock-btn{width:100%;padding:12px;border:0;border-radius:10px;background:#6f4e37;color:#fff;font-size:15px;
  font-weight:600;cursor:pointer}
.pin-lock-btn:disabled{opacity:.6;cursor:wait}
.pin-lock-logout{width:100%;margin-top:10px;padding:10px;border:1px solid #d9cbbf;border-radius:10px;background:#fff;
  color:#6f4e37;font-size:14px;cursor:pointer}
.pin-lock-hint{margin:14px 0 0;color:#9a8a7f;font-size:12px;line-height:1.5}
.pin-lock-header-btn{display:inline-flex;align-items:center;gap:6px;margin-right:10px;padding:7px 12px;border:1px solid #d9cbbf;
  border-radius:999px;background:#fff;color:#6f4e37;font-size:13px;cursor:pointer;white-space:nowrap}
.pin-lock-header-btn:hover{background:#f3ebe4}
@media (max-width:600px){.pin-lock-header-btn span{display:none}}
.pin-panel{max-width:520px;margin:16px auto 0}
.pin-panel h3{margin:0 0 6px;font-size:17px}
.pin-panel .acc-hint{margin-bottom:12px}
.pin-panel-row{display:flex;gap:10px;flex-wrap:wrap;align-items:flex-end}
.pin-panel-row .acc-field{flex:1 1 140px}
`;
        document.head.appendChild(style);
    }

    function closeOverlay() {
        if (overlay) overlay.remove();
        overlay = null;
        document.documentElement.style.overflow = "";
    }

    function openOverlay(html) {
        injectStyle();
        closeOverlay();
        overlay = document.createElement("div");
        overlay.className = "pin-lock-backdrop";
        overlay.setAttribute("role", "dialog");
        overlay.setAttribute("aria-modal", "true");
        overlay.innerHTML = '<div class="pin-lock-box">' + html + "</div>";
        document.body.appendChild(overlay);
        document.documentElement.style.overflow = "hidden";
        overlay.querySelector("[data-logout]").addEventListener("click", () => window.logout ? window.logout() : goLogin());
        // giữ phím Tab trong hộp
        overlay.addEventListener("keydown", (e) => {
            if (e.key !== "Tab") return;
            const items = overlay.querySelectorAll("input,button");
            const first = items[0];
            const last = items[items.length - 1];
            if (e.shiftKey && document.activeElement === first) { e.preventDefault(); last.focus(); }
            else if (!e.shiftKey && document.activeElement === last) { e.preventDefault(); first.focus(); }
        });
        return overlay;
    }

    function pinInput(name, placeholder) {
        return `<input type="password" name="${name}" inputmode="numeric" pattern="[0-9]*" maxlength="6"
            autocomplete="off" placeholder="${placeholder}">`;
    }

    function digitsOnly(input) {
        input.addEventListener("input", () => { input.value = input.value.replace(/\D/g, "").slice(0, 6); });
    }

    // ------------------------------------------------------------------ màn khóa
    function showLock() {
        if (overlay && overlay.dataset.kind === "lock") return;
        const name = me ? (me.fullName || me.username || "") : "";
        const box = openOverlay(`
            <div class="pin-lock-icon"><i class="bi bi-lock"></i></div>
            <h2>Màn hình đã khóa</h2>
            <p class="pin-lock-sub">${esc(name)}${me && me.username ? " · " + esc(me.username) : ""}</p>
            <form data-unlock novalidate>
                ${pinInput("pin", "Nhập PIN")}
                <p class="pin-lock-error" data-error></p>
                <button type="submit" class="pin-lock-btn">Mở khóa</button>
            </form>
            <button type="button" class="pin-lock-logout" data-logout>Đăng xuất</button>
            <p class="pin-lock-hint">Quên PIN? Bấm Đăng xuất, đăng nhập lại bằng mật khẩu rồi đặt PIN mới ở Hồ sơ cá nhân.<br>
            Nhập sai 5 lần liên tiếp tài khoản sẽ bị khóa.</p>`);
        box.dataset.kind = "lock";
        const form = box.querySelector("[data-unlock]");
        const input = form.querySelector("input");
        const error = form.querySelector("[data-error]");
        const button = form.querySelector("button");
        digitsOnly(input);
        input.focus();
        form.addEventListener("submit", async (e) => {
            e.preventDefault();
            if (!/^\d{4,6}$/.test(input.value)) { error.textContent = "PIN gồm 4 đến 6 chữ số"; input.focus(); return; }
            button.disabled = true;
            try {
                await auth({ action: "unlock", pin: input.value }, true);
                unlocked(true);
            } catch (err) {
                if (err.status === 401 || err.status === 403) {
                    error.textContent = err.message;
                    toast(err.message, "error");
                    setTimeout(goLogin, 2500);
                    return;
                }
                error.textContent = err.message;
                input.value = "";
                input.focus();
            } finally {
                button.disabled = false;
            }
        });
    }

    function unlocked(broadcast) {
        closeOverlay();
        lastActivity = Date.now();
        lastPing = Date.now();
        if (me) me.screenLocked = false;
        if (broadcast) {
            try { localStorage.setItem(STORAGE_KEY, "open:" + Date.now()); } catch (e) { /* bỏ qua */ }
        }
    }

    async function lockNow() {
        try {
            await auth({ action: "lockScreen" }, true);
            try { localStorage.setItem(STORAGE_KEY, "lock:" + Date.now()); } catch (e) { /* bỏ qua */ }
            showLock();
        } catch (err) {
            if (err.status === 401) goLogin(); else toast(err.message, "error");
        }
    }

    // ------------------------------------------------------------------ đặt PIN lần đầu (bắt buộc với nhân viên)
    function showSetup() {
        if (overlay && overlay.dataset.kind === "setup") return;
        const box = openOverlay(`
            <div class="pin-lock-icon"><i class="bi bi-shield-lock"></i></div>
            <h2>Đặt mã PIN của bạn</h2>
            <p class="pin-lock-sub">PIN 4–6 chữ số dùng để mở khóa màn hình khi bạn rời quầy. Không dùng chung PIN với người khác.</p>
            <form data-setup novalidate>
                ${pinInput("pin", "PIN mới")}
                ${pinInput("confirmPin", "Nhập lại PIN")}
                <p class="pin-lock-error" data-error></p>
                <button type="submit" class="pin-lock-btn">Lưu PIN</button>
            </form>
            <button type="button" class="pin-lock-logout" data-logout>Đăng xuất</button>`);
        box.dataset.kind = "setup";
        const form = box.querySelector("[data-setup]");
        const [pin, confirmPin] = form.querySelectorAll("input");
        const error = form.querySelector("[data-error]");
        const button = form.querySelector("button");
        digitsOnly(pin);
        digitsOnly(confirmPin);
        pin.focus();
        form.addEventListener("submit", async (e) => {
            e.preventDefault();
            const message = checkPin(pin.value, confirmPin.value);
            if (message) { error.textContent = message; return; }
            button.disabled = true;
            try {
                await auth({ action: "setPin", pin: pin.value, confirmPin: confirmPin.value }, true);
                if (me) me.pinSet = true;
                closeOverlay();
                toast("Đã lưu mã PIN", "ok");
                addLockButton();
                lastActivity = Date.now();
                // các yêu cầu trên trang bị chặn lúc chưa có PIN: tải lại trang cho đủ dữ liệu
                setTimeout(() => location.reload(), 600);
            } catch (err) {
                if (err.status === 401) { goLogin(); return; }
                error.textContent = err.message;
            } finally {
                button.disabled = false;
            }
        });
    }

    function checkPin(pin, confirm) {
        if (!/^\d{4,6}$/.test(pin)) return "PIN gồm 4 đến 6 chữ số";
        if (pin !== confirm) return "PIN nhập lại không khớp";
        return "";
    }

    // ------------------------------------------------------------------ nút "Khóa màn hình" trên thanh trên
    function addLockButton() {
        // Chủ cửa hàng không dùng khóa màn hình (Kai chốt 10/12): không có nút khóa
        if (!me || !me.pinRequired || !me.pinSet || document.getElementById("cmsLockBtn")) return;
        const right = document.querySelector(".header .header-right");
        if (!right) return;
        injectStyle();
        const button = document.createElement("button");
        button.type = "button";
        button.id = "cmsLockBtn";
        button.className = "pin-lock-header-btn";
        button.title = "Khóa màn hình khi rời quầy (mở lại bằng PIN)";
        button.innerHTML = '<i class="bi bi-lock"></i><span>Khóa màn hình</span>';
        button.addEventListener("click", lockNow);
        right.insertBefore(button, right.querySelector(".account") || right.firstChild);
    }

    /* Mục "Đổi mã PIN" trong menu tài khoản (góc phải), dẫn tới khung PIN ở Hồ sơ cá nhân */
    function addPinMenuItem() {
        if (!me || !me.pinRequired) return;   // chủ cửa hàng không cần PIN
        const menu = document.getElementById("accountMenu");
        if (!menu || document.getElementById("cmsPinMenuItem")) return;
        const item = document.createElement("a");
        item.id = "cmsPinMenuItem";
        item.href = PROFILE_URL + "#pin";
        item.className = "dropdown-item";
        item.innerHTML = `<div class="item-left"><div class="item-icon"><i class="bi bi-shield-lock"></i></div>
            <div><div class="item-title">Đổi mã PIN</div><div class="item-sub">PIN mở khóa màn hình</div></div></div><span>›</span>`;
        const bottom = menu.querySelector(".dropdown-bottom");
        menu.insertBefore(item, bottom);
    }

    // ------------------------------------------------------------------ Hồ sơ cá nhân: đặt / đổi PIN
    function renderPinPanel() {
        const panel = document.getElementById("pinPanel");
        if (!panel || !me) return;
        if (!me.pinRequired) {   // chủ cửa hàng: không đặt / đổi PIN
            panel.hidden = true;
            panel.innerHTML = "";
            return;
        }
        panel.hidden = false;
        panel.classList.add("acc-panel", "pin-panel");
        panel.innerHTML = `
            <h3><i class="bi bi-shield-lock"></i> Mã PIN khóa màn hình</h3>
            <div class="acc-hint">${me.pinSet
                ? "Bạn đã đặt PIN. Muốn đổi PIN (kể cả khi quên PIN cũ) thì nhập mật khẩu đăng nhập và PIN mới."
                : "Bạn chưa đặt PIN. PIN 4–6 chữ số dùng để mở khóa màn hình."}
                ${me.pinRequired ? " Màn hình tự khóa sau " + esc(me.lockIdleMinutes) + " phút không thao tác." : ""}</div>
            <div class="acc-error" data-error></div>
            <form class="pin-panel-row" novalidate>
                ${me.pinSet ? `<div class="acc-field"><label>Mật khẩu hiện tại</label>
                    <input name="currentPassword" type="password" autocomplete="current-password"></div>` : ""}
                <div class="acc-field"><label>PIN mới</label>${pinInput("pin", "4–6 số")}</div>
                <div class="acc-field"><label>Nhập lại PIN</label>${pinInput("confirmPin", "")}</div>
                <button type="submit" class="btn-big primary">Lưu PIN</button>
            </form>`;
        const form = panel.querySelector("form");
        const error = panel.querySelector("[data-error]");
        form.querySelectorAll('input[inputmode="numeric"]').forEach(digitsOnly);
        form.addEventListener("submit", async (e) => {
            e.preventDefault();
            const data = Object.fromEntries(new FormData(form));
            const message = checkPin(data.pin, data.confirmPin);
            error.textContent = message;
            error.style.display = message ? "" : "none";
            if (message) return;
            try {
                await auth(Object.assign({ action: "setPin" }, data), true);
                me.pinSet = true;
                toast("Đã lưu mã PIN", "ok");
                addLockButton();
                renderPinPanel();
            } catch (err) {
                if (err.status === 401) { goLogin(); return; }
                error.textContent = err.message;
                error.style.display = "";
            }
        });
        error.style.display = "none";
        if (location.hash === "#pin" && !panel.dataset.scrolled) {
            panel.dataset.scrolled = "1";
            panel.scrollIntoView({ behavior: "smooth", block: "center" });
            const first = form.querySelector("input");
            if (first) setTimeout(() => first.focus(), 300);
        }
    }

    // ------------------------------------------------------------------ áp trạng thái từ server
    function apply(info) {
        me = info;
        if (!me) return;
        if (!me.pinRequired) {
            // Chủ cửa hàng: gỡ mọi thứ liên quan PIN (phòng khi trang vẽ trước lúc biết vai trò)
            ["cmsLockBtn", "cmsPinMenuItem"].forEach((id) => { const el = document.getElementById(id); if (el) el.remove(); });
        }
        addLockButton();
        addPinMenuItem();
        renderPinPanel();
        if (me.pinRequired && !me.pinSet) showSetup();
        else if (me.screenLocked) showLock();
        else if (overlay) closeOverlay();
        if (typeof me.idleSecondsLeft === "number" && me.lockIdleMinutes) {
            // đồng bộ đồng hồ rảnh tay với server (tab khác có thể vừa thao tác)
            lastActivity = Date.now() - (me.lockIdleMinutes * 60 - me.idleSecondsLeft) * 1000;
        }
    }

    async function refresh() {
        try {
            apply(await auth({ action: "me" }, false));
        } catch (err) {
            if (err.status === 401) goLogin();
        }
    }

    // Mọi API bị server chặn vì màn hình đang khóa / chưa đặt PIN trả 423 kèm header X-Screen-Lock
    window.fetch = async function (...args) {
        const response = await nativeFetch(...args);
        if (response.status === 423) {
            const kind = response.headers.get("X-Screen-Lock");
            if (kind === "locked") showLock();
            else if (kind === "need-pin") showSetup();
        }
        return response;
    };

    // ------------------------------------------------------------------ theo dõi thao tác
    function onActivity() {
        if (overlay) return;
        const now = Date.now();
        lastActivity = now;
        if (now - lastPing < PING_EVERY_MS || !me || !me.pinRequired) return;
        lastPing = now;
        auth({ action: "ping" }, true)
            .then((data) => { if (data.screenLocked) showLock(); })
            .catch((err) => { if (err.status === 401) goLogin(); });
    }
    ["keydown", "pointerdown", "wheel", "touchstart"].forEach((type) =>
        window.addEventListener(type, onActivity, { capture: true, passive: true }));
    let moveTimer = 0;
    window.addEventListener("mousemove", () => {
        if (moveTimer) return;
        moveTimer = setTimeout(() => { moveTimer = 0; }, 2000);
        onActivity();
    }, { passive: true });

    setInterval(() => {
        if (overlay || !me || !me.pinRequired || !me.pinSet) return;
        if (Date.now() - lastActivity >= me.lockIdleMinutes * 60_000) refresh();   // server quyết định có khóa không
    }, CHECK_EVERY_MS);

    // Khóa / mở ở tab khác cùng trình duyệt
    window.addEventListener("storage", (e) => {
        if (e.key !== STORAGE_KEY || !e.newValue) return;
        if (e.newValue.startsWith("lock:")) showLock();
        else if (e.newValue.startsWith("open:") && overlay && overlay.dataset.kind === "lock") refresh();
    });
    // Quay lại tab sau khi để máy lâu: hỏi lại server
    document.addEventListener("visibilitychange", () => { if (!document.hidden) refresh(); });

    // Thông tin người dùng: shared.js phát sự kiện "cms:user" sau khi hỏi action=me
    document.addEventListener("cms:user", (e) => apply(e.detail));
    if (window.currentUser) apply(window.currentUser);

    window.cmsLockScreen = lockNow;
})();
