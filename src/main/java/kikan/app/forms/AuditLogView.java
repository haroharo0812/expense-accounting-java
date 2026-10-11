package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Container;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 監査ログ。 */
public final class AuditLogView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final ComboBox eventType = Ui.combo(220);
    private final TextBox loginId = Ui.text(140);
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    public AuditLogView(Session session) {
        super(session);
        var header = Ui.pageHeader("監査ログ",
                "ログイン・承認・仕訳・締めなどの操作履歴です。表示は最新2,000件までです。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8);
        filter.border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("期間"), x, 14); x += 40;
        from.setValue(LocalDate.now().plusDays(-30));
        add(filter, from, x, 10); x += 138;
        add(filter, Ui.value("〜"), x, 14); x += 22;
        to.setValue(LocalDate.now());
        add(filter, to, x, 10); x += 146;

        add(filter, Ui.caption("イベント"), x, 14); x += 62;
        add(filter, eventType, x, 10); x += 232;

        var loginCaption = Ui.caption("ログインID");
        final var loginX = x;
        add(filter, loginCaption, x, 14); x += 70;
        add(filter, loginId, x, 10); x += 152;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> build());
        Win.add(filter, search, x, 9);
        final var oneRowWidth = x + 80 + 14;

        /* C# 版の不具合を修正: 狭い画面では [検索] が右にはみ出して押せなかった。
           1 段に収まらないときは、ログインID と [検索] を 2 段目に移す */
        relayouts.add(width -> {
                boolean one = width >= oneRowWidth;
                int lx = one ? loginX : 14;
                int dy = one ? 0 : 38;
                G9bLayout.moveTo(loginCaption, lx, 14 + dy);
                G9bLayout.moveTo(loginId, lx + 70, 10 + dy);
                G9bLayout.moveTo(search, lx + 222, 9 + dy);
                int h = one ? 58 : 96;
                if (Win.heightOf(filter) != h) Win.height(filter, h);
        });

        var card = Ui.card();
        Win.dock(card, Dock.FILL);
        grid.columns.addRange(
                Ui.col("LoggedAt", "日時", 140),
                Ui.col("LoginId", "ログインID", 110),
                Ui.col("EventType", "イベント", 200),
                Ui.col("Target", "対象", 180),
                Ui.col("Detail", "内容", 560));
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);
        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> exportCsv());
        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.add(csv);

        var right = new WPanel().dock(Dock.RIGHT).width(260).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    /** 幅に合わせて組み替える処理 (doLayout の前に呼ぶ)。 */
    private final java.util.List<java.util.function.IntConsumer> relayouts = new java.util.ArrayList<>();

    @Override
    public void doLayout() {
        var in = getInsets();
        if (relayouts != null) for (var r : relayouts) r.accept(getWidth() - in.left - in.right);
        super.doLayout();
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    @Override
    public void reloadData() {
        if (eventType.itemCount() == 0) {
            eventType.addItems("(すべて)");
            for (var t : session.audit.listEventTypes()) eventType.addItems(t);
            eventType.setSelectedIndex(0);
        }

        build();
    }

    private void build() {
        var type = eventType.getSelectedIndex() > 0 && eventType.getSelectedItem() != null
                ? eventType.getSelectedItem().toString() : null;

        var logs = session.audit.search(from.getValue(), to.getValue(), type, loginId.getText().strip());

        grid.rows.clear();
        for (var l : logs) {
            var target = l.targetType == null || l.targetType.isEmpty() ? "" : l.targetType + " " + l.targetId;
            var i = grid.rows.add(Fmt.d(l.loggedAt, "yyyy/MM/dd HH:mm:ss"), l.loginId != null ? l.loginId : "",
                    l.eventType, target, l.detail != null ? l.detail : "");

            if (l.eventType.contains("FAILED") || l.eventType.contains("LOCKED"))
                grid.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
            else if (l.eventType.contains("REVERSED") || l.eventType.contains("REOPENED") || l.eventType.contains("DELETED"))
                grid.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
        }
        grid.refresh();

        summary.setText(logs.size() + " 件");
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する内容がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "監査ログ_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }
}
