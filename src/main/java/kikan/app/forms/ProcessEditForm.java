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
import kikan.core.models.Department;
import kikan.core.models.Process;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.Objects;

/** 工程マスタの入力ダイアログ (C# では ProcessListView.cs の中のクラス)。 */
public final class ProcessEditForm extends FormBase {
    private final Session session;
    private final Process process;
    private final boolean isNew;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(260);
    private final ComboBox dept = Ui.combo(180);
    private final TextBox rate = Ui.text(120);
    private final TextBox overhead = Ui.text(120);
    private final ComboBox output = Ui.combo(160);
    private final TextBox description = Ui.text(380);
    private final TextBox order = Ui.text(80);
    private final JCheckBox active = new JCheckBox("有効", true);
    private final JLabel info = Ui.label("", Ui.FontBase, Ui.TextSub);

    public ProcessEditForm(Session session, Process process, boolean isNew) {
        this.session = session;
        this.process = process;
        this.isNew = isNew;

        setText(isNew ? "工程の登録" : "工程の編集 - " + process.processName);
        sizable(false);
        clientSize(640, 400);
        backColor(Color.WHITE);
        font(Ui.FontBase);

        active.setFont(Ui.FontBase);
        active.setOpaque(false);

        var heading = Ui.heading(isNew ? "工程の登録" : "工程の編集");
        Win.add(content(), heading, 24, 20);

        var y = 70;
        add(Ui.caption("工程コード"), 24, y + 4);
        code.setEnabled(isNew);
        code.setText(process.processCode);
        add(code, 130, y);
        add(active, 300, y + 4);
        y += 34;

        add(Ui.caption("工程名"), 24, y + 4);
        name.setText(process.processName);
        add(name, 130, y);
        y += 34;

        add(Ui.caption("担当部門"), 24, y + 4);
        dept.addItems("(未指定)");
        for (var d : session.master.listDepartments()) dept.addItems(d);
        dept.setSelectedIndex(0);
        for (var item : dept.items())
            if (item instanceof Department d && Objects.equals(d.deptCode, process.deptCode)) dept.setSelectedItem(item);
        add(dept, 130, y);
        y += 34;

        add(Ui.caption("賃率"), 24, y + 4);
        rate.alignRight();
        rate.setText(Fmt.n0(BigDecimal.valueOf(process.hourlyRate.longValue())));
        rate.onTextChanged(this::updateInfo);
        add(rate, 130, y);
        add(Ui.value("円/時"), 258, y + 4);

        add(Ui.caption("製造経費率"), 320, y + 4);
        overhead.alignRight();
        overhead.setText(Fmt.n0(BigDecimal.valueOf(process.overheadRate.longValue())));
        overhead.onTextChanged(this::updateInfo);
        add(overhead, 410, y);
        add(Ui.value("円/時"), 538, y + 4);
        y += 30;

        Win.add(content(), info, 130, y);
        y += 30;

        add(Ui.caption("完了時の状態"), 24, y + 4);
        output.addItems(Codes.StockWip, Codes.StockSemi, Codes.StockFinished);
        output.displayMember(o -> Codes.stockStateName((String) o));
        output.setSelectedItem(process.outputState);
        if (output.getSelectedIndex() < 0) output.setSelectedIndex(0);
        add(output, 130, y);

        add(Ui.caption("表示順"), 320, y + 4);
        order.alignRight();
        order.setText(String.valueOf(process.displayOrder));
        add(order, 390, y);
        y += 34;

        add(Ui.caption("説明"), 24, y + 4);
        description.setText(process.description == null ? "" : process.description);
        add(description, 130, y);

        active.setSelected(process.isActive);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());
        Win.add(content(), save, 400, 340);

        var cancel = Ui.normalButton("キャンセル", 110);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        Win.add(content(), cancel, 518, 340);

        acceptButton(save);
        cancelButton(cancel);

        updateInfo();
    }

    private void add(JComponent child, int x, int y) {
        Win.add(content(), child, x, y);
    }

    private void updateInfo() {
        var r = parseDecimal(rate.getText());
        var o = parseDecimal(overhead.getText());
        info.setText("1 時間あたりの加工費 " + Fmt.n0(r.add(o)) + " 円 (賃率 + 製造経費率)");
    }

    /** 「保存」(テストからも呼ぶ)。 */
    public void save() {
        try {
            process.processCode = code.getText().strip();
            process.processName = name.getText().strip();
            process.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : null;
            process.hourlyRate = parseDecimal(rate.getText());
            process.overheadRate = parseDecimal(overhead.getText());
            process.outputState = output.getSelectedItem() instanceof String s ? s : Codes.StockWip;
            process.description = description.getText() == null || description.getText().isBlank() ? null : description.getText().strip();
            int o;
            try {
                o = Integer.parseInt(order.getText().strip());
            } catch (NumberFormatException ex) {
                o = 0;
            }
            process.displayOrder = o > 0 ? o : 100;
            process.isActive = active.isSelected();

            Ui.busy(this, () -> session.manufacturing.saveProcess(session.currentUser(), process, isNew));

            setDialogResult(DialogResult.OK);
            close();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static BigDecimal parseDecimal(String s) {
        try {
            return new BigDecimal((s == null ? "" : s).replace(",", "").strip());
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    public TextBox codeBox() {
        return code;
    }

    public TextBox nameBox() {
        return name;
    }

    public TextBox rateBox() {
        return rate;
    }

    public TextBox overheadBox() {
        return overhead;
    }

    public ComboBox outputCombo() {
        return output;
    }

    public JLabel infoLabel() {
        return info;
    }
}
