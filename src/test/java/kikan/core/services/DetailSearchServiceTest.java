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
        assertEquals(500, f.limit);   // 既定の上限が 500 なので、C# 版と同じく 1000 にはならない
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
}
