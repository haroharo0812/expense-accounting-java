package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.ReportLayoutEditor;

/**
 * 帳票レイアウトの設定 (メニューから開くほう)。
 * こちらは帳票を選べる。まとめて整えたいときに使う。
 */
public final class ReportLayoutView extends ViewBase {
    public ReportLayoutView(Session session) {
        super(session);
        var header = Ui.pageHeader("帳票レイアウト設定",
                "帳票ごとに、出す列・順序・幅・寄せ・書式と、用紙や余白を決めます。"
                + "ここで決めた形が、Excel 出力と印刷の両方に効きます。");

        add(new ReportLayoutEditor(session));
        add(header);
    }
}
