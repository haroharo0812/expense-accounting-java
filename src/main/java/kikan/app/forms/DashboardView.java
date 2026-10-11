package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.ApprovalInboxItem;
import kikan.core.models.Codes;
import kikan.core.services.ExpenseFilter;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

public final class DashboardView extends ViewBase {

    /** 承認待ちの行に付ける目印 (C# の ValueTuple&lt;bool, int&gt;)。 */
    private record InboxTag(boolean isExpense, int requestId) { }

    private final TileFlow tiles = new TileFlow();
    private final TileArea tileArea = new TileArea(tiles);

    private final DataGridView recent = Ui.grid();
    private final DataGridView approval = Ui.grid();
    @SuppressWarnings("unused")
    private final JLabel periodLabel = Ui.label("", Ui.FontSub, Ui.TextSub);

    public DashboardView(Session session) {
        super(session);
        tiles.back(Ui.Surface).padding(0, 6, 0, 0);

        var header = Ui.pageHeader("ダッシュボード", "自分の申請状況と、対応が必要な業務をまとめて表示します。");
        var body = new WPanel().dock(Dock.FILL).back(Ui.Surface);

        /*--- 下段 : 2つのグリッド ---*/
        var split = new PercentSplitPanel(50, 50);
        Win.dock(split, Dock.FILL);
        split.setBackground(Ui.Surface);

        split.add(makeGridCard("最近の自分の申請", recent, "expense.list", "経費申請一覧へ"));
        split.add(makeGridCard("自分が承認するもの", approval, Codes.Features.Approval, "承認画面へ"));

        recent.columns.addRange(
                Ui.col("RequestNo", "申請番号", 130),
                Ui.col("RequestDate", "申請日", 90),
                Ui.col("Title", "件名", 200),
                Ui.moneyCol("TotalAmount", "金額"),
                Ui.col("Status", "状態", 90));
        recent.onCellDoubleClick(e -> openRecent(e.rowIndex));

        approval.columns.addRange(
                Ui.col("Kind", "区分", 70),
                Ui.col("RequestNo", "申請番号", 130),
                Ui.col("ApplicantName", "申請者", 90),
                Ui.col("Title", "件名", 180),
                Ui.moneyCol("TotalAmount", "金額"),
                Ui.col("StepName", "ステップ", 100),
                Ui.col("Elapsed", "経過", 60, true));
        approval.onCellDoubleClick(e -> openApproval(e.rowIndex));

        body.add(split);
        body.add(new WPanel().dock(Dock.TOP).height(8).back(Ui.Surface));
        body.add(tileArea);

        add(body);
        add(header);
    }

    private JComponent makeGridCard(String title, DataGridView grid, String navKey, String linkText) {
        var card = Ui.card(title);
        card.dock(Dock.FILL);
        Win.margin(card, 0, 0, 10, 0);

        var link = Ui.label(linkText, Ui.FontSub, Ui.Primary);
        Win.dock(link, Dock.BOTTOM);
        Win.height(link, 22);
        link.setHorizontalAlignment(SwingConstants.RIGHT);
        link.setVerticalAlignment(SwingConstants.CENTER);
        link.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        link.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                requestNavigate(navKey);
            }
        });

        card.add(grid);
        card.add(link);
        return card;
    }

    /*================================================================
     * タイル
     *==============================================================*/

    private JComponent makeTile(String caption, String value, String sub, Color color, String navKey) {
        var p = new WPanel();
        p.size(218, 108);
        p.setBackground(Color.WHITE);
        Win.margin(p, 0, 0, 12, 12);
        p.setCursor(navKey == null ? Cursor.getDefaultCursor() : Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));

        p.onPaint((panel, g) -> {
            g.setColor(Ui.Border);
            g.drawRect(0, 0, panel.getWidth() - 1, panel.getHeight() - 1);
            g.setColor(color);
            g.fillRect(0, 0, panel.getWidth(), 4);

            g.setFont(Ui.FontSub);
            g.setColor(Ui.TextSub);
            g.drawString(caption, 14, 16 + g.getFontMetrics().getAscent());

            g.setFont(Ui.FontBigNum);
            g.setColor(color);
            g.drawString(value, 12, 36 + g.getFontMetrics().getAscent());

            if (sub != null) {
                g.setFont(Ui.FontSub);
                g.setColor(Ui.TextSub);
                g.drawString(sub, 14, 82 + g.getFontMetrics().getAscent());
            }
        });

        if (navKey != null) {
            p.addMouseListener(new MouseAdapter() {
                @Override
                public void mouseClicked(MouseEvent e) {
                    requestNavigate(navKey);
                }
            });
        }
        return p;
    }

    private JComponent makeTile(String caption, String value, String sub, Color color) {
        return makeTile(caption, value, sub, color, null);
    }

    /*================================================================
     * データ読み込み
     *==============================================================*/

    @Override
    public void reloadData() {
        var user = session.currentUser();
        var s = session.report.getDashboard(user);

        tiles.removeAll();

        tiles.add(makeTile("承認待ち (自分の対応)", Fmt.n0(s.totalApprovalWaitingCount()),
                "経費 " + s.approvalWaitingCount + " / 稟議等 " + s.generalApprovalWaitingCount,
                s.totalApprovalWaitingCount() > 0 ? Ui.Danger : Ui.Accent, Codes.Features.Approval));

        tiles.add(makeTile("自分の経費申請 (承認中)", Fmt.n0(s.myPendingCount), "件 が承認中",
                Ui.Primary, Codes.Features.ExpenseList));

        tiles.add(makeTile("自分の稟議等 (承認中)", Fmt.n0(s.myGeneralPendingCount), "件 が承認中",
                Ui.Primary, Codes.Features.GeneralList));

        tiles.add(makeTile("差戻し", Fmt.n0(s.myReturnedCount), "件 要修正",
                s.myReturnedCount > 0 ? Ui.Warning : Ui.TextSub, Codes.Features.ExpenseList));

        tiles.add(makeTile("下書き", Fmt.n0(s.myDraftCount + s.myGeneralDraftCount), "件 未提出",
                Ui.TextSub, Codes.Features.ExpenseList));

        if (user.isAccountingStaff()) {
            tiles.add(makeTile("仕訳未起票 (承認済)", Fmt.n0(s.unjournalizedCount),
                    Ui.yen(s.unjournalizedAmount) + " 円",
                    s.unjournalizedCount > 0 ? Ui.Warning : Ui.Accent, "acc.journalize"));

            tiles.add(makeTile("未転記の仕訳", Fmt.n0(s.unpostedJournalCount), "件",
                    s.unpostedJournalCount > 0 ? Ui.Warning : Ui.Accent, "acc.journal"));

            tiles.add(makeTile("未払残高", Ui.yen(s.openPayableAmount), s.openPayableCount + " 件",
                    Ui.Primary, "acc.payable"));

            tiles.add(makeTile("支払期日超過", Fmt.n0(s.overduePayableCount), "件",
                    s.overduePayableCount > 0 ? Ui.Danger : Ui.Accent, "acc.payable"));
        }

        tiles.add(makeTile("今月の経費申請", Ui.yen(s.monthExpenseAmount), s.currentPeriodLabel, Ui.Accent));
        tiles.revalidate();
        tileArea.revalidate();
        tiles.repaint();

        /*--- 自分の申請 ---*/
        var filter = new ExpenseFilter();
        filter.applicantUserId = user.userId;
        var mine = session.expense.search(filter);
        recent.rows.clear();
        for (var r : mine.stream().limit(30).toList()) {
            var i = recent.rows.add(r.requestNo, Fmt.d(r.requestDate, "yyyy/MM/dd"), r.title, r.totalAmount, r.statusName());
            recent.rows.get(i).tag = r.requestId;
            if (Codes.ReqReturned.equals(r.status)) recent.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
            if (Codes.ReqRejected.equals(r.status)) recent.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        /*--- 承認待ち (経費精算と汎用申請をあわせて表示) ---*/
        approval.rows.clear();

        addInbox(session.expense.getApprovalInbox(user), "経費", true);
        addInbox(session.general.getApprovalInbox(user), "稟議等", false);
    }

    private void addInbox(List<ApprovalInboxItem> items, String kind, boolean isExpense) {
        for (var a : items) {
            var i = approval.rows.add(kind, a.requestNo, a.applicantName, a.title, a.totalAmount,
                    a.stepName, a.elapsedDays() + "日");
            approval.rows.get(i).tag = new InboxTag(isExpense, a.requestId);
            if (a.elapsedDays() >= 5) approval.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }
    }

    private void openRecent(int rowIndex) {
        if (rowIndex < 0 || !(recent.rows.get(rowIndex).tag instanceof Integer id)) return;
        openRequest(id);
    }

    private void openApproval(int rowIndex) {
        if (rowIndex < 0 || !(approval.rows.get(rowIndex).tag instanceof InboxTag tag)) return;

        var isExpense = tag.isExpense();
        var id = tag.requestId();
        run(() -> {
            if (isExpense) {
                var f = new ExpenseDetailForm(session, id);
                f.showDialog(this);
            } else {
                var f = new GeneralRequestDetailForm(session, id);
                f.showDialog(this);
            }
            reloadData();
        });
    }

    private void openRequest(int requestId) {
        run(() -> {
            var f = new ExpenseDetailForm(session, requestId);
            f.showDialog(this);
            reloadData();
        });
    }

    /*================================================================
     * タイルの並ぶ領域
     *==============================================================*/

    /** タイル 1 枚の幅と高さ (余白を含む)。 */
    private static final int TILE_W = 218 + 12, TILE_H = 108 + 12;

    /** 幅に合わせて折り返すタイルの並び。スクロールの中で幅に追従する。 */
    private static final class TileFlow extends FlowPanel implements javax.swing.Scrollable {
        @Override public java.awt.Dimension getPreferredScrollableViewportSize() { return getPreferredSize(); }
        @Override public int getScrollableUnitIncrement(java.awt.Rectangle r, int o, int d) { return 24; }
        @Override public int getScrollableBlockIncrement(java.awt.Rectangle r, int o, int d) { return TILE_H; }
        @Override public boolean getScrollableTracksViewportWidth() { return true; }
        @Override public boolean getScrollableTracksViewportHeight() { return false; }

        /** 幅 width のときに必要な高さ。 */
        int neededHeight(int width) {
            var n = getComponentCount();
            if (n == 0) return 6;
            var perRow = Math.max(1, width / TILE_W);
            return 6 + (n + perRow - 1) / perRow * TILE_H;
        }

        @Override
        public java.awt.Dimension getPreferredSize() {
            var w = getWidth() > 0 ? getWidth() : 1400;
            return new java.awt.Dimension(w, neededHeight(w));
        }
    }

    /**
     * タイルの領域 (C# は高さ 260 固定。画面が狭いとタイルが 3 段以上になり、下の段が切れて見えなかった)。
     * 必要な段数ぶん高くするが、下の表が使えるだけの高さ (220) は残し、入りきらなければスクロールする。
     */
    private static final class TileArea extends javax.swing.JScrollPane {
        private final TileFlow flow;

        TileArea(TileFlow flow) {
            super(flow, VERTICAL_SCROLLBAR_AS_NEEDED, HORIZONTAL_SCROLLBAR_NEVER);
            this.flow = flow;
            setBorder(javax.swing.BorderFactory.createEmptyBorder());
            getViewport().setBackground(Ui.Surface);
            getVerticalScrollBar().setUnitIncrement(24);
            Win.dock(this, Dock.TOP);
        }

        @Override
        public java.awt.Dimension getPreferredSize() {
            var parent = getParent();
            int width = parent != null && parent.getWidth() > 0 ? parent.getWidth() : 1400;
            int available = parent != null && parent.getHeight() > 0 ? parent.getHeight() - 8 - 220 : 1000;
            var needed = flow.neededHeight(width);
            if (needed > Math.max(available, TILE_H + 6)) {
                // スクロールバーの分だけ幅が狭まるので、その幅で数え直す
                needed = flow.neededHeight(width - getVerticalScrollBar().getPreferredSize().width);
            }
            var target = Math.max(needed, Math.min(260, Math.max(available, 0)));
            var cap = Math.max(available, TILE_H + 6);
            if (target > cap) {
                // 入りきらないときは段の切れ目で止める (タイルが途中で切れて見えないように)
                target = Math.max(1, (cap - 6) / TILE_H) * TILE_H + 6;
            }
            return new java.awt.Dimension(width, target);
        }
    }

    /** タイルの数 (テスト用)。 */
    int tileCount() {
        return tiles.getComponentCount();
    }
}
