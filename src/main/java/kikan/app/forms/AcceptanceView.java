package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.AcceptanceFilter;
import kikan.core.models.Codes;
import kikan.core.models.OrderAcceptance;
import kikan.core.services.OrderAcceptanceService;

import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * 発注書の発行と、注文請書の受領管理。
 *
 * EDI に対応できない外注先が相手でも、発注書を紙やメールで渡し、
 * 返ってきた請書を受け取った記録を残せるようにする。
 * 期限を過ぎているものは赤く出て、督促の対象になる。
 */
public final class AcceptanceView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DataGridView pending = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final JCheckBox overdueOnly = new JCheckBox("期限切れだけ");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<OrderAcceptance> rows = new ArrayList<>();
    private List<OrderAcceptanceService.PendingOrder> orders = new ArrayList<>();

    public AcceptanceView(Session session) {
        super(session);
        overdueOnly.setFont(Ui.FontBase);
        overdueOnly.setOpaque(false);

        var header = Ui.pageHeader("発注書・請書",
                "発注書を出した記録と、注文請書が返ってきたかを管理します。EDI に対応できない外注先向けの機能です。");

        grid.columns.addRange(
                Ui.col("OrderNo", "発注番号", 130),
                Ui.col("Partner", "外注先", 200),
                Ui.col("Title", "件名", 240),
                Ui.col("OrderDate", "発注日", 100),
                Ui.moneyCol("Amount", "発注額", 130),
                Ui.col("Send", "送付方法", 110),
                Ui.col("Sent", "送付日", 100),
                Ui.col("Due", "返送期限", 170),
                Ui.col("Status", "請書", 80),
                Ui.col("Received", "受領日", 100),
                Ui.col("Method", "受領方法", 90),
                Ui.moneyCol("Accepted", "請書金額", 130),
                Ui.moneyCol("Diff", "差額", 110),
                Ui.col("Reminder", "督促", 60, true));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) receive(); });

        var card = Ui.card("請書の受領状況");
        card.dock(Dock.FILL);
        card.add(grid);

        pending.columns.addRange(
                Ui.col("OrderNo", "発注番号", 130),
                Ui.col("Partner", "外注先", 200),
                Ui.col("Title", "件名", 300),
                Ui.col("Date", "発注日", 100),
                Ui.moneyCol("Amount", "発注額", 130));
        pending.onCellDoubleClick(e -> { if (e.rowIndex >= 0) issue(); });

        var pendingCard = Ui.card("発注書をまだ出していない発注");
        pendingCard.dock(Dock.BOTTOM);
        pendingCard.height(210);
        pendingCard.add(pending);

        add(card);
        add(buildBottom());
        add(pendingCard);
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);

        var l = Ui.caption("請書");
        Win.add(panel, l, 0, 14);

        status.addItems("すべて", "未受領", "受領済", "差戻し", "省略");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        Win.add(panel, status, 40, 10);

        overdueOnly.addItemListener(e -> reloadData());
        Win.add(panel, overdueOnly, 180, 14);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var issue = Ui.primaryButton("発注書を発行", 120);
        issue.addActionListener(e -> issue());

        var print = Ui.normalButton("発注書を印刷", 120);
        print.addActionListener(e -> printOrder());

        var receive = Ui.primaryButton("請書を受領", 110);
        receive.addActionListener(e -> receive());

        var reject = Ui.normalButton("差戻し", 90);
        reject.addActionListener(e -> reject());

        var waive = Ui.normalButton("省略", 90);
        waive.addActionListener(e -> waive());

        var remind = Ui.normalButton("督促", 90);
        remind.addActionListener(e -> remind());

        var x = 0;
        for (var b : new JButton[] {issue, print, receive, reject, waive, remind}) {
            Win.add(bottom, b, x, 6);
            x += Win.widthOf(b) + 8;
        }

        Win.add(bottom, summary, x + 12, 14);
        // 狭い窓では集計をボタンの下の段へ回す (幅は集計の文字が収まる大きさ)
        Win.width(summary, 440);
        G6Layout.wrapRow(bottom, java.util.List.of(summary), 0, 30);
        return bottom;
    }

    @Override
    public void reloadData() {
        var filter = new AcceptanceFilter();
        filter.status = switch (status.getSelectedIndex()) {
            case 1 -> Codes.AccWaiting;
            case 2 -> Codes.AccReceived;
            case 3 -> Codes.AccRejected;
            case 4 -> Codes.AccWaived;
            default -> null;
        };
        filter.overdueOnly = overdueOnly.isSelected();

        rows = session.acceptance.search(filter);
        grid.rows.clear();

        for (var a : rows) {
            var i = Ui.addRow(grid, a.orderNo, a.partnerName == null ? "" : a.partnerName, a.orderTitle == null ? "" : a.orderTitle,
                    Fmt.d(a.orderDate, "yyyy/MM/dd"), a.orderAmount,
                    a.sendMethodName(), Fmt.d(a.sentDate, "yyyy/MM/dd"),
                    a.dueText(), a.statusName(),
                    Fmt.d(a.receivedDate, "yyyy/MM/dd"), a.receiveMethodName(),
                    Codes.AccReceived.equals(a.status) ? a.acceptedAmount : null,
                    Codes.AccReceived.equals(a.status) && a.amountDiff.signum() != 0 ? a.amountDiff : null,
                    a.reminderCount == 0 ? "" : String.valueOf(a.reminderCount));

            grid.rows.get(i).tag = a.acceptanceId;

            if (a.isOverdue()) {
                grid.rows.get(i).cells("Due").style().foreColor = Ui.Danger;
                grid.rows.get(i).cells("Due").style().font = Ui.FontBold;
            }
            if (a.hasAmountGap()) grid.rows.get(i).cells("Diff").style().foreColor = Ui.Danger;

            grid.rows.get(i).cells("Status").style().foreColor = switch (a.status) {
                case Codes.AccReceived -> Ui.Accent;
                case Codes.AccRejected -> Ui.Warning;
                case Codes.AccWaived -> Ui.TextSub;
                case null, default -> Ui.TextMain;
            };
        }
        grid.refresh();

        /*--- まだ発注書を出していないもの ---*/
        orders = session.acceptance.listOrdersWithoutAcceptance();
        pending.rows.clear();
        for (var o : orders) {
            var i = Ui.addRow(pending, o.orderNo(), o.partnerName(), o.title(),
                    Fmt.d(o.orderDate(), "yyyy/MM/dd"), o.amount());
            pending.rows.get(i).tag = o.orderId();
        }

        var overdue = rows.stream().filter(OrderAcceptance::isOverdue).count();
        var gap = rows.stream().filter(OrderAcceptance::hasAmountGap).count();
        summary.setText(rows.size() + " 件 ／ 期限切れ " + overdue + " 件"
                + (gap > 0 ? " ／ 金額が違うもの " + gap + " 件" : "")
                + " ／ 発注書未発行 " + orders.size() + " 件");
    }

    private OrderAcceptance selected() {
        return grid.currentTag() instanceof Integer id
                ? rows.stream().filter(a -> a.acceptanceId == id).findFirst().orElse(null) : null;
    }

    /** まだ発注書を出していない発注から、請書の管理を始める。 */
    private void issue() {
        if (!(pending.currentTag() instanceof Integer orderId)) {
            Ui.warn(this, "下の「発注書をまだ出していない発注」から 1 件選んでください。");
            return;
        }

        // C# は FirstOrDefault (見つからなければ既定値のタプル)
        var order = orders.stream().filter(o -> o.orderId() == orderId).findFirst()
                .orElse(new OrderAcceptanceService.PendingOrder(0, null, null, null, null, BigDecimal.ZERO));
        var f = new AcceptanceIssueForm(order.orderNo(), order.partnerName(), order.amount());
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.acceptance.issue(
                session.currentUser(), orderId, f.sendMethod(), f.sentDate(), f.dueDate()))) {
            reloadData();
        }
    }

    /** 発注書を印刷用の HTML にして、既定のブラウザーで開く。 */
    private void printOrder() {
        var sel = selected();
        Integer orderId = sel != null ? Integer.valueOf(sel.purchaseOrderId)
                : pending.currentTag() instanceof Integer i ? i : null;

        if (orderId == null) {
            Ui.warn(this, "発注を 1 件選んでください。");
            return;
        }
        int id = orderId;

        try {
            var html = session.acceptance.buildOrderSheetHtml(id);
            var path = Path.of(System.getProperty("java.io.tmpdir"),
                    "注文書_" + id + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMddHHmmss") + ".html");
            try {
                Files.writeString(path, "﻿" + html, StandardCharsets.UTF_8);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }

            if (!Ui.testMode) {
                try {
                    java.awt.Desktop.getDesktop().open(path.toFile());
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }

            Ui.info(this, "発注書をブラウザーで開きました。" + "\r\n"
                    + "ブラウザーの印刷から、紙または PDF で出力してください。" + "\r\n"
                    + "下段が注文請書になっています。");
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void receive() {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "請書を選んでください。");
            return;
        }
        if (Codes.AccReceived.equals(a.status)) {
            Ui.info(this, "既に受領済みです。");
            return;
        }

        var f = new AcceptanceReceiveForm(a);
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.acceptance.receive(
                session.currentUser(), a.acceptanceId, f.receivedDate(), f.receiveMethod(),
                f.acceptedAmount(), null, f.remarks()))) {
            if (f.acceptedAmount().subtract(a.orderAmount).abs().compareTo(BigDecimal.ONE) >= 0) {
                Ui.warn(this,
                        "請書の金額 (" + Fmt.n0(f.acceptedAmount()) + " 円) が発注額 (" + Fmt.n0(a.orderAmount) + " 円) と違います。"
                                + "\r\n" + "外注先に確認し、必要なら発注を直してください。");
            }
            reloadData();
        }
    }

    private void reject() {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "請書を選んでください。");
            return;
        }

        var f = new CommentForm("請書の差戻し", "差戻しの理由を入力してください。", true, "差戻し");
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.acceptance.reject(session.currentUser(), a.acceptanceId, f.comment())))
            reloadData();
    }

    private void waive() {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "請書を選んでください。");
            return;
        }

        var f = new CommentForm("請書の省略", "省略する理由を入力してください (少額・継続取引など)。", true, "省略");
        if (f.showDialog(this) != DialogResult.OK) return;

        if (tryRun(() -> session.acceptance.waive(session.currentUser(), a.acceptanceId, f.comment())))
            reloadData();
    }

    private void remind() {
        var a = selected();
        if (a == null) {
            Ui.warn(this, "請書を選んでください。");
            return;
        }
        if (!Ui.confirm(this, a.partnerName + " へ " + a.orderNo + " の請書を督促した記録を残します。")) return;

        if (tryRun(() -> session.acceptance.remind(session.currentUser(), a.acceptanceId)))
            reloadData();
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    public void selectAcceptance(int acceptanceId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == acceptanceId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    public void clickRemind() { remind(); }
    public void clickPrint() { printOrder(); }
    public DataGridView acceptanceGrid() { return grid; }
    public DataGridView pendingGrid() { return pending; }
}
