package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.MenuBoard;
import kikan.app.win.Dock;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Feature;
import kikan.core.navigation.MenuLayout;

import javax.swing.BorderFactory;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.Scrollable;
import javax.swing.ScrollPaneConstants;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;

/**
 * 業務メニュー (ログイン直後の画面)。
 * 利用者が使える機能を、区分ごとに業務の流れの順でアイコンにして並べる。
 * 並びは {@link MenuLayout}、出す・出さないは左のメニューと同じく m_feature と利用者の表示設定で決まる。
 */
public final class BusinessMenuView extends ViewBase {

    private final MenuBoard board = new MenuBoard();
    private final JScrollPane scroll;

    /** 幅は枠に合わせ、高さは中身に合わせる (横スクロールを出さない)。 */
    private final class Holder extends JPanel implements Scrollable {
        Holder() {
            super(new BorderLayout());
            setBackground(Ui.Surface);
            add(board, BorderLayout.CENTER);
        }

        /** 幅は表示枠に合わせ、高さはその幅で盤面を並べたときの高さ (最初の配置から正しい高さにする)。 */
        @Override
        public Dimension getPreferredSize() {
            int w = scroll != null && scroll.getViewport().getWidth() > 0 ? scroll.getViewport().getWidth() : getWidth();
            return new Dimension(w > 0 ? w : 800, board.heightFor(w));
        }

        @Override
        public Dimension getPreferredScrollableViewportSize() {
            return getPreferredSize();
        }

        @Override
        public int getScrollableUnitIncrement(Rectangle visibleRect, int orientation, int direction) {
            return 24;
        }

        @Override
        public int getScrollableBlockIncrement(Rectangle visibleRect, int orientation, int direction) {
            return visibleRect.height - 40;
        }

        @Override
        public boolean getScrollableTracksViewportWidth() {
            return true;
        }

        @Override
        public boolean getScrollableTracksViewportHeight() {
            return false;
        }
    }

    public BusinessMenuView(Session session) {
        super(session);
        padding(22, 18, 22, 6);

        scroll = new JScrollPane(new Holder());
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Ui.Surface);
        scroll.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        Win.dock(scroll, Dock.FILL);
        board.onItemClicked(this::requestNavigate);

        add(scroll);
    }

    @Override
    public void reloadData() {
        var user = session.currentUser();
        var visible = session.visibleFeatures();
        var features = new ArrayList<Feature>();
        for (var f : session.features.listFeatures()) if (visible.contains(f.featureKey)) features.add(f);
        features.sort(Comparator.comparingInt(f -> f.displayOrder));

        var names = new LinkedHashMap<String, String>();
        var descriptions = new LinkedHashMap<String, String>();
        for (var f : features) {
            names.put(f.featureKey, f.featureName);
            if (f.description != null && !f.description.isBlank()) descriptions.put(f.featureKey, f.description);
        }

        // ホーム (この画面・ダッシュボード・掲示板) は上の帯の近道に回す
        var groups = MenuLayout.resolve(features.stream().map(f -> f.featureKey).toList(), false)
                .stream().filter(g -> !g.id().equals("home")).toList();

        var actions = new ArrayList<MenuBoard.QuickAction>();
        addAction(actions, visible, Codes.Features.ExpenseNew, MenuLayout.Glyphs.Add, "経費を申請する", true);
        addAction(actions, visible, Codes.Features.GeneralNew, MenuLayout.Glyphs.Folder, "稟議を申請する", false);
        addAction(actions, visible, Codes.Features.Approval, MenuLayout.Glyphs.Check, "承認待ち", false);
        addAction(actions, visible, Codes.Features.Dashboard, MenuLayout.Glyphs.Dashboard, "ダッシュボード", false);
        addAction(actions, visible, Codes.Features.Board, MenuLayout.Glyphs.Message, "掲示板", false);

        int hour = LocalDateTime.now().getHour();
        var hello = hour < 11 ? "おはようございます" : hour < 18 ? "こんにちは" : "おつかれさまです";
        var company = session.currentCompany != null ? session.currentCompany.companyName : session.companyName();
        var subline = Fmt.d(LocalDate.now(), "yyyy年M月d日 (ddd)") + "   " + company + "   "
                + (user.deptName == null ? "" : user.deptName) + " / " + user.roleName();

        board.setContent(hello + "、" + user.userName + " さん", subline, actions, groups, names, descriptions);

        try {
            int waiting = session.report.getDashboard(user).totalApprovalWaitingCount();
            board.setBadge(Codes.Features.Approval, waiting);
        } catch (Exception ignored) {
            // 件数が取れなくてもメニューは使える
        }
        scroll.revalidate();
    }

    private static void addAction(ArrayList<MenuBoard.QuickAction> actions, java.util.Set<String> visible,
                                  String key, String glyph, String text, boolean emphasis) {
        if (visible.contains(key)) actions.add(new MenuBoard.QuickAction(key, glyph, text, emphasis));
    }
}
