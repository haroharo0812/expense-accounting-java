package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.models.Bulletin;
import kikan.core.models.BulletinTarget;
import kikan.core.models.Codes;
import kikan.core.models.TaskComment;
import kikan.core.models.WorkTask;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.*;

/** 掲示板と作業依頼のモデル (C# 版 BoardTests.cs)。 */
class BoardTests {

    private static void assertDec(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual), "期待 " + expected + " / 実際 " + actual);
    }

    /*================================================================
     * BulletinModelTests
     *==============================================================*/

    @Nested
    class BulletinModelTests {
        private Bulletin bulletin(LocalDate from, LocalDate to, String status) {
            var b = new Bulletin();
            b.title = "お知らせ";
            b.body = "本文";
            b.publishFrom = from;
            b.publishTo = to;
            b.status = status;
            return b;
        }

        @Test
        void 掲載中で期間内のものだけ一覧に出す() {
            var today = LocalDate.now();
            var now = bulletin(today.plusDays(-1), today.plusDays(7), Codes.BoardPublished);
            var future = bulletin(today.plusDays(1), null, Codes.BoardPublished);
            var past = bulletin(today.plusDays(-10), today.plusDays(-1), Codes.BoardPublished);
            var draft = bulletin(today, null, Codes.BoardDraft);

            assertTrue(now.isVisibleNow());
            assertFalse(future.isVisibleNow());   // 開始前
            assertFalse(past.isVisibleNow());     // 終了後
            assertFalse(draft.isVisibleNow());    // 下書き
        }

        @Test
        void 期限なしの掲示はずっと期間内になる() {
            var b = bulletin(LocalDate.now().plusYears(-1), null, Codes.BoardPublished);

            assertTrue(b.isInPeriod());
            assertEquals(Fmt.d(LocalDate.now().plusYears(-1), "yyyy/MM/dd") + " 〜", b.periodText());
        }

        @Test
        void 宛先の説明を組み立てる() {
            var b = bulletin(LocalDate.now(), null, Codes.BoardPublished);
            var t1 = new BulletinTarget();
            t1.targetType = Codes.TargetDept;
            t1.targetKey = "D200";
            t1.targetName = "工事部";
            var t2 = new BulletinTarget();
            t2.targetType = Codes.TargetDept;
            t2.targetKey = "D300";
            t2.targetName = "技術部";
            b.targets.add(t1);
            b.targets.add(t2);

            assertEquals("工事部, 技術部", b.targetText());
        }

        @Test
        void 全社あては宛先名を全社と表示する() {
            var t = new BulletinTarget();
            t.targetType = Codes.TargetAll;

            assertEquals("全社", t.displayName());
            assertEquals("全社", Codes.targetTypeName(Codes.TargetAll));
        }

        @Test
        void 宛先がなければその旨を表示する() {
            assertEquals("(宛先なし)", bulletin(LocalDate.now(), null, Codes.BoardDraft).targetText());
        }

        @Test
        void 既読率を求める() {
            var b = bulletin(LocalDate.now(), null, Codes.BoardPublished);
            b.targetUserCount = 9;
            b.readCount = 3;

            assertDec("33.3", b.readRate());
        }

        @Test
        void 宛先が0人なら既読率は0にする() {
            var b = bulletin(LocalDate.now(), null, Codes.BoardPublished);
            assertDec("0", b.readRate());
        }

        @Test
        void 掲載終了した掲示は編集できない() {
            assertTrue(bulletin(LocalDate.now(), null, Codes.BoardDraft).isEditable());
            assertTrue(bulletin(LocalDate.now(), null, Codes.BoardPublished).isEditable());
            assertFalse(bulletin(LocalDate.now(), null, Codes.BoardClosed).isEditable());
        }

        @Test
        void 分類と重要度の表示名を返す() {
            assertEquals("お知らせ", Codes.boardCategoryName(Codes.BoardNotice));
            assertEquals("規程・通達", Codes.boardCategoryName(Codes.BoardRule));
            assertEquals("緊急", Codes.importanceName(Codes.ImpUrgent));
            assertEquals("掲載中", Codes.boardStatusName(Codes.BoardPublished));
        }
    }

    /*================================================================
     * WorkTaskModelTests
     *==============================================================*/

    @Nested
    class WorkTaskModelTests {
        private WorkTask task(String status, LocalDate due) {
            var t = new WorkTask();
            t.taskNo = "TSK-202609-0001";
            t.title = "作業";
            t.status = status;
            t.dueDate = due;
            return t;
        }

        private WorkTask task(String status) {
            return task(status, null);
        }

        @Test
        void 完了や取消は未完了に数えない() {
            assertTrue(task(Codes.WorkNew).isOpen());
            assertTrue(task(Codes.WorkAssigned).isOpen());
            assertTrue(task(Codes.WorkInProgress).isOpen());
            assertTrue(task(Codes.WorkReview).isOpen());
            assertFalse(task(Codes.WorkDone).isOpen());
            assertFalse(task(Codes.WorkClosed).isOpen());
            assertFalse(task(Codes.WorkCanceled).isOpen());
        }

        @Test
        void 未完了で期限を過ぎたものだけ超過とする() {
            var today = LocalDate.now();
            assertTrue(task(Codes.WorkInProgress, today.plusDays(-1)).isOverdue());
            assertFalse(task(Codes.WorkInProgress, today).isOverdue());
            assertFalse(task(Codes.WorkDone, today.plusDays(-1)).isOverdue());   // 終わっていれば超過ではない
            assertFalse(task(Codes.WorkInProgress).isOverdue());                  // 期限なし
        }

        @Test
        void 期限までの日数を求める() {
            var today = LocalDate.now();
            assertEquals(3, task(Codes.WorkNew, today.plusDays(3)).daysToDue());
            assertEquals(-2, task(Codes.WorkNew, today.plusDays(-2)).daysToDue());
            assertNull(task(Codes.WorkNew).daysToDue());
        }

        @Test
        void 見積に対する実績の割合を求める() {
            var t = task(Codes.WorkInProgress);
            t.estimatedHours = new BigDecimal("8");
            t.actualHours = new BigDecimal("10");

            assertDec("125", t.hourRate());
            assertTrue(t.isOverEstimate());
        }

        @Test
        void 見積が0なら割合は0で超過ともしない() {
            var t = task(Codes.WorkInProgress);
            t.actualHours = new BigDecimal("5");

            assertDec("0", t.hourRate());
            assertFalse(t.isOverEstimate());
        }

        @Test
        void 取消した作業依頼は編集できない() {
            assertTrue(task(Codes.WorkInProgress).isEditable());
            assertFalse(task(Codes.WorkCanceled).isEditable());
        }

        @Test
        void 状態と優先度の表示名を返す() {
            assertEquals("新規", Codes.workTaskStatusName(Codes.WorkNew));
            assertEquals("対応中", Codes.workTaskStatusName(Codes.WorkInProgress));
            assertEquals("確認待ち", Codes.workTaskStatusName(Codes.WorkReview));
            assertEquals("緊急", Codes.priorityName(Codes.PrioUrgent));
            assertEquals("低", Codes.priorityName(Codes.PrioLow));
        }
    }

    /*================================================================
     * TaskCommentTests
     *==============================================================*/

    @Nested
    class TaskCommentTests {
        @Test
        void 状態と進捗の変更を説明にする() {
            var c = new TaskComment();
            c.statusBefore = Codes.WorkAssigned;
            c.statusAfter = Codes.WorkInProgress;
            c.progressBefore = 0;
            c.progressAfter = 40;
            c.spentHours = new BigDecimal("3");

            assertTrue(c.hasChange());
            assertTrue(c.changeText().contains("状態 担当割当 → 対応中"));
            assertTrue(c.changeText().contains("進捗 0% → 40%"));
            assertTrue(c.changeText().contains("作業時間 +3h"));
        }

        @Test
        void 担当者の変更を説明にする() {
            var c = new TaskComment();
            c.assigneeBefore = null;
            c.assigneeAfter = 2;
            c.assigneeAfterName = "山田 一郎";

            assertTrue(c.changeText().contains("担当 (未割当) → 山田 一郎"));
        }

        @Test
        void 変更がなければコメントだけとして扱う() {
            var c = new TaskComment();
            c.comment = "確認しました。";

            assertFalse(c.hasChange());
            assertEquals("", c.changeText());
        }

        @Test
        void 同じ値への更新は変更として扱わない() {
            var c = new TaskComment();
            c.statusBefore = Codes.WorkInProgress;
            c.statusAfter = Codes.WorkInProgress;
            c.progressBefore = 40;
            c.progressAfter = 40;
            c.assigneeBefore = 2;
            c.assigneeAfter = 2;

            assertFalse(c.hasChange());
        }
    }
}
