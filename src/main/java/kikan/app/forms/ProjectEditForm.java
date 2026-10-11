package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Partner;
import kikan.core.models.Project;
import kikan.core.models.ProjectJvMember;
import kikan.core.models.User;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 工事の登録・編集。基本情報と JV の構成を 1 画面で扱う。
 */
public final class ProjectEditForm extends FormBase {
    private final Session session;
    private final Project project;
    private final boolean isNew;

    private final TextBox code = Ui.text(160);
    private final TextBox name = Ui.text(420);
    private final TextBox kana = Ui.text(280);
    private final ComboBox partner = Ui.combo(260);
    private final ComboBox dept = Ui.combo(180);
    private final ComboBox manager = Ui.combo(180);
    private final TextBox site = Ui.text(420);
    private final TextBox contract = Ui.text(140);
    private final DatePicker contractDate = Ui.datePicker();
    private final DatePicker start = Ui.datePicker();
    private final DatePicker end = Ui.datePicker();
    private final ComboBox method = Ui.combo(160);
    private final JCheckBox isJv = checkBox("JV (共同企業体)", false);
    private final TextBox jvRate = Ui.text(80);
    private final JCheckBox isSponsor = checkBox("幹事会社", true);
    private final JCheckBox active = checkBox("有効", true);
    private final TextBox remarks = Ui.text(560);
    private final DataGridView jvGrid = Ui.grid();
    private final JLabel jvInfo = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Partner> partners = new ArrayList<>();

    private static JCheckBox checkBox(String text, boolean checked) {
        var c = new JCheckBox(text, checked);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    public ProjectEditForm(Session session, Project project, boolean isNew) {
        this.session = session;
        this.project = project;
        this.isNew = isNew;

        setText(isNew ? "工事の登録" : "工事の編集 - " + project.projectCode + " " + project.projectName);
        size(1000, 760);
        minimumSize(900, 700);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        // Dock=Fill を先に追加する
        add(buildJvCard());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader(isNew ? "工事の登録" : "工事の編集",
                "工事番号は後から変更できません。JV の場合は構成員と出資比率を登録してください。"));

        loadMasters();
        loadProject();
    }

    private WPanel buildHeader() {
        // C# 版の不具合を修正: 高さ 258 では最後の「備考」行 (y=268) が切れていたので、収まる高さにする
        var top = new WPanel().dock(Dock.TOP).height(304).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("工事番号"), 16, y + 4);
        code.setEnabled(isNew);
        add(top, code, 110, y);
        add(top, Ui.caption("状態"), 300, y + 4);
        add(top, Ui.value(project.statusName()), 350, y + 4);
        add(top, active, 460, y + 4);
        y += 32;

        add(top, Ui.caption("工事名"), 16, y + 4);
        add(top, name, 110, y);
        y += 32;

        add(top, Ui.caption("カナ"), 16, y + 4);
        add(top, kana, 110, y);
        y += 32;

        add(top, Ui.caption("発注者"), 16, y + 4);
        add(top, partner, 110, y);
        add(top, Ui.caption("施工部門"), 400, y + 4);
        add(top, dept, 470, y);
        add(top, Ui.caption("工事責任者"), 670, y + 4);
        add(top, manager, 750, y);
        y += 32;

        add(top, Ui.caption("現場"), 16, y + 4);
        add(top, site, 110, y);
        y += 32;

        add(top, Ui.caption("請負金額"), 16, y + 4);
        contract.alignRight();
        add(top, contract, 110, y);
        add(top, Ui.caption("契約日"), 270, y + 4);
        add(top, contractDate, 330, y);
        add(top, Ui.caption("収益認識"), 480, y + 4);
        method.addItems(Codes.RecogCompleted, Codes.RecogPercentage);
        method.displayMember(x -> Codes.recognitionName((String) x));
        add(top, method, 550, y);
        y += 32;

        add(top, Ui.caption("工期"), 16, y + 4);
        add(top, start, 110, y);
        add(top, Ui.value("〜"), 250, y + 4);
        add(top, end, 275, y);
        y += 32;

        add(top, isJv, 110, y + 4);
        isJv.addItemListener(e -> updateJvState());
        add(top, Ui.caption("自社の比率"), 250, y + 4);
        jvRate.alignRight();
        jvRate.onTextChanged(this::updateJvInfo);
        add(top, jvRate, 330, y);
        add(top, Ui.value("%"), 416, y + 4);
        add(top, isSponsor, 450, y + 4);
        y += 32;

        add(top, Ui.caption("備考"), 16, y + 4);
        add(top, remarks, 110, y);

        return top;
    }

    private WPanel buildJvCard() {
        var card = Ui.card("JV の構成員 (出資比率の合計を 100% にします)");
        card.dock(Dock.FILL);

        var partnerCol = GridColumn.combo("Partner", "取引先", 200);

        jvGrid.columns.addRange(
                Ui.col("Member", "構成員名", 260),
                partnerCol,
                Ui.col("Rate", "出資比率(%)", 100, true),
                GridColumn.check("Self", "自社", 60),
                GridColumn.check("Sponsor", "幹事", 60),
                Ui.col("Remarks", "備考", 240));

        // C# 版の不具合を修正: C# は Ui.Grid() の ReadOnly = true のままで、JV の構成員を入力できなかった。
        // 表を編集できるようにし、入力用の空行も出す。
        jvGrid.setReadOnly(false);
        jvGrid.setAllowUserToAddRows(true);
        jvGrid.setAllowUserToDeleteRows(true);
        jvGrid.onDataError(() -> { });
        jvGrid.onCurrentCellDirtyStateChanged(() -> jvGrid.commitEdit());
        jvGrid.onCellValueChanged(e -> updateJvInfo());

        card.add(jvGrid);

        var note = new WPanel().dock(Dock.BOTTOM).height(40).back(Ui.Surface);
        Win.add(note, jvInfo, 4, 12);

        card.add(note);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, close);
        bottom.add(flow);
        return bottom;
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadMasters() {
        partners = session.master.listPartners();
        for (var p : partners) partner.addItems(p);
        for (var d : session.master.listDepartments()) dept.addItems(d);

        manager.addItems("(未設定)");
        for (var u : session.master.listUsers()) manager.addItems(u);

        var col = jvGrid.columns.get("Partner");
        var items = new ArrayList<Object>();
        items.add("");
        for (var p : partners) items.add(p.partnerCode + " " + p.partnerName);
        col.items(items);
    }

    private void loadProject() {
        code.setText(project.projectCode);
        name.setText(project.projectName);
        kana.setText(project.projectKana == null ? "" : project.projectKana);
        site.setText(project.siteAddress == null ? "" : project.siteAddress);
        contract.setText(Fmt.n0(project.contractAmount.longValue()));
        contractDate.setValue(project.contractDate != null ? project.contractDate : LocalDate.now());
        start.setValue(project.startDate != null ? project.startDate : LocalDate.now());
        end.setValue(project.endDate != null ? project.endDate : LocalDate.now().plusMonths(3));
        method.setSelectedItem(project.recognitionMethod);
        if (method.getSelectedIndex() < 0) method.setSelectedIndex(0);
        isJv.setSelected(project.isJv);
        jvRate.setText(Fmt.n(project.jvShareRate, "0.##"));
        isSponsor.setSelected(project.isSponsor);
        active.setSelected(project.isActive);
        remarks.setText(project.remarks == null ? "" : project.remarks);

        partner.setSelectedItem(partners.stream().filter(p -> p.partnerCode.equals(project.partnerCode)).findFirst().orElse(null));
        for (var item : dept.items())
            if (item instanceof Department d && d.deptCode.equals(project.deptCode)) dept.setSelectedItem(item);

        if (project.managerUserId != null) {
            int managerId = project.managerUserId;
            for (var item : manager.items())
                if (item instanceof User u && u.userId == managerId) manager.setSelectedItem(item);
        } else {
            manager.setSelectedIndex(0);
        }

        jvGrid.rows.clear();
        for (var m : project.jvMembers) {
            var p = partners.stream().filter(x -> x.partnerCode.equals(m.partnerCode)).findFirst().orElse(null);
            jvGrid.rows.add(
                    m.memberName,
                    p == null ? "" : p.partnerCode + " " + p.partnerName,
                    m.shareRate, m.isSelf, m.isSponsor, m.remarks == null ? "" : m.remarks);
        }

        updateJvState();
    }

    private void updateJvState() {
        jvGrid.setEnabled(isJv.isSelected());
        jvGrid.table().setEnabled(isJv.isSelected());
        jvRate.setEnabled(isJv.isSelected());
        isSponsor.setEnabled(isJv.isSelected());
        updateJvInfo();
    }

    private void updateJvInfo() {
        if (!isJv.isSelected()) {
            jvInfo.setText("単独施工です。JV にする場合はチェックしてください。");
            jvInfo.setForeground(Ui.TextSub);
            return;
        }

        var total = BigDecimal.ZERO;
        for (var r : jvGrid.rows) {
            if (r.isNewRow()) continue;
            var v = r.cells("Rate").getValue();
            total = total.add(parseDecimal(v == null ? null : v.toString()));
        }

        var amount = parseDecimal(contract.getText());
        var rate = parseDecimal(jvRate.getText());
        var share = Dec.roundHalfUp(Dec.div(amount.multiply(rate), Dec.HUNDRED), 0);

        jvInfo.setText("構成員の比率合計 " + Fmt.n(total, "0.##") + "%   自社の取り分 " + Fmt.n0(share)
                + " 円 (請負 " + Fmt.n0(amount) + " 円 × " + Fmt.n(rate, "0.##") + "%)");
        jvInfo.setForeground(total.subtract(Dec.HUNDRED).abs().compareTo(new BigDecimal("0.01")) > 0 ? Ui.Danger : Ui.TextSub);
    }

    /** C# の decimal.TryParse (失敗は 0)。 */
    static BigDecimal parseDecimal(String s) {
        try {
            var t = (s == null ? "" : s).replace(",", "").strip();
            return new BigDecimal(t);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 「保存」ボタンの処理 (テストからも呼ぶ)。 */
    public void save() {
        try {
            if (!(partner.getSelectedItem() instanceof Partner p)) {
                Ui.warn(this, "発注者を選択してください。");
                return;
            }

            project.projectCode = code.getText().strip();
            project.projectName = name.getText().strip();
            project.projectKana = blank(kana.getText());
            project.partnerCode = p.partnerCode;
            project.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : session.currentUser().deptCode;
            project.managerUserId = manager.getSelectedItem() instanceof User u ? u.userId : null;
            project.siteAddress = blank(site.getText());
            project.contractAmount = parseDecimal(contract.getText());
            project.contractDate = contractDate.getValue();
            project.startDate = start.getValue();
            project.endDate = end.getValue();
            project.recognitionMethod = method.getSelectedItem() instanceof String m ? m : Codes.RecogCompleted;
            project.isJv = isJv.isSelected();
            project.jvShareRate = isJv.isSelected() ? parseDecimal(jvRate.getText()) : new BigDecimal("100");
            project.isSponsor = !isJv.isSelected() || isSponsor.isSelected();
            project.isActive = active.isSelected();
            project.remarks = blank(remarks.getText());

            project.jvMembers = collectJvMembers();

            var issues = session.projects.validate(project, isNew);
            if (issues.stream().anyMatch(i -> i.isError)) {
                Ui.warn(this, issues.stream().filter(i -> i.isError)
                        .map(i -> "[" + i.target + "] " + i.message).collect(Collectors.joining("\r\n")));
                return;
            }

            var warnings = issues.stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    warnings.stream().map(i -> "[" + i.target + "] " + i.message).collect(Collectors.joining("\r\n"))
                            + "\r\n" + "\r\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.projects.save(session.currentUser(), project, isNew));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private List<ProjectJvMember> collectJvMembers() {
        var list = new ArrayList<ProjectJvMember>();
        if (!isJv.isSelected()) return list;

        for (var r : jvGrid.rows) {
            if (r.isNewRow()) continue;

            var nv = r.cells("Member").getValue();
            var memberName = nv == null ? null : nv.toString().strip();
            if (memberName == null || memberName.isBlank()) continue;

            var display = r.cells("Partner").getValue() instanceof String s ? s : null;
            var partnerCode = display == null || display.isBlank() ? null : display.split(" ")[0];

            var m = new ProjectJvMember();
            m.projectId = project.projectId;
            m.partnerCode = partnerCode;
            m.memberName = memberName;
            var rv = r.cells("Rate").getValue();
            m.shareRate = parseDecimal(rv == null ? null : rv.toString());
            m.isSelf = Boolean.TRUE.equals(r.cells("Self").getValue());
            m.isSponsor = Boolean.TRUE.equals(r.cells("Sponsor").getValue());
            var rem = r.cells("Remarks").getValue();
            m.remarks = blank(rem == null ? null : rem.toString());
            list.add(m);
        }

        return list;
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /*--- テスト用 ---*/

    /** 入力欄 (テストから値を入れるため)。 */
    public TextBox codeBox() { return code; }
    public TextBox nameBox() { return name; }
    public TextBox contractBox() { return contract; }
    public ComboBox partnerBox() { return partner; }
    public JCheckBox jvCheck() { return isJv; }
    public TextBox jvRateBox() { return jvRate; }
    public DataGridView jvGrid() { return jvGrid; }
}
