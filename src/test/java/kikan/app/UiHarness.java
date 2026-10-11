package kikan.app;

import kikan.TestDb;
import kikan.app.forms.ViewBase;
import kikan.app.win.FormBase;
import kikan.core.data.AppSettings;

import javax.imageio.ImageIO;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 画面のテスト補助。テスト用 DB (本番の複製) につないだ Session で画面を実際に開き、
 * 例外・エラーメッセージが出ないことを確かめ、PNG に撮る (target/ui-shots/名前.png)。
 *
 * <pre>
 * var s = UiHarness.session("admin");
 * var errors = UiHarness.openView(s, () -> new ExpenseListView(s), "経費申請一覧");
 * assertEquals(List.of(), errors);
 * </pre>
 * メッセージ画面 (Ui.info / warn / showException …) は出さずに記録する (Ui.testMode)。
 */
public final class UiHarness {
    private UiHarness() { }

    public static final Path SHOTS = Path.of("target", "ui-shots");

    static {
        Ui.testMode = true;
        System.setProperty("kikan.test", "true");
    }

    /** テスト用 DB で、指定の利用者がログインした状態の Session (会社は親会社 C001 として扱う)。 */
    public static Session session(String loginId) {
        Ui.testMode = true;
        var settings = AppSettings.load().copy();
        settings.connectionString = TestDb.connectionString();
        // 統制 DB (グループ会社・分散処理) も複製を使う (本番の統制 DB に書き込まない)
        settings.controlDatabase = TestDb.controlDatabase();
        TestDb.database();
        var s = onEdt(() -> {
            Ui.installDefaults();
            return new Session(settings);
        });
        var company = s.companies.listCompanies(true).stream().filter(c -> c.isParent).findFirst().orElse(null);
        s.currentCompany = company;
        var user = s.master.listUsers(false).stream().filter(u -> u.loginId.equalsIgnoreCase(loginId)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("利用者がいません: " + loginId));
        s.setUser(user);
        return s;
    }

    /** EDT (画面のスレッド) で実行して結果を返す。例外はそのまま投げる。 */
    public static <T> T onEdt(Supplier<T> body) {
        if (SwingUtilities.isEventDispatchThread()) return body.get();
        var result = new AtomicReference<T>();
        var error = new AtomicReference<Throwable>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    result.set(body.get());
                } catch (Throwable t) {
                    error.set(t);
                }
            });
        } catch (Exception ex) {
            throw new RuntimeException(ex);
        }
        if (error.get() instanceof RuntimeException re) throw re;
        if (error.get() instanceof Error er) throw er;
        if (error.get() != null) throw new RuntimeException(error.get());
        return result.get();
    }

    public static void onEdt(Runnable body) {
        onEdt(() -> {
            body.run();
            return null;
        });
    }

    /**
     * メイン画面と同じ大きさの枠で画面を開き、reloadData を呼んで撮影する。
     * 戻り値は、その間に出たエラー (例外・エラーメッセージ)。空なら成功。
     */
    public static List<String> openView(Session session, Supplier<ViewBase> create, String shotName) {
        return openView(session, create, shotName, 1440, 860);
    }

    /** メイン画面が最小 (1180×720) のときの中の画面の大きさ。 */
    public static final int MIN_VIEW_WIDTH = 890;
    public static final int MIN_VIEW_HEIGHT = 610;

    /** 大きさを指定して開く (最小の窓で重なりが無いかを見るとき: MIN_VIEW_WIDTH, MIN_VIEW_HEIGHT)。 */
    public static List<String> openView(Session session, Supplier<ViewBase> create, String shotName, int width, int height) {
        Ui.testMessages.clear();
        var errors = new ArrayList<String>();
        onEdt(() -> {
            JFrame frame = null;
            try {
                var view = create.get();
                frame = new JFrame(shotName);
                frame.setUndecorated(true);
                frame.getContentPane().add(view);
                frame.setSize(width, height);
                frame.setLocation(-3000, 0);
                frame.setVisible(true);
                frame.validate();
                Ui.busy(view, view::reloadData);
                frame.validate();
                shoot(frame.getContentPane(), shotName);
            } catch (Throwable t) {
                errors.add("例外: " + t + "\n" + stack(t));
            } finally {
                if (frame != null) frame.dispose();
            }
        });
        collect(errors);
        return errors;
    }

    /**
     * ダイアログを (モードレスで) 開いて撮影し、閉じる。
     * 戻り値は、その間に出たエラー。
     */
    public static List<String> openDialog(Supplier<FormBase> create, String shotName) {
        return openDialog(create, f -> { }, shotName);
    }

    /** ダイアログを開いて、操作 (action) をしてから撮影し、閉じる。 */
    public static List<String> openDialog(Supplier<FormBase> create, java.util.function.Consumer<FormBase> action, String shotName) {
        Ui.testMessages.clear();
        var errors = new ArrayList<String>();
        onEdt(() -> {
            FormBase form = null;
            try {
                form = create.get();
                if (form.getWidth() == 0) form.pack();
                form.setLocation(-3000, 0);
                form.showModeless(null);
                form.setLocation(-3000, 0);
                form.validate();
                action.accept(form);
                form.validate();
                shoot(form.getContentPane(), shotName);
            } catch (Throwable t) {
                errors.add("例外: " + t + "\n" + stack(t));
            } finally {
                if (form != null) form.dispose();
            }
        });
        collect(errors);
        return errors;
    }

    /** 部品を PNG に撮る。 */
    public static Path shoot(Component c, String name) {
        try {
            Files.createDirectories(SHOTS);
            var size = c.getSize();
            if (size.width <= 0 || size.height <= 0) size = new Dimension(800, 600);
            var img = new BufferedImage(size.width, size.height, BufferedImage.TYPE_INT_RGB);
            var g = img.createGraphics();
            if (c instanceof JComponent j) j.paint(g);
            else c.paintAll(g);
            g.dispose();
            var path = SHOTS.resolve(safe(name) + ".png");
            ImageIO.write(img, "png", new File(path.toString()));
            return path;
        } catch (IOException ex) {
            throw new RuntimeException(ex);
        }
    }

    private static String safe(String name) {
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static void collect(List<String> errors) {
        synchronized (Ui.testMessages) {
            for (var m : Ui.testMessages) {
                if (m.startsWith("EXCEPTION|") || m.startsWith("ERROR|")) errors.add(m);
            }
        }
    }

    /** 記録したメッセージ (業務メッセージも含む)。 */
    public static List<String> messages() {
        synchronized (Ui.testMessages) {
            return List.copyOf(Ui.testMessages);
        }
    }

    private static String stack(Throwable t) {
        var sw = new java.io.StringWriter();
        t.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }

    /** 関数を EDT で回す (Function 版)。 */
    public static <A, R> R onEdt(Function<A, R> f, A arg) {
        return onEdt(() -> f.apply(arg));
    }
}
