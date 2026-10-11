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
import kikan.core.models.Project;
import kikan.core.models.ProjectBudget;
import kikan.core.models.ProjectBudgetLine;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 実行予算。版を選んで内容を編集し、確定すると有効な版になる。
 * 原価区分ごとの小計と、請負金額に対する見込み利益をその場で表示する。
 */
public final class ProjectBudgetForm extends FormBase {
    private final Session session;
    private final int projectId;

    private final ComboBox versions = Ui.combo(260);
    private final TextBox title = Ui.text(300);
    private final DatePicker date = Ui.datePicker();
    private final TextBox remarks = Ui.text(420);
    private final JLabel status = Ui.label("", Ui.FontBold, Ui.TextMain);
    private final DataGridView grid = Ui.grid();
    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel profit = Ui.label("", Ui.FontBase, Ui.TextMain);

    private Project project;
    private ProjectBudget budget = new ProjectBudget();
    private List<ProjectBudget> all = new ArrayList<>();
    private boolean loading;

    public ProjectBudgetForm(Session session, int projectId) {
        this.session = session;
        this.projectId = projectId;

        setText("実行予算");
        size(1160, 720);
        minimumSize(980, 620);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildGrid());
        add(buildBottom());
        add(buildHeader());
        add(Ui.pageHeader("実行予算",
                "着工前に原価区分ごとの予算を組みます。変更するときは新しい版を作り、確定すると有効な版になります。"));

        loadProject();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(108).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("版"), 16, y + 4);
        versions.onSelectedIndexChanged(() -> { if (!loading) loadSelectedVersion(); });
        add(top, versions, 90, y);
        add(top, Ui.caption("状態"), 380, y + 4);
        add(top, status, 430, y + 4);
        add(top, Ui.caption("予算日"), 560, y + 4);
        add(top, date, 620, y);
        y += 32;

        add(top, Ui.caption("件名"), 16, y + 4);
        add(top, title, 90, y);
        add(top, Ui.caption("備考"), 420, y + 4);
        add(top, remarks, 470, y);

        return top;
    }

    private WPanel buildGrid() {
        var card = Ui.card("予算明細");
        card.dock(Dock.FILL);

        var categoryCol = GridColumn.combo("Category", "原価区分", 110);
        categoryCol.items(
                Codes.costCategoryName(Codes.CostMaterial),
                Codes.costCategoryName(Codes.CostLabor),
                Codes.costCategoryName(Codes.CostSubcon),
                Codes.costCategoryName(Codes.CostExpense));

        grid.columns.addRange(
                categoryCol,
                Ui.col("Item", "名称", 260),
                Ui.col("Spec", "規格・仕様", 200),
                Ui.col("Qty", "数量", 80, true),
                Ui.col("Unit", "単位", 64),
                Ui.moneyCol("Price", "単価", 120),
                Ui.moneyCol("Amount", "金額", 130),
                Ui.col("Remarks", "備考", 200));

        grid.columns.get("Amount").readOnly = true;
        grid.setAllowUserToAddRows(true);
        grid.setAllowUserToDeleteRows(true);
        grid.onDataError(() -> { });
        grid.onCurrentCellDirtyStateChanged(() -> grid.commitEdit());
        grid.onCellValueChanged(e -> {
            if (loading || e.rowIndex < 0) return;
            recalculateRow(e.rowIndex);
            updateTotals();
        });

        card.add(grid);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(92).back(Ui.Surface).padding(0, 10, 0, 0);

        var newVersion = Ui.normalButton("新しい版を作る", 140);
        newVersion.addActionListener(e -> newVersion());

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save());

        var fix = Ui.normalButton("確定して有効化", 140);
        fix.addActionListener(e -> fix());

        var delete = Ui.normalButton("削除", 90);
        delete.addActionListener(e -> delete());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.OK));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newVersion, save, fix, delete, close);
        bottom.add(flow);

        var right = new WPanel().dock(Dock.RIGHT).width(660).back(Ui.Surface);
        Win.add(right, totals, 0, 8);
        Win.add(right, profit, 0, 34);
        bottom.add(right);

        // C# 版の不具合を修正: 右の合計 (幅 660) がボタンの並びに重なり「閉じる」が隠れていた。
        // 両方が収まらない幅では、合計をボタンの下の段へ回す。
        G6Layout.wrapRight(bottom, flow, right, 660, 60);

        return bottom;
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadProject() {
        project = session.projects.get(projectId, false);
        if (project == null) {
            Ui.warn(this, "工事が見つかりません。");
            close();
            return;
        }

        setText("実行予算 - " + project.projectCode + " " + project.projectName);
        reloadVersions();
    }

    private void reloadVersions() {
        loading = true;
        all = session.projectBudget.listBudgets(projectId);

        versions.clearItems();
        for (var b : all) {
            versions.addItems("第" + b.version + "版 " + b.title
                    + (b.isCurrent ? " (有効)" : b.isFixed() ? " (確定)" : " (作成中)"));
        }

        loading = false;

        if (all.isEmpty()) {
            newVersion();
            return;
        }

        var currentIndex = -1;
        for (int i = 0; i < all.size(); i++) {
            if (all.get(i).isCurrent) { currentIndex = i; break; }
        }
        // 選択肢を入れ替えた直後は未選択なので、ここで必ず SelectedIndexChanged が起きて読み込まれる (C# と同じ)
        versions.setSelectedIndex(currentIndex >= 0 ? currentIndex : 0);
    }

    private void loadSelectedVersion() {
        if (versions.getSelectedIndex() < 0 || versions.getSelectedIndex() >= all.size()) return;

        var b = session.projectBudget.getBudget(all.get(versions.getSelectedIndex()).budgetId);
        if (b == null) return;

        budget = b;
        bindBudget();
    }

    private void bindBudget() {
        loading = true;

        title.setText(budget.title);
        date.setValue(budget.budgetDate);
        remarks.setText(budget.remarks == null ? "" : budget.remarks);
        status.setText(budget.isCurrent ? "有効" : budget.statusName());
        status.setForeground(budget.isCurrent ? Ui.Accent : budget.isFixed() ? Ui.Primary : Ui.Warning);

        var editable = !budget.isFixed();
        title.setReadOnly(!editable);
        date.setEnabled(editable);
        remarks.setReadOnly(!editable);
        grid.setReadOnly(!editable);
        grid.setAllowUserToAddRows(editable);
        grid.setAllowUserToDeleteRows(editable);

        grid.rows.clear();
        for (var l : budget.lines) {
            grid.rows.add(
                    Codes.costCategoryName(l.costCategory), l.itemName, l.spec == null ? "" : l.spec,
                    l.quantity, l.unitName == null ? "" : l.unitName, l.unitPrice, l.amount, l.remarks == null ? "" : l.remarks);
        }

        loading = false;
        updateTotals();
    }

    private void newVersion() {
        budget = session.projectBudget.createNextVersion(projectId);
        bindBudget();
        status.setText("新しい版 (未保存)");
        status.setForeground(Ui.Warning);
    }

    /*================================================================
     * 計算
     *==============================================================*/

    private void recalculateRow(int rowIndex) {
        var row = grid.rows.get(rowIndex);
        if (row.isNewRow()) return;

        var qty = parseDecimal(text(row.cells("Qty").getValue()));
        var price = parseDecimal(text(row.cells("Price").getValue()));
        var amount = Dec.roundHalfUp(qty.multiply(price), 0);
        // WinForms は同じ値を入れ直しても CellValueChanged が起きないので、ここでも同じ値なら入れない (無限の連鎖を避ける)
        if (row.cells("Amount").getValue() instanceof BigDecimal cur && cur.compareTo(amount) == 0) return;
        row.cells("Amount").setValue(amount);
    }

    private void updateTotals() {
        var byCategory = new HashMap<String, BigDecimal>();
        var total = BigDecimal.ZERO;

        for (var r : grid.rows) {
            if (r.isNewRow()) continue;

            var amount = r.cells("Amount").getValue() instanceof BigDecimal d ? d : BigDecimal.ZERO;
            var category = r.cells("Category").getValue() == null ? "" : r.cells("Category").getValue().toString();

            byCategory.put(category, byCategory.getOrDefault(category, BigDecimal.ZERO).add(amount));
            total = total.add(amount);
        }

        var parts = Stream.of(Codes.CostMaterial, Codes.CostLabor, Codes.CostSubcon, Codes.CostExpense)
                .map(Codes::costCategoryName)
                .filter(byCategory::containsKey)
                .map(name -> name + " " + Fmt.n0(byCategory.get(name)))
                .collect(Collectors.joining(" / "));

        totals.setText("予算合計 " + Fmt.n0(total) + " 円 (税込)   " + parts);

        var contract = project == null ? BigDecimal.ZERO : project.contractAmount;
        var p = contract.subtract(total);
        var rate = contract.signum() == 0 ? BigDecimal.ZERO
                : Dec.roundHalfUp(Dec.div(p.multiply(Dec.HUNDRED), contract), 1);

        profit.setText(contract.signum() == 0
                ? "請負金額が未登録のため、見込み利益は計算できません。"
                : "請負金額 " + Fmt.n0(contract) + " 円 − 予算 " + Fmt.n0(total) + " 円 = 見込み利益 " + Fmt.n0(p)
                        + " 円 (" + Fmt.n(rate, "0.#") + "%)");
        profit.setForeground(p.signum() < 0 ? Ui.Danger : Ui.TextSub);
    }

    private static String text(Object v) {
        return v == null ? null : v.toString();
    }

    private static BigDecimal parseDecimal(String s) {
        return ProjectEditForm.parseDecimal(s);
    }

    private static String categoryCode(String displayName) {
        return switch (displayName) {
            case "材料費" -> Codes.CostMaterial;
            case "労務費" -> Codes.CostLabor;
            case "外注費" -> Codes.CostSubcon;
            case "経費" -> Codes.CostExpense;
            case null, default -> Codes.CostMaterial;
        };
    }

    /*================================================================
     * 操作
     *==============================================================*/

    /** 「保存」ボタンの処理 (テストからも呼ぶ)。 */
    public void save() {
        try {
            if (budget.isFixed()) {
                Ui.warn(this, "確定した版は編集できません。「新しい版を作る」を押してください。");
                return;
            }

            budget.projectId = projectId;
            budget.title = title.getText().strip();
            budget.budgetDate = date.getValue();
            budget.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

            budget.lines.clear();
            for (var r : grid.rows) {
                if (r.isNewRow()) continue;

                var item = text(r.cells("Item").getValue());
                item = item == null ? null : item.strip();
                if (item == null || item.isBlank()) continue;

                var l = new ProjectBudgetLine();
                l.costCategory = categoryCode(text(r.cells("Category").getValue()));
                l.itemName = item;
                l.spec = blank(text(r.cells("Spec").getValue()));
                var q = parseDecimal(text(r.cells("Qty").getValue()));
                l.quantity = q.signum() > 0 ? q : BigDecimal.ONE;
                l.unitName = blank(text(r.cells("Unit").getValue()));
                l.unitPrice = parseDecimal(text(r.cells("Price").getValue()));
                l.remarks = blank(text(r.cells("Remarks").getValue()));
                budget.lines.add(l);
            }

            var issues = session.projectBudget.validateBudget(budget);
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

            Ui.busy(this, () -> session.projectBudget.saveBudget(session.currentUser(), budget));
            reloadVersions();
            Ui.info(this, "保存しました。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 「確定して有効化」ボタンの処理 (テストからも呼ぶ)。 */
    public void fix() {
        if (budget.budgetId == 0) {
            Ui.warn(this, "先に保存してください。");
            return;
        }

        if (!Ui.confirm(this,
                "第" + budget.version + "版 を確定し、有効な実行予算にします。" + "\r\n"
                        + "確定した版は編集できなくなります。よろしいですか?")) return;

        run(() -> {
            session.projectBudget.fixBudget(session.currentUser(), budget.budgetId);
            reloadVersions();
        });
    }

    private void delete() {
        if (budget.budgetId == 0) {
            Ui.warn(this, "保存されていない版です。");
            return;
        }
        if (!Ui.confirm(this, "第" + budget.version + "版 を削除します。よろしいですか?")) return;

        run(() -> {
            session.projectBudget.deleteBudget(session.currentUser(), budget.budgetId);
            reloadVersions();
        });
    }

    private void run(Runnable action) {
        try {
            Ui.busy(this, action);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    /*--- テスト用 ---*/

    public DataGridView grid() { return grid; }
    public ProjectBudget budget() { return budget; }
    public JLabel totalsLabel() { return totals; }
}
