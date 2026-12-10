package service.longdtta00178;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.OffsetDateTime;

/**
 * Chỗ nối để phần VOUCHER (Hiếu) phát thưởng khi khách lên hạng.
 * <p>Gọi trong CÙNG transaction với việc đổi hạng: phát thưởng lỗi thì việc lên hạng cũng không lưu,
 * lần chạy sau thử lại (không bao giờ có "lên hạng mà mất thưởng").</p>
 * <p>Chỉ gọi khi lên hạng (UP), với hạng ĐÍCH (nhảy nhiều bậc chỉ nhận thưởng của hạng mới).
 * Không gọi khi giữ hạng / xuống hạng.</p>
 * <p>Chống lạm dụng (mua để lên hạng, lấy thưởng rồi trả hàng): voucher thưởng phải có
 * {@code valid_from = usableFrom} (lúc lên hạng + 7 ngày đổi trả). Nếu trả hàng trong 7 ngày làm tụt hạng,
 * TierService tự đổi voucher ACTIVE có {@code tier_history_id = historyId} sang REVOKED.
 * Mỗi hạng chỉ gọi 1 lần trong 12 tháng (TierService đã lọc).</p>
 * <p>Đăng ký: {@code TierService.setRewardHandler(new VoucherTierReward())} lúc khởi động (vd trong 1 @WebListener).
 * Chưa đăng ký thì không phát gì.</p>
 */
@FunctionalInterface
public interface TierRewardHandler {

    /**
     * @param historyId customer_tier_history.history_id của lần lên hạng (ghi vào vouchers.tier_history_id
     *                  để không phát trùng và để thu hồi khi hạng bị hoàn lại)
     * @param usableFrom thời điểm voucher thưởng bắt đầu dùng được (ghi vào vouchers.valid_from)
     */
    void onTierUp(Connection con, long customerId, int toTierId, long historyId, OffsetDateTime usableFrom)
            throws SQLException;
}
