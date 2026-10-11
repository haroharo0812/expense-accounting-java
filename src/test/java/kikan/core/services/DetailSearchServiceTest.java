package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.models.Codes;
import kikan.core.models.DetailFilter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * (Java 版で追加) 明細の横断検索を、テスト用 DB で確かめる。
 * 件数・内訳・一覧が同じ条件で一致すること、会計期間からの日付の直し方、上限の掛け方を見る。
 */
class DetailSearchServiceTest {

    private static DetailSearchService search;

    @BeforeAll
    static void setUp() {
        search = new DetailSearchService(TestDb.database());
    }

    private static DetailFilter wide() {
        var f = new DetailFilter();
        f.from = LocalDate.of(2000, 1, 1);
        f.to = LocalDate.of(2100, 12, 31);
        f.limit = 5000;
        return f;
    }

    @Test
    void 件数と内訳と一覧の合計が一致する() {
        var count = search.count(wide());
        var breakdown = search.breakdown(wide());
        var result = search.search(wide());

        assertTrue(count.count() > 0, "明細が 1 件も無い");
        assertEquals(count.count(), breakdown.stream().mapToInt(b -> b.count).sum());
        assertEquals(0, count.totalAmount().compareTo(Dec.sum(breakdown, b -> b.totalAmount)));

        if (!result.hasMore) {
            assertEquals(count.count(), result.count());
            assertEquals(0, count.totalAmount().compareTo(result.totalAmount));
        }
        assertTrue(breakdown.stream().allMatch(b -> !b.sourceTypeName().equals(b.sourceType)));

        /* 内訳は件数の多い順 */
        for (int i = 1; i < breakdown.size(); i++) assertTrue(breakdown.get(i - 1).count >= breakdown.get(i).count);
    }

    @Test
    void 種類を選ぶと_その種類だけを探す() {
        for (var s : Codes.DetailSources) {
            var f = wide();
            f.sources = new ArrayList<>(List.of(s.value(), "UNKNOWN"));
            var rows = search.search(f).rows;
            assertTrue(rows.stream().allMatch(r -> r.sourceType.equals(s.value())), s.value());
        }
    }

    @Test
    void 上限を超えると_もっとあることを返す() {
        var f = wide();
        f.limit = 1;
        var result = search.search(f);
        assertEquals(1, result.limit);
        assertEquals(1, result.count());
        assertTrue(result.hasMore);

        var g = wide();
        g.limit = 99999;
        assertEquals(5000, search.search(g).limit);
        var h = wide();
        h.limit = 0;
        assertEquals(500, search.search(h).limit);
    }

    @Test
    void 金額と文字で絞れる() {
        var f = wide();
        f.minAmount = new BigDecimal("100000");
        assertTrue(search.search(f).rows.stream().allMatch(r -> r.amount.abs().compareTo(f.minAmount) >= 0));

        var any = search.search(wide()).rows.getFirst();
        var g = wide();
        g.keyword = any.slipNo;
        var rows = search.search(g).rows;
        assertTrue(rows.stream().anyMatch(r -> r.slipNo.equals(any.slipNo)));
    }

    @Test
    void 会計期間を指定すると_日付の範囲に直してから探す() {
        var f = new DetailFilter();
        f.fiscalYear = 2026;
        f.fromPeriod = 7;
        var result = search.drillDown(f);

        assertEquals(LocalDate.of(2026, 10, 1), result.rangeFrom);
        assertEquals(LocalDate.of(2026, 10, 31), result.rangeTo);
        assertEquals(List.of(Codes.SrcJournal), f.sources);
        assertEquals(1000, f.limit);  // 上限を指定していなければ、ドリルダウンは 1000 件まで
        assertEquals(1000, result.limit);

        /* 上限を指定していれば、そちらを使う */
        var limited = new DetailFilter();
        limited.fiscalYear = 2026;
        limited.limit = 200;
        assertEquals(200, search.drillDown(limited).limit);
        assertTrue(result.rows.stream().allMatch(r -> r.sourceType.equals(Codes.SrcJournal)
                && !r.slipDate.isBefore(result.rangeFrom) && !r.slipDate.isAfter(result.rangeTo)));

        var whole = new DetailFilter();
        whole.fiscalYear = 2026;
        var w = search.search(whole);
        assertEquals(LocalDate.of(2026, 4, 1), w.rangeFrom);

        var missing = new DetailFilter();
        missing.fiscalYear = 1990;
        missing.fromPeriod = 2;
        missing.toPeriod = 3;
        var ex = assertThrows(BusinessException.class, () -> search.search(missing));
        assertEquals("1990 年度の第 2〜3 期間が登録されていません。", ex.getMessage());
    }

    /*================================================================
     * 試算表からのドリルダウン : 仕訳の種類を集計と揃える
     *==============================================================*/

    private static BigDecimal tbNet(List<kikan.core.models.TrialBalanceRow> rows, String account) {
        return rows.stream().filter(r -> r.accountCode.equals(account)).findFirst()
                .map(r -> r.periodDebit.subtract(r.periodCredit)).orElse(BigDecimal.ZERO);
    }

    private static DetailFilter drillFilter(String account) {
        var f = new DetailFilter();
        f.fiscalYear = 2026;
        f.fromPeriod = 1;
        f.toPeriod = 13;
        f.accountCode = account;
        f.status = Codes.JnlPosted;   // 試算表は転記済みだけを集計する (TrialBalanceView と同じ)
        return f;
    }

    @Test
    void 決算振替を外した試算表と_同じ科目と期間のドリルダウン合計が一致する() {
        var db = TestDb.database();
        var audit = new AuditService(db);
        var master = new MasterService(db, audit);
        var report = new ReportService(db, master);
        var keiri = master.listUsers().stream().filter(u -> u.loginId.equals("keiri")).findFirst().orElseThrow();

        /* 次期繰越 (CARRY) の仕訳も 1 本置く。試算表は常に除くので、明細からも除かれること */
        db.inTransaction((kikan.core.data.DbTx tx) -> {
            var j = new kikan.core.models.Journal();
            j.journalDate = LocalDate.of(2026, 10, 11);
            j.journalType = Codes.JnlNormal;
            j.description = "次期繰越のテスト";
            var dr = new kikan.core.models.JournalLine();
            dr.drCr = Codes.Debit;
            dr.accountCode = "6120";
            dr.amount = new BigDecimal("777");
            var cr = new kikan.core.models.JournalLine();
            cr.drCr = Codes.Credit;
            cr.accountCode = "1120";
            cr.amount = new BigDecimal("777");
            j.lines.add(dr);
            j.lines.add(cr);
            var id = JournalService.createInternal(tx, keiri, j);
            JournalService.postInternal(tx, keiri, id);
            kikan.core.data.Database.execute(tx, "UPDATE dbo.t_journal SET JournalType = @T WHERE JournalId = @Id;",
                    kikan.core.data.Database.p("@T", Codes.JnlCarry), kikan.core.data.Database.p("@Id", id));
        });

        /* 第 13 期間に損益振替のある科目 (6120 は費用、1330 は資産) で確かめる */
        for (var account : List.of("6120", "1330")) {
            var withoutTransfer = report.getTrialBalance(2026, 1, 13, null, false);
            var withTransfer = report.getTrialBalance(2026, 1, 13, null, true);
            assertNotEquals(0, tbNet(withoutTransfer, account).compareTo(tbNet(withTransfer, account)),
                    account + " : テスト用 DB に損益振替が無く、確かめられない");

            var off = search.drillDown(drillFilter(account), false);
            assertEquals(0, tbNet(withoutTransfer, account).compareTo(off.totalAmount),
                    account + " : 決算振替を外した試算表 " + tbNet(withoutTransfer, account) + " / 明細 " + off.totalAmount);
            assertTrue(off.rows.stream().noneMatch(r -> r.description != null && r.description.contains("次期繰越のテスト")));

            var on = search.drillDown(drillFilter(account), true);
            assertEquals(0, tbNet(withTransfer, account).compareTo(on.totalAmount),
                    account + " : 決算振替を含む試算表 " + tbNet(withTransfer, account) + " / 明細 " + on.totalAmount);
            assertEquals(0, on.totalAmount.compareTo(search.drillDown(drillFilter(account)).totalAmount), "既定は決算振替を含む");
        }

        /* 明細検索の画面 (search) は今までどおり、仕訳の種類で絞らない */
        var all = drillFilter("6120");
        all.sources = new ArrayList<>(List.of(Codes.SrcJournal));
        assertTrue(search.search(all).rows.stream().anyMatch(r -> r.description != null && r.description.contains("次期繰越のテスト")));
    }

    @Test
    void 第1から12期間のドリルダウンは_第13期間の決算振替を拾わず試算表と一致する() {
        var db = TestDb.database();
        var report = new ReportService(db, new MasterService(db, new AuditService(db)));

        for (var account : List.of("6120", "1330")) {
            /* 損益振替は第 13 期間 (第 12 期間と同じ期末日) にある。1〜12 と 1〜13 で試算表が違うこと */
            var tb12 = tbNet(report.getTrialBalance(2026, 1, 12, null, true), account);
            var tb13 = tbNet(report.getTrialBalance(2026, 1, 13, null, true), account);
            assertNotEquals(0, tb12.compareTo(tb13), account + " : 第 13 期間に損益振替が無く、確かめられない");

            var f12 = drillFilter(account);
            f12.toPeriod = 12;
            var d12 = search.drillDown(f12, true);
            assertEquals(0, tb12.compareTo(d12.totalAmount), account + " : 1〜12 試算表 " + tb12 + " / 明細 " + d12.totalAmount);
            assertTrue(d12.rows.stream().allMatch(r -> !r.slipDate.isAfter(LocalDate.of(2027, 3, 31))));

            var d13 = search.drillDown(drillFilter(account), true);
            assertEquals(0, tb13.compareTo(d13.totalAmount), account + " : 1〜13 試算表 " + tb13 + " / 明細 " + d13.totalAmount);

            /* 第 13 期間だけ */
            var only13 = drillFilter(account);
            only13.fromPeriod = 13;
            only13.toPeriod = 13;
            assertEquals(0, tbNet(report.getTrialBalance(2026, 13, 13, null, true), account)
                    .compareTo(search.drillDown(only13, true).totalAmount), account + " : 第 13 期間だけ");
        }
    }
}
