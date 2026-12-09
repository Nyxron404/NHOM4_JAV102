let currentChartEndpoint = 'revenue-day';
let revenueTrendChartInstance = null;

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
    }

    fromEl.value = fmtDate(from);
    toEl.value = fmtDate(to);
    refreshAllReports();
}
window.setDatePreset = setDatePreset;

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
        const query = endpoint === 'revenue-month' ? '' : getDateQuery();
        const rows = await fetchJson(`/${endpoint}${query}`);
        if (revenueTrendChartInstance) revenueTrendChartInstance.destroy();

        revenueTrendChartInstance = new Chart(ctx, {
            type: 'line',
            data: {
                labels: rows.map(row => row.label || ''),
                datasets: [{
                    label: 'Doanh thu (VNĐ)',
                    data: rows.map(row => Number(row.value || 0)),
                    borderColor: '#6f4e37',
                    backgroundColor: 'rgba(111, 78, 55, 0.12)',
                    fill: true,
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