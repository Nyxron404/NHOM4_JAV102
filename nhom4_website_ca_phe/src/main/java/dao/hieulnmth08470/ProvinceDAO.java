package dao.hieulnmth08470;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import models.hieulnmth08470.catalog.Province;

/** Tỉnh/thành (34 đơn vị từ 01/07/2025, kèm tên tỉnh cũ đã sáp nhập): chỉ đọc, dùng làm danh sách chọn khi thêm/sửa vùng trồng. */
// Chỉ đọc bảng provinces; dùng cho ô chọn tỉnh ở UC18-UC21 vùng trồng
public class ProvinceDAO extends BaseDAO {

    // Lấy tất cả tỉnh/thành, sắp theo tên
    public List<Province> getAll() throws SQLException {
        List<Province> list = new ArrayList<>();
        String sql = "SELECT province_id, province_name, former_names FROM provinces ORDER BY province_name";
        try (Connection con = open();
                PreparedStatement ps = con.prepareStatement(sql);
                ResultSet rs = ps.executeQuery()) {
            // Mỗi dòng kết quả -> 1 đối tượng Province
            while (rs.next()) {
                Province p = new Province();
                p.setProvinceId(rs.getInt("province_id"));
                p.setProvinceName(rs.getString("province_name"));
                p.setFormerNames(rs.getString("former_names"));
                list.add(p);
            }
        }
        return list;
    }
}
