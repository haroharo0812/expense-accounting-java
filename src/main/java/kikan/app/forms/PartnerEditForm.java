package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.core.models.Partner;
import kikan.core.services.ExpenseService;

import javax.swing.JCheckBox;

/** 取引先の新規登録・編集。 */
public final class PartnerEditForm extends MasterEditFormBase {
    private final Session session;
    private final Partner original;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(300);
    private final TextBox kana = Ui.text(300);
    private final TextBox invoice = Ui.text(200);
    private final TextBox bankCode = Ui.text(80);
    private final TextBox branchCode = Ui.text(80);
    private final ComboBox accType = Ui.combo(110);
    private final TextBox accNo = Ui.text(120);
    private final TextBox accKana = Ui.text(240);
    private final NumericUpDown closingDay = number(80, 31);
    private final NumericUpDown payOffset = number(80, 12);
    private final NumericUpDown payDay = number(80, 31);
    private final JCheckBox active = checkBox("有効", true);

    public PartnerEditForm(Session session, Partner original) {
        super(original == null ? "取引先の新規登録" : "取引先の編集", 560, 600);
        this.session = session;
        this.original = original;

        accType.addItems("(なし)", "普通", "当座");

        row("取引先コード", code);
        row("取引先名", name);
        row("カナ", kana);
        row("登録番号", invoice);
        note("適格請求書発行事業者の登録番号 (T + 数字13桁)。未登録の場合は空欄にしてください。");

        row("銀行コード", bankCode);
        row("支店コード", branchCode);
        row("預金種目", accType);
        row("口座番号", accNo);
        row("口座名義 (半角カナ)", accKana);

        row("締日 (31=末日)", closingDay);
        row("支払月 (翌月=1)", payOffset);
        row("支払日 (31=末日)", payDay);
        row(active);

        addButtons(this::save);
        loadValues();
    }

    private void loadValues() {
        accType.setSelectedIndex(0);
        if (original == null) return;

        code.setText(original.partnerCode);
        code.setReadOnly(true);
        code.setBackground(Ui.Surface);
        name.setText(original.partnerName);
        kana.setText(original.partnerKana != null ? original.partnerKana : "");
        invoice.setText(original.invoiceRegNo != null ? original.invoiceRegNo : "");
        bankCode.setText(original.bankCode != null ? original.bankCode : "");
        branchCode.setText(original.branchCode != null ? original.branchCode : "");
        accType.setSelectedIndex("1".equals(original.bankAccountType) ? 1 : "2".equals(original.bankAccountType) ? 2 : 0);
        accNo.setText(original.bankAccountNo != null ? original.bankAccountNo : "");
        accKana.setText(original.bankAccountKana != null ? original.bankAccountKana : "");
        closingDay.setValue(original.closingDay != null ? original.closingDay : 0);
        payOffset.setValue(original.paymentMonthOffset != null ? original.paymentMonthOffset : 0);
        payDay.setValue(original.paymentDay != null ? original.paymentDay : 0);
        active.setSelected(original.isActive);
    }

    /** 保存ボタンの処理 (テストから使う)。 */
    public void save() {
        if (code.getText().isBlank()) {
            Ui.warn(this, "取引先コードを入力してください。");
            return;
        }
        if (name.getText().isBlank()) {
            Ui.warn(this, "取引先名を入力してください。");
            return;
        }

        var inv = invoice.getText().isBlank() ? null : invoice.getText().strip();
        if (inv != null && !ExpenseService.isValidInvoiceRegNo(inv)) {
            if (!Ui.confirm(this, "登録番号 '" + inv + "' の形式が正しくありません (T + 数字13桁)。\nこのまま保存しますか?")) return;
        }

        var partner = new Partner();
        partner.partnerCode = code.getText().strip();
        partner.partnerName = name.getText().strip();
        partner.partnerKana = empty(kana.getText());
        partner.invoiceRegNo = inv;
        partner.bankCode = empty(bankCode.getText());
        partner.branchCode = empty(branchCode.getText());
        partner.bankAccountType = switch (accType.getSelectedIndex()) {
            case 1 -> "1";
            case 2 -> "2";
            default -> null;
        };
        partner.bankAccountNo = empty(accNo.getText());
        partner.bankAccountKana = empty(accKana.getText());
        partner.closingDay = closingDay.getValue().signum() == 0 ? null : closingDay.getValue().intValue();
        partner.paymentMonthOffset = payOffset.getValue().signum() == 0 ? null : payOffset.getValue().intValue();
        partner.paymentDay = payDay.getValue().signum() == 0 ? null : payDay.getValue().intValue();
        partner.isActive = active.isSelected();

        session.master.savePartner(session.currentUser(), partner, original == null);
        done();
    }

    /*--- 入力欄 (テストから使う) ---*/
    public TextBox codeBox() { return code; }
    public TextBox nameBox() { return name; }
    public TextBox kanaBox() { return kana; }
    public TextBox invoiceBox() { return invoice; }
    public NumericUpDown closingDayBox() { return closingDay; }
    public NumericUpDown payOffsetBox() { return payOffset; }
    public NumericUpDown payDayBox() { return payDay; }
}
