package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Allocation;
import kikan.core.models.AllocationLine;
import kikan.core.models.AllocationRule;
import kikan.core.models.Codes;
import kikan.core.models.ProjectCostRow;
import kikan.core.models.ProjectFilter;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 工事原価管理。実行予算と実際原価を対比し、共通費の配賦もここから実行する。
 */
public final class ProjectCostView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView allocGrid = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final ComboBox rule = Ui.combo(240);
    private final TextBox period = Ui.text(90);
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel note = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<ProjectCostRow> rows = new ArrayList<>();
    private List<Allocation> allocations = new ArrayList<>();

    public ProjectCostView(Session session) {
        super(session);
        var header = Ui.pageHeader("工事原価管理",
                "実行予算と実際原価を対比します。現場共通費などの配賦もこの画面から実行します。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "施工中", "受注", "完成", "精算済");
        status.setSelectedIndex(1);
        status.onSelectedIndexChanged(this::reloadData);
        add(filter, status, x, 10); x += 132;

        add(filter, Ui.caption("配賦基準"), x, 14); x += 66;
        add(filter, rule, x, 10); x += 252;

        var periodCaption = Ui.caption("対象年月");
        add(filter, periodCaption, x, 14); x += 66;
        period.setPlaceholderText("yyyyMM");
        period.setText(Fmt.d(LocalDate.now(), "yyyyMM"));
        add(filter, period, x, 10); x += 102;

        var calc = Ui.normalButton("配賦を試算", 110);
        calc.addActionListener(e -> previewAllocation());
        Win.add(filter, calc, x, 9); x += 122;

        var exec = Ui.primaryButton("配賦を実行", 110);
        exec.addActionListener(e -> executeAllocation());
        Win.add(filter, exec, x, 9);

        // 狭い窓では「対象年月」から後ろを 2 段目へ回す
        G6Layout.wrapRow(filter, java.util.List.of(periodCaption, period, calc, exec), 14, 40);

        var card = Ui.card("工事別の予算と実績");
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Code", "工事番号", 110),
                Ui.col("Name", "工事名", 240),
                Ui.col("Partner", "発注者", 150),
                Ui.moneyCol("Contract", "請負金額", 126),
                Ui.moneyCol("Budget", "実行予算 (税抜)", 130),
                Ui.moneyCol("Actual", "実際原価 (税抜)", 130),
                Ui.col("CostRate", "消化率", 74, true),
                Ui.moneyCol("Remaining", "予算残", 120),
                Ui.col("Progress", "出来高", 74, true),
                Ui.col("Hours", "工数", 78, true),
                Ui.col("Status", "状態", 70));
        card.add(grid);

        var allocCard = Ui.card("配賦の内訳・履歴");
        allocCard.dock(Dock.BOTTOM);
        allocCard.height(200);
        allocGrid.columns.addRange(
                Ui.col("Period", "対象年月", 96),
                Ui.col("Rule", "配賦基準", 180),
                Ui.col("Project", "工事", 280),
                Ui.col("Basis", "基準値", 110, true),
                Ui.col("Ratio", "比率", 80, true),
                Ui.moneyCol("Amount", "配賦額", 120),
                Ui.col("Journal", "仕訳", 130),
                Ui.col("Status", "状態", 80));
        allocCard.add(allocGrid);
        // 低い窓では配賦の表を低くして、上の工事の表が潰れないようにする (広い窓では C# と同じ 200)
        G6Layout.onLayout(this, () -> {
            var in = getInsets();
            int inner = getHeight() - in.top - in.bottom;
            if (inner <= 0) return;
            int h = Math.min(200, Math.max(110, inner / 4));
            if (kikan.app.win.Win.heightOf(allocCard) != h) kikan.app.win.Win.height(allocCard, h);
        });

        var bottom = new WPanel().dock(Dock.BOTTOM).height(64).back(Ui.Surface).padding(0, 10, 0, 0);

        var historyBtn = Ui.normalButton("配賦履歴", 100);
        historyBtn.addActionListener(e -> showHistory());

        var cancelBtn = Ui.normalButton("配賦を取消", 110);
        cancelBtn.addActionListener(e -> cancelAllocation());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(historyBtn, cancelBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(700).back(Ui.Surface);
        Win.add(right, summary, 0, 6);
        Win.add(right, note, 0, 32);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓 (メイン画面の最小幅) では集計を下へ回して、ボタンと重ならないようにする
        G6Layout.wrapRight(bottom, flow, right, 700, 56);

        add(card);
        add(bottom);
        add(allocCard);
        add(filter);
        add(header);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private String selectedStatus() {
        return switch (status.getSelectedIndex()) {
            case 1 -> Codes.PjActive;
            case 2 -> Codes.PjOrdered;
            case 3 -> Codes.PjDone;
            case 4 -> Codes.PjClosed;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        if (rule.itemCount() == 0) {
            for (var r : session.allocation.listRules()) rule.addItems(r);
            if (rule.itemCount() > 0) rule.setSelectedIndex(0);
        }

        var f = new ProjectFilter();
        f.status = selectedStatus();
        rows = session.projects.listCost(f);

        grid.rows.clear();
        for (var r : rows) {
            var i = grid.rows.add(
                    r.projectCode, r.projectName, r.partnerName, r.contractAmount,
                    r.budgetAmount, r.actualCost, Fmt.n(r.costRate(), "0.#") + "%", r.budgetRemaining(),
                    Fmt.n(r.progressRate, "0.#") + "%", Fmt.n(r.laborHours, "0.#") + "h", r.statusName());
            grid.rows.get(i).tag = r.projectId;

            if (r.isOverBudget()) {
                grid.rows.get(i).cells("Remaining").style().foreColor = Ui.Danger;
                grid.rows.get(i).cells("CostRate").style().foreColor = Ui.Danger;
            } else if (r.costRate().compareTo(BigDecimal.valueOf(80)) >= 0) {
                grid.rows.get(i).cells("CostRate").style().foreColor = Ui.Warning;
            }
        }
        grid.refresh();

        showHistory();

        var over = rows.stream().filter(ProjectCostRow::isOverBudget).count();
        summary.setText(rows.size() + " 件   実行予算 " + Fmt.n0(Dec.sum(rows, r -> r.budgetAmount)) + " 円 / "
                + "実際原価 " + Fmt.n0(Dec.sum(rows, r -> r.actualCost)) + " 円");
        note.setText(over > 0
                ? "予算を超過している工事が " + over + " 件あります。"
                : "実際原価は、工事に紐づけた仕訳のうち原価科目 (未成工事支出金・完成工事原価) の金額です。");
        note.setForeground(over > 0 ? Ui.Danger : Ui.TextSub);
    }

    /*================================================================
     * 配賦
     *==============================================================*/

    private void previewAllocation() {
        if (!(rule.getSelectedItem() instanceof AllocationRule r)) {
            Ui.warn(this, "配賦基準を選んでください。");
            return;
        }

        run(() -> {
            var allocation = session.allocation.calculate(r.ruleCode, period.getText().strip());

            allocGrid.rows.clear();
            for (var line : allocation.lines) {
                allocGrid.rows.add(
                        allocation.periodText(), r.ruleName, line.projectCode + " " + line.projectName,
                        Fmt.n0(line.basisValue), Fmt.n(line.ratioPercent(), "0.##") + "%", line.amount,
                        "", "試算");
            }

            summary.setText("配賦の試算 : " + r.ruleName + " (" + allocation.periodText() + ")   "
                    + "配賦元 " + Fmt.n0(allocation.sourceAmount) + " 円 → " + allocation.lines.size() + " 件");
            note.setText(allocation.sourceAmount.signum() <= 0
                    ? "配賦元の " + r.sourceAccountName + " に、この月の発生額がありません。"
                    : "基準 : " + r.basisName() + " / 配賦先 : " + r.targetAccountName);
            note.setForeground(allocation.sourceAmount.signum() <= 0 ? Ui.Warning : Ui.TextSub);
        });
    }

    private void executeAllocation() {
        if (!(rule.getSelectedItem() instanceof AllocationRule r)) {
            Ui.warn(this, "配賦基準を選んでください。");
            return;
        }

        run(() -> {
            var allocation = session.allocation.calculate(r.ruleCode, period.getText().strip());

            if (allocation.sourceAmount.signum() <= 0) {
                Ui.warn(this, "配賦元の " + r.sourceAccountName + " に、この月の発生額がありません。");
                return;
            }

            if (allocation.lines.isEmpty()) {
                Ui.warn(this, "配賦先の工事がありません。");
                return;
            }

            var detail = allocation.lines.stream()
                    .sorted(Comparator.comparing((AllocationLine l) -> l.amount).reversed())
                    .limit(8)
                    .map(l -> "　" + l.projectCode + " : " + Fmt.n0(l.amount) + " 円 (" + Fmt.n(l.ratioPercent(), "0.##") + "%)")
                    .collect(Collectors.joining("\r\n"));

            if (!Ui.confirm(this,
                    r.ruleName + " (" + allocation.periodText() + ")" + "\r\n"
                            + "配賦元 " + r.sourceAccountName + " : " + Fmt.n0(allocation.sourceAmount) + " 円"
                            + "\r\n" + "\r\n" + detail
                            + (allocation.lines.size() > 8 ? "\r\n" + "　ほか " + (allocation.lines.size() - 8) + " 件" : "")
                            + "\r\n" + "\r\n"
                            + "この内容で仕訳を起票して転記します。よろしいですか?")) {
                return;
            }

            var date = LocalDate.of(
                    Integer.parseInt(allocation.periodYm.substring(0, 4)), Integer.parseInt(allocation.periodYm.substring(4)), 1)
                    .plusMonths(1).minusDays(1);

            session.allocation.execute(session.currentUser(), allocation, date, true);
            reloadData();
            Ui.info(this, "配賦を実行しました。");
        });
    }

    private void showHistory() {
        allocations = session.allocation.listHistory(null);

        allocGrid.rows.clear();
        for (var a : allocations) {
            for (var line : session.allocation.listLines(a.allocationId)) {
                var i = allocGrid.rows.add(
                        a.periodText(), a.ruleName != null ? a.ruleName : a.ruleCode, line.projectCode + " " + line.projectName,
                        Fmt.n0(line.basisValue), Fmt.n(line.ratioPercent(), "0.##") + "%", line.amount,
                        a.journalNo == null ? "" : a.journalNo, a.statusName());
                allocGrid.rows.get(i).tag = a.allocationId;

                if (Codes.AllocCanceled.equals(a.status))
                    allocGrid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
            }
        }
        allocGrid.refresh();
    }

    private void cancelAllocation() {
        if (!(allocGrid.currentTag() instanceof Integer allocationId)) {
            Ui.warn(this, "取り消す配賦を、下の一覧から選択してください。");
            return;
        }

        var allocation = allocations.stream().filter(a -> a.allocationId == allocationId).findFirst().orElse(null);
        if (allocation == null) return;

        if (Codes.AllocCanceled.equals(allocation.status)) {
            Ui.warn(this, "この配賦は既に取り消されています。");
            return;
        }

        if (!Ui.confirm(this,
                allocation.ruleName + " (" + allocation.periodText() + ") の配賦を取り消します。"
                        + "\r\n" + "赤伝を起票して打ち消します。よろしいですか?")) return;

        run(() -> {
            session.allocation.cancel(session.currentUser(), allocationId, "画面から取消");
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "工事原価_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。" + "\r\n" + path);
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    /** 状態の絞り込み (0 = すべて)。 */
    public void selectStatusIndex(int index) {
        status.setSelectedIndex(index);
    }

    /** 対象年月を入れる。 */
    public void setPeriod(String yyyymm) {
        period.setText(yyyymm);
    }

    /** 配賦基準を選ぶ。 */
    public void selectRule(String ruleCode) {
        for (var item : rule.items())
            if (item instanceof AllocationRule r && r.ruleCode.equalsIgnoreCase(ruleCode)) rule.setSelectedItem(item);
    }

    /** 「配賦を試算」ボタン。 */
    public void clickPreview() {
        previewAllocation();
    }

    /** 「配賦を実行」ボタン。 */
    public void clickExecute() {
        executeAllocation();
    }

    public DataGridView costGrid() { return grid; }
    public DataGridView allocationGrid() { return allocGrid; }
    public String summaryText() { return summary.getText(); }
}
