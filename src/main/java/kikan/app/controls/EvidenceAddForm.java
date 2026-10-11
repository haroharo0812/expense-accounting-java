package kikan.app.controls;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.models.EvidenceStorage;
import kikan.core.services.EvidenceService;

import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JRadioButton;
import java.awt.Color;
import java.awt.Font;
import java.nio.file.Path;

/** 証憑の登録方法を選ぶダイアログ。 */
public final class EvidenceAddForm extends FormBase {
    private final JRadioButton copy = radio("証憑保管フォルダへ取り込む (推奨)", true);
    private final JRadioButton link = radio("選択した場所のファイルパスを登録する", false);
    private final JCheckBox lock = check("登録後、そのフォルダをロックする (書き込み・削除を拒否)");
    private final TextBox remarks = Ui.text(430);
    private final JLabel target = wrapLabel(Ui.FontSub, Ui.TextSub);
    private final JLabel warning = wrapLabel(Ui.FontSub, Ui.Warning);

    private final Session session;
    private final String[] files;

    public String storageMode() {
        return copy.isSelected() ? EvidenceStorage.Copy : EvidenceStorage.Link;
    }

    public boolean lockFolder() {
        return lock.isSelected();
    }

    public String remarks() {
        return remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();
    }

    public EvidenceAddForm(Session session, String[] files) {
        this.session = session;
        this.files = files;

        setText("証憑の登録方法");
        font(Ui.FontBase);
        backColor(Color.WHITE);
        sizable(false);
        clientSize(520, 400);
        int clientHeight = 400;

        var group = new ButtonGroup();
        group.add(copy);
        group.add(link);

        var y = 16;
        var head = Ui.heading("証憑の登録方法");
        Win.add(content(), head, 20, y);
        y += 40;

        var fileLabel = Ui.label(files.length == 1
                        ? "対象 : " + Path.of(files[0]).getFileName()
                        : "対象 : " + files.length + " ファイル",
                Ui.FontBase, Ui.TextMain);
        Win.add(content(), fileLabel, 20, y, 470, 20);
        y += 28;

        Win.add(content(), copy, 24, y);
        y += 24;

        var copyNote = wrapLabel(Ui.FontSub, Ui.TextSub);
        setWrapped(copyNote, "システムの保管フォルダへコピーし、読み取り専用にします。元のファイルを移動・削除しても証憑は残ります。", 450);
        Win.add(content(), copyNote, 44, y, 450, 32);
        y += 36;

        Win.add(content(), link, 24, y);
        y += 24;

        var linkNote = wrapLabel(Ui.FontSub, Ui.TextSub);
        setWrapped(linkNote, "ファイルはその場に置いたまま、パスだけを登録します。共有フォルダで原本を管理している場合に使います。", 450);
        Win.add(content(), linkNote, 44, y, 450, 32);
        y += 36;

        Win.add(content(), lock, 24, y);
        y += 26;

        Win.add(content(), target, 44, y, 470, 52);
        y += 52;

        Win.add(content(), warning, 44, y, 470, 52);
        y += 46;

        var cap = Ui.caption("備考");
        Win.add(content(), cap, 20, y + 4);
        Win.add(content(), remarks, 66, y);

        var ok = Ui.primaryButton("登録する", 110);
        Win.add(content(), ok, 280, clientHeight - 44);
        ok.addActionListener(e -> commit());

        var cancel = Ui.normalButton("キャンセル", 100);
        Win.add(content(), cancel, 400, clientHeight - 44);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);

        copy.addItemListener(e -> updateTarget());
        link.addItemListener(e -> updateTarget());
        lock.addItemListener(e -> updateTarget());
        updateTarget();
    }

    private static JRadioButton radio(String text, boolean checked) {
        var r = new JRadioButton(text, checked);
        r.setFont(Ui.FontBase);
        r.setOpaque(false);
        return r;
    }

    private static JCheckBox check(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    /** C# の Label { AutoSize = false, Width, Height } (枠の中で折り返す)。 */
    private static JLabel wrapLabel(Font font, Color fore) {
        var l = new JLabel();
        l.setFont(font);
        l.setForeground(fore);
        l.setVerticalAlignment(JLabel.TOP);
        return l;
    }

    private static void setWrapped(JLabel label, String text, int width) {
        label.setText(LabelText.wrap(text, width - 4));
    }

    private void updateTarget() {
        var folder = copy.isSelected()
                ? "(保存時に決まる証憑保管フォルダ)"
                : parentOrEmpty(files[0]);

        setWrapped(target, "ロック対象フォルダ : " + folder, 470);
        target.setVisible(lock.isSelected());

        if (!lock.isSelected()) {
            setWrapped(warning, "", 470);
            return;
        }

        if (copy.isSelected()) {
            warning.setForeground(Ui.TextSub);
            setWrapped(warning, "証憑保管フォルダは申請ごとに作られるため、他の業務ファイルには影響しません。", 470);
            return;
        }

        var error = EvidenceService.validateLockTarget(parentOrEmpty(files[0]));
        if (error != null) {
            warning.setForeground(Ui.Danger);
            setWrapped(warning, "このフォルダはロックできません : " + error.replace("\n", " "), 470);
        } else {
            var count = EvidencePanel.countFiles(parentOrEmpty(files[0]));
            warning.setForeground(Ui.Warning);
            setWrapped(warning, "このフォルダ内の " + count + " ファイルすべてが書き込み・削除できなくなります。証憑専用のフォルダか確認してください。", 470);
        }
    }

    private static String parentOrEmpty(String file) {
        var p = EvidencePanel.parentOf(file);
        return p == null ? "" : p;
    }

    /** 登録するボタンの処理 (テストからも呼ぶ)。 */
    public void commit() {
        if (lock.isSelected() && link.isSelected()) {
            var folder = parentOrEmpty(files[0]);
            var error = EvidenceService.validateLockTarget(folder);
            if (error != null) { Ui.warn(this, error); return; }

            if (!Ui.confirm(this,
                    "次のフォルダをロックします。\n\n" + folder + "\n\n" +
                    "フォルダ内のすべてのファイルが書き込み・削除できなくなります。\nよろしいですか?", "フォルダのロック")) return;
        }

        setDialogResult(DialogResult.OK);
    }

    /*--- テスト用 ---*/

    public void setOptions(boolean copyMode, boolean lockAfter, String remarksText) {
        copy.setSelected(copyMode);
        link.setSelected(!copyMode);
        lock.setSelected(lockAfter);
        remarks.setText(remarksText == null ? "" : remarksText);
    }
}
