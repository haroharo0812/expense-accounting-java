package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;
import kikan.core.Fmt;

/**
 * 作業依頼。「誰に何をいつまでに」を登録し、担当者が進捗を更新していく。
 * 承認をもらう申請とは別に、日々の作業を割り当てて追いかけるために使う。
 */
public class WorkTask {
    public int taskId;
    public String taskNo = "";
    public String title = "";
    public String description;
    public String taskType = "REQUEST";
    public String priority = Codes.PrioNormal;
    public String status = Codes.WorkNew;
    public int progressRate;

    public int requesterUserId;
    public String requesterName;
    public Integer assigneeUserId;
    public String assigneeName;
    public String deptCode;
    public String deptName;
    public Integer parentTaskId;
    public String parentTaskNo;

    public LocalDate startDate;
    public LocalDate dueDate;
    public LocalDate doneDate;
    public BigDecimal estimatedHours = BigDecimal.ZERO;
    public BigDecimal actualHours = BigDecimal.ZERO;

    public String relatedType;
    public Integer relatedId;
    public String relatedName;

    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<TaskComment> comments = new ArrayList<>();
    public List<Integer> watchers = new ArrayList<>();

    public String statusName() {
        return Codes.workTaskStatusName(status);
    }
    public String priorityName() {
        return Codes.priorityName(priority);
    }

    /** まだ終わっていない作業か。 */
    public boolean isOpen() {
        return !(Codes.WorkDone.equals(status) || Codes.WorkClosed.equals(status) || Codes.WorkCanceled.equals(status));
    }

    /** 編集できる状態か。 */
    public boolean isEditable() {
        return !Codes.WorkCanceled.equals(status);
    }

    /** 期限を過ぎているか (終わっていないものだけ)。 */
    public boolean isOverdue() {
        return isOpen() && dueDate != null && dueDate.isBefore(LocalDate.now());
    }

    /** 期限まであと何日か。過ぎていれば負。 */
    public Integer daysToDue() {
        return dueDate != null ? (int) ChronoUnit.DAYS.between(LocalDate.now(), dueDate) : null;
    }

    /** 見積時間に対する実績の割合 (%)。 */
    public BigDecimal hourRate() {
        return estimatedHours.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(actualHours.multiply(Dec.HUNDRED), estimatedHours), 1);
    }

    /** 見積時間を超えているか。 */
    public boolean isOverEstimate() {
        return estimatedHours.signum() > 0 && actualHours.compareTo(estimatedHours) > 0;
    }

    public String dueText() {
        return dueDate == null ? "" : Fmt.d(dueDate, "yyyy/MM/dd");
    }

    @Override
    public String toString() {
        return taskNo + " " + title;
    }
}
