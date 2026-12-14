package controllers.longdtta00178;

import controllers.minhpvth08530.AuthSession;
import jakarta.servlet.http.HttpSession;

/**
 * Phạm vi xem hóa đơn (mục 8.4 nghiệp vụ):
 *   OWNER, MANAGER (Quản lý cửa hàng, thêm 14/12): xem toàn bộ lịch sử.
 *   Tài khoản quầy: đơn chờ (DRAFT), đơn tạo hôm nay, đơn đã xác nhận còn trong hạn đổi/trả
 *   (điều kiện SQL ở SalesInvoiceDAO.STAFF_SCOPE).
 */
public final class SalesAccess {

    public static final String OUT_OF_SCOPE = "Hóa đơn đã quá hạn đổi / trả, tài khoản quầy không xem được. Liên hệ chủ cửa hàng.";

    private SalesAccess() {}

    public static boolean viewAll(HttpSession session) {
        if (session == null) return false;
        Object role = session.getAttribute(AuthSession.ROLE_CODE);
        return "OWNER".equals(role) || "MANAGER".equals(role);
    }
}
