package service.longdtta00178;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Chỗ nối để phần VOUCHER (Hiếu) phát thưởng khi khách lên hạng.
 * <p>Gọi trong CÙNG transaction với việc đổi hạng: phát thưởng lỗi thì việc lên hạng cũng không lưu,
 * lần chạy sau thử lại (không bao giờ có "lên hạng mà mất thưởng").</p>
 * <p>Chỉ gọi khi lên hạng (UP), với hạng ĐÍCH (nhảy nhiều bậc chỉ nhận thưởng của hạng mới).
 * Không gọi khi giữ hạng / xuống hạng.</p>
 * <p>Đăng ký: {@code TierService.setRewardHandler(new VoucherTierReward())} lúc khởi động (vd trong 1 @WebListener).
 * Chưa đăng ký thì không phát gì.</p>
 */
@FunctionalInterface
public interface TierRewardHandler {

    /**
     * @param historyId customer_tier_history.history_id của lần lên hạng (ghi vào vouchers.tier_history_id
     *                  để không phát trùng)
     */
    void onTierUp(Connection con, long customerId, int toTierId, long historyId) throws SQLException;
}
