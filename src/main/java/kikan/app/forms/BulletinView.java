package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextArea;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Bulletin;
import kikan.core.models.BulletinFilter;
import kikan.core.models.Codes;
import kikan.core.services.BulletinService;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.LayoutManager;
import java.util.ArrayList;
import java.util.List;

/**
 * 掲示板。自分宛て (全社・部門・ロール・個人) のお知らせを読む画面。
 * 部門長以上は掲示の作成・公開もここから行う。
 */
public final class BulletinView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final TextArea body = new TextArea();
    private final JLabel detailTitle = Ui.label("", Ui.FontHeading, Ui.PrimaryDark);
    private final JLabel detailInfo = Ui.label("", Ui.FontSub, Ui.TextSub);
    private final ComboBox category = Ui.combo(140);
    private final TextBox keyword = Ui.text(200);
    private final JCheckBox unreadOnly = checkBox("未読のみ");
    private final JCheckBox allPosts = checkBox("自分宛て以外も表示");
    private final JLabel summary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private List<Bulletin> rows = new ArrayList<>();

    public BulletinView(Session session) {
        super(session);

        body.setReadOnly(true);
        body.area().setBackground(Color.WHITE);
        body.setBorder(BorderFactory.createEmptyBorder());
        body.setFont(Ui.FontBase);
        Win.dock(body, Dock.FILL);

        var header = Ui.pageHeader("掲示板",
                "全社・部門・ロール・個人あてのお知らせです。宛先に含まれる掲示だけが表示されます。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8);
        filter.border(Ui.Border);

        var x = 14;
        add(filter, Ui.caption("分類"), x, 14); x += 40;
        category.addItems("すべて", "お知らせ", "規程・通達", "システム連絡", "行事", "その他");
        category.setSelectedIndex(0);
        category.onSelectedIndexChanged(this::reloadData);
        add(filter, category, x, 10); x += 152;

        add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("件名・本文");
        keyword.onEnter(this::reloadData);
        add(filter, keyword, x, 10); x += 212;

        unreadOnly.addItemListener(e -> reloadData());
        add(filter, unreadOnly, x, 14); x += 100;

        allPosts.addItemListener(e -> reloadData());
        add(filter, allPosts, x, 14); x += 160;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        // 一覧 (左) と本文 (右) を横に並べる
        var layout = new WPanel(new PercentColumns(64f, 36f));
        Win.dock(layout, Dock.FILL);
        layout.setBackground(Ui.Surface);

        var listCard = Ui.card();
        listCard.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Read", "既読", 58),
                Ui.col("Importance", "重要度", 66),
                Ui.col("Category", "分類", 90),
                Ui.col("Title", "件名", 240),
                Ui.col("Target", "宛先", 120),
                Ui.col("Period", "掲載期間", 140),
                Ui.col("Author", "作成者", 90),
                Ui.col("Status", "状態", 72));
        grid.onSelectionChanged(this::showDetail);
        listCard.add(grid);

        var detailCard = Ui.card("本文");
        detailCard.dock(Dock.FILL);

        // C# 版は情報の行 (分類・期間・宛先・作成者) が 1 行で、本文欄が狭いと右が切れていた。
        // 欄の幅で折り返すようにする (高さも 2 行分に広げた)
        var detailHeader = new WPanel().dock(Dock.TOP).height(76).back(Color.WHITE).padding(6, 6, 0, 0);
        Win.dock(detailTitle, Dock.TOP);
        Win.height(detailTitle, 32);
        detailTitle.setVerticalAlignment(javax.swing.SwingConstants.TOP);
        Win.dock(detailInfo, Dock.FILL);
        detailInfo.setVerticalAlignment(javax.swing.SwingConstants.TOP);
        detailHeader.add(detailInfo);
        detailHeader.add(detailTitle);

        detailCard.add(body);
        detailCard.add(detailHeader);

        layout.add(listCard);
        layout.add(detailCard);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("掲示を作成", 110);
        newBtn.addActionListener(e -> newBulletin());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var publishBtn = Ui.normalButton("公開", 80);
        publishBtn.addActionListener(e -> publish());

        var closeBtn = Ui.normalButton("掲載終了", 100);
        closeBtn.addActionListener(e -> closeBulletin());

        var readBtn = Ui.normalButton("既読状況", 100);
        readBtn.addActionListener(e -> showReaders());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, publishBtn, closeBtn, readBtn, deleteBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(400).back(Ui.Surface);
        Win.add(right, summary, 0, 14);

        bottom.add(flow);
        bottom.add(right);
        // 狭い窓ではボタンと件数の表示が重なっていた (C# 版の不具合を修正)。並びきらなければ表示を下の行へ回す
        G7Responsive.wrapInfo(bottom, flow, right, 400, 48, 34);

        add(layout);
        add(bottom);
        add(filter);
        add(header);
    }

    /** C# の CheckBox { AutoSize = true, Font = Ui.FontBase }。 */
    static JCheckBox checkBox(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setForeground(Ui.TextMain);
        c.setOpaque(false);
        return c;
    }

    /** 欄の幅で折り返す文字 (連続した空白は詰めずに残す)。 */
    private static String wrapping(String text) {
        var esc = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("   ", "&nbsp;&nbsp; ");
        return "<html>" + esc + "</html>";
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private String selectedCategory() {
        return switch (category.getSelectedIndex()) {
            case 1 -> Codes.BoardNotice;
            case 2 -> Codes.BoardRule;
            case 3 -> Codes.BoardSystem;
            case 4 -> Codes.BoardEvent;
            case 5 -> Codes.BoardOther;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        var f = new BulletinFilter();
        f.category = selectedCategory();
        f.keyword = keyword.getText().strip();
        f.mineOnly = !allPosts.isSelected();
        f.unreadOnly = unreadOnly.isSelected();
        // 自分宛ての一覧は掲載中のものだけ。作成者向けの表示では下書きも見せる
        f.status = allPosts.isSelected() ? null : Codes.BoardPublished;
        f.includeExpired = allPosts.isSelected();
        rows = session.bulletin.search(session.currentUser(), f);

        grid.rows.clear();
        for (var b : rows) {
            var i = grid.rows.add(
                    b.isRead ? "" : "●", b.importanceName(), b.categoryName(), b.title,
                    b.targetText(), b.periodText(), b.createdByName != null ? b.createdByName : "", b.statusName());
            var row = grid.rows.get(i);
            row.tag = b.bulletinId;

            if (!b.isRead) {
                row.cells("Read").style().foreColor = Ui.Danger;
                row.cells("Title").style().font = Ui.FontBold;
            }

            row.cells("Importance").style().foreColor = Codes.ImpUrgent.equals(b.importance) ? Ui.Danger
                    : Codes.ImpHigh.equals(b.importance) ? Ui.Warning : Ui.TextSub;

            if (b.isPinned) row.cells("Title").style().foreColor = Ui.PrimaryDark;
            if (!Codes.BoardPublished.equals(b.status)) row.defaultCellStyle.foreColor = Ui.TextSub;
        }
        grid.refresh();

        updateSummary();

        showDetail();
    }

    private void updateSummary() {
        var unread = rows.stream().filter(r -> !r.isRead).count();
        summary.setText(rows.size() + " 件" + (unread > 0 ? "   未読 " + unread + " 件" : "   未読はありません"));
        summary.setForeground(unread > 0 ? Ui.Danger : Ui.PrimaryDark);
    }

    private Bulletin selected() {
        if (!(grid.currentTag() instanceof Integer id)) return null;
        return rows.stream().filter(r -> r.bulletinId == id).findFirst().orElse(null);
    }

    /** 選んだ掲示の本文を出し、掲載中なら既読にする。 */
    private void showDetail() {
        var b = selected();

        if (b == null) {
            detailTitle.setText("");
            detailInfo.setText("掲示を選ぶと本文が表示されます。");
            body.setText("");
            return;
        }

        detailTitle.setText(b.title);
        detailInfo.setText(wrapping(b.categoryName() + " / " + b.importanceName() + "   " + b.periodText() + "   "
                + "宛先 : " + b.targetText() + "   作成 : " + (b.createdByName != null ? b.createdByName : "")));
        body.setText(b.body);

        if (!b.isRead && b.isPublished()) {
            try {
                session.bulletin.markRead(session.currentUser(), b.bulletinId);
                b.isRead = true;

                var row = grid.getCurrentRow();
                if (row != null) {
                    row.cells("Read").setValue("");
                    row.cells("Title").style().font = Ui.FontBase;
                    grid.refresh();
                }

                updateSummary();
            } catch (Exception ex) {
                // 既読の記録に失敗しても閲覧は妨げない
            }
        }
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newBulletin() {
        run(() -> {
            var f = new BulletinEditForm(session, BulletinService.createNew());
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var row = selected();
        if (row == null) { Ui.warn(this, "対象の掲示を選択してください。"); return; }

        run(() -> {
            var b = session.bulletin.get(session.currentUser(), row.bulletinId);
            if (b == null) { Ui.warn(this, "掲示が見つかりません。"); return; }

            var f = new BulletinEditForm(session, b);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void publish() {
        var row = selected();
        if (row == null) { Ui.warn(this, "対象の掲示を選択してください。"); return; }

        if (!Ui.confirm(this,
                "「" + row.title + "」を公開します。" + "\n"
                        + "宛先 : " + row.targetText() + "\n" + "よろしいですか?")) return;

        run(() -> {
            session.bulletin.publish(session.currentUser(), row.bulletinId);
            reloadData();
        });
    }

    private void closeBulletin() {
        var row = selected();
        if (row == null) { Ui.warn(this, "対象の掲示を選択してください。"); return; }
        if (!Ui.confirm(this, "「" + row.title + "」の掲載を終了します。よろしいですか?")) return;

        run(() -> {
            session.bulletin.close(session.currentUser(), row.bulletinId);
            reloadData();
        });
    }

    private void showReaders() {
        var row = selected();
        if (row == null) { Ui.warn(this, "対象の掲示を選択してください。"); return; }

        run(() -> {
            var detail = session.bulletin.get(session.currentUser(), row.bulletinId);
            var readers = session.bulletin.listReaders(row.bulletinId);
            var unread = session.bulletin.listUnreadUsers(row.bulletinId);

            var lines = new ArrayList<String>();
            lines.add(row.title);
            lines.add("");
            lines.add("既読 " + readers.size() + " 人 / 宛先 " + (detail != null ? detail.targetUserCount : 0) + " 人"
                    + (detail == null ? "" : " (" + Fmt.n(detail.readRate(), "0.#") + "%)"));
            lines.add("");
            lines.add("── 既読 ──");

            for (var r : readers.stream().limit(20).toList())
                lines.add("　" + r.deptName() + " " + r.userName() + " (" + Fmt.d(r.readAt(), "MM/dd HH:mm") + ")");
            if (readers.isEmpty()) lines.add("　(まだいません)");

            lines.add("");
            lines.add("── 未読 ──");
            for (var u : unread.stream().limit(20).toList())
                lines.add("　" + u.deptName() + " " + u.userName());
            if (unread.isEmpty()) lines.add("　(全員が読みました)");

            Ui.info(this, String.join("\n", lines), "既読状況");
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) { Ui.warn(this, "対象の掲示を選択してください。"); return; }
        if (!Ui.confirm(this, "「" + row.title + "」を削除します。よろしいですか?")) return;

        run(() -> {
            session.bulletin.delete(session.currentUser(), row.bulletinId);
            reloadData();
        });
    }

    /*--- テスト用 (ボタンの処理を外から呼ぶ) ---*/

    /** 一覧の行を選ぶ (テスト用)。 */
    void selectBulletin(int bulletinId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == bulletinId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    void clickPublish() { publish(); }
    void clickClose() { closeBulletin(); }
    void clickReaders() { showReaders(); }
    void clickDelete() { delete(); }
    void setAllPosts(boolean value) { allPosts.setSelected(value); }
    int rowCount() { return grid.rows.count(); }
    String summaryText() { return summary.getText(); }
    String detailTitleText() { return detailTitle.getText(); }

    /**
     * C# の TableLayoutPanel (列の幅を % で分ける、1 行)。
     * 子の Margin (既定 3) の分だけ内側に置く。
     */
    static final class PercentColumns implements LayoutManager {
        private final float[] percents;

        PercentColumns(float... percents) {
            this.percents = percents;
        }

        @Override public void addLayoutComponent(String name, Component comp) { }
        @Override public void removeLayoutComponent(Component comp) { }

        @Override
        public Dimension preferredLayoutSize(Container parent) {
            return new Dimension(100, 100);
        }

        @Override
        public Dimension minimumLayoutSize(Container parent) {
            return new Dimension(0, 0);
        }

        @Override
        public void layoutContainer(Container parent) {
            var in = parent.getInsets();
            int w = parent.getWidth() - in.left - in.right;
            int h = parent.getHeight() - in.top - in.bottom;
            float total = 0;
            for (var p : percents) total += p;
            int x = in.left;
            for (int i = 0; i < parent.getComponentCount() && i < percents.length; i++) {
                int cw = i == percents.length - 1 ? in.left + w - x : Math.round(w * percents[i] / total);
                var c = parent.getComponent(i);
                var m = Win.marginOf(c);
                c.setBounds(x + m.left, in.top + m.top, Math.max(0, cw - m.left - m.right), Math.max(0, h - m.top - m.bottom));
                x += cw;
            }
        }
    }
}
