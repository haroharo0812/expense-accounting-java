package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.Win;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionType;
import kikan.core.models.Engineer;
import kikan.core.services.BusinessException;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** 技術職員の登録・編集。 */
public final class EngineerEditForm extends FormBase {
    private final Session session;
    private final Engineer engineer;

    private final TextBox name = Ui.text(220);
    private final TextBox kana = Ui.text(220);
    private final TextBox empCode = Ui.text(140);
    private final DatePicker birth = Ui.datePicker(140);
    private final JCheckBox hasBirth = checkBox("生年月日あり", true);
    private final DatePicker hire = Ui.datePicker(140);
    private final JCheckBox hasHire = checkBox("入社日あり", true);
    private final ComboBox grade = Ui.combo(220);
    private final TextBox qual = Ui.text(320);
    private final ComboBox type1 = Ui.combo(240);
    private final ComboBox type2 = Ui.combo(240);
    private final NumericUpDown cpd = new NumericUpDown();
    private final JCheckBox retired = checkBox("退職", false);
    private final TextBox remarks = Ui.text(420);

    private List<ConstructionType> types = new ArrayList<>();

    private static final String[] Grades =
            {Codes.GradeL1, Codes.GradeL2, Codes.GradeL3, Codes.GradeL4, Codes.GradeL5, Codes.GradeL6};

    private static JCheckBox checkBox(String text, boolean checked) {
        var c = new JCheckBox(text, checked);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    public EngineerEditForm(Session session, Engineer engineer) {
        this.session = session;
        this.engineer = engineer;

        Win.width(cpd, 100);
        cpd.setDecimalPlaces(1);
        cpd.setMaximum(999);
        cpd.setFont(Ui.FontBase);

        setText(engineer.engineerId > 0 ? "技術職員 - " + engineer.engineerName : "技術職員の追加");
        font(Ui.FontBase);
        sizable(false);
        clientSize(680, 520);
        backColor(Color.WHITE);

        var y = new int[] {20};
        java.util.function.BiConsumer<String, JComponent[]> row = (caption, controls) -> {
            var l = Ui.caption(caption);
            Win.add(content(), l, 24, y[0] + 4);

            var x = 150;
            for (var c : controls) {
                Win.add(content(), c, x, c instanceof JCheckBox ? y[0] + 4 : y[0]);
                x += Win.widthOf(c) + 12;
            }
            y[0] += 34;
        };

        row.accept("氏名", new JComponent[] {name});
        row.accept("カナ", new JComponent[] {kana});
        row.accept("社員番号", new JComponent[] {empCode});
        row.accept("生年月日", new JComponent[] {birth, hasBirth});
        row.accept("入社日", new JComponent[] {hire, hasHire});
        row.accept("区分", new JComponent[] {grade});
        row.accept("資格", new JComponent[] {qual});
        row.accept("業種 (主)", new JComponent[] {type1});
        row.accept("業種 (従)", new JComponent[] {type2});
        row.accept("CPD 単位", new JComponent[] {cpd});
        row.accept("", new JComponent[] {retired});
        row.accept("備考", new JComponent[] {remarks});

        var hint = Ui.label(Ui.toHtml("審査基準日に在籍が 6 か月を超えている人だけが評価の対象になります。"
                + "\r\n" + "1 人につき評価できる業種は 2 つまでです。", 0), Ui.FontSub, Ui.TextSub);
        hint.setVerticalAlignment(SwingConstants.TOP);
        Win.add(content(), hint, 150, y[0] + 4, 500, 36);

        var ok = Ui.primaryButton("保存", 110);
        Win.add(content(), ok, 680 - 240, 520 - 48);
        ok.addActionListener(e -> save());

        var del = Ui.dangerButton("削除", 90);
        Win.add(content(), del, 24, 520 - 48);
        del.setVisible(engineer.engineerId > 0);
        del.addActionListener(e -> delete());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(content(), cancel, 680 - 124, 520 - 48);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        acceptButton(ok);
        cancelButton(cancel);

        // C# は Load で読み込む (表示前に済ませておけば同じ結果)
        fill();
    }

    private void fill() {
        types = session.keishin.listConstructionTypes();

        for (var g : Grades) grade.addItems(Codes.engineerGradeName(g));
        type1.addItems("(なし)");
        type2.addItems("(なし)");
        for (var t : types) {
            type1.addItems(t.display());
            type2.addItems(t.display());
        }

        name.setText(engineer.engineerName);
        kana.setText(engineer.engineerKana == null ? "" : engineer.engineerKana);
        empCode.setText(engineer.employeeCode == null ? "" : engineer.employeeCode);
        hasBirth.setSelected(engineer.birthDate != null);
        if (engineer.birthDate != null) birth.setValue(engineer.birthDate);
        hasHire.setSelected(engineer.hireDate != null);
        if (engineer.hireDate != null) hire.setValue(engineer.hireDate);
        grade.setSelectedIndex(Math.max(0, Arrays.asList(Grades).indexOf(engineer.gradeCode)));
        qual.setText(engineer.qualificationName == null ? "" : engineer.qualificationName);
        cpd.setValue(clamp(engineer.cpdUnits));
        retired.setSelected(engineer.isRetired);
        remarks.setText(engineer.remarks == null ? "" : engineer.remarks);

        var i1 = indexOf(engineer.constTypeCode1);
        type1.setSelectedIndex(i1 >= 0 ? i1 + 1 : 0);
        var i2 = indexOf(engineer.constTypeCode2);
        type2.setSelectedIndex(i2 >= 0 ? i2 + 1 : 0);
    }

    private int indexOf(String code) {
        for (int i = 0; i < types.size(); i++) {
            if (types.get(i).constTypeCode.equals(code)) return i;
        }
        return -1;
    }

    private static BigDecimal clamp(BigDecimal v) {
        var max = BigDecimal.valueOf(999);
        return v.signum() < 0 ? BigDecimal.ZERO : v.compareTo(max) > 0 ? max : v;
    }

    /** 「保存」ボタンの処理 (テストからも呼ぶ)。 */
    public void save() {
        try {
            engineer.engineerName = name.getText().strip();
            engineer.engineerKana = kana.getText() == null || kana.getText().isBlank() ? null : kana.getText().strip();
            engineer.employeeCode = empCode.getText() == null || empCode.getText().isBlank() ? null : empCode.getText().strip();
            engineer.birthDate = hasBirth.isSelected() ? birth.getValue() : null;
            engineer.hireDate = hasHire.isSelected() ? hire.getValue() : null;
            engineer.gradeCode = Grades[Math.max(0, grade.getSelectedIndex())];
            engineer.qualificationName = qual.getText() == null || qual.getText().isBlank() ? null : qual.getText().strip();
            engineer.constTypeCode1 = type1.getSelectedIndex() > 0 ? types.get(type1.getSelectedIndex() - 1).constTypeCode : null;
            engineer.constTypeCode2 = type2.getSelectedIndex() > 0 ? types.get(type2.getSelectedIndex() - 1).constTypeCode : null;
            engineer.cpdUnits = cpd.getValue();
            engineer.isRetired = retired.isSelected();
            engineer.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

            session.keishin.saveEngineer(session.currentUser(), engineer);
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void delete() {
        if (!Ui.confirm(this, engineer.engineerName + " を削除します。")) return;

        try {
            session.keishin.deleteEngineer(session.currentUser(), engineer.engineerId);
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        }
    }

    /*--- テスト用 ---*/

    public TextBox nameBox() { return name; }
    public ComboBox type1Box() { return type1; }
}
