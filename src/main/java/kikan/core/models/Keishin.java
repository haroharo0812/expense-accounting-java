package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

/** 経営事項審査の申請 1 件。 */
public final class Keishin {
    public int keishinId;
    public String keishinNo = "";
    public LocalDate baseDate = LocalDate.now();
    public int fiscalYear;
    public String title = "";
    public String status = Codes.KsnDraft;

    /*--- X1 : 完成工事高 ---*/
    public int averageYears = 2;
    public BigDecimal totalSales = BigDecimal.ZERO;
    public BigDecimal scoreX1 = BigDecimal.ZERO;

    /*--- X2 : 自己資本額・平均利益額 ---*/
    public BigDecimal equityAmount = BigDecimal.ZERO;
    public BigDecimal averageProfit = BigDecimal.ZERO;
    public BigDecimal scoreX2 = BigDecimal.ZERO;

    /*--- Y : 経営状況分析 ---*/
    public BigDecimal analysisScoreA = BigDecimal.ZERO;
    public BigDecimal scoreY = BigDecimal.ZERO;
    public String analysisAgency;
    public LocalDate analysisDate;

    /*--- Z : 技術力 ---*/
    public BigDecimal engineerPoints = BigDecimal.ZERO;
    public BigDecimal primeSales = BigDecimal.ZERO;
    public BigDecimal scoreZ = BigDecimal.ZERO;

    /*--- W : その他審査項目 ---*/
    public BigDecimal scoreW = BigDecimal.ZERO;
    public boolean hasHealthInsurance = true;
    public boolean hasPensionInsurance = true;
    public boolean hasEmploymentInsurance = true;
    public boolean hasRetirementPlan;
    public boolean hasLegalWelfare;
    public boolean hasIso9001;
    public boolean hasIso14001;
    public boolean hasEcoAction21;
    public BigDecimal youngEngineerRate = BigDecimal.ZERO;
    public int violationCount;

    /*--- P : 総合評定値 ---*/
    public BigDecimal scoreP = BigDecimal.ZERO;
    public LocalDateTime calculatedAt;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<KeishinWork> works = new ArrayList<>();
    public List<KeishinEngineer> engineers = new ArrayList<>();

    public String statusName() { return Codes.keishinStatusName(status); }
    public boolean isEditable() { return !Codes.KsnSubmitted.equals(status); }

    /** 直前 3 年の年度 (新しい順)。 */
    public List<Integer> targetYears() {
        return IntStream.range(0, 3).mapToObj(i -> fiscalYear - i).toList();
    }

    /** 平均に使う年度 (2 年平均か 3 年平均か)。 */
    public List<Integer> averageTargetYears() {
        return IntStream.range(0, averageYears).mapToObj(i -> fiscalYear - i).toList();
    }
}
