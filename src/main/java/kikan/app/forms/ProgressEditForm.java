package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Project;
import kikan.core.models.ProjectProgress;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;

/** 出来高査定の入力ダイアログ。 */
public final class ProgressEditForm extends FormBase {
    private final Session session;
    private final ProjectProgress progress;

    private final TextBox rate = Ui.text(90);
    private final TextBox amount = Ui.text(140);
    private final DatePicker date = Ui.datePicker();
    private final TextBox remarks = Ui.text(420);
    private final JLabel info = Ui.label("", Ui.FontBase, Ui.TextSub);

    public ProgressEditForm(Session session, Project project, ProjectProgress progress) {
        this.session = session;
        this.progress = progress;

        setText("出来高査定 - " + project.projectCode + " " + project.projectName);
        sizable(false);
        clientSize(620, 320);
        backColor(Color.WHITE);
        font(Ui.FontBase);

        var heading = Ui.heading(progress.periodText() + " の出来高");
        Win.add(content(), heading, 24, 20);

        var y = 70;
        add(Ui.caption("査定日"), 24, y + 4);
        date.setValue(progress.assessmentDate);
        add(date, 120, y);
        y += 36;

        add(Ui.caption("出来高率"), 24, y + 4);
        rate.alignRight();
        rate.setText(Fmt.n(progress.progressRate, "0.##"));
        rate.onTextChanged(() -> updateInfo(project));
        add(rate, 120, y);
        add(Ui.value("%  (累計)"), 218, y + 4);
        y += 36;

        add(Ui.caption("累計出来高"), 24, y + 4);
        amount.alignRight();
        amount.setText(Fmt.n0(progress.assessedAmount.longValue()));
        amount.onTextChanged(() -> updateInfo(project));
        add(amount, 120, y);
        add(Ui.value("円 (税抜)"), 270, y + 4);
        y += 32;

        Win.add(content(), info, 120, y);
        y += 34;

        add(Ui.caption("備考"), 24, y + 4);
        remarks.setText(progress.remarks == null ? "" : progress.remarks);
        add(remarks, 120, y);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());
        Win.add(content(), save, 370, 256);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(content(), cancel, 490, 256);

        acceptButton(save);
        cancelButton(cancel);

        updateInfo(project);
    }

    private void add(JComponent child, int x, int y) {
        Win.add(content(), child, x, y);
    }

    private void updateInfo(Project project) {
        var a = ProjectEditForm.parseDecimal(amount.getText());
        var monthly = a.subtract(progress.previousAmount);
        var r = ProjectEditForm.parseDecimal(rate.getText());
        var suggested = Dec.roundHalfUp(Dec.div(project.contractAmount.multiply(r), Dec.HUNDRED), 0);

        info.setText(Ui.toHtml("前回までの累計 " + Fmt.n0(progress.previousAmount) + " 円 → 当月 " + Fmt.n0(monthly) + " 円"
                + "\r\n"
                + "請負金額 × " + Fmt.n(r, "0.##") + "% = " + Fmt.n0(suggested) + " 円 (税込ベースの目安)", 0));
        info.setForeground(monthly.signum() < 0 ? Ui.Danger : Ui.TextSub);
    }

    /** 「保存」ボタンの処理 (テストからも呼ぶ)。 */
    public void save() {
        try {
            progress.assessmentDate = date.getValue();
            progress.progressRate = ProjectEditForm.parseDecimal(rate.getText());
            progress.assessedAmount = ProjectEditForm.parseDecimal(amount.getText());
            progress.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

            Ui.busy(this, () -> session.projectBudget.saveProgress(session.currentUser(), progress));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    public void setValues(String rateText, String amountText) {
        rate.setText(rateText);
        amount.setText(amountText);
    }

    public String infoText() {
        return info.getText();
    }
}
