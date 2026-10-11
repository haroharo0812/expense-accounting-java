package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.ApprovalInboxItem;

import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/** 自分が承認すべき申請 (経費精算・稟議など) の一覧。 */
public final class ApprovalInboxView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    private final DataGridView expenseGrid = Ui.grid();
    private final DataGridView generalGrid = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private final WPanel expensePage = new WPanel().back(Ui.Surface).padding(10);
    private final WPanel generalPage = new WPanel().back(Ui.Surface).padding(10);

    private List<ApprovalInboxItem> expenseItems = new ArrayList<>();
    private List<ApprovalInboxItem> generalItems = new ArrayList<>();

    public ApprovalInboxView(Session session) {
        super(session);
        var header = Ui.pageHeader("承認待ち",
                "自分が承認すべき申請の一覧です。行をダブルクリックすると内容を確認できます。");

        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);

        buildGrid(expenseGrid);
        buildGrid(generalGrid);
        expenseGrid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) openExpense(); });
        generalGrid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) openGeneral(); });

        var expenseCard = Ui.card();
        expenseCard.dock(Dock.FILL);
        expenseCard.add(expenseGrid);
        expensePage.add(expenseCard);

        var generalCard = Ui.card();
        generalCard.dock(Dock.FILL);
        generalCard.add(generalGrid);
        generalPage.add(generalCard);

        tabs.addTab("経費精算", expensePage);
        tabs.addTab("稟議・その他の申請", generalPage);
        tabs.addChangeListener(e -> updateSummary());

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var detail = Ui.primaryButton("内容を確認して承認", 160);
        detail.addActionListener(e -> openCurrent());

        var bulk = Ui.normalButton("まとめて承認", 120);
        bulk.addActionListener(e -> bulkApprove());

        var refresh = Ui.normalButton("再読込", 90);
        refresh.addActionListener(e -> reloadData());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(detail, bulk, refresh);

        var right = new WPanel().dock(Dock.RIGHT).width(360).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(tabs);
        add(bottom);
        add(header);
    }

    private static void buildGrid(DataGridView g) {
        g.setMultiSelect(true);
        g.columns.addRange(
                Ui.col("RequestNo", "申請番号", 130),
                Ui.col("RequestDate", "申請日", 90),
                Ui.col("Applicant", "申請者", 100),
                Ui.col("Dept", "部門", 100),
                Ui.col("Title", "件名", 300),
                Ui.moneyCol("TotalAmount", "金額", 120),
                Ui.col("StepName", "承認ステップ", 130),
                Ui.col("SubmittedAt", "申請日時", 130),
                Ui.col("Elapsed", "経過日数", 80, true));
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        var user = session.currentUser();

        expenseItems = session.expense.getApprovalInbox(user);
        generalItems = session.general.getApprovalInbox(user);

        fill(expenseGrid, expenseItems);
        fill(generalGrid, generalItems);

        tabs.setTitleAt(0, expenseItems.isEmpty() ? "経費精算" : "経費精算 (" + expenseItems.size() + ")");
        tabs.setTitleAt(1, generalItems.isEmpty() ? "稟議・その他の申請" : "稟議・その他の申請 (" + generalItems.size() + ")");

        updateSummary();
    }

    private static void fill(DataGridView grid, List<ApprovalInboxItem> items) {
        grid.rows.clear();
        for (var a : items) {
            var i = grid.rows.add(
                    a.requestNo, Fmt.d(a.requestDate, "yyyy/MM/dd"), a.applicantName, a.deptName,
                    a.title, a.totalAmount, a.stepName,
                    a.submittedAt == null ? "" : Fmt.d(a.submittedAt, "yyyy/MM/dd HH:mm"), a.elapsedDays() + " 日");
            grid.rows.get(i).tag = a.requestId;

            if (a.elapsedDays() >= 5) grid.rows.get(i).cells("Elapsed").style().foreColor = Ui.Danger;
        }
        grid.refresh();
    }

    private boolean isExpenseTab() {
        return tabs.getSelectedComponent() == expensePage;
    }

    private DataGridView currentGrid() {
        return isExpenseTab() ? expenseGrid : generalGrid;
    }

    private List<ApprovalInboxItem> currentItems() {
        return isExpenseTab() ? expenseItems : generalItems;
    }

    private void updateSummary() {
        var items = currentItems();
        var total = expenseItems.size() + generalItems.size();

        summary.setText(total == 0
                ? "承認待ちの申請はありません。"
                : "表示中 " + items.size() + " 件 (合計 " + Fmt.n0(Dec.sum(items, a -> a.totalAmount)) + " 円)   全体 " + total + " 件");
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void openCurrent() {
        if (isExpenseTab()) openExpense();
        else openGeneral();
    }

    private void openExpense() {
        if (!(expenseGrid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の申請を選択してください。");
            return;
        }

        run(() -> {
            var f = new ExpenseDetailForm(session, id);
            f.showDialog(this);
            reloadData();
        });
    }

    private void openGeneral() {
        if (!(generalGrid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の申請を選択してください。");
            return;
        }

        run(() -> {
            var f = new GeneralRequestDetailForm(session, id);
            f.showDialog(this);
            reloadData();
        });
    }

    private void bulkApprove() {
        var grid = currentGrid();
        var items = currentItems();

        var ids = new ArrayList<Integer>();
        for (var r : grid.selectedRows()) if (r.tag instanceof Integer id) ids.add(id);

        if (ids.isEmpty()) {
            Ui.warn(this, "承認する申請を選択してください。(Ctrl キーで複数選択できます)");
            return;
        }

        var targets = items.stream().filter(i -> ids.contains(i.requestId)).toList();
        var total = Dec.sum(targets, t -> t.totalAmount);

        var list = targets.stream().limit(10).map(t -> "・" + t.requestNo + " " + t.title + " " + Fmt.n0(t.totalAmount) + "円")
                .collect(Collectors.joining("\n"));
        if (targets.size() > 10) list += "\n… 他 " + (targets.size() - 10) + " 件";

        var dlg = new CommentForm("まとめて承認",
                "次の " + targets.size() + " 件 (合計 " + Fmt.n0(total) + " 円) を承認します。\n\n" + list,
                false, "承認する");
        if (dlg.showDialog(this) != DialogResult.OK) return;

        approveMany(ids, dlg.comment());
    }

    /** まとめて承認の実行 (コメント入力の後)。テストからも呼ぶ。 */
    public void approveMany(List<Integer> ids, String comment) {
        var items = currentItems();
        var isExpense = isExpenseTab();
        int[] ok = {0};
        var errors = new ArrayList<String>();

        Ui.busy(this, () -> {
            for (var id : ids) {
                try {
                    if (isExpense) session.expense.approve(session.currentUser(), id, comment);
                    else session.general.approve(session.currentUser(), id, comment);
                    ok[0]++;
                } catch (Exception ex) {
                    var item = items.stream().filter(i -> i.requestId == id).findFirst().orElse(null);
                    errors.add((item != null ? item.requestNo : String.valueOf(id)) + " : " + ex.getMessage());
                }
            }
        });

        reloadData();

        if (errors.isEmpty())
            Ui.info(this, ok[0] + " 件を承認しました。");
        else
            Ui.warn(this, ok[0] + " 件を承認しました。\n\n次の申請は承認できませんでした。\n" + String.join("\n", errors));
    }

    /*--- テスト用 ---*/

    public DataGridView expenseGrid() {
        return expenseGrid;
    }

    public DataGridView generalGrid() {
        return generalGrid;
    }

    public String summaryText() {
        return summary.getText();
    }

    /** タブを切り替える (0=経費精算 / 1=稟議・その他)。 */
    public void selectTab(int index) {
        tabs.setSelectedIndex(index);
    }

    public String tabTitle(int index) {
        return tabs.getTitleAt(index);
    }
}
