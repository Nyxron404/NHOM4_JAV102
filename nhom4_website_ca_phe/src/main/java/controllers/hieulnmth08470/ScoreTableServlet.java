package controllers.hieulnmth08470;

import java.io.IOException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dao.hieulnmth08470.FlavorModifierDAO;
import dao.hieulnmth08470.ScoreRuleDAO;
import jakarta.servlet.annotation.WebServlet;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * 13/12 Bảng điểm tham khảo chung cho các trang Danh mục.
 * <pre>
 * GET  /api/danh-muc/bang-diem -> {"rules":[{ruleId, table, code, min, max, aroma.., note}], "bands":[{bandId, minM, aroma.., note}]}
 * POST /api/danh-muc/bang-diem action=save
 *      rule_&lt;id&gt;_aroma .. rule_&lt;id&gt;_aftertaste, rule_&lt;id&gt;_note, rule_&lt;id&gt;_min, rule_&lt;id&gt;_max (dòng khoảng số)
 *      band_&lt;id&gt;_minM, band_&lt;id&gt;_aroma .. band_&lt;id&gt;_note (bậc độ cao, tính thẳng vào điểm)
 *      Chỉ dòng có gửi lên mới được lưu (mỗi tab lưu riêng).
 * </pre>
 * Quyền CATALOG_MANAGE (AuthFilter, đường dẫn /api/danh-muc).
 */
@WebServlet("/api/danh-muc/bang-diem")
public class ScoreTableServlet extends HttpServlet {

    private final ScoreRuleDAO rules = new ScoreRuleDAO();
    private final FlavorModifierDAO flavor = new FlavorModifierDAO();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        resp.setCharacterEncoding("UTF-8");
        try {
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("rules", rules.all());
            data.put("bands", flavor.bands());
            Json.send(resp, 200, data);
        } catch (SQLException e) {
            e.printStackTrace();
            Json.send(resp, 500, Map.of("ok", false, "message", "Không tải được bảng điểm, vui lòng thử lại"));
        }
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        req.setCharacterEncoding("UTF-8");
        resp.setCharacterEncoding("UTF-8");
        if (!"save".equals(req.getParameter("action"))) {
            Json.send(resp, 400, Map.of("ok", false, "message", "Thao tác không hợp lệ"));
            return;
        }
        Form f = new Form(req);
        Map<String, String> errors = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> ruleRows = readRules(req, f, errors);
            List<Map<String, Object>> bandRows = readBands(req, f, errors);
            f.getErrors().forEach(errors::putIfAbsent);
            if (!errors.isEmpty()) {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("ok", false);
                body.put("message", errors.values().iterator().next());
                body.put("errors", errors);
                Json.send(resp, 400, body);
                return;
            }
            if (!ruleRows.isEmpty()) rules.save(ruleRows);
            if (!bandRows.isEmpty()) flavor.saveBands(bandRows);
            Json.send(resp, 200, Map.of("ok", true, "message", "Đã lưu bảng điểm"));
        } catch (SQLException e) {
            e.printStackTrace();
            Json.send(resp, 500, Map.of("ok", false, "message", "Không lưu được bảng điểm, vui lòng thử lại"));
        }
    }

    /** Dòng bảng điểm có gửi lên; kiểm khoảng số từng dòng và không chồng nhau trong cùng bảng. */
    private List<Map<String, Object>> readRules(HttpServletRequest req, Form f, Map<String, String> errors) throws SQLException {
        List<Map<String, Object>> all = rules.all();
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, List<Map<String, Object>>> ranges = new LinkedHashMap<>();
        for (Map<String, Object> cur : all) {
            int id = (Integer) cur.get("ruleId");
            String p = "rule_" + id + "_";
            boolean isRange = cur.get("code") == null;
            if (!sent(req, p)) {
                // Dòng không gửi lên vẫn dùng để kiểm chồng khoảng với các dòng đã sửa
                if (isRange) ranges.computeIfAbsent((String) cur.get("table"), k -> new ArrayList<>()).add(cur);
                continue;
            }
            Map<String, String> rowErrors = new LinkedHashMap<>();
            Map<String, Object> r = FlavorModifierDAO.parse(name -> f.raw(p + name.substring(3)),
                    FlavorModifierDAO.LIMIT, false, rowErrors);
            // parse đặt tên lỗi theo ô form khai báo (fl_aroma...) -> đổi sang tên ô của dòng này
            rowErrors.forEach((k, msg) -> errors.putIfAbsent(p + k.substring(3), msg));
            r.put("ruleId", id);
            if (isRange) {
                BigDecimal min = decimal(f.raw(p + "min"), p + "min", errors);
                BigDecimal max = decimal(f.raw(p + "max"), p + "max", errors);
                if (min == null && max == null) errors.putIfAbsent(p + "min", "Mỗi dòng cần ít nhất 1 đầu khoảng");
                if (min != null && max != null && min.compareTo(max) >= 0) errors.putIfAbsent(p + "max", "Giá trị Dưới phải lớn hơn Từ");
                r.put("min", min);
                r.put("max", max);
                ranges.computeIfAbsent((String) cur.get("table"), k -> new ArrayList<>()).add(r);
            }
            out.add(r);
        }
        // Các khoảng trong cùng bảng không được chồng nhau
        for (List<Map<String, Object>> list : ranges.values()) {
            list.sort(Comparator.comparing(r -> r.get("min") == null ? BigDecimal.valueOf(-1_000_000) : (BigDecimal) r.get("min")));
            for (int i = 1; i < list.size(); i++) {
                BigDecimal prevMax = (BigDecimal) list.get(i - 1).get("max");
                BigDecimal min = (BigDecimal) list.get(i).get("min");
                if (prevMax == null || min == null || min.compareTo(prevMax) < 0) {
                    errors.putIfAbsent("rule_" + list.get(i).get("ruleId") + "_min", "Các khoảng trong cùng bảng không được chồng lên nhau");
                }
            }
        }
        return out;
    }

    /** Dòng có được gửi lên không (ô điểm luôn gửi kể cả 0). */
    private static boolean sent(HttpServletRequest req, String p) {
        for (String c : FlavorModifierDAO.CRITERIA) if (req.getParameter(p + c) != null) return true;
        return false;
    }

    /** Bậc độ cao có gửi lên: bậc đầu luôn từ 0 m, mốc tăng dần. */
    private List<Map<String, Object>> readBands(HttpServletRequest req, Form f, Map<String, String> errors) throws SQLException {
        List<Map<String, Object>> current = flavor.bands();
        if (current.isEmpty() || !sent(req, "band_" + current.get(0).get("bandId") + "_")) return List.of();
        List<Map<String, Object>> out = new ArrayList<>();
        int prev = -1;
        for (int i = 0; i < current.size(); i++) {
            int bandId = (Integer) current.get(i).get("bandId");
            String p = "band_" + bandId + "_";
            Integer minM = i == 0 ? Integer.valueOf(0) : f.integer(p + "minM", "Mốc độ cao", true, 1, 5000);
            if (minM != null && minM <= prev) errors.putIfAbsent(p + "minM", "Mốc độ cao phải tăng dần");
            if (minM != null) prev = minM;
            Map<String, String> rowErrors = new LinkedHashMap<>();
            Map<String, Object> b = FlavorModifierDAO.parse(name -> f.raw(p + name.substring(3)),
                    FlavorModifierDAO.LIMIT, false, rowErrors);
            rowErrors.forEach((k, msg) -> errors.putIfAbsent(p + k.substring(3), msg));
            b.put("bandId", bandId);
            b.put("minM", minM);
            out.add(b);
        }
        return out;
    }

    /** Số thập phân, trống = không giới hạn; chấp nhận dấu phẩy. */
    private static BigDecimal decimal(String raw, String field, Map<String, String> errors) {
        if (raw == null || raw.isBlank()) return null;
        try {
            BigDecimal n = new BigDecimal(raw.trim().replace(",", "."));
            if (n.signum() < 0 || n.compareTo(BigDecimal.valueOf(100000)) > 0) {
                errors.putIfAbsent(field, "Giá trị phải từ 0 đến 100000");
            }
            return n;
        } catch (NumberFormatException e) {
            errors.putIfAbsent(field, "Phải là số");
            return null;
        }
    }
}
