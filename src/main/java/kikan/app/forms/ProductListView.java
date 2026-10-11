package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Product;
import kikan.core.models.ProductSupplier;

import javax.swing.JCheckBox;
import javax.swing.JLabel;
import java.awt.Color;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * 商品マスタ。
 * 単品・セット品・加工品を登録し、商品ごとに複数の仕入先を持たせる。
 * セット品と加工品の原価は構成品の積み上げで求める。
 */
public final class ProductListView extends ViewBase {
    private final DataGridView grid = Ui.grid();
    private final ComboBox type = Ui.combo(120);
    private final TextBox keyword = Ui.text(200);
    private final JCheckBox includeInactive = new JCheckBox("無効も表示");
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<Product> rows = new ArrayList<>();

    public ProductListView(Session session) {
        super(session);
        var header = Ui.pageHeader("商品マスタ",
                "販売する商品を登録します。1 つの商品に複数の仕入先を持たせられ、セット品・加工品は構成品から原価を積み上げます。");

        var filter = new WPanel().dock(Dock.TOP).height(58).back(Color.WHITE).padding(12, 8, 12, 8).border(Ui.Border);

        var x = 14;
        Win.add(filter, Ui.caption("種別"), x, 14); x += 40;
        type.addItems("すべて", "単品", "セット品", "加工品");
        type.setSelectedIndex(0);
        type.onSelectedIndexChanged(this::reloadData);
        Win.add(filter, type, x, 10); x += 132;

        Win.add(filter, Ui.caption("キーワード"), x, 14); x += 70;
        keyword.setPlaceholderText("商品コード・名称・型番");
        keyword.onEnter(this::reloadData);
        Win.add(filter, keyword, x, 10); x += 212;

        includeInactive.setFont(Ui.FontBase);
        includeInactive.setOpaque(false);
        Win.add(filter, includeInactive, x, 14); x += 110;

        var search = Ui.primaryButton("検索", 80);
        search.addActionListener(e -> reloadData());
        Win.add(filter, search, x, 9);

        var card = Ui.card();
        card.dock(Dock.FILL);
        grid.columns.addRange(
                Ui.col("Code", "商品コード", 110),
                Ui.col("Name", "商品名", 220),
                Ui.col("Type", "種別", 80),
                Ui.col("Category", "分類", 100),
                Ui.col("Spec", "規格・型番", 160),
                Ui.col("Unit", "単位", 54),
                Ui.moneyCol("Price", "標準売価 (税込)", 122),
                Ui.moneyCol("Cost", "標準原価 (税込)", 122),
                Ui.moneyCol("Margin", "粗利", 100),
                Ui.col("MarginRate", "粗利率", 70, true),
                Ui.col("Suppliers", "仕入先", 180),
                Ui.col("Active", "状態", 60));
        grid.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit();
        });
        card.add(grid);

        var bottom = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var newBtn = Ui.primaryButton("商品を登録", 110);
        newBtn.addActionListener(e -> newProduct());

        var editBtn = Ui.normalButton("編集", 80);
        editBtn.addActionListener(e -> edit());

        var copyBtn = Ui.normalButton("複製", 80);
        copyBtn.addActionListener(e -> copy());

        var costBtn = Ui.normalButton("原価の内訳", 110);
        costBtn.addActionListener(e -> showCost());

        var refreshBtn = Ui.normalButton("原価を再計算", 120);
        refreshBtn.addActionListener(e -> refreshCosts());

        var deleteBtn = Ui.normalButton("削除", 80);
        deleteBtn.addActionListener(e -> delete());

        var csvBtn = Ui.normalButton("CSV出力", 100);
        csvBtn.addActionListener(e -> exportCsv());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(newBtn, editBtn, copyBtn, costBtn, refreshBtn, deleteBtn, csvBtn);

        var right = new WPanel().dock(Dock.RIGHT).width(320).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        bottom.add(flow);
        bottom.add(right);

        add(card);
        add(bottom);
        add(filter);
        add(header);
    }

    private String selectedType() {
        return switch (type.getSelectedIndex()) {
            case 1 -> Codes.ProductSingle;
            case 2 -> Codes.ProductSet;
            case 3 -> Codes.ProductProcessed;
            default -> null;
        };
    }

    @Override
    public void reloadData() {
        var all = session.product.searchProducts(keyword.getText().strip(), !includeInactive.isSelected());
        var t = selectedType();
        rows = t != null ? new ArrayList<>(all.stream().filter(p -> Objects.equals(p.productType, t)).toList()) : all;

        Map<String, List<ProductSupplier>> suppliers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (var p : rows) suppliers.put(p.productCode, session.product.listSuppliers(p.productCode));

        grid.rows.clear();
        for (var p : rows) {
            var sup = suppliers.get(p.productCode);
            var supplierText = switch (sup.size()) {
                case 0 -> "(未登録)";
                case 1 -> sup.get(0).partnerName != null ? sup.get(0).partnerName : sup.get(0).partnerCode;
                default -> (sup.get(0).partnerName != null ? sup.get(0).partnerName : sup.get(0).partnerCode)
                        + " 他 " + (sup.size() - 1) + " 社";
            };

            var i = grid.rows.add(
                    p.productCode, p.productName, p.typeName(), p.categoryName == null ? "" : p.categoryName,
                    p.spec == null ? "" : p.spec,
                    p.unitName == null ? "" : p.unitName, p.standardPrice, p.standardCost, p.standardMargin(),
                    Fmt.n(p.standardMarginRate(), "0.#") + "%", supplierText, p.isActive ? "有効" : "無効");
            grid.rows.get(i).tag = p.productCode;

            if (!p.isActive) grid.rows.get(i).defaultCellStyle.foreColor = Ui.TextSub;
            if (p.standardPrice.signum() > 0 && p.standardMargin().signum() < 0)
                grid.rows.get(i).cells("Margin").style().foreColor = Ui.Danger;
            if (sup.isEmpty() && Codes.ProductSingle.equals(p.productType))
                grid.rows.get(i).cells("Suppliers").style().foreColor = Ui.Warning;
        }

        var composite = rows.stream().filter(Product::isComposite).count();
        summary.setText(rows.size() + " 件   (単品 " + (rows.size() - composite) + " / セット品・加工品 " + composite + ")");
    }

    private Product selected() {
        if (!(grid.currentTag() instanceof String code)) {
            Ui.warn(this, "対象の商品を選択してください。");
            return null;
        }
        return rows.stream().filter(p -> Objects.equals(p.productCode, code)).findFirst().orElse(null);
    }

    /*================================================================
     * 操作
     *==============================================================*/

    private void newProduct() {
        run(() -> {
            var p = session.product.createNew();
            var f = new ProductEditForm(session, p, true);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void edit() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var p = session.product.get(row.productCode);
            if (p == null) {
                Ui.warn(this, "商品が見つかりません。");
                return;
            }

            var f = new ProductEditForm(session, p, false);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    private void copy() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var src = session.product.get(row.productCode);
            if (src == null) {
                Ui.warn(this, "商品が見つかりません。");
                return;
            }

            src.productCode = "";
            src.productName = src.productName + " (複製)";
            src.rowVer = null;
            for (var s : src.suppliers) s.productSupplierId = 0;
            for (var c : src.components) c.componentId = 0;

            var f = new ProductEditForm(session, src, true);
            if (f.showDialog(this) == DialogResult.OK) reloadData();
        });
    }

    /** 「原価の内訳」(テストからも呼ぶ)。 */
    public void showCost() {
        var row = selected();
        if (row == null) return;

        run(() -> {
            var cost = session.product.calculateCost(row.productCode);

            var lines = new ArrayList<String>();
            lines.add(cost.productCode + " " + cost.productName + " (" + cost.typeName() + ")");
            lines.add("");

            if (Codes.ProductSingle.equals(cost.productType)) {
                lines.add("標準原価 : " + Fmt.n0(cost.ownCost) + " 円");
            } else {
                for (var c : cost.components)
                    lines.add("　" + (c.childProductName == null ? "" : c.childProductName) + " × " + Fmt.n(c.quantity, "0.###")
                            + " × " + Fmt.n0(c.unitCost) + " 円 = " + Fmt.n0(c.amount()) + " 円");

                if (cost.components.isEmpty())
                    lines.add("　(構成品が未登録のため、標準原価の入力値を使います)");

                lines.add("　構成品の合計 : " + Fmt.n0(cost.componentCost) + " 円");
                lines.add("　加工費       : " + Fmt.n0(cost.processingCost) + " 円");
            }

            lines.add("");
            lines.add("原価合計 : " + Fmt.n0(cost.totalCost()) + " 円");
            lines.add("標準売価 : " + Fmt.n0(row.standardPrice) + " 円");
            lines.add("粗利     : " + Fmt.n0(row.standardPrice.subtract(cost.totalCost())) + " 円");

            Ui.info(this, String.join("\n", lines), "原価の内訳");
        });
    }

    /** 「原価を再計算」(テストからも呼ぶ)。 */
    public void refreshCosts() {
        if (!Ui.confirm(this,
                "セット品・加工品の標準原価を、構成品の積み上げ結果で更新します。よろしいですか?")) return;

        run(() -> {
            var n = session.product.refreshCompositeCosts(session.currentUser());
            reloadData();
            Ui.info(this, n == 0 ? "更新の必要な商品はありませんでした。" : n + " 件の原価を更新しました。");
        });
    }

    private void delete() {
        var row = selected();
        if (row == null) return;
        if (!Ui.confirm(this, row.productCode + " " + row.productName + " を削除します。よろしいですか?")) return;

        run(() -> {
            session.product.delete(session.currentUser(), row.productCode);
            reloadData();
        });
    }

    private void exportCsv() {
        if (grid.rows.count() == 0) {
            Ui.warn(this, "出力する明細がありません。");
            return;
        }

        var path = FileDialogs.save(this, "CSV出力", "CSV ファイル (*.csv)|*.csv",
                "商品マスタ_" + Fmt.d(LocalDateTime.now(), "yyyyMMdd") + ".csv", session.settings.exportFolder);
        if (path == null) return;

        if (tryRun(() -> Ui.exportGridToCsv(grid, path)))
            Ui.info(this, "出力しました。\n" + path);
    }

    /*--- テスト用 ---*/

    public DataGridView grid() {
        return grid;
    }

    public TextBox keywordBox() {
        return keyword;
    }
}
