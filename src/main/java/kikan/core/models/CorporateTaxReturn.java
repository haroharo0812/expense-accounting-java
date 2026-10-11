package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 法人税申告書 (別表四 + 税額計算) の結果。 */
public class CorporateTaxReturn {
    public int fiscalYear;
    public LocalDate periodFrom;
    public LocalDate periodTo;

    /** 当期利益 (損益計算書の当期純利益)。 */
    public BigDecimal netIncome = BigDecimal.ZERO;

    public BigDecimal totalAdditions = BigDecimal.ZERO;
    public BigDecimal totalSubtractions = BigDecimal.ZERO;

    /** 所得金額 (当期利益 + 加算 − 減算)。 */
    public BigDecimal taxableIncome = BigDecimal.ZERO;

    /** 課税所得金額 (千円未満切捨)。 */
    public BigDecimal roundedIncome = BigDecimal.ZERO;

    /** 年800万円以下の部分に対する法人税額。 */
    public BigDecimal lowBracketTax = BigDecimal.ZERO;

    /** 年800万円超の部分に対する法人税額。 */
    public BigDecimal highBracketTax = BigDecimal.ZERO;

    /** 法人税額 (百円未満切捨)。 */
    public BigDecimal corporateTax = BigDecimal.ZERO;

    /** 地方法人税額 (百円未満切捨)。 */
    public BigDecimal localCorporateTax = BigDecimal.ZERO;

    /** 納付税額の合計。 */
    public BigDecimal totalTaxDue = BigDecimal.ZERO;

    public boolean isSmallCompany;
    public BigDecimal lowRate = BigDecimal.ZERO;
    public BigDecimal highRate = BigDecimal.ZERO;
    public BigDecimal localRate = BigDecimal.ZERO;

    /** 別表四。 */
    public List<Schedule4Row> schedule4 = new ArrayList<>();

    /** 税額計算の内訳。 */
    public List<TaxReturnLine> taxCalculation = new ArrayList<>();
}
