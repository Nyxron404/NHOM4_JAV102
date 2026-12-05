/* Khối "Thu hôm nay" ở trang Tổng quan (Đỗ Trần Tuấn Anh Long).
   Chỉ tải số liệu khi tài khoản có quyền SALES_POS; shared.js tự ẩn/hiện khối theo data-perm. */
(function () {
    const API = "api/ban-hang/don?action=overview";
    const box = document.getElementById("todayIncome");
    if (!box) return;
    let timer = null;

    function money(v) {
        return Number(v || 0).toLocaleString("vi-VN") + " đ";
    }

    function set(id, text) {
        const el = document.getElementById(id);
        if (el) el.textContent = text;
    }

    async function load() {
        try {
            const response = await fetch(API, { cache: "no-store" });
            if (!response.ok) return;
            const data = await response.json();
            set("tiTotal", money(data.incomeToday));
            set("tiCash", money(data.cashToday));
            set("tiOnline", money(data.onlineToday));
            set("tiOrders", Number(data.confirmedToday || 0).toLocaleString("vi-VN"));
        } catch (e) {
            // mất mạng thì giữ số cũ
        }
    }

    function start(me) {
        const perms = (me && me.permissions) || [];
        if (!perms.includes("SALES_POS") || timer) return;
        load();
        timer = setInterval(load, 60000);
        document.addEventListener("visibilitychange", function () {
            if (!document.hidden) load();
        });
    }

    if (window.currentUser) start(window.currentUser);
    document.addEventListener("cms:user", function (e) { start(e.detail); });
})();
