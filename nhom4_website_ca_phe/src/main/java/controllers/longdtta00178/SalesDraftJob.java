package controllers.longdtta00178;

import dao.longdtta00178.SalesOrderDAO;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Job nền tự hủy đơn chờ quá hạn (pos.draft_expire_minutes, mặc định 30 phút không thao tác)
 * và đơn chờ còn sót của ngày trước. Chạy mỗi phút, chạy ngay khi server khởi động.
 * Hủy đơn = nhả lô đang giữ + hủy QR SePay còn chờ.
 */
@WebListener
public class SalesDraftJob implements ServletContextListener {

    private static final Logger LOG = Logger.getLogger(SalesDraftJob.class.getName());
    private ScheduledExecutorService scheduler;

    @Override
    public void contextInitialized(ServletContextEvent event) {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "sales-draft-job");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(SalesDraftJob::runOnce, 0, 1, TimeUnit.MINUTES);
    }

    static void runOnce() {
        try {
            int cancelled = new SalesOrderDAO().expireDrafts();
            if (cancelled > 0) LOG.info("Tự hủy " + cancelled + " đơn chờ quá hạn");
        } catch (Exception exception) {
            LOG.log(Level.WARNING, "Tự hủy đơn chờ lỗi", exception);
        }
        try {
            // Túi bị từ chối quá hạn chờ khách lấy lại -> Khách bỏ lại, báo chủ
            int abandoned = new dao.longdtta00178.SalesReturnDAO().expireRejectedPickups();
            if (abandoned > 0) LOG.info("Chuyển " + abandoned + " phiếu sang Khách bỏ lại");
        } catch (Exception exception) {
            LOG.log(Level.WARNING, "Chuyển túi khách bỏ lại lỗi", exception);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent event) {
        if (scheduler != null) scheduler.shutdownNow();
    }
}
