package models.longdtta00178;
import java.io.Serializable;
/** Người đang giữ quầy, lưu trong session (CURRENT_OPERATOR). */
public class CurrentOperator implements Serializable {
    private final int operatorId;
    private final String operatorCode;
    private final String fullName;
    public CurrentOperator(int id, String code, String name) { operatorId = id; operatorCode = code; fullName = name; }
    public int getOperatorId() { return operatorId; }
    public String getOperatorCode() { return operatorCode; }
    public String getFullName() { return fullName; }
}
