package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.EvidencePanel;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.EvidenceSource;
import kikan.core.models.ExpenseLine;
import kikan.core.models.ExpenseRequest;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Desktop;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

/** 経費申請の詳細表示。承認者はここから承認・差戻し・却下を行う。 */
public final class ExpenseDetailForm extends FormBase {
    private final Session session;
    private final int requestId;

    private ExpenseRequest request;

    private final JLabel title = Ui.heading("");
    private final JLabel info = Ui.label("", Ui.FontBase, Ui.TextMain);
    private final JLabel statusBadge = new JLabel("", JLabel.CENTER);

    private final DataGridView lines = Ui.grid();
    private final DataGridView tasks = Ui.grid();
    private final DataGridView history = Ui.grid();
    private final EvidencePanel evidence;
    private final JLabel totals = new JLabel();

    private final JButton approve;
    private final JButton returnButton;
    private final JButton reject;
    private final JButton journalize;
    private final JButton receipt;

    public ExpenseDetailForm(Session session, int requestId) {
        this.session = session;
        this.requestId = requestId;
        evidence = new EvidencePanel(session, EvidenceSource.ExpenseRequest);
        evidence.readOnlyMode = true;

        setText("経費申請の詳細");
        font(Ui.FontBase);
        backColor(Ui.Surface);
        minimumSize(1060, 720);
        clientSize(1100, 760);
        padding(16, 12, 16, 12);

        info.setVerticalAlignment(JLabel.TOP);
        statusBadge.setFont(Ui.FontBold);
        statusBadge.setForeground(Color.WHITE);
        statusBadge.setOpaque(true);
        totals.setFont(Ui.FontBase);
        totals.setForeground(Ui.PrimaryDark);
        totals.setBackground(Ui.PrimaryLight);
        totals.setOpaque(true);
        totals.setBorder(BorderFactory.createEmptyBorder(10, 12, 8, 12));
        totals.setVerticalAlignment(JLabel.TOP);
        Win.dock(totals, Dock.BOTTOM);
        Win.height(totals, 40);

        approve = Ui.primaryButton("承認する", 110);
        approve.addActionListener(e -> act("APPROVE"));
        returnButton = Ui.normalButton("差戻し", 90);
        returnButton.addActionListener(e -> act("RETURN"));
        reject = Ui.dangerButton("却下", 90);
        reject.addActionListener(e -> act("REJECT"));
        journalize = Ui.primaryButton("仕訳を起票", 110);
        journalize.addActionListener(e -> journalize());
        receipt = Ui.normalButton("領収書を開く", 110);
        receipt.addActionListener(e -> openReceipt());

        buildLayout();
        reload();
    }

    private void buildLayout() {
        /*--- ヘッダ ---*/
        var head = new WPanel().dock(Dock.TOP).height(120).back(Color.WHITE).padding(14, 12, 14, 8).border(Ui.Border);

        Win.add(head, title, 14, 12);
        Win.add(head, statusBadge, 14, 46, 120, 26);
        Win.add(head, info, 146, 44, 900, 62);

        /*--- 明細 ---*/
        var lineCard = Ui.card("経費明細");
        lineCard.dock(Dock.FILL);

        lines.columns.addRange(
                Ui.col("LineNo", "No", 40, true),
                Ui.col("ExpenseDate", "発生日", 90),
                Ui.col("Category", "費目", 120),
                Ui.col("Account", "勘定科目", 130),
                Ui.col("Dept", "部門", 80),
                Ui.col("Partner", "取引先", 120),
                Ui.col("Description", "摘要", 200),
                Ui.col("Attendees", "参加者", 140),
                Ui.moneyCol("Amount", "税込金額"),
                Ui.moneyCol("TaxAmount", "消費税", 80),
                Ui.moneyCol("Charge", "費用計上額"),
                Ui.col("Receipt", "領収書", 60),
                Ui.col("Invoice", "適格", 50));
        lineCard.add(lines);
        lineCard.add(totals);

        /*--- 承認状況・履歴 ---*/
        var side = new WPanel().dock(Dock.RIGHT).width(460).back(Ui.Surface).padding(10, 10, 0, 0);

        var taskCard = Ui.card("承認ルート");
        // C# は 240 / 220 で、最小の大きさでは処理履歴のカードが見えなくなっていた
        taskCard.dock(Dock.TOP).height(170);
        tasks.columns.addRange(
                Ui.col("StepNo", "段階", 44, true),
                Ui.col("StepName", "承認ステップ", 110),
                Ui.col("Approver", "承認者", 110),
                Ui.col("Status", "状態", 80));
        taskCard.add(tasks);

        var evidenceCard = Ui.card("証憑");
        evidenceCard.dock(Dock.TOP).height(196);
        evidenceCard.add(evidence);

        var histCard = Ui.card("処理履歴");
        histCard.dock(Dock.FILL);
        history.columns.addRange(
                Ui.col("ActedAt", "日時", 130),
                Ui.col("Action", "操作", 80),
                Ui.col("Actor", "実施者", 90),
                Ui.col("Comment", "コメント", 240));
        histCard.add(history);

        side.add(histCard);
        side.add(new WPanel().dock(Dock.TOP).height(10).back(Ui.Surface));
        side.add(evidenceCard);
        side.add(new WPanel().dock(Dock.TOP).height(10).back(Ui.Surface));
        side.add(taskCard);

        var center = new WPanel().dock(Dock.FILL).back(Ui.Surface).padding(0, 10, 0, 0);
        center.add(lineCard);
        center.add(side);

        /*--- ボタン ---*/
        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface).direction(FlowPanel.Direction.LEFT_TO_RIGHT);
        flow.addAll(receipt, journalize, returnButton, reject, approve, close);
        bottom.add(flow);

        add(center);
        add(bottom);
        add(head);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void reload() {
        try {
            request = session.expense.get(requestId);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        if (request == null) {
            Ui.warn(this, "対象の申請が見つかりません。");
            close();
            return;
        }

        var r = request;
        setText("経費申請の詳細 - " + r.requestNo);
        title.setText(r.requestNo + "   " + r.title);

        statusBadge.setText(r.statusName());
        statusBadge.setBackground(switch (r.status) {
            case Codes.ReqReturned -> Ui.Warning;
            case Codes.ReqRejected, Codes.ReqCanceled -> Ui.Danger;
            case Codes.ReqPaid, Codes.ReqJournalized -> Ui.Accent;
            case Codes.ReqPending -> Ui.Primary;
            default -> Ui.TextSub;
        });

        var diff = r.advanceDifference();
        var advance = Codes.PayAdvance.equals(r.paymentMethod)
                ? "    仮払金額 " + Fmt.n0(r.advanceAmount) + " 円 (" + (diff.signum() >= 0 ? "追加支給 " + Fmt.n0(diff) + " 円" : "返金 " + Fmt.n0(diff.negate()) + " 円") + ")"
                : "";

        info.setText(ExpenseLineForm.preHtml(
                "申請者 : " + nz(r.applicantName) + " (" + nz(r.deptName) + ")     申請日 : " + Fmt.d(r.requestDate, "yyyy/MM/dd") + "     " +
                "支払方法 : " + r.paymentMethodName() + (r.partnerName == null ? "" : " / " + r.partnerName) + advance + "\r\n" +
                "申請日時 : " + Fmt.d(r.submittedAt, "yyyy/MM/dd HH:mm") + "     完了日時 : " + (r.completedAt == null ? "-" : Fmt.d(r.completedAt, "yyyy/MM/dd HH:mm")) + "     " +
                "仕訳 : " + (r.journalNo != null ? r.journalNo : "未起票") + "\r\n" +
                "備考 : " + nz(r.remarks)));

        /*--- 明細 ---*/
        lines.rows.clear();
        for (var l : r.lines) {
            var i = lines.rows.add(
                    l.lineNo, Fmt.d(l.expenseDate, "yyyy/MM/dd"), nz(l.categoryName),
                    l.accountCode + " " + nz(l.accountName), nz(l.deptName), nz(l.partnerName),
                    l.description, nz(l.attendees), l.amount, l.taxAmount, l.expenseChargeAmount(),
                    l.hasReceipt ? "あり" : "なし", l.hasInvoiceReg ? "○" : "−");
            lines.rows.get(i).tag = l;

            if (!l.hasReceipt) lines.rows.get(i).cells("Receipt").style().foreColor = Ui.Warning;
            if (l.nonDeductibleTax.signum() > 0) lines.rows.get(i).cells("Invoice").style().foreColor = Ui.Warning;
        }
        lines.refresh();

        var nonDeductible = Dec.sum(r.lines, l -> l.nonDeductibleTax);
        // C# 版の不具合を修正: 1 行に並べていたため、画面が最小の大きさのとき控除対象外消費税が切れていた。2 行に分ける。
        totals.setText(ExpenseLineForm.preHtml(
                "税込合計 " + Fmt.n0(r.totalAmount) + " 円    費用計上額 " + Fmt.n0(r.totalNet) + " 円    控除対象消費税 " + Fmt.n0(r.totalTax) + " 円" +
                (nonDeductible.signum() > 0 ? "\r\n控除対象外消費税 " + Fmt.n0(nonDeductible) + " 円 (費用算入)" : "")));
        Win.height(totals, nonDeductible.signum() > 0 ? 58 : 40);

        /*--- 承認ルート ---*/
        tasks.rows.clear();
        for (var t : r.tasks) {
            var i = tasks.rows.add(t.stepNo, t.stepName, t.actedByName != null ? t.actedByName : t.approverDisplay(), t.statusName());
            boolean current = Codes.TaskWaiting.equals(t.status) && t.stepNo == r.currentStepNo;
            tasks.rows.get(i).defaultCellStyle.foreColor = switch (t.status) {
                case Codes.TaskApproved -> Ui.Accent;
                case Codes.TaskRejected -> Ui.Danger;
                case Codes.TaskReturned -> Ui.Warning;
                default -> current ? Ui.Primary : Ui.TextSub;
            };
            if (current)
                tasks.rows.get(i).defaultCellStyle.font = Ui.FontBold;
        }
        tasks.refresh();

        /*--- 履歴 ---*/
        history.rows.clear();
        for (var h : session.expense.getHistory(r.requestId))
            history.rows.add(Fmt.d(h.actedAt, "yyyy/MM/dd HH:mm"), h.actionName(), nz(h.actorName), nz(h.comment));

        evidence.bind(r.requestId);

        updateButtons();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private void updateButtons() {
        var r = request;
        var user = session.currentUser();

        var canApprove = Codes.ReqPending.equals(r.status)
                && r.applicantUserId != user.userId
                && r.tasks.stream().anyMatch(t -> t.stepNo == r.currentStepNo
                        && Codes.TaskWaiting.equals(t.status)
                        && (user.isAdmin()
                            || Objects.equals(t.approverUserId, user.userId)
                            || (Codes.ApproverRole.equals(t.approverType) && Objects.equals(t.approverRole, user.roleCode))));

        approve.setVisible(canApprove);
        returnButton.setVisible(canApprove);
        reject.setVisible(canApprove);

        journalize.setVisible(user.isAccountingStaff() && Codes.ReqApproved.equals(r.status));
        receipt.setEnabled(r.lines.stream().anyMatch(l -> l.receiptFileName != null && !l.receiptFileName.isEmpty()));
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void act(String action) {
        var r = request;

        String dlgTitle;
        String message;
        boolean required;
        String okText;
        switch (action) {
            case "APPROVE" -> {
                dlgTitle = "申請の承認";
                message = r.requestNo + " " + r.title + "\n合計 " + Fmt.n0(r.totalAmount) + " 円\n\nこの申請を承認します。";
                required = false;
                okText = "承認する";
            }
            case "RETURN" -> {
                dlgTitle = "申請の差戻し";
                message = r.requestNo + " " + r.title + "\n\n申請者が修正できる状態に戻します。理由を入力してください。";
                required = true;
                okText = "差戻す";
            }
            default -> {
                dlgTitle = "申請の却下";
                message = r.requestNo + " " + r.title + "\n\n却下するとワークフローは終了します。理由を入力してください。";
                required = true;
                okText = "却下する";
            }
        }

        var dlg = new CommentForm(dlgTitle, message, required, okText);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        doAct(action, dlg.comment());
    }

    /** 承認・差戻し・却下の実行 (コメント入力の後)。テストからも呼ぶ。 */
    public void doAct(String action, String comment) {
        var r = request;
        try {
            Ui.busy(this, () -> {
                switch (action) {
                    case "APPROVE" -> session.expense.approve(session.currentUser(), r.requestId, comment);
                    case "RETURN" -> session.expense.returnRequest(session.currentUser(), r.requestId, comment);
                    default -> session.expense.reject(session.currentUser(), r.requestId, comment);
                }
            });
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        Ui.info(this, switch (action) {
            case "APPROVE" -> "承認しました。";
            case "RETURN" -> "差戻しました。";
            default -> "却下しました。";
        });

        reload();
    }

    private void journalize() {
        var r = request;

        var preview = new JournalPreviewForm(session, r.requestId);
        if (preview.showDialog(this) != DialogResult.OK) return;

        try {
            Ui.busy(this, () -> session.expenseJournal.journalize(session.currentUser(), r.requestId, preview.journalDate()));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        Ui.info(this, "仕訳を起票しました。仕訳一覧から内容を確認して転記してください。");
        reload();
    }

    private void openReceipt() {
        var line = lines.currentTag() instanceof ExpenseLine l ? l
                : request.lines.stream().filter(x -> x.receiptFileName != null && !x.receiptFileName.isEmpty()).findFirst().orElse(null);

        if (line == null || line.receiptFileName == null || line.receiptFileName.isEmpty()) {
            Ui.warn(this, "この明細には領収書ファイルが登録されていません。");
            return;
        }

        var path = Path.of(session.settings.receiptFolder, line.receiptFileName).toString();
        if (!Files.isRegularFile(Path.of(path))) {
            Ui.warn(this, "領収書ファイルが見つかりません。\n" + path);
            return;
        }

        try {
            Desktop.getDesktop().open(new File(path));
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    public ExpenseRequest request() {
        return request;
    }

    /** 承認・差戻し・却下のボタンが出ているか。 */
    public boolean canApproveVisible() {
        return approve.isVisible();
    }

    public boolean journalizeVisible() {
        return journalize.isVisible();
    }

    public DataGridView historyGrid() {
        return history;
    }

    public DataGridView tasksGrid() {
        return tasks;
    }
}
