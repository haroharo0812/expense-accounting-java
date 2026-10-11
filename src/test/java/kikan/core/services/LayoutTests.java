package kikan.core.services;

import kikan.core.models.BiMetricCatalog;
import kikan.core.models.ChartKinds;
import kikan.core.models.ColumnAligns;
import kikan.core.models.PaperSize;
import kikan.core.models.ReportCatalog;
import kikan.core.models.ReportLayoutColumn;
import kikan.core.models.ReportTable;
import kikan.core.models.ValueFormats;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 表示レイアウト (BI 画面・帳票) の検証 (C# の LayoutTests.cs)。
 *
 * データベースに触らず確かめられるところ ——
 * カタログの整合、設定の突き合わせ、値の書式 —— を対象にする。
 *
 * ReportTableTests のうち ReportFormatter の 3 件と XlsxWriterTests は、
 * G2 の XlsxWriterTest に移してあるので、ここには置かない。
 */
class LayoutTests {

    @Nested
    class LayoutCatalogTests {
        /*================================================================
         * BI 画面
         *==============================================================*/

        @Test
        void 指標のキーは_重複していない() {
            var keys = Arrays.stream(BiMetricCatalog.All).map(m -> m.key).toList();
            assertEquals(keys.size(), new HashSet<>(keys).size());
        }

        @Test
        void 指標の既定の形は_その指標で出せる形に入っている() {
            // 既定が出せない形だと、設定を開いた瞬間に保存できなくなる
            for (var m : BiMetricCatalog.All)
                assertTrue(Arrays.asList(m.allowedKinds).contains(m.defaultKind), m.key);
        }

        @Test
        void 指標が選べる形は_すべて知っている形である() {
            for (var m : BiMetricCatalog.All)
                for (var kind : m.allowedKinds)
                    assertTrue(Arrays.asList(ChartKinds.All).contains(kind), kind);
        }

        @Test
        void 何も設定しないときの並びは_今までの画面と同じ4枚() {
            var cards = BiMetricCatalog.defaultCards();

            var visible = cards.stream().filter(c -> c.isVisible)
                    .sorted(Comparator.comparingInt(c -> c.displayOrder)).toList();
            assertEquals(4, visible.size());
            assertEquals(
                    List.of(
                            BiMetricCatalog.MonthlyRevenueExpense,
                            BiMetricCatalog.ExpenseBreakdown,
                            BiMetricCatalog.MonthlyProfit,
                            BiMetricCatalog.DeptRevenue),
                    visible.stream().map(c -> c.metricKey).toList());
        }

        @Test
        void 既定の並びには_すべての指標の行がある() {
            // 隠れていても行があれば、設定画面で出せることに気づける
            var cards = BiMetricCatalog.defaultCards();

            for (var m : BiMetricCatalog.All)
                assertTrue(cards.stream().anyMatch(c -> c.metricKey.equals(m.key)), m.key);
        }

        @Test
        void 既定の並びの形は_どれもその指標で出せる() {
            for (var c : BiMetricCatalog.defaultCards()) {
                var metric = BiMetricCatalog.find(c.metricKey);
                assertNotNull(metric);
                assertTrue(Arrays.asList(metric.allowedKinds).contains(c.chartKind));
            }
        }

        /*================================================================
         * 帳票
         *==============================================================*/

        @Test
        void 帳票のキーは_重複していない() {
            var keys = Arrays.stream(ReportCatalog.All).map(r -> r.key).toList();
            assertEquals(keys.size(), new HashSet<>(keys).size());
        }

        @Test
        void 帳票の列のキーは_同じ帳票の中で重複していない() {
            // 重なっていると、設定を保存するときに主キーで落ちる
            for (var r : ReportCatalog.All) {
                var keys = Arrays.stream(r.columns).map(c -> c.key).toList();
                assertEquals(keys.size(), new HashSet<>(keys).size(), r.key);
            }
        }

        @Test
        void 帳票の列は_どれも知っている寄せ方と書式である() {
            for (var r : ReportCatalog.All)
                for (var c : r.columns) {
                    assertTrue(Arrays.asList(ColumnAligns.All).contains(c.align));
                    assertTrue(Arrays.asList(ValueFormats.All).contains(c.valueFormat));
                }
        }

        @Test
        void 合計する列は_数で持っている列だけ() {
            // 文字の列を合計しようとすると、保存のときに弾かれる
            for (var r : ReportCatalog.All)
                for (var c : Arrays.stream(r.columns).filter(c -> c.isTotal).toList())
                    assertTrue(ValueFormats.isNumeric(c.valueFormat),
                            r.name + " の " + c.caption + " は文字の列なのに合計しようとしている");
        }

        @Test
        void 既定のレイアウトは_出す列が必ず1つ以上ある() {
            for (var r : ReportCatalog.All) {
                var layout = ReportCatalog.defaultLayout(r.key);
                assertFalse(layout.visibleColumns().isEmpty());
            }
        }

        @Test
        void 既定のレイアウトの列幅は_用紙に収まっている() {
            // 収まらなくても縮めて刷るが、既定でそうなっているのは設計の手落ち。
            // 1 本目で止めず、直すべき帳票をまとめて挙げる
            var over = new ArrayList<String>();
            for (var r : ReportCatalog.All) {
                var layout = ReportCatalog.defaultLayout(r.key);
                if (layout.overflows())
                    over.add(r.name + " : 列 " + kikan.core.Fmt.n(layout.totalWidthMm(), "0.#") + " mm > 用紙の内側 "
                            + kikan.core.Fmt.n(layout.bodyWidthMm(), "0.#") + " mm");
            }

            assertTrue(over.isEmpty(), String.join(" / ", over));
        }

        @Test
        void 用紙は_縦と横で幅と高さが入れ替わる() {
            var layout = ReportCatalog.defaultLayout(ReportCatalog.TrialBalance);
            layout.paperSize = "A4";
            layout.marginLeftMm = layout.marginRightMm = 0;
            layout.marginTopMm = layout.marginBottomMm = 0;

            layout.orientation = "PORTRAIT";
            assertEquals(210, layout.bodyWidthMm(), 0.1);
            assertEquals(297, layout.bodyHeightMm(), 0.1);

            layout.orientation = "LANDSCAPE";
            assertEquals(297, layout.bodyWidthMm(), 0.1);
            assertEquals(210, layout.bodyHeightMm(), 0.1);
        }

        @Test
        void 知らない用紙を指定したら_A4として扱う() {
            assertEquals("A4", PaperSize.find("SOMETHING").code);
        }

        /*================================================================
         * カタログとの突き合わせ
         *==============================================================*/

        @Test
        void 保存後に列が増えたら_隠した状態で足される() {
            /* 古い版で保存した設定を開いたときの動き。
               足さないと、増えた列は設定画面にも出てこない */
            var saved = ReportCatalog.defaultLayout(ReportCatalog.TrialBalance);
            saved.columns.removeIf(c -> c.columnKey.equals("BalanceDebit") || c.columnKey.equals("BalanceCredit"));

            var merged = LayoutService.mergeWithCatalog(saved);

            var added = merged.columns.stream().filter(c -> c.columnKey.equals("BalanceDebit")).toList();
            assertEquals(1, added.size());
            assertFalse(added.get(0).isVisible);
            assertEquals(
                    ReportCatalog.find(ReportCatalog.TrialBalance).columns.length,
                    merged.columns.size());
        }

        @Test
        void 無くなった列は_落とされる() {
            // 残しても値が無い。出す設定のままだと空の列が刷られてしまう
            var saved = ReportCatalog.defaultLayout(ReportCatalog.TrialBalance);
            var old = new ReportLayoutColumn();
            old.columnKey = "MukashiNoRetsu";
            old.isVisible = true;
            saved.columns.add(old);

            var merged = LayoutService.mergeWithCatalog(saved);

            assertTrue(merged.columns.stream().noneMatch(c -> c.columnKey.equals("MukashiNoRetsu")));
        }

        @Test
        void 突き合わせても_元のレイアウトは書き換わらない() {
            var saved = ReportCatalog.defaultLayout(ReportCatalog.TrialBalance);
            saved.columns.removeIf(c -> c.columnKey.equals("BalanceDebit"));
            var before = saved.columns.size();

            LayoutService.mergeWithCatalog(saved);

            assertEquals(before, saved.columns.size());
        }

        @Test
        void 出す列は_並び順で返る() {
            var layout = ReportCatalog.defaultLayout(ReportCatalog.Ledger);
            layout.columns.stream().filter(c -> c.columnKey.equals("Balance")).findFirst().orElseThrow().displayOrder = 1;

            assertEquals("Balance", layout.visibleColumns().get(0).columnKey);
        }
    }

    /** 合計行の検証 (書式の 3 件は G2 の XlsxWriterTest にある)。 */
    @Nested
    class ReportTableTests {
        private ReportTable sample() {
            var layout = ReportCatalog.defaultLayout(ReportCatalog.DueSchedule);
            var table = new ReportTable();
            table.title = "期日管理";
            table.columns = layout.visibleColumns();

            table.rows.add(new Object[] {"2026/04", 3, new BigDecimal("1000000"), 2, new BigDecimal("400000"), new BigDecimal("600000"), new BigDecimal("600000")});
            table.rows.add(new Object[] {"2026/05", 1, new BigDecimal("250000"), 4, new BigDecimal("900000"), new BigDecimal("-650000"), new BigDecimal("-50000")});
            return table;
        }

        private void assertDec(String expected, Object actual) {
            assertInstanceOf(BigDecimal.class, actual);
            assertEquals(0, new BigDecimal(expected).compareTo((BigDecimal) actual), "期待 " + expected + " / 実際 " + actual);
        }

        @Test
        void 合計行は_合計する列だけ埋まる() {
            var table = sample();
            var total = table.buildTotalRow();

            assertNotNull(total);
            assertNull(total[0]);                      // 期 (文字)
            assertDec("1250000", total[2]);          // 入金
            assertDec("1300000", total[4]);          // 支払
            assertDec("-50000", total[5]);            // 差引
            assertNull(total[6]);                       // 残高の見込みは足さない
        }

        @Test
        void 件数の列も_合計する() {
            var table = sample();
            var total = table.buildTotalRow();

            assertDec("4", total[1]);
            assertDec("6", total[3]);
        }

        @Test
        void 合計する列が無ければ_合計行は作らない() {
            var table = new ReportTable();
            var c = new ReportLayoutColumn();
            c.columnKey = "A";
            c.valueFormat = ValueFormats.Text;
            table.columns = new ArrayList<>(List.of(c));
            table.rows.add(new Object[] {"あ"});

            assertNull(table.buildTotalRow());
        }

        @Test
        void 画面から来た文字列の金額も_数として足せる() {
            /* 画面の表が書式済みの文字列を持っている場合がある。
               「1,234」「△500」も数として拾う */
            var a = new BigDecimal[1];
            assertTrue(ReportTable.tryDecimal("1,234", a));
            assertEquals(0, new BigDecimal("1234").compareTo(a[0]));

            var b = new BigDecimal[1];
            assertTrue(ReportTable.tryDecimal("△500", b));
            assertEquals(0, new BigDecimal("-500").compareTo(b[0]));

            assertFalse(ReportTable.tryDecimal("—", new BigDecimal[1]));
            assertFalse(ReportTable.tryDecimal(null, new BigDecimal[1]));
        }
    }
}
