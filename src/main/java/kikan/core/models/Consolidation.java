package kikan.core.models;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 連結パッケージ (1 決算期に 1 つ)。 */
public final class Consolidation {
    public int consolidationId;
    public String consolNo = "";
    public int fiscalYear;

    /** 13 = 年度末。 */
    public int periodNo = 13;

    public String title = "";
    public LocalDate baseDate = LocalDate.now();
    public String status = Codes.CnsDraft;
    public LocalDateTime importedAt;
    public LocalDateTime fixedAt;
    public Integer fixedByUserId;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<ConsolCompany> companies = new ArrayList<>();

    public String statusName() { return Codes.consolStatusName(status); }
    public String periodText() { return periodNo >= 13 ? fiscalYear + "年度 通期" : fiscalYear + "年度 第" + periodNo + "期"; }

    public boolean isEditable() { return !Codes.CnsFixed.equals(status); }
    public boolean canEliminate() { return Codes.CnsImported.equals(status) || Codes.CnsEliminated.equals(status); }
}
