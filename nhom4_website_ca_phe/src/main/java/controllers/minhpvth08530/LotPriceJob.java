package controllers.minhpvth08530;

import dao.minhpvth08530.LotPriceDAO;
import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Job nền áp dụng giá bán hẹn giờ của lô — Phạm Văn Minh.
 * <p>Mỗi phút chép giá hẹn giờ đã đến hạn từ lot_price_histories vào lots.sale_price
 * (POS đọc lots.sale_price nên giá mới có hiệu lực chậm nhất khoảng 1 phút).
 * Chạy ngay khi server khởi động để bù các giá đến hạn lúc server tắt. Không cần sửa DB.</p>
 */
@WebListener
public class LotPriceJob implements ServletContextListener {

    private static final Logger LOG = Logger.getLogger(LotPriceJob.class.getName());
    private ScheduledExecutorService scheduler;

    @Override
    public void contextInitialized(ServletContextEvent event) {
        scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "lot-price-job");
            thread.setDaemon(true);
            return thread;
        });
        scheduler.scheduleWithFixedDelay(LotPriceJob::runOnce, 0, 1, TimeUnit.MINUTES);
    }

    static void runOnce() {
        try {
            int changed = new LotPriceDAO().applyDuePrices();
            if (changed > 0) {
                LOG.info("Áp dụng giá hẹn giờ cho " + changed + " lô");
            }
        } catch (Exception exception) {
            LOG.log(Level.WARNING, "Áp dụng giá hẹn giờ lỗi", exception);
        }
    }

    @Override
    public void contextDestroyed(ServletContextEvent event) {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }
}
