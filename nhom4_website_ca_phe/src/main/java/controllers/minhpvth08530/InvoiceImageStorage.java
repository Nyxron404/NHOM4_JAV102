package controllers.minhpvth08530;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;
import jakarta.servlet.ServletContext;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Lưu ảnh hóa đơn nhà cung cấp (phiếu nhập tạo bằng quét ảnh AI).
 *   Có CLOUDINARY_URL: upload lên Cloudinary thư mục coffee-shop/purchase-invoices.
 *   Chưa cấu hình: lưu webapp/uploads/invoices (chạy trên máy cá nhân).
 */
public final class InvoiceImageStorage {

    public static final long MAX_BYTES = 10L * 1024 * 1024;
    private static final String FOLDER = "coffee-shop/purchase-invoices";
    private static final String LOCAL_PREFIX = "local/invoices/";
    private static final Pattern LOCAL_FILE = Pattern.compile("[0-9a-f-]{36}\\.(jpg|png|webp)");

    public record Stored(String url, String publicId) {}

    private final ServletContext context;

    public InvoiceImageStorage(ServletContext context) {
        this.context = context;
    }

    /** Đuôi file theo Content-Type; không phải ảnh jpg/png/webp thì null */
    public static String extension(String contentType) {
        if (contentType == null) return null;
        return switch (contentType.toLowerCase().split(";")[0].strip()) {
            case "image/jpeg", "image/jpg" -> "jpg";
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> null;
        };
    }

    public Stored save(byte[] data, String extension, String contextPath) throws IOException {
        Cloudinary cloudinary = cloudinary();
        if (cloudinary != null) {
            Map<?, ?> result = cloudinary.uploader().upload(data,
                    ObjectUtils.asMap("folder", FOLDER, "resource_type", "image"));
            return new Stored(String.valueOf(result.get("secure_url")), String.valueOf(result.get("public_id")));
        }
        // Không có CLOUDINARY_URL: lưu tạm trên ổ máy chủ (chỉ hợp khi chạy trên máy cá nhân)
        context.log("Chưa đặt CLOUDINARY_URL: ảnh hóa đơn lưu trên ổ máy chủ, sẽ mất khi deploy lại");
        String fileName = UUID.randomUUID() + "." + extension;
        Path folder = localFolder();
        Files.createDirectories(folder);
        Files.write(folder.resolve(fileName), data);
        return new Stored(contextPath + "/uploads/invoices/" + fileName, LOCAL_PREFIX + fileName);
    }

    /** Xóa ảnh khi lưu phiếu bị lỗi sau khi đã upload; lỗi chỉ ghi log */
    public void delete(String publicId) {
        if (publicId == null || publicId.isBlank()) return;
        try {
            if (publicId.startsWith(LOCAL_PREFIX)) {
                String fileName = publicId.substring(LOCAL_PREFIX.length());
                if (LOCAL_FILE.matcher(fileName).matches()) Files.deleteIfExists(localFolder().resolve(fileName));
                return;
            }
            Cloudinary cloudinary = cloudinary();
            if (cloudinary != null) cloudinary.uploader().destroy(publicId, ObjectUtils.emptyMap());
        } catch (IOException | RuntimeException e) {
            context.log("Không xóa được ảnh hóa đơn " + publicId, e);
        }
    }

    private Path localFolder() throws IOException {
        String realPath = context.getRealPath("/uploads/invoices");
        if (realPath == null) throw new IOException("Chưa cấu hình CLOUDINARY_URL và server không cho lưu file local");
        return Path.of(realPath);
    }

    private static Cloudinary cloudinary() {
        String url = cloudinaryUrl();
        return url == null ? null : new Cloudinary(url);
    }

    /**
     * Đọc biến môi trường CLOUDINARY_URL (nhóm dùng chung, dạng cloudinary://API_KEY:API_SECRET@CLOUD_NAME).
     * System property cùng tên được ưu tiên (chạy local: -DCLOUDINARY_URL=...). Chịu được lỗi dán hay gặp:
     * có dấu nháy bao quanh, hoặc dán cả "CLOUDINARY_URL=cloudinary://..." vào ô giá trị trên Render.
     * Không có / sai dạng -> null (lưu ảnh vào ổ máy chủ, sẽ MẤT khi deploy lại trên Render).
     */
    public static String cloudinaryUrl() {
        String url = System.getProperty("CLOUDINARY_URL");
        if (url == null || url.isBlank()) url = System.getenv("CLOUDINARY_URL");
        if (url == null) return null;
        url = url.strip();
        if (url.startsWith("CLOUDINARY_URL=")) url = url.substring("CLOUDINARY_URL=".length()).strip();
        if (url.length() > 1 && (url.startsWith("\"") && url.endsWith("\"") || url.startsWith("'") && url.endsWith("'"))) {
            url = url.substring(1, url.length() - 1).strip();
        }
        if (url.isEmpty()) return null;
        if (!url.startsWith("cloudinary://")) {
            System.err.println("CLOUDINARY_URL không đúng dạng cloudinary://API_KEY:API_SECRET@CLOUD_NAME, ảnh hóa đơn sẽ lưu trên ổ máy chủ");
            return null;
        }
        return url;
    }
}
