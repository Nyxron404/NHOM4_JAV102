package controllers.minhpvth08530;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;

import java.io.IOException;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Lớp cha của các controller phần sản phẩm: trả JSON UTF-8, đọc tham số an toàn
 * và đổi lỗi nghiệp vụ / lỗi database thành thông báo tiếng Việt cho trang web.
 */
public abstract class BaseController extends HttpServlet {

    protected static final ZoneId VIETNAM = ZoneId.of("Asia/Ho_Chi_Minh");

    /** Quyền quản lý sản phẩm, biến thể, gói bán, giá bán, ảnh (bảng permissions). */
    public static final String PRODUCT_MANAGE = "PRODUCT_MANAGE";

    /** Xử lý GET, trả về đối tượng sẽ được chuyển thành JSON. */
    protected abstract Object handleGet(HttpServletRequest request) throws Exception;

    /** Xử lý POST theo tham số action, trả về đối tượng sẽ được chuyển thành JSON. */
    protected abstract Object handlePost(HttpServletRequest request) throws Exception;

    /**
     * Quyền cần có để gọi POST (thêm / sửa / xóa). null = chỉ cần đăng nhập.
     * Các controller phần sản phẩm trả PRODUCT_MANAGE để nhân viên quầy chỉ xem, không sửa được giá / biến thể.
     */
    protected String writePermission() {
        return null;
    }

    /** Thông báo khi thiếu quyền ghi. */
    protected String writeDeniedMessage() {
        return "Bạn không có quyền thực hiện thao tác này";
    }

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        handle(request, response, true);
    }

    @Override
    protected void doPost(HttpServletRequest request, HttpServletResponse response)
            throws ServletException, IOException {
        handle(request, response, false);
    }

    private void handle(HttpServletRequest request, HttpServletResponse response, boolean get)
            throws IOException {
        request.setCharacterEncoding("UTF-8");
        int status = 200;
        Object body;
        try {
            if (!get && writePermission() != null) {
                HttpSession session = AuthSession.current(request);
                if (session == null) {
                    throw new ApiException(401, "Phiên đăng nhập đã hết, hãy đăng nhập lại");
                }
                if (!AuthSession.can(session, writePermission())) {
                    throw new ApiException(403, writeDeniedMessage());
                }
            }
            body = get ? handleGet(request) : handlePost(request);
        } catch (ApiException exception) {
            status = exception.getStatus();
            body = error(exception.getMessage());
        } catch (NumberFormatException exception) {
            status = 400;
            body = error("Giá trị số không hợp lệ");
        } catch (IllegalArgumentException exception) {
            status = 400;
            body = error(exception.getMessage());
        } catch (IllegalStateException exception) {
            status = 409;
            body = error(exception.getMessage());
        } catch (SQLException exception) {
            status = sqlStatus(exception);
            body = error(sqlMessage(exception));
            if (status >= 500) {
                // 500 lỗi truy vấn, 503 không kết nối được: ghi log để xem nguyên nhân thật
                log("Lỗi database (SQLState " + exception.getSQLState() + ")", exception);
            }
        } catch (Exception exception) {
            status = 500;
            body = error("Lỗi hệ thống, vui lòng thử lại");
            log("Lỗi không mong muốn", exception);
        }
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        response.setHeader("Cache-Control", "no-store");
        PrintWriter writer = response.getWriter();
        writer.write(Json.stringify(body));
        writer.flush();
    }

    // ------------------------------------------------------------------ đọc tham số

    protected static String action(HttpServletRequest request) {
        String action = request.getParameter("action");
        if (action == null || action.isBlank()) {
            throw new IllegalArgumentException("Thiếu tham số action");
        }
        return action.strip();
    }

    protected static String text(HttpServletRequest request, String name) {
        String value = request.getParameter(name);
        return value == null || value.isBlank() ? null : value;
    }

    protected static Integer optionalInt(HttpServletRequest request, String name) {
        String value = text(request, name);
        return value == null ? null : Integer.valueOf(value.strip());
    }

    protected static int requiredInt(HttpServletRequest request, String name, String label) {
        Integer value = optionalInt(request, name);
        if (value == null) {
            throw new IllegalArgumentException("Thiếu " + label);
        }
        return value;
    }

    protected static BigDecimal money(HttpServletRequest request, String name, String label) {
        String value = text(request, name);
        if (value == null) {
            throw new IllegalArgumentException(label + " không được để trống");
        }
        String number = value.replace(" ", "").strip();
        if (number.matches("\\d{1,3}([.,]\\d{3})+")) {
            number = number.replace(".", "").replace(",", ""); // "255.000" -> 255000
        }
        return new BigDecimal(number);
    }

    /** Ô datetime-local ("2026-11-20T08:00") hiểu theo giờ Việt Nam; rỗng = null. */
    protected static OffsetDateTime dateTime(HttpServletRequest request, String name) {
        String value = text(request, name);
        if (value == null) {
            return null;
        }
        try {
            return LocalDateTime.parse(value.strip()).atZone(VIETNAM).toOffsetDateTime();
        } catch (DateTimeParseException exception) {
            throw new IllegalArgumentException("Ngày giờ không hợp lệ");
        }
    }

    protected static <E extends Enum<E>> E enumValue(HttpServletRequest request, String name,
                                                     Class<E> type) {
        String value = text(request, name);
        if (value == null) {
            return null;
        }
        try {
            return Enum.valueOf(type, value.strip().toUpperCase());
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Trạng thái không hợp lệ: " + value);
        }
    }

    /**
     * Người thao tác: user_id trong phiên đăng nhập (AuthSession). Không có phiên thì báo 401
     * (trước đây lấy "tài khoản ACTIVE đầu tiên" nên lịch sử giá có thể ghi sai người sửa).
     */
    protected static int currentUserId(HttpServletRequest request) {
        Integer userId = AuthSession.userId(request);
        if (userId == null) {
            throw new ApiException(401, "Phiên đăng nhập đã hết, hãy đăng nhập lại");
        }
        return userId;
    }

    protected static <T> T found(T value, String label) {
        if (value == null || Boolean.FALSE.equals(value)) {
            throw new ApiException(404, "Không tìm thấy " + label);
        }
        return value;
    }

    protected static Map<String, Object> ok(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", true);
        body.put("message", message);
        return body;
    }

    protected static Map<String, Object> ok(String message, String key, Object value) {
        Map<String, Object> body = ok(message);
        body.put(key, value);
        return body;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ok", false);
        body.put("error", message);
        return body;
    }

    // ------------------------------------------------------------------ lỗi database

    private static final String[][] CONSTRAINT_MESSAGES = {
        {"products_product_code_key", "Mã sản phẩm đã tồn tại"},
        {"product_variants_variant_code_key", "Mã biến thể đã tồn tại"},
        {"ux_products_species_region", "Sản phẩm này đã có (trùng loài cà phê và vùng trồng)"},
        {"variant_weight_min_stock_min_stock_level_check", "Tồn tối thiểu không được âm"},
        {"ux_variant_attributes",
            "Biến thể này đã có (trùng sản phẩm, giống, sơ chế, mức rang và độ xay)"},
        {"ck_variant_grind", "Biến thể đang bán phải có độ xay"},
        {"product_variants_weight_g_check", "Khối lượng phải lớn hơn 0 gram"},
        {"product_variants_min_stock_level_check", "Tồn tối thiểu không được âm"},
        {"lots_sale_price_check", "Giá bán không được âm"},
        {"variant_images_public_id_key", "Ảnh này đã được lưu"},
        {"users_username_key", "Tên đăng nhập đã tồn tại"},
        {"users_email_key", "Email đã được tài khoản khác sử dụng"},
        {"_fkey", "Dữ liệu liên quan không tồn tại hoặc đang được sử dụng"},
    };

    private static int sqlStatus(SQLException exception) {
        String state = exception.getSQLState();
        if (state == null) {
            return 500;
        }
        return switch (state) {
            case "P0001" -> 400;   // 13/12 RAISE EXCEPTION của trigger / hàm nghiệp vụ: thông báo tiếng Việt cho người dùng
            case "23505", "23503" -> 409;
            case "23514", "23502", "22001", "22003", "22P02" -> 400;
            case "08001", "08006", "08004", "28P01", "3D000" -> 503;
            default -> 500;
        };
    }

    private static String sqlMessage(SQLException exception) {
        // 13/12 Quy tắc nghiệp vụ trong DB (VD chặn NCC lệch vùng, thuộc tính NCC chưa khai): hiện đúng câu báo
        if ("P0001".equals(exception.getSQLState())) {
            if (exception instanceof org.postgresql.util.PSQLException pg && pg.getServerErrorMessage() != null) {
                return pg.getServerErrorMessage().getMessage();
            }
            return String.valueOf(exception.getMessage()).replaceFirst("^ERROR:\\s*", "").split("\\R")[0];
        }
        String text = String.valueOf(exception.getMessage());
        for (String[] pair : CONSTRAINT_MESSAGES) {
            if (text.contains(pair[0])) {
                return pair[1];
            }
        }
        String state = String.valueOf(exception.getSQLState());
        return switch (state) {
            case "23514", "23502" -> "Dữ liệu không thỏa ràng buộc của hệ thống";
            case "22001" -> "Dữ liệu nhập quá dài";
            case "22003" -> "Giá trị số quá lớn";
            case "08001", "08006", "08004", "28P01", "3D000" -> "Không kết nối được cơ sở dữ liệu";
            default -> "Lỗi cơ sở dữ liệu";
        };
    }
}
