package kikan.core.services;

import kikan.TestDb;
import kikan.core.models.Codes;
import kikan.core.models.GeneralRequest;
import kikan.core.models.GeneralRequestFilter;
import kikan.core.models.RequestField;
import kikan.core.models.RequestType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.services.G1aTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 稟議などの汎用申請 (GeneralRequestService)。
 * C# の FeatureAndRequestTests.RequestTypeTests と DatabaseIntegrationTests の汎用申請の部分、
 * およびテスト用 DB での 稟議の作成 → 申請 → 承認 の流れ。
 */
class GeneralRequestServiceTest {

    private static GeneralRequest req(String status) {
        var r = new GeneralRequest();
        r.status = status;
        return r;
    }

    /*================================================================
     * C# FeatureAndRequestTests.RequestTypeTests
     *==============================================================*/

    @Nested
    class RequestTypeTests {
        @Test
        void 選択肢は縦棒で区切って解釈される() {
            var f = new RequestField();
            f.choices = "年次有給休暇|特別休暇|欠勤";
            assertArrayEquals(new String[] {"年次有給休暇", "特別休暇", "欠勤"}, f.choiceList());
        }

        @Test
        void 選択肢が未設定なら空になる() {
            assertEquals(0, new RequestField().choiceList().length);
            var f = new RequestField();
            f.choices = "   ";
            assertEquals(0, f.choiceList().length);
        }

        @Test
        void 見出しは未設定時に既定の文言になる() {
            var t = new RequestType();
            assertEquals("金額", t.amountCaption());
            assertEquals("内容", t.bodyCaption());

            var ringi = new RequestType();
            ringi.amountLabel = "稟議金額";
            ringi.bodyLabel = "稟議事項";
            assertEquals("稟議金額", ringi.amountCaption());
            assertEquals("稟議事項", ringi.bodyCaption());
        }

        @Test
        void 汎用申請も下書きと差戻しのみ編集できる() {
            assertTrue(req(Codes.ReqDraft).isEditable());
            assertTrue(req(Codes.ReqReturned).isEditable());
            assertFalse(req(Codes.ReqPending).isEditable());
            assertFalse(req(Codes.ReqApproved).isEditable());
        }

        @Test
        void 承認済みと却下と取下げはワークフロー終了とみなす() {
            assertTrue(req(Codes.ReqApproved).isClosed());
            assertTrue(req(Codes.ReqRejected).isClosed());
            assertTrue(req(Codes.ReqCanceled).isClosed());
            assertFalse(req(Codes.ReqPending).isClosed());
        }
    }

    /*================================================================
     * C# DatabaseIntegrationTests (汎用申請の部分。本番 DB を読むだけ)
     *==============================================================*/

    @Nested
    class DatabaseIntegrationTests {
        @Test
        void 承認済みの汎用申請に未処理のステップが残っていない() {
            var broken = TestDb.production().query("""
                    SELECT r.RequestNo
                    FROM dbo.t_general_request r
                    INNER JOIN dbo.t_general_approval_task t ON t.RequestId = r.RequestId
                    WHERE r.Status = N'APPROVED' AND t.Status = N'WAITING';""", r -> r.getString(0));
            assertEquals(List.of(), broken);
        }

        @Test
        void 承認待ちの汎用申請の現在ステップが承認待ちになっている() {
            var broken = TestDb.production().query("""
                    SELECT r.RequestNo
                    FROM dbo.t_general_request r
                    WHERE r.Status = N'PENDING'
                      AND NOT EXISTS (
                          SELECT 1 FROM dbo.t_general_approval_task t
                          WHERE t.RequestId = r.RequestId AND t.StepNo = r.CurrentStepNo AND t.Status = N'WAITING');""",
                    r -> r.getString(0));
            assertEquals(List.of(), broken);
        }

        @Test
        void 申請種別の承認ルート系統に対応するルールが存在する() {
            var prod = TestDb.production();
            var audit = new AuditService(prod);
            var general = new GeneralRequestService(prod, audit);
            var master = new MasterService(prod, audit);

            var types = general.listTypes(false);
            assertFalse(types.isEmpty());

            for (var t : types) {
                var rules = master.listApprovalRules(true, t.ruleGroup);
                assertTrue(rules.size() > 0, t.typeName + " の承認ルート系統 '" + t.ruleGroup + "' にルールがありません。");
            }
        }

        @Test
        void 申請種別と入力項目を読み込める() {
            var prod = TestDb.production();
            var general = new GeneralRequestService(prod, new AuditService(prod));
            var types = general.listTypes(true, true);
            var ringi = types.stream().filter(t -> t.requestTypeCode.equals("RINGI")).findFirst().orElseThrow();
            assertEquals("稟議申請", ringi.typeName);
            assertEquals(5, ringi.fields.size());
            var t = general.getType("LEAVE");
            assertEquals(List.of("休暇区分", "開始日", "終了日", "日数", "連絡先"), t.fields.stream().map(f -> f.fieldName).toList());
            assertNull(general.getType("NO_SUCH"));
        }
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    @Test
    void 入力チェック_必須項目と型と選択肢と期間() {
        var svc = general();
        var leave = svc.getType("LEAVE");
        var r = new GeneralRequest();
        r.requestTypeCode = "LEAVE";
        r.title = "";
        r.requestDate = LocalDate.now().plusDays(1);
        r.values.put(1, "有給");          // 選択肢にない
        r.values.put(2, "2026/10/20");
        r.values.put(3, "2026/10/18");    // 開始日より前
        r.values.put(4, "abc");           // 数値でない
        var texts = svc.validate(r, leave).stream().map(Object::toString).toList();
        assertEquals(List.of(
                "[エラー] 件名 : 件名を入力してください。",
                "[エラー] 申請日 : 申請日が未来日です。",
                "[エラー] 休暇区分 : 選択肢にない値です (有給)。",
                "[エラー] 日数 : 数値として認識できません (abc)。",
                "[エラー] 期間 : 終了日が開始日より前になっています。"), texts);

        r.title = "休暇";
        r.requestDate = LocalDate.now();
        r.values.clear();
        r.values.put(2, "2026/13/40");
        texts = svc.validate(r, leave).stream().map(Object::toString).toList();
        assertEquals(List.of(
                "[エラー] 休暇区分 : 入力してください。",
                "[エラー] 開始日 : 日付として認識できません (2026/13/40)。",
                "[エラー] 終了日 : 入力してください。",
                "[エラー] 日数 : 入力してください。"), texts);
    }

    @Test
    void 金額がゼロなら警告になる() {
        var svc = general();
        var ringi = svc.getType("RINGI");
        var r = new GeneralRequest();
        r.title = "稟議";
        r.values.put(1, "目的");
        r.values.put(2, "2026-11-01");
        var issues = svc.validate(r, ringi);
        assertEquals(1, issues.size());
        assertFalse(issues.get(0).isError);
        var cap = ringi.amountCaption();
        assertEquals("[警告] " + cap + " : " + cap + "が 0 円です。金額が不要な申請でなければ入力してください。", issues.get(0).toString());
    }

    @Test
    void 日付の読み取り() {
        assertEquals(LocalDate.of(2026, 10, 11), GeneralRequestService.tryParseDate("2026/10/11").toLocalDate());
        assertEquals(LocalDate.of(2026, 1, 5), GeneralRequestService.tryParseDate("2026-1-5").toLocalDate());
        assertEquals(LocalDate.of(2026, 10, 11), GeneralRequestService.tryParseDate("2026年10月11日").toLocalDate());
        assertNotNull(GeneralRequestService.tryParseDate("2026/10/11 12:30"));
        assertNull(GeneralRequestService.tryParseDate("2026/02/30"));
        assertNull(GeneralRequestService.tryParseDate("あした"));
        assertNull(GeneralRequestService.tryParseDate(null));
        assertEquals(0, new BigDecimal("1.5").compareTo(GeneralRequestService.tryParseDecimal(" 1.5 ")));
        assertNull(GeneralRequestService.tryParseDecimal("1.2.3"));
    }

    /*================================================================
     * テスト用 DB でのワークフロー
     *==============================================================*/

    @Test
    void 稟議を下書き保存すると種別の接頭辞で採番され入力値が保存される() {
        var id = newRingiDraft("G1a 稟議 下書き", 100_000);
        var r = general().get(id);
        assertEquals(Codes.ReqDraft, r.status);
        assertTrue(r.requestNo.startsWith("RNG-"), r.requestNo);
        assertEquals("稟議申請", r.typeName);
        assertEquals("業務効率化のため", r.values.get(1));
        assertEquals(2, r.values.size());
        assertNotNull(r.rowVer);
    }

    @Test
    void 稟議は部門長と役員の承認で承認済みになる() {
        var id = newRingiDraft("G1a 稟議 承認", 100_000);
        general().submit(user("yamada"), id, "ご承認ください");

        var r = general().get(id);
        assertEquals(Codes.ReqPending, r.status);
        assertEquals(List.of("部門長承認", "役員承認"), r.tasks.stream().map(t -> t.stepName).toList());

        var inbox = general().getApprovalInbox(user("suzuki"));
        var item = inbox.stream().filter(i -> i.requestId == id).findFirst().orElseThrow();
        assertEquals("稟議申請 : G1a 稟議 承認", item.title);
        assertEquals(0, new BigDecimal("100000").compareTo(item.totalAmount));

        general().approve(user("suzuki"), id, null);
        assertEquals(2, generalStep(id));
        assertTrue(general().getApprovalInbox(user("yakuin")).stream().anyMatch(i -> i.requestId == id));

        general().approve(user("yakuin"), id, "承認");
        var done = general().get(id);
        assertEquals(Codes.ReqApproved, done.status);
        assertNotNull(done.completedAt);
        assertEquals(List.of(Codes.ActSubmit, Codes.ActApprove, Codes.ActApprove),
                general().getHistory(id).stream().map(h -> h.actionCode).toList());
    }

    @Test
    void 高額の稟議は経理部長の承認を含む4段階になる() {
        var id = newRingiDraft("G1a 稟議 高額", 600_000);
        general().submit(user("yamada"), id);
        assertEquals(List.of("部門長承認", "経理確認", "経理部長承認", "役員承認"),
                general().get(id).tasks.stream().map(t -> t.stepName).toList());
        general().approve(user("suzuki"), id, null);
        general().approve(user("keiri"), id, null);
        general().approve(user("kbucho"), id, null);
        general().approve(user("yakuin"), id, null);
        assertEquals(Codes.ReqApproved, generalStatus(id));
    }

    @Test
    void 稟議の差戻しと再申請_却下_取下げ() {
        var id = newRingiDraft("G1a 稟議 差戻し", 50_000);
        general().submit(user("yamada"), id);
        general().returnRequest(user("suzuki"), id, "金額の根拠を添付してください");
        assertEquals(Codes.ReqReturned, generalStatus(id));

        var r = general().get(id);
        r.values.put(3, "株式会社テスト");
        general().save(user("yamada"), r);
        assertEquals("株式会社テスト", general().get(id).values.get(3));

        general().submit(user("yamada"), id);
        assertEquals(Codes.ReqPending, generalStatus(id));
        general().reject(user("suzuki"), id, "今期は見送り");
        assertEquals(Codes.ReqRejected, generalStatus(id));

        var id2 = newRingiDraft("G1a 稟議 取下げ", 50_000);
        general().submit(user("yamada"), id2);
        general().cancel(user("yamada"), id2, "不要になった");
        assertEquals(Codes.ReqCanceled, generalStatus(id2));
        assertTrue(general().get(id2).tasks.stream().allMatch(t -> Codes.TaskSkipped.equals(t.status)));
    }

    @Test
    void 稟議の権限と状態の確認() {
        var id = newRingiDraft("G1a 稟議 権限", 50_000);

        var ex = assertThrows(BusinessException.class, () -> general().delete(user("tanaka"), id));
        assertEquals("他の利用者の申請は削除できません。", ex.getMessage());

        general().submit(user("yamada"), id);
        var self = assertThrows(BusinessException.class, () -> general().approve(user("yamada"), id, null));
        assertEquals("自分自身の申請は承認できません。", self.getMessage());
        var none = assertThrows(BusinessException.class, () -> general().approve(user("keiri"), id, null));
        assertEquals("「部門長承認」を承認する権限がありません。", none.getMessage());

        var ex2 = assertThrows(BusinessException.class, () -> general().submit(user("yamada"), id));
        assertEquals("ステータスが「承認待ち」の申請は提出できません。", ex2.getMessage());

        var unknown = new GeneralRequest();
        unknown.requestTypeCode = "NO_SUCH";
        unknown.title = "x";
        var ex3 = assertThrows(BusinessException.class, () -> general().save(user("yamada"), unknown));
        assertEquals("申請種別 'NO_SUCH' が存在しません。", ex3.getMessage());
    }

    @Test
    void 下書きを削除できる() {
        var id = newRingiDraft("G1a 稟議 削除", 10_000);
        general().delete(user("yamada"), id);
        assertNull(general().get(id));
    }

    @Test
    void 検索条件で絞り込める() {
        var id = newRingiDraft("G1a 稟議 検索ABC", 10_000);
        var f = new GeneralRequestFilter();
        f.keyword = "検索ABC";
        f.requestTypeCode = "RINGI";
        f.deptCode = "D100";
        assertEquals(List.of(id), general().search(f).stream().map(r -> r.requestId).toList());
        f.requestTypeCode = "TRIP";
        assertEquals(List.of(), general().search(f));
    }

    @Test
    void 保存した画面のままもう一度保存できる() {
        var id = newRingiDraft("G1a 稟議 再保存", 10_000);
        var r = general().get(id);
        r.title = "1 回目";
        general().save(user("yamada"), r);
        r.title = "2 回目";
        general().save(user("yamada"), r);
        assertEquals("2 回目", general().get(id).title);
    }
}
