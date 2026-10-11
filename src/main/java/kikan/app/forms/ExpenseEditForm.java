package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.EvidencePanel;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.EvidenceSource;
import kikan.core.models.ExpenseLine;
import kikan.core.models.ExpenseRequest;
import kikan.core.models.Partner;
import kikan.core.models.ValidationIssue;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** 経費申請の作成・編集。 */
public final class ExpenseEditForm extends FormBase {
    private final Session session;
    private final ExpenseRequest request;
    private final List<Department> departments;
    private final List<Partner> partners;

    private final JLabel requestNo = Ui.value("(新規)");
    private final JLabel statusLabel = Ui.value("");
    private final DatePicker date = Ui.datePicker(140);
    private final TextBox title = Ui.text(430);
    private final ComboBox dept = Ui.combo(200);
    private final ComboBox method = Ui.combo(160);
    private final NumericUpDown advance = Ui.money(140);
    private final ComboBox cardPartner = Ui.combo(240);
    private final TextBox remarks = Ui.text(600);
    private final JLabel advanceCaption = Ui.caption("仮払金額");
    private final JLabel cardCaption = Ui.caption("カード会社");

    private final DataGridView lines = Ui.grid();
    private final JLabel totals = new JLabel();
    private final DefaultListModel<String> issueModel = new DefaultListModel<>();
    // 長い警告も読めるよう折り返す (C# の ListBox は右で切れていた)
    private final JList<String> issues = kikan.app.controls.LabelText.wrappingList(issueModel);
    private final EvidencePanel evidence;
    private final JTabbedPane sideTabs = new JTabbedPane();

    public ExpenseEditForm(Session session, ExpenseRequest request) {
        this.session = session;
        this.request = request;

        departments = session.master.listDepartments();
        partners = session.master.listPartners();
        evidence = new EvidencePanel(session, EvidenceSource.ExpenseRequest);

        setText(request.requestId == 0 ? "経費申請の作成" : "経費申請の編集 - " + request.requestNo);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        minimumSize(1020, 720);
        clientSize(1080, 760);

        totals.setFont(Ui.FontBase);
        totals.setForeground(Ui.PrimaryDark);
        totals.setBackground(Ui.PrimaryLight);
        totals.setOpaque(true);
        totals.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
        totals.setVerticalAlignment(JLabel.CENTER);
        Win.dock(totals, Dock.BOTTOM);
        Win.height(totals, 56);

        issues.setFont(Ui.FontSub);
        Win.dock(sideTabs, Dock.FILL);
        sideTabs.setFont(Ui.FontBase);

        buildLayout();
        loadValues();
        refreshLines();
    }

    /*================================================================
     * 画面構築
     *==============================================================*/

    private void buildLayout() {
        var header = Ui.pageHeader("経費申請", "明細を追加して申請してください。申請すると承認ルートに従って回付されます。");
        header.padding(16, 8, 16, 0);
        header.height(56);

        /*--- ヘッダ入力 ---*/
        var top = new WPanel().dock(Dock.TOP).height(176).back(Color.WHITE).padding(16, 12, 16, 8).border(Ui.Border);

        var y = 14;
        addTo(top, Ui.caption("申請番号"), 16, y + 4);
        requestNo.setFont(Ui.FontBold);
        addTo(top, requestNo, 110, y + 4);
        addTo(top, Ui.caption("状態"), 280, y + 4);
        statusLabel.setFont(Ui.FontBold);
        addTo(top, statusLabel, 330, y + 4);
        addTo(top, Ui.caption("申請日"), 460, y + 4);
        addTo(top, date, 520, y);
        y += 34;

        addTo(top, Ui.caption("件名"), 16, y + 4);
        addTo(top, title, 110, y);
        addTo(top, Ui.caption("負担部門"), 560, y + 4);
        addTo(top, dept, 630, y);
        y += 34;

        addTo(top, Ui.caption("支払方法"), 16, y + 4);
        addTo(top, method, 110, y);
        addTo(top, advanceCaption, 290, y + 4);
        addTo(top, advance, 360, y);
        addTo(top, cardCaption, 520, y + 4);
        addTo(top, cardPartner, 600, y);
        y += 34;

        addTo(top, Ui.caption("備考"), 16, y + 4);
        addTo(top, remarks, 110, y);

        /*--- 明細 ---*/
        var center = new WPanel().dock(Dock.FILL).back(Ui.Surface).padding(0, 10, 0, 0);

        var lineCard = Ui.card("経費明細");
        lineCard.dock(Dock.FILL);

        lines.columns.addRange(
                Ui.col("LineNo", "No", 40, true),
                Ui.col("ExpenseDate", "発生日", 90),
                Ui.col("Category", "費目", 130),
                Ui.col("Account", "勘定科目", 130),
                Ui.col("Dept", "部門", 90),
                Ui.col("Partner", "取引先", 130),
                Ui.col("Description", "摘要", 220),
                Ui.moneyCol("Amount", "税込金額"),
                Ui.col("Tax", "税区分", 110),
                Ui.moneyCol("TaxAmount", "消費税", 90),
                Ui.col("Receipt", "領収書", 60),
                Ui.col("Invoice", "適格", 50));
        lines.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editLine(); });

        var lineButtons = new FlowPanel().dock(Dock.BOTTOM).height(42).back(Color.WHITE)
                .wrap(false).padding(0, 8, 0, 0);
        var addBtn = Ui.primaryButton("明細を追加", 110);
        addBtn.addActionListener(e -> addLine());
        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> editLine());
        var copyBtn = Ui.normalButton("複製", 80);
        copyBtn.addActionListener(e -> copyLine());
        var delBtn = Ui.normalButton("削除", 80);
        delBtn.addActionListener(e -> deleteLine());
        var upBtn = Ui.normalButton("↑", 40);
        upBtn.addActionListener(e -> moveLine(-1));
        var downBtn = Ui.normalButton("↓", 40);
        downBtn.addActionListener(e -> moveLine(1));
        lineButtons.addAll(addBtn, editBtn, copyBtn, delBtn, upBtn, downBtn);

        lineCard.add(lines);
        lineCard.add(totals);
        lineCard.add(lineButtons);

        /*--- 右ペイン : 入力チェックと証憑 ---*/
        var issuePage = new WPanel().back(Color.WHITE).padding(8);
        var issueScroll = new JScrollPane(issues);
        issueScroll.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        Win.dock(issueScroll, Dock.FILL);
        issuePage.add(issueScroll);

        var evidencePage = new WPanel().back(Color.WHITE).padding(8);
        evidencePage.add(evidence);

        sideTabs.addTab("入力チェック", issuePage);
        sideTabs.addTab("証憑の添付", evidencePage);

        var sidePanel = new WPanel().dock(Dock.RIGHT).width(470).back(Ui.Surface).padding(10, 0, 0, 0);
        sidePanel.add(sideTabs);

        center.add(lineCard);
        center.add(sidePanel);

        /*--- 操作ボタン ---*/
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(0, 12, 0, 0);

        var check = Ui.normalButton("入力チェック", 110);
        check.addActionListener(e -> runValidation(true));

        var save = Ui.normalButton("下書き保存", 110);
        save.addActionListener(e -> save(false));

        var submit = Ui.primaryButton("申請する", 120);
        submit.addActionListener(e -> save(true));

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).direction(FlowPanel.Direction.LEFT_TO_RIGHT)
                .wrap(false).back(Ui.Surface);
        flow.addAll(check, save, submit, cancel);
        bottom.add(flow);

        add(center);
        add(bottom);
        add(top);
        add(header);
        padding(16, 12, 16, 12);

        method.onSelectedIndexChanged(this::updateMethodFields);
    }

    private static void addTo(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private void loadValues() {
        dept.displayMember(x -> x instanceof Department d ? d.deptName : String.valueOf(x));
        for (var d : departments) dept.addItems(d);

        cardPartner.addItems("(指定なし)");
        for (var p : partners) cardPartner.addItems(p);

        method.addItems("立替精算", "仮払精算", "法人カード");

        evidence.bind(request.requestId);
        evidence.readOnlyMode = request.requestId != 0 && !request.isEditable();

        requestNo.setText(request.requestNo == null || request.requestNo.isEmpty() ? "(保存時に採番)" : request.requestNo);
        statusLabel.setText(request.statusName());
        statusLabel.setForeground(Codes.ReqReturned.equals(request.status) ? Ui.Warning : Ui.TextMain);
        date.setValue(request.requestDate == null ? LocalDate.now() : request.requestDate);
        title.setText(request.title);
        remarks.setText(request.remarks != null ? request.remarks : "");
        advance.setValue(advance.getMaximum().min(BigDecimal.ZERO.max(request.advanceAmount)));

        var deptIdx = indexOf(departments, d -> d.deptCode.equals(request.deptCode));
        dept.setSelectedIndex(deptIdx >= 0 ? deptIdx : 0);

        method.setSelectedIndex(switch (request.paymentMethod) {
            case Codes.PayAdvance -> 1;
            case Codes.PayCard -> 2;
            default -> 0;
        });

        if (request.partnerCode != null && !request.partnerCode.isEmpty()) {
            var idx = indexOf(partners, p -> p.partnerCode.equals(request.partnerCode));
            cardPartner.setSelectedIndex(idx >= 0 ? idx + 1 : 0);
        } else {
            cardPartner.setSelectedIndex(0);
        }

        updateMethodFields();
    }

    private static <T> int indexOf(List<T> list, java.util.function.Predicate<T> pred) {
        for (int i = 0; i < list.size(); i++) if (pred.test(list.get(i))) return i;
        return -1;
    }

    private String selectedMethod() {
        return switch (method.getSelectedIndex()) {
            case 1 -> Codes.PayAdvance;
            case 2 -> Codes.PayCard;
            default -> Codes.PayReimburse;
        };
    }

    private void updateMethodFields() {
        var m = selectedMethod();
        var isAdvance = Codes.PayAdvance.equals(m);
        var isCard = Codes.PayCard.equals(m);

        advanceCaption.setVisible(isAdvance);
        advance.setVisible(isAdvance);
        cardCaption.setVisible(isCard);
        cardPartner.setVisible(isCard);

        if (!isAdvance) advance.setValue(BigDecimal.ZERO);
        if (!isCard && cardPartner.itemCount() > 0) cardPartner.setSelectedIndex(0);
    }

    /*================================================================
     * 明細操作
     *==============================================================*/

    private String currentDeptCode() {
        return dept.getSelectedItem() instanceof Department d ? d.deptCode : session.currentUser().deptCode;
    }

    private void addLine() {
        var line = new ExpenseLine();
        line.expenseDate = LocalDate.now();
        line.deptCode = currentDeptCode();
        var f = new ExpenseLineForm(session, line, currentDeptCode());
        if (f.showDialog(this) != DialogResult.OK) return;

        request.lines.add(f.result());
        refreshLines();
    }

    private void editLine() {
        var idx = selectedIndex();
        if (idx < 0) return;

        var f = new ExpenseLineForm(session, request.lines.get(idx), currentDeptCode());
        if (f.showDialog(this) != DialogResult.OK) return;

        request.lines.set(idx, f.result());
        refreshLines(idx);
    }

    private void copyLine() {
        var idx = selectedIndex();
        if (idx < 0) return;

        var copy = request.lines.get(idx).clone();
        copy.lineId = 0;
        request.lines.add(idx + 1, copy);
        refreshLines(idx + 1);
    }

    private void deleteLine() {
        var idx = selectedIndex();
        if (idx < 0) return;
        if (!Ui.confirm(this, "明細 " + (idx + 1) + " を削除しますか?")) return;

        request.lines.remove(idx);
        refreshLines(Math.min(idx, request.lines.size() - 1));
    }

    private void moveLine(int delta) {
        var idx = selectedIndex();
        if (idx < 0) return;

        var target = idx + delta;
        if (target < 0 || target >= request.lines.size()) return;

        var a = request.lines.get(idx);
        request.lines.set(idx, request.lines.get(target));
        request.lines.set(target, a);
        refreshLines(target);
    }

    private int selectedIndex() {
        if (lines.getCurrentRow() == null) {
            Ui.warn(this, "明細を選択してください。");
            return -1;
        }
        return lines.getCurrentRow().index();
    }

    private void refreshLines() {
        refreshLines(-1);
    }

    private void refreshLines(int selectIndex) {
        try {
            session.expense.recalculate(request);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }

        lines.rows.clear();
        var no = 1;
        for (var l : request.lines) {
            l.lineNo = no++;
            var i = lines.rows.add(
                    l.lineNo,
                    Fmt.d(l.expenseDate, "yyyy/MM/dd"),
                    l.categoryName != null ? l.categoryName : l.categoryCode,
                    l.accountCode + " " + (l.accountName != null ? l.accountName : ""),
                    l.deptName != null ? l.deptName : l.deptCode,
                    l.partnerName != null ? l.partnerName : "",
                    l.description,
                    l.amount,
                    l.taxName != null ? l.taxName : l.taxCode,
                    l.taxAmount,
                    l.hasReceipt ? "あり" : "なし",
                    l.hasInvoiceReg ? "○" : "−");

            if (!l.hasReceipt) lines.rows.get(i).cells("Receipt").style().foreColor = Ui.Warning;
            if (l.nonDeductibleTax.signum() > 0) lines.rows.get(i).cells("Invoice").style().foreColor = Ui.Warning;
        }
        lines.refresh();

        if (selectIndex >= 0 && selectIndex < lines.rows.count())
            lines.setCurrentCell(lines.rows.get(selectIndex).cells(0));

        var nonDeductible = Dec.sum(request.lines, l -> l.nonDeductibleTax);
        // C# は 1 行に並べていたため、画面が最小の大きさのとき右端で切れていた。
        // 件数・合計 / 消費税 / 仮払 の行に分け、行数に合わせて高さを変える。
        var text =
                "件数 " + request.lines.size() + " 件    税込合計 " + Fmt.n0(request.totalAmount) + " 円    " +
                "費用計上額 " + Fmt.n0(request.totalNet) + " 円\r\n" +
                "控除対象消費税 " + Fmt.n0(request.totalTax) + " 円" +
                (nonDeductible.signum() > 0 ? "    控除対象外消費税 " + Fmt.n0(nonDeductible) + " 円 (費用算入)" : "");

        if (Codes.PayAdvance.equals(selectedMethod()) && advance.getValue().signum() > 0) {
            var diff = request.totalAmount.subtract(advance.getValue());
            text += diff.signum() >= 0
                    ? "\r\n仮払 " + Fmt.n0(advance.getValue()) + " 円 → 追加支給 " + Fmt.n0(diff) + " 円"
                    : "\r\n仮払 " + Fmt.n0(advance.getValue()) + " 円 → 返金 " + Fmt.n0(diff.negate()) + " 円";
        }
        totalsText = text;
        totals.setText(ExpenseLineForm.preHtml(text));
        Win.height(totals, text.split("\r\n").length > 2 ? 76 : 56);

        runValidation(false);
    }

    private String totalsText = "";

    /*================================================================
     * 検証と保存
     *==============================================================*/

    private List<ValidationIssue> runValidation(boolean showMessage) {
        applyHeaderToModel();

        List<ValidationIssue> list;
        try {
            list = session.expense.validate(request);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return new ArrayList<>();
        }

        issueModel.clear();
        // C# の OrderByDescending(i => i.IsError) (エラーを先に。同じ種類の中は元の順)
        for (var i : list.stream().sorted(Comparator.comparing((ValidationIssue v) -> !v.isError)).toList())
            issueModel.addElement(i.toString());

        if (list.isEmpty())
            issueModel.addElement("問題は見つかりませんでした。");

        if (showMessage) {
            var errors = list.stream().filter(i -> i.isError).count();
            var warns = list.size() - errors;
            if (errors == 0 && warns == 0) Ui.info(this, "入力内容に問題はありません。");
            else if (errors == 0) Ui.info(this, "警告が " + warns + " 件あります。内容を確認のうえ申請してください。");
            else Ui.warn(this, "エラーが " + errors + " 件あります。修正しないと申請できません。");
        }

        return list;
    }

    private void applyHeaderToModel() {
        request.requestDate = date.getValue();
        request.title = title.getText().strip();
        request.deptCode = currentDeptCode();
        request.paymentMethod = selectedMethod();
        request.advanceAmount = Codes.PayAdvance.equals(selectedMethod()) ? advance.getValue() : BigDecimal.ZERO;
        request.partnerCode = Codes.PayCard.equals(selectedMethod())
                ? (cardPartner.getSelectedItem() instanceof Partner p ? p.partnerCode : null)
                : null;
        request.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();
    }

    private void save(boolean submit) {
        applyHeaderToModel();

        if (request.title == null || request.title.isBlank()) {
            Ui.warn(this, "件名を入力してください。");
            title.requestFocusInWindow();
            return;
        }

        if (submit) {
            var list = runValidation(false);
            var errors = list.stream().filter(i -> i.isError).toList();
            if (!errors.isEmpty()) {
                Ui.warn(this, "次の内容を修正してください。\n\n" +
                        errors.stream().map(e -> "・" + e.target + " : " + e.message).collect(Collectors.joining("\n")));
                return;
            }

            var warns = list.stream().filter(i -> !i.isError).toList();
            var message = !warns.isEmpty()
                    ? "次の警告があります。このまま申請しますか?\n\n" +
                      warns.stream().map(w -> "・" + w.target + " : " + w.message).collect(Collectors.joining("\n")) +
                      "\n\n合計 " + Fmt.n0(request.totalAmount) + " 円"
                    : "この内容で申請しますか?\n\n件名 : " + request.title + "\n合計 : " + Fmt.n0(request.totalAmount) + " 円";

            if (!Ui.confirm(this, message, "申請の確認")) return;
        }

        try {
            Ui.busy(this, () -> {
                var id = session.expense.save(session.currentUser(), request);
                evidence.commitPending(id);
                if (submit) session.expense.submit(session.currentUser(), id);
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

    /** 下書き保存 (submit=false) / 申請する (submit=true) のボタンの処理。 */
    public void runSave(boolean submit) {
        save(submit);
    }

    /** 明細を足す (明細の入力画面で確定した結果の代わり)。 */
    public void addLineForTest(ExpenseLine line) {
        request.lines.add(line);
        refreshLines();
    }

    public void setTitleText(String text) {
        title.setText(text);
    }

    public ExpenseRequest request() {
        return request;
    }

    public DataGridView linesGrid() {
        return lines;
    }

    public String totalsText() {
        return totalsText;
    }

    public List<String> issueTexts() {
        var list = new ArrayList<String>();
        for (int i = 0; i < issueModel.size(); i++) list.add(issueModel.get(i));
        return list;
    }

    public EvidencePanel evidencePanel() {
        return evidence;
    }

    /** 右のタブを切り替える (0=入力チェック / 1=証憑の添付)。 */
    public void selectSideTab(int index) {
        sideTabs.setSelectedIndex(index);
    }
}
