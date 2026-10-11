package kikan.core.services;

import kikan.TestDb;
import kikan.core.Dec;
import kikan.core.models.Codes;
import kikan.core.models.DueFilter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/**
 * (Java 版で追加) 期日管理・資金繰りの集計を、テスト用 DB で確かめる。
 * 集計 (月別・週別・取引先別・決済手段別) と明細は同じ条件を通すので、合計が必ず一致すること。
 */
class DueScheduleServiceTest {

    private static DueScheduleService due;

    @BeforeAll
    static void setUp() {
        due = new DueScheduleService(TestDb.database());
    }

    private static DueFilter wide() {
        var f = new DueFilter();
        f.from = LocalDate.of(2000, 1, 1);
        f.to = LocalDate.of(2100, 12, 31);
        return f;
    }

    @Test
    void 月別のまとめと明細の合計は一致し_残高は期首から積み上がる() {
        var f = wide();
        f.openingBalance = new BigDecimal("1000000");

        var rows = due.list(f);
        var summary = due.summary(f);
        assertFalse(rows.isEmpty(), "期日一覧が空 (テスト用 DB に請求書・債務・証書が無い)");

        var inList = Dec.sum(rows.stream().filter(r -> r.isIn()).toList(), r -> r.amount);
        var outList = Dec.sum(rows.stream().filter(r -> !r.isIn()).toList(), r -> r.amount);
        assertEquals(0, inList.compareTo(Dec.sum(summary, s -> s.inAmount)));
        assertEquals(0, outList.compareTo(Dec.sum(summary, s -> s.outAmount)));
        assertEquals(rows.size(), summary.stream().mapToInt(s -> s.inCount + s.outCount).sum());

        var running = f.openingBalance;
        for (var s : summary) {
            assertEquals(1, s.bucket.getDayOfMonth(), "月の初日で切っていない : " + s.bucket);
            assertEquals("MONTH", s.unit);
            running = running.add(s.netAmount());
            assertEquals(0, running.compareTo(s.balance));
        }

        /* 明細は期日の順 */
        for (int i = 1; i < rows.size(); i++) assertFalse(rows.get(i).dueDate.isBefore(rows.get(i - 1).dueDate));
    }

    @Test
    void 週別のまとめは月曜で切る() {
        var f = wide();
        f.unit = "WEEK";
        var summary = due.summary(f);
        assertFalse(summary.isEmpty());
        for (var s : summary) {
            assertEquals(DayOfWeek.MONDAY, s.bucket.getDayOfWeek(), s.bucket.toString());
            assertTrue(s.bucketName().endsWith(" の週"));
        }
    }

    @Test
    void 取引先別と決済手段別の合計も明細と一致する() {
        var f = wide();
        var total = Dec.sum(due.list(f), r -> r.amount);

        var byPartner = due.byPartner(f);
        assertEquals(0, total.compareTo(Dec.sum(byPartner, r -> r.inAmount.add(r.outAmount))));
        assertTrue(byPartner.stream().allMatch(r -> r.partnerName != null && !r.partnerName.isEmpty()));

        var byInst = due.byInstrument(f);
        assertEquals(0, total.compareTo(Dec.sum(byInst, r -> r.amount)));
        assertTrue(byInst.stream().allMatch(r -> !r.instrumentName().isEmpty()));
    }

    @Test
    void 区分と取引先で絞れる() {
        var f = wide();
        f.direction = Codes.DueOut;
        assertTrue(due.list(f).stream().allMatch(r -> r.direction.equals(Codes.DueOut)));

        var any = due.list(wide()).getFirst();
        var g = wide();
        g.partnerCode = any.partnerCode;
        g.instrumentType = any.instrumentType;
        var rows = due.list(g);
        assertFalse(rows.isEmpty());
        assertTrue(rows.stream().allMatch(r -> r.instrumentType.equals(any.instrumentType)));
    }

    @Test
    void 期日が近いものと過ぎたものを拾う() {
        var asOf = LocalDate.now();
        var alerts = due.alerts(asOf, 14);
        assertTrue(alerts.stream().allMatch(a -> !a.dueDate.isAfter(asOf.plusDays(14))));
        assertEquals(alerts.size(), due.alerts(asOf).size());

        var far = due.alerts(LocalDate.of(2100, 1, 1), 0);
        assertEquals(due.list(new DueFilter()).size(), far.size());
    }
}
