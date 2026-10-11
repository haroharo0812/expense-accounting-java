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
import kikan.core.models.Invoice;
import kikan.core.models.InvoiceLine;
import kikan.core.models.Partner;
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
import java.util.List;
import java.util.Objects;

/** 請求書の入力。明細は数量 × 税込単価で計算する。 */
public final class InvoiceEditForm extends FormBase {
    private final Session session;
    private final Invoice invoice;

    private final ComboBox partner = Ui.combo(240);
    private final ComboBox dept = Ui.combo(180);
    private final TextBox title = Ui.text(420);
    private final DatePicker date = Ui.datePicker();
    private final DatePicker dueDate = Ui.datePicker();
    private final JCheckBox hasPeriod = new JCheckBox("請求対象期間");
    private final DatePicker periodFrom = Ui.datePicker();
    private final DatePicker periodTo = Ui.datePicker();
    private final TextBox remarks = Ui.text(560);

    private final DataGridView lines = new DataGridView();
    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final EvidencePanel evidence;

    private List<TaxClass> taxes = new ArrayList<>();
    private List<Account> accounts = new ArrayList<>();
    private boolean loading;

    public InvoiceEditForm(Session session, Invoice invoice) {
        this.session = session;
        this.invoice = invoice;
        evidence = new EvidencePanel(session, EvidenceSource.Invoice);

        setText(invoice.invoiceId == 0 ? "請求書の作成" : "請求書の編集 - " + invoice.invoiceNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(1120, 870);   // C# は 1120×740。証憑の一覧が見えるよう証憑欄を高くした分だけ広げる
        minimumSize(980, 790);

        hasPeriod.setFont(Ui.FontBase);
        hasPeriod.setOpaque(false);

        // Dock=Fill の領域を最初に登録する
        buildLines();
        buildBottom();
        buildHeader();

        loadData();
    }

    /*================================================================
     * 画面の組み立て
     *==============================================================*/

    private void buildHeader() {
        var card = Ui.card("請求の内容");
        card.dock(Dock.TOP).height(236);

        var y1 = 44;
        Win.add(card, Ui.caption("得意先 *"), 16, y1 + 4);
        Win.add(card, partner, 100, y1);
        Win.add(card, Ui.caption("計上部門 *"), 360, y1 + 4);
        Win.add(card, dept, 440, y1);
        Win.add(card, Ui.caption("請求日 *"), 640, y1 + 4);
        Win.add(card, date, 706, y1);

        var y2 = y1 + 38;
        Win.add(card, Ui.caption("件名 *"), 16, y2 + 4);
        Win.add(card, title, 100, y2);
        Win.add(card, Ui.caption("入金期日 *"), 544, y2 + 4);
        Win.add(card, dueDate, 620, y2);

        var y3 = y2 + 38;
        Win.add(card, hasPeriod, 16, y3 + 4);
        Win.add(card, periodFrom, 118, y3);
        Win.add(card, Ui.value("〜"), 258, y3 + 4);
        Win.add(card, periodTo, 280, y3);

        var y4 = y3 + 38;
        Win.add(card, Ui.caption("備考"), 16, y4 + 4);
        Win.add(card, remarks, 100, y4);

        Win.add(card, note, 100, y4 + 34);

        hasPeriod.addItemListener(e -> {
            periodFrom.setEnabled(hasPeriod.isSelected());
            periodTo.setEnabled(hasPeriod.isSelected());
        });
        partner.onSelectedIndexChanged(() -> {
            applyDueDate();
            updateNote();
        });
        date.onValueChanged(() -> {
            applyDueDate();
            recalculate();
        });

        add(card);
    }

    private void buildLines() {
        var card = Ui.card("明細 (単価・金額は税込。売上科目は発行時の貸方科目)");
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

        var item = GridColumn.text("Item", "品名 *", 200);
        var spec = GridColumn.text("Spec", "仕様・摘要", 160);
        var qty = GridColumn.text("Qty", "数量", 72);
        qty.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var unit = GridColumn.text("Unit", "単位", 52);
        var price = GridColumn.text("Price", "単価 (税込)", 104);
        price.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var amount = GridColumn.text("Amount", "金額 (税込)", 104).readOnly(true);
        amount.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        amount.defaultCellStyle.format = "#,##0";
        amount.defaultCellStyle.backColor = Ui.GridAlt;
        var account = GridColumn.combo("Account", "売上科目 *", 170);
        var tax = GridColumn.combo("Tax", "税区分", 126);
        var noteCol = GridColumn.text("Note", "備考", 130);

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
        var evidenceCard = Ui.card("証憑 (請求書控え・検収書など)");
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

            var inv = invoice;
            if (inv.partnerCode != null && !inv.partnerCode.isEmpty()) {
                partner.setSelectedItem(partner.items().stream()
                        .filter(x -> x instanceof Partner p && p.partnerCode.equals(inv.partnerCode)).findFirst().orElse(null));
            }

            var deptCode = inv.deptCode == null || inv.deptCode.isEmpty() ? session.currentUser().deptCode : inv.deptCode;
            dept.setSelectedItem(dept.items().stream()
                    .filter(x -> x instanceof Department d && d.deptCode.equals(deptCode)).findFirst().orElse(null));
            if (dept.getSelectedItem() == null && dept.getItemCount() > 0) dept.setSelectedIndex(0);

            title.setText(inv.title);
            date.setValue(inv.invoiceDate == null ? LocalDate.now() : inv.invoiceDate);
            dueDate.setValue(inv.dueDate == null ? LocalDate.now().plusMonths(1) : inv.dueDate);
            hasPeriod.setSelected(inv.periodFrom != null);
            periodFrom.setValue(inv.periodFrom != null ? inv.periodFrom : LocalDate.now().withDayOfMonth(1));
            periodTo.setValue(inv.periodTo != null ? inv.periodTo : LocalDate.now());
            periodFrom.setEnabled(hasPeriod.isSelected());
            periodTo.setEnabled(hasPeriod.isSelected());
            remarks.setText(inv.remarks == null ? "" : inv.remarks);

            for (var l : inv.lines) addLine(l);
            if (lines.rows.count() == 0) addLine();
        } finally {
            loading = false;
        }

        if (invoice.invoiceId == 0) applyDueDate();
        updateNote();
        recalculate();

        if (invoice.invoiceId != 0) evidence.bind(invoice.invoiceId);
    }

    /** 得意先の支払条件から入金期日を補完する。 */
    private void applyDueDate() {
        if (loading) return;
        if (!(partner.getSelectedItem() instanceof Partner p)) return;

        dueDate.setValue(session.invoice.calculateDueDate(p.partnerCode, date.getValue()));
    }

    /** 行を足す (テストからも呼ぶ)。 */
    public void addLine() {
        addLine(null);
    }

    private void addLine(InvoiceLine line) {
        var defaultTax = taxes.stream().filter(t -> "T10S".equals(t.taxCode)).map(t -> t.taxCode).findFirst()
                .orElse(taxes.isEmpty() ? "" : taxes.get(0).taxCode);

        String defaultAccount = line != null ? line.accountCode : null;
        if (defaultAccount == null && lines.rows.count() > 0) {
            var v = lines.rows.get(lines.rows.count() - 1).cells("Account").getValue();
            defaultAccount = v == null ? null : v.toString();
        }
        if (defaultAccount == null) defaultAccount = session.master.getConfig(Codes.CfgAccSales, "4120");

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

        /* 元の明細を行に持たせておく。画面に出していない商品コードと仕入単価 (原価) を、
           保存のときに引き継ぐため。持たせないと、見積から作った請求書を直しただけで原価が消え、
           粗利管理から外れてしまう。 */
        lines.rows.get(i).tag = line;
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

    /** 選択中の行の売上科目を、他のすべての行にも設定する (テストからも呼ぶ)。 */
    public void applyAccountToAll() {
        var cur = lines.getCurrentRow();
        if (cur == null || !(cur.cells("Account").getValue() instanceof String code) || code.isEmpty()) {
            Ui.warn(this, "反映元にする行の売上科目を選択してください。");
            return;
        }

        for (var row : lines.rows) row.cells("Account").setValue(code);
        recalculate();
    }

    /*================================================================
     * 計算・表示
     *==============================================================*/

    private void updateNote() {
        if (!(partner.getSelectedItem() instanceof Partner p)) {
            note.setText("");
            return;
        }

        note.setText(p.hasPaymentTerms()
                ? p.partnerName + " の支払条件 : " + p.paymentTermsText() + " → 請求日から入金期日を自動計算します。"
                : p.partnerName + " は支払条件が未設定のため、入金期日は翌月末を初期値にしています。");
    }

    private void recalculate() {
        if (loading) return;

        var inv = collect();
        try {
            session.invoice.recalculate(inv);
        } catch (BusinessException ex) {
            return;
        }

        for (var i = 0; i < lines.rows.count() && i < inv.lines.size(); i++)
            lines.rows.get(i).cells("Amount").setValue(inv.lines.get(i).amount);

        totals.setText("請求金額 (税込) " + Fmt.n0(inv.amount) + " 円   (税抜 " + Fmt.n0(inv.netAmount) + " 円 / 消費税 " + Fmt.n0(inv.taxAmount) + " 円)"
                + (inv.hasCost() ? "   原価 (税抜) " + Fmt.n0(inv.costNetAmount) + " 円 / 粗利 " + Fmt.n0(inv.grossProfit) + " 円" : ""));
    }

    private Invoice collect() {
        var deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : session.currentUser().deptCode;
        var sp = partner.getSelectedItem() instanceof Partner x ? x : null;

        var inv = new Invoice();
        inv.invoiceId = invoice.invoiceId;
        inv.invoiceNo = invoice.invoiceNo;
        inv.status = invoice.status;
        inv.createdByUserId = invoice.createdByUserId;
        inv.rowVer = invoice.rowVer;
        inv.partnerCode = sp != null ? sp.partnerCode : "";
        inv.partnerName = sp != null ? sp.partnerName : null;
        inv.deptCode = deptCode;
        inv.title = title.getText().strip();
        inv.invoiceDate = date.getValue();
        inv.dueDate = dueDate.getValue();
        inv.periodFrom = hasPeriod.isSelected() ? periodFrom.getValue() : null;
        inv.periodTo = hasPeriod.isSelected() ? periodTo.getValue() : null;
        inv.remarks = blank(remarks.getText());

        /* 販売見積から作った請求書は、その見積とのつながりを保つ (粗利管理の突き合わせに使う) */
        inv.salesQuotationId = invoice.salesQuotationId;

        for (var row : lines.rows) {
            var name = Objects.toString(row.cells("Item").getValue(), "").strip();
            var price = parseDecimal(row.cells("Price").getValue());
            var qty = parseDecimal(row.cells("Qty").getValue());

            if (name.isEmpty() && price.signum() == 0) continue;

            var source = row.tag instanceof InvoiceLine s ? s : null;

            var l = new InvoiceLine();
            l.invoiceLineId = source != null ? source.invoiceLineId : 0;

            /* 画面に出していない原価の情報は元の明細から引き継ぐ。
               原価の金額は数量 × 仕入単価で計算し直す (数量を直しても原価が合う) */
            l.productCode = source != null ? source.productCode : null;
            l.costUnitPrice = source != null ? source.costUnitPrice : BigDecimal.ZERO;

            l.itemName = name;
            l.spec = blank(Objects.toString(row.cells("Spec").getValue(), null));
            l.quantity = qty.signum() <= 0 ? BigDecimal.ONE : qty;
            l.unitName = blank(Objects.toString(row.cells("Unit").getValue(), null));
            l.unitPrice = price;
            l.accountCode = Objects.toString(row.cells("Account").getValue(), "");
            l.deptCode = deptCode;
            l.taxCode = Objects.toString(row.cells("Tax").getValue(), "");
            l.remarks = blank(Objects.toString(row.cells("Note").getValue(), null));
            inv.lines.add(l);
        }

        return inv;
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        var inv = collect();

        try {
            session.invoice.recalculate(inv);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        var issues = session.invoice.validate(inv);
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

        try {
            Ui.busy(this, () -> {
                var id = session.invoice.save(session.currentUser(), inv);
                invoice.invoiceId = id;
                invoice.invoiceNo = inv.invoiceNo;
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

    public TextBox titleBox() {
        return title;
    }

    public DatePicker dueDatePicker() {
        return dueDate;
    }

    public JLabel totalsLabel() {
        return totals;
    }

    /** 金額の再計算 (テスト用。明細を書き換えた後に呼ぶ)。 */
    public void recalculateForTest() {
        recalculate();
    }

    public Invoice invoice() {
        return invoice;
    }
}
