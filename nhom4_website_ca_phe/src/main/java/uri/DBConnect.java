package uri;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import javax.sql.DataSource;

/**
 * Kết nối PostgreSQL (Supabase) dùng chung của nhóm.
 * Thông tin kết nối KHÔNG ghi trong code (repo công khai): đọc từ biến môi trường
 * DB_URL, DB_USER, DB_PASSWORD (hoặc system property cùng tên, vd -DDB_URL=...).
 * DBContext cũng đi qua lớp này nên mọi phần trong project dùng chung 1 cấu hình.
 *
 * 08/12: DÙNG POOL KẾT NỐI (HikariCP).
 *   Trước đây mỗi lần gọi DB lại mở kết nối mới tới Supabase (bắt tay TCP + TLS + xác thực, vài trăm ms),
 *   nay giữ sẵn vài kết nối và cho mượn lại. Cách dùng KHÔNG đổi:
 *       try (Connection con = DBConnect.getConnection()) { ... }
 *   close() lúc này là trả kết nối về pool; pool tự rollback giao dịch dở và đặt lại autoCommit.
 *   Thiếu thư viện HikariCP (chưa build lại Maven) -> tự quay về mở kết nối từng lần như cũ.
 */
public class DBConnect {

    private DBConnect() {}

    /** Pool tạo 1 lần ở lần gọi đầu tiên; null = không dùng được pool (thiếu thư viện). */
    private static volatile DataSource pool;
    private static volatile boolean poolUnavailable;

    /** System property ưu tiên trước, sau đó tới biến môi trường; rỗng coi như chưa đặt. */
    private static String setting(String key) {
        String value = System.getProperty(key);
        if (value == null || value.isBlank()) value = System.getenv(key);
        return value == null || value.isBlank() ? null : value.trim();
    }

    public static Connection getConnection() {
        String url = setting("DB_URL");
        String user = setting("DB_USER");
        String password = setting("DB_PASSWORD");
        if (url == null || user == null || password == null) {
            System.err.println("Chưa cấu hình kết nối DB: đặt biến môi trường DB_URL, DB_USER, DB_PASSWORD");
            return null;
        }
        Connection con = null;
        try {
            DataSource ds = pool(url, user, password);
            if (ds != null) {
                con = ds.getConnection();
            } else {
                Class.forName("org.postgresql.Driver");
                con = DriverManager.getConnection(url, user, password);
            }
            // Gửi người đang giữ quầy xuống DB (app.operator_id). Gọi MỖI lần mượn kết nối,
            // nên kết nối dùng lại không mang theo nhân viên của lượt trước.
            util.longdtta00178.OperatorContext.applyTo(con);
            // Nhân viên đang đăng nhập (app.user_id, mỗi nhân viên 1 tài khoản) - Minh, 10/12
            dao.minhpvth08530.CurrentUser.applyTo(con);
        } catch (ClassNotFoundException e) {
            System.err.println("Không tìm thấy PostgreSQL JDBC Driver!");
            e.printStackTrace();
        } catch (SQLException e) {
            System.err.println("Kết nối tới Supabase thất bại! SQLState=" + e.getSQLState()
                    + ", message=" + e.getMessage());
            e.printStackTrace();
            if (con != null) {
                try { con.close(); } catch (SQLException ignored) { }
                con = null;
            }
        }
        return con;
    }

    private static DataSource pool(String url, String user, String password) {
        if (pool != null || poolUnavailable) return pool;
        synchronized (DBConnect.class) {
            if (pool != null || poolUnavailable) return pool;
            try {
                Class.forName("com.zaxxer.hikari.HikariDataSource");
            } catch (ClassNotFoundException | NoClassDefFoundError e) {
                poolUnavailable = true;
                System.err.println("Chưa có thư viện HikariCP (chạy lại mvn compile): tạm mở kết nối từng lần, sẽ chậm");
                return null;
            }
            try {
                pool = Holder.create(url, user, password);
                return pool;
            } catch (RuntimeException e) {
                poolUnavailable = true;
                System.err.println("Không khởi tạo được HikariCP: " + e.getMessage());
                e.printStackTrace();
                return null;
            }
        }
    }

    /** Chỉ lớp này chạm tới HikariCP: DBConnect vẫn nạp được khi thiếu thư viện */
    private static final class Holder {
        static DataSource create(String url, String user, String password) {
            com.zaxxer.hikari.HikariConfig cfg = new com.zaxxer.hikari.HikariConfig();
            cfg.setPoolName("nhom4-db");
            cfg.setDriverClassName("org.postgresql.Driver");
            cfg.setJdbcUrl(url);
            cfg.setUsername(user);
            cfg.setPassword(password);
            cfg.setMaximumPoolSize(intSetting("DB_POOL_SIZE", 8));   // Supabase giới hạn số kết nối: 8 đủ cho 1 cửa hàng
            cfg.setMinimumIdle(2);
            cfg.setConnectionTimeout(10_000);       // chờ mượn kết nối tối đa 10 giây rồi báo lỗi
            cfg.setIdleTimeout(300_000);            // kết nối rảnh 5 phút thì đóng bớt (giữ tối thiểu 2)
            cfg.setMaxLifetime(1_500_000);          // 25 phút thay kết nối mới, trước khi pooler Supabase tự cắt
            cfg.setKeepaliveTime(120_000);          // 2 phút ping 1 lần để kết nối không bị mạng cắt ngầm
            cfg.setLeakDetectionThreshold(60_000);  // quên đóng kết nối quá 60 giây: in cảnh báo ra log Tomcat
            return new com.zaxxer.hikari.HikariDataSource(cfg);
        }

        private static int intSetting(String key, int fallback) {
            try {
                String v = setting(key);
                return v == null ? fallback : Math.max(2, Integer.parseInt(v));
            } catch (NumberFormatException e) {
                return fallback;
            }
        }
    }

    /** Đóng pool khi Tomcat tắt / redeploy (DbPoolListener gọi) để không treo kết nối trên Supabase */
    public static void shutdown() {
        DataSource ds = pool;
        pool = null;
        if (ds instanceof AutoCloseable closeable) {
            try { closeable.close(); } catch (Exception ignored) { }
        }
    }

    // Chạy thử để kiểm tra kết nối
    public static void main(String[] args) {
        try (Connection con = DBConnect.getConnection()) {
            if (con != null) {
                System.out.println("Kết nối Supabase thành công!");
            }
        } catch (SQLException e) {
            e.printStackTrace();
        }
        shutdown();
    }
}
