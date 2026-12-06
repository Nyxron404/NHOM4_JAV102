package models.quangndth08631;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;

/** Tồn kho hiện tại theo biến thể và theo lô từ v_variant_stock và v_lot_stock. */
public class InventoryReport {

    private static final String SQL = """
            SELECT pv.variant_id, pv.variant_code, pv.variant_name, pv.min_stock_level,
                   vs.quantity_on_hand AS variant_quantity_on_hand,
                   vs.is_low_stock,
                   ls.lot_id, ls.lot_code, ls.roast_date, ls.expiry_date,
                   ls.unit_cost, ls.sale_price, ls.quantity_on_hand AS lot_quantity_on_hand
            FROM product_variants pv
            JOIN v_variant_stock vs ON vs.variant_id = pv.variant_id
            LEFT JOIN v_lot_stock ls ON ls.variant_id = pv.variant_id
            ORDER BY pv.variant_code, ls.expiry_date, ls.lot_id
            """;

    public List<Map<String, Object>> get(Connection connection) throws SQLException {
        return JdbcReportQuery.query(connection, SQL);
    }
}