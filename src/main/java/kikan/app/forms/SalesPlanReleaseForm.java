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
import kikan.core.models.Department;
import kikan.core.models.SalesPlan;
import kikan.core.models.SalesPlanNetLine;
import kikan.core.models.SalesPlanReleaseResult;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

/**
 * 販売計画を生産計画へ展開する。
 *
 * 押す前に、作る数と<b>その数になった理由</b>を見せる。
 * 「計画 300 − 在庫 80 + 安全在庫 20」のように並べておかないと、
 * 出てきた数が正しいかどうかを誰も確かめられない。
 */
public final class SalesPlanReleaseForm extends FormBase {

    private final Session session;
    private final SalesPlan plan;

    private final ComboBox dept = Ui.combo(260);
    private final DataGridView net = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<Department> depts = new ArrayList<>();
    private List<SalesPlanNetLine> lines = new ArrayList<>();

    public SalesPlanReleaseForm(Session session, SalesPlan plan) {
        this.session = session;
        this.plan = plan;

        Win.dock(note, Dock.BOTTOM);
        Win.height(note, 34);
        Win.padding(note, 2, 6, 2, 0);
        note.setVerticalAlignment(JLabel.TOP);

        setText("生産計画へ展開");
        size(1080, 600);
        minimumSize(900, 520);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("生産計画へ展開",
                "在庫でまかなえる行は飛ばします。作る数はロットの単位へ切り上げます。"));

        loadMasters();
        calculate();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(68).back(Color.WHITE).padding(14, 10, 14, 10);
        top.border(Ui.Border);

        add(top, Ui.caption("販売計画"), 16, 14);
        add(top, Ui.value(plan.planNo + " " + plan.title), 100, 14);
        add(top, Ui.caption("作る部門"), 16, 40);
        add(top, dept, 100, 36);
        add(top, summary, 420, 40);

        return top;
    }

    private JComponent buildBody() {
        net.columns.addRange(
                Ui.col("Code", "商品コード", 110),
                Ui.col("Name", "商品名", 230),
                Ui.col("Month", "対象月", 90),
                Ui.col("Plan", "計画数", 100, true, "#,##0.###"),
                Ui.col("Warehouse", "本部在庫", 100, true, "#,##0.###"),
                Ui.col("Store", "店舗在庫", 100, true, "#,##0.###"),
                Ui.col("Safety", "安全在庫", 100, true, "#,##0.###"),
                Ui.col("Lot", "ロット単位", 100, true, "#,##0.###"),
                Ui.col("Net", "作る数", 100, true, "#,##0.###"),
                Ui.col("Reason", "計算の内訳", 300));

        var card = Ui.card("正味所要量");
        card.dock(Dock.FILL);
        card.add(net);
        card.add(note);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var run = Ui.primaryButton("生産計画を作る", 150);
        run.addActionListener(e -> release());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(run, cancel);
        bottom.add(flow);

        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 表示
     *==============================================================*/

    private void loadMasters() {
        depts = session.master.listDepartments();
        dept.clearItems();
        for (var d : depts) dept.addItems(d.deptCode + " " + d.deptName);
        if (!depts.isEmpty()) dept.setSelectedIndex(0);
    }

    private void calculate() {
        try {
            Ui.busy(this, () -> lines = session.spa.calculateNet(plan.planId));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        net.rows.clear();
        for (var n : lines) {
            var index = Ui.addRow(net,
                    n.productCode, n.productName != null ? n.productName : "", n.targetMonth,
                    n.planQty, n.warehouseQty, n.storeQty, n.safetyStock, n.lotSize, n.netQty, n.reason());

            if (n.isCovered()) net.rows.get(index).defaultCellStyle.foreColor = Ui.TextSub;
        }

        var make = lines.stream().filter(n -> !n.isCovered()).toList();
        summary.setText("作る行 " + make.size() + " 件 / 合計 " + Fmt.n0(Dec.sum(make, n -> n.netQty)) + " 個");

        var notFixed = !Codes.PlanFixed.equals(plan.status);
        note.setText(notFixed
                ? "この計画はまだ確定していません。確定してから展開してください。"
                : plan.isReleased()
                ? "この計画は既に生産計画 " + (plan.productionPlanNo == null ? "" : plan.productionPlanNo) + " へ展開済みです。"
                : "在庫でまかなえる行 (薄い文字) は生産計画に入りません。");
        note.setForeground(notFixed || plan.isReleased() ? Ui.Warning : Ui.TextSub);
    }

    /** 上に出している要約 (テスト用)。 */
    public String summaryText() {
        return summary.getText();
    }

    private void release() {
        if (dept.getSelectedIndex() < 0) {
            Ui.warn(this, "作る部門を選んでください。");
            return;
        }

        var make = lines.stream().filter(n -> !n.isCovered()).toList();
        if (!Ui.confirm(this, make.size() + " 行 (" + Fmt.n0(Dec.sum(make, n -> n.netQty)) + " 個) の生産計画を作ります。よろしいですか。"))
            return;

        var holder = new SalesPlanReleaseResult[1];
        var deptCode = depts.get(dept.getSelectedIndex()).deptCode;
        try {
            Ui.busy(this, () -> holder[0] = session.spa.releaseToProduction(
                    session.currentUser(), plan.planId, deptCode));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        var result = holder[0];
        Ui.info(this,
                "生産計画 " + result.productionPlanNo + " を作りました。\n"
                        + "作る行 " + result.createdLineCount() + " 件 / 在庫でまかなえた行 " + result.skippedLineCount() + " 件\n"
                        + "合計 " + Fmt.n0(result.totalQty()) + " 個\n\n"
                        + "作った生産計画は「生産計画」の画面で確認し、確定してください。");

        setDialogResult(DialogResult.OK);
    }
}
