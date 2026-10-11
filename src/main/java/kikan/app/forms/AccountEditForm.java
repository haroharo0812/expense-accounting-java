package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.core.models.Account;
import kikan.core.models.Codes;

import javax.swing.JCheckBox;
import java.math.BigDecimal;

/** 勘定科目の新規登録・編集。 */
public final class AccountEditForm extends MasterEditFormBase {
    private final Session session;
    private final Account original;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(260);
    private final TextBox kana = Ui.text(260);
    private final ComboBox type = Ui.combo(160);
    private final ComboBox normalBalance = Ui.combo(120);
    private final ComboBox statement = Ui.combo(120);
    private final ComboBox category = Ui.combo(260);
    private final NumericUpDown order = number(110, 999999);
    private final JCheckBox requiresDept = checkBox("部門の入力を必須にする", false);
    private final JCheckBox requiresPartner = checkBox("取引先の入力を必須にする", false);
    private final JCheckBox isTax = checkBox("消費税の科目", false);
    private final JCheckBox isControl = checkBox("集計専用 (直接仕訳できない)", false);
    private final JCheckBox active = checkBox("有効", true);

    private record TypeName(int type, String name) { }

    private record CodeName(String code, String name) { }

    private static final TypeName[] Types = {
        new TypeName(Codes.TypeAsset, "資産"), new TypeName(Codes.TypeLiability, "負債"), new TypeName(Codes.TypeEquity, "純資産"),
        new TypeName(Codes.TypeRevenue, "収益"), new TypeName(Codes.TypeExpense, "費用"),
    };

    private static final CodeName[] BsCategories = {
        new CodeName("CA", "流動資産"), new CodeName("FA", "固定資産"), new CodeName("CL", "流動負債"),
        new CodeName("FL", "固定負債"), new CodeName("NA", "純資産"),
    };

    private static final CodeName[] PlCategories = {
        new CodeName("SALES", "売上高"), new CodeName("COGS", "売上原価"), new CodeName("SGA", "販売費及び一般管理費"),
        new CodeName("NOI", "営業外収益"), new CodeName("NOE", "営業外費用"), new CodeName("EXI", "特別利益"), new CodeName("EXE", "特別損失"),
        new CodeName("TAX", "法人税、住民税及び事業税"), new CodeName("SUMM", "決算振替"),
    };

    public AccountEditForm(Session session, Account original) {
        super(original == null ? "勘定科目の新規登録" : "勘定科目の編集", 560, 560);
        this.session = session;
        this.original = original;

        for (var t : Types) type.addItems(t.name());
        normalBalance.addItems("借方", "貸方");
        statement.addItems("貸借対照表", "損益計算書");

        row("科目コード", code);
        row("科目名", name);
        row("カナ", kana);
        row("区分", type);
        row("正常残高", normalBalance);
        row("表示帳票", statement);
        row("表示区分", category);
        row("表示順", order);
        row(requiresDept);
        row(requiresPartner);
        row(isTax);
        row(isControl);
        row(active);

        statement.onSelectedIndexChanged(this::loadCategories);
        type.onSelectedIndexChanged(this::syncFromType);

        addButtons(this::save);
        loadValues();
    }

    private void syncFromType() {
        if (original != null) return;

        // 新規登録時は区分から既定値を補完する
        switch (type.getSelectedIndex()) {
            case 0 -> { normalBalance.setSelectedIndex(0); statement.setSelectedIndex(0); }   // 資産
            case 1, 2 -> { normalBalance.setSelectedIndex(1); statement.setSelectedIndex(0); }   // 負債・純資産
            case 3 -> { normalBalance.setSelectedIndex(1); statement.setSelectedIndex(1); }   // 収益
            case 4 -> { normalBalance.setSelectedIndex(0); statement.setSelectedIndex(1); }   // 費用
            default -> { }
        }
    }

    private void loadCategories() {
        var selected = (category.getSelectedIndex() >= 0 && category.itemCount() > 0 && category.getSelectedItem() != null)
                ? category.getSelectedItem().toString() : null;

        category.clearItems();
        var source = statement.getSelectedIndex() == 0 ? BsCategories : PlCategories;
        for (var c : source) category.addItems(c.name());

        var idx = -1;
        for (int i = 0; i < source.length; i++) {
            if (source[i].name().equals(selected)) {
                idx = i;
                break;
            }
        }
        category.setSelectedIndex(idx >= 0 ? idx : 0);
    }

    private void loadValues() {
        if (original == null) {
            type.setSelectedIndex(0);
            normalBalance.setSelectedIndex(0);
            statement.setSelectedIndex(0);
            loadCategories();
            return;
        }

        code.setText(original.accountCode);
        code.setReadOnly(true);
        code.setBackground(Ui.Surface);
        name.setText(original.accountName);
        kana.setText(original.accountKana != null ? original.accountKana : "");
        var ti = -1;
        for (int i = 0; i < Types.length; i++) {
            if (Types[i].type() == original.accountType) {
                ti = i;
                break;
            }
        }
        type.setSelectedIndex(Math.max(0, ti));
        normalBalance.setSelectedIndex(original.normalBalance == Codes.Debit ? 0 : 1);
        statement.setSelectedIndex(Codes.StBs.equals(original.statementType) ? 0 : 1);
        loadCategories();

        var source = statement.getSelectedIndex() == 0 ? BsCategories : PlCategories;
        var cat = statement.getSelectedIndex() == 0 ? original.bsCategory : original.plCategory;
        var idx = -1;
        for (int i = 0; i < source.length; i++) {
            if (source[i].code().equals(cat)) {
                idx = i;
                break;
            }
        }
        if (idx >= 0) category.setSelectedIndex(idx);

        order.setValue(order.getMaximum().min(BigDecimal.valueOf(original.displayOrder)));
        requiresDept.setSelected(original.requiresDept);
        requiresPartner.setSelected(original.requiresPartner);
        isTax.setSelected(original.isTaxAccount);
        isControl.setSelected(original.isControl);
        active.setSelected(original.isActive);
    }

    /** 保存ボタンの処理 (テストから使う)。 */
    public void save() {
        if (code.getText().isBlank()) {
            Ui.warn(this, "科目コードを入力してください。");
            return;
        }
        if (name.getText().isBlank()) {
            Ui.warn(this, "科目名を入力してください。");
            return;
        }

        var isBs = statement.getSelectedIndex() == 0;
        var source = isBs ? BsCategories : PlCategories;
        var categoryCode = category.getSelectedIndex() >= 0 ? source[category.getSelectedIndex()].code() : null;

        var account = new Account();
        account.accountCode = code.getText().strip();
        account.accountName = name.getText().strip();
        account.accountKana = kana.getText().isBlank() ? null : kana.getText().strip();
        account.accountType = Types[Math.max(0, type.getSelectedIndex())].type();
        account.normalBalance = normalBalance.getSelectedIndex() == 0 ? Codes.Debit : Codes.Credit;
        account.statementType = isBs ? Codes.StBs : Codes.StPl;
        account.bsCategory = isBs ? categoryCode : null;
        account.plCategory = isBs ? null : categoryCode;
        account.displayOrder = order.getValue().intValue();
        account.requiresDept = requiresDept.isSelected();
        account.requiresPartner = requiresPartner.isSelected();
        account.isTaxAccount = isTax.isSelected();
        account.isControl = isControl.isSelected();
        account.isActive = active.isSelected();

        session.master.saveAccount(session.currentUser(), account, original == null);
        done();
    }

    /*--- 入力欄 (テストから使う) ---*/
    public TextBox codeBox() { return code; }
    public TextBox nameBox() { return name; }
    public ComboBox typeBox() { return type; }
    public ComboBox categoryBox() { return category; }
    public ComboBox statementBox() { return statement; }
    public ComboBox normalBalanceBox() { return normalBalance; }
}
