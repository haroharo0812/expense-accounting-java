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
import kikan.core.models.Product;
import kikan.core.models.Store;
import kikan.core.models.StoreStock;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 店頭売上の登録。
 *
 * 売価は商品マスタの標準売価を初期値にするが、必ず直せるようにしてある。
 * 値引きして売ることのほうが多く、標準売価のまま記録すると
 * 粗利が実際より大きく出る。
 */
public final class StoreSaleForm extends FormBase {

    private final Session session;

    private final ComboBox store = Ui.combo(260);
    private final ComboBox product = Ui.combo(360);
    private final TextBox qty = Ui.text(120);
    private final TextBox price = Ui.text(140);
    private final DatePicker date = Ui.datePicker();
    private final TextBox remarks = Ui.text(420);

    private final JLabel stockNote = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final JLabel profit = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private List<Store> stores = new ArrayList<>();
    private List<Product> products = new ArrayList<>();
    private StoreStock stock;
    /** C# の _price.Tag (売価を入れた商品のコード)。 */
    private String priceTag;

    public StoreSaleForm(Session session) {
        this.session = session;

        setText("店頭売上の登録");
        size(760, 400);
        minimumSize(720, 380);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(Ui.pageHeader("店頭売上の登録",
                "売価は実際に売れた値を入れてください。値引きしたぶんは粗利と消化率にそのまま出ます。"));

        loadMasters();
        recalculate();
    }

    private WPanel buildBody() {
        var body = new WPanel().dock(Dock.FILL).back(Color.WHITE).padding(16);

        var y = 14;
        add(body, Ui.caption("店舗"), 16, y + 4);
        store.onSelectedIndexChanged(this::loadStock);
        add(body, store, 120, y);
        add(body, Ui.caption("日付"), 420, y + 4);
        add(body, date, 480, y);
        y += 36;

        add(body, Ui.caption("商品"), 16, y + 4);
        product.onSelectedIndexChanged(this::loadStock);
        add(body, product, 120, y);
        y += 36;

        add(body, Ui.caption("販売数"), 16, y + 4);
        qty.alignRight();
        qty.setText("1");
        qty.onTextChanged(this::recalculate);
        add(body, qty, 120, y);
        add(body, stockNote, 260, y + 5);
        y += 36;

        add(body, Ui.caption("売価 (1 点)"), 16, y + 4);
        price.alignRight();
        price.onTextChanged(this::recalculate);
        add(body, price, 120, y);
        add(body, profit, 280, y + 5);
        y += 36;

        add(body, Ui.caption("備考"), 16, y + 4);
        add(body, remarks, 120, y);

        return body;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var run = Ui.primaryButton("登録", 100);
        run.addActionListener(e -> save());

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
        stores = session.spa.listStores();
        products = session.product.listProducts();

        for (var s : stores) store.addItems(s.storeCode + " " + s.storeName);
        if (!stores.isEmpty()) store.setSelectedIndex(0);

        for (var p : products) product.addItems(p.productCode + " " + p.productName);
        if (!products.isEmpty()) product.setSelectedIndex(0);
    }

    private String storeCode() {
        return store.getSelectedIndex() >= 0 && store.getSelectedIndex() < stores.size()
                ? stores.get(store.getSelectedIndex()).storeCode : null;
    }

    private Product selectedProduct() {
        return product.getSelectedIndex() >= 0 && product.getSelectedIndex() < products.size()
                ? products.get(product.getSelectedIndex()) : null;
    }

    private void loadStock() {
        var s = storeCode();
        var p = selectedProduct();
        if (s == null || p == null) {
            stockNote.setText("");
            return;
        }

        stock = session.spa.listStoreStock(s, p.productCode).stream().findFirst().orElse(null);

        stockNote.setText(stock == null
                ? "この店の在庫 : 0"
                : "この店の在庫 : " + Fmt.n0(stock.quantity) + " (原価 " + Fmt.n2(stock.unitCost) + ")");

        // 売価は標準売価を初期値にする。あくまで初期値で、直せる
        if (price.getText().strip().isEmpty() || !p.productCode.equals(priceTag)) {
            priceTag = p.productCode;
            price.setText(Fmt.n(p.standardPrice, "0"));
        }

        recalculate();
    }

    private void recalculate() {
        var q = ProductionPlanEditForm.tryDecimal(qty.getText());
        var pr = ProductionPlanEditForm.tryDecimal(price.getText());
        if (q == null || pr == null) {
            profit.setText("");
            return;
        }

        var cost = (stock != null ? stock.unitCost : BigDecimal.ZERO).multiply(q);
        var sales = pr.multiply(q);

        profit.setText("売上 " + Ui.yen(sales) + " − 原価 " + Ui.yen(cost) + " = 粗利 " + Ui.yen(sales.subtract(cost)));
        profit.setForeground(sales.subtract(cost).signum() < 0 ? Ui.Danger : Ui.PrimaryDark);
    }

    private void save() {
        var s = storeCode();
        var p = selectedProduct();

        if (s == null) {
            Ui.warn(this, "店舗を選んでください。");
            return;
        }
        if (p == null) {
            Ui.warn(this, "商品を選んでください。");
            return;
        }

        var q = ProductionPlanEditForm.tryDecimal(qty.getText());
        var pr = ProductionPlanEditForm.tryDecimal(price.getText());
        if (q == null || pr == null) {
            Ui.warn(this, "販売数と売価は数字で入力してください。");
            return;
        }

        try {
            Ui.busy(this, () -> session.spa.registerSale(
                    session.currentUser(), s, p.productCode, q, pr, date.getValue(),
                    remarks.getText().strip().isEmpty() ? null : remarks.getText().strip()));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }
}
