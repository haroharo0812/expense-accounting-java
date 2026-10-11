package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Employee;
import kikan.core.models.EmployeeFilter;
import kikan.core.services.EmployeeService;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 社員マスタ。個人情報と所属・給与情報を登録し、右側で人事異動の履歴を見る。
 * 個人情報を扱う画面なので、表示できるロールを絞っている。
 */
public final class EmployeeListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView history = Ui.grid();
    private final ComboBox dept = Ui.combo(140);
    private final ComboBox status = Ui.combo(110);
    private final ComboBox type = Ui.combo(130);
    private final TextBox keyword = Ui.text(140);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Employee> rows = new ArrayList<>();

    public EmployeeListView(Session session) {
        super(session);

        var header = Ui.pageHeader("社員マスタ",
                "社員の個人情報・所属・給与の情報を登録します。所属や役職を変えると、人事異動の履歴が自動で残ります。");

        var card = Ui.card("社員");
        card.dock(Dock.FILL);

        grid.columns.addRange(
                Ui.col("No", "社員番号", 90),
                Ui.col("Name", "氏名", 130),
                Ui.col("Kana", "フリガナ", 150),
                Ui.col("Dept", "所属", 110),
                Ui.col("Position", "役職", 100),
                Ui.col("Type", "雇用区分", 120),
                Ui.col("Status", "在籍", 70),
                Ui.col("Hire", "入社日", 96),
                Ui.col("Years", "勤続", 56, true),
                Ui.col("Age", "年齢", 56, true),
                Ui.moneyCol("Basic", "基本給", 110),
                Ui.col("Insurance", "社会保険", 130),
                Ui.col("Login", "利用者", 100));

        grid.onSelectionChanged(this::loadHistory);
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(); });
        card.add(grid);

        var historyCard = Ui.card("人事異動の履歴");
        historyCard.dock(Dock.RIGHT);
        historyCard.width(420);

        history.columns.addRange(
                Ui.col("Date", "発令日", 96),
                Ui.col("Type", "種別", 90),
                Ui.col("Change", "内容", 190));
        historyCard.add(history);

        add(card);
        add(historyCard);
        add(buildBottom());
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var x = new int[] {0};
        java.util.function.BiConsumer<JComponent, Integer> add = (c, width) -> {
            Win.add(panel, c, x[0], 10);
            x[0] += width;
        };

        // 最小の窓 (中の画面の幅 約 890) に収まるよう、C# 版より入力欄を少し狭めた
        add.accept(Ui.caption("所属"), 40);
        dept.onSelectedIndexChanged(this::reloadData);
        add.accept(dept, 154);

        add.accept(Ui.caption("在籍"), 40);
        status.addItems("在籍", "休職", "退職", "すべて");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        add.accept(status, 124);

        add.accept(Ui.caption("雇用区分"), 68);
        type.addItems("すべて", "正社員", "契約社員", "パート・アルバイト", "役員");
        type.setSelectedIndex(0);
        type.onSelectedIndexChanged(this::reloadData);
        add.accept(type, 144);

        add.accept(Ui.caption("検索"), 40);
        keyword.onEnter(this::reloadData);
        add.accept(keyword, 150);

        var search = Ui.normalButton("絞り込み", 90);
        search.addActionListener(e -> reloadData());
        add.accept(search, 96);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("社員を登録", 110);
        newBtn.addActionListener(e -> edit(new Employee()));

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var historyBtn = Ui.normalButton("異動を登録", 110);
        historyBtn.addActionListener(e -> addHistory());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, historyBtn, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(460).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓ではボタンと件数の表示が重なっていた (C# 版の不具合を修正)。並びきらなければ表示を下の行へ回す
        G7Responsive.wrapInfo(bottom, flow, right, 460, 48, 36);
        return bottom;
    }

    @Override
    public void reloadData() {
        if (dept.itemCount() == 0) {
            dept.addItems("すべて");
            for (var d : session.master.listDepartments().stream().filter(d -> !Codes.DeptCommon.equals(d.deptCode)).toList())
                dept.addItems(d);
            dept.setSelectedIndex(0);
        }

        var filter = new EmployeeFilter();
        filter.deptCode = dept.getSelectedItem() instanceof Department d2 ? d2.deptCode : null;
        filter.status = switch (status.getSelectedIndex()) {
            case 0 -> Codes.EmpActive;
            case 1 -> Codes.EmpLeave;
            case 2 -> Codes.EmpRetired;
            default -> null;
        };
        filter.employmentType = switch (type.getSelectedIndex()) {
            case 1 -> Codes.EmpRegular;
            case 2 -> Codes.EmpContract;
            case 3 -> Codes.EmpPart;
            case 4 -> Codes.EmpOfficer;
            default -> null;
        };
        filter.keyword = keyword.getText();

        rows = Ui.busyResult(this, () -> session.employees.search(filter));

        grid.rows.clear();
        for (var e : rows) {
            var insurance = new ArrayList<String>();
            if (e.healthInsured) insurance.add("健保");
            if (e.pensionInsured) insurance.add("厚年");
            if (e.employmentInsured) insurance.add("雇用");

            var age = e.age();
            var i = grid.rows.add(
                    e.employeeNo, e.fullName(), e.fullNameKana(), e.deptName != null ? e.deptName : "",
                    e.positionName != null ? e.positionName : "",
                    e.employmentTypeName(), e.statusName(), Fmt.d(e.hireDate, "yyyy/MM/dd"),
                    e.serviceYears() + "年", age != null ? age.toString() : "-", e.basicSalary,
                    insurance.isEmpty() ? "なし" : String.join("・", insurance),
                    e.userLoginId != null ? e.userLoginId : "-");

            grid.rows.get(i).tag = e.employeeId;
            if (!e.isActive()) grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
        }
        grid.refresh();

        var active = rows.stream().filter(Employee::isActive).count();
        summary.setText(rows.size() + " 名 (在籍 " + active + " 名) / 基本給合計 "
                + Fmt.n0(Dec.sum(rows.stream().filter(Employee::isActive).toList(), e -> e.basicSalary)) + " 円");

        loadHistory();
    }

    private void loadHistory() {
        history.rows.clear();
        var e = selected();
        if (e == null) return;

        for (var h : session.employees.listHistory(e.employeeId)) {
            var change = h.changeText();
            history.rows.add(Fmt.d(h.eventDate, "yyyy/MM/dd"), h.eventTypeName(),
                    change == null || change.isEmpty() ? (h.description != null ? h.description : "") : change);
        }
    }

    private Employee selected() {
        if (!(grid.currentTag() instanceof Integer id)) return null;
        return rows.stream().filter(e -> e.employeeId == id).findFirst().orElse(null);
    }

    private void edit() {
        var e = selected();
        if (e == null) {
            Ui.warn(this, "編集する社員を選んでください。");
            return;
        }

        var full = session.employees.get(e.employeeId);
        edit(full != null ? full : e);
    }

    private void edit(Employee employee) {
        if (!EmployeeService.canEdit(session.currentUser())) {
            Ui.warn(this, "社員情報の登録・変更は部門長・経理・役員・システム管理者だけが行えます。");
            return;
        }

        var form = new EmployeeEditForm(session, employee);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void addHistory() {
        var e = selected();
        if (e == null) {
            Ui.warn(this, "対象の社員を選んでください。");
            return;
        }

        var form = new EmployeeHistoryForm(session, e);
        if (form.showDialog(this) == DialogResult.OK) loadHistory();
    }

    private void export() {
        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "社員一覧_" + Fmt.d(LocalDate.now(), "yyyyMMdd") + ".csv", (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(grid, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    int rowCount() { return grid.rows.count(); }
    int historyCount() { return history.rows.count(); }
    String summaryText() { return summary.getText(); }

    void selectEmployee(int employeeId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == employeeId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }
}
