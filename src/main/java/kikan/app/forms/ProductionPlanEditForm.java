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
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Product;
import kikan.core.models.ProductionPlan;
import kikan.core.models.ProductionPlanLine;
import kikan.core.services.BusinessException;

import javax.swing.JComponent;
import java.awt.Color;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/** 生産計画の編集。 */
public final class ProductionPlanEditForm extends FormBase {

    private final Session session;
    private final ProductionPlan plan;

    private final TextBox title = Ui.text(360);
    private final CodePickerBox dept = new CodePickerBox();
    private final DatePicker from = Ui.datePicker(140);
    private final DatePicker to = Ui.datePicker(140);
    private final ComboBox bucket = Ui.combo(120);
    private final DataGridView grid = Ui.grid();

    private List<Product> products = new ArrayList<>();

    private WPanel top;
    private int rowY;

    public ProductionPlanEditForm(Session session, ProductionPlan plan) {
        this.session = session;
        this.plan = plan;

        Win.width(dept, 220);
        dept.setPlaceholderText("部門");
        dept.allowEmpty = false;

        setText(plan.planId > 0 ? "生産計画 - " + plan.planNo : "生産計画の新規作成");
        font(Ui.FontBase);
        clientSize(1040, 620);
        backColor(Color.WHITE);

        top = new WPanel().dock(Dock.TOP).height(110).back(Color.WHITE).padding(16, 12, 16, 8);
        rowY = 8;

        bucket.addItems("日次", "週次", "月次");

        row(new Object[] {"件名", title}, new Object[] {"部門", dept});
        row(new Object[] {"期間", from}, new Object[] {"〜", to}, new Object[] {"粒度", bucket});

        var card = Ui.card("明細");
        card.dock(Dock.FILL);

        grid.setAllowUserToAddRows(true);
        grid.setReadOnly(false);
        // C# の EditMode = EditOnEnter は Java の表では既定の動き (1 回押すと編集) に近いので指定しない

        var product = GridColumn.combo("Product", "品目", 300);
        var demand = GridColumn.combo("Demand", "需要区分", 100).items("受注", "見込", "安全在庫");

        grid.columns.add(product);
        grid.columns.add(Ui.col("Due", "完成希望日", 110));
        grid.columns.add(Ui.col("Qty", "計画数量", 100, true));
        grid.columns.add(demand);
        grid.columns.add(Ui.col("Remarks", "備考", 300));
        card.add(grid);

        add(card);
        add(buildBottom());
        add(top);

        fill();
    }

    /** 見出しと入力欄を 1 行に並べる (C# の Row(...))。 */
    private void row(Object[]... items) {
        var x = 16;
        for (var item : items) {
            var caption = (String) item[0];
            var control = (JComponent) item[1];
            var l = Ui.caption(caption);
            Win.add(top, l, x, rowY + 4);
            x += 76;
            Win.add(top, control, x, rowY);
            x += Win.widthOf(control) + 24;
        }
        rowY += 32;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(16, 10, 16, 10);

        var delRow = Ui.normalButton("行を削除", 100);
        Win.add(bottom, delRow, 16, 12);
        delRow.addActionListener(e -> {
            var row = grid.getCurrentRow();
            if (row != null && !row.isNewRow()) grid.rows.remove(row);
        });

        var ok = Ui.primaryButton("保存", 110);
        Win.add(bottom, ok, 1040 - 256, 12);
        Win.anchor(ok, Win.Anchor.BOTTOM, Win.Anchor.RIGHT);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(bottom, cancel, 1040 - 140, 12);
        Win.anchor(cancel, Win.Anchor.BOTTOM, Win.Anchor.RIGHT);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(cancel);
        return bottom;
    }

    private void fill() {
        dept.setSource(session.master.listDepartments().stream().map(CodeItem::from));
        products = session.product.listProducts();

        var items = products.stream().map(p -> p.productCode + "  " + p.productName).toList();
        grid.columns.get("Product").items(items);

        title.setText(plan.title);
        dept.selectByCode(plan.deptCode);
        from.setValue(plan.planFrom);
        to.setValue(plan.planTo);
        bucket.setSelectedIndex(switch (plan.bucket) {
            case Codes.BucketDay -> 0;
            case Codes.BucketMonth -> 2;
            default -> 1;
        });

        for (var l : plan.lines) {
            var p = products.stream().filter(x -> x.productCode.equals(l.productCode)).findFirst().orElse(null);
            Ui.addRow(grid, p == null ? null : p.productCode + "  " + p.productName,
                    Fmt.d(l.dueDate, "yyyy/MM/dd"), Fmt.n(l.planQty, "0.##"),
                    l.demandTypeName(), l.remarks);
        }
    }

    private void save() {
        try {
            grid.commitEdit();
            plan.title = title.getText().strip();
            plan.deptCode = dept.selectedCode() != null ? dept.selectedCode() : "";
            plan.planFrom = from.getValue();
            plan.planTo = to.getValue();
            plan.bucket = switch (bucket.getSelectedIndex()) {
                case 0 -> Codes.BucketDay;
                case 2 -> Codes.BucketMonth;
                default -> Codes.BucketWeek;
            };

            plan.lines.clear();
            var no = 0;

            for (var row : grid.rows) {
                if (row.isNewRow()) continue;
                var productText = row.cells("Product").getValue() instanceof String s ? s : null;
                if (productText == null || productText.isBlank()) continue;
                var qty = tryDecimal(row.cells("Qty").getValue());
                if (qty == null || qty.signum() <= 0) continue;
                var due = tryDate(row.cells("Due").getValue());
                if (due == null) continue;

                no++;
                var line = new ProductionPlanLine();
                line.lineNo = no;
                line.productCode = productText.split("  ")[0];
                line.dueDate = due;
                line.planQty = qty;
                var demandText = row.cells("Demand").getValue() instanceof String s ? s : null;
                line.demandType = demandText == null ? Codes.DemandForecast : switch (demandText) {
                    case "受注" -> Codes.DemandOrder;
                    case "安全在庫" -> Codes.DemandSafety;
                    default -> Codes.DemandForecast;
                };
                var remarks = row.cells("Remarks").getValue();
                line.remarks = remarks == null ? null : remarks.toString();
                plan.lines.add(line);
            }

            if (plan.lines.isEmpty()) {
                Ui.warn(this, "明細を 1 行以上入力してください。");
                return;
            }

            session.production.savePlan(session.currentUser(), plan);
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    /** C# の decimal.TryParse。読めなければ null。 */
    static BigDecimal tryDecimal(Object value) {
        if (value == null) return null;
        var s = value.toString().strip().replace(",", "");
        if (s.isEmpty()) return null;
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static final DateTimeFormatter[] DATE_FORMATS = {
            DateTimeFormatter.ofPattern("u/M/d"),
            DateTimeFormatter.ofPattern("u-M-d"),
            DateTimeFormatter.ofPattern("u.M.d"),
    };

    /** C# の DateTime.TryParse (日付部分)。読めなければ null。 */
    static LocalDate tryDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate d) return d;
        var s = value.toString().strip();
        if (s.contains(" ")) s = s.substring(0, s.indexOf(' '));
        for (var f : DATE_FORMATS) {
            try {
                return LocalDate.parse(s, f);
            } catch (DateTimeParseException ignored) {
                // 次の書式を試す
            }
        }
        return null;
    }
}
