package controllers.voucher;

import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import service.voucher.HolidayVouchers;

/**
 * 12/12 Job quà ngày lễ (B7): mỗi giờ xem lễ nào tới ngày bắt đầu phát thì tạo chiến dịch Nháp + báo chủ;
 * lễ bật "Tự phát" thì kích hoạt và phát mã cho khách đồng ý nhận khuyến mãi (cả khách mới đồng ý sau đó).
 * Khóa pg_try_advisory_xact_lock để nhiều máy chủ chạy cùng lúc chỉ 1 máy làm.
 */
@WebListener
public class HolidayVoucherJob implements ServletContextListener {

    private static final Logger LOG = Logger.getLogger(HolidayVoucherJob.class.getName());
    private static final long LOCK_KEY = 20261212L;
    private ScheduledExecutorService scheduler;

    @Override
    public void contextInitialized(ServletContextEvent event) {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "holiday-voucher-job");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(HolidayVoucherJob::tick, 2, 60, TimeUnit.MINUTES);
    }

    static void tick() {
        try {
            Map<String, Object> done = Tx.run(con -> {
                if (!HolidayVouchers.tryXactLock(con, LOCK_KEY)) return Map.<String, Object>of();
                return HolidayVouchers.runDaily(con);
            });
            if (!done.isEmpty()) LOG.info("Quà ngày lễ: đã tạo chiến dịch " + done);
        } catch (Exception e) {
            LOG.log(Level.WARNING, "Job quà ngày lễ lỗi", e);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent event) {
        if (scheduler != null) scheduler.shutdownNow();
    }
}
