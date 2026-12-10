package controllers.hieulnmth08470;

import dao.hieulnmth08470.NotificationDAO;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Job nền UC113 (lô hết hạn), UC125 (lô cận hạn), UC126 (tồn thấp) — Lê Nguyễn Minh Hiếu.
 * <p>Chạy 1 phút sau khi server khởi động rồi cứ 60 phút một lần. Chạy nhiều lần trong ngày
 * vẫn không sinh trùng vì câu INSERT có NOT EXISTS và unique index ux_notif_once_per_day.
 * Dừng thread khi tắt ứng dụng để Tomcat không báo rò rỉ.</p>
 */
// Tomcat tự gọi lớp này khi ứng dụng khởi động / tắt
@WebListener
public class InventoryJob implements ServletContextListener {

    // Ghi log ra console của server
    private static final Logger LOG = Logger.getLogger(InventoryJob.class.getName());
    // Chạy lần đầu sau 1 phút, sau đó cứ 60 phút một lần
    private static final long FIRST_DELAY_MINUTES = 1;
    private static final long PERIOD_MINUTES = 60;

    // Bộ hẹn giờ chạy nền
    private ScheduledExecutorService scheduler;

    // Khi ứng dụng khởi động: tạo 1 thread nền và đặt lịch chạy
    @Override
    public void contextInitialized(ServletContextEvent event) {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "inventory-alert-job");
            // Thread daemon: không giữ JVM lại khi tắt server
            thread.setDaemon(true);
            return thread;
        });
        // Lịch chạy lặp: mỗi lần xong thì chờ 60 phút rồi chạy tiếp
        scheduler.scheduleWithFixedDelay(InventoryJob::runOnce, FIRST_DELAY_MINUTES, PERIOD_MINUTES, TimeUnit.MINUTES);
    }

    // UC113 + UC125 + UC126: quét lô hết hạn, cận hạn, tồn thấp và tạo thông báo
    static void runOnce() {
        try {
            // detectAll trả số thông báo mới của từng loại
            Map<String, Object> created = new NotificationDAO().detectAll();
            LOG.info("Quét cảnh báo kho: " + created);
            // [10/12] Dọn thông báo hoạt động cũ (giữ notify.activity_keep_days ngày, mặc định 90)
            int purged = new NotificationDAO().purgeOldActivities();
            if (purged > 0) {
                LOG.info("Xóa " + purged + " thông báo hoạt động cũ");
            }
        } catch (Exception exception) {
            // không để lỗi DB làm chết job: lần sau chạy lại
            LOG.log(Level.WARNING, "Quét cảnh báo kho lỗi", exception);
        }
    }

    // Khi tắt ứng dụng: dừng thread nền
    @Override
    public void contextDestroyed(ServletContextEvent event) {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}
