package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.GridRow;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Partner;
import kikan.core.models.Product;
import kikan.core.models.ProductComponent;
import kikan.core.models.ProductSupplier;
import kikan.core.models.TaxClass;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Container;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * 商品の登録・編集。
 * 「基本情報」「仕入先」「構成品」の 3 タブ。
 * セット品・加工品を選ぶと構成品タブが有効になり、原価は構成品から積み上げる。
 */
public final class ProductEditForm extends FormBase {
    private final Session session;
    private final Product product;
    private final boolean isNew;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(320);
    private final TextBox kana = Ui.text(240);
    private final ComboBox type = Ui.combo(140);
    private final TextBox category = Ui.text(180);
    private final TextBox spec = Ui.text(320);
    private final TextBox unit = Ui.text(80);
    private final TextBox price = Ui.text(120);
    private final TextBox cost = Ui.text(120);
    private final TextBox processing = Ui.text(120);
    private final ComboBox salesTax = Ui.combo(200);
    private final ComboBox purchaseTax = Ui.combo(200);
    private final ComboBox salesAccount = Ui.combo(240);
    private final ComboBox purchaseAccount = Ui.combo(240);
    private final TextBox order = Ui.text(80);
    private final TextBox remarks = Ui.text(520);
    private final JCheckBox active = new JCheckBox("有効", true);

    private final DataGridView suppliers = Ui.grid();
    private final DataGridView components = Ui.grid();
    private final JLabel marginInfo = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel costInfo = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JTabbedPane tabs = new JTabbedPane();
    private final WPanel componentPage;

    private List<Partner> partners = new ArrayList<>();
    private List<Product> allProducts = new ArrayList<>();

    public ProductEditForm(Session session, Product product, boolean isNew) {
        this.session = session;
        this.product = product;
        this.isNew = isNew;

        setText(isNew ? "商品の登録" : "商品の編集 - " + product.productCode + " " + product.productName);
        size(1080, 720);
        minimumSize(900, 620);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        active.setFont(Ui.FontBase);
        active.setOpaque(false);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);

        componentPage = buildComponentPage();

        // Dock=Fill は先に追加する (後から足したものが先にドッキングされるため)
        tabs.addTab("基本情報", buildBasicPage());
        tabs.addTab("仕入先", buildSupplierPage());
        tabs.addTab("構成品", componentPage);
        add(tabs);
        add(buildBottom());
        add(Ui.pageHeader(isNew ? "商品の登録" : "商品の編集",
                "セット品・加工品は「構成品」タブで中身を登録すると、原価を積み上げて計算できます。"));

        loadMasters();
        loadProduct();
    }

    /*================================================================
     * 画面の組み立て
     *==============================================================*/

    private WPanel buildBasicPage() {
        var page = new WPanel().back(Ui.Surface).padding(12);
        var card = Ui.card();
        card.dock(Dock.FILL);

        var y = 14;
        add(card, Ui.caption("商品コード"), 20, y + 4);
        code.setEnabled(isNew);
        add(card, code, 130, y);
        add(card, Ui.caption("種別"), 300, y + 4);
        type.addItems(Codes.ProductSingle, Codes.ProductSet, Codes.ProductProcessed);
        type.displayMember(o -> Codes.productTypeName((String) o));
        type.onSelectedIndexChanged(this::updateTypeState);
        add(card, type, 360, y);
        add(card, active, 530, y + 4);
        y += 34;

        add(card, Ui.caption("商品名"), 20, y + 4);
        add(card, name, 130, y);
        y += 34;

        add(card, Ui.caption("カナ"), 20, y + 4);
        add(card, kana, 130, y);
        add(card, Ui.caption("分類"), 400, y + 4);
        add(card, category, 450, y);
        y += 34;

        add(card, Ui.caption("規格・型番"), 20, y + 4);
        add(card, spec, 130, y);
        add(card, Ui.caption("単位"), 470, y + 4);
        add(card, unit, 520, y);
        y += 34;

        add(card, rule(), 20, y); y += 14;

        add(card, Ui.caption("標準売価 (税込)"), 20, y + 4);
        price.alignRight();
        price.onTextChanged(this::updateMargin);
        add(card, price, 130, y);

        add(card, Ui.caption("標準原価 (税込)"), 280, y + 4);
        cost.alignRight();
        cost.onTextChanged(this::updateMargin);
        add(card, cost, 390, y);

        add(card, Ui.caption("加工費 (税込)"), 540, y + 4);
        processing.alignRight();
        processing.onTextChanged(this::updateMargin);
        add(card, processing, 640, y);
        y += 30;

        Win.add(card, marginInfo, 130, y);
        y += 24;
        Win.add(card, costInfo, 130, y);
        y += 26;

        add(card, rule(), 20, y); y += 14;

        add(card, Ui.caption("売上の税区分"), 20, y + 4);
        add(card, salesTax, 130, y);
        add(card, Ui.caption("仕入の税区分"), 360, y + 4);
        add(card, purchaseTax, 470, y);
        y += 34;

        add(card, Ui.caption("売上科目"), 20, y + 4);
        add(card, salesAccount, 130, y);
        add(card, Ui.caption("仕入科目"), 400, y + 4);
        add(card, purchaseAccount, 470, y);
        y += 34;

        add(card, Ui.caption("表示順"), 20, y + 4);
        order.alignRight();
        add(card, order, 130, y);
        y += 34;

        add(card, Ui.caption("備考"), 20, y + 4);
        add(card, remarks, 130, y);

        page.add(card);
        return page;
    }

    private WPanel buildSupplierPage() {
        var page = new WPanel().back(Ui.Surface).padding(12);

        var card = Ui.card("この商品を仕入れられる取引先 (複数登録できます)");
        card.dock(Dock.FILL);

        var partnerCol = GridColumn.combo("Partner", "仕入先", 200);

        suppliers.columns.addRange(
                partnerCol,
                Ui.col("ItemNo", "先方品番", 130),
                Ui.moneyCol("Price", "仕入単価 (税込)", 124),
                Ui.col("MinQty", "最低数量", 80, true),
                Ui.col("Lead", "納期(日)", 76, true),
                Ui.col("Priority", "優先順位", 88, true),
                GridColumn.check("Primary", "既定", 54),
                GridColumn.check("Active", "有効", 54),
                Ui.col("Remarks", "備考", 240));

        for (var c : suppliers.columns) c.readOnly = false;
        suppliers.setReadOnly(false);
        suppliers.setAllowUserToAddRows(true);
        suppliers.setAllowUserToDeleteRows(true);
        suppliers.onCellValueChanged(e -> {
            if (e.rowIndex < 0) return;
            // 既定の仕入先は 1 件だけ
            if ("Primary".equals(suppliers.columns.get(e.columnIndex).name)
                    && Boolean.TRUE.equals(suppliers.rows.get(e.rowIndex).cells("Primary").getValue())) {
                for (var r : suppliers.rows) {
                    if (r.index() != e.rowIndex && !r.isNewRow()) setIfChanged(r, "Primary", false);
                }
            }
            updateMargin();
        });

        card.add(suppliers);

        var note = new WPanel().dock(Dock.BOTTOM).height(44).back(Ui.Surface);
        Win.add(note, Ui.label("優先順位は小さいほど先に使います。「既定」の仕入先は販売見積で自動的に選ばれます。",
                Ui.FontSub, Ui.TextSub), 4, 14);

        page.add(card);
        page.add(note);
        return page;
    }

    private WPanel buildComponentPage() {
        var page = new WPanel().back(Ui.Surface).padding(12);

        var card = Ui.card("セット品・加工品の中身 (子商品と数量)");
        card.dock(Dock.FILL);

        var childCol = GridColumn.combo("Child", "構成品", 280);

        components.columns.addRange(
                childCol,
                Ui.col("Qty", "数量", 90, true),
                Ui.col("Unit", "単位", 60),
                Ui.moneyCol("UnitCost", "単位原価 (税込)", 124),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.col("Remarks", "備考", 260));

        components.columns.get("Unit").readOnly = true;
        components.columns.get("UnitCost").readOnly = true;
        components.columns.get("Amount").readOnly = true;
        components.setReadOnly(false);
        components.setAllowUserToAddRows(true);
        components.setAllowUserToDeleteRows(true);
        components.onCellValueChanged(e -> {
            if (e.rowIndex >= 0) recalculateComponents();
        });

        card.add(components);

        var note = new WPanel().dock(Dock.BOTTOM).height(44).back(Ui.Surface);
        Win.add(note, Ui.label("構成品の原価を積み上げ、加工費を足したものがこの商品の原価になります (基本情報タブに反映)。",
                Ui.FontSub, Ui.TextSub), 4, 14);

        page.add(card);
        page.add(note);
        return page;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());

        var applyCost = Ui.normalButton("構成から原価を反映", 160);
        applyCost.addActionListener(e -> applyComponentCost());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(applyCost, save, close);
        bottom.add(flow);
        return bottom;
    }

    /**
     * 区切り線。C# 版は Ui.Separator() (Dock = Top) を位置指定で置いていたため、線がカードの上端に寄ってしまい
     * 意図した位置 (金額欄の上下) に出なかった。位置どおりに出し、幅はカードに合わせて伸ばす。
     */
    private static WPanel rule() {
        var p = new WPanel().back(Ui.Border);
        Win.size(p, 760, 1);
        Win.anchor(p, Win.Anchor.TOP, Win.Anchor.LEFT, Win.Anchor.RIGHT);
        return p;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /** C# の DataGridView は値が変わったときだけ CellValueChanged を起こすので、それに合わせて同じ値なら書かない。 */
    private static void setIfChanged(GridRow r, String column, Object value) {
        var old = r.cells(column).getValue();
        if (old instanceof BigDecimal a && value instanceof BigDecimal b && a.compareTo(b) == 0) return;
        if (Objects.equals(old, value)) return;
        r.cells(column).setValue(value);
    }

    /*================================================================
     * マスタの読み込み
     *==============================================================*/

    private void loadMasters() {
        partners = session.master.listPartners();
        allProducts = session.product.listProducts(false);

        var partnerItems = new ArrayList<Object>();
        for (var p : partners) partnerItems.add(p.partnerCode + " " + p.partnerName);
        suppliers.columns.get("Partner").items(partnerItems);

        var childItems = new ArrayList<Object>();
        for (var p : allProducts) {
            if (!Objects.equals(p.productCode, product.productCode)) childItems.add(p.productCode + " " + p.productName);
        }
        components.columns.get("Child").items(childItems);

        for (var t : session.master.listTaxClasses()) {
            salesTax.addItems(t);
            purchaseTax.addItems(t);
        }

        for (var a : session.master.listAccounts().stream().filter(a -> a.isActive).toList()) {
            salesAccount.addItems(a);
            purchaseAccount.addItems(a);
        }
    }

    private void loadProduct() {
        code.setText(product.productCode);
        name.setText(product.productName);
        kana.setText(product.productKana == null ? "" : product.productKana);
        type.setSelectedItem(product.productType);
        if (type.getSelectedIndex() < 0) type.setSelectedIndex(0);
        category.setText(product.categoryName == null ? "" : product.categoryName);
        spec.setText(product.spec == null ? "" : product.spec);
        unit.setText(product.unitName == null ? "" : product.unitName);
        price.setText(Fmt.n0(BigDecimal.valueOf(product.standardPrice.longValue())));
        cost.setText(Fmt.n0(BigDecimal.valueOf(product.standardCost.longValue())));
        processing.setText(Fmt.n0(BigDecimal.valueOf(product.processingCost.longValue())));
        order.setText(String.valueOf(product.displayOrder));
        remarks.setText(product.remarks == null ? "" : product.remarks);
        active.setSelected(product.isActive);

        selectByCode(salesTax, t -> ((TaxClass) t).taxCode, product.taxCode);
        selectByCode(purchaseTax, t -> ((TaxClass) t).taxCode, product.purchaseTaxCode);
        selectByCode(salesAccount, a -> ((Account) a).accountCode, product.salesAccountCode);
        selectByCode(purchaseAccount, a -> ((Account) a).accountCode, product.purchaseAccountCode);

        suppliers.rows.clear();
        for (var s : product.suppliers) {
            var partner = partners.stream().filter(p -> Objects.equals(p.partnerCode, s.partnerCode)).findFirst().orElse(null);
            suppliers.rows.add(
                    partner == null ? "" : partner.partnerCode + " " + partner.partnerName,
                    s.supplierItemNo == null ? "" : s.supplierItemNo, s.purchasePrice, s.minOrderQty, s.leadTimeDays,
                    s.priority, s.isPrimary, s.isActive, s.remarks == null ? "" : s.remarks);
        }

        components.rows.clear();
        for (var c : product.components) {
            var child = allProducts.stream().filter(p -> Objects.equals(p.productCode, c.childProductCode)).findFirst().orElse(null);
            components.rows.add(
                    child == null ? "" : child.productCode + " " + child.productName,
                    c.quantity, child == null || child.unitName == null ? "" : child.unitName,
                    BigDecimal.ZERO, BigDecimal.ZERO, c.remarks == null ? "" : c.remarks);
        }

        updateTypeState();
        recalculateComponents();
    }

    private static void selectByCode(ComboBox combo, Function<Object, String> codeOf, String code) {
        for (var item : combo.items()) {
            var c = codeOf.apply(item);
            if (c != null && c.equalsIgnoreCase(code)) {
                combo.setSelectedItem(item);
                return;
            }
        }
        if (combo.itemCount() > 0) combo.setSelectedIndex(0);
    }

    /*================================================================
     * 計算と表示
     *==============================================================*/

    private String selectedType() {
        return type.getSelectedItem() instanceof String s ? s : Codes.ProductSingle;
    }

    private boolean isComposite() {
        var t = selectedType();
        return Codes.ProductSet.equals(t) || Codes.ProductProcessed.equals(t);
    }

    private void updateTypeState() {
        tabs.setTitleAt(tabs.indexOfComponent(componentPage), isComposite() ? "構成品" : "構成品 (単品では使いません)");
        components.setEnabled(isComposite());
        components.table().setEnabled(isComposite());
        processing.setEnabled(isComposite());
        cost.setReadOnly(isComposite() && components.rows.stream().anyMatch(r -> !r.isNewRow()));
        updateMargin();
    }

    private void recalculateComponents() {
        var byCode = new TreeMap<String, Product>(String.CASE_INSENSITIVE_ORDER);
        for (var p : allProducts) byCode.put(p.productCode, p);
        var total = BigDecimal.ZERO;

        for (var r : components.rows) {
            if (r.isNewRow()) continue;

            var c = codeOf(r.cells("Child").getValue() instanceof String s ? s : null);
            if (c == null) continue;
            var child = byCode.get(c);
            if (child == null) continue;

            var qty = parseDecimal(r.cells("Qty").getValue() == null ? null : r.cells("Qty").getValue().toString());
            if (qty.signum() <= 0) qty = BigDecimal.ONE;

            // 子がセット品なら、その子の積み上げ済み原価を使う
            var unitCost = child.isComposite()
                    ? safeCost(child.productCode, child.standardCost)
                    : child.standardCost;

            setIfChanged(r, "Unit", child.unitName == null ? "" : child.unitName);
            setIfChanged(r, "UnitCost", unitCost);
            setIfChanged(r, "Amount", qty.multiply(unitCost));
            total = total.add(qty.multiply(unitCost));
        }

        updateMargin(total);
    }

    private BigDecimal safeCost(String code, BigDecimal fallback) {
        try {
            return session.product.calculateCost(code).totalCost();
        } catch (Exception ex) {
            return fallback;
        }
    }

    private void updateMargin() {
        updateMargin(null);
    }

    private BigDecimal componentAmounts() {
        var sum = BigDecimal.ZERO;
        for (var r : components.rows) {
            if (!r.isNewRow() && r.cells("Amount").getValue() instanceof BigDecimal d) sum = sum.add(d);
        }
        return sum;
    }

    private void updateMargin(BigDecimal componentCost) {
        var priceValue = parseDecimal(price.getText());
        var processingValue = parseDecimal(processing.getText());

        var comps = componentCost != null ? componentCost : componentAmounts();

        var costValue = isComposite() ? comps.add(processingValue) : parseDecimal(cost.getText());
        var margin = priceValue.subtract(costValue);
        var rate = priceValue.signum() == 0 ? BigDecimal.ZERO
                : Dec.roundHalfUp(Dec.div(margin.multiply(Dec.HUNDRED), priceValue), 1);

        marginInfo.setText("粗利 " + Fmt.n0(margin) + " 円 (粗利率 " + Fmt.n(rate, "0.#") + "%)   ※ 税込どうしの目安");
        marginInfo.setForeground(margin.signum() < 0 ? Ui.Danger : Ui.PrimaryDark);

        costInfo.setText(isComposite()
                ? "原価 " + Fmt.n0(costValue) + " 円 = 構成品 " + Fmt.n0(comps) + " 円 + 加工費 " + Fmt.n0(processingValue) + " 円"
                : "");
    }

    /** 「構成から原価を反映」(テストからも呼ぶ)。 */
    public void applyComponentCost() {
        if (!isComposite()) {
            Ui.warn(this, "単品には構成品がありません。標準原価を直接入力してください。");
            return;
        }

        recalculateComponents();

        var comps = componentAmounts();

        cost.setReadOnly(false);
        cost.setText(Fmt.n0(BigDecimal.valueOf(comps.add(parseDecimal(processing.getText())).longValue())));
        updateMargin();
        Ui.info(this, "構成品の積み上げ結果を標準原価に反映しました。");
    }

    private static String codeOf(String display) {
        return display == null || display.isBlank() ? null : display.split(" ", -1)[0];
    }

    private static BigDecimal parseDecimal(String s) {
        try {
            return new BigDecimal((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static int parseInt(String s) {
        try {
            return Integer.parseInt((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        try {
            product.productCode = code.getText().strip();
            product.productName = name.getText().strip();
            product.productKana = blank(kana.getText());
            product.productType = selectedType();
            product.categoryName = blank(category.getText());
            product.spec = blank(spec.getText());
            product.unitName = blank(unit.getText());
            product.standardPrice = parseDecimal(price.getText());
            product.standardCost = parseDecimal(cost.getText());
            product.processingCost = isComposite() ? parseDecimal(processing.getText()) : BigDecimal.ZERO;
            product.taxCode = salesTax.getSelectedItem() instanceof TaxClass t ? t.taxCode : "";
            product.purchaseTaxCode = purchaseTax.getSelectedItem() instanceof TaxClass t ? t.taxCode : "";
            product.salesAccountCode = salesAccount.getSelectedItem() instanceof Account a ? a.accountCode : "";
            product.purchaseAccountCode = purchaseAccount.getSelectedItem() instanceof Account a ? a.accountCode : "";
            var o = parseInt(order.getText());
            product.displayOrder = o > 0 ? o : 100;
            product.remarks = blank(remarks.getText());
            product.isActive = active.isSelected();

            product.suppliers = collectSuppliers();
            product.components = collectComponents();

            var issues = session.product.validate(product, isNew);
            var warnings = issues.stream().filter(i -> !i.isError).toList();
            if (issues.stream().anyMatch(i -> i.isError)) {
                Ui.warn(this, String.join("\n",
                        issues.stream().filter(i -> i.isError).map(i -> "[" + i.target + "] " + i.message).toList()));
                return;
            }

            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                            + "\n\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.product.save(session.currentUser(), product, isNew));

            setDialogResult(DialogResult.OK);
            close();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private List<ProductSupplier> collectSuppliers() {
        var list = new ArrayList<ProductSupplier>();

        for (var r : suppliers.rows) {
            if (r.isNewRow()) continue;

            var c = codeOf(r.cells("Partner").getValue() instanceof String s ? s : null);
            if (c == null) continue;

            var s = new ProductSupplier();
            s.productCode = product.productCode;
            s.partnerCode = c;
            s.supplierItemNo = blank(text(r, "ItemNo"));
            s.purchasePrice = parseDecimal(text(r, "Price"));
            var q = parseDecimal(text(r, "MinQty"));
            s.minOrderQty = q.signum() > 0 ? q : BigDecimal.ONE;
            s.leadTimeDays = parseInt(text(r, "Lead"));
            var p = parseInt(text(r, "Priority"));
            s.priority = p > 0 ? p : 100;
            s.isPrimary = Boolean.TRUE.equals(r.cells("Primary").getValue());
            s.isActive = !Boolean.FALSE.equals(r.cells("Active").getValue());
            s.remarks = blank(text(r, "Remarks"));
            list.add(s);
        }

        // 既定が未指定なら、優先順位が最も高いものを既定にする
        if (!list.isEmpty() && list.stream().noneMatch(s -> s.isPrimary))
            list.stream().sorted(Comparator.comparingInt(s -> s.priority)).findFirst().get().isPrimary = true;

        return list;
    }

    private List<ProductComponent> collectComponents() {
        var list = new ArrayList<ProductComponent>();
        if (!isComposite()) return list;

        var no = 1;
        for (var r : components.rows) {
            if (r.isNewRow()) continue;

            var c = codeOf(r.cells("Child").getValue() instanceof String s ? s : null);
            if (c == null) continue;

            var x = new ProductComponent();
            x.parentProductCode = product.productCode;
            x.lineNo = no++;
            x.childProductCode = c;
            var q = parseDecimal(text(r, "Qty"));
            x.quantity = q.signum() > 0 ? q : BigDecimal.ONE;
            x.remarks = blank(text(r, "Remarks"));
            list.add(x);
        }

        return list;
    }

    private static String text(GridRow r, String column) {
        var v = r.cells(column).getValue();
        return v == null ? null : v.toString();
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /*--- テスト用 ---*/

    public DataGridView suppliersGrid() {
        return suppliers;
    }

    public DataGridView componentsGrid() {
        return components;
    }

    public ComboBox typeCombo() {
        return type;
    }

    public TextBox codeBox() {
        return code;
    }

    public TextBox nameBox() {
        return name;
    }

    public TextBox priceBox() {
        return price;
    }

    public TextBox costBox() {
        return cost;
    }

    public TextBox processingBox() {
        return processing;
    }

    public JTabbedPane tabs() {
        return tabs;
    }
}
