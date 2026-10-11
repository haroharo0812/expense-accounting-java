package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ProductCostApply;
import kikan.core.models.ProductCostCandidate;
import kikan.core.services.BusinessException;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 製造ロットの原価を、商品の標準原価へ引き継ぐ。
 *
 * 完成したロットには実際にかかった原価が付いている。
 * それを商品の原価に反映しないと、店で売ったときの粗利が
 * いつまでも標準原価のまま計算され、実際とずれ続ける。
 *
 * 引き継ぎ方は 2 つ。
 *   直近ロット : いちばん新しいロットの単価をそのまま使う (材料費の動きに追いつく)
 *   加重平均   : 完成したロット全体の平均を使う (1 本の特異なロットに振り回されない)
 * どちらが正しいということはないので、選べるようにしてある。
 */
public final class ProductCostForm extends FormBase {

    private final Session session;

    private final ComboBox method = Ui.combo(160);
    private final DataGridView candidates = Ui.grid();
    private final DataGridView history = Ui.grid();
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<ProductCostCandidate> list = new ArrayList<>();
    private boolean applied;

    private record MethodItem(String value, String label) { }

    private static final MethodItem[] Methods = {
            new MethodItem(Codes.CostMethodLatest, "直近ロット"),
            new MethodItem(Codes.CostMethodAverage, "加重平均"),
    };

    public ProductCostForm(Session session) {
        this.session = session;

        Win.dock(note, Dock.TOP);
        Win.height(note, 32);
        Win.padding(note, 2, 6, 2, 0);
        note.setVerticalAlignment(JLabel.TOP);

        setText("製造原価を商品原価へ反映");
        size(1080, 640);
        minimumSize(900, 560);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(buildBar());
        add(Ui.pageHeader("製造原価を商品原価へ反映",
                "完成したロットの単価を、商品の標準原価として引き継ぎます。差が無い商品は出ません。"));

        loadData();
    }

    private WPanel buildBar() {
        var bar = new WPanel().dock(Dock.TOP).height(46).back(Color.WHITE).padding(14, 8, 14, 0);

        for (var m : Methods) method.addItems(m.label());
        var current = session.spa.costMethod();
        var idx = -1;
        for (int i = 0; i < Methods.length; i++) if (Methods[i].value().equals(current)) { idx = i; break; }
        method.setSelectedIndex(Math.max(0, idx));
        method.onSelectedIndexChanged(this::loadData);

        var caption = Ui.label("引き継ぎ方", Ui.FontBase, Ui.TextSub);
        Win.margin(caption, 0, 8, 4, 0);

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Color.WHITE);
        flow.addAll(caption, method);
        bar.add(flow);

        return bar;
    }

    private JComponent buildBody() {
        candidates.columns.addRange(
                Ui.col("Code", "商品コード", 110),
                Ui.col("Name", "商品名", 240),
                Ui.col("Lots", "完成ロット", 90, true, "#,##0"),
                Ui.col("Qty", "完成数", 100, true, "#,##0.###"),
                Ui.col("Before", "いまの原価", 110, true, "#,##0.00"),
                Ui.col("After", "引き継ぎ後", 110, true, "#,##0.00"),
                Ui.col("Diff", "差", 110, true, "#,##0.00"),
                Ui.col("Rate", "変化率", 80, true),
                Ui.col("Lot", "直近ロット", 130),
                Ui.col("Finish", "完成日", 100));
        candidates.onCellDoubleClick(e -> { if (e.rowIndex >= 0) apply(); });

        var candidateCard = Ui.card("引き継げる商品 (行を選んで [反映する])");
        candidateCard.dock(Dock.FILL);
        candidateCard.add(candidates);
        candidateCard.add(note);

        history.columns.addRange(
                Ui.col("At", "反映日時", 140),
                Ui.col("Name", "商品", 240),
                Ui.col("Before", "前の原価", 110, true, "#,##0.00"),
                Ui.col("After", "後の原価", 110, true, "#,##0.00"),
                Ui.col("Rate", "変化率", 80, true),
                Ui.col("Method", "引き継ぎ方", 110),
                Ui.col("Lot", "もとのロット", 130),
                Ui.col("User", "実施者", 110));

        var historyCard = Ui.card("これまでの反映");
        historyCard.dock(Dock.BOTTOM);
        historyCard.height(220);
        historyCard.add(history);

        var body = new WPanel().dock(Dock.FILL).back(Ui.Surface);
        body.add(candidateCard);
        body.add(historyCard);
        return body;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var applyButton = Ui.primaryButton("反映する", 110);
        applyButton.addActionListener(e -> apply());

        var all = Ui.normalButton("すべて反映", 120);
        all.addActionListener(e -> applyAll());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(applied ? DialogResult.OK : DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(applyButton, all, close);
        bottom.add(flow);

        return bottom;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private String method() {
        return Methods[Math.max(0, method.getSelectedIndex())].value();
    }

    private void loadData() {
        var m = method();

        try {
            Ui.busy(this, () -> list = session.spa.listCostCandidates(m));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        candidates.rows.clear();
        for (var c : list) {
            var after = c.newCostFor(m);
            var diff = c.diffFor(m);
            var rate = c.standardCost.signum() == 0 ? BigDecimal.ZERO
                    : Dec.round(Dec.div(diff.multiply(Dec.HUNDRED), c.standardCost), 1);

            var index = Ui.addRow(candidates,
                    c.productCode, c.productName, c.lotCount, c.completedQty,
                    c.standardCost, after, diff,
                    c.standardCost.signum() == 0 ? "-" : Fmt.n(rate, "0.0") + "%",
                    c.latestLotNo != null ? c.latestLotNo : "",
                    c.latestFinishDate == null ? "" : Fmt.d(c.latestFinishDate, "yyyy/MM/dd"));

            // 原価が上がる (粗利が減る) 行は目立たせる
            if (diff.signum() > 0) candidates.rows.get(index).cells("Diff").style().foreColor = Ui.Danger;
        }

        note.setText(list.isEmpty()
                ? "引き継ぐものはありません。完成したロットが無いか、既に同じ原価になっています。"
                : list.size() + " 件の商品で、いまの標準原価と完成ロットの単価が違います。");

        loadHistory();
    }

    private void loadHistory() {
        history.rows.clear();

        List<ProductCostApply>[] rows = new List[] {new ArrayList<ProductCostApply>()};
        try {
            Ui.busy(this, () -> rows[0] = session.spa.listCostHistory());
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        for (var h : rows[0]) {
            Ui.addRow(history,
                    Fmt.d(h.appliedAt, "yyyy/MM/dd HH:mm"), h.productName != null ? h.productName : h.productCode,
                    h.beforeCost, h.afterCost,
                    h.beforeCost.signum() == 0 ? "-" : Fmt.n(h.diffRate(), "0.0") + "%",
                    h.methodName(), h.lotNo != null ? h.lotNo : "", h.appliedByName != null ? h.appliedByName : "");
        }
    }

    /*================================================================
     * 反映
     *==============================================================*/

    private void apply() {
        var row = candidates.getCurrentRow();
        var index = row == null ? -1 : row.index();
        if (index < 0 || index >= list.size()) {
            Ui.warn(this, "商品を選んでください。");
            return;
        }

        var c = list.get(index);
        var m = method();

        if (!Ui.confirm(this,
                c.productName + " の標準原価を " + Fmt.n2(c.standardCost) + " → " + Fmt.n2(c.newCostFor(m)) + " に変えます。よろしいですか。"))
            return;

        try {
            Ui.busy(this, () -> session.spa.applyCost(session.currentUser(), c.productCode, m));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        applied = true;
        loadData();
    }

    private void applyAll() {
        if (list.isEmpty()) {
            Ui.warn(this, "引き継ぐものがありません。");
            return;
        }

        var m = method();
        if (!Ui.confirm(this, list.size() + " 件すべての標準原価を、" + Codes.costMethodName(m) + " で書き換えます。よろしいですか。"))
            return;

        var failed = new ArrayList<String>();

        try {
            Ui.busy(this, () -> {
                for (var c : new ArrayList<>(list)) {
                    try {
                        session.spa.applyCost(session.currentUser(), c.productCode, m);
                    } catch (BusinessException ex) {
                        // 1 件で止めると、どこまで済んだのか分からなくなる。
                        // 続けて、最後にまとめて知らせる
                        failed.add(c.productName + " : " + ex.getMessage());
                    }
                }
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        applied = true;

        if (!failed.isEmpty())
            Ui.warn(this, "反映できなかったものがあります。\n\n" + String.join("\n", failed));

        loadData();
    }
}
