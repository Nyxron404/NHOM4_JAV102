package dao.longdtta00178;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import uri.DBConnect;

/**
 * [153] CHI TIẾT HÓA ĐƠN 4 KHỐI (trang longdtta001782)
 *   Khối 1 general      : thông tin chung, trạng thái các trục, người tạo / thu tiền, tiền
 *   Khối 2 lines        : hàng đã xuất theo lô (+ số đã đổi/trả)
 *          returns      : hàng nhận về (phiếu đổi/trả, lô, kho đích)
 *          returnImages : ảnh bằng chứng đổi/trả
 *   Khối 3 payments     : dòng tiền thu vào / chi hoàn
 *   Khối 4 timeline     : lịch sử thao tác (sự kiện dữ liệu + audit_logs)
 * Mỗi dòng trả về Map khóa camelCase (sales_invoice_id -> salesInvoiceId).
 */
public class InvoiceDetailDAO {

    private static final String SQL_GENERAL = """
            SELECT si.sales_invoice_id, si.invoice_no, si.order_status, si.payment_status,
                   si.return_status, si.refund_status,
                   si.has_exchange, si.has_return, si.has_defect, si.has_rejected_return,
                   si.created_at, si.confirmed_at, si.cancelled_at, si.cancel_reason, si.is_restocked, si.print_count,
                   u.username AS account_username,
                   -- 10/12: nhân viên dùng tài khoản riêng (không còn operator) -> lấy tên tài khoản thao tác
                   COALESCE(oc.operator_code || ' · ' || oc.full_name, u.full_name) AS created_operator_name,
                   COALESCE(ocf.operator_code || ' · ' || ocf.full_name,
                            (SELECT uc.full_name FROM payments pc JOIN users uc ON uc.user_id = pc.confirmed_by
                              WHERE pc.sales_invoice_id = si.sales_invoice_id AND pc.status = 'SUCCESS'
                                AND pc.payment_kind = 'CHARGE' ORDER BY pc.paid_at DESC LIMIT 1)) AS confirmed_operator_name,
                   COALESCE(ocn.operator_code || ' · ' || ocn.full_name, (SELECT uu.full_name FROM users uu WHERE uu.user_id = si.cancelled_by)) AS cancelled_operator_name,
                   t.total_amount, t.discount_amount, t.discount_reclaim, t.net_amount,
                   (SELECT v.code FROM voucher_redemptions vr JOIN vouchers v ON v.voucher_id = vr.voucher_id
                     WHERE vr.sales_invoice_id = si.sales_invoice_id AND vr.status IN ('HELD','APPLIED','RETURNED')
                     ORDER BY vr.redemption_id DESC LIMIT 1) AS voucher_code,
                   COALESCE(p.paid, 0) AS paid_amount, COALESCE(p.refunded, 0) AS refunded_amount,
                   COALESCE(p.paid, 0) - COALESCE(p.refunded, 0) AS net_revenue,
                   -- hạn đổi / trả tính từ đơn gốc đầu tiên: đơn đổi kế thừa hạn của đơn đã đổi (08/12)
                   fn_return_root_at(si.sales_invoice_id) + make_interval(days => s.max_days) AS return_deadline,
                   (SELECT o.invoice_no FROM sales_returns r JOIN sales_invoices o ON o.sales_invoice_id = r.sales_invoice_id
                     WHERE r.new_invoice_id = si.sales_invoice_id LIMIT 1) AS parent_invoice_no,
                   (SELECT r.return_no FROM sales_returns r WHERE r.new_invoice_id = si.sales_invoice_id LIMIT 1) AS parent_return_no,
                   COALESCE((SELECT SUM(pc.amount) FROM payments pc
                             JOIN payment_methods mc ON mc.payment_method_id = pc.payment_method_id
                             WHERE pc.sales_invoice_id = si.sales_invoice_id AND pc.status = 'SUCCESS'
                               AND pc.payment_kind = 'CHARGE' AND mc.method_code = 'EXCHANGE_CREDIT'), 0) AS exchange_credit_used,
                   (SELECT string_agg(n.invoice_no, ', ') FROM sales_returns r JOIN sales_invoices n ON n.sales_invoice_id = r.new_invoice_id
                     WHERE r.sales_invoice_id = si.sales_invoice_id) AS child_invoice_nos,
                   -- 10/12: khách thành viên gắn với đơn (đổi / trả chỉ nhận đơn đã gắn)
                   si.customer_id, cu.display_name AS customer_name, cu.phone AS customer_phone, cu.status AS customer_status,
                   mt.tier_name AS customer_tier, mt.color_hex AS customer_tier_color,
                   si.customer_link_method, si.customer_linked_at
            FROM sales_invoices si
            JOIN users u ON u.user_id = si.created_by
            LEFT JOIN customers cu ON cu.customer_id = si.customer_id
            LEFT JOIN membership_tiers mt ON mt.tier_id = cu.tier_id
            LEFT JOIN operators oc  ON oc.operator_id  = si.created_operator_id
            LEFT JOIN operators ocf ON ocf.operator_id = si.confirmed_operator_id
            LEFT JOIN operators ocn ON ocn.operator_id = si.cancelled_operator_id
            JOIN v_sales_invoice_totals t ON t.sales_invoice_id = si.sales_invoice_id
            LEFT JOIN (SELECT sales_invoice_id,
                              SUM(amount) FILTER (WHERE payment_kind = 'CHARGE') AS paid,
                              SUM(amount) FILTER (WHERE payment_kind = 'REFUND') AS refunded
                       FROM payments WHERE status = 'SUCCESS' GROUP BY sales_invoice_id) p
                   ON p.sales_invoice_id = si.sales_invoice_id
            CROSS JOIN (SELECT COALESCE(MAX(setting_value::int), 7) AS max_days
                        FROM system_settings WHERE setting_key = 'return.max_days') s
            WHERE si.sales_invoice_id = ?
            """;

    private static final String SQL_LINES = """
            SELECT l.sales_line_id, a.allocation_id, pv.variant_code, pr.product_name, pv.variant_name,
                   gs.grind_name, gs.is_whole_bean, COALESCE(lt.weight_g, l.weight_g) AS weight_g,
                   lt.lot_code, lt.expiry_date::text AS expiry_date,
                   a.quantity, l.unit_price, a.quantity * l.unit_price AS amount,
                   COALESCE((SELECT SUM(rl.quantity) FROM sales_return_lines rl
                             JOIN sales_returns sr ON sr.sales_return_id = rl.sales_return_id
                             WHERE rl.allocation_id = a.allocation_id AND sr.status = 'APPROVED'), 0) AS returned_qty,
                   (SELECT string_agg(sr.return_no || '|' || sr.request_type || '|' || rl.quantity, ',' ORDER BY sr.created_at)
                    FROM sales_return_lines rl
                    JOIN sales_returns sr ON sr.sales_return_id = rl.sales_return_id
                    WHERE rl.allocation_id = a.allocation_id AND sr.status = 'APPROVED') AS return_slips
            FROM sales_invoice_lines l
            JOIN product_variants pv  ON pv.variant_id = l.variant_id
            JOIN products pr          ON pr.product_id = pv.product_id
            JOIN grind_sizes gs       ON gs.grind_size_id = pv.grind_size_id
            JOIN sales_line_allocations a ON a.sales_line_id = l.sales_line_id
            JOIN lots lt              ON lt.lot_id = a.lot_id
            WHERE l.sales_invoice_id = ?
            ORDER BY l.sales_line_id, lt.expiry_date
            """;

    private static final String SQL_RETURNS = """
            SELECT sr.sales_return_id, sr.return_no, sr.request_type, sr.channel, sr.status, sr.reason, sr.review_note,
                   sr.created_at, sr.reviewed_at, ni.invoice_no AS new_invoice_no, sr.new_invoice_id,
                   (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = sr.customer_id) AS customer_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = sr.customer_id) AS customer_phone, sr.refund_pref, sr.pickup_status,
                   COALESCE(oc.operator_code || ' · ' || oc.full_name, (SELECT uu.full_name FROM users uu WHERE uu.user_id = sr.created_by)) AS created_operator_name,
                   COALESCE(orv.operator_code || ' · ' || orv.full_name, (SELECT uu.full_name FROM users uu WHERE uu.user_id = sr.reviewed_by)) AS reviewed_operator_name,
                   rl.return_line_id, pv.variant_code, pv.variant_name, lt.weight_g, lt.lot_code, rl.quantity,
                   rl.item_condition, rl.defect_status,
                   ni.order_status AS new_invoice_status,
                   (SELECT COALESCE(SUM(rv.quantity * lv.unit_price), 0) FROM sales_return_lines rv
                     JOIN sales_line_allocations av ON av.allocation_id = rv.allocation_id
                     JOIN sales_invoice_lines lv    ON lv.sales_line_id = av.sales_line_id
                    WHERE rv.sales_return_id = sr.sales_return_id) AS return_value,
                   (SELECT COALESCE(SUM(pr.amount), 0) FROM payments pr
                     JOIN payment_methods mr ON mr.payment_method_id = pr.payment_method_id
                    WHERE pr.sales_return_id = sr.sales_return_id AND pr.status = 'SUCCESS'
                      AND pr.payment_kind = 'REFUND' AND mr.method_code = 'EXCHANGE_CREDIT') AS credit_amount,
                   (SELECT COALESCE(SUM(pr.amount), 0) FROM payments pr
                     JOIN payment_methods mr ON mr.payment_method_id = pr.payment_method_id
                    WHERE pr.sales_return_id = sr.sales_return_id AND pr.status = 'SUCCESS'
                      AND pr.payment_kind = 'REFUND' AND mr.method_code <> 'EXCHANGE_CREDIT') AS cash_back_amount,
                   (SELECT COALESCE(SUM(ln.quantity * ln.unit_price), 0) FROM sales_invoice_lines ln
                    WHERE ln.sales_invoice_id = sr.new_invoice_id) AS new_invoice_total
            FROM sales_returns sr
            LEFT JOIN sales_invoices ni  ON ni.sales_invoice_id = sr.new_invoice_id
            LEFT JOIN operators oc       ON oc.operator_id = sr.created_operator_id
            LEFT JOIN operators orv      ON orv.operator_id = sr.reviewed_operator_id
            LEFT JOIN sales_return_lines rl ON rl.sales_return_id = sr.sales_return_id
            LEFT JOIN sales_line_allocations a ON a.allocation_id = rl.allocation_id
            LEFT JOIN lots lt            ON lt.lot_id = a.lot_id
            LEFT JOIN sales_invoice_lines l ON l.sales_line_id = a.sales_line_id
            LEFT JOIN product_variants pv ON pv.variant_id = l.variant_id
            WHERE sr.sales_invoice_id = ?
            ORDER BY sr.created_at, rl.return_line_id
            """;

    private static final String SQL_IMAGES = """
            SELECT r.return_no, r.sales_return_id, i.image_url, i.captured_at
            FROM sales_return_images i JOIN sales_returns r ON r.sales_return_id = i.sales_return_id
            WHERE r.sales_invoice_id = ?
            ORDER BY i.captured_at
            """;

    private static final String SQL_PAYMENTS = """
            SELECT p.payment_id, p.payment_kind, pm.method_code, pm.method_name, p.amount, p.status,
                   p.created_at, p.paid_at, p.cash_received, p.change_amount,
                   g.reference_code, g.gateway_txn_no, g.bank_code,
                   COALESCE(o.operator_code || ' · ' || o.full_name, (SELECT uu.full_name FROM users uu WHERE uu.user_id = p.confirmed_by)) AS operator_name, sr.return_no,
                   sr.sales_return_id, (SELECT cu.display_name FROM customers cu WHERE cu.customer_id = sr.customer_id) AS slip_name, (SELECT cu.phone FROM customers cu WHERE cu.customer_id = sr.customer_id) AS slip_phone,
                   f.receiver_name, f.receiver_phone, f.receiver_note, f.bank_name, f.account_last4, f.account_holder,
                   f.bank_txn_ref, f.image_url AS proof_image, f.note AS proof_note, f.is_auto,
                   (f.payment_id IS NOT NULL) AS has_proof
            FROM payments p
            JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
            LEFT JOIN payment_gateway_transactions g ON g.payment_id = p.payment_id
            LEFT JOIN operators o ON o.operator_id = p.operator_id
            LEFT JOIN sales_returns sr ON sr.sales_return_id = p.sales_return_id
            LEFT JOIN refund_proofs f ON f.payment_id = p.payment_id
            WHERE p.sales_invoice_id = ?
            ORDER BY p.created_at
            """;

    /** Sự kiện từ dữ liệu (tạo đơn, nhận tiền, xác nhận) + audit_logs của đơn, phiếu đổi/trả, giao dịch */
    private static final String SQL_TIMELINE = """
            SELECT t.at, t.action, t.note, t.amount, t.method_name, t.account_username, t.operator_name
            FROM (
              SELECT si.created_at AS at, 1 AS seq, 'CREATE_INVOICE'::text AS action, NULL::text AS note,
                     NULL::numeric AS amount, NULL::text AS method_name,
                     u.username AS account_username, COALESCE(o.operator_code || ' · ' || o.full_name, u.full_name) AS operator_name
              FROM sales_invoices si
              JOIN users u ON u.user_id = si.created_by
              LEFT JOIN operators o ON o.operator_id = si.created_operator_id
              WHERE si.sales_invoice_id = ?
              UNION ALL
              SELECT p.paid_at, 2,
                     CASE WHEN p.payment_kind = 'CHARGE' THEN 'PAYMENT_RECEIVED'
                          WHEN pm.method_code = 'EXCHANGE_CREDIT' THEN 'CREDIT_TO_EXCHANGE'
                          WHEN f.is_auto THEN 'REFUND_AUTO' ELSE 'REFUND_PAID' END,
                     CASE WHEN pm.method_code = 'EXCHANGE_CREDIT' THEN concat_ws(' → ', sr.return_no, ni.invoice_no)
                          WHEN p.payment_kind = 'REFUND' THEN sr.return_no END,
                     p.amount, CASE WHEN pm.method_code = 'EXCHANGE_CREDIT' THEN NULL ELSE pm.method_name END,
                     u.username, COALESCE(o.operator_code || ' · ' || o.full_name, u.full_name)
              FROM payments p
              JOIN payment_methods pm ON pm.payment_method_id = p.payment_method_id
              LEFT JOIN users u ON u.user_id = p.confirmed_by
              LEFT JOIN operators o ON o.operator_id = p.operator_id
              LEFT JOIN sales_returns sr ON sr.sales_return_id = p.sales_return_id
              LEFT JOIN sales_invoices ni ON ni.sales_invoice_id = sr.new_invoice_id
              LEFT JOIN refund_proofs f ON f.payment_id = p.payment_id
              WHERE p.sales_invoice_id = ? AND p.status = 'SUCCESS'
              UNION ALL
              -- Tài khoản xác nhận = tài khoản ghi nhận lần thu tiền cuối (không có thì tài khoản tạo đơn)
              SELECT si.confirmed_at, 3, 'CONFIRM_INVOICE', NULL, NULL, NULL,
                     COALESCE((SELECT uc.username FROM payments pc JOIN users uc ON uc.user_id = pc.confirmed_by
                               WHERE pc.sales_invoice_id = si.sales_invoice_id AND pc.status = 'SUCCESS'
                                 AND pc.payment_kind = 'CHARGE' ORDER BY pc.paid_at DESC LIMIT 1), uo.username),
                     COALESCE(o.operator_code || ' · ' || o.full_name,
                              (SELECT uc.full_name FROM payments pc JOIN users uc ON uc.user_id = pc.confirmed_by
                                WHERE pc.sales_invoice_id = si.sales_invoice_id AND pc.status = 'SUCCESS'
                                  AND pc.payment_kind = 'CHARGE' ORDER BY pc.paid_at DESC LIMIT 1), uo.full_name)
              FROM sales_invoices si
              JOIN users uo ON uo.user_id = si.created_by
              LEFT JOIN operators o ON o.operator_id = si.confirmed_operator_id
              WHERE si.sales_invoice_id = ? AND si.confirmed_at IS NOT NULL
              UNION ALL
              SELECT a.created_at, 4, a.action,
                     CASE WHEN a.entity_type = 'sales_returns'
                          THEN (SELECT concat_ws(' → ', r.return_no, n.invoice_no) FROM sales_returns r
                                LEFT JOIN sales_invoices n ON n.sales_invoice_id = r.new_invoice_id
                                WHERE r.sales_return_id = a.entity_id)
                          WHEN jsonb_typeof(a.detail) = 'object' THEN a.detail ->> 'reason' END,
                     NULL, NULL, u.username, COALESCE(o.operator_code || ' · ' || o.full_name, u.full_name)
              FROM audit_logs a
              LEFT JOIN users u ON u.user_id = a.user_id
              LEFT JOIN operators o ON o.operator_id = a.operator_id
              -- Hoàn tiền đã có dòng từ payments (kể cả hoàn tự động) -> bỏ audit trùng
              WHERE a.action NOT IN ('REFUND_RETURN', 'REFUND_OVERPAID')
                AND ((a.entity_type = 'sales_invoices' AND a.entity_id = ?)
                 OR (a.entity_type = 'sales_returns'
                     AND a.entity_id IN (SELECT sales_return_id FROM sales_returns WHERE sales_invoice_id = ?))
                 OR (a.entity_type = 'payments'
                     AND a.entity_id IN (SELECT payment_id FROM payments WHERE sales_invoice_id = ?)))
            ) t
            ORDER BY t.at, t.seq
            """;

    /** null nếu không có hóa đơn */
    public Map<String, Object> findGeneral(long invoiceId) throws SQLException {
        try (Connection con = connect()) {
            List<Map<String, Object>> rows = query(con, SQL_GENERAL, invoiceId);
            return rows.isEmpty() ? null : rows.get(0);
        }
    }

    /** Các danh sách của 4 khối: lines, returns, returnImages, payments, timeline */
    public Map<String, List<Map<String, Object>>> findBlocks(long invoiceId) throws SQLException {
        Map<String, List<Map<String, Object>>> m = new LinkedHashMap<>();
        try (Connection con = connect()) {
            m.put("lines", query(con, SQL_LINES, invoiceId));
            m.put("returns", query(con, SQL_RETURNS, invoiceId));
            m.put("returnImages", query(con, SQL_IMAGES, invoiceId));
            m.put("payments", query(con, SQL_PAYMENTS, invoiceId));
            m.put("timeline", query(con, SQL_TIMELINE, invoiceId, invoiceId, invoiceId, invoiceId, invoiceId, invoiceId));
        }
        return m;
    }

    /* ---------- Hàm phụ ---------- */

    private List<Map<String, Object>> query(Connection con, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = con.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) ps.setObject(i + 1, params[i]);
            try (ResultSet rs = ps.executeQuery()) {
                ResultSetMetaData md = rs.getMetaData();
                List<Map<String, Object>> list = new ArrayList<>();
                while (rs.next()) {
                    Map<String, Object> row = new LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        Object value = "timestamptz".equals(md.getColumnTypeName(i))
                                ? rs.getObject(i, OffsetDateTime.class)      // 2026-12-02T08:11:06+07:00
                                : rs.getObject(i);
                        row.put(toCamel(md.getColumnLabel(i)), value);
                    }
                    list.add(row);
                }
                return list;
            }
        }
    }

    /** sales_invoice_id -> salesInvoiceId */
    private static String toCamel(String key) {
        StringBuilder sb = new StringBuilder();
        boolean upper = false;
        for (char c : key.toCharArray()) {
            if (c == '_') { upper = true; continue; }
            sb.append(upper ? Character.toUpperCase(c) : c);
            upper = false;
        }
        return sb.toString();
    }

    private Connection connect() throws SQLException {
        Connection con = DBConnect.getConnection();
        if (con == null) throw new SQLException("Không kết nối được database (xem log Tomcat)");
        return con;
    }
}