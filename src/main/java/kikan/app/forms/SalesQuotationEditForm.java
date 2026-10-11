package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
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
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Partner;
import kikan.core.models.Product;
import kikan.core.models.SalesQuotation;
import kikan.core.models.SalesQuotationLine;
import kikan.core.models.TaxClass;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;

/**
 * 販売見積の作成・編集。
 *
 * 1 行に「いくらで売るか」と「どこからいくらで仕入れるか」を並べ、明細ごとの粗利を出す。
 * 商品を選ぶと売価・原価・仕入先が商品マスタから入る (その場で上書きもできる)。
 */
public final class SalesQuotationEditForm extends FormBase {
    private final Session session;
    private final SalesQuotation quote;
    private final boolean readOnly;

    private final JLabel quoteNo = Ui.value("(保存時に採番)");
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final ComboBox partner = Ui.combo(240);
    private final ComboBox dept = Ui.combo(180);
    private final TextBox title = Ui.text(420);
    private final DatePicker date = Ui.datePicker();
    private final DatePicker expiry = Ui.datePicker();
    private final DatePicker delivery = Ui.datePicker();
    private final TextBox place = Ui.text(240);
    private final TextBox terms = Ui.text(240);
    private final TextBox remarks = Ui.text(560);

    private final DataGridView lines = Ui.grid();
    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel margin = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final JLabel linked = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<Partner> partners = new ArrayList<>();
    private List<Product> products = new ArrayList<>();
    private List<TaxClass> taxes = new ArrayList<>();
    private boolean loading;

    /**
     * テスト用 : 入力欄 (Prompt) の代わりに答えを返す関数 (メッセージ, 初期値 → 入力値。null はキャンセル)。
     * null のときは入力画面を出す。
     */
    public static volatile BiFunction<String, String, String> testPrompt;

    public SalesQuotationEditForm(Session session, SalesQuotation quote, boolean readOnly) {
        this.session = session;
        this.quote = quote;
        this.readOnly = readOnly || !quote.isEditable();

        setText(quote.salesQuotationId == 0 ? "販売見積 - 新規" : "販売見積 - " + quote.quoteNo);
        size(1520, 800);
        minimumSize(1100, 640);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        // Dock=Fill を最初に追加する (後から足したものが先にドッキングされるため)
        add(buildLines());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("販売見積",
                "明細ごとに売価と仕入原価を並べて入力すると、粗利がその場で計算されます。受注すると発注・請求へ展開できます。"));

        loadMasters();
        loadQuote();
    }

    /*================================================================
     * 画面の組み立て
     *==============================================================*/

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(156).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        var y = 10;
        add(top, Ui.caption("見積番号"), 16, y + 4);
        add(top, quoteNo, 96, y + 4);
        add(top, Ui.caption("状態"), 260, y + 4);
        add(top, status, 306, y + 4);
        add(top, Ui.caption("見積日"), 420, y + 4);
        add(top, date, 480, y);
        add(top, Ui.caption("有効期限"), 630, y + 4);
        add(top, expiry, 700, y);
        add(top, Ui.caption("納品予定日"), 850, y + 4);
        add(top, delivery, 930, y);
        y += 32;

        add(top, Ui.caption("得意先"), 16, y + 4);
        add(top, partner, 96, y);
        add(top, Ui.caption("部門"), 360, y + 4);
        add(top, dept, 420, y);
        add(top, Ui.caption("支払条件"), 630, y + 4);
        add(top, terms, 700, y);
        y += 32;

        add(top, Ui.caption("件名"), 16, y + 4);
        add(top, title, 96, y);
        add(top, Ui.caption("納品場所"), 540, y + 4);
        add(top, place, 610, y);
        y += 32;

        add(top, Ui.caption("備考"), 16, y + 4);
        add(top, remarks, 96, y);
        Win.add(top, linked, 680, y + 4);

        return top;
    }

    private WPanel buildLines() {
        var card = Ui.card("明細 (売価と仕入原価)");
        card.dock(Dock.FILL);

        var productCol = GridColumn.combo("Product", "商品", 168);
        var taxCol = GridColumn.combo("Tax", "税区分", 108);
        var supplierCol = GridColumn.combo("Supplier", "仕入先", 146);

        // 粗利まで横スクロールなしで見えるよう、幅は控えめにそろえる
        lines.columns.addRange(
                productCol,
                Ui.col("Item", "品名", 150),
                Ui.col("Spec", "規格", 96),
                Ui.col("Qty", "数量", 64, true),
                Ui.col("Unit", "単位", 58),
                Ui.moneyCol("Price", "売単価", 100),
                Ui.moneyCol("Amount", "売価金額", 104),
                taxCol,
                supplierCol,
                Ui.moneyCol("CostPrice", "仕入単価", 100),
                Ui.moneyCol("CostAmount", "原価金額", 104),
                Ui.moneyCol("Profit", "粗利", 104),
                Ui.col("Rate", "粗利率", 72, true),
                Ui.col("Remarks", "備考", 100));

        for (var ro : new String[] {"Amount", "CostAmount", "Profit", "Rate"})
            lines.columns.get(ro).readOnly = true;

        lines.setAllowUserToAddRows(!readOnly);
        lines.setAllowUserToDeleteRows(!readOnly);
        lines.setReadOnly(readOnly);
        lines.onCellValueChanged(e -> {
            if (loading || e.rowIndex < 0) return;

            if ("Product".equals(lines.columns.get(e.columnIndex).name)) applyProduct(e.rowIndex);
            recalculateRow(e.rowIndex);
            updateTotals();
        });

        card.add(lines);
        return card;
    }

    private WPanel buildBottom() {
        // 最小幅 (1100) ではボタンと合計表示が並びきらないため、そのときは合計表示を下の行へ回す (C# は重なる)
        var bottom = new G5aLayout.StackBar(92, 52, 8);
        bottom.back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save());

        var submit = Ui.normalButton("提出済にする", 120);
        submit.addActionListener(e -> changeStatus(() -> session.salesQuote.submit(session.currentUser(), quote.salesQuotationId), "提出済にしました。"));

        var accept = Ui.normalButton("受注する", 100);
        accept.addActionListener(e -> accept());

        var lose = Ui.normalButton("失注にする", 110);
        lose.addActionListener(e -> lose());

        var reset = Ui.normalButton("判断を取消", 110);
        reset.addActionListener(e -> changeStatus(() -> session.salesQuote.resetDecision(session.currentUser(), quote.salesQuotationId), "提出済に戻しました。"));

        var order = Ui.normalButton("発注を作成", 110);
        order.addActionListener(e -> createOrders());

        var invoice = Ui.normalButton("請求書を作成", 120);
        invoice.addActionListener(e -> createInvoice());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        if (readOnly)
            flow.addAll(accept, lose, reset, order, invoice, close);
        else
            flow.addAll(save, submit, accept, lose, reset, order, invoice, close);
        var right = new WPanel().dock(Dock.RIGHT).back(Ui.Surface);
        Win.add(right, totals, 0, 8);
        Win.add(right, margin, 0, 34);
        bottom.set(flow, right, 560);

        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /** C# の DataGridView は値が変わったときだけ CellValueChanged を起こすので、同じ値なら書かない。 */
    private static void setIfChanged(GridRow r, String column, Object value) {
        var old = r.cells(column).getValue();
        if (old instanceof BigDecimal a && value instanceof BigDecimal b && a.compareTo(b) == 0) return;
        if (Objects.equals(old, value)) return;
        r.cells(column).setValue(value);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadMasters() {
        partners = session.master.listPartners();
        products = session.product.listProducts();
        taxes = session.master.listTaxClasses();

        for (var p : partners) partner.addItems(p);
        for (var d : session.master.listDepartments()) dept.addItems(d);

        var productItems = new ArrayList<Object>();
        productItems.add("");
        for (var p : products) productItems.add(p.productCode + " " + p.productName);
        lines.columns.get("Product").items(productItems);

        var taxItems = new ArrayList<Object>();
        for (var t : taxes) taxItems.add(t.taxCode + " " + t.taxName);
        lines.columns.get("Tax").items(taxItems);

        var supplierItems = new ArrayList<Object>();
        supplierItems.add("");
        for (var p : partners) supplierItems.add(p.partnerCode + " " + p.partnerName);
        lines.columns.get("Supplier").items(supplierItems);
    }

    private void loadQuote() {
        loading = true;

        quoteNo.setText(quote.quoteNo == null || quote.quoteNo.isEmpty() ? "(保存時に採番)" : quote.quoteNo);
        status.setText(quote.statusName());
        status.setForeground(switch (quote.status) {
            case Codes.SqAccepted -> Ui.Accent;
            case Codes.SqLost, Codes.SqCanceled -> Ui.TextSub;
            case Codes.SqSubmitted -> Ui.Warning;
            default -> Ui.TextMain;
        });

        var sel = partners.stream().filter(p -> Objects.equals(p.partnerCode, quote.partnerCode)).findFirst().orElse(null);
        if (sel != null) partner.setSelectedItem(sel);
        else partner.setSelectedIndex(-1);
        for (var item : dept.items())
            if (item instanceof Department d && Objects.equals(d.deptCode, quote.deptCode)) dept.setSelectedItem(item);

        title.setText(quote.title);
        date.setValue(quote.quoteDate);
        expiry.setValue(quote.expiryDate != null ? quote.expiryDate : quote.quoteDate.plusDays(30));
        delivery.setValue(quote.deliveryDate != null ? quote.deliveryDate : quote.quoteDate.plusDays(14));
        place.setText(quote.deliveryPlace == null ? "" : quote.deliveryPlace);
        terms.setText(quote.paymentTerms == null ? "" : quote.paymentTerms);
        remarks.setText(quote.remarks == null ? "" : quote.remarks);

        for (var c : new JComponent[] {partner, dept, title, date, expiry, delivery, place, terms, remarks})
            c.setEnabled(!readOnly);

        lines.rows.clear();
        for (var l : quote.lines) addRow(l);

        if (quote.salesQuotationId != 0) {
            var lk = session.salesQuote.listLinked(quote.salesQuotationId);
            var parts = new ArrayList<String>();
            if (!lk.orders().isEmpty()) parts.add("発注 " + String.join(", ", lk.orders().stream().map(o -> o.no()).toList()));
            if (!lk.invoices().isEmpty()) parts.add("請求 " + String.join(", ", lk.invoices().stream().map(i -> i.no()).toList()));
            linked.setText(parts.isEmpty() ? "" : "展開済み : " + String.join("   ", parts));
        }

        loading = false;
        recalculateAll();
    }

    private void addRow(SalesQuotationLine l) {
        var product = products.stream().filter(p -> Objects.equals(p.productCode, l.productCode)).findFirst().orElse(null);
        var tax = taxes.stream().filter(t -> Objects.equals(t.taxCode, l.taxCode)).findFirst().orElse(null);
        var supplier = partners.stream().filter(p -> Objects.equals(p.partnerCode, l.supplierPartnerCode)).findFirst().orElse(null);

        lines.rows.add(
                product == null ? "" : product.productCode + " " + product.productName,
                l.itemName, l.spec == null ? "" : l.spec, l.quantity, l.unitName == null ? "" : l.unitName,
                l.unitPrice, l.amount,
                tax == null ? "" : tax.taxCode + " " + tax.taxName,
                supplier == null ? "" : supplier.partnerCode + " " + supplier.partnerName,
                l.costUnitPrice, l.costAmount, l.grossProfit(), Fmt.n(l.marginRate(), "0.#") + "%",
                l.remarks == null ? "" : l.remarks);
    }

    /*================================================================
     * 明細の計算
     *==============================================================*/

    /** 商品を選んだときに、売価・原価・仕入先・税区分を商品マスタから入れる。 */
    private void applyProduct(int rowIndex) {
        var row = lines.rows.get(rowIndex);
        var c = codeOf(row.cells("Product").getValue() instanceof String s ? s : null);
        if (c == null) return;

        var d = dept.getSelectedItem() instanceof Department dd ? dd.deptCode : session.currentUser().deptCode;

        try {
            var qty = parseDecimal(text(row, "Qty"));
            var line = session.salesQuote.buildLine(c, qty.signum() <= 0 ? BigDecimal.ONE : qty, d);

            loading = true;
            setIfChanged(row, "Item", line.itemName);
            setIfChanged(row, "Spec", line.spec == null ? "" : line.spec);
            setIfChanged(row, "Qty", line.quantity);
            setIfChanged(row, "Unit", line.unitName == null ? "" : line.unitName);
            setIfChanged(row, "Price", line.unitPrice);
            setIfChanged(row, "CostPrice", line.costUnitPrice);

            var tax = taxes.stream().filter(t -> Objects.equals(t.taxCode, line.taxCode)).findFirst().orElse(null);
            if (tax != null) setIfChanged(row, "Tax", tax.taxCode + " " + tax.taxName);

            var supplier = partners.stream().filter(p -> Objects.equals(p.partnerCode, line.supplierPartnerCode)).findFirst().orElse(null);
            setIfChanged(row, "Supplier", supplier == null ? "" : supplier.partnerCode + " " + supplier.partnerName);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        } finally {
            loading = false;
        }
    }

    private void recalculateRow(int rowIndex) {
        var row = lines.rows.get(rowIndex);
        if (row.isNewRow()) return;

        var qty = parseDecimal(text(row, "Qty"));
        var price = parseDecimal(text(row, "Price"));
        var cost = parseDecimal(text(row, "CostPrice"));

        var amount = Dec.roundHalfUp(qty.multiply(price));
        var costAmount = Dec.roundHalfUp(qty.multiply(cost));

        // 画面では税込どうしの差で概算を出す。正確な粗利は保存時に税抜で計算し直す
        var profit = amount.subtract(costAmount);
        var rate = amount.signum() == 0 ? BigDecimal.ZERO : Dec.roundHalfUp(Dec.div(profit.multiply(Dec.HUNDRED), amount), 1);

        setIfChanged(row, "Amount", amount);
        setIfChanged(row, "CostAmount", costAmount);
        setIfChanged(row, "Profit", profit);
        setIfChanged(row, "Rate", Fmt.n(rate, "0.#") + "%");
        row.cells("Profit").style().foreColor = profit.signum() < 0 ? Ui.Danger : Ui.TextMain;
    }

    private void recalculateAll() {
        for (var i = 0; i < lines.rows.count(); i++) recalculateRow(i);
        updateTotals();
        lines.refresh();
    }

    private void updateTotals() {
        var amount = BigDecimal.ZERO;
        var cost = BigDecimal.ZERO;

        for (var r : lines.rows) {
            if (r.isNewRow()) continue;
            if (r.cells("Amount").getValue() instanceof BigDecimal a) amount = amount.add(a);
            if (r.cells("CostAmount").getValue() instanceof BigDecimal c) cost = cost.add(c);
        }

        var profit = amount.subtract(cost);
        var rate = amount.signum() == 0 ? BigDecimal.ZERO : Dec.roundHalfUp(Dec.div(profit.multiply(Dec.HUNDRED), amount), 1);

        totals.setText("売価合計 " + Fmt.n0(amount) + " 円 (税込)   原価合計 " + Fmt.n0(cost) + " 円 (税込)");
        margin.setText("粗利 (税込ベースの概算) " + Fmt.n0(profit) + " 円   粗利率 " + Fmt.n(rate, "0.#") + "%"
                + (quote.salesQuotationId == 0 ? "" : "   ※ 保存済みの税抜粗利 " + Fmt.n0(quote.grossProfit) + " 円"));
        margin.setForeground(profit.signum() < 0 ? Ui.Danger : Ui.PrimaryDark);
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

    private static String text(GridRow r, String column) {
        var v = r.cells(column).getValue();
        return v == null ? null : v.toString();
    }

    /*================================================================
     * 保存と状態変更
     *==============================================================*/

    private boolean collectInto(SalesQuotation q) {
        if (!(partner.getSelectedItem() instanceof Partner p)) {
            Ui.warn(this, "得意先を選択してください。");
            return false;
        }

        q.partnerCode = p.partnerCode;
        q.partnerName = p.partnerName;
        q.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : session.currentUser().deptCode;
        q.title = title.getText().strip();
        q.quoteDate = date.getValue();
        q.expiryDate = expiry.getValue();
        q.deliveryDate = delivery.getValue();
        q.deliveryPlace = blank(place.getText());
        q.paymentTerms = blank(terms.getText());
        q.remarks = blank(remarks.getText());

        q.lines.clear();
        var no = 1;

        for (var r : lines.rows) {
            if (r.isNewRow()) continue;

            var item = text(r, "Item");
            item = item == null ? null : item.strip();
            if (item == null || item.isBlank()) continue;

            var taxCode = codeOf(r.cells("Tax").getValue() instanceof String s ? s : null);
            if (taxCode == null) {
                Ui.warn(this, "明細 " + no + " の税区分を選択してください。");
                return false;
            }

            var l = new SalesQuotationLine();
            l.lineNo = no++;
            l.productCode = codeOf(r.cells("Product").getValue() instanceof String s ? s : null);
            l.itemName = item;
            l.spec = blank(text(r, "Spec"));
            var qty = parseDecimal(text(r, "Qty"));
            l.quantity = qty.signum() > 0 ? qty : BigDecimal.ONE;
            l.unitName = blank(text(r, "Unit"));
            l.unitPrice = parseDecimal(text(r, "Price"));
            l.taxCode = taxCode;
            l.supplierPartnerCode = codeOf(r.cells("Supplier").getValue() instanceof String s ? s : null);
            l.costUnitPrice = parseDecimal(text(r, "CostPrice"));
            l.accountCode = resolveAccount(l.productCode);
            l.deptCode = q.deptCode;
            l.remarks = blank(text(r, "Remarks"));
            q.lines.add(l);
        }

        return true;
    }

    private String resolveAccount(String productCode) {
        if (productCode != null) {
            var p = products.stream().filter(x -> Objects.equals(x.productCode, productCode)).findFirst().orElse(null);
            if (p != null) return p.salesAccountCode;
        }
        return session.master.getConfig(Codes.CfgAccSales, "4120");
    }

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        try {
            if (!collectInto(quote)) return;

            var issues = session.salesQuote.validate(quote);
            if (issues.stream().anyMatch(i -> i.isError)) {
                Ui.warn(this, String.join("\n",
                        issues.stream().filter(i -> i.isError).map(i -> "[" + i.target + "] " + i.message).toList()));
                return;
            }

            var warnings = issues.stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                            + "\n\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.salesQuote.save(session.currentUser(), quote));

            setDialogResult(DialogResult.OK);
            close();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void changeStatus(Runnable action, String message) {
        if (quote.salesQuotationId == 0) {
            Ui.warn(this, "先に見積を保存してください。");
            return;
        }

        try {
            Ui.busy(this, action);
            Ui.info(this, message);
            setDialogResult(DialogResult.OK);
            close();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 「提出済にする」(テストからも呼ぶ)。 */
    public void submit() {
        changeStatus(() -> session.salesQuote.submit(session.currentUser(), quote.salesQuotationId), "提出済にしました。");
    }

    /** 「受注する」(テストからも呼ぶ)。 */
    public void accept() {
        if (quote.salesQuotationId == 0) {
            Ui.warn(this, "先に見積を保存してください。");
            return;
        }

        var note = prompt("受注のメモ (有効期限切れの場合は理由が必要です)", "");
        if (note == null) return;

        changeStatus(() -> session.salesQuote.accept(session.currentUser(), quote.salesQuotationId, note),
                "受注にしました。発注・請求へ展開できます。");
    }

    /** 「失注にする」(テストからも呼ぶ)。 */
    public void lose() {
        if (quote.salesQuotationId == 0) {
            Ui.warn(this, "先に見積を保存してください。");
            return;
        }

        var reason = prompt("失注の理由を入力してください", "");
        if (reason == null || reason.isBlank()) return;

        changeStatus(() -> session.salesQuote.lose(session.currentUser(), quote.salesQuotationId, reason),
                "失注にしました。");
    }

    /*================================================================
     * 発注・請求への展開
     *==============================================================*/

    /** 「発注を作成」(テストからも呼ぶ)。 */
    public void createOrders() {
        if (quote.salesQuotationId == 0) {
            Ui.warn(this, "先に見積を保存してください。");
            return;
        }

        try {
            var orders = Ui.busyResult(this, () -> session.salesQuote.buildOrders(quote.salesQuotationId));

            var summary = String.join("\n", orders.stream().map(o ->
                    "　" + (o.partnerName == null ? "" : o.partnerName) + " : 明細 " + o.lines.size() + " 件 / "
                            + Fmt.n0(Dec.sum(o.lines, l -> l.quantity.multiply(l.unitPrice))) + " 円").toList());

            if (!Ui.confirm(this,
                    "仕入先ごとに " + orders.size() + " 件の発注 (未発注) を作成します。" + "\n\n"
                            + summary + "\n\n"
                            + "作成後、発注管理の画面で内容を確認して確定してください。よろしいですか?")) {
                return;
            }

            var created = new ArrayList<String>();
            Ui.busy(this, () -> {
                for (var o : orders) {
                    session.order.save(session.currentUser(), o);
                    created.add(o.orderNo);
                }
            });

            Ui.info(this, "発注を作成しました。" + "\n" + String.join("\n", created));
            loadQuote();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 「請求書を作成」(テストからも呼ぶ)。 */
    public void createInvoice() {
        if (quote.salesQuotationId == 0) {
            Ui.warn(this, "先に見積を保存してください。");
            return;
        }

        try {
            var inv = Ui.busyResult(this, () -> session.salesQuote.buildInvoice(quote.salesQuotationId));

            if (!Ui.confirm(this,
                    "この見積から請求書 (未発行) を作成します。" + "\n"
                            + "　得意先 : " + (inv.partnerName == null ? "" : inv.partnerName) + "\n"
                            + "　明細   : " + inv.lines.size() + " 件" + "\n"
                            + "　入金期日 : " + Fmt.d(inv.dueDate, "yyyy/MM/dd") + "\n\n"
                            + "よろしいですか?")) {
                return;
            }

            var id = new int[1];
            Ui.busy(this, () -> id[0] = session.invoice.save(session.currentUser(), inv));

            var saved = session.invoice.get(id[0]);
            Ui.info(this, "請求書 " + (saved == null ? "" : saved.invoiceNo) + " を作成しました。"
                    + "\n" + "請求業務の画面で内容を確認して発行してください。");
            loadQuote();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*================================================================
     * 補助
     *==============================================================*/

    private String prompt(String message, String initial) {
        var hook = testPrompt;
        if (hook != null) return hook.apply(message, initial);

        var dlg = new FormBase();
        dlg.setText("入力");
        dlg.sizable(false);
        dlg.size(520, 190);
        dlg.backColor(Ui.Surface);
        dlg.font(Ui.FontBase);

        var label = Ui.label(message, Ui.FontBase, Ui.TextMain);
        var text = Ui.text(460);
        text.setText(initial);

        var ok = Ui.primaryButton("OK", 100);
        ok.addActionListener(e -> dlg.setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("キャンセル", 100);
        cancel.addActionListener(e -> dlg.setDialogResult(DialogResult.CANCEL));

        Win.add(dlg.content(), label, 16, 16);
        Win.add(dlg.content(), text, 16, 46);
        Win.add(dlg.content(), ok, 270, 96);
        Win.add(dlg.content(), cancel, 380, 96);
        dlg.acceptButton(ok);
        dlg.cancelButton(cancel);

        return dlg.showDialog(this) == DialogResult.OK ? text.getText().strip() : null;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /*--- テスト用 ---*/

    public DataGridView linesGrid() {
        return lines;
    }

    public ComboBox partnerCombo() {
        return partner;
    }

    public TextBox titleBox() {
        return title;
    }

    public JLabel totalsLabel() {
        return totals;
    }

    public JLabel marginLabel() {
        return margin;
    }
}
