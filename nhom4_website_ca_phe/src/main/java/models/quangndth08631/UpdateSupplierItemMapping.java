package models.quangndth08631;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/** Sửa biến thể được ánh xạ cho một mã hàng nhà cung cấp. */
public class UpdateSupplierItemMapping {

    private static final String SQL = """
            UPDATE supplier_item_mappings
            SET supplier_item_code = ?, variant_id = ?
            WHERE mapping_id = ? AND supplier_id = ?
            """;

    public boolean update(Connection connection, int mappingId, int supplierId,
                          String supplierItemCode, int variantId) throws SQLException {
        if (supplierItemCode == null || supplierItemCode.isBlank()) {
            throw new IllegalArgumentException("supplierItemCode is required");
        }
        try (PreparedStatement statement = connection.prepareStatement(SQL)) {
            statement.setString(1, supplierItemCode.trim());
            statement.setInt(2, variantId);
            statement.setInt(3, mappingId);
            statement.setInt(4, supplierId);
            return statement.executeUpdate() == 1;
        }
    }
}