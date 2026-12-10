package controllers.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import service.longdtta00178.TierService;
import uri.DBConnect;

/**
 * Job xét hạng thành viên mỗi ngày sau 02:00 giờ Việt Nam.
 * <p>Máy chủ có thể ngủ / khởi động lại đúng lúc 02:00 (Render), nên job kiểm tra mỗi 15 phút:
 * đã qua 02:00 mà hôm nay chưa chạy (system_settings tier.last_run_date) thì chạy.
 * pg_try_advisory_lock để 2 máy chủ chạy cùng lúc thì chỉ 1 máy xét.</p>
 */
@WebListener
public class TierJob implements ServletContextListener {

    private static final Logger LOG = Logger.getLogger(TierJob.class.getName());
    private static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final int RUN_HOUR = 2;
    private static final long LOCK_KEY = 20261210L;
    private ScheduledExecutorService scheduler;

    @Override
    public void contextInitialized(ServletContextEvent event) {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tier-job");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(TierJob::tick, 1, 15, TimeUnit.MINUTES);
    }

    static void tick() {
        ZonedDateTime now = ZonedDateTime.now(VN);
        if (now.getHour() < RUN_HOUR) return;
        String today = now.toLocalDate().toString();
        try (Connection con = DBConnect.getConnection()) {
            if (con == null) return;
            if (today.equals(lastRun(con))) return;
            if (!tryLock(con)) return;
            try {
                if (today.equals(lastRun(con))) return;           // máy khác vừa chạy xong
                TierService.ResetResult rs = new TierService().resetIfDue();   // 11/12: reset 6 tháng (nếu tới kỳ)
                if (rs.due()) LOG.info("Reset hạng kỳ mới: " + rs.reset() + " khách" + (rs.failed() > 0 ? ", lỗi " + rs.failed() : ""));
                TierService.Result r = new TierService().evaluateAll();
                markRun(con, today);
                LOG.info("Xét hạng " + today + ": " + r.checked() + " khách, lên " + r.up() + (r.failed() > 0 ? ", lỗi " + r.failed() : ""));
            } finally {
                unlock(con);
            }
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Job xét hạng lỗi", e);
        }
    }

    /** Chủ bấm "Xét hạng ngay" (trang quản lý khách, giai đoạn giao diện) có thể gọi trực tiếp. */
    public static TierService.Result runNow() throws Exception {
        new TierService().resetIfDue();
        TierService.Result r = new TierService().evaluateAll();
        try (Connection con = DBConnect.getConnection()) {
            if (con != null) markRun(con, LocalDate.now(VN).toString());
        }
        return r;
    }

    private static String lastRun(Connection con) throws Exception {
        try (PreparedStatement ps = con.prepareStatement(
                "SELECT setting_value FROM system_settings WHERE setting_key = 'tier.last_run_date'");
             ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getString(1) : null;
        }
    }

    private static void markRun(Connection con, String day) throws Exception {
        try (PreparedStatement ps = con.prepareStatement("""
                INSERT INTO system_settings (setting_key, setting_value, description, updated_at)
                VALUES ('tier.last_run_date', ?, 'Ngày job xét hạng chạy gần nhất (hệ thống tự ghi)', now())
                ON CONFLICT (setting_key) DO UPDATE SET setting_value = EXCLUDED.setting_value, updated_at = now()
                """)) {
            ps.setString(1, day);
            ps.executeUpdate();
        }
    }

    private static boolean tryLock(Connection con) throws Exception {
        try (PreparedStatement ps = con.prepareStatement("SELECT pg_try_advisory_lock(?)")) {
            ps.setLong(1, LOCK_KEY);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getBoolean(1);
            }
        }
    }

    private static void unlock(Connection con) throws Exception {
        try (PreparedStatement ps = con.prepareStatement("SELECT pg_advisory_unlock(?)")) {
            ps.setLong(1, LOCK_KEY);
            ps.execute();
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent event) {
        if (scheduler != null) scheduler.shutdownNow();
    }
}
