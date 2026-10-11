package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Project;
import kikan.core.models.ProjectLabor;
import kikan.core.models.User;
import kikan.core.services.ProjectLaborService;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.KeyStroke;
import java.awt.Color;
import java.awt.event.ActionEvent;
import java.awt.event.KeyEvent;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 工数入力。日々の作業時間を工事ごとに登録し、月末にまとめて労務費へ振り替える。
 * 一覧の下の行で直接追加できるようにして、毎日の入力を軽くしている。
 */
public final class ProjectLaborView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final ComboBox project = Ui.combo(280);
    private final ComboBox user = Ui.combo(160);
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel pending = Ui.label("", Ui.FontBase, Ui.TextSub);

    /*--- 入力欄 ---*/
    private final ComboBox inProject = Ui.combo(280);
    private final ComboBox inUser = Ui.combo(160);
    private final DatePicker inDate = Ui.datePicker();
    private final TextBox inHours = Ui.text(70);
    private final TextBox inRate = Ui.text(90);
    private final TextBox inType = Ui.text(110);
    private final TextBox inDescription = Ui.text(260);

    private List<ProjectLabor> rows = new ArrayList<>();
    private List<Project> projects = new ArrayList<>();

    public ProjectLaborView(Session session) {
        super(session);
        var header = Ui.pageHeader("工数入力",
                "工事ごとの作業時間を登録します。時間単価を掛けた金額が労務費になり、月末の振替で工事原価に乗ります。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("作業日"), x, 14); x += 52;
        from.setValue(LocalDate.now().withDayOfMonth(1));
        add(filter, from, x, 10); x += 138;
        add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now().plusMonths(1));
        add(filter, to, x, 10); x += 142;

        var projectCaption = Ui.caption("工事");
        add(filter, projectCaption, x, 14); x += 40;
        add(filter, project, x, 10); x += 292;

        var userCaption = Ui.caption("作業者");
        add(filter, userCaption, x, 14); x += 52;
        add(filter, user, x, 10); x += 172;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        // 狭い窓では「工事」から後ろを 2 段目へ回す
        G6Layout.wrapRow(filter, java.util.List.of(projectCaption, project, userCaption, user, search), 14, 40);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Date", "作業日", 96),
                Ui.col("User", "作業者", 120),
                Ui.col("Project", "工事", 300),
                Ui.col("Hours", "時間", 70, true),
                Ui.moneyCol("Rate", "時間単価", 100),
                Ui.moneyCol("Amount", "労務費", 110),
                Ui.col("Type", "作業区分", 100),
                Ui.col("Description", "作業内容", 260),
                Ui.col("Transferred", "振替", 70));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) editSelected(); });
        card.add(grid);

        var input = buildInput();
        var bottom = buildBottom();

        add(card);
        add(bottom);
        add(input);
        add(filter);
        add(header);

        // C# の ProcessCmdKey : F5 で登録
        getInputMap(WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(KeyStroke.getKeyStroke(KeyEvent.VK_F5, 0), "addLabor");
        getActionMap().put("addLabor", new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                addLabor();
            }
        });
    }

    private WPanel buildInput() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(96).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var y = 10;
        add(panel, Ui.caption("工事"), 14, y + 4);
        add(panel, inProject, 70, y);
        add(panel, Ui.caption("作業者"), 370, y + 4);
        add(panel, inUser, 430, y);
        add(panel, Ui.caption("作業日"), 610, y + 4);
        add(panel, inDate, 670, y);
        y += 32;

        add(panel, Ui.caption("時間"), 14, y + 4);
        inHours.alignRight();
        add(panel, inHours, 70, y);
        add(panel, Ui.caption("時間単価"), 160, y + 4);
        inRate.alignRight();
        add(panel, inRate, 230, y);
        add(panel, Ui.caption("作業区分"), 340, y + 4);
        add(panel, inType, 410, y);
        add(panel, Ui.caption("作業内容"), 540, y + 4);
        add(panel, inDescription, 610, y);

        var addBtn = Ui.primaryButton("登録 (F5)", 110);
        addBtn.addActionListener(e -> addLabor());
        Win.add(panel, addBtn, 890, y - 2);

        var clear = Ui.normalButton("クリア", 90);
        clear.addActionListener(e -> clearInput());
        Win.add(panel, clear, 1008, y - 2);

        // 狭い窓では「登録」「クリア」を作業内容の下の段へ回す
        G6Layout.wrapRow(panel, java.util.List.of(addBtn, clear), 610, 36);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(64).back(Ui.Surface).padding(0, 10, 0, 0);

        var deleteBtn = Ui.normalButton("削除", 90);
        deleteBtn.addActionListener(e -> deleteSelected());

        var transferBtn = Ui.normalButton("労務費を振替", 130);
        transferBtn.addActionListener(e -> transfer());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(deleteBtn, transferBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(640).back(Ui.Surface);
        Win.add(right, summary, 0, 6);
        Win.add(right, pending, 0, 32);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓 (メイン画面の最小幅) では集計を下へ回して、ボタンと重ならないようにする
        G6Layout.wrapRight(bottom, flow, right, 640, 56);
        return bottom;
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        if (project.itemCount() == 0) {
            projects = session.projects.listOpenProjects();

            project.addItems("すべて");
            for (var p : projects) project.addItems(p);
            project.setSelectedIndex(0);

            for (var p : projects) inProject.addItems(p);
            if (inProject.itemCount() > 0) inProject.setSelectedIndex(0);

            user.addItems("すべて");
            for (var u : session.master.listUsers()) {
                user.addItems(u);
                inUser.addItems(u);
            }
            user.setSelectedIndex(0);

            for (var item : inUser.items())
                if (item instanceof User u && u.userId == session.currentUser().userId) inUser.setSelectedItem(item);

            inDate.setValue(LocalDate.now());
            inRate.setText(Fmt.n0(session.projectLabor.defaultHourlyRate().longValue()));
            inHours.setText("8");
        }

        rows = session.projectLabor.search(
                from.getValue(), to.getValue(),
                project.getSelectedItem() instanceof Project p ? p.projectId : null,
                user.getSelectedItem() instanceof User u ? u.userId : null);

        grid.rows.clear();
        for (var l : rows) {
            var i = grid.rows.add(
                    Fmt.d(l.workDate, "yyyy/MM/dd"), l.userName == null ? "" : l.userName,
                    l.projectCode + " " + l.projectName, l.hours, l.hourlyRate, l.amount,
                    l.workType == null ? "" : l.workType, l.description == null ? "" : l.description,
                    l.isTransferred() ? "振替済" : "");
            grid.rows.get(i).tag = l.laborId;

            if (l.isTransferred()) grid.rows.get(i).cells("Transferred").style().foreColor = Ui.Accent;
        }
        grid.refresh();

        var hours = Dec.sum(rows, r -> r.hours);
        var amount = Dec.sum(rows, r -> r.amount);
        summary.setText(rows.size() + " 件   " + Fmt.n(hours, "0.##") + " 時間 / " + Fmt.n0(amount) + " 円");

        var period = Fmt.d(to.getValue(), "yyyyMM");
        var list = session.projectLabor.pendingTransfers(period);
        pending.setText(list.isEmpty()
                ? period.substring(0, 4) + "年" + period.substring(4) + "月 : 未振替の工数はありません。"
                : period.substring(0, 4) + "年" + period.substring(4) + "月 : 未振替 " + list.size() + " 工事 / "
                        + Fmt.n(Dec.sum(list, ProjectLaborService.PendingTransfer::hours), "0.##") + " 時間 / "
                        + Fmt.n0(Dec.sum(list, ProjectLaborService.PendingTransfer::amount)) + " 円");
    }

    private ProjectLabor selected() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の工数を選択してください。");
            return null;
        }
        return rows.stream().filter(r -> r.laborId == id).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void addLabor() {
        if (!(inProject.getSelectedItem() instanceof Project p)) {
            Ui.warn(this, "工事を選択してください。原価を計上できる工事 (受注・施工中) だけが表示されます。");
            return;
        }

        if (!(inUser.getSelectedItem() instanceof User u)) {
            Ui.warn(this, "作業者を選択してください。");
            return;
        }

        run(() -> {
            var labor = new ProjectLabor();
            labor.projectId = p.projectId;
            labor.userId = u.userId;
            labor.workDate = inDate.getValue();
            labor.hours = parseDecimal(inHours.getText());
            labor.hourlyRate = parseDecimal(inRate.getText());
            labor.workType = blank(inType.getText());
            labor.description = blank(inDescription.getText());

            var issues = session.projectLabor.validate(labor);
            if (issues.stream().anyMatch(i -> i.isError)) {
                Ui.warn(this, issues.stream().filter(i -> i.isError)
                        .map(i -> "[" + i.target + "] " + i.message).collect(Collectors.joining("\r\n")));
                return;
            }

            var warnings = issues.stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    warnings.stream().map(i -> "[" + i.target + "] " + i.message).collect(Collectors.joining("\r\n"))
                            + "\r\n" + "\r\n" + "このまま登録しますか?")) {
                return;
            }

            session.projectLabor.save(session.currentUser(), labor);

            // 続けて入力しやすいよう、日付だけ翌日に進める
            inDate.setValue(inDate.getValue().plusDays(1).isAfter(LocalDate.now().plusMonths(1))
                    ? inDate.getValue() : inDate.getValue().plusDays(1));
            inDescription.setText("");

            reloadData();
        });
    }

    private void clearInput() {
        inHours.setText("8");
        inType.setText("");
        inDescription.setText("");
        inDate.setValue(LocalDate.now());
    }

    private void editSelected() {
        var row = selected();
        if (row == null) return;

        if (row.isTransferred()) {
            Ui.warn(this, "労務費として振替済みの工数は編集できません。");
            return;
        }

        // 入力欄に写して、削除 → 再登録の形で直す
        for (var item : inProject.items())
            if (item instanceof Project p && p.projectId == row.projectId) inProject.setSelectedItem(item);
        for (var item : inUser.items())
            if (item instanceof User u && u.userId == row.userId) inUser.setSelectedItem(item);

        inDate.setValue(row.workDate);
        inHours.setText(Fmt.n(row.hours, "0.##"));
        inRate.setText(Fmt.n0(row.hourlyRate.longValue()));
        inType.setText(row.workType == null ? "" : row.workType);
        inDescription.setText(row.description == null ? "" : row.description);

        if (Ui.confirm(this, "この工数を入力欄に写しました。元の行を削除して入力し直しますか?")) {
            run(() -> {
                session.projectLabor.delete(session.currentUser(), row.laborId);
                reloadData();
            });
        }
    }

    private void deleteSelected() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this,
                Fmt.d(row.workDate, "yyyy/MM/dd") + " " + row.userName + " " + Fmt.n(row.hours, "0.##") + "時間 を削除します。よろしいですか?")) return;

        run(() -> {
            session.projectLabor.delete(session.currentUser(), row.laborId);
            reloadData();
        });
    }

    private void transfer() {
        var period = Fmt.d(to.getValue(), "yyyyMM");
        var list = session.projectLabor.pendingTransfers(period);

        if (list.isEmpty()) {
            Ui.warn(this, period.substring(0, 4) + "年" + period.substring(4) + "月 に振り替える工数がありません。");
            return;
        }

        var detail = list.stream()
                .map(p -> "　" + p.projectCode() + " " + p.projectName() + " : " + Fmt.n(p.hours(), "0.##") + "時間 / " + Fmt.n0(p.amount()) + "円")
                .collect(Collectors.joining("\r\n"));

        if (!Ui.confirm(this,
                period.substring(0, 4) + "年" + period.substring(4) + "月 の工数を労務費として振り替えます。" + "\r\n" + "\r\n"
                        + detail + "\r\n" + "\r\n"
                        + "合計 " + Fmt.n0(Dec.sum(list, ProjectLaborService.PendingTransfer::amount)) + " 円" + "\r\n"
                        + "借) 未成工事支出金 / 貸) 給料手当 の仕訳を起票して転記します。よろしいですか?")) {
            return;
        }

        run(() -> {
            session.projectLabor.transferLabor(session.currentUser(), period,
                    LocalDate.of(Integer.parseInt(period.substring(0, 4)), Integer.parseInt(period.substring(4)), 1).plusMonths(1).minusDays(1),
                    true);
            reloadData();
            Ui.info(this, "労務費を振り替えました。");
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "工数_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。" + "\r\n" + path);
    }

    private static BigDecimal parseDecimal(String s) {
        return ProjectEditForm.parseDecimal(s);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    /** 入力欄に値を入れる。 */
    public void fillInput(int projectId, int userId, LocalDate date, String hours, String rate, String type, String description) {
        for (var item : inProject.items())
            if (item instanceof Project p && p.projectId == projectId) inProject.setSelectedItem(item);
        for (var item : inUser.items())
            if (item instanceof User u && u.userId == userId) inUser.setSelectedItem(item);
        inDate.setValue(date);
        inHours.setText(hours);
        inRate.setText(rate);
        inType.setText(type);
        inDescription.setText(description);
    }

    /** 「登録 (F5)」ボタン。 */
    public void clickAdd() {
        addLabor();
    }

    /** 検索の作業日の範囲。 */
    public void setRange(LocalDate fromDate, LocalDate toDate) {
        from.setValue(fromDate);
        to.setValue(toDate);
    }

    /** 「労務費を振替」ボタン。 */
    public void clickTransfer() {
        transfer();
    }

    public DataGridView laborGrid() { return grid; }
}
