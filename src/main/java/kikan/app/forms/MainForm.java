package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.SideNav;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.data.ConnectionStrings;
import kikan.core.models.Codes;
import kikan.core.models.ExpenseRequest;
import kikan.core.models.Feature;
import kikan.core.models.GeneralRequest;
import kikan.core.models.Journal;
import kikan.core.navigation.MenuLayout;

import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.Timer;
import javax.swing.WindowConstants;
import java.awt.Color;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.Frame;
import java.awt.GradientPaint;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.geom.Rectangle2D;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * メイン画面。上部バー・左のメニュー・中央の画面・下の状態表示。
 * C# 版の MainForm と同じ構成。
 */
public final class MainForm extends JFrame {
    private final Session session;
    private final WPanel root = new WPanel();
    private final WPanel content = new WPanel().dock(Dock.FILL).back(Ui.Surface);
    private final SideNav nav = new SideNav();
    private final Map<String, ViewBase> views = new HashMap<>();
    private final JLabel statusLabel = new JLabel();

    private String currentKey = "";
    private final List<Runnable> logoutRequested = new ArrayList<>();
    private final List<Runnable> windowClosed = new ArrayList<>();
    private boolean closed;

    public MainForm(Session session) {
        this.session = session;

        setContentPane(root);
        root.setFont(Ui.FontBase);
        root.setBackground(Ui.Surface);
        Ui.applyIcon(this);
        setMinimumSize(new Dimension(1180, 720));
        setSize(1400, 860);
        setLocationRelativeTo(null);
        setExtendedState(Frame.MAXIMIZED_BOTH);
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                closeWindow();
            }
        });

        statusLabel.setFont(Ui.FontSub);
        statusLabel.setForeground(Ui.TextSub);
        Win.dock(statusLabel, Dock.FILL);
        Win.padding(statusLabel, 12, 0, 0, 0);

        nav.onItemClicked(this::navigate);

        buildShell();
        startEdiScheduler();
    }

    /** ログアウトが要求されたとき。画面の切り替えは ShellContext が行う。 */
    public void onLogoutRequested(Runnable handler) {
        logoutRequested.add(handler);
    }

    /** 閉じたとき (C# の FormClosed)。 */
    public void onWindowClosed(Runnable handler) {
        windowClosed.add(handler);
    }

    /** 閉じる (C# の Close)。 */
    public void closeWindow() {
        if (closed) return;
        closed = true;
        if (ediTimer != null) ediTimer.stop();
        setVisible(false);
        dispose();
        for (var h : List.copyOf(windowClosed)) h.run();
    }

    /*================================================================
     * EDI のスケジュール実行
     *
     * アプリを開いている間だけ動く簡易スケジューラ。
     * 常時稼働させたい場合は、コンソール版 (EdiRunner) を
     * Windows のタスクスケジューラに登録する。
     * 複数の端末で同時に動いても、実行対象は DB 側で 1 件ずつ確保するため二重処理にならない。
     *==============================================================*/

    private Timer ediTimer;
    private boolean ediRunning;

    private void startEdiScheduler() {
        // 実行する権限があり、スケジュール実行の連携が登録されている場合だけ動かす
        if (!session.currentUser().isAccountingStaff()) return;

        ediTimer = new Timer(60_000, e -> runDueEdi());
        ediTimer.start();
    }

    private void runDueEdi() {
        if (ediRunning) return;
        ediRunning = true;

        try {
            var jobs = session.edi.runDue();
            if (jobs.isEmpty()) return;

            var failed = jobs.stream().filter(j -> j.isFailure()).count();
            var now = Fmt.d(LocalDateTime.now(), "HH:mm");
            setStatusMessage(failed == 0
                    ? "EDI 連携を " + jobs.size() + " 件実行しました (" + now + ")"
                    : "EDI 連携で " + failed + " 件の失敗があります (" + now + ")");
        } catch (Exception ex) {
            // スケジュール実行の失敗で画面を止めない。内容はステータスバーに出す
            setStatusMessage("EDI 連携の実行でエラー : " + ex.getMessage());
        } finally {
            ediRunning = false;
        }
    }

    private void setStatusMessage(String text) {
        if (closed) return;
        statusLabel.setText(text);
    }

    /**
     * ログイン中の利用者に合わせて画面全体を組み立てる。
     * ログアウト → 別の利用者でログインした場合にも呼び直す。
     */
    private void buildShell() {
        setTitle("ワークフロー型基幹システム - " + session.companyName());

        root.removeAll();
        views.clear();
        content.removeAll();

        // WinForms と同じく、後から加えたもの (背面) から端に沿わせる。
        // 上部バーと状態表示を画面の幅いっぱいにし、左のメニューはその間に収める
        root.add(content);
        root.add(nav);
        buildStatusBar();
        buildTopBar();
        buildNav();

        navigate(MenuLayout.HomeKey);
    }

    /*================================================================
     * 上部バー
     *==============================================================*/

    private void buildTopBar() {
        var top = new TopBar();
        Win.dock(top, Dock.TOP);
        Win.height(top, 58);

        var menuButton = new BarButton(MenuLayout.Glyphs.Menu, null);
        Win.size(menuButton, 44, 40);
        menuButton.setToolTipText("メニューの幅を切り替えます (アイコンだけの表示)");
        menuButton.onClick(() -> nav.setCompact(!nav.isCompact()));
        top.add(menuButton);

        var u = session.currentUser();
        top.title = "ワークフロー型基幹システム";
        top.company = session.currentCompany != null
                ? session.currentCompany.companyName + (session.currentCompany.isParent ? "  (親会社)" : "")
                : session.companyName();
        top.userName = u.userName;
        top.userSub = (u.deptName == null ? "" : u.deptName) + " / " + u.roleName();

        var pwButton = new BarButton(MenuLayout.Glyphs.Key, "パスワード変更");
        pwButton.onClick(() -> {
            var f = new ChangePasswordForm(session);
            f.showDialog(this);
        });
        top.add(pwButton);

        var logoutButton = new BarButton(MenuLayout.Glyphs.Logout, "ログアウト");
        logoutButton.onClick(this::logout);
        top.add(logoutButton);

        top.arrange = () -> {
            Win.location(menuButton, 8, (top.getHeight() - Win.heightOf(menuButton)) / 2);
            Win.location(logoutButton, top.getWidth() - Win.widthOf(logoutButton) - 14, (top.getHeight() - Win.heightOf(logoutButton)) / 2);
            Win.location(pwButton, top.getWidth() - Win.widthOf(logoutButton) - 14 - Win.widthOf(pwButton) - 6,
                    (top.getHeight() - Win.heightOf(logoutButton)) / 2);
            top.userRight = top.getWidth() - Win.widthOf(logoutButton) - 14 - Win.widthOf(pwButton) - 6 - 18;
        };

        root.add(top);
    }

    /** 上部バーの地 (グラデーション・ロゴ・会社名の札・利用者の丸)。ボタンは子部品。 */
    private static final class TopBar extends WPanel {
        String title = "";
        String company = "";
        String userName = "";
        String userSub = "";
        int userRight;
        /** 大きさが変わったときにボタンを置き直す (C# の Resize)。 */
        Runnable arrange;

        @Override
        public void doLayout() {
            if (arrange != null) arrange.run();
            super.doLayout();
        }

        private static final Font TitleFont = Ui.font("Yu Gothic UI", 12.5f, Font.BOLD);
        private static final Font AvatarFont = Ui.font("Yu Gothic UI", 11f, Font.BOLD);

        TopBar() {
            setOpaque(true);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            var g = (Graphics2D) g0.create();
            try {
                g.setPaint(new GradientPaint(0, 0, new Color(14, 42, 72), getWidth(), 0, new Color(23, 78, 128)));
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);

                // ロゴ (角丸の札にチェック) と名前
                var logo = new Rectangle(60, (getHeight() - 32) / 2, 32, 32);
                g.setColor(new Color(0, 150, 130));
                g.fill(Ui.roundedRect(logo, 10));
                Ui.drawGlyph(g, MenuLayout.Glyphs.Accept, 12f, Color.WHITE, logo);

                g.setFont(TitleFont);
                var fmTitle = g.getFontMetrics();
                int titleW = fmTitle.stringWidth(title);
                g.setColor(Color.WHITE);
                g.drawString(title, logo.x + logo.width + 10, (getHeight() - fmTitle.getHeight()) / 2 + fmTitle.getAscent());

                // 会社名の札
                if (company != null && !company.isEmpty()) {
                    var fmSub = g.getFontMetrics(Ui.FontSub);
                    int cw = fmSub.stringWidth(company);
                    var chip = new Rectangle(logo.x + logo.width + 22 + titleW, (getHeight() - 26) / 2, cw + 34, 26);
                    g.setColor(new Color(255, 255, 255, 40));
                    g.fill(Ui.roundedRect(chip, 26));
                    Ui.drawGlyph(g, MenuLayout.Glyphs.Building, 8.5f, new Color(190, 220, 245),
                            new Rectangle2D.Float(chip.x + 6, chip.y, 18, chip.height));
                    g.setFont(Ui.FontSub);
                    g.setColor(new Color(225, 238, 250));
                    g.drawString(company, chip.x + 26, chip.y + (chip.height - fmSub.getHeight()) / 2 + fmSub.getAscent());
                }

                // 利用者 : 名前の 1 文字目を丸に入れる
                if (userRight > 0 && userName != null && !userName.isEmpty()) {
                    var fmBold = g.getFontMetrics(Ui.FontBold);
                    var fmSub = g.getFontMetrics(Ui.FontSub);
                    int textW = Math.max(fmBold.stringWidth(userName), fmSub.stringWidth(userSub));
                    int textX = userRight - textW;
                    var avatar = new Rectangle(textX - 42, (getHeight() - 34) / 2, 34, 34);
                    g.setColor(new Color(232, 240, 248));
                    g.fillOval(avatar.x, avatar.y, avatar.width, avatar.height);
                    Ui.drawString(g, userName.substring(0, 1), AvatarFont, Ui.PrimaryDark, avatar,
                            kikan.app.win.CellStyle.Align.CENTER, true);

                    g.setFont(Ui.FontBold);
                    g.setColor(Color.WHITE);
                    g.drawString(userName, textX, getHeight() / 2 - fmBold.getHeight() + 2 + fmBold.getAscent());
                    g.setFont(Ui.FontSub);
                    g.setColor(new Color(180, 205, 230));
                    g.drawString(userSub, textX, getHeight() / 2 + fmSub.getAscent());
                }
            } finally {
                g.dispose();
            }
        }
    }

    /** 上部バーのボタン (アイコン + 文字)。文字が null ならアイコンだけ。 */
    private static final class BarButton extends JComponent {
        private final String glyph;
        private final String label;
        private boolean hover;
        private final List<Runnable> clicks = new ArrayList<>();

        BarButton(String glyph, String label) {
            this.glyph = glyph;
            this.label = label;
            setOpaque(false);
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            setFont(Ui.FontSub);
            if (label != null) {
                int w = getFontMetrics(Ui.FontSub).stringWidth(label) + 12;
                Win.size(this, w + 44, 34);
            }
            addMouseListener(new MouseAdapter() {
                @Override
                public void mouseEntered(MouseEvent e) {
                    hover = true;
                    repaint();
                }

                @Override
                public void mouseExited(MouseEvent e) {
                    hover = false;
                    repaint();
                }

                @Override
                public void mouseClicked(MouseEvent e) {
                    if (e.getButton() == MouseEvent.BUTTON1) for (var c : List.copyOf(clicks)) c.run();
                }
            });
        }

        void onClick(Runnable r) {
            clicks.add(r);
        }

        @Override
        protected void paintComponent(Graphics g0) {
            var g = (Graphics2D) g0.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_LCD_HRGB);
                var r = new Rectangle(0, 0, getWidth() - 1, getHeight() - 1);
                g.setColor(new Color(255, 255, 255, hover ? 60 : label == null ? 0 : 24));
                g.fill(Ui.roundedRect(r, 10));

                if (label == null) {
                    Ui.drawGlyph(g, glyph, 13f, Color.WHITE, r);
                    return;
                }
                Ui.drawGlyph(g, glyph, 10f, Color.WHITE, new Rectangle2D.Float(8, 0, 22, getHeight()));
                g.setFont(getFont());
                g.setColor(Color.WHITE);
                var fm = g.getFontMetrics();
                g.drawString(label, 32, (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            } finally {
                g.dispose();
            }
        }
    }

    private void buildStatusBar() {
        var bar = new WPanel().dock(Dock.BOTTOM).height(26).back(Color.WHITE).topLine(Ui.Border);
        bar.add(statusLabel);
        root.add(bar);
        updateStatus();
    }

    private void updateStatus() {
        String periodText;
        try {
            var period = session.master.findPeriodByDate(LocalDate.now());
            periodText = period == null
                    ? "会計期間が未登録です"
                    : period.displayName() + " : " + (period.isClosed() ? "締め済み" : "オープン");
        } catch (Exception ex) {
            periodText = "会計期間が未登録です";
        }

        var company = session.currentCompany != null
                ? session.currentCompany.companyName + (session.currentCompany.isParent ? " (親会社)" : "") + "   |   "
                : "";

        statusLabel.setText(company + "会計年度 " + session.currentFiscalYear() + "年度   |   " + periodText
                + "   |   接続先 " + describeServer());
    }

    private String describeServer() {
        try {
            return ConnectionStrings.describe(session.db.connectionString());
        } catch (Exception ex) {
            return "-";
        }
    }

    /*================================================================
     * ナビゲーション
     *==============================================================*/

    /**
     * メニューを組み立てる。表示する機能は m_feature のロール既定と、
     * 利用者ごとの表示設定 (m_user_feature) から決まる。
     * 並べ方は {@link MenuLayout} (業務の流れ順・区分の統合) に従う。
     */
    private void buildNav() {
        List<Feature> features;
        try {
            var visible = session.visibleFeatures();
            features = new ArrayList<>(session.features.listFeatures().stream()
                    .filter(f -> visible.contains(f.featureKey)).toList());
            features.sort(Comparator.comparingInt(f -> f.displayOrder));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            features = new ArrayList<>();
        }

        var names = new LinkedHashMap<String, String>();
        var descriptions = new LinkedHashMap<String, String>();
        for (var f : features) {
            names.put(f.featureKey, f.featureName);
            if (f.description != null && !f.description.isBlank()) descriptions.put(f.featureKey, f.description);
        }
        descriptions.put(MenuLayout.HomeKey, "使える機能を、業務の流れの順にアイコンで一覧します。");

        nav.setMenu(MenuLayout.resolve(features.stream().map(f -> f.featureKey).toList()), names, descriptions);
        updateBadges();
    }

    /** 承認待ちの件数をメニューに出す。 */
    private void updateBadges() {
        try {
            if (!session.canSee(Codes.Features.Approval)) return;
            nav.setBadge(Codes.Features.Approval, session.report.getDashboard(session.currentUser()).totalApprovalWaitingCount());
        } catch (Exception ignored) {
            // 件数が取れなくてもメニューは使える
        }
    }

    /** 画面を切り替える。必要になった時点で生成する。 */
    public void navigate(String key) {
        try {
            switch (key) {
                case Codes.Features.ExpenseNew -> {
                    openNewExpense();
                    return;
                }
                case Codes.Features.GeneralNew -> {
                    openNewGeneralRequest();
                    return;
                }
                case Codes.Features.AccVoucher -> {
                    openNewVoucher();
                    return;
                }
                default -> { }
            }

            var view = views.get(key);
            if (view == null) {
                view = createView(key);
                if (view == null) return;
                view.onNavigateRequested(this::navigate);
                views.put(key, view);
            }

            if (view.getParent() != content) {
                content.removeAll();
                content.add(view);
            } else {
                for (var c : content.getComponents()) c.setVisible(false);
                view.setVisible(true);
            }
            content.revalidate();
            content.repaint();

            Ui.busy(this, view::reloadData);

            currentKey = key;
            nav.setSelectedKey(key);
            if (key.equals(MenuLayout.HomeKey) || key.equals(Codes.Features.Approval) || key.equals(Codes.Features.Dashboard))
                updateBadges();
            updateStatus();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 現在の画面を再読み込みする。 */
    public void refreshCurrent() {
        var v = views.get(currentKey);
        if (v != null) Ui.busy(this, v::reloadData);
        updateStatus();
    }

    /** いま表示している画面の機能キー。 */
    public String currentKey() {
        return currentKey;
    }

    /**
     * 機能キーに対応する画面を作る。
     *
     * 画面を PNG に撮る道具 (動作確認・説明書のスクリーンショット) からも
     * 同じ対応を使えるよう static にしてある。
     */
    public static ViewBase createView(Session session, String key) {
        return switch (key) {
            case MenuLayout.HomeKey -> new BusinessMenuView(session);
            case Codes.Features.Dashboard -> new DashboardView(session);
            case Codes.Features.ExpenseList -> new ExpenseListView(session);
            case Codes.Features.GeneralList -> new GeneralRequestListView(session);
            case Codes.Features.Approval -> new ApprovalInboxView(session);
            case Codes.Features.AccJournalize -> new JournalizeView(session);
            case Codes.Features.AccJournal -> new JournalListView(session);
            case Codes.Features.AccPayable -> new PayableView(session);
            case Codes.Features.ProcQuotation -> new QuotationListView(session);
            case Codes.Features.ProcOrder -> new PurchaseOrderListView(session);
            case Codes.Features.SalesProduct -> new ProductListView(session);
            case Codes.Features.SalesQuote -> new SalesQuotationListView(session);
            case Codes.Features.SalesProfit -> new SalesProfitView(session);
            case Codes.Features.ConstProject -> new ProjectListView(session);
            case Codes.Features.ConstLabor -> new ProjectLaborView(session);
            case Codes.Features.ConstProgress -> new ProjectProgressView(session);
            case Codes.Features.ConstCost -> new ProjectCostView(session);
            case Codes.Features.MfgLot -> new LotListView(session);
            case Codes.Features.MfgInventory -> new InventoryView(session);
            case Codes.Features.MfgProcess -> new ProcessListView(session);
            case Codes.Features.Board -> new BulletinView(session);
            case Codes.Features.Task -> new TaskListView(session);
            case Codes.Features.HrEmployee -> new EmployeeListView(session);
            case Codes.Features.HrPayroll -> new PayrollView(session);
            case Codes.Features.HrWithholding -> new WithholdingSlipView(session);
            case Codes.Features.HrAssignment -> new AssignmentView(session);
            case Codes.Features.BiBudget -> new BudgetView(session);
            case Codes.Features.BiVariance -> new VarianceView(session);
            case Codes.Features.BiManagement -> new ManagementView(session);
            case Codes.Features.BiDashboard -> new BiDashboardView(session);
            case Codes.Features.BiExport -> new BiExportView(session);
            case Codes.Features.ArInvoice -> new InvoiceListView(session);
            case Codes.Features.ArReceipt -> new ReceiptListView(session);
            case Codes.Features.ProcEdi -> new EdiView(session);
            case Codes.Features.TaxReturn -> new TaxReturnView(session);
            case Codes.Features.RepTrial -> new TrialBalanceView(session);
            case Codes.Features.RepLedger -> new LedgerView(session);
            case Codes.Features.RepStatement -> new StatementView(session);
            case Codes.Features.RepExpense -> new ExpenseSummaryView(session);
            case Codes.Features.Closing -> new ClosingView(session);
            case Codes.Features.Master -> new MasterView(session);
            case Codes.Features.Audit -> new AuditLogView(session);

            /*--- グループ会社・連結 (親会社でログインしたときだけ出る) ---*/
            case Codes.Features.GroupCompany -> new GroupCompanyView(session);
            case Codes.Features.ConsolPackage -> new ConsolidationView(session);
            case Codes.Features.ConsolWorksheet -> new ConsolWorksheetView(session);
            case Codes.Features.ConsolBi -> new GroupBiView(session);
            case Codes.Features.ConsolTax -> new GroupTaxView(session);

            /*--- 分散処理 ---*/
            case Codes.Features.ClusterMonitor -> new ClusterMonitorView(session);

            /*--- 工事 ---*/
            case Codes.Features.ConstEstimate -> new EstimateListView(session);
            case Codes.Features.ConstKeishin -> new KeishinView(session);
            case Codes.Features.ConstAcceptance -> new AcceptanceView(session);

            /*--- 期日管理・明細検索 ---*/
            case Codes.Features.FinNote -> new NoteView(session);
            case Codes.Features.FinDueSchedule -> new DueScheduleView(session);
            case Codes.Features.RepDetail -> new DetailSearchView(session);
            case Codes.Features.RepLayout -> new ReportLayoutView(session);

            /*--- EB データ (銀行の入出金明細) ---*/
            case Codes.Features.ArEbImport -> new EbImportView(session);
            case Codes.Features.ArEbFormat -> new EbFormatView(session);

            /*--- データベースの負荷と使用状況 ---*/
            case Codes.Features.SysDbLoad -> new DbLoadView(session);
            case Codes.Features.SysDbUsage -> new DbUsageView(session);

            /*--- 製造 ---*/
            case Codes.Features.MfgPlan -> new ProductionPlanView(session);
            case Codes.Features.MfgMrp -> new MrpView(session);
            case Codes.Features.MfgLoad -> new WorkcenterLoadView(session);
            case Codes.Features.MfgSubcontract -> new SubcontractView(session);

            /*--- 製造小売 (SPA) ---*/
            case Codes.Features.SpaStore -> new StoreView(session);
            case Codes.Features.SpaSalesPlan -> new SalesPlanView(session);
            case Codes.Features.SpaSellThrough -> new SellThroughView(session);

            /*--- 導入残高・デモデータの切替 ---*/
            case Codes.Features.AccOpening -> new OpeningView(session);
            case Codes.Features.SysDemoData -> new DemoDataView(session);

            default -> null;
        };
    }

    private ViewBase createView(String key) {
        return createView(session, key);
    }

    private void openNewExpense() {
        var user = session.currentUser();
        var req = new ExpenseRequest();
        req.applicantUserId = user.userId;
        req.applicantName = user.userName;
        req.deptCode = user.deptCode;
        req.deptName = user.deptName;
        req.requestDate = LocalDate.now();
        req.status = Codes.ReqDraft;

        var f = new ExpenseEditForm(session, req);
        if (f.showDialog(this) == DialogResult.OK) {
            navigate(Codes.Features.ExpenseList);
            refreshCurrent();
        }
    }

    /** 稟議などの汎用申請を新規作成する。 */
    private void openNewGeneralRequest() {
        try {
            var picker = new RequestTypePickerForm(session);
            if (picker.showDialog(this) != DialogResult.OK || picker.selectedType() == null) return;

            var user = session.currentUser();
            var type = picker.selectedType();
            var req = new GeneralRequest();
            req.requestTypeCode = type.requestTypeCode;
            req.typeName = type.typeName;
            req.applicantUserId = user.userId;
            req.applicantName = user.userName;
            req.deptCode = user.deptCode;
            req.deptName = user.deptName;
            req.requestDate = LocalDate.now();

            var f = new GeneralRequestEditForm(session, req, type);
            if (f.showDialog(this) == DialogResult.OK) {
                navigate(Codes.Features.GeneralList);
                refreshCurrent();
            }
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 振替伝票を新規に起票する。 */
    private void openNewVoucher() {
        try {
            var journal = new Journal();
            journal.journalDate = LocalDate.now();
            journal.journalType = Codes.JnlNormal;
            journal.status = Codes.JnlDraft;

            var f = new VoucherEntryForm(session, journal, false);
            if (f.showDialog(this) == DialogResult.OK) refreshCurrent();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private void logout() {
        if (!Ui.confirm(this, "ログアウトしますか?")) return;

        try {
            session.auth.logout(session.currentUser());
        } catch (Exception ignored) {
            // 記録失敗は無視
        }

        session.clearUser();
        session.reloadConfig();

        for (var h : List.copyOf(logoutRequested)) h.run();
    }

    /*--- 動作確認用 ---*/

    /** いま中央に出している画面。 */
    public ViewBase currentView() {
        return views.get(currentKey);
    }

    public SideNav nav() {
        return nav;
    }

    public String statusText() {
        return statusLabel.getText();
    }
}
