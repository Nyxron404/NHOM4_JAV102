/* =====================================================================
   CÔNG CỤ QUÉT ẢNH HÓA ĐƠN BẰNG AI - minhpvth08530 (10/12/2026)
   Dùng chung cho trang Nhập hàng (pages/longdtta00178/nhap-hang.html).
   window.MinhAiScan:
     warmup(url)                    nạp sẵn model AI khi mở trang (server tự bỏ qua nếu vừa nạp)
     sha256Hex(blob)                mã SHA-256 của ảnh gốc (null nếu trình duyệt không hỗ trợ)
     checkImage(url, hash)          ảnh này đã dùng cho phiếu nhập nào chưa -> object | null
     duplicateText(d)               câu mô tả phiếu trùng
     scaledForAi(blob)              thu ảnh về tối đa 2000px cho AI đọc nhanh
     scan(url, fd, progressEl)      gửi ảnh (XHR) + thanh %, trả { promise, abort }
     editImage(file, edit)          mở cửa sổ xoay / cắt ảnh -> Promise<{ file, edit } | null>
     markUnsure(el, why) / clearUnsure(root)   tô vàng ô AI để trống hoặc đọc không chắc
     viewImage(src, title)          xem ảnh toàn màn hình, phóng to / kéo (Kai yêu cầu 10/12)
     addZoomButton(box, getSrc)     nút kính lúp góc trên bên phải khung ảnh, bấm thì gọi viewImage
   ===================================================================== */
(function () {
    "use strict";

    /* ------------------------------ CSS ------------------------------ */
    const CSS = `
.mai-progress { margin-top: 8px; }
.mai-progress-top { display: flex; justify-content: space-between; align-items: center; gap: 8px; font-size: 14px; color: var(--c-ink-2, #444); }
.mai-progress-pct { font-weight: 700; font-variant-numeric: tabular-nums; }
.mai-bar { height: 8px; margin: 6px 0; background: var(--c-line, #e5e5e5); border-radius: 4px; overflow: hidden; }
.mai-bar > span { display: block; height: 100%; width: 0; background: var(--c-accent, #c8873a); transition: width .25s linear; }
.mai-progress-text { font-size: 13px; color: var(--c-muted, #777); }
.ai-unsure { background: #fff6cc !important; border-color: #e0b400 !important; box-shadow: 0 0 0 2px rgba(224,180,0,.25); }

.mai-editor { position: fixed; inset: 0; z-index: 3000; display: flex; flex-direction: column; background: rgba(18,18,18,.96); color: #fff; user-select: none; -webkit-user-select: none; }
.mai-ed-head { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 16px; border-bottom: 1px solid rgba(255,255,255,.12); }
.mai-ed-title { font-size: 17px; font-weight: 700; }
.mai-ed-hint { font-size: 13px; color: rgba(255,255,255,.65); }
.mai-ed-stage { position: relative; flex: 1; min-height: 0; overflow: hidden; touch-action: none; }
.mai-ed-stage canvas { position: absolute; display: block; }
.mai-crop { position: absolute; cursor: move; box-shadow: 0 0 0 100vmax rgba(0,0,0,.6); outline: 1px solid rgba(255,255,255,.9); }
.mai-crop .mai-grid { position: absolute; inset: 0; pointer-events: none; opacity: 0; transition: opacity .15s;
    background:
      linear-gradient(to right, transparent calc(33.33% - .5px), rgba(255,255,255,.55) calc(33.33% - .5px), rgba(255,255,255,.55) calc(33.33% + .5px), transparent calc(33.33% + .5px), transparent calc(66.66% - .5px), rgba(255,255,255,.55) calc(66.66% - .5px), rgba(255,255,255,.55) calc(66.66% + .5px), transparent calc(66.66% + .5px)),
      linear-gradient(to bottom, transparent calc(33.33% - .5px), rgba(255,255,255,.55) calc(33.33% - .5px), rgba(255,255,255,.55) calc(33.33% + .5px), transparent calc(33.33% + .5px), transparent calc(66.66% - .5px), rgba(255,255,255,.55) calc(66.66% - .5px), rgba(255,255,255,.55) calc(66.66% + .5px), transparent calc(66.66% + .5px)); }
.mai-crop.dragging .mai-grid { opacity: 1; }
.mai-h { position: absolute; width: 28px; height: 28px; }
.mai-h::before { content: ""; position: absolute; width: 22px; height: 22px; border: 0 solid #fff; }
.mai-h[data-h=nw] { left: -6px; top: -6px; cursor: nwse-resize; }
.mai-h[data-h=nw]::before { left: 3px; top: 3px; border-left-width: 4px; border-top-width: 4px; }
.mai-h[data-h=ne] { right: -6px; top: -6px; cursor: nesw-resize; }
.mai-h[data-h=ne]::before { right: 3px; top: 3px; border-right-width: 4px; border-top-width: 4px; }
.mai-h[data-h=sw] { left: -6px; bottom: -6px; cursor: nesw-resize; }
.mai-h[data-h=sw]::before { left: 3px; bottom: 3px; border-left-width: 4px; border-bottom-width: 4px; }
.mai-h[data-h=se] { right: -6px; bottom: -6px; cursor: nwse-resize; }
.mai-h[data-h=se]::before { right: 3px; bottom: 3px; border-right-width: 4px; border-bottom-width: 4px; }
.mai-h[data-h=n], .mai-h[data-h=s] { left: 50%; width: 44px; height: 24px; margin-left: -22px; cursor: ns-resize; }
.mai-h[data-h=n] { top: -12px; } .mai-h[data-h=s] { bottom: -12px; }
.mai-h[data-h=e], .mai-h[data-h=w] { top: 50%; width: 24px; height: 44px; margin-top: -22px; cursor: ew-resize; }
.mai-h[data-h=e] { right: -12px; } .mai-h[data-h=w] { left: -12px; }
.mai-h[data-h=n]::before, .mai-h[data-h=s]::before { left: 11px; top: 10px; width: 22px; height: 0; border-top-width: 4px; }
.mai-h[data-h=e]::before, .mai-h[data-h=w]::before { left: 10px; top: 11px; width: 0; height: 22px; border-left-width: 4px; }
.mai-ed-size { position: absolute; left: 50%; bottom: 10px; transform: translateX(-50%); padding: 2px 10px; font-size: 12px; background: rgba(0,0,0,.6); border-radius: 10px; pointer-events: none; }
.mai-ed-foot { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; padding: 12px 16px; border-top: 1px solid rgba(255,255,255,.12); }
.mai-ed-tools, .mai-ed-actions { display: flex; gap: 8px; flex-wrap: wrap; }
.mai-ed-btn { min-height: 44px; padding: 8px 16px; font-size: 15px; border-radius: 6px; border: 1px solid rgba(255,255,255,.35); background: transparent; color: #fff; cursor: pointer; }
.mai-ed-btn:hover { background: rgba(255,255,255,.1); }
.mai-ed-btn.primary { background: var(--c-accent, #c8873a); border-color: var(--c-accent, #c8873a); font-weight: 700; min-width: 120px; }
.mai-ed-btn.primary:hover { filter: brightness(1.08); }
@media (max-width: 576px) { .mai-ed-hint { display: none; } .mai-ed-btn { padding: 8px 12px; } }

/* Xem ảnh phóng to (viewImage) */
.mai-viewer { position: fixed; inset: 0; z-index: 3000; display: flex; flex-direction: column; background: rgba(18,18,18,.96); color: #fff; user-select: none; -webkit-user-select: none; }
.mai-viewer .mai-ed-stage { cursor: grab; }
.mai-viewer .mai-ed-stage.panning { cursor: grabbing; }
.mai-viewer img { position: absolute; left: 0; top: 0; transform-origin: 0 0; max-width: none; pointer-events: none; }
.mai-zoom-pct { min-width: 56px; text-align: center; font-variant-numeric: tabular-nums; font-size: 14px; }
.mai-zoom-btn { position: absolute; top: 8px; right: 8px; z-index: 2; width: 36px; height: 36px; display: inline-flex; align-items: center; justify-content: center;
    border: 0; border-radius: 50%; background: rgba(0,0,0,.6); color: #fff; font-size: 17px; cursor: pointer; box-shadow: 0 1px 4px rgba(0,0,0,.3); }
.mai-zoom-btn:hover { background: rgba(0,0,0,.8); }
.mai-zoom-btn[hidden] { display: none; }
`;
    function injectCss() {
        if (document.getElementById("mai-css")) return;
        const s = document.createElement("style");
        s.id = "mai-css";
        s.textContent = CSS;
        document.head.appendChild(s);
    }
    injectCss();

    /* ------------------------------ tiện ích ------------------------------ */
    function warmup(url) {
        const fd = new FormData();
        fd.append("action", "warmup");
        fetch(url, { method: "POST", body: fd }).catch(() => {});
    }

    async function sha256Hex(blob) {
        if (!window.crypto?.subtle || !blob) return null;   // trang không chạy HTTPS: bỏ qua, server vẫn kiểm tra lúc nhập
        const digest = await crypto.subtle.digest("SHA-256", await blob.arrayBuffer());
        return [...new Uint8Array(digest)].map((b) => b.toString(16).padStart(2, "0")).join("");
    }

    async function checkImage(url, hash) {
        if (!hash) return null;
        try {
            const res = await fetch(url + "?action=checkImage&hash=" + hash, { cache: "no-store" });
            const d = await res.json().catch(() => ({}));
            return d.duplicate || null;
        } catch (e) {
            return null;   // không kiểm tra được thì thôi, server vẫn chặn lúc nhập
        }
    }

    function duplicateText(d) {
        const status = d.status === "CONFIRMED" ? "đã nhập kho" : "đang nháp";
        const date = d.invoiceDate ? String(d.invoiceDate).slice(0, 10).split("-").reverse().join("/") : "?";
        return `Ảnh này đã dùng cho phiếu nhập ${d.invoiceNo} (${d.supplierName}, ngày HĐ ${date}, ${status}`
            + `${d.createdBy ? ", " + d.createdBy : ""}${d.createdAt ? " lúc " + d.createdAt : ""}).`;
    }

    /** Ảnh điện thoại 3000–4000px: thu về tối đa 1600px cho AI đọc nhanh, gửi nhẹ hơn
        (10/12: 2000 -> 1600, số điểm ảnh AI phải xử lý giảm ~36%, chữ hóa đơn vẫn đọc rõ) */
    async function scaledForAi(file) {
        const MAX = 1600;
        try {
            const bitmap = await createImageBitmap(file);
            const scale = Math.min(1, MAX / Math.max(bitmap.width, bitmap.height));
            if (scale === 1 && file.size <= 1.5 * 1024 * 1024) { bitmap.close?.(); return file; }
            const canvas = document.createElement("canvas");
            canvas.width = Math.round(bitmap.width * scale);
            canvas.height = Math.round(bitmap.height * scale);
            canvas.getContext("2d").drawImage(bitmap, 0, 0, canvas.width, canvas.height);
            bitmap.close?.();
            const blob = await new Promise((r) => canvas.toBlob(r, "image/jpeg", 0.88));
            return blob && blob.size < file.size ? new File([blob], "hoa-don.jpg", { type: "image/jpeg" }) : file;
        } catch (e) {
            return file;
        }
    }

    /* ------------------------------ thanh % ------------------------------
       0–15%: tải ảnh lên (số thật theo XHR). 15–97%: AI đang đọc, ước lượng theo thời gian
       các lần quét trước (localStorage), tiến chậm dần, không đứng yên; xong thì nhảy 100%. */
    const DURATION_KEY = "aiScanSeconds";
    function expectedSeconds() {
        try {
            const list = JSON.parse(localStorage.getItem(DURATION_KEY) || "[]").filter((n) => n > 0);
            if (list.length) return Math.max(10, list.reduce((a, b) => a + b, 0) / list.length);
        } catch (e) { /* bỏ qua */ }
        return 45;
    }
    function rememberSeconds(sec) {
        try {
            const list = JSON.parse(localStorage.getItem(DURATION_KEY) || "[]");
            list.push(Math.round(sec));
            localStorage.setItem(DURATION_KEY, JSON.stringify(list.slice(-5)));
        } catch (e) { /* bỏ qua */ }
    }

    function makeProgress(box) {
        box.classList.add("mai-progress");
        box.innerHTML = `<div class="mai-progress-top"><span class="mai-progress-label">Đang đọc ảnh</span>
            <span class="mai-progress-pct">0%</span></div><div class="mai-bar"><span></span></div>
            <div class="mai-progress-text"></div>`;
        const p = { t0: Date.now(), aiStart: 0, upload: 0, expected: expectedSeconds(), pct: 0, timer: 0 };
        const show = (pct, text) => {
            p.pct = Math.max(p.pct, Math.min(100, pct));
            const v = Math.floor(p.pct);
            box.querySelector(".mai-bar > span").style.width = v + "%";
            box.querySelector(".mai-progress-pct").textContent = v + "%";
            box.querySelector(".mai-progress-text").textContent = text;
        };
        const tick = () => {
            const now = Date.now();
            const total = Math.round((now - p.t0) / 1000);
            if (!p.aiStart && now - p.t0 > 20000) p.aiStart = now;   // trình duyệt không báo % tải lên
            if (!p.aiStart) { show(p.upload * 15, `Đang tải ảnh lên… ${total} giây`); return; }
            const t = (now - p.aiStart) / 1000;
            const pct = 15 + 82 * (1 - Math.exp(-t / (p.expected / 2)));
            const hint = t > p.expected * 1.5 ? "lâu hơn thường lệ, vẫn đang chờ AI" : `thường mất khoảng ${Math.round(p.expected)} giây`;
            show(pct, `AI đang đọc ảnh… ${total} giây (${hint})`);
        };
        box.hidden = false;
        tick();
        p.timer = setInterval(tick, 250);
        return {
            uploaded(frac) { p.upload = frac; },
            sent() { p.upload = 1; if (!p.aiStart) p.aiStart = Date.now(); },
            done(ok) {
                clearInterval(p.timer);
                if (ok) {
                    if (p.aiStart) rememberSeconds((Date.now() - p.aiStart) / 1000);
                    show(100, "Xong");
                    setTimeout(() => { box.hidden = true; }, 1200);
                } else {
                    box.hidden = true;
                }
            }
        };
    }

    /** Gửi ảnh cho AI (10/12: chạy nền để tránh lỗi 524).
        Bước 1: XHR gửi ảnh kèm async=1 (có % tải lên thật) -> server trả ngay {jobId}.
        Bước 2: hỏi ?action=scanStatus&job=... mỗi 2 giây tới khi DONE / ERROR. Không request nào phải chờ AI
        quá vài giây nên proxy (Cloudflare, giới hạn ~100 giây) không cắt nữa.
        Kết quả resolve giống trước (nguyên JSON của Ollama) nên trang gọi không phải sửa. */
    const POLL_MS = 2000;
    const POLL_LIMIT_MS = 6 * 60 * 1000;   // server tự dừng AI sau 240 giây, đây chỉ là chặn phòng hờ

    function scan(url, fd, progressBox) {
        const xhr = new XMLHttpRequest();
        const prog = progressBox ? makeProgress(progressBox) : null;
        const st = { jobId: null, timer: 0, aborted: false, rejectFn: null };
        fd.set("async", "1");
        const cancelled = () => Object.assign(new Error("Đã hủy đọc ảnh"), { cancelled: true });

        const promise = new Promise((resolve, reject) => {
            st.rejectFn = reject;
            const fail = (xhrStatus, data) => {
                if (xhrStatus === 423) return new Error("Màn hình đang khóa, nhập PIN rồi bấm Đọc ảnh lại");
                if (xhrStatus === 524 || xhrStatus === 504) {
                    return new Error("Máy chủ phản hồi quá lâu (lỗi " + xhrStatus + "). Bấm Đọc ảnh lại");
                }
                return new Error(data.error || "Không đọc được ảnh (lỗi " + xhrStatus + ")");
            };
            const started = Date.now();
            const poll = async () => {
                if (st.aborted) return;
                if (Date.now() - started > POLL_LIMIT_MS) { reject(new Error("AI đọc ảnh quá lâu. Bấm Đọc ảnh lại, hoặc nhập tay")); return; }
                let res, data = {};
                try {
                    res = await fetch(url + "?action=scanStatus&job=" + encodeURIComponent(st.jobId), { cache: "no-store" });
                    data = await res.json().catch(() => ({}));
                } catch (e) {
                    st.timer = setTimeout(poll, POLL_MS * 2);   // rớt mạng 1 lần: hỏi lại, AI vẫn đang đọc trên server
                    return;
                }
                if (st.aborted) return;
                if (res.status === 502 || res.status === 503 || res.status === 504 || res.status === 524) {
                    st.timer = setTimeout(poll, POLL_MS * 2);   // proxy chập chờn: hỏi lại
                    return;
                }
                if (!res.ok) { reject(fail(res.status, data)); return; }
                if (data.state === "DONE") { resolve(data.result || {}); return; }
                if (data.state === "CANCELLED") { reject(cancelled()); return; }
                if (data.state === "ERROR") { reject(new Error(data.error || "Không đọc được ảnh")); return; }
                st.timer = setTimeout(poll, POLL_MS);
            };

            xhr.open("POST", url);
            xhr.responseType = "text";
            xhr.upload.onprogress = (e) => { if (e.lengthComputable && prog) prog.uploaded(e.loaded / e.total); };
            xhr.upload.onload = () => prog?.sent();
            xhr.onload = () => {
                let data = {};
                try { data = JSON.parse(xhr.responseText || "{}"); } catch (e) { data = {}; }
                if (xhr.status < 200 || xhr.status >= 300) { reject(fail(xhr.status, data)); return; }
                if (!data.jobId) { resolve(data); return; }   // server bản cũ (chưa có chạy nền) trả thẳng kết quả
                st.jobId = data.jobId;
                prog?.sent();
                st.timer = setTimeout(poll, POLL_MS);
            };
            xhr.onerror = () => reject(new Error("Không gửi được ảnh lên máy chủ, kiểm tra mạng rồi thử lại"));
            xhr.onabort = () => reject(cancelled());
            xhr.send(fd);
        });
        promise.then(() => prog?.done(true), () => prog?.done(false));

        const abort = () => {
            if (st.aborted) return;
            st.aborted = true;
            clearTimeout(st.timer);
            if (st.jobId) {
                const c = new FormData();
                c.append("action", "scanCancel");
                c.append("job", st.jobId);
                fetch(url, { method: "POST", body: c }).catch(() => {});
                st.rejectFn?.(cancelled());
            } else {
                xhr.abort();
            }
        };
        return { promise, abort };
    }

    /* ------------------------------ tô vàng ô không chắc ------------------------------ */
    function markUnsure(el, why) {
        if (!el) return;
        el.classList.add("ai-unsure");
        el.title = why + ". Kiểm tra lại với hóa đơn";
        const clear = () => { el.classList.remove("ai-unsure"); el.title = ""; };
        el.addEventListener("input", clear, { once: true });
        el.addEventListener("change", clear, { once: true });
    }
    function clearUnsure(root = document) {
        root.querySelectorAll(".ai-unsure").forEach((el) => { el.classList.remove("ai-unsure"); el.title = ""; });
    }

    /* ------------------------------ xoay / cắt ảnh ------------------------------
       Cửa sổ toàn màn hình giống công cụ cắt ảnh trên điện thoại: khung có tay nắm ở 4 góc và 4 cạnh,
       ngoài khung làm tối, kéo trong khung để di chuyển, xoay trái/phải, nút Hủy / Áp dụng.
       edit = { rot: 0|90|180|270, crop: {x,y,w,h} tỉ lệ 0..1 trên ảnh đã xoay } — luôn áp lên ảnh gốc,
       mở lại thì thấy đúng khung lần trước. Trả { file, edit } (file null = giữ ảnh gốc) hoặc null nếu Hủy. */
    const FULL = { x: 0, y: 0, w: 1, h: 1 };
    const MIN_PX = 40;

    function rotateRect(c, dir) {
        return dir > 0
            ? { x: 1 - (c.y + c.h), y: c.x, w: c.h, h: c.w }    // xoay phải 90°
            : { x: c.y, y: 1 - (c.x + c.w), w: c.h, h: c.w };   // xoay trái 90°
    }

    function drawRotated(bitmap, rot, maxSide) {
        const swap = rot % 180 !== 0;
        const bw = swap ? bitmap.height : bitmap.width, bh = swap ? bitmap.width : bitmap.height;
        const k = maxSide ? Math.min(1, maxSide / Math.max(bw, bh)) : 1;
        const canvas = document.createElement("canvas");
        canvas.width = Math.round(bw * k);
        canvas.height = Math.round(bh * k);
        const g = canvas.getContext("2d");
        g.translate(canvas.width / 2, canvas.height / 2);
        g.rotate(rot * Math.PI / 180);
        const w = bitmap.width * k, h = bitmap.height * k;
        g.drawImage(bitmap, -w / 2, -h / 2, w, h);
        return canvas;
    }

    async function editImage(file, edit) {
        let bitmap;
        try { bitmap = await createImageBitmap(file); } catch (e) { throw new Error("Trình duyệt không mở được ảnh này để chỉnh"); }
        const s = { rot: edit?.rot || 0, crop: { ...(edit?.crop || FULL) } };

        const root = document.createElement("div");
        root.className = "mai-editor";
        root.setAttribute("role", "dialog");
        root.setAttribute("aria-label", "Chỉnh ảnh hóa đơn");
        root.innerHTML = `
            <div class="mai-ed-head">
              <div><div class="mai-ed-title">Chỉnh ảnh hóa đơn</div>
                <div class="mai-ed-hint">Kéo các góc để cắt bỏ phần thừa, kéo trong khung để di chuyển. Ảnh gốc vẫn được lưu kèm phiếu.</div></div>
            </div>
            <div class="mai-ed-stage">
              <canvas></canvas>
              <div class="mai-crop"><div class="mai-grid"></div>
                ${["nw", "n", "ne", "e", "se", "s", "sw", "w"].map((h) => `<div class="mai-h" data-h="${h}"></div>`).join("")}
              </div>
              <div class="mai-ed-size"></div>
            </div>
            <div class="mai-ed-foot">
              <div class="mai-ed-tools">
                <button type="button" class="mai-ed-btn" data-act="left" title="Xoay trái 90°"><i class="bi bi-arrow-counterclockwise"></i> Xoay trái</button>
                <button type="button" class="mai-ed-btn" data-act="right" title="Xoay phải 90°"><i class="bi bi-arrow-clockwise"></i> Xoay phải</button>
                <button type="button" class="mai-ed-btn" data-act="reset" title="Bỏ xoay và cắt"><i class="bi bi-image"></i> Về ảnh gốc</button>
              </div>
              <div class="mai-ed-actions">
                <button type="button" class="mai-ed-btn" data-act="cancel">Hủy</button>
                <button type="button" class="mai-ed-btn primary" data-act="apply"><i class="bi bi-check-lg"></i> Áp dụng</button>
              </div>
            </div>`;
        document.body.appendChild(root);
        const oldOverflow = document.body.style.overflow;
        document.body.style.overflow = "hidden";

        const stage = root.querySelector(".mai-ed-stage");
        const canvas = root.querySelector("canvas");
        const frame = root.querySelector(".mai-crop");
        const sizeTag = root.querySelector(".mai-ed-size");
        let view = { left: 0, top: 0, w: 1, h: 1 };   // vị trí ảnh trên màn hình (px)
        let preview = null;                          // ảnh đã xoay, thu nhỏ để vẽ nhanh

        function natural() {   // kích thước ảnh đã xoay ở độ phân giải gốc
            return s.rot % 180 ? { w: bitmap.height, h: bitmap.width } : { w: bitmap.width, h: bitmap.height };
        }
        function layout() {
            const pad = 28;
            const sw = stage.clientWidth - pad * 2, sh = stage.clientHeight - pad * 2;
            const n = natural();
            const k = Math.min(sw / n.w, sh / n.h);
            view = { w: Math.max(1, Math.round(n.w * k)), h: Math.max(1, Math.round(n.h * k)) };
            view.left = Math.round((stage.clientWidth - view.w) / 2);
            view.top = Math.round((stage.clientHeight - view.h) / 2);
            const dpr = window.devicePixelRatio || 1;
            if (!preview) preview = drawRotated(bitmap, s.rot, 2400);
            canvas.width = Math.round(view.w * dpr);
            canvas.height = Math.round(view.h * dpr);
            Object.assign(canvas.style, { left: view.left + "px", top: view.top + "px", width: view.w + "px", height: view.h + "px" });
            canvas.getContext("2d").drawImage(preview, 0, 0, canvas.width, canvas.height);
            paintFrame();
        }
        function paintFrame() {
            const c = s.crop;
            Object.assign(frame.style, {
                left: view.left + c.x * view.w + "px", top: view.top + c.y * view.h + "px",
                width: c.w * view.w + "px", height: c.h * view.h + "px"
            });
            const n = natural();
            sizeTag.textContent = `${Math.round(c.w * n.w)} × ${Math.round(c.h * n.h)} px`;
        }

        /* kéo khung / tay nắm (chuột, cảm ứng, bút) */
        let drag = null;
        frame.addEventListener("pointerdown", (e) => {
            e.preventDefault();
            try { frame.setPointerCapture(e.pointerId); } catch (err) { /* bút / trình duyệt cũ */ }
            drag = { h: e.target.dataset.h || "move", x: e.clientX, y: e.clientY, start: { ...s.crop } };
            frame.classList.add("dragging");
        });
        frame.addEventListener("pointermove", (e) => {
            if (!drag) return;
            const dx = (e.clientX - drag.x) / view.w, dy = (e.clientY - drag.y) / view.h;
            const minW = Math.min(1, MIN_PX / view.w), minH = Math.min(1, MIN_PX / view.h);
            const o = drag.start;
            let { x, y, w, h } = o;
            if (drag.h === "move") {
                x = Math.min(1 - w, Math.max(0, o.x + dx));
                y = Math.min(1 - h, Math.max(0, o.y + dy));
            } else {
                let x1 = o.x, y1 = o.y, x2 = o.x + o.w, y2 = o.y + o.h;
                if (drag.h.includes("w")) x1 = Math.min(x2 - minW, Math.max(0, o.x + dx));
                if (drag.h.includes("e")) x2 = Math.max(x1 + minW, Math.min(1, o.x + o.w + dx));
                if (drag.h.includes("n")) y1 = Math.min(y2 - minH, Math.max(0, o.y + dy));
                if (drag.h.includes("s")) y2 = Math.max(y1 + minH, Math.min(1, o.y + o.h + dy));
                x = x1; y = y1; w = x2 - x1; h = y2 - y1;
            }
            s.crop = { x, y, w, h };
            paintFrame();
        });
        const endDrag = () => { drag = null; frame.classList.remove("dragging"); };
        frame.addEventListener("pointerup", endDrag);
        frame.addEventListener("pointercancel", endDrag);

        function rotate(dir) {
            s.rot = (s.rot + (dir > 0 ? 90 : 270)) % 360;
            s.crop = rotateRect(s.crop, dir);
            preview = null;
            layout();
        }

        function isFull(c) { return c.x < 0.002 && c.y < 0.002 && c.w > 0.996 && c.h > 0.996; }

        async function output() {
            if (s.rot === 0 && isFull(s.crop)) return { file: null, edit: null };
            const full = drawRotated(bitmap, s.rot, 0);
            const c = s.crop;
            const sx = Math.round(c.x * full.width), sy = Math.round(c.y * full.height);
            const sw = Math.max(1, Math.round(c.w * full.width)), sh = Math.max(1, Math.round(c.h * full.height));
            const out = document.createElement("canvas");
            out.width = sw;
            out.height = sh;
            out.getContext("2d").drawImage(full, sx, sy, sw, sh, 0, 0, sw, sh);
            const blob = await new Promise((r) => out.toBlob(r, "image/jpeg", 0.92));
            if (!blob) throw new Error("Không tạo được ảnh đã chỉnh");
            return { file: new File([blob], "hoa-don-da-chinh.jpg", { type: "image/jpeg" }), edit: { rot: s.rot, crop: { ...c } } };
        }

        return new Promise((resolve) => {
            const close = (result) => {
                window.removeEventListener("resize", layout);
                document.removeEventListener("keydown", onKey, true);
                document.body.style.overflow = oldOverflow;
                root.remove();
                bitmap.close?.();
                resolve(result);
            };
            const apply = async () => {
                const btn = root.querySelector("[data-act=apply]");
                btn.disabled = true;
                try { close(await output()); } catch (e) { btn.disabled = false; alert(e.message); }
            };
            const onKey = (e) => {
                if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); close(null); }
                else if (e.key === "Enter") { e.preventDefault(); e.stopPropagation(); apply(); }
            };
            root.addEventListener("click", (e) => {
                const act = e.target.closest("[data-act]")?.dataset.act;
                if (act === "left") rotate(-1);
                else if (act === "right") rotate(1);
                else if (act === "reset") { s.rot = 0; s.crop = { ...FULL }; preview = null; layout(); }
                else if (act === "cancel") close(null);
                else if (act === "apply") apply();
            });
            window.addEventListener("resize", layout);
            document.addEventListener("keydown", onKey, true);
            requestAnimationFrame(layout);
            root.querySelector("[data-act=apply]").focus();
        });
    }


    /* ------------------------------ xem ảnh phóng to ------------------------------ */
    /**
     * Mở ảnh toàn màn hình để xem kỹ: lăn chuột / nút +, - để phóng to, kéo để di chuyển,
     * bấm đúp để về vừa khung, Esc hoặc nút Đóng để thoát. src: URL ảnh hoặc Blob/File.
     */
    function viewImage(src, title) {
        if (!src) return;
        let objectUrl = null;
        if (src instanceof Blob) { objectUrl = URL.createObjectURL(src); src = objectUrl; }
        const root = document.createElement("div");
        root.className = "mai-viewer";
        root.setAttribute("role", "dialog");
        root.setAttribute("aria-modal", "true");
        root.innerHTML = `
            <div class="mai-ed-head">
              <div><div class="mai-ed-title"></div>
                <div class="mai-ed-hint">Lăn chuột hoặc bấm + / − để phóng to, kéo để di chuyển, bấm đúp để về vừa khung</div></div>
              <div class="mai-ed-tools" style="display:flex;align-items:center;gap:6px">
                <button type="button" class="mai-ed-btn" data-v="out" title="Thu nhỏ">−</button>
                <span class="mai-zoom-pct">100%</span>
                <button type="button" class="mai-ed-btn" data-v="in" title="Phóng to">+</button>
                <button type="button" class="mai-ed-btn" data-v="fit">Vừa khung</button>
                <a class="mai-ed-btn" data-v="open" target="_blank" rel="noopener" title="Mở ảnh ở tab mới">Mở tab mới</a>
                <button type="button" class="mai-ed-btn primary" data-v="close">Đóng</button>
              </div>
            </div>
            <div class="mai-ed-stage"><img alt=""></div>`;
        root.querySelector(".mai-ed-title").textContent = title || "Ảnh hóa đơn";
        const stage = root.querySelector(".mai-ed-stage");
        const img = root.querySelector("img");
        const pct = root.querySelector(".mai-zoom-pct");
        const openLink = root.querySelector("[data-v=open]");
        if (objectUrl) openLink.remove(); else openLink.href = src;
        document.body.appendChild(root);
        document.documentElement.style.overflow = "hidden";

        const v = { scale: 1, fit: 1, x: 0, y: 0 };
        function draw() {
            img.style.transform = `translate(${v.x}px, ${v.y}px) scale(${v.scale})`;
            pct.textContent = Math.round(v.scale * 100) + "%";
        }
        function fit() {
            const w = stage.clientWidth, h = stage.clientHeight;
            const iw = img.naturalWidth || 1, ih = img.naturalHeight || 1;
            v.fit = Math.min(w / iw, h / ih, 1) * 0.96;
            v.scale = v.fit;
            v.x = (w - iw * v.scale) / 2;
            v.y = (h - ih * v.scale) / 2;
            draw();
        }
        function zoomAt(factor, cx, cy) {
            const next = Math.min(8, Math.max(v.fit * 0.5, v.scale * factor));
            if (cx == null) { cx = stage.clientWidth / 2; cy = stage.clientHeight / 2; }
            v.x = cx - (cx - v.x) * (next / v.scale);
            v.y = cy - (cy - v.y) * (next / v.scale);
            v.scale = next;
            draw();
        }
        img.onload = fit;
        img.onerror = () => { root.querySelector(".mai-ed-title").textContent = "Không tải được ảnh"; };
        img.src = src;

        stage.addEventListener("wheel", (e) => {
            e.preventDefault();
            const r = stage.getBoundingClientRect();
            zoomAt(e.deltaY < 0 ? 1.15 : 1 / 1.15, e.clientX - r.left, e.clientY - r.top);
        }, { passive: false });
        let drag = null;
        stage.addEventListener("pointerdown", (e) => {
            drag = { x: e.clientX - v.x, y: e.clientY - v.y };
            stage.setPointerCapture(e.pointerId);
            stage.classList.add("panning");
        });
        stage.addEventListener("pointermove", (e) => {
            if (!drag) return;
            v.x = e.clientX - drag.x;
            v.y = e.clientY - drag.y;
            draw();
        });
        const endDrag = () => { drag = null; stage.classList.remove("panning"); };
        stage.addEventListener("pointerup", endDrag);
        stage.addEventListener("pointercancel", endDrag);
        stage.addEventListener("dblclick", (e) => {
            if (v.scale > v.fit * 1.05) { fit(); return; }
            const r = stage.getBoundingClientRect();
            zoomAt(2.5, e.clientX - r.left, e.clientY - r.top);
        });

        function close() {
            document.removeEventListener("keydown", onKey, true);
            window.removeEventListener("resize", fit);
            root.remove();
            document.documentElement.style.overflow = "";
            if (objectUrl) URL.revokeObjectURL(objectUrl);
        }
        function onKey(e) {
            if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); close(); }
            else if (e.key === "+" || e.key === "=") zoomAt(1.25);
            else if (e.key === "-") zoomAt(1 / 1.25);
        }
        root.addEventListener("click", (e) => {
            const act = e.target.closest("[data-v]")?.dataset.v;
            if (act === "in") zoomAt(1.25);
            else if (act === "out") zoomAt(1 / 1.25);
            else if (act === "fit") fit();
            else if (act === "close") close();
        });
        document.addEventListener("keydown", onKey, true);
        window.addEventListener("resize", fit);
        root.querySelector("[data-v=close]").focus();
    }

    /** Gắn nút kính lúp ở góc trên bên phải của khung ảnh; getSrc() trả URL / Blob đang hiện. */
    function addZoomButton(box, getSrc, title) {
        if (!box || box.querySelector(".mai-zoom-btn")) return;
        if (getComputedStyle(box).position === "static") box.style.position = "relative";
        const b = document.createElement("button");
        b.type = "button";
        b.className = "mai-zoom-btn";
        b.title = "Phóng to ảnh";
        b.setAttribute("aria-label", "Phóng to ảnh");
        b.innerHTML = '<i class="bi bi-arrows-fullscreen"></i>';
        b.addEventListener("click", (e) => {
            e.preventDefault();
            e.stopPropagation();   // khung ảnh là <label> chọn file: không mở hộp chọn file
            viewImage(getSrc(), title);
        });
        box.appendChild(b);
        return b;
    }

    window.MinhAiScan = { warmup, sha256Hex, checkImage, duplicateText, scaledForAi, scan, editImage, markUnsure, clearUnsure,
                          viewImage, addZoomButton };
})();
