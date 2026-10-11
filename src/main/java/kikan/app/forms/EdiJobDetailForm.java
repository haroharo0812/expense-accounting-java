package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiJobLog;

import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;

/** EDI 実行ログの詳細。取り込んだファイル・明細のエラー・失敗通知を確認する。 */
public final class EdiJobDetailForm extends FormBase {
    private final Session session;
    private final int jobLogId;

    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextMain);
    private final JLabel statusBadge = Ui.label("", Ui.FontBold, Color.WHITE);

    final DataGridView files = Ui.grid();
    final DataGridView errors = Ui.grid();
    final DataGridView notifications = Ui.grid();

    private EdiJobLog job;

    public EdiJobDetailForm(Session session, int jobLogId) {
        this.session = session;
        this.jobLogId = jobLogId;

        setText("EDI 実行ログの詳細");
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(1060, 720);
        minimumSize(900, 640);
        padding(14, 12, 14, 12);

        Win.size(summary, 900, 60);
        summary.setVerticalAlignment(SwingConstants.TOP);
        Win.size(statusBadge, 110, 26);
        statusBadge.setHorizontalAlignment(SwingConstants.CENTER);
        statusBadge.setOpaque(true);

        buildLayout();
        reload();
    }

    private void buildLayout() {
        var head = new WPanel().dock(Dock.TOP).height(104).back(Color.WHITE).padding(14, 12, 14, 8).border(Ui.Border);
        Win.add(head, statusBadge, 14, 14);
        Win.add(head, summary, 136, 12);

        /*--- 中央 : ファイル / エラー ---*/
        var center = new WPanel().dock(Dock.FILL).back(Ui.Surface).padding(0, 10, 0, 0);

        var errorCard = Ui.card("明細のエラー");
        Win.dock(errorCard, Dock.FILL);
        errors.columns.addRange(
                Ui.col("File", "ファイル", 200),
                Ui.col("Line", "行", 60, true),
                Ui.col("Field", "項目", 150),
                Ui.col("Message", "内容", 340),
                Ui.col("Raw", "元の行", 300));
        errorCard.add(errors);

        var fileCard = Ui.card("取り込んだファイル");
        Win.dock(fileCard, Dock.TOP);
        Win.height(fileCard, 190);
        files.columns.addRange(
                Ui.col("Name", "ファイル名", 240),
                Ui.col("Status", "結果", 80),
                Ui.col("Records", "行数", 70, true),
                Ui.col("Success", "取込", 70, true),
                Ui.col("Errors", "エラー", 70, true),
                Ui.col("Archived", "処理後の場所", 300),
                Ui.col("Message", "メッセージ", 260));
        fileCard.add(files);

        var notifyCard = Ui.card("失敗通知");
        Win.dock(notifyCard, Dock.BOTTOM);
        Win.height(notifyCard, 160);
        notifications.columns.addRange(
                Ui.col("To", "宛先", 260),
                Ui.col("Subject", "件名", 340),
                Ui.col("Status", "状態", 90),
                Ui.col("SentAt", "送信日時", 130),
                Ui.col("Error", "エラー", 300));
        notifyCard.add(notifications);

        center.add(errorCard);
        center.add(new WPanel().dock(Dock.TOP).height(10).back(Ui.Surface));
        center.add(fileCard);
        center.add(new WPanel().dock(Dock.BOTTOM).height(10).back(Ui.Surface));
        center.add(notifyCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);

        var resend = Ui.normalButton("通知を再送", 120);
        resend.addActionListener(e -> resend());

        var copy = Ui.normalButton("通知本文をコピー", 150);
        copy.addActionListener(e -> copyBody());

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> close());

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(copy, resend, close);
        bottom.add(flow);

        add(center);
        add(bottom);
        add(head);
    }

    private void reload() {
        try {
            job = session.edi.getJob(jobLogId);
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        if (job == null) {
            Ui.warn(this, "対象の実行ログが見つかりません。");
            close();
            onShown(this::close);
            return;
        }

        var j = job;
        setText("EDI 実行ログ - " + nz(j.interfaceName) + " (" + Fmt.d(j.startedAt, "yyyy/MM/dd HH:mm") + ")");

        statusBadge.setText(j.statusName());
        statusBadge.setBackground(switch (j.status) {
            case EdiCodes.StatusSuccess -> Ui.Accent;
            case EdiCodes.StatusPartial -> Ui.Warning;
            case EdiCodes.StatusFailed -> Ui.Danger;
            default -> Ui.TextSub;
        });

        summary.setText(Ui.toHtml(
                nz(j.interfaceName) + " (" + j.interfaceCode + ")     契機 : " + j.triggeredByName()
                + (j.runByName == null ? "" : " / " + j.runByName) + "\r\n"
                + Fmt.d(j.startedAt, "yyyy/MM/dd HH:mm:ss") + " 〜 " + Fmt.d(j.finishedAt, "HH:mm:ss") + "   (" + j.durationText() + ")"
                + "     ファイル " + j.fileCount + " / 行 " + j.recordCount + " / 取込 " + j.successCount + " / エラー " + j.errorCount + "\r\n"
                + nz(j.message), 0));

        files.rows.clear();
        errors.rows.clear();

        for (var f : j.files) {
            var i = files.rows.add(f.fileName, f.statusName(), f.recordCount, f.successCount, f.errorCount,
                    nz(f.archivedPath), nz(f.message));
            files.rows.get(i).cells("Status").style().foreColor = switch (f.status) {
                case EdiCodes.StatusSuccess -> Ui.Accent;
                case EdiCodes.StatusPartial -> Ui.Warning;
                default -> Ui.Danger;
            };

            for (var e : f.errors)
                errors.rows.add(f.fileName, e.lineNo, nz(e.fieldName), e.message, nz(e.rawValue));
        }

        notifications.rows.clear();
        for (var n : session.edi.listNotifications(jobLogId)) {
            var i = notifications.rows.add(n.toAddress, n.subject, n.statusName(),
                    n.sentAt != null ? Fmt.d(n.sentAt, "yyyy/MM/dd HH:mm") : "", nz(n.errorMessage));
            notifications.rows.get(i).tag = n.notificationId;
            notifications.rows.get(i).cells("Status").style().foreColor = switch (n.status) {
                case EdiCodes.NotifySent -> Ui.Accent;
                case EdiCodes.NotifyFailed -> Ui.Danger;
                default -> Ui.TextSub;
            };
        }
        files.refresh();
        notifications.refresh();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    void resend() {
        if (!(notifications.currentTag() instanceof Integer id)) {
            Ui.warn(this, "再送する通知を選択してください。");
            return;
        }

        if (!session.mail.isConfigured()) {
            Ui.warn(this, "メール送信が設定されていません。\n" + session.mail.configurationProblem() + "\n\n"
                    + "appsettings.json の smtp セクションを設定してください。");
            return;
        }

        try {
            var result = Ui.busyResult(this, () -> session.edi.resendNotification(session.currentUser(), id));
            if (result.sent()) Ui.info(this, "通知を再送しました。");
            else Ui.warn(this, "再送できませんでした。\n" + result.errorMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }

        reload();
    }

    /** メールが送れない環境でも内容を渡せるように、本文をクリップボードへ。 */
    void copyBody() {
        if (!(notifications.currentTag() instanceof Integer id)) {
            Ui.warn(this, "コピーする通知を選択してください。");
            return;
        }

        var n = session.edi.listNotifications(jobLogId).stream().filter(x -> x.notificationId == id).findFirst().orElse(null);
        if (n == null) return;

        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(n.subject + "\r\n\r\n" + n.body), null);
        } catch (IllegalStateException ex) {
            // クリップボードが使えないとき (他のアプリが使用中など) は何もしない
        }
        Ui.info(this, "通知の件名と本文をクリップボードにコピーしました。");
    }
}
