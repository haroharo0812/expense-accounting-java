package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.CodeItem;
import kikan.app.controls.CodePickerBox;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.PartnerAccount;
import kikan.core.services.NetParse;
import kikan.core.services.PayerNameMatcher;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;

/** 取引先の振込依頼人名を、手で登録・編集する。 */
public final class EbAccountEditForm extends FormBase {
    private final Session session;
    private final PartnerAccount account;

    final CodePickerBox partner;
    final TextBox payerName = Ui.text(300);
    final TextBox bankCode = Ui.text(80);
    final TextBox branchCode = Ui.text(80);
    final ComboBox accountType = Ui.combo(120);
    final TextBox accountNo = Ui.text(120);
    final JCheckBox active = new JCheckBox("使用する", true);
    private final JLabel normalized = Ui.label("", Ui.FontSub, Ui.TextSub);

    private int y;

    public EbAccountEditForm(Session session, PartnerAccount account) {
        this.session = session;
        this.account = account != null ? account : new PartnerAccount();

        setText(account == null ? "振込依頼人名の登録" : "振込依頼人名の編集");

        // 入力欄の右に説明を出すので、620 だと説明がはみ出す
        size(760, 400);
        sizable(false);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        padding(18, 16, 18, 16);

        active.setFont(Ui.FontBase);
        active.setOpaque(false);

        partner = new CodePickerBox();
        Win.width(partner, 320);

        add(buildBody());
        add(buildBottom());

        loadData();
    }

    private WPanel buildBody() {
        var panel = new WPanel().dock(Dock.FILL).back(Color.WHITE).padding(16);

        y = 16;

        row(panel, "取引先", partner, null);

        payerName.onTextChanged(this::updateNormalized);
        row(panel, "振込依頼人名", payerName, "銀行の明細に出てくる名義");

        Win.add(panel, normalized, 140, y);
        y += 26;

        row(panel, "銀行番号", bankCode, "分かれば。空でもかまいません");
        row(panel, "支店番号", branchCode, null);

        accountType.addItems("(指定なし)", "普通", "当座");
        accountType.setSelectedIndex(0);
        row(panel, "預金種目", accountType, null);

        row(panel, "口座番号", accountNo, "口座まで入れると、同じ名義の相手と区別できます");

        Win.add(panel, active, 140, y);

        return panel;
    }

    private void row(WPanel panel, String caption, JComponent control, String note) {
        var c = Ui.caption(caption);
        Win.add(panel, c, 16, y + 4);
        Win.add(panel, control, 140, y);

        if (note != null) {
            var n = Ui.label(note, Ui.FontSub, Ui.TextSub);
            Win.add(panel, n, 140 + Win.widthOf(control) + 10, y + 4);
        }

        y += 34;
    }

    private WPanel buildBottom() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);

        var ok = Ui.primaryButton("保存", 100);
        Win.add(panel, ok, 0, 12);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("閉じる", 100);
        Win.add(panel, cancel, 110, 12);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(cancel);
        return panel;
    }

    private void loadData() {
        partner.setSource(session.master.listPartners().stream().map(CodeItem::from));

        if (account.accountId == 0) {
            updateNormalized();
            return;
        }

        partner.selectByCode(account.partnerCode);
        payerName.setText(account.payerName);
        bankCode.setText(account.bankCode != null ? account.bankCode : "");
        branchCode.setText(account.branchCode != null ? account.branchCode : "");
        accountNo.setText(account.accountNo != null ? account.accountNo : "");
        accountType.setSelectedIndex("1".equals(account.accountType) ? 1 : "2".equals(account.accountType) ? 2 : 0);
        active.setSelected(account.isActive);

        updateNormalized();
    }

    /** 入力しながら、突合に使う形を見せる。落ちすぎに気づけるようにするため。 */
    private void updateNormalized() {
        var n = PayerNameMatcher.normalize(payerName.getText());
        normalized.setText(n.isEmpty()
                ? "突合に使う形 : (突き合わせに使える文字がありません)"
                : "突合に使う形 : " + n);
    }

    void save() {
        try {
            var code = partner.selectedCode();
            account.partnerCode = code != null ? code : "";
            account.payerName = NetParse.trim(payerName.getText());
            account.bankCode = blank(bankCode.getText());
            account.branchCode = blank(branchCode.getText());
            account.accountNo = blank(accountNo.getText());
            account.accountType = switch (accountType.getSelectedIndex()) {
                case 1 -> "1";
                case 2 -> "2";
                default -> null;
            };
            account.isActive = active.isSelected();

            Ui.busy(this, () -> session.ebImport.saveAccount(session.currentUser(), account));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static String blank(String s) {
        return NetParse.isBlank(s) ? null : NetParse.trim(s);
    }
}
