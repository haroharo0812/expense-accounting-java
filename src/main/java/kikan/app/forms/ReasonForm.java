package kikan.app.forms;

import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;

import java.awt.Color;

/**
 * 理由を入力させる小さなダイアログ。
 * 取り消しのように、あとから「なぜそうしたか」を聞かれる操作で使う。
 *
 * (C# では OpeningCreateForm.cs の中にあるクラス)
 */
public final class ReasonForm extends FormBase {
    private final TextBox reason = Ui.text(420);

    public String reason() {
        return reason.getText().strip();
    }

    public ReasonForm(String title, String label) {
        this(title, label, null);
    }

    public ReasonForm(String title, String label, String note) {
        setText(title);
        size(640, note == null ? 240 : 300);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        sizable(false);

        var body = new WPanel().dock(Dock.FILL).back(Color.WHITE).padding(16);

        var y = 16;
        if (note != null) {
            var noteLabel = Ui.multiline(note, Ui.FontSub, Ui.Warning, 575);
            Win.bounds(noteLabel, 16, y, 580, 46);
            body.add(noteLabel);
            y += 56;
        }

        var caption = Ui.caption(label);
        Win.location(caption, 16, y + 4);
        Win.location(reason, 120, y);
        body.add(caption);
        body.add(reason);

        var ok = Ui.primaryButton("実行", 100);
        ok.setEnabled(false);
        ok.addActionListener(e -> {
            setDialogResult(DialogResult.OK);
            close();
        });

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> {
            setDialogResult(DialogResult.CANCEL);
            close();
        });

        // 理由が空のまま押せると、記録に意味が無くなる
        reason.onTextChanged(() -> ok.setEnabled(!reason.getText().strip().isEmpty()));

        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(ok, cancel);
        bottom.add(flow);

        add(body);
        add(bottom);
        add(Ui.pageHeader(title));
    }

    /** 理由を入れる (テスト用)。 */
    public void setReason(String value) {
        reason.setText(value);
    }
}
