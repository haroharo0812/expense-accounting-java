package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Product;
import kikan.core.models.SalesPlan;
import kikan.core.models.SalesPlanLine;
import kikan.core.models.Store;
import kikan.core.services.BusinessException;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 販売計画の作成と編集。
 *
 * 明細は直接入力する表にしてある。
 * 店舗 × 商品 × 月の行数は多くなるので、
 * 1 行ずつダイアログを開かせると入力にならない。
 */
public final class SalesPlanEditForm extends FormBase {

    private final Session session;
    private final SalesPlan plan;
    private final boolean isNew;

    private final TextBox title = Ui.text(360);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final TextBox remarks = Ui.text(520);
    private final JLabel planNo = Ui.value("(保存時に採番)");
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final JLabel total = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private final DataGridView lines = Ui.grid();

    private List<Store> stores = new ArrayList<>();
    private List<Product> products = new ArrayList<>();

    public SalesPlanEditForm(Session session, Integer planId) {
        this.session = session;
        this.isNew = planId == null;
        if (planId == null) {
            plan = new SalesPlan();
        } else {
            var p = session.spa.getPlan(planId);
            if (p == null) throw new BusinessException("販売計画が見つかりません。");
            plan = p;
        }

        setText(isNew ? "販売計画の作成" : "販売計画");
        size(1180, 720);
        minimumSize(1000, 620);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("販売計画",
                "対象月は yyyy-MM の形で入れます。店舗を空にすると全店ぶんの計画になります。"));

        loadMasters();
        loadPlan();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(104).back(Color.WHITE).padding(14, 10, 14, 10);
        top.border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("計画番号"), 16, y + 4);
        add(top, planNo, 100, y + 4);
        add(top, Ui.caption("状態"), 280, y + 4);
        add(top, status, 330, y + 4);
        add(top, Ui.caption("合計"), 460, y + 4);
        add(top, total, 510, y + 4);
        y += 32;

        add(top, Ui.caption("名称"), 16, y + 4);
        add(top, title, 100, y);
        add(top, Ui.caption("期間"), 490, y + 4);
        add(top, from, 540, y);
        add(top, Ui.caption("〜"), 680, y + 4);
        add(top, to, 706, y);
        y += 32;

        add(top, Ui.caption("備考"), 16, y + 4);
        add(top, remarks, 100, y);

        return top;
    }

    private JComponent buildBody() {
        lines.setReadOnly(false);
        lines.setAllowUserToAddRows(true);
        lines.setAllowUserToDeleteRows(true);

        // C# は DisplayStyle = Nothing (編集していないときは ▼ を出さない)
        var store = GridColumn.combo("Store", "店舗 (空なら全店)", 180);
        var product = GridColumn.combo("Product", "商品", 300);

        lines.columns.addRange(
                store, product,
                Ui.col("Month", "対象月 (yyyy-MM)", 130),
                Ui.col("Qty", "計画数", 100, true, "#,##0.###"),
                Ui.col("Price", "計画売価", 110, true, "#,##0"),
                Ui.col("Amount", "計画金額", 130, true, "#,##0"),
                Ui.col("Remarks", "備考", 260));

        lines.columns.get("Amount").readOnly = true;
        lines.onCellEndEdit(e -> {
            if (e.rowIndex < 0) return;
            recalculate(e.rowIndex);
            showTotal();
        });

        var card = Ui.card("明細");
        card.dock(Dock.FILL);
        card.add(lines);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save());

        var fill = Ui.normalButton("店舗ごとに展開", 140);
        fill.addActionListener(e -> expandToStores());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(save, fill, cancel);
        bottom.add(flow);

        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み書き
     *==============================================================*/

    private void loadMasters() {
        stores = session.spa.listStores();
        products = session.product.listProducts();

        var storeItems = new ArrayList<Object>();
        storeItems.add("(全店)");
        for (var s : stores) storeItems.add(s.storeCode + " " + s.storeName);
        lines.columns.get("Store").items(storeItems);

        var productItems = new ArrayList<Object>();
        for (var p : products) productItems.add(p.productCode + " " + p.productName);
        lines.columns.get("Product").items(productItems);
    }

    private void loadPlan() {
        planNo.setText(!plan.planNo.isEmpty() ? plan.planNo : "(保存時に採番)");
        status.setText(plan.statusName());
        status.setForeground(plan.isEditable() ? Ui.TextMain : Ui.Accent);
        title.setText(plan.title);
        from.setValue(plan.planFrom);
        to.setValue(plan.planTo);
        remarks.setText(plan.remarks != null ? plan.remarks : "");

        lines.rows.clear();
        for (var l : plan.lines) {
            var index = lines.rows.add();
            var row = lines.rows.get(index);
            row.cells("Store").setValue(l.isAllStores() ? "(全店)" : l.storeCode + " " + l.storeName);
            row.cells("Product").setValue(l.productCode + " " + l.productName);
            row.cells("Month").setValue(l.targetMonth);
            row.cells("Qty").setValue(l.planQty);
            row.cells("Price").setValue(l.planPrice);
            row.cells("Amount").setValue(l.planAmount);
            row.cells("Remarks").setValue(l.remarks != null ? l.remarks : "");
        }

        var editable = plan.isEditable();
        title.setEnabled(editable);
        from.setEnabled(editable);
        to.setEnabled(editable);
        remarks.setEnabled(editable);
        lines.setReadOnly(!editable);
        lines.setAllowUserToAddRows(editable);
        lines.setAllowUserToDeleteRows(editable);

        showTotal();
    }

    private void recalculate(int rowIndex) {
        var row = lines.rows.get(rowIndex);
        var qty = dec(row.cells("Qty").getValue());
        var price = dec(row.cells("Price").getValue());
        row.cells("Amount").setValue(Dec.roundHalfUp(qty.multiply(price), 0));
    }

    private void showTotal() {
        BigDecimal qty = BigDecimal.ZERO, amount = BigDecimal.ZERO;
        for (var row : lines.rows) {
            if (row.isNewRow()) continue;
            qty = qty.add(dec(row.cells("Qty").getValue()));
            amount = amount.add(dec(row.cells("Amount").getValue()));
        }

        total.setText(Fmt.n0(qty) + " 点 / " + Ui.yen(amount));
    }

    /** 合計の表示 (テスト用)。 */
    public String totalText() {
        return total.getText();
    }

    private static BigDecimal dec(Object value) {
        return Dec.nz(ProductionPlanEditForm.tryDecimal(value));
    }

    private static String str(Object value) {
        return value instanceof String s ? s : null;
    }

    private record Target(String product, String month, BigDecimal qty, BigDecimal price, String remarks) { }

    /**
     * 全店の行を、店舗ごとの行へ割り振る。
     * 均等に割って、端数は 1 店目に寄せる。
     * 実務では店ごとに重みを付けるが、まずは均等から直すほうが早い。
     */
    private void expandToStores() {
        lines.commitEdit();
        if (!plan.isEditable()) {
            Ui.warn(this, "確定した計画は変更できません。");
            return;
        }
        if (stores.isEmpty()) {
            Ui.warn(this, "先に店舗を登録してください。");
            return;
        }

        var targets = new ArrayList<Target>();

        for (var row : lines.rows) {
            if (row.isNewRow()) continue;
            var storeText = str(row.cells("Store").getValue());
            if (!(storeText != null ? storeText : "(全店)").equals("(全店)")) continue;

            var product = str(row.cells("Product").getValue());
            if (product == null || product.isBlank()) continue;

            var month = str(row.cells("Month").getValue());
            var rem = str(row.cells("Remarks").getValue());
            targets.add(new Target(product, month != null ? month : "",
                    dec(row.cells("Qty").getValue()), dec(row.cells("Price").getValue()),
                    rem != null ? rem : ""));
        }

        if (targets.isEmpty()) {
            Ui.warn(this, "全店ぶんの行がありません。店舗を空にした行を作ってから押してください。");
            return;
        }

        if (!Ui.confirm(this, "全店ぶんの " + targets.size() + " 行を、" + stores.size() + " 店舗へ均等に割り振ります。よろしいですか。"))
            return;

        // もとの全店行は消す
        for (var i = lines.rows.count() - 1; i >= 0; i--) {
            var row = lines.rows.get(i);
            if (row.isNewRow()) continue;
            var storeText = str(row.cells("Store").getValue());
            if ((storeText != null ? storeText : "(全店)").equals("(全店)")) lines.rows.removeAt(i);
        }

        var count = BigDecimal.valueOf(stores.size());
        for (var t : targets) {
            var each = Dec.floor(Dec.div(t.qty(), count));
            var rest = t.qty().subtract(each.multiply(count));

            for (var i = 0; i < stores.size(); i++) {
                var qty = each.add(i == 0 ? rest : BigDecimal.ZERO);
                if (qty.signum() <= 0) continue;

                var index = lines.rows.add();
                var row = lines.rows.get(index);
                row.cells("Store").setValue(stores.get(i).storeCode + " " + stores.get(i).storeName);
                row.cells("Product").setValue(t.product());
                row.cells("Month").setValue(t.month());
                row.cells("Qty").setValue(qty);
                row.cells("Price").setValue(t.price());
                row.cells("Amount").setValue(Dec.roundHalfUp(qty.multiply(t.price()), 0));
                row.cells("Remarks").setValue(t.remarks());
            }
        }

        showTotal();
    }

    private void save() {
        lines.commitEdit();
        plan.title = title.getText().strip();
        plan.planFrom = from.getValue();
        plan.planTo = to.getValue();
        plan.remarks = remarks.getText().strip().isEmpty() ? null : remarks.getText().strip();
        plan.lines.clear();

        for (var row : lines.rows) {
            if (row.isNewRow()) continue;

            var product = str(row.cells("Product").getValue());
            if (product == null || product.isBlank()) continue;

            var storeText = str(row.cells("Store").getValue());
            if (storeText == null) storeText = "(全店)";

            var month = str(row.cells("Month").getValue());
            var l = new SalesPlanLine();
            l.storeCode = storeText.equals("(全店)") ? null : code(storeText);
            l.productCode = code(product);
            l.targetMonth = (month != null ? month : "").strip();
            l.planQty = dec(row.cells("Qty").getValue());
            l.planPrice = dec(row.cells("Price").getValue());
            l.planAmount = dec(row.cells("Amount").getValue());
            l.remarks = str(row.cells("Remarks").getValue());
            plan.lines.add(l);
        }

        if (plan.lines.isEmpty()) {
            Ui.warn(this, "明細を 1 行以上入力してください。");
            return;
        }

        try {
            Ui.busy(this, () -> session.spa.savePlan(session.currentUser(), plan));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    /** 「コード 名前」の形からコードだけ取り出す。 */
    private static String code(String text) {
        var space = text.indexOf(' ');
        return space > 0 ? text.substring(0, space) : text;
    }
}
