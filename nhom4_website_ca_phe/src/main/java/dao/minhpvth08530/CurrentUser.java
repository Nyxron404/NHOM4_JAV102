package dao.minhpvth08530;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Nhân viên đang thao tác trong request hiện tại (mỗi nhân viên 1 tài khoản, thay cho người giữ quầy / PIN).
 * <ul>
 *   <li>AuthFilter gắn user_id của phiên đăng nhập vào ThreadLocal khi bắt đầu request và luôn xóa khi kết thúc.</li>
 *   <li>Lớp mở kết nối gọi {@link #applyTo(Connection)} để gửi user_id xuống DB qua biến phiên
 *       {@code app.user_id}. Phía DB đọc bằng hàm {@code fn_current_user()} (xem báo cáo gửi nhóm),
 *       dùng thay cho {@code fn_current_operator()} khi các cột *_operator_id được chuyển sang *_by.</li>
 * </ul>
 * Request không có phiên nhân viên (khách, webhook, job chạy nền) thì user_id rỗng.
 */
public final class CurrentUser {

    private static final ThreadLocal<Integer> THREAD = new ThreadLocal<>();

    private CurrentUser() {}

    public static void bind(Integer userId) {
        if (userId == null) {
            THREAD.remove();
        } else {
            THREAD.set(userId);
        }
    }

    public static void clear() {
        THREAD.remove();
    }

    /** user_id của request hiện tại, hoặc null. */
    public static Integer get() {
        return THREAD.get();
    }

    /** Gửi user_id của request hiện tại xuống kết nối DB (luôn đặt lại, kể cả rỗng, vì kết nối lấy từ pool). */
    public static void applyTo(Connection connection) throws SQLException {
        Integer id = THREAD.get();
        try (PreparedStatement ps = connection.prepareStatement("SELECT set_config('app.user_id', ?, false)")) {
            ps.setString(1, id == null ? "" : id.toString());
            ps.execute();
        }
    }
}
