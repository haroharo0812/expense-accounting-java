package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Store;
import kikan.core.models.StoreMove;
import kikan.core.models.StoreStock;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 店舗・店舗在庫。
 *
 * 作ったものを自分の店で売る形 (製造小売) のうち、
 * <b>店をどこに持っていて、どの店に何がいくつあるか</b>を扱う。
 *
 * 本部 (倉庫) の在庫は「在庫管理」の画面が持っている。
 * ここから出荷すると、本部の在庫が減って店舗の在庫が増える。
 * 片方だけ動くことが無いよう、出荷は 1 つの処理としてまとめてある。
 */
public final class StoreView extends ViewBase {

    private final DataGridView stores = Ui.grid();
    private final DataGridView stock = Ui.grid();
    private final DataGridView moves = Ui.grid();

    private final ComboBox storeFilter = Ui.combo(200);
    private final TextBox productFilter = Ui.text(180);
    private final JCheckBox hideZero = new JCheckBox("在庫 0 は隠す");

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private kikan.app.win.WPanel storeCard;
    private kikan.app.win.WPanel moveCard;

    private List<Store> storeList = new ArrayList<>();
    private List<StoreStock> stockList = new ArrayList<>();

    public StoreView(Session session) {
        super(session);
        hideZero.setFont(Ui.FontBase);
        hideZero.setOpaque(false);
        Win.margin(hideZero, 8, 9, 4, 0);

        var header = Ui.pageHeader("店舗・店舗在庫",
                "店舗を登録し、本部から店舗への出荷・店舗間の移動と、店舗ごとの在庫を見ます。"
                        + "出荷すると本部の在庫が減り、その単価のまま店舗の在庫になります。");

        /*--- 操作 ---*/
        storeFilter.onSelectedIndexChanged(this::fillStock);
        productFilter.onTextChanged(this::fillStock);
        hideZero.addItemListener(e -> fillStock());

        var newStore = Ui.primaryButton("店舗を登録", 110);
        newStore.addActionListener(e -> editStore(null));

        var editStore = Ui.normalButton("店舗を修正", 110);
        editStore.addActionListener(e -> editStore(selectedStore()));

        var ship = Ui.primaryButton("本部から出荷", 120);
        ship.addActionListener(e -> openMoveForm(Codes.SMoveShip));

        var transfer = Ui.normalButton("店舗間の移動", 120);
        transfer.addActionListener(e -> openMoveForm(Codes.SMoveTransfer));

        var ret = Ui.normalButton("本部へ返品", 110);
        ret.addActionListener(e -> openMoveForm(Codes.SMoveReturn));

        var adjust = Ui.normalButton("棚卸調整", 100);
        adjust.addActionListener(e -> openMoveForm(Codes.SMoveAdjust));

        var reload = Ui.normalButton("最新にする", 110);
        reload.addActionListener(e -> reloadData());

        // Java 版: C# は右端に 380 幅の集計を置き、ボタン列がその下に入り込んでいた。
        // 集計もボタン列の続きに並べ、幅が足りなければ次の行へ折り返す
        var bar = G5bLayout.wrapBar().dock(Dock.TOP).back(Color.WHITE).padding(0, 8, 0, 4);
        Win.margin(summary, 12, 12, 4, 0);
        bar.addAll(cap("店舗"), storeFilter, cap("商品"), productFilter, hideZero,
                newStore, editStore, ship, transfer, ret, adjust, reload, summary);

        /*--- 店舗 ---*/
        stores.columns.addRange(
                Ui.col("Code", "コード", 80),
                Ui.col("Name", "店舗名", 180),
                Ui.col("Type", "種類", 110),
                Ui.col("Area", "エリア", 100),
                Ui.col("Dept", "部門", 120),
                Ui.col("Floor", "売場面積", 90, true, "#,##0.0"),
                Ui.col("Open", "開店", 100),
                Ui.col("Close", "閉店", 100),
                Ui.col("Items", "品目", 70, true, "#,##0"),
                Ui.moneyCol("Stock", "在庫金額", 120),
                Ui.col("State", "状態", 80));
        stores.onCellClick(e -> {
            if (e.rowIndex < 0 || e.rowIndex >= storeList.size()) return;
            storeFilter.setSelectedIndex(e.rowIndex + 1);   // 先頭は「すべて」
        });
        stores.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0 && e.rowIndex < storeList.size()) editStore(storeList.get(e.rowIndex));
        });

        storeCard = Ui.card("店舗 (行を押すと、その店の在庫だけになります)");
        storeCard.dock(Dock.TOP);
        storeCard.height(230);
        storeCard.add(stores);

        /*--- 店舗在庫 ---*/
        stock.columns.addRange(
                Ui.col("Store", "店舗", 150),
                Ui.col("Code", "商品コード", 110),
                Ui.col("Name", "商品名", 220),
                Ui.col("Category", "分類", 120),
                Ui.col("Qty", "在庫", 90, true, "#,##0.###"),
                Ui.col("Cost", "単価", 100, true, "#,##0.00"),
                Ui.moneyCol("Amount", "在庫金額", 120),
                Ui.col("Recv", "投入数", 90, true, "#,##0.###"),
                Ui.col("Sold", "販売数", 90, true, "#,##0.###"),
                Ui.col("Rate", "消化率", 80, true),
                Ui.moneyCol("Sales", "売上", 120),
                Ui.moneyCol("Profit", "粗利", 120),
                Ui.col("Last", "最終販売", 100));

        var stockCard = Ui.card("店舗ごとの在庫");
        stockCard.dock(Dock.FILL);
        stockCard.add(stock);

        /*--- 動き ---*/
        moves.columns.addRange(
                Ui.col("Date", "日付", 100),
                Ui.col("Type", "種類", 110),
                Ui.col("From", "移動元", 140),
                Ui.col("To", "移動先", 140),
                Ui.col("Name", "商品", 220),
                Ui.col("Qty", "数量", 90, true, "#,##0.###"),
                Ui.col("Cost", "単価", 100, true, "#,##0.00"),
                Ui.moneyCol("Amount", "原価", 110),
                Ui.moneyCol("Sale", "売上", 110),
                Ui.col("Desc", "内容", 260),
                Ui.col("User", "登録者", 110));

        moveCard = Ui.card("直近 3 か月の動き");
        moveCard.dock(Dock.BOTTOM);
        moveCard.height(220);
        moveCard.add(moves);

        add(stockCard);
        add(moveCard);
        add(storeCard);
        add(bar);
        add(header);
    }


    /** Java 版: 窓が低いときは、上下のカードを縮めて真ん中の表が見えるようにする (高いときは C# と同じ高さ)。 */
    @Override
    public void doLayout() {
        G5bLayout.fitHeights(this, 150, new javax.swing.JComponent[] {storeCard, moveCard}, new int[] {230, 220});
        super.doLayout();
    }

    private static JLabel cap(String text) {
        var l = Ui.label(text, Ui.FontBase, Ui.TextSub);
        Win.margin(l, 8, 9, 4, 0);
        return l;
    }

    private Store selectedStore() {
        var row = stores.getCurrentRow();
        return row != null && row.index() >= 0 && row.index() < storeList.size() ? storeList.get(row.index()) : null;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        run(() -> {
            storeList = session.spa.listStores(false);
            stockList = session.spa.listStoreStock();
        });

        var current = storeFilter.getSelectedItem() instanceof String s ? s : null;
        storeFilter.clearItems();
        storeFilter.addItems("すべて");
        for (var s : storeList) storeFilter.addItems(s.storeCode + " " + s.storeName);
        storeFilter.setSelectedItem(current != null && storeFilter.items().contains(current)
                ? current : "すべて");

        fillStores();
        fillStock();
        fillMoves();
    }

    private void fillStores() {
        stores.rows.clear();

        for (var s : storeList) {
            var mine = stockList.stream().filter(k -> k.storeCode.equals(s.storeCode)).toList();

            Ui.addRow(stores,
                    s.storeCode, s.storeName, s.storeTypeName(), nz(s.areaName), nz(s.deptName),
                    s.floorSpace, s.openDate == null ? "" : Fmt.d(s.openDate, "yyyy/MM/dd"),
                    s.closeDate == null ? "" : Fmt.d(s.closeDate, "yyyy/MM/dd"),
                    (int) mine.stream().filter(k -> k.quantity.signum() != 0).count(), Dec.sum(mine, k -> k.amount),
                    !s.isActive ? "無効" : s.isClosedOn(LocalDate.now()) ? "閉店" : "営業中");
        }

        summary.setText("店舗 " + storeList.stream().filter(s -> s.isActive).count() + " 店 ／ "
                + "在庫 " + Ui.yen(Dec.sum(stockList, k -> k.amount)));
    }

    private String filterStoreCode() {
        if (storeFilter.getSelectedIndex() <= 0) return null;
        var index = storeFilter.getSelectedIndex() - 1;
        return index < storeList.size() ? storeList.get(index).storeCode : null;
    }

    private void fillStock() {
        stock.rows.clear();

        var storeCode = filterStoreCode();
        var text = productFilter.getText().strip();
        var lower = text.toLowerCase(Locale.ROOT);

        var rows = stockList.stream().filter(k ->
                (storeCode == null || k.storeCode.equals(storeCode))
                        && (text.isEmpty()
                        || k.productCode.toLowerCase(Locale.ROOT).contains(lower)
                        || nz(k.productName).toLowerCase(Locale.ROOT).contains(lower))
                        && (!hideZero.isSelected() || k.quantity.signum() != 0)).toList();

        var warn = session.spa.warnPercent();

        for (var k : rows) {
            var index = Ui.addRow(stock,
                    k.storeName != null ? k.storeName : k.storeCode, k.productCode, nz(k.productName), nz(k.categoryName),
                    k.quantity, k.unitCost, k.amount, k.receivedQty, k.soldQty,
                    k.receivedQty.signum() == 0 ? "-" : Fmt.n(k.sellThroughRate(), "0.0") + "%",
                    k.salesAmount, k.grossProfit(),
                    k.lastSoldAt == null ? "" : Fmt.d(k.lastSoldAt, "yyyy/MM/dd"));

            // 売れ残っている行は色を変える。次の生産計画で減らす対象になる
            if (k.receivedQty.signum() > 0 && k.sellThroughRate().compareTo(warn) < 0)
                stock.rows.get(index).cells("Rate").style().foreColor = Ui.Warning;
        }
    }

    private void fillMoves() {
        moves.rows.clear();

        var to = LocalDate.now();
        var from = to.plusMonths(-3);

        List<StoreMove>[] list = new List[] {new ArrayList<StoreMove>()};
        var storeCode = filterStoreCode();
        run(() -> list[0] = session.spa.listMoves(from, to, storeCode, null, 300));

        for (var m : list[0]) {
            Ui.addRow(moves,
                    Fmt.d(m.moveDate, "yyyy/MM/dd"), m.moveTypeName(),
                    m.fromStoreName != null ? m.fromStoreName : (Codes.SMoveShip.equals(m.moveType) ? "本部" : ""),
                    m.toStoreName != null ? m.toStoreName : (Codes.SMoveReturn.equals(m.moveType) ? "本部" : ""),
                    m.productName != null ? m.productName : m.productCode, m.quantity, m.unitCost, m.amount,
                    Dec.nz(m.saleAmount), nz(m.description), nz(m.createdByName));
        }
    }

    /*================================================================
     * 登録
     *==============================================================*/

    private void editStore(Store store) {
        var form = new StoreEditForm(session, store);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    /**
     * 在庫を動かすダイアログを開く。
     * Move という名前は Control.Move (イベント) と衝突するので避けてある。
     */
    private void openMoveForm(String moveType) {
        if (storeList.stream().noneMatch(s -> s.isActive)) {
            Ui.warn(this, "先に店舗を登録してください。");
            return;
        }

        var form = new StoreMoveForm(session, moveType, filterStoreCode());
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
