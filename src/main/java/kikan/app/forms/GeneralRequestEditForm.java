package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.EvidencePanel;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextArea;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.EvidenceSource;
import kikan.core.models.FieldTypes;
import kikan.core.models.GeneralRequest;
import kikan.core.models.RequestField;
import kikan.core.models.RequestType;
import kikan.core.models.ValidationIssue;
import kikan.core.services.GeneralRequestService;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.text.JTextComponent;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** 稟議・購買・出張などの汎用申請の作成・編集。入力項目は申請種別マスタから組み立てる。 */
public final class GeneralRequestEditForm extends FormBase {
    private final Session session;
    private final GeneralRequest request;
    private final RequestType type;
    private final List<Department> departments;

    private final JLabel requestNo = Ui.value("(新規)");
    private final JLabel statusLabel = Ui.value("");
    private final DatePicker date = Ui.datePicker(140);
    private final TextBox title = Ui.text(430);
    private final ComboBox dept = Ui.combo(200);
    private final NumericUpDown amount = Ui.money(150);
    private final JLabel amountCaption = Ui.caption("金額");
    private final TextArea body = new TextArea(0, 70);
    private final TextBox remarks = Ui.text(600);

    private final WPanel fields = new WPanel().back(Color.WHITE);
    private final JScrollPane fieldsScroll = new JScrollPane(fields);
    private final Map<Integer, JComponent> fieldControls = new LinkedHashMap<>();

    private final EvidencePanel evidence;
    private final DefaultListModel<String> issueModel = new DefaultListModel<>();
    // 長い警告も読めるよう折り返す (C# の ListBox は右で切れていた)
    private final JList<String> issues = kikan.app.controls.LabelText.wrappingList(issueModel);

    public GeneralRequestEditForm(Session session, GeneralRequest request, RequestType type) {
        this.session = session;
        this.request = request;
        this.type = type;
        departments = session.master.listDepartments();
        evidence = new EvidencePanel(session, EvidenceSource.GeneralRequest);

        setText(request.requestId == 0
                ? type.typeName + " - 新規作成"
                : type.typeName + " - " + request.requestNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        minimumSize(1080, 720);
        clientSize(1160, 780);
        padding(16, 12, 16, 12);

        body.setFont(Ui.FontBase);
        issues.setFont(Ui.FontSub);
        fieldsScroll.setBorder(BorderFactory.createEmptyBorder());
        fieldsScroll.getViewport().setBackground(Color.WHITE);
        fieldsScroll.getVerticalScrollBar().setUnitIncrement(16);
        Win.dock(fieldsScroll, Dock.FILL);

        buildLayout();
        loadValues();
        validate_(false);
    }

    /*================================================================
     * レイアウト
     *==============================================================*/

    private void buildLayout() {
        var header = Ui.pageHeader(type.typeName, type.description);

        /*--- 共通ヘッダ ---*/
        // C# は 178 で、本文の入力欄 (高さ 70) の下が切れていた
        var top = new WPanel().dock(Dock.TOP).height(194).back(Color.WHITE).padding(16, 12, 16, 8).border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("申請番号"), 16, y + 4);
        requestNo.setFont(Ui.FontBold);
        add(top, requestNo, 110, y + 4);
        add(top, Ui.caption("状態"), 280, y + 4);
        statusLabel.setFont(Ui.FontBold);
        add(top, statusLabel, 330, y + 4);
        add(top, Ui.caption("申請日"), 460, y + 4);
        add(top, date, 520, y);
        y += 34;

        add(top, Ui.caption("件名"), 16, y + 4);
        add(top, title, 110, y);
        add(top, Ui.caption("申請部門"), 560, y + 4);
        add(top, dept, 630, y);
        y += 34;

        add(top, amountCaption, 16, y + 4);
        add(top, amount, 110, y);
        y += 34;

        add(top, Ui.caption(type.bodyCaption()), 16, y + 4);
        Win.width(body, 700);
        add(top, body, 110, y);

        /*--- 入力項目と証憑 ---*/
        var center = new WPanel().dock(Dock.FILL).back(Ui.Surface).padding(0, 10, 0, 0);

        var fieldCard = Ui.card("入力項目");
        fieldCard.dock(Dock.FILL);
        fieldCard.add(fieldsScroll);

        var side = new WPanel().dock(Dock.RIGHT).width(470).back(Ui.Surface).padding(10, 0, 0, 0);

        var evidenceCard = Ui.card("証憑・添付資料");
        evidenceCard.dock(Dock.FILL);
        evidenceCard.add(evidence);

        var issueCard = Ui.card("入力チェック");
        issueCard.dock(Dock.BOTTOM).height(170);
        var issueScroll = new JScrollPane(issues);
        issueScroll.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        Win.dock(issueScroll, Dock.FILL);
        issueCard.add(issueScroll);

        side.add(evidenceCard);
        side.add(new WPanel().dock(Dock.BOTTOM).height(10).back(Ui.Surface));
        side.add(issueCard);

        center.add(fieldCard);
        center.add(side);

        /*--- 操作 ---*/
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(0, 12, 0, 0);

        var check = Ui.normalButton("入力チェック", 110);
        check.addActionListener(e -> validate_(true));

        var save = Ui.normalButton("下書き保存", 110);
        save.addActionListener(e -> save(false));

        var submit = Ui.primaryButton("申請する", 120);
        submit.addActionListener(e -> save(true));

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(check, save, submit, close);
        bottom.add(flow);

        /*--- 備考 ---*/
        var remarkPanel = new WPanel().dock(Dock.BOTTOM).height(34).back(Ui.Surface);
        add(remarkPanel, Ui.caption("備考"), 0, 8);
        add(remarkPanel, remarks, 44, 4);

        add(center);
        add(remarkPanel);
        add(bottom);
        add(top);
        add(header);
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /** 入力項目の幅。C# は 430 で、画面が最小の大きさのとき入力項目の枠から右にはみ出していた。 */
    private static final int FieldWidth = 360;

    /** 申請種別の定義から入力項目を組み立てる。 */
    private void buildFields() {
        fields.removeAll();
        fieldControls.clear();

        var y = 8;
        for (var f : type.fields.stream().sorted(Comparator.comparingInt(x -> x.displayOrder)).toList()) {
            var caption = Ui.label(f.fieldName + (f.isRequired ? " *" : ""),
                    f.isRequired ? Ui.FontBold : Ui.FontBase,
                    f.isRequired ? Ui.PrimaryDark : Ui.TextSub);
            Win.add(fields, caption, 12, y + 5);

            JComponent input = switch (f.fieldType) {
                case FieldTypes.Multiline -> {
                    var t = new TextArea(FieldWidth, 76);
                    t.setFont(Ui.FontBase);
                    yield t;
                }
                case FieldTypes.Date -> Ui.datePicker(150);
                case FieldTypes.Number -> {
                    var n = new NumericUpDown();
                    Win.width(n, 150);
                    n.setFont(Ui.FontBase);
                    n.setDecimalPlaces(1);
                    n.setMaximum(new BigDecimal("999999999"));
                    n.setMinimum(BigDecimal.ZERO);
                    n.setTextAlignRight(true);
                    yield n;
                }
                case FieldTypes.Amount -> Ui.money(150);
                case FieldTypes.Choice -> buildChoice(f);
                default -> Ui.text(FieldWidth);
            };

            Win.add(fields, input, 160, y);
            fieldControls.put(f.fieldNo, input);

            var h = Win.heightOf(input);

            if (f.hintText != null && !f.hintText.isBlank()) {
                var hint = Ui.label(f.hintText, Ui.FontSub, Ui.TextSub);
                Win.add(fields, hint, 162, y + h + 1, FieldWidth, 18);
                h += 20;
            }

            y += h + 12;
        }

        if (type.fields.isEmpty()) {
            Win.add(fields, Ui.label("この申請種別に追加の入力項目はありません。", Ui.FontBase, Ui.TextSub), 12, 12);
        }
        fields.revalidate();
        fields.repaint();
    }

    private static ComboBox buildChoice(RequestField f) {
        var c = Ui.combo(240);
        c.addItems("");
        for (var choice : f.choiceList()) c.addItems(choice);
        c.setSelectedIndex(0);
        return c;
    }

    /*================================================================
     * 値の読み書き
     *==============================================================*/

    private void loadValues() {
        buildFields();

        dept.displayMember(x -> x instanceof Department d ? d.deptName : String.valueOf(x));
        for (var d : departments) dept.addItems(d);

        requestNo.setText(request.requestNo == null || request.requestNo.isEmpty() ? "(保存時に採番)" : request.requestNo);
        statusLabel.setText(request.statusName());
        statusLabel.setForeground(Codes.ReqReturned.equals(request.status) ? Ui.Warning : Ui.TextMain);
        date.setValue(request.requestDate == null ? LocalDate.now() : request.requestDate);
        title.setText(request.title);
        body.setText(request.body != null ? request.body : "");
        remarks.setText(request.remarks != null ? request.remarks : "");
        amount.setValue(amount.getMaximum().min(BigDecimal.ZERO.max(request.amount)));

        amountCaption.setText(type.amountCaption());
        amountCaption.setVisible(type.hasAmount);
        amount.setVisible(type.hasAmount);

        var idx = -1;
        for (int i = 0; i < departments.size(); i++) {
            if (departments.get(i).deptCode.equals(request.deptCode)) { idx = i; break; }
        }
        dept.setSelectedIndex(idx >= 0 ? idx : 0);

        for (var f : type.fields) {
            var c = fieldControls.get(f.fieldNo);
            if (c == null) continue;
            var value = request.values.get(f.fieldNo);
            setControlValue(c, f, value);
        }

        evidence.bind(request.requestId);
        evidence.readOnlyMode = !request.isEditable() && request.requestId != 0;
    }

    private static void setControlValue(JComponent c, RequestField f, String value) {
        if (c instanceof DatePicker dp) {
            var d = GeneralRequestService.tryParseDate(value);
            if (d != null) dp.setValue(d.toLocalDate());
        } else if (c instanceof NumericUpDown n) {
            var v = GeneralRequestService.tryParseDecimal((value == null ? "" : value).replace(",", ""));
            if (v != null) n.setValue(v.max(n.getMinimum()).min(n.getMaximum()));
        } else if (c instanceof ComboBox cb) {
            cb.setSelectedItem(value != null ? value : "");
            if (cb.getSelectedIndex() < 0) cb.setSelectedIndex(0);
        } else if (c instanceof TextArea t) {
            t.setText(value != null ? value : "");
        } else if (c instanceof JTextComponent t) {
            t.setText(value != null ? value : "");
        }
    }

    private static String getControlValue(JComponent c) {
        if (c instanceof DatePicker dp) return Fmt.d(dp.getValue(), "yyyy/MM/dd");
        if (c instanceof NumericUpDown n) return Fmt.n(n.getValue(), "0.##");
        if (c instanceof ComboBox cb) return cb.getSelectedItem() == null ? null : cb.getSelectedItem().toString();
        if (c instanceof TextArea t) return t.getText();
        if (c instanceof JTextComponent t) return t.getText();
        return null;
    }

    private void applyToModel() {
        request.requestDate = date.getValue();
        request.title = title.getText().strip();
        request.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : session.currentUser().deptCode;
        request.deptName = dept.getSelectedItem() instanceof Department d ? d.deptName : null;
        request.amount = type.hasAmount ? amount.getValue() : BigDecimal.ZERO;
        request.body = body.getText() == null || body.getText().isBlank() ? null : body.getText().strip();
        request.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

        request.values.clear();
        for (var e : fieldControls.entrySet())
            request.values.put(e.getKey(), getControlValue(e.getValue()));
    }

    /*================================================================
     * 検証と保存
     *==============================================================*/

    private List<ValidationIssue> validate_(boolean showMessage) {
        applyToModel();

        List<ValidationIssue> list;
        try {
            list = session.general.validate(request, type);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return new ArrayList<>();
        }

        issueModel.clear();
        for (var i : list.stream().sorted(Comparator.comparing((ValidationIssue v) -> !v.isError)).toList())
            issueModel.addElement(i.toString());
        if (list.isEmpty()) issueModel.addElement("問題は見つかりませんでした。");

        if (showMessage) {
            var errors = list.stream().filter(i -> i.isError).count();
            if (errors == 0) Ui.info(this, "入力内容に問題はありません。");
            else Ui.warn(this, "エラーが " + errors + " 件あります。修正しないと申請できません。");
        }

        return list;
    }

    private void save(boolean submit) {
        applyToModel();

        if (request.title == null || request.title.isBlank()) {
            Ui.warn(this, "件名を入力してください。");
            title.requestFocusInWindow();
            return;
        }

        if (submit) {
            var list = validate_(false);
            var errors = list.stream().filter(i -> i.isError).toList();
            if (!errors.isEmpty()) {
                Ui.warn(this, "次の内容を修正してください。\n\n" +
                        errors.stream().map(e -> "・" + e.target + " : " + e.message).collect(Collectors.joining("\n")));
                return;
            }

            var warns = list.stream().filter(i -> !i.isError).toList();
            var message = !warns.isEmpty()
                    ? "次の警告があります。このまま申請しますか?\n\n" +
                      warns.stream().map(w -> "・" + w.target + " : " + w.message).collect(Collectors.joining("\n"))
                    : "この内容で申請しますか?\n\n" + type.typeName + "\n件名 : " + request.title +
                      (type.hasAmount ? "\n" + type.amountCaption() + " : " + Fmt.n0(request.amount) + " 円" : "");

            if (!Ui.confirm(this, message, "申請の確認")) return;
        }

        try {
            Ui.busy(this, () -> {
                var id = session.general.save(session.currentUser(), request);
                evidence.commitPending(id);
                if (submit) session.general.submit(session.currentUser(), id);
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        Ui.info(this, submit
                ? "申請しました。\n申請番号 : " + request.requestNo
                : "下書きを保存しました。\n申請番号 : " + request.requestNo);

        setDialogResult(DialogResult.OK);
    }

    /*--- テスト用 ---*/

    public void runSave(boolean submit) {
        save(submit);
    }

    public void setTitleText(String text) {
        title.setText(text);
    }

    public void setAmount(BigDecimal value) {
        amount.setValue(value);
    }

    /** 入力項目に値を入れる (FieldNo ごと)。 */
    public void setFieldValue(int fieldNo, String value) {
        var c = fieldControls.get(fieldNo);
        if (c == null) return;
        var f = type.fields.stream().filter(x -> x.fieldNo == fieldNo).findFirst().orElse(null);
        setControlValue(c, f, value);
    }

    public GeneralRequest request() {
        return request;
    }

    public List<String> issueTexts() {
        var list = new ArrayList<String>();
        for (int i = 0; i < issueModel.size(); i++) list.add(issueModel.get(i));
        return list;
    }
}
