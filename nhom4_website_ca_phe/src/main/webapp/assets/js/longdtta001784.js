/* =====================================================================
   TRANG CẤU HÌNH BÁN HÀNG (longdtta001784) - chỉ chủ cửa hàng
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

// Phương thức luôn bật (dùng để thu / hoàn tiền)
const LOCKED_METHODS = ["CASH", "BANK_TRANSFER_MANUAL"];
const METHOD_ICON = { CASH: "💵", SEPAY: "🏦", BANK_TRANSFER_MANUAL: "🔁" };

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
    document.getElementById("overpaidBox").style.display = "";
    document.getElementById("systemBox").style.display = config.system ? "" : "none";
    renderSettings();
    renderSystem();
    renderMethods();
    renderExceptions();
    renderOverpaid();
}

/* =====================================================================
   [164] XEM + [159] LƯU THÔNG TIN HÓA ĐƠN
   ===================================================================== */
function renderSettings() {
    document.getElementById("settingFields").innerHTML = config.settings.map(s => `
        <div class="field">
          <label for="set_${s.key}">${esc(s.label)}${s.key === "store_name" ? " *" : ""}</label>
          <input type="${s.key === "vat_rate" ? "number" : "text"}" id="set_${s.key}" data-key="${s.key}"
                 value="${esc(s.value)}" maxlength="200" ${s.key === "vat_rate" ? 'min="0" max="100" step="0.1"' : ""} />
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

// Xem trước đầu hóa đơn theo nội dung đang gõ
function renderPreview() {
    document.getElementById("pvStore").textContent = settingValue("store_name").toUpperCase();
    document.getElementById("pvAddress").textContent = settingValue("address");
    document.getElementById("pvPhone").textContent = settingValue("phone") ? "ĐT: " + settingValue("phone") : "";
    document.getElementById("pvTax").textContent = settingValue("tax_code") ? "MST: " + settingValue("tax_code") : "";
    document.getElementById("pvFooter").textContent = settingValue("footer_note") || "Cảm ơn quý khách!";

    const rate = Number(settingValue("vat_rate") || 0);
    const total = 108000;
    const beforeTax = Math.round(total / (1 + rate / 100));
    document.getElementById("pvVat").innerHTML = rate > 0
        ? `<div class="kv"><span>Tiền hàng chưa thuế</span><span>${money(beforeTax)}</span></div>
           <div class="kv"><span>Thuế GTGT ${rate}%</span><span>${money(total - beforeTax)}</span></div>`
        : "";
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
   THAM SỐ VẬN HÀNH (system_settings): 6 khóa sửa được trong [min, max], 3 khóa PIN chỉ xem.
   Chỉ gửi khóa đã đổi; server kiểm tra lại khoảng giá trị và ghi nhật ký UPDATE_SETTING.
   ===================================================================== */
const SYSTEM_GROUPS = [
    { title: "Đổi / trả hàng", keys: ["return.counter_minutes", "return.max_days"] },
    { title: "Màn khóa và phiên đăng nhập", keys: ["pos.lock_idle_minutes", "session.owner_timeout_minutes", "session.counter_timeout_hours"] },
    { title: "Mã PIN nhân viên", keys: ["pin.max_failed", "pin.length", "pin.charset", "pin.lock_seconds"] }
];

function renderSystem() {
    if (!config.system) return;
    const byKey = {};
    config.system.forEach(s => { byKey[s.key] = s; });
    document.getElementById("systemFields").innerHTML = SYSTEM_GROUPS.map(g => `
        <div class="sys-group">
          <div class="sys-title">${esc(g.title)}</div>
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
            ? String(s.value).split(",").map(x => x.trim() + "s").join(" → ")
            : s.value;
        return `
        <div class="field sys-field">
          <label>${esc(s.label)} <span class="muted">(chỉ xem)</span></label>
          <div class="sys-readonly">${esc(value)}</div>
        </div>`;
    }
    return `
        <div class="field sys-field">
          <label for="sys_${s.key}">${esc(s.label)}</label>
          <input type="number" id="sys_${s.key}" data-sys="${s.key}" data-old="${esc(s.value)}"
                 min="${s.min}" max="${s.max}" step="1" inputmode="numeric" value="${esc(s.value)}" />
          <div class="sub">Từ ${s.min} đến ${s.max}${s.updatedByName ? " · sửa bởi " + esc(s.updatedByName) : ""}</div>
        </div>`;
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
        const locked = LOCKED_METHODS.includes(m.code);
        const sub = m.code === "BANK_TRANSFER_MANUAL" ? "Chỉ dùng để hoàn tiền"
            : m.online ? "Chuyển khoản tự xác nhận" : "Tại quầy";
        return `
        <div class="method-row">
          <div>
            <b>${METHOD_ICON[m.code] || "💳"} ${esc(m.name)}</b>
            <div class="sub">${sub} · ${esc(m.code)}</div>
          </div>
          <label class="switch" title="${locked ? "Luôn bật (dùng để thu / hoàn tiền)" : "Bật / tắt"}">
            <input type="checkbox" data-method-id="${m.id}" ${m.active ? "checked" : ""} ${locked ? "disabled" : ""} />
            <span>${m.active ? "Đang bật" : "Đang tắt"}</span>
          </label>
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
    document.getElementById("exceptionRows").innerHTML = list.length === 0
        ? '<tr><td colspan="5" class="muted">Không có giao dịch cần xử lý.</td></tr>'
        : list.map(exceptionRow).join("");
}

function exceptionRow(e) {
    const openLink = `<a class="btn btn-sm" href="longdtta00178.html?open=${e.salesInvoiceId}">Mở đơn</a>`;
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

/* =====================================================================
   [177.4] ĐƠN THU DƯ · [177.5] HOÀN PHẦN DƯ
   ===================================================================== */
function renderOverpaid() {
    const list = config.overpaid || [];
    document.getElementById("overpaidCount").textContent = list.length;
    document.getElementById("overpaidRows").innerHTML = list.length === 0
        ? '<tr><td colspan="5" class="muted">Không có đơn thu dư.</td></tr>'
        : list.map(o => `
        <tr>
          <td><b>${esc(o.invoiceNo)}</b></td>
          <td class="num">${money(o.totalAmount)}</td>
          <td class="num">${money(o.paidAmount)}</td>
          <td class="num"><b>${money(o.overAmount)}</b></td>
          <td>
            <button class="btn btn-sm" data-refund="${o.salesInvoiceId}" data-method="CASH">Hoàn tiền mặt</button>
            <button class="btn btn-sm btn-primary" data-refund="${o.salesInvoiceId}" data-method="BANK_TRANSFER_MANUAL">Đã chuyển khoản hoàn</button>
          </td>
        </tr>`).join("");
}

async function refundOverpaid(button) {
    const item = config.overpaid.find(o => o.salesInvoiceId === Number(button.dataset.refund));
    const cash = button.dataset.method === "CASH";
    const question = cash
        ? "Đưa lại khách " + money(item.overAmount) + " tiền mặt cho đơn " + item.invoiceNo + "?"
        : "Đã tự chuyển khoản lại " + money(item.overAmount) + " cho khách (đơn " + item.invoiceNo + ")?";
    if (!confirm(question)) return;
    button.disabled = true;
    try {
        config = await postConfig({
            action: "refundOverpaid",
            invoiceId: item.salesInvoiceId,
            methodCode: button.dataset.method
        });
        renderOverpaid();
        renderExceptions();
        alert(config.message);
    } catch (error) {
        alert(error.message);
        button.disabled = false;
    }
}

/* ---------- Sự kiện ---------- */
function bindEvents() {
    document.getElementById("settingFields").addEventListener("input", renderPreview);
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
        document.getElementById("overpaidRows").addEventListener("click", e => {
        const button = e.target.closest("button[data-refund]");
        if (button) refundOverpaid(button);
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