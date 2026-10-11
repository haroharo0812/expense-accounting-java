package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import kikan.core.Fmt;

/** 人事異動の履歴。入社・異動・昇格・休職・退職・給与改定を時系列で残す。 */
public class EmployeeHistory {
    public int historyId;
    public int employeeId;
    public LocalDate eventDate = LocalDate.now();
    public String eventType = Codes.HrTransfer;
    public String deptCode;
    public String deptName;
    public String positionCode;
    public String positionName;
    public BigDecimal basicSalary;
    public String description;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public String createdByName;

    public String eventTypeName() {
        return Codes.hrEventName(eventType);
    }

    /** 異動後の所属・役職・給与を 1 行の文にまとめる。 */
    public String changeText() {
        var parts = new ArrayList<String>();
        if (deptName != null) parts.add(deptName);
        if (positionName != null) parts.add(positionName);
        if (basicSalary != null) parts.add("基本給 " + Fmt.n0(basicSalary) + " 円");
        return String.join(" / ", parts);
    }
}
