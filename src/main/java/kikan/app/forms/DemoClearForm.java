package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.DemoState;

import javax.swing.JButton;
import javax.swing.JCheckBox;

/**
 * 伝票データを消す前の確認。
 *
 * 決められた語を入力させる。
 * 「はい / いいえ」だけだと、押し慣れた人ほど中身を読まずに押す。
 */
public final class DemoClearForm extends FormBase {
    private final TextBox input = Ui.text(200);
    private final JButton ok;
    private final String keyword;
    private final JCheckBox audit = new JCheckBox("監査ログも消す (通常は残します)");

    public String confirmation() {
        return input.getText();
    }

    public boolean clearAuditLog() {
        return audit.isSelected();
    }

    public DemoClearForm(DemoState state, String keyword) {
        this.keyword = keyword;

        setText("伝票データを消す");
        size(720, 520);
        minimumSize(680, 480);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        sizable(false);

        audit.setFont(Ui.FontBase);
        audit.setOpaque(false);

        var grid = Ui.grid();
        Win.dock(grid, Dock.FILL);
        grid.columns.addRange(
                Ui.col("Feature", "機能", 220),
                Ui.col("Table", "テーブル", 190),
                Ui.col("Rows", "消える行数", 110, true, "#,##0"));

        for (var c : state.counts) {
            if (c.rowCount > 0) Ui.addRow(grid, c.featureName, c.tableName, c.rowCount);
        }
        grid.refresh();

        var card = Ui.card("これから消えるもの");
        Win.dock(card, Dock.FILL);
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(130).back(Ui.Surface).padding(0, 10, 0, 0);

        var message = Ui.multiline("伝票データ " + Fmt.n0(state.transactionRows) + " 行を消します。元に戻すことはできません。\n"
                + "続ける場合は、下の欄に「" + keyword + "」と入力してください。", Ui.FontBase, Ui.Danger, 0);
        Win.dock(message, Dock.TOP);
        Win.height(message, 44);

        ok = Ui.dangerButton("消す", 100);
        ok.setEnabled(false);
        ok.addActionListener(e -> setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("やめる", 90);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        input.onTextChanged(() -> ok.setEnabled(input.getText().strip().equals(this.keyword)));

        var flow = new FlowPanel().dock(Dock.BOTTOM).wrap(false).back(Ui.Surface);
        flow.addAll(input, ok, cancel);

        bottom.add(flow);
        /* C# 版の不具合を修正: C# 版は位置を指定しておらず (0,0) で上の文に重なっていた。文の下に置く */
        Win.add(bottom, audit, 0, 58);
        bottom.add(message);

        add(card);
        add(bottom);
        add(Ui.pageHeader("伝票データを消す",
                "マスタ (科目・部門・取引先・商品・利用者) は消しません。"));
    }

    /*--- テストから使う ---*/

    public TextBox inputBox() { return input; }

    public JCheckBox auditBox() { return audit; }

    public JButton okButton() { return ok; }
}
