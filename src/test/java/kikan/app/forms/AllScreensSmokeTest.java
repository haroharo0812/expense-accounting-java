package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.core.navigation.MenuLayout;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 全画面の通し確認。メイン画面と同じ {@link MainForm#createView} で、
 * 利用者に見える機能の画面をすべて開き (reloadData まで)、例外・エラーが出ないことと、
 * 撮影できることを確かめる。撮影は target/ui-shots/全画面_<利用者>_<機能キー>.png。
 */
class AllScreensSmokeTest {

    /** ダイアログを開くだけの機能 (画面を持たない)。 */
    private static final Set<String> DIALOG_KEYS = Set.of(
            kikan.core.models.Codes.Features.ExpenseNew,
            kikan.core.models.Codes.Features.GeneralNew,
            kikan.core.models.Codes.Features.AccVoucher);

    private static List<String> openAll(String loginId) {
        Session s = UiHarness.session(loginId);
        var keys = new ArrayList<String>();
        keys.add(MenuLayout.HomeKey);
        keys.addAll(s.visibleFeatures());
        var failures = new ArrayList<String>();
        int opened = 0;
        for (var key : keys) {
            if (DIALOG_KEYS.contains(key)) continue;
            var probe = UiHarness.onEdt(() -> MainForm.createView(s, key));
            if (probe == null) {
                failures.add(key + " : 画面がありません (createView が null)");
                continue;
            }
            var errors = UiHarness.openView(s, () -> MainForm.createView(s, key), "全画面_" + loginId + "_" + key);
            opened++;
            for (var e : errors) failures.add(key + " : " + e);
        }
        System.out.println(loginId + " : " + opened + " 画面を開きました");
        assertTrue(opened > 0);
        return failures;
    }

    @Test
    void 管理者で全画面を開ける() {
        assertEquals(List.of(), openAll("admin"));
    }

    @Test
    void 管理者で全画面を最小の大きさで開ける() {
        Session s = UiHarness.session("admin");
        var failures = new ArrayList<String>();
        var keys = new ArrayList<String>();
        keys.add(MenuLayout.HomeKey);
        keys.addAll(s.visibleFeatures());
        for (var key : keys) {
            if (DIALOG_KEYS.contains(key)) continue;
            if (UiHarness.onEdt(() -> MainForm.createView(s, key)) == null) continue;
            var errors = UiHarness.openView(s, () -> MainForm.createView(s, key), "最小_" + key,
                    UiHarness.MIN_VIEW_WIDTH, UiHarness.MIN_VIEW_HEIGHT);
            for (var e : errors) failures.add(key + " : " + e);
        }
        assertEquals(List.of(), failures);
    }

    @Test
    void 経理担当で見える画面を開ける() {
        assertEquals(List.of(), openAll("keiri"));
    }

    @Test
    void 一般社員で見える画面を開ける() {
        assertEquals(List.of(), openAll("yamada"));
    }

    @Test
    void 部門長で見える画面を開ける() {
        assertEquals(List.of(), openAll("suzuki"));
    }

    @Test
    void メイン画面を組み立てて画面を切り替えられる() {
        Session s = UiHarness.session("admin");
        Ui.testMessages.clear();
        var errors = new ArrayList<String>();
        UiHarness.onEdt(() -> {
            var main = new MainForm(s);
            try {
                main.setExtendedState(java.awt.Frame.NORMAL);
                // 最小の大きさ (C# の MinimumSize と同じ) で重なりが無いかも見る
                main.setBounds(-3000, 0, 1180, 720);
                main.setVisible(true);
                main.validate();
                UiHarness.shoot(main.getContentPane(), "メイン画面_最小_業務メニュー");
                main.navigate(kikan.core.models.Codes.Features.ExpenseList);
                main.validate();
                UiHarness.shoot(main.getContentPane(), "メイン画面_最小_経費申請一覧");
                main.navigate(MenuLayout.HomeKey);
                main.setBounds(-3000, 0, 1400, 860);
                main.setVisible(true);
                main.validate();
                UiHarness.shoot(main.getContentPane(), "メイン画面_業務メニュー");
                for (var key : List.of(kikan.core.models.Codes.Features.Dashboard, kikan.core.models.Codes.Features.ExpenseList,
                        kikan.core.models.Codes.Features.RepTrial, MenuLayout.HomeKey)) {
                    main.navigate(key);
                    main.validate();
                    if (!key.equals(main.currentKey())) errors.add("切り替わらない: " + key);
                    UiHarness.shoot(main.getContentPane(), "メイン画面_" + key);
                }
                main.nav().setCompact(true);
                main.validate();
                UiHarness.shoot(main.getContentPane(), "メイン画面_細いメニュー");
                if (!main.statusText().contains("会計年度")) errors.add("状態表示: " + main.statusText());
            } finally {
                main.closeWindow();
            }
        });
        for (var m : UiHarness.messages()) if (m.startsWith("EXCEPTION|") || m.startsWith("ERROR|")) errors.add(m);
        assertEquals(List.of(), errors);
    }
}
