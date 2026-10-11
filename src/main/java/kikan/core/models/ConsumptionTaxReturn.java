package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 消費税申告書の計算結果。 */
public class ConsumptionTaxReturn {
    public int fiscalYear;
    public LocalDate periodFrom;
    public LocalDate periodTo;
    public String method = TaxCodes.MethodGeneral;
    public int simpleCategory = 5;

    /** 課税標準額 (千円未満切捨)。 */
    public BigDecimal taxableBase = BigDecimal.ZERO;

    /** 課税標準額に対する消費税額 (国税)。 */
    public BigDecimal nationalTaxOnSales = BigDecimal.ZERO;

    /** 控除対象仕入税額 (国税)。 */
    public BigDecimal deductiblePurchaseTax = BigDecimal.ZERO;

    /** 差引税額 (国税、百円未満切捨)。 */
    public BigDecimal nationalTaxDue = BigDecimal.ZERO;

    /** 地方消費税 (譲渡割額、百円未満切捨)。 */
    public BigDecimal localTaxDue = BigDecimal.ZERO;

    /** 合計納付税額。 */
    public BigDecimal totalTaxDue = BigDecimal.ZERO;

    /** 課税売上割合 (%)。 */
    public BigDecimal taxableSalesRatio = BigDecimal.ZERO;

    /** 計算の内訳 (画面と申告書の明細に使う)。 */
    public List<TaxReturnLine> lines = new ArrayList<>();

    public String methodName() {
        return TaxCodes.methodName(method);
    }
}
