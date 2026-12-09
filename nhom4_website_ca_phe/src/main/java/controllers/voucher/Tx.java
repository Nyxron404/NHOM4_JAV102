package controllers.voucher;

import java.sql.Connection;
import java.sql.SQLException;

import uri.DBConnect;

/** Chạy 1 việc trong 1 transaction: lỗi thì rollback. dryRun = luôn rollback (xem trước). */
final class Tx {

    @FunctionalInterface
    interface Work<T> {
        T run(Connection con) throws SQLException;
    }

    private Tx() {}

    static <T> T run(Work<T> work) throws SQLException {
        return run(work, false);
    }

    static <T> T run(Work<T> work, boolean dryRun) throws SQLException {
        try (Connection con = DBConnect.getConnection()) {
            if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
            con.setAutoCommit(false);
            try {
                T result = work.run(con);
                if (dryRun) con.rollback(); else con.commit();
                return result;
            } catch (SQLException | RuntimeException e) {
                con.rollback();
                throw e;
            }
        }
    }
}
