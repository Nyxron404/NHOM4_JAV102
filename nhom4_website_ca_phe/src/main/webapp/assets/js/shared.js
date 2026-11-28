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
        { icon: "🏠", text: "Tổng quan", href: "index.html" },
    ] },
    { group: "Bán hàng", items: [
        { icon: "☕", text: "Bán hàng tại quầy", href: "pages/longdtta00178/longdtta00178.html", perm: "SALES_POS" },
        { icon: "🧾", text: "Hóa đơn", href: "pages/longdtta00178/longdtta001782.html", perm: "SALES_INVOICE_VIEW" },
        { icon: "⚙️", text: "Cấu hình bán hàng", href: "pages/longdtta00178/longdtta001784.html", perm: "SALES_CONFIG" },
    ] },
    { group: "Kho hàng", items: [
        { icon: "📥", text: "Nhập kho & lô hàng", href: "pages/quangndth08631/nhap-kho.html", perm: "INVENTORY_MANAGE" },
        { icon: "📦", text: "Tồn kho", href: "pages/hieulnmth08470/kho-hang.html" },
        { icon: "📝", text: "Kiểm kê", href: "pages/hieulnmth08470/kiem-ke.html" },
        { icon: "🔔", text: "Thông báo kho", href: "pages/hieulnmth08470/thong-bao.html", perm: "INVENTORY_MANAGE" },
    ] },
    { group: "Sản phẩm", items: [
        { icon: "📋", text: "Sản phẩm & giá bán", href: "pages/minhpvth08530/minhpvth08530.html" },
        { icon: "🔳", text: "QR sản phẩm", href: "qr.html", perm: "PRODUCT_MANAGE" },
        { icon: "🗂️", text: "Danh mục & nhà cung cấp", href: "pages/hieulnmth08470/hieulnmth08470.html" },
    ] },
    { group: "Báo cáo", items: [
        { icon: "📊", text: "Thống kê & báo cáo", href: "pages/quangndth08631/bao-cao.html", perm: "REPORT_VIEW" },
    ] },
    { group: "Hệ thống", items: [
        { icon: "👥", text: "Nhân viên & phân quyền", href: "pages/minhpvth08530/tai-khoan.html", perm: "USER_MANAGE" },
        { icon: "👤", text: "Hồ sơ cá nhân", href: "pages/minhpvth08530/ho-so.html" },
    ] },
];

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

function renderSidebar() {
    const groups = CMS_MENU.map(function (g) {
        const items = g.items.map(function (it) {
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
                🔔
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
                            <div class="item-icon">👤</div>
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

/** Ẩn mục menu thiếu quyền + gắn class perm-<MÃ> lên <body> để CSS từng trang ẩn nút không được dùng. */
function applyPermissions(permissions) {
    const set = new Set(permissions || []);
    // mục menu + thẻ ở trang Tổng quan (và bất kỳ phần tử nào có data-perm) thiếu quyền thì ẩn
    document.querySelectorAll("[data-perm]").forEach(function (a) {
        a.hidden = !set.has(a.dataset.perm);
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
    setInterval(refreshNotifyCount, 60000);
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
