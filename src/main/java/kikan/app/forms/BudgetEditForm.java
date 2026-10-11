package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.GridRow;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Budget;
import kikan.core.models.BudgetLine;
import kikan.core.models.Codes;
import kikan.core.models.Department;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 予算の登録・編集。勘定科目ごとに 12 か月分を横に並べて入力する。
 * 年額を入れて「12 か月へ均等割り」を押すと、各月へ配分する。
 */
public final class BudgetEditForm extends FormBase {
    private final Session session;
    private final Budget budget;

    private final ComboBox year = Ui.combo(100);
    private final ComboBox dept = Ui.combo(180);
    private final TextBox title = Ui.text(360);
    private final TextBox remarks = Ui.text(360);
    private final DataGridView grid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Account> accounts = new ArrayList<>();

    public BudgetEditForm(Session session, Budget budget) {
        this.session = session;
        this.budget = budget;

        setText(budget.budgetId == 0 ? "予算の作成" : "予算の編集 - " + budget.title);
        size(1500, 780);
        minimumSize(1100, 640);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildGrid());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("予算",
                "勘定科目ごとに 12 か月分を入力します。年額を入れて均等割りもできます。"));

        loadMasters();
        loadBudget();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(84).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        Win.add(top, Ui.caption("年度"), 16, 14);
        Win.add(top, year, 66, 10);
        Win.add(top, Ui.caption("部門"), 200, 14);
        Win.add(top, dept, 250, 10);
        Win.add(top, Ui.caption("名称"), 460, 14);
        Win.add(top, title, 510, 10);

        Win.add(top, Ui.caption("備考"), 16, 48);
        Win.add(top, remarks, 66, 44);

        return top;
    }

    private JComponent buildGrid() {
        var card = Ui.card("明細");
        card.dock(Dock.FILL);

        var accountCol = GridColumn.combo("Account", "勘定科目", 190);

        var cols = new ArrayList<GridColumn>();
        cols.add(accountCol);
        for (int i = 1; i <= 12; i++) cols.add(Ui.col(String.format("M%02d", i), i + "月目", 92, true));
        cols.add(Ui.col("Total", "年間合計", 110, true));
        cols.add(Ui.col("Remarks", "備考", 200));

        grid.columns.addRange(cols.toArray(new GridColumn[0]));
        grid.columns.get("Total").readOnly = true;
        grid.setReadOnly(false);
        grid.setAllowUserToAddRows(true);
        grid.setAllowUserToDeleteRows(true);
        grid.onDataError(() -> { });
        grid.onCellEndEdit(e -> updateRowTotal(e.rowIndex));

        card.add(grid);

        var tools = new WPanel().dock(Dock.BOTTOM).height(42).back(Color.WHITE);

        var spread = Ui.normalButton("年額を12か月へ均等割り", 190);
        Win.add(tools, spread, 6, 6);
        spread.addActionListener(e -> spreadEvenly());

        var hint = Ui.label("選んだ行の「年間合計」に年額を入れてから押すと、各月へ配分します。", Ui.FontSub, Ui.TextSub);
        Win.add(tools, hint, 206, 14);

        card.add(tools);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, cancel);

        var left = new WPanel().dock(Dock.LEFT).width(700).back(Ui.Surface);
        Win.add(left, summary, 4, 16);

        bottom.add(flow);
        bottom.add(left);
        return bottom;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadMasters() {
        for (var y : session.master.listFiscalYears().stream().map(f -> f.year).sorted(Comparator.reverseOrder()).toList())
            year.addItems(y);

        if (year.getItemCount() == 0) year.addItems(LocalDate.now().getYear());

        // C# 版の不具合を修正: 全社共通 (*) が選択肢に無く、全社共通の予算を開くと先頭の部門に変わり、
        // 保存するとその部門の予算になってしまっていた。全社共通も選べるようにする
        for (var d : session.master.listDepartments(true, true)) dept.addItems(d);

        // 予算に載せるのは損益に出る科目だけ (資産・負債は予算の対象にしない)
        accounts = session.master.listAccounts().stream()
                .filter(a -> Codes.StPl.equals(a.statementType) && !a.isControl && !"SUMM".equals(a.plCategory))
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));

        var col = grid.columns.get("Account");
        col.items(accounts.stream().map(a -> (Object) display(a)).toList());
    }

    private static String display(Account a) {
        return a.accountCode + " " + a.accountName;
    }

    private void loadBudget() {
        var b = budget;

        Object y = year.items().stream().filter(v -> Objects.equals(v, b.fiscalYear)).findFirst().orElse(null);
        year.setSelectedItem(y != null ? y : year.getItemAt(0));

        Object d = dept.items().stream().filter(x -> x instanceof Department dd && dd.deptCode.equals(b.deptCode)).findFirst().orElse(null);
        if (d == null && dept.getItemCount() > 0) d = dept.getItemAt(0);
        dept.setSelectedItem(d);

        title.setText(b.title);
        remarks.setText(b.remarks != null ? b.remarks : "");

        grid.rows.clear();
        for (var l : b.lines) {
            var account = accounts.stream().filter(a -> a.accountCode.equals(l.accountCode)).findFirst().orElse(null);
            if (account == null) continue;

            var values = new ArrayList<Object>();
            values.add(display(account));
            for (var m : l.months) values.add(Fmt.n(m, "0"));
            values.add(Fmt.n0(l.totalAmount));
            values.add(l.remarks != null ? l.remarks : "");

            grid.rows.add(values.toArray());
        }

        if (b.budgetId == 0 && title.getText().isBlank()) updateTitle();
        year.onSelectedIndexChanged(this::updateTitle);
        dept.onSelectedIndexChanged(this::updateTitle);

        updateSummary();
    }

    private void updateTitle() {
        if (budget.budgetId != 0) return;   // 既存の名称は勝手に書き換えない

        var y = year.getSelectedItem() instanceof Integer i ? i : LocalDate.now().getYear();
        var d = dept.getSelectedItem() instanceof Department dd ? dd.deptName : "";
        title.setText(y + "年度 " + d + "予算");
    }

    /*================================================================
     * 入力の補助
     *==============================================================*/

    private void updateRowTotal(int rowIndex) {
        if (rowIndex < 0 || rowIndex >= grid.rows.count()) return;

        var row = grid.rows.get(rowIndex);
        if (row.isNewRow()) return;

        var total = BigDecimal.ZERO;
        for (int i = 1; i <= 12; i++)
            total = total.add(parseMoney(row.cells(String.format("M%02d", i)).getValue()));

        row.cells("Total").setValue(Fmt.n0(total));
        updateSummary();
    }

    private void spreadEvenly() {
        var row = grid.getCurrentRow();
        if (row == null || row.isNewRow()) {
            Ui.warn(this, "配分する行を選んでください。");
            return;
        }

        var annual = parseMoney(row.cells("Total").getValue());
        if (annual.signum() <= 0) {
            Ui.warn(this, "「年間合計」に年額を入れてから押してください。");
            return;
        }

        var line = new BudgetLine();
        line.spreadEvenly(annual);

        for (int i = 0; i < 12; i++)
            row.cells(String.format("M%02d", i + 1)).setValue(Fmt.n(line.months[i], "0"));

        updateRowTotal(row.index());
    }

    private static BigDecimal parseMoney(Object value) {
        var text = value == null ? null : value.toString().replace(",", "").strip();
        try {
            return text == null || text.isEmpty() ? BigDecimal.ZERO : new BigDecimal(text);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    private void updateSummary() {
        BigDecimal revenue = BigDecimal.ZERO, expense = BigDecimal.ZERO;

        for (var row : grid.rows) {
            if (row.isNewRow()) continue;

            var account = accountOf(row);
            if (account == null) continue;

            var total = parseMoney(row.cells("Total").getValue());
            if (account.accountType == Codes.TypeRevenue) revenue = revenue.add(total);
            else expense = expense.add(total);
        }

        summary.setText("収益 " + Fmt.n0(revenue) + " 円 − 費用 " + Fmt.n0(expense) + " 円 = 予算利益 " + Fmt.n0(revenue.subtract(expense)) + " 円");
        summary.revalidate();
    }

    private Account accountOf(GridRow row) {
        var display = row.cells("Account").getValue() instanceof String s ? s : null;
        return accounts.stream().filter(a -> display(a).equals(display)).findFirst().orElse(null);
    }

    /*================================================================
     * 保存
     *==============================================================*/

    /** 保存して閉じる (テストから呼べるように公開する)。 */
    public void save() {
        try {
            grid.commitEdit();
            var b = budget;

            b.fiscalYear = year.getSelectedItem() instanceof Integer y ? y : LocalDate.now().getYear();
            b.deptCode = dept.getSelectedItem() instanceof Department d ? d.deptCode : Codes.DeptCommon;
            b.title = title.getText().strip();
            b.remarks = remarks.getText().strip();
            b.lines = readLines();

            var warnings = session.budgets.validate(b).stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\r\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                    + "\r\n" + "\r\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> session.budgets.save(session.currentUser(), b));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private List<BudgetLine> readLines() {
        var list = new ArrayList<BudgetLine>();

        for (var row : grid.rows) {
            if (row.isNewRow()) continue;

            var account = accountOf(row);
            if (account == null) continue;

            var line = new BudgetLine();
            line.budgetId = budget.budgetId;
            line.accountCode = account.accountCode;
            line.accountName = account.accountName;
            line.accountType = account.accountType;
            line.costBehavior = account.costBehavior;
            line.remarks = row.cells("Remarks").getValue() == null ? null : row.cells("Remarks").getValue().toString();

            for (int i = 0; i < 12; i++)
                line.months[i] = parseMoney(row.cells(String.format("M%02d", i + 1)).getValue());

            line.recalculate();
            list.add(line);
        }

        return list;
    }

    /*--- テスト用 ---*/

    public DataGridView linesGrid() {
        return grid;
    }

    public ComboBox deptBox() {
        return dept;
    }

    public TextBox titleBox() {
        return title;
    }

    /** 選んだ行の均等割り (テストから呼ぶ)。 */
    public void doSpreadEvenly() {
        spreadEvenly();
    }

    /** 明細の 1 行の合計を計算し直す (テストで値を入れた後に呼ぶ。画面では入力の確定で呼ばれる)。 */
    public void recalcRow(int rowIndex) {
        updateRowTotal(rowIndex);
    }
}
