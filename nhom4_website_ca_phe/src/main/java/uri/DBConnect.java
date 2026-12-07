package uri;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/**
 * Kết nối PostgreSQL (Supabase) dùng chung của nhóm.
 * Thông tin kết nối KHÔNG ghi trong code (repo công khai): đọc từ biến môi trường
 * DB_URL, DB_USER, DB_PASSWORD (hoặc system property cùng tên, vd -DDB_URL=...).
 * DBContext cũng đọc đúng 3 biến này nên mọi phần trong project dùng chung 1 cấu hình.
 */
public class DBConnect {

    private DBConnect() {}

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
            Class.forName("org.postgresql.Driver");
            con = DriverManager.getConnection(url, user, password);
            util.longdtta00178.OperatorContext.applyTo(con);   // gửi người đang giữ quầy xuống DB (app.operator_id)
        } catch (ClassNotFoundException e) {
            System.err.println("Không tìm thấy PostgreSQL JDBC Driver!");
            e.printStackTrace();
        } catch (SQLException e) {
            System.err.println("Kết nối tới Supabase thất bại!");
            e.printStackTrace();
        }
        return con;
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
    }
}