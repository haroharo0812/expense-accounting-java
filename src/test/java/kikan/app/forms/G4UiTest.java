package kikan.app.forms;

import kikan.TestDb;
import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.win.DialogResult;
import kikan.core.data.Conv;
import kikan.core.models.EbCodes;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiInterface;
import kikan.core.models.PartnerAccount;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;

import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G4 (EDI 連携・EB データ取込) の画面を、テスト用 DB で実際に開いて撮影し、主な操作を確かめる。
 * 撮影は target/ui-shots/G4_*.png。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class G4UiTest {

    private static Session s;
    private static Path inbox;
    private static int jobLogId;
    private static final Charset Sjis = Charset.forName("windows-31j");

    @BeforeAll
    static void setUp() throws IOException {
        kikan.TestDb.fresh();   // 他のテストの書き込みに左右されないよう、作り直して始める
        s = UiHarness.session("admin");
        var root = Files.createTempDirectory("g4-ui-");
        inbox = Files.createDirectories(root.resolve("inbox"));
        var archive = root.resolve("archive");
        TestDb.database().execute("UPDATE dbo.m_edi_interface SET SourcePath = @P, ArchivePath = @A;",
                p("@P", inbox.toString()), p("@A", archive.toString()));
    }

    /*================================================================
     * EDI 連携
     *==============================================================*/

    @Test
    @Order(1)
    void EDI連携_一覧を開く() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new EdiView(s), "G4_EDI連携"));
    }

    @Test
    @Order(2)
    void EDI連携_今すぐ実行して実行ログと詳細を見る() throws IOException {
        var header = "伝票番号,取引先コード,発注日,納期,件名,部門コード,品名,仕様,数量,単位,単価,計上科目,税区分\r\n";
        Files.writeString(inbox.resolve("PO_ui.csv"), header
                + "UI-001,P0020,20261001,20261020,画面からの実行,D100,温度センサー,TS-100,2,個,12000,,T10\r\n"
                + "UI-002,ZZZZ,20261001,,,D100,品名,,1,個,100,,\r\n", StandardCharsets.UTF_8);

        var view = new AtomicReference<EdiView>();
        var errors = UiHarness.openView(s, () -> {
            var v = new EdiView(s);
            view.set(v);
            return v;
        }, "G4_EDI連携_実行前");
        assertEquals(List.of(), errors);

        Ui.testMessages.clear();
        UiHarness.onEdt(() -> {
            var v = new EdiView(s);
            v.reloadData();
            v.selectInterfaceRow("EDI-PO-01");
            v.clickRunNow();
            assertEquals(1, v.tabs().getSelectedIndex(), "一部エラーなので実行ログのタブへ切り替わる");
        });
        var messages = UiHarness.messages();
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("CONFIRM|確認|EDI-PO-01 購買システムからの発注データ")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("WARN|実行結果|購買システムからの発注データ : 一部エラー / 1 ファイル / 2 行 : 取込 1 件, エラー 1 件")),
                messages.toString());

        jobLogId = Conv.toInt(TestDb.database().scalar(
                "SELECT TOP 1 JobLogId FROM dbo.t_edi_job_log WHERE InterfaceCode = N'EDI-PO-01' ORDER BY JobLogId DESC;"));
        assertEquals(EdiCodes.NotifySkipped, TestDb.database().scalar(
                "SELECT Status FROM dbo.t_edi_notification WHERE JobLogId = @J;", p("@J", jobLogId)));

        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EdiView(s);
            v.showLogTab();
            return v;
        }, "G4_EDI実行ログ"));

        assertEquals(List.of(), UiHarness.openDialog(() -> new EdiJobDetailForm(s, jobLogId), f -> {
            var d = (EdiJobDetailForm) f;
            assertEquals(1, d.files.rows.count());
            assertEquals(1, d.errors.rows.count());
            assertEquals(1, d.notifications.rows.count());
            assertEquals("未送信", d.notifications.rows.get(0).cells("Status").getValue());
            // SMTP が無効なので、再送は設定を促すだけ
            d.notifications.selectRow(0);
            Ui.testMessages.clear();
            d.resend();
            assertTrue(UiHarness.messages().get(0).startsWith("WARN|確認|メール送信が設定されていません。"));
        }, "G4_EDI実行ログの詳細"));
    }

    @Test
    @Order(3)
    void EDI連携_設定画面_新規() {
        var def = new EdiInterface();
        def.direction = EdiCodes.Inbound;
        def.dataType = EdiCodes.DataPurchaseOrder;
        def.runAsUserId = s.currentUser().userId;
        def.displayOrder = 30;
        assertEquals(List.of(), UiHarness.openDialog(() -> new EdiInterfaceEditForm(s, def, true), f -> {
            var form = (EdiInterfaceEditForm) f;
            form.addRequiredPreset();
            assertEquals(6, form.fields.rows.count());
        }, "G4_EDI連携の登録"));
    }

    @Test
    @Order(4)
    void EDI連携_設定画面_既存を編集して保存() {
        var def = s.edi.getInterface("EDI-PO-01");
        assertEquals(List.of(), UiHarness.openDialog(() -> new EdiInterfaceEditForm(s, def, false), f -> {
            var form = (EdiInterfaceEditForm) f;
            assertEquals(13, form.fields.rows.count());
            var collected = form.collect();
            assertEquals(def.fields.size(), collected.fields.size());
            for (int i = 0; i < def.fields.size(); i++) {
                assertEquals(def.fields.get(i).targetField, collected.fields.get(i).targetField);
                assertEquals(def.fields.get(i).columnIndex, collected.fields.get(i).columnIndex);
                assertEquals(def.fields.get(i).dataType, collected.fields.get(i).dataType);
            }
            form.name.setText("購買システムからの発注データ (画面で変更)");
            form.save();
            assertEquals(DialogResult.OK, form.getDialogResult());
        }, "G4_EDI連携の編集"));
        assertEquals("購買システムからの発注データ (画面で変更)", s.edi.getInterface("EDI-PO-01").interfaceName);
    }

    @Test
    @Order(5)
    void EDI連携_設定画面_固定長() {
        var def = s.edi.getInterface("EDI-RC-01");
        assertEquals(List.of(), UiHarness.openDialog(() -> new EdiInterfaceEditForm(s, def, false), f -> {
            var form = (EdiInterfaceEditForm) f;
            assertFalse(form.fields.columns.get("Col").isVisible());
            assertTrue(form.fields.columns.get("Start").isVisible());
            var collected = form.collect();
            assertEquals(def.dailyTime, collected.dailyTime);
            assertEquals(20, collected.fields.get(0).fieldLength);
        }, "G4_EDI連携の編集_固定長"));
    }

    /*================================================================
     * EB データ形式
     *==============================================================*/

    @Test
    @Order(10)
    void EB形式_一覧と編集画面() {
        assertEquals(List.of(), UiHarness.openView(s, () -> new EbFormatView(s), "G4_EBデータ形式設定"));

        var zengin = s.ebImport.getFormat("ZENGIN200");
        assertEquals(List.of(), UiHarness.openDialog(() -> new EbFormatEditForm(s, zengin.clone(), false), f -> {
            var form = (EbFormatEditForm) f;
            assertEquals(zengin.fields.size(), form.fields.rows.count());
            var collected = form.collect();
            assertTrue(s.ebImport.validateFormat(collected).stream().noneMatch(i -> i.isError));
            for (var orig : zengin.fields) {
                var c = collected.fields.stream().filter(x -> x.targetField.equals(orig.targetField)
                        && x.recordType.equals(orig.recordType)).findFirst().orElseThrow();
                assertEquals(orig.startPos, c.startPos, orig.fieldName);
                assertEquals(orig.fieldLength, c.fieldLength, orig.fieldName);
                assertEquals(orig.dataType, c.dataType, orig.fieldName);
            }
        }, "G4_取込形式の編集_全銀"));

        var csv = s.ebImport.getFormat("CSV_STD");
        assertEquals(List.of(), UiHarness.openDialog(() -> new EbFormatEditForm(s, csv.clone(), false), f -> { },
                "G4_取込形式の編集_CSV"));

        // 複製して保存
        var copy = csv.clone();
        copy.formatCode = "";
        copy.formatName = csv.formatName + " の写し";
        copy.isDefault = false;
        assertEquals(List.of(), UiHarness.openDialog(() -> new EbFormatEditForm(s, copy, true), f -> {
            var form = (EbFormatEditForm) f;
            form.code.setText("G4UI");
            form.addField();
            // 追加した行の既定は「摘要」で、CSV_STD には既にあるので重複になる → 照会番号に変える
            Ui.testMessages.clear();
            form.save();
            assertEquals(DialogResult.NONE, form.getDialogResult());
            assertTrue(UiHarness.messages().stream().anyMatch(m -> m.contains("摘要 が 2 回出てきます。")), UiHarness.messages().toString());
            var last = form.fields.rows.get(form.fields.rows.count() - 1);
            last.cells("Target").setValue(EbCodes.targetName(EbCodes.RefNo));
            form.save();
            assertEquals(DialogResult.OK, form.getDialogResult());
        }, "G4_取込形式の新規作成"));
        var saved = s.ebImport.getFormat("G4UI");
        assertNotNull(saved);
        assertEquals(csv.fields.size() + 1, saved.fields.size());
        assertEquals(EbCodes.RefNo, saved.fields.get(saved.fields.size() - 1).targetField);
    }

    /*================================================================
     * EB 入金取込
     *==============================================================*/

    @Test
    @Order(20)
    void EB取込_見本を取り込んで候補から確定し入金を作る() throws IOException {
        var format = s.ebImport.getFormat("ZENGIN200");
        var file = inbox.getParent().resolve("eb_ui.txt");

        Ui.testMessages.clear();
        UiHarness.onEdt(() -> {
            var v = new EbImportView(s);
            v.reloadData();
            v.makeSample(format, file.toString());
            v.importFile(format, file.toString());
        });
        var messages = UiHarness.messages();
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("INFO|情報|見本を作りました。")), messages.toString());
        assertTrue(messages.stream().anyMatch(m -> m.contains("として取り込みました。") && m.contains("入金として取り込んだ : 2 件")), messages.toString());
        assertEquals(200, Files.readAllLines(file, Sjis).get(0).getBytes(Sjis).length);

        assertEquals(List.of(), UiHarness.openView(s, () -> new EbImportView(s), "G4_EB入金取込"));
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EbImportView(s);
            v.selectTab(1);
            return v;
        }, "G4_EB入金取込_不明一覧"));

        var line = s.ebImport.listUnknown().stream().filter(l -> "ﾄｳｻﾞｲﾃﾞﾝｷ".equals(l.payerName)).findFirst().orElseThrow();
        var picked = new AtomicReference<String>();
        assertEquals(List.of(), UiHarness.openDialog(() -> new EbCandidateForm(s, line), f -> {
            var form = (EbCandidateForm) f;
            assertFalse(form.candidates().isEmpty());
            assertEquals("P0020", form.candidates().get(0).partnerCode);
            assertEquals("P0020", form.partner.selectedCode());
            form.accept();
            picked.set(form.partnerCode());
            assertTrue(form.learn());
        }, "G4_取引先を選ぶ"));
        assertEquals("P0020", picked.get());
        s.ebImport.confirm(s.currentUser(), line.lineId, picked.get(), true);

        // 「まとめて入金を作る」(確認は「はい」)
        Ui.testMessages.clear();
        UiHarness.onEdt(() -> {
            var v = new EbImportView(s);
            v.reloadData();
            v.createReceipts();
        });
        messages = UiHarness.messages();
        assertTrue(messages.stream().anyMatch(m -> m.startsWith("INFO|情報|1 件の入金伝票を作りました。")), messages.toString());
        var done = s.ebImport.getLine(line.lineId);
        assertEquals(EbCodes.MatchDone, done.matchStatus);
        assertNotNull(done.receiptId);

        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EbImportView(s);
            v.selectTab(2);
            return v;
        }, "G4_EB入金取込_登録済みの名義"));
        assertEquals(List.of(), UiHarness.openView(s, () -> new EbImportView(s), "G4_EB入金取込_入金後"));
    }

    @Test
    @Order(21)
    void EB取込_名義の登録画面() {
        assertEquals(List.of(), UiHarness.openDialog(() -> new EbAccountEditForm(s, null), f -> {
            var form = (EbAccountEditForm) f;
            form.partner.selectByCode("P0040");
            form.payerName.setText("ｶ)ﾃｽﾄﾌﾞﾂｻﾝ");
            form.accountNo.setText("0012345");
            form.accountType.setSelectedIndex(1);
            form.save();
            assertEquals(DialogResult.OK, form.getDialogResult());
        }, "G4_振込依頼人名の登録"));

        var saved = s.ebImport.listAccounts("P0040").stream().filter(a -> a.payerName.equals("ｶ)ﾃｽﾄﾌﾞﾂｻﾝ")).findFirst().orElseThrow();
        assertEquals("ﾃｽﾄﾌﾞﾂｻﾝ", saved.normalizedName);
        assertEquals("1", saved.accountType);
        assertEquals("0012345", saved.accountNo);

        PartnerAccount existing = s.ebImport.listAccounts("P0020").get(0);
        assertEquals(List.of(), UiHarness.openDialog(() -> new EbAccountEditForm(s, existing), f -> { },
                "G4_振込依頼人名の編集"));
    }

    @Test
    @Order(25)
    void EB取込_見出しで並べ替えても選んだ行の明細を操作する() {
        // C# 版は行番号で一覧を引いていたため、並べ替えると別の明細 (別の入金) を操作していた
        UiHarness.onEdt(() -> {
            var v = new EbImportView(s);
            v.reloadData();
            assertTrue(v.lines.rows.count() >= 2);
            v.lines.sort("Amount", false);
            v.lines.selectRow(0);
            var top = (java.math.BigDecimal) v.lines.rows.get(0).cells("Amount").getValue();
            var picked = v.selectedLine(v.lines);
            assertNotNull(picked);
            assertEquals(0, top.compareTo(picked.amount));
            v.lines.sort("Amount", true);
            v.lines.selectRow(0);
            var low = (java.math.BigDecimal) v.lines.rows.get(0).cells("Amount").getValue();
            assertEquals(0, low.compareTo(v.selectedLine(v.lines).amount));
            assertNotEquals(0, top.compareTo(low));
        });
    }

    /*================================================================
     * 最小の大きさ (メイン画面 1180×720 のときの中の画面) と 1440 幅
     *==============================================================*/

    @Test
    @Order(30)
    void 最小の大きさでも開ける() {
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(s, () -> new EdiView(s), "G4_min_EDI連携", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EdiView(s);
            v.showLogTab();
            return v;
        }, "G4_min_EDI実行ログ", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new EbImportView(s), "G4_min_EB入金取込", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EbImportView(s);
            v.selectTab(1);
            return v;
        }, "G4_min_EB入金取込_不明一覧", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> {
            var v = new EbImportView(s);
            v.selectTab(2);
            return v;
        }, "G4_min_EB入金取込_登録済みの名義", w, h));
        assertEquals(List.of(), UiHarness.openView(s, () -> new EbFormatView(s), "G4_min_EBデータ形式設定", w, h));
    }
}
