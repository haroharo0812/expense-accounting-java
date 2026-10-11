package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.printing.ReportOutput;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.DetailBreakdownRow;
import kikan.core.models.DetailFilter;
import kikan.core.models.DetailResult;
import kikan.core.models.Partner;
import kikan.core.models.ReportCatalog;
import kikan.core.services.DetailSearchService;

import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 明細検索。
 *
 * 伝票の「明細行」を、種類をまたいで探す。
 *   仕訳・経費・請求・発注・入金充当・支払充当・手形
 *
 * 条件が多いので、先に件数だけを数えて「何件あるか」を出し、
 * 多すぎるときは絞ってもらってから一覧を出す。
 * いきなり数万件を描くと画面が固まるため。
 */
public final class DetailSearchView extends ViewBase {
    /** これを超えたら、いったん止めて絞ってもらう。 */
    private static final int ConfirmOver = 2000;

    private final DataGridView grid = Ui.grid();
    private final DataGridView breakdown = Ui.grid();

    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final ComboBox account = Ui.combo(220);
    private final ComboBox dept = Ui.combo(170);
    private final ComboBox partner = Ui.combo(200);
    private final NumericUpDown minAmount = Ui.money(130);
    private final NumericUpDown maxAmount = Ui.money(130);
    private final TextBox keyword = Ui.text(200);
    private final ComboBox limit = Ui.combo(90);

    /** C# の CheckedListBox (枠付き・クリックでチェック)。 */
    private final CheckedList sources = new CheckedList(150, 130);

    private final JLabel counts = Ui.label("", Ui.FontBold, Ui.PrimaryDark);

    private List<Account> accounts = new ArrayList<>();
    private List<Department> departments = new ArrayList<>();
    private List<Partner> partners = new ArrayList<>();
    private List<DetailBreakdownRow> breakdownRows = new ArrayList<>();

    /** 内訳を読み込み中 (表が先頭行を自動で選んでも、探す種類を絞らない)。 */
    private boolean fillingBreakdown;

    public DetailSearchView(Session session) {
        super(session);
        var header = Ui.pageHeader("明細検索",
                "仕訳・経費・請求・発注・入金・支払の明細を、種類をまたいで探します。");

        var filter = filterPanel();

        /*--- 種類ごとの内訳 ---*/
        breakdown.columns.addRange(
                Ui.col("Type", "種類", 140),
                Ui.col("Count", "件数", 90, true),
                Ui.moneyCol("Total", "金額", 150));
        breakdown.onSelectionChanged(this::narrowBySource);

        var breakdownCard = Ui.card("種類ごとの内訳");
        breakdownCard.dock(Dock.RIGHT);
        breakdownCard.width(420);
        breakdownCard.add(breakdown);
        Win.dock(breakdown, Dock.FILL);

        /*--- 明細 ---*/
        grid.columns.addRange(
                Ui.col("SlipDate", "日付", 95),
                Ui.col("SourceType", "種類", 85),
                Ui.col("SlipNo", "伝票番号", 150),
                Ui.col("Account", "科目", 140),
                Ui.col("Dept", "部門", 110),
                Ui.col("Partner", "取引先", 160),
                Ui.moneyCol("Amount", "金額", 120),
                Ui.moneyCol("TaxAmount", "消費税", 100),
                Ui.col("Description", "摘要", 300));

        var gridCard = Ui.card();
        gridCard.dock(Dock.FILL);
        gridCard.add(grid);
        Win.dock(grid, Dock.FILL);

        var bar = new WPanel().dock(Dock.TOP).height(34).back(Ui.Surface).padding(12, 6, 12, 6);
        Win.add(bar, counts, 14, 8);

        add(gridCard);
        add(breakdownCard);
        add(outputBar(grid, ReportCatalog.DetailSearch,
                () -> "明細検索",
                () -> Fmt.d(from.getValue(), "yyyy/MM/dd") + " 〜 " + Fmt.d(to.getValue(), "yyyy/MM/dd")
                        + "　" + account.getText() + "　" + dept.getText() + "　" + partner.getText()));
        add(bar);
        add(filter);
        add(header);
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private WPanel filterPanel() {
        /* C# は 1 段に横へ並べていたため、メイン画面を最小 (中の幅 約 890) にすると
           部門が「探す明細」の見出しに重なり、探す明細の一覧が右へはみ出していた。
           Java 版では 4 段に組み直し、探す明細を右上に置いて幅 850 に収める。 */
        var p = new WPanel().dock(Dock.TOP).height(164).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        int x = 14, y = 12;

        add(p, Ui.caption("日付"), x, y + 4);
        from.setValue(LocalDate.now().plusMonths(-3));
        add(p, from, x + 40, y);
        add(p, Ui.value("〜"), x + 182, y + 4);
        to.setValue(LocalDate.now());
        add(p, to, x + 204, y);

        add(p, Ui.caption("勘定科目"), x + 356, y + 4);
        add(p, account, x + 424, y);

        y += 36;
        add(p, Ui.caption("取引先"), x, y + 4);
        add(p, partner, x + 56, y);

        add(p, Ui.caption("部門"), x + 276, y + 4);
        add(p, dept, x + 316, y);

        add(p, Ui.caption("最大件数"), x + 506, y + 4);
        limit.addItems("500", "1000", "2000", "5000");
        limit.setSelectedIndex(0);
        add(p, limit, x + 574, y);

        y += 36;
        add(p, Ui.caption("金額"), x, y + 4);
        minAmount.setMaximum(new BigDecimal("999999999999"));
        add(p, minAmount, x + 40, y);
        add(p, Ui.value("〜"), x + 178, y + 4);
        maxAmount.setMaximum(new BigDecimal("999999999999"));
        add(p, maxAmount, x + 200, y);

        add(p, Ui.caption("摘要・伝票番号"), x + 350, y + 4);
        keyword.setPlaceholderText("含まれる文字");
        add(p, keyword, x + 460, y);

        y += 36;
        var search = Ui.primaryButton("検索", 90);
        Win.location(search, x, y - 1);
        search.addActionListener(e -> reloadData());
        p.add(search);

        var clear = Ui.normalButton("条件をクリア", 110);
        Win.location(clear, x + 100, y - 1);
        clear.addActionListener(e -> clearFilter());
        p.add(clear);

        /*--- 探す種類 ---*/
        add(p, Ui.caption("探す明細"), x + 680, 10);
        for (var s : Codes.DetailSources) sources.addItem(s.label(), true);
        Win.height(sources, 126);
        add(p, sources, x + 680, 30);

        return p;
    }

    /** Excel 出力・印刷・レイアウトのボタンを置く 1 段。 */
    private WPanel outputBar(DataGridView grid, String reportKey, Supplier<String> title, Supplier<String> note) {
        var p = new WPanel().dock(Dock.BOTTOM).height(46).back(Ui.Surface).padding(0, 8, 0, 0);

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(ReportOutput.buttons(this, session, grid, reportKey, title, note));

        p.add(flow);
        return p;
    }

    private static void add(Container parent, javax.swing.JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private void clearFilter() {
        from.setValue(LocalDate.now().plusMonths(-3));
        to.setValue(LocalDate.now());
        account.setSelectedIndex(0);
        dept.setSelectedIndex(0);
        partner.setSelectedIndex(0);
        minAmount.setValue(0);
        maxAmount.setValue(0);
        keyword.setText("");
        for (var i = 0; i < sources.count(); i++) sources.setItemChecked(i, true);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private DetailFilter currentFilter() {
        var picked = new ArrayList<String>();
        for (var i = 0; i < sources.count(); i++) {
            if (sources.getItemChecked(i)) picked.add(Codes.DetailSources.get(i).value());
        }

        var f = new DetailFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        f.sources = picked;
        f.accountCode = account.getSelectedIndex() > 0
                ? accounts.get(account.getSelectedIndex() - 1).accountCode : null;
        f.deptCode = dept.getSelectedIndex() > 0
                ? departments.get(dept.getSelectedIndex() - 1).deptCode : null;
        f.partnerCode = partner.getSelectedIndex() > 0
                ? partners.get(partner.getSelectedIndex() - 1).partnerCode : null;
        f.minAmount = minAmount.getValue().signum() > 0 ? minAmount.getValue() : null;
        f.maxAmount = maxAmount.getValue().signum() > 0 ? maxAmount.getValue() : null;
        f.keyword = keyword.getText() == null || keyword.getText().isBlank() ? null : keyword.getText().strip();
        int n;
        try {
            n = Integer.parseInt(limit.getText().strip());
        } catch (NumberFormatException | NullPointerException ex) {
            n = 500;
        }
        f.limit = n;
        return f;
    }

    @Override
    public void reloadData() {
        loadLookups();

        var filter = currentFilter();
        var total = new DetailSearchService.CountResult[] { new DetailSearchService.CountResult(0, BigDecimal.ZERO) };

        run(() -> {
            total[0] = session.detailSearch.count(filter);
            breakdownRows = session.detailSearch.breakdown(filter);
        });

        /* C# 版の不具合を修正: 内訳を入れ直すと先頭行が自動で選ばれ、そのたびに「探す明細」が
           その種類だけに絞られて、次の検索が狭くなっていた。読み込み中の選択は無視し、
           選択も外しておく (利用者が内訳の行を選んだときだけ絞る。先頭行も選べるように)。 */
        fillingBreakdown = true;
        try {
            breakdown.rows.clear();
            for (var b : breakdownRows) {
                breakdown.rows.add(b.sourceTypeName(), b.count, b.totalAmount);
            }
            breakdown.clearSelection();
        } finally {
            fillingBreakdown = false;
        }

        counts.setText("見つかった件数 " + Fmt.n0(total[0].count()) + " 件 / 金額の合計 " + Fmt.n0(total[0].totalAmount()) + " 円");

        /*--- 多すぎるときは、出す前に確かめる ---*/
        if (total[0].count() > ConfirmOver) {
            grid.rows.clear();
            if (!Ui.confirm(this,
                    "この条件では " + Fmt.n0(total[0].count()) + " 件あります。\n\n" +
                    "上限 " + Fmt.n0(filter.limit) + " 件まで表示します。続けますか。\n" +
                    "期間・科目・取引先などで絞ると探しやすくなります。",
                    "件数が多すぎます")) {
                counts.setText(counts.getText() + "   (一覧は表示していません)");
                return;
            }
        }

        var result = new DetailResult[] { new DetailResult() };
        run(() -> result[0] = session.detailSearch.search(filter));
        showRows(result[0]);
    }

    private void showRows(DetailResult result) {
        grid.rows.clear();
        for (var r : result.rows) {
            Ui.addRow(grid,
                    Fmt.d(r.slipDate, "yyyy-MM-dd"), r.sourceTypeName(), r.slipNo,
                    r.accountName, r.deptName, r.partnerName,
                    r.amount, r.taxAmount, r.description);
        }

        if (result.hasMore)
            counts.setText(counts.getText() + "   (上限 " + Fmt.n0(result.limit) + " 件まで表示しています)");
    }

    private void loadLookups() {
        if (!accounts.isEmpty()) return;

        run(() -> {
            accounts = session.master.listAccounts();
            departments = session.master.listDepartments();
            partners = session.master.listPartners();
        });

        account.clearItems();
        account.addItems("すべて");
        for (var a : accounts) account.addItems(a.accountCode + " " + a.accountName);
        account.setSelectedIndex(0);

        dept.clearItems();
        dept.addItems("すべて");
        for (var d : departments) dept.addItems(d.deptCode + " " + d.deptName);
        dept.setSelectedIndex(0);

        partner.clearItems();
        partner.addItems("すべて");
        for (var p : partners) partner.addItems(p.partnerCode + " " + p.partnerName);
        partner.setSelectedIndex(0);
    }

    /** 内訳の行を選ぶと、その種類だけに絞り込む。 */
    private void narrowBySource() {
        if (fillingBreakdown) return;
        var row = breakdown.getCurrentRow();
        if (row == null || row.index() < 0 || row.index() >= breakdownRows.size()) return;
        var i = row.index();

        var type = breakdownRows.get(i).sourceType;

        for (var n = 0; n < sources.count(); n++) {
            sources.setItemChecked(n, Codes.DetailSources.get(n).value().equals(type));
        }

        var filter = currentFilter();
        var result = new DetailResult[] { new DetailResult() };
        run(() -> result[0] = session.detailSearch.search(filter));
        showRows(result[0]);

        counts.setText(breakdownRows.get(i).sourceTypeName() + " : " +
                Fmt.n0(breakdownRows.get(i).count) + " 件 / " + Fmt.n0(breakdownRows.get(i).totalAmount) + " 円");
    }

    /*--- テスト用 ---*/

    /** 明細の表 (テスト用)。 */
    public DataGridView grid() {
        return grid;
    }

    /** 内訳の表 (テスト用)。 */
    public DataGridView breakdownGrid() {
        return breakdown;
    }

    /** 内訳の行 (テスト用)。 */
    public List<DetailBreakdownRow> breakdownRows() {
        return breakdownRows;
    }

    /** 件数の文言 (テスト用)。 */
    public String countsText() {
        return counts.getText();
    }

    /** 期間を入れる (テスト用)。 */
    public void setRange(LocalDate f, LocalDate t) {
        from.setValue(f);
        to.setValue(t);
    }

    /** 摘要・伝票番号の条件を入れる (テスト用)。 */
    public void setKeyword(String value) {
        keyword.setText(value);
    }

    /** 探す種類をすべてチェックし直す (テスト用)。 */
    public void checkAllSources() {
        for (var i = 0; i < sources.count(); i++) sources.setItemChecked(i, true);
    }

    /** 探す種類のチェック (テスト用)。 */
    public boolean sourceChecked(int index) {
        return sources.getItemChecked(index);
    }

    /*================================================================
     * C# の CheckedListBox
     *==============================================================*/

    /** 枠付きで、行をクリックするとチェックが切り替わる一覧。 */
    private static final class CheckedList extends JScrollPane {
        private final JPanel inner = new JPanel();
        private final List<JCheckBox> boxes = new ArrayList<>();

        CheckedList(int width, int height) {
            inner.setLayout(new BoxLayout(inner, BoxLayout.Y_AXIS));
            inner.setBackground(Color.WHITE);
            setViewportView(inner);
            setBorder(BorderFactory.createLineBorder(new Color(122, 122, 122)));
            getViewport().setBackground(Color.WHITE);
            setHorizontalScrollBarPolicy(HORIZONTAL_SCROLLBAR_NEVER);
            getVerticalScrollBar().setUnitIncrement(16);
            Win.size(this, width, height);
        }

        void addItem(String label, boolean checked) {
            var b = new JCheckBox(label, checked);
            b.setFont(Ui.FontBase);
            b.setBackground(Color.WHITE);
            b.setBorder(BorderFactory.createEmptyBorder(0, 2, 0, 2));
            /* C# の CheckedListBox の 1 行 (約 17px) に合わせ、7 行が枠に収まるようにする */
            b.setPreferredSize(new java.awt.Dimension(b.getPreferredSize().width, 17));
            b.setMaximumSize(new java.awt.Dimension(Integer.MAX_VALUE, 17));
            boxes.add(b);
            inner.add(b);
            inner.revalidate();
        }

        int count() {
            return boxes.size();
        }

        boolean getItemChecked(int i) {
            return boxes.get(i).isSelected();
        }

        void setItemChecked(int i, boolean value) {
            boxes.get(i).setSelected(value);
        }
    }
}
