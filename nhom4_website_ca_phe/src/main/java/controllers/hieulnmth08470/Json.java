package controllers.hieulnmth08470;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collection;
import java.util.Map;

import jakarta.servlet.http.HttpServletResponse;

/**
 * Đổi dữ liệu Java sang chuỗi JSON để gửi cho JavaScript (không cần thư viện Gson/Jackson).
 * Hỗ trợ: null, String, số, Boolean, enum, Map, List/Collection và model (đọc qua các hàm getXxx()).
 * VD: GrowingRegion -> {"regionId":1,"provinceId":1,"regionName":"Cầu Đất",...}
 */
// Bộ chuyển đối tượng Java -> JSON tự viết, dùng cho các API danh mục
public final class Json {

    // Lớp chỉ có hàm static, không cho tạo đối tượng
    private Json() {}

    /** Ghi JSON ra response với mã HTTP (200 OK, 400 lỗi nhập, 404, 409, 500...). */
    // Gửi JSON về trình duyệt kèm mã HTTP
    public static void send(HttpServletResponse resp, int status, Object data) throws IOException {
        resp.setStatus(status);
        // Báo trình duyệt đây là JSON mã UTF-8
        resp.setContentType("application/json; charset=UTF-8");
        resp.getWriter().write(stringify(data));
    }

    // Đổi 1 giá trị bất kỳ thành chuỗi JSON
    public static String stringify(Object value) {
        StringBuilder sb = new StringBuilder();
        write(sb, value);
        return sb.toString();
    }

    // Ghi đệ quy theo kiểu dữ liệu
    private static void write(StringBuilder sb, Object v) {
        // null -> null
        if (v == null) {
            sb.append("null");
        // Chuỗi -> "..." có thoát ký tự đặc biệt
        } else if (v instanceof String s) {
            writeString(sb, s);
        // Số và true/false ghi thẳng
        } else if (v instanceof Number || v instanceof Boolean) {
            sb.append(v);
        // Enum -> tên hằng, VD "ACTIVE"
        } else if (v instanceof Enum<?> e) {
            writeString(sb, e.name());
        // Map -> object {khóa: giá trị}
        } else if (v instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(sb, String.valueOf(entry.getKey()));
                sb.append(':');
                write(sb, entry.getValue());
            }
            sb.append('}');
        // List / Collection -> mảng [...]
        } else if (v instanceof Collection<?> list) {
            sb.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) sb.append(',');
                first = false;
                write(sb, item);
            }
            sb.append(']');
        // Còn lại coi là model: đọc qua các hàm getXxx()
        } else {
            writeBean(sb, v);
        }
    }

    /** Model: mỗi hàm public getXxx() (không tham số) thành 1 thuộc tính "xxx". */
    // Duyệt mọi hàm public getXxx() không tham số
    private static void writeBean(StringBuilder sb, Object bean) {
        sb.append('{');
        boolean first = true;
        for (Method m : bean.getClass().getMethods()) {
            String name = m.getName();
            // Bỏ getClass, hàm có tham số, hàm static
            if (!name.startsWith("get") || name.equals("getClass") || name.length() == 3
                    || m.getParameterCount() != 0 || Modifier.isStatic(m.getModifiers())) {
                continue;
            }
            Object value;
            try {
                // Gọi hàm get để lấy giá trị
                value = m.invoke(bean);
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Không đọc được " + name, e);
            }
            if (!first) sb.append(',');
            first = false;
            // getRegionName -> "regionName" (chữ đầu viết thường)
            writeString(sb, Character.toLowerCase(name.charAt(3)) + name.substring(4));
            sb.append(':');
            write(sb, value);
        }
        sb.append('}');
    }

    // Ghi chuỗi trong dấu nháy kép, thoát các ký tự đặc biệt
    private static void writeString(StringBuilder sb, String s) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                // Đổi dấu nhỏ hơn thành mã unicode 003c để chuỗi không phá thẻ HTML khi chèn vào trang
                case '<' -> sb.append("\\u003c");   // an toàn khi chuỗi JSON nằm trong HTML
                default -> {
                    // Ký tự điều khiển khác -> mã unicode 4 chữ số
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
                }
            }
        }
        sb.append('"');
    }
}
