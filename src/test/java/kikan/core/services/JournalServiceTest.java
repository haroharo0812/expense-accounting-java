package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.TaxCodes;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static kikan.core.data.Database.p;
import static kikan.core.services.G1bTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/** 仕訳の登録・検証・転記・取消 (JournalService) をテスト用 DB で確かめる。 */
class JournalServiceTest {

    private static final LocalDate Day = LocalDate.of(2026, 9, 10);

    private static JournalLine line(char drCr, String account, long amount) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = account;
        l.amount = BigDecimal.valueOf(amount);
        return l;
    }

    /** 複合仕訳 (借方 2 行 : 貸方 2 行)。 */
    private static Journal compound(String desc) {
        var j = new Journal();
        j.journalDate = Day;
        j.journalType = Codes.JnlNormal;
        j.description = desc;
        var a = line(Codes.Debit, "6210", 11000);
        a.taxCode = "T10";
        a.taxAmount = BigDecimal.valueOf(1000);
        a.description = "出張旅費";
        j.lines.add(a);
        j.lines.add(line(Codes.Debit, "6220", 4000));
        j.lines.add(line(Codes.Credit, "1110", 3000));
        j.lines.add(line(Codes.Credit, "1120", 12000));
        return j;
    }

    private static List<String> keys(Journal j) {
        return j.lines.stream().map(l -> l.lineNo + ":" + l.drCr + ":" + l.accountCode + ":" + l.amount.stripTrailingZeros().toPlainString()).toList();
    }

    @Test
    void 複合仕訳を登録して読み戻せる() {
        var j = compound("G1b 複合仕訳");
        var id = journal().create(keiri(), j);

        var got = journal().get(id);
        assertTrue(got.journalNo.startsWith("JNL-202609-"), got.journalNo);
        assertEquals(2026, got.fiscalYear);
        assertEquals(6, got.periodNo);
        assertEquals(Codes.JnlDraft, got.status);
        assertEquals(TaxCodes.CalcLine, got.taxCalcMode);
        assertEquals(List.of("1:D:6210:11000", "2:D:6220:4000", "3:C:1110:3000", "4:C:1120:12000"), keys(got));
        assertEquals(0, BigDecimal.valueOf(15000).compareTo(got.totalDebit));
        assertEquals(0, BigDecimal.valueOf(15000).compareTo(got.totalCredit));
        assertEquals(Codes.DeptCommon, got.lines.get(2).deptCode);
        assertEquals("旅費交通費", got.lines.get(0).accountName);
        assertEquals("T10", got.lines.get(0).taxCode);
        assertEquals("出張旅費", got.lines.get(0).description);
        assertNotNull(got.rowVer);
        assertEquals(keiri().userName, got.createdByName);

        // 検索で見つかる
        var found = journal().search(Day, Day, Codes.JnlDraft, Codes.JnlNormal, "G1b 複合");
        assertTrue(found.stream().anyMatch(x -> x.journalId == id));
    }

    @Test
    void 貸借が一致しない仕訳は差額を示して登録できない() {
        var j = compound("G1b 不一致");
        j.lines.get(3).amount = BigDecimal.valueOf(11000);
        var ex = assertThrows(BusinessException.class, () -> journal().create(keiri(), j));
        assertEquals("借方合計 15,000 円と貸方合計 14,000 円が一致していません。(差額 1,000 円)", ex.getMessage());
    }

    @Test
    void 入力の検証メッセージ() {
        var noDesc = compound("");
        assertEquals("摘要を入力してください。",
                assertThrows(BusinessException.class, () -> journal().create(keiri(), noDesc)).getMessage());

        var one = new Journal();
        one.journalDate = Day;
        one.description = "1行だけ";
        one.lines.add(line(Codes.Debit, "6210", 100));
        one.lines.add(line(Codes.Credit, "1110", 0));   // 金額 0 の行は数えない
        assertEquals("仕訳明細は借方・貸方あわせて2行以上必要です。",
                assertThrows(BusinessException.class, () -> journal().create(keiri(), one)).getMessage());

        var minus = new Journal();
        minus.journalDate = Day;
        minus.description = "マイナス";
        minus.lines.add(line(Codes.Debit, "6210", -100));
        minus.lines.add(line(Codes.Credit, "1110", -100));
        assertEquals("金額にマイナスは入力できません。貸借を入れ替えて入力してください。",
                assertThrows(BusinessException.class, () -> journal().create(keiri(), minus)).getMessage());

        var oneSide = new Journal();
        oneSide.journalDate = Day;
        oneSide.description = "借方だけ";
        oneSide.lines.add(line(Codes.Debit, "6210", 100));
        oneSide.lines.add(line(Codes.Debit, "6220", 100));
        assertEquals("借方・貸方の両方に明細が必要です。",
                assertThrows(BusinessException.class, () -> journal().create(keiri(), oneSide)).getMessage());

        var partner = new Journal();
        partner.journalDate = Day;
        partner.description = "取引先なし";
        partner.lines.add(line(Codes.Debit, "6210", 100));
        partner.lines.add(line(Codes.Credit, "2110", 100));
        assertEquals("勘定科目 '2110 買掛金' は取引先の指定が必要です。",
                assertThrows(BusinessException.class, () -> journal().create(keiri(), partner)).getMessage());

        var unknown = new Journal();
        unknown.journalDate = Day;
        unknown.description = "科目なし";
        unknown.lines.add(line(Codes.Debit, "ZZZZ", 100));
        unknown.lines.add(line(Codes.Credit, "1110", 100));
        assertEquals("勘定科目 'ZZZZ' が存在しません。",
                assertThrows(BusinessException.class, () -> journal().create(keiri(), unknown)).getMessage());

        var closedYear = compound("締め済み年度");
        closedYear.journalDate = LocalDate.of(2025, 9, 10);
        var ex = assertThrows(BusinessException.class, () -> journal().create(keiri(), closedYear));
        assertTrue(ex.getMessage().contains("決算が確定しているため") || ex.getMessage().contains("会計期間が登録されていません"), ex.getMessage());

        var noRight = compound("権限なし");
        assertEquals("仕訳を操作する権限がありません。経理担当者に依頼してください。",
                assertThrows(BusinessException.class, () -> journal().create(user("yamada"), noRight)).getMessage());
    }

    @Test
    void 未転記の仕訳は更新でき_他の人の更新と競合すると止まる() {
        var id = journal().create(keiri(), compound("G1b 更新前"));
        var j = journal().get(id);
        j.description = "G1b 更新後";
        j.lines.remove(1);
        j.lines.get(2).amount = BigDecimal.valueOf(8000);   // 11000 = 3000 + 8000
        journal().update(keiri(), j);

        var got = journal().get(id);
        assertEquals("G1b 更新後", got.description);
        assertEquals(List.of("1:D:6210:11000", "2:C:1110:3000", "3:C:1120:8000"), keys(got));

        // 古い RowVer のまま更新すると競合
        j.description = "古い版";
        var ex = assertThrows(BusinessException.class, () -> journal().update(keiri(), j));
        assertEquals("他の利用者がこの仕訳を更新しました。画面を再表示してからやり直してください。", ex.getMessage());
    }

    @Test
    void 転記と取消_赤伝() {
        var id = journal().create(keiri(), compound("G1b 転記と取消"));
        journal().post(keiri(), id);

        var posted = journal().get(id);
        assertEquals(Codes.JnlPosted, posted.status);
        assertNotNull(posted.postedAt);
        assertEquals(keiri().userId, posted.postedByUserId);
        assertFalse(posted.isEditable());

        assertEquals("仕訳 " + posted.journalNo + " は既に転記済みです。",
                assertThrows(BusinessException.class, () -> journal().post(keiri(), id)).getMessage());

        posted.description = "変更";
        assertEquals("転記済み、または取消済みの仕訳は変更できません。取消 (赤伝) を作成してください。",
                assertThrows(BusinessException.class, () -> journal().update(keiri(), posted)).getMessage());
        assertEquals("未転記の仕訳のみ削除できます。",
                assertThrows(BusinessException.class, () -> journal().delete(keiri(), id)).getMessage());

        assertEquals("取消理由を入力してください。",
                assertThrows(BusinessException.class, () -> journal().reverse(keiri(), id, Day, " ")).getMessage());

        var revId = journal().reverse(keiri(), id, LocalDate.of(2026, 9, 12), "計上誤り");
        var rev = journal().get(revId);
        assertEquals(Codes.JnlPosted, rev.status);
        assertEquals(id, rev.reversalOfId);
        assertEquals("【取消】" + posted.journalNo + " G1b 転記と取消 / 理由: 計上誤り", rev.description);
        assertEquals(List.of("1:C:6210:11000", "2:C:6220:4000", "3:D:1110:3000", "4:D:1120:12000"), keys(rev));
        assertEquals(0, BigDecimal.valueOf(-1000).compareTo(rev.lines.get(0).taxAmount));
        assertEquals(Codes.JnlReversed, journal().get(id).status);

        assertEquals("仕訳 " + posted.journalNo + " は取消済みです。",
                assertThrows(BusinessException.class, () -> journal().post(keiri(), id)).getMessage());
        assertEquals("転記済みの仕訳のみ取消できます。未転記の仕訳は修正または削除してください。",
                assertThrows(BusinessException.class, () -> journal().reverse(keiri(), id, Day, "再取消")).getMessage());
    }

    @Test
    void 一括転記は失敗分の理由を返す() {
        var a = journal().create(keiri(), compound("G1b 一括1"));
        var b = journal().create(keiri(), compound("G1b 一括2"));
        journal().post(keiri(), b);

        var r = journal().postMany(keiri(), List.of(a, b));
        assertEquals(List.of(a), r.posted());
        assertEquals(1, r.errors().size());
        assertTrue(r.errors().get(0).startsWith("仕訳ID " + b + ": 仕訳 "), r.errors().get(0));
    }

    @Test
    void 未転記の仕訳を削除できる_経費精算に紐づく仕訳は削除できない() {
        var id = journal().create(keiri(), compound("G1b 削除"));
        journal().delete(keiri(), id);
        assertNull(journal().get(id));

        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        var jid = expenseJournal().journalize(keiri(), reqId);
        assertEquals("経費精算に紐づく仕訳です。経費精算側で仕訳の取消を行ってください。",
                assertThrows(BusinessException.class, () -> journal().delete(keiri(), jid)).getMessage());
    }

    @Test
    void 決算整理仕訳は第13期間に入る() {
        var j = compound("G1b 決算整理");
        j.journalType = Codes.JnlAdjust;
        var id = journal().create(keiri(), j);
        assertEquals(13, journal().get(id).periodNo);
    }

    @Test
    void 消費税を伝票単位で計算し直せる() {
        // 1,005 円 × 2 行 (10%) : 明細単位 100 + 100 = 200、伝票単位 floor(2,010 × 10%) = 201
        var j = new Journal();
        j.journalDate = Day;
        j.description = "伝票単位";
        for (var i = 0; i < 2; i++) {
            var l = line(Codes.Debit, "6210", 1005);
            l.lineNo = i + 1;
            l.taxCode = "T10";
            l.taxAmount = BigDecimal.valueOf(100);
            j.lines.add(l);
        }
        j.lines.add(line(Codes.Credit, "1110", 2010));

        var preview = journal().previewVoucherTax(j);
        assertEquals(1, preview.groups().size());
        assertEquals(0, BigDecimal.ONE.compareTo(preview.adjustment()));
        assertEquals(0, BigDecimal.valueOf(100).compareTo(j.lines.get(0).taxAmount));   // プレビューは書き換えない

        journal().applyVoucherTax(j);
        assertEquals(TaxCodes.CalcVoucher, j.taxCalcMode);
        assertEquals(0, BigDecimal.ONE.compareTo(j.taxAdjustment));
        assertEquals(0, BigDecimal.valueOf(201).compareTo(j.totalTax()));

        var id = journal().create(keiri(), j);
        var got = journal().get(id);
        assertEquals(TaxCodes.CalcVoucher, got.taxCalcMode);
        assertEquals(0, BigDecimal.ONE.compareTo(got.taxAdjustment));

        journal().resetLineTax(got);
        assertEquals(TaxCodes.CalcLine, got.taxCalcMode);
        assertEquals(0, BigDecimal.valueOf(200).compareTo(got.totalTax()));
    }

    @Test
    void 監査ログに仕訳の登録が残る() {
        var id = journal().create(keiri(), compound("G1b 監査"));
        var detail = Conv.asString(db().scalar(
                "SELECT TOP 1 Detail FROM dbo.t_audit_log WHERE EventType = N'JOURNAL_CREATED' AND TargetId = @Id ORDER BY 1 DESC;",
                p("@Id", Integer.toString(id))));
        assertNotNull(detail);
        assertTrue(detail.endsWith(" G1b 監査 15,000円"), detail);
    }
}
