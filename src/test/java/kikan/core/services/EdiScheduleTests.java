package kikan.core.services;

import kikan.core.models.EdiCodes;
import kikan.core.models.EdiInterface;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.*;

/** スケジュールの計算 (C# 版 EdiTests.cs の EdiScheduleTests)。 */
class EdiScheduleTests {

    private static EdiInterface interval(int minutes) {
        var d = new EdiInterface();
        d.scheduleType = EdiCodes.ScheduleInterval;
        d.intervalMinutes = minutes;
        return d;
    }

    @Test
    void 一定間隔は前回の終了時刻から次回を決める() {
        var from = LocalDateTime.of(2026, 9, 7, 20, 0, 0);
        assertEquals(from.plusMinutes(60), EdiService.calculateNextRun(interval(60), from));
        assertEquals(from.plusMinutes(15), EdiService.calculateNextRun(interval(15), from));
    }

    @Test
    void 毎日実行は当日の時刻を過ぎていれば翌日になる() {
        var def = new EdiInterface();
        def.scheduleType = EdiCodes.ScheduleDaily;
        def.dailyTime = Duration.ofHours(7);

        // 朝 6 時に実行 → 当日 7 時
        assertEquals(LocalDateTime.of(2026, 9, 7, 7, 0, 0),
                EdiService.calculateNextRun(def, LocalDateTime.of(2026, 9, 7, 6, 0, 0)));

        // 夜 20 時に実行 → 翌日 7 時
        assertEquals(LocalDateTime.of(2026, 9, 8, 7, 0, 0),
                EdiService.calculateNextRun(def, LocalDateTime.of(2026, 9, 7, 20, 0, 0)));
    }

    @Test
    void 手動のみは次回予定を持たない() {
        var def = new EdiInterface();
        def.scheduleType = EdiCodes.ScheduleManual;
        assertNull(EdiService.calculateNextRun(def, LocalDateTime.now()));
    }

    @Test
    void 間隔が未設定なら60分として扱う() {
        var def = new EdiInterface();
        def.scheduleType = EdiCodes.ScheduleInterval;
        var from = LocalDateTime.of(2026, 9, 7, 20, 0, 0);
        assertEquals(from.plusMinutes(60), EdiService.calculateNextRun(def, from));
    }

    @Test
    void スケジュールの表示文言を組み立てる() {
        assertEquals("60 分ごと", interval(60).scheduleText());
        assertEquals("手動のみ", new EdiInterface().scheduleText());
        var daily = new EdiInterface();
        daily.scheduleType = EdiCodes.ScheduleDaily;
        daily.dailyTime = Duration.ofHours(7);
        assertEquals("毎日 07:00", daily.scheduleText());
    }
}
