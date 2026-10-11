package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Product;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;

/** 在庫の入庫入力。仕入や期首の受け入れに使う (C# では InventoryView.cs の中のクラス)。 */
public final class InventoryReceiveForm extends FormBase {
    private final Session session;
    private final ComboBox product = Ui.combo(320);
    private final ComboBox state = Ui.combo(140);
    private final TextBox qty = Ui.text(120);
    private final TextBox unitCost = Ui.text(140);
    private final DatePicker date = Ui.datePicker();
    private final TextBox description = Ui.text(360);
    private final JLabel info = Ui.label("", Ui.FontBase, Ui.TextSub);

    public InventoryReceiveForm(Session session) {
        this.session = session;

        setText("入庫");
        sizable(false);
        clientSize(620, 320);
        backColor(Color.WHITE);
        font(Ui.FontBase);

        var heading = Ui.heading("在庫の入庫");
        Win.add(content(), heading, 24, 20);

        var y = 70;
        add(Ui.caption("商品"), 24, y + 4);
        for (var p : session.product.listProducts()) product.addItems(p);
        if (product.itemCount() > 0) product.setSelectedIndex(0);
        add(product, 110, y);
        y += 34;

        add(Ui.caption("状態"), 24, y + 4);
        state.addItems(Codes.StockMaterial, Codes.StockSemi, Codes.StockFinished);
        state.displayMember(o -> Codes.stockStateName((String) o));
        state.setSelectedIndex(0);
        add(state, 110, y);
        add(Ui.caption("入庫日"), 300, y + 4);
        date.setValue(LocalDate.now());
        add(date, 360, y);
        y += 34;

        add(Ui.caption("数量"), 24, y + 4);
        qty.alignRight();
        qty.setText("1");
        qty.onTextChanged(this::updateInfo);
        add(qty, 110, y);
        add(Ui.caption("単価 (税抜)"), 260, y + 4);
        unitCost.alignRight();
        unitCost.onTextChanged(this::updateInfo);
        add(unitCost, 350, y);
        y += 30;

        Win.add(content(), info, 110, y);
        y += 30;

        add(Ui.caption("摘要"), 24, y + 4);
        description.setText("仕入");
        add(description, 110, y);

        var ok = Ui.primaryButton("入庫する", 110);
        ok.addActionListener(e -> save());
        Win.add(content(), ok, 370, 258);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(content(), cancel, 490, 258);

        acceptButton(ok);
        cancelButton(cancel);

        updateInfo();
    }

    private void add(JComponent child, int x, int y) {
        Win.add(content(), child, x, y);
    }

    private void updateInfo() {
        var q = parseDecimal(qty.getText());
        var c = parseDecimal(unitCost.getText());
        info.setText("入庫額 " + Fmt.n0(q.multiply(c)) + " 円");
    }

    /** 「入庫する」(テストからも呼ぶ)。 */
    public void save() {
        try {
            if (!(product.getSelectedItem() instanceof Product p)) {
                Ui.warn(this, "商品を選択してください。");
                return;
            }

            Ui.busy(this, () -> session.inventory.receive(
                    session.currentUser(), p.productCode,
                    state.getSelectedItem() instanceof String s ? s : Codes.StockMaterial,
                    parseDecimal(qty.getText()), parseDecimal(unitCost.getText()),
                    date.getValue(), "MANUAL", null,
                    description.getText() == null || description.getText().isBlank() ? null : description.getText().strip()));

            setDialogResult(DialogResult.OK);
            close();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static BigDecimal parseDecimal(String s) {
        try {
            return new BigDecimal((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    public ComboBox productCombo() {
        return product;
    }

    public ComboBox stateCombo() {
        return state;
    }

    public TextBox qtyBox() {
        return qty;
    }

    public TextBox unitCostBox() {
        return unitCost;
    }

    public JLabel infoLabel() {
        return info;
    }
}
