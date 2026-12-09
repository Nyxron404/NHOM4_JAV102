/* =====================================================================
   Hàm dùng chung cho các trang khách hàng thành viên (/thanh-vien/*)
   ===================================================================== */
const TV_API = "../api/thanh-vien/";

/** Gọi API: GET khi không có body, POST form khi có body. Lỗi -> ném Error(thông báo tiếng Việt). */
async function tvApi(path, params, post) {
    const url = TV_API + path;
    let res;
    try {
        if (post) {
            res = await fetch(url, {
                method: "POST",
                headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
                body: new URLSearchParams(params || {}),
                credentials: "same-origin"
            });
        } else {
            const q = params ? "?" + new URLSearchParams(params) : "";
            res = await fetch(url + q, { credentials: "same-origin" });
        }
    } catch (e) {
        throw new Error("Không kết nối được, kiểm tra mạng rồi thử lại");
    }
    let data = {};
    try { data = await res.json(); } catch (e) { /* trang lỗi không phải JSON */ }
    if (!res.ok || data.ok === false) {
        const err = new Error(data.error || "Có lỗi xảy ra, vui lòng thử lại");
        err.status = res.status;
        throw err;
    }
    return data;
}

function tvEsc(value) {
    return String(value ?? "").replace(/[&<>"']/g, c =>
        ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

function tvMoney(value) {
    return Number(value || 0).toLocaleString("vi-VN") + "đ";
}

function tvDate(value, withTime) {
    if (!value) return "";
    const d = new Date(value);
    const date = d.toLocaleDateString("vi-VN", { day: "2-digit", month: "2-digit", year: "numeric" });
    return withTime ? date + " " + d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" }) : date;
}

/** Hiện thông báo trong 1 khung (kind: ok | bad | info | warn); text rỗng = ẩn. */
function tvMsg(box, kind, text) {
    if (typeof box === "string") box = document.getElementById(box);
    if (!box) return;
    if (!text) { box.hidden = true; box.innerHTML = ""; return; }
    box.className = "tv-msg " + kind;
    box.innerHTML = text;
    box.hidden = false;
}

/** Khóa nút khi đang gửi để khách không bấm 2 lần. */
async function tvBusy(button, work) {
    const old = button.innerHTML;
    button.disabled = true;
    button.innerHTML = '<span class="spinner-border spinner-border-sm me-2"></span>Đang xử lý';
    try {
        return await work();
    } finally {
        button.disabled = false;
        button.innerHTML = old;
    }
}

function tvParam(name) {
    return new URLSearchParams(location.search).get(name);
}

/** Ô hạng có màu theo membership_tiers.color_hex. */
function tvTierBadge(name, color) {
    if (!name) return "";
    return `<span class="tv-tier" style="background:${tvEsc(color || "#78716C")}"><i class="bi bi-gem"></i>${tvEsc(name)}</span>`;
}
