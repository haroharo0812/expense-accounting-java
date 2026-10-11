package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.LabelText;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FileDialogs;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.ExpenseLine;
import kikan.core.models.InvoiceTransition;
import kikan.core.models.Partner;
import kikan.core.models.TaxClass;
import kikan.core.services.TaxCalculator;
import kikan.core.services.TaxRounding;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** 経費明細1件の入力ダイアログ。 */
public final class ExpenseLineForm extends FormBase {
    private final Session session;
    private final ExpenseLine line;
    private final List<ExpenseCategory> categories;
    private final List<Department> departments;
    private final List<Partner> partners;
    private final List<TaxClass> taxes;
    private final List<InvoiceTransition> transitions;
    private final TaxRounding rounding;

    private final DatePicker date = Ui.datePicker(140);
    private final ComboBox category = Ui.combo(280);
    private final JLabel account = Ui.value("-");
    private final ComboBox dept = Ui.combo(280);
    private final ComboBox partner = Ui.combo(280);
    private final TextBox description = Ui.text(400);
    private final TextBox attendees = Ui.text(400);
    private final NumericUpDown amount = Ui.money(140);
    private final ComboBox tax = Ui.combo(200);
    private final JCheckBox hasReceipt = check("領収書あり");
    private final JCheckBox hasInvoice = check("適格請求書 (インボイス) あり");
    private final TextBox invoiceNo = Ui.text(180);
    private final TextBox receiptFile = Ui.text(320);
    private final JLabel calc = new JLabel();
    private final JLabel hint = new JLabel();

    private boolean loading = true;

    /** OK で閉じたときの入力結果。 */
    public ExpenseLine result() {
        return line;
    }

    public ExpenseLineForm(Session session, ExpenseLine line, String defaultDeptCode) {
        this.session = session;
        this.line = line.clone();

        categories = session.master.listCategories();
        departments = session.master.listDepartments();
        partners = session.master.listPartners();
        taxes = session.master.listTaxClasses();
        transitions = session.master.listInvoiceTransitions();
        rounding = TaxCalculator.parseRounding(session.master.getConfig(Codes.CfgTaxRounding, "FLOOR"));

        setText(this.line.lineId == 0 && (this.line.categoryCode == null || this.line.categoryCode.isEmpty()) ? "経費明細の追加" : "経費明細の編集");
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(560, 620);

        calc.setFont(Ui.FontBase);
        calc.setForeground(Ui.PrimaryDark);
        calc.setOpaque(true);
        calc.setBackground(Ui.PrimaryLight);
        calc.setBorder(BorderFactory.createEmptyBorder(8, 10, 8, 8));
        calc.setVerticalAlignment(JLabel.TOP);
        hint.setFont(Ui.FontSub);
        hint.setForeground(Ui.TextSub);
        hint.setVerticalAlignment(JLabel.TOP);

        buildLayout();
        loadValues(defaultDeptCode);

        loading = false;
        recalculate();
    }

    private static JCheckBox check(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    private void buildLayout() {
        var y = 16;

        y = row("発生日", date, y);
        y = row("費目", category, y);

        var accCaption = Ui.caption("勘定科目");
        Win.add(content(), accCaption, 20, y + 4);
        account.setForeground(Ui.TextSub);
        Win.add(content(), account, 140, y + 4);
        y += 30;

        y = row("部門", dept, y);
        y = row("取引先", partner, y);
        y = row("摘要", description, y);
        y = row("参加者・相手先", attendees, y);
        y = row("金額 (税込)", amount, y);
        y = row("税区分", tax, y);

        Win.add(content(), hasReceipt, 140, y);
        y += 26;

        Win.add(content(), hasInvoice, 140, y);
        y += 26;

        var invCaption = Ui.caption("登録番号");
        Win.add(content(), invCaption, 20, y + 4);
        invoiceNo.setPlaceholderText("T1234567890123");
        Win.add(content(), invoiceNo, 140, y);
        y += 34;

        var fileCaption = Ui.caption("領収書ファイル");
        Win.add(content(), fileCaption, 20, y + 4);
        Win.width(receiptFile, 300);
        receiptFile.setReadOnly(true);
        receiptFile.setBackground(Color.WHITE);
        Win.add(content(), receiptFile, 140, y);

        var browse = Ui.normalButton("参照", 70);
        Win.add(content(), browse, 448, y - 1);
        browse.addActionListener(e -> browseReceipt());
        y += 38;

        Win.add(content(), calc, 40, y, 470, 72);
        y += 78;

        Win.add(content(), hint, 40, y, 470, 34);
        y += 40;

        var ok = Ui.primaryButton("確定", 110);
        Win.add(content(), ok, 320, y);
        ok.addActionListener(e -> apply());

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 440, y);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);

        category.onSelectedIndexChanged(this::onCategoryChanged);
        tax.onSelectedIndexChanged(this::recalculate);
        amount.onValueChanged(this::recalculate);
        date.onValueChanged(this::recalculate);
        hasInvoice.addItemListener(e -> { invoiceNo.setEnabled(hasInvoice.isSelected()); recalculate(); });
        partner.onSelectedIndexChanged(this::onPartnerChanged);
        // C# 版の不具合を修正: 「領収書あり」を変えても下の注意書き (領収書が必要です) が更新されなかった
        hasReceipt.addItemListener(e -> recalculate());
    }

    private int row(String caption, JComponent input, int y) {
        var l = Ui.caption(caption);
        Win.add(content(), l, 20, y + 4);
        Win.add(content(), input, 140, y);
        return y + 32;
    }

    private void loadValues(String defaultDeptCode) {
        category.displayMember(x -> x instanceof ExpenseCategory c ? c.categoryName : String.valueOf(x));
        for (var c : categories) category.addItems(c);

        dept.displayMember(x -> x instanceof Department d ? d.deptName : String.valueOf(x));
        for (var d : departments) dept.addItems(d);

        partner.addItems("(指定なし)");
        for (var p : partners) partner.addItems(p);

        tax.displayMember(x -> x instanceof TaxClass t ? t.taxName : String.valueOf(x));
        for (var t : taxes) tax.addItems(t);

        date.setValue(line.expenseDate == null ? LocalDate.now() : line.expenseDate);
        description.setText(line.description);
        attendees.setText(line.attendees != null ? line.attendees : "");
        amount.setValue(line.amount.max(BigDecimal.ZERO).min(amount.getMaximum()));
        hasReceipt.setSelected(line.hasReceipt);
        hasInvoice.setSelected(line.hasInvoiceReg);
        invoiceNo.setText(line.invoiceRegNo != null ? line.invoiceRegNo : "");
        invoiceNo.setEnabled(hasInvoice.isSelected());
        receiptFile.setText(line.receiptFileName != null ? line.receiptFileName : "");

        selectByCode(category, categories, c -> c.categoryCode, line.categoryCode);
        selectByCode(dept, departments, d -> d.deptCode,
                line.deptCode == null || line.deptCode.isEmpty() ? defaultDeptCode : line.deptCode);

        if (line.partnerCode != null && !line.partnerCode.isEmpty()) {
            var idx = indexOf(partners, p -> p.partnerCode.equals(line.partnerCode));
            partner.setSelectedIndex(idx >= 0 ? idx + 1 : 0);
        } else {
            partner.setSelectedIndex(0);
        }

        if (line.taxCode != null && !line.taxCode.isEmpty())
            selectByCode(tax, taxes, t -> t.taxCode, line.taxCode);
        else if (category.getSelectedItem() instanceof ExpenseCategory cat)
            selectByCode(tax, taxes, t -> t.taxCode, cat.defaultTaxCode);

        updateAccountLabel();
    }

    private static <T> int indexOf(List<T> list, java.util.function.Predicate<T> pred) {
        for (int i = 0; i < list.size(); i++) if (pred.test(list.get(i))) return i;
        return -1;
    }

    private static <T> void selectByCode(ComboBox combo, List<T> source, Function<T, String> codeOf, String code) {
        if (code == null || code.isEmpty()) { if (combo.itemCount() > 0) combo.setSelectedIndex(0); return; }
        var idx = indexOf(source, x -> code.equalsIgnoreCase(codeOf.apply(x)));
        combo.setSelectedIndex(idx >= 0 ? idx : (combo.itemCount() > 0 ? 0 : -1));
    }

    private ExpenseCategory selectedCategory() {
        return category.getSelectedItem() instanceof ExpenseCategory c ? c : null;
    }

    private Department selectedDept() {
        return dept.getSelectedItem() instanceof Department d ? d : null;
    }

    private Partner selectedPartner() {
        return partner.getSelectedItem() instanceof Partner p ? p : null;
    }

    private TaxClass selectedTax() {
        return tax.getSelectedItem() instanceof TaxClass t ? t : null;
    }

    private void onCategoryChanged() {
        updateAccountLabel();
        if (loading) return;

        var cat = selectedCategory();
        if (cat != null)
            selectByCode(tax, taxes, t -> t.taxCode, cat.defaultTaxCode);

        recalculate();
    }

    private void onPartnerChanged() {
        if (loading) return;

        // 取引先に登録番号があれば、インボイスありとして自動反映する
        var p = selectedPartner();
        if (p != null && p.hasInvoiceReg()) {
            hasInvoice.setSelected(true);
            invoiceNo.setText(p.invoiceRegNo != null ? p.invoiceRegNo : "");
        }
        recalculate();
    }

    private void updateAccountLabel() {
        var c = selectedCategory();
        account.setText(c != null
                ? c.accountCode + " " + c.accountName
                : "-");
    }

    private void browseReceipt() {
        var file = FileDialogs.open(this, "領収書ファイルの選択",
                "画像・PDF (*.jpg;*.jpeg;*.png;*.pdf)|*.jpg;*.jpeg;*.png;*.pdf|すべてのファイル (*.*)|*.*", null);
        if (file == null) return;

        try {
            Files.createDirectories(Path.of(session.settings.receiptFolder));
            var name = Fmt.d(LocalDateTime.now(), "yyyyMMddHHmmssfff") + "_" + file.getFileName();
            var dest = Path.of(session.settings.receiptFolder, name);
            Files.copy(file, dest);

            receiptFile.setText(name);
            hasReceipt.setSelected(true);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 入力値から消費税を計算し、プレビューを更新する。 */
    private void recalculate() {
        if (loading) return;

        var t = selectedTax();
        if (t == null) { calc.setText(""); return; }

        var d = date.getValue() == null ? LocalDate.now() : date.getValue();
        var rate = TaxCalculator.findTransitionRate(transitions, d);
        var r = TaxCalculator.calculate(amount.getValue(), t, hasInvoice.isSelected(), rate, rounding);

        calc.setText(preHtml(
                "税込金額   " + pad(Fmt.n0(r.amount()), 12) + " 円\r\n" +
                "税抜金額   " + pad(Fmt.n0(r.netAmount()), 12) + " 円     消費税 " + pad(Fmt.n0(r.taxAmount()), 10) + " 円\r\n" +
                "費用計上額 " + pad(Fmt.n0(r.expenseCharge()), 12) + " 円     控除対象 " + pad(Fmt.n0(r.deductibleTax()), 8)
                        + " 円 / 控除対象外 " + Fmt.n0(r.nonDeductibleTax()) + " 円"));

        var hints = new ArrayList<String>();

        if (r.nonDeductibleTax().signum() > 0)
            hints.add("適格請求書がないため、経過措置により消費税の " + Fmt.n(rate.multiply(BigDecimal.valueOf(100)), "0")
                    + "% のみ控除できます。残り " + Fmt.n0(r.nonDeductibleTax()) + " 円は費用に算入します。");

        var cat = selectedCategory();
        if (cat != null) {
            var limit = cat.limitPerLine;
            if (limit != null && amount.getValue().compareTo(limit) > 0)
                hints.add("この費目の上限 " + Fmt.n0(limit) + " 円を超えています。");
            else if (!hasReceipt.isSelected() && amount.getValue().compareTo(cat.receiptRequiredOver) > 0)
                hints.add(Fmt.n0(cat.receiptRequiredOver) + " 円を超えるため領収書が必要です。");
            else if (cat.description != null && !cat.description.isBlank())
                hints.add(cat.description);
        }

        var text = String.join("  ", hints);
        hint.setText(LabelText.wrap(text, 466));
        hint.setForeground(r.nonDeductibleTax().signum() > 0 || !hints.isEmpty() ? Ui.Warning : Ui.TextSub);
    }

    /** C# の {x,12:N0} (右寄せで幅をそろえる)。 */
    private static String pad(String s, int width) {
        return s.length() >= width ? s : " ".repeat(width - s.length()) + s;
    }

    /** 空白と改行をそのまま見せる (C# の Label の複数行の文字)。 */
    static String preHtml(String text) {
        return LabelText.pre(text);
    }

    /** 確定ボタンの処理 (テストからも呼ぶ)。 */
    public void apply() {
        var cat = selectedCategory();
        if (cat == null) { Ui.warn(this, "費目を選択してください。"); return; }
        var dp = selectedDept();
        if (dp == null) { Ui.warn(this, "部門を選択してください。"); return; }
        var tx = selectedTax();
        if (tx == null) { Ui.warn(this, "税区分を選択してください。"); return; }

        if (description.getText() == null || description.getText().isBlank()) {
            Ui.warn(this, "摘要を入力してください。");
            description.requestFocusInWindow();
            return;
        }

        if (amount.getValue().signum() <= 0) {
            Ui.warn(this, "金額を入力してください。");
            amount.requestFocusInWindow();
            return;
        }

        line.expenseDate = date.getValue();
        line.categoryCode = cat.categoryCode;
        line.categoryName = cat.categoryName;
        line.accountCode = cat.accountCode;
        line.accountName = cat.accountName;
        line.deptCode = dp.deptCode;
        line.deptName = dp.deptName;
        var p = selectedPartner();
        line.partnerCode = p != null ? p.partnerCode : null;
        line.partnerName = p != null ? p.partnerName : null;
        line.description = description.getText().strip();
        line.attendees = attendees.getText() == null || attendees.getText().isBlank() ? null : attendees.getText().strip();
        line.amount = amount.getValue();
        line.taxCode = tx.taxCode;
        line.taxName = tx.taxName;
        line.hasReceipt = hasReceipt.isSelected();
        line.hasInvoiceReg = hasInvoice.isSelected();
        line.invoiceRegNo = hasInvoice.isSelected() && invoiceNo.getText() != null && !invoiceNo.getText().isBlank()
                ? invoiceNo.getText().strip()
                : null;
        line.receiptFileName = receiptFile.getText() == null || receiptFile.getText().isBlank() ? null : receiptFile.getText();

        var rate = TaxCalculator.findTransitionRate(transitions, line.expenseDate);
        TaxCalculator.apply(line, tx, line.hasInvoiceReg, rate, rounding);

        setDialogResult(DialogResult.OK);
    }

    /*--- テスト用 : 入力欄に値を入れる ---*/

    public void setInput(String categoryCode, String descriptionText, BigDecimal amountValue, boolean receipt) {
        selectByCode(category, categories, c -> c.categoryCode, categoryCode);
        description.setText(descriptionText);
        amount.setValue(amountValue);
        hasReceipt.setSelected(receipt);
    }

    public void setAttendees(String text) {
        attendees.setText(text);
    }

    public String calcText() {
        return calc.getText();
    }
}
