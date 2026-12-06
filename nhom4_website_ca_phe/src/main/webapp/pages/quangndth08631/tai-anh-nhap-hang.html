<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<%@ taglib prefix="c" uri="jakarta.tags.core" %>
<!DOCTYPE html>
<html lang="vi">
<head>
  <meta charset="UTF-8">
  <title>Quét Nhập Hàng Bằng AI</title>
  <style>
    body { margin: 0; font-family: system-ui, sans-serif; background: #FAF7F2; color: #2C1E16; }
    .top { background: #FFFFFF; border-bottom: 1px solid #EAE2D6; padding: 12px 24px; display: flex; justify-content: space-between; align-items: center; }
    .wrap { max-width: 1260px; margin: 24px auto; padding: 0 20px; display: grid; grid-template-columns: 350px 1fr; gap: 20px; }
    .card { background: #FFFFFF; border: 1px solid #EAE2D6; border-radius: 14px; padding: 18px; }
    .btn { padding: 8px 14px; border-radius: 9px; border: 1px solid #D97706; cursor: pointer; font-weight: 600; font-size: 13px; }
    .btn-primary { background: #D97706; color: #FFFFFF; }
    .btn-outline { background: #FFFFFF; color: #2C1E16; border-color: #EAE2D6; }
    .preview { width: 100%; max-height: 240px; object-fit: contain; margin-top: 12px; border-radius: 10px; border: 1px solid #EAE2D6; display: none; background: #FAF7F2; }
    table { width: 100%; border-collapse: collapse; margin-top: 12px; font-size: 13px; }
    th, td { border-bottom: 1px solid #EAE2D6; padding: 7px 6px; text-align: left; }
    .inp { width: 100%; padding: 6px 8px; border: 1px solid #EAE2D6; border-radius: 7px; box-sizing: border-box; color: #2C1E16; }
    .msg { background: #FEF3C7; border: 1px solid #D97706; padding: 10px 14px; border-radius: 10px; margin-bottom: 12px; font-size: 13px; }
    @media (max-width: 900px) { .wrap { grid-template-columns: 1fr; } }
  </style>
</head>
<body>
  <div class="top">
    <strong>Quét Phiếu Nhập Bằng AI — Kiểm Tra & Xác Nhận</strong>
    <a href="${pageContext.request.contextPath}/index.jsp" style="color:#8B5A2B; text-decoration:none; font-size:13px;">Trang chủ</a>
  </div>

  <div class="wrap">
    <div class="card">
      <h3 style="margin:0 0 10px;">1. Tải ảnh / Chụp ảnh</h3>
      <input type="file" id="imgInput" accept="image/*" capture="environment" style="display:block; margin-bottom:10px;">
      <button type="button" id="btnScan" class="btn btn-primary" style="width:100%;" onclick="scanImage()">Đọc ảnh & điền vào form</button>
      <div id="status" style="margin-top:10px; font-size:13px; color:#8B5A2B;"></div>
      <img id="preview" class="preview" alt="Xem trước ảnh">
    </div>

    <div class="card">
      <c:if test="${not empty confirmMessage}">
        <div class="msg"><c:out value="${confirmMessage}" /></div>
      </c:if>

      <form method="post" action="${pageContext.request.contextPath}/quangndth08631/ai-stock-in" onsubmit="return checkForm()">
        <input type="hidden" name="action" value="confirm">
        <div style="display:flex; justify-content:space-between; align-items:center; gap:10px; flex-wrap:wrap;">
          <h3 style="margin:0;">2. Form nhập hàng (Sửa lại nếu cần rồi mới nhập)</h3>
          <div style="display:flex; gap:8px;">
            <button type="button" class="btn btn-outline" onclick="addRow()">+ Thêm dòng</button>
            <button type="submit" class="btn btn-primary">Xác nhận nhập hàng</button>
          </div>
        </div>

        <div style="margin-top:12px;">
          <label style="font-size:13px; font-weight:600;">Nhà cung cấp:</label>
          <input type="text" name="supplierName" id="supplierName" class="inp" placeholder="AI tự điền hoặc nhập tay...">
        </div>

        <div style="overflow-x:auto;">
          <table>
            <thead>
              <tr>
                <th style="width:32px;"><input type="checkbox" checked onclick="toggleAll(this.checked)"></th>
                <th>Sản phẩm</th>
                <th>Biến thể</th>
                <th>Mã lô</th>
                <th>Ngày rang</th>
                <th>Hạn dùng</th>
                <th style="width:76px;">SL</th>
                <th style="width:105px;">Đơn giá</th>
                <th style="width:38px;">Xóa</th>
              </tr>
            </thead>
            <tbody id="formBody"></tbody>
          </table>
        </div>
      </form>
    </div>
  </div>

  <script>
    const AI_STOCK_IN_URL = "${pageContext.request.contextPath}/quangndth08631/ai-stock-in";
    let idx = 0;
    const imgInput = document.getElementById("imgInput");
    const preview = document.getElementById("preview");

    imgInput.addEventListener("change", () => {
      const f = imgInput.files[0];
      if (!f) return;
      preview.src = URL.createObjectURL(f);
      preview.style.display = "block";
    });

    function esc(s) {
      return String(s || "").replace(/[&<>"']/g, m => ({"&":"&amp;","<":"&lt;",">":"&gt;","\"":"&quot;","'":"&#39;"}[m]));
    }

    function rowTemplate(i, item = {}) {
      return `
        <tr>
          <td><input type="checkbox" class="rowCheck" name="selectedRow" value="${i}" checked></td>
          <td><input type="text" class="inp" name="productName" value="${esc(item.productName)}" placeholder="Tên SP"></td>
          <td><input type="text" class="inp" name="variantName" value="${esc(item.variantName)}" placeholder="Biến thể"></td>
          <td><input type="text" class="inp" name="batchCode" value="${esc(item.batchCode)}" placeholder="Mã lô"></td>
          <td><input type="date" class="inp" name="roastDate" value="${esc(item.roastDate)}"></td>
          <td><input type="date" class="inp" name="expiryDate" value="${esc(item.expiryDate)}"></td>
          <td><input type="number" class="inp" name="quantity" min="1" value="${Number(item.quantity) > 0 ? Number(item.quantity) : 1}"></td>
          <td><input type="number" class="inp" name="unitPrice" min="0" value="${Number(item.unitPrice) >= 0 ? Number(item.unitPrice) : 0}"></td>
          <td><button type="button" class="btn btn-outline" style="padding:4px 8px;" onclick="this.closest('tr').remove()">✕</button></td>
        </tr>
      `;
    }

    function renderFormRows(items) {
      const body = document.getElementById("formBody");
      body.innerHTML = "";
      idx = 0;
      const list = Array.isArray(items) && items.length > 0 ? items : [{}];
      for (const it of list) {
        body.insertAdjacentHTML("beforeend", rowTemplate(idx++, it));
      }
    }

    function addRow() {
      document.getElementById("formBody").insertAdjacentHTML("beforeend", rowTemplate(idx++, {}));
    }

    function toggleAll(checked) {
      document.querySelectorAll(".rowCheck").forEach(c => c.checked = checked);
    }

    function checkForm() {
      const checked = document.querySelectorAll(".rowCheck:checked");
      if (checked.length === 0) {
        alert("Chọn ít nhất 1 dòng đã kiểm tra đúng trước khi xác nhận.");
        return false;
      }
      for (const c of checked) {
        const tr = c.closest("tr");
        const p = tr.querySelector('input[name="productName"]');
        const q = tr.querySelector('input[name="quantity"]');
        if (!p.value.trim()) { alert("Dòng được chọn thiếu tên sản phẩm."); p.focus(); return false; }
        if (Number(q.value) <= 0) { alert("Số lượng phải lớn hơn 0."); q.focus(); return false; }
      }
      return true;
    }

    async function scanImage() {
      const f = imgInput.files[0];
      if (!f) { alert("Chọn hoặc chụp ảnh trước."); return; }
      const btn = document.getElementById("btnScan");
      const st = document.getElementById("status");
      btn.disabled = true;
      st.textContent = "Đang đọc ảnh và điền vào form...";

      const fd = new FormData();
      fd.append("action", "scan");
      fd.append("image", f);

      try {
        const res = await fetch(AI_STOCK_IN_URL, { method: "POST", body: fd });
        const data = await res.json();
        if (!res.ok) { st.textContent = "Lỗi: " + (data.error || "Không đọc được ảnh"); return; }

        const jsonStr = data?.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
        const parsed = JSON.parse(jsonStr);
        if (parsed.supplierName) document.getElementById("supplierName").value = parsed.supplierName;
        renderFormRows(parsed.items || []);
        st.textContent = "Đã điền vào form. Kiểm tra & sửa nếu cần rồi bấm 'Xác nhận nhập hàng'.";
      } catch (e) {
        st.textContent = "Lỗi xử lý kết quả AI. Bạn có thể tự nhập/sửa trực tiếp trên form.";
      } finally {
        btn.disabled = false;
      }
    }

    renderFormRows([{}]);
  </script>
</body>
</html>