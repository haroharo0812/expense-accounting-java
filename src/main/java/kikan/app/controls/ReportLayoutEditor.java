package kikan.app.controls;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.forms.RowWrap;
import kikan.app.printing.ReportPrinter;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.ColumnAligns;
import kikan.core.models.PaperSize;
import kikan.core.models.ReportCatalog;
import kikan.core.models.ReportDef;
import kikan.core.models.ReportLayout;
import kikan.core.models.ReportLayoutColumn;
import kikan.core.models.ReportTable;
import kikan.core.models.ValueFormats;
import kikan.core.services.LayoutService;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import java.awt.Color;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.Function;

/**
 * 帳票レイアウトの設定。
 *
 * 左に列の一覧 (出す / 出さない・順・見出し・幅・寄せ・書式・合計)、
 * 右に用紙の設定を置く。どちらも画面の中だけで完結し、
 * 保存するまでデータベースには触らない。
 *
 * この部品を、帳票の画面から開くダイアログ (ReportLayoutForm) と、
 * メニューの「帳票レイアウト設定」(ReportLayoutView) の両方で使う。
 */
public final class ReportLayoutEditor extends WPanel {
    private final Session session;
    private final boolean reportFixed;

    private final ComboBox report = Ui.combo(260);
    private final ComboBox saved = Ui.combo(260);

    private final DataGridView columns = new DataGridView();

    /*--- 用紙 ---*/
    private final ComboBox paper = Ui.combo(140);
    private final ComboBox orientation = Ui.combo(140);
    private final NumericUpDown marginTop = spin(0, 60, 15);
    private final NumericUpDown marginBottom = spin(0, 60, 15);
    private final NumericUpDown marginLeft = spin(0, 60, 12);
    private final NumericUpDown marginRight = spin(0, 60, 12);
    private final NumericUpDown fontSize = spin(6, 20, 9);

    /* C# は幅 240 を 126px の位置に置いていて、340px の列に収まらず右が切れていた。
       見出しの幅を 100px、入力欄を 200px にして収める */
    private final TextBox title = Ui.text(200);
    private final TextBox headerText = Ui.text(200);
    private final TextBox footerText = Ui.text(200);
    private final TextBox layoutName = Ui.text(160);

    private final JCheckBox showCompany = check("会社名を出す");
    private final JCheckBox showPrintedAt = check("出力した日時を出す");
    private final JCheckBox showPageNo = check("ページ番号を出す");
    private final JCheckBox repeatHeader = check("ページごとに見出しを繰り返す");
    private final JCheckBox zebra = check("1 行おきに色を敷く");
    private final JCheckBox gridLines = check("罫線を引く");
    private final JCheckBox totalRow = check("最後に合計を出す");
    private final JCheckBox isDefault = check("この帳票の既定にする");
    private final JRadioButton scopeMine = radio("自分だけ", true);
    private final JRadioButton scopeAll = radio("全社", false);

    private final JLabel widthNote = Ui.label("", Ui.FontBase, Ui.TextSub);

    private ReportLayout layout = new ReportLayout();

    private WPanel columnTools;
    private WPanel columnCard;
    private java.util.List<java.util.List<RowWrap.Item>> toolGroups;

    /** 列の一覧の下のボタン行は、狭いと折り返す (C# は固定位置で、狭いと右端が切れていた)。 */
    @Override
    public void doLayout() {
        if (toolGroups != null) {
            var in = columnCard.getInsets();
            var width = getWidth() - 334 - 15 - in.left - in.right;
            var lines = RowWrap.place(0, 6, width, 34, 0, toolGroups);
            RowWrap.height(columnTools, 6 + lines * 34);
        }
        super.doLayout();
    }
    private boolean loading;

    public ReportLayoutEditor(Session session) {
        this(session, null);
    }

    public ReportLayoutEditor(Session session, String fixedReportKey) {
        this.session = session;
        this.reportFixed = fixedReportKey != null;

        dock(Dock.FILL);
        setBackground(Ui.Surface);
        setFont(Ui.FontBase);
        padding(0);

        var group = new ButtonGroup();
        group.add(scopeMine);
        group.add(scopeAll);

        buildColumns();

        /* C# の TableLayoutPanel (列 1 = 100%、列 2 = 340px)。左の列は右に 12px 空ける */
        var split = new WPanel().dock(Dock.FILL).back(Ui.Surface);
        var columnCard = buildColumnCard();
        var gap = new WPanel().dock(Dock.RIGHT).width(15).back(Ui.Surface);
        var paperCard = buildPaperCard();
        Win.dock(paperCard, Dock.RIGHT);
        Win.width(paperCard, 334);
        split.add(columnCard);
        split.add(gap);
        split.add(paperCard);

        add(split);
        add(buildBottom());
        add(buildTop(fixedReportKey));

        loadReports(fixedReportKey);
        loadSavedList();
        loadLayout();
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private static NumericUpDown spin(int min, int max, int value) {
        var n = new NumericUpDown();
        n.setMinimum(min);
        n.setMaximum(max);
        n.setValue(value);
        Win.width(n, 64);
        n.setFont(Ui.FontBase);
        n.setTextAlignRight(true);
        return n;
    }

    private static JCheckBox check(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    private static JRadioButton radio(String text, boolean checked) {
        var r = new JRadioButton(text, checked);
        r.setFont(Ui.FontBase);
        r.setOpaque(false);
        return r;
    }

    private WPanel buildTop(String fixedReportKey) {
        var panel = new WPanel().dock(Dock.TOP).height(48).back(Ui.Surface);

        var x = new int[] {0};
        java.util.function.BiConsumer<JComponent, int[]> add = (c, wt) -> {
            Win.add(panel, c, x[0], wt[1]);
            x[0] += wt[0];
        };

        add.accept(Ui.caption("帳票"), new int[] {44, 15});
        report.setEnabled(fixedReportKey == null);
        report.onSelectedIndexChanged(() -> {
            if (loading) return;
            loadSavedList();
            loadLayout();
        });
        add.accept(report, new int[] {280, 10});

        add.accept(Ui.caption("設定"), new int[] {44, 15});
        saved.onSelectedIndexChanged(() -> {
            if (!loading) loadLayout();
        });
        add.accept(saved, new int[] {280, 10});

        var reset = Ui.normalButton("既定に戻す", 110);
        reset.addActionListener(e -> resetToCatalog());
        add.accept(reset, new int[] {120, 8});

        return panel;
    }

    private void buildColumns() {
        Win.dock(columns, Dock.FILL);
        columns.setAllowUserToAddRows(false);
        columns.setAllowUserToDeleteRows(false);
        columns.setReadOnly(false);
        columns.setSelectionMode(DataGridView.SelectionMode.FULL_ROW_SELECT);
        columns.setMultiSelect(false);
        columns.setBackgroundColor(Color.WHITE);
        columns.setFont(Ui.FontBase);
        columns.columnHeadersDefaultCellStyle.backColor = Ui.Surface;
        columns.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        columns.setRowHeight(26);

        var visible = GridColumn.check("Visible", "出す", 44);
        var key = GridColumn.text("Key", "列", 120).readOnly(true);
        var caption = GridColumn.text("Caption", "見出し", 150);
        var width = GridColumn.text("Width", "幅 (mm)", 74).align(CellStyle.Align.RIGHT);
        var align = GridColumn.combo("Align", "寄せ", 70)
                .items(Arrays.stream(ColumnAligns.All).map(ColumnAligns::name).map(s -> (Object) s).toList());

        var format = GridColumn.combo("Format", "書式", 76)
                .items(Arrays.stream(ValueFormats.All).map(ValueFormats::name).map(s -> (Object) s).toList());

        var total = GridColumn.check("Total", "合計", 48);

        columns.columns.addRange(visible, key, caption, width, align, format, total);

        /* チェックは押した瞬間に反映させたい (フォーカスが外れるまで待たせない)。
           Java の表は、チェックを押すと値がすぐ確定する */
        columns.onCurrentCellDirtyStateChanged(columns::commitEdit);
        columns.onCellValueChanged(e -> {
            if (e.rowIndex >= 0) updateWidthNote();
        });

        /* 見出しや幅の入力が落ちないよう、変な値は静かに戻す (Java の表では起きない) */
        columns.onDataError(() -> { });
    }

    private WPanel buildColumnCard() {
        var card = Ui.card("出力する列");
        card.dock(Dock.FILL);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(40).back(Color.WHITE);

        var up = Ui.normalButton("↑ 上へ", 84);
        Win.location(up, 0, 6);
        up.addActionListener(e -> moveRow(-1));

        var down = Ui.normalButton("↓ 下へ", 84);
        Win.location(down, 90, 6);
        down.addActionListener(e -> moveRow(1));

        var all = Ui.normalButton("全部出す", 90);
        Win.location(all, 186, 6);
        all.addActionListener(e -> setAllVisible(true));

        var none = Ui.normalButton("全部隠す", 90);
        Win.location(none, 282, 6);
        none.addActionListener(e -> setAllVisible(false));

        var fit = Ui.normalButton("幅を用紙に合わせる", 150);
        Win.location(fit, 378, 6);
        fit.addActionListener(e -> fitWidths());

        Win.location(widthNote, 536, 12);

        for (var c : new JComponent[] {up, down, all, none, fit, widthNote}) bottom.add(c);
        columnTools = bottom;
        columnCard = card;
        toolGroups = java.util.List.of(
                java.util.List.of(RowWrap.Item.of(up, 90, 0), RowWrap.Item.of(down, 96, 0), RowWrap.Item.of(all, 96, 0), RowWrap.Item.of(none, 96, 0)),
                java.util.List.of(RowWrap.Item.of(fit, 158, 0)),
                java.util.List.of(RowWrap.Item.of(widthNote, 0, 6)));

        card.add(columns);
        card.add(bottom);
        return card;
    }

    private WPanel buildPaperCard() {
        var card = Ui.card("用紙と見出し");

        var y = new int[] {0};
        var panel = new WPanel().back(Color.WHITE);

        java.util.function.BiConsumer<String, JComponent> row = (caption, control) -> rowOf(panel, y, caption, control, 30);
        java.util.function.Consumer<JComponent> line = control -> {
            Win.add(panel, control, 0, y[0]);
            y[0] += 26;
        };

        paper.addItems(Arrays.stream(PaperSize.All).map(p -> (Object) p.name).toArray());
        paper.onSelectedIndexChanged(this::updateWidthNote);
        row.accept("用紙", paper);

        orientation.addItems("縦", "横");
        orientation.onSelectedIndexChanged(this::updateWidthNote);
        row.accept("向き", orientation);

        /* 余白 4 つは、上下を 1 段目・左右を 2 段目にして縦に 2 行で置く */
        var margins = new WPanel().size(196, 58).back(Color.WHITE);
        addMargin(margins, "上", marginTop, 0, 0);
        addMargin(margins, "下", marginBottom, 100, 0);
        addMargin(margins, "左", marginLeft, 0, 30);
        addMargin(margins, "右", marginRight, 100, 30);
        rowOf(panel, y, "余白 (mm)", margins, 64);

        row.accept("文字 (pt)", fontSize);
        row.accept("表題", title);
        row.accept("見出しの文言", headerText);
        row.accept("脚注", footerText);

        y[0] += 6;
        line.accept(showCompany);
        line.accept(showPrintedAt);
        line.accept(showPageNo);
        line.accept(repeatHeader);
        line.accept(gridLines);
        line.accept(zebra);
        line.accept(totalRow);

        y[0] += 10;
        var scope = new WPanel().size(300, 26).back(Color.WHITE);
        Win.add(scope, scopeMine, 0, 4);
        Win.add(scope, scopeAll, 110, 4);
        rowOf(panel, y, "保存先", scope, 32);

        row.accept("設定の名前", layoutName);
        line.accept(isDefault);

        /* C# の AutoScroll = true。中身が収まらないときだけスクロールバーを出す */
        var scroll = new JScrollPane(panel);
        scroll.setBorder(BorderFactory.createEmptyBorder());
        scroll.getViewport().setBackground(Color.WHITE);
        scroll.getVerticalScrollBar().setUnitIncrement(16);
        Win.dock(scroll, Dock.FILL);
        card.add(scroll);
        return card;
    }

    private static void rowOf(WPanel panel, int[] y, String caption, JComponent control, int height) {
        var label = Ui.caption(caption);
        Win.add(panel, label, 0, y[0] + 5);
        Win.add(panel, control, 100, y[0]);
        y[0] += height;
    }

    private void addMargin(WPanel margins, String text, NumericUpDown spin, int x, int top) {
        var l = Ui.caption(text);
        Win.add(margins, l, x, top + 5);
        Win.add(margins, spin, x + 22, top);
        spin.onValueChanged(this::updateWidthNote);
    }

    private WPanel buildBottom() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save());

        var preview = Ui.normalButton("見本を印刷プレビュー", 170);
        preview.addActionListener(e -> previewSample());

        var delete = Ui.normalButton("この設定を削除", 130);
        delete.addActionListener(e -> delete());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(save, preview, delete);

        panel.add(flow);
        return panel;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadReports(String fixedReportKey) {
        loading = true;
        report.clearItems();
        for (var def : ReportCatalog.All) report.addItems(new ReportItem(def));

        int index = 0;
        if (fixedReportKey != null) {
            for (int i = 0; i < ReportCatalog.All.length; i++) {
                if (ReportCatalog.All[i].key.equals(fixedReportKey)) {
                    index = i;
                    break;
                }
            }
        }

        if (report.getItemCount() > 0) report.setSelectedIndex(index);
        loading = false;
    }

    private String reportKey() {
        return report.getSelectedItem() instanceof ReportItem ri ? ri.def.key : "";
    }

    private void loadSavedList() {
        loading = true;
        saved.clearItems();
        saved.addItems("(新規に作る)");

        try {
            for (var l : session.layouts.listReportLayouts(reportKey(), session.currentUser().userId))
                saved.addItems(new LayoutItem(l));
        } catch (Exception ex) {
            /* 設定の表がまだ無い場合。既定だけで編集できるようにする */
        }

        /* 保存済みがあれば、実際に使われるものを選んでおく */
        saved.setSelectedIndex(saved.getItemCount() > 1 ? 1 : 0);
        loading = false;
    }

    private void loadLayout() {
        layout = saved.getSelectedItem() instanceof LayoutItem item
                ? LayoutService.mergeWithCatalog(item.layout)
                : ReportCatalog.defaultLayout(reportKey());

        bindLayout();
    }

    private void resetToCatalog() {
        if (!Ui.confirm(this, "画面の内容を、この帳票の既定に戻します。よろしいですか?")) return;

        var keepId = layout.layoutId;
        var keepName = layout.layoutName;
        var keepOwner = layout.ownerUserId;

        layout = ReportCatalog.defaultLayout(reportKey());
        layout.layoutId = keepId;
        layout.layoutName = keepName;
        layout.ownerUserId = keepOwner;

        bindLayout();
    }

    private void bindLayout() {
        loading = true;

        int paperIndex = 0;
        for (int i = 0; i < PaperSize.All.length; i++) {
            if (PaperSize.All[i].code.equals(layout.paperSize)) {
                paperIndex = i;
                break;
            }
        }
        paper.setSelectedIndex(paperIndex);
        orientation.setSelectedIndex(layout.isLandscape() ? 1 : 0);
        marginTop.setValue(clamp(layout.marginTopMm, marginTop));
        marginBottom.setValue(clamp(layout.marginBottomMm, marginBottom));
        marginLeft.setValue(clamp(layout.marginLeftMm, marginLeft));
        marginRight.setValue(clamp(layout.marginRightMm, marginRight));
        fontSize.setValue(clamp(layout.fontSize.intValue(), fontSize));

        title.setText(layout.title == null ? "" : layout.title);
        headerText.setText(layout.headerText == null ? "" : layout.headerText);
        footerText.setText(layout.footerText == null ? "" : layout.footerText);
        layoutName.setText(layout.layoutName);

        showCompany.setSelected(layout.showCompanyName);
        showPrintedAt.setSelected(layout.showPrintedAt);
        showPageNo.setSelected(layout.showPageNo);
        repeatHeader.setSelected(layout.repeatHeader);
        zebra.setSelected(layout.zebraStripe);
        gridLines.setSelected(layout.gridLines);
        totalRow.setSelected(layout.showTotalRow);
        isDefault.setSelected(layout.isDefault);

        if (layout.layoutId != 0) {
            scopeMine.setSelected(!layout.isCommon());
            scopeAll.setSelected(layout.isCommon());
        }

        columns.rows.clear();
        for (var c : layout.columns.stream()
                .sorted(Comparator.comparingInt((ReportLayoutColumn c) -> c.displayOrder).thenComparing(c -> c.columnKey))
                .toList()) {
            var index = Ui.addRow(columns,
                    c.isVisible, c.columnKey, c.effectiveCaption(), c.widthMm,
                    ColumnAligns.name(c.align), ValueFormats.name(c.valueFormat), c.isTotal);

            columns.rows.get(index).tag = c.columnKey;
        }

        loading = false;
        updateWidthNote();
    }

    private static BigDecimal clamp(int value, NumericUpDown spin) {
        return BigDecimal.valueOf(Math.clamp(value, spin.getMinimum().intValue(), spin.getMaximum().intValue()));
    }

    /*================================================================
     * 画面の操作
     *==============================================================*/

    private void moveRow(int delta) {
        var current = columns.getCurrentRow();
        if (current == null) return;

        var from = current.index();
        var to = from + delta;
        if (to < 0 || to >= columns.rows.count()) return;

        /* 値だけを入れ替える。行そのものを動かすと、
           コンボ列の候補が抜け落ちることがある */
        for (int i = 0; i < columns.columns.count(); i++) {
            var a = columns.rows.get(from).cells(i).getValue();
            var b = columns.rows.get(to).cells(i).getValue();
            columns.rows.get(from).cells(i).setValue(b);
            columns.rows.get(to).cells(i).setValue(a);
        }
        var tag = columns.rows.get(from).tag;
        columns.rows.get(from).tag = columns.rows.get(to).tag;
        columns.rows.get(to).tag = tag;

        columns.setCurrentCell(columns.rows.get(to).cells(0));
    }

    private void setAllVisible(boolean visible) {
        for (var row : columns.rows) row.cells("Visible").setValue(visible);
        updateWidthNote();
    }

    private static boolean isTrue(Object v) {
        return Boolean.TRUE.equals(v);
    }

    /** 出す列の幅を、用紙の内側にちょうど収まるよう同じ割合で伸縮させる。 */
    private void fitWidths() {
        var rows = columns.rows.stream().filter(r -> isTrue(r.cells("Visible").getValue())).toList();

        if (rows.isEmpty()) {
            Ui.warn(this, "出す列がありません。");
            return;
        }

        var total = Dec.sum(rows, r -> toDecimal(r.cells("Width").getValue(), new BigDecimal("25")));
        if (total.signum() <= 0) return;

        var body = BigDecimal.valueOf(currentBodyWidthMm());
        var scale = Dec.div(body, total);

        for (var r : rows) {
            var w = Dec.round(toDecimal(r.cells("Width").getValue(), new BigDecimal("25")).multiply(scale), 1);
            r.cells("Width").setValue(Dec.min(Dec.max(w, BigDecimal.valueOf(5)), BigDecimal.valueOf(200)));
        }
        updateWidthNote();
    }

    private double currentBodyWidthMm() {
        var p = PaperSize.All[Math.max(0, paper.getSelectedIndex())];
        var landscape = orientation.getSelectedIndex() == 1;
        var width = landscape ? p.heightMm : p.widthMm;
        return Math.max(10, width - marginLeft.getValue().doubleValue() - marginRight.getValue().doubleValue());
    }

    private void updateWidthNote() {
        if (loading) return;

        var total = Dec.sum(columns.rows.stream().filter(r -> isTrue(r.cells("Visible").getValue())).toList(),
                r -> toDecimal(r.cells("Width").getValue(), new BigDecimal("25")));

        // C# の Math.Round(double, 1) (偶数丸め) を decimal にしたもの
        var body = BigDecimal.valueOf(currentBodyWidthMm()).setScale(1, RoundingMode.HALF_EVEN);

        var text = "列の幅の合計 " + Fmt.n(total, "0.#") + " mm ／ 用紙の内側 " + Fmt.n(body, "0.#") + " mm";
        widthNote.setForeground(total.compareTo(body) > 0 ? Ui.Danger : Ui.TextSub);

        if (total.compareTo(body) > 0) text += "　※ 縮めて刷られます";
        widthNote.setText(text);
        widthNote.revalidate();
    }

    private static BigDecimal toDecimal(Object value, BigDecimal fallback) {
        var v = new BigDecimal[1];
        return ReportTable.tryDecimal(value, v) ? v[0] : fallback;
    }

    /*================================================================
     * 画面 → レイアウト
     *==============================================================*/

    private ReportLayout collect() {
        var l = layout.clone();
        l.reportKey = reportKey();
        l.layoutName = layoutName.getText().isBlank() ? "既定" : layoutName.getText().strip();
        l.ownerUserId = scopeAll.isSelected() ? null : session.currentUser().userId;
        l.title = title.getText().strip();
        l.paperSize = PaperSize.All[Math.max(0, paper.getSelectedIndex())].code;
        l.orientation = orientation.getSelectedIndex() == 1 ? "LANDSCAPE" : "PORTRAIT";
        l.marginTopMm = marginTop.getValue().intValue();
        l.marginBottomMm = marginBottom.getValue().intValue();
        l.marginLeftMm = marginLeft.getValue().intValue();
        l.marginRightMm = marginRight.getValue().intValue();
        l.fontSize = fontSize.getValue();
        l.headerText = headerText.getText().strip();
        l.footerText = footerText.getText().strip();
        l.showCompanyName = showCompany.isSelected();
        l.showPrintedAt = showPrintedAt.isSelected();
        l.showPageNo = showPageNo.isSelected();
        l.repeatHeader = repeatHeader.isSelected();
        l.zebraStripe = zebra.isSelected();
        l.gridLines = gridLines.isSelected();
        l.showTotalRow = totalRow.isSelected();
        l.isDefault = isDefault.isSelected();

        columns.commitEdit();
        l.columns.clear();
        var order = 0;
        for (var row : columns.rows) {
            order += 10;
            var c = new ReportLayoutColumn();
            c.columnKey = row.tag instanceof String s ? s
                    : row.cells("Key").getValue() != null ? row.cells("Key").getValue().toString() : "";
            c.caption = row.cells("Caption").getValue() == null ? null : row.cells("Caption").getValue().toString();
            c.displayOrder = order;
            c.widthMm = Dec.min(Dec.max(toDecimal(row.cells("Width").getValue(), new BigDecimal("25")), BigDecimal.valueOf(5)), BigDecimal.valueOf(200));
            c.align = nameToCode(str(row.cells("Align").getValue()), ColumnAligns.All, ColumnAligns::name, ColumnAligns.Left);
            c.valueFormat = nameToCode(str(row.cells("Format").getValue()), ValueFormats.All, ValueFormats::name, ValueFormats.Text);
            c.isVisible = isTrue(row.cells("Visible").getValue());
            c.isTotal = isTrue(row.cells("Total").getValue());
            l.columns.add(c);
        }
        return l;
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    private static String nameToCode(String name, String[] codes, Function<String, String> nameOf, String fallback) {
        return Arrays.stream(codes).filter(c -> Objects.equals(nameOf.apply(c), name)).findFirst().orElse(fallback);
    }

    /*================================================================
     * 保存・削除・見本
     *==============================================================*/

    /** 保存 (テストから呼べるように公開する)。 */
    public void save() {
        try {
            var l = collect();

            /* 保存先を変えたときは新しい行にする (自分用として写しを作る動きになる) */
            if (l.layoutId != 0 && !Objects.equals(l.ownerUserId, layout.ownerUserId)) l.layoutId = 0;

            var id = Ui.busyResult(this, () -> session.layouts.saveReportLayout(l, session.currentUser()));

            Ui.info(this, l.ownerUserId == null
                    ? "全社の設定として保存しました。"
                    : "自分の設定として保存しました。");

            loadSavedList();
            for (int i = 1; i < saved.getItemCount(); i++) {
                if (saved.getItemAt(i) instanceof LayoutItem li && li.layout.layoutId == id) {
                    saved.setSelectedIndex(i);
                    break;
                }
            }
            loadLayout();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** 削除 (テストから呼べるように公開する)。 */
    public void delete() {
        if (layout.layoutId == 0) {
            Ui.warn(this, "まだ保存されていない設定です。");
            return;
        }

        if (!Ui.confirm(this, layout.layoutName + " を削除します。よろしいですか?")) return;

        try {
            session.layouts.deleteReportLayout(layout.layoutId, session.currentUser());
            loadSavedList();
            loadLayout();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /**
     * 見本で印刷プレビューを出す。
     * 実データは画面によって違うので、ここでは形だけを見てもらう。
     */
    private void previewSample() {
        ReportLayout l;
        try {
            l = collect();
            if (l.columns.stream().noneMatch(c -> c.isVisible)) {
                Ui.warn(this, "出す列がありません。");
                return;
            }
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        var table = new ReportTable();
        table.title = l.title == null || l.title.isBlank() ? ReportCatalog.nameOf(reportKey()) : l.title;
        table.subtitle = "見本 (実際のデータではありません)";
        table.columns = l.visibleColumns();

        for (int i = 1; i <= 24; i++) {
            var row = new Object[table.columns.size()];
            for (int c = 0; c < table.columns.size(); c++) {
                final int n = i;
                row[c] = switch (table.columns.get(c).valueFormat) {
                    case ValueFormats.Money -> Dec.div(BigDecimal.valueOf(1_000_000), n);
                    case ValueFormats.Number -> n * 3;
                    case ValueFormats.Percent -> Dec.div(BigDecimal.valueOf(100), n);
                    case ValueFormats.Date -> LocalDate.now().minusDays(n);
                    default -> table.columns.get(c).effectiveCaption() + " " + n;
                };
            }
            table.rows.add(row);
        }

        new ReportPrinter(table, l, session.companyName()).showPreview(this);
    }

    /*--- テスト用 ---*/

    /** 表 (テストで中身を確かめる)。 */
    public DataGridView columnsGrid() {
        return columns;
    }

    /** いま画面に出ているレイアウト。 */
    public ReportLayout currentLayout() {
        return layout;
    }

    /** 設定の名前の欄 (テストで入力する)。 */
    public TextBox layoutNameBox() {
        return layoutName;
    }

    /*================================================================
     * コンボの中身
     *==============================================================*/

    private static final class ReportItem {
        ReportItem(ReportDef def) {
            this.def = def;
        }

        final ReportDef def;

        @Override
        public String toString() {
            return def.category + " : " + def.name;
        }
    }

    private static final class LayoutItem {
        LayoutItem(ReportLayout layout) {
            this.layout = layout;
        }

        final ReportLayout layout;

        @Override
        public String toString() {
            return (layout.isCommon() ? "全社" : "自分") + " : " + layout.layoutName
                    + (layout.isDefault ? " (既定)" : "");
        }
    }
}
