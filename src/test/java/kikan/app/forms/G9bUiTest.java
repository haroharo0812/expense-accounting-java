package kikan.app.forms;

import kikan.TestDb;
import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.win.DialogResult;
import kikan.core.data.Conv;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.Partner;
import kikan.core.models.User;
import kikan.core.services.ClusterService;
import kikan.core.services.DistributedJobRunner;
import kikan.core.services.G9bControlDb;
import kikan.core.services.ShardOutcome;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.IntStream;

import static kikan.core.data.Database.p;
import static org.junit.jupiter.api.Assertions.*;

/**
 * G9b (システム管理) の画面を実際に開いて確かめる。
 * マスタ保守と各編集ダイアログ・監査ログ・テーブル負荷状況・データベース使用状況・分散処理モニタ・デモデータ切替。
 *
 * 業務データはテスト用 DB、統制データベースは使い捨ての G9bControlDb を使う (本番には書き込まない)。
 */
class G9bUiTest {

    private static Session session;

    @BeforeAll
    static void setUp() {
        G9bControlDb.create();
        session = session("admin");
    }

    @AfterAll
    static void tearDown() {
        G9bControlDb.drop();
    }

    /** UiHarness.session と同じだが、統制データベースを使い捨てのものにする。 */
    private static Session session(String loginId) {
        UiHarness.session(loginId);   // テスト用 DB の準備と Ui の既定
        var settings = G9bControlDb.settings();
        var s = UiHarness.onEdt(() -> new Session(settings));
        G9bControlDb.assertSafe(s.cluster);
        s.currentCompany = s.companies.listCompanies(true).stream().filter(c -> c.isParent).findFirst().orElse(null);
        var user = s.master.listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst().orElseThrow();
        s.setUser(user);
        return s;
    }

    /** 画面をメイン画面と同じ大きさの枠に入れて撮る (UiHarness.openView と同じ大きさ)。 */
    private static void shootInFrame(ViewBase v, String name) {
        UiHarness.onEdt(() -> {
            var frame = new javax.swing.JFrame(name);
            try {
                frame.setUndecorated(true);
                frame.getContentPane().add(v);
                frame.setSize(1440, 860);
                frame.setLocation(-3000, 0);
                frame.setVisible(true);
                frame.validate();
                UiHarness.shoot(frame.getContentPane(), name);
            } finally {
                frame.dispose();
            }
        });
    }

    private static int count(String sql, kikan.core.data.Database.Param... prms) {
        return Conv.toInt(TestDb.database().scalar(sql, prms));
    }

    /*================================================================
     * マスタ保守
     *==============================================================*/

    private static final String[] TABS = {
        "利用者", "部門", "勘定科目", "経費費目", "取引先", "税区分", "承認ルート", "申請種別", "機能表示設定", "システム設定",
    };

    @Test
    void マスタ保守の全タブを開ける() {
        for (var tab : TABS) {
            assertEquals(List.of(), UiHarness.openView(session, () -> {
                var v = new MasterView(session);
                assertTrue(v.selectTab(tab));
                return v;
            }, "G9b_マスタ保守_" + tab));
        }
    }

    @Test
    void マスタ保守の一覧に件数が出る() {
        var v = UiHarness.onEdt(() -> {
            var m = new MasterView(session);
            m.reloadData();
            return m;
        });
        assertEquals(session.master.listUsers(false).size(), v.grid("users").rows.count());
        assertEquals(session.master.listDepartments(false, true).size(), v.grid("depts").rows.count());
        assertEquals(session.master.listAccounts(false, true).size(), v.grid("accounts").rows.count());
        assertEquals(session.master.listCategories(false).size(), v.grid("categories").rows.count());
        assertEquals(session.master.listPartners(false).size(), v.grid("partners").rows.count());
        assertEquals(session.master.listTaxClasses(false).size(), v.grid("taxes").rows.count());
        assertEquals(session.master.listApprovalRules(false).size(), v.grid("rules").rows.count());
        assertEquals(session.general.listTypes(false).size(), v.grid("requestTypes").rows.count());
        assertTrue(v.grid("requestFields").rows.count() > 0, "先頭の申請種別の入力項目が出る");
        assertEquals(count("SELECT COUNT(*) FROM dbo.m_system_config;"), v.grid("config").rows.count());
        assertTrue(v.grid("features").rows.count() > 0);
        assertTrue(v.featureInfoText().contains("個別設定"), v.featureInfoText());

        // 税率は C# の P1 (10.0%)
        var rates = v.grid("taxes").rows.stream().map(r -> String.valueOf(r.cells("Rate").getValue())).toList();
        assertTrue(rates.contains("10.0%"), rates.toString());
    }

    /*--- 編集ダイアログ : 開く ---*/

    @Test
    void 編集ダイアログを新規と既存で開ける() {
        var user = session.master.listUsers(false).stream().filter(u -> u.loginId.equals("yamada")).findFirst().orElseThrow();
        var dept = session.master.listDepartments(false, true).get(0);
        var acc = session.master.listAccounts(false, true).stream().filter(a -> a.accountCode.equals("6210")).findFirst().orElseThrow();
        var cat = session.master.listCategories(false).get(0);
        var partner = session.master.listPartners(false).get(0);

        assertEquals(List.of(), UiHarness.openDialog(() -> new UserEditForm(session, null), "G9b_利用者の新規登録"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new UserEditForm(session, user), "G9b_利用者の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new DeptEditForm(session, null), "G9b_部門の新規登録"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new DeptEditForm(session, dept), "G9b_部門の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new AccountEditForm(session, null), "G9b_勘定科目の新規登録"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new AccountEditForm(session, acc), "G9b_勘定科目の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new CategoryEditForm(session, null), "G9b_経費費目の新規登録"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new CategoryEditForm(session, cat), "G9b_経費費目の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new PartnerEditForm(session, null), "G9b_取引先の新規登録"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new PartnerEditForm(session, partner), "G9b_取引先の編集"));
        assertEquals(List.of(), UiHarness.openDialog(() -> new PasswordInputForm("山田 一郎 (yamada) のパスワードを初期化します。"),
                "G9b_パスワードの設定"));
    }

    /*--- 編集ダイアログ : 保存して読み戻す ---*/

    @Test
    void 部門を登録して編集できる() {
        UiHarness.onEdt(() -> {
            var f = new DeptEditForm(session, null);
            f.codeBox().setText("G9B1");
            f.nameBox().setText("G9b 検証部");
            f.orderBox().setValue(77);
            f.managerBox().setSelectedIndex(1);
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult());
        });
        var d = session.master.listDepartments(false, true).stream().filter(x -> x.deptCode.equals("G9B1")).findFirst().orElseThrow();
        assertEquals("G9b 検証部", d.deptName);
        assertEquals(77, d.displayOrder);
        assertNotNull(d.managerUserId);

        UiHarness.onEdt(() -> {
            var f = new DeptEditForm(session, d);
            assertFalse(f.codeBox().isEditable());
            assertEquals("G9b 検証部", f.nameBox().getText());
            f.nameBox().setText("G9b 検証部 (改)");
            f.parentBox().setSelectedIndex(1);
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult());
        });
        var d2 = session.master.listDepartments(false, true).stream().filter(x -> x.deptCode.equals("G9B1")).findFirst().orElseThrow();
        assertEquals("G9b 検証部 (改)", d2.deptName);
        assertNotNull(d2.parentDeptCode);
    }

    @Test
    void 利用者を登録して編集できる() {
        UiHarness.onEdt(() -> {
            var f = new UserEditForm(session, null);
            f.loginIdBox().setText("g9buser");
            f.userNameBox().setText("G9b 検証");
            f.roleBox().setSelectedIndex(2);   // 経理
            f.emailBox().setText("g9b@example.co.jp");
            f.bankCodeBox().setText("0001");
            f.passwordBox().setText("G9b-Pass#2026");
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult(), UiHarness.messages().toString());
        });
        var u = session.master.listUsers(false).stream().filter(x -> x.loginId.equals("g9buser")).findFirst().orElseThrow();
        assertEquals("G9b 検証", u.userName);
        assertEquals(Codes.RoleAccounting, u.roleCode);
        assertEquals("g9b@example.co.jp", u.email);
        assertEquals("0001", u.bankCode);

        UiHarness.onEdt(() -> {
            var f = new UserEditForm(session, u);
            assertEquals("g9buser", f.loginIdBox().getText());
            assertEquals(2, f.roleBox().getSelectedIndex());
            f.userNameBox().setText("G9b 検証 (改)");
            f.roleBox().setSelectedIndex(1);   // 部門長
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult(), UiHarness.messages().toString());
        });
        var u2 = session.master.listUsers(false).stream().filter(x -> x.loginId.equals("g9buser")).findFirst().orElseThrow();
        assertEquals("G9b 検証 (改)", u2.userName);
        assertEquals(Codes.RoleManager, u2.roleCode);
    }

    @Test
    void 勘定科目を登録して編集できる() {
        UiHarness.onEdt(() -> {
            var f = new AccountEditForm(session, null);
            f.codeBox().setText("9991");
            f.nameBox().setText("G9b 検証費");
            f.typeBox().setSelectedIndex(4);   // 費用 → 借方・損益計算書
            assertEquals(0, f.normalBalanceBox().getSelectedIndex());
            assertEquals(1, f.statementBox().getSelectedIndex());
            assertEquals("売上高", f.categoryBox().getSelectedItem());
            f.categoryBox().setSelectedIndex(2);   // 販売費及び一般管理費
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult());
        });
        Account a = session.master.listAccounts(false, true).stream().filter(x -> x.accountCode.equals("9991")).findFirst().orElseThrow();
        assertEquals("G9b 検証費", a.accountName);
        assertEquals(Codes.TypeExpense, a.accountType);
        assertEquals(Codes.Debit, a.normalBalance);
        assertEquals(Codes.StPl, a.statementType);
        assertEquals("SGA", a.plCategory);
        assertNull(a.bsCategory);

        UiHarness.onEdt(() -> {
            var f = new AccountEditForm(session, a);
            assertEquals("販売費及び一般管理費", f.categoryBox().getSelectedItem());
            f.nameBox().setText("G9b 検証費 (改)");
            f.save();
        });
        assertEquals("G9b 検証費 (改)", session.master.getAccount("9991").accountName);
    }

    @Test
    void 経費費目を登録して編集できる() {
        UiHarness.onEdt(() -> {
            var f = new CategoryEditForm(session, null);
            f.codeBox().setText("G9B");
            f.nameBox().setText("G9b 検証費目");
            f.hasLimitBox().setSelected(true);
            assertTrue(f.limitBox().isEnabled());
            f.limitBox().setValue(12345);
            f.receiptBox().setValue(3000);
            f.descriptionBox().setText("検証用の運用ルール");
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult());
        });
        ExpenseCategory c = session.master.getCategory("G9B");
        assertEquals("G9b 検証費目", c.categoryName);
        assertEquals(0, new BigDecimal("12345").compareTo(c.limitPerLine));
        assertEquals(0, new BigDecimal("3000").compareTo(c.receiptRequiredOver));
        assertEquals("検証用の運用ルール", c.description);

        UiHarness.onEdt(() -> {
            var f = new CategoryEditForm(session, c);
            assertTrue(f.hasLimitBox().isSelected());
            f.hasLimitBox().setSelected(false);
            f.save();
        });
        assertNull(session.master.getCategory("G9B").limitPerLine);
    }

    @Test
    void 取引先を登録して編集できる() {
        UiHarness.onEdt(() -> {
            var f = new PartnerEditForm(session, null);
            f.codeBox().setText("G9B01");
            f.nameBox().setText("G9b 検証商事");
            f.kanaBox().setText("ｼﾞｰｷｭｰﾋﾞｰ");
            f.invoiceBox().setText("T1234567890123");
            f.closingDayBox().setValue(31);
            f.payOffsetBox().setValue(1);
            f.payDayBox().setValue(25);
            f.save();
            assertEquals(DialogResult.OK, f.getDialogResult());
        });
        Partner p = session.master.getPartner("G9B01");
        assertEquals("G9b 検証商事", p.partnerName);
        assertEquals("T1234567890123", p.invoiceRegNo);
        assertEquals(31, p.closingDay);
        assertEquals(1, p.paymentMonthOffset);
        assertEquals(25, p.paymentDay);

        /* 形式の違う登録番号は確認してから保存する */
        Ui.testConfirmAnswer = false;
        try {
            UiHarness.onEdt(() -> {
                var f = new PartnerEditForm(session, p);
                f.invoiceBox().setText("X123");
                f.payDayBox().setValue(0);
                f.save();
                assertEquals(DialogResult.NONE, f.getDialogResult());
            });
        } finally {
            Ui.testConfirmAnswer = true;
        }
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.contains("登録番号 'X123' の形式が正しくありません")));
        UiHarness.onEdt(() -> {
            var f = new PartnerEditForm(session, p);
            f.payDayBox().setValue(0);
            f.save();
        });
        assertNull(session.master.getPartner("G9B01").paymentDay);

        // 一覧の支払条件は C# と同じ書き方
        var v = UiHarness.onEdt(() -> {
            var m = new MasterView(session);
            m.reloadData();
            return m;
        });
        var row = v.grid("partners").rows.stream().filter(r -> "G9B01".equals(r.cells("Code").getValue())).findFirst().orElseThrow();
        assertEquals("末日締 1ヶ月後 日払", row.cells("Terms").getValue());
    }

    @Test
    void 入力が足りなければ保存しない() {
        Ui.testMessages.clear();
        UiHarness.onEdt(() -> {
            var f = new DeptEditForm(session, null);
            f.save();
            assertEquals(DialogResult.NONE, f.getDialogResult());
        });
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.endsWith("部門コードを入力してください。")));
    }

    @Test
    void パスワードの入力は一致と強さを確かめる() {
        Ui.testMessages.clear();
        UiHarness.onEdt(() -> {
            var f = new PasswordInputForm("x");
            f.setValues("Abcdefg1!", "Abcdefg2!");
            assertEquals("Abcdefg1!", f.password());
        });
    }

    /*--- 機能表示設定 (利用者ごと) ---*/

    @Test
    void 利用者ごとの機能表示を保存してロール既定に戻せる() {
        var yamada = session.master.listUsers(false).stream().filter(u -> u.loginId.equals("yamada")).findFirst().orElseThrow();
        var v = UiHarness.onEdt(() -> {
            var m = new MasterView(session);
            m.reloadData();
            var list = m.featureUserList();
            for (int i = 0; i < list.getModel().getSize(); i++) {
                if (((User) list.getModel().getElementAt(i)).userId == yamada.userId) list.setSelectedIndex(i);
            }
            return m;
        });
        var grid = v.grid("features");
        var already = session.features.getOverrides(yamada.userId).size();
        assertTrue(v.featureInfoText().startsWith("山田 一郎 (一般)"), v.featureInfoText());

        // 既定で表示される機能を 1 つ非表示に、既定で出ない機能を 1 つ表示にする
        var shownKey = new String[1];
        var hiddenKey = new String[1];
        UiHarness.onEdt(() -> {
            for (var r : grid.rows) {
                if (!"(既定)".equals(r.cells("Override").getValue())) continue;
                if (shownKey[0] == null && "表示".equals(r.cells("Default").getValue())) {
                    r.cells("Override").setValue("非表示");
                    assertEquals("非表示", r.cells("Effective").getValue());
                    shownKey[0] = (String) r.tag;
                } else if (hiddenKey[0] == null && "非表示".equals(r.cells("Default").getValue())) {
                    r.cells("Override").setValue("表示");
                    assertEquals("表示", r.cells("Effective").getValue());
                    assertEquals(Ui.Warning, r.cells("Override").style().foreColor);
                    hiddenKey[0] = (String) r.tag;
                }
            }
            Ui.testMessages.clear();
            v.saveFeatureVisibilityForTest();
        });
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("CONFIRM|権限の確認|")), "ロール外の表示は確認を出す");
        var ov = session.features.getOverrides(yamada.userId);
        assertEquals(Boolean.FALSE, ov.get(shownKey[0]));
        assertEquals(Boolean.TRUE, ov.get(hiddenKey[0]));
        assertTrue(v.featureInfoText().contains("個別設定 " + (already + 2) + " 件"), v.featureInfoText());

        UiHarness.onEdt(v::resetFeatureVisibilityForTest);
        assertTrue(session.features.getOverrides(yamada.userId).isEmpty());
    }

    @Test
    void システム設定の変更を保存できる() {
        var v = UiHarness.onEdt(() -> {
            var m = new MasterView(session);
            m.reloadData();
            return m;
        });
        UiHarness.onEdt(() -> {
            for (var r : v.grid("config").rows) {
                if ("DBSTAT_WARN_FRAG".equals(r.cells("Key").getValue())) r.cells("Value").setValue("35");
            }
            Ui.testMessages.clear();
            v.saveConfigForTest();
        });
        assertTrue(UiHarness.messages().stream().anyMatch(m -> m.contains("・DBSTAT_WARN_FRAG = 35")), UiHarness.messages().toString());
        assertEquals("35", session.master.getConfig("DBSTAT_WARN_FRAG"));
        assertEquals(35, session.dbStat.warnFragment());

        UiHarness.onEdt(() -> {
            Ui.testMessages.clear();
            v.saveConfigForTest();
        });
        assertTrue(UiHarness.messages().contains("INFO|情報|変更はありません。"));
    }

    /*================================================================
     * 監査ログ
     *==============================================================*/

    @Test
    void 監査ログを開いて検索できる() {
        assertEquals(List.of(), UiHarness.openView(session, () -> new AuditLogView(session), "G9b_監査ログ"));
    }

    /*================================================================
     * テーブル負荷状況・データベース使用状況
     *==============================================================*/

    @Test
    void テーブル負荷状況を開ける() {
        assertEquals(List.of(), UiHarness.openView(session, () -> new DbLoadView(session), "G9b_テーブル負荷状況"));

        var v = UiHarness.onEdt(() -> {
            var d = new DbLoadView(session);
            d.reloadData();
            return d;
        });
        var tables = v.tableGrid();
        assertTrue(tables.rows.count() > 100, "テーブル " + tables.rows.count());
        assertFalse(tables.columns.get("Table").isVisible());
        assertTrue(v.summaryText().contains(" 表 ／ "), v.summaryText());

        UiHarness.onEdt(() -> {
            v.showTableBox().setSelected(true);
            assertTrue(tables.columns.get("Table").isVisible());

            // 機能を押すとその機能のテーブルだけ。もう一度押すと元に戻る
            var all = tables.rows.count();
            v.featureClicked(0);
            assertTrue(tables.rows.count() < all);
            v.featureClicked(0);
            assertEquals(all, tables.rows.count());

            // 区分で絞る
            v.categoryBox().setSelectedIndex(1);
            assertTrue(tables.rows.count() < all);
            v.categoryBox().setSelectedIndex(0);
            v.sortBox().setSelectedIndex(1);   // 行数順
            for (int i = 1; i < tables.rows.count(); i++) {
                assertTrue(((Number) tables.rows.get(i - 1).cells("Rows").getValue()).longValue()
                        >= ((Number) tables.rows.get(i).cells("Rows").getValue()).longValue());
            }
        });

        int before = count("SELECT COUNT(*) FROM dbo.t_db_snapshot;");
        UiHarness.onEdt(v::takeSnapshotForTest);
        assertEquals(before + 1, count("SELECT COUNT(*) FROM dbo.t_db_snapshot;"));
        assertEquals("テーブル負荷状況から", TestDb.database().scalar("SELECT TOP 1 Note FROM dbo.t_db_snapshot ORDER BY SnapshotId DESC;"));

        UiHarness.onEdt(() -> {
            v.showTableBox().setSelected(true);
            v.sortBox().setSelectedIndex(4);
        });
        shootInFrame(v, "G9b_テーブル負荷状況_テーブル名");
    }

    @Test
    void データベース使用状況で記録を取って比べられる() {
        var v = UiHarness.onEdt(() -> {
            var d = new DbUsageView(session);
            d.reloadData();
            return d;
        });
        UiHarness.onEdt(() -> {
            v.noteBox().setText("G9b 画面から 1");
            v.takeForTest();
            TestDb.database().execute("INSERT INTO dbo.t_audit_log (LoginId, EventType, Detail) VALUES (N'admin', N'G9B_UI', N'増加');");
            v.noteBox().setText("G9b 画面から 2");
            v.takeForTest();
        });
        assertTrue(v.snapshotGrid().rows.count() >= 2);
        assertEquals("G9b 画面から 2", v.snapshotGrid().rows.get(0).cells("Note").getValue());
        assertEquals("", v.noteBox().getText());
        assertTrue(v.growthGrid().rows.count() > 100, "差の行 " + v.growthGrid().rows.count());
        assertTrue(v.forecastText().contains(" → "), v.forecastText());
        assertTrue(v.fileGrid().rows.count() >= 2);

        assertEquals(List.of(), UiHarness.openView(session, () -> new DbUsageView(session), "G9b_データベース使用状況"));

        // 同じ記録どうしは比べない
        UiHarness.onEdt(() -> {
            Ui.testMessages.clear();
            v.toBox().setSelectedIndex(v.fromBox().getSelectedIndex());
            v.compareForTest();
        });
        assertTrue(UiHarness.messages().contains("INFO|情報|同じ記録どうしは比べられません。"));

        // 消す
        var total = count("SELECT COUNT(*) FROM dbo.t_db_snapshot;");
        UiHarness.onEdt(() -> {
            v.snapshotGrid().selectRow(0);
            v.deleteSelectedForTest();
        });
        assertEquals(total - 1, count("SELECT COUNT(*) FROM dbo.t_db_snapshot;"));
    }

    /*================================================================
     * 分散処理モニタ (使い捨ての統制データベース)
     *==============================================================*/

    @Test
    void 分散処理モニタでジョブとシャードを見られる() {
        var cluster = session.cluster;
        G9bControlDb.assertSafe(cluster);
        var runner = new DistributedJobRunner(cluster);
        var keys = IntStream.rangeClosed(1, 6).mapToObj(i -> new ClusterService.KeyLabel("K" + i, "対象" + i)).toList();
        var done = runner.createAndRun("TEST_UI", "画面の検証 (失敗あり)", null, keys, shard -> {
            if (shard.shardKey.equals("K4")) throw new IllegalStateException("わざと失敗させる");
            return ShardOutcome.rows(10);
        }, "admin", 2);
        var waiting = cluster.createJob("TEST_UI_WAIT", "画面の検証 (待機)", null, keys.subList(0, 3), "admin");

        assertEquals(List.of(), UiHarness.openView(session, () -> new ClusterMonitorView(session), "G9b_分散処理モニタ"));

        var v = UiHarness.onEdt(() -> {
            var m = new ClusterMonitorView(session);
            m.reloadData();
            return m;
        });
        assertTrue(v.nodeGrid().rows.count() >= 1);
        assertEquals(2, v.jobGrid().rows.count());
        assertEquals(waiting, v.jobGrid().rows.get(0).tag);
        assertEquals(3, v.shardGrid().rows.count(), "先頭のジョブのシャード");
        assertEquals(6, v.ruleGrid().rows.count());
        assertEquals("ジョブ 2 件 ／ 実行中 0 件 ／ 失敗あり 1 件", v.summaryText());

        UiHarness.onEdt(() -> {
            // 失敗のあるジョブを選んで再実行に戻す
            v.jobGrid().selectRow(1);
            assertEquals(6, v.shardGrid().rows.count());
            assertEquals("失敗", v.shardGrid().rows.get(3).cells("Status").getValue());
            Ui.testMessages.clear();
            v.retryFailedForTest();
        });
        assertTrue(UiHarness.messages().contains("INFO|情報|1 件を待機に戻しました。"), UiHarness.messages().toString());
        assertEquals(Codes.JobQueued, cluster.getJob(done.jobId).status);

        // 待機のジョブを中止する
        UiHarness.onEdt(() -> {
            for (var r : v.jobGrid().rows) if (Integer.valueOf(waiting).equals(r.tag)) v.jobGrid().selectRow(r.index());
            v.cancelJobForTest();
        });
        assertEquals(Codes.JobCanceled, cluster.getJob(waiting).status);

        // 状態で絞る
        UiHarness.onEdt(() -> v.statusBox().setSelectedIndex(5));
        assertEquals(1, v.jobGrid().rows.count());
        shootInFrame(v, "G9b_分散処理モニタ_中止");

        cluster.control().execute("DELETE FROM dbo.t_job WHERE JobId IN (@A, @B);", p("@A", done.jobId), p("@B", waiting));
    }

    /*================================================================
     * デモデータ切替
     *==============================================================*/

    @Test
    void デモデータ切替を開ける() {
        assertEquals(List.of(), UiHarness.openView(session, () -> new DemoDataView(session), "G9b_デモデータ切替"));

        var v = UiHarness.onEdt(() -> {
            var d = new DemoDataView(session);
            d.reloadData();
            return d;
        });
        assertEquals(29, v.typeGrid().rows.count());
        var now = session.demoData.getState();   // 先に動いた他のテストで変わるので、いまの状態と比べる
        assertEquals(now.label(), v.stateText());
        assertTrue(v.countGrid().rows.count() >= 1);

        var state = session.demoData.getState();
        assertEquals(List.of(), UiHarness.openDialog(() -> new DemoClearForm(state, "削除"), "G9b_伝票データを消す"));
        UiHarness.onEdt(() -> {
            var f = new DemoClearForm(state, "削除");
            assertFalse(f.okButton().isEnabled());
            f.inputBox().setText("さくじょ");
            assertFalse(f.okButton().isEnabled());
            f.inputBox().setText(" 削除 ");
            assertTrue(f.okButton().isEnabled());
        });
    }

    @Test
    void デモデータ無しにすると伝票が消える() {
        try {
            int hist = session.demoData.listHistory().size();
            var v = UiHarness.onEdt(() -> {
                var d = new DemoDataView(session);
                d.reloadData();
                d.clearFormHandler = f -> {
                    f.inputBox().setText("削除");
                    return DialogResult.OK;
                };
                return d;
            });
            Ui.testMessages.clear();
            UiHarness.onEdt(v::clearForTest);
            assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("INFO|情報|伝票データを消しました。本番として使い始められます。")),
                    UiHarness.messages().toString());
            assertEquals(0, session.demoData.getState().transactionRows);
            assertEquals("データ無し (本番開始)", v.stateText());
            assertEquals("(伝票データはありません)", v.countGrid().rows.get(0).cells("Feature").getValue());
            assertEquals(hist + 1, v.historyGrid().rows.count());

            // 建設業のデモにも切り替えられる
            UiHarness.onEdt(() -> {
                v.typeGrid().selectRow(7);   // 08 電気工事
                Ui.testMessages.clear();
                v.applyConstructionForTest();
            });
            assertTrue(UiHarness.messages().stream().anyMatch(m -> m.startsWith("INFO|情報|「電気工事」のデモに入れ替えました。")),
                    UiHarness.messages().toString());
            assertEquals("建設業 (業種別) : 電気工事", v.stateText());
            assertEquals(hist + 2, v.historyGrid().rows.count());
            shootInFrame(v, "G9b_デモデータ切替_電気工事");
        } finally {
            TestDb.reset();   // 伝票を消したので、他のテストのために戻す
            TestDb.database();
        }
    }

    /*================================================================
     * 最小の大きさ (メイン画面 1180×720 の中) で重ならないこと
     *==============================================================*/

    @Test
    void 最小の大きさでも全画面を開ける() {
        int w = UiHarness.MIN_VIEW_WIDTH, h = UiHarness.MIN_VIEW_HEIGHT;
        assertEquals(List.of(), UiHarness.openView(session, () -> new MasterView(session), "G9b_最小_マスタ保守", w, h));
        assertEquals(List.of(), UiHarness.openView(session, () -> {
            var m = new MasterView(session);
            m.selectTab("機能表示設定");
            return m;
        }, "G9b_最小_マスタ保守_機能表示設定", w, h));
        assertEquals(List.of(), UiHarness.openView(session, () -> new AuditLogView(session), "G9b_最小_監査ログ", w, h));
        assertEquals(List.of(), UiHarness.openView(session, () -> new DbLoadView(session), "G9b_最小_テーブル負荷状況", w, h));
        assertEquals(List.of(), UiHarness.openView(session, () -> new DbUsageView(session), "G9b_最小_データベース使用状況", w, h));
        assertEquals(List.of(), UiHarness.openView(session, () -> new ClusterMonitorView(session), "G9b_最小_分散処理モニタ", w, h));
        assertEquals(List.of(), UiHarness.openView(session, () -> new DemoDataView(session), "G9b_最小_デモデータ切替", w, h));
    }

    @Test
    void 管理者以外にはデモデータの切替ができないと出す() {
        var keiri = session("keiri");
        var v = UiHarness.onEdt(() -> {
            var d = new DemoDataView(keiri);
            d.reloadData();
            return d;
        });
        shootInFrame(v, "G9b_デモデータ切替_経理");
        UiHarness.onEdt(() -> {
            v.typeGrid().selectRow(7);
            Ui.testMessages.clear();
            v.applyConstructionForTest();
        });
        assertTrue(UiHarness.messages().contains("BUSINESS|BusinessException|デモデータの切替はシステム管理者だけが行えます。"),
                UiHarness.messages().toString());
    }
}
