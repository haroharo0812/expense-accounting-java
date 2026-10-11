package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Budget;
import kikan.core.services.BudgetService;

import javax.swing.JLabel;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * 予算入力。左に年度・部門ごとの予算、右に勘定科目 × 12 か月の明細を出す。
 * 確定すると編集できなくなり、予実対比の基準になる。
 */
public final class BudgetView extends ViewBase {
    private final DataGridView budgets = Ui.grid();
    private final DataGridView lines = Ui.grid();
    private final ComboBox year = Ui.combo(100);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);

    private WPanel bottomRow;
    private FlowPanel buttonFlow;
    private WPanel rightInfo;

    private List<Budget> rows = new ArrayList<>();
    private Budget current;

    public BudgetView(Session session) {
        super(session);
        var header = Ui.pageHeader("予算入力",
                "年度と部門ごとに、勘定科目 × 月の予算を入力します。確定すると予実対比の基準になります。");

        var listCard = Ui.card("予算");
        listCard.dock(Dock.LEFT);
        listCard.width(420);

        budgets.columns.addRange(
                Ui.col("Year", "年度", 60, true),
                Ui.col("Dept", "部門", 110),
                Ui.moneyCol("Revenue", "収益", 110),
                Ui.moneyCol("Expense", "費用", 110),
                Ui.col("Status", "状態", 70));
        budgets.onSelectionChanged(this::loadLines);
        listCard.add(budgets);

        var lineCard = Ui.card("明細 (勘定科目 × 月)");
        lineCard.dock(Dock.FILL);

        var cols = new ArrayList<GridColumn>();
        cols.add(Ui.col("Account", "勘定科目", 150));
        cols.add(Ui.col("Behavior", "費用の性質", 90));
        cols.add(Ui.moneyCol("Total", "年間合計", 120));

        for (int i = 1; i <= 12; i++) cols.add(Ui.moneyCol(String.format("M%02d", i), i + "月目", 95));
        cols.add(Ui.col("Remarks", "備考", 200));

        lines.columns.addRange(cols.toArray(new GridColumn[0]));
        lineCard.add(lines);

        add(lineCard);
        add(listCard);
        add(buildBottom());
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var label = Ui.caption("年度");
        Win.add(panel, label, 0, 14);

        Win.add(panel, year, 40, 10);
        year.onSelectedIndexChanged(this::reloadData);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("予算を作成", 110);
        newBtn.addActionListener(e -> {
            var b = new Budget();
            b.fiscalYear = year.getSelectedItem() instanceof Integer y ? y : LocalDate.now().getYear();
            edit(b);
        });

        var edit = Ui.normalButton("編集", 80);
        edit.addActionListener(e -> edit());

        var copy = Ui.normalButton("複製して作成", 120);
        copy.addActionListener(e -> copy());

        var fix = Ui.normalButton("確定", 80);
        fix.addActionListener(e -> fix());

        var unfix = Ui.normalButton("確定解除", 100);
        unfix.addActionListener(e -> unfix());

        var del = Ui.normalButton("削除", 80);
        del.addActionListener(e -> delete());

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> export());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, edit, copy, fix, unfix, del, csv);

        var right = new WPanel().dock(Dock.RIGHT).width(500).back(Ui.Surface);
        Win.add(right, status, 0, 2);
        Win.add(right, summary, 0, 22);

        bottom.add(flow);
        bottom.add(right);
        bottomRow = bottom;
        buttonFlow = flow;
        rightInfo = right;
        return bottom;
    }

    /** 狭い画面では、状態と合計の説明をボタンの下の段へ回す (C# は右側に固定で、狭いと重なっていた)。 */
    @Override
    public void doLayout() {
        var in = getInsets();
        var width = getWidth() - in.left - in.right;
        var content = Math.max(Win.widthOf(status), Win.widthOf(summary));
        RowWrap.stack(bottomRow, rightInfo, 500, content, buttonFlow, 48, 42, width);
        super.doLayout();
    }

    @Override
    public void reloadData() {
        if (year.getItemCount() == 0) {
            for (var y : session.master.listFiscalYears().stream().map(f -> f.year).sorted(Comparator.reverseOrder()).toList())
                year.addItems(y);

            if (year.getItemCount() == 0) year.addItems(LocalDate.now().getYear());
            year.setSelectedIndex(0);
        }

        var y = year.getSelectedItem() instanceof Integer i ? i : LocalDate.now().getYear();
        rows = new ArrayList<>(Ui.busyResult(this, () -> session.budgets.listBudgets(y)));

        // 収益・費用の内訳を出すため明細まで読む (年度あたり数件なので負荷にならない)
        for (int i = 0; i < rows.size(); i++) {
            var full = session.budgets.get(rows.get(i).budgetId);
            if (full != null) rows.set(i, full);
        }

        budgets.rows.clear();
        for (var b : rows) {
            var i = budgets.rows.add(b.fiscalYear, b.deptName != null ? b.deptName : b.deptCode,
                    b.revenueTotal(), b.expenseTotal(), b.statusName());

            budgets.rows.get(i).tag = b.budgetId;
            if (b.isFixed()) budgets.rows.get(i).defaultCellStyle.foreColor = Ui.Accent;
        }

        loadLines();
    }

    private void loadLines() {
        lines.rows.clear();
        current = null;

        if (!(budgets.currentTag() instanceof Integer id)) {
            status.setText("");
            summary.setText(rows.isEmpty() ? "この年度の予算はまだありません。「予算を作成」から始めます。" : "");
            return;
        }

        current = rows.stream().filter(b -> b.budgetId == id).findFirst().orElse(null);
        if (current == null) return;

        for (var l : current.lines) {
            var values = new ArrayList<Object>();
            values.add(l.accountCode + " " + l.accountName);
            values.add(l.costBehaviorName());
            values.add(l.totalAmount);

            for (var m : l.months) values.add(m);
            values.add(l.remarks != null ? l.remarks : "");

            var i = lines.rows.add(values.toArray());
            if (l.isRevenue()) lines.rows.get(i).defaultCellStyle.foreColor = Ui.Primary;
        }

        status.setText(current.title + " : " + current.statusName());
        summary.setText("収益 " + Fmt.n0(current.revenueTotal()) + " 円 − 費用 " + Fmt.n0(current.expenseTotal()) + " 円 "
                + "= 予算利益 " + Fmt.n0(current.profitTotal()) + " 円 (" + current.lines.size() + " 科目)");
    }

    private void edit() {
        if (current == null) {
            Ui.warn(this, "編集する予算を選んでください。");
            return;
        }

        var b = session.budgets.get(current.budgetId);
        edit(b != null ? b : current);
    }

    private void edit(Budget budget) {
        if (!BudgetService.canEdit(session.currentUser())) {
            Ui.warn(this, "予算の登録・変更は部門長・経理・役員・システム管理者だけが行えます。");
            return;
        }

        var form = new BudgetEditForm(session, budget);
        if (form.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void copy() {
        if (current == null) {
            Ui.warn(this, "複製元の予算を選んでください。");
            return;
        }

        var form = new BudgetCopyForm(session, current);
        if (form.showDialog(this) != DialogResult.OK) return;

        // 複製先の年度に切り替えて見せる
        if (year.items().stream().anyMatch(y -> Objects.equals(y, form.newFiscalYear())))
            year.setSelectedItem(form.newFiscalYear());

        reloadData();
    }

    private void fix() {
        if (current == null) {
            Ui.warn(this, "確定する予算を選んでください。");
            return;
        }

        if (!Ui.confirm(this, current.title + " を確定します。確定すると編集できなくなります。よろしいですか?")) return;

        try {
            var id = current.budgetId;
            Ui.busy(this, () -> session.budgets.fix(session.currentUser(), id));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void unfix() {
        if (current == null) {
            Ui.warn(this, "確定を解除する予算を選んでください。");
            return;
        }

        var reason = Prompt.show(this, "確定の解除", "解除する理由を入力してください。");
        if (reason == null || reason.isBlank()) return;

        try {
            var id = current.budgetId;
            Ui.busy(this, () -> session.budgets.unfix(session.currentUser(), id, reason));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void delete() {
        if (current == null) {
            Ui.warn(this, "削除する予算を選んでください。");
            return;
        }

        if (!Ui.confirm(this, current.title + " を削除します。よろしいですか?")) return;

        try {
            var id = current.budgetId;
            Ui.busy(this, () -> session.budgets.delete(session.currentUser(), id));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void export() {
        if (lines.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "名前を付けて保存", "CSV ファイル (*.csv)|*.csv",
                "予算_" + (current != null ? current.fiscalYear : "") + "_" + (current != null ? current.deptCode : "") + ".csv",
                (String) null);

        if (path == null) return;

        Ui.exportGridToCsv(lines, path);
        Ui.info(this, "CSV に出力しました。");
    }

    /*--- テスト用 ---*/

    /** 年度の選択欄。 */
    public ComboBox yearBox() {
        return year;
    }

    /** 左の予算一覧。 */
    public DataGridView budgetsGrid() {
        return budgets;
    }

    /** 右の明細。 */
    public DataGridView linesGrid() {
        return lines;
    }

    /** 選んでいる予算。 */
    public Budget current() {
        return current;
    }

    /** 確定 (テストから呼ぶ。確認の答えは Ui.testConfirmAnswer)。 */
    public void doFix() {
        fix();
    }

    /** 削除 (テストから呼ぶ)。 */
    public void doDelete() {
        delete();
    }
}
