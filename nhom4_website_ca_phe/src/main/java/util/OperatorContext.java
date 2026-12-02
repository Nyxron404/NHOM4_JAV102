package util;

public final class OperatorContext {
    public static final String CUR = "CURRENT_OPERATOR", LAST = "LAST_ACTIVITY", PREV = "LAST_OPERATOR_ID";

    /** Hết thời gian rảnh thì tự khóa. Trả về người đang giữ quầy, hoặc null nếu đang khóa. */
    public static CurrentOperator checkIdle(HttpSession s, SettingDAO settings) {
        CurrentOperator op = (CurrentOperator) s.getAttribute(CUR);
        Long last = (Long) s.getAttribute(LAST);
        if (op == null) return null;
        long idleMs = Integer.parseInt(settings.get("pos.lock_idle_minutes")) * 60_000L;
        if (last != null && System.currentTimeMillis() - last > idleMs) {
            s.setAttribute(PREV, op.getOperatorId());
            s.removeAttribute(CUR);
            return null;
        }
        return op;
    }

    /** Dùng trong mọi service ghi dữ liệu: lấy operator_id, đang khóa thì báo lỗi. */
    public static int requireId(HttpServletRequest req) {
        CurrentOperator op = (CurrentOperator) req.getSession().getAttribute(CUR);
        if (op == null) throw new IllegalStateException("Chưa xác thực người thao tác");
        return op.getOperatorId();
    }
}
