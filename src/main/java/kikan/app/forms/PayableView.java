package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Payable;
import kikan.core.models.Payment;
import kikan.core.services.PaymentService;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JSplitPane;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 債務 (未払金) の一覧と支払データの作成・確定・全銀データ出力。 */
public final class PayableView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    private final DataGridView payables = Ui.grid();
    private final ComboBox payableStatus = Ui.combo(130);
    private final DatePicker dueTo = Ui.datePicker();
    private final JCheckBox useDueFilter = new JCheckBox("支払期日で絞る");
    private final JLabel payableSummary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private final DataGridView payments = Ui.grid();
    private final DataGridView paymentDetail = Ui.grid();
    private final DatePicker payFrom = Ui.datePicker();
    private final DatePicker payTo = Ui.datePicker();

    private List<Payable> payableRows = new ArrayList<>();
    /** 未払一覧の検索条件の欄を、幅に合わせて 1 段 / 2 段にする (集計の文字が変わったときにも呼ぶ)。 */
    private Runnable fitPayableFilter = () -> { };
    private List<Payment> paymentRows = new ArrayList<>();

    public PayableView(Session session) {
        super(session);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);
        useDueFilter.setFont(Ui.FontBase);
        useDueFilter.setOpaque(false);

        var header = Ui.pageHeader("債務・支払管理",
                "経費精算などから発生した未払金を一覧し、支払データの作成・全銀フォーマット出力・支払消込を行います。");

        tabs.addTab("未払一覧", buildPayableTab());
        tabs.addTab("支払データ", buildPaymentTab());

        add(tabs);
        add(header);
    }

    /*================================================================
     * 債務タブ
     *==============================================================*/

    private WPanel buildPayableTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var filter = G1bLayoutFit.widthAware(w -> fitPayableFilter.run());
        filter.dock(Dock.TOP).height(54).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("状態"), x, 12); x += 40;
        payableStatus.addItems("未払 (OPEN・一部)", "すべて", "支払済", "取消");
        payableStatus.setSelectedIndex(0);
        Win.add(filter, payableStatus, x, 8); x += 142;

        Win.add(filter, useDueFilter, x, 13); x += 116;
        var today = LocalDate.now();
        dueTo.setValue(LocalDate.of(today.getYear(), today.getMonthValue(), 1).plusMonths(2).plusDays(-1));
        Win.add(filter, dueTo, x, 8); x += 142;

        var search = Ui.primaryButton("表示", 80);
        Win.add(filter, search, x, 7);
        search.addActionListener(e -> loadPayables());
        x += 92;

        Win.add(filter, payableSummary, x, 14);

        // Java 版で追加: 集計が右端で切れるときは 2 段目へ (C# は 1 段のまま切れる)
        var summaryX = x;
        fitPayableFilter = () -> {
            int w = filter.getWidth();
            if (w <= 0) return;
            boolean two = summaryX + payableSummary.getPreferredSize().width + 14 > w;
            Win.location(payableSummary, two ? 14 : summaryX, two ? 50 : 14);
            Win.height(filter, two ? 78 : 54);
        };

        var card = Ui.card();
        card.dock(Dock.FILL);

        payables.setMultiSelect(true);
        payables.columns.addRange(
                Ui.col("PayableNo", "債務番号", 130),
                Ui.col("Payee", "支払先", 150),
                Ui.col("PayeeType", "区分", 70),
                Ui.col("Source", "発生元", 130),
                Ui.col("Description", "内容", 240),
                Ui.col("DueDate", "支払期日", 90),
                Ui.moneyCol("Amount", "債務額"),
                Ui.moneyCol("PaidAmount", "支払済"),
                Ui.moneyCol("Remaining", "残額"),
                Ui.col("Status", "状態", 80),
                Ui.col("Bank", "振込先", 180));

        card.add(payables);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var createBtn = Ui.primaryButton("選択分の支払データを作成", 190);
        createBtn.addActionListener(e -> createPayment());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportGrid(payables, "未払一覧"));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(createBtn, csvBtn);
        bottom.add(flow);

        page.add(card);
        page.add(bottom);
        page.add(filter);
        return page;
    }

    /*================================================================
     * 支払タブ
     *==============================================================*/

    private WPanel buildPaymentTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var filter = new WPanel().dock(Dock.TOP).height(54).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("支払日"), x, 12); x += 52;
        payFrom.setValue(LocalDate.now().plusMonths(-6));
        Win.add(filter, payFrom, x, 8); x += 138;
        Win.add(filter, Ui.value("〜"), x, 12); x += 22;
        payTo.setValue(LocalDate.now().plusMonths(1));
        Win.add(filter, payTo, x, 8); x += 146;

        var search = Ui.primaryButton("表示", 80);
        Win.add(filter, search, x, 7);
        search.addActionListener(e -> loadPayments());

        var split = G1bLayoutFit.verticalSplit(260, 120);
        Win.dock(split, Dock.FILL);
        split.setBorder(BorderFactory.createEmptyBorder());
        split.setDividerSize(8);
        split.setBackground(Ui.Surface);
        split.setContinuousLayout(true);

        var listCard = Ui.card("支払データ");
        listCard.dock(Dock.FILL);
        payments.columns.addRange(
                Ui.col("PaymentNo", "支払番号", 130),
                Ui.col("PaymentDate", "支払日", 90),
                Ui.col("Account", "出金元", 150),
                Ui.moneyCol("TotalAmount", "支払金額", 130),
                Ui.col("Status", "状態", 80),
                Ui.col("JournalNo", "仕訳番号", 140),
                Ui.col("FbFile", "全銀データ", 220),
                Ui.col("Remarks", "備考", 200),
                Ui.col("CreatedBy", "作成者", 100));
        payments.onSelectionChanged(this::showPaymentDetail);
        listCard.add(payments);

        var detailCard = Ui.card("支払明細");
        detailCard.dock(Dock.FILL);
        paymentDetail.columns.addRange(
                Ui.col("LineNo", "No", 40, true),
                Ui.col("PayableNo", "債務番号", 130),
                Ui.col("Payee", "支払先", 160),
                Ui.col("Description", "内容", 280),
                Ui.moneyCol("Amount", "支払額", 130),
                Ui.col("Bank", "振込先", 220));
        detailCard.add(paymentDetail);

        var p1 = new WPanel().back(Ui.Surface);
        p1.add(listCard);
        var p2 = new WPanel().back(Ui.Surface);
        p2.add(detailCard);
        split.setTopComponent(p1);
        split.setBottomComponent(p2);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var confirmBtn = Ui.primaryButton("支払を確定 (仕訳作成)", 170);
        confirmBtn.addActionListener(e -> confirmPayment());

        var fbBtn = Ui.normalButton("全銀データ出力", 130);
        fbBtn.addActionListener(e -> exportZengin());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> deletePayment());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(confirmBtn, fbBtn, deleteBtn);
        bottom.add(flow);

        page.add(split);
        page.add(bottom);
        page.add(filter);
        return page;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        loadPayables();
        loadPayments();
    }

    private void loadPayables() {
        var due = useDueFilter.isSelected() ? dueTo.getValue() : null;

        payableRows = switch (payableStatus.getSelectedIndex()) {
            case 1 -> session.payment.listPayables(null, due);
            case 2 -> session.payment.listPayables(Codes.PayablePaid, due);
            case 3 -> session.payment.listPayables(Codes.PayableCanceled, due);
            default -> session.payment.listOpenPayables(due);
        };

        payables.rows.clear();
        for (var p : payableRows) {
            var bank = p.hasBankAccount()
                    ? p.bankCode + "-" + p.branchCode + " " + switch (p.bankAccountType) {
                        case "1" -> "普通";
                        case "2" -> "当座";
                        default -> "";
                    } + " " + p.bankAccountNo
                    : "(未登録)";

            var i = payables.rows.add(
                    p.payableNo, p.payeeName == null ? "" : p.payeeName, Codes.PayeeEmployee.equals(p.payeeType) ? "従業員" : "取引先",
                    p.sourceNo != null ? p.sourceNo : p.sourceType, p.description == null ? "" : p.description,
                    Fmt.d(p.dueDate, "yyyy/MM/dd"),
                    p.amount, p.paidAmount, p.remainingAmount(), p.statusName(), bank);
            payables.rows.get(i).tag = p.payableId;

            if (p.isOverdue()) payables.rows.get(i).cells("DueDate").style().foreColor = Ui.Danger;
            if (!p.hasBankAccount() && Codes.PayableOpen.equals(p.status))
                payables.rows.get(i).cells("Bank").style().foreColor = Ui.Warning;
        }

        var open = payableRows.stream().filter(p -> Codes.PayableOpen.equals(p.status) || Codes.PayablePartial.equals(p.status)).toList();
        payableSummary.setText(payableRows.size() + " 件   未払残高 " + Fmt.n0(Dec.sum(open, Payable::remainingAmount)) + " 円   "
                + "期日超過 " + open.stream().filter(Payable::isOverdue).count() + " 件");
        fitPayableFilter.run();
    }

    private void loadPayments() {
        paymentRows = session.payment.listPayments(payFrom.getValue(), payTo.getValue());

        payments.rows.clear();
        for (var p : paymentRows) {
            var i = payments.rows.add(
                    p.paymentNo, Fmt.d(p.paymentDate, "yyyy/MM/dd"),
                    p.payFromAccount + " " + (p.payFromAccountName == null ? "" : p.payFromAccountName), p.totalAmount, p.statusName(),
                    p.journalNo == null ? "" : p.journalNo, p.fbFileName == null ? "" : p.fbFileName,
                    p.remarks == null ? "" : p.remarks, p.createdByName == null ? "" : p.createdByName);
            payments.rows.get(i).tag = p.paymentId;

            payments.rows.get(i).cells("Status").style().foreColor = switch (p.status) {
                case Codes.PaymentConfirmed -> Ui.Accent;
                case Codes.PaymentCanceled -> Ui.Danger;
                default -> Ui.Warning;
            };
        }

        showPaymentDetail();
    }

    private Payment selectedPayment() {
        if (!(payments.currentTag() instanceof Integer id)) return null;
        return paymentRows.stream().filter(p -> p.paymentId == id).findFirst().orElse(null);
    }

    private void showPaymentDetail() {
        paymentDetail.rows.clear();
        var sel = selectedPayment();
        if (sel == null) return;

        try {
            var full = session.payment.getPayment(sel.paymentId);
            if (full == null) return;

            for (var d : full.details) {
                var p = d.payable;
                var bank = p != null && p.hasBankAccount()
                        ? p.bankCode + "-" + p.branchCode + " " + p.bankAccountNo + " " + p.bankAccountKana
                        : "(未登録)";

                paymentDetail.rows.add(d.lineNo, p == null || p.payableNo == null ? "" : p.payableNo,
                        p == null || p.payeeName == null ? "" : p.payeeName,
                        p == null || p.description == null ? "" : p.description, d.amount, bank);
            }
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void createPayment() {
        var ids = new ArrayList<Integer>();
        for (var r : payables.selectedRows()) if (r.tag instanceof Integer i) ids.add(i);
        if (ids.isEmpty()) {
            Ui.warn(this, "支払対象の債務を選択してください。(Ctrl キーで複数選択できます)");
            return;
        }

        var targets = new ArrayList<>(payableRows.stream().filter(p -> ids.contains(p.payableId)).toList());
        var invalid = targets.stream().filter(p -> Codes.PayablePaid.equals(p.status) || Codes.PayableCanceled.equals(p.status)).toList();
        if (!invalid.isEmpty()) {
            Ui.warn(this, "支払済み・取消済みの債務が含まれています。\n"
                    + String.join("\n", invalid.stream().map(p -> "・" + p.payableNo + " " + (p.payeeName == null ? "" : p.payeeName)).toList()));
            return;
        }

        var dlg = new PaymentCreateForm(session, targets);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        createPaymentWith(ids, dlg.paymentDate(), dlg.payFromAccount(), dlg.remarks());
    }

    /** 支払データ作成ダイアログで OK を押した後の処理 (テストからも呼ぶ)。 */
    public void createPaymentWith(List<Integer> ids, LocalDate paymentDate, String payFromAccount, String remarks) {
        var paymentId = new int[] {0};
        if (!tryRun(() -> paymentId[0] = session.payment.createPayment(
                session.currentUser(), paymentDate, payFromAccount, ids, remarks))) return;

        Ui.info(this, "支払データを作成しました。\n「支払データ」タブで内容を確認し、全銀データ出力と確定を行ってください。");

        reloadData();
        tabs.setSelectedIndex(1);

        for (var row : payments.rows) {
            if (row.tag instanceof Integer id && id == paymentId[0]) {
                payments.setCurrentCell(row.cells(0));
                break;
            }
        }
    }

    /** 「支払を確定」(テストからも呼ぶ)。 */
    public void confirmPayment() {
        var sel = selectedPayment();
        if (sel == null) {
            Ui.warn(this, "対象の支払データを選択してください。");
            return;
        }

        if (!Codes.PaymentDraft.equals(sel.status)) {
            Ui.warn(this, "作成中の支払データのみ確定できます。");
            return;
        }

        if (!Ui.confirm(this,
                sel.paymentNo + "  " + Fmt.d(sel.paymentDate, "yyyy/MM/dd") + "  " + Fmt.n0(sel.totalAmount) + " 円\n\n"
                        + "支払を確定します。次の処理が行われます。\n"
                        + "・支払仕訳 (借) 未払金 / (貸) 預金 を作成して転記\n"
                        + "・対象の債務を消込\n"
                        + "・経費精算から発生した債務は申請を「支払済」に更新\n\n"
                        + "よろしいですか?", "支払確定")) return;

        if (!tryRun(() -> session.payment.confirmPayment(session.currentUser(), sel.paymentId))) return;

        Ui.info(this, "支払を確定しました。支払仕訳を作成・転記しました。");
        reloadData();
    }

    /** 「全銀データ出力」(テストからも呼ぶ)。 */
    public void exportZengin() {
        var sel = selectedPayment();
        if (sel == null) {
            Ui.warn(this, "対象の支払データを選択してください。");
            return;
        }

        var result = new PaymentService.ZenginExportResult[] {
                new PaymentService.ZenginExportResult("", 0, BigDecimal.ZERO, new ArrayList<>())};

        if (!tryRun(() -> result[0] = session.payment.exportZengin(
                session.currentUser(), sel.paymentId, session.settings.exportFolder, session.config()))) return;

        var message = "全銀フォーマット (総合振込) を出力しました。\n\n"
                + result[0].filePath() + "\n\n件数 " + result[0].count() + " 件   合計 " + Fmt.n0(result[0].total()) + " 円";

        if (!result[0].warnings().isEmpty())
            message += "\n\n次の明細は除外されました。\n" + String.join("\n", result[0].warnings());

        Ui.info(this, message);
        loadPayments();
    }

    private void deletePayment() {
        var sel = selectedPayment();
        if (sel == null) {
            Ui.warn(this, "対象の支払データを選択してください。");
            return;
        }

        if (!Ui.confirm(this, sel.paymentNo + " を削除しますか?")) return;

        if (tryRun(() -> session.payment.deletePayment(session.currentUser(), sel.paymentId)))
            reloadData();
    }

    private void exportGrid(DataGridView grid, String name) {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する内容がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                name + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView payablesGrid() {
        return payables;
    }

    public DataGridView paymentsGrid() {
        return payments;
    }

    public DataGridView paymentDetailGrid() {
        return paymentDetail;
    }

    public JTabbedPane tabs() {
        return tabs;
    }

    public ComboBox payableStatusCombo() {
        return payableStatus;
    }
}
