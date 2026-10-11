package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.controls.CodeItem;
import kikan.app.controls.CodePickerBox;
import kikan.core.data.Conv;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.TaxCodes;
import org.junit.jupiter.api.Test;

import javax.swing.KeyStroke;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static kikan.core.data.Database.p;
import static kikan.core.services.G1bTestData.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G1b (仕訳・振替伝票・支払) の画面を実際に開いて撮影し、主な操作の結果を DB で確かめる。
 */
class G1bUiTest {

    private static List<String> businessMessages() {
        return UiHarness.messages().stream().filter(m -> m.startsWith("BUSINESS|") || m.startsWith("WARN|")).toList();
    }

    private static List<String> infoMessages() {
        return UiHarness.messages().stream().filter(m -> m.startsWith("INFO|")).toList();
    }

    /** 支払データの一覧で「UI テスト支払」の行の支払 ID。 */
    private static int paymentIdOf(PayableView v) {
        for (var r : v.paymentsGrid().rows)
            if ("UI テスト支払".equals(r.cells("Remarks").getValue()) && "作成中".equals(r.cells("Status").getValue())) return (Integer) r.tag;
        return -1;
    }

    private static int rowOfTag(kikan.app.win.DataGridView grid, int tag) {
        for (var r : grid.rows) if (r.tag instanceof Integer i && i == tag) return r.index();
        return -1;
    }

    /*================================================================
     * 一覧画面
     *==============================================================*/

    @Test
    void 経費の仕訳起票_一覧と選択分の起票と同時転記() {
        var reqId = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");
        var s = UiHarness.session("keiri");
        var view = new AtomicReference<JournalizeView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new JournalizeView(s);
            view.set(v);
            return v;
        }, "G1b_経費の仕訳起票"));

        UiHarness.onEdt(() -> {
            var v = view.get();
            var i = rowOfTag(v.grid(), reqId);
            assertTrue(i >= 0, "承認済みの申請が一覧に出る");
            assertEquals("立替精算", v.grid().rows.get(i).cells("Method").getValue());
            v.grid().selectRow(i);
            v.journalDatePicker().setValue(LocalDate.of(2026, 9, 28));
            v.postImmediatelyBox().setSelected(true);
            Ui.testConfirmAnswer = true;
            v.journalize(true);
            assertTrue(rowOfTag(v.grid(), reqId) < 0, "起票した申請は一覧から消える");
        });

        assertEquals(Codes.ReqJournalized, requestStatus(reqId));
        var jid = Conv.toInt(db().scalar("SELECT JournalId FROM dbo.t_expense_request WHERE RequestId = @Id;", p("@Id", reqId)));
        var j = journal().get(jid);
        assertEquals(Codes.JnlPosted, j.status);
        assertEquals(LocalDate.of(2026, 9, 28), j.journalDate);
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("CONFIRM|仕訳起票の確認|1 件 (合計 84,700 円) の仕訳を起票します。")),
                UiHarness.messages().toString());
        assertTrue(infoMessages().stream().anyMatch(m -> m.endsWith("1 件の仕訳を起票しました。\nうち 1 件を転記しました。")), UiHarness.messages().toString());
    }

    @Test
    void 仕訳一覧_明細表示と一括転記() {
        var a = new Journal();
        a.journalDate = LocalDate.of(2026, 9, 11);
        a.description = "G1b UI 一覧の仕訳";
        a.lines.add(line(Codes.Debit, "6210", 5500));
        a.lines.add(line(Codes.Credit, "1110", 5500));
        var id = journal().create(keiri(), a);

        var s = UiHarness.session("keiri");
        var view = new AtomicReference<JournalListView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new JournalListView(s);
            v.fromPicker().setValue(LocalDate.of(2026, 9, 1));
            view.set(v);
            return v;
        }, "G1b_仕訳一覧"));

        UiHarness.onEdt(() -> {
            var v = view.get();
            var i = rowOfTag(v.grid(), id);
            assertTrue(i >= 0);
            assertEquals("未転記", v.grid().rows.get(i).cells("Status").getValue());
            assertEquals("2026/第6", v.grid().rows.get(i).cells("Period").getValue());
            v.grid().selectRow(i);
            assertEquals(2, v.detailGrid().rows.count());
            assertEquals("6210 旅費交通費", v.detailGrid().rows.get(0).cells("Account").getValue());
            Ui.testConfirmAnswer = true;
            v.postSelected();
        });
        assertEquals(Codes.JnlPosted, journal().get(id).status);
        assertTrue(infoMessages().stream().anyMatch(m -> m.endsWith("1 件を転記しました。")), UiHarness.messages().toString());

        // 撮影 (明細を表示した状態)
        UiHarness.onEdt(() -> {
            var frame = new javax.swing.JFrame();
            frame.setUndecorated(true);
            frame.getContentPane().add(view.get());
            frame.setSize(1440, 860);
            frame.setLocation(-3000, 0);
            frame.setVisible(true);
            view.get().reloadData();
            var i = rowOfTag(view.get().grid(), id);
            view.get().grid().selectRow(i);
            frame.validate();
            UiHarness.shoot(frame.getContentPane(), "G1b_仕訳一覧_明細");
            frame.dispose();
        });
    }

    @Test
    void 債務支払管理_支払データ作成と全銀出力と確定() throws Exception {
        var reqId = copyApprovedRequest(Codes.PayCard, BigDecimal.ZERO, null);
        expenseJournal().journalize(keiri(), reqId, LocalDate.of(2026, 9, 26));
        var payableId = requestPayableId(reqId);

        var s = UiHarness.session("keiri");
        var out = Path.of("target", "zengin-ui").toAbsolutePath();
        Files.createDirectories(out);
        s.settings.exportFolder = out.toString();
        var view = new AtomicReference<PayableView>();
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new PayableView(s);
            view.set(v);
            return v;
        }, "G1b_債務支払管理_未払一覧"));

        UiHarness.onEdt(() -> {
            var v = view.get();
            var i = rowOfTag(v.payablesGrid(), payableId);
            assertTrue(i >= 0, "未払一覧に出る");
            assertEquals("取引先", v.payablesGrid().rows.get(i).cells("PayeeType").getValue());
            assertEquals("0001-009 普通 5555555", v.payablesGrid().rows.get(i).cells("Bank").getValue());
            v.createPaymentWith(List.of(payableId), LocalDate.of(2026, 10, 30), "1120", "UI テスト支払");
            assertEquals(1, v.tabs().getSelectedIndex());
            assertEquals(1, v.paymentDetailGrid().rows.count());
            assertEquals("0001-009 5555555 ｶ)ｶｰﾄﾞｻｰﾋﾞｽ", v.paymentDetailGrid().rows.get(0).cells("Bank").getValue());
            v.exportZengin();
            // 出力後に一覧を読み直しても、先頭行 (作ったばかりの支払データ) が選ばれている
            assertEquals(paymentIdOf(v), v.paymentsGrid().currentTag());
            Ui.testConfirmAnswer = true;
            v.confirmPayment();
        });

        assertEquals(Codes.PayablePaid, payment().getPayable(payableId).status, UiHarness.messages().toString());
        assertEquals(Codes.ReqPaid, requestStatus(reqId));
        assertTrue(infoMessages().stream().anyMatch(m -> m.contains("全銀フォーマット (総合振込) を出力しました。") && m.contains("件数 1 件   合計 84,700 円")),
                UiHarness.messages().toString());
        try (var files = Files.list(out)) {
            assertTrue(files.anyMatch(f -> f.getFileName().toString().startsWith("FB_PMT-")));
        }

        // 支払データのタブを撮影
        UiHarness.onEdt(() -> {
            var frame = new javax.swing.JFrame();
            frame.setUndecorated(true);
            frame.getContentPane().add(view.get());
            frame.setSize(1440, 860);
            frame.setLocation(-3000, 0);
            frame.setVisible(true);
            view.get().tabs().setSelectedIndex(1);
            frame.validate();
            UiHarness.shoot(frame.getContentPane(), "G1b_債務支払管理_支払データ");
            frame.dispose();
        });
    }

    /*================================================================
     * ダイアログ
     *==============================================================*/

    @Test
    void 仕訳プレビュー() {
        var reqId = copyApprovedRequest(Codes.PayAdvance, BigDecimal.valueOf(50000), "yamada");
        var s = UiHarness.session("keiri");
        var form = new AtomicReference<JournalPreviewForm>();
        assertEquals(List.of(), UiHarness.openDialog(() -> {
            var f = new JournalPreviewForm(s, reqId);
            form.set(f);
            return f;
        }, "G1b_仕訳プレビュー"));
        UiHarness.onEdt(() -> assertEquals(LocalDate.of(2026, 9, 15), form.get().journalDate()));
    }

    @Test
    void 仕訳の入力_新規保存と既存の参照() {
        var s = UiHarness.session("keiri");
        var j = new Journal();
        j.journalDate = LocalDate.of(2026, 9, 12);
        var saved = new AtomicReference<Journal>(j);
        assertEquals(List.of(), UiHarness.openDialog(() -> new JournalEditForm(s, j, false), f -> {
            var form = (JournalEditForm) f;
            var g = form.grid();
            enter(g, "借方", "6210 旅費交通費", "* 全社共通", "", new BigDecimal("3300"), "T10 課税仕入 10%", new BigDecimal("300"), "UI 入力");
            enter(g, "貸方", "1110 現金", null, "", "3,300", "", null, null);
            form.descriptionBox().setText("G1b UI 仕訳の入力");
            assertTrue(form.totalsText().endsWith("差額 0 円"), form.totalsText());
            form.save(false);
        }, "G1b_仕訳の入力_新規"));
        assertTrue(j.journalId > 0, UiHarness.messages().toString());
        var got = journal().get(j.journalId);
        assertEquals("G1b UI 仕訳の入力", got.description);
        assertEquals(2, got.lines.size());
        assertEquals("1110", got.lines.get(1).accountCode);
        assertEquals(0, new BigDecimal("3300").compareTo(got.lines.get(1).amount));
        assertEquals(Codes.DeptCommon, got.lines.get(1).deptCode);
        assertTrue(infoMessages().stream().anyMatch(m -> m.endsWith("仕訳を保存しました。(未転記)")));

        // 既存 (転記済み) は参照のみ
        journal().post(keiri(), got.journalId);
        var posted = journal().get(got.journalId);
        assertEquals(List.of(), UiHarness.openDialog(() -> new JournalEditForm(s, posted, true), f -> {
            var form = (JournalEditForm) f;
            assertEquals(2, form.grid().rows.count());
            assertEquals("6210 旅費交通費", form.grid().rows.get(0).cells("Account").getValue());
            assertTrue(form.grid().isReadOnly());
        }, "G1b_仕訳の参照_既存"));
        saved.set(posted);
    }

    @Test
    void 仕訳の入力_貸借不一致は保存できない() {
        var s = UiHarness.session("keiri");
        var j = new Journal();
        j.journalDate = LocalDate.of(2026, 9, 12);
        assertEquals(List.of(), UiHarness.openDialog(() -> new JournalEditForm(s, j, false), f -> {
            var form = (JournalEditForm) f;
            enter(form.grid(), "借方", "6210 旅費交通費", null, "", "1000", "", null, null);
            enter(form.grid(), "貸方", "1110 現金", null, "", "900", "", null, null);
            form.descriptionBox().setText("不一致");
            assertTrue(form.totalsText().endsWith("差額 100 円"), form.totalsText());
            form.save(false);
        }, "G1b_仕訳の入力_貸借不一致"));
        assertEquals(0, j.journalId);
        assertTrue(businessMessages().stream().anyMatch(m -> m.contains("借方合計 1,000 円と貸方合計 900 円が一致していません。(差額 100 円)")),
                UiHarness.messages().toString());
    }

    @Test
    void 振替伝票_複合仕訳を入力して差額を入れて保存する() {
        var s = UiHarness.session("keiri");
        var j = new Journal();
        j.journalDate = LocalDate.of(2026, 9, 13);
        assertEquals(List.of(), UiHarness.openDialog(() -> new VoucherEntryForm(s, j, false), f -> {
            var form = (VoucherEntryForm) f;
            assertEquals(6, form.rowCount());   // 初期 6 行

            // コードの入力 : 完全一致で確定し、費用科目なら税区分 T10 を補完する
            var r0 = form.row(0);
            r0.debitAccount().input().setText("6210");
            assertEquals("6210", r0.debitAccount().selectedCode());
            assertEquals("T10", r0.debitTax().selectedCode());
            r0.debitAmount().setText("11000");
            r0.description().setText("出張");
            r0.creditAccount().selectByCode("1110");
            r0.creditAmount().setText("3000");

            var r1 = form.row(1);
            r1.debitAccount().input().setText("6220");
            r1.debitAmount().setText("4000");
            r1.creditAccount().selectByCode("1120");

            // 貸借の差額 (15,000 - 3,000) を、金額の空いた貸方の行へ
            assertEquals("差額 12,000", form.totalsText()[2]);
            form.fillDifference();
            assertEquals("12,000", r1.creditAmount().getText());
            assertEquals("貸借一致", form.totalsText()[2]);
            assertEquals("15,000", form.totalsText()[0]);

            form.descriptionBox().setText("G1b 振替伝票");
            form.save(false);
        }, "G1b_振替伝票_新規"));

        assertTrue(j.journalId > 0, UiHarness.messages().toString());
        var got = journal().get(j.journalId);
        assertEquals(Codes.JnlDraft, got.status);
        assertEquals(List.of("D:6210:11000:T10", "C:1110:3000:null", "D:6220:4000:T10", "C:1120:12000:null"),
                got.lines.stream().map(l -> l.drCr + ":" + l.accountCode + ":" + l.amount.stripTrailingZeros().toPlainString() + ":" + l.taxCode).toList());
        assertEquals("出張", got.lines.get(1).description);   // 行の摘要は貸方にも付く
        // 明細の消費税額 (金額 × 税率 の切り捨て) も保存する (C# 版は 0 で保存していた)
        assertEquals(List.of("1100", "0", "400", "0"),
                got.lines.stream().map(l -> l.taxAmount.stripTrailingZeros().toPlainString()).toList());
        assertEquals(TaxCodes.CalcLine, got.taxCalcMode);
        assertTrue(infoMessages().stream().anyMatch(m -> m.endsWith("伝票 " + got.journalNo + " を保存しました。(未転記)")));
    }

    @Test
    void 振替伝票_貸借不一致や科目なしは保存できない() {
        var s = UiHarness.session("keiri");
        var j = new Journal();
        j.journalDate = LocalDate.of(2026, 9, 13);
        assertEquals(List.of(), UiHarness.openDialog(() -> new VoucherEntryForm(s, j, false), f -> {
            var form = (VoucherEntryForm) f;
            var r0 = form.row(0);
            r0.debitAccount().selectByCode("6210");
            r0.debitAmount().setText("1000");
            r0.creditAccount().selectByCode("1110");
            r0.creditAmount().setText("900");
            form.descriptionBox().setText("不一致");
            assertEquals("差額 100", form.totalsText()[2]);
            form.save(false);

            // 金額だけで科目が無い行
            form.row(2).creditAmount().setText("100");
            form.save(false);
        }, "G1b_振替伝票_貸借不一致"));
        assertEquals(0, j.journalId);
        var msgs = UiHarness.messages();
        assertTrue(msgs.stream().anyMatch(m -> m.contains("借方合計 1,000 円と貸方合計 900 円が一致していません。(差額 100 円)")), msgs.toString());
        assertTrue(msgs.stream().anyMatch(m -> m.contains("3 行目 : 貸方金額が入力されていますが、貸方科目が未選択です。")), msgs.toString());
    }

    @Test
    void 振替伝票_既存の読込とF2の行追加と保存して転記と伝票単位の消費税() {
        // 借方 3 行 / 貸方 1 行の仕訳を伝票形式で開く
        var src = new Journal();
        src.journalDate = LocalDate.of(2026, 9, 14);
        src.description = "G1b 伝票形式で開く";
        for (var amt : new long[] {1005, 1005, 990}) {
            var l = line(Codes.Debit, "6210", amt);
            l.taxCode = "T10";
            l.taxAmount = BigDecimal.valueOf(amt / 10);
            l.description = "明細" + amt;
            src.lines.add(l);
        }
        src.lines.add(line(Codes.Credit, "1110", 3000));
        var id = journal().create(keiri(), src);
        var full = journal().get(id);

        var s = UiHarness.session("keiri");
        assertEquals(List.of(), UiHarness.openDialog(() -> new VoucherEntryForm(s, full, false), f -> {
            var form = (VoucherEntryForm) f;
            assertEquals(6, form.rowCount());
            assertEquals("6210", form.row(2).debitAccount().selectedCode());
            assertEquals("1,005", form.row(0).debitAmount().getText());
            assertEquals("3,000", form.row(0).creditAmount().getText());
            assertEquals("貸借一致", form.totalsText()[2]);

            // F2 で行が増える / Ctrl+Enter が登録されている
            var f2 = form.getRootPane().getActionForKeyStroke(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0));
            assertNotNull(f2);
            f2.actionPerformed(new ActionEvent(form, ActionEvent.ACTION_PERFORMED, "F2"));
            assertEquals(7, form.rowCount());
            assertNotNull(form.getRootPane().getActionForKeyStroke(KeyStroke.getKeyStroke(KeyEvent.VK_ENTER, InputEvent.CTRL_DOWN_MASK)));

            // 伝票単位の消費税 : 1,005 + 1,005 + 990 = 3,000 → 300 (明細単位 100 + 100 + 99 = 299)
            Ui.testConfirmAnswer = true;
            form.toggleVoucherTax();
            assertEquals(TaxCodes.CalcVoucher, form.journal().taxCalcMode);
            assertEquals("消費税 : 伝票単位で計算 (調整額 1 円)", form.taxInfoText());

            form.save(true);
        }, "G1b_振替伝票_既存"));

        var got = journal().get(id);
        assertEquals(Codes.JnlPosted, got.status, UiHarness.messages().toString());
        assertEquals(TaxCodes.CalcVoucher, got.taxCalcMode);
        assertEquals(0, BigDecimal.valueOf(300).compareTo(got.totalTax()));
        // 明細単位 100 + 100 + 99 = 299 との差 1 円だけが調整額 (C# 版は明細の税額を 0 で保存し、300 円全体が調整額になっていた)
        assertEquals(0, BigDecimal.ONE.compareTo(got.taxAdjustment));
        assertEquals(List.of("101", "0", "100", "99"),   // 保存は行の順 (借方1・貸方1・借方2・借方3)
                got.lines.stream().map(l -> l.taxAmount.stripTrailingZeros().toPlainString()).toList());
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.contains("消費税を伝票単位で計算し直します。")));

        // 転記済みは参照のみ
        var posted = journal().get(id);
        assertEquals(List.of(), UiHarness.openDialog(() -> new VoucherEntryForm(s, posted, true), f -> {
            var form = (VoucherEntryForm) f;
            assertFalse(form.row(0).debitAccount().isEnabled());
            var f2 = form.getRootPane().getActionForKeyStroke(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0));
            f2.actionPerformed(new ActionEvent(form, ActionEvent.ACTION_PERFORMED, "F2"));
            assertEquals(6, form.rowCount());   // 参照のみでは行を足さない
        }, "G1b_振替伝票_参照"));
    }

    @Test
    void 振替伝票は40行まで() {
        var s = UiHarness.session("keiri");
        var j = new Journal();
        assertEquals(List.of(), UiHarness.openDialog(() -> new VoucherEntryForm(s, j, false), f -> {
            var form = (VoucherEntryForm) f;
            for (var i = 0; i < 40; i++) form.addRow();
            assertEquals(40, form.rowCount());
        }, "G1b_振替伝票_40行"));
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.endsWith("1伝票あたりの行数は 40 行までです。")));
    }

    @Test
    void 支払データの作成ダイアログ() {
        var reqId = copyApprovedRequest(Codes.PayReimburse, BigDecimal.ZERO, "yamada");
        expenseJournal().journalize(keiri(), reqId);
        var p = payment().getPayable(requestPayableId(reqId));
        var s = UiHarness.session("keiri");
        assertEquals(List.of(), UiHarness.openDialog(() -> new PaymentCreateForm(s, new java.util.ArrayList<>(List.of(p))), f -> {
            var form = (PaymentCreateForm) f;
            assertEquals("1120", form.payFromAccount());
            assertEquals(LocalDate.now(), form.paymentDate());
            assertTrue(form.remarks().endsWith(" 支払分"));
        }, "G1b_支払データの作成"));
    }

    /*================================================================
     * 最小の大きさ (メイン画面 1180×720 のときの中の画面) で重ならないか
     *==============================================================*/

    @Test
    void 最小幅で各画面を開く() {
        var s = UiHarness.session("keiri");
        var w = UiHarness.MIN_VIEW_WIDTH;
        var h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new JournalizeView(s), "G1b_最小_経費の仕訳起票", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new JournalListView(s), "G1b_最小_仕訳一覧", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new PayableView(s), "G1b_最小_債務支払管理", w, h));

        // ダイアログも最小の大きさ (MinimumSize) にして撮る
        var j = new Journal();
        j.journalDate = LocalDate.of(2026, 9, 13);
        assertEquals(List.of(), UiHarness.openDialog(() -> new VoucherEntryForm(s, j, false), f -> {
            f.setSize(f.getMinimumSize());
            f.validate();
        }, "G1b_最小_振替伝票"));
        var j2 = new Journal();
        j2.journalDate = LocalDate.of(2026, 9, 13);
        assertEquals(List.of(), UiHarness.openDialog(() -> new JournalEditForm(s, j2, false), f -> {
            f.setSize(f.getMinimumSize());
            f.validate();
        }, "G1b_最小_仕訳の入力"));
    }

    /*================================================================
     * CodePickerBox
     *==============================================================*/

    @Test
    void コード入力欄_前方一致と名称カナの部分一致と取消() {
        UiHarness.onEdt(() -> {
            var box = new CodePickerBox();
            var changed = new AtomicInteger();
            box.onSelectionChanged(changed::incrementAndGet);
            box.setSource(List.of(
                    new CodeItem("6210", "旅費交通費", "リョヒコウツウヒ"),
                    new CodeItem("6220", "通信費", "ツウシンヒ"),
                    new CodeItem("1110", "現金", "ゲンキン"),
                    new CodeItem("A62", "別のコード")));

            // 数字だけ : コードの前方一致
            assertEquals(List.of("6210", "6220"), box.filter("62").stream().map(CodeItem::code).toList());
            // 名称の部分一致 / カナの部分一致
            assertEquals(List.of("6210"), box.filter("交通").stream().map(CodeItem::code).toList());
            assertEquals(List.of("6210", "6220"), box.filter("ツウ").stream().map(CodeItem::code).toList());
            assertEquals(List.of("A62"), box.filter("a6").stream().map(CodeItem::code).toList());   // 大文字小文字を区別しない

            // 入力 : 候補が複数なら件数、完全一致で確定
            box.input().setText("62");
            assertEquals("候補 2 件", box.nameText());
            assertNull(box.selectedCode());
            box.input().setText("6220");
            assertEquals("6220", box.selectedCode());
            assertEquals("通信費", box.nameText());
            assertEquals(1, changed.get());

            box.input().setText("該当しない");
            assertEquals("該当なし", box.nameText());
            box.commitInput();   // 解決できないので直前の選択へ戻す
            assertEquals("6220", box.selectedCode());
            assertEquals("6220", box.input().getText());

            box.input().setText("現");
            box.commitInput();   // 候補が 1 件なら確定
            assertEquals("1110", box.selectedCode());
            assertEquals(2, changed.get());

            // Ctrl+Delete で取消
            var del = new KeyEvent(box.input(), KeyEvent.KEY_PRESSED, System.currentTimeMillis(), InputEvent.CTRL_DOWN_MASK, KeyEvent.VK_DELETE, KeyEvent.CHAR_UNDEFINED);
            for (var l : box.input().getKeyListeners()) l.keyPressed(del);
            assertNull(box.selectedCode());
            assertEquals("", box.input().getText());
            assertEquals(3, changed.get());

            // 空欄を許さないときは元の値へ戻す
            box.allowEmpty = false;
            box.selectByCode("6210");
            box.input().setText("");
            box.commitInput();
            assertEquals("6210", box.selectedCode());

            // 候補に無いコードを選ぼうとすると未選択
            box.selectByCode("9999");
            assertNull(box.getSelected());
        });
    }

    /** 表に 1 行入力する (セルごとに値を入れる。C# で利用者が入力したときと同じく CellValueChanged が起きる)。 */
    private static void enter(kikan.app.win.DataGridView g, Object... values) {
        var row = g.rows.get(g.rows.add());
        for (var i = 0; i < values.length; i++) row.cells(i).setValue(values[i]);
    }

    private static JournalLine line(char drCr, String account, long amount) {
        var l = new JournalLine();
        l.drCr = drCr;
        l.accountCode = account;
        l.amount = BigDecimal.valueOf(amount);
        return l;
    }
}
