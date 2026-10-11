package kikan.core.services;

import kikan.TestDb;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.models.Codes;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.List;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 期日管理で足した入れ物を、実データベースに対して確かめる (C# 版 NoteDatabaseTests.cs)。
 *
 * 06_notes_schema.sql は既存のデータベースにもあとから当てる作りにしてある。
 * 当て漏れがあると画面が開いた瞬間に落ちるため、
 * 表・勘定科目・設定・機能・ビューが揃っているかをここで見る。
 *
 * 読むだけなので本番 DB (ExpenseAccountingDb) を使う。SQL Server に接続できない環境ではスキップする。
 */
class NoteDatabaseTests {

    private static Database db;
    private static Boolean available;

    private static synchronized Database db() {
        if (available == null) {
            var d = TestDb.production();
            available = d.testConnection() == null;
            db = available ? d : null;
        }
        return db;
    }

    private static boolean available() {
        db();
        return available;
    }

    private static int count(String sql, Database.Param... ps) {
        return Conv.toInt(db().scalar(sql, ps));
    }

    private static final String SkipMessage = "SQL Server に接続できないためスキップします。";

    /*================================================================
     * 入れ物
     *==============================================================*/

    @Test
    void 証書の表が3つとも作られている() {
        assumeTrue(available(), SkipMessage);

        for (var t : new String[] { "t_note", "t_note_event", "t_note_application" }) {
            assertTrue(
                    count("SELECT COUNT(*) FROM sys.tables WHERE name = @N;", p("@N", t)) == 1,
                    t + " が無い。06_notes_schema.sql を当てていない可能性がある");
        }
    }

    @Test
    void 取引先マスタに決済条件の列が足されている() {
        assumeTrue(available(), SkipMessage);

        for (var c : new String[] { "SettlementType", "BillSiteDays", "CashRatio" }) {
            assertTrue(
                    count("""
                            SELECT COUNT(*) FROM sys.columns
                            WHERE object_id = OBJECT_ID(N'dbo.m_partner') AND name = @N;""", p("@N", c)) == 1,
                    "m_partner." + c + " が無い");
        }
    }

    private record DueRow(String direction, String sourceType, java.time.LocalDate dueDate, BigDecimal amount) { }

    @Test
    void 期日の一覧ビューが引ける() {
        assumeTrue(available(), SkipMessage);

        assertEquals(1, count("SELECT COUNT(*) FROM sys.views WHERE name = N'v_due_schedule';"));

        /* 引けること自体を確かめる。0 件でもよい (中身は業務データ次第)。 */
        var rows = db().query(
                "SELECT TOP (50) Direction, SourceType, DueDate, Amount FROM dbo.v_due_schedule;",
                r -> new DueRow(r.getString(0), r.getString(1), r.getDate(2), r.getDecimal(3)));

        for (var r : rows) {
            assertTrue(List.of(Codes.DueIn, Codes.DueOut).contains(r.direction()));
            assertTrue(List.of("INVOICE", "PAYABLE", "NOTE").contains(r.sourceType()));
            assertTrue(r.amount().signum() > 0, "期日一覧に 0 円以下の行が出ている");
        }
    }

    /*================================================================
     * 勘定科目・設定・機能
     *==============================================================*/

    @Test
    void 証書で使う勘定科目が6つとも登録されている() {
        assumeTrue(available(), SkipMessage);

        var codes = new String[] { "1145", "1146", "1147", "2105", "2106", "7120" };

        for (var c : codes) {
            assertTrue(
                    count("SELECT COUNT(*) FROM dbo.m_account WHERE AccountCode = @C AND IsActive = 1;",
                            p("@C", c)) == 1,
                    "勘定科目 " + c + " が無い");
        }
    }

    @Test
    void 新しい勘定科目にも連結科目が対応づいている() {
        assumeTrue(available(), SkipMessage);
        assumeTrue(count("SELECT COUNT(*) FROM sys.tables WHERE name = N'm_consol_account';") != 0,
                "連結決算を使わないデータベースのためスキップします。");

        /* 05_extension_seed.sql は 06 より前に流れるため、
           あとから足した科目は 06 側で入れている。その入れ漏れを見る。 */
        var missing = db().query("""
                SELECT a.AccountCode
                FROM dbo.m_account a
                WHERE a.AccountCode IN (N'1145', N'1146', N'1147', N'2105', N'2106', N'7120')
                  AND a.IsActive = 1
                  AND NOT EXISTS (SELECT 1 FROM dbo.m_consol_account c
                                  WHERE c.ConsolAccountCode = a.AccountCode);""",
                r -> r.getString(0));

        assertTrue(missing.isEmpty(),
                "連結科目に対応づかない勘定科目がある : " + String.join(", ", missing));
    }

    @Test
    void 証書の設定キーがすべて入っていて_科目を指している() {
        assumeTrue(available(), SkipMessage);

        var accountKeys = new String[] {
            Codes.CfgAccNoteReceivable, Codes.CfgAccNotePayable,
            Codes.CfgAccDensaiReceivable, Codes.CfgAccDensaiPayable,
            Codes.CfgAccNoteDishonored, Codes.CfgAccNoteSaleLoss,
        };

        for (var key : accountKeys) {
            var value = db().queryFirst(
                    "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;",
                    r -> r.isDBNull(0) ? null : r.getString(0), p("@K", key));

            assertFalse(value == null || value.isBlank(), "設定 " + key + " が無い");

            assertTrue(
                    count("SELECT COUNT(*) FROM dbo.m_account WHERE AccountCode = @C AND IsActive = 1;",
                            p("@C", value)) == 1,
                    "設定 " + key + " = " + value + " に当たる勘定科目が無い");
        }
    }

    @Test
    void 期日の設定値は数字で_日数として意味がある() {
        assumeTrue(available(), SkipMessage);

        var alert = db().queryFirst(
                "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;",
                r -> r.getString(0), p("@K", Codes.CfgNoteAlertDays));

        int days = assertDoesNotThrow(() -> Integer.parseInt(alert), "NOTE_ALERT_DAYS が数字でない : " + alert);
        assertTrue(days >= 1 && days <= 365);

        var months = db().queryFirst(
                "SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @K;",
                r -> r.getString(0), p("@K", Codes.CfgDueScheduleMonths));

        int m = assertDoesNotThrow(() -> Integer.parseInt(months), "DUE_SCHEDULE_MONTHS が数字でない : " + months);
        assertTrue(m >= 1 && m <= 60);
    }

    @Test
    void 新しい3画面が機能マスタに登録されている() {
        assumeTrue(available(), SkipMessage);

        for (var f : Keys) {
            assertTrue(
                    count("SELECT COUNT(*) FROM dbo.m_feature WHERE FeatureKey = @K AND IsActive = 1;",
                            p("@K", f)) == 1,
                    "機能 " + f + " が無い。メニューに出ない");
        }
    }

    @Test
    void 新しい機能を開けるロールが決まっている() {
        assumeTrue(available(), SkipMessage);

        /* DefaultRoles が空だと、誰のメニューにも出ない。 */
        for (var f : Keys) {
            var roles = db().queryFirst(
                    "SELECT DefaultRoles FROM dbo.m_feature WHERE FeatureKey = @K;",
                    r -> r.isDBNull(0) ? null : r.getString(0), p("@K", f));

            assertFalse(roles == null || roles.isBlank(),
                    "機能 " + f + " に既定ロールが無い。誰も開けない");

            /* 会計の画面なので、経理は必ず入っている */
            assertTrue(Arrays.asList(roles.split(",")).contains(Codes.RoleAccounting));
        }
    }

    private static final String[] Keys = {
        Codes.Features.FinNote, Codes.Features.FinDueSchedule, Codes.Features.RepDetail,
    };

    /*================================================================
     * 保存されているデータの筋
     *==============================================================*/

    @Test
    void 証書のコード値は決めた範囲に収まっている() {
        assumeTrue(available(), SkipMessage);

        var bad = db().query("""
                SELECT NoteNo, NoteKind, InstrumentType, Status
                FROM dbo.t_note
                WHERE NoteKind NOT IN (N'RECEIVABLE', N'PAYABLE')
                   OR InstrumentType NOT IN (N'BILL', N'DENSAI', N'FACTORING', N'CHECK')
                   OR Status NOT IN (N'HELD', N'ENDORSED', N'DISCOUNTED', N'FACTORED',
                                     N'SETTLED', N'DISHONORED', N'CANCELED');""",
                r -> r.getString(0) + " (" + r.getString(1) + "/" + r.getString(2) + "/" + r.getString(3) + ")");

        assertTrue(bad.isEmpty(), "知らないコード値の証書がある : " + String.join(", ", bad));
    }

    @Test
    void 証書の期日は振出日より前にならない() {
        assumeTrue(available(), SkipMessage);

        var bad = db().query(
                "SELECT NoteNo FROM dbo.t_note WHERE DueDate < IssueDate;",
                r -> r.getString(0));

        assertTrue(bad.isEmpty(), "期日が振出日より前の証書がある : " + String.join(", ", bad));
    }

    @Test
    void 消し込みの合計は証書の金額を超えない() {
        assumeTrue(available(), SkipMessage);

        var bad = db().query("""
                SELECT n.NoteNo, n.Amount, SUM(a.AppliedAmount) AS Applied
                FROM dbo.t_note n
                INNER JOIN dbo.t_note_application a ON a.NoteId = n.NoteId
                GROUP BY n.NoteNo, n.Amount
                HAVING SUM(a.AppliedAmount) > n.Amount;""",
                r -> r.getString(0) + " (券面 " + Fmt.n0(r.getDecimal(1)) + " < 充当 " + Fmt.n0(r.getDecimal(2)) + ")");

        assertTrue(bad.isEmpty(), "充当が券面を超えている証書がある : " + String.join(", ", bad));
    }

    @Test
    void できごとの通番は証書ごとに1から連番になっている() {
        assumeTrue(available(), SkipMessage);

        var bad = db().query("""
                SELECT n.NoteNo
                FROM dbo.t_note n
                INNER JOIN dbo.t_note_event e ON e.NoteId = n.NoteId
                GROUP BY n.NoteNo
                HAVING MIN(e.EventNo) <> 1
                    OR MAX(e.EventNo) <> COUNT(*)
                    OR COUNT(DISTINCT e.EventNo) <> COUNT(*);""",
                r -> r.getString(0));

        assertTrue(bad.isEmpty(), "できごとの通番が飛んでいる証書がある : " + String.join(", ", bad));
    }

    @Test
    void 決済済みの証書には決済日が入っている() {
        assumeTrue(available(), SkipMessage);

        var bad = db().query(
                "SELECT NoteNo FROM dbo.t_note WHERE Status = N'SETTLED' AND SettledDate IS NULL;",
                r -> r.getString(0));

        assertTrue(bad.isEmpty(), "決済済みなのに決済日が無い証書がある : " + String.join(", ", bad));
    }

    @Test
    void 証書番号は重複していない() {
        assumeTrue(available(), SkipMessage);

        var dup = db().query(
                "SELECT NoteNo FROM dbo.t_note GROUP BY NoteNo HAVING COUNT(*) > 1;",
                r -> r.getString(0));

        assertTrue(dup.isEmpty(), "証書番号が重複している : " + String.join(", ", dup));
    }
}
