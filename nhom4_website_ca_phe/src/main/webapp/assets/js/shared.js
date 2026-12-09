/* Bộ icon chung của hệ thống: Bootstrap Icons (08/12). Trang nào chưa nạp thì nạp ở đây */
(function () {
    if (document.querySelector('link[href*="bootstrap-icons"]')) return;
    const link = document.createElement("link");
    link.rel = "stylesheet";
    link.href = "https://cdn.jsdelivr.net/npm/bootstrap-icons@1.11.3/font/bootstrap-icons.min.css";
    document.head.appendChild(link);
})();

/* =====================================================================
   LAYOUT CMS DÙNG CHUNG CHO MỌI TRANG QUẢN TRỊ (cả nhóm)
   - Thanh trên (topbar): logo, nút mở menu (màn nhỏ), chuông thông báo, tài khoản
   - Thanh bên trái (sidebar): menu tất cả phân hệ, tự tô đậm trang đang mở,
     tự ẩn mục mà tài khoản không có quyền
   Trang chỉ cần: <div id="header"></div> + shared.css + shared.js (đặt trước JS riêng của trang).
   Đường dẫn tính theo vị trí file shared.js nên dùng được cho index.html, qr.html và pages/*.html.
   ===================================================================== */
const LOGO_SRC = new URL("../img/logo.png", document.currentScript.src).href;
const APP_ROOT = new URL("../../", document.currentScript.src).href;
const HOME_URL = APP_ROOT + "index.html";
const PROFILE_URL = APP_ROOT + "pages/minhpvth08530/ho-so.html";
const LOGIN_URL = APP_ROOT + "pages/minhpvth08530/dang-nhap.html";
const AUTH_API = APP_ROOT + "api/auth";
const NOTIFY_URL = APP_ROOT + "pages/hieulnmth08470/thong-bao.html";
const NOTIFY_API = APP_ROOT + "api/thong-bao";

/* Menu bên trái. perm = mã quyền cần có (bảng permissions); không có perm = ai đăng nhập cũng thấy.
   Thêm trang mới: thêm 1 dòng vào đúng nhóm. */
const CMS_MENU = [
    { group: "", items: [
        { icon: '<i class="bi bi-house-door"></i>', text: "Tổng quan", href: "index.html" },
    ] },
    { group: "Bán hàng", items: [
        { icon: '<i class="bi bi-cup-hot"></i>', text: "Bán hàng tại quầy", href: "pages/longdtta00178/pos.html", perm: "SALES_POS" },
        { icon: '<i class="bi bi-receipt"></i>', text: "Hóa đơn", href: "pages/longdtta00178/hoa-don.html", perm: "SALES_INVOICE_VIEW" },
        { icon: '<i class="bi bi-arrow-left-right"></i>', text: "Đổi / trả hàng", href: "pages/longdtta00178/doi-tra.html", perm: "SALES_RETURN_REQUEST" },
        { icon: '<i class="bi bi-person-vcard"></i>', text: "Khách hàng thành viên", href: "pages/longdtta00178/khach-hang.html", perm: "CUSTOMER_MANAGE" },
        { icon: '<i class="bi bi-ticket-perforated"></i>', text: "Voucher", href: "pages/voucher/voucher.html", perm: "VOUCHER_MANAGE" },
        { icon: '<i class="bi bi-gear"></i>', text: "Cấu hình bán hàng", href: "pages/longdtta00178/cau-hinh-ban-hang.html", perm: "SALES_CONFIG" },
    ] },
    { group: "Kho hàng", items: [
        { icon: '<i class="bi bi-box-arrow-in-down"></i>', text: "Nhập kho & lô hàng", href: "pages/quangndth08631/nhap-kho.html", perm: "INVENTORY_MANAGE" },
        // [Quyền quầy - hieulnmth08470] perm "A|B" = có 1 trong các quyền là hiện
        { icon: '<i class="bi bi-box-seam"></i>', text: "Tồn kho", href: "pages/hieulnmth08470/kho-hang.html", perm: "INVENTORY_MANAGE|INVENTORY_VIEW" },
        { icon: '<i class="bi bi-clipboard-check"></i>', text: "Kiểm kê", href: "pages/hieulnmth08470/kiem-ke.html", perm: "INVENTORY_MANAGE|INVENTORY_COUNT" },
        { icon: '<i class="bi bi-bell"></i>', text: "Thông báo kho", href: "pages/hieulnmth08470/thong-bao.html", perm: "INVENTORY_MANAGE" },
    ] },
    { group: "Sản phẩm", items: [
        { icon: '<i class="bi bi-card-checklist"></i>', text: "Sản phẩm & giá bán", href: "pages/minhpvth08530/minhpvth08530.html", perm: "PRODUCT_MANAGE" },
        { icon: '<i class="bi bi-qr-code"></i>', text: "QR sản phẩm", href: "qr.html", perm: "PRODUCT_MANAGE" },
        // [Menu con - hieulnmth08470] mục có children: bấm vào thì trượt xuống các mục con (trang + #hash)
{ icon: '<i class="bi bi-folder2-open"></i>', text: "Danh mục & nhà cung cấp", href: "pages/hieulnmth08470/hieulnmth08470.html", perm: "CATALOG_MANAGE",
          children: [
            { text: "Vùng trồng", hash: "vung-trong" },
            { text: "Loài cà phê", hash: "loai-ca-phe" },
            { text: "Giống cà phê", hash: "giong-ca-phe" },
            { text: "Phương pháp pha", hash: "phuong-phap-pha" },
            { text: "Nhà cung cấp", hash: "nha-cung-cap" },
          ] },
    ] },
    { group: "Báo cáo", items: [
        { icon: '<i class="bi bi-bar-chart-line"></i>', text: "Thống kê & báo cáo", href: "pages/quangndth08631/bao-cao.html", perm: "REPORT_VIEW" },
    ] },
    { group: "Hệ thống", items: [
        { icon: '<i class="bi bi-people"></i>', text: "Nhân viên & phân quyền", href: "pages/minhpvth08530/tai-khoan.html", perm: "USER_MANAGE" },
                { icon: '<i class="bi bi-key"></i>', text: "Nhân viên quầy & PIN", href: "pages/longdtta00178/nhan-vien-quay.html", perm: "OPERATOR_MANAGE" },
        { icon: '<i class="bi bi-person"></i>', text: "Hồ sơ cá nhân", href: "pages/minhpvth08530/ho-so.html" },
    ] },
];

/* ---------------------------------------------------------------------
   TRẠNG THÁI TẢI CHUNG CHO MỌI TRANG
   - Yêu cầu nào chờ quá 0,4 giây -> hiện "Đang tải..." ở góc trên (để người dùng không tưởng lỗi)
   - Không gọi được server (mất mạng / server tắt) -> hiện thanh đỏ "Không kết nối được máy chủ"
   Bọc window.fetch nên tự áp dụng cho JS của mọi thành viên, không phải sửa từng trang.
   - Lệnh tự chạy nền (hỏi định kỳ) truyền fetch(url, { cmsSilent: true }) -> không hiện "Đang tải...".
   --------------------------------------------------------------------- */
(function () {
    if (window.__cmsFetchWrapped || typeof window.fetch !== "function") return;
    window.__cmsFetchWrapped = true;
    const originalFetch = window.fetch.bind(window);
    let pending = 0;
    let timer = null;

    function el(id, html, cls) {
        let node = document.getElementById(id);
        if (!node) {
            node = document.createElement("div");
            node.id = id;
            node.className = cls;
            node.innerHTML = html;
            node.hidden = true;
            document.body.appendChild(node);
        }
        return node;
    }
    const loading = () => el("cmsLoading", '<span class="cms-spin"></span> Đang tải...', "cms-loading");
    const offline = () => {
        const node = el("cmsOffline",
            '<i class="bi bi-exclamation-triangle"></i> Không kết nối được máy chủ. Kiểm tra mạng hoặc server rồi thử lại. '
            + '<button type="button">Tải lại trang</button>', "cms-offline");
        node.querySelector("button").onclick = function () { location.reload(); };
        return node;
    };

    window.fetch = function () {
        const silent = !!(arguments[1] && arguments[1].cmsSilent);
        if (!silent) {
            pending++;
            if (!timer) {
timer = setTimeout(function () { if (pending > 0) loading().hidden = false; }, 400);
            }
        }
        return originalFetch.apply(window, arguments).then(function (response) {
            const off = document.getElementById("cmsOffline");
            if (off) off.hidden = true;
            return response;
        }, function (error) {
            offline().hidden = false;
            throw error;
        }).finally(function () {
            if (silent) return;
            pending = Math.max(0, pending - 1);
            if (pending === 0) {
                clearTimeout(timer);
                timer = null;
                const node = document.getElementById("cmsLoading");
                if (node) node.hidden = true;
            }
        });
    };
})();

function cmsEsc(v) {
    return String(v == null ? "" : v).replace(/[&<>"']/g, function (c) {
        return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
}

/** Trang đang mở có phải là mục menu này không (so theo đường dẫn, bỏ query/hash). */
function cmsIsCurrent(href) {
    const here = location.pathname.replace(/\/+$/, "/");
    const target = new URL(href, APP_ROOT).pathname;
    if (target === here) return true;
    // mở thư mục gốc (/nhom4_website_ca_phe/) = trang chủ
    return /index\.html$/.test(target) && here === target.replace(/index\.html$/, "");
}

/* [Menu con - hieulnmth08470] Mục cha có mũi tên, bấm thì trượt xuống/thu lên các mục con.
   Chỉ mục nào khai báo children mới vẽ kiểu này; các mục khác giữ nguyên như cũ.
   Đang ở trang cha thì mở sẵn và tô đậm mục con đang xem. */
function cmsRenderParent(it) {
    const current = cmsIsCurrent(it.href);
    const perm = it.perm ? ` data-perm="${it.perm}"` : "";
    const subs = it.children.map(function (c) {
        return `<a class="cms-nav-subitem" href="${APP_ROOT + it.href}#${c.hash}" data-hash="${c.hash}"${perm}>${cmsEsc(c.text)}</a>`;
    }).join("");
    return `<div class="cms-nav-parent${current ? " open" : ""}">`
        + `<a class="cms-nav-item cms-nav-toggle${current ? " active" : ""}" href="${APP_ROOT + it.href}" role="button"${perm}>`
        + `<span class="cms-nav-icon">${it.icon}</span><span class="cms-nav-text">${cmsEsc(it.text)}</span><span class="cms-nav-caret">▾</span></a>`
        + `<div class="cms-nav-sub">${subs}</div></div>`;
}
// [Menu con - hieulnmth08470] bấm mục cha: trượt xuống/thu lên (sidebar thu gọn thì vẫn đi thẳng tới trang)
document.addEventListener("click", function (e) {
    const t = e.target.closest(".cms-nav-toggle");
    if (!t || document.body.classList.contains("cms-collapsed")) return;
    e.preventDefault();
    t.parentElement.classList.toggle("open");
});
// [Menu con - hieulnmth08470] tô đậm mục con theo # trên địa chỉ (#nha-cung-cap/thong-tin vẫn tính là Nhà cung cấp)
function cmsMarkSub() {
const h = decodeURIComponent(location.hash.slice(1)).split(/[/?]/)[0];
    document.querySelectorAll(".cms-nav-parent").forEach(function (p) {
        const on = p.querySelector(".cms-nav-toggle.active") !== null;
        p.querySelectorAll(".cms-nav-subitem").forEach(function (a) { a.classList.toggle("active", on && a.dataset.hash === h); });
    });
}
window.addEventListener("hashchange", cmsMarkSub);

function renderSidebar() {
    const groups = CMS_MENU.map(function (g) {
        const items = g.items.map(function (it) {
            if (it.children) return cmsRenderParent(it);   // [Menu con - hieulnmth08470]
            const current = cmsIsCurrent(it.href);
            return `<a class="cms-nav-item${current ? " active" : ""}" href="${APP_ROOT + it.href}"`
                + (it.perm ? ` data-perm="${it.perm}"` : "")
                + (current ? ' aria-current="page"' : "")
                + `><span class="cms-nav-icon">${it.icon}</span><span class="cms-nav-text">${cmsEsc(it.text)}</span></a>`;
        }).join("");
        return `<div class="cms-nav-group">${g.group ? `<div class="cms-nav-title">${cmsEsc(g.group)}</div>` : ""}${items}</div>`;
    }).join("");
    return `<aside class="cms-sidebar" id="cmsSidebar" aria-label="Menu quản trị">
        <nav class="cms-nav">${groups}</nav>
        <div class="cms-sidebar-foot">VCR Roastery · Nhóm 4</div>
    </aside>
    <div class="cms-backdrop" id="cmsBackdrop"></div>`;
}

function renderHeader() {
    const el = document.getElementById("header");
    if (!el) return;   // trang nào không có <div id="header"> (đăng nhập, trang khách) thì bỏ qua
    el.innerHTML = `<!-- HEADER -->
    <header class="header">
        <div class="header-left">
            <button type="button" class="cms-burger" id="cmsBurger" title="Mở / đóng menu" aria-label="Mở / đóng menu"
                    aria-controls="cmsSidebar" aria-expanded="false"><span></span><span></span><span></span></button>
            <a href="${HOME_URL}" class="logo" title="Về trang chủ"><img src="${LOGO_SRC}" alt="VCR Roastery"> <span class="logo-text">VIETNAM COFFEE ROASTERY</span></a>
        </div>

        <div class="header-right">
            <!-- Thông báo (UC127): số chưa đọc lấy từ /api/thong-bao, chỉ hiện cho chủ cửa hàng -->
            <a href="${NOTIFY_URL}" class="notify" id="notifyBell" title="Thông báo" hidden>
                <i class="bi bi-bell"></i>
                <span class="notify-count" id="notifyCount" hidden>0</span>
            </a>

            <!-- Tài khoản -->
            <div class="account">
                <div class="account-btn" onclick="toggleMenu()">
                    <div class="avatar"><svg viewBox="0 0 24 24" width="60%" height="60%" fill="currentColor" aria-hidden="true"><path d="M12 12a5 5 0 1 0 0-10 5 5 0 0 0 0 10Zm0 2c-4.4 0-8 2.2-8 5v3h16v-3c0-2.8-3.6-5-8-5Z"/></svg></div>
<span class="account-name" data-user-name>Tài khoản</span><span class="account-caret">▾</span>
                </div>

                <div class="dropdown" id="accountMenu">
                    <div class="dropdown-top">
                        <div class="dropdown-avatar"><svg viewBox="0 0 24 24" width="60%" height="60%" fill="currentColor" aria-hidden="true"><path d="M12 12a5 5 0 1 0 0-10 5 5 0 0 0 0 10Zm0 2c-4.4 0-8 2.2-8 5v3h16v-3c0-2.8-3.6-5-8-5Z"/></svg></div>
                        <div>
                            <div class="dropdown-name" data-user-name>Đang tải...</div>
                            <div class="dropdown-role" data-user-role></div>
                        </div>
                    </div>

                    <a href="${PROFILE_URL}" class="dropdown-item">
                        <div class="item-left">
                            <div class="item-icon"><i class="bi bi-person"></i></div>
                            <div>
                                <div class="item-title">Hồ sơ cá nhân</div>
                                <div class="item-sub">Thông tin cá nhân</div>
                            </div>
                        </div>
                        <span>›</span>
                    </a>

                    <div class="dropdown-bottom">
                        <a href="${LOGIN_URL}" class="logout-btn" onclick="return logout(event)">Đăng xuất</a>
                    </div>
                </div>
            </div>
        </div>
    </header>` + renderSidebar();

    document.body.classList.add("cms");
    try {
        if (localStorage.getItem("cmsCollapsed") === "1") document.body.classList.add("cms-collapsed");
    } catch (e) { /* trình duyệt chặn localStorage thì bỏ qua */ }

    const burger = document.getElementById("cmsBurger");
    const backdrop = document.getElementById("cmsBackdrop");
    const small = function () { return window.matchMedia("(max-width: 900px)").matches; };
    burger.addEventListener("click", function () {
        if (small()) {
            const open = document.body.classList.toggle("cms-open");
            burger.setAttribute("aria-expanded", String(open));
        } else {
            const collapsed = document.body.classList.toggle("cms-collapsed");
            try { localStorage.setItem("cmsCollapsed", collapsed ? "1" : "0"); } catch (e) { /* bỏ qua */ }
        }
    });
    backdrop.addEventListener("click", function () {
        document.body.classList.remove("cms-open");
        burger.setAttribute("aria-expanded", "false");
    });
}
renderHeader();
cmsMarkSub();   // [Menu con - hieulnmth08470]

/** Ẩn mục menu thiếu quyền + gắn class perm-<MÃ> lên <body> để CSS từng trang ẩn nút không được dùng. */
function applyPermissions(permissions) {
    const set = new Set(permissions || []);
    // mục menu + thẻ ở trang Tổng quan (và bất kỳ phần tử nào có data-perm) thiếu quyền thì ẩn
document.querySelectorAll("[data-perm]").forEach(function (a) {
        // [Quyền quầy - hieulnmth08470] data-perm="A|B": có 1 trong các quyền là hiện (1 quyền vẫn như cũ)
        a.hidden = !a.dataset.perm.split("|").some(function (p) { return set.has(p.trim()); });
    });
    document.querySelectorAll(".cms-nav-group").forEach(function (g) {
        const visible = g.querySelectorAll(".cms-nav-item:not([hidden])").length;
        g.hidden = visible === 0;
    });
    set.forEach(function (code) { document.body.classList.add("perm-" + code); });
    document.body.classList.add("perm-ready");
}

// Hiện tên người đang đăng nhập trên header (UC6) + lọc menu theo quyền
async function refreshHeaderUser() {
    try {
        const response = await fetch(AUTH_API + "?action=me", { cache: "no-store" });
        if (!response.ok) return;
        const me = await response.json();
        const name = (me.fullName || me.username || "").trim();
        document.querySelectorAll("[data-user-name]").forEach(function (el) { el.textContent = name; });
        document.querySelectorAll("[data-user-role]").forEach(function (el) { el.textContent = me.roleName || ""; });
        applyPermissions(me.permissions);
        window.currentUser = me;
        document.dispatchEvent(new CustomEvent("cms:user", { detail: me }));
    } catch (e) {
        // không có mạng thì giữ nguyên header
    }
}
window.refreshHeaderUser = refreshHeaderUser;
if (document.getElementById("header")) refreshHeaderUser();

// Chuông thông báo: số thông báo kho chưa đọc (phần Lê Nguyễn Minh Hiếu, UC127)
async function refreshNotifyCount() {
    const bell = document.getElementById("notifyBell");
    const count = document.getElementById("notifyCount");
    if (!bell) return;
    try {
        const response = await fetch(NOTIFY_API + "?view=count", { cache: "no-store" });
        if (!response.ok) return;
        const data = await response.json();
        bell.hidden = !data.canView;
        count.hidden = !data.unread;
        count.textContent = data.unread > 99 ? "99+" : data.unread;
    } catch (e) {
        // không có mạng thì giữ nguyên
    }
}
window.refreshNotifyCount = refreshNotifyCount;
if (document.getElementById("header")) {
    refreshNotifyCount();
    setInterval(function () { if (!document.hidden) refreshNotifyCount(); }, 60000);   // tab ẩn thì thôi hỏi
}

// Đăng xuất (UC2): đóng phiên trên server rồi về trang đăng nhập
function logout(event) {
    if (event) event.preventDefault();
    fetch(AUTH_API, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: "action=logout",
    }).catch(function () {}).finally(function () { location.href = LOGIN_URL; });
    return false;
}
window.logout = logout;

// Mở/đóng menu "Tài khoản" (dùng chung cho mọi trang; trang nào đã tự viết toggleMenu thì giữ bản của trang)
if (typeof window.toggleMenu !== "function") {
window.toggleMenu = function () {
        const menu = document.getElementById("accountMenu");
        if (menu) menu.classList.toggle("show");
    };
}
window.addEventListener("click", function (e) {
    const menu = document.getElementById("accountMenu");
    if (menu && !e.target.closest(".account")) menu.classList.remove("show");
});
document.addEventListener("keydown", function (e) {
    if (e.key !== "Escape") return;
    const menu = document.getElementById("accountMenu");
    if (menu) menu.classList.remove("show");
    document.body.classList.remove("cms-open");
});

// Nút "Trang chủ" cũ: layout CMS đã có menu bên trái nên không vẽ nữa (giữ hàm để trang cũ không lỗi)
function renderHome() {
    const el = document.getElementById("home");
    if (el) el.innerHTML = "";
}
renderHome();

/* ================= Thông báo & hộp xác nhận dùng chung =================
 * cmsToast(msg, "ok" | "error" | "warn") — thông báo góc phải, tự tắt.
 * cmsConfirm(msg, { okText, danger }) → Promise<boolean> — thay confirm() của trình duyệt.
 * alert() cũ trên mọi trang được chuyển thành cmsToast để giao diện thống nhất.
 */
(function () {
    function root() {
        let r = document.getElementById("cmsToastRoot");
        if (!r) {
            r = document.createElement("div");
            r.id = "cmsToastRoot";
            r.className = "cms-toast-root";
            r.setAttribute("aria-live", "polite");
            document.body.appendChild(r);
        }
        return r;
    }
    function guessType(msg) {
        const m = String(msg || "");
        if (/^\s*(✅|Đã |Hợp lệ)/.test(m)) return "ok";
        if (/lỗi|không |⚠|cảnh báo|vui lòng|chưa /i.test(m)) return /⚠|cảnh báo|vui lòng|chưa /i.test(m) ? "warn" : "error";
        return "ok";
    }
    window.cmsToast = function (message, type) {
        const t = type || guessType(message);
        const el = document.createElement("div");
        el.className = "cms-toast cms-toast-" + t;
        el.textContent = String(message == null ? "" : message).replace(/^\s*(✅|⚠️?)\s*/, "");
        root().appendChild(el);
        setTimeout(() => el.classList.add("out"), t === "ok" ? 2600 : 4800);
        setTimeout(() => el.remove(), t === "ok" ? 3000 : 5200);
    };
    window.alert = function (message) { window.cmsToast(message); };

    window.cmsConfirm = function (message, opts) {
        const o = opts || {};
        return new Promise((resolve) => {
            const wrap = document.createElement("div");
            wrap.className = "cms-confirm-backdrop";
            wrap.innerHTML = '<div class="cms-confirm" role="dialog" aria-modal="true">'
                + '<div class="cms-confirm-msg"></div>'
                + '<div class="cms-confirm-actions"><button type="button" class="cms-btn-cancel">Hủy</button>'
                + '<button type="button" class="cms-btn-ok"></button></div></div>';
wrap.querySelector(".cms-confirm-msg").textContent = message;
            const ok = wrap.querySelector(".cms-btn-ok");
            ok.textContent = o.okText || "Đồng ý";
            if (o.danger) ok.classList.add("danger");
            const done = (v) => { document.removeEventListener("keydown", onKey); wrap.remove(); resolve(v); };
            const onKey = (e) => { if (e.key === "Escape") done(false); if (e.key === "Enter") done(true); };
            wrap.addEventListener("click", (e) => { if (e.target === wrap) done(false); });
            wrap.querySelector(".cms-btn-cancel").onclick = () => done(false);
            ok.onclick = () => done(true);
            document.addEventListener("keydown", onKey);
            document.body.appendChild(wrap);
            ok.focus();
        });
    };
})();

/* ================= MÀN KHÓA PIN (tài khoản quầy dùng chung) =================
 * - Tài khoản quầy: vào trang là màn khóa, gõ PIN bằng bàn phím thật (mọi ký tự in được, phân biệt hoa/thường), Enter để mở.
 * - Rảnh quá pos.lock_idle_minutes (server kiểm tra) hoặc bấm "Khóa / Đổi người" -> khóa lại.
 * - Mọi API trả 423 -> hiện màn khóa. Giỏ hàng đang dở nằm trong JS của trang nên không mất.
 * - Tài khoản chủ: không có màn khóa.
 */
(function () {
    if (!document.getElementById("header")) return;      // chỉ trang quản trị
    const API = APP_ROOT + "api/operator";
    const baseFetch = window.fetch;                       // fetch đã bọc "Đang tải..." ở trên
    let st = null, active = false, busy = false, box = null;

    function post(params) {
        return baseFetch(API, {
            method: "POST",
            headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
            body: new URLSearchParams(params).toString(),
        }).then(function (r) { return r.json(); });
    }

    /* =====================================================================
       MÀN KHÓA PIN (chuẩn giao diện Bootstrap 5 của nhóm, 05/12)
       - Nhập PIN bằng bàn phím thật; PIN gồm mọi ký tự in được, phân biệt hoa / thường.
       - Enter: mở khóa · Esc: xóa hết để gõ lại. Con trỏ luôn nằm sẵn trong ô PIN.
       - Sai: rung card, viền đỏ, "Còn r/n lần thử", tự bôi đen chuỗi cũ để gõ đè.
       - Sai quá số lần: khóa ô nhập, đồng hồ đếm ngược + thanh đỏ thu dần, hết giờ tự mở lại.
       - CSS tự chứa (gắn trong #cmsLock) vì nhiều trang của nhóm chưa nạp Bootstrap.
       - Khi đang khóa, mọi phím chỉ vào ô PIN (không lọt xuống ô quét QR / phím tắt của trang).
       ===================================================================== */
    // Icon vector Bootstrap Icons cho màn khóa + thẻ người thao tác (trang nào chưa nạp thì nạp thêm)
    if (!document.querySelector('link[href*="bootstrap-icons"]')) {
        const bi = document.createElement("link");
        bi.rel = "stylesheet";
bi.href = "https://cdn.jsdelivr.net/npm/bootstrap-icons@1.11.3/font/bootstrap-icons.min.css";
        document.head.appendChild(bi);
    }

    const REASON = {
        LOGIN: "Bắt đầu ca làm việc",
        MANUAL: "Đang chuyển giao ca",
        IDLE: null                                        // "Hết thời gian chờ n phút" (theo cấu hình)
    };
    let timer = null;

    function $(id) { return document.getElementById(id); }
    function input() { return $("cmsLockPin"); }
    function isShown() { return !!box && !box.hidden; }

    function injectCss() {
        if ($("cmsLockStyle")) return;
        const css = document.createElement("style");
        css.id = "cmsLockStyle";
        css.textContent = `
#cmsLock{position:fixed;inset:0;z-index:10000;display:flex;align-items:center;justify-content:center;
  background:rgba(62,39,35,.45);backdrop-filter:blur(8px);-webkit-backdrop-filter:blur(8px);
  font-family:system-ui,-apple-system,"Segoe UI",Roboto,Arial,sans-serif;color:#2C1E16}
#cmsLock *{box-sizing:border-box}
#cmsLock .lk-card{width:380px;max-width:94vw;background:#fff;border:0;border-radius:4px;padding:26px 24px 16px;
  box-shadow:0 1rem 3rem rgba(0,0,0,.25);text-align:center}
#cmsLock .lk-icon{font-size:2.5rem;line-height:1;color:#3E2723;margin-bottom:8px}
#cmsLock h3{margin:0 0 8px;font-size:1.25rem;font-weight:700;color:#3E2723}
#cmsLock .lk-badge{display:inline-flex;align-items:center;gap:.35em;padding:.3em .6em;border-radius:2px;font-size:.75rem;
  font-weight:600;background:#FEF3C7;color:#92400E;border:1px solid #F59E0B}
#cmsLock .lk-prev{margin-top:8px;font-size:.85rem;color:#8C7B6E}
#cmsLock .lk-group{display:flex;align-items:stretch;margin-top:18px;background:#fff;
  border:1px solid #C8A27A;border-radius:4px;transition:border-color .15s}
#cmsLock .lk-group:focus-within{border-color:#D97706}
#cmsLock .lk-group.is-invalid{border-color:#DC3545}
#cmsLock .lk-addon{display:flex;align-items:center;justify-content:center;width:48px;flex:0 0 48px;
  border:0;background:transparent;color:#8C7B6E;font-size:1.25rem;padding:0}
#cmsLock button.lk-addon{cursor:pointer}
#cmsLock button.lk-addon:hover{color:#3E2723}
#cmsLock .lk-field{position:relative;flex:1;min-width:0}
#cmsLock .lk-input{position:absolute;inset:0;width:100%;height:100%;opacity:0;border:0;padding:0;cursor:text;font-size:16px}
#cmsLock .lk-group:has(.lk-input:disabled){background:#F3F3F3}
#cmsLock .lk-slots{display:flex;justify-content:center;gap:12px;padding:.6rem 0 .7rem;pointer-events:none}
#cmsLock .lk-slot{position:relative;width:22px;height:32px;display:flex;align-items:flex-end;justify-content:center;
  border-bottom:2px solid #C9BBAE;font:700 1.4rem/1 Consolas,"Courier New",monospace;color:#2C1E16;padding-bottom:3px}
#cmsLock .lk-slot.filled{border-bottom-color:#3E2723}
#cmsLock .lk-slot.dot{font-size:1rem;padding-bottom:7px}
#cmsLock .lk-slot.active{border-bottom-color:#D97706}
#cmsLock .lk-slot.active::after{content:"";position:absolute;left:50%;bottom:6px;width:2px;height:22px;margin-left:-1px;
  background:#2C1E16;animation:lkBlink 1s step-end infinite}
#cmsLock .lk-slot.sel{background:#E8DCCB}
#cmsLock .lk-group.is-invalid .lk-slot{border-bottom-color:#DC3545}
#cmsLock .lk-group:has(.lk-input:disabled) .lk-slot{color:#9CA3AF;border-bottom-color:#D1D5DB}
@keyframes lkBlink{50%{opacity:0}}
#cmsLock .lk-meta{display:flex;justify-content:space-between;align-items:center;margin-top:6px;font-size:.8rem}
#cmsLock .lk-caps{color:#B45309;font-weight:600;visibility:hidden}
#cmsLock .lk-caps.on{visibility:visible}
#cmsLock .lk-count{color:#8C7B6E;font-variant-numeric:tabular-nums}
#cmsLock .lk-msg{min-height:22px;margin:6px 0 8px;font-size:.875rem;color:#DC3545;font-weight:600}
#cmsLock .lk-btn{display:flex;align-items:center;justify-content:center;gap:.5em;width:100%;padding:.75rem 1rem;
  font-size:1.1rem;font-weight:700;border:0;border-radius:4px;background:#3E2723;color:#fff;cursor:pointer;transition:background .15s}
#cmsLock .lk-btn:hover:not(:disabled){background:#2A1A17}
#cmsLock .lk-btn:disabled{opacity:.5;cursor:not-allowed}
#cmsLock hr{margin:18px 0 10px;border:0;border-top:1px solid #EAE2D6}
#cmsLock .lk-out{background:none;border:0;padding:0;color:#8C7B6E;font-size:.8rem;text-decoration:none;cursor:pointer}
#cmsLock .lk-out:hover{color:#3E2723;text-decoration:underline}
#cmsLock .lk-timer{margin:16px 0 4px}
#cmsLock .lk-clock{font:700 3rem/1 Consolas,monospace;color:#DC3545;font-variant-numeric:tabular-nums}
#cmsLock .lk-progress{height:8px;margin-top:10px;border-radius:0;background:#F8D7DA;overflow:hidden}
#cmsLock .lk-bar{height:100%;width:100%;background:#DC3545;transition:width 1s linear}
#cmsLock .lk-shake{animation:lkShake .4s}
@keyframes lkShake{10%,90%{transform:translateX(-2px)}20%,80%{transform:translateX(4px)}
  30%,50%,70%{transform:translateX(-8px)}40%,60%{transform:translateX(8px)}}
@media (prefers-reduced-motion:reduce){#cmsLock .lk-shake{animation:none}}`;
        document.head.appendChild(css);
    }

    function build() {
        injectCss();
        box = document.createElement("div");
        box.id = "cmsLock";
        box.hidden = true;
        box.innerHTML = ''
            + '<form class="lk-card" id="cmsLockForm" autocomplete="off" novalidate>'
            + '  <div class="lk-icon"><i class="bi bi-shield-lock"></i></div>'
            + '  <h3>Xác thực nhân viên trực quầy</h3>'
            + '  <span class="lk-badge"><i class="bi bi-clock-history"></i><span id="cmsLockReason">Bắt đầu ca làm việc</span></span>'
            + '  <div class="lk-prev" id="cmsLockPrev"></div>'
            + '  <div class="lk-group" id="cmsLockGroup">'
            + '    <span class="lk-addon" aria-hidden="true"><i class="bi bi-key"></i></span>'
            + '    <div class="lk-field">'
+ '      <div class="lk-slots" id="cmsLockSlots" aria-hidden="true"></div>'
            + '      <input id="cmsLockPin" class="lk-input" type="password" aria-label="Mã PIN"'
            + '             autocomplete="off" autocapitalize="off" autocorrect="off" spellcheck="false" />'
            + '    </div>'
            + '    <button type="button" class="lk-addon" id="cmsLockEye" aria-label="Hiện mã PIN"><i class="bi bi-eye"></i></button>'
            + '  </div>'
            + '  <div class="lk-meta">'
            + '    <span class="lk-caps" id="cmsLockCaps"><i class="bi bi-exclamation-triangle-fill"></i> Đang bật Caps Lock</span>'
            + '  </div>'
            + '  <div class="lk-timer" id="cmsLockTimer" hidden>'
            + '    <div class="lk-clock" id="cmsLockClock">00:00</div>'
            + '    <div class="lk-progress"><div class="lk-bar" id="cmsLockBar"></div></div>'
            + '  </div>'
            + '  <div class="lk-msg" id="cmsLockMsg" role="alert"></div>'
            + '  <button type="submit" class="lk-btn" id="cmsLockOk"><i class="bi bi-unlock"></i>Mở khóa quầy</button>'
            + '  <hr />'
            + '  <button type="button" class="lk-out" id="cmsLockLogout"><i class="bi bi-box-arrow-right"></i> Đăng xuất tài khoản quầy</button>'
            + '</form>';
        document.body.appendChild(box);

        const pin = input();
        $("cmsLockForm").onsubmit = function (e) { e.preventDefault(); submit(); };
        $("cmsLockLogout").onclick = function () { window.logout(); };
        $("cmsLockEye").onclick = function () {
            pin.type = pin.type === "password" ? "text" : "password";
            eye(pin.type === "text");
            pin.focus();
            count();
        };
        pin.addEventListener("input", function () {
            $("cmsLockGroup").classList.remove("is-invalid");
            count();
        });
        // Con trỏ luôn ở vạch đang chờ nhập (cuối chuỗi), trừ khi cả chuỗi đang được bôi đen để gõ đè
        ["focus", "blur", "keyup", "mouseup", "select"].forEach(function (ev) {
            pin.addEventListener(ev, function () {
                const len = pin.value.length;
                const all = len > 0 && pin.selectionStart === 0 && pin.selectionEnd === len;
                if (ev !== "blur" && !all && pin.selectionStart !== len) pin.setSelectionRange(len, len);
                count();
            });
        });
        // Bấm vào chỗ trống trên màn khóa vẫn giữ con trỏ trong ô PIN
        box.addEventListener("mousedown", function (e) {
            if (!e.target.closest("button, input")) { e.preventDefault(); if (!pin.disabled) pin.focus(); }
        });
        // Bắt phím ở pha capture: phím nào cũng vào ô PIN, không chạy phím tắt / ô quét của trang bên dưới
        document.addEventListener("keydown", function (e) {
            if (!isShown()) return;
$("cmsLockCaps").classList.toggle("on", !!(e.getModifierState && e.getModifierState("CapsLock")));
            if (e.key === "Escape") {
                e.preventDefault();
                pin.value = "";
                $("cmsLockGroup").classList.remove("is-invalid");
                if (!timer) $("cmsLockMsg").textContent = "";
                count();
            }
            if (e.target !== pin && !e.target.closest("#cmsLock") && !pin.disabled) pin.focus();
            e.stopPropagation();
        }, true);
    }

    /** Vẽ 6 ô ký tự: vạch trống / chấm tròn (hoặc ký tự thật khi bấm hiện) / con trỏ nháy ở vạch đang chờ */
    function count() {
        const pin = input();
        const v = pin.value;
        const n = st.length;
        const focused = document.activeElement === pin && !pin.disabled;
        const all = v.length > 0 && pin.selectionStart === 0 && pin.selectionEnd === v.length;
        let html = "";
        for (let i = 0; i < n; i++) {
            const ch = v.charAt(i);
            const cls = ["lk-slot"];
            if (ch) cls.push("filled");
            if (ch && pin.type === "password") cls.push("dot");
            if (ch && all) cls.push("sel");
            if (focused && !all && i === v.length) cls.push("active");
            html += '<span class="' + cls.join(" ") + '">'
                + (ch ? (pin.type === "password" ? "●" : cmsEsc(ch)) : "") + "</span>";
        }
        $("cmsLockSlots").innerHTML = html;
    }

    function eye(showing) {
        const b = $("cmsLockEye");
        b.innerHTML = showing ? '<i class="bi bi-eye-slash"></i>' : '<i class="bi bi-eye"></i>';
        b.setAttribute("aria-label", showing ? "Ẩn mã PIN" : "Hiện mã PIN");
    }

    function setReason(reason, message) {
        const text = reason === "IDLE" ? "Hết thời gian chờ " + (st.idleMinutes || 15) + " phút"
            : REASON[reason] || message || "Nhập PIN để tiếp tục";
        $("cmsLockReason").textContent = text;
        $("cmsLockPrev").textContent = st.prevOperatorCode
            ? "Người trực trước: " + st.prevOperatorCode + " - " + st.prevOperatorName : "";
    }

    function enableInput(on) {
        const pin = input();
        pin.disabled = !on;
        $("cmsLockOk").disabled = !on;
        if (on) setTimeout(function () { pin.focus(); }, 0);
    }

    /** Khóa tạm do sai PIN quá số lần: đếm ngược, thanh đỏ thu dần, hết giờ tự mở lại ô nhập */
    function startCountdown(secs) {
        clearInterval(timer);
        const total = Math.max(1, secs);
        let left = total;
        input().value = "";
        count();
        enableInput(false);
        $("cmsLockGroup").classList.remove("is-invalid");
        $("cmsLockTimer").hidden = false;
        $("cmsLockMsg").textContent = "Tạm khóa do nhập sai nhiều lần";
        const bar = $("cmsLockBar");
        bar.style.transition = "none";
        bar.style.width = "100%";
void bar.offsetWidth;
        bar.style.transition = "";
        function tick() {
            const m = Math.floor(left / 60), s = left % 60;
            $("cmsLockClock").textContent = String(m).padStart(2, "0") + ":" + String(s).padStart(2, "0");
            bar.style.width = (left / total * 100) + "%";
            if (left <= 0) {
                clearInterval(timer);
                timer = null;
                $("cmsLockTimer").hidden = true;
                $("cmsLockMsg").textContent = "";
                enableInput(true);
            }
            left--;
        }
        tick();
        timer = setInterval(tick, 1000);
    }

    /** Lấy lại lý do khóa, người trực trước, thời gian khóa PIN còn lại từ server */
    function refresh(message) {
        return baseFetch(API, { cache: "no-store" }).then(function (r) { return r.ok ? r.json() : null; })
            .then(function (d) {
                if (!d || !isShown()) return;
                st = d;
                setReason(d.lockReason, message);
                if (d.pinLockedSeconds > 0) startCountdown(d.pinLockedSeconds);
            }).catch(function () {});
    }

    function show(message) {
        if (!st || st.isOwner) return;
        if (!box) build();
        const wasShown = isShown();
        const pin = input();
        if (!wasShown) {
            pin.value = "";
            pin.type = "password";
            eye(false);
            $("cmsLockGroup").classList.remove("is-invalid");
            $("cmsLockMsg").textContent = "";
        }
        pin.maxLength = st.length;
        count();
        setReason(st.lockReason, message);
        box.hidden = false;
        box.style.display = "flex";
        if (document.activeElement && document.activeElement !== pin) document.activeElement.blur();
        if (!timer) enableInput(true);
        if (!wasShown) refresh(message);
    }

    function hide(code, name) {
        if (box) { box.hidden = true; box.style.display = "none"; clearInterval(timer); timer = null; }
        showOperator(code, name);
    }

    function showOperator(code, name) {
        let tag = document.getElementById("cmsOperator");
        const right = document.querySelector(".header-right");
        if (!tag && right) {
            tag = document.createElement("div");
            tag.id = "cmsOperator";
            tag.style.cssText = "display:flex;align-items:center;gap:8px;margin-right:12px;font-size:14px";
            right.insertBefore(tag, right.firstChild);
        }
        if (!tag) return;
        const label = (code ? code + " - " : "") + (name || "");
        tag.innerHTML = !st || !name ? ""
            : '<span class="cms-op-badge" title="Người đang thao tác: mọi đơn, phiếu ghi theo người này"'
              + ' style="background:#FEF3C7;border:1px solid #F59E0B;color:#78350F;border-radius:2px;padding:3px 10px;white-space:nowrap"><i class="bi bi-person-badge"></i> <b>'
+ cmsEsc(label) + '</b></span>'
              + (st.isOwner ? ""
                : '<button type="button" id="cmsLockNow" style="border:1px solid #D97706;color:#D97706;background:#fff;border-radius:4px;padding:4px 10px;cursor:pointer"><i class="bi bi-lock"></i> Đổi người</button>');
        const btn = document.getElementById("cmsLockNow");
        if (btn) btn.onclick = window.lockNow;
    }

    async function submit() {
        if (busy || timer) return;
        const pin = input();
        const group = $("cmsLockGroup");
        if (pin.value.length !== st.length) {
            $("cmsLockMsg").textContent = "PIN gồm đúng " + st.length + " ký tự";
            group.classList.add("is-invalid");
            pin.focus();
            return;
        }
        busy = true;
        $("cmsLockOk").disabled = true;
        let d;
        try {
            d = await post({ action: "unlock", pin: pin.value });
        } catch (e) {
            d = { status: "ERROR" };
        }
        busy = false;
        $("cmsLockOk").disabled = false;
        if (d.status === "OK") {
            pin.value = "";
            hide(d.operatorCode, d.operatorName);
            document.dispatchEvent(new CustomEvent("cms:operator", { detail: d }));
        } else if (d.status === "LOCKED") {
            startCountdown(d.lockedSeconds);
        } else {
            $("cmsLockMsg").textContent = d.status === "WRONG"
                ? "Sai mã PIN, còn " + d.remainingAttempts + "/" + (d.maxFailed || st.maxFailed) + " lần thử"
                : (d.error || "Không kiểm tra được PIN, thử lại");
            group.classList.add("is-invalid");
            const card = $("cmsLockForm");
            card.classList.remove("lk-shake");
            void card.offsetWidth;
            card.classList.add("lk-shake");
            pin.focus();
            pin.select();                                 // gõ lại là đè lên chuỗi cũ
        }
    }

    // Có thao tác thật của người dùng thì báo server (không tính các lệnh tự động chạy nền)
    ["click", "keydown", "touchstart", "scroll"].forEach(function (ev) {
        document.addEventListener(ev, function () {
            if (!box || box.hidden) active = true;            // bấm trên màn khóa không tính
        }, { passive: true, capture: true });
    });
    setInterval(function () {
        if (!st || st.isOwner) return;
        const wasActive = active;
        active = false;
        post({ action: "ping", active: String(wasActive) }).then(function (d) {
            if (d.locked) show();
        }).catch(function () {});
    }, 60000);

    // API trả 423 -> hiện màn khóa
    window.fetch = function () {
        return baseFetch.apply(window, arguments).then(function (r) {
            if (r.status === 423) show("Màn hình đã khóa");
            return r;
        });
    };

    window.lockNow = function () {
post({ action: "lock" }).finally(function () { show(); });
    };

    baseFetch(API, { cache: "no-store" }).then(function (r) { return r.ok ? r.json() : null; }).then(function (d) {
        if (!d) return;
        st = d;
        if (!d.isOwner && d.locked) show(); else hide(d.operatorCode, d.operatorName);
    }).catch(function () {});
})();
