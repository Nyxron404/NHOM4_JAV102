package filters.longdtta00178;

import controllers.minhpvth08530.AuthSession;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.annotation.WebFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import models.longdtta00178.CurrentOperator;
import util.longdtta00178.OperatorContext;

import java.io.IOException;

/**
 * 10/12: BỎ màn khóa PIN. Mỗi nhân viên đăng nhập bằng tài khoản riêng, người thao tác = user_id của phiên
 * (AuthFilter gắn vào dao.minhpvth08530.CurrentUser, DB đọc bằng fn_current_user()).
 * <ul>
 *   <li>Không còn trả HTTP 423, không còn tự khóa khi rảnh (pos.lock_idle_minutes).
 *       Xác thực đăng nhập và kiểm tra quyền vẫn do AuthFilter làm.</li>
 *   <li>Giai đoạn chuyển tiếp: phiên chủ cửa hàng vẫn có CURRENT_OPERATOR (OperatorContext.onLogin lúc đăng nhập),
 *       nên vẫn gắn operator_id xuống DB để các cột *_operator_id / trigger cũ còn điền như trước.
 *       Phiên nhân viên không có operator: các cột đó để NULL, người thao tác lấy từ các cột *_by (user_id).</li>
 * </ul>
 * Xóa hẳn filter này khi DB đã bỏ bảng operators, cột *_operator_id và fn_current_operator().
 */
@WebFilter("/*")
public class OperatorFilter implements Filter {

    @Override
    public void doFilter(ServletRequest rq, ServletResponse rs, FilterChain chain)
            throws IOException, ServletException {
        HttpSession s = AuthSession.current((HttpServletRequest) rq);
        CurrentOperator op = s == null ? null : (CurrentOperator) s.getAttribute(OperatorContext.CUR);
        OperatorContext.bind(op == null ? null : op.getOperatorId());
        try {
            chain.doFilter(rq, rs);
        } finally {
            OperatorContext.clear();
        }
    }
}