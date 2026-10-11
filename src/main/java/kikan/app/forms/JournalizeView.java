package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.ExpenseRequest;
import kikan.core.services.ExpenseFilter;
import kikan.core.services.ExpenseJournalService;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 承認済みで仕訳未起票の経費申請を一覧し、まとめて起票する画面。 */
public final class JournalizeView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DatePicker journalDate = Ui.datePicker(140);
    private final JCheckBox postImmediately = new JCheckBox("起票と同時に転記する");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);
    private final JLabel periodInfo = Ui.label("", Ui.FontSub, Ui.TextSub);

    private List<ExpenseRequest> rows = new ArrayList<>();

    public JournalizeView(Session session) {
        super(session);
        postImmediately.setFont(Ui.FontBase);
        postImmediately.setOpaque(false);
        postImmediately.setSelected(false);

        var header = Ui.pageHeader("経費の仕訳起票",
                "承認が完了した経費申請から会計仕訳を作成します。作成された仕訳は未転記のため、内容を確認してから転記してください。");

        var top = new WPanel().dock(Dock.TOP).height(56).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var cap = Ui.caption("計上日");
        Win.add(top, cap, 14, 18);
        journalDate.setValue(LocalDate.now());
        journalDate.onValueChanged(this::updatePeriodInfo);
        Win.add(top, journalDate, 70, 14);

        Win.add(top, periodInfo, 226, 18);

        Win.add(top, postImmediately, 500, 17);

        var card = Ui.card();
        card.dock(Dock.FILL);

        grid.setMultiSelect(true);
        grid.columns.addRange(
                Ui.col("RequestNo", "申請番号", 130),
                Ui.col("CompletedAt", "承認完了", 110),
                Ui.col("Applicant", "申請者", 100),
                Ui.col("Dept", "部門", 100),
                Ui.col("Title", "件名", 260),
                Ui.col("Method", "支払方法", 90),
                Ui.moneyCol("TotalAmount", "税込金額"),
                Ui.moneyCol("TotalNet", "費用計上額"),
                Ui.moneyCol("TotalTax", "控除対象税", 100));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) preview();
        });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var previewBtn = Ui.normalButton("仕訳プレビュー", 130);
        previewBtn.addActionListener(e -> preview());

        var journalizeBtn = Ui.primaryButton("選択分を起票", 130);
        journalizeBtn.addActionListener(e -> journalize(true));

        var allBtn = Ui.normalButton("すべて起票", 110);
        allBtn.addActionListener(e -> journalize(false));

        var detailBtn = Ui.normalButton("申請の詳細", 110);
        detailBtn.addActionListener(e -> openDetail());

        var refreshBtn = Ui.normalButton("再読込", 90);
        refreshBtn.addActionListener(e -> reloadData());

        // Java 版で変更: 幅が足りないときはボタンを折り返し、集計欄の幅を 300 → 240 にする
        // (C# は最小の窓でボタンが集計欄に重なる)
        var flow = G1bLayoutFit.wrappingFlow(bottom, 48, 10).dock(Dock.FILL).back(Ui.Surface);
        flow.addAll(previewBtn, journalizeBtn, allBtn, detailBtn, refreshBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(240).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(top);
        add(header);

        updatePeriodInfo();
    }

    private void updatePeriodInfo() {
        var period = session.master.findPeriodByDate(journalDate.getValue());
        if (period == null) {
            periodInfo.setText("この日付を含む会計期間が登録されていません。");
            periodInfo.setForeground(Ui.Danger);
        } else {
            periodInfo.setText(period.displayName() + " : " + (period.isClosed() ? "締め済み — 起票できません" : "オープン"));
            periodInfo.setForeground(period.isClosed() ? Ui.Danger : Ui.TextSub);
        }
    }

    @Override
    public void reloadData() {
        var f = new ExpenseFilter();
        f.approvedOnly = true;
        rows = session.expense.search(f);

        grid.rows.clear();
        for (var r : rows) {
            var i = grid.rows.add(
                    r.requestNo,
                    r.completedAt == null ? "" : Fmt.d(r.completedAt, "yyyy/MM/dd"),
                    r.applicantName == null ? "" : r.applicantName, r.deptName == null ? "" : r.deptName, r.title,
                    r.paymentMethodName(),
                    r.totalAmount, r.totalNet, r.totalTax);
            grid.rows.get(i).tag = r.requestId;
        }

        summary.setText(rows.isEmpty()
                ? "起票待ちの申請はありません。"
                : rows.size() + " 件   合計 " + Fmt.n0(Dec.sum(rows, r -> r.totalAmount)) + " 円");

        updatePeriodInfo();
    }

    private void preview() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の申請を選択してください。");
            return;
        }

        run(() -> {
            var f = new JournalPreviewForm(session, id);
            if (f.showDialog(this) != DialogResult.OK) return;

            var journalId = session.expenseJournal.journalize(session.currentUser(), id, f.journalDate());
            if (postImmediately.isSelected()) session.journal.post(session.currentUser(), journalId);

            Ui.info(this, postImmediately.isSelected() ? "起票して転記しました。" : "起票しました。");
            reloadData();
        });
    }

    private void openDetail() {
        if (!(grid.currentTag() instanceof Integer id)) {
            Ui.warn(this, "対象の申請を選択してください。");
            return;
        }

        run(() -> {
            var f = new ExpenseDetailForm(session, id);
            f.showDialog(this);
            reloadData();
        });
    }

    /** 「選択分を起票」「すべて起票」の処理 (テストからも呼ぶ)。 */
    public void journalize(boolean selectedOnly) {
        List<Integer> ids;

        if (selectedOnly) {
            ids = new ArrayList<>();
            for (var r : grid.selectedRows()) if (r.tag instanceof Integer i) ids.add(i);
            if (ids.isEmpty()) {
                Ui.warn(this, "起票する申請を選択してください。(Ctrl キーで複数選択できます)");
                return;
            }
        } else {
            ids = new ArrayList<>(rows.stream().map(r -> r.requestId).toList());
            if (ids.isEmpty()) {
                Ui.warn(this, "起票待ちの申請がありません。");
                return;
            }
        }

        var targets = rows.stream().filter(r -> ids.contains(r.requestId)).toList();
        var total = Dec.sum(targets, t -> t.totalAmount);

        if (!Ui.confirm(this,
                targets.size() + " 件 (合計 " + Fmt.n0(total) + " 円) の仕訳を起票します。\n\n"
                        + "計上日 : " + Fmt.d(journalDate.getValue(), "yyyy/MM/dd") + "\n"
                        + "転記   : " + (postImmediately.isSelected() ? "起票と同時に行う" : "行わない (未転記で作成)"),
                "仕訳起票の確認")) return;

        var posted = new int[] {0};
        var result = new ExpenseJournalService.JournalizeManyResult[] {
                new ExpenseJournalService.JournalizeManyResult(new ArrayList<>(), new ArrayList<>())};

        Ui.busy(this, () -> {
            result[0] = session.expenseJournal.journalizeMany(session.currentUser(), ids, journalDate.getValue());

            if (postImmediately.isSelected() && !result[0].journalIds().isEmpty()) {
                var pr = session.journal.postMany(session.currentUser(), result[0].journalIds());
                posted[0] = pr.posted().size();
                result[0].errors().addAll(pr.errors());
            }
        });

        reloadData();

        var message = result[0].journalIds().size() + " 件の仕訳を起票しました。";
        if (postImmediately.isSelected()) message += "\nうち " + posted[0] + " 件を転記しました。";

        if (!result[0].errors().isEmpty())
            Ui.warn(this, message + "\n\n次の申請は処理できませんでした。\n" + String.join("\n", result[0].errors()));
        else
            Ui.info(this, message);
    }

    /** 一覧 (テスト用)。 */
    public DataGridView grid() {
        return grid;
    }

    /** 計上日 (テスト用)。 */
    public DatePicker journalDatePicker() {
        return journalDate;
    }

    /** 「起票と同時に転記する」(テスト用)。 */
    public JCheckBox postImmediatelyBox() {
        return postImmediately;
    }
}
