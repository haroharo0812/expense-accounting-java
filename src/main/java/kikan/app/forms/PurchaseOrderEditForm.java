package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.EvidencePanel;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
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
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.EvidenceSource;
import kikan.core.models.GeneralRequest;
import kikan.core.models.GeneralRequestFilter;
import kikan.core.models.Partner;
import kikan.core.models.PurchaseOrder;
import kikan.core.models.PurchaseOrderLine;
import kikan.core.models.TaxClass;
import kikan.core.services.BusinessException;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.KeyStroke;
import java.awt.Color;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** 発注の入力。明細ごとに検収時の計上科目を指定する。 */
public final class PurchaseOrderEditForm extends FormBase {
    private final Session session;
    private final PurchaseOrder order;

    private final ComboBox partner = Ui.combo(240);
    private final ComboBox dept = Ui.combo(180);
    private final TextBox title = Ui.text(420);
    private final DatePicker date = Ui.datePicker();
    private final JCheckBox hasDelivery = new JCheckBox("納期");
    private final DatePicker deliveryDate = Ui.datePicker();
    private final TextBox deliveryPlace = Ui.text(240);
    private final TextBox paymentTerms = Ui.text(220);
    private final ComboBox request = Ui.combo(360);
    private final JLabel quotationLabel = Ui.label("", Ui.FontBase, Ui.Accent);
    private final TextBox remarks = Ui.text(560);

    private final DataGridView lines = new DataGridView();
    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.Warning);
    private final EvidencePanel evidence;

    private List<TaxClass> taxes = new ArrayList<>();
    private List<Account> accounts = new ArrayList<>();
    private boolean loading;

    public PurchaseOrderEditForm(Session session, PurchaseOrder order) {
        this.session = session;
        this.order = order;
        evidence = new EvidencePanel(session, EvidenceSource.PurchaseOrder);

        setText(order.purchaseOrderId == 0 ? "発注の作成" : "発注の編集 - " + order.orderNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(1140, 870);   // C# は 1140×740。証憑の一覧が見えるよう証憑欄を高くした分だけ広げる
        minimumSize(1000, 790);

        hasDelivery.setFont(Ui.FontBase);
        hasDelivery.setOpaque(false);

        // Dock=Fill の領域を最初に登録する (WinForms は後から追加した控除ほど先にドッキングする)
        buildLines();
        buildBottom();
        buildHeader();

        loadData();
    }

    /*================================================================
     * 画面の組み立て
     *==============================================================*/

    private void buildHeader() {
        var card = Ui.card("発注の内容");
        card.dock(Dock.TOP).height(236);

        var y1 = 44;
        Win.add(card, Ui.caption("発注先 *"), 16, y1 + 4);
        Win.add(card, partner, 100, y1);
        Win.add(card, Ui.caption("負担部門 *"), 360, y1 + 4);
        Win.add(card, dept, 440, y1);
        Win.add(card, Ui.caption("発注日 *"), 640, y1 + 4);
        Win.add(card, date, 706, y1);

        var y2 = y1 + 38;
        Win.add(card, Ui.caption("件名 *"), 16, y2 + 4);
        Win.add(card, title, 100, y2);
        Win.add(card, hasDelivery, 544, y2 + 4);
        Win.add(card, deliveryDate, 604, y2);
        Win.add(card, Ui.caption("納入場所"), 752, y2 + 4);
        Win.add(card, deliveryPlace, 820, y2);

        var y3 = y2 + 38;
        Win.add(card, Ui.caption("根拠の申請"), 16, y3 + 4);
        Win.add(card, request, 100, y3);
        Win.add(card, Ui.caption("支払条件"), 480, y3 + 4);
        Win.add(card, paymentTerms, 552, y3);
        Win.add(card, quotationLabel, 790, y3 + 4);

        var y4 = y3 + 38;
        Win.add(card, Ui.caption("備考"), 16, y4 + 4);
        Win.add(card, remarks, 100, y4);

        Win.add(card, note, 100, y4 + 34);

        hasDelivery.addItemListener(e -> deliveryDate.setEnabled(hasDelivery.isSelected()));
        partner.onSelectedIndexChanged(() -> {
            updateNote();
            recalculate();
        });
        date.onValueChanged(this::recalculate);

        add(card);
    }

    private void buildLines() {
        var card = Ui.card("明細 (単価・金額は税込。計上科目は検収時の借方科目)");
        card.dock(Dock.FILL);

        Win.dock(lines, Dock.FILL);
        lines.setFont(Ui.FontBase);
        lines.setBackgroundColor(Color.WHITE);
        lines.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        lines.setAllowUserToAddRows(false);
        lines.setAllowUserToDeleteRows(false);
        lines.setReadOnly(false);
        lines.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        lines.setMultiSelect(false);
        lines.setAutoSizeColumnsMode(DataGridView.AutoSizeColumns.NONE);
        lines.setColumnHeadersHeight(32);
        lines.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        lines.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        lines.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        lines.setGridColor(Ui.Border);
        lines.setRowHeight(26);

        var item = GridColumn.text("Item", "品名 *", 190);
        var spec = GridColumn.text("Spec", "仕様・型番", 150);
        var qty = GridColumn.text("Qty", "数量", 72);
        qty.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var unit = GridColumn.text("Unit", "単位", 52);
        var price = GridColumn.text("Price", "単価 (税込)", 104);
        price.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var amount = GridColumn.text("Amount", "金額 (税込)", 104).readOnly(true);
        amount.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        amount.defaultCellStyle.format = "#,##0";
        amount.defaultCellStyle.backColor = Ui.GridAlt;
        var account = GridColumn.combo("Account", "計上科目 *", 180);
        var tax = GridColumn.combo("Tax", "税区分", 126);
        var noteCol = GridColumn.text("Note", "摘要", 130);

        lines.columns.addRange(item, spec, qty, unit, price, amount, account, tax, noteCol);
        lines.onCellEndEdit(e -> recalculate());
        lines.onDataError(() -> { });

        card.add(lines);

        var bar = new FlowPanel().dock(Dock.BOTTOM).height(42).wrap(false).back(Color.WHITE).padding(0, 6, 0, 0);
        var addBtn = Ui.normalButton("行追加 (F2)", 110);
        addBtn.addActionListener(e -> addLine());
        var del = Ui.normalButton("行削除", 90);
        del.addActionListener(e -> deleteLine());
        var applyAcc = Ui.normalButton("科目を全行に反映", 150);
        applyAcc.addActionListener(e -> applyAccountToAll());
        bar.addAll(addBtn, del, applyAcc);

        Win.margin(totals, 24, 10, 0, 0);
        bar.add(totals);
        card.add(bar);

        add(card);

        onKey(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), () -> {
            if (!lines.isCurrentCellInEditMode()) addLine();
        });
    }

    private void buildBottom() {
        var evidenceCard = Ui.card("証憑 (注文書・仕様書など)");
        // C# は 132 だが、証憑パネルのボタン列 (折り返し 84) と集計行で埋まり一覧が見えないため高くする
        evidenceCard.dock(Dock.BOTTOM).height(262);
        Win.dock(evidence, Dock.FILL);
        evidenceCard.add(evidence);
        add(evidenceCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 120);
        save.addActionListener(e -> save());

        var close = Ui.normalButton("閉じる", 100);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, close);
        bottom.add(flow);
        add(bottom);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadData() {
        loading = true;
        try {
            for (var p : session.master.listPartners()) partner.addItems(p);
            for (var d : session.master.listDepartments()) dept.addItems(d);

            taxes = session.master.listTaxClasses();
            accounts = new ArrayList<>(session.master.listAccounts().stream().filter(a -> !a.isControl).toList());

            lines.columns.get("Tax").items(taxes)
                    .displayMember(t -> ((TaxClass) t).taxName)
                    .valueMember(t -> ((TaxClass) t).taxCode);

            lines.columns.get("Account").items(accounts)
                    .displayMember(a -> ((Account) a).accountName)
                    .valueMember(a -> ((Account) a).accountCode);

            // 承認済みを先頭に並べる。未承認でも紐づけ自体は許し、発注確定の時点で承認済みかを判定する
            request.addItems("(紐づけない)");
            var filter = new GeneralRequestFilter();
            filter.from = LocalDate.now().plusYears(-1);
            filter.to = LocalDate.now().plusYears(1);
            var requests = new ArrayList<>(session.general.search(filter));
            requests.sort(Comparator.comparing((GeneralRequest r) -> Codes.ReqApproved.equals(r.status)).reversed()
                    .thenComparing(Comparator.comparing((GeneralRequest r) -> r.requestDate,
                            Comparator.nullsFirst(Comparator.<LocalDate>naturalOrder())).reversed()));
            for (var r : requests) request.addItems(r);
            request.setSelectedIndex(0);

            var o = order;
            if (o.partnerCode != null && !o.partnerCode.isEmpty()) {
                partner.setSelectedItem(partner.items().stream()
                        .filter(x -> x instanceof Partner p && p.partnerCode.equals(o.partnerCode)).findFirst().orElse(null));
            }

            var deptCode = o.deptCode == null || o.deptCode.isEmpty() ? session.currentUser().deptCode : o.deptCode;
            dept.setSelectedItem(dept.items().stream()
                    .filter(x -> x instanceof Department d && d.deptCode.equals(deptCode)).findFirst().orElse(null));
            if (dept.getSelectedItem() == null && dept.getItemCount() > 0) dept.setSelectedIndex(0);

            title.setText(o.title);
            date.setValue(o.orderDate == null ? LocalDate.now() : o.orderDate);
            hasDelivery.setSelected(o.deliveryDate != null);
            deliveryDate.setValue(o.deliveryDate != null ? o.deliveryDate : LocalDate.now().plusDays(14));
            deliveryDate.setEnabled(hasDelivery.isSelected());
            deliveryPlace.setText(o.deliveryPlace == null ? "" : o.deliveryPlace);
            paymentTerms.setText(o.paymentTerms == null ? "" : o.paymentTerms);
            remarks.setText(o.remarks == null ? "" : o.remarks);

            quotationLabel.setText(o.quotationNo == null ? "" : "見積 " + o.quotationNo + " より");

            if (o.requestId != null) {
                var reqId = o.requestId;
                var match = request.items().stream()
                        .filter(x -> x instanceof GeneralRequest r && r.requestId == reqId).findFirst().orElse(null);
                if (match != null) request.setSelectedItem(match);
            }

            for (var l : o.lines) addLine(l);
            if (lines.rows.count() == 0) addLine();
        } finally {
            loading = false;
        }

        updateNote();
        recalculate();

        if (order.purchaseOrderId != 0) evidence.bind(order.purchaseOrderId);
    }

    /** 行を足す (テストからも呼ぶ)。 */
    public void addLine() {
        addLine(null);
    }

    private void addLine(PurchaseOrderLine line) {
        var defaultTax = taxes.stream().filter(t -> "T10".equals(t.taxCode)).map(t -> t.taxCode).findFirst()
                .orElse(taxes.isEmpty() ? "" : taxes.get(0).taxCode);

        String defaultAccount = line != null ? line.accountCode : null;
        if (defaultAccount == null && lines.rows.count() > 0) {
            var v = lines.rows.get(lines.rows.count() - 1).cells("Account").getValue();
            defaultAccount = v == null ? null : v.toString();
        }
        if (defaultAccount == null)
            defaultAccount = accounts.stream().filter(a -> a.accountType == Codes.TypeExpense).map(a -> a.accountCode).findFirst().orElse(null);
        if (defaultAccount == null)
            defaultAccount = accounts.isEmpty() ? "" : accounts.get(0).accountCode;

        var i = lines.rows.add(
                line == null ? "" : line.itemName,
                line == null || line.spec == null ? "" : line.spec,
                line == null ? "1" : formatQuantity(line.quantity),
                line == null || line.unitName == null ? "" : line.unitName,
                line == null ? "0" : Fmt.n(line.unitPrice, "#,##0"),
                line == null ? BigDecimal.ZERO : line.amount,
                defaultAccount,
                line == null ? defaultTax : line.taxCode,
                line == null || line.remarks == null ? "" : line.remarks);

        lines.rows.get(i).tag = line == null ? 0 : line.orderLineId;
    }

    private void deleteLine() {
        var cur = lines.getCurrentRow();
        if (cur == null) return;
        if (lines.rows.count() <= 1) {
            cur.cells("Item").setValue("");
            cur.cells("Price").setValue("0");
            recalculate();
            return;
        }

        lines.rows.remove(cur);
        recalculate();
    }

    /** 選択中の行の計上科目を、他のすべての行にも設定する (テストからも呼ぶ)。 */
    public void applyAccountToAll() {
        var cur = lines.getCurrentRow();
        if (cur == null || !(cur.cells("Account").getValue() instanceof String code) || code.isEmpty()) {
            Ui.warn(this, "反映元にする行の計上科目を選択してください。");
            return;
        }

        for (var row : lines.rows) row.cells("Account").setValue(code);
        recalculate();
    }

    /*================================================================
     * 計算・表示
     *==============================================================*/

    private void updateNote() {
        var p = partner.getSelectedItem() instanceof Partner x ? x : null;
        if (p == null) {
            note.setText("");
            return;
        }

        var terms = p.hasPaymentTerms()
                ? "支払条件 " + p.paymentTermsText() + " → 検収日基準の支払期日は自動で計算されます。"
                : "支払条件が未設定のため、支払期日は翌月末になります。";

        note.setText(p.hasInvoiceReg()
                ? terms
                : "※ " + p.partnerName + " は適格請求書発行事業者ではありません。控除できない消費税は費用に算入されます。   " + terms);
        note.setForeground(p.hasInvoiceReg() ? Ui.TextSub : Ui.Warning);
    }

    private void recalculate() {
        if (loading) return;

        var o = collect();
        try {
            session.order.recalculate(o);
        } catch (BusinessException ex) {
            return;
        }

        for (var i = 0; i < lines.rows.count() && i < o.lines.size(); i++)
            lines.rows.get(i).cells("Amount").setValue(o.lines.get(i).amount);

        var text = "税込合計 " + Fmt.n0(o.amount) + " 円   (税抜 " + Fmt.n0(o.netAmount) + " 円 / 消費税 " + Fmt.n0(o.taxAmount) + " 円)";
        if (o.nonDeductibleTax.signum() > 0)
            text += "   ※ 控除対象外 " + Fmt.n0(o.nonDeductibleTax) + " 円は費用算入";
        totals.setText(text);
    }

    private PurchaseOrder collect() {
        var deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : session.currentUser().deptCode;
        var sp = partner.getSelectedItem() instanceof Partner x ? x : null;

        var o = new PurchaseOrder();
        o.purchaseOrderId = order.purchaseOrderId;
        o.orderNo = order.orderNo;
        o.status = order.status;
        o.createdByUserId = order.createdByUserId;
        o.rowVer = order.rowVer;
        o.quotationId = order.quotationId;
        o.quotationNo = order.quotationNo;
        o.partnerCode = sp != null ? sp.partnerCode : "";
        o.partnerName = sp != null ? sp.partnerName : null;
        o.deptCode = deptCode;
        o.title = title.getText().strip();
        o.orderDate = date.getValue();
        o.deliveryDate = hasDelivery.isSelected() ? deliveryDate.getValue() : null;
        o.deliveryPlace = blank(deliveryPlace.getText());
        o.paymentTerms = blank(paymentTerms.getText());
        o.remarks = blank(remarks.getText());
        o.requestId = request.getSelectedItem() instanceof GeneralRequest r ? r.requestId : null;

        for (var row : lines.rows) {
            var name = Objects.toString(row.cells("Item").getValue(), "").strip();
            var price = parseDecimal(row.cells("Price").getValue());
            var qty = parseDecimal(row.cells("Qty").getValue());

            if (name.isEmpty() && price.signum() == 0) continue;

            var l = new PurchaseOrderLine();
            l.orderLineId = row.tag instanceof Integer id ? id : 0;
            l.itemName = name;
            l.spec = blank(Objects.toString(row.cells("Spec").getValue(), null));
            l.quantity = qty.signum() <= 0 ? BigDecimal.ONE : qty;
            l.unitName = blank(Objects.toString(row.cells("Unit").getValue(), null));
            l.unitPrice = price;
            l.accountCode = Objects.toString(row.cells("Account").getValue(), "");
            l.deptCode = deptCode;
            l.taxCode = Objects.toString(row.cells("Tax").getValue(), "");
            l.remarks = blank(Objects.toString(row.cells("Note").getValue(), null));
            o.lines.add(l);
        }

        return o;
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        var o = collect();

        try {
            session.order.recalculate(o);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        var issues = session.order.validate(o);
        var errors = issues.stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty()) {
            Ui.warn(this, String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()), "入力を確認してください");
            return;
        }

        var warnings = issues.stream().filter(i -> !i.isError).toList();
        if (!warnings.isEmpty()
                && !Ui.confirm(this, String.join("\n", warnings.stream().map(w -> "[" + w.target + "] " + w.message).toList()) + "\n\nこの内容で保存しますか?")) {
            return;
        }

        if (o.requestId == null && o.amount.compareTo(session.order.requestRequiredAmount()) >= 0) {
            Ui.warn(this,
                    Fmt.n0(session.order.requestRequiredAmount()) + " 円以上の発注は、承認済みの申請に紐づけないと発注確定できません。\n"
                            + "下書きとしては保存できます。");
        }

        try {
            Ui.busy(this, () -> {
                var id = session.order.save(session.currentUser(), o);
                order.purchaseOrderId = id;
                order.orderNo = o.orderNo;
                evidence.commitPending(id);
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    /*================================================================
     * ヘルパー
     *==============================================================*/

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static BigDecimal parseDecimal(Object value) {
        var s = value == null ? null : value.toString().replace(",", "").strip();
        if (s == null || s.isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private static String formatQuantity(BigDecimal q) {
        return Dec.eq(q, Dec.floor(q)) ? Fmt.n(q, "0") : Fmt.n(q, "0.##");
    }

    /*--- テスト用 ---*/

    public DataGridView linesGrid() {
        return lines;
    }

    public ComboBox partnerCombo() {
        return partner;
    }

    public ComboBox requestCombo() {
        return request;
    }

    public TextBox titleBox() {
        return title;
    }

    public JLabel totalsLabel() {
        return totals;
    }

    /** 金額の再計算 (テスト用。明細を書き換えた後に呼ぶ)。 */
    public void recalculateForTest() {
        recalculate();
    }

    public PurchaseOrder order() {
        return order;
    }
}
