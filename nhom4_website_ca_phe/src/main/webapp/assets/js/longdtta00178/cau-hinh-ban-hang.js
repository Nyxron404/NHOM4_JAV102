/* =====================================================================
   TRANG CẤU HÌNH BÁN HÀNG (longdtta00178) - chỉ chủ cửa hàng
   159 lưu / 164 xem thông tin hóa đơn · 163 bật tắt phương thức · 162 thanh toán ngoại lệ
   API: ../../api/cau-hinh-ban-hang (SalesConfigController)
   ===================================================================== */

const API_CONFIG = "../../api/cau-hinh-ban-hang";
let config = null;       // {settings:[{key,label,value,updatedByName,updatedAt}], methods:[...], exceptions:[...]}

const EXCEPTION_TEXT = {
    PAID_NOT_CONFIRMED: "Đã nhận tiền, đơn chưa xác nhận (chuyển thiếu hoặc hết tồn lúc tự xác nhận)",
    EXPIRED_QR: "QR quá 15 phút vẫn chờ",
    OPEN_QR: "QR đang mở, chờ khách thanh toán",
    PAID_BUT_CLOSED: "Tiền đã về tài khoản, nhưng giao dịch đã bị hủy (khách quét QR cũ)"
};

// Phương thức không cho tắt: tiền mặt (thu / hoàn tại quầy), chuyển khoản thủ công (chủ hoàn tiền),
// cấn trừ đổi hàng (hệ thống tự ghi khi xác nhận đơn đổi, không chọn khi bán)
const LOCKED_METHODS = { CASH: "Luôn bật", BANK_TRANSFER_MANUAL: "Luôn bật", EXCHANGE_CREDIT: "Hệ thống" };
const METHOD_ICON = { CASH: "cash-stack", SEPAY: "qr-code", BANK_TRANSFER_MANUAL: "bank", EXCHANGE_CREDIT: "arrow-left-right" };
const METHOD_SUB = {
    CASH: "Thu và hoàn tiền tại quầy",
    SEPAY: "Khách quét QR, tự xác nhận khi tiền về",
    BANK_TRANSFER_MANUAL: "Chủ chuyển khoản hoàn tiền cho khách",
    EXCHANGE_CREDIT: "Tự ghi khi xác nhận đơn đổi hàng"
};

/* ---------- Tiện ích ---------- */
function money(value) {
    return Number(value).toLocaleString("vi-VN") + "đ";
}

function esc(text) {
    if (text === null || text === undefined) return "";
    return String(text)
        .replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
        .replace(/"/g, "&quot;").replace(/'/g, "&#39;");
}

function dateTimeText(iso) {
    const d = new Date(iso);
    return d.toLocaleDateString("vi-VN") + " " +
        d.toLocaleTimeString("vi-VN", { hour: "2-digit", minute: "2-digit" });
}

function showMessage(id, text, ok) {
    const box = document.getElementById(id);
    box.textContent = text || "";
    box.style.display = text ? "block" : "none";
    box.classList.toggle("msg-ok", !!ok);
}

/* ---------- Gọi API ---------- */
async function loadConfig() {
    const response = await fetch(API_CONFIG);
    const data = await response.json();
    if (!response.ok) throw new Error(data.error || ("Lỗi " + response.status));
    return data;
}

async function postConfig(data) {
    const response = await fetch(API_CONFIG, {
        method: "POST",
        headers: { "Content-Type": "application/x-www-form-urlencoded;charset=UTF-8" },
        body: new URLSearchParams(data)
    });
    const json = await response.json();
    if (!response.ok) throw new Error(json.error || ("Lỗi " + response.status));
    return json;
}

async function reload() {
    try {
        config = await loadConfig();
    } catch (error) {
        showMessage("pageMsg", error.message);
        return;
    }
    showMessage("pageMsg", "");
    document.getElementById("configBox").style.display = "";
    document.getElementById("exceptionBox").style.display = "";
    document.getElementById("systemBox").style.display = config.system ? "" : "none";
    renderSettings();
    renderSystem();
    renderMethods();
    renderExceptions();
}

/* =====================================================================
   [164] XEM + [159] LƯU THÔNG TIN HÓA ĐƠN
   ===================================================================== */
function renderSettings() {
    document.getElementById("settingFields").innerHTML = config.settings.map(s => `
        <div class="field">
          <label for="set_${s.key}">${esc(s.label)}${s.key === "store_name" ? " *" : ""}</label>
          ${s.key === "footer_note"          // dòng cuối hóa đơn: ô nhiều dòng, viết dài không bị cắt chữ
            ? `<textarea id="set_${s.key}" data-key="${s.key}" rows="3" maxlength="200" class="cfg-textarea">${esc(s.value)}</textarea>`
            : `<input type="text" id="set_${s.key}" data-key="${s.key}" value="${esc(s.value)}" maxlength="200" />`}
        </div>`).join("");

    // Lần sửa gần nhất
    const last = config.settings.filter(s => s.updatedAt)
        .sort((a, b) => new Date(b.updatedAt) - new Date(a.updatedAt))[0];
    document.getElementById("settingUpdated").textContent = last
        ? "Sửa lần cuối: " + dateTimeText(last.updatedAt) + (last.updatedByName ? " · " + last.updatedByName : "")
        : "";
    renderPreview();
}

function settingValue(key) {
    const input = document.getElementById("set_" + key);
    return input ? input.value.trim() : "";
}

// Xem trước hóa đơn theo nội dung đang gõ; giống showBill() ở pos.js: dòng cuối trống thì không in gì
const PREVIEW_OF = { store_name: "pvStore", address: "pvAddress", phone: "pvPhone", footer_note: "pvFooter" };

function renderPreview(changedKey) {
    document.getElementById("pvStore").textContent = settingValue("store_name").toUpperCase();
    document.getElementById("pvAddress").textContent = settingValue("address");
    document.getElementById("pvPhone").textContent = settingValue("phone") ? "ĐT: " + settingValue("phone") : "";
    document.getElementById("pvFooter").textContent = settingValue("footer_note");
    flashPreview(PREVIEW_OF[changedKey]);
}

// Viền vàng ~1 giây ở phần hóa đơn vừa đổi
function flashPreview(id) {
    const el = id && document.getElementById(id);
    if (!el) return;
    el.classList.remove("pv-flash");
    void el.offsetWidth;
    el.classList.add("pv-flash");
}

async function saveSettings() {
    const data = { action: "saveSettings" };
    config.settings.forEach(s => { data[s.key] = settingValue(s.key); });
    if (!data.store_name) {
        showMessage("settingMsg", "Nhập tên cửa hàng");
        return;
    }
    const button = document.getElementById("btnSaveSettings");
    button.disabled = true;
    try {
        config = await postConfig(data);
        renderSettings();
        showMessage("settingMsg", config.message, true);
    } catch (error) {
        showMessage("settingMsg", error.message);
    } finally {
        button.disabled = false;
    }
}

/* =====================================================================
   THAM SỐ VẬN HÀNH (system_settings): các khóa sửa được trong [min, max].
   Chỉ gửi khóa đã đổi; server kiểm tra lại khoảng giá trị và ghi nhật ký UPDATE_SETTING.
   ===================================================================== */
const SYSTEM_GROUPS = [
    { title: "Màn bán hàng và phiên đăng nhập", icon: "display",
      keys: ["pos.lock_idle_minutes", "pos.draft_expire_minutes", "session.owner_timeout_minutes", "session.counter_timeout_hours"] },
    { title: "Đổi / trả hàng", icon: "arrow-left-right", keys: ["return.counter_minutes", "return.max_days", "return.pickup_days"] },
    // 12/12: độ tươi tính từ ngày rang, xay sẵn tính từ ngày xay. POS dùng để xếp lô và cảnh báo
    { title: "Độ tươi nguyên hạt", icon: "circle-half", fresh: "whole",
      keys: ["fresh.whole.rest_days", "fresh.whole.peak_days", "fresh.whole.fade_days", "fresh.whole.stop_days"] },
    { title: "Độ tươi xay sẵn", icon: "funnel", fresh: "ground",
      keys: ["fresh.ground.rest_days", "fresh.ground.peak_days", "fresh.ground.fade_days", "fresh.ground.stop_days"] },
    // 12/12 giá xả: lô sang "Giảm hương" thì POS tự trừ % này, làm tròn xuống 1.000 đ
    { title: "Giá xả lô giảm hương", icon: "tag", keys: ["fresh.fading_discount_pct"] },
    // 12/12 khách quen sắp hết cà phê (trang Khách hàng)
    { title: "Khách quen sắp hết cà phê", icon: "bell", keys: ["reorder.grams_per_day", "reorder.notice_days"] }
    // 12/12 đơn giữ hàng: TẠM TẮT, lưu code để phát triển sau
    // ,{ title: "Giữ hàng cho khách", icon: "bookmark", keys: ["reserve.hold_hours", "reserve.max_open"] }
    // 10/12: bỏ nhóm "Mã PIN nhân viên" (mỗi nhân viên 1 tài khoản, không còn PIN)
];

// Đơn vị hiện mờ trong ô nhập (theo đuôi khóa), nhãn bỏ phần đơn vị trong ngoặc
function unitOf(key) {
    return /_grams_per_day$/.test(key) ? "g/ngày"
        : /_minutes$/.test(key) ? "phút" : /_days$/.test(key) ? "ngày" : /_hours$/.test(key) ? "giờ" : /_pct$/.test(key) ? "%"
        : key === "reserve.max_open" ? "đơn" : key === "pin.max_failed" ? "lần" : "";
}
function cleanLabel(label) {
    return String(label).replace(/\s*\((phút|ngày|giờ)\)\s*$/, "");
}

function renderSystem() {
    if (!config.system) return;
    const byKey = {};
    config.system.forEach(s => { byKey[s.key] = s; });
    document.getElementById("systemFields").innerHTML = SYSTEM_GROUPS.map(g => `
        <div class="sys-group">
          <div class="sys-title"><i class="bi bi-${g.icon}"></i> ${esc(g.title)}</div>
          ${g.keys.filter(k => byKey[k]).map(k => systemField(byKey[k])).join("")}
        </div>`).join("");

    const last = config.system.filter(s => s.updatedAt)
        .sort((a, b) => new Date(b.updatedAt) - new Date(a.updatedAt))[0];
    document.getElementById("systemUpdated").textContent = last
        ? "Sửa lần cuối: " + dateTimeText(last.updatedAt) + (last.updatedByName ? " · " + last.updatedByName : "")
        : "";
    checkSystem();
}

function systemField(s) {
    if (!s.editable) {
        const value = s.key === "pin.lock_seconds"
            ? String(s.value).split(",").map(x => secondsText(Number(x.trim()))).join(" → ")
            : s.key === "pin.charset" ? "Chữ hoa, chữ thường, số và ký tự đặc biệt"
            : s.key === "pin.length" ? s.value + " ký tự"
            : s.value;
        return `
        <div class="field sys-field">
          <label>${esc(cleanLabel(s.label))} <span class="sys-ro-badge">Chỉ xem</span></label>
          <div class="sys-readonly">${esc(value)}</div>
        </div>`;
    }
    const unit = unitOf(s.key);
    return `
        <div class="field sys-field">
          <label for="sys_${s.key}">${esc(cleanLabel(s.label))}</label>
          <div class="unit-input">
            <input type="number" id="sys_${s.key}" data-sys="${s.key}" data-old="${esc(s.value)}"
                   min="${s.min}" max="${s.max}" step="1" inputmode="numeric" value="${esc(s.value)}" />
            ${unit ? `<span class="unit">${unit}</span>` : ""}
          </div>
          <div class="sub">Từ ${s.min} đến ${s.max} ${unit}${s.updatedByName ? " · sửa bởi " + esc(s.updatedByName) : ""}</div>
        </div>`;
}

function secondsText(sec) {
    return sec >= 60 && sec % 60 === 0 ? sec / 60 + " phút" : sec + " giây";
}

/** Đánh dấu ô đã đổi / sai khoảng; trả về {changed:{key:value}, errors:[]} */
function checkSystem() {
    const changed = {};
    const errors = [];
    document.querySelectorAll("[data-sys]").forEach(input => {
        const meta = config.system.find(s => s.key === input.dataset.sys);
        const raw = input.value.trim();
        const v = Number(raw);
        const bad = raw === "" || !Number.isInteger(v) || v < meta.min || v > meta.max;
        const dirty = raw !== String(input.dataset.old).trim();
        input.classList.toggle("sys-bad", bad);
        input.classList.toggle("sys-dirty", dirty && !bad);
        if (bad) errors.push(meta.label + ": nhập số nguyên từ " + meta.min + " đến " + meta.max);
        else if (dirty) changed[meta.key] = String(v);
    });
    // Mốc độ tươi phải tăng dần trong từng nhóm: nghỉ <= ngon nhất < giảm hương < ngừng bán
    SYSTEM_GROUPS.filter(g => g.fresh).forEach(g => {
        const v = g.keys.map(k => { const el = document.getElementById("sys_" + k); return el ? Number(el.value) : NaN; });
        if (v.some(x => !Number.isInteger(x))) return;
        const ok = v[0] <= v[1] && v[1] < v[2] && v[2] < v[3];
        g.keys.forEach(k => { const el = document.getElementById("sys_" + k); if (el && !ok) el.classList.add("sys-bad"); });
        if (!ok) errors.push(g.title + ": các mốc phải tăng dần, nghỉ ≤ ngon nhất < giảm hương < ngừng bán");
    });
    document.getElementById("btnSaveSystem").disabled = errors.length > 0 || Object.keys(changed).length === 0;
    return { changed: changed, errors: errors };
}

async function saveSystem() {
    const { changed, errors } = checkSystem();
    if (errors.length) { showMessage("systemMsg", errors[0]); return; }
    if (!Object.keys(changed).length) return;
    const button = document.getElementById("btnSaveSystem");
    button.disabled = true;
    try {
        config = await postConfig(Object.assign({ action: "saveSystem" }, changed));
        renderSystem();
        showMessage("systemMsg", config.message, true);
    } catch (error) {
        showMessage("systemMsg", error.message);
        checkSystem();
    }
}

/* =====================================================================
   [163] BẬT / TẮT PHƯƠNG THỨC THANH TOÁN
   ===================================================================== */
function renderMethods() {
    document.getElementById("methodList").innerHTML = config.methods.map(m => {
        const locked = LOCKED_METHODS[m.code];
        const sub = METHOD_SUB[m.code] || (m.online ? "Chuyển khoản tự xác nhận" : "Tại quầy");
        return `
        <div class="method-row">
          <div class="method-main">
            <span class="method-icon"><i class="bi bi-${METHOD_ICON[m.code] || "credit-card"}"></i></span>
            <div><b>${esc(m.name)}</b><div class="sub">${sub}</div></div>
          </div>
          ${locked
            ? `<span class="method-lock ${m.code === "EXCHANGE_CREDIT" ? "sys" : ""}"><i class="bi bi-lock"></i> ${locked}</span>`
            : `<label class="switch" title="Bật / tắt">
                 <input type="checkbox" data-method-id="${m.id}" ${m.active ? "checked" : ""} />
                 <span>${m.active ? "Đang bật" : "Đang tắt"}</span>
               </label>`}
        </div>`;
    }).join("");
}

async function toggleMethod(input) {
    const method = config.methods.find(m => m.id === Number(input.dataset.methodId));
    const active = input.checked;
    if (!active && !confirm("Tắt " + method.name + "? Màn bán hàng sẽ không tạo được giao dịch " + method.name + " mới.")) {
        input.checked = true;
        return;
    }
    input.disabled = true;
    try {
        config = await postConfig({ action: "toggleMethod", id: method.id, active: active });
        renderMethods();
    } catch (error) {
        alert(error.message);
        input.checked = !active;
        input.disabled = false;
    }
}

/* =====================================================================
   [162] THANH TOÁN NGOẠI LỆ
   ===================================================================== */
function renderExceptions() {
    const list = config.exceptions;
    document.getElementById("exceptionCount").textContent = list.length;
    // Không có gì cần xử lý: thay bảng bằng khung thông báo nhỏ
    document.getElementById("exceptionEmpty").hidden = list.length > 0;
    document.getElementById("exceptionTable").style.display = list.length ? "" : "none";
    document.getElementById("exceptionRows").innerHTML = list.map(exceptionRow).join("");
}

function exceptionRow(e) {
    const openLink = `<a class="btn btn-sm" href="pos.html?open=${e.salesInvoiceId}">Mở đơn</a>`;
    let action;
    if (e.kind === "PAID_NOT_CONFIRMED") {
        action = openLink + '<div class="sub">Thu thêm hoặc giảm số lượng rồi xác nhận</div>';
        } else if (e.kind === "OPEN_QR") {
        action = openLink + ` <button class="btn btn-sm" data-close="${e.paymentId}">Đóng QR</button>`;
    } else if (e.kind === "EXPIRED_QR") {
        action = `<button class="btn btn-sm" data-close="${e.paymentId}">Đóng giao dịch</button>`;
    } else if (e.invoiceStatus === "DRAFT") {
        action = `<button class="btn btn-sm btn-primary" data-accept="${e.paymentId}">Ghi nhận đã thu</button>`;
    } else {
        action = '<span class="sub">Đơn đã ' + (e.invoiceStatus === "COMPLETED" ? "xác nhận" : "hủy")
            + ": hoàn " + money(e.amount) + " cho khách ngoài hệ thống</span>";
    }
    const bank = e.bankPaidAt ? `<div class="sub">Tiền về ${dateTimeText(e.bankPaidAt)}</div>` : "";
    return `
        <tr>
          <td><b>${esc(e.invoiceNo)}</b><div class="sub">${e.invoiceStatus === "DRAFT" ? "Chờ thanh toán"
              : e.invoiceStatus === "COMPLETED" ? "Đã xác nhận" : "Đã hủy"}</div></td>
                    <td>${esc(e.methodName)}<div class="sub">${esc(e.txnRef || "#" + e.paymentId)} · ${dateTimeText(e.createdAt)}</div>${bank}</td>
          <td class="num">${money(e.amount)}</td>
          <td>${EXCEPTION_TEXT[e.kind]}</td>
          <td>${action}</td>
        </tr>`;
}

async function handleException(button) {
    const close = button.dataset.close;
    const accept = button.dataset.accept;
    const question = close
        ? "Đóng giao dịch này? QR cũ sẽ không còn dùng được."
        : "Ghi nhận khoản chuyển khoản này là đã thu? Sau đó mở đơn ở màn bán hàng để xác nhận.";
    if (!confirm(question)) return;
    button.disabled = true;
    try {
        config = await postConfig(close
            ? { action: "closePayment", paymentId: close }
            : { action: "acceptPayment", paymentId: accept });
        renderExceptions();
    } catch (error) {
        alert(error.message);
        button.disabled = false;
    }
}

// [177.4] [177.5] Đơn thu dư cần hoàn: đã chuyển sang trang Đổi / trả, tab Chờ hoàn tiền (08/12)

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.getElementById("settingFields").addEventListener("input", e => renderPreview(e.target.dataset.key));
    document.getElementById("btnSaveSettings").addEventListener("click", saveSettings);
    document.getElementById("btnResetSettings").addEventListener("click", () => {
        renderSettings();
        showMessage("settingMsg", "");
    });
    document.getElementById("methodList").addEventListener("change", e => {
        if (e.target.dataset.methodId) toggleMethod(e.target);
    });
    document.getElementById("exceptionRows").addEventListener("click", e => {
        const button = e.target.closest("button[data-close], button[data-accept]");
        if (button) handleException(button);
    });
    document.getElementById("btnReload").addEventListener("click", reload);
    document.getElementById("systemFields").addEventListener("input", () => {
        showMessage("systemMsg", "");
        checkSystem();
    });
    document.getElementById("btnSaveSystem").addEventListener("click", saveSystem);
    document.getElementById("btnResetSystem").addEventListener("click", () => {
        renderSystem();
        showMessage("systemMsg", "");
    });
}

document.addEventListener("DOMContentLoaded", () => {
    bindEvents();
    reload();
});