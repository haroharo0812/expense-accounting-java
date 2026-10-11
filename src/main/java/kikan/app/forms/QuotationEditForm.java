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
import kikan.app.win.GridRow;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.EvidenceSource;
import kikan.core.models.GeneralRequest;
import kikan.core.models.GeneralRequestFilter;
import kikan.core.models.Partner;
import kikan.core.models.Quotation;
import kikan.core.models.QuotationLine;
import kikan.core.models.TaxClass;
import kikan.core.services.BusinessException;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.KeyStroke;
import java.awt.Color;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** 見積の入力。明細は数量 × 税込単価で計算する。 */
public final class QuotationEditForm extends FormBase {
    private final Session session;
    private final Quotation quotation;

    private final ComboBox partner = Ui.combo(260);
    private final TextBox partnerQuoteNo = Ui.text(160);
    private final TextBox title = Ui.text(420);
    private final DatePicker date = Ui.datePicker();
    private final JCheckBox hasValid = new JCheckBox("有効期限");
    private final DatePicker validUntil = Ui.datePicker();
    private final NumericUpDown deliveryDays = new NumericUpDown();
    private final TextBox paymentTerms = Ui.text(220);
    private final ComboBox request = Ui.combo(360);
    private final TextBox remarks = Ui.text(560);

    private final DataGridView lines = new DataGridView();
    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel invoiceNote = Ui.label("", Ui.FontSub, Ui.Warning);
    private final EvidencePanel evidence;

    private List<TaxClass> taxes = new ArrayList<>();
    private boolean loading;

    public QuotationEditForm(Session session, Quotation quotation) {
        this.session = session;
        this.quotation = quotation;
        evidence = new EvidencePanel(session, EvidenceSource.Quotation);

        setText(quotation.quotationId == 0 ? "見積の登録" : "見積の編集 - " + quotation.quotationNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(1080, 850);   // C# は 1080×720。証憑の一覧が見えるよう証憑欄を高くした分だけ広げる
        minimumSize(940, 770);

        hasValid.setFont(Ui.FontBase);
        hasValid.setOpaque(false);
        Win.width(deliveryDays, 90);
        deliveryDays.setFont(Ui.FontBase);
        deliveryDays.setMaximum(3650);
        deliveryDays.setMinimum(0);
        deliveryDays.setTextAlignRight(true);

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
        var card = Ui.card("見積の内容");
        card.dock(Dock.TOP).height(232);

        var y1 = 44;
        Win.add(card, Ui.caption("取引先 *"), 16, y1 + 4);
        Win.add(card, partner, 100, y1);
        Win.add(card, Ui.caption("先方の見積番号"), 380, y1 + 4);
        Win.add(card, partnerQuoteNo, 484, y1);
        Win.add(card, Ui.caption("見積日 *"), 664, y1 + 4);
        Win.add(card, date, 730, y1);

        var y2 = y1 + 38;
        Win.add(card, Ui.caption("件名 *"), 16, y2 + 4);
        Win.add(card, title, 100, y2);
        Win.add(card, hasValid, 544, y2 + 4);
        Win.add(card, validUntil, 626, y2);
        Win.add(card, Ui.caption("納期"), 774, y2 + 4);
        Win.add(card, deliveryDays, 816, y2);
        Win.add(card, Ui.caption("日"), 912, y2 + 4);

        var y3 = y2 + 38;
        Win.add(card, Ui.caption("紐づく申請"), 16, y3 + 4);
        Win.add(card, request, 100, y3);
        Win.add(card, Ui.caption("支払条件"), 480, y3 + 4);
        Win.add(card, paymentTerms, 552, y3);

        var y4 = y3 + 38;
        Win.add(card, Ui.caption("備考"), 16, y4 + 4);
        Win.add(card, remarks, 100, y4);

        Win.add(card, invoiceNote, 100, y4 + 34);

        hasValid.addItemListener(e -> validUntil.setEnabled(hasValid.isSelected()));
        partner.onSelectedIndexChanged(() -> {
            updateInvoiceNote();
            recalculate();
        });
        date.onValueChanged(this::recalculate);

        add(card);
    }

    private void buildLines() {
        var card = Ui.card("明細 (単価・金額は税込)");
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

        var item = GridColumn.text("Item", "品名 *", 220);
        var spec = GridColumn.text("Spec", "仕様・型番", 190);
        var qty = GridColumn.text("Qty", "数量", 80);
        qty.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var unit = GridColumn.text("Unit", "単位", 56);
        var price = GridColumn.text("Price", "単価 (税込)", 110);
        price.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var amount = GridColumn.text("Amount", "金額 (税込)", 110).readOnly(true);
        amount.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        amount.defaultCellStyle.format = "#,##0";
        amount.defaultCellStyle.backColor = Ui.GridAlt;
        var tax = GridColumn.combo("Tax", "税区分", 130);
        var note = GridColumn.text("Note", "摘要", 160);

        lines.columns.addRange(item, spec, qty, unit, price, amount, tax, note);
        lines.onCellEndEdit(e -> recalculate());
        lines.onDataError(() -> { });

        card.add(lines);

        var bar = new FlowPanel().dock(Dock.BOTTOM).height(42).wrap(false).back(Color.WHITE).padding(0, 6, 0, 0);
        var addBtn = Ui.normalButton("行追加 (F2)", 110);
        addBtn.addActionListener(e -> addLine());
        var del = Ui.normalButton("行削除", 90);
        del.addActionListener(e -> deleteLine());
        bar.addAll(addBtn, del);

        Win.margin(totals, 24, 10, 0, 0);
        bar.add(totals);
        card.add(bar);

        add(card);

        onKey(KeyStroke.getKeyStroke(KeyEvent.VK_F2, 0), () -> {
            if (!lines.isCurrentCellInEditMode()) addLine();
        });
    }

    private void buildBottom() {
        var evidenceCard = Ui.card("証憑 (見積書)");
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
            taxes = session.master.listTaxClasses();

            lines.columns.get("Tax").items(taxes)
                    .displayMember(t -> ((TaxClass) t).taxName)
                    .valueMember(t -> ((TaxClass) t).taxCode);

            request.addItems("(紐づけない)");
            var filter = new GeneralRequestFilter();
            filter.from = LocalDate.now().plusYears(-1);
            filter.to = LocalDate.now().plusYears(1);
            for (var r : session.general.search(filter)) request.addItems(r);
            request.setSelectedIndex(0);

            var q = quotation;
            if (q.partnerCode != null && !q.partnerCode.isEmpty()) {
                partner.setSelectedItem(partner.items().stream()
                        .filter(o -> o instanceof Partner p && p.partnerCode.equals(q.partnerCode)).findFirst().orElse(null));
            }

            partnerQuoteNo.setText(q.partnerQuoteNo == null ? "" : q.partnerQuoteNo);
            title.setText(q.title);
            date.setValue(q.quotationDate == null ? LocalDate.now() : q.quotationDate);
            hasValid.setSelected(q.validUntil != null);
            validUntil.setValue(q.validUntil != null ? q.validUntil : LocalDate.now().plusDays(30));
            validUntil.setEnabled(hasValid.isSelected());
            deliveryDays.setValue(q.deliveryDays != null ? q.deliveryDays : 0);
            paymentTerms.setText(q.paymentTerms == null ? "" : q.paymentTerms);
            remarks.setText(q.remarks == null ? "" : q.remarks);

            if (q.requestId != null) {
                var reqId = q.requestId;
                var match = request.items().stream()
                        .filter(o -> o instanceof GeneralRequest r && r.requestId == reqId).findFirst().orElse(null);
                if (match != null) request.setSelectedItem(match);
            }

            for (var l : q.lines) addLine(l);
            if (lines.rows.count() == 0) addLine();
        } finally {
            loading = false;
        }

        updateInvoiceNote();
        recalculate();

        if (quotation.quotationId != 0) evidence.bind(quotation.quotationId);
    }

    /** 行を足す (テストからも呼ぶ)。 */
    public void addLine() {
        addLine(null);
    }

    private void addLine(QuotationLine line) {
        var defaultTax = taxes.stream().filter(t -> "T10".equals(t.taxCode)).map(t -> t.taxCode).findFirst()
                .orElse(taxes.isEmpty() ? "" : taxes.get(0).taxCode);

        var i = lines.rows.add(
                line == null ? "" : line.itemName,
                line == null || line.spec == null ? "" : line.spec,
                line == null ? "1" : formatQuantity(line.quantity),
                line == null || line.unitName == null ? "" : line.unitName,
                line == null ? "0" : Fmt.n(line.unitPrice, "#,##0"),
                line == null ? BigDecimal.ZERO : line.amount,
                line == null ? defaultTax : line.taxCode,
                line == null || line.remarks == null ? "" : line.remarks);

        lines.rows.get(i).tag = line == null ? 0 : line.quotationLineId;
    }

    private void deleteLine() {
        var cur = lines.getCurrentRow();
        if (cur == null) return;
        if (lines.rows.count() <= 1) {
            clearRow(cur);
            recalculate();
            return;
        }

        lines.rows.remove(cur);
        recalculate();
    }

    private static void clearRow(GridRow row) {
        row.cells("Item").setValue("");
        row.cells("Spec").setValue("");
        row.cells("Qty").setValue("1");
        row.cells("Unit").setValue("");
        row.cells("Price").setValue("0");
        row.cells("Note").setValue("");
    }

    /*================================================================
     * 計算・表示
     *==============================================================*/

    private void updateInvoiceNote() {
        var p = partner.getSelectedItem() instanceof Partner x ? x : null;
        invoiceNote.setText(p == null || p.hasInvoiceReg()
                ? ""
                : "※ " + p.partnerName + " は適格請求書発行事業者として登録されていません。仕入税額控除は経過措置の割合が適用されます。");
    }

    private void recalculate() {
        if (loading) return;

        var q = collect();
        try {
            session.quotation.recalculate(q);
        } catch (BusinessException ex) {
            return;
        }

        for (var i = 0; i < lines.rows.count() && i < q.lines.size(); i++)
            lines.rows.get(i).cells("Amount").setValue(q.lines.get(i).amount);

        totals.setText("税込合計 " + Fmt.n0(q.amount) + " 円   (税抜 " + Fmt.n0(q.netAmount) + " 円 / 消費税 " + Fmt.n0(q.taxAmount) + " 円)");
    }

    /** 画面の入力内容をモデルに写す。 */
    private Quotation collect() {
        var sp = partner.getSelectedItem() instanceof Partner x ? x : null;
        var q = new Quotation();
        q.quotationId = quotation.quotationId;
        q.quotationNo = quotation.quotationNo;
        q.status = quotation.status;
        q.createdByUserId = quotation.createdByUserId;
        q.rowVer = quotation.rowVer;
        q.partnerCode = sp != null ? sp.partnerCode : "";
        q.partnerName = sp != null ? sp.partnerName : null;
        q.partnerQuoteNo = blank(partnerQuoteNo.getText());
        q.title = title.getText().strip();
        q.quotationDate = date.getValue();
        q.validUntil = hasValid.isSelected() ? validUntil.getValue() : null;
        q.deliveryDays = deliveryDays.getValue().signum() > 0 ? deliveryDays.getValue().intValue() : null;
        q.paymentTerms = blank(paymentTerms.getText());
        q.remarks = blank(remarks.getText());
        q.requestId = request.getSelectedItem() instanceof GeneralRequest r ? r.requestId : null;

        for (var row : lines.rows) {
            var name = Objects.toString(row.cells("Item").getValue(), "").strip();
            var price = parseDecimal(row.cells("Price").getValue());
            var qty = parseDecimal(row.cells("Qty").getValue());

            if (name.isEmpty() && price.signum() == 0) continue;

            var l = new QuotationLine();
            l.quotationLineId = row.tag instanceof Integer id ? id : 0;
            l.itemName = name;
            l.spec = blank(Objects.toString(row.cells("Spec").getValue(), null));
            l.quantity = qty.signum() <= 0 ? BigDecimal.ONE : qty;
            l.unitName = blank(Objects.toString(row.cells("Unit").getValue(), null));
            l.unitPrice = price;
            l.taxCode = Objects.toString(row.cells("Tax").getValue(), "");
            l.remarks = blank(Objects.toString(row.cells("Note").getValue(), null));
            q.lines.add(l);
        }

        return q;
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        var q = collect();

        try {
            session.quotation.recalculate(q);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        var issues = session.quotation.validate(q);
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
                var id = session.quotation.save(session.currentUser(), q);
                quotation.quotationId = id;
                quotation.quotationNo = q.quotationNo;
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

    public Quotation quotation() {
        return quotation;
    }

    JComponent evidencePanel() {
        return evidence;
    }
}
