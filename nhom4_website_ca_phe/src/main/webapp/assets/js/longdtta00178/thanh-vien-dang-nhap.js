/* =====================================================================
   Trang đăng nhập / tạo tài khoản / quên mật khẩu của khách (thanh-vien/dang-nhap.html)
   ?t=<token QR hóa đơn>  -> đăng nhập / đăng ký xong tự nhận đơn
   ?tab=register|forgot   -> mở sẵn tab
   ===================================================================== */
const claimToken = tvParam("t");
const AUTH = "auth";

/* ---------- Chuyển tab ---------- */
function showTab(name) {
    document.querySelectorAll("#tabs .nav-link").forEach(a => a.classList.toggle("active", a.dataset.tab === name));
    ["login", "register", "forgot"].forEach(t => document.getElementById("tab-" + t).hidden = t !== name);
}
document.getElementById("tabs").addEventListener("click", e => {
    const a = e.target.closest("[data-tab]");
    if (!a) return;
    e.preventDefault();
    showTab(a.dataset.tab);
});

/* ---------- Sau khi vào được tài khoản ---------- */
function goMember(data) {
    let url = "index.html";
    if (data && data.claim) {
        url += "?claim=" + encodeURIComponent(data.claim.status) + "&msg=" + encodeURIComponent(data.claim.message);
    }
    location.href = url;
}

/* ---------- Khối OTP dùng cho đăng ký + quên mật khẩu ----------
   Bước 1: nhập SĐT, bấm Gửi mã. Bước 2: nhập mã 6 số, bấm Xác nhận. Xong thì hiện form tiếp theo. */
function otpBlock(holder, purpose, onVerified) {
    holder.innerHTML = `
      <div class="mb-3">
        <label class="form-label">Số điện thoại</label>
        <div class="input-group">
          <input class="form-control" data-phone type="tel" inputmode="numeric" autocomplete="tel" maxlength="12">
          <button class="btn btn-tv-accent" type="button" data-send><i class="bi bi-send me-1"></i>Gửi mã</button>
        </div>
      </div>
      <div class="mb-3" data-code-box hidden>
        <label class="form-label">Mã xác thực</label>
        <div class="input-group">
          <input class="form-control tv-dev" data-code inputmode="numeric" autocomplete="one-time-code" maxlength="6">
          <button class="btn btn-tv" type="button" data-verify><i class="bi bi-check2 me-1"></i>Xác nhận</button>
        </div>
        <div class="form-text" data-resend></div>
      </div>
      <div data-msg hidden></div>`;
    const phone = holder.querySelector("[data-phone]");
    const send = holder.querySelector("[data-send]");
    const codeBox = holder.querySelector("[data-code-box]");
    const code = holder.querySelector("[data-code]");
    const verify = holder.querySelector("[data-verify]");
    const resend = holder.querySelector("[data-resend]");
    const msg = holder.querySelector("[data-msg]");
    let timer = null;

    function countdown(seconds) {
        clearInterval(timer);
        let left = seconds;
        send.disabled = true;
        const tick = () => {
            if (left <= 0) {
                clearInterval(timer);
                send.disabled = false;
                send.innerHTML = '<i class="bi bi-arrow-repeat me-1"></i>Gửi lại';
                resend.textContent = "";
                return;
            }
            resend.textContent = "Gửi lại mã sau " + left + " giây";
            left--;
        };
        tick();
        timer = setInterval(tick, 1000);
    }

    send.addEventListener("click", () => tvBusy(send, async () => {
        tvMsg(msg, "", "");
        try {
            const r = await tvApi(AUTH, { action: "sendOtp", purpose, phone: phone.value }, true);
            codeBox.hidden = false;
            code.value = "";
            code.focus();
            let text = tvEsc(r.message);
            if (r.devCode) text += `<div class="mt-2">Chế độ thử nghiệm, mã là <span class="tv-dev fw-bold">${tvEsc(r.devCode)}</span></div>`;
            tvMsg(msg, "info", text);
            setTimeout(() => countdown(r.resendSeconds || 60), 0);
        } catch (e) {
            tvMsg(msg, "bad", tvEsc(e.message));
        }
    }));
    phone.addEventListener("keydown", e => { if (e.key === "Enter") { e.preventDefault(); send.click(); } });

    verify.addEventListener("click", () => tvBusy(verify, async () => {
        try {
            await tvApi(AUTH, { action: "verifyOtp", purpose, phone: phone.value, code: code.value.trim() }, true);
            clearInterval(timer);
            phone.readOnly = true;
            send.disabled = true;
            codeBox.hidden = true;
            tvMsg(msg, "ok", '<i class="bi bi-check-circle me-1"></i>Đã xác thực số ' + tvEsc(phone.value));
            onVerified();
        } catch (e) {
            tvMsg(msg, "bad", tvEsc(e.message));
        }
    }));
    code.addEventListener("input", () => {
        code.value = code.value.replace(/\D/g, "").slice(0, 6);
        if (code.value.length === 6) verify.click();
    });
}

/* ---------- Đăng nhập ---------- */
document.getElementById("formLogin").addEventListener("submit", e => {
    e.preventDefault();
    const button = e.submitter || e.target.querySelector("button[type=submit]");
    tvBusy(button, async () => {
        const params = {
            action: "login",
            phone: document.getElementById("loginPhone").value,
            password: document.getElementById("loginPassword").value
        };
        if (claimToken) params.claimToken = claimToken;
        try {
            goMember(await tvApi(AUTH, params, true));
        } catch (err) {
            tvMsg("loginMsg", "bad", tvEsc(err.message));
        }
    });
});

/* ---------- Đăng ký ---------- */
otpBlock(document.querySelector('[data-otp="register"]'), "REGISTER", () => {
    document.getElementById("formRegister").hidden = false;
    document.getElementById("regName").focus();
});
document.getElementById("formRegister").addEventListener("submit", e => {
    e.preventDefault();
    const button = e.submitter || e.target.querySelector("button[type=submit]");
    if (!document.getElementById("regTerms").checked) {
        tvMsg("regMsg", "bad", "Bạn cần đồng ý điều khoản xử lý dữ liệu cá nhân để tạo tài khoản");
        return;
    }
    tvBusy(button, async () => {
        const params = {
            action: "register",
            displayName: document.getElementById("regName").value,
            password: document.getElementById("regPassword").value,
            confirmPassword: document.getElementById("regConfirm").value,
            agreeTerms: "true",
            promotion: String(document.getElementById("regPromotion").checked),
            zalo: String(document.getElementById("regZalo").checked)
        };
        if (claimToken) params.claimToken = claimToken;
        try {
            goMember(await tvApi(AUTH, params, true));
        } catch (err) {
            tvMsg("regMsg", "bad", tvEsc(err.message));
        }
    });
});

/* ---------- Quên mật khẩu ---------- */
otpBlock(document.querySelector('[data-otp="forgot"]'), "RESET_PW", () => {
    document.getElementById("formReset").hidden = false;
    document.getElementById("resetPassword").focus();
});
document.getElementById("formReset").addEventListener("submit", e => {
    e.preventDefault();
    const button = e.submitter || e.target.querySelector("button[type=submit]");
    tvBusy(button, async () => {
        try {
            const r = await tvApi(AUTH, {
                action: "resetPassword",
                password: document.getElementById("resetPassword").value,
                confirmPassword: document.getElementById("resetConfirm").value
            }, true);
            showTab("login");
            tvMsg("loginMsg", "ok", tvEsc(r.message));
        } catch (err) {
            tvMsg("resetMsg", "bad", tvEsc(err.message));
        }
    });
});

/* ---------- Vào trang ---------- */
(async function init() {
    if (claimToken) {
        document.getElementById("claimNote").hidden = false;
    }
    const tab = tvParam("tab");
    if (tab === "register" || tab === "forgot") showTab(tab);
    try {
        await tvApi(AUTH);                        // đã đăng nhập rồi thì vào thẳng trang thành viên
        location.href = claimToken ? "nhan-don.html?t=" + encodeURIComponent(claimToken) : "index.html";
    } catch (e) { /* chưa đăng nhập: ở lại trang */ }
})();
