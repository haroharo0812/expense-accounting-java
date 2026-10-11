package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.InventoryItem;
import kikan.core.models.ManufacturingFilter;

import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

/**
 * 在庫管理。材料・仕掛品・半製品・製品の在庫と入出庫の履歴を見る。
 * 棚卸の調整もこの画面から行う。
 */
public final class InventoryView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView moveGrid = Ui.grid();
    private final ComboBox state = Ui.combo(130);
    private final TextBox keyword = Ui.text(200);
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private List<InventoryItem> rows = new ArrayList<>();

    /**
     * テスト用 : 棚卸調整の画面を出す代わりに呼ぶ関数 (初期の実地数量, 初期の理由 → {実地数量, 理由})。
     * null を返すとキャンセル。
     */
    public static volatile BiFunction<String, String, String[]> testAdjust;

    public InventoryView(Session session) {
        super(session);
        var header = Ui.pageHeader("在庫管理",
                "商品と状態 (材料・仕掛品・半製品・製品) ごとの在庫です。評価は移動平均で、入出庫はすべて履歴に残ります。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        state.addItems("すべて", "材料", "仕掛品", "半製品", "製品");
        state.setSelectedIndex(0);
        state.onSelectedIndexChanged(this::reloadData);
        Win.add(filter, state, x, 10); x += 142;

        Win.add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("商品コード・商品名");
        keyword.onEnter(this::reloadData);
        Win.add(filter, keyword, x, 10); x += 212;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card("在庫");
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Code", "商品コード", 120),
                Ui.col("Name", "商品名", 280),
                Ui.col("State", "状態", 90),
                Ui.col("Qty", "数量", 100, true),
                Ui.col("Unit", "単位", 64),
                Ui.moneyCol("UnitCost", "移動平均単価", 130),
                Ui.moneyCol("Amount", "評価額", 140),
                Ui.col("Updated", "最終更新", 110));
        grid.onSelectionChanged(this::reloadMoves);
        card.add(grid);

        var moveCard = Ui.card("入出庫の履歴");
        moveCard.dock(Dock.BOTTOM);
        moveCard.height(220);
        moveGrid.columns.addRange(
                Ui.col("Date", "日付", 96),
                Ui.col("Type", "区分", 80),
                Ui.col("State", "状態", 84),
                Ui.col("Qty", "数量", 90, true),
                Ui.moneyCol("UnitCost", "単価", 110),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Balance", "残高", 90, true),
                Ui.col("Source", "参照", 110),
                Ui.col("Description", "摘要", 260),
                Ui.col("User", "登録者", 100));
        moveCard.add(moveGrid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var receiveBtn = Ui.primaryButton("入庫", 90);
        receiveBtn.addActionListener(e -> receive());

        var adjustBtn = Ui.normalButton("棚卸調整", 100);
        adjustBtn.addActionListener(e -> adjust());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(receiveBtn, adjustBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(720).back(Ui.Surface);
        Win.add(right, summary, 0, 14);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(moveCard);
        add(filter);
        add(header);
    }

    private String selectedState() {
        return switch (state.getSelectedIndex()) {
            case 1 -> Codes.StockMaterial;
            case 2 -> Codes.StockWip;
            case 3 -> Codes.StockSemi;
            case 4 -> Codes.StockFinished;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        var f = new ManufacturingFilter();
        f.stockState = selectedState();
        f.keyword = keyword.getText().strip();
        rows = session.inventory.listStock(f);

        grid.rows.clear();
        for (var s : rows) {
            var i = grid.rows.add(
                    s.productCode, s.productName == null ? "" : s.productName, s.stockStateName(), s.quantity,
                    s.unitName == null ? "" : s.unitName,
                    s.unitCost, s.amount, s.updatedAt == null ? "" : Fmt.d(s.updatedAt, "yyyy/MM/dd"));
            grid.rows.get(i).tag = s;

            if (s.quantity.signum() <= 0) grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }

        var sum = session.inventory.summary();
        summary.setText(sum.isEmpty()
                ? "在庫はありません。"
                : String.join("   ", sum.stream().map(s ->
                        Codes.stockStateName(s.stockState()) + " " + Fmt.n0(s.amount()) + " 円").toList())
                        + "   合計 " + Fmt.n0(Dec.sum(sum, s -> s.amount())) + " 円");

        reloadMoves();
    }

    private void reloadMoves() {
        var item = grid.currentTag() instanceof InventoryItem it ? it : null;

        var f = new ManufacturingFilter();
        f.productCode = item == null ? null : item.productCode;
        f.stockState = item == null ? null : item.stockState;
        var moves = session.inventory.listMoves(f);

        moveGrid.rows.clear();
        for (var m : moves.stream().limit(200).toList()) {
            var source = m.sourceType == null ? "" : m.sourceType + " " + (m.sourceId == null ? "" : m.sourceId);

            var i = moveGrid.rows.add(
                    Fmt.d(m.moveDate, "yyyy/MM/dd"), m.moveTypeName(), m.stockStateName(),
                    m.quantity, m.unitCost, m.amount, m.balanceQty, source,
                    m.description == null ? "" : m.description, m.createdByName == null ? "" : m.createdByName);

            moveGrid.rows.get(i).cells("Type").style().foreColor = switch (m.moveType) {
                case Codes.MoveIn -> Ui.Accent;
                case Codes.MoveOut -> Ui.Warning;
                default -> Ui.TextMain;
            };
        }
    }

    private InventoryItem selected() {
        if (!(grid.currentTag() instanceof InventoryItem item)) {
            Ui.warn(this, "対象の在庫を選択してください。");
            return null;
        }
        return item;
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void receive() {
        run(() -> {
            var f = new InventoryReceiveForm(session);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 「棚卸調整」(テストからも呼ぶ。選択中の在庫)。 */
    public void adjust() {
        var item = selected();
        if (item == null) return;

        String qtyText;
        String reasonText;

        var hook = testAdjust;
        if (hook != null) {
            var r = hook.apply(Fmt.n(item.quantity, "0.##"), "棚卸");
            if (r == null) return;
            qtyText = r[0];
            reasonText = r[1];
        } else {
            var dlg = new FormBase();
            dlg.setText("棚卸調整");
            dlg.sizable(false);
            dlg.clientSize(520, 240);
            dlg.backColor(Color.WHITE);
            dlg.font(Ui.FontBase);

            var heading = Ui.heading((item.productName == null ? "" : item.productName) + " (" + item.stockStateName() + ")");
            Win.add(dlg.content(), heading, 24, 20);

            var current = Ui.label("帳簿数量 " + Fmt.n2(item.quantity) + " / 単価 " + Fmt.n2(item.unitCost) + " 円",
                    Ui.FontBase, Ui.TextSub);
            Win.add(dlg.content(), current, 24, 62);

            Win.add(dlg.content(), Ui.caption("実地数量"), 24, 106);

            var qty = Ui.text(120);
            qty.alignRight();
            qty.setText(Fmt.n(item.quantity, "0.##"));
            Win.add(dlg.content(), qty, 110, 102);

            Win.add(dlg.content(), Ui.caption("理由"), 24, 146);

            var reason = Ui.text(360);
            reason.setText("棚卸");
            Win.add(dlg.content(), reason, 110, 142);

            var ok = Ui.primaryButton("調整する", 110);
            ok.addActionListener(e -> dlg.setDialogResult(DialogResult.OK));
            Win.add(dlg.content(), ok, 280, 188);

            var cancel = Ui.normalButton("キャンセル", 110);
            cancel.addActionListener(e -> dlg.setDialogResult(DialogResult.CANCEL));
            Win.add(dlg.content(), cancel, 398, 188);

            dlg.acceptButton(ok);
            dlg.cancelButton(cancel);

            if (dlg.showDialog(this) != DialogResult.OK) return;
            qtyText = qty.getText();
            reasonText = reason.getText();
        }

        run(() -> {
            session.inventory.adjust(session.currentUser(), item.productCode, item.stockState,
                    parseDecimal(qtyText), LocalDate.now(), reasonText);
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "在庫_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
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

    public DataGridView moveGrid() {
        return moveGrid;
    }

    public JLabel summaryLabel() {
        return summary;
    }

    public TextBox keywordBox() {
        return keyword;
    }

    /** 商品と状態で在庫の行を選ぶ (テスト用)。見つかれば true。 */
    public boolean selectStock(String productCode, String stockState) {
        for (var r : grid.rows) {
            if (r.tag instanceof InventoryItem it && it.productCode.equals(productCode) && it.stockState.equals(stockState)) {
                grid.selectRow(r.index());
                return true;
            }
        }
        return false;
    }
}
