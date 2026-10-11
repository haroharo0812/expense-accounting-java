package kikan.core.services;

import kikan.TestDb;
import kikan.core.models.EbField;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 実データベースに対する検証 (C# 版 EbTests.cs の EbDatabaseTests)。
 * C# 版は本番 DB を読むだけだが、ここではテスト用 DB (本番の複製) を読む。
 */
class EbDatabaseTests {

    private static EbImportService service() {
        var db = TestDb.database();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        var invoice = new InvoiceService(db, audit, master);
        return new EbImportService(db, audit, master, invoice, new ReceiptService(db, audit, master, invoice));
    }

    @Test
    void 既定の取込形式が_2つ入っている() {
        var formats = service().listFormats(false);

        assertTrue(formats.stream().anyMatch(f -> f.formatCode.equals("ZENGIN200")));
        assertTrue(formats.stream().anyMatch(f -> f.formatCode.equals("CSV_STD")));
    }

    @Test
    void どの形式も_保存できる状態になっている() {
        var service = service();
        var bad = new ArrayList<String>();

        for (var f : service.listFormats(false)) {
            var errors = service.validateFormat(f).stream().filter(i -> i.isError).toList();
            if (!errors.isEmpty())
                bad.add(f.formatCode + " : " + errors.stream().map(e -> e.message).collect(Collectors.joining(" / ")));
        }

        assertTrue(bad.isEmpty(), String.join(" / ", bad));
    }

    @Test
    void 固定長の形式は_桁が重なっていない() {
        /* 桁の重なりは、黙って間違った値を拾う。
           既定として配るものは、必ず重なっていない状態にしておく。 */
        var overlaps = new ArrayList<String>();

        for (var f : service().listFormats(false).stream().filter(x -> x.isFixedLength()).toList()) {
            var groups = new LinkedHashMap<String, List<EbField>>();
            for (var x : f.fields) groups.computeIfAbsent(x.recordType, k -> new ArrayList<>()).add(x);

            for (var group : groups.values()) {
                var sorted = group.stream().sorted(Comparator.comparing((EbField x) -> x.startPos,
                        Comparator.nullsFirst(Comparator.naturalOrder()))).toList();
                for (var i = 1; i < sorted.size(); i++) {
                    if (sorted.get(i).startPos != null && sorted.get(i).startPos <= sorted.get(i - 1).endPos())
                        overlaps.add(f.formatCode + " : " + sorted.get(i - 1).fieldName + " と " + sorted.get(i).fieldName);
                }
            }
        }

        assertTrue(overlaps.isEmpty(), String.join(" / ", overlaps));
    }

    @Test
    void 登録済みの名義は_いまの正規化と食い違っていない() {
        /* 正規化の規則を変えたのに、保存済みの値を作り直していないと、
           突合できない名義が残る。それをここで見つける。 */
        var stale = service().listAccounts(false).stream()
                .filter(a -> !a.normalizedName.equals(PayerNameMatcher.normalize(a.payerName)))
                .map(a -> a.partnerCode + " " + a.payerName + " : " + a.normalizedName + " ≠ " + PayerNameMatcher.normalize(a.payerName))
                .toList();

        assertTrue(stale.isEmpty(), "正規化の形が古いままの名義 : " + String.join(" / ", stale));
    }

    @Test
    void 同じ名義が_2つの取引先に登録されていない() {
        // 登録されていると、その名義の入金が永遠に不明のままになる
        var groups = new LinkedHashMap<String, LinkedHashSet<String>>();
        for (var a : service().listAccounts().stream().filter(a -> !a.hasAccount()).toList())
            groups.computeIfAbsent(a.normalizedName, k -> new LinkedHashSet<>()).add(a.partnerCode);

        var duplicated = groups.entrySet().stream().filter(g -> g.getValue().size() > 1).map(java.util.Map.Entry::getKey).toList();

        assertTrue(duplicated.isEmpty(), "重複している名義 : " + String.join(", ", duplicated));
    }
}
