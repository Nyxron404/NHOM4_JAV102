package controllers;

@WebServlet("/api/operator/*")
public class OperatorApiServlet extends HttpServlet {
    private final PinService pinService = new PinService();
    private final SettingDAO settings = new SettingDAO();
    private final Gson gson = new Gson();

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession s = req.getSession(false);
        User user = s == null ? null : (User) s.getAttribute("user");
        if (user == null) { resp.setStatus(401); return; }
        CurrentOperator op = OperatorContext.checkIdle(s, settings);
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("isOwner", "OWNER".equals(user.getRoleCode()));
        d.put("locked", op == null);
        d.put("operatorName", op == null ? null : op.getFullName());
        d.put("charset", settings.get("pin.charset"));
        d.put("length", Integer.parseInt(settings.get("pin.length")));
        json(resp, d);
    }

    @Override
    protected void doPost(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        HttpSession s = req.getSession(false);
        User user = s == null ? null : (User) s.getAttribute("user");
        if (user == null) { resp.setStatus(401); return; }
        String action = req.getPathInfo() == null ? "" : req.getPathInfo();
        try {
            switch (action) {
                case "/unlock": unlock(req, resp, s, user); break;
                case "/lock": {
                    CurrentOperator op = (CurrentOperator) s.getAttribute(OperatorContext.CUR);
                    if (op != null && !"OWNER".equals(user.getRoleCode())) {
                        s.setAttribute(OperatorContext.PREV, op.getOperatorId());
                        s.removeAttribute(OperatorContext.CUR);
                        AuditLogDAO.log(user.getUserId(), op.getOperatorId(), "OPERATOR_LOCK", "operators", (long) op.getOperatorId(), null);
                    }
                    json(resp, Map.of("locked", true));
                    break;
                }
                case "/ping": {   // giữ phiên; chỉ tính là có thao tác khi active=true
                    CurrentOperator op = OperatorContext.checkIdle(s, settings);
                    if (op != null && "true".equals(req.getParameter("active")))
                        s.setAttribute(OperatorContext.LAST, System.currentTimeMillis());
                    json(resp, Map.of("locked", op == null && !"OWNER".equals(user.getRoleCode())));
                    break;
                }
                default: resp.setStatus(404);
            }
        } catch (SQLException e) {
            resp.setStatus(500); json(resp, Map.of("error", "Lỗi hệ thống"));
        }
    }

    private void unlock(HttpServletRequest req, HttpServletResponse resp, HttpSession s, User user)
            throws SQLException, IOException {
        if ("OWNER".equals(user.getRoleCode())) { resp.setStatus(400); return; }
        PinService.Result r = pinService.verify(user.getUserId(), req.getParameter("pin"));
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("status", r.status.name());
        if (r.status == PinService.Status.OK) {
            Integer prev = (Integer) s.getAttribute(OperatorContext.PREV);
            boolean switched = prev != null && prev != r.operator.getOperatorId();
            s.setAttribute(OperatorContext.CUR, r.operator);
            s.setAttribute(OperatorContext.LAST, System.currentTimeMillis());
            AuditLogDAO.log(user.getUserId(), r.operator.getOperatorId(),
                    switched ? "OPERATOR_SWITCH" : "OPERATOR_UNLOCK", "operators",
                    (long) r.operator.getOperatorId(), switched ? "{\"fromOperatorId\":" + prev + "}" : null);
            d.put("operatorName", r.operator.getFullName());
            d.put("switched", switched);
        } else if (r.status == PinService.Status.WRONG) {
            d.put("remainingAttempts", r.remainingAttempts);
        } else {
            d.put("lockedSeconds", r.lockedSeconds);
        }
        json(resp, d);
    }

    private void json(HttpServletResponse resp, Object o) throws IOException {
        resp.setContentType("application/json;charset=UTF-8");
        resp.getWriter().write(gson.toJson(o));
    }
}