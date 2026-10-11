package kikan.core.models;

import java.time.LocalDate;

/** 予実対比の絞り込み条件。 */
public class VarianceFilter {
    public int fiscalYear = LocalDate.now().getYear();

    /** 集計する期間 (第 1〜12 期間)。省略すると年度累計。 */
    public Integer fromPeriod;
    public Integer toPeriod;

    public String deptCode;

    /** 科目ではなく部門でまとめるか。 */
    public boolean groupByDept;
}
