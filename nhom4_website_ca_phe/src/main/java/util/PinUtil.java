package util;

public final class PinUtil {
    private static final SecureRandom RND = new SecureRandom();
    private static final byte[] PEPPER;
    static {
        String p = System.getenv("PIN_PEPPER");
        if (p == null || p.length() < 32) throw new IllegalStateException("Thiếu biến môi trường PIN_PEPPER");
        PEPPER = p.getBytes(StandardCharsets.UTF_8);
    }

    public static String generate(String charset, int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(charset.charAt(RND.nextInt(charset.length())));
        return sb.toString();
    }

    public static String hmac(String pin) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(PEPPER, "HmacSHA256"));
            byte[] h = mac.doFinal(pin.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : h) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    public static boolean isValidFormat(String pin, String charset, int length) {
        if (pin == null || pin.length() != length) return false;
        for (char ch : pin.toCharArray()) if (charset.indexOf(ch) < 0) return false;
        return true;
    }
}
