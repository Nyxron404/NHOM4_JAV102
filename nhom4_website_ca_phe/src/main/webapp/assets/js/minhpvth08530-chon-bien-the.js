/* =====================================================================
   Ô CHỌN BIẾN THỂ CÓ TÌM KIẾM - minhpvth08530 (10/12/2026)
   Dùng ở trang Nhập hàng (dòng hàng, gán hàng loạt, bổ sung lô). Kai: danh sách biến thể
   dài, mã giống nhau, nhìn "đau mắt" -> gõ để lọc, nhóm theo sản phẩm, hiện rõ cách rang / độ xay.

   window.MinhVariantPicker:
     enhance(select, { hint })   biến <select> thành ô tìm kiếm. <select> gốc vẫn giữ giá trị
                                 (ẩn đi), code cũ đọc / gán select.value như bình thường.
                                 hint(): chữ để gợi ý (VD tên hàng trên hóa đơn) -> xếp biến thể
                                 khớp nhất lên đầu, đánh dấu "Gợi ý".
     option(v)                   HTML <option> cho 1 biến thể (đủ data-* cho ô tìm kiếm)
     label(v)                    "Tên · Rang vừa · Xay vừa"

   Dữ liệu biến thể (từ PurchaseDAO.lookups): id, code, name, productName, roastName, grindName,
   processName, weightG.
   ===================================================================== */
(function () {
    "use strict";

    const CSS = `
.mvp { position: relative; width: 100%; }
.mvp-btn { display: flex; align-items: center; gap: 8px; width: 100%; min-height: 40px; padding: 4px 10px; text-align: left;
    border: 1px solid var(--c-line-strong, #cbbfb3); border-radius: 2px; background: var(--c-card, #fff); color: var(--c-ink, #222);
    font: inherit; font-size: 15px; cursor: pointer; }
.mvp-btn:focus { outline: 2px solid var(--c-accent, #c8873a); outline-offset: -1px; }
.mvp-btn .mvp-txt { flex: 1; min-width: 0; line-height: 1.25; }
.mvp-btn .mvp-main { display: block; font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mvp-btn .mvp-sub { display: block; font-size: 12.5px; color: var(--c-muted, #7a6a5f); overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.mvp-btn .mvp-empty { color: var(--c-muted, #8a7a6f); }
.mvp-btn .mvp-caret { flex: 0 0 auto; color: var(--c-muted, #8a7a6f); }
.mvp-btn .mvp-clear { flex: 0 0 auto; padding: 0 4px; color: var(--c-muted, #8a7a6f); font-size: 18px; line-height: 1; }
.mvp-btn .mvp-clear:hover { color: var(--c-bad, #c0392b); }
.mvp-pop { position: fixed; z-index: 2500; display: flex; flex-direction: column; width: 460px; max-width: calc(100vw - 16px);
    max-height: 380px; background: #fff; border: 1px solid var(--c-line-strong, #cbbfb3); border-radius: 6px;
    box-shadow: 0 12px 32px rgba(0,0,0,.18); color: var(--c-ink, #222); font-size: 15px; }
.mvp-search { padding: 8px; border-bottom: 1px solid var(--c-line, #eee); }
.mvp-search input { width: 100%; min-height: 38px; padding: 6px 10px 6px 32px; border: 1px solid var(--c-line-strong, #cbbfb3);
    border-radius: 4px; font: inherit; font-size: 15px;
    background: #fff url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='16' height='16' fill='%238a7a6f' viewBox='0 0 16 16'%3E%3Cpath d='M11.742 10.344a6.5 6.5 0 1 0-1.397 1.398l3.85 3.85a1 1 0 0 0 1.415-1.414l-3.85-3.85zM12 6.5a5.5 5.5 0 1 1-11 0 5.5 5.5 0 0 1 11 0z'/%3E%3C/svg%3E") no-repeat 10px center; }
.mvp-search input:focus { outline: 2px solid var(--c-accent, #c8873a); outline-offset: -1px; }
.mvp-list { flex: 1; overflow-y: auto; padding: 4px 0; }
.mvp-group { padding: 8px 12px 4px; font-size: 12px; font-weight: 700; letter-spacing: .03em; text-transform: uppercase; color: var(--c-muted, #8a7a6f); }
.mvp-item { display: flex; align-items: center; gap: 10px; padding: 7px 12px; cursor: pointer; }
.mvp-item:hover, .mvp-item.active { background: var(--c-surface, #f6efe8); }
.mvp-item.selected .mvp-name::after { content: " ✓"; color: var(--c-ok, #2e7d32); }
.mvp-item .mvp-body { flex: 1; min-width: 0; }
.mvp-name { font-weight: 600; }
.mvp-tags { display: flex; flex-wrap: wrap; gap: 4px; margin-top: 3px; }
.mvp-tag { padding: 1px 7px; border-radius: 999px; font-size: 12px; background: #f1e7dd; color: #6f4e37; white-space: nowrap; }
.mvp-tag.grind { background: #e8eef6; color: #2f4f75; }
.mvp-code { flex: 0 0 auto; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size: 11.5px; color: var(--c-muted, #8a7a6f); }
.mvp-hint { margin-left: 6px; padding: 1px 6px; border-radius: 3px; font-size: 11px; font-weight: 700; background: #fff3cd; color: #8a6100; }
.mvp-none { padding: 14px 12px; color: var(--c-muted, #8a7a6f); }
.mvp-foot { padding: 6px 12px; border-top: 1px solid var(--c-line, #eee); font-size: 12.5px; color: var(--c-muted, #8a7a6f); }
mark.mvp-hl { padding: 0; background: #ffe58f; color: inherit; }
`;
    function injectCss() {
        if (document.getElementById("mvp-css")) return;
        const s = document.createElement("style");
        s.id = "mvp-css";
        s.textContent = CSS;
        document.head.appendChild(s);
    }

    function esc(v) {
        return String(v == null ? "" : v).replace(/[&<>"']/g, (c) =>
            ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
    }
    /** bỏ dấu, viết thường (tìm "cau dat" ra "Cầu Đất") */
    function plain(s) {
        return String(s || "").normalize("NFD").replace(/[̀-ͯ]/g, "").replace(/đ/g, "d").replace(/Đ/g, "d")
            .toLowerCase().replace(/\s+/g, " ").trim();
    }
    function words(s) { return plain(s).split(/[^a-z0-9]+/).filter((w) => w.length >= 2); }

    function tagsOf(v) {
        return [v.roastName, v.grindName, v.processName && !plain(v.name).includes(plain(v.processName)) ? v.processName : null,
                v.weightG ? v.weightG + "g" : null].filter(Boolean);
    }
    function label(v) { return [v.name].concat(tagsOf(v)).join(" · "); }

    function option(v) {
        const search = plain([v.name, v.productName, v.roastName, v.grindName, v.processName, v.code, v.weightG ? v.weightG + "g" : ""].join(" "));
        return `<option value="${esc(v.id)}" data-name="${esc(v.name)}" data-group="${esc(v.productName || "")}"`
            + ` data-roast="${esc(v.roastName || "")}" data-grind="${esc(v.grindName || "")}"`
            + ` data-extra="${esc(tagsOf(v).slice(2).join(" · "))}" data-code="${esc(v.code || "")}"`
            + ` data-search="${esc(search)}">${esc(label(v))}</option>`;
    }

    /** Đọc danh sách từ các <option> của select (mỗi lần mở, vì trang có thể nạp lại danh sách). */
    function readOptions(select) {
        return Array.from(select.options).map((o) => ({
            value: o.value,
            name: o.dataset.name || o.textContent,
            group: o.dataset.group || "",
            roast: o.dataset.roast || "",
            grind: o.dataset.grind || "",
            extra: o.dataset.extra || "",
            code: o.dataset.code || "",
            search: o.dataset.search || plain(o.textContent),
        }));
    }

    function highlight(text, tokens) {
        let out = esc(text);
        if (!tokens.length) return out;
        // tô các từ khớp (so không dấu): duyệt từng từ của text
        return String(text).split(/(\s+)/).map((part) => {
            const p = plain(part);
            return p && tokens.some((t) => p.startsWith(t) || p.includes(t)) ? `<mark class="mvp-hl">${esc(part)}</mark>` : esc(part);
        }).join("");
    }

    let openPicker = null;   // chỉ 1 ô mở cùng lúc

    function enhance(select, opts = {}) {
        if (!select || select.dataset.mvp) return;
        injectCss();
        select.dataset.mvp = "1";
        const wrap = document.createElement("div");
        wrap.className = "mvp";
        const btn = document.createElement("button");
        btn.type = "button";
        btn.className = "mvp-btn";
        btn.setAttribute("aria-haspopup", "listbox");
        select.parentNode.insertBefore(wrap, select);
        wrap.appendChild(btn);
        wrap.appendChild(select);
        select.hidden = true;
        select.tabIndex = -1;

        function render() {
            const o = select.selectedOptions[0];
            const empty = !o || !o.value;
            const allowClear = !empty && select.options[0] && !select.options[0].value;
            if (empty) {
                btn.innerHTML = `<span class="mvp-txt"><span class="mvp-main mvp-empty">${esc(o ? o.textContent : "Chọn biến thể")}</span></span>
                    <span class="mvp-caret">▾</span>`;
            } else {
                const sub = [o.dataset.roast, o.dataset.grind, o.dataset.extra].filter(Boolean).join(" · ");
                btn.innerHTML = `<span class="mvp-txt"><span class="mvp-main">${esc(o.dataset.name || o.textContent)}</span>
                    ${sub ? `<span class="mvp-sub">${esc(sub)}${o.dataset.code ? " · " + esc(o.dataset.code) : ""}</span>` : ""}</span>
                    ${allowClear ? `<span class="mvp-clear" data-clear title="Bỏ chọn">×</span>` : ""}<span class="mvp-caret">▾</span>`;
            }
            btn.title = empty ? "" : (o.textContent || "");
        }

        // code cũ gán select.value = "..." (không phát sự kiện) -> vẫn cập nhật chữ trên nút
        const proto = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, "value");
        Object.defineProperty(select, "value", {
            configurable: true,
            get() { return proto.get.call(this); },
            set(v) { proto.set.call(this, v); render(); },
        });
        // trang nạp lại danh sách option (innerHTML) -> vẽ lại
        new MutationObserver(render).observe(select, { childList: true });
        select.addEventListener("change", render);

        function choose(value) {
            proto.set.call(select, value);
            render();
            select.dispatchEvent(new Event("change", { bubbles: true }));
            select.dispatchEvent(new Event("input", { bubbles: true }));
        }

        btn.addEventListener("click", (e) => {
            if (e.target.closest("[data-clear]")) { e.stopPropagation(); choose(""); return; }
            if (openPicker && openPicker.select === select) { openPicker.close(); return; }
            open();
        });
        btn.addEventListener("keydown", (e) => {
            if (e.key === "ArrowDown" || e.key === "Enter" || (e.key.length === 1 && !e.ctrlKey && !e.metaKey)) {
                e.preventDefault();
                open(e.key.length === 1 ? e.key : "");
            }
        });

        function open(initial = "") {
            if (openPicker) openPicker.close();
            const pop = document.createElement("div");
            pop.className = "mvp-pop";
            pop.setAttribute("role", "listbox");
            pop.innerHTML = `<div class="mvp-search"><input type="text" placeholder="Gõ để lọc: tên, cách rang, độ xay, mã…" autocomplete="off"></div>
                <div class="mvp-list"></div>
                <div class="mvp-foot">↑ ↓ để chọn, Enter để lấy, Esc để đóng</div>`;
            document.body.appendChild(pop);
            const input = pop.querySelector("input");
            const list = pop.querySelector(".mvp-list");
            const all = readOptions(select);
            const hintWords = words(typeof opts.hint === "function" ? opts.hint() : "");
            let shown = [];
            let active = 0;

            function place() {
                const r = btn.getBoundingClientRect();
                const w = Math.max(r.width, Math.min(460, window.innerWidth - 16));
                const left = Math.min(Math.max(8, r.left), window.innerWidth - w - 8);
                pop.style.width = w + "px";
                pop.style.left = left + "px";
                const below = window.innerHeight - r.bottom - 8;
                const h = Math.min(380, Math.max(below, r.top - 8));
                pop.style.maxHeight = h + "px";
                if (below >= 220 || below >= r.top) { pop.style.top = r.bottom + 2 + "px"; pop.style.bottom = ""; }
                else { pop.style.top = ""; pop.style.bottom = window.innerHeight - r.top + 2 + "px"; }
            }

            function score(o) {
                if (!hintWords.length || !o.value) return 0;
                const ow = new Set(o.search.split(" "));
                return hintWords.reduce((n, w) => n + (ow.has(w) ? 1 : 0), 0);
            }

            function draw() {
                const tokens = plain(input.value).split(" ").filter(Boolean);
                const match = all.filter((o) => !tokens.length || tokens.every((t) => o.search.includes(t)) || (!o.value && !tokens.length));
                const blank = match.filter((o) => !o.value);
                const items = match.filter((o) => o.value);
                // Gợi ý: các biến thể khớp nhiều từ nhất với tên hàng (ít nhất 2 từ), tối đa 4
                const scored = !tokens.length && hintWords.length ? items.map((o) => ({ o, s: score(o) })) : [];
                const top = scored.reduce((m, x) => Math.max(m, x.s), 0);
                const best = top >= Math.min(2, hintWords.length)
                    ? scored.filter((x) => x.s === top).slice(0, 4).map((x) => x.o)
                    : [];
                shown = [];
                let html = "";
                const row = (o, isHint) => {
                    shown.push(o);
                    const i = shown.length - 1;
                    if (!o.value) {
                        return `<div class="mvp-item ${select.value === "" ? "selected" : ""}" data-i="${i}" role="option">
                            <div class="mvp-body"><span class="mvp-name" style="font-weight:400">${esc(o.name)}</span></div></div>`;
                    }
                    const tags = [o.roast ? `<span class="mvp-tag">${highlight(o.roast, tokens)}</span>` : "",
                                  o.grind ? `<span class="mvp-tag grind">${highlight(o.grind, tokens)}</span>` : "",
                                  o.extra ? `<span class="mvp-tag">${esc(o.extra)}</span>` : ""].join("");
                    return `<div class="mvp-item ${o.value === select.value ? "selected" : ""}" data-i="${i}" role="option">
                        <div class="mvp-body"><span class="mvp-name">${highlight(o.name, tokens)}</span>${isHint ? '<span class="mvp-hint">Gợi ý</span>' : ""}
                          ${tags ? `<div class="mvp-tags">${tags}</div>` : ""}</div>
                        <span class="mvp-code">${highlight(o.code, tokens)}</span></div>`;
                };
                blank.forEach((o) => { html += row(o); });
                if (best.length) {
                    html += `<div class="mvp-group">Gợi ý theo tên hàng</div>`;
                    best.forEach((o) => { html += row(o, true); });
                }
                let group = null;
                items.forEach((o) => {
                    if (o.group !== group) { group = o.group; html += `<div class="mvp-group">${esc(group || "Khác")}</div>`; }
                    html += row(o);
                });
                if (!items.length && tokens.length) html += `<div class="mvp-none">Không có biến thể khớp “${esc(input.value)}”</div>`;
                list.innerHTML = html;
                const sel = shown.findIndex((o) => o.value && o.value === select.value);
                active = tokens.length ? shown.findIndex((o) => o.value) : (sel >= 0 ? sel : 0);
                if (active < 0) active = 0;
                mark(true);
            }

            function mark(scroll) {
                list.querySelectorAll(".mvp-item").forEach((el) => el.classList.toggle("active", Number(el.dataset.i) === active));
                const el = list.querySelector(`.mvp-item[data-i="${active}"]`);
                if (el && scroll) el.scrollIntoView({ block: "nearest" });
            }

            function close() {
                pop.remove();
                document.removeEventListener("pointerdown", outside, true);
                window.removeEventListener("resize", place);
                window.removeEventListener("scroll", onScroll, true);
                btn.setAttribute("aria-expanded", "false");
                if (openPicker && openPicker.pop === pop) openPicker = null;
            }
            function outside(e) { if (!pop.contains(e.target) && !wrap.contains(e.target)) close(); }
            function onScroll(e) { if (!pop.contains(e.target)) place(); }

            list.addEventListener("pointerdown", (e) => e.preventDefault());   // giữ focus ở ô tìm
            list.addEventListener("click", (e) => {
                const el = e.target.closest(".mvp-item");
                if (!el) return;
                choose(shown[Number(el.dataset.i)].value);
                close();
                btn.focus();
            });
            input.addEventListener("input", draw);
            input.addEventListener("keydown", (e) => {
                if (e.key === "ArrowDown") { e.preventDefault(); active = Math.min(shown.length - 1, active + 1); mark(true); }
                else if (e.key === "ArrowUp") { e.preventDefault(); active = Math.max(0, active - 1); mark(true); }
                else if (e.key === "Enter") {
                    e.preventDefault();
                    if (shown[active]) { choose(shown[active].value); close(); btn.focus(); }
                } else if (e.key === "Escape") { e.preventDefault(); e.stopPropagation(); close(); btn.focus(); }
                else if (e.key === "Tab") close();
            });

            openPicker = { select, pop, close };
            btn.setAttribute("aria-expanded", "true");
            document.addEventListener("pointerdown", outside, true);
            window.addEventListener("resize", place);
            window.addEventListener("scroll", onScroll, true);
            place();
            input.value = initial;
            draw();
            input.focus();
        }

        render();
    }

    window.MinhVariantPicker = { enhance, option, label };
})();
