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
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.DueFilter;
import kikan.core.models.DueInstrumentRow;
import kikan.core.models.DuePartnerRow;
import kikan.core.models.DueScheduleRow;
import kikan.core.models.DueSummaryRow;
import kikan.core.models.Partner;
import kikan.core.models.ReportCatalog;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.awt.Point;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 期日管理・資金繰り。
 *
 * これから期日が来る入金と支払を 1 つに並べ、
 * 「いつ、いくら出入りするか」と「残高がどう動くか」を見る。
 *
 * 上の集計で行を選ぶと、下にその内訳が出る (ドリルダウン)。
 * 集計と明細で条件を同じにしてあるので、合計は必ず一致する。
 */
public final class DueScheduleView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    private final DataGridView summary = Ui.grid();
    private final DataGridView partner = Ui.grid();
    private final DataGridView instrument = Ui.grid();
    private final DataGridView detail = Ui.grid();

    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final ComboBox unit = Ui.combo(90);
    private final ComboBox direction = Ui.combo(120);
    private final ComboBox partnerPick = Ui.combo(200);
    private final NumericUpDown opening = Ui.money(150);

    private final JLabel totals = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel alert = Ui.label("", Ui.FontBase, Ui.Danger);
    private final JLabel detailHead = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<DueSummaryRow> summaryRows = new ArrayList<>();
    private List<DuePartnerRow> partnerRows = new ArrayList<>();
    private List<DueInstrumentRow> instrumentRows = new ArrayList<>();
    private List<Partner> partners = new ArrayList<>();

    /** 選んだ行による絞り込み。null なら期間全体。 */
    private DueFilter drill;

    /** 内訳のカード。高さを画面の高さに合わせて変える。 */
    private final WPanel detailCard;

    public DueScheduleView(Session session) {
        super(session);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);

        var header = Ui.pageHeader("期日管理・資金繰り",
                "これから期日が来る入金と支払を並べ、資金の出入りを見ます。集計の行を選ぶと、その内訳が下に出ます。");

        var filter = filterPanel();

        /*--- 集計 (3 つのタブ) ---*/
        summary.columns.addRange(
                Ui.col("Bucket", "期", 120),
                Ui.col("InCount", "入金件数", 80, true),
                Ui.moneyCol("InAmount", "入金", 130),
                Ui.col("OutCount", "支払件数", 80, true),
                Ui.moneyCol("OutAmount", "支払", 130),
                Ui.moneyCol("NetAmount", "差引", 130),
                Ui.moneyCol("Balance", "残高の見込み", 140));
        summary.onSelectionChanged(this::drillBySummary);

        partner.columns.addRange(
                Ui.col("Partner", "取引先", 220),
                Ui.col("NextDue", "直近の期日", 110),
                Ui.col("Count", "件数", 70, true),
                Ui.moneyCol("InAmount", "入金", 130),
                Ui.moneyCol("OutAmount", "支払", 130),
                Ui.moneyCol("NetAmount", "差引", 130));
        partner.onSelectionChanged(this::drillByPartner);

        instrument.columns.addRange(
                Ui.col("Direction", "区分", 80),
                Ui.col("Instrument", "決済手段", 150),
                Ui.col("Count", "件数", 70, true),
                Ui.moneyCol("Amount", "金額", 140));
        instrument.onSelectionChanged(this::drillByInstrument);

        addTab("月別・週別", summary);
        addTab("取引先別", partner);
        addTab("決済手段別", instrument);

        /*--- 明細 ---*/
        detail.columns.addRange(
                Ui.col("DueDate", "期日", 100),
                Ui.col("Direction", "区分", 60),
                Ui.col("SourceType", "種類", 70),
                Ui.col("SourceNo", "伝票番号", 150),
                Ui.col("Partner", "取引先", 190),
                Ui.col("Instrument", "決済手段", 110),
                Ui.moneyCol("Amount", "金額", 130),
                Ui.col("Description", "内容", 260));

        detailCard = Ui.card("内訳");
        detailCard.dock(Dock.BOTTOM);
        detailCard.height(250);
        detailCard.add(detail);
        Win.dock(detail, Dock.FILL);

        var tabCard = Ui.card();
        tabCard.dock(Dock.FILL);
        tabCard.add(tabs);

        var bar = summaryBar();

        /* Dock=Fill を最初に足す */
        add(tabCard);
        add(detailCard);
        add(outputBar(summary, ReportCatalog.DueSchedule,
                () -> "期日管理・資金繰り",
                () -> Fmt.d(from.getValue(), "yyyy/MM/dd") + " 〜 " + Fmt.d(to.getValue(), "yyyy/MM/dd")
                        + "　" + unit.getText() + "　" + direction.getText()));
        add(bar);
        add(filter);
        add(header);
    }

    /** 高さに合わせて、下の「内訳」を 150〜250 の間で縮める (C# は 250 で固定)。 */
    @Override
    public void doLayout() {
        if (detailCard != null) {
            int h = Math.clamp((getHeight() - 300) / 2, 150, 250);
            if (Win.heightOf(detailCard) != h) Win.height(detailCard, h);
        }
        super.doLayout();
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private void addTab(String title, JComponent content) {
        var page = new WPanel().back(Color.WHITE).padding(8);
        Win.dock(content, Dock.FILL);
        page.add(content);
        tabs.addTab(title, page);
    }

    private WPanel filterPanel() {
        /* C# は 1 段に並べていて幅が 1240 ほど要り、メイン画面を最小 (中の幅 約 890) にすると
           「表示」ボタンがはみ出していた。Java 版では 2 段に分ける。 */
        var p = new WPanel().dock(Dock.TOP).height(94).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(p, Ui.caption("期間"), x, 14); x += 40;
        from.setValue(LocalDate.now().withDayOfMonth(1));
        Win.add(p, from, x, 10); x += 138;
        Win.add(p, Ui.value("〜"), x, 14); x += 22;
        to.setValue(from.getValue().plusMonths(6));
        Win.add(p, to, x, 10); x += 142;

        Win.add(p, Ui.caption("単位"), x, 14); x += 38;
        unit.addItems("月別", "週別");
        unit.setSelectedIndex(0);
        Win.add(p, unit, x, 10); x += 100;

        Win.add(p, Ui.caption("区分"), x, 14); x += 38;
        direction.addItems("入金と支払", "入金のみ", "支払のみ");
        direction.setSelectedIndex(0);
        Win.add(p, direction, x, 10);

        /*--- 2 段目 ---*/
        x = 14;
        Win.add(p, Ui.caption("取引先"), x, 50); x += 50;
        Win.add(p, partnerPick, x, 46); x += 210;

        Win.add(p, Ui.caption("期首の残高"), x, 50); x += 78;
        opening.setMaximum(new BigDecimal("999999999999"));
        opening.setMinimum(new BigDecimal("-999999999999"));
        Win.add(p, opening, x, 46); x += 160;

        var show = Ui.primaryButton("表示", 80);
        Win.location(show, x, 45);
        show.addActionListener(e -> {
            drill = null;
            reloadData();
        });
        p.add(show);

        return p;
    }

    private WPanel summaryBar() {
        /* C# は内訳の見出しを右端から 420 の位置に置いていて、幅が狭いと合計の文に重なった。
           Java 版では 3 段 (合計 / 注意 / 内訳の見出し) に分け、解除ボタンだけ右寄せにする。 */
        var p = new WPanel().dock(Dock.TOP).height(66).back(Ui.Surface).padding(12, 6, 12, 6);

        Win.location(totals, 14, 4);
        Win.location(alert, 14, 24);
        Win.location(detailHead, 14, 44);
        p.add(totals);
        p.add(alert);
        p.add(detailHead);

        var clear = Ui.normalButton("絞り込みを解除", 130);
        Win.location(clear, 200 - 150, 7);
        Win.anchor(clear, Win.Anchor.TOP, Win.Anchor.RIGHT);
        clear.putClientProperty("win.anchorGap", new Point(20, 0));
        clear.addActionListener(e -> {
            drill = null;
            loadDetail();
        });
        p.add(clear);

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

    /*================================================================
     * 読み込み
     *==============================================================*/

    /** 画面の条件から、集計に渡す絞り込みを作る。 */
    private DueFilter currentFilter() {
        var f = new DueFilter();
        f.from = from.getValue();
        f.to = to.getValue();
        f.direction = switch (direction.getSelectedIndex()) {
            case 1 -> Codes.DueIn;
            case 2 -> Codes.DueOut;
            default -> null;
        };
        f.partnerCode = partnerPick.getSelectedIndex() > 0
                ? partners.get(partnerPick.getSelectedIndex() - 1).partnerCode : null;
        f.unit = unit.getSelectedIndex() == 1 ? "WEEK" : "MONTH";
        f.openingBalance = opening.getValue();
        return f;
    }

    @Override
    public void reloadData() {
        run(() -> {
            if (partners.isEmpty()) {
                partners = session.master.listPartners();
                partnerPick.clearItems();
                partnerPick.addItems("すべて");
                for (var p : partners) partnerPick.addItems(p.partnerCode + " " + p.partnerName);
                partnerPick.setSelectedIndex(0);
            }

            var f = currentFilter();
            summaryRows = session.dueSchedule.summary(f);
            partnerRows = session.dueSchedule.byPartner(f);
            instrumentRows = session.dueSchedule.byInstrument(f);
        });

        /*--- 月別・週別 ---*/
        summary.rows.clear();
        for (var s : summaryRows) {
            summary.rows.add(s.bucketName(), s.inCount, s.inAmount, s.outCount, s.outAmount,
                    s.netAmount(), s.balance);
        }

        /*--- 取引先別 ---*/
        partner.rows.clear();
        for (var p : partnerRows) {
            partner.rows.add(p.partnerName, Fmt.d(p.nextDueDate, "yyyy-MM-dd"), p.count,
                    p.inAmount, p.outAmount, p.netAmount());
        }

        /*--- 決済手段別 ---*/
        instrument.rows.clear();
        for (var i : instrumentRows) {
            instrument.rows.add(i.directionName(), i.instrumentName(), i.count, i.amount);
        }

        var inTotal = Dec.sum(summaryRows, s -> s.inAmount);
        var outTotal = Dec.sum(summaryRows, s -> s.outAmount);
        totals.setText("入金の予定 " + Fmt.n0(inTotal) + " 円 / 支払の予定 " + Fmt.n0(outTotal) + " 円 / "
                + "差引 " + Fmt.n0(inTotal.subtract(outTotal)) + " 円 / "
                + "期末の見込み残高 " + Fmt.n0(opening.getValue().add(inTotal).subtract(outTotal)) + " 円");

        showAlerts();
        loadDetail();
    }

    /** 期日が近いもの・過ぎたものを、上に一言で出す。 */
    private void showAlerts() {
        var holder = new ArrayList<List<DueScheduleRow>>();
        holder.add(new ArrayList<>());
        run(() -> holder.set(0, session.dueSchedule.alerts(LocalDate.now(), session.notes.alertDays())));
        var alerts = holder.get(0);

        var overdue = alerts.stream().filter(DueScheduleRow::isOverdue).toList();
        var soon = alerts.stream().filter(a -> !a.isOverdue()).toList();

        if (overdue.isEmpty() && soon.isEmpty()) {
            alert.setText("");
            return;
        }

        var parts = new ArrayList<String>();
        if (!overdue.isEmpty())
            parts.add("期日を過ぎています : " + overdue.size() + " 件 (" + Fmt.n0(Dec.sum(overdue, a -> a.amount)) + " 円)");
        if (!soon.isEmpty())
            parts.add("まもなく期日 : " + soon.size() + " 件 (" + Fmt.n0(Dec.sum(soon, a -> a.amount)) + " 円)");

        alert.setText(String.join("　　", parts));
        alert.setForeground(!overdue.isEmpty() ? Ui.Danger : Ui.TextSub);
    }

    /*================================================================
     * ドリルダウン
     *==============================================================*/

    private void drillBySummary() {
        if (tabs.getSelectedIndex() != 0) return;
        var row = summary.getCurrentRow();
        if (row == null || row.index() < 0 || row.index() >= summaryRows.size()) return;

        var s = summaryRows.get(row.index());
        var f = currentFilter();
        f.from = s.bucket;
        f.to = "WEEK".equals(s.unit) ? s.bucket.plusDays(6) : s.bucket.plusMonths(1).plusDays(-1);

        drill = f;
        loadDetail(s.bucketName() + " の内訳");
    }

    private void drillByPartner() {
        if (tabs.getSelectedIndex() != 1) return;
        var row = partner.getCurrentRow();
        if (row == null || row.index() < 0 || row.index() >= partnerRows.size()) return;

        var p = partnerRows.get(row.index());
        var f = currentFilter();
        f.partnerCode = p.partnerCode;

        drill = f;
        loadDetail(p.partnerName + " の内訳");
    }

    private void drillByInstrument() {
        if (tabs.getSelectedIndex() != 2) return;
        var row = instrument.getCurrentRow();
        if (row == null || row.index() < 0 || row.index() >= instrumentRows.size()) return;

        var r = instrumentRows.get(row.index());
        var f = currentFilter();
        f.direction = r.direction;
        f.instrumentType = r.instrumentType;

        drill = f;
        loadDetail(r.directionName() + " / " + r.instrumentName() + " の内訳");
    }

    private void loadDetail() {
        loadDetail(null);
    }

    private void loadDetail(String head) {
        var holder = new ArrayList<List<DueScheduleRow>>();
        holder.add(new ArrayList<>());
        run(() -> holder.set(0, session.dueSchedule.list(drill != null ? drill : currentFilter())));
        var rows = holder.get(0);

        detail.rows.clear();
        for (var r : rows) {
            var i = Ui.addRow(detail,
                    Fmt.d(r.dueDate, "yyyy-MM-dd"), r.directionName(), r.sourceTypeName(),
                    r.sourceNo, r.partnerName, r.instrumentName(),
                    r.amount, r.description);

            if (r.isOverdue()) detail.rows.get(i).defaultCellStyle.foreColor = Ui.Danger;
        }

        detailHead.setText(drill == null
                ? "この期間の明細 " + rows.size() + " 件"
                : (head != null ? head : "選んだ行") + " — " + rows.size() + " 件 / 合計 " + Fmt.n0(Dec.sum(rows, r -> r.amount)) + " 円");
    }

    /*--- テスト用 ---*/

    /** 集計の行 (テスト用)。 */
    public List<DueSummaryRow> summaryRows() {
        return summaryRows;
    }

    /** 明細の表 (テスト用)。 */
    public DataGridView detailGrid() {
        return detail;
    }

    /** 集計の表 (テスト用)。 */
    public DataGridView summaryGrid() {
        return summary;
    }

    /** 見出しの文言 (テスト用)。 */
    public String detailHeadText() {
        return detailHead.getText();
    }

    /** 合計の文言 (テスト用)。 */
    public String totalsText() {
        return totals.getText();
    }

    /** 単位 (0 = 月別, 1 = 週別) を選ぶ (テスト用)。 */
    public void setUnit(int index) {
        unit.setSelectedIndex(index);
    }

    /** タブ (テスト用)。 */
    public JTabbedPane tabs() {
        return tabs;
    }
}
