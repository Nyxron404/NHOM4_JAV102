package util.longdtta00178;

/** Chuẩn hóa số điện thoại khách về dạng 0xxxxxxxxx (10 số) như cột customers.phone. */
public final class PhoneUtil {

    private PhoneUtil() {}

    /**
     * Bỏ khoảng trắng, dấu chấm, gạch; đổi +84 / 84 ở đầu thành 0.
     * Trả null nếu không ra đúng 10 số bắt đầu bằng 0.
     */
    public static String normalize(String raw) {
        if (raw == null) return null;
        String s = raw.replaceAll("[\\s.\\-()]", "");
        if (s.startsWith("+84")) s = "0" + s.substring(3);
        else if (s.startsWith("84") && s.length() == 11) s = "0" + s.substring(2);
        return s.matches("^0[0-9]{9}$") ? s : null;
    }

    /** 0912345678 -> 0912***678 để hiện cho nhân viên / ghi log. */
    public static String mask(String phone) {
        if (phone == null || phone.length() != 10) return phone;
        return phone.substring(0, 4) + "***" + phone.substring(7);
    }
}
