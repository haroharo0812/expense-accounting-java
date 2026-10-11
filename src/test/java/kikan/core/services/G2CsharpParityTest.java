package kikan.core.services;

import kikan.TestDb;
import kikan.core.Fmt;
import kikan.core.models.ConsumptionTaxReturn;
import kikan.core.models.TaxCodes;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * C# 版と同じ計算結果になることの突き合わせ (本番 DB を読むだけ)。
 *
 * 帳票・決算チェック・税務申告・ダッシュボードの結果を 1 行ずつ文字にして target/g2-java-dump.txt に書く。
 * C# 版の Core (ExpenseAccounting.Core.dll) で同じ形式に書き出したもの (target/g2-cs-dump.txt) があれば、
 * 1 行ずつ一致することを確かめる (無ければ書き出しだけ)。
 */
class G2CsharpParityTest {

    private static String d(BigDecimal v) {
        if (v == null) return "";
        var s = v.stripTrailingZeros();
        return s.signum() == 0 ? "0" : s.toPlainString();
    }

    private static String s(Object o) {
        return o == null ? "" : o.toString();
    }

    private static String b(boolean v) {
        return v ? "True" : "False";
    }

    @Test
    void CSharp版と同じ計算結果になる() throws Exception {
        var db = TestDb.production();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        var report = new ReportService(db, master);
        var tax = new TaxReturnService(db, audit, master, report);
        var closing = new ClosingService(db, audit, master, report);
        var sb = new StringBuilder();

        for (var fy : master.listFiscalYears()) {
            var y = fy.year;
            sb.append("== FY ").append(y).append('\n');
            for (var r : report.getTrialBalance(y, 1, 13))
                sb.append("TB|" + r.accountCode + "|" + d(r.openingDebit) + "|" + d(r.openingCredit) + "|" + d(r.periodDebit) + "|" + d(r.periodCredit) + "\n");
            for (var r : report.getTrialBalance(y, 4, 9, null, true))
                sb.append("TB49T|" + r.accountCode + "|" + d(r.openingDebit) + "|" + d(r.openingCredit) + "|" + d(r.periodDebit) + "|" + d(r.periodCredit) + "\n");
            for (var r : report.getProfitAndLoss(y, 13))
                sb.append("PL|" + r.label + "|" + d(r.amount) + "|" + r.kind + "|" + r.indent + "|" + s(r.accountCode) + "\n");
            for (var r : report.getBalanceSheet(y, 13))
                sb.append("BS|" + r.label + "|" + d(r.amount) + "|" + r.kind + "|" + r.indent + "|" + s(r.accountCode) + "\n");
            sb.append("NI|" + d(report.getNetIncome(y, 13)) + "\n");
            for (var acc : new String[] {"1110", "1120", "4120", "6250", "2120"})
                for (var r : report.getLedger(y, acc, 1, 13))
                    sb.append("LG|" + acc + "|" + (r.journalDate == null ? "" : Fmt.d(r.journalDate, "yyyy-MM-dd")) + "|" + r.journalNo + "|" + r.description + "|"
                            + r.counterAccount + "|" + d(r.debitAmount) + "|" + d(r.creditAmount) + "|" + d(r.runningBalance) + "|" + d(r.displayBalance) + "\n");
            for (var r : report.getSubLedgerByDept(y, 1, 13))
                sb.append("SD|" + r.keyCode + "|" + r.keyName + "|" + r.accountCode + "|" + d(r.debitAmount) + "|" + d(r.creditAmount) + "\n");
            for (var r : report.getSubLedgerByPartner(y, 1, 13))
                sb.append("SP|" + r.keyCode + "|" + r.keyName + "|" + r.accountCode + "|" + d(r.debitAmount) + "|" + d(r.creditAmount) + "\n");
            var ct = tax.getTrialBalance(y, 1, 13);
            for (var r : ct.rows) sb.append("CT|" + r.taxCode + "|" + d(r.netAmount) + "|" + d(r.taxAmount) + "|" + r.lineCount + "\n");
            ctax(sb, tax.calculateConsumptionTax(y));
            for (var c = 1; c <= 6; c++) ctax(sb, tax.calculateConsumptionTax(y, TaxCodes.MethodSimple, c));
            var corp = tax.calculateCorporateTax(y);
            sb.append("CO|" + d(corp.netIncome) + "|" + d(corp.totalAdditions) + "|" + d(corp.totalSubtractions) + "|" + d(corp.taxableIncome) + "|"
                    + d(corp.roundedIncome) + "|" + d(corp.lowBracketTax) + "|" + d(corp.highBracketTax) + "|" + d(corp.corporateTax) + "|"
                    + d(corp.localCorporateTax) + "|" + d(corp.totalTaxDue) + "\n");
            for (var r : corp.schedule4)
                sb.append("S4|" + s(r.boxNo) + "|" + r.itemName + "|" + s(r.adjustItemCode) + "|" + d(r.amount) + "|" + d(r.suggestedAmount) + "|"
                        + b(r.isTotal) + "|" + b(r.isEditable) + "\n");
            for (var l : corp.taxCalculation)
                sb.append("TC|" + s(l.boxNo) + "|" + l.itemName + "|" + d(l.amount) + "|" + s(l.category) + "|" + b(l.isTotal) + "\n");
        }
        for (var u : master.listUsers(false)) {
            var x = report.getDashboard(u);
            sb.append("DB|" + u.loginId + "|" + x.myDraftCount + "|" + x.myPendingCount + "|" + x.myReturnedCount + "|" + x.approvalWaitingCount + "|"
                    + x.unjournalizedCount + "|" + d(x.unjournalizedAmount) + "|" + x.unpostedJournalCount + "|" + x.openPayableCount + "|"
                    + d(x.openPayableAmount) + "|" + x.overduePayableCount + "|" + x.generalApprovalWaitingCount + "|" + x.myGeneralPendingCount + "|"
                    + x.myGeneralDraftCount + "|" + d(x.monthExpenseAmount) + "|" + x.currentPeriodLabel + "\n");
        }
        for (var r : report.getExpenseByCategory(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1)))
            sb.append("EC|" + r.code() + "|" + r.name() + "|" + d(r.amount()) + "|" + r.count() + "\n");
        for (var r : report.getExpenseByDept(LocalDate.of(2000, 1, 1), LocalDate.of(2100, 1, 1)))
            sb.append("ED|" + r.code() + "|" + r.name() + "|" + d(r.amount()) + "|" + r.count() + "\n");
        for (var fy : master.listFiscalYears()) {
            for (var c : closing.checkYearClosing(fy.year))
                sb.append("YC|" + fy.year + "|" + c.level() + "|" + c.title + "|" + c.detail + "\n");
            for (var p : master.listPeriods(fy.year))
                for (var c : closing.checkMonthlyClosing(fy.year, p.periodNo))
                    sb.append("MC|" + fy.year + "|" + p.periodNo + "|" + c.level() + "|" + c.title + "|" + c.detail + "\n");
            for (var o : closing.getOpeningBalances(fy.year))
                sb.append("OB|" + fy.year + "|" + o.accountCode + "|" + o.deptCode + "|" + d(o.debitAmount) + "|" + d(o.creditAmount) + "\n");
        }

        var out = Path.of("target", "g2-java-dump.txt");
        Files.createDirectories(out.getParent());
        Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);

        var cs = Path.of("target", "g2-cs-dump.txt");
        if (!Files.exists(cs)) return;
        var expected = Files.readAllLines(cs, StandardCharsets.UTF_8);
        var actual = sb.toString().lines().toList();
        for (var i = 0; i < Math.min(expected.size(), actual.size()); i++) {
            assertEquals(expected.get(i), actual.get(i), "行 " + (i + 1));
        }
        assertEquals(expected.size(), actual.size(), "行数");
    }

    private static void ctax(StringBuilder sb, ConsumptionTaxReturn c) {
        sb.append("CR|" + c.method + "|" + c.simpleCategory + "|" + d(c.taxableBase) + "|" + d(c.nationalTaxOnSales) + "|" + d(c.deductiblePurchaseTax)
                + "|" + d(c.nationalTaxDue) + "|" + d(c.localTaxDue) + "|" + d(c.totalTaxDue) + "|" + d(c.taxableSalesRatio) + "\n");
        for (var l : c.lines)
            sb.append("CL|" + s(l.boxNo) + "|" + l.itemName + "|" + d(l.amount) + "|" + s(l.category) + "|" + b(l.isTotal) + "|" + s(l.remarks) + "\n");
    }
}
