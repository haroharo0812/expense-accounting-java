package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.EvidencePanel;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextArea;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.EvidenceSource;
import kikan.core.models.GeneralRequest;
import kikan.core.models.RequestType;
import kikan.core.services.ApprovalRouteBuilder;

import javax.swing.JButton;
import javax.swing.JLabel;
import java.awt.Color;
import java.util.Comparator;

/** 汎用申請の詳細表示。承認者はここから承認・差戻し・却下を行う。 */
public final class GeneralRequestDetailForm extends FormBase {
    private final Session session;
    private final int requestId;

    private GeneralRequest request;
    private RequestType type;

    private final JLabel title = Ui.heading("");
    private final JLabel statusBadge = new JLabel("", JLabel.CENTER);
    private final JLabel info = Ui.label("", Ui.FontBase, Ui.TextMain);

    private final DataGridView values = Ui.grid();
    private final TextArea body = new TextArea();
    private final DataGridView procurement = Ui.grid();
    private final DataGridView tasks = Ui.grid();
    private final DataGridView history = Ui.grid();
    private final EvidencePanel evidence;

    private final JButton approve;
    private final JButton returnButton;
    private final JButton reject;

    public GeneralRequestDetailForm(Session session, int requestId) {
        this.session = session;
        this.requestId = requestId;
        evidence = new EvidencePanel(session, EvidenceSource.GeneralRequest);
        evidence.readOnlyMode = true;

        setText("申請の詳細");
        font(Ui.FontBase);
        backColor(Ui.Surface);
        minimumSize(1060, 720);
        clientSize(1140, 780);
        padding(16, 12, 16, 12);

        statusBadge.setFont(Ui.FontBold);
        statusBadge.setForeground(Color.WHITE);
        statusBadge.setOpaque(true);
        info.setVerticalAlignment(JLabel.TOP);
        body.setReadOnly(true);
        body.area().setBackground(Color.WHITE);
        body.setFont(Ui.FontBase);
        Win.dock(body, Dock.FILL);

        approve = Ui.primaryButton("承認する", 110);
        approve.addActionListener(e -> act("APPROVE"));
        returnButton = Ui.normalButton("差戻し", 90);
        returnButton.addActionListener(e -> act("RETURN"));
        reject = Ui.dangerButton("却下", 90);
        reject.addActionListener(e -> act("REJECT"));

        buildLayout();
        reload();
    }

    private void buildLayout() {
        var head = new WPanel().dock(Dock.TOP).height(104).back(Color.WHITE).padding(14, 12, 14, 8).border(Ui.Border);

        Win.add(head, title, 14, 12);
        Win.add(head, statusBadge, 14, 46, 110, 26);
        Win.add(head, info, 136, 44, 900, 44);

        /*--- 左 : 入力項目と本文 ---*/
        var left = new WPanel().dock(Dock.FILL).back(Ui.Surface).padding(0, 10, 0, 0);

        var valueCard = Ui.card("入力項目");
        valueCard.dock(Dock.FILL);
        values.columns.addRange(
                Ui.col("Field", "項目", 180),
                Ui.col("Value", "内容", 460));
        valueCard.add(values);

        var bodyCard = Ui.card("本文");
        bodyCard.dock(Dock.BOTTOM).height(116);
        bodyCard.add(body);

        var procCard = Ui.card("この申請に紐づく見積・発注");
        procCard.dock(Dock.BOTTOM).height(202);
        procurement.columns.addRange(
                Ui.col("Kind", "区分", 58),
                Ui.col("No", "番号", 132),
                Ui.col("Partner", "取引先", 150),
                Ui.moneyCol("Amount", "税込金額", 100),
                Ui.col("Date", "日付", 86),
                Ui.col("Status", "状態", 72),
                Ui.col("Note", "備考", 204));
        procCard.add(procurement);

        left.add(valueCard);
        left.add(new WPanel().dock(Dock.BOTTOM).height(10).back(Ui.Surface));
        left.add(procCard);
        left.add(new WPanel().dock(Dock.BOTTOM).height(10).back(Ui.Surface));
        left.add(bodyCard);

        /*--- 右 : 承認ルート・履歴・証憑 ---*/
        var side = new WPanel().dock(Dock.RIGHT).width(430).back(Ui.Surface).padding(10, 10, 0, 0);

        var taskCard = Ui.card("承認ルート");
        // C# は 210 / 230 で、最小の大きさでは処理履歴のカードが見えなくなっていた
        taskCard.dock(Dock.TOP).height(170);
        tasks.columns.addRange(
                Ui.col("StepNo", "段階", 44, true),
                Ui.col("StepName", "承認ステップ", 120),
                Ui.col("Approver", "承認者", 120),
                Ui.col("Status", "状態", 80));
        taskCard.add(tasks);

        var evidenceCard = Ui.card("証憑・添付資料");
        evidenceCard.dock(Dock.TOP).height(196);
        evidenceCard.add(evidence);

        var histCard = Ui.card("処理履歴");
        histCard.dock(Dock.FILL);
        history.columns.addRange(
                Ui.col("ActedAt", "日時", 130),
                Ui.col("Action", "操作", 70),
                Ui.col("Actor", "実施者", 90),
                Ui.col("Comment", "コメント", 260));
        histCard.add(history);

        side.add(histCard);
        side.add(new WPanel().dock(Dock.TOP).height(10).back(Ui.Surface));
        side.add(evidenceCard);
        side.add(new WPanel().dock(Dock.TOP).height(10).back(Ui.Surface));
        side.add(taskCard);

        var center = new WPanel().dock(Dock.FILL).back(Ui.Surface);
        center.add(left);
        center.add(side);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);
        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(returnButton, reject, approve, close);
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
            request = session.general.get(requestId);
            if (request != null) type = session.general.getType(request.requestTypeCode);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        if (request == null || type == null) {
            Ui.warn(this, "対象の申請が見つかりません。");
            close();
            return;
        }

        var r = request;
        setText("申請の詳細 - " + r.requestNo);
        title.setText(r.requestNo + "   " + type.typeName + "   " + r.title);

        statusBadge.setText(r.statusName());
        statusBadge.setBackground(switch (r.status) {
            case Codes.ReqReturned -> Ui.Warning;
            case Codes.ReqRejected, Codes.ReqCanceled -> Ui.Danger;
            case Codes.ReqApproved -> Ui.Accent;
            case Codes.ReqPending -> Ui.Primary;
            default -> Ui.TextSub;
        });

        info.setText(ExpenseLineForm.preHtml(
                "申請者 : " + nz(r.applicantName) + " (" + nz(r.deptName) + ")     申請日 : " + Fmt.d(r.requestDate, "yyyy/MM/dd") +
                (type.hasAmount ? "     " + type.amountCaption() + " : " + Fmt.n0(r.amount) + " 円" : "") + "\r\n" +
                "申請日時 : " + Fmt.d(r.submittedAt, "yyyy/MM/dd HH:mm") + "     完了日時 : " + (r.completedAt == null ? "-" : Fmt.d(r.completedAt, "yyyy/MM/dd HH:mm")) + "     " +
                "備考 : " + nz(r.remarks)));

        values.rows.clear();
        for (var f : type.fields.stream().sorted(Comparator.comparingInt(x -> x.displayOrder)).toList()) {
            var v = r.values.get(f.fieldNo);
            var i = values.rows.add(f.fieldName, v != null ? v : "");
            if (f.isRequired) values.rows.get(i).cells("Field").style().font = Ui.FontBold;
        }
        values.refresh();

        body.setText(r.body != null ? r.body : "");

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

        history.rows.clear();
        for (var h : session.general.getHistory(r.requestId))
            history.rows.add(Fmt.d(h.actedAt, "yyyy/MM/dd HH:mm"), h.actionName(), nz(h.actorName), nz(h.comment));

        evidence.bind(r.requestId);
        loadProcurement(r.requestId);

        updateButtons();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /** この申請に紐づく見積と発注をまとめて表示する。 */
    private void loadProcurement(int requestId) {
        procurement.rows.clear();

        for (var q : session.quotation.listByRequest(requestId)) {
            var i = procurement.rows.add("見積", q.quotationNo, nz(q.partnerName), q.amount,
                    Fmt.d(q.quotationDate, "yyyy/MM/dd"), q.statusName(),
                    q.decisionReason != null ? q.decisionReason : q.validUntilText());
            if (q.isAdopted()) {
                procurement.rows.get(i).defaultCellStyle.font = Ui.FontBold;
                procurement.rows.get(i).cells("Status").style().foreColor = Ui.Accent;
            }
        }

        for (var o : session.order.listByRequest(requestId)) {
            var i = procurement.rows.add("発注", o.orderNo, nz(o.partnerName), o.amount,
                    Fmt.d(o.orderDate, "yyyy/MM/dd"), o.statusName(),
                    o.receivedDate != null ? "検収 " + Fmt.d(o.receivedDate, "yyyy/MM/dd") + "  仕訳 " + nz(o.journalNo) : nz(o.remarks));
            procurement.rows.get(i).cells("Kind").style().foreColor = Ui.Primary;
            procurement.rows.get(i).cells("Status").style().foreColor = switch (o.status) {
                case Codes.PoReceived -> Ui.Accent;
                case Codes.PoOrdered -> Ui.Warning;
                case Codes.PoCanceled -> Ui.TextSub;
                default -> Ui.TextMain;
            };
        }
        procurement.refresh();
    }

    private void updateButtons() {
        var r = request;
        var user = session.currentUser();

        var canApprove = Codes.ReqPending.equals(r.status)
                && r.applicantUserId != user.userId
                && r.tasks.stream().anyMatch(t -> t.stepNo == r.currentStepNo
                        && Codes.TaskWaiting.equals(t.status)
                        && ApprovalRouteBuilder.canAct(user, t.approverType, t.approverRole, t.approverUserId));

        approve.setVisible(canApprove);
        returnButton.setVisible(canApprove);
        reject.setVisible(canApprove);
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
                message = r.requestNo + " " + r.title + "\n\nこの申請を承認します。";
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
                    case "APPROVE" -> session.general.approve(session.currentUser(), r.requestId, comment);
                    case "RETURN" -> session.general.returnRequest(session.currentUser(), r.requestId, comment);
                    default -> session.general.reject(session.currentUser(), r.requestId, comment);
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

    /*--- テスト用 ---*/

    public GeneralRequest request() {
        return request;
    }

    public boolean canApproveVisible() {
        return approve.isVisible();
    }

    public DataGridView valuesGrid() {
        return values;
    }

    public DataGridView historyGrid() {
        return history;
    }
}
