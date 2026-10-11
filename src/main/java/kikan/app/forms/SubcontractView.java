package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.SubcontractFilter;
import kikan.core.models.SubcontractOrder;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 外注加工 (委託生産)。委託先へ加工を頼み、必要なら材料を支給する。
 *
 * <pre>
 *   無償支給 : 材料の所有権は自社のまま。加工賃だけを払う
 *   有償支給 : 材料を売り、加工後に加工賃を上乗せして買い戻す
 *   支給なし : 材料も委託先が手配する
 * </pre>
 */
public final class SubcontractView extends ViewBase {

    private final DataGridView grid = Ui.grid();
    private final DataGridView lines = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final JCheckBox overdueOnly = new JCheckBox("納期切れだけ");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<SubcontractOrder> rows = new ArrayList<>();
    private SubcontractOrder current;

    public SubcontractView(Session session) {
        super(session);
        overdueOnly.setFont(Ui.FontBase);
        overdueOnly.setOpaque(false);

        var header = Ui.pageHeader("外注加工",
                "委託先へ加工を依頼し、材料の支給と受入を管理します。有償支給と無償支給のどちらにも対応します。");

        grid.columns.addRange(
                Ui.col("No", "外注番号", 130),
                Ui.col("Partner", "委託先", 180),
                Ui.col("Workcenter", "作業区", 130),
                Ui.col("Product", "品目", 200),
                Ui.col("Process", "工程", 120),
                Ui.col("Lot", "ロット", 120),
                Ui.col("Qty", "委託数", 90, true),
                Ui.col("Received", "受入", 90, true),
                Ui.col("Defect", "不良", 80, true),
                Ui.col("Supply", "支給", 90),
                Ui.moneyCol("Fee", "加工賃", 120),
                Ui.col("Order", "委託日", 100),
                Ui.col("Due", "納期", 100),
                Ui.col("Status", "状態", 80));
        grid.onSelectionChanged(this::showDetail);
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(false); });

        var card = Ui.card("外注加工");
        card.dock(Dock.FILL);
        card.add(grid);

        lines.columns.addRange(
                Ui.col("Product", "支給する材料", 150),
                Ui.col("Name", "品名", 240),
                Ui.col("Qty", "支給数量", 100, true),
                Ui.col("Unit", "単位", 60),
                Ui.moneyCol("Price", "単価", 110),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Supplied", "支給日", 100));

        var lineCard = Ui.card("支給明細");
        lineCard.dock(Dock.BOTTOM);
        lineCard.height(200);
        lineCard.add(lines);

        add(card);
        add(buildBottom());
        add(lineCard);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var l = Ui.caption("状態");
        Win.add(panel, l, 0, 14);

        status.addItems("すべて", "作成中", "発注済", "支給済", "受入済", "完了", "取消");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        Win.add(panel, status, 40, 10);

        overdueOnly.addItemListener(e -> reloadData());
        Win.add(panel, overdueOnly, 180, 14);

        return panel;
    }

    private kikan.app.win.FlowPanel buildBottom() {
        // Java 版: 最小幅で集計が右端から切れないよう、ボタンと集計を折り返す列にした (並びは C# と同じ)
        var bottom = G5bLayout.wrapBar().dock(Dock.BOTTOM).back(Ui.Surface).padding(0, 7, 0, 3);

        var add = Ui.primaryButton("新規作成", 100);
        add.addActionListener(e -> edit(true));

        var edit = Ui.normalButton("編集", 90);
        edit.addActionListener(e -> edit(false));

        var place = Ui.normalButton("発注", 90);
        place.addActionListener(e -> place());

        var supply = Ui.normalButton("材料を支給", 110);
        supply.addActionListener(e -> supply());

        var receive = Ui.primaryButton("受入", 90);
        receive.addActionListener(e -> receive());

        var cancel = Ui.dangerButton("取消", 90);
        cancel.addActionListener(e -> cancel());

        for (var b : new JButton[] {add, edit, place, supply, receive, cancel}) {
            Win.margin(b, 0, 3, 8, 3);
            bottom.add(b);
        }

        Win.margin(summary, 12, 11, 0, 3);
        bottom.add(summary);
        return bottom;
    }

    @Override
    public void reloadData() {
        Integer keep = current == null ? null : current.subcontractId;

        var filter = new SubcontractFilter();
        filter.status = switch (status.getSelectedIndex()) {
            case 1 -> Codes.SbcDraft;
            case 2 -> Codes.SbcOrdered;
            case 3 -> Codes.SbcSupplied;
            case 4 -> Codes.SbcReceived;
            case 5 -> Codes.SbcClosed;
            case 6 -> Codes.SbcCanceled;
            default -> null;
        };
        filter.overdueOnly = overdueOnly.isSelected();

        rows = session.production.searchSubcontracts(filter);
        grid.rows.clear();

        for (var s : rows) {
            var i = Ui.addRow(grid, s.subcontractNo, nz(s.partnerName), nz(s.workcenterName),
                    s.productName != null ? s.productName : s.productCode, nz(s.processName), nz(s.lotNo),
                    Fmt.n0(s.orderQty), Fmt.n0(s.receivedQty), Fmt.n0(s.defectQty),
                    s.supplyTypeName(), s.processingFee,
                    Fmt.d(s.orderDate, "yyyy/MM/dd"), s.dueDate == null ? "" : Fmt.d(s.dueDate, "yyyy/MM/dd"),
                    s.statusName());

            grid.rows.get(i).tag = s.subcontractId;

            if (s.isOverdue()) {
                grid.rows.get(i).cells("Due").style().foreColor = Ui.Danger;
                grid.rows.get(i).cells("Due").style().font = Ui.FontBold;
            }
            if (s.defectQty.signum() > 0) grid.rows.get(i).cells("Defect").style().foreColor = Ui.Warning;

            grid.rows.get(i).cells("Status").style().foreColor = switch (s.status) {
                case Codes.SbcReceived, Codes.SbcClosed -> Ui.Accent;
                case Codes.SbcCanceled -> Ui.TextSub;
                case Codes.SbcOrdered, Codes.SbcSupplied -> Ui.Primary;
                default -> Ui.TextMain;
            };
        }

        if (keep != null) {
            for (var row : grid.rows) {
                if (row.tag instanceof Integer t && t.intValue() == keep) {
                    row.setSelected(true);
                    break;
                }
            }
        } else if (grid.rows.count() > 0) {
            grid.rows.get(0).setSelected(true);
        }

        showDetail();

        var overdue = rows.stream().filter(SubcontractOrder::isOverdue).count();
        summary.setText(rows.size() + " 件 ／ 納期切れ " + overdue + " 件 ／ 加工賃の合計 "
                + Fmt.n0(Dec.sum(rows, s -> s.processingFee)) + " 円");
    }

    private void showDetail() {
        current = grid.currentTag() instanceof Integer id ? session.production.getSubcontract(id) : null;
        lines.rows.clear();
        if (current == null) return;

        for (var l : current.lines) {
            var i = Ui.addRow(lines, l.productCode, nz(l.productName),
                    Fmt.n0(l.supplyQty), nz(l.unitName), l.unitPrice, l.amount,
                    l.suppliedDate == null ? "" : Fmt.d(l.suppliedDate, "yyyy/MM/dd"));

            if (!l.isSupplied()) lines.rows.get(i).cells("Supplied").style().foreColor = Ui.Warning;
        }
    }

    private void edit(boolean isNew) {
        SubcontractOrder target;
        if (isNew) {
            target = new SubcontractOrder();
            target.deptCode = session.currentUser().deptCode;
            target.orderDate = LocalDate.now();
            target.dueDate = LocalDate.now().plusDays(14);
        } else {
            if (current == null) {
                Ui.warn(this, "外注加工を選んでください。");
                return;
            }
            target = current;
        }

        var f = new SubcontractEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void place() {
        if (current == null) {
            Ui.warn(this, "外注加工を選んでください。");
            return;
        }
        var s = current;
        if (!Ui.confirm(this, s.subcontractNo + " を " + nz(s.partnerName) + " へ発注します。")) return;

        if (tryRun(() -> session.production.placeSubcontract(session.currentUser(), s.subcontractId)))
            reloadData();
    }

    private void supply() {
        if (current == null) {
            Ui.warn(this, "外注加工を選んでください。");
            return;
        }
        var s = current;
        if (!s.canSupply()) {
            Ui.warn(this, "発注済みで、支給のあるものだけ支給できます。");
            return;
        }

        if (!Ui.confirm(this, s.subcontractNo + " の材料を支給します。\n"
                + "支給方式 : " + s.supplyTypeName() + "\n"
                + "自社の在庫からその数量が減ります。")) return;

        if (tryRun(() -> session.production.supply(session.currentUser(), s.subcontractId, LocalDate.now())))
            reloadData();
    }

    private void receive() {
        if (current == null) {
            Ui.warn(this, "外注加工を選んでください。");
            return;
        }
        var s = current;
        if (!s.canReceive()) {
            Ui.warn(this, "発注済みまたは支給済みのものだけ受け入れられます。");
            return;
        }

        var f = new SubcontractReceiveForm(s);
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.production.receiveSubcontract(
                session.currentUser(), s.subcontractId, f.receivedDate(), f.goodQty(), f.defectQty(), f.note()))) {
            reloadData();
        }
    }

    private void cancel() {
        if (current == null) {
            Ui.warn(this, "外注加工を選んでください。");
            return;
        }
        var s = current;

        var f = new CommentForm("外注加工の取消", "取消の理由を入力してください。", true, "取消");
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.production.cancelSubcontract(session.currentUser(), s.subcontractId, f.comment())))
            reloadData();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
