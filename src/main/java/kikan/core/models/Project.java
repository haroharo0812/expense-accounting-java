package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/**
 * 工事マスタ。
 *
 * 工事ごとに原価を集め、完成したら未成工事支出金から完成工事原価へ振り替える。
 * 工事進行基準を選んだ工事は、出来高査定の進捗率に応じて期ごとに収益と原価を計上する。
 */
public final class Project {
    public int projectId;
    public String projectCode = "";
    public String projectName = "";
    public String projectKana;
    public String partnerCode = "";
    public String partnerName;
    public String deptCode = "";
    public String deptName;
    public Integer managerUserId;
    public String managerName;
    public String siteAddress;

    /** 請負金額 (税込)。 */
    public BigDecimal contractAmount = BigDecimal.ZERO;

    public LocalDate contractDate;
    public LocalDate startDate;
    public LocalDate endDate;
    public LocalDate actualEndDate;

    public String recognitionMethod = Codes.RecogCompleted;
    public boolean isJv;

    /** JV における自社の出資比率 (%)。 */
    public BigDecimal jvShareRate = new BigDecimal("100");

    public boolean isSponsor = true;
    public String status = Codes.PjPlanned;
    public Integer transferJournalId;
    public String transferJournalNo;
    public String remarks;
    public boolean isActive = true;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<ProjectJvMember> jvMembers = new ArrayList<>();

    public String statusName() { return Codes.projectStatusName(status); }
    public String recognitionName() { return Codes.recognitionName(recognitionMethod); }

    /** 工事進行基準か。 */
    public boolean isPercentage() { return Codes.RecogPercentage.equals(recognitionMethod); }

    /** 原価を計上できる状態か。 */
    public boolean acceptsCost() { return Codes.PjOrdered.equals(status) || Codes.PjActive.equals(status); }

    /** 編集できる状態か。 */
    public boolean isEditable() { return !(Codes.PjClosed.equals(status) || Codes.PjCanceled.equals(status)); }

    /** JV の場合、自社の取り分に按分した請負金額。 */
    public BigDecimal selfContractAmount() {
        return isJv ? Dec.roundHalfUp(Dec.div(contractAmount.multiply(jvShareRate), Dec.HUNDRED), 0) : contractAmount;
    }

    public String displayName() { return projectCode + " " + projectName; }

    @Override
    public String toString() { return displayName(); }
}
