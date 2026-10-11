package kikan.core.models;

import java.math.BigDecimal;

/** 社員ごとの手配の状況 (人員手配の画面の集計行)。 */
public class AssignmentWorkload {
    public int employeeId;
    public String employeeNo = "";
    public String employeeName = "";
    public String deptName = "";

    /** 期間内の手配の件数。 */
    public int count;

    /** 期間内の予定工数の合計。 */
    public BigDecimal plannedHours = BigDecimal.ZERO;

    /** 期間内で稼働率の合計が上限を超えた日数。 */
    public int overBookedDays;

    /** 手配が 1 件も無い社員か。空きの確認に使う。 */
    public boolean isFree() {
        return count == 0;
    }
}
