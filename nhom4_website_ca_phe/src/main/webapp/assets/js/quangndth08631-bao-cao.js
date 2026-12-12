// --- TỔNG QUAN (THỐNG KÊ & BÁO CÁO) ---
// Trang: index.html. API: api/reports/* (ReportController).
// Mỗi bảng vẽ bằng renderTable() và được ghi lại trong TABLES để nút "Xuất Excel" xuất đúng số liệu đang xem.
// Chủ (REPORT_VIEW) xem đủ; nhân viên quầy chỉ xem doanh thu hôm nay: API trả full=false,
// các phần tử .rp-full (bộ lọc, tab, biểu đồ xu hướng, nút Xuất Excel) giữ ẩn.

const REPORT_API = new URL('../../api/reports', document.currentScript.src).href;
const TABS = ['ban-hang', 'san-pham', 'kho', 'nhap-hang', 'khach-hang'];
const DIM_NAMES = { region: 'vùng trồng', variety: 'giống', process: 'cách sơ chế', roast: 'mức rang',
                    form: 'dạng nguyên hạt / xay sẵn', grind: 'cỡ xay' };   // 12/12

const state = { full: false, tab: 'ban-hang', group: 'day', by: 'hour', sort: 'revenue', dim: 'region', loaded: {} };
const TABLES = {};
const CHARTS = {};

// ------------------------------------------------------------------ KHỞI ĐỘNG

document.addEventListener('DOMContentLoaded', () => {
    setPreset('month');

    document.querySelectorAll('#presets [data-preset]').forEach(btn =>
        btn.addEventListener('click', () => { setPreset(btn.dataset.preset); refreshAll(); }));
    document.getElementById('btnApply').addEventListener('click', () => {
        document.querySelectorAll('#presets .btn').forEach(b => b.classList.remove('active'));
        refreshAll();
    });

    bindGroup('trendGroup', 'group', loadTrend);
    bindGroup('timeGroup', 'by', loadByTime);
    bindGroup('dimGroup', 'dim', loadDimension);
    document.getElementById('topSort').addEventListener('change', e => { state.sort = e.target.value; loadTopProducts(); });

    document.querySelectorAll('[data-export]').forEach(btn =>
        btn.addEventListener('click', () => exportTable(btn.dataset.export)));
    document.getElementById('btnRevenueBook')?.addEventListener('click', exportRevenueBook);   // 12/12

    window.addEventListener('hashchange', () => showTabFromHash(true));
    refreshAll();
});

function bindGroup(groupId, key, loader) {
    document.querySelectorAll(`#${groupId} .btn`).forEach(btn => btn.addEventListener('click', () => {
        document.querySelectorAll(`#${groupId} .btn`).forEach(b => b.classList.remove('active'));
        btn.classList.add('active');
        state[key] = btn.dataset[key];
        loader();
    }));
}

function setPreset(preset) {
    const today = new Date();
    let from = new Date(today);
    let to = new Date(today);
    if (preset === '7d') from.setDate(today.getDate() - 6);
    else if (preset === 'month') from = new Date(today.getFullYear(), today.getMonth(), 1);
    else if (preset === 'lastMonth') {
        from = new Date(today.getFullYear(), today.getMonth() - 1, 1);
        to = new Date(today.getFullYear(), today.getMonth(), 0);
    } else if (preset === 'year') from = new Date(today.getFullYear(), 0, 1);
    else if (preset === 'lastYear') {
        from = new Date(today.getFullYear() - 1, 0, 1);
        to = new Date(today.getFullYear() - 1, 11, 31);
    }
    document.getElementById('rFrom').value = isoDate(from);
    document.getElementById('rTo').value = isoDate(to);
    document.querySelectorAll('#presets .btn').forEach(b => b.classList.toggle('active', b.dataset.preset === preset));
}

function showTabFromHash(load) {
    const tab = state.full && TABS.includes(location.hash.slice(1)) ? location.hash.slice(1) : 'ban-hang';
    state.tab = tab;
    TABS.forEach(t => { document.getElementById(`tab-${t}`).hidden = t !== tab; });
    document.querySelectorAll('#tabs a').forEach(a => a.classList.toggle('active', a.dataset.tab === tab));
    if (load) loadTab(tab);
}

async function refreshAll() {
    const from = val('rFrom');
    const to = val('rTo');
    if (from && to && from > to) {
        alertBox('Từ ngày phải trước hoặc bằng đến ngày.');
        return;
    }
    state.loaded = {};
    if (!await loadSummary()) return;
    showTabFromHash(false);
    await loadTab(state.tab);
}

/** Bật giao diện đầy đủ cho chủ cửa hàng; nhân viên quầy giữ nguyên bản rút gọn. */
function applyMode(full) {
    state.full = full;
    document.querySelectorAll('.rp-full').forEach(el => { el.hidden = !full; });
}

async function loadTab(tab) {
    if (state.loaded[tab]) return;
    state.loaded[tab] = true;
    try {
        if (tab === 'ban-hang') await Promise.all([state.full ? loadTrend() : null, loadByTime(), loadPayments(), loadTopProducts(), loadReturns(),
                                                   state.full ? loadWrongGrind() : null]);
        else if (tab === 'san-pham') await loadDimension();
        else if (tab === 'kho') await Promise.all([loadStockAge(), loadNearExpiry(), loadStock(), loadDisposals()]);
        else if (tab === 'nhap-hang') await Promise.all([loadSuppliers(), loadPurchases()]);
        else if (tab === 'khach-hang') await Promise.all([loadCustomers(), loadVouchers()]);
    } catch (e) {
        state.loaded[tab] = false;
        console.error('Không tải được báo cáo', e);
        alertBox('Không tải được báo cáo: ' + e.message);
    }
}

// ------------------------------------------------------------------ THẺ SỐ LIỆU

async function loadSummary() {
    const box = document.getElementById('stats');
    try {
        const s = await api('/summary');
        applyMode(s.full === true);
        if (!s.full) {
            renderStaffSummary(s);
            return true;
        }
        const c = s.current, p = s.previous, k = s.stock;
        setText('periodText', `Kỳ ${fmtDate(s.from)} đến ${fmtDate(s.to)}, so với ${fmtDate(s.prevFrom)} đến ${fmtDate(s.prevTo)}`);
        box.innerHTML = [
            stat('bi-cash-coin', 'Doanh thu thuần', money(c.netRevenue),
                delta(c.netRevenue, p.netRevenue) + ` · Hôm nay ${money(s.today.netRevenue)}`),
            stat('bi-graph-up-arrow', 'Lợi nhuận gộp', money(c.grossProfit),
                `Biên lãi ${pct(c.margin)} · ${delta(c.grossProfit, p.grossProfit)}`),
            stat('bi-receipt', 'Số hóa đơn đã thu', num(c.invoices),
                `${delta(c.invoices, p.invoices)} · Trung bình ${money(c.avgInvoice)}`),
            stat('bi-arrow-counterclockwise', 'Hàng khách trả', money(c.returns),
                `${num(c.returnCount)} phiếu đổi trả đã duyệt`),
            stat('bi-box-arrow-in-down', 'Giá vốn hàng bán', money(c.cogs),
                `${num(c.items)} túi bán ra · Giảm giá voucher ${money(c.discounts)}`),
            stat('bi-trash3', 'Lỗ xuất hủy', money(c.disposalLoss), 'Theo giá nhập sau chiết khấu'),
            stat('bi-truck', 'Tiền nhập hàng', money(c.purchases), 'Hóa đơn nhập đã xác nhận trong kỳ'),
            stat('bi-exclamation-triangle', 'Cảnh báo kho', `${num(k.nearExpiryLots)} lô cận hạn`,
                `${num(k.expiredLots)} lô quá hạn · ${num(k.lowStockVariants)} sản phẩm sắp hết · Tồn ${money(k.stockValue)}`,
                k.nearExpiryLots + k.expiredLots + k.lowStockVariants > 0),
        ].join('');
        return true;
    } catch (e) {
        console.error(e);
        applyMode(false);
        document.getElementById('tab-ban-hang').hidden = true;
        setText('periodText', 'Chào mừng bạn quay lại');
        box.innerHTML = `<div class="rp-stat warn"><div class="rp-stat-label">Không xem được số liệu</div><div class="rp-stat-sub">${esc(e.message)}</div></div>`;
        return false;
    }
}

/** Nhân viên quầy: chỉ doanh thu bán hàng của hôm nay. */
function renderStaffSummary(s) {
    const c = s.current;
    setText('periodText', `Hôm nay ${fmtDate(s.from)} · số liệu bán hàng tại quầy`);
    document.getElementById('stats').innerHTML = [
        stat('bi-cash-coin', 'Doanh thu thuần hôm nay', money(c.netRevenue), `Bán ra ${money(c.sales)}`),
        stat('bi-receipt', 'Số hóa đơn đã thu', num(c.invoices), `${num(c.items)} túi bán ra`),
        stat('bi-calculator', 'Trung bình mỗi hóa đơn', money(c.avgInvoice), `Giảm giá voucher ${money(c.discounts)}`),
        stat('bi-arrow-counterclockwise', 'Hàng khách trả hôm nay', money(c.returns), `${num(c.returnCount)} phiếu đổi trả đã duyệt`),
    ].join('');
}

function stat(icon, label, value, sub, warn = false) {
    return `<div class="rp-stat${warn ? ' warn' : ''}">
        <div class="rp-stat-label"><i class="bi ${icon}"></i> ${esc(label)}</div>
        <div class="rp-stat-value">${value}</div>
        <div class="rp-stat-sub">${sub}</div></div>`;
}

function delta(cur, prev) {
    cur = Number(cur || 0); prev = Number(prev || 0);
    if (!prev) return cur ? 'Kỳ trước chưa có số liệu' : 'Bằng kỳ trước';
    const d = (cur - prev) * 100 / Math.abs(prev);
    if (Math.abs(d) < 0.05) return 'Bằng kỳ trước';
    const up = d > 0;
    return `<span class="${up ? 'rp-up' : 'rp-down'}"><i class="bi bi-arrow-${up ? 'up' : 'down'}"></i> ${pct(Math.abs(d))}</span> so với kỳ trước`;
}

// ------------------------------------------------------------------ TAB BÁN HÀNG

async function loadTrend() {
    const rows = await api('/sales-trend', { group: state.group });
    drawChart('chartTrend', {
        type: 'bar',
        data: {
            labels: rows.map(r => r.label),
            datasets: [
                { label: 'Doanh thu thuần', data: rows.map(r => r.revenue), backgroundColor: color('--c-brand'), borderRadius: 4, maxBarThickness: 36, order: 2 },
                { label: 'Lãi trên hàng bán', data: rows.map(r => r.profit), type: 'line', borderColor: color('--c-accent'),
                  backgroundColor: color('--c-accent'), borderWidth: 2, pointRadius: rows.length > 40 ? 0 : 4, tension: 0.2, order: 1 },
            ],
        },
        options: moneyChartOptions({ legend: true }),
    });
}

async function loadByTime() {
    const rows = await api('/sales-by-time', { by: state.by });
    drawChart('chartTime', {
        type: 'bar',
        data: { labels: rows.map(r => r.label),
                datasets: [{ label: 'Doanh thu bán', data: rows.map(r => r.revenue), backgroundColor: color('--c-brand'), borderRadius: 4, maxBarThickness: 28,
                             invoices: rows.map(r => r.invoices) }] },
        options: moneyChartOptions({ extra: (ctx) => `${num(ctx.dataset.invoices[ctx.dataIndex])} hóa đơn` }),
    });
}

async function loadPayments() {
    const rows = await api('/payment-methods');
    renderTable('tblPayment', 'Thanh toan', [
        { key: 'label', label: 'Phương thức' },
        { key: 'times', label: 'Lượt thu', type: 'int', total: true },
        { key: 'charged', label: 'Đã thu', type: 'money', total: true },
        { key: 'refunded', label: 'Đã hoàn', type: 'money', total: true },
        { key: 'net', label: 'Thực thu', type: 'money', total: true },
    ], rows);
}

async function loadTopProducts() {
    const rows = await api('/top-products', { sort: state.sort });
    const cols = [
        { key: '#', label: '#', type: 'rank' },
        { key: 'variantCode', label: 'Mã' },
        { key: 'name', label: 'Sản phẩm' },
        { key: 'qty', label: 'Số túi', type: 'int' },
        { key: 'revenue', label: 'Doanh thu thuần', type: 'money' },
        { key: 'profit', label: 'Tiền lãi', type: 'money' },
        { key: 'margin', label: 'Biên lãi', type: 'pct' },
    ].filter(c => state.full || !['profit', 'margin'].includes(c.key));
    renderTable('tblTop', 'San pham ban chay', cols, rows);
}

async function loadReturns() {
    const rows = await api('/returns');
    renderTable('tblReturns', 'Doi tra', [
        { key: 'label', label: 'Lý do' },
        { key: 'returnCount', label: 'Phiếu trả', type: 'int', total: true },
        { key: 'exchangeCount', label: 'Phiếu đổi', type: 'int', total: true },
        { key: 'qty', label: 'Số túi', type: 'int', total: true },
        { key: 'value', label: 'Giá trị hàng', type: 'money', total: true },
    ], rows, 'Không có phiếu đổi trả nào được duyệt trong kỳ');
}

/** 12/12 Đổi trả sai cỡ xay theo cỡ xay: đo chất lượng tư vấn tại quầy */
async function loadWrongGrind() {
    const rows = await api('/wrong-grind');
    renderTable('tblWrongGrind', 'Sai co xay', [
        { key: 'label', label: 'Cỡ xay' },
        { key: 'soldQty', label: 'Túi đã bán', type: 'int', total: true },
        { key: 'slips', label: 'Phiếu đổi', type: 'int', total: true },
        { key: 'wrongQty', label: 'Túi đổi vì sai cỡ', type: 'int', total: true },
        { key: 'rate', label: 'Tỉ lệ', type: 'custom',
          html: r => `<span class="rp-tag ${r.rate >= 5 ? 'bad' : r.rate > 0 ? 'warn' : 'ok'}">${r.rate}%</span>`,
          raw: r => r.rate + '%' },
    ], rows, 'Chưa bán túi xay sẵn nào trong kỳ');
}

// ------------------------------------------------------------------ TAB SẢN PHẨM

async function loadDimension() {
    const rows = await api('/by-dimension', { dim: state.dim });
    const total = rows.reduce((s, r) => s + Number(r.revenue || 0), 0);
    rows.forEach(r => { r.share = total ? Math.round(r.revenue * 1000 / total) / 10 : 0; });
    setText('dimTitle', 'Chi tiết theo ' + DIM_NAMES[state.dim]);
    drawChart('chartDim', {
        type: 'bar',
        data: { labels: rows.map(r => r.label),
                datasets: [{ label: 'Doanh thu thuần', data: rows.map(r => r.revenue), backgroundColor: color('--c-brand'), borderRadius: 4, maxBarThickness: 28 }] },
        options: moneyChartOptions({ horizontal: true }),
    });
    renderTable('tblDim', 'Theo ' + DIM_NAMES[state.dim], [
        { key: 'label', label: DIM_NAMES[state.dim].replace(/^./, c => c.toUpperCase()) },
        { key: 'qty', label: 'Số túi', type: 'int', total: true },
        { key: 'revenue', label: 'Doanh thu thuần', type: 'money', total: true },
        { key: 'share', label: 'Tỷ trọng', type: 'pct' },
        { key: 'profit', label: 'Tiền lãi', type: 'money', total: true },
        { key: 'margin', label: 'Biên lãi', type: 'pct' },
    ], rows);
}

// ------------------------------------------------------------------ TAB KHO

/** 12/12 Tuổi tồn kho theo độ tươi: nguyên hạt tính từ ngày rang, xay sẵn từ ngày xay */
async function loadStockAge() {
    const rows = await api('/stock-age');
    const TAG = { PEAK: 'ok', GOOD: 'ok', RESTING: 'neutral', NO_DATE: 'neutral', FADING: 'warn', STALE: 'bad' };
    renderTable('tblStockAge', 'Tuoi ton kho', [
        { key: 'form', label: 'Dạng' },
        { key: 'label', label: 'Độ tươi', type: 'custom',
          html: r => `<span class="rp-tag ${TAG[r.freshness] || 'neutral'}">${r.label}</span>`, raw: r => r.label },
        { key: 'lots', label: 'Số lô', type: 'int', total: true },
        { key: 'qty', label: 'Tồn', type: 'int', total: true },
        { key: 'avgAge', label: 'Tuổi trung bình', type: 'int' },
        { key: 'maxAge', label: 'Lâu nhất', type: 'int' },
        { key: 'costValue', label: 'Giá vốn', type: 'money', total: true },
    ], rows, 'Không còn lô nào tồn');
}

async function loadNearExpiry() {
    const rows = await api('/near-expiry');
    renderTable('tblNear', 'Lo can han', [
        { key: 'lotCode', label: 'Mã lô' },
        { key: 'variantCode', label: 'Mã sản phẩm' },
        { key: 'name', label: 'Sản phẩm' },
        { key: 'expiryDate', label: 'Hạn dùng', type: 'date' },
        { key: 'daysLeft', label: 'Tình trạng', type: 'custom',
          html: r => r.daysLeft < 0 ? `<span class="rp-tag bad">Quá hạn ${-r.daysLeft} ngày</span>`
                   : `<span class="rp-tag warn">Còn ${r.daysLeft} ngày</span>`,
          raw: r => r.daysLeft < 0 ? `Quá hạn ${-r.daysLeft} ngày` : `Còn ${r.daysLeft} ngày` },
        { key: 'qty', label: 'Tồn', type: 'int', total: true },
        { key: 'costValue', label: 'Giá vốn', type: 'money', total: true },
    ], rows, 'Không có lô cận hạn hay quá hạn');
}

async function loadStock() {
    const rows = await api('/inventory');
    renderTable('tblStock', 'Ton kho', [
        { key: 'variantCode', label: 'Mã' },
        { key: 'name', label: 'Sản phẩm' },
        { key: 'qty', label: 'Tồn', type: 'int', total: true },
        { key: 'minStock', label: 'Tồn tối thiểu', type: 'int' },
        { key: 'soldQty', label: 'Bán trong kỳ', type: 'int', total: true },
        { key: 'lowStock', label: 'Tình trạng', type: 'custom',
          html: r => r.lowStock ? '<span class="rp-tag bad">Sắp hết</span>'
                   : (r.qty > 0 && !r.soldQty ? '<span class="rp-tag neutral">Chưa bán trong kỳ</span>' : '<span class="rp-tag ok">Đủ hàng</span>'),
          raw: r => r.lowStock ? 'Sắp hết' : (r.qty > 0 && !r.soldQty ? 'Chưa bán trong kỳ' : 'Đủ hàng') },
        { key: 'nearestExpiry', label: 'Hạn gần nhất', type: 'date' },
        { key: 'costValue', label: 'Giá trị vốn', type: 'money', total: true },
        { key: 'retailValue', label: 'Giá trị bán', type: 'money', total: true },
    ], rows);
}

async function loadDisposals() {
    const rows = await api('/disposals');
    renderTable('tblDisposal', 'Xuat huy', [
        { key: 'label', label: 'Lý do' },
        { key: 'countsAsLoss', label: 'Tính lỗ', type: 'custom',
          html: r => r.countsAsLoss ? '<span class="rp-tag bad">Có</span>' : '<span class="rp-tag neutral">Không</span>',
          raw: r => r.countsAsLoss ? 'Có' : 'Không' },
        { key: 'times', label: 'Số lần', type: 'int', total: true },
        { key: 'qty', label: 'Số túi', type: 'int', total: true },
        { key: 'value', label: 'Giá trị vốn', type: 'money', total: true },
    ], rows, 'Không có lần xuất hủy nào trong kỳ');
}

// ------------------------------------------------------------------ TAB NHẬP HÀNG

async function loadSuppliers() {
    const rows = await api('/purchases-by-supplier');
    renderTable('tblSupplier', 'Nhap theo NCC', [
        { key: 'label', label: 'Nhà cung cấp' },
        { key: 'invoices', label: 'Hóa đơn', type: 'int', total: true },
        { key: 'qty', label: 'Số túi nhập', type: 'int', total: true },
        { key: 'amount', label: 'Tiền nhập', type: 'money', total: true },
        { key: 'returned', label: 'Trả nhà cung cấp', type: 'money', total: true },
        { key: 'net', label: 'Còn lại', type: 'money', total: true },
    ], rows, 'Không có hóa đơn nhập nào trong kỳ');
}

async function loadPurchases() {
    const rows = await api('/purchase-invoices');
    renderTable('tblPurchase', 'Hoa don nhap', [
        { key: 'invoiceNo', label: 'Số hóa đơn' },
        { key: 'invoiceDate', label: 'Ngày', type: 'date' },
        { key: 'supplier', label: 'Nhà cung cấp' },
        { key: 'lines', label: 'Số dòng', type: 'int' },
        { key: 'amount', label: 'Tổng tiền', type: 'money', total: true },
    ], rows, 'Không có hóa đơn nhập nào trong kỳ');
}

// ------------------------------------------------------------------ TAB KHÁCH HÀNG & VOUCHER

async function loadCustomers() {
    const data = await api('/customers');
    const t = data.totals;
    const all = Number(t.memberRevenue || 0) + Number(t.guestRevenue || 0);
    document.getElementById('custStats').innerHTML = [
        stat('bi-person-plus', 'Khách đăng ký mới', num(t.newCustomers), 'Tài khoản tạo trong kỳ'),
        stat('bi-person-check', 'Khách thành viên có mua', num(t.activeCustomers), 'Có ít nhất 1 hóa đơn trong kỳ'),
        stat('bi-award', 'Doanh thu từ thành viên', money(t.memberRevenue), all ? `Chiếm ${pct(t.memberRevenue * 100 / all)} doanh thu thuần` : 'Chưa có doanh thu'),
        stat('bi-person', 'Doanh thu khách lẻ', money(t.guestRevenue), 'Hóa đơn không gắn khách'),
    ].join('');

    drawChart('chartTier', {
        type: 'bar',
        data: { labels: data.byTier.map(r => r.label),
                datasets: [{ label: 'Doanh thu thuần', data: data.byTier.map(r => r.revenue), backgroundColor: color('--c-brand'), borderRadius: 4, maxBarThickness: 28 }] },
        options: moneyChartOptions({ horizontal: true }),
    });
    renderTable('tblTier', 'Theo hang', [
        { key: 'label', label: 'Hạng' },
        { key: 'customers', label: 'Số khách', type: 'int' },
        { key: 'invoices', label: 'Hóa đơn', type: 'int', total: true },
        { key: 'revenue', label: 'Doanh thu thuần', type: 'money', total: true },
    ], data.byTier);
    renderTable('tblTopCust', 'Khach mua nhieu', [
        { key: '#', label: '#', type: 'rank' },
        { key: 'name', label: 'Khách hàng' },
        { key: 'phone', label: 'Số điện thoại' },
        { key: 'tier', label: 'Hạng' },
        { key: 'invoices', label: 'Hóa đơn', type: 'int' },
        { key: 'revenue', label: 'Doanh thu thuần', type: 'money' },
    ], data.top, 'Chưa có khách thành viên mua trong kỳ');
}

async function loadVouchers() {
    const rows = await api('/vouchers');
    renderTable('tblVoucher', 'Voucher', [
        { key: 'label', label: 'Chiến dịch' },
        { key: 'issued', label: 'Mã phát ra', type: 'int', total: true },
        { key: 'uses', label: 'Lượt dùng', type: 'int', total: true },
        { key: 'discount', label: 'Tiền giảm', type: 'money', total: true },
        { key: 'orderRevenue', label: 'Doanh thu đơn có mã', type: 'money', total: true },
    ], rows, 'Không có voucher nào được phát hay dùng trong kỳ');
}

// ------------------------------------------------------------------ BẢNG & XUẤT EXCEL

function renderTable(id, sheetName, cols, rows, emptyText = 'Chưa có dữ liệu trong kỳ') {
    TABLES[id] = { sheetName, cols, rows };
    const box = document.getElementById(id);
    const isNum = c => ['int', 'money', 'pct', 'rank'].includes(c.type);
    const head = cols.map(c => `<th class="${isNum(c) ? 'num' : ''}">${esc(c.label)}</th>`).join('');
    if (!rows.length) {
        box.innerHTML = `<table><thead><tr>${head}</tr></thead><tbody><tr><td class="empty" colspan="${cols.length}">${esc(emptyText)}</td></tr></tbody></table>`;
        return;
    }
    const body = rows.map((r, i) => '<tr>' + cols.map(c => {
        const cls = isNum(c) ? `num${c.type === 'money' ? ' money' : ''}` : '';
        return `<td class="${cls}">${cellHtml(c, r, i)}</td>`;
    }).join('') + '</tr>').join('');
    const hasTotal = cols.some(c => c.total);
    const foot = hasTotal ? '<tfoot><tr>' + cols.map((c, i) => {
        if (c.total) return `<td class="num">${fmtValue(c.type, sumCol(rows, c.key))}</td>`;
        return `<td>${i === 0 ? 'Tổng' : ''}</td>`;
    }).join('') + '</tr></tfoot>' : '';
    box.innerHTML = `<table><thead><tr>${head}</tr></thead><tbody>${body}</tbody>${foot}</table>`;
}

function cellHtml(c, r, i) {
    if (c.type === 'rank') return i + 1;
    if (c.type === 'custom') return c.html(r);
    return fmtValue(c.type, r[c.key]);
}

function fmtValue(type, v) {
    if (type === 'money') return money(v);
    if (type === 'int') return num(v);
    if (type === 'pct') return pct(v);
    if (type === 'date') return v ? fmtDate(v) : '';
    return esc(v ?? '');
}

function sumCol(rows, key) {
    return rows.reduce((s, r) => s + Number(r[key] || 0), 0);
}

/** Xuất bảng ra .xlsx: số tiền giữ dạng số để cộng trừ tiếp trong Excel. */
function exportTable(id) {
    const t = TABLES[id];
    if (!t || !state.full) return;
    if (!window.XLSX) {
        alertBox('Không tải được thư viện xuất Excel. Kiểm tra kết nối mạng rồi thử lại.');
        return;
    }
    const aoa = [
        [document.querySelector(`[data-export="${id}"]`)?.closest('.rp-card')?.querySelector('h3')?.textContent || t.sheetName],
        [`Từ ${fmtDate(val('rFrom'))} đến ${fmtDate(val('rTo'))}`],
        [],
        t.cols.map(c => c.label),
        ...t.rows.map((r, i) => t.cols.map(c => {
            if (c.type === 'rank') return i + 1;
            if (c.type === 'custom') return c.raw(r);
            if (['int', 'money', 'pct'].includes(c.type)) return Number(r[c.key] || 0);
            if (c.type === 'date') return r[c.key] ? fmtDate(r[c.key]) : '';
            return r[c.key] ?? '';
        })),
    ];
    if (t.cols.some(c => c.total) && t.rows.length) {
        aoa.push(t.cols.map((c, i) => c.total ? sumCol(t.rows, c.key) : (i === 0 ? 'Tổng' : '')));
    }
    const ws = XLSX.utils.aoa_to_sheet(aoa);
    ws['!cols'] = t.cols.map(c => ({ wch: ['money'].includes(c.type) ? 16 : (c.type === 'int' || c.type === 'pct' || c.type === 'rank' ? 10 : 28) }));
    const wb = XLSX.utils.book_new();
    XLSX.utils.book_append_sheet(wb, ws, t.sheetName.slice(0, 31));
    const slug = t.sheetName.toLowerCase().replace(/[^a-z0-9]+/g, '-');
    XLSX.writeFile(wb, `bao-cao_${slug}_${val('rFrom')}_${val('rTo')}.xlsx`);
}

/**
 * 12/12 Sổ doanh thu theo kỳ đang chọn: sheet 1 theo ngày, sheet 2 từng hóa đơn.
 * Chỉ số liệu bán hàng để chủ lưu sổ, không tính thuế.
 */
async function exportRevenueBook() {
    if (!state.full) return;
    if (!window.XLSX) {
        alertBox('Không tải được thư viện xuất Excel. Kiểm tra kết nối mạng rồi thử lại.');
        return;
    }
    const btn = document.getElementById('btnRevenueBook');
    btn.disabled = true;
    try {
        const data = await api('/revenue-book');
        const period = `Từ ${fmtDate(val('rFrom'))} đến ${fmtDate(val('rTo'))}`;
        const n = v => Number(v || 0);

        const dayCols = ['Ngày', 'Số đơn', 'Tiền hàng', 'Giảm giá', 'Trả hàng', 'Doanh thu thuần',
                         'Thu tiền mặt', 'Thu chuyển khoản', 'Cấn trừ đổi hàng'];
        const dayKeys = ['invoices', 'gross', 'discount', 'returns', 'net', 'cash', 'bank', 'credit'];
        const days = data.days.map(r => [fmtDate(r.date), ...dayKeys.map(k => n(r[k]))]);
        const daySheet = XLSX.utils.aoa_to_sheet([
            ['SỔ DOANH THU BÁN HÀNG'], [period], [],
            dayCols, ...days,
            ['Tổng', ...dayKeys.map(k => sumCol(data.days, k))],
        ]);
        daySheet['!cols'] = [{ wch: 12 }, { wch: 8 }, ...dayKeys.slice(1).map(() => ({ wch: 16 }))];

        const invCols = ['Số hóa đơn', 'Thời gian', 'Khách', 'SĐT', 'Nhân viên', 'Tiền hàng', 'Giảm giá',
                         'Khách trả', 'Đã hoàn trả', 'Thanh toán'];
        const invoices = data.invoices.map(r => [r.invoiceNo, r.time, r.customer, r.phone, r.staff,
                                                 n(r.gross), n(r.discount), n(r.total), n(r.returned), r.methods]);
        const invSheet = XLSX.utils.aoa_to_sheet([
            ['DANH SÁCH HÓA ĐƠN'], [period], [],
            invCols, ...invoices,
            ['Tổng', '', '', '', '', sumCol(data.invoices, 'gross'), sumCol(data.invoices, 'discount'),
             sumCol(data.invoices, 'total'), sumCol(data.invoices, 'returned'), ''],
        ]);
        invSheet['!cols'] = [{ wch: 16 }, { wch: 17 }, { wch: 24 }, { wch: 12 }, { wch: 18 },
                             { wch: 14 }, { wch: 12 }, { wch: 14 }, { wch: 14 }, { wch: 26 }];

        const wb = XLSX.utils.book_new();
        XLSX.utils.book_append_sheet(wb, daySheet, 'Theo ngày');
        XLSX.utils.book_append_sheet(wb, invSheet, 'Hóa đơn');
        XLSX.writeFile(wb, `so-doanh-thu_${val('rFrom')}_${val('rTo')}.xlsx`);
    } catch (e) {
        alertBox(e.message);
    } finally {
        btn.disabled = false;
    }
}

// ------------------------------------------------------------------ BIỂU ĐỒ

function drawChart(canvasId, config) {
    if (!window.Chart) return;
    if (CHARTS[canvasId]) CHARTS[canvasId].destroy();
    CHARTS[canvasId] = new Chart(document.getElementById(canvasId), config);
}

function moneyChartOptions({ legend = false, horizontal = false, extra = null } = {}) {
    const ink = color('--c-ink-2');
    const grid = color('--c-line');
    const valueAxis = {
        beginAtZero: true,
        grid: { color: grid },
        border: { display: false },
        ticks: { color: ink, callback: v => shortMoney(v) },
    };
    const catAxis = { grid: { display: false }, ticks: { color: ink, autoSkip: true, maxRotation: 0 } };
    return {
        responsive: true,
        maintainAspectRatio: false,
        indexAxis: horizontal ? 'y' : 'x',
        interaction: { mode: 'index', intersect: false },
        plugins: {
            legend: { display: legend, reverse: true, position: 'top', align: 'end', labels: { color: ink, usePointStyle: true, boxWidth: 8 } },
            tooltip: {
                callbacks: {
                    label: ctx => `${ctx.dataset.label}: ${money(horizontal ? ctx.parsed.x : ctx.parsed.y)}`,
                    afterLabel: extra || undefined,
                },
            },
        },
        scales: horizontal ? { x: valueAxis, y: catAxis } : { x: catAxis, y: valueAxis },
    };
}

function color(name) {
    return getComputedStyle(document.documentElement).getPropertyValue(name).trim() || '#8B5A2B';
}

// ------------------------------------------------------------------ TIỆN ÍCH

async function api(path, extra = {}) {
    const params = new URLSearchParams({ from: val('rFrom'), to: val('rTo'), ...extra });
    const res = await fetch(`${REPORT_API}${path}?${params}`, { cache: 'no-store' });
    let body = null;
    try { body = await res.json(); } catch (e) { /* không phải JSON */ }
    if (!res.ok) throw new Error((body && body.error) || `Lỗi ${res.status}`);
    return body;
}

function val(id) { return document.getElementById(id)?.value || ''; }
function setText(id, text) { const el = document.getElementById(id); if (el) el.textContent = text; }
function isoDate(d) { return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`; }
function fmtDate(s) { if (!s) return ''; const [y, m, d] = String(s).slice(0, 10).split('-'); return `${d}/${m}/${y}`; }
function money(v) { return Math.round(Number(v || 0)).toLocaleString('vi-VN') + ' đ'; }
function num(v) { return Number(v || 0).toLocaleString('vi-VN'); }
function pct(v) { return Number(v || 0).toLocaleString('vi-VN', { maximumFractionDigits: 1 }) + '%'; }
function shortMoney(v) {
    const a = Math.abs(v);
    if (a >= 1e9) return (v / 1e9).toLocaleString('vi-VN', { maximumFractionDigits: 1 }) + ' tỷ';
    if (a >= 1e6) return (v / 1e6).toLocaleString('vi-VN', { maximumFractionDigits: 1 }) + ' tr';
    if (a >= 1e3) return (v / 1e3).toLocaleString('vi-VN', { maximumFractionDigits: 0 }) + 'k';
    return String(v);
}
function esc(v) {
    return String(v ?? '').replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;').replaceAll("'", '&#039;');
}
function alertBox(msg) {
    if (typeof window.showToast === 'function') window.showToast(msg, 'error');
    else alert(msg);
}
