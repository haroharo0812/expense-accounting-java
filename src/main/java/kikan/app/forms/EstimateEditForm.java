package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.controls.CodeItem;
import kikan.app.controls.CodePickerBox;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionType;
import kikan.core.models.Estimate;
import kikan.core.models.EstimateLine;
import kikan.core.models.Project;
import kikan.core.models.ProjectFilter;
import kikan.core.services.BusinessException;

import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.SwingConstants;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 積算書の編集。明細は階層 (大科目 / 中科目 / 細目) を持ち、
 * 細目だけが金額を持つ。単価は単価マスタか複合単価から引ける。
 */
public final class EstimateEditForm extends FormBase {
    private final Session session;
    private final Estimate estimate;

    private final TextBox title = Ui.text(420);
    private final CodePickerBox partner;
    private final CodePickerBox dept;
    private final CodePickerBox project;
    private final ComboBox constType = Ui.combo(220);
    private final TextBox site = Ui.text(420);
    private final DatePicker date = Ui.datePicker(150);
    private final NumericUpDown ctRate = rate();
    private final NumericUpDown smRate = rate();
    private final NumericUpDown gaRate = rate();
    private final NumericUpDown quoted = quotedBox();
    private final DataGridView grid = Ui.grid();
    private final JLabel totals = Ui.label("", Ui.FontBase, Ui.TextMain);

    private List<ConstructionType> types = new ArrayList<>();

    /**
     * 行が引いてきた元のコード (積算科目・複合単価・単価マスタ)。行の Tag に持たせる。
     * C# 版の不具合を修正: C# の Collect はこれらを引き継がず、保存すると複合単価コードなどが落ちていた。
     */
    private record LineCodes(String costItemCode, String compositeCode, String priceCode) { }
    private List<Project> projects = new ArrayList<>();

    private static NumericUpDown rate() {
        var n = new NumericUpDown();
        Win.width(n, 90);
        n.setDecimalPlaces(2);
        n.setMaximum(100);
        n.setMinimum(0);
        n.setFont(Ui.FontBase);
        return n;
    }

    private static NumericUpDown quotedBox() {
        var n = new NumericUpDown();
        Win.width(n, 150);
        n.setMaximum(new BigDecimal("999999999999"));
        n.setThousandsSeparator(true);
        n.setFont(Ui.FontNumber);
        return n;
    }

    public EstimateEditForm(Session session, Estimate estimate) {
        this.session = session;
        this.estimate = estimate;

        partner = new CodePickerBox();
        Win.width(partner, 280);
        partner.setPlaceholderText("発注者");
        dept = new CodePickerBox();
        Win.width(dept, 220);
        dept.setPlaceholderText("部門");
        dept.allowEmpty = false;
        project = new CodePickerBox();
        Win.width(project, 280);
        project.setPlaceholderText("工事 (任意)");

        setText(estimate.estimateId > 0 ? "積算 - " + estimate.estimateNo : "積算の新規作成");
        font(Ui.FontBase);
        clientSize(1240, 760);
        backColor(Color.WHITE);
        minimumSize(1100, 600);

        add(buildGrid());
        add(buildBottom());
        add(buildHeaderPanel());

        // C# は Load (初めて表示する直前) で読み込む。表示前に済ませておけば同じ結果になる。
        fill();
    }

    private WPanel buildHeaderPanel() {
        var panel = new WPanel().dock(Dock.TOP).height(210).back(Color.WHITE).padding(16, 12, 16, 8);

        var y = new int[] {8};
        record Item(String caption, JComponent control, int gap) { }
        java.util.function.Consumer<Item[]> row = items -> {
            var x = 16;
            for (var it : items) {
                var l = Ui.caption(it.caption());
                Win.add(panel, l, x, y[0] + 4);
                x += 84;
                Win.add(panel, it.control(), x, y[0]);
                x += Win.widthOf(it.control()) + it.gap();
            }
            y[0] += 32;
        };

        row.accept(new Item[] {new Item("件名", title, 24), new Item("積算日", date, 24)});
        row.accept(new Item[] {new Item("発注者", partner, 24), new Item("部門", dept, 24)});
        row.accept(new Item[] {new Item("工事", project, 24), new Item("工事種別", constType, 24)});
        row.accept(new Item[] {new Item("現場", site, 24)});
        row.accept(new Item[] {new Item("共通仮設費%", ctRate, 16), new Item("現場管理費%", smRate, 16),
                new Item("一般管理費%", gaRate, 16), new Item("提出金額", quoted, 16)});

        for (var c : new NumericUpDown[] {ctRate, smRate, gaRate})
            c.onValueChanged(this::recalculate);
        quoted.onValueChanged(this::recalculate);

        var hint = Ui.label("提出金額は値引き後の税込金額です。0 のままなら値引きなしとして扱います。", Ui.FontSub, Ui.TextSub);
        Win.add(panel, hint, 16, y[0] + 4);

        return panel;
    }

    private JComponent buildGrid() {
        var card = Ui.card("内訳 (大科目 / 中科目 / 細目)");
        card.dock(Dock.FILL);

        grid.setAllowUserToAddRows(true);
        grid.setReadOnly(false);

        var level = GridColumn.combo("Level", "階層", 80).items("大科目", "中科目", "細目");
        var costType = GridColumn.combo("CostType", "原価区分", 90).items("材料費", "労務費", "外注費", "機械経費", "経費");

        grid.columns.add(level);
        grid.columns.add(Ui.col("Name", "名称", 260));
        grid.columns.add(Ui.col("Spec", "規格", 180));
        grid.columns.add(costType);
        grid.columns.add(Ui.col("Unit", "単位", 60));
        grid.columns.add(Ui.col("Qty", "数量", 90, true));
        grid.columns.add(Ui.moneyCol("Price", "単価", 110));
        grid.columns.add(Ui.moneyCol("Amount", "金額", 130));
        grid.columns.add(Ui.col("Remarks", "備考", 200));
        grid.columns.get("Amount").readOnly = true;

        grid.onCellValueChanged(e -> { if (e.rowIndex >= 0) recalculate(); });
        grid.onCurrentCellDirtyStateChanged(() -> grid.commitEdit());

        card.add(grid);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(124).back(Ui.Surface).padding(16, 8, 16, 8);

        totals.setVerticalAlignment(SwingConstants.TOP);
        Win.add(bottom, totals, 16, 8, 1100, 56);

        var fromPrice = Ui.normalButton("単価マスタから", 130);
        fromPrice.addActionListener(e -> pickUnitPrice());
        Win.add(bottom, fromPrice, 16, 72);

        var fromComposite = Ui.normalButton("複合単価から", 130);
        fromComposite.addActionListener(e -> pickComposite());
        Win.add(bottom, fromComposite, 154, 72);

        var delRow = Ui.normalButton("行を削除", 100);
        delRow.addActionListener(e -> {
            var row = grid.getCurrentRow();
            if (row != null && !row.isNewRow()) grid.rows.remove(row);
            recalculate();
        });
        Win.add(bottom, delRow, 292, 72);

        var ok = Ui.primaryButton("保存", 110);
        Win.add(bottom, ok, 1240 - 256, 72);
        Win.anchor(ok, Win.Anchor.BOTTOM, Win.Anchor.RIGHT);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(bottom, cancel, 1240 - 140, 72);
        Win.anchor(cancel, Win.Anchor.BOTTOM, Win.Anchor.RIGHT);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(cancel);
        return bottom;
    }

    private void fill() {
        partner.setSource(session.master.listPartners().stream().map(CodeItem::from).toList());
        dept.setSource(session.master.listDepartments().stream().map(CodeItem::from).toList());

        projects = session.projects.search(new ProjectFilter());
        project.setSource(projects.stream().map(p -> new CodeItem(p.projectCode, p.projectName)).toList());

        types = session.keishin.listConstructionTypes();
        constType.addItems("(指定しない)");
        for (var t : types) constType.addItems(t.display());

        title.setText(estimate.title);
        date.setValue(estimate.estimateDate);
        partner.selectByCode(estimate.partnerCode);
        dept.selectByCode(estimate.deptCode);
        project.selectByCode(estimate.projectCode);
        site.setText(estimate.siteAddress == null ? "" : estimate.siteAddress);
        ctRate.setValue(clamp(estimate.commonTempRate, BigDecimal.ZERO, BigDecimal.valueOf(100)));
        smRate.setValue(clamp(estimate.siteMgmtRate, BigDecimal.ZERO, BigDecimal.valueOf(100)));
        gaRate.setValue(clamp(estimate.generalAdminRate, BigDecimal.ZERO, BigDecimal.valueOf(100)));
        quoted.setValue(clamp(estimate.quotedAmount, BigDecimal.ZERO, quoted.getMaximum()));

        var ti = -1;
        for (int i = 0; i < types.size(); i++) {
            if (types.get(i).constTypeCode.equals(estimate.constTypeCode)) { ti = i; break; }
        }
        constType.setSelectedIndex(ti >= 0 ? ti + 1 : 0);

        for (var l : estimate.lines.stream().sorted(Comparator.comparingInt(l -> l.lineNo)).toList()) {
            var i = Ui.addRow(grid,
                    switch (l.itemLevel) { case 1 -> "大科目"; case 2 -> "中科目"; default -> "細目"; },
                    l.itemName, l.spec, Codes.costTypeName(l.costType), l.unitName,
                    l.quantity.signum() == 0 ? "" : Fmt.n(l.quantity, "0.####"),
                    l.unitPrice.signum() == 0 ? null : l.unitPrice, l.amount, l.remarks);
            grid.rows.get(i).tag = new LineCodes(l.costItemCode, l.compositeCode, l.priceCode);
        }

        recalculate();
    }

    private static BigDecimal clamp(BigDecimal v, BigDecimal min, BigDecimal max) {
        return v.compareTo(min) < 0 ? min : v.compareTo(max) > 0 ? max : v;
    }

    private static String costTypeCodeOf(String name) {
        return switch (name) {
            case "労務費" -> Codes.CostLabor;
            case "外注費" -> Codes.CostSubcon;
            case "機械経費" -> Codes.CostMachine;
            case "経費" -> Codes.CostExpense;
            case null, default -> Codes.CostMaterial;
        };
    }

    private Estimate collect() {
        var e = new Estimate();
        e.estimateId = estimate.estimateId;
        e.estimateNo = estimate.estimateNo;
        e.status = estimate.status;
        e.title = title.getText().strip();
        e.estimateDate = date.getValue();
        e.partnerCode = partner.selectedCode();
        e.deptCode = dept.selectedCode() == null ? "" : dept.selectedCode();
        e.siteAddress = site.getText() == null || site.getText().isBlank() ? null : site.getText().strip();
        e.commonTempRate = ctRate.getValue();
        e.siteMgmtRate = smRate.getValue();
        e.generalAdminRate = gaRate.getValue();
        e.quotedAmount = quoted.getValue();
        e.taxCode = estimate.taxCode == null ? "T10" : estimate.taxCode;
        e.remarks = estimate.remarks;

        if (constType.getSelectedIndex() > 0 && constType.getSelectedIndex() - 1 < types.size())
            e.constTypeCode = types.get(constType.getSelectedIndex() - 1).constTypeCode;

        var projectCode = project.selectedCode();
        if (projectCode != null)
            e.projectId = projects.stream().filter(p -> p.projectCode.equals(projectCode)).map(p -> (Integer) p.projectId)
                    .findFirst().orElse(null);

        var no = 0;
        for (var row : grid.rows) {
            if (row.isNewRow()) continue;
            var nv = row.cells("Name").getValue();
            var name = nv == null ? null : nv.toString();
            if (name == null || name.isBlank()) continue;

            no++;
            var qty = tryParse(row.cells("Qty").getValue());
            var price = tryParse(row.cells("Price").getValue());

            var l = new EstimateLine();
            l.lineNo = no;
            l.itemLevel = switch (row.cells("Level").getValue() instanceof String s ? s : "") {
                case "大科目" -> 1;
                case "中科目" -> 2;
                default -> 3;
            };
            l.itemName = name.strip();
            l.spec = str(row.cells("Spec").getValue());
            l.costType = costTypeCodeOf(row.cells("CostType").getValue() instanceof String s ? s : null);
            l.unitName = str(row.cells("Unit").getValue());
            l.quantity = qty;
            l.unitPrice = price;
            l.remarks = str(row.cells("Remarks").getValue());
            if (row.tag instanceof LineCodes codes) {
                l.costItemCode = codes.costItemCode();
                l.compositeCode = codes.compositeCode();
                l.priceCode = codes.priceCode();
            }
            e.lines.add(l);
        }

        return e;
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    /** C# の decimal.TryParse(..., out var x) (失敗は 0)。 */
    private static BigDecimal tryParse(Object v) {
        if (v == null) return BigDecimal.ZERO;
        return ProjectEditForm.parseDecimal(v.toString());
    }

    private void recalculate() {
        try {
            var e = collect();
            e.recalculate(new BigDecimal("0.10"));

            // 計算後の金額を画面へ戻す
            var i = 0;
            for (var row : grid.rows) {
                if (row.isNewRow()) continue;
                var nv = row.cells("Name").getValue();
                if (nv == null || nv.toString().isBlank()) continue;
                if (i < e.lines.size()) {
                    var amount = e.lines.get(i).amount;
                    // 同じ値なら書き戻さない (WinForms は同じ値では CellValueChanged が起きない。無限の連鎖を避ける)
                    if (!(row.cells("Amount").getValue() instanceof BigDecimal cur && cur.compareTo(amount) == 0))
                        row.cells("Amount").setValue(amount);
                }
                i++;
            }

            totals.setText(Ui.toHtml(
                    "直接工事費 " + Fmt.n0(e.directCost) + "　(材料 " + Fmt.n0(e.materialCost) + " / 労務 " + Fmt.n0(e.laborCost) + " / "
                            + "外注 " + Fmt.n0(e.subconCost) + " / 機械 " + Fmt.n0(e.machineCost) + " / 経費 " + Fmt.n0(e.otherCost) + ")"
                            + "\r\n"
                            + "共通仮設費 " + Fmt.n0(e.commonTempCost) + "　現場管理費 " + Fmt.n0(e.siteMgmtCost) + "　"
                            + "工事原価 " + Fmt.n0(e.constructionCost()) + "　一般管理費等 " + Fmt.n0(e.generalAdminCost)
                            + "\r\n"
                            + "工事価格 (税抜) " + Fmt.n0(e.netAmount) + "　消費税 " + Fmt.n0(e.taxAmount) + "　工事費 (税込) " + Fmt.n0(e.totalAmount)
                            + (e.discount().signum() > 0 ? "　値引 " + Fmt.n0(e.discount()) + " → 提出 " + Fmt.n0(e.submitAmount()) : "")
                            + "　予定粗利率 " + Fmt.n(e.grossMarginRate(), "0.0") + "%", 0));

            totals.setForeground(e.grossMarginRate().compareTo(BigDecimal.valueOf(5)) < 0 && e.netAmount.signum() > 0 ? Ui.Danger : Ui.TextMain);
        } catch (Exception ex) {
            /* 入力の途中は計算できないことがあるので無視する */
        }
    }

    private void pickUnitPrice() {
        var f = new UnitPricePickerForm(session);
        if (f.showDialog(this) != DialogResult.OK || f.selected() == null) return;
        var p = f.selected();

        var i = Ui.addRow(grid, "細目", p.priceName, p.spec, p.costTypeName(), p.unitName, "1", p.price, p.price, "");
        grid.rows.get(i).tag = new LineCodes(null, null, p.priceCode);
        recalculate();
    }

    private void pickComposite() {
        var f = new CompositePickerForm(session);
        if (f.showDialog(this) != DialogResult.OK || f.selected() == null) return;
        var c = f.selected();

        var line = session.estimates.expandComposite(c, BigDecimal.ONE);
        var i = Ui.addRow(grid, "細目", line.itemName, line.spec, Codes.costTypeName(line.costType),
                line.unitName, "1", line.unitPrice, line.amount, line.remarks);
        grid.rows.get(i).tag = new LineCodes(null, line.compositeCode, null);
        recalculate();
    }

    /** 「保存」ボタンの処理 (テストからも呼ぶ)。 */
    public void save() {
        try {
            var e = collect();
            if (e.title == null || e.title.isBlank()) {
                Ui.warn(this, "件名を入力してください。");
                return;
            }
            if (e.deptCode == null || e.deptCode.isBlank()) {
                Ui.warn(this, "部門を選んでください。");
                return;
            }

            session.estimates.save(session.currentUser(), e);
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /*--- テスト用 ---*/

    public DataGridView grid() { return grid; }
    public TextBox titleBox() { return title; }
    public CodePickerBox partnerPicker() { return partner; }
    public CodePickerBox projectPicker() { return project; }
    public String totalsText() { return totals.getText(); }

    /** 複合単価を 1 件展開して明細に足す (「複合単価から」で選んだのと同じ)。 */
    public void addComposite(kikan.core.models.CompositePrice c, BigDecimal quantity) {
        var line = session.estimates.expandComposite(c, quantity);
        var i = Ui.addRow(grid, "細目", line.itemName, line.spec, Codes.costTypeName(line.costType),
                line.unitName, Fmt.n(quantity, "0.####"), line.unitPrice, line.amount, line.remarks);
        grid.rows.get(i).tag = new LineCodes(null, line.compositeCode, null);
        recalculate();
    }
}
