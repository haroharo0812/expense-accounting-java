package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.printing.ReportOutput;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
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
import kikan.core.models.Journal;
import kikan.core.models.ReportCatalog;
import kikan.core.services.JournalService;

import javax.swing.BorderFactory;
import javax.swing.JLabel;
import javax.swing.JSplitPane;
import java.awt.Color;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

public final class JournalListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView detail = Ui.grid();
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final ComboBox status = Ui.combo(120);
    private final ComboBox type = Ui.combo(130);
    private final TextBox keyword = Ui.text(180);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Journal> rows = new ArrayList<>();
    /** 検索条件の欄を幅に合わせて 1 段 / 2 段にする (Java 版で追加)。 */
    private java.util.function.IntConsumer fitFilter = w -> { };

    public JournalListView(Session session) {
        super(session);
        var header = Ui.pageHeader("仕訳一覧・入力", "仕訳の登録・修正・転記・取消を行います。転記済みの仕訳は取消 (赤伝) でのみ訂正できます。");

        /*--- 検索条件 ---*/
        var filter = G1bLayoutFit.widthAware(w -> fitFilter.accept(w));
        filter.dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("計上日"), x, 14); x += 52;
        var today = LocalDate.now();
        from.setValue(LocalDate.of(today.getYear(), today.getMonthValue(), 1).plusMonths(-3));
        Win.add(filter, from, x, 10); x += 138;
        Win.add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now());
        Win.add(filter, to, x, 10); x += 146;

        Win.add(filter, Ui.caption("状態"), x, 14); x += 40;
        status.addItems("すべて", "未転記", "転記済", "取消済");
        status.setSelectedIndex(0);
        Win.add(filter, status, x, 10); x += 132;

        Win.add(filter, Ui.caption("種別"), x, 14); x += 40;
        type.addItems("すべて", "通常仕訳", "経費精算", "支払", "決算整理", "損益振替", "次期繰越");
        type.setSelectedIndex(0);
        Win.add(filter, type, x, 10); x += 142;

        var kwCaption = Ui.caption("キーワード");
        var kwX = x;
        Win.add(filter, kwCaption, x, 14); x += 70;
        keyword.setPlaceholderText("摘要・仕訳番号");
        Win.add(filter, keyword, x, 10); x += 190;

        var search = Ui.primaryButton("検索", 80);
        Win.add(filter, search, x, 9);
        search.addActionListener(e -> reloadData());

        // Java 版で追加: 幅が足りないときは、キーワードと検索ボタンを 2 段目へ (C# は 1 段のまま右が切れる)
        var oneRowWidth = x + 80 + 14;
        fitFilter = w -> {
            boolean two = w < oneRowWidth;
            Win.location(kwCaption, two ? 14 : kwX, two ? 48 : 14);
            Win.location(keyword, two ? 14 + 70 : kwX + 70, two ? 44 : 10);
            Win.location(search, two ? 14 + 260 : kwX + 260, two ? 43 : 9);
            Win.height(filter, two ? 92 : 58);
        };

        /*--- 一覧 ---*/
        var split = G1bLayoutFit.verticalSplit(340, 150);
        Win.dock(split, Dock.FILL);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setBackground(Ui.Surface);
        split.setDividerSize(8);
        split.setContinuousLayout(true);

        var listCard = Ui.card("仕訳");
        listCard.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("JournalNo", "仕訳番号", 140),
                Ui.col("JournalDate", "計上日", 90),
                Ui.col("Period", "会計期間", 90),
                Ui.col("Type", "種別", 90),
                Ui.col("Description", "摘要", 340),
                Ui.moneyCol("TotalDebit", "借方合計"),
                Ui.moneyCol("TotalCredit", "貸方合計"),
                Ui.col("Status", "状態", 80),
                Ui.col("CreatedBy", "作成者", 100));
        grid.onSelectionChanged(this::showDetail);
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) openJournal();
        });
        listCard.add(grid);

        var detailCard = Ui.card("仕訳明細");
        detailCard.dock(Dock.FILL);
        detail.columns.addRange(
                Ui.col("LineNo", "No", 40, true),
                Ui.col("DrCr", "貸借", 50),
                Ui.col("Account", "勘定科目", 190),
                Ui.col("Dept", "部門", 110),
                Ui.col("Partner", "取引先", 150),
                Ui.moneyCol("Debit", "借方金額"),
                Ui.moneyCol("Credit", "貸方金額"),
                Ui.col("Tax", "税区分", 110),
                Ui.moneyCol("TaxAmount", "うち消費税", 100),
                Ui.col("Description", "摘要", 260));
        detailCard.add(detail);

        var p1 = new WPanel().back(Ui.Surface);
        p1.add(listCard);
        var p2 = new WPanel().back(Ui.Surface);
        p2.add(detailCard);
        split.setTopComponent(p1);
        split.setBottomComponent(p2);

        /*--- 操作 ---*/
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("新規仕訳", 110);
        newBtn.addActionListener(e -> newJournal());

        var newVoucherBtn = Ui.primaryButton("新規 振替伝票", 130);
        newVoucherBtn.addActionListener(e -> newVoucher());

        var openBtn = Ui.normalButton("開く", 80);
        openBtn.addActionListener(e -> openJournal());

        var voucherBtn = Ui.normalButton("伝票形式で開く", 130);
        voucherBtn.addActionListener(e -> openAsVoucher());

        var postBtn = Ui.normalButton("転記", 80);
        postBtn.addActionListener(e -> postSelected());

        var postAllBtn = Ui.normalButton("未転記を一括転記", 140);
        postAllBtn.addActionListener(e -> postAllDrafts());

        var reverseBtn = Ui.normalButton("取消 (赤伝)", 110);
        reverseBtn.addActionListener(e -> reverse());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        // Java 版で変更: 幅が足りないときはボタンを折り返す (C# は 1 行で右の集計欄に重なる)
        var flow = G1bLayoutFit.wrappingFlow(bottom, 48, 10).dock(Dock.FILL).back(Ui.Surface);
        flow.addAll(newBtn, newVoucherBtn, openBtn, voucherBtn, postBtn, postAllBtn, reverseBtn, deleteBtn, csvBtn);
        flow.addAll(ReportOutput.buttons(
                this, session, grid, ReportCatalog.JournalList,
                () -> "仕訳一覧",
                () -> Fmt.d(from.getValue(), "yyyy/MM/dd") + " 〜 " + Fmt.d(to.getValue(), "yyyy/MM/dd") + "　" + status.getText() + "　" + type.getText()));

        var right = new WPanel().dock(Dock.RIGHT).width(320).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(split);
        add(bottom);
        add(filter);
        add(header);

        grid.setMultiSelect(true);
    }

    @Override
    public void reloadData() {
        var st = switch (status.getSelectedIndex()) {
            case 1 -> Codes.JnlDraft;
            case 2 -> Codes.JnlPosted;
            case 3 -> Codes.JnlReversed;
            default -> null;
        };

        var ty = switch (type.getSelectedIndex()) {
            case 1 -> Codes.JnlNormal;
            case 2 -> Codes.JnlExpense;
            case 3 -> Codes.JnlPayment;
            case 4 -> Codes.JnlAdjust;
            case 5 -> Codes.JnlTransfer;
            case 6 -> Codes.JnlCarry;
            default -> null;
        };

        rows = session.journal.search(from.getValue(), to.getValue(), st, ty, keyword.getText().strip());

        grid.rows.clear();
        for (var j : rows) {
            var period = j.periodNo == 13 ? j.fiscalYear + "年度決算" : j.fiscalYear + "/第" + j.periodNo;
            var i = grid.rows.add(
                    j.journalNo, Fmt.d(j.journalDate, "yyyy/MM/dd"), period, j.typeName(),
                    j.description, j.totalDebit, j.totalCredit, j.statusName(), j.createdByName == null ? "" : j.createdByName);
            grid.rows.get(i).tag = j.journalId;

            grid.rows.get(i).cells("Status").style().foreColor = switch (j.status) {
                case Codes.JnlPosted -> Ui.Accent;
                case Codes.JnlReversed -> Ui.Danger;
                default -> Ui.Warning;
            };
        }

        var draftCount = rows.stream().filter(r -> Codes.JnlDraft.equals(r.status)).count();
        summary.setText(rows.size() + " 件   未転記 " + draftCount + " 件   借方計 " + Fmt.n0(Dec.sum(rows, r -> r.totalDebit)) + " 円");

        showDetail();
    }

    private Journal selectedJournal() {
        if (!(grid.currentTag() instanceof Integer id)) return null;
        return rows.stream().filter(j -> j.journalId == id).findFirst().orElse(null);
    }

    private void showDetail() {
        detail.rows.clear();
        var j = selectedJournal();
        if (j == null) return;

        try {
            var full = session.journal.get(j.journalId);
            if (full == null) return;

            for (var l : full.lines) {
                detail.rows.add(
                        l.lineNo, l.drCrName(), l.accountCode + " " + (l.accountName == null ? "" : l.accountName),
                        l.deptName != null ? l.deptName : l.deptCode, l.partnerName == null ? "" : l.partnerName,
                        l.debitAmount(), l.creditAmount(), l.taxCode == null ? "" : l.taxCode, l.taxAmount,
                        l.description == null ? "" : l.description);
            }
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void newJournal() {
        var j = new Journal();
        j.journalDate = LocalDate.now();
        j.journalType = Codes.JnlNormal;
        j.status = Codes.JnlDraft;

        var f = new JournalEditForm(session, j, false);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    /** 振替伝票形式で新規起票する。 */
    private void newVoucher() {
        var j = new Journal();
        j.journalDate = LocalDate.now();
        j.journalType = Codes.JnlNormal;
        j.status = Codes.JnlDraft;

        var f = new VoucherEntryForm(session, j, false);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    /** 選択中の仕訳を振替伝票形式で開く。 */
    private void openAsVoucher() {
        var sel = selectedJournal();
        if (sel == null) {
            Ui.warn(this, "対象の仕訳を選択してください。");
            return;
        }

        run(() -> {
            var full = session.journal.get(sel.journalId);
            if (full == null) return;

            var f = new VoucherEntryForm(session, full, !full.isEditable());
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void openJournal() {
        var sel = selectedJournal();
        if (sel == null) {
            Ui.warn(this, "対象の仕訳を選択してください。");
            return;
        }

        run(() -> {
            var full = session.journal.get(sel.journalId);
            if (full == null) return;

            var f = new JournalEditForm(session, full, !full.isEditable());
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 「転記」(テストからも呼ぶ)。 */
    public void postSelected() {
        var ids = new ArrayList<Integer>();
        for (var r : grid.selectedRows()) if (r.tag instanceof Integer i) ids.add(i);
        if (ids.isEmpty()) {
            Ui.warn(this, "転記する仕訳を選択してください。");
            return;
        }

        var targets = rows.stream().filter(r -> ids.contains(r.journalId) && Codes.JnlDraft.equals(r.status)).toList();
        if (targets.isEmpty()) {
            Ui.warn(this, "選択された仕訳に未転記のものがありません。");
            return;
        }

        if (!Ui.confirm(this, targets.size() + " 件の仕訳を転記します。\n転記後は修正できません。よろしいですか?")) return;

        var result = new JournalService.PostManyResult[] {new JournalService.PostManyResult(new ArrayList<>(), new ArrayList<>())};
        Ui.busy(this, () -> result[0] = session.journal.postMany(session.currentUser(), targets.stream().map(t -> t.journalId).toList()));

        reloadData();

        if (result[0].errors().isEmpty()) Ui.info(this, result[0].posted().size() + " 件を転記しました。");
        else Ui.warn(this, result[0].posted().size() + " 件を転記しました。\n\n次は転記できませんでした。\n" + String.join("\n", result[0].errors()));
    }

    /** 「未転記を一括転記」(テストからも呼ぶ)。 */
    public void postAllDrafts() {
        var drafts = rows.stream().filter(r -> Codes.JnlDraft.equals(r.status)).toList();
        if (drafts.isEmpty()) {
            Ui.info(this, "未転記の仕訳はありません。");
            return;
        }

        if (!Ui.confirm(this,
                "検索結果に含まれる未転記の仕訳 " + drafts.size() + " 件 (借方計 " + Fmt.n0(Dec.sum(drafts, d -> d.totalDebit)) + " 円) を転記します。\nよろしいですか?")) return;

        var result = new JournalService.PostManyResult[] {new JournalService.PostManyResult(new ArrayList<>(), new ArrayList<>())};
        Ui.busy(this, () -> result[0] = session.journal.postMany(session.currentUser(), drafts.stream().map(d -> d.journalId).toList()));

        reloadData();

        if (result[0].errors().isEmpty()) Ui.info(this, result[0].posted().size() + " 件を転記しました。");
        else Ui.warn(this, result[0].posted().size() + " 件を転記しました。\n\n次は転記できませんでした。\n" + String.join("\n", result[0].errors()));
    }

    private void reverse() {
        var sel = selectedJournal();
        if (sel == null) {
            Ui.warn(this, "対象の仕訳を選択してください。");
            return;
        }

        if (!Codes.JnlPosted.equals(sel.status)) {
            Ui.warn(this, "転記済みの仕訳のみ取消できます。未転記の場合は修正または削除してください。");
            return;
        }

        var dlg = new CommentForm("仕訳の取消 (赤伝)",
                sel.journalNo + " " + sel.description + "\n\n貸借を反転した取消仕訳を作成して転記します。理由を入力してください。",
                true, "取消する");
        if (dlg.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.journal.reverse(session.currentUser(), sel.journalId, LocalDate.now(), dlg.comment()))) {
            Ui.info(this, "取消仕訳を作成しました。");
            reloadData();
        }
    }

    private void delete() {
        var sel = selectedJournal();
        if (sel == null) {
            Ui.warn(this, "対象の仕訳を選択してください。");
            return;
        }

        if (!Ui.confirm(this, sel.journalNo + " " + sel.description + "\n\nこの仕訳を削除しますか? 元に戻せません。")) return;

        if (tryRun(() -> session.journal.delete(session.currentUser(), sel.journalId)))
            reloadData();
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する仕訳がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "仕訳一覧_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /** 一覧 (テスト用)。 */
    public DataGridView grid() {
        return grid;
    }

    /** 明細 (テスト用)。 */
    public DataGridView detailGrid() {
        return detail;
    }

    /** 検索の開始日 (テスト用)。 */
    public DatePicker fromPicker() {
        return from;
    }
}
