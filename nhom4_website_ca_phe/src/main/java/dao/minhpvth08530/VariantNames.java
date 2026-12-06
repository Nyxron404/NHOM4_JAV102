package dao.minhpvth08530;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Quy tắc tên biến thể (phương án "lưu tên đầy đủ"):
 * variant_name = tên gốc + giống + sơ chế, ghép sẵn khi lưu, nên POS / hóa đơn / kho / báo cáo
 * đọc thẳng variant_name là đúng, không phải ghép lại ở từng nơi.
 * <ul>
 *   <li>Phần giống / sơ chế đã có trong tên gốc thì không thêm (không bị "Bourbon Bourbon").</li>
 *   <li>Nối chồng: "Tây Nguyên Robusta" + "Robusta TR4" -> "Tây Nguyên Robusta TR4".</li>
 * </ul>
 * Cùng thuật toán với các hàm composeName / baseOfName / isAutoName trong minhpvth08530.js.
 */
final class VariantNames {

    private VariantNames() {}

    private static String norm(String text) {
        return text == null ? "" : Normalizer.normalize(text, Normalizer.Form.NFC)
                .toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }

    /** Tên lưu = tên gốc + giống + sơ chế (bỏ phần đã có). */
    static String compose(String base, String varietyName, String processName) {
        String name = base == null ? "" : base.trim().replaceAll("\\s+", " ");
        for (String part : new String[] {varietyName, processName}) {
            if (part == null || part.isBlank() || norm(name).contains(norm(part))) {
                continue;
            }
            List<String> nameWords = name.isEmpty() ? List.of() : Arrays.asList(name.split(" "));
            List<String> partWords = Arrays.asList(part.trim().split("\\s+"));
            int k = Math.min(nameWords.size(), partWords.size());
            while (k > 0 && !norm(String.join(" ", nameWords.subList(nameWords.size() - k, nameWords.size())))
                    .equals(norm(String.join(" ", partWords.subList(0, k))))) {
                k--;
            }
            List<String> rest = partWords.subList(k, partWords.size());
            if (!rest.isEmpty()) {
                name = (name + " " + String.join(" ", rest)).trim();
            }
        }
        return name;
    }

    /** Tách tên gốc: bỏ đuôi "giống sơ chế" / "giống" / "sơ chế" nếu tên kết thúc bằng chúng. */
    static String baseOf(String name, String varietyName, String processName) {
        String text = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        List<String> suffixes = new ArrayList<>();
        if (varietyName != null && processName != null) suffixes.add(varietyName + " " + processName);
        if (varietyName != null) suffixes.add(varietyName);
        if (processName != null) suffixes.add(processName);
        for (String suffix : suffixes) {
            String s = suffix.trim().replaceAll("\\s+", " ");
            if (norm(text).endsWith(" " + norm(s))) {
                return text.substring(0, text.length() - s.length()).trim();
            }
        }
        return text;
    }

    /** Tên còn đúng là tên tự sinh theo giống / sơ chế hiện tại (người dùng chưa tự sửa)? */
    static boolean isAuto(String name, String varietyName, String processName) {
        String current = name == null ? "" : name.trim().replaceAll("\\s+", " ");
        return compose(baseOf(current, varietyName, processName), varietyName, processName).equals(current);
    }
}
