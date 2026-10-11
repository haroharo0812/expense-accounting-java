package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ProductionPlan;

import javax.swing.JButton;
import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 基準生産計画 (MPS)。何をいつまでに何個作るかを決める。
 * 確定すると、所要量計算と設備負荷の計算にかけられる。
 */
public final class ProductionPlanView extends ViewBase {

    private final DataGridView list = Ui.grid();
    private final DataGridView lines = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<ProductionPlan> rows = new ArrayList<>();
    private ProductionPlan current;

    public ProductionPlanView(Session session) {
        super(session);
        var header = Ui.pageHeader("生産計画",
                "いつまでに何をいくつ作るかを決めます。確定すると所要量計算と設備負荷の計算にかけられます。");

        list.columns.addRange(
                Ui.col("No", "計画番号", 130),
                Ui.col("Title", "件名", 220),
                Ui.col("Dept", "部門", 110),
                Ui.col("Period", "期間", 190),
                Ui.col("Bucket", "粒度", 70),
                Ui.col("Status", "状態", 80),
                Ui.col("Qty", "計画数量", 100, true));
        list.onSelectionChanged(this::showDetail);
        list.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(false); });

        var left = Ui.card("生産計画");
        left.dock(Dock.LEFT);
        left.width(920);
        left.add(list);

        lines.columns.addRange(
                Ui.col("Product", "品目", 130),
                Ui.col("Name", "品名", 220),
                Ui.col("Due", "完成希望日", 110),
                Ui.col("Qty", "計画数量", 100, true),
                Ui.col("Unit", "単位", 60),
                Ui.col("Type", "需要", 80),
                Ui.col("Released", "手配済", 100, true),
                Ui.col("Remain", "残り", 90, true));

        var right = Ui.card("明細");
        right.dock(Dock.FILL);
        right.add(lines);

        // Java 版: 窓が狭いときは左の一覧を縮めて、右の明細が潰れないようにする (広いときは C# と同じ 920)
        add(G5bLayout.row(right, left, 920, 330));
        add(buildBottom());
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);
        var l = Ui.caption("状態");
        Win.add(panel, l, 0, 14);

        status.addItems("すべて", "作成中", "確定", "完了");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        Win.add(panel, status, 40, 10);
        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var add = Ui.primaryButton("新規作成", 100);
        add.addActionListener(e -> edit(true));

        var edit = Ui.normalButton("編集", 90);
        edit.addActionListener(e -> edit(false));

        var fix = Ui.normalButton("確定", 90);
        fix.addActionListener(e -> fix());

        var load = Ui.normalButton("設備負荷を計算", 130);
        load.addActionListener(e -> calcLoad());

        var del = Ui.dangerButton("削除", 90);
        del.addActionListener(e -> delete());

        var x = 0;
        for (var b : new JButton[] {add, edit, fix, load, del}) {
            Win.add(bottom, b, x, 6);
            x += Win.widthOf(b) + 8;
        }

        Win.add(bottom, summary, x + 12, 14);
        return bottom;
    }

    @Override
    public void reloadData() {
        Integer keep = current == null ? null : current.planId;

        String st = switch (status.getSelectedIndex()) {
            case 1 -> Codes.PlanDraft;
            case 2 -> Codes.PlanFixed;
            case 3 -> Codes.PlanClosed;
            default -> null;
        };

        rows = session.production.listPlans(st);
        list.rows.clear();

        for (var p : rows) {
            var i = Ui.addRow(list, p.planNo, p.title, p.deptName != null ? p.deptName : p.deptCode,
                    p.periodText(), p.bucketName(), p.statusName(), "");
            list.rows.get(i).tag = p.planId;

            list.rows.get(i).cells("Status").style().foreColor = switch (p.status) {
                case Codes.PlanFixed -> Ui.Accent;
                case Codes.PlanClosed -> Ui.TextSub;
                default -> Ui.TextMain;
            };
        }

        if (keep != null) {
            for (var row : list.rows) {
                if (row.tag instanceof Integer t && t.intValue() == keep) {
                    row.setSelected(true);
                    break;
                }
            }
        } else if (list.rows.count() > 0) {
            list.rows.get(0).setSelected(true);
        }

        showDetail();
        summary.setText("生産計画 " + rows.size() + " 件");
    }

    private void showDetail() {
        current = list.currentTag() instanceof Integer id ? session.production.getPlan(id) : null;
        lines.rows.clear();
        if (current == null) return;
        var p = current;

        for (var l : p.lines) {
            var i = Ui.addRow(lines, l.productCode, l.productName != null ? l.productName : "",
                    Fmt.d(l.dueDate, "yyyy/MM/dd"), Fmt.n0(l.planQty), l.unitName != null ? l.unitName : "",
                    l.demandTypeName(), Fmt.n0(l.releasedQty), Fmt.n0(l.remainingQty()));

            if (l.isFullyReleased()) lines.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
            if (l.dueDate.isBefore(LocalDate.now()) && !l.isFullyReleased())
                lines.rows.get(i).cells("Due").style().foreColor = Ui.Danger;
        }

        for (var row : list.rows) {
            if (row.tag instanceof Integer t && t.intValue() == p.planId)
                row.cells("Qty").setValue(Fmt.n0(p.totalQty()));
        }
    }

    private void edit(boolean isNew) {
        ProductionPlan target;
        if (isNew) {
            target = new ProductionPlan();
            target.deptCode = session.currentUser().deptCode;
            target.title = Fmt.d(LocalDate.now(), "yyyy年M月") + " 生産計画";
            target.planFrom = LocalDate.now();
            target.planTo = LocalDate.now().plusDays(60);
        } else {
            if (current == null) {
                Ui.warn(this, "生産計画を選んでください。");
                return;
            }
            target = current;
        }

        var f = new ProductionPlanEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void fix() {
        if (current == null) {
            Ui.warn(this, "生産計画を選んでください。");
            return;
        }
        var p = current;
        if (!Ui.confirm(this, p.planNo + " を確定します。確定すると所要量計算にかけられます。")) return;

        if (tryRun(() -> session.production.fixPlan(session.currentUser(), p.planId))) reloadData();
    }

    private void calcLoad() {
        if (current == null) {
            Ui.warn(this, "生産計画を選んでください。");
            return;
        }
        var p = current;

        var n = new int[1];
        if (tryRun(() -> n[0] = session.production.calculateLoad(session.currentUser(), p.planId))) {
            Ui.info(this, "作業区ごとの負荷を " + n[0] + " 行に展開しました。\n「設備負荷」の画面で確認してください。");
        }
    }

    private void delete() {
        if (current == null) return;
        var p = current;
        if (!Ui.confirm(this, p.planNo + " を削除します。")) return;

        if (tryRun(() -> session.production.deletePlan(session.currentUser(), p.planId))) {
            current = null;
            reloadData();
        }
    }
}
