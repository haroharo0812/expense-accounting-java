package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.ReportLayoutEditor;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.ReportCatalog;

/**
 * 帳票レイアウトの設定 (帳票の画面から開くほう)。
 * 開いた画面の帳票に固定して出すので、帳票の選択は動かせない。
 */
public final class ReportLayoutForm extends FormBase {
    private final ReportLayoutEditor editor;

    public ReportLayoutForm(Session session, String reportKey) {
        setText("帳票レイアウト設定 - " + ReportCatalog.nameOf(reportKey));
        minimumSize(1000, 620);
        size(1180, 700);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        padding(16, 12, 16, 12);

        editor = new ReportLayoutEditor(session, reportKey);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(44).back(Ui.Surface);
        var close = Ui.normalButton("閉じる", 100);
        Win.dock(close, Dock.RIGHT);
        close.addActionListener(e -> close());
        bottom.add(close);

        add(editor);
        add(bottom);

        cancelButton(close);
    }

    /** 中の編集部品 (テストから操作する)。 */
    public ReportLayoutEditor editor() {
        return editor;
    }
}
