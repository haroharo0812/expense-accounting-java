package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Estimate;
import kikan.core.models.EstimateFilter;
import kikan.core.models.EstimateLine;
import kikan.core.models.ProjectBudget;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * 積算の一覧。確定した積算は、販売見積 (提出用) と工事実行予算 (原価の目標)
 * のどちらにも渡せる。
 */
public final class EstimateListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox status = Ui.combo(120);
    private final TextBox keyword = Ui.text(180);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Estimate> rows = new ArrayList<>();

    public EstimateListView(Session session) {
        super(session);
        var header = Ui.pageHeader("積算",
                "内訳書を作って工事価格を求めます。確定すると、見積と実行予算へそのまま渡せます。");

        grid.columns.addRange(
                Ui.col("No", "積算番号", 130),
                Ui.col("Date", "積算日", 100),
                Ui.col("Title", "件名", 260),
                Ui.col("Partner", "発注者", 160),
                Ui.col("Type", "工事種別", 120),
                Ui.moneyCol("Direct", "直接工事費", 130),
                Ui.moneyCol("Net", "工事価格(税抜)", 140),
                Ui.moneyCol("Total", "工事費(税込)", 140),
                Ui.col("Margin", "予定粗利率", 110, true),
                Ui.col("Status", "状態", 80),
                Ui.col("Link", "連携", 120));
        grid.onCellDoubleClick(e -> { if (e.rowIndex >= 0) edit(false); });

        var card = Ui.card("積算一覧");
        card.dock(Dock.FILL);
        card.add(grid);

        add(card);
        add(buildBottom());
        add(buildFilter());
        add(header);
    }

    private WPanel buildFilter() {
        var panel = new WPanel().dock(Dock.TOP).height(46).back(Ui.Surface);
        var x = new int[] {0};
        java.util.function.BiConsumer<JComponent, Integer> add = (c, width) -> {
            Win.add(panel, c, x[0], 10);
            x[0] += width;
        };

        add.accept(Ui.caption("状態"), 40);
        status.addItems("すべて", "作成中", "確定", "取消");
        status.setSelectedIndex(0);
        status.onSelectedIndexChanged(this::reloadData);
        add.accept(status, 134);

        add.accept(Ui.caption("積算日"), 52);
        from.setValue(LocalDate.of(LocalDate.now().getYear(), 1, 1));
        add.accept(from, 138);
        add.accept(Ui.value("〜"), 22);
        to.setValue(LocalDate.now());
        add.accept(to, 142);

        var keywordCaption = Ui.caption("キーワード");
        add.accept(keywordCaption, 70);
        keyword.setPlaceholderText("件名・積算番号");
        add.accept(keyword, 190);

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(panel, search, x[0], 9);

        // 狭い窓では「キーワード」から後ろを 2 段目へ回す
        G6Layout.wrapRow(panel, java.util.List.of(keywordCaption, keyword, search), 0, 36);

        return panel;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var addBtn = Ui.primaryButton("新規作成", 100);
        addBtn.addActionListener(e -> edit(true));

        var editBtn = Ui.normalButton("編集", 90);
        editBtn.addActionListener(e -> edit(false));

        var copy = Ui.normalButton("複写して新規", 120);
        copy.addActionListener(e -> copy());

        var fix = Ui.normalButton("確定", 90);
        fix.addActionListener(e -> fix());

        var toQuote = Ui.normalButton("見積へ", 100);
        toQuote.addActionListener(e -> toSalesQuote());

        var toBudget = Ui.normalButton("実行予算へ", 110);
        toBudget.addActionListener(e -> toBudget());

        var del = Ui.dangerButton("削除", 90);
        del.addActionListener(e -> delete());

        var x = 0;
        for (var b : new JButton[] {addBtn, editBtn, copy, fix, toQuote, toBudget, del}) {
            Win.add(bottom, b, x, 6);
            x += Win.widthOf(b) + 8;
        }

        Win.add(bottom, summary, x + 12, 14);
        // 狭い窓では集計をボタンの下の段へ回す (幅は集計の文字が収まる大きさ)
        Win.width(summary, 360);
        G6Layout.wrapRow(bottom, java.util.List.of(summary), 0, 30);
        return bottom;
    }

    @Override
    public void reloadData() {
        var filter = new EstimateFilter();
        filter.from = from.getValue();
        filter.to = to.getValue();
        filter.status = switch (status.getSelectedIndex()) {
            case 1 -> Codes.EstDraft;
            case 2 -> Codes.EstFixed;
            case 3 -> Codes.EstCanceled;
            default -> null;
        };
        filter.keyword = keyword.getText().strip();

        rows = session.estimates.search(filter);
        grid.rows.clear();

        for (var e : rows) {
            var link = e.salesQuotationId != null && e.projectBudgetId != null ? "見積・予算"
                    : e.salesQuotationId != null ? "見積"
                    : e.projectBudgetId != null ? "予算" : "";

            var i = Ui.addRow(grid, e.estimateNo, Fmt.d(e.estimateDate, "yyyy/MM/dd"), e.title,
                    e.partnerName == null ? "" : e.partnerName, e.constTypeName == null ? "" : e.constTypeName,
                    e.directCost, e.netAmount, e.totalAmount,
                    Fmt.n(e.grossMarginRate(), "0.0") + "%", e.statusName(), link);

            grid.rows.get(i).tag = e.estimateId;
            grid.rows.get(i).cells("Status").style().foreColor = switch (e.status) {
                case Codes.EstFixed -> Ui.Accent;
                case Codes.EstCanceled -> Ui.TextSub;
                case null, default -> Ui.TextMain;
            };
            if (e.grossMarginRate().compareTo(BigDecimal.valueOf(5)) < 0 && e.netAmount.signum() > 0)
                grid.rows.get(i).cells("Margin").style().foreColor = Ui.Danger;
        }
        grid.refresh();

        summary.setText(rows.size() + " 件 ／ 工事価格の合計 " + Fmt.n0(Dec.sum(rows, e -> e.netAmount)) + " 円");
    }

    private Estimate selected() {
        return grid.currentTag() instanceof Integer id
                ? rows.stream().filter(e -> e.estimateId == id).findFirst().orElse(null) : null;
    }

    private void edit(boolean isNew) {
        Estimate target;
        if (isNew) {
            var rates = session.estimates.defaultRates();
            target = new Estimate();
            target.deptCode = session.currentUser().deptCode;
            target.estimateDate = LocalDate.now();
            target.commonTempRate = rates.commonTemp();
            target.siteMgmtRate = rates.siteMgmt();
            target.generalAdminRate = rates.general();
            target.taxCode = "T10";
        } else {
            var s = selected();
            if (s == null) {
                Ui.warn(this, "積算を選んでください。");
                return;
            }
            target = session.estimates.get(s.estimateId);
        }

        var f = new EstimateEditForm(session, target);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void copy() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "複写する積算を選んでください。");
            return;
        }

        var src = session.estimates.get(s.estimateId);
        var copy = new Estimate();
        copy.projectId = null;
        copy.partnerCode = src.partnerCode;
        copy.deptCode = src.deptCode;
        copy.title = src.title + " (複写)";
        copy.constTypeCode = src.constTypeCode;
        copy.siteAddress = src.siteAddress;
        copy.estimateDate = LocalDate.now();
        copy.commonTempRate = src.commonTempRate;
        copy.siteMgmtRate = src.siteMgmtRate;
        copy.generalAdminRate = src.generalAdminRate;
        copy.taxCode = src.taxCode;
        copy.remarks = src.remarks;
        copy.lines = new ArrayList<>(src.lines.stream().map(l -> {
            var n = new EstimateLine();
            n.itemLevel = l.itemLevel;
            n.costItemCode = l.costItemCode;
            n.compositeCode = l.compositeCode;
            n.priceCode = l.priceCode;
            n.itemName = l.itemName;
            n.spec = l.spec;
            n.costType = l.costType;
            n.unitName = l.unitName;
            n.quantity = l.quantity;
            n.unitPrice = l.unitPrice;
            n.remarks = l.remarks;
            return n;
        }).toList());

        var f = new EstimateEditForm(session, copy);
        if (f.showDialog(this) == DialogResult.OK) reloadData();
    }

    private void fix() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "積算を選んでください。");
            return;
        }
        if (!Ui.confirm(this, s.estimateNo + " を確定します。確定後は内容を変えられません。")) return;

        if (tryRun(() -> session.estimates.fix(session.currentUser(), s.estimateId))) reloadData();
    }

    /** 積算から販売見積を作る。大科目ごとに 1 行にまとめて、原価の内訳は出さない。 */
    private void toSalesQuote() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "積算を選んでください。");
            return;
        }
        if (!Codes.EstFixed.equals(s.status)) {
            Ui.warn(this, "確定した積算だけ見積へ出せます。");
            return;
        }
        if (s.partnerCode == null || s.partnerCode.isBlank()) {
            Ui.warn(this, "発注者が設定されていません。積算を編集して発注者を選んでください。");
            return;
        }

        if (!Ui.confirm(this, s.estimateNo + " から販売見積を作ります。\n"
                + "明細は大科目ごとに 1 行へまとめます (原価の内訳は出しません)。")) return;

        if (!tryRun(() -> {
            var quote = session.estimates.buildSalesQuote(s.estimateId);
            var quoteId = session.salesQuote.save(session.currentUser(), quote);
            session.estimates.linkSalesQuote(session.currentUser(), s.estimateId, quoteId);
        })) return;

        Ui.info(this, "販売見積を作成しました。\n「販売見積」の画面で内容を確認し、提出してください。");
        reloadData();
    }

    /** 積算から工事実行予算を作る。原価区分ごとにまとめる。 */
    private void toBudget() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "積算を選んでください。");
            return;
        }
        if (!Codes.EstFixed.equals(s.status)) {
            Ui.warn(this, "確定した積算だけ実行予算へ出せます。");
            return;
        }
        if (s.projectId == null) {
            Ui.warn(this, "工事が紐づいていません。積算を編集して工事を選んでください。");
            return;
        }

        if (!Ui.confirm(this, s.estimateNo + " から工事実行予算を作ります。")) return;

        if (!tryRun(() -> {
            var lines = session.estimates.buildBudgetLines(s.estimateId);
            var budget = new ProjectBudget();
            budget.projectId = s.projectId;
            budget.title = s.estimateNo + " から作成";
            budget.budgetDate = LocalDate.now();
            budget.status = Codes.BudgetDraft;
            budget.lines = lines;
            var budgetId = session.projectBudget.saveBudget(session.currentUser(), budget);
            session.estimates.linkProjectBudget(session.currentUser(), s.estimateId, budgetId);
        })) return;

        Ui.info(this, "工事実行予算を作成しました。\n「工事管理」の画面で確認し、確定してください。");
        reloadData();
    }

    private void delete() {
        var s = selected();
        if (s == null) {
            Ui.warn(this, "積算を選んでください。");
            return;
        }
        if (!Ui.confirm(this, s.estimateNo + " を削除します。")) return;

        if (tryRun(() -> session.estimates.delete(session.currentUser(), s.estimateId))) reloadData();
    }

    /*--- テスト用 (ボタンの処理を呼ぶ) ---*/

    public void selectEstimate(int estimateId) {
        for (var r : grid.rows) {
            if (r.tag instanceof Integer id && id == estimateId) {
                grid.selectRow(r.index());
                return;
            }
        }
    }

    public void setRange(LocalDate fromDate, LocalDate toDate) {
        from.setValue(fromDate);
        to.setValue(toDate);
    }

    public void clickFix() { fix(); }
    public void clickToBudget() { toBudget(); }
    public void clickToSalesQuote() { toSalesQuote(); }
    public DataGridView estimateGrid() { return grid; }
}
