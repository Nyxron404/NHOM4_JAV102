/* =====================================================================
   VOUCHER KHI ĐỔI / TRẢ (chốt 10/12: pro-rata + kiểm lại điều kiện, R1–R10)
   Ô tóm tắt trước khi lưu phiếu: "Voucher đơn gốc: giảm X -> sau đổi / trả: giảm Y (hoặc bị hủy)".
   Phiếu trả làm khách mất ưu đãi (R2): hỏi lại nhân viên trước khi lưu.
   Dùng biến của doi-tra.js: current (đơn đang tra), bags (túi định trả), bagProgress(bag), API_RETURN.
   API: ../../api/doi-tra?action=voucher (VoucherService.computeReturn). Server tính lại đúng số này khi lưu phiếu.
   ===================================================================== */
let voucherPreviewTimer = null;
let voucherPreviewKey = "";
let voucherPreviewLast = null;     // kết quả xem trước gần nhất (để hỏi lại khi lưu)

function voucherReturnPreview() {
    clearTimeout(voucherPreviewTimer);
    voucherPreviewTimer = setTimeout(voucherReturnPreviewNow, 250);
}

/** Tham số túi: allocationId:số túi:lỗi(1/0), gom theo lô bán */
function voucherBagsParam() {
    const groups = {};
    bags.forEach(bag => {
        const p = bagProgress(bag);
        const defect = p.done === p.total && p.failed && !p.opened ? 1 : 0;
        const k = bag.allocationId + ":" + defect;
        groups[k] = (groups[k] || 0) + 1;
    });
    return Object.entries(groups).map(([k, q]) => {
        const [a, d] = k.split(":");
        return a + ":" + q + ":" + d;
    }).join(",");
}

async function voucherFetch() {
    const type = document.getElementById("fType").value;
    const param = voucherBagsParam();
    const key = current.invoice.salesInvoiceId + "|" + param + "|" + type;
    if (key === voucherPreviewKey && voucherPreviewLast) return voucherPreviewLast;
    voucherPreviewKey = key;
    const res = await fetch(API_RETURN + "?" + new URLSearchParams({
        action: "voucher", invoiceId: current.invoice.salesInvoiceId, bags: param, type }));
    const r = await res.json();
    if (!res.ok) throw new Error(r.error || "Lỗi " + res.status);
    if (key === voucherPreviewKey) voucherPreviewLast = r;
    return r;
}

async function voucherReturnPreviewNow() {
    const box = document.getElementById("voucherNote");
    if (!box) return;
    if (typeof current === "undefined" || !current || !bags || bags.length === 0) {
        box.hidden = true; voucherPreviewKey = ""; voucherPreviewLast = null; return;
    }
    let r;
    try { r = await voucherFetch(); } catch (e) { box.hidden = true; return; }
    if (!r.hasVoucher) { box.hidden = true; return; }
    const m = v => Number(v || 0).toLocaleString("vi-VN") + "đ";
    const esc = t => String(t ?? "").replace(/[&<>"']/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    const exchange = document.getElementById("fType").value === "EXCHANGE";
    let after;
    switch (r.action) {
        case "CLAWBACK":
            after = `<b class="text-danger">sau trả: ưu đãi bị hủy (${esc(r.reason || "phần giữ lại không đạt điều kiện")}),
                     thu lại ${m(r.clawback)}.</b>` + (Number(r.refund) <= 0 ? ' <b class="text-danger">Khách không được hoàn tiền.</b>' : "");
            break;
        case "RESTORE":
            after = "trả hết đơn: hoàn đúng số khách đã trả, mã được trả lại cho khách nếu còn hạn (hết hạn + hàng lỗi thì phát mã bù 30 ngày).";
            break;
        case "CHECK_ON_NEW_ORDER":
            after = `sau đổi: giảm ${m(r.discountAfter)} nếu giỏ sau đổi (hàng giữ lại + hàng mới, giá gốc) vẫn đạt điều kiện;`
                + (Number(r.reclaimIfFail) > 0 ? ` không đạt thì ưu đãi bị hủy, đơn đổi thu lại ${m(r.reclaimIfFail)}.` : " túi lỗi không bị thu lại ưu đãi.")
                + " Túi lỗi đổi 1-1 cùng loại: khách không trả thêm. Màn bán hàng hiện số chính xác khi chọn hàng mới.";
            break;
        default:
            after = `sau trả: giữ ưu đãi, giảm ${m(Number(r.discount) - Number(r.share))} cho phần khách giữ.`;
    }
    box.hidden = false;
    box.className = "rt-voucher" + (r.action === "CLAWBACK" ? " is-warn" : "");
    box.innerHTML = `<i class="bi bi-ticket-perforated"></i>
      <div>Voucher đơn gốc <b>${esc(r.code)}</b>: giảm ${m(r.discount)} → ${after}<br>
        Túi ${exchange ? "đổi" : "trả"}: giá gốc ${m(r.gross)} − phần giảm ${m(r.share)} = giá thực thu <b>${m(r.net)}</b>.
        ${exchange ? `Cấn trừ vào đơn đổi: <b>${m(r.credit)}</b>.` : `Hoàn dự kiến: <b>${m(r.refund)}</b>.`}</div>`;
    // Ô tiền ở tóm tắt phiếu (doi-tra.js tính theo giá gốc): thay bằng số sau voucher, khớp số server sẽ hoàn / cấn trừ
    const kpi = document.querySelector("#rtSummary .kpi-money b");
    if (kpi) kpi.textContent = m(exchange ? r.credit : r.refund);
}

/** R2: phiếu trả làm khách mất ưu đãi -> hỏi lại trước khi lưu. Trả false = nhân viên bấm Hủy */
async function voucherConfirmBeforeSubmit() {
    if (typeof current === "undefined" || !current || !bags || bags.length === 0) return true;
    if (document.getElementById("fType").value !== "RETURN") return true;
    let r;
    try { r = await voucherFetch(); } catch (e) { return true; }      // lỗi xem trước: server vẫn tính lại khi lưu
    if (!r.hasVoucher || r.action !== "CLAWBACK") return true;
    const m = v => Number(v || 0).toLocaleString("vi-VN") + "đ";
    return confirm(`Đơn dùng mã ${r.code}. Phần hàng khách giữ lại không còn đạt điều kiện (${r.reason || ""}).\n`
        + `Thu lại ưu đãi ${m(r.clawback)}, khách được hoàn ${m(r.refund)}`
        + (Number(r.refund) <= 0 ? " (KHÔNG được hoàn tiền)" : "") + ".\n\nVẫn lưu phiếu?");
}
