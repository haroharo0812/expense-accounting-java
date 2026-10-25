// 機能説明書用: テストで撮っていないダイアログを撮る (読み取りだけ。DB へは書かない)
import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.UiHarness;
import kikan.app.forms.*;
import kikan.core.data.AppSettings;
import kikan.core.services.EntraSignIn;

public class Shots {
    public static void main(String[] a) throws Exception {
        var settings = AppSettings.load();
        var s = UiHarness.onEdt(() -> { Ui.installDefaults(); return new Session(settings); });
        var company = s.companies.listCompanies(true).stream().filter(c -> c.isParent).findFirst().orElse(null);
        s.switchCompany(company);
        var user = s.master.listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase("admin")).findFirst().orElseThrow();
        s.setUser(user);
        System.out.println(UiHarness.openDialog(() -> new ConnectionSettingsForm(settings.copy(), "SQL Server に接続できません (例: サーバー名の誤り)"), "D_データベース接続設定"));
        System.out.println(UiHarness.openDialog(() -> new ChangePasswordForm(s), "D_パスワード変更"));
        System.out.println(UiHarness.openDialog(() -> new CommentForm("差戻し", "差戻しの理由を入力してください。", true), "D_コメント入力"));
        var si = new EntraSignIn(); si.userPrincipalName = "user@example.com"; si.objectId = "sample";
        System.out.println(UiHarness.openDialog(() -> new EntraLinkForm(s, si), "D_Microsoftアカウントの紐づけ"));
        System.exit(0);
    }
}
