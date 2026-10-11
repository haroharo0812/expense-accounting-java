package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import kikan.core.Dec;
import kikan.core.Fmt;

/*====================================================================
 * 人員手配
 *==================================================================*/

/**
 * 人員手配。工事・製造ロット・作業依頼に対して、
 * 「いつ・誰を・どれだけ」割り当てるかの予定を持つ。
 */
public class Assignment {
    public int assignmentId;
    public String targetType = Codes.AsgProject;
    public int targetId;

    /** 対象の表示名 (工事名・ロット番号など)。 */
    public String targetName;

    public int employeeId;
    public String employeeNo;
    public String employeeName;
    public String deptCode;
    public String deptName;

    public String roleName;
    public LocalDate startDate = LocalDate.now();
    public LocalDate endDate = LocalDate.now();

    /** 稼働率 (%)。1 日の何割をこの手配に充てるか。 */
    public int allocationRate = 100;

    public BigDecimal plannedHours = BigDecimal.ZERO;
    public String status = Codes.AsgPlanned;
    public String remarks;
    public LocalDateTime createdAt;
    public LocalDateTime updatedAt;
    public byte[] rowVer;

    /** 同じ期間に重なる他の手配の稼働率の合計 (自分を含む)。 */
    public int overlapRate;

    public String targetTypeName() {
        return Codes.assignTargetName(targetType);
    }
    public String statusName() {
        return Codes.assignStatusName(status);
    }

    public boolean isActive() {
        return Codes.AsgPlanned.equals(status) || Codes.AsgConfirmed.equals(status);
    }
    public boolean isEditable() {
        return !Codes.AsgDone.equals(status);
    }

    public String periodText() {
        return Fmt.d(startDate, "yyyy/MM/dd") + " 〜 " + Fmt.d(endDate, "yyyy/MM/dd");
    }

    /** 手配している日数 (両端を含む)。 */
    public int days() {
        return (int) ChronoUnit.DAYS.between(startDate, endDate) + 1;
    }

    /** 稼働率を加味した延べ日数。 */
    public BigDecimal manDays() {
        return Dec.round(Dec.div(BigDecimal.valueOf((long) days() * allocationRate), Dec.HUNDRED), 2);
    }

    /** 他の手配と合わせて上限を超えているか。 */
    public boolean isOverBooked(int maxRate) {
        return isActive() && overlapRate > maxRate;
    }

    /** 指定した期間と日が重なるか。 */
    public boolean overlaps(LocalDate from, LocalDate to) {
        return !startDate.isAfter(to) && !endDate.isBefore(from);
    }
}
