package dao.hieulnmth08470;

import uri.DBConnect;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.sql.Types;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hàm dùng chung cho phần Tồn kho, kiểm kê và thông báo (UC105–UC129, Lê Nguyễn Minh Hiếu).
 * <p>Cùng cách làm với dao.minhpvth08530.DaoSupport / AccountDAO: mở kết nối bằng DBConnect,
 * chạy nhiều câu trong một giao dịch, trả kết quả dạng Map khóa camelCase để controller
 * chuyển thẳng sang JSON.</p>
 */
// Hàm tiện ích dùng chung cho các DAO kho (InventoryDAO, StockCountDAO, NotificationDAO, SupplierReturnDAO, StockReportDAO)
final class InventorySupport {

    // Chỉ có hàm static, không cho tạo đối tượng
    private InventorySupport() {}

    /** Mở kết nối; DBConnect trả null khi lỗi nên đổi thành SQLException để báo "Không kết nối được". */
    // Mở kết nối tới PostgreSQL qua DBConnect
    /**
     * [Chờ xuất hủy] Mốc chuyển lô sang "chờ xuất hủy": lô có hạn <= ngày này (còn <= N ngày hoặc đã hết hạn)
     * thì không còn nằm trong danh sách lô hàng. N = system_settings 'inventory.dispose_before_days'
     * (chưa chạy SQL thêm cấu hình thì mặc định 3). Dùng chung cho InventoryDAO và NotificationDAO.
     */
    // [Giờ VN] dùng chung hàm fn_sell_cutoff() của phần Bán hàng (Long) trên DB:
    //   (hôm nay theo giờ Việt Nam) + inventory.dispose_before_days -> kho và POS khớp nhau tuyệt đối.
    //   Trước đây dùng CURRENT_DATE (giờ UTC của Supabase) nên 0h-7h sáng bị lệch 1 ngày so với POS.
    static final String DISPOSE_CUTOFF = "fn_sell_cutoff()";

    static Connection open() throws SQLException {
        Connection connection = DBConnect.getConnection();
        if (connection == null) {
            throw new SQLException("DBConnect.getConnection() trả về null", "08006");
        }
        return connection;
    }

    /** Công việc chạy trong một giao dịch. */
    // Kiểu "công việc" chạy bên trong 1 giao dịch
    interface SqlWork<T> {
        T run(Connection connection) throws SQLException;
    }

    /** Lỗi ở bất kỳ câu nào thì rollback toàn bộ (giống DaoSupport.inTransaction). */
    // Chạy work trong giao dịch: tất cả câu thành công thì commit, lỗi 1 câu thì rollback hết
    static <T> T inTransaction(Connection connection, SqlWork<T> work) throws SQLException {
        // owns = kết nối đang tự commit, tức là chưa ở trong giao dịch nào
        boolean owns = connection.getAutoCommit();
        Savepoint savepoint = null;
        if (owns) {
            connection.setAutoCommit(false);
        } else {
            // Đã ở trong giao dịch của người gọi -> dùng savepoint để chỉ hoàn tác phần của mình
            savepoint = connection.setSavepoint();
        }
        try {
            // Chạy các câu SQL của nghiệp vụ
            T result = work.run(connection);
            if (owns) {
                connection.commit();
            } else {
                connection.releaseSavepoint(savepoint);
            }
            return result;
        } catch (SQLException | RuntimeException exception) {
            // Có lỗi -> hoàn tác
            if (owns) {
                connection.rollback();
            } else if (savepoint != null) {
                connection.rollback(savepoint);
            }
            // Lỗi trigger "không đủ tồn" -> đổi thành câu báo dễ hiểu
            RuntimeException friendly = stockError(exception);
            if (friendly != null) {
                throw friendly;
            }
            throw exception;
        } finally {
            // Trả kết nối về chế độ tự commit
            if (owns) {
                connection.setAutoCommit(true);
            }
        }
    }

    /**
     * Trigger trg_no_negative_stock báo "Lô x không đủ tồn" (SQLState P0001): đổi thành lỗi nghiệp vụ
     * để trang web hiện đúng câu tiếng Việt thay vì "Lỗi cơ sở dữ liệu".
     */
    // Đổi lỗi trigger trg_no_negative_stock (SQLState P0001) thành lỗi nghiệp vụ tiếng Việt
    static RuntimeException stockError(Exception exception) {
        if (exception instanceof SQLException sql && "P0001".equals(sql.getSQLState())
                && String.valueOf(sql.getMessage()).contains("không đủ tồn")) {
            return new IllegalStateException(
                    "Tồn hiện tại của lô đã thay đổi (vừa bán hoặc xuất hủy) nên không đủ để trừ. "
                            + "Hãy từ chối phiếu này và tạo phiếu mới.");
        }
        return null;
    }

    // ------------------------------------------------------------------ chạy câu lệnh

    // Chạy SELECT, trả về danh sách dòng; mỗi dòng là Map {tênCộtCamelCase: giá trị}
    static List<Map<String, Object>> list(Connection connection, String sql, Object... parameters)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            // Gán tham số cho các dấu ?
            bind(statement, parameters);
            try (ResultSet resultSet = statement.executeQuery()) {
                List<Map<String, Object>> rows = new ArrayList<>();
                // Đọc tên và kiểu các cột của kết quả
                ResultSetMetaData meta = resultSet.getMetaData();
                while (resultSet.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    // Mỗi cột: đổi tên snake_case -> camelCase (lot_code -> lotCode) để JS dùng
                    for (int column = 1; column <= meta.getColumnCount(); column++) {
                        row.put(camel(meta.getColumnLabel(column)), value(resultSet, meta, column));
                    }
                    rows.add(row);
                }
                return rows;
            }
        }
    }

    // Chạy SELECT và lấy dòng đầu tiên (không có thì null)
    static Map<String, Object> one(Connection connection, String sql, Object... parameters)
            throws SQLException {
        List<Map<String, Object>> rows = list(connection, sql, parameters);
        return rows.isEmpty() ? null : rows.get(0);
    }

    // Chạy INSERT / UPDATE / DELETE, trả số dòng bị ảnh hưởng
    static int exec(Connection connection, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            bind(statement, parameters);
            return statement.executeUpdate();
        }
    }

    /** Giá trị null phải có kiểu để PostgreSQL hiểu được CAST(? AS INT) IS NULL... */
    // Gán tham số; null gán kiểu VARCHAR nên câu SQL phải CAST(? AS ...) khi cần
    static void bind(PreparedStatement statement, Object... parameters) throws SQLException {
        for (int index = 0; index < parameters.length; index++) {
            Object value = parameters[index];
            if (value == null) {
                statement.setNull(index + 1, Types.VARCHAR);
            // LocalDate gán đúng kiểu DATE
            } else if (value instanceof LocalDate date) {
                statement.setObject(index + 1, date, Types.DATE);
            } else {
                statement.setObject(index + 1, value);
            }
        }
    }

    // Đọc giá trị 1 cột, đổi kiểu cho dễ chuyển sang JSON
    private static Object value(ResultSet resultSet, ResultSetMetaData meta, int column) throws SQLException {
        String type = meta.getColumnTypeName(column);
        // timestamptz -> OffsetDateTime (giữ múi giờ)
        if ("timestamptz".equals(type) || meta.getColumnType(column) == Types.TIMESTAMP_WITH_TIMEZONE) {
            return resultSet.getObject(column, OffsetDateTime.class);
        }
        // date -> LocalDate
        if (meta.getColumnType(column) == Types.DATE) {
            return resultSet.getObject(column, LocalDate.class);   // java.sql.Date -> "2026-11-19" trong JSON
        }
        // jsonb -> chuỗi
        if ("jsonb".equals(type) || "json".equals(type)) {
            return resultSet.getString(column);
        }
        return resultSet.getObject(column);
    }

    // Đổi tên cột snake_case thành camelCase
    private static String camel(String column) {
        StringBuilder builder = new StringBuilder();
        boolean upper = false;
        for (char ch : column.toCharArray()) {
            if (ch == '_') {
                upper = true;
            } else {
                builder.append(upper ? Character.toUpperCase(ch) : ch);
                upper = false;
            }
        }
        return builder.toString();
    }

    // ------------------------------------------------------------------ chuẩn hóa dữ liệu

    /** Ghi chú không bắt buộc (domain d_note cấm chuỗi rỗng): rỗng -> NULL. */
    // Chuẩn hóa ghi chú không bắt buộc: NFC, bỏ khoảng trắng, rỗng -> null, kiểm độ dài
    static String note(String value, String label, int maxLength) {
        if (value == null) {
            return null;
        }
        String text = Normalizer.normalize(value, Normalizer.Form.NFC).strip();
        if (text.isEmpty()) {
            return null;
        }
        if (text.length() > maxLength) {
            throw new IllegalArgumentException(label + " tối đa " + maxLength + " ký tự");
        }
        return text;
    }

    // Ghi chú bắt buộc: rỗng thì báo "Nhập ..."
    static String requiredNote(String value, String label, int maxLength) {
        String text = note(value, label, maxLength);
        if (text == null) {
            throw new IllegalArgumentException("Nhập " + label.toLowerCase());
        }
        return text;
    }

    // Số bắt buộc và không âm (VD ngưỡng tồn thấp)
    static int nonNegative(Integer value, String label) {
        if (value == null) {
            throw new IllegalArgumentException("Nhập " + label.toLowerCase());
        }
        if (value < 0) {
            throw new IllegalArgumentException(label + " không được âm");
        }
        return value;
    }

    /** Điều chỉnh độ dài trang (UC127): 1..100, mặc định 20. */
    // Số dòng mỗi trang, giới hạn 1..100
    static int pageSize(Integer size) {
        return size == null ? 20 : Math.max(1, Math.min(100, size));
    }

    // Số trang, nhỏ nhất là 1
    static int page(Integer page) {
        return page == null ? 1 : Math.max(1, page);
    }
}
