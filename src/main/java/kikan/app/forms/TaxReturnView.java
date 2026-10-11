package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.ConsumptionTaxReturn;
import kikan.core.models.CorporateTaxReturn;
import kikan.core.models.FiscalYear;
import kikan.core.models.TaxCodes;
import kikan.core.models.TaxReturnLine;
import kikan.core.services.TaxReturnService;
import kikan.core.services.TaxReturnService.AdjustValue;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JTabbedPane;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;

/**
 * 税務申告。消費税額試算表・消費税申告書・法人税申告書を 1 画面で扱う。
 * 計算はいつでもやり直せ、提出した内容は「確定」として保存する。
 */
public final class TaxReturnView extends ViewBase {
    private final JTabbedPane tabs = new JTabbedPane();

    private final ComboBox year = Ui.combo(140);

    /*--- 消費税額試算表 ---*/
    private final DataGridView ctaxTrial = Ui.grid();
    private final ComboBox fromPeriod = Ui.combo(120);
    private final ComboBox toPeriod = Ui.combo(120);
    private final JLabel ctaxTrialSummary = Ui.label("", Ui.FontBase, Ui.TextSub);

    /*--- 消費税申告書 ---*/
    private final ComboBox method = Ui.combo(150);
    private final ComboBox category = Ui.combo(230);
    private final DataGridView ctaxReturn = Ui.grid();
    private final JLabel ctaxSummary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel ctaxStatus = Ui.label("", Ui.FontBase, Ui.TextSub);
    private ConsumptionTaxReturn ctax;

    /*--- 法人税申告書 ---*/
    private final DataGridView schedule4 = new DataGridView();
    private final DataGridView corpTax = Ui.grid();
    private final JLabel corpSummary = Ui.label("", Ui.FontBold, Ui.PrimaryDark);
    private final JLabel corpStatus = Ui.label("", Ui.FontBase, Ui.TextSub);
    private CorporateTaxReturn corp;

    private boolean loading;

    public TaxReturnView(Session session) {
        super(session);
        Win.dock(tabs, Dock.FILL);
        tabs.setFont(Ui.FontBase);
        /* C# は年度の ToString (「2026年度 (2026/04/01〜2027/03/31)」) をそのまま出し、幅 140 では途中で切れていた。
           「2026年度」とだけ出す */
        year.displayMember(x -> ((FiscalYear) x).year + "年度");

        var header = Ui.pageHeader("税務申告",
                "会計データから消費税と法人税の申告内容を組み立てます。計算はいつでもやり直せ、提出した内容は確定として保存できます。");

        var bar = new WPanel().dock(Dock.TOP).height(50).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);
        add(bar, Ui.caption("会計年度"), 14, 12);
        add(bar, year, 78, 8);
        year.onSelectedIndexChanged(() -> {
            if (!loading) reloadCurrentTab();
        });

        tabs.addTab("消費税額試算表", buildTrialTab());
        tabs.addTab("消費税申告書", buildConsumptionTab());
        tabs.addTab("法人税申告書", buildCorporateTab());
        tabs.addChangeListener(e -> reloadCurrentTab());

        add(tabs);
        add(bar);
        add(header);
    }

    private static void add(WPanel parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private static WPanel filterPanel() {
        return new WPanel().dock(Dock.TOP).height(50).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);
    }

    /*================================================================
     * 消費税額試算表
     *==============================================================*/

    private WPanel buildTrialTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var filter = filterPanel();

        add(filter, Ui.caption("期間"), 14, 12);
        add(filter, fromPeriod, 52, 8);
        add(filter, Ui.value("〜"), 182, 12);
        add(filter, toPeriod, 204, 8);

        var search = Ui.primaryButton("集計", 80);
        Win.add(filter, search, 340, 7);
        search.addActionListener(e -> reloadTrial());

        var card = Ui.card();
        card.dock(Dock.FILL);
        ctaxTrial.columns.addRange(
                Ui.col("Code", "税区分", 90),
                Ui.col("Name", "名称", 190),
                Ui.col("Type", "種別", 90),
                Ui.col("Rate", "税率", 70, true),
                Ui.moneyCol("Net", "課税標準額 (税抜)", 150),
                Ui.moneyCol("Tax", "消費税額 (帳簿)", 140),
                Ui.moneyCol("Theoretical", "理論値", 130),
                Ui.moneyCol("Diff", "差額", 110),
                Ui.moneyCol("Gross", "税込", 140),
                Ui.col("Count", "明細数", 80, true));
        card.add(ctaxTrial);

        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> exportCsv(ctaxTrial, "消費税額試算表"));
        var flow = new FlowPanel().wrap(false).back(Ui.Surface);
        flow.add(csv);

        var right = new WPanel().back(Ui.Surface);
        Win.add(right, ctaxTrialSummary, 0, 16);

        /* 幅が足りないときは集計の文字をボタンの下の行へ回す (C# 版はボタンと重なっていた) */
        var bottom = new G2Layouts.BottomBar(48, 10, flow, right, 560, 30);

        page.add(card);
        page.add(bottom);
        page.add(filter);
        return page;
    }

    private void reloadTrial() {
        var y = selectedYear();
        if (y == null) return;

        run(() -> {
            var tb = session.taxReturn.getTrialBalance(y, selectedPeriod(fromPeriod, 1), selectedPeriod(toPeriod, 13));

            ctaxTrial.rows.clear();
            for (var r : tb.rows) {
                var i = ctaxTrial.rows.add(
                        r.taxCode, r.taxName, r.taxTypeName(), Fmt.n(r.taxRate.multiply(BigDecimal.valueOf(100)), "0.#") + "%",
                        r.netAmount, r.taxAmount, r.theoreticalTax(), r.difference(), r.grossAmount(), r.lineCount);

                if (r.lineCount == 0) ctaxTrial.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
                if (r.difference().signum() != 0) ctaxTrial.rows.get(i).cells("Diff").style().foreColor = Ui.Warning;
            }
            ctaxTrial.refresh();

            ctaxTrialSummary.setText(
                    "課税売上 " + Fmt.n0(tb.taxableSalesNet()) + " 円 (消費税 " + Fmt.n0(tb.taxableSalesTax()) + " 円)"
                    + "   課税仕入 " + Fmt.n0(tb.taxablePurchaseNet()) + " 円 (消費税 " + Fmt.n0(tb.taxablePurchaseTax()) + " 円)"
                    + "   非課税売上 " + Fmt.n0(tb.exemptSales()) + " 円   免税売上 " + Fmt.n0(tb.exportSales()) + " 円");
        });
    }

    /*================================================================
     * 消費税申告書
     *==============================================================*/

    private WPanel buildConsumptionTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var filter = filterPanel();

        add(filter, Ui.caption("課税方式"), 14, 12);
        method.addItems(TaxCodes.MethodGeneral, TaxCodes.MethodSimple);
        method.displayMember(x -> TaxCodes.methodName((String) x));
        add(filter, method, 82, 8);

        add(filter, Ui.caption("事業区分"), 246, 12);
        category.displayMember(x -> TaxCodes.simpleCategoryName((Integer) x));
        for (var i = 1; i <= 6; i++) category.addItems(i);
        add(filter, category, 312, 8);

        var calc = Ui.primaryButton("計算", 80);
        Win.add(filter, calc, 560, 7);
        calc.addActionListener(e -> reloadConsumption());

        method.onSelectedIndexChanged(() -> {
            category.setEnabled(TaxCodes.MethodSimple.equals(method.getSelectedItem()));
            if (!loading) reloadConsumption();
        });

        var card = Ui.card();
        card.dock(Dock.FILL);
        ctaxReturn.columns.addRange(
                Ui.col("Box", "欄", 60),
                Ui.col("Item", "項目", 480),
                Ui.moneyCol("Amount", "金額", 160),
                Ui.col("Remarks", "備考", 400));
        card.add(ctaxReturn);


        var save = Ui.normalButton("試算として保存", 140);
        save.addActionListener(e -> saveConsumption(false));
        var fix = Ui.primaryButton("確定する", 120);
        fix.addActionListener(e -> saveConsumption(true));
        var unfix = Ui.normalButton("確定を解除", 120);
        unfix.addActionListener(e -> unfix(TaxCodes.ReturnConsumption));
        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> exportCsv(ctaxReturn, "消費税申告書"));

        var flow = new FlowPanel().wrap(false).back(Ui.Surface);
        flow.addAll(save, fix, unfix, csv);

        var right = new WPanel().back(Ui.Surface);
        Win.add(right, ctaxSummary, 0, 4);
        Win.add(right, ctaxStatus, 0, 28);

        /* 幅が足りないときは集計の文字をボタンの下の行へ回す (C# 版はボタンと重なっていた) */
        var bottom = new G2Layouts.BottomBar(72, 8, flow, right, 560, 44);

        page.add(card);
        page.add(bottom);
        page.add(filter);
        return page;
    }

    private void reloadConsumption() {
        var y = selectedYear();
        if (y == null) return;

        run(() -> {
            ctax = session.taxReturn.calculateConsumptionTax(y,
                    method.getSelectedItem() instanceof String m ? m : null,
                    category.getSelectedItem() instanceof Integer c ? c : null);

            ctaxReturn.rows.clear();
            for (var l : ctax.lines) {
                var i = ctaxReturn.rows.add(l.boxNo != null ? l.boxNo : "", l.itemName, l.amount, l.remarks != null ? l.remarks : "");
                if (l.isTotal) ctaxReturn.rows.get(i).defaultCellStyle.font = Ui.FontBold;
                if ("REF".equals(l.category)) ctaxReturn.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
            }
            ctaxReturn.refresh();

            ctaxSummary.setText(
                    "納付税額 " + Fmt.n0(ctax.totalTaxDue) + " 円   (国税 " + Fmt.n0(ctax.nationalTaxDue) + " 円 / 地方 " + Fmt.n0(ctax.localTaxDue) + " 円)");

            var saved = session.taxReturn.getReturn(y, TaxCodes.ReturnConsumption);
            ctaxStatus.setText(saved == null
                    ? "保存されていません"
                    : saved.statusName() + "   " + saved.methodName() + "   納付税額 " + Fmt.n0(saved.totalTax) + " 円"
                      + (saved.fixedAt != null ? "   確定 " + Fmt.d(saved.fixedAt, "yyyy/MM/dd HH:mm") + " (" + saved.fixedByName + ")" : ""));
            ctaxStatus.setForeground(saved != null && saved.isFixed() ? Ui.Accent : Ui.TextSub);
        });
    }

    private void saveConsumption(boolean fix) {
        if (ctax == null) {
            Ui.warn(this, "先に計算してください。");
            return;
        }

        if (fix && !Ui.confirm(this,
                ctax.fiscalYear + " 年度の消費税申告書を確定します。\n\n"
                + "納付税額 " + Fmt.n0(ctax.totalTaxDue) + " 円 (" + ctax.methodName() + ")\n\n"
                + "確定すると上書きできなくなります (確定解除は可能です)。よろしいですか?")) {
            return;
        }

        var dlg = fix ? null : new CommentForm("試算の保存", "メモ (任意)", false);
        var remarks = dlg == null ? null : dlg.showDialog(this) == DialogResult.OK ? dlg.comment() : null;
        if (dlg != null && (remarks == null || remarks.isEmpty()) && dlg.getDialogResult() != DialogResult.OK) return;

        saveConsumptionCore(fix, remarks);
    }

    /** 保存の本体 (確認・メモの入力の後の部分。テストからも呼ぶ)。 */
    void saveConsumptionCore(boolean fix, String remarks) {
        if (tryRun(() -> session.taxReturn.saveConsumptionTaxReturn(session.currentUser(), ctax, fix, remarks))) {
            Ui.info(this, fix ? "確定しました。" : "保存しました。");
            reloadConsumption();
        }
    }

    /*================================================================
     * 法人税申告書
     *==============================================================*/

    private WPanel buildCorporateTab() {
        var page = new WPanel().back(Ui.Surface).padding(10);

        var card = Ui.card("別表四 (所得の金額の計算に関する明細書)");
        card.dock(Dock.FILL);

        Win.dock(schedule4, Dock.FILL);
        schedule4.setFont(Ui.FontBase);
        schedule4.setBackgroundColor(Color.WHITE);
        schedule4.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        schedule4.setReadOnly(false);
        schedule4.setAllowUserToAddRows(false);
        schedule4.setAllowUserToDeleteRows(false);
        schedule4.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        schedule4.setMultiSelect(false);
        schedule4.setAutoSizeColumnsMode(DataGridView.AutoSizeColumns.NONE);
        schedule4.setColumnHeadersHeight(32);
        schedule4.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        schedule4.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        schedule4.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        schedule4.setGridColor(Ui.Border);
        schedule4.setRowHeight(26);

        var box = readOnly("Box", "欄", 54);
        var item = readOnly("Item", "区分", 320);
        var amount = GridColumn.text("Amount", "金額", 140);
        amount.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        amount.defaultCellStyle.font = Ui.FontNumber;
        amount.defaultCellStyle.format = "#,##0";
        var suggested = readOnly("Suggested", "帳簿の参考値", 130);
        suggested.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        suggested.defaultCellStyle.font = Ui.FontNumber;
        suggested.defaultCellStyle.format = "#,##0";
        var disposition = readOnly("Disposition", "処分", 90);
        var remarks = readOnly("Remarks", "説明", 420);

        schedule4.columns.addRange(box, item, amount, suggested, disposition, remarks);
        schedule4.onCellEndEdit(e -> recalculateSchedule4());
        schedule4.onDataError(() -> { });

        card.add(schedule4);

        var calcCard = Ui.card("税額計算");
        calcCard.dock(Dock.FILL);
        // 税額計算は 6 行 + ヘッダー。行が途中で切れないだけの高さを確保する
        corpTax.columns.addRange(
                Ui.col("Box", "欄", 54),
                Ui.col("Item", "項目", 460),
                Ui.moneyCol("Amount", "金額", 150),
                Ui.col("Remarks", "備考", 300));
        calcCard.add(corpTax);


        var recalc = Ui.normalButton("再計算", 100);
        recalc.addActionListener(e -> reloadCorporate());
        var saveAdj = Ui.normalButton("加算・減算を保存", 150);
        saveAdj.addActionListener(e -> saveAdjustments());
        var save = Ui.normalButton("試算として保存", 140);
        save.addActionListener(e -> saveCorporate(false));
        var fix = Ui.primaryButton("確定する", 120);
        fix.addActionListener(e -> saveCorporate(true));
        var unfix = Ui.normalButton("確定を解除", 120);
        unfix.addActionListener(e -> unfix(TaxCodes.ReturnCorporate));
        var csv = Ui.normalButton("CSV出力", 100);
        csv.addActionListener(e -> exportCsv(schedule4, "法人税申告書_別表四"));

        var flow = new FlowPanel().wrap(false).back(Ui.Surface);
        flow.addAll(recalc, saveAdj, save, fix, unfix, csv);

        var right = new WPanel().back(Ui.Surface);
        Win.add(right, corpSummary, 0, 4);
        Win.add(right, corpStatus, 0, 28);

        /* 幅が足りないときは集計の文字をボタンの下の行へ回す (C# 版はボタンと重なっていた) */
        var bottom = new G2Layouts.BottomBar(72, 8, flow, right, 520, 44);

        page.add(card);
        page.add(bottom);
        /* C# は高さ 252 固定。画面が低いと別表四が見えなくなったので、
           低いときは別表四と半分ずつにする (最大 252、最小 120) */
        var calcHost = new WPanel() {
            @Override
            public java.awt.Dimension getPreferredSize() {
                var parent = getParent();
                if (parent == null || parent.getHeight() <= 0) return new java.awt.Dimension(100, 252);
                var in = parent.getInsets();
                var available = parent.getHeight() - in.top - in.bottom - bottom.getPreferredSize().height;
                return new java.awt.Dimension(100, Math.min(252, Math.max(120, available / 2)));
            }
        };
        calcHost.dock(Dock.BOTTOM).back(Ui.Surface);
        calcHost.add(calcCard);
        page.add(calcHost);
        return page;
    }

    private static GridColumn readOnly(String name, String header, int width) {
        var c = GridColumn.text(name, header, width).readOnly(true);
        c.defaultCellStyle.backColor = Ui.GridAlt;
        return c;
    }

    private void reloadCorporate() {
        var y = selectedYear();
        if (y == null) return;

        run(() -> {
            corp = session.taxReturn.calculateCorporateTax(y);
            renderSchedule4(corp);
            renderCorporateTax(corp);

            var saved = session.taxReturn.getReturn(y, TaxCodes.ReturnCorporate);
            corpStatus.setText(saved == null
                    ? "保存されていません"
                    : saved.statusName() + "   納付税額 " + Fmt.n0(saved.totalTax) + " 円"
                      + (saved.fixedAt != null ? "   確定 " + Fmt.d(saved.fixedAt, "yyyy/MM/dd HH:mm") + " (" + saved.fixedByName + ")" : ""));
            corpStatus.setForeground(saved != null && saved.isFixed() ? Ui.Accent : Ui.TextSub);
        });
    }

    private void renderSchedule4(CorporateTaxReturn c) {
        loading = true;
        try {
            schedule4.rows.clear();
            for (var r : c.schedule4) {
                var i = schedule4.rows.add(r.boxNo != null ? r.boxNo : "", r.itemName, r.amount,
                        r.suggestedAmount != null ? r.suggestedAmount : (Object) "", r.dispositionName(), r.remarks != null ? r.remarks : "");
                schedule4.rows.get(i).tag = r.adjustItemCode;

                schedule4.rows.get(i).cells("Amount").readOnly = !r.isEditable;
                if (!r.isEditable) {
                    schedule4.rows.get(i).cells("Amount").style().backColor = Ui.GridAlt;
                    schedule4.rows.get(i).defaultCellStyle.font = Ui.FontBold;
                } else {
                    schedule4.rows.get(i).cells("Amount").style().backColor = Color.WHITE;
                }
            }
            schedule4.refresh();
        } finally {
            loading = false;
        }
    }

    private void renderCorporateTax(CorporateTaxReturn c) {
        corpTax.rows.clear();
        for (var l : c.taxCalculation) {
            var i = corpTax.rows.add(l.boxNo != null ? l.boxNo : "", l.itemName, l.amount, l.remarks != null ? l.remarks : "");
            if (l.isTotal) corpTax.rows.get(i).defaultCellStyle.font = Ui.FontBold;
            if ("NOTE".equals(l.category)) corpTax.rows.get(i).defaultCellStyle.foreColor = Ui.Warning;
        }
        corpTax.refresh();

        corpSummary.setText(
                "所得金額 " + Fmt.n0(c.roundedIncome) + " 円   納付税額 " + Fmt.n0(c.totalTaxDue) + " 円"
                + "   (法人税 " + Fmt.n0(c.corporateTax) + " / 地方法人税 " + Fmt.n0(c.localCorporateTax) + ")");
    }

    /** 画面で入力した加算・減算額から、所得金額と税額を計算し直す。 */
    void recalculateSchedule4() {
        if (loading || corp == null) return;

        for (var row : schedule4.rows) {
            if (!(row.tag instanceof String code)) continue;

            var target = corp.schedule4.stream().filter(r -> Objects.equals(r.adjustItemCode, code)).findFirst().orElse(null);
            if (target == null) continue;

            target.amount = parseDecimal(row.cells("Amount").getValue());
        }

        run(() -> {
            // 所得金額と税額は、入力された加算・減算をそのまま反映して計算し直す
            var amounts = adjustValues(corp);

            var preview = session.taxReturn.calculateCorporateTax(corp.fiscalYear);
            for (var a : amounts) {
                var row = preview.schedule4.stream().filter(r -> Objects.equals(r.adjustItemCode, a.code())).findFirst().orElse(null);
                if (row != null) row.amount = a.amount();
            }

            recomputeTotals(preview);
            corp = preview;

            renderSchedule4(preview);
            renderCorporateTax(preview);
        });
    }

    private static List<AdjustValue> adjustValues(CorporateTaxReturn c) {
        return c.schedule4.stream()
                .filter(r -> r.adjustItemCode != null)
                .map(r -> new AdjustValue(r.adjustItemCode, r.amount))
                .toList();
    }

    private static final BigDecimal LOW_BRACKET_LIMIT = BigDecimal.valueOf(8_000_000);
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** 加算・減算の合計と所得金額・税額を、画面の入力値から求め直す。 */
    static void recomputeTotals(CorporateTaxReturn c) {
        c.totalAdditions = Dec.sum(c.schedule4.stream().filter(r -> TaxCodes.AdjustAdd.equals(r.adjustType)).toList(), r -> r.amount);
        c.totalSubtractions = Dec.sum(c.schedule4.stream().filter(r -> TaxCodes.AdjustSubtract.equals(r.adjustType)).toList(), r -> r.amount);
        c.taxableIncome = c.netIncome.add(c.totalAdditions).subtract(c.totalSubtractions);

        for (var r : c.schedule4) {
            if ("11".equals(r.boxNo)) r.amount = c.totalAdditions;
            if ("21".equals(r.boxNo)) r.amount = c.totalSubtractions;
            if ("52".equals(r.boxNo)) r.amount = c.taxableIncome;
        }

        c.roundedIncome = c.taxableIncome.signum() <= 0 ? BigDecimal.ZERO
                : TaxReturnService.floorTo(c.taxableIncome, THOUSAND);

        var lowBase = c.isSmallCompany ? Dec.min(c.roundedIncome, LOW_BRACKET_LIMIT) : BigDecimal.ZERO;
        var highBase = c.roundedIncome.subtract(lowBase);

        c.lowBracketTax = Dec.floor(Dec.div(lowBase.multiply(c.lowRate), HUNDRED));
        c.highBracketTax = Dec.floor(Dec.div(highBase.multiply(c.highRate), HUNDRED));
        c.corporateTax = TaxReturnService.floorTo(c.lowBracketTax.add(c.highBracketTax), HUNDRED);
        c.localCorporateTax = TaxReturnService.floorTo(Dec.div(c.corporateTax.multiply(c.localRate), HUNDRED), HUNDRED);
        c.totalTaxDue = c.corporateTax.add(c.localCorporateTax);

        c.taxCalculation.clear();
        c.taxCalculation.add(new TaxReturnLine("1", "所得金額 (千円未満切捨)", c.roundedIncome, true));
        if (c.isSmallCompany) {
            c.taxCalculation.add(new TaxReturnLine(null,
                    "　年800万円以下の部分 " + Fmt.n0(lowBase) + " 円 × " + Fmt.n(c.lowRate, "0.#") + "%", c.lowBracketTax));
            c.taxCalculation.add(new TaxReturnLine(null,
                    "　年800万円超の部分 " + Fmt.n0(highBase) + " 円 × " + Fmt.n(c.highRate, "0.#") + "%", c.highBracketTax));
        } else {
            c.taxCalculation.add(new TaxReturnLine(null,
                    "　所得金額 " + Fmt.n0(c.roundedIncome) + " 円 × " + Fmt.n(c.highRate, "0.#") + "%", c.highBracketTax));
        }
        c.taxCalculation.add(new TaxReturnLine("2", "法人税額 (百円未満切捨)", c.corporateTax, true));
        c.taxCalculation.add(new TaxReturnLine("3",
                "地方法人税額 (法人税額 × " + Fmt.n(c.localRate, "0.#") + "%)", c.localCorporateTax, true));
        c.taxCalculation.add(new TaxReturnLine("4", "納付すべき法人税等の合計", c.totalTaxDue, true));
    }

    void saveAdjustments() {
        if (corp == null) {
            Ui.warn(this, "先に計算してください。");
            return;
        }

        var values = adjustValues(corp);

        if (tryRun(() -> session.taxReturn.saveAdjustments(session.currentUser(), corp.fiscalYear, values))) {
            Ui.info(this, "別表四の加算・減算を保存しました。");
            reloadCorporate();
        }
    }

    void saveCorporate(boolean fix) {
        if (corp == null) {
            Ui.warn(this, "先に計算してください。");
            return;
        }

        if (fix && !Ui.confirm(this,
                corp.fiscalYear + " 年度の法人税申告書を確定します。\n\n"
                + "所得金額 " + Fmt.n0(corp.roundedIncome) + " 円 / 納付税額 " + Fmt.n0(corp.totalTaxDue) + " 円\n\n"
                + "確定すると上書きできなくなります (確定解除は可能です)。よろしいですか?")) {
            return;
        }

        if (tryRun(() -> {
            var values = adjustValues(corp);
            session.taxReturn.saveAdjustments(session.currentUser(), corp.fiscalYear, values);
            session.taxReturn.saveCorporateTaxReturn(session.currentUser(), corp, fix, null);
        })) {
            Ui.info(this, fix ? "確定しました。" : "保存しました。");
            reloadCorporate();
        }
    }

    private void unfix(String returnType) {
        var y = selectedYear();
        if (y == null) return;

        var dlg = new CommentForm("確定の解除",
                y + " 年度の" + TaxCodes.returnTypeName(returnType) + "の確定を解除します。理由を入力してください。", true);
        if (dlg.showDialog(this) != DialogResult.OK) return;

        unfixCore(returnType, dlg.comment());
    }

    /** 確定解除の本体 (理由を入れた後の部分。テストからも呼ぶ)。 */
    void unfixCore(String returnType, String reason) {
        var y = selectedYear();
        if (y == null) return;
        if (tryRun(() -> session.taxReturn.unfixReturn(session.currentUser(), y, returnType, reason))) {
            Ui.info(this, "確定を解除しました。");
            reloadCurrentTab();
        }
    }

    /*================================================================
     * 共通
     *==============================================================*/

    private Integer selectedYear() {
        return year.getSelectedItem() instanceof FiscalYear y ? y.year : null;
    }

    private static int selectedPeriod(ComboBox combo, int fallback) {
        return combo.getSelectedItem() instanceof Integer p ? p : fallback;
    }

    @Override
    public void reloadData() {
        if (year.itemCount() == 0) {
            loading = true;
            try {
                year.addItems(session.master.listFiscalYears());
                if (year.itemCount() > 0) year.setSelectedIndex(year.itemCount() - 1);

                fromPeriod.displayMember(x -> periodName((Integer) x));
                toPeriod.displayMember(x -> periodName((Integer) x));
                for (var i = 1; i <= 13; i++) {
                    fromPeriod.addItems(i);
                    toPeriod.addItems(i);
                }
                fromPeriod.setSelectedIndex(0);
                toPeriod.setSelectedIndex(12);

                var config = session.master.loadConfig();
                var m = config.get("CTAX_METHOD");
                method.setSelectedItem(m != null ? m : TaxCodes.MethodGeneral);
                if (method.getSelectedIndex() < 0) method.setSelectedIndex(0);

                var cat = 5;
                var c = config.get("CTAX_SIMPLE_CATEGORY");
                if (c != null) {
                    try {
                        cat = Integer.parseInt(c.strip());
                    } catch (NumberFormatException ignored) {
                        cat = 5;
                    }
                }
                category.setSelectedItem(cat);
                if (category.getSelectedIndex() < 0) category.setSelectedIndex(4);
                category.setEnabled(TaxCodes.MethodSimple.equals(method.getSelectedItem()));
            } finally {
                loading = false;
            }
        }

        reloadCurrentTab();
    }

    private static String periodName(int p) {
        return p == 13 ? "決算整理" : "第" + p + "期間";
    }

    private void reloadCurrentTab() {
        switch (tabs.getSelectedIndex()) {
            case 0 -> reloadTrial();
            case 1 -> reloadConsumption();
            case 2 -> reloadCorporate();
            default -> { }
        }
    }

    private void exportCsv(DataGridView grid, String name) {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                name + "_" + (selectedYear() == null ? "" : selectedYear()) + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv",
                session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    private static BigDecimal parseDecimal(Object value) {
        if (value instanceof BigDecimal d) return d;
        var s = value == null ? null : value.toString().replace(",", "").strip();
        if (s == null || s.isEmpty()) return BigDecimal.ZERO;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException ex) {
            return BigDecimal.ZERO;
        }
    }

    /*--- テスト用 ---*/

    JTabbedPane tabs() {
        return tabs;
    }

    DataGridView trialGrid() {
        return ctaxTrial;
    }

    DataGridView consumptionGrid() {
        return ctaxReturn;
    }

    DataGridView schedule4Grid() {
        return schedule4;
    }

    DataGridView corpTaxGrid() {
        return corpTax;
    }

    ConsumptionTaxReturn consumption() {
        return ctax;
    }

    CorporateTaxReturn corporate() {
        return corp;
    }

    String ctaxStatusText() {
        return ctaxStatus.getText();
    }

    String corpStatusText() {
        return corpStatus.getText();
    }
}
