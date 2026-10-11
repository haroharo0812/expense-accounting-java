package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.*;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

import static kikan.core.data.Database.p;

/**
 * 税務申告。会計データから消費税と法人税の申告内容を組み立てる。
 *
 *   消費税額試算表 : 税区分ごとの課税標準・消費税額の集計 (帳簿値と理論値の差も出す)
 *   消費税申告書   : 原則課税 / 簡易課税
 *   法人税申告書   : 別表四 (当期利益 → 所得金額) と税額計算
 *
 * 計算はいつでもやり直せる。提出した内容は「確定」として保存し、後から参照できる。
 */
public final class TaxReturnService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final ReportService report;

    public TaxReturnService(Database db, AuditService audit, MasterService master, ReportService report) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.report = report;
    }

    /** 別表四の加算・減算 1 件 (C# のタプル (Code, Amount))。 */
    public record AdjustValue(String code, BigDecimal amount) { }

    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal NINETY_FIVE = BigDecimal.valueOf(95);

    /*================================================================
     * 消費税額試算表
     *==============================================================*/

    /**
     * 税区分ごとに課税標準額と消費税額を集計する。
     *
     * 課税標準額は、その税区分が付いた仕訳明細の金額 (税抜) を集計したもの。
     * 消費税額は明細に記録された税額の合計で、税抜額から計算し直した理論値との差も出す
     * (伝票単位の端数処理や手修正があると差が出るため)。
     */
    public ConsumptionTaxTrialBalance getTrialBalance(int fiscalYear, int fromPeriod, int toPeriod) {
        var rows = db.query("""

                SELECT t.TaxCode, t.TaxName, t.TaxType, t.TaxRate, t.NationalRate,
                       ISNULL(SUM(CASE WHEN t.TaxType = 2 OR t.TaxType = 3 OR t.TaxType = 4
                                       THEN CASE WHEN l.DrCr = N'C' THEN l.Amount ELSE -l.Amount END
                                       ELSE CASE WHEN l.DrCr = N'D' THEN l.Amount ELSE -l.Amount END END), 0) AS NetAmount,
                       ISNULL(SUM(CASE WHEN t.TaxType = 2 OR t.TaxType = 3 OR t.TaxType = 4
                                       THEN CASE WHEN l.DrCr = N'C' THEN l.TaxAmount ELSE -l.TaxAmount END
                                       ELSE CASE WHEN l.DrCr = N'D' THEN l.TaxAmount ELSE -l.TaxAmount END END), 0) AS TaxAmount,
                       COUNT(l.JournalLineId) AS LineCount
                FROM dbo.m_tax_class t
                LEFT JOIN dbo.t_journal_line l ON l.TaxCode = t.TaxCode
                LEFT JOIN dbo.t_journal j ON j.JournalId = l.JournalId
                     AND j.FiscalYear = @Year AND j.PeriodNo BETWEEN @From AND @To AND j.Status = N'POSTED'
                WHERE l.JournalLineId IS NULL OR j.JournalId IS NOT NULL
                GROUP BY t.TaxCode, t.TaxName, t.TaxType, t.TaxRate, t.NationalRate, t.DisplayOrder
                ORDER BY t.DisplayOrder, t.TaxCode;""", r -> {
            var x = new ConsumptionTaxRow();
            x.taxCode = r.getString("TaxCode");
            x.taxName = r.getString("TaxName");
            x.taxType = r.getByte("TaxType");
            x.taxRate = r.getDecimal("TaxRate");
            x.nationalRate = r.getDecimal("NationalRate");
            x.netAmount = r.getDecimal("NetAmount");
            x.taxAmount = r.getDecimal("TaxAmount");
            x.lineCount = r.getInt("LineCount");
            return x;
        }, p("@Year", fiscalYear), p("@From", fromPeriod), p("@To", toPeriod));

        var year = master.getFiscalYear(fiscalYear);

        var tb = new ConsumptionTaxTrialBalance();
        tb.fiscalYear = fiscalYear;
        tb.from = year != null ? year.startDate : LocalDate.of(fiscalYear, 4, 1);
        tb.to = year != null ? year.endDate : LocalDate.of(fiscalYear + 1, 3, 31);
        tb.rows = rows;
        return tb;
    }

    /*================================================================
     * 消費税申告書
     *==============================================================*/

    public ConsumptionTaxReturn calculateConsumptionTax(int fiscalYear) {
        return calculateConsumptionTax(fiscalYear, null, null);
    }

    public ConsumptionTaxReturn calculateConsumptionTax(int fiscalYear, String method) {
        return calculateConsumptionTax(fiscalYear, method, null);
    }

    /**
     * 消費税の申告内容を計算する。
     *
     * 原則課税 : 課税標準額に対する消費税額 − 控除対象仕入税額
     * 簡易課税 : 課税標準額に対する消費税額 × (1 − みなし仕入率)
     *
     * 課税売上割合が 95% 未満の場合、原則課税では仕入税額を按分する (一括比例配分方式)。
     */
    public ConsumptionTaxReturn calculateConsumptionTax(int fiscalYear, String method, Integer simpleCategory) {
        var tb = getTrialBalance(fiscalYear, 1, 13);
        var config = master.loadConfig();

        var m = method != null ? method : get(config, "CTAX_METHOD", TaxCodes.MethodGeneral);
        var category = simpleCategory != null ? simpleCategory : parseInt(get(config, "CTAX_SIMPLE_CATEGORY", "5"), 5);

        var result = new ConsumptionTaxReturn();
        result.fiscalYear = fiscalYear;
        result.periodFrom = tb.from;
        result.periodTo = tb.to;
        result.method = m;
        result.simpleCategory = category;

        /*--- 課税売上と課税売上割合 ---*/
        var taxableSalesNet = tb.taxableSalesNet();      // 課税売上 (税抜)
        var exportSales = tb.exportSales();              // 免税売上
        var exemptSales = tb.exemptSales();              // 非課税売上

        var numerator = taxableSalesNet.add(exportSales);
        var denominator = numerator.add(exemptSales);
        result.taxableSalesRatio = denominator.signum() == 0 ? BigDecimal.valueOf(100)
                : Dec.roundHalfUp(Dec.div(numerator, denominator).multiply(HUNDRED), 2);

        /*--- 課税標準額 (千円未満切捨) ---*/
        result.taxableBase = floorTo(taxableSalesNet, THOUSAND);

        /*--- 課税標準額に対する消費税額 (国税) : 税率ごとに計算する ---*/
        var salesNationalTax = Dec.sum(tb.sales(), r -> Dec.floor(floorTo(r.netAmount, THOUSAND).multiply(r.nationalRate)));
        result.nationalTaxOnSales = salesNationalTax;

        /*--- 控除対象仕入税額 ---*/
        BigDecimal deductible;

        if (TaxCodes.MethodSimple.equals(m)) {
            var rate = TaxCodes.deemedPurchaseRate(category);
            deductible = Dec.floor(salesNationalTax.multiply(rate));
        } else {
            // 帳簿上の仮払消費税のうち、控除対象になっている税額を国税相当に換算する
            var purchaseNationalTax = Dec.sum(tb.purchases(), r -> purchaseNational(r));

            deductible = result.taxableSalesRatio.compareTo(NINETY_FIVE) >= 0
                    ? purchaseNationalTax
                    : Dec.floor(purchaseNationalTax.multiply(Dec.div(result.taxableSalesRatio, HUNDRED)));
        }

        result.deductiblePurchaseTax = deductible;

        /*--- 差引税額 (国税、百円未満切捨) ---*/
        var national = salesNationalTax.subtract(deductible);
        result.nationalTaxDue = floorTo(national, HUNDRED);

        /*--- 地方消費税 (譲渡割額) : 国税 × 22 / 78 ---*/
        result.localTaxDue = floorTo(Dec.div(result.nationalTaxDue.multiply(BigDecimal.valueOf(22)), BigDecimal.valueOf(78)), HUNDRED);

        result.totalTaxDue = result.nationalTaxDue.add(result.localTaxDue);

        /*--- 申告書の内訳 ---*/
        var lines = result.lines;
        lines.add(new TaxReturnLine("①", "課税標準額 (千円未満切捨)", result.taxableBase, true));
        lines.add(new TaxReturnLine("②", "消費税額 (国税)", salesNationalTax, true));

        for (var r : tb.sales().stream().filter(r -> r.netAmount.signum() != 0).toList()) {
            lines.add(new TaxReturnLine(null, "　" + r.taxName + " 課税標準 " + Fmt.n0(floorTo(r.netAmount, THOUSAND)) + " 円",
                    Dec.floor(floorTo(r.netAmount, THOUSAND).multiply(r.nationalRate)), false, "SALES"));
        }

        if (TaxCodes.MethodSimple.equals(m)) {
            lines.add(new TaxReturnLine("③", "控除対象仕入税額 (みなし仕入率 "
                    + Fmt.n(TaxCodes.deemedPurchaseRate(category).multiply(HUNDRED), "0.#") + "%)",
                    deductible, true, null, TaxCodes.simpleCategoryName(category)));
        } else {
            lines.add(new TaxReturnLine("③", "控除対象仕入税額", deductible, true, null,
                    result.taxableSalesRatio.compareTo(NINETY_FIVE) >= 0
                            ? "課税売上割合 95% 以上のため全額控除"
                            : "課税売上割合 " + Fmt.n(result.taxableSalesRatio, "0.##") + "% で按分 (一括比例配分方式)"));

            for (var r : tb.purchases().stream().filter(r -> r.taxAmount.signum() != 0).toList()) {
                var natTax = purchaseNational(r);
                lines.add(new TaxReturnLine(null, "　" + r.taxName + " 消費税額 " + Fmt.n0(r.taxAmount) + " 円 のうち国税分",
                        natTax, false, "PURCHASE"));
            }
        }

        lines.add(new TaxReturnLine("④", "差引税額 (国税、百円未満切捨)", result.nationalTaxDue, true));
        lines.add(new TaxReturnLine("⑤", "地方消費税 (譲渡割額 = ④ × 22/78)", result.localTaxDue, true));
        lines.add(new TaxReturnLine("⑥", "消費税及び地方消費税の合計納付税額", result.totalTaxDue, true));

        lines.add(new TaxReturnLine(null, "課税売上高 (税抜)", taxableSalesNet, false, "REF"));
        lines.add(new TaxReturnLine(null, "免税売上高", exportSales, false, "REF"));
        lines.add(new TaxReturnLine(null, "非課税売上高", exemptSales, false, "REF"));
        lines.add(new TaxReturnLine(null, "課税売上割合 (%)", result.taxableSalesRatio, false, "REF"));

        return result;
    }

    /** 仮払消費税の国税相当額 (r.TaxRate == 0 ? 0 : floor(TaxAmount × (NationalRate / TaxRate)))。 */
    private static BigDecimal purchaseNational(ConsumptionTaxRow r) {
        return r.taxRate.signum() == 0 ? BigDecimal.ZERO
                : Dec.floor(r.taxAmount.multiply(Dec.div(r.nationalRate, r.taxRate)));
    }

    /*================================================================
     * 法人税申告書
     *==============================================================*/

    public List<TaxAdjustItem> listAdjustItems() {
        return listAdjustItems(true);
    }

    public List<TaxAdjustItem> listAdjustItems(boolean activeOnly) {
        return db.query("""

                SELECT i.AdjustItemCode, i.ItemName, i.AdjustType, i.Disposition, i.Description,
                       i.SourceAccount, a.AccountName AS SourceAccountName, i.IsBuiltIn, i.DisplayOrder, i.IsActive
                FROM dbo.m_tax_adjust_item i
                LEFT JOIN dbo.m_account a ON a.AccountCode = i.SourceAccount
                WHERE (@ActiveOnly = 0 OR i.IsActive = 1)
                ORDER BY i.DisplayOrder, i.AdjustItemCode;""", r -> {
            var x = new TaxAdjustItem();
            x.adjustItemCode = r.getString("AdjustItemCode");
            x.itemName = r.getString("ItemName");
            x.adjustType = r.getString("AdjustType");
            x.disposition = r.getString("Disposition");
            x.description = r.getStringOrNull("Description");
            x.sourceAccount = r.getStringOrNull("SourceAccount");
            x.sourceAccountName = r.getStringOrNull("SourceAccountName");
            x.isBuiltIn = r.getBool("IsBuiltIn");
            x.displayOrder = r.getInt("DisplayOrder");
            x.isActive = r.getBool("IsActive");
            return x;
        }, p("@ActiveOnly", activeOnly));
    }

    /** 年度ごとに入力した加算・減算額。 */
    public Map<String, BigDecimal> getAdjustments(int fiscalYear) {
        var dict = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        for (var v : db.query(
                "SELECT AdjustItemCode, Amount FROM dbo.t_tax_adjustment WHERE FiscalYear = @Y;",
                r -> new AdjustValue(r.getString(0), r.getDecimal(1)), p("@Y", fiscalYear))) {
            dict.put(v.code(), v.amount());
        }
        return dict;
    }

    public void saveAdjustments(User actor, int fiscalYear, List<AdjustValue> values) {
        requireAccounting(actor);

        var list = List.copyOf(values);

        db.inTransaction(tx -> {
            for (var v : list) {
                var code = v.code();
                var amount = v.amount();
                if (amount.signum() == 0) {
                    Database.execute(tx,
                            "DELETE FROM dbo.t_tax_adjustment WHERE FiscalYear = @Y AND AdjustItemCode = @C;",
                            p("@Y", fiscalYear), p("@C", code));
                    continue;
                }

                Database.execute(tx, """

                        UPDATE dbo.t_tax_adjustment
                        SET Amount = @A, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @U
                        WHERE FiscalYear = @Y AND AdjustItemCode = @C;
                        IF @@ROWCOUNT = 0
                            INSERT INTO dbo.t_tax_adjustment (FiscalYear, AdjustItemCode, Amount, UpdatedByUserId)
                            VALUES (@Y, @C, @A, @U);""",
                        p("@Y", fiscalYear), p("@C", code), p("@A", amount), p("@U", actor.userId));
            }

            AuditService.log(tx, actor, "TAX_ADJUSTMENT_SAVED", "TAX", String.valueOf(fiscalYear),
                    "別表四の加算・減算 " + list.stream().filter(v -> v.amount().signum() != 0).count() + " 件");
        });
    }

    private static final BigDecimal LOW_BRACKET_LIMIT = BigDecimal.valueOf(8_000_000);

    /**
     * 法人税の申告内容を計算する。
     *
     * 別表四で当期利益から所得金額を導き、所得に税率を適用して法人税額を求める。
     * 中小法人の場合、年800万円以下の部分に軽減税率を使う。
     */
    public CorporateTaxReturn calculateCorporateTax(int fiscalYear) {
        var config = master.loadConfig();
        var year = master.getFiscalYear(fiscalYear);

        var result = new CorporateTaxReturn();
        result.fiscalYear = fiscalYear;
        result.periodFrom = year != null ? year.startDate : LocalDate.of(fiscalYear, 4, 1);
        result.periodTo = year != null ? year.endDate : LocalDate.of(fiscalYear + 1, 3, 31);
        result.isSmallCompany = "1".equals(get(config, "CORP_TAX_IS_SMALL", "1"));
        result.lowRate = parseDecimal(get(config, "CORP_TAX_RATE_LOW", "15.0"), new BigDecimal("15.0"));
        result.highRate = parseDecimal(get(config, "CORP_TAX_RATE_HIGH", "23.2"), new BigDecimal("23.2"));
        result.localRate = parseDecimal(get(config, "CORP_TAX_LOCAL_RATE", "10.3"), new BigDecimal("10.3"));

        /*--- 当期利益 ---*/
        result.netIncome = Dec.roundHalfUp(report.getNetIncome(fiscalYear, 13), 0);

        /*--- 別表四 ---*/
        var items = listAdjustItems();
        var amounts = getAdjustments(fiscalYear);
        var suggestions = getSuggestedAmounts(fiscalYear, items);

        var rows = result.schedule4;
        var first = new Schedule4Row();
        first.boxNo = "1";
        first.itemName = "当期利益又は当期欠損の額";
        first.amount = result.netIncome;
        first.isTotal = true;
        first.remarks = "損益計算書の当期純利益";
        rows.add(first);

        rows.add(header("加算"));
        for (var item : items.stream().filter(i -> TaxCodes.AdjustAdd.equals(i.adjustType)).toList()) {
            rows.add(itemRow(item, amounts, suggestions));
        }

        result.totalAdditions = Dec.sum(rows.stream().filter(r -> TaxCodes.AdjustAdd.equals(r.adjustType)).toList(), r -> r.amount);
        rows.add(total("11", "小計 (加算)", result.totalAdditions));

        rows.add(header("減算"));
        for (var item : items.stream().filter(i -> TaxCodes.AdjustSubtract.equals(i.adjustType)).toList()) {
            rows.add(itemRow(item, amounts, suggestions));
        }

        result.totalSubtractions = Dec.sum(rows.stream().filter(r -> TaxCodes.AdjustSubtract.equals(r.adjustType)).toList(), r -> r.amount);
        rows.add(total("21", "小計 (減算)", result.totalSubtractions));

        result.taxableIncome = result.netIncome.add(result.totalAdditions).subtract(result.totalSubtractions);
        rows.add(total("52", "所得金額又は欠損金額", result.taxableIncome));

        /*--- 税額計算 ---*/
        result.roundedIncome = result.taxableIncome.signum() <= 0 ? BigDecimal.ZERO : floorTo(result.taxableIncome, THOUSAND);

        var lowBase = result.isSmallCompany ? Dec.min(result.roundedIncome, LOW_BRACKET_LIMIT) : BigDecimal.ZERO;
        var highBase = result.roundedIncome.subtract(lowBase);

        result.lowBracketTax = Dec.floor(Dec.div(lowBase.multiply(result.lowRate), HUNDRED));
        result.highBracketTax = Dec.floor(Dec.div(highBase.multiply(result.highRate), HUNDRED));
        result.corporateTax = floorTo(result.lowBracketTax.add(result.highBracketTax), HUNDRED);
        result.localCorporateTax = floorTo(Dec.div(result.corporateTax.multiply(result.localRate), HUNDRED), HUNDRED);
        result.totalTaxDue = result.corporateTax.add(result.localCorporateTax);

        var calc = result.taxCalculation;
        calc.add(new TaxReturnLine("1", "所得金額 (千円未満切捨)", result.roundedIncome, true));

        if (result.isSmallCompany) {
            calc.add(new TaxReturnLine(null, "　年800万円以下の部分 " + Fmt.n0(lowBase) + " 円 × " + Fmt.n(result.lowRate, "0.#") + "%", result.lowBracketTax));
            calc.add(new TaxReturnLine(null, "　年800万円超の部分 " + Fmt.n0(highBase) + " 円 × " + Fmt.n(result.highRate, "0.#") + "%", result.highBracketTax));
        } else {
            calc.add(new TaxReturnLine(null, "　所得金額 " + Fmt.n0(result.roundedIncome) + " 円 × " + Fmt.n(result.highRate, "0.#") + "%", result.highBracketTax));
        }

        calc.add(new TaxReturnLine("2", "法人税額 (百円未満切捨)", result.corporateTax, true));
        calc.add(new TaxReturnLine("3", "地方法人税額 (法人税額 × " + Fmt.n(result.localRate, "0.#") + "%)", result.localCorporateTax, true));
        calc.add(new TaxReturnLine("4", "納付すべき法人税等の合計", result.totalTaxDue, true));

        if (result.taxableIncome.signum() <= 0) {
            calc.add(new TaxReturnLine(null, "所得金額が 0 以下のため、法人税額は 0 円です (欠損金の繰越控除は別途)", BigDecimal.ZERO,
                    false, "NOTE"));
        }

        return result;
    }

    private static Schedule4Row header(String name) {
        var r = new Schedule4Row();
        r.itemName = name;
        r.isTotal = true;
        return r;
    }

    private static Schedule4Row total(String box, String name, BigDecimal amount) {
        var r = new Schedule4Row();
        r.boxNo = box;
        r.itemName = name;
        r.amount = amount;
        r.isTotal = true;
        return r;
    }

    private static Schedule4Row itemRow(TaxAdjustItem item, Map<String, BigDecimal> amounts, Map<String, BigDecimal> suggestions) {
        var r = new Schedule4Row();
        r.itemName = "　" + item.itemName;
        r.adjustItemCode = item.adjustItemCode;
        r.adjustType = item.adjustType;
        r.disposition = item.disposition;
        var a = amounts.get(item.adjustItemCode);
        r.amount = a != null ? a : BigDecimal.ZERO;
        r.suggestedAmount = suggestions.get(item.adjustItemCode);
        r.isEditable = true;
        r.remarks = item.description;
        return r;
    }

    /** 集計元の勘定科目がある項目について、当期の残高を参考値として提示する。 */
    private Map<String, BigDecimal> getSuggestedAmounts(int fiscalYear, List<TaxAdjustItem> items) {
        var result = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);

        var codes = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var i : items) if (i.sourceAccount != null) codes.add(i.sourceAccount);
        if (codes.isEmpty()) return result;

        var balances = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        for (var row : report.getTrialBalance(fiscalYear, 1, 13)) {
            balances.put(row.accountCode, row.balanceDebit().subtract(row.balanceCredit()));
        }

        for (var item : items.stream().filter(i -> i.sourceAccount != null).toList()) {
            var v = balances.get(item.sourceAccount);
            if (v != null)
                result.put(item.adjustItemCode, Dec.roundHalfUp(v.abs(), 0));
        }

        return result;
    }

    /*================================================================
     * 申告書の保存
     *==============================================================*/

    private static final String ReturnSelect = """

            SELECT r.TaxReturnId, r.FiscalYear, r.ReturnType, r.TaxMethod, r.PeriodFrom, r.PeriodTo,
                   r.TaxableBase, r.NationalTax, r.LocalTax, r.TotalTax, r.Status, r.FixedAt,
                   r.FixedByUserId, fu.UserName AS FixedByName, r.Remarks, r.CreatedAt, r.CreatedByUserId
            FROM dbo.t_tax_return r
            LEFT JOIN dbo.m_user fu ON fu.UserId = r.FixedByUserId""";

    private static TaxReturn mapReturn(Row r) throws SQLException {
        var x = new TaxReturn();
        x.taxReturnId = r.getInt("TaxReturnId");
        x.fiscalYear = r.getInt("FiscalYear");
        x.returnType = r.getString("ReturnType");
        x.taxMethod = r.getStringOrNull("TaxMethod");
        x.periodFrom = r.getDate("PeriodFrom");
        x.periodTo = r.getDate("PeriodTo");
        x.taxableBase = r.getDecimal("TaxableBase");
        x.nationalTax = r.getDecimal("NationalTax");
        x.localTax = r.getDecimal("LocalTax");
        x.totalTax = r.getDecimal("TotalTax");
        x.status = r.getString("Status");
        x.fixedAt = r.getDateTimeOrNull("FixedAt");
        x.fixedByUserId = r.getIntOrNull("FixedByUserId");
        x.fixedByName = r.getStringOrNull("FixedByName");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        return x;
    }

    public List<TaxReturn> listReturns() {
        return listReturns(null);
    }

    public List<TaxReturn> listReturns(Integer fiscalYear) {
        return db.query(ReturnSelect + """

                WHERE (@Year IS NULL OR r.FiscalYear = @Year)
                ORDER BY r.FiscalYear DESC, r.ReturnType;""", TaxReturnService::mapReturn, p("@Year", fiscalYear));
    }

    public TaxReturn getReturn(int fiscalYear, String returnType) {
        var ret = db.queryFirst(ReturnSelect + " WHERE r.FiscalYear = @Y AND r.ReturnType = @T;",
                TaxReturnService::mapReturn, p("@Y", fiscalYear), p("@T", returnType));
        if (ret == null) return null;

        ret.lines = db.query("""

                SELECT TaxReturnLineId, TaxReturnId, [LineNo], BoxNo, ItemName, Amount, SubAmount, Category, IsTotal, Remarks
                FROM dbo.t_tax_return_line WHERE TaxReturnId = @Id ORDER BY [LineNo];""", r -> {
            var l = new TaxReturnLine();
            l.taxReturnLineId = r.getInt("TaxReturnLineId");
            l.taxReturnId = r.getInt("TaxReturnId");
            l.lineNo = r.getInt("LineNo");
            l.boxNo = r.getStringOrNull("BoxNo");
            l.itemName = r.getString("ItemName");
            l.amount = r.getDecimal("Amount");
            l.subAmount = r.getDecimalOrNull("SubAmount");
            l.category = r.getStringOrNull("Category");
            l.isTotal = r.getBool("IsTotal");
            l.remarks = r.getStringOrNull("Remarks");
            return l;
        }, p("@Id", ret.taxReturnId));

        return ret;
    }

    /** 消費税の申告内容を保存する。確定した申告は上書きできない。 */
    public int saveConsumptionTaxReturn(User actor, ConsumptionTaxReturn calc, boolean fix, String remarks) {
        requireAccounting(actor);

        var ret = new TaxReturn();
        ret.fiscalYear = calc.fiscalYear;
        ret.returnType = TaxCodes.ReturnConsumption;
        ret.taxMethod = calc.method;
        ret.periodFrom = calc.periodFrom;
        ret.periodTo = calc.periodTo;
        ret.taxableBase = calc.taxableBase;
        ret.nationalTax = calc.nationalTaxDue;
        ret.localTax = calc.localTaxDue;
        ret.totalTax = calc.totalTaxDue;
        ret.remarks = remarks;
        return saveReturn(actor, ret, calc.lines, fix);
    }

    /** 法人税の申告内容を保存する。 */
    public int saveCorporateTaxReturn(User actor, CorporateTaxReturn calc, boolean fix, String remarks) {
        requireAccounting(actor);

        var lines = new ArrayList<TaxReturnLine>();

        for (var r : calc.schedule4) {
            lines.add(new TaxReturnLine(r.boxNo, r.itemName, r.amount, r.isTotal, "SCHEDULE4", r.dispositionName()));
        }
        for (var l : calc.taxCalculation) {
            lines.add(new TaxReturnLine(l.boxNo, l.itemName, l.amount, l.isTotal, "TAX", l.remarks));
        }

        var ret = new TaxReturn();
        ret.fiscalYear = calc.fiscalYear;
        ret.returnType = TaxCodes.ReturnCorporate;
        ret.periodFrom = calc.periodFrom;
        ret.periodTo = calc.periodTo;
        ret.taxableBase = calc.roundedIncome;
        ret.nationalTax = calc.corporateTax;
        ret.localTax = calc.localCorporateTax;
        ret.totalTax = calc.totalTaxDue;
        ret.remarks = remarks;
        return saveReturn(actor, ret, lines, fix);
    }

    private record Existing(int id, String status) { }

    private int saveReturn(User actor, TaxReturn ret, List<TaxReturnLine> lines, boolean fix) {
        return db.inTransaction(tx -> {
            var existing = Database.queryFirst(tx,
                    "SELECT TaxReturnId, Status FROM dbo.t_tax_return WITH (UPDLOCK) WHERE FiscalYear = @Y AND ReturnType = @T;",
                    r -> new Existing(r.getInt(0), r.getString(1)),
                    p("@Y", ret.fiscalYear), p("@T", ret.returnType));

            if (existing != null && TaxCodes.ReturnFixed.equals(existing.status()))
                throw new BusinessException("確定済みの申告書です。作り直す場合は先に確定を解除してください。");

            int id;
            var status = fix ? TaxCodes.ReturnFixed : TaxCodes.ReturnDraft;

            if (existing == null) {
                id = Conv.toInt(Database.scalar(tx, """

                        INSERT INTO dbo.t_tax_return
                         (FiscalYear, ReturnType, TaxMethod, PeriodFrom, PeriodTo, TaxableBase, NationalTax, LocalTax,
                          TotalTax, Status, FixedAt, FixedByUserId, Remarks, CreatedByUserId)
                        OUTPUT INSERTED.TaxReturnId
                        VALUES (@Y, @T, @M, @From, @To, @Base, @Nat, @Local, @Total, @Status, @FixedAt, @FixedBy, @Remarks, @User);""",
                        returnParams(ret, status, fix, actor)));
            } else {
                id = existing.id();
                Database.execute(tx, """

                        UPDATE dbo.t_tax_return
                        SET TaxMethod = @M, PeriodFrom = @From, PeriodTo = @To, TaxableBase = @Base,
                            NationalTax = @Nat, LocalTax = @Local, TotalTax = @Total, Status = @Status,
                            FixedAt = @FixedAt, FixedByUserId = @FixedBy, Remarks = @Remarks
                        WHERE FiscalYear = @Y AND ReturnType = @T;""", returnParams(ret, status, fix, actor));

                Database.execute(tx, "DELETE FROM dbo.t_tax_return_line WHERE TaxReturnId = @Id;", p("@Id", id));
            }

            var no = 1;
            for (var l : lines) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_tax_return_line (TaxReturnId, [LineNo], BoxNo, ItemName, Amount, SubAmount, Category, IsTotal, Remarks)
                        VALUES (@Id, @No, @Box, @Name, @Amount, @Sub, @Cat, @Total, @Remarks);""",
                        p("@Id", id), p("@No", no++), p("@Box", l.boxNo), p("@Name", shorten(l.itemName, 80)),
                        p("@Amount", Dec.roundHalfUp(l.amount, 0)),
                        p("@Sub", l.subAmount), p("@Cat", l.category), p("@Total", l.isTotal),
                        p("@Remarks", shorten(l.remarks, 300)));
            }

            AuditService.log(tx, actor, fix ? "TAX_RETURN_FIXED" : "TAX_RETURN_SAVED",
                    "TAX", String.valueOf(id),
                    TaxCodes.returnTypeName(ret.returnType) + " " + ret.fiscalYear + "年度 / 納付税額 " + Fmt.n0(ret.totalTax) + "円");

            return id;
        });
    }

    private static Database.Param[] returnParams(TaxReturn r, String status, boolean fix, User actor) {
        return new Database.Param[] {
            p("@Y", r.fiscalYear), p("@T", r.returnType), p("@M", r.taxMethod),
            p("@From", r.periodFrom), p("@To", r.periodTo),
            p("@Base", r.taxableBase), p("@Nat", r.nationalTax), p("@Local", r.localTax), p("@Total", r.totalTax),
            p("@Status", status), p("@FixedAt", fix ? LocalDateTime.now() : null), p("@FixedBy", fix ? (Integer) actor.userId : null),
            p("@Remarks", r.remarks), p("@User", actor.userId),
        };
    }

    /** 確定を解除して、申告内容を作り直せるようにする。 */
    public void unfixReturn(User actor, int fiscalYear, String returnType, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("確定を解除する理由を入力してください。");

        var n = db.execute("""

                UPDATE dbo.t_tax_return
                SET Status = @Draft, FixedAt = NULL, FixedByUserId = NULL,
                    Remarks = LEFT(ISNULL(Remarks + N' / ', N'') + @Reason, 500)
                WHERE FiscalYear = @Y AND ReturnType = @T AND Status = @Fixed;""",
                p("@Y", fiscalYear), p("@T", returnType), p("@Draft", TaxCodes.ReturnDraft),
                p("@Fixed", TaxCodes.ReturnFixed), p("@Reason", "確定解除 : " + reason.strip()));

        if (n == 0) throw new BusinessException("確定済みの申告書が見つかりません。");

        audit.log(actor, "TAX_RETURN_UNFIXED", "TAX", fiscalYear + "/" + returnType, reason.strip());
    }

    /*================================================================
     * ヘルパー
     *==============================================================*/

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("税務申告を操作する権限がありません。経理担当者に依頼してください。");
    }

    /** 指定の単位で切り捨てる (千円未満切捨など)。負数は 0 に丸める。 */
    public static BigDecimal floorTo(BigDecimal value, BigDecimal unit) {
        if (value.signum() <= 0) return BigDecimal.ZERO;
        return value.divide(unit, 0, RoundingMode.FLOOR).multiply(unit);
    }

    private static String get(Map<String, String> config, String key, String fallback) {
        var v = config.get(key);
        return v != null && !v.isBlank() ? v : fallback;
    }

    private static int parseInt(String s, int fallback) {
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static BigDecimal parseDecimal(String s, BigDecimal fallback) {
        try {
            return new BigDecimal(s.strip().replace(",", ""));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    private static String shorten(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
