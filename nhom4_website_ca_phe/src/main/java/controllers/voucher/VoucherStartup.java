package controllers.voucher;

import jakarta.servlet.ServletContextEvent;
import jakarta.servlet.ServletContextListener;
import jakarta.servlet.annotation.WebListener;
import service.longdtta00178.TierService;
import service.voucher.VoucherService;

/**
 * Nối phần voucher vào phần khách hàng lúc khởi động: khách lên hạng -> phát quà (voucher cá nhân)
 * trong CÙNG transaction đổi hạng (TierService gọi handler trước khi commit).
 */
@WebListener
public class VoucherStartup implements ServletContextListener {

    @Override
    public void contextInitialized(ServletContextEvent sce) {
        TierService.setRewardHandler(VoucherService::onTierUp);
    }

    @Override
    public void contextDestroyed(ServletContextEvent sce) {
        TierService.setRewardHandler(null);
    }
}
