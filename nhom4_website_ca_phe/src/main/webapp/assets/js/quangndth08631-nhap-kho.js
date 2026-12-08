const API_BASE = '../../api/purchase-invoices';
let currentDetailId = null;
let currentDetailSupplierId = null;
let currentDetailStatus = 'DRAFT';
let html5QrScanner = null;

document.addEventListener('DOMContentLoaded', async () => {
    document.getElementById('cInvoiceDate').valueAsDate = new Date();
    await loadLookups();
    await loadInvoices();
    document.getElementById('lotSearch')?.addEventListener('keydown', e => { if (e.key === 'Enter') loadLots(); });
    // Mở thẳng tab Quản lý lô (link từ trang Quét ảnh AI: nhap-kho.html#lots)
    if (location.hash === '#lots') switchTab('tab-lots', document.querySelectorAll('.tab-btn')[1]);
});

function switchTab(panelId, btn) {
    document.querySelectorAll('.tab-panel').forEach(p => p.classList.remove('active'));
    document.querySelectorAll('.tab-btn').forEach(b => b.classList.remove('active'));
    document.getElementById(panelId).classList.add('active');
    btn.classList.add('active');
    if (panelId === 'tab-lots') loadLots();
    if (panelId === 'tab-mappings') loadMappings();
}

async function loadLookups() {
    const res = await fetch(`${API_BASE}/lookups`);
    const data = await res.json();
    const supOpts = data.suppliers.map(s => `<option value="${s.id}">${s.name}</option>`).join('');
    document.getElementById('filterSupplier').innerHTML = `<option value="ALL">Tất cả Nhà cung cấp</option>` + supOpts;
    document.getElementById('cSupplierId').innerHTML = supOpts;
    document.getElementById('mapSupplierId').innerHTML = supOpts;

    const pkgOpts = data.packages.map(p => `<option value="${p.id}">${p.label}</option>`).join('');
    document.getElementById('linePackageId').innerHTML = pkgOpts;
    document.getElementById('mapPackageId').innerHTML = pkgOpts;
}

async function loadInvoices() {
    const params = new URLSearchParams({
        status: document.getElementById('filterStatus').value,
        q: document.getElementById('qSearch').value,
        supplierId: document.getElementById('filterSupplier').value,
        fromDate: document.getElementById('filterFrom').value,
        toDate: document.getElementById('filterTo').value
    });
    const res = await fetch(`${API_BASE}?${params}`);
    const data = await res.json();
    document.getElementById('invoiceTableBody').innerHTML = data.map(inv => `
        <tr>
            <td><strong>${inv.invoiceNo}</strong></td>
            <td>${inv.lookupCode || '-'}</td>
            <td>${inv.supplierName}</td>
            <td>${inv.invoiceDate}</td>
            <td>${METHOD_LABEL[inv.inputMethod] || inv.inputMethod}</td>
            <td>${Number(inv.totalAmount).toLocaleString('vi-VN')} đ</td>
            <td><span class="badge badge-${inv.status}">${inv.status}</span></td>
            <td>
                <button class="btn" onclick="openDetailModal(${inv.id}, ${inv.supplierId}, '${inv.status}')">Chi tiết</button>
                ${inv.status === 'DRAFT' ? `
                    <button class="btn btn-success" onclick="confirmInvoice(${inv.id})">Xác nhận</button>
                    <button class="btn btn-danger" onclick="cancelInvoice(${inv.id})">Hủy</button>
                ` : ''}
            </td>
        </tr>
    `).join('');
}

// --- QUÉT QR ---
function openQrModal() {
    document.getElementById('qrModal').style.display = 'flex';
    document.getElementById('qrResultText').innerText = 'Đang mở camera...';
    html5QrScanner = new Html5Qrcode("qrReader");
    html5QrScanner.start(
        { facingMode: "environment" },
        { fps: 10, qrbox: 250 },
        (decodedText) => {
            document.getElementById('qrResultText').innerText = 'Đã quét: ' + decodedText;
            closeQrModal();
            openCreateModal();
            document.getElementById('cInputMethod').value = 'QR';
            const parts = decodedText.split('|');
            document.getElementById('cInvoiceNo').value = parts[0] || decodedText;
            if (parts[1]) document.getElementById('cLookupCode').value = parts[1];
            previewInvoice();
        }
    ).catch(err => {
        document.getElementById('qrResultText').innerText = 'Không truy cập được camera: ' + err;
    });
}

function closeQrModal() {
    if (html5QrScanner) {
        html5QrScanner.stop().catch(() => {});
        html5QrScanner = null;
    }
    document.getElementById('qrModal').style.display = 'none';
}

// --- TẠO PHIẾU, KIỂM TRA TRÙNG, XEM TRƯỚC ---
function openCreateModal() { document.getElementById('createModal').style.display = 'flex'; }
function closeModal(id) { document.getElementById(id).style.display = 'none'; }

async function checkDuplicate() {
    const supplierId = document.getElementById('cSupplierId').value;
    const invoiceNo = document.getElementById('cInvoiceNo').value;
    if (!invoiceNo) return cmsToast('Vui lòng nhập số hóa đơn!', 'warn');
    const res = await fetch(`${API_BASE}/check-duplicate?supplierId=${supplierId}&invoiceNo=${encodeURIComponent(invoiceNo)}`);
    const data = await res.json();
    cmsToast(data.duplicate ? 'Số hóa đơn này đã tồn tại!' : 'Hợp lệ: chưa có hóa đơn trùng.', data.duplicate ? 'error' : 'ok');
}

function previewInvoice() {
    const sup = document.getElementById('cSupplierId').selectedOptions[0]?.text || '';
    const inv = document.getElementById('cInvoiceNo').value;
    const lkp = document.getElementById('cLookupCode').value;
    const dt = document.getElementById('cInvoiceDate').value;
    const mth = document.getElementById('cInputMethod').value;
    document.getElementById('previewContent').innerText =
        `NCC: ${sup} | Số HĐ: ${inv} | Mã tra cứu: ${lkp || 'Không'} | Ngày: ${dt} | Phương thức: ${mth}`;
}

async function submitCreateInvoice() {
    const params = new URLSearchParams({
        supplierId: document.getElementById('cSupplierId').value,
        invoiceNo: document.getElementById('cInvoiceNo').value,
        lookupCode: document.getElementById('cLookupCode').value,
        invoiceDate: document.getElementById('cInvoiceDate').value,
        inputMethod: document.getElementById('cInputMethod').value
    });
    const res = await fetch(`${API_BASE}/create`, { method: 'POST', body: params });
    const data = await res.json();
    if (data.success) {
        closeModal('createModal');
        await loadInvoices();
        openDetailModal(data.id, document.getElementById('cSupplierId').value, 'DRAFT');
    } else {
        cmsToast('Lỗi: ' + data.error, 'error');
    }
}

// --- CHI TIẾT PHIẾU: AUTO-MATCH, TẠO SẢN PHẨM NHÁP, THÊM/SỬA/XÓA DÒNG ---
async function openDetailModal(id, supplierId, status) {
    currentDetailId = id;
    currentDetailSupplierId = supplierId;
    currentDetailStatus = status;
    document.getElementById('detailInvoiceId').innerText = id;
    document.getElementById('draftTools').style.display = (status === 'DRAFT') ? 'block' : 'none';
    document.getElementById('detailModal').style.display = 'flex';
    await loadInvoiceLines();
}

async function autoMatchLine() {
    const code = document.getElementById('lineSupCode').value;
    if (!code) return cmsToast('Nhập mã hàng NCC trước!', 'warn');
    const res = await fetch(`${API_BASE}/auto-match?supplierId=${currentDetailSupplierId}&itemCode=${encodeURIComponent(code)}`);
    const data = await res.json();
    if (data.matched) {
        document.getElementById('linePackageId').value = data.packageId;
        cmsToast(`Đã khớp tự động với SKU: ${data.sku} (${data.variantName})`);
    } else {
        cmsToast('Chưa có ánh xạ cho mã này. Bạn có thể chọn SKU thủ công hoặc bấm "Tạo sản phẩm nháp".', 'warn');
    }
}

async function createDraftVariant() {
    const itemName = document.getElementById('lineSupName').value;
    const weightG = document.getElementById('draftWeightG').value;
    if (!itemName) return cmsToast('Nhập tên hàng NCC để tạo sản phẩm nháp!', 'warn');
    const res = await fetch(`${API_BASE}/create-draft-variant`, {
        method: 'POST',
        body: new URLSearchParams({ itemName, weightG })
    });
    const data = await res.json();
    if (data.success) {
        await loadLookups();
        document.getElementById('linePackageId').value = data.packageId;
        cmsToast('Đã tạo sản phẩm nháp (DRAFT) và chọn sẵn!');
    } else {
        cmsToast('Lỗi: ' + data.error, 'error');
    }
}

async function loadInvoiceLines() {
    const res = await fetch(`${API_BASE}/detail?id=${currentDetailId}`);
    const lines = await res.json();
    document.getElementById('detailLinesBody').innerHTML = lines.map(l => `
        <tr>
            <td>${l.sku}</td>
            <td>${l.variantName}</td>
            <td>${l.lotCode}</td>
            <td><input type="date" id="r_${l.lineId}" value="${l.roastDate}" ${currentDetailStatus !== 'DRAFT' ? 'disabled' : ''}></td>
            <td><input type="date" id="e_${l.lineId}" value="${l.expiryDate}" ${currentDetailStatus !== 'DRAFT' ? 'disabled' : ''}></td>
            <td><input type="number" id="q_${l.lineId}" value="${l.quantity}" style="width:70px;" ${currentDetailStatus !== 'DRAFT' ? 'disabled' : ''}></td>
            <td><input type="number" id="c_${l.lineId}" value="${l.unitCost}" style="width:100px;" ${currentDetailStatus !== 'DRAFT' ? 'disabled' : ''}></td>
            <td>
                ${currentDetailStatus === 'DRAFT' ? `
                    <button class="btn btn-primary" onclick="updateLine(${l.lineId})">Lưu</button>
                    <button class="btn btn-danger" onclick="deleteLine(${l.lineId})">Xóa</button>
                ` : '-'}
            </td>
        </tr>
    `).join('');
}

async function submitAddLine() {
    const params = new URLSearchParams({
        purchaseInvoiceId: currentDetailId,
        packageId: document.getElementById('linePackageId').value,
        supplierItemCode: document.getElementById('lineSupCode').value,
        supplierItemName: document.getElementById('lineSupName').value,
        lotCode: document.getElementById('lineLotCode').value,
        quantity: document.getElementById('lineQty').value,
        unitCost: document.getElementById('lineUnitCost').value,
        roastDate: document.getElementById('lineRoastDate').value,
        expiryDate: document.getElementById('lineExpiryDate').value
    });
    const res = await fetch(`${API_BASE}/add-line`, { method: 'POST', body: params });
    const data = await res.json();
    if (data.success) {
        await loadInvoiceLines();
        loadInvoices();
    } else cmsToast('Lỗi: ' + data.error, 'error');
}

async function updateLine(lineId) {
    const params = new URLSearchParams({
        lineId,
        quantity: document.getElementById(`q_${lineId}`).value,
        unitCost: document.getElementById(`c_${lineId}`).value,
        roastDate: document.getElementById(`r_${lineId}`).value,
        expiryDate: document.getElementById(`e_${lineId}`).value
    });
    const res = await fetch(`${API_BASE}/update-line`, { method: 'POST', body: params });
    const data = await res.json();
    if (data.success) { cmsToast('Đã cập nhật dòng hàng!'); loadInvoices(); }
    else cmsToast('Lỗi: ' + data.error, 'error');
}

async function deleteLine(lineId) {
    if (!(await cmsConfirm('Xóa dòng hàng này?', { okText: 'Xóa', danger: true }))) return;
    const res = await fetch(`${API_BASE}/delete-line`, { method: 'POST', body: new URLSearchParams({ lineId }) });
    const data = await res.json();
    if (data.success) { await loadInvoiceLines(); loadInvoices(); }
    else cmsToast('Lỗi: ' + data.error, 'error');
}

async function confirmInvoice(id) {
    if (!(await cmsConfirm('Xác nhận nhập kho phiếu này?\nSau khi xác nhận, hàng được cộng vào tồn kho và không sửa được nữa.', { okText: 'Xác nhận nhập kho' }))) return;
    const res = await fetch(`${API_BASE}/confirm`, { method: 'POST', body: new URLSearchParams({ id }) });
    const data = await res.json();
    if (data.success) { cmsToast(data.message); loadInvoices(); }
    else cmsToast('Lỗi: ' + data.error, 'error');
}

async function cancelInvoice(id) {
    if (!(await cmsConfirm('Hủy phiếu nhập nháp này?', { okText: 'Hủy phiếu', danger: true }))) return;
    const res = await fetch(`${API_BASE}/cancel`, { method: 'POST', body: new URLSearchParams({ id }) });
    const data = await res.json();
    if (data.success) loadInvoices();
    else cmsToast('Lỗi: ' + data.error, 'error');
}

// --- TAB 2: QUẢN LÝ LÔ HÀNG ---
// Mã Lô | Tên Lô (tên hàng trên HĐ NCC) | SL nhập | Giá nhập | Thời gian nhập; bấm lô -> ảnh HĐ + chi tiết
function escHtml(s) {
    return String(s ?? '').replace(/[&<>"']/g, m => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[m]));
}
const vnd = n => Number(n || 0).toLocaleString('vi-VN') + ' đ';
const METHOD_LABEL = { AI: 'Quét ảnh AI', QR: 'Quét QR', LOOKUP: 'Mã tra cứu', MANUAL: 'Nhập tay', OPENING: 'Tồn đầu kỳ' };

async function loadLots() {
    const q = (document.getElementById('lotSearch')?.value || '').trim();
    const res = await fetch(`${API_BASE}/lot-list${q ? '?q=' + encodeURIComponent(q) : ''}`);
    const lots = await res.json();
    const body = document.getElementById('lotTableBody');
    if (!Array.isArray(lots) || !lots.length) {
        body.innerHTML = '<tr><td colspan="5" style="text-align:center;color:#9ca3af;">Chưa có lô nào</td></tr>';
        return;
    }
    body.innerHTML = lots.map(l => `
        <tr onclick="openLotDetail(${l.lotId})">
            <td><strong>${escHtml(l.lotCode)}</strong>${l.status === 'DRAFT' ? ' <span class="badge badge-DRAFT">Nháp</span>' : ''}</td>
            <td>${escHtml(l.lotName)}</td>
            <td style="text-align:right;">${l.quantity}</td>
            <td style="text-align:right;">${vnd(l.unitCost)}</td>
            <td>${escHtml(l.importedAt)}</td>
        </tr>`).join('');
}

async function openLotDetail(lotId) {
    const res = await fetch(`${API_BASE}/lot-detail?id=${lotId}`);
    const d = await res.json();
    if (!res.ok || d.error) { cmsToast('Lỗi: ' + (d.error || 'không tải được lô'), 'error'); return; }
    document.getElementById('lotModalCode').textContent = d.lotCode;
    document.getElementById('lotImageBox').innerHTML = d.imageUrl
        ? `<a href="${escHtml(d.imageUrl)}" target="_blank" rel="noopener"><img src="${escHtml(d.imageUrl)}" alt="Ảnh hóa đơn ${escHtml(d.invoiceNo)}"></a>`
        : '<div class="empty"><i class="bi bi-receipt"></i><br>Phiếu nhập này không có ảnh hóa đơn<br>(chỉ phiếu tạo bằng Quét ảnh AI mới lưu ảnh)</div>';
    const row = (k, v) => `<tr><td>${k}</td><td>${v}</td></tr>`;
    document.getElementById('lotInfoBox').innerHTML = `
        <div class="info-section">Thông tin lô</div>
        <table class="info-table">
            ${row('Mã lô', `<strong>${escHtml(d.lotCode)}</strong>`)}
            ${row('Tên lô', escHtml(d.lotName))}
            ${row('Biến thể', `${escHtml(d.variantName)} <span style="color:#9ca3af">(${escHtml(d.variantCode)})</span>`)}
            ${row('Khối lượng', d.weightG ? d.weightG + ' g' : '—')}
            ${row('SL nhập', d.quantity)}
            ${row('Tồn hiện tại', d.onHand)}
            ${row('Giá nhập', vnd(d.unitCost))}
            ${row('Thành tiền', vnd(d.unitCost * d.quantity))}
            ${row('Giá bán', d.salePrice != null ? vnd(d.salePrice) : '<span style="color:#b54708">Chưa đặt giá</span>')}
            ${row('Thời gian nhập', escHtml(d.importedAt))}
            ${row('Ngày rang', `<input type="date" id="lot_r_${d.lotId}" value="${escHtml(d.roastDate)}">`)}
            ${row('Hạn sử dụng', `<input type="date" id="lot_e_${d.lotId}" value="${escHtml(d.expiryDate)}">
                <button class="btn btn-primary" style="margin-left:6px;" onclick="saveLotDates(${d.lotId})">Lưu ngày</button>`)}
        </table>
        <div class="info-section">Phiếu nhập</div>
        <table class="info-table">
            ${row('Số hóa đơn', escHtml(d.invoiceNo))}
            ${row('Ngày hóa đơn', escHtml(d.invoiceDate))}
            ${row('Phương thức', escHtml(METHOD_LABEL[d.inputMethod] || d.inputMethod))}
            ${row('Trạng thái', `<span class="badge badge-${escHtml(d.status)}">${escHtml(d.status)}</span>`)}
            ${row('Nhà cung cấp', escHtml(d.supplierName))}
            ${row('Địa chỉ NCC', escHtml(d.supplierAddress) || '—')}
            ${row('SĐT NCC', escHtml(d.supplierPhone) || '—')}
        </table>`;
    document.getElementById('lotModal').style.display = 'flex';
}

async function saveLotDates(lotId) {
    const roastDate = document.getElementById(`lot_r_${lotId}`).value;
    const expiryDate = document.getElementById(`lot_e_${lotId}`).value;
    if (!expiryDate) { cmsToast('Hạn sử dụng không được trống', 'error'); return; }
    if (roastDate && roastDate > expiryDate) { cmsToast('Ngày rang phải trước hạn sử dụng', 'error'); return; }
    await fetch(`${API_BASE}/lots/update-roast`, { method: 'POST', body: new URLSearchParams({ lotId, roastDate }) });
    const res = await fetch(`${API_BASE}/lots/update-expiry`, { method: 'POST', body: new URLSearchParams({ lotId, expiryDate }) });
    const data = await res.json();
    if (data.success) cmsToast('Đã cập nhật ngày rang & hạn sử dụng lô!');
    else cmsToast('Lỗi: ' + data.error, 'error');
}

// --- TAB 3: ÁNH XẠ MÃ HÀNG NCC ---
async function loadMappings() {
    const res = await fetch(`${API_BASE}/mappings`);
    const rows = await res.json();
    document.getElementById('mappingTableBody').innerHTML = rows.map(m => `
        <tr>
            <td>${m.supplierName}</td>
            <td><strong>${m.supplierItemCode}</strong></td>
            <td>${m.sku} - ${m.variantName}</td>
            <td>
                <button class="btn" onclick="editMapping(${m.mappingId}, ${m.supplierId}, '${m.supplierItemCode}', ${m.packageId})">Sửa</button>
                <button class="btn btn-danger" onclick="deleteMapping(${m.mappingId})">Xóa</button>
            </td>
        </tr>
    `).join('');
}

function editMapping(id, supId, code, pkgId) {
    document.getElementById('editMappingId').value = id;
    document.getElementById('mapSupplierId').value = supId;
    document.getElementById('mapItemCode').value = code;
    document.getElementById('mapPackageId').value = pkgId;
}

function resetMappingForm() {
    document.getElementById('editMappingId').value = '';
    document.getElementById('mapItemCode').value = '';
}

async function saveMapping() {
    const params = new URLSearchParams({
        mappingId: document.getElementById('editMappingId').value,
        supplierId: document.getElementById('mapSupplierId').value,
        supplierItemCode: document.getElementById('mapItemCode').value,
        packageId: document.getElementById('mapPackageId').value
    });
    const res = await fetch(`${API_BASE}/mappings/save`, { method: 'POST', body: params });
    const data = await res.json();
    if (data.success) { resetMappingForm(); loadMappings(); }
    else cmsToast('Lỗi: ' + data.error, 'error');
}

async function deleteMapping(mappingId) {
    if (!(await cmsConfirm('Xóa ánh xạ mã hàng NCC này?', { okText: 'Xóa', danger: true }))) return;
    await fetch(`${API_BASE}/mappings/delete`, { method: 'POST', body: new URLSearchParams({ mappingId }) });
    loadMappings();
}