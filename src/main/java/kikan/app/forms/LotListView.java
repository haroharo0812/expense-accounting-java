package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Lot;
import kikan.core.models.ManufacturingFilter;
import kikan.core.models.Product;

import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 製造ロット。ロットを発行し、材料の払出・工程の進行・完成入庫まで進める。
 */
public final class LotListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(130);
    private final ComboBox product = Ui.combo(240);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Lot> rows = new ArrayList<>();

    public LotListView(Session session) {
        super(session);
        var header = Ui.pageHeader("製造ロット",
                "ロット単位で製造を管理します。材料を払い出し、工程を進めるたびに原価が積み上がり、完成すると製品在庫に入ります。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "計画", "製造指示済", "仕掛", "半製品", "製品", "中止");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        Win.add(filter, status, x, 10); x += 142;

        Win.add(filter, Ui.caption("製品"), x, 14); x += 40;
        Win.add(filter, product, x, 10); x += 252;

        Win.add(filter, Ui.caption("製造予定日"), x, 14); x += 78;
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(3));
        Win.add(filter, to, x, 10); x += 142;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("LotNo", "ロット番号", 140),
                Ui.col("Product", "製品", 240),
                Ui.col("PlanDate", "製造予定日", 100),
                Ui.col("Planned", "計画数", 80, true),
                Ui.col("Completed", "完成数", 80, true),
                Ui.col("Process", "工程", 80, true),
                Ui.moneyCol("Material", "材料費", 110),
                Ui.moneyCol("Labor", "労務費", 110),
                Ui.moneyCol("Overhead", "製造経費", 110),
                Ui.moneyCol("Total", "原価合計", 118),
                Ui.moneyCol("Unit", "完成単価", 110),
                Ui.col("Status", "状態", 84));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) openDetail();
        });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("ロットを発行", 120);
        newBtn.addActionListener(e -> newLot());

        var openBtn = Ui.normalButton("開く", 80);
        openBtn.addActionListener(e -> openDetail());

        var releaseBtn = Ui.normalButton("製造指示", 100);
        releaseBtn.addActionListener(e -> release());

        var cancelBtn = Ui.normalButton("中止", 80);
        cancelBtn.addActionListener(e -> cancelLot());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, openBtn, releaseBtn, cancelBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(460).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.LotPlanned;
            case 2 -> Codes.LotReleased;
            case 3 -> Codes.LotWip;
            case 4 -> Codes.LotSemi;
            case 5 -> Codes.LotFinished;
            case 6 -> Codes.LotCanceled;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        if (product.itemCount() == 0) {
            product.addItems("すべて");
            for (var p : session.product.listProducts()) product.addItems(p);
            product.setSelectedIndex(0);
        }

        var f = new ManufacturingFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        f.status = selectedStatus();
        f.productCode = product.getSelectedItem() instanceof Product p ? p.productCode : null;
        rows = session.manufacturing.searchLots(f);

        grid.rows.clear();
        for (var lot : rows) {
            var full = session.manufacturing.getLot(lot.lotId);
            var progress = full != null ? full.processProgress() : "-";

            var i = grid.rows.add(
                    lot.lotNo, lot.productCode + " " + (lot.productName == null ? "" : lot.productName),
                    Fmt.d(lot.planDate, "yyyy/MM/dd"),
                    lot.plannedQty, lot.completedQty, progress,
                    lot.materialCost, lot.laborCost, lot.overheadCost, lot.totalCost, lot.unitCost,
                    lot.statusName());
            grid.rows.get(i).tag = lot.lotId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (lot.status) {
                case Codes.LotFinished -> Ui.Accent;
                case Codes.LotWip, Codes.LotSemi -> Ui.Warning;
                case Codes.LotCanceled -> Ui.TextSub;
                default -> Ui.TextMain;
            };
        }

        var running = rows.stream().filter(Lot::isRunning).toList();
        var finished = rows.stream().filter(Lot::isFinished).toList();
        summary.setText(rows.size() + " 件   仕掛 " + running.size() + " 件 / " + Fmt.n0(Dec.sum(running, r -> r.totalCost)) + " 円   "
                + "完成 " + finished.size() + " 件 / " + Fmt.n0(Dec.sum(finished, r -> r.totalCost)) + " 円");
    }

    private Lot selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象のロットを選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.lotId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newLot() {
        run(() -> {
            var f = new LotEditForm(session, null);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void openDetail() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var f = new LotEditForm(session, row.lotId);
            f.showDialog(this);
            reloadData();
        });
    }

    /** 「製造指示」(テストからも呼ぶ)。 */
    public void release() {
        var row = selected();
        if (row == null) return;

        if (!Ui.confirm(this, row.lotNo + " の製造指示を出します。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.releaseLot(session.currentUser(), row.lotId);
            reloadData();
        });
    }

    /** 「中止」(テストからも呼ぶ)。 */
    public void cancelLot() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.lotNo + " を中止します。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.cancelLot(session.currentUser(), row.lotId, "画面から中止");
            reloadData();
        });
    }

    /** 「削除」(テストからも呼ぶ)。 */
    public void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.lotNo + " を削除します。よろしいですか?")) return;

        run(() -> {
            session.manufacturing.deleteLot(session.currentUser(), row.lotId);
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "製造ロット_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView grid() {
        return grid;
    }

    /** 指定のロットの行を選ぶ (テスト用)。見つかれば true。 */
    public boolean selectLot(int lotId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == lotId) {
                grid.selectRow(r.index());
                return true;
            }
        }
        return false;
    }
}
