// --- BÁO CÁO & THỐNG KÊ (UC: báo cáo theo ngày/khoảng/nhóm) ---
const REPORT_API = '../../api/reports';
let currentEndpoint = 'revenue-day';
let currentTitle = 'Doanh thu theo ngày';
let currentRows = [];
let currentChartEndpoint = 'revenue-day';
let regionChartInstance = null;
let nearExpiryChartInstance = null;
let revenueTrendChartInstance = null;

document.addEventListener('DOMContentLoaded', () => {
    const from = document.getElementById('rFrom');
    const to = document.getElementById('rTo');

    if (from && to) {
        const today = new Date();
        const fmtDate = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
        from.value = fmtDate(new Date(today.getFullYear(), today.getMonth(), 1));
        to.value = fmtDate(today);
        refreshAllReports();
    } else {
        loadSimpleReport();
    }
});

async function refreshAllReports() {
    await loadSummary();
    if (document.getElementById('reportTable')) {
        await loadReportTab(currentEndpoint, currentTitle);
    }
    if (document.getElementById('regionTableBody')) {
        await loadSimpleTablesAndCharts();
    }
}
window.refreshAllReports = refreshAllReports;

async function loadSummary() {
    try {
        const data = await fetchJson('/summary' + getDateQuery());
        setText('kpiToday', fmtMoney(data.incomeToday));
        setText('kpiRevPeriod', fmtMoney(data.revenuePeriod));
        setText('kpiExpLoss', fmtMoney((data.expensePeriod || 0) + (data.disposalLoss || 0)));
        setText('kpiProfit', fmtMoney(data.profit));
        setText('kpiIncomeToday', fmtMoney(data.incomeToday));
        setText('kpiPurchaseMonth', fmtMoney(data.expensePeriod));
        setText('kpiNearExpiry', `${data.nearExpiryCount || 0} lô`);
        setText('badgeNearExp', data.nearExpiryCount || 0);
    } catch (error) {
        console.error('Không tải được tổng quan báo cáo:', error);
    }
}

async function loadSimpleReport() {
    await loadSummary();
    await loadSimpleTablesAndCharts();
}

async function loadSimpleTablesAndCharts() {
    try {
        const regions = await fetchJson('/by-region');
        renderTwoColumnTable('regionTableBody', regions);

        const nearExpiry = await fetchJson('/near-expiry');
        const expiryBody = document.getElementById('nearExpiryTableBody');
        if (expiryBody) {
            expiryBody.innerHTML = nearExpiry.length
                ? nearExpiry.map(row => `<tr>
                    <td>${escapeHtml(row.lotCode)}</td>
                    <td>${escapeHtml(row.sku)} — ${escapeHtml(row.variantName)}</td>
                    <td>${escapeHtml(row.expiryDate)}</td><td>${row.qty}</td>
                  </tr>`).join('')
                : '<tr><td colspan="4">Không có hàng cận hạn</td></tr>';
        }

        renderSimpleCharts(regions, nearExpiry);
        await loadRevenueTrendChart(currentChartEndpoint);
    } catch (error) {
        console.error('Không tải được bảng báo cáo:', error);
    }
}

function setDatePreset(preset, btn) {
    const fromEl = document.getElementById('rFrom');
    const toEl = document.getElementById('rTo');
    if (!fromEl || !toEl) return;

    if (btn) {
        document.querySelectorAll('.preset-btn').forEach(item => item.classList.remove('active'));
        btn.classList.add('active');
    }

    const fmtDate = (d) => `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    const today = new Date();
    let from = new Date(today);
    let to = new Date(today);

    if (preset === '7d') {
        from.setDate(today.getDate() - 6);
    } else if (preset === 'month') {
        from = new Date(today.getFullYear(), today.getMonth(), 1);
    } else if (preset === 'lastMonth') {
        from = new Date(today.getFullYear(), today.getMonth() - 1, 1);
        to = new Date(today.getFullYear(), today.getMonth(), 0);
    } else if (preset === 'year') {
        from = new Date(today.getFullYear(), 0, 1);
    } else if (preset === 'lastYear') {
        from = new Date(today.getFullYear() - 1, 0, 1);
        to = new Date(today.getFullYear() - 1, 11, 31);
    }

    fromEl.value = fmtDate(from);
    toEl.value = fmtDate(to);
    refreshAllReports();
}
window.setDatePreset = setDatePreset;

function renderTwoColumnTable(bodyId, rows) {
    const body = document.getElementById(bodyId);
    if (!body) return;
    body.innerHTML = rows.length
        ? rows.map(row => `<tr><td>${escapeHtml(row.label)}</td><td>${fmtMoney(row.value)}</td></tr>`).join('')
        : '<tr><td colspan="2">Chưa có dữ liệu</td></tr>';
}

async function loadReportTab(endpoint, title, btn) {
    currentEndpoint = endpoint;
    currentTitle = title;

    if (btn) {
        document.querySelectorAll('.tab-btn').forEach(item => item.classList.remove('active'));
        btn.classList.add('active');
    }

    setText('reportTableTitle', title);

    try {
        const query = endpoint === 'revenue-month' ? '' : getDateQuery();
        currentRows = await fetchJson(`/${endpoint}${query}`);
        renderReportTable(endpoint, currentRows);
    } catch (error) {
        console.error(`Không tải được báo cáo ${title}:`, error);
        setTableMessage('Không thể tải dữ liệu báo cáo');
    }
}
window.loadReportTab = loadReportTab;

function renderReportTable(endpoint, rows) {
    const thead = document.getElementById('reportThead');
    const tbody = document.getElementById('reportTbody');
    if (!thead || !tbody) return;

    if (endpoint === 'best-selling') {
        thead.innerHTML = '<tr><th>SKU</th><th>Tên sản phẩm</th><th>Số lượng bán</th><th>Doanh thu</th></tr>';
        tbody.innerHTML = rows.map(row => `<tr><td>${escapeHtml(row.sku)}</td><td>${escapeHtml(row.name)}</td><td>${row.qty}</td><td>${fmtMoney(row.revenue)}</td></tr>`).join('');
    } else if (endpoint === 'inventory') {
        thead.innerHTML = '<tr><th>SKU</th><th>Tên sản phẩm</th><th>Tồn hiện tại</th><th>Mức tối thiểu</th><th>Cảnh báo</th></tr>';
        tbody.innerHTML = rows.map(row => `<tr><td>${escapeHtml(row.sku)}</td><td>${escapeHtml(row.variantName)}</td><td>${row.qty}</td><td>${row.minStock}</td><td>${row.lowStock ? 'Tồn thấp' : 'Ổn định'}</td></tr>`).join('');
    } else if (endpoint === 'near-expiry') {
        thead.innerHTML = '<tr><th>Mã lô</th><th>SKU</th><th>Tên sản phẩm</th><th>Hạn sử dụng</th><th>Tồn</th></tr>';
        tbody.innerHTML = rows.map(row => `<tr><td>${escapeHtml(row.lotCode)}</td><td>${escapeHtml(row.sku)}</td><td>${escapeHtml(row.variantName)}</td><td>${escapeHtml(row.expiryDate)}</td><td>${row.qty}</td></tr>`).join('');
    } else {
        thead.innerHTML = '<tr><th>Hạng mục / Thời gian</th><th>Số tiền (đ)</th></tr>';
        tbody.innerHTML = rows.map(row => `<tr><td>${escapeHtml(row.label)}</td><td>${fmtMoney(row.value)}</td></tr>`).join('');
    }

    if (!rows.length) tbody.innerHTML = '<tr><td colspan="5">Không có dữ liệu trong khoảng thời gian này</td></tr>';
}

function renderSimpleCharts(regions = [], nearExpiry = []) {
    if (!window.Chart) {
        console.error('Chart.js chưa được tải (window.Chart không tồn tại).');
        return;
    }

    const regionCtx = document.getElementById('regionRevenueChart');
    if (regionCtx) {
        if (regionChartInstance) regionChartInstance.destroy();
        regionChartInstance = new Chart(regionCtx, {
            type: 'bar',
            data: {
                labels: regions.map(row => row.label || 'Khác'),
                datasets: [{
                    label: 'Doanh thu (VNĐ)',
                    data: regions.map(row => Number(row.value || 0)),
                    backgroundColor: '#6f4e37',
                    borderRadius: 6
                }]
            },
            options: {
                responsive: true,
                maintainAspectRatio: false,
                plugins: {
                    legend: { display: false },
                    tooltip: {
                        callbacks: {
                            label: (ctx) => ' ' + fmtMoney(ctx.raw)
                        }
                    }
                },
                scales: {
                    y: {
                        beginAtZero: true,
                        ticks: {
                            callback: (val) => new Intl.NumberFormat('vi-VN', { notation: 'compact' }).format(val)
                        }
                    }
                }
            }
        });
    }

    const expiryCtx = document.getElementById('nearExpiryChart');
    if (expiryCtx) {
        if (nearExpiryChartInstance) nearExpiryChartInstance.destroy();
        nearExpiryChartInstance = new Chart(expiryCtx, {
            type: 'bar',
            data: {
                labels: nearExpiry.map(row => `${row.lotCode} (${row.sku})`),
                datasets: [{
                    label: 'Số lượng tồn',
                    data: nearExpiry.map(row => Number(row.qty || 0)),
                    backgroundColor: '#dc2626',
                    borderRadius: 6
                }]
            },
            options: {
                indexAxis: 'y',
                responsive: true,
                maintainAspectRatio: false,
                plugins: {
                    legend: { display: false },
                    tooltip: {
                        callbacks: {
                            afterLabel: (ctx) => {
                                const item = nearExpiry[ctx.dataIndex];
                                return item ? ` ${item.variantName} • HSD: ${item.expiryDate}` : '';
                            }
                        }
                    }
                },
                scales: {
                    x: { beginAtZero: true }
                }
            }
        });
    }
}

async function loadRevenueTrendChart(endpoint = 'revenue-day', btn = null) {
    currentChartEndpoint = endpoint;
    if (!window.Chart) return;
    const ctx = document.getElementById('revenueTrendChart');
    if (!ctx) return;

    if (btn) {
        document.querySelectorAll('.chart-tab-btn').forEach(item => item.classList.remove('active'));
        btn.classList.add('active');
    }

    try {
        let rows = [];
        if (endpoint === 'revenue-year') {
            const monthlyRows = await fetchJson('/revenue-month');
            const yearMap = new Map();
            const fallbackYear = String(new Date().getFullYear());

            monthlyRows.forEach(row => {
                const match = String(row.label || '').match(/\b(20\d{2})\b/);
                const year = match ? match[1] : fallbackYear;
                yearMap.set(year, (yearMap.get(year) || 0) + Number(row.value || 0));
            });

            rows = Array.from(yearMap.entries())
                .sort((a, b) => a[0].localeCompare(b[0]))
                .map(([label, value]) => ({ label: `Năm ${label}`, value }));
        } else {
            const query = endpoint === 'revenue-month' ? '' : getDateQuery();
            rows = await fetchJson(`/${endpoint}${query}`);
        }

        if (revenueTrendChartInstance) revenueTrendChartInstance.destroy();

        const isYear = endpoint === 'revenue-year';
        revenueTrendChartInstance = new Chart(ctx, {
            type: isYear ? 'bar' : 'line',
            data: {
                labels: rows.map(row => row.label || ''),
                datasets: [{
                    label: 'Doanh thu (VNĐ)',
                    data: rows.map(row => Number(row.value || 0)),
                    borderColor: '#6f4e37',
                    backgroundColor: isYear ? '#6f4e37' : 'rgba(111, 78, 55, 0.12)',
                    borderRadius: isYear ? 6 : 0,
                    fill: !isYear,
                    tension: 0.3,
                    pointRadius: 4,
                    pointBackgroundColor: '#6f4e37'
                }]
            },
            options: {
                responsive: true,
                maintainAspectRatio: false,
                plugins: {
                    legend: { display: false },
                    tooltip: {
                        callbacks: {
                            label: (item) => ' ' + fmtMoney(item.raw)
                        }
                    }
                },
                scales: {
                    y: {
                        beginAtZero: true,
                        ticks: {
                            callback: (val) => new Intl.NumberFormat('vi-VN', { notation: 'compact' }).format(val)
                        }
                    }
                }
            }
        });
    } catch (error) {
        console.error('Không tải được biểu đồ doanh thu:', error);
    }
}
window.loadRevenueTrendChart = loadRevenueTrendChart;

function exportExcel() {
    if (!window.XLSX) {
        alert('Không tải được thư viện XLSX. Kiểm tra kết nối Internet rồi thử lại.');
        return;
    }
    const table = document.getElementById('reportTable');
    if (!table) {
        alert('Giao diện hiện tại chưa hỗ trợ bảng xuất Excel chi tiết.');
        return;
    }
    const workbook = XLSX.utils.table_to_book(table, { sheet: 'BaoCao' });
    XLSX.writeFile(workbook, `${currentEndpoint}_${new Date().toISOString().slice(0, 10)}.xlsx`);
}
window.exportExcel = exportExcel;

async function fetchJson(path) {
    const response = await fetch(`${REPORT_API}${path}`, { cache: 'no-store' });
    if (!response.ok) throw new Error(`HTTP ${response.status}`);
    return response.json();
}

function getDateQuery() {
    const from = document.getElementById('rFrom')?.value || '';
    const to = document.getElementById('rTo')?.value || '';
    const params = new URLSearchParams();
    if (from) params.set('from', from);
    if (to) params.set('to', to);
    return params.size ? `?${params}` : '';
}

function setText(id, text) {
    const element = document.getElementById(id);
    if (element) element.textContent = text;
}

function setTableMessage(message) {
    const tbody = document.getElementById('reportTbody');
    if (tbody) tbody.innerHTML = `<tr><td colspan="5">${escapeHtml(message)}</td></tr>`;
}

function fmtMoney(value) {
    return Number(value || 0).toLocaleString('vi-VN') + ' đ';
}

function escapeHtml(value) {
    return String(value ?? '')
        .replaceAll('&', '&amp;')
        .replaceAll('<', '&lt;')
        .replaceAll('>', '&gt;')
        .replaceAll('"', '&quot;')
        .replaceAll("'", '&#039;');
}