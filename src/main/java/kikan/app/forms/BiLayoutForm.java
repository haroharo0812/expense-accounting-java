package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.GridRow;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.BiLayout;
import kikan.core.models.BiLayoutCard;
import kikan.core.models.BiMetricCatalog;
import kikan.core.models.ChartKinds;
import kikan.core.models.SortModes;

import javax.swing.ButtonGroup;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JRadioButton;
import java.awt.Color;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.Function;

/**
 * BI 画面の表示設定。
 *
 * 「何を」「どの形で」「どの順で」「何枚」出すかを、この 1 画面で決める。
 * カードは指標ごとに 1 行あり、出す / 出さないをチェックで切り替える。
 *
 * 保存するまでデータベースには触らない。
 * 「自分だけ」で保存すればその人の画面だけが変わり、
 * 「全社」で保存すると、自分用の設定を持たない人の画面が変わる。
 */
public final class BiLayoutForm extends FormBase {
    private final Session session;

    private final ComboBox saved = Ui.combo(280);
    private final DataGridView cards = new DataGridView();

    private final NumericUpDown columnCount = new NumericUpDown();
    private final NumericUpDown cardHeight = new NumericUpDown();

    private final TextBox layoutName = Ui.text(180);
    private final JCheckBox showKpi = check("上に売上高と営業利益を出す");
    private final JCheckBox isDefault = check("この設定を既定にする");
    private final JRadioButton scopeMine = radio("自分だけ", true);
    private final JRadioButton scopeAll = radio("全社", false);
    private final JLabel note = Ui.label("", Ui.FontBase, Ui.TextSub);

    private BiLayout layout = new BiLayout();
    private boolean loading;

    public BiLayoutForm(Session session) {
        this.session = session;

        columnCount.setMinimum(1);
        columnCount.setMaximum(3);
        columnCount.setValue(2);
        Win.width(columnCount, 56);
        columnCount.setFont(Ui.FontBase);
        columnCount.setTextAlignRight(true);

        // 最大を先に決める (最小 140 が既定の最大 100 を超えて、値が行き来しないように)
        cardHeight.setMaximum(800);
        cardHeight.setMinimum(140);
        cardHeight.setIncrement(10);
        cardHeight.setValue(260);
        Win.width(cardHeight, 72);
        cardHeight.setFont(Ui.FontBase);
        cardHeight.setTextAlignRight(true);

        var group = new ButtonGroup();
        group.add(scopeMine);
        group.add(scopeAll);

        setText("BI 画面の表示設定");
        minimumSize(940, 580);
        size(1020, 640);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        padding(16, 12, 16, 12);

        buildCards();

        var card = Ui.card("出すカード");
        card.dock(Dock.FILL);
        card.add(cards);
        card.add(buildCardTools());

        add(card);
        add(buildBottom());
        add(buildTop());

        loadSavedList();
        loadLayout();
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

    /*================================================================
     * 組み立て
     *==============================================================*/

    private WPanel buildTop() {
        var panel = new WPanel().dock(Dock.TOP).height(84).back(Ui.Surface);

        var x = new int[] {0};
        Placer add = (c, width, top) -> {
            Win.add(panel, c, x[0], top);
            x[0] += width;
        };

        add.add(Ui.caption("設定"), 44, 13);
        saved.onSelectedIndexChanged(() -> {
            if (!loading) loadLayout();
        });
        add.add(saved, 300, 8);

        var reset = Ui.normalButton("既定に戻す", 110);
        reset.addActionListener(e -> resetToCatalog());
        add.add(reset, 120, 6);

        x[0] = 0;
        add.add(Ui.caption("横に並べる枚数"), 104, 47);
        add.add(columnCount, 70, 43);

        add.add(Ui.caption("カードの高さ"), 88, 47);
        add.add(cardHeight, 86, 43);

        add.add(showKpi, 210, 46);

        return panel;
    }

    /** C# のローカル関数 Add(Control, width, top)。 */
    private interface Placer {
        void add(JComponent c, int width, int top);
    }

    private void buildCards() {
        Win.dock(cards, Dock.FILL);
        cards.setAllowUserToAddRows(false);
        cards.setAllowUserToDeleteRows(false);
        cards.setReadOnly(false);
        cards.setSelectionMode(DataGridView.SelectionMode.FULL_ROW_SELECT);
        cards.setMultiSelect(false);
        cards.setBackgroundColor(Color.WHITE);
        cards.setFont(Ui.FontBase);
        cards.columnHeadersDefaultCellStyle.backColor = Ui.Surface;
        cards.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        cards.setRowHeight(26);

        var visible = GridColumn.check("Visible", "出す", 44);
        var metric = GridColumn.text("Metric", "指標", 170).readOnly(true);
        var title = GridColumn.text("Title", "見出し", 160);

        var kind = GridColumn.combo("Kind", "表示形式", 96)
                .items(Arrays.stream(ChartKinds.All).map(ChartKinds::name).map(s -> (Object) s).toList());

        var sort = GridColumn.combo("Sort", "並び", 84)
                .items(Arrays.stream(SortModes.All).map(SortModes::name).map(s -> (Object) s).toList());

        var top = GridColumn.text("TopN", "上位", 52).align(CellStyle.Align.RIGHT);
        var span = GridColumn.text("Span", "列数", 52).align(CellStyle.Align.RIGHT);
        var legend = GridColumn.check("Legend", "凡例", 48);
        var value = GridColumn.check("Value", "数字", 48);

        cards.columns.addRange(visible, metric, title, kind, sort, top, span, legend, value);

        cards.onCurrentCellDirtyStateChanged(cards::commitEdit);
        cards.onCellValueChanged(e -> {
            if (e.rowIndex >= 0) updateNote();
        });
        cards.onDataError(() -> { });

        /* その指標で出せない形を選ばせない。
           選択中の行に合わせて、コンボの中身を入れ替える */
        cards.onCellBeginEdit(e -> {
            if (e.rowIndex < 0 || !"Kind".equals(cards.columns.get(e.columnIndex).name)) return;

            var key = cards.rows.get(e.rowIndex).tag instanceof String s ? s : "";
            var m = BiMetricCatalog.find(key);
            var allowed = m != null ? m.allowedKinds : ChartKinds.All;

            if (cards.table().getEditorComponent() instanceof JComboBox<?> raw) {
                @SuppressWarnings("unchecked")
                var combo = (JComboBox<Object>) raw;
                var current = cards.rows.get(e.rowIndex).cells(e.columnIndex).getValue();
                combo.removeAllItems();
                for (var k : allowed) combo.addItem(ChartKinds.name(k));
                if (current != null) combo.setSelectedItem(current);
            }
        });
    }

    private WPanel buildCardTools() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(40).back(Color.WHITE);

        var up = Ui.normalButton("↑ 上へ", 84);
        Win.location(up, 0, 6);
        up.addActionListener(e -> moveRow(-1));

        var down = Ui.normalButton("↓ 下へ", 84);
        Win.location(down, 90, 6);
        down.addActionListener(e -> moveRow(1));

        Win.location(note, 190, 13);

        panel.add(up);
        panel.add(down);
        panel.add(note);
        return panel;
    }

    private WPanel buildBottom() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(0, 12, 0, 0);

        var x = new int[] {0};
        Placer add = (c, width, top) -> {
            Win.add(panel, c, x[0], top);
            x[0] += width;
        };

        add.add(Ui.caption("保存先"), 50, 18);
        add.add(scopeMine, 90, 16);
        add.add(scopeAll, 70, 16);
        add.add(Ui.caption("名前"), 40, 18);
        add.add(layoutName, 196, 14);
        add.add(isDefault, 180, 16);

        var save = Ui.primaryButton("保存して反映", 130);
        Win.add(panel, save, x[0] + 10, 12);
        save.addActionListener(e -> save());

        var delete = Ui.normalButton("削除", 80);
        Win.add(panel, delete, x[0] + 150, 12);
        delete.addActionListener(e -> delete());

        var close = Ui.normalButton("閉じる", 90);
        Win.dock(close, Dock.RIGHT);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));
        panel.add(close);

        cancelButton(close);
        return panel;
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadSavedList() {
        loading = true;
        saved.clearItems();
        saved.addItems("(新規に作る)");

        try {
            for (var l : session.layouts.listBiLayouts(session.currentUser().userId))
                saved.addItems(new LayoutItem(l));
        } catch (Exception ex) {
            /* 設定の表がまだ無い場合。既定だけで編集できるようにする */
        }

        saved.setSelectedIndex(saved.getItemCount() > 1 ? 1 : 0);
        loading = false;
    }

    private void loadLayout() {
        if (saved.getSelectedItem() instanceof LayoutItem item) {
            layout = item.layout.clone();
        } else {
            layout = new BiLayout();
            layout.layoutName = "既定";
            layout.cards = BiMetricCatalog.defaultCards();
        }

        mergeWithCatalog(layout);
        bindLayout();
    }

    /**
     * 保存したあとに指標が増えていたら、隠した状態で行を足す。
     * 無くなった指標の行は落とす (出しても描けない)。
     */
    private static void mergeWithCatalog(BiLayout layout) {
        layout.cards.removeIf(c -> BiMetricCatalog.find(c.metricKey) == null);

        var no = layout.cards.isEmpty() ? 0 : layout.cards.stream().mapToInt(c -> c.cardNo).max().orElse(0);
        var order = layout.cards.isEmpty() ? 0 : layout.cards.stream().mapToInt(c -> c.displayOrder).max().orElse(0);

        for (var metric : BiMetricCatalog.All) {
            if (layout.cards.stream().anyMatch(c -> Objects.equals(c.metricKey, metric.key))) continue;

            no++;
            order += 10;
            var c = new BiLayoutCard();
            c.cardNo = no;
            c.metricKey = metric.key;
            c.chartKind = metric.defaultKind;
            c.displayOrder = order;
            c.isVisible = false;
            c.showValue = ChartKinds.HorizontalBar.equals(metric.defaultKind) || ChartKinds.Pie.equals(metric.defaultKind);
            layout.cards.add(c);
        }
    }

    private void resetToCatalog() {
        if (!Ui.confirm(this, "画面の内容を既定の並びに戻します。よろしいですか?")) return;

        var keepId = layout.layoutId;
        var keepName = layout.layoutName;
        var keepOwner = layout.ownerUserId;

        layout = new BiLayout();
        layout.layoutId = keepId;
        layout.layoutName = keepName;
        layout.ownerUserId = keepOwner;
        layout.cards = BiMetricCatalog.defaultCards();
        mergeWithCatalog(layout);
        bindLayout();
    }

    private void bindLayout() {
        loading = true;

        columnCount.setValue(Math.clamp(layout.columnCount, 1, 3));
        cardHeight.setValue(Math.clamp(layout.cardHeight, 140, 800));
        showKpi.setSelected(layout.showKpi);
        isDefault.setSelected(layout.isDefault);
        layoutName.setText(layout.layoutName);

        if (layout.layoutId != 0) {
            scopeMine.setSelected(!layout.isCommon());
            scopeAll.setSelected(layout.isCommon());
        }

        cards.rows.clear();
        for (var c : layout.cards.stream()
                .sorted(Comparator.comparingInt((BiLayoutCard c) -> c.displayOrder).thenComparingInt(c -> c.cardNo))
                .toList()) {
            var metric = BiMetricCatalog.find(c.metricKey);

            var index = Ui.addRow(cards,
                    c.isVisible,
                    metric != null ? metric.name : c.metricKey,
                    c.title == null ? "" : c.title,
                    ChartKinds.name(c.chartKind),
                    SortModes.name(c.sortMode),
                    c.topN == 0 ? "" : String.valueOf(c.topN),
                    c.columnSpan,
                    c.showLegend,
                    c.showValue);

            var row = cards.rows.get(index);
            row.tag = c.metricKey;

            /* その指標で効かない設定は、触れないようにして誤解を減らす */
            if (metric != null) {
                row.cells("TopN").readOnly = !metric.supportsTopN;
                row.cells("Sort").readOnly = !metric.supportsSort;

                if (!metric.supportsTopN) row.cells("TopN").style().backColor = Ui.Surface;
                if (!metric.supportsSort) row.cells("Sort").style().backColor = Ui.Surface;

                row.cells("Metric").toolTipText = metric.description;
            }
        }

        loading = false;
        updateNote();
    }

    /*================================================================
     * 画面の操作
     *==============================================================*/

    private void moveRow(int delta) {
        var current = cards.getCurrentRow();
        if (current == null) return;

        var from = current.index();
        var to = from + delta;
        if (to < 0 || to >= cards.rows.count()) return;

        for (int i = 0; i < cards.columns.count(); i++) {
            var a = cards.rows.get(from).cells(i).getValue();
            var b = cards.rows.get(to).cells(i).getValue();
            cards.rows.get(from).cells(i).setValue(b);
            cards.rows.get(to).cells(i).setValue(a);
        }
        var tag = cards.rows.get(from).tag;
        cards.rows.get(from).tag = cards.rows.get(to).tag;
        cards.rows.get(to).tag = tag;

        /* 触れる / 触れないの印も一緒に動かす */
        refreshRowState(cards.rows.get(from));
        refreshRowState(cards.rows.get(to));
        cards.refresh();

        cards.setCurrentCell(cards.rows.get(to).cells(0));
    }

    private static void refreshRowState(GridRow row) {
        var metric = BiMetricCatalog.find(row.tag instanceof String s ? s : "");
        if (metric == null) return;

        row.cells("TopN").readOnly = !metric.supportsTopN;
        row.cells("Sort").readOnly = !metric.supportsSort;
        row.cells("TopN").style().backColor = metric.supportsTopN ? Color.WHITE : Ui.Surface;
        row.cells("Sort").style().backColor = metric.supportsSort ? Color.WHITE : Ui.Surface;
        row.cells("Metric").toolTipText = metric.description;
    }

    private void updateNote() {
        if (loading) return;

        var count = cards.rows.stream().filter(r -> Boolean.TRUE.equals(r.cells("Visible").getValue())).count();
        note.setText("出すカード " + count + " 枚　横に " + columnCount.getValue().intValue() + " 枚ずつ並べます。");
        note.revalidate();
    }

    /*================================================================
     * 画面 → 設定
     *==============================================================*/

    private BiLayout collect() {
        cards.commitEdit();
        var l = layout.clone();
        l.layoutName = layoutName.getText().isBlank() ? "既定" : layoutName.getText().strip();
        l.ownerUserId = scopeAll.isSelected() ? null : session.currentUser().userId;
        l.columnCount = columnCount.getValue().intValue();
        l.cardHeight = cardHeight.getValue().intValue();
        l.showKpi = showKpi.isSelected();
        l.isDefault = isDefault.isSelected();

        l.cards.clear();
        var no = 0;
        for (var row : cards.rows) {
            no++;
            var key = row.tag instanceof String s ? s : "";
            var metric = BiMetricCatalog.find(key);

            var c = new BiLayoutCard();
            c.cardNo = no;
            c.metricKey = key;
            c.title = str(row.cells("Title").getValue());
            c.chartKind = nameToCode(str(row.cells("Kind").getValue()),
                    metric != null ? metric.allowedKinds : ChartKinds.All, ChartKinds::name,
                    metric != null ? metric.defaultKind : ChartKinds.Bar);
            c.sortMode = nameToCode(str(row.cells("Sort").getValue()),
                    SortModes.All, SortModes::name, SortModes.None);
            c.topN = toInt(row.cells("TopN").getValue(), 0);
            c.columnSpan = Math.clamp(toInt(row.cells("Span").getValue(), 1), 1, columnCount.getValue().intValue());
            c.showLegend = Boolean.TRUE.equals(row.cells("Legend").getValue());
            c.showValue = Boolean.TRUE.equals(row.cells("Value").getValue());
            c.displayOrder = no * 10;
            c.isVisible = Boolean.TRUE.equals(row.cells("Visible").getValue());
            l.cards.add(c);
        }
        return l;
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    private static String nameToCode(String name, String[] codes, Function<String, String> nameOf, String fallback) {
        return Arrays.stream(codes).filter(c -> Objects.equals(nameOf.apply(c), name)).findFirst().orElse(fallback);
    }

    private static int toInt(Object value, int fallback) {
        try {
            var v = Integer.parseInt(value == null ? "" : value.toString().strip());
            return v >= 0 ? v : fallback;
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /*================================================================
     * 保存・削除
     *==============================================================*/

    /** 保存して閉じる (テストから呼べるように公開する)。 */
    public void save() {
        try {
            var l = collect();
            if (l.layoutId != 0 && !Objects.equals(l.ownerUserId, layout.ownerUserId)) l.layoutId = 0;

            Ui.busyResult(this, () -> session.layouts.saveBiLayout(l, session.currentUser()));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    public void delete() {
        if (layout.layoutId == 0) {
            Ui.warn(this, "まだ保存されていない設定です。");
            return;
        }
        if (!Ui.confirm(this, layout.layoutName + " を削除します。よろしいですか?")) return;

        try {
            session.layouts.deleteBiLayout(layout.layoutId, session.currentUser());
            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    public DataGridView cardsGrid() {
        return cards;
    }

    public TextBox layoutNameBox() {
        return layoutName;
    }

    public NumericUpDown columnCountBox() {
        return columnCount;
    }

    private static final class LayoutItem {
        LayoutItem(BiLayout layout) {
            this.layout = layout;
        }

        final BiLayout layout;

        @Override
        public String toString() {
            return (layout.isCommon() ? "全社" : "自分") + " : " + layout.layoutName
                    + (layout.isDefault ? " (既定)" : "");
        }
    }
}
