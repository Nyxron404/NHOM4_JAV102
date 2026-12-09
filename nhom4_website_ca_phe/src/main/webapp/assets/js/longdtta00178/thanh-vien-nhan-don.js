/* =====================================================================
   Trang nhận hóa đơn khi khách quét QR (thanh-vien/nhan-don.html?t=<token>)
   - Chưa ai nhận, còn hạn: xem đơn + nút Lưu vào tài khoản (chưa đăng nhập thì đi đăng nhập / tạo tài khoản).
   - Đã thuộc tài khoản mình: xem lại đơn.
   - Người khác đã nhận / hết hạn / QR sai: chỉ báo trạng thái.
   ===================================================================== */
const token = tvParam("t");
const box = document.getElementById("box");

function stateView(icon, color, title, text, extra) {
    box.innerHTML = `
      <div class="tv-state">
        <i class="bi ${icon}" style="color:${color}"></i>
        <h1>${title}</h1>
        <p class="tv-muted mb-3">${text}</p>
        ${extra || ""}
      </div>`;
}

function linesHtml(lines) {
    return lines.map(l => `
      <div class="tv-row">
        <div class="main">
          <div class="title">${tvEsc(l.variantName)}${l.weightG ? " " + l.weightG + "g" : ""}</div>
          <div class="sub">${l.quantity} x ${tvMoney(l.unitPrice)}</div>
        </div>
        <div class="tv-money">${tvMoney(l.quantity * l.unitPrice)}</div>
      </div>`).join("");
}

async function load() {
    if (!token || token === "invalid") {
        stateView("bi-qr-code", "var(--c-bad)", "Mã QR không hợp lệ", "Hãy quét lại mã QR trên hóa đơn.");
        return;
    }
    let data, me = null;
    try {
        [data, me] = await Promise.all([
            tvApi("hoa-don", { t: token }),
            tvApi("auth").catch(() => null)
        ]);
    } catch (e) {
        stateView("bi-wifi-off", "var(--c-bad)", "Không tải được hóa đơn", tvEsc(e.message));
        return;
    }
    const memberLink = '<a class="btn btn-tv w-100" href="index.html"><i class="bi bi-person-circle me-2"></i>Vào trang thành viên</a>';
    switch (data.state) {
        case "NOT_FOUND":
            stateView("bi-qr-code", "var(--c-bad)", "Mã QR không còn dùng được",
                "Mã sai, hoặc hóa đơn đã được in lại với mã mới.", me ? memberLink : "");
            return;
        case "EXPIRED":
            stateView("bi-hourglass-bottom", "var(--c-warn)", "Đã quá hạn nhận hóa đơn",
                "Hóa đơn " + tvEsc(data.invoiceNo) + " chỉ nhận được trong 7 ngày sau khi mua.", me ? memberLink : "");
            return;
        case "TAKEN":
            stateView("bi-person-lock", "var(--c-muted)", "Hóa đơn đã có chủ",
                "Hóa đơn " + tvEsc(data.invoiceNo) + " đã được lưu vào một tài khoản khác.", me ? memberLink : "");
            return;
    }

    const yours = data.state === "ALREADY_YOURS";
    let action;
    if (yours) {
        action = `<div class="tv-msg ok"><i class="bi bi-check-circle me-1"></i>Hóa đơn này đã có trong tài khoản của bạn</div>
                  <a class="btn btn-tv w-100 mt-3" href="index.html"><i class="bi bi-person-circle me-2"></i>Vào trang thành viên</a>`;
    } else if (me) {
        action = `<p class="mb-2">Đang đăng nhập: <b>${tvEsc(me.displayName)}</b> ${tvTierBadge(me.tierName, me.tierColor)}</p>
                  <button class="btn btn-tv w-100" id="btnClaim"><i class="bi bi-bookmark-plus me-2"></i>Lưu vào tài khoản</button>
                  <div id="claimMsg" hidden></div>`;
    } else {
        const q = "?t=" + encodeURIComponent(token);
        action = `<p class="mb-2">Lưu hóa đơn vào tài khoản để tích chi tiêu xét hạng và xem lại khi cần đổi trả.</p>
                  <a class="btn btn-tv w-100 mb-2" href="dang-nhap.html${q}"><i class="bi bi-box-arrow-in-right me-2"></i>Đăng nhập</a>
                  <a class="btn btn-tv-line w-100" href="dang-nhap.html${q}&tab=register"><i class="bi bi-person-plus me-2"></i>Tạo tài khoản</a>
                  <p class="tv-muted mt-2 mb-0">Nhận được đến ${tvDate(data.claimExpiresAt, true)}</p>`;
    }
    box.innerHTML = `
      <h1><i class="bi bi-receipt me-2" style="color:var(--c-brand)"></i>Hóa đơn ${tvEsc(data.invoiceNo)}</h1>
      <p class="tv-muted">${tvDate(data.confirmedAt, true)}</p>
      <div class="mb-2">${linesHtml(data.lines || [])}</div>
      <div class="tv-kv total"><span>Thanh toán</span><span class="tv-money">${tvMoney(data.netAmount)}</span></div>
      <div class="mt-3">${action}</div>`;

    const btn = document.getElementById("btnClaim");
    if (btn) btn.addEventListener("click", () => tvBusy(btn, async () => {
        try {
            const r = await tvApi("hoa-don", { action: "claim", t: token }, true);
            location.href = "index.html?claim=" + encodeURIComponent(r.claim) + "&msg=" + encodeURIComponent(r.message);
        } catch (e) {
            tvMsg("claimMsg", "bad", tvEsc(e.message));
        }
    }));
}

load();
