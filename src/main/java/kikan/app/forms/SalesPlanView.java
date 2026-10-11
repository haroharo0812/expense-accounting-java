package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.SalesPlan;
import kikan.core.models.SalesPlanNetLine;

import javax.swing.JLabel;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;

/**
 * 販売計画。
 *
 * 店舗 × 商品 × 月で「いくつ売るつもりか」を立て、
 * そこから<b>いくつ作ればよいか</b>を出して生産計画へ渡す。
 *
 * 計画数をそのまま作ると作りすぎになる。
 * いま持っている在庫 (本部と店舗の合計) を引き、
 * 安全在庫を足したものが正味の所要量になる。
 * その内訳を画面に出さないと、なぜその数なのかが誰にも分からない。
 */
public final class SalesPlanView extends ViewBase {

    private final DataGridView plans = Ui.grid();
    private final DataGridView lines = Ui.grid();
    private final DataGridView net = Ui.grid();

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel netNote = Ui.label("", Ui.FontSub, Ui.TextSub);

    private WPanel planCard;
    private WPanel netCard;

    private List<SalesPlan> planList = new ArrayList<>();
    private SalesPlan current;

    public SalesPlanView(Session session) {
        super(session);
        var header = Ui.pageHeader("販売計画",
                "店舗 × 商品 × 月の販売計画を立てます。"
                        + "[生産計画へ展開] を押すと、在庫を差し引いた正味の所要量で生産計画を作ります。");

        /*--- 操作 ---*/
        var add = Ui.primaryButton("新規作成", 110);
        add.addActionListener(e -> edit(null));

        var edit = Ui.normalButton("編集", 90);
        edit.addActionListener(e -> edit(current == null ? null : current.planId));

        var fix = Ui.normalButton("確定", 90);
        fix.addActionListener(e -> fix());

        var release = Ui.primaryButton("生産計画へ展開", 150);
        release.addActionListener(e -> release());

        var delete = Ui.dangerButton("削除", 90);
        delete.addActionListener(e -> delete());

        var reload = Ui.normalButton("最新にする", 110);
        reload.addActionListener(e -> reloadData());

        // Java 版: 集計もボタン列の続きに並べ、幅が足りなければ次の行へ折り返す (C# は右端に重ねていた)
        var bar = G5bLayout.wrapBar().dock(Dock.TOP).back(Color.WHITE).padding(0, 8, 0, 4);
        Win.margin(summary, 12, 12, 4, 0);
        bar.addAll(add, edit, fix, release, delete, reload, summary);

        /*--- 計画の一覧 ---*/
        plans.columns.addRange(
                Ui.col("No", "計画番号", 130),
                Ui.col("Title", "名称", 240),
                Ui.col("From", "開始", 100),
                Ui.col("To", "終了", 100),
                Ui.col("Status", "状態", 80),
                Ui.col("Lines", "明細", 70, true, "#,##0"),
                Ui.col("Qty", "計画数", 100, true, "#,##0.###"),
                Ui.moneyCol("Amount", "計画金額", 130),
                Ui.col("Mps", "展開先の生産計画", 160),
                Ui.col("Created", "作成者", 110));
        plans.onSelectionChanged(this::showSelected);

        planCard = Ui.card("販売計画");
        planCard.dock(Dock.TOP);
        planCard.height(240);
        planCard.add(plans);

        /*--- 明細 ---*/
        lines.columns.addRange(
                Ui.col("No", "行", 50, true),
                Ui.col("Store", "店舗", 160),
                Ui.col("Code", "商品コード", 110),
                Ui.col("Name", "商品名", 240),
                Ui.col("Month", "対象月", 90),
                Ui.col("Qty", "計画数", 100, true, "#,##0.###"),
                Ui.col("Price", "計画売価", 110, true, "#,##0"),
                Ui.moneyCol("Amount", "計画金額", 130),
                Ui.col("Released", "展開数", 100, true, "#,##0.###"),
                Ui.col("Remarks", "備考", 220));

        var lineCard = Ui.card("明細 (店舗 × 商品 × 月)");
        lineCard.dock(Dock.FILL);
        lineCard.add(lines);

        /*--- 正味所要量 ---*/
        net.columns.addRange(
                Ui.col("Code", "商品コード", 110),
                Ui.col("Name", "商品名", 220),
                Ui.col("Month", "対象月", 90),
                Ui.col("Plan", "計画数", 100, true, "#,##0.###"),
                Ui.col("Warehouse", "本部在庫", 100, true, "#,##0.###"),
                Ui.col("Store", "店舗在庫", 100, true, "#,##0.###"),
                Ui.col("Safety", "安全在庫", 100, true, "#,##0.###"),
                Ui.col("Lot", "ロット単位", 100, true, "#,##0.###"),
                Ui.col("Net", "作る数", 100, true, "#,##0.###"),
                Ui.col("Reason", "計算の内訳", 320));

        netCard = Ui.card("正味所要量 (この数で生産計画を作ります)");
        netCard.dock(Dock.BOTTOM);
        netCard.height(240);
        Win.dock(netNote, Dock.BOTTOM);
        netCard.add(net);
        netCard.add(netNote);

        add(lineCard);
        add(netCard);
        add(planCard);
        add(bar);
        add(header);
    }


    /** Java 版: 窓が低いときは、上下のカードを縮めて真ん中の表が見えるようにする (高いときは C# と同じ高さ)。 */
    @Override
    public void doLayout() {
        G5bLayout.fitHeights(this, 140, new javax.swing.JComponent[] {planCard, netCard}, new int[] {240, 240});
        super.doLayout();
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> planList = session.spa.listPlans());

        plans.rows.clear();
        for (var p : planList) {
            var l = session.spa.listPlanLines(p.planId);
            p.lines = l;

            Ui.addRow(plans,
                    p.planNo, p.title, Fmt.d(p.planFrom, "yyyy/MM/dd"), Fmt.d(p.planTo, "yyyy/MM/dd"),
                    p.statusName(), l.size(), p.totalQty(), p.totalAmount(),
                    p.productionPlanNo != null ? p.productionPlanNo : "", p.createdByName != null ? p.createdByName : "");
        }

        summary.setText("計画 " + planList.size() + " 本 ／ 確定 "
                + planList.stream().filter(p -> Codes.PlanFixed.equals(p.status)).count() + " 本"
                + " ／ 展開済 " + planList.stream().filter(SalesPlan::isReleased).count() + " 本");

        if (!planList.isEmpty()) plans.rows.get(0).setSelected(true);
        showSelected();
    }

    private void showSelected() {
        var row = plans.getCurrentRow();
        var index = row == null ? -1 : row.index();
        current = index >= 0 && index < planList.size() ? planList.get(index) : null;

        lines.rows.clear();
        net.rows.clear();
        netNote.setText("");

        if (current == null) return;

        for (var l : current.lines) {
            Ui.addRow(lines,
                    l.lineNo, l.storeLabel(), l.productCode, l.productName != null ? l.productName : "", l.targetMonth,
                    l.planQty, l.planPrice, l.planAmount, l.releasedQty, l.remarks != null ? l.remarks : "");
        }

        showNet();
    }

    private void showNet() {
        if (current == null) return;
        var plan = current;

        List<SalesPlanNetLine>[] holder = new List[] {new ArrayList<SalesPlanNetLine>()};
        run(() -> holder[0] = session.spa.calculateNet(plan.planId));
        var list = holder[0];

        for (var n : list) {
            var index = Ui.addRow(net,
                    n.productCode, n.productName != null ? n.productName : "", n.targetMonth,
                    n.planQty, n.warehouseQty, n.storeQty, n.safetyStock, n.lotSize, n.netQty, n.reason());

            // 作らなくてよい行は薄く出す。押し間違いで作ってしまうのを防ぐ
            if (n.isCovered()) net.rows.get(index).defaultCellStyle.foreColor = Ui.TextSub;
        }

        var make = list.stream().filter(n -> !n.isCovered()).count();
        netNote.setText(session.spa.useSafetyStock()
                ? "作る行 " + make + " / 全 " + list.size() + " 行。安全在庫を上乗せしています (設定 SPA_PLAN_USE_SAFETY)。"
                : "作る行 " + make + " / 全 " + list.size() + " 行。安全在庫は上乗せしていません。");
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void edit(Integer planId) {
        SalesPlanEditForm form;
        try {
            form = new SalesPlanEditForm(session, planId);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void fix() {
        if (current == null) {
            Ui.warn(this, "計画を選んでください。");
            return;
        }
        var p = current;
        if (!Ui.confirm(this, p.planNo + " を確定しますか。確定すると明細は変更できません。")) return;

        if (tryRun(() -> session.spa.fixPlan(session.currentUser(), p.planId))) reloadData();
    }

    private void release() {
        if (current == null) {
            Ui.warn(this, "計画を選んでください。");
            return;
        }

        var form = new SalesPlanReleaseForm(session, current);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void delete() {
        if (current == null) {
            Ui.warn(this, "計画を選んでください。");
            return;
        }
        var p = current;
        if (!Ui.confirm(this, p.planNo + " を削除しますか。")) return;

        if (tryRun(() -> session.spa.deletePlan(session.currentUser(), p.planId))) reloadData();
    }
}
