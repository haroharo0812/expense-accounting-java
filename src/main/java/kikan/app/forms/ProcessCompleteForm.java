package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.LotProcess;
import kikan.core.models.User;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;

/** 工程完了の入力ダイアログ (C# では LotEditForm.cs の中のクラス)。 */
public final class ProcessCompleteForm extends FormBase {
    private final TextBox hours = Ui.text(100);
    private final ComboBox worker = Ui.combo(200);
    private final TextBox remarksBox = Ui.text(320);
    private final JLabel info = Ui.label("", Ui.FontBase, Ui.TextSub);

    private BigDecimal actualHours = BigDecimal.ZERO;
    private Integer workerUserId;
    private String remarks;

    public BigDecimal actualHours() {
        return actualHours;
    }

    public Integer workerUserId() {
        return workerUserId;
    }

    public String remarks() {
        return remarks;
    }

    public ProcessCompleteForm(Session session, LotProcess process) {
        setText("工程の完了");
        sizable(false);
        clientSize(560, 260);
        backColor(Color.WHITE);
        font(Ui.FontBase);

        var heading = Ui.heading(process.lineNo + ". " + (process.processName == null ? "" : process.processName));
        Win.add(content(), heading, 24, 20);

        var y = 72;
        add(Ui.caption("実績時間"), 24, y + 4);
        hours.alignRight();
        hours.setText(Fmt.n(process.planHours, "0.##"));
        hours.onTextChanged(() -> updateInfo(session, process));
        add(hours, 110, y);
        add(Ui.value("時間  (標準 " + Fmt.n(process.planHours, "0.##") + " 時間)"), 220, y + 4);
        y += 34;

        add(Ui.caption("作業者"), 24, y + 4);
        worker.addItems("(未指定)");
        for (var u : session.master.listUsers()) worker.addItems(u);
        worker.setSelectedIndex(0);
        for (var item : worker.items())
            if (item instanceof User u && u.userId == session.currentUser().userId) worker.setSelectedItem(item);
        add(worker, 110, y);
        y += 34;

        Win.add(content(), info, 110, y);
        y += 30;

        add(Ui.caption("備考"), 24, y + 4);
        add(remarksBox, 110, y);

        var ok = Ui.primaryButton("完了", 110);
        ok.addActionListener(e -> ok());
        Win.add(content(), ok, 310, 200);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(content(), cancel, 430, 200);

        acceptButton(ok);
        cancelButton(cancel);

        updateInfo(session, process);
    }

    /** 「完了」(テストからも呼ぶ)。入力を確定する。 */
    public void ok() {
        actualHours = parseDecimal(hours.getText());
        workerUserId = worker.getSelectedItem() instanceof User u ? u.userId : null;
        remarks = remarksBox.getText() == null || remarksBox.getText().isBlank() ? null : remarksBox.getText().strip();
        setDialogResult(DialogResult.OK);
        close();
    }

    private void add(JComponent child, int x, int y) {
        Win.add(content(), child, x, y);
    }

    private void updateInfo(Session session, LotProcess process) {
        var h = parseDecimal(hours.getText());
        var master = session.manufacturing.getProcess(process.processCode);

        if (master == null) {
            info.setText("");
            return;
        }

        var labor = Dec.roundHalfUp(h.multiply(master.hourlyRate));
        var overhead = Dec.roundHalfUp(h.multiply(master.overheadRate));

        info.setText("労務費 " + Fmt.n0(labor) + " 円 (賃率 " + Fmt.n0(master.hourlyRate) + "/時) + "
                + "製造経費 " + Fmt.n0(overhead) + " 円 = " + Fmt.n0(labor.add(overhead)) + " 円");
        info.setForeground(h.compareTo(process.planHours) > 0 ? Ui.Warning : Ui.TextSub);
    }

    private static BigDecimal parseDecimal(String s) {
        try {
            return new BigDecimal((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    public TextBox hoursBox() {
        return hours;
    }

    public ComboBox workerCombo() {
        return worker;
    }

    public TextBox remarksBox() {
        return remarksBox;
    }
}
