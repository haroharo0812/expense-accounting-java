package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Product;
import kikan.core.models.Store;
import kikan.core.services.BusinessException;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * 店舗在庫を動かす。出荷・店舗間の移動・返品・棚卸調整を 1 つの画面で扱う。
 *
 * 動かす種類によって要る項目が違うので、選んだ種類に合わせて出し入れする。
 * 項目を全部出したまま「使わない欄は空で」にすると、必ず誤入力が出る。
 */
public final class StoreMoveForm extends FormBase {

    private final Session session;
    private String moveType;

    private final ComboBox type = Ui.combo(160);
    private final ComboBox from = Ui.combo(240);
    private final ComboBox to = Ui.combo(240);
    private final ComboBox product = Ui.combo(360);
    private final TextBox qty = Ui.text(120);
    private final DatePicker date = Ui.datePicker();
    private final TextBox reason = Ui.text(420);

    private final JLabel fromLabel = Ui.caption("移動元");
    private final JLabel toLabel = Ui.caption("移動先");
    private final JLabel qtyLabel = Ui.caption("数量");
    private final JLabel stockNote = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<Store> stores = new ArrayList<>();
    private List<Product> products = new ArrayList<>();

    private record TypeItem(String value, String label) { }

    private static final TypeItem[] Types = {
            new TypeItem(Codes.SMoveShip, "本部から出荷"),
            new TypeItem(Codes.SMoveTransfer, "店舗間の移動"),
            new TypeItem(Codes.SMoveReturn, "本部へ返品"),
            new TypeItem(Codes.SMoveAdjust, "棚卸調整"),
    };

    public StoreMoveForm(Session session, String moveType, String storeCode) {
        this.session = session;
        this.moveType = moveType;

        setText("店舗在庫を動かす");
        size(760, 420);
        minimumSize(720, 400);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(Ui.pageHeader("店舗在庫を動かす",
                "出荷すると本部 (倉庫) の在庫が減り、その単価のまま店舗の在庫になります。"));

        loadMasters(storeCode);
        applyType();
    }

    /** いま選んでいる種類 (テスト用)。 */
    public String moveType() {
        return moveType;
    }

    private WPanel buildBody() {
        var body = new WPanel().dock(Dock.FILL).back(Color.WHITE).padding(16);

        for (var t : Types) type.addItems(t.label());
        var idx = -1;
        for (int i = 0; i < Types.length; i++) if (Types[i].value().equals(moveType)) { idx = i; break; }
        type.setSelectedIndex(Math.max(0, idx));
        type.onSelectedIndexChanged(() -> {
            if (type.getSelectedIndex() < 0) return;
            moveType = Types[type.getSelectedIndex()].value();
            applyType();
        });

        var y = 14;
        add(body, Ui.caption("動かす種類"), 16, y + 4);
        add(body, type, 130, y);
        add(body, Ui.caption("日付"), 340, y + 4);
        add(body, date, 400, y);
        y += 36;

        add(body, fromLabel, 16, y + 4);
        add(body, from, 130, y);
        y += 36;

        add(body, toLabel, 16, y + 4);
        add(body, to, 130, y);
        y += 36;

        add(body, Ui.caption("商品"), 16, y + 4);
        product.onSelectedIndexChanged(this::showStock);
        add(body, product, 130, y);
        y += 36;

        add(body, qtyLabel, 16, y + 4);
        qty.alignRight();
        qty.setText("1");
        add(body, qty, 130, y);
        add(body, stockNote, 270, y + 5);
        y += 36;

        add(body, Ui.caption("内容・理由"), 16, y + 4);
        add(body, reason, 130, y);

        return body;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var run = Ui.primaryButton("実行", 100);
        run.addActionListener(e -> execute());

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
     * 表示の切り替え
     *==============================================================*/

    private void loadMasters(String storeCode) {
        stores = session.spa.listStores();
        products = session.product.listProducts();

        for (var combo : new ComboBox[] {from, to}) {
            combo.clearItems();
            for (var s : stores) combo.addItems(s.storeCode + " " + s.storeName);
        }

        var index = -1;
        for (int i = 0; i < stores.size(); i++) if (Objects.equals(stores.get(i).storeCode, storeCode)) { index = i; break; }
        if (!stores.isEmpty()) {
            from.setSelectedIndex(index >= 0 ? index : 0);
            to.setSelectedIndex(index >= 0 ? index : 0);
        }

        product.clearItems();
        for (var p : products) product.addItems(p.productCode + " " + p.productName);
        if (!products.isEmpty()) product.setSelectedIndex(0);
    }

    /** 種類に合わせて、要る欄だけ出す。 */
    private void applyType() {
        switch (moveType) {
            case Codes.SMoveShip -> {
                fromLabel.setText("移動元");
                from.setVisible(false);
                fromLabel.setVisible(false);
                toLabel.setText("出荷先の店舗");
                to.setVisible(true);
                toLabel.setVisible(true);
                qtyLabel.setText("出荷数");
            }
            case Codes.SMoveTransfer -> {
                fromLabel.setText("移動元の店舗");
                toLabel.setText("移動先の店舗");
                from.setVisible(true);
                to.setVisible(true);
                fromLabel.setVisible(true);
                toLabel.setVisible(true);
                qtyLabel.setText("移動数");
            }
            case Codes.SMoveReturn -> {
                fromLabel.setText("返品する店舗");
                from.setVisible(true);
                fromLabel.setVisible(true);
                to.setVisible(false);
                toLabel.setVisible(false);
                qtyLabel.setText("返品数");
            }
            default -> {   // 棚卸調整
                fromLabel.setText("店舗");
                from.setVisible(true);
                fromLabel.setVisible(true);
                to.setVisible(false);
                toLabel.setVisible(false);
                // 棚卸は「増減」ではなく「数えた結果」を入れる。
                // 差をとるのはシステムの仕事で、人にさせると符号を間違える
                qtyLabel.setText("数えた数");
            }
        }

        showStock();
    }

    private String storeCodeOf(ComboBox combo) {
        return combo.getSelectedIndex() >= 0 && combo.getSelectedIndex() < stores.size()
                ? stores.get(combo.getSelectedIndex()).storeCode : null;
    }

    private String productCode() {
        return product.getSelectedIndex() >= 0 && product.getSelectedIndex() < products.size()
                ? products.get(product.getSelectedIndex()).productCode : null;
    }

    private void showStock() {
        var p = productCode();
        if (p == null) {
            stockNote.setText("");
            return;
        }

        if (Codes.SMoveShip.equals(moveType)) {
            var warehouse = session.inventory.getStock(p, Codes.StockFinished);
            stockNote.setText(warehouse == null
                    ? "本部の在庫 : 0"
                    : "本部の在庫 : " + Fmt.n0(warehouse.quantity) + " (単価 " + Fmt.n2(warehouse.unitCost) + ")");
            return;
        }

        var store = storeCodeOf(from);
        if (store == null) {
            stockNote.setText("");
            return;
        }

        var stock = session.spa.listStoreStock(store, p).stream().findFirst().orElse(null);
        stockNote.setText(stock == null
                ? "この店の在庫 : 0"
                : "この店の在庫 : " + Fmt.n0(stock.quantity) + " (単価 " + Fmt.n2(stock.unitCost) + ")");
    }

    /** 表示中の在庫の説明 (テスト用)。 */
    public String stockNoteText() {
        return stockNote.getText();
    }

    /*================================================================
     * 実行
     *==============================================================*/

    private void execute() {
        var p = productCode();
        if (p == null) {
            Ui.warn(this, "商品を選んでください。");
            return;
        }

        var q = ProductionPlanEditForm.tryDecimal(qty.getText());
        if (q == null) {
            Ui.warn(this, "数量は数字で入力してください。");
            return;
        }

        var actor = session.currentUser();
        var d = date.getValue();
        var why = reason.getText().strip();

        try {
            Ui.busy(this, () -> {
                switch (moveType) {
                    case Codes.SMoveShip -> session.spa.shipToStore(actor, require(to, "出荷先の店舗"), p, q, d,
                            Codes.StockFinished, why.isEmpty() ? null : why);

                    case Codes.SMoveTransfer -> session.spa.transferBetweenStores(actor,
                            require(from, "移動元の店舗"), require(to, "移動先の店舗"),
                            p, q, d, why.isEmpty() ? null : why);

                    case Codes.SMoveReturn -> session.spa.returnToWarehouse(actor, require(from, "返品する店舗"), p, q, d,
                            Codes.StockFinished, why.isEmpty() ? null : why);

                    default -> session.spa.adjustStoreStock(actor, require(from, "店舗"), p, q, d,
                            why.isEmpty() ? "棚卸" : why);
                }
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    private String require(ComboBox combo, String label) {
        var c = storeCodeOf(combo);
        if (c == null) throw new BusinessException(label + " を選んでください。");
        return c;
    }
}
