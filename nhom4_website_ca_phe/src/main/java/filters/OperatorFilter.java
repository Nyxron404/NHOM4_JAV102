package filters;

public class OperatorFilter implements Filter {
    private static final String[] OPEN = {
        "/login", "/logout", "/css/", "/js/", "/assets/", "/api/operator/", "/api/sepay/", "/p/"
    };  // /p/ = trang QR công khai cho khách, đổi theo đường dẫn thật
    private final SettingDAO settings = new SettingDAO();

    @Override
    public void doFilter(ServletRequest rq, ServletResponse rs, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) rq;
        HttpServletResponse resp = (HttpServletResponse) rs;
        String path = req.getRequestURI().substring(req.getContextPath().length());
        for (String o : OPEN) if (path.startsWith(o)) { chain.doFilter(rq, rs); return; }

        HttpSession s = req.getSession(false);
        User user = s == null ? null : (User) s.getAttribute("user");
        if (user == null || "OWNER".equals(user.getRoleCode())) { chain.doFilter(rq, rs); return; }

        if (OperatorContext.checkIdle(s, settings) == null) {
            if (path.startsWith("/api/")) {
                resp.setStatus(423);
                resp.setContentType("application/json;charset=UTF-8");
                resp.getWriter().write("{\"locked\":true}");
                return;
            }
            chain.doFilter(rq, rs);      // trang vẫn tải khung, lock.js che màn hình; dữ liệu đi qua API đã bị chặn
            return;
        }
        if (path.startsWith("/api/")) s.setAttribute("LAST_ACTIVITY", System.currentTimeMillis());
        chain.doFilter(rq, rs);
    }
}
