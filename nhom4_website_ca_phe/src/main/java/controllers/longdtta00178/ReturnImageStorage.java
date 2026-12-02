package controllers.longdtta00178;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.cloudinary.Cloudinary;
import com.cloudinary.utils.ObjectUtils;

import jakarta.servlet.ServletContext;

/**
 * Lưu ảnh bằng chứng đổi / trả (chụp webcam, UC 182).
 *   Có CLOUDINARY_URL: upload lên Cloudinary thư mục coffee-shop/returns, lưu secure_url + public_id.
 *   Chưa cấu hình: lưu webapp/uploads/returns để chạy trên máy cá nhân (public_id "local/returns/<uuid>.jpg").
 * Cùng cách làm với ImageStorage của phần sản phẩm (lớp đó chỉ dùng trong package minhpvth08530).
 */
public final class ReturnImageStorage {

    public static final long MAX_BYTES = 5L * 1024 * 1024;
    public static final int MAX_IMAGES = 4;
    private static final String FOLDER = "coffee-shop/returns";
    private static final String LOCAL_PREFIX = "local/returns/";
    private static final Pattern LOCAL_FILE = Pattern.compile("[0-9a-f-]{36}\\.(jpg|png|webp)");

    public record Stored(String url, String publicId) {}

    private final ServletContext context;

    public ReturnImageStorage(ServletContext context) {
        this.context = context;
    }

    /** Đuôi file theo Content-Type; không phải ảnh thì null */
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
        String fileName = UUID.randomUUID() + "." + extension;
        Path folder = localFolder();
        Files.createDirectories(folder);
        Files.write(folder.resolve(fileName), data);
        return new Stored(contextPath + "/uploads/returns/" + fileName, LOCAL_PREFIX + fileName);
    }

    /** Xóa ảnh (dùng khi lưu phiếu lỗi sau khi đã upload); lỗi chỉ ghi log */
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
            context.log("Không xóa được ảnh đổi/trả " + publicId, e);
        }
    }

    private Path localFolder() throws IOException {
        String realPath = context.getRealPath("/uploads/returns");
        if (realPath == null) throw new IOException("Chưa cấu hình CLOUDINARY_URL và server không cho lưu file local");
        return Path.of(realPath);
    }

    private static Cloudinary cloudinary() {
        String url = System.getProperty("CLOUDINARY_URL");
        if (url == null || url.isBlank()) url = System.getenv("CLOUDINARY_URL");
        return url == null || url.isBlank() ? null : new Cloudinary(url.strip());
    }
}