package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.WorkTask;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JSlider;
import javax.swing.JTextField;
import java.awt.Color;
import java.math.BigDecimal;

/** 進捗更新の入力ダイアログ。 */
public final class TaskProgressForm extends FormBase {
    private final ComboBox status = Ui.combo(180);
    private final JSlider progress = new JSlider(0, 100, 0);
    private final JLabel progressLabel = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final TextBox hours = Ui.text(90);
    private final TextBox commentBox = Ui.text(380);

    private String newStatus = Codes.WorkInProgress;
    private int newProgress;
    private BigDecimal spentHours = BigDecimal.ZERO;
    private String comment;

    public String newStatus() { return newStatus; }
    public int newProgress() { return newProgress; }
    public BigDecimal spentHours() { return spentHours; }
    public String comment() { return comment; }

    public TaskProgressForm(Session session, WorkTask task) {
        setText("進捗の更新");
        sizable(false);
        clientSize(620, 320);
        backColor(Color.WHITE);
        font(Ui.FontBase);

        var heading = Ui.heading(task.taskNo + " " + task.title);
        add(heading, 24, 20);

        var info = Ui.label("担当 " + (task.assigneeName != null ? task.assigneeName : "(未割当)") + "   期限 " + task.dueText() + "   "
                + "工数 実績 " + Fmt.n(task.actualHours, "0.#") + "h / 見積 " + Fmt.n(task.estimatedHours, "0.#") + "h",
                Ui.FontSub, Ui.TextSub);
        add(info, 24, 58);

        var y = 96;
        add(Ui.caption("状態"), 24, y + 4);
        status.addItems(Codes.WorkNew, Codes.WorkAssigned, Codes.WorkInProgress,
                Codes.WorkReview, Codes.WorkDone, Codes.WorkClosed);
        status.displayMember(o -> Codes.workTaskStatusName((String) o));
        status.setSelectedItem(Codes.WorkNew.equals(task.status) ? Codes.WorkInProgress : task.status);
        if (status.getSelectedIndex() < 0) status.setSelectedIndex(2);
        status.onSelectedIndexChanged(this::syncProgressWithStatus);
        add(status, 110, y);
        y += 38;

        add(Ui.caption("進捗"), 24, y + 8);
        progress.setMajorTickSpacing(10);
        progress.setPaintTicks(true);
        progress.setOpaque(false);
        progress.setValue(task.progressRate);
        progress.addChangeListener(e -> progressLabel.setText(progress.getValue() + " %"));
        Win.size(progress, 300, 45);
        add(progress, 110, y);
        progressLabel.setText(task.progressRate + " %");
        add(progressLabel, 424, y + 8);
        y += 54;

        add(Ui.caption("作業時間"), 24, y + 4);
        hours.setHorizontalAlignment(JTextField.RIGHT);
        hours.setText("0");
        add(hours, 110, y);
        add(Ui.value("時間  (この対応でかかった分を足します)"), 210, y + 4);
        y += 38;

        add(Ui.caption("コメント"), 24, y + 4);
        add(commentBox, 110, y);

        var ok = Ui.primaryButton("更新", 110);
        ok.addActionListener(e -> {
            newStatus = status.getSelectedItem() instanceof String s ? s : Codes.WorkInProgress;
            newProgress = progress.getValue();
            spentHours = tryDecimal(hours.getText());
            comment = commentBox.getText() == null || commentBox.getText().isBlank() ? null : commentBox.getText().strip();
            setDialogResult(DialogResult.OK);
        });
        add(ok, 378, 264);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        add(cancel, 496, 264);

        acceptButton(ok);
        cancelButton(cancel);
    }

    private void add(JComponent child, int x, int y) {
        Win.add(content(), child, x, y);
    }

    /** C# の decimal.TryParse (失敗なら 0)。 */
    static BigDecimal tryDecimal(String text) {
        if (text == null) return BigDecimal.ZERO;
        try {
            return new BigDecimal(text.strip().replace(",", ""));
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /** 完了・終了を選んだら進捗を 100% に合わせる。 */
    private void syncProgressWithStatus() {
        var s = status.getSelectedItem();
        if (Codes.WorkDone.equals(s) || Codes.WorkClosed.equals(s)) {
            progress.setValue(100);
        }
    }

    /*--- テスト用 ---*/

    void fill(String statusCode, String hoursText, String commentText) {
        status.setSelectedItem(statusCode);
        hours.setText(hoursText);
        commentBox.setText(commentText);
    }

    int progressValue() { return progress.getValue(); }
}
