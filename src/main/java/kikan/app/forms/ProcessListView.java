package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Process;
import kikan.core.models.Product;
import kikan.core.models.ProductProcess;

import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 工程マスタ。工程ごとの賃率・製造経費率と、製品ごとの標準工順を登録する。
 */
public final class ProcessListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView routeGrid = Ui.grid();
    private final ComboBox product = Ui.combo(300);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Process> rows = new ArrayList<>();

    public ProcessListView(Session session) {
        super(session);
        var header = Ui.pageHeader("工程マスタ",
                "製造の工程と、1 時間あたりの賃率・製造経費率を登録します。製品ごとの標準工順もここで設定します。");

        var card = Ui.card("工程");
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Code", "工程コード", 110),
                Ui.col("Name", "工程名", 200),
                Ui.col("Dept", "担当部門", 130),
                Ui.moneyCol("Rate", "賃率 (円/時)", 120),
                Ui.moneyCol("Overhead", "製造経費率 (円/時)", 140),
                Ui.moneyCol("Total", "合計 (円/時)", 120),
                Ui.col("Output", "完了時の状態", 110),
                Ui.col("Description", "説明", 280),
                Ui.col("Active", "状態", 64));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        var routeCard = Ui.card("製品ごとの標準工順");
        routeCard.dock(Dock.BOTTOM);
        routeCard.height(240);

        var routeHeader = new WPanel().dock(Dock.TOP).height(40).back(Color.WHITE);
        Win.add(routeHeader, Ui.caption("製品"), 8, 12);
        product.onSelectedIndexChanged(this::reloadRoute);
        Win.add(routeHeader, product, 50, 8);

        var saveRoute = Ui.normalButton("工順を保存", 120);
        saveRoute.addActionListener(e -> saveRoute());
        Win.add(routeHeader, saveRoute, 370, 7);

        var processCol = GridColumn.combo("Process", "工程", 200);

        routeGrid.columns.addRange(
                Ui.col("No", "順", 44, true),
                processCol,
                Ui.col("Hours", "標準時間 (1個あたり)", 150, true),
                Ui.col("Remarks", "備考", 300));
        routeGrid.columns.get("No").readOnly = true;
        routeGrid.setReadOnly(false);
        routeGrid.setAllowUserToAddRows(true);
        routeGrid.setAllowUserToDeleteRows(true);

        routeCard.add(routeGrid);
        routeCard.add(routeHeader);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("工程を登録", 110);
        newBtn.addActionListener(e -> newProcess());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, deleteBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(400).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(routeCard);
        add(header);
    }

    @Override
    public void reloadData() {
        rows = session.manufacturing.listProcesses(false);

        grid.rows.clear();
        for (var p : rows) {
            var i = grid.rows.add(
                    p.processCode, p.processName, p.deptName == null ? "" : p.deptName, p.hourlyRate, p.overheadRate,
                    p.totalRate(), p.outputStateName(), p.description == null ? "" : p.description, p.isActive ? "有効" : "無効");
            grid.rows.get(i).tag = p.processCode;

            if (!p.isActive) grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }

        if (product.itemCount() == 0) {
            for (var p : session.product.listProducts()) product.addItems(p);

            var items = new ArrayList<Object>();
            for (var p : rows.stream().filter(p -> p.isActive).toList())
                items.add(p.processCode + " " + p.processName);
            routeGrid.columns.get("Process").items(items);

            if (product.itemCount() > 0) product.setSelectedIndex(0);
        }

        var average = rows.isEmpty() ? BigDecimal.ZERO : Dec.div(Dec.sum(rows, Process::totalRate), rows.size());
        summary.setText(rows.size() + " 工程   平均加工費 " + Fmt.n0(average) + " 円/時");

        reloadRoute();
    }

    private void reloadRoute() {
        routeGrid.rows.clear();
        if (!(product.getSelectedItem() instanceof Product p)) return;

        for (var r : session.manufacturing.listProductProcesses(p.productCode)) {
            routeGrid.rows.add(r.lineNo, r.processCode + " " + r.processName,
                    r.standardHours, r.remarks == null ? "" : r.remarks);
        }
    }

    private Process selected() {
        if (!(grid.currentTag() instanceof String code)) {
            Ui.warn(this, "対象の工程を選択してください。");
            return null;
        }
        return rows.stream().filter(p -> Objects.equals(p.processCode, code)).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newProcess() {
        run(() -> {
            var f = new ProcessEditForm(session, new Process(), true);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var f = new ProcessEditForm(session, row, false);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.processCode + " " + row.processName + " を削除します。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.deleteProcess(session.currentUser(), row.processCode);
            reloadData();
        });
    }

    /** 「工順を保存」(テストからも呼ぶ)。 */
    public void saveRoute() {
        if (!(product.getSelectedItem() instanceof Product p)) {
            Ui.warn(this, "製品を選んでください。");
            return;
        }

        run(() -> {
            var list = new ArrayList<ProductProcess>();

            for (var r : routeGrid.rows) {
                if (r.isNewRow()) continue;

                var display = r.cells("Process").getValue() instanceof String s ? s : null;
                if (display == null || display.isBlank()) continue;

                var pp = new ProductProcess();
                pp.productCode = p.productCode;
                pp.processCode = display.split(" ", -1)[0];
                var hours = r.cells("Hours").getValue();
                pp.standardHours = parseDecimal(hours == null ? null : hours.toString());
                var rem = r.cells("Remarks").getValue();
                pp.remarks = rem == null || rem.toString().isBlank() ? null : rem.toString().strip();
                list.add(pp);
            }

            session.manufacturing.saveProductProcesses(session.currentUser(), p.productCode, list);
            reloadRoute();
            Ui.info(this, p.productName + " の標準工順を保存しました (" + list.size() + " 工程)。");
        });
    }

    private static BigDecimal parseDecimal(String s) {
        try {
            return new BigDecimal((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    public DataGridView grid() {
        return grid;
    }

    public DataGridView routeGrid() {
        return routeGrid;
    }

    public ComboBox productCombo() {
        return product;
    }
}
