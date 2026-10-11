package kikan.core.services;

import kikan.core.Dec;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.TaxClass;
import kikan.core.models.TaxCodes;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 伝票単位の消費税計算。
 *
 * 本システムは明細ごとに端数処理するのが既定だが、取引先の請求書が
 * 「税抜の合計に税率を掛けて 1 回だけ端数処理する」形になっていることがある。
 * その場合に帳簿の税額を請求書と一致させるための計算。
 *
 *   明細単位 : 各明細で floor(税抜 × 税率) を求め、その合計を消費税額とする
 *   伝票単位 : 税区分ごとに floor(税抜の合計 × 税率) を求め、その合計を消費税額とする
 *
 * 差額は、その税区分で金額が最も大きい明細に寄せる。1 円のずれを機械的に配分すると
 * 元帳の内訳が読みにくくなるため、寄せ先を 1 行に決めている。
 */
public final class VoucherTaxCalculator {
    private VoucherTaxCalculator() { }

    /** 税区分が付いていて税率のある明細を、税区分 (大文字小文字を区別しない) ごとに出てきた順でまとめる。 */
    private static List<Map.Entry<String, List<JournalLine>>> targetGroups(Journal journal, Map<String, TaxClass> taxes) {
        var groups = new LinkedHashMap<String, Map.Entry<String, List<JournalLine>>>();
        for (var l : journal.lines) {
            if (l.taxCode == null || l.taxCode.isBlank()) continue;
            var t = taxes.get(l.taxCode);
            if (t == null || t.taxRate.signum() <= 0) continue;
            var key = l.taxCode.toUpperCase(Locale.ROOT);
            groups.computeIfAbsent(key, k -> Map.entry(l.taxCode, new ArrayList<>())).getValue().add(l);
        }
        return new ArrayList<>(groups.values());
    }

    /**
     * 伝票単位で計算し直す。apply が true なら明細の税額を書き換える。
     */
    public static VoucherTaxResult calculate(Journal journal, Map<String, TaxClass> taxes, boolean apply) {
        var groups = new ArrayList<VoucherTaxGroup>();
        var before = Dec.sum(journal.lines, l -> l.taxAmount);

        // 税区分が付いていて税率のある明細だけが対象
        for (var group : targetGroups(journal, taxes)) {
            var tax = taxes.get(group.getKey());
            var lines = group.getValue();

            var net = Dec.sum(lines, l -> l.amount);
            var lineTax = Dec.sum(lines, l -> l.taxAmount);
            var voucherTax = Dec.floor(net.multiply(tax.taxRate));

            groups.add(new VoucherTaxGroup(
                    tax.taxCode, tax.taxName, tax.taxRate, net, lineTax, voucherTax, lines.size()));

            if (!apply) continue;

            var diff = voucherTax.subtract(lineTax);
            if (diff.signum() == 0) continue;

            // 差額は、その税区分で最も金額の大きい明細に寄せる
            var target = lines.stream()
                    .sorted(Comparator.comparing((JournalLine l) -> l.amount).reversed()
                            .thenComparingInt(l -> l.lineNo))
                    .findFirst().orElseThrow();
            target.taxAmount = target.taxAmount.add(diff);
        }

        var after = apply
                ? Dec.sum(journal.lines, l -> l.taxAmount)
                : before.add(Dec.sum(groups, VoucherTaxGroup::difference));

        if (apply) {
            journal.taxCalcMode = TaxCodes.CalcVoucher;
            journal.taxAdjustment = after.subtract(before);
        }

        return new VoucherTaxResult(before, after, groups);
    }

    /**
     * 明細単位に戻す。各明細の税額を 税抜 × 税率 で計算し直す。
     */
    public static VoucherTaxResult reset(Journal journal, Map<String, TaxClass> taxes) {
        var before = Dec.sum(journal.lines, l -> l.taxAmount);
        var groups = new ArrayList<VoucherTaxGroup>();

        for (var group : targetGroups(journal, taxes)) {
            var tax = taxes.get(group.getKey());
            var lines = group.getValue();

            for (var line : lines) line.taxAmount = Dec.floor(line.amount.multiply(tax.taxRate));

            var net = Dec.sum(lines, l -> l.amount);
            var lineTax = Dec.sum(lines, l -> l.taxAmount);

            groups.add(new VoucherTaxGroup(
                    tax.taxCode, tax.taxName, tax.taxRate, net, lineTax, Dec.floor(net.multiply(tax.taxRate)), lines.size()));
        }

        var after = Dec.sum(journal.lines, l -> l.taxAmount);

        journal.taxCalcMode = TaxCodes.CalcLine;
        journal.taxAdjustment = BigDecimal.ZERO;

        return new VoucherTaxResult(before, after, groups);
    }
}
