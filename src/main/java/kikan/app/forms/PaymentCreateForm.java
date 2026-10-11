package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Payable;

import java.awt.Color;
import java.time.LocalDate;
import java.util.List;

/** 支払データ作成のパラメータ入力 (C# では PayableView.cs の中のクラス)。 */
public final class PaymentCreateForm extends FormBase {
    private final DatePicker date = Ui.datePicker(140);
    private final ComboBox account = Ui.combo(260);
    private final TextBox remarks = Ui.text(400);

    public LocalDate paymentDate() {
        return date.getValue();
    }

    public String payFromAccount() {
        return account.getSelectedItem() instanceof Account a ? a.accountCode : "1120";
    }

    public String remarks() {
        return remarks.getText().strip();
    }

    public PaymentCreateForm(Session session, List<Payable> targets) {
        setText("支払データの作成");
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(560, 340);

        var y = 18;
        var head = Ui.heading("支払データの作成");
        Win.add(content(), head, 20, y);
        y += 42;

        var noBank = targets.stream().filter(t -> !t.hasBankAccount()).count();
        var info = Ui.multiline(
                "対象 " + targets.size() + " 件   合計 " + Fmt.n0(Dec.sum(targets, Payable::remainingAmount)) + " 円"
                        + (noBank > 0 ? "\n※ 振込先口座が未登録の債務が " + noBank + " 件あります。全銀データからは除外されます。" : ""),
                Ui.FontBase, noBank > 0 ? Ui.Warning : Ui.TextMain, 500);
        // HTML 表示で連続した空白が 1 つにならないように (C# の Label と同じ見た目)
        info.setText(info.getText().replace("   ", "   "));
        Win.add(content(), info, 20, y, 500, 44);
        y += 54;

        var l1 = Ui.caption("支払日");
        Win.add(content(), l1, 20, y + 4);
        date.setValue(LocalDate.now());
        Win.add(content(), date, 120, y);
        y += 36;

        var l2 = Ui.caption("出金元科目");
        Win.add(content(), l2, 20, y + 4);
        Win.add(content(), account, 120, y);
        y += 36;

        var l3 = Ui.caption("備考");
        Win.add(content(), l3, 20, y + 4);
        remarks.setText(Fmt.d(LocalDate.now(), "yyyy年M月") + " 支払分");
        Win.add(content(), remarks, 120, y);
        y += 50;

        var accounts = session.master.listAccounts().stream()
                .filter(a -> "CA".equals(a.bsCategory) && a.accountType == Codes.TypeAsset)
                .toList();
        account.addItems(accounts.toArray());

        var defaultAcc = session.config().getOrDefault(Codes.CfgAccBank, "1120");
        int idx = -1;
        for (int i = 0; i < accounts.size(); i++) {
            if (accounts.get(i).accountCode.equals(defaultAcc)) {
                idx = i;
                break;
            }
        }
        account.setSelectedIndex(idx >= 0 ? idx : (!accounts.isEmpty() ? 0 : -1));

        var ok = Ui.primaryButton("作成する", 110);
        Win.add(content(), ok, 320, y);
        ok.addActionListener(e -> setDialogResult(DialogResult.OK));

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 440, y);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);
    }
}
