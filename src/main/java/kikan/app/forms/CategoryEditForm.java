package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.ExpenseCategory;
import kikan.core.models.TaxClass;

import javax.swing.JCheckBox;
import java.math.BigDecimal;
import java.util.List;

/** 経費費目の新規登録・編集。 */
public final class CategoryEditForm extends MasterEditFormBase {
    private final Session session;
    private final ExpenseCategory original;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(260);
    private final ComboBox account = Ui.combo(300);
    private final ComboBox tax = Ui.combo(220);
    private final JCheckBox hasLimit = checkBox("1件あたりの上限を設ける", false);
    private final NumericUpDown limit = Ui.money(140);
    private final NumericUpDown receipt = Ui.money(140);
    private final JCheckBox requiresPartner = checkBox("取引先の入力を必須にする", false);
    private final JCheckBox requiresAttendees = checkBox("参加者・相手先の入力を必須にする", false);
    private final TextBox description = Ui.text(340);
    private final NumericUpDown order = number(110, 9999);
    private final JCheckBox active = checkBox("有効", true);

    private final List<Account> accounts;
    private final List<TaxClass> taxes;

    public CategoryEditForm(Session session, ExpenseCategory original) {
        super(original == null ? "経費費目の新規登録" : "経費費目の編集", 560, 540);
        this.session = session;
        this.original = original;

        accounts = session.master.listAccounts().stream().filter(a -> Codes.StPl.equals(a.statementType)).toList();
        taxes = session.master.listTaxClasses();

        for (var a : accounts) account.addItems(a);
        tax.displayMember(x -> ((TaxClass) x).taxName);
        for (var t : taxes) tax.addItems(t);

        row("費目コード", code);
        row("費目名", name);
        row("対応する勘定科目", account);
        row("既定の税区分", tax);
        row(hasLimit);
        row("1件あたり上限", limit);
        row("領収書必須の超過額", receipt);
        note("この金額を超える明細は領収書が必須になります。0 円なら常に必須です。");
        row(requiresPartner);
        row(requiresAttendees);
        row("運用ルール", description);
        row("表示順", order);
        row(active);

        hasLimit.addItemListener(e -> limit.setEnabled(hasLimit.isSelected()));

        addButtons(this::save);
        loadValues();
    }

    private void loadValues() {
        if (original == null) {
            if (account.itemCount() > 0) account.setSelectedIndex(0);
            if (tax.itemCount() > 0) tax.setSelectedIndex(0);
            limit.setEnabled(false);
            return;
        }

        code.setText(original.categoryCode);
        code.setReadOnly(true);
        code.setBackground(Ui.Surface);
        name.setText(original.categoryName);
        var ai = -1;
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).accountCode.equals(original.accountCode)) {
                ai = i;
                break;
            }
        }
        if (account.itemCount() > 0) account.setSelectedIndex(Math.max(0, ai));
        var ti = -1;
        for (int i = 0; i < taxes.size(); i++) {
            if (taxes.get(i).taxCode.equals(original.defaultTaxCode)) {
                ti = i;
                break;
            }
        }
        if (tax.itemCount() > 0) tax.setSelectedIndex(Math.max(0, ti));
        hasLimit.setSelected(original.limitPerLine != null);
        limit.setEnabled(hasLimit.isSelected());
        limit.setValue(limit.getMaximum().min(original.limitPerLine != null ? original.limitPerLine : BigDecimal.ZERO));
        receipt.setValue(receipt.getMaximum().min(original.receiptRequiredOver));
        requiresPartner.setSelected(original.requiresPartner);
        requiresAttendees.setSelected(original.requiresAttendees);
        description.setText(original.description != null ? original.description : "");
        order.setValue(order.getMaximum().min(BigDecimal.valueOf(original.displayOrder)));
        active.setSelected(original.isActive);
    }

    /** 保存ボタンの処理 (テストから使う)。 */
    public void save() {
        if (code.getText().isBlank()) {
            Ui.warn(this, "費目コードを入力してください。");
            return;
        }
        if (name.getText().isBlank()) {
            Ui.warn(this, "費目名を入力してください。");
            return;
        }
        if (!(account.getSelectedItem() instanceof Account acc)) {
            Ui.warn(this, "勘定科目を選択してください。");
            return;
        }
        if (!(tax.getSelectedItem() instanceof TaxClass t)) {
            Ui.warn(this, "税区分を選択してください。");
            return;
        }

        var category = new ExpenseCategory();
        category.categoryCode = code.getText().strip();
        category.categoryName = name.getText().strip();
        category.accountCode = acc.accountCode;
        category.defaultTaxCode = t.taxCode;
        category.limitPerLine = hasLimit.isSelected() ? limit.getValue() : null;
        category.receiptRequiredOver = receipt.getValue();
        category.requiresPartner = requiresPartner.isSelected();
        category.requiresAttendees = requiresAttendees.isSelected();
        category.description = description.getText().isBlank() ? null : description.getText().strip();
        category.displayOrder = order.getValue().intValue();
        category.isActive = active.isSelected();

        session.master.saveCategory(session.currentUser(), category, original == null);
        done();
    }

    /*--- 入力欄 (テストから使う) ---*/
    public TextBox codeBox() { return code; }
    public TextBox nameBox() { return name; }
    public TextBox descriptionBox() { return description; }
    public JCheckBox hasLimitBox() { return hasLimit; }
    public NumericUpDown limitBox() { return limit; }
    public NumericUpDown receiptBox() { return receipt; }
}
