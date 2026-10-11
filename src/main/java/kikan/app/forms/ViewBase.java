package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** メイン画面のコンテンツ領域に表示する画面の基底 (C# の ViewBase : UserControl)。 */
public abstract class ViewBase extends WPanel {

    protected final Session session;
    private final List<Consumer<String>> navigateRequested = new ArrayList<>();

    protected ViewBase(Session session) {
        this.session = session;
        dock(Dock.FILL);
        setBackground(Ui.Surface);
        padding(20, 16, 20, 16);
        setFont(Ui.FontBase);
    }

    /** C# の Session プロパティ (protected Session Session)。 */
    protected Session session() {
        return session;
    }

    /** 画面を開いたとき・再表示したときに呼ばれる。 */
    public void reloadData() { }

    /** 他の画面へ切り替える要求。MainForm が購読する。 */
    public void onNavigateRequested(Consumer<String> handler) {
        navigateRequested.add(handler);
    }

    protected void requestNavigate(String viewKey) {
        for (var h : List.copyOf(navigateRequested)) h.accept(viewKey);
    }

    /** 業務例外はメッセージのみ、想定外は詳細付きで表示する。 */
    protected void run(Runnable action) {
        try {
            Ui.busy(this, action);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 実行して成功したら true。 */
    protected boolean tryRun(Runnable action) {
        try {
            Ui.busy(this, action);
            return true;
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return false;
        }
    }
}
