package kikan.app;

import kikan.app.forms.ConnectionSettingsForm;
import kikan.app.forms.LoginForm;
import kikan.app.forms.MainForm;
import kikan.app.win.DialogResult;
import kikan.core.data.AppPaths;
import kikan.core.data.AppSettings;

import javax.swing.SwingUtilities;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;

/**
 * 起動の入口 (C# 版 Program と同じ)。
 *
 * 設定ファイルを読み、DB に繋がるか確かめる (繋がらなければ接続設定の画面を出す)。
 * その後、ログイン画面とメイン画面の行き来を {@link ShellContext} が受け持つ。
 */
public final class Program {
    private Program() { }

    public static void main(String[] args) {
        System.setProperty("sun.java2d.uiScale.enabled", "true");
        Thread.setDefaultUncaughtExceptionHandler((t, ex) -> {
            logFatal(ex);
            SwingUtilities.invokeLater(() -> Ui.showException(null, ex));
        });

        SwingUtilities.invokeLater(() -> {
            Ui.installDefaults();

            AppSettings settings;
            try {
                settings = AppSettings.load();
            } catch (Exception ex) {
                Ui.error(null, ex.getMessage(), "設定エラー");
                System.exit(1);
                return;
            }

            var session = new Session(settings);

            // 接続確認 : 失敗したら設定画面を出す
            var error = session.db.testConnection();
            while (error != null) {
                var cfg = new ConnectionSettingsForm(settings, error);
                if (cfg.showDialog(null) != DialogResult.OK) {
                    System.exit(0);
                    return;
                }
                settings = cfg.settings();
                session = new Session(settings);
                error = session.db.testConnection();
            }

            try {
                new ShellContext(session).start();
            } catch (Exception ex) {
                logFatal(ex);
                Ui.showException(null, ex);
                System.exit(1);
            }
        });
    }

    /** 起動時など、画面に出せない段階の例外をファイルに残す。 */
    public static void logFatal(Throwable ex) {
        try {
            var path = AppPaths.baseDirectory().resolve("error.log");
            var sw = new StringWriter();
            ex.printStackTrace(new PrintWriter(sw));
            var text = "---- " + kikan.core.Fmt.d(LocalDateTime.now(), "yyyy/MM/dd HH:mm:ss") + " ----" + System.lineSeparator()
                    + sw + System.lineSeparator();
            Files.writeString(path, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
            // ログ出力の失敗は無視
        }
    }

    /**
     * ログイン画面とメイン画面のライフサイクルを管理する。
     *
     * どちらの画面を閉じてもアプリケーション全体が終了する。
     * ログアウトのときだけ、メイン画面を閉じてログイン画面に戻す。
     */
    static final class ShellContext {
        private final Session session;

        ShellContext(Session session) {
            this.session = session;
        }

        void start() {
            showLogin();
        }

        private void showLogin() {
            var login = new LoginForm(session);
            login.onFormClosed(() -> {
                if (login.getDialogResult() == DialogResult.OK) showMain();
                else shutdown();   // ログイン画面を閉じたらアプリを終了する
            });
            login.showWindow();
        }

        private void showMain() {
            var main = new MainForm(session);
            var switching = new boolean[1];
            main.onLogoutRequested(() -> {
                // ログアウト : メイン画面を閉じてログイン画面に戻す
                switching[0] = true;
                main.closeWindow();
            });
            main.onWindowClosed(() -> {
                if (switching[0]) showLogin();
                else shutdown();   // メイン画面を閉じたらアプリを終了する
            });
            main.setVisible(true);
        }

        /** 開いている画面をすべて閉じてアプリケーションを終了する。 */
        private void shutdown() {
            System.exit(0);
        }
    }
}
