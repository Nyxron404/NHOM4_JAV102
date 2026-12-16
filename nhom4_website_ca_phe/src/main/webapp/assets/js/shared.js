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
        { icon: '<i class="bi bi-box-arrow-in-down"></i>', text: "Nhập hàng", href: "pages/longdtta00178/nhap-hang.html", perm: "INVENTORY_MANAGE" },
        // [Quyền quầy - hieulnmth08470] perm "A|B" = có 1 trong các quyền là hiện
        { icon: '<i class="bi bi-box-seam"></i>', text: "Tồn kho", href: "pages/hieulnmth08470/kho-hang.html", perm: "INVENTORY_MANAGE|INVENTORY_VIEW" },
        { icon: '<i class="bi bi-clipboard-check"></i>', text: "Kiểm kê", href: "pages/hieulnmth08470/kiem-ke.html", perm: "INVENTORY_MANAGE|INVENTORY_COUNT" },
        { icon: '<i class="bi bi-bell"></i>', text: "Thông báo", href: "pages/hieulnmth08470/thong-bao.html", perm: "INVENTORY_MANAGE" },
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
            // 12/12 Sơ chế (xử lý quả ở nông trại) và Phương pháp pha (pha ly) là 2 mục riêng
            { text: "Phương pháp sơ chế", hash: "so-che" },
            { text: "Mức rang", hash: "muc-rang" },
            { text: "Phương pháp pha", hash: "phuong-phap-pha" },
            { text: "Bảng điểm hương vị", hash: "bang-diem" },
            { text: "Thử tính điểm hương vị", hash: "thu-tinh" },
            { text: "Nhà cung cấp", hash: "nha-cung-cap" },
          ] },
    ] },
    { group: "Hệ thống", items: [
        { icon: '<i class="bi bi-people"></i>', text: "Nhân viên & phân quyền", href: "pages/minhpvth08530/tai-khoan.html", perm: "USER_MANAGE" },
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
            <a href="${NOTIFY_URL}?seen=1" class="notify" id="notifyBell" title="Thông báo" hidden>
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

// Chuông thông báo: số thông báo chưa đọc - cảnh báo + mọi hoạt động trong web (phần Lê Nguyễn Minh Hiếu, UC127)
async function refreshNotifyCount() {
    const bell = document.getElementById("notifyBell");
    const count = document.getElementById("notifyCount");
    if (!bell) return;
    try {
        const response = await fetch(NOTIFY_API + "?view=count", { cache: "no-store" });
        if (!response.ok) return;
        const data = await response.json();
        const alerts = Number(data.unreadAlerts || 0);
        bell.hidden = !data.canView;
        count.hidden = !alerts;
        count.style.backgroundColor = "#e53935";   // [11/12] số đỏ trên chuông
        count.textContent = alerts > 99 ? "99+" : alerts;
        // Chuông chỉ đếm nhóm "Cần xử lý" (cận hạn, tồn thấp, chờ duyệt)
        bell.title = alerts
            ? "Thông báo: " + alerts + " việc cần xử lý"
            : "Thông báo";
        if (data.canView && alerts) popNewNotifications(alerts);
    } catch (e) {
        // không có mạng thì giữ nguyên
    }
}
window.refreshNotifyCount = refreshNotifyCount;
if (document.getElementById("header")) {
    refreshNotifyCount();
    setInterval(function () { if (!document.hidden) refreshNotifyCount(); }, 20000);   // 20 giây hỏi 1 lần; tab ẩn thì thôi hỏi
}

// [11/12] Có thông báo mới -> chuông rung + khung nhỏ dưới chuông (mỗi thông báo chỉ hiện 1 lần trên trình duyệt này)
const NOTIFY_POP_KEY = "vcr.notify.lastPopId";
const NOTIFY_LINK_OK = /^[a-z0-9_\-\/.]+(\?[a-zA-Z0-9_=&\-]*)?$/i;
function notifyEsc(value) {
    return String(value == null ? "" : value).replace(/[&<>"']/g, function (c) {
        return { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c];
    });
}
async function popNewNotifications(unread) {
    let data;
    try {
        const response = await fetch(NOTIFY_API + "?view=list&group=ALERT&unread=true&page=1&size=5", { cache: "no-store" });
        if (!response.ok) return;
        data = await response.json();
    } catch (e) { return; }
    const rows = (data && data.rows) || [];
    const maxId = rows.reduce(function (m, n) { return Math.max(m, Number(n.notificationId) || 0); }, 0);
    const stored = localStorage.getItem(NOTIFY_POP_KEY);
    if (!maxId || (stored !== null && maxId <= Number(stored))) return;
    localStorage.setItem(NOTIFY_POP_KEY, String(maxId));
    // Lần đầu dùng trình duyệt này: chỉ ghi nhớ, không bật khung cho thông báo cũ
    if (stored === null) return;
    // Đang ở trang Thông báo thì danh sách đã hiện, không cần khung
    if (location.pathname.indexOf("thong-bao.html") >= 0) return;
    const fresh = rows.filter(function (n) { return Number(n.notificationId) > Number(stored); });
    if (fresh.length) showNotifyPopup(fresh, unread);
}
function showNotifyPopup(rows, unread) {
    if (!document.getElementById("notifyPopupStyle")) {
        const style = document.createElement("style");
        style.id = "notifyPopupStyle";
        style.textContent = "#notifyPopup{position:fixed;top:76px;right:16px;z-index:3000;width:360px;max-width:calc(100vw - 32px);"
            + "background:#fff;border-radius:12px;box-shadow:0 12px 32px rgba(0,0,0,.18);border-left:4px solid #b5651d;"
            + "display:none;overflow:hidden;font-size:14px}"
            + "#notifyPopup.show{display:block;animation:npIn .25s ease}"
            + "#notifyPopup .np-head{display:flex;align-items:center;gap:8px;padding:10px 12px;font-weight:700;color:#6b3e1d;background:#fdf3e7}"
            + "#notifyPopup .np-close{margin-left:auto;border:0;background:none;font-size:20px;line-height:1;cursor:pointer;color:#8a6a50}"
            + "#notifyPopup .np-item{display:block;padding:9px 12px;color:#2b2b2b;text-decoration:none;border-top:1px solid #f0e6dc}"
            + "#notifyPopup .np-item:hover{background:#faf5f0}"
            + "#notifyPopup .np-all{display:block;padding:8px 12px;text-align:right;color:#b5651d;font-weight:600;text-decoration:none;border-top:1px solid #f0e6dc}"
            + "@keyframes npIn{from{opacity:0;transform:translateY(-8px)}to{opacity:1;transform:none}}"
            + "#notifyBell.ring i{display:inline-block;animation:npRing .8s ease 2}"
            + "@keyframes npRing{0%,100%{transform:rotate(0)}20%{transform:rotate(16deg)}40%{transform:rotate(-13deg)}60%{transform:rotate(9deg)}80%{transform:rotate(-6deg)}}";
        document.head.appendChild(style);
    }
    let box = document.getElementById("notifyPopup");
    if (!box) {
        box = document.createElement("div");
        box.id = "notifyPopup";
        box.setAttribute("role", "status");
        document.body.appendChild(box);
    }
    const items = rows.slice(0, 3).map(function (n) {
        const href = n.notificationType === "ACTIVITY" && n.linkUrl && NOTIFY_LINK_OK.test(n.linkUrl)
            ? APP_ROOT + n.linkUrl : NOTIFY_URL + "?seen=1";
        return '<a class="np-item" href="' + notifyEsc(href) + '">' + notifyEsc(n.message) + "</a>";
    }).join("");
    box.innerHTML = '<div class="np-head"><i class="bi bi-bell-fill"></i> '
        + (unread > 1 ? unread + " thông báo chưa đọc" : "Có thông báo mới")
        + '<button type="button" class="np-close" aria-label="Đóng">×</button></div>' + items
        + '<a class="np-all" href="' + NOTIFY_URL + '?seen=1">Xem tất cả thông báo</a>';
    box.classList.add("show");
    box.querySelector(".np-close").onclick = function () { box.classList.remove("show"); };
    clearTimeout(box.hideTimer);
    box.hideTimer = setTimeout(function () { box.classList.remove("show"); }, 12000);
    const bell = document.getElementById("notifyBell");
    if (bell) {
        bell.classList.remove("ring");
        void bell.offsetWidth;   // chạy lại hiệu ứng rung
        bell.classList.add("ring");
    }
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

    window.cmsPrompt = function (message, opts) {
        const o = opts || {};
        return new Promise((resolve) => {
            const wrap = document.createElement("div");
            wrap.className = "cms-confirm-backdrop";
            wrap.innerHTML = '<div class="cms-confirm" role="dialog" aria-modal="true">'
                + '<div class="cms-confirm-msg"></div>'
                + '<input type="text" class="cms-prompt-input" />'
                + '<div class="cms-confirm-actions"><button type="button" class="cms-btn-cancel">Hủy</button>'
                + '<button type="button" class="cms-btn-ok"></button></div></div>';
            wrap.querySelector(".cms-confirm-msg").textContent = message;
            const input = wrap.querySelector(".cms-prompt-input");
            input.value = o.defaultValue || "";
            if (o.placeholder) input.placeholder = o.placeholder;
            const ok = wrap.querySelector(".cms-btn-ok");
            ok.textContent = o.okText || "Đồng ý";
            if (o.danger) ok.classList.add("danger");
            const done = (v) => { document.removeEventListener("keydown", onKey); wrap.remove(); resolve(v); };
            const onKey = (e) => {
                if (e.key === "Escape") done(null);
                if (e.key === "Enter") { e.preventDefault(); done(input.value); }
            };
            wrap.addEventListener("click", (e) => { if (e.target === wrap) done(null); });
            wrap.querySelector(".cms-btn-cancel").onclick = () => done(null);
            ok.onclick = () => done(input.value);
            document.addEventListener("keydown", onKey);
            document.body.appendChild(wrap);
            input.focus();
        });
    };
})();

/* ================= MÀN KHÓA PIN CÁ NHÂN (Phạm Văn Minh, 10/12) =================
 * Bản cũ (tài khoản quầy dùng chung + PIN theo người thao tác, bọc fetch 423 của /api/operator) đã bỏ.
 * Bản mới: mỗi nhân viên 1 tài khoản + PIN riêng 4-6 số; rảnh tay 15 phút thì khóa màn hình, có nút
 * "Khóa màn hình", sai PIN 5 lần thì khóa tài khoản. Toàn bộ giao diện nằm trong file riêng của Minh:
 * assets/js/minhpvth08530-khoa-man-hinh.js — ở đây chỉ nạp file đó cho mọi trang có thanh trên.
 */
if (document.getElementById("header")) {
    const pinLockScript = document.createElement("script");
    pinLockScript.src = APP_ROOT + "assets/js/minhpvth08530-khoa-man-hinh.js?v=20261210r";
    document.head.appendChild(pinLockScript);
}

/* ================= GIAO DIỆN ĐIỆN THOẠI (14/12) =================
 * Màn ≤ 760px: bọc mọi bảng vào khung vuốt ngang (.m-table-scroll, kiểu ở assets/css/mobile.css)
 * để cột không bị bóp. Bảng đã nằm trong khung cuộn sẵn, hoặc có class "m-no-wrap", thì bỏ qua.
 * Bảng vẽ sau (mở hộp thoại, tải trang) cũng được bọc nhờ theo dõi thay đổi DOM. Máy tính không đổi gì.
 */
(function () {
    const phone = window.matchMedia("screen and (max-width: 760px)");
    function scrollsX(el) {
        const o = getComputedStyle(el).overflowX;
        return o === "auto" || o === "scroll";
    }
    function wrapTable(t) {
        if (t.dataset.mWrapped || t.classList.contains("m-no-wrap") || t.closest(".m-no-wrap")) return;
        const p = t.parentElement;
        if (!p || p.classList.contains("m-table-scroll") || p.classList.contains("table-responsive") || scrollsX(p)) {
            t.dataset.mWrapped = "1";
            return;
        }
        const box = document.createElement("div");
        box.className = "m-table-scroll";
        p.insertBefore(box, t);
        box.appendChild(t);
        t.dataset.mWrapped = "1";
    }
    function wrapAll(root) {
        if (!phone.matches) return;
        (root.tagName === "TABLE" ? [root] : root.querySelectorAll("table")).forEach(wrapTable);
    }
    function start() {
        wrapAll(document.body);
        new MutationObserver(function (list) {
            if (!phone.matches) return;
            list.forEach(function (m) {
                m.addedNodes.forEach(function (n) { if (n.nodeType === 1) wrapAll(n); });
            });
        }).observe(document.body, { childList: true, subtree: true });
    }
    if (document.readyState === "loading") document.addEventListener("DOMContentLoaded", start);
    else start();
})();
