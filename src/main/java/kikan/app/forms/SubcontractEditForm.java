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
import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Lot;
import kikan.core.models.ManufacturingFilter;
import kikan.core.models.Process;
import kikan.core.models.Product;
import kikan.core.models.SubcontractLine;
import kikan.core.models.SubcontractOrder;
import kikan.core.models.Workcenter;
import kikan.core.services.BusinessException;

import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/** 外注加工の登録・編集。 */
public final class SubcontractEditForm extends FormBase {

    private final Session session;
    private final SubcontractOrder order;

    private final CodePickerBox partner = new CodePickerBox();
    private final ComboBox workcenter = Ui.combo(220);
    private final CodePickerBox dept = new CodePickerBox();
    private final ComboBox product = Ui.combo(320);
    private final ComboBox process = Ui.combo(200);
    private final ComboBox lot = Ui.combo(220);
    private final NumericUpDown qty = new NumericUpDown();
    private final DatePicker orderDate = Ui.datePicker(140);
    private final DatePicker due = Ui.datePicker(140);
    private final ComboBox supply = Ui.combo(160);
    private final NumericUpDown fee = new NumericUpDown();
    private final TextBox remarks = Ui.text(420);
    private final DataGridView grid = Ui.grid();
    private final JLabel supplyTotal = Ui.label("", Ui.FontBase, Ui.TextMain);

    private List<Product> products = new ArrayList<>();
    private List<Workcenter> workcenters = new ArrayList<>();
    private List<Process> processes = new ArrayList<>();
    private List<Lot> lots = new ArrayList<>();

    private static final String[] SupplyTypes = {Codes.SupplyFree, Codes.SupplyPaid, Codes.SupplyNone};

    private WPanel headerPanel;
    private int rowY;

    public SubcontractEditForm(Session session, SubcontractOrder order) {
        this.session = session;
        this.order = order;

        Win.width(partner, 260);
        partner.setPlaceholderText("委託先");
        partner.allowEmpty = false;
        Win.width(dept, 200);
        dept.setPlaceholderText("部門");
        dept.allowEmpty = false;

        Win.width(qty, 120);
        qty.setDecimalPlaces(2);
        qty.setMaximum(9999999);
        qty.setMinimum(new BigDecimal("0.01"));
        qty.setValue(1);
        qty.setFont(Ui.FontNumber);

        Win.width(fee, 160);
        fee.setMaximum(new BigDecimal("999999999"));
        fee.setThousandsSeparator(true);
        fee.setFont(Ui.FontNumber);

        setText(order.subcontractId > 0 ? "外注加工 - " + order.subcontractNo : "外注加工の新規作成");
        font(Ui.FontBase);
        clientSize(1000, 640);
        backColor(Color.WHITE);

        add(buildGrid());
        add(buildBottom());
        add(buildHeaderPanel());

        fill();
    }

    private void row(Object[]... items) {
        var x = 16;
        for (var item : items) {
            var caption = (String) item[0];
            var control = (JComponent) item[1];
            var l = Ui.caption(caption);
            Win.add(headerPanel, l, x, rowY + 4);
            x += 80;
            Win.add(headerPanel, control, x, rowY);
            x += Win.widthOf(control) + 24;
        }
        rowY += 32;
    }

    private WPanel buildHeaderPanel() {
        headerPanel = new WPanel().dock(Dock.TOP).height(190).back(Color.WHITE).padding(16, 12, 16, 8);

        rowY = 8;
        row(new Object[] {"委託先", partner}, new Object[] {"作業区", workcenter});
        row(new Object[] {"部門", dept}, new Object[] {"委託日", orderDate}, new Object[] {"納期", due});
        row(new Object[] {"品目", product}, new Object[] {"工程", process});
        row(new Object[] {"ロット", lot}, new Object[] {"委託数量", qty});
        row(new Object[] {"支給方式", supply}, new Object[] {"加工賃(税込)", fee});
        row(new Object[] {"備考", remarks});

        supply.onSelectedIndexChanged(this::updateSupplyState);
        return headerPanel;
    }

    private JComponent buildGrid() {
        var card = Ui.card("支給する材料");
        card.dock(Dock.FILL);

        grid.setAllowUserToAddRows(true);
        grid.setReadOnly(false);

        var productCol = GridColumn.combo("Product", "材料", 320);
        grid.columns.add(productCol);
        grid.columns.add(Ui.col("Qty", "支給数量", 110, true));
        grid.columns.add(Ui.moneyCol("Price", "単価 (有償のみ)", 140));
        grid.columns.add(Ui.col("Remarks", "備考", 260));

        grid.onCellValueChanged(e -> updateSupplyTotal());
        // C# の CurrentCellDirtyStateChanged → CommitEdit は、Java の表では入力の確定と同時に値が入るので不要

        card.add(grid);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(64).back(Ui.Surface).padding(16, 10, 16, 10);

        Win.add(bottom, supplyTotal, 16, 16);

        var delRow = Ui.normalButton("行を削除", 100);
        Win.add(bottom, delRow, 400, 14);
        delRow.addActionListener(e -> {
            var row = grid.getCurrentRow();
            if (row != null && !row.isNewRow()) grid.rows.remove(row);
            updateSupplyTotal();
        });

        var ok = Ui.primaryButton("保存", 110);
        Win.add(bottom, ok, 1000 - 256, 14);
        Win.anchor(ok, Win.Anchor.BOTTOM, Win.Anchor.RIGHT);
        ok.addActionListener(e -> save());

        var cancel = Ui.normalButton("キャンセル", 110);
        Win.add(bottom, cancel, 1000 - 140, 14);
        Win.anchor(cancel, Win.Anchor.BOTTOM, Win.Anchor.RIGHT);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(cancel);
        return bottom;
    }

    private void fill() {
        partner.setSource(session.master.listPartners().stream().map(CodeItem::from));
        dept.setSource(session.master.listDepartments().stream().map(CodeItem::from));

        products = session.product.listProducts();
        workcenters = new ArrayList<>(session.production.listWorkcenters().stream().filter(w -> w.isSubcontract).toList());
        processes = session.manufacturing.listProcesses();
        lots = session.manufacturing.searchLots(new ManufacturingFilter());

        workcenter.addItems("(指定しない)");
        for (var w : workcenters) workcenter.addItems(w.display());

        product.clearItems();
        for (var p : products) product.addItems(p.productCode + "  " + p.productName);

        process.addItems("(工程を指定しない)");
        for (var p : processes) process.addItems(p.processCode + "  " + p.processName);

        lot.addItems("(ロットに紐づけない)");
        for (var l : lots) lot.addItems(l.lotNo + "  " + (l.productName == null ? "" : l.productName));

        for (var s : SupplyTypes) supply.addItems(Codes.supplyTypeName(s));

        grid.columns.get("Product").items(products.stream().map(p -> p.productCode + "  " + p.productName).toList());

        /*--- 値を入れる ---*/
        partner.selectByCode(order.partnerCode);
        dept.selectByCode(order.deptCode == null || order.deptCode.isBlank()
                ? session.currentUser().deptCode : order.deptCode);
        orderDate.setValue(order.orderDate);
        if (order.dueDate != null) due.setValue(order.dueDate);
        qty.setValue(clamp(order.orderQty.signum() == 0 ? BigDecimal.ONE : order.orderQty, new BigDecimal("0.01"), qty.getMaximum()));
        fee.setValue(clamp(order.processingFee, BigDecimal.ZERO, fee.getMaximum()));
        remarks.setText(order.remarks != null ? order.remarks : "");

        var wi = indexOf(workcenters, w -> w.workcenterCode.equals(order.workcenterCode));
        workcenter.setSelectedIndex(wi >= 0 ? wi + 1 : 0);

        var pi = indexOf(products, p -> p.productCode.equals(order.productCode));
        product.setSelectedIndex(pi >= 0 ? pi : (!products.isEmpty() ? 0 : -1));

        var ci = indexOf(processes, p -> p.processCode.equals(order.processCode));
        process.setSelectedIndex(ci >= 0 ? ci + 1 : 0);

        var li = indexOf(lots, l -> order.lotId != null && l.lotId == order.lotId);
        lot.setSelectedIndex(li >= 0 ? li + 1 : 0);

        supply.setSelectedIndex(Math.max(0, Arrays.asList(SupplyTypes).indexOf(order.supplyType)));

        for (var l : order.lines) {
            var p = products.stream().filter(x -> x.productCode.equals(l.productCode)).findFirst().orElse(null);
            Ui.addRow(grid, p == null ? null : p.productCode + "  " + p.productName,
                    Fmt.n(l.supplyQty, "0.##"), l.unitPrice, l.remarks);
        }

        updateSupplyState();
        updateSupplyTotal();
    }

    private static <T> int indexOf(List<T> list, java.util.function.Predicate<T> match) {
        for (int i = 0; i < list.size(); i++) if (match.test(list.get(i))) return i;
        return -1;
    }

    private static BigDecimal clamp(BigDecimal v, BigDecimal min, BigDecimal max) {
        return Dec.min(Dec.max(v, min), max);
    }

    private String supplyType() {
        return SupplyTypes[Math.max(0, supply.getSelectedIndex())];
    }

    private void updateSupplyState() {
        var type = supplyType();
        grid.setEnabled(!Objects.equals(type, Codes.SupplyNone));
        grid.table().setEnabled(!Objects.equals(type, Codes.SupplyNone));
        grid.columns.get("Price").readOnly = !Objects.equals(type, Codes.SupplyPaid);
        updateSupplyTotal();
    }

    private void updateSupplyTotal() {
        var total = BigDecimal.ZERO;
        for (var row : grid.rows) {
            if (row.isNewRow()) continue;
            var q = Dec.nz(ProductionPlanEditForm.tryDecimal(row.cells("Qty").getValue()));
            var price = Dec.nz(ProductionPlanEditForm.tryDecimal(row.cells("Price").getValue()));
            total = total.add(Dec.roundHalfUp(q.multiply(price), 0));
        }

        var type = supplyType();
        supplyTotal.setText(switch (type) {
            case Codes.SupplyPaid -> "有償支給額 " + Fmt.n0(total) + " 円　＋　加工賃 " + Fmt.n0(fee.getValue())
                    + " 円　＝　買戻し額 " + Fmt.n0(total.add(fee.getValue())) + " 円";
            case Codes.SupplyFree -> "無償支給 : 材料の所有権は自社のまま。加工賃だけを支払います。";
            default -> "支給なし : 材料も委託先が手配します。";
        });
    }

    private void save() {
        try {
            grid.commitEdit();
            if (product.getSelectedIndex() < 0) {
                Ui.warn(this, "品目を選んでください。");
                return;
            }

            order.partnerCode = partner.selectedCode() != null ? partner.selectedCode() : "";
            order.deptCode = dept.selectedCode() != null ? dept.selectedCode() : "";
            order.workcenterCode = workcenter.getSelectedIndex() > 0
                    ? workcenters.get(workcenter.getSelectedIndex() - 1).workcenterCode : null;
            order.productCode = products.get(product.getSelectedIndex()).productCode;
            order.processCode = process.getSelectedIndex() > 0
                    ? processes.get(process.getSelectedIndex() - 1).processCode : null;
            order.lotId = lot.getSelectedIndex() > 0 ? lots.get(lot.getSelectedIndex() - 1).lotId : null;
            order.orderQty = qty.getValue();
            order.orderDate = orderDate.getValue();
            order.dueDate = due.getValue();
            order.supplyType = supplyType();
            order.processingFee = fee.getValue();
            order.remarks = remarks.getText() == null || remarks.getText().isBlank() ? null : remarks.getText().strip();

            order.lines.clear();
            if (!Codes.SupplyNone.equals(order.supplyType)) {
                var no = 0;
                for (var row : grid.rows) {
                    if (row.isNewRow()) continue;
                    var text = row.cells("Product").getValue() instanceof String s ? s : null;
                    if (text == null || text.isBlank()) continue;
                    var q = ProductionPlanEditForm.tryDecimal(row.cells("Qty").getValue());
                    if (q == null || q.signum() <= 0) continue;
                    var price = Dec.nz(ProductionPlanEditForm.tryDecimal(row.cells("Price").getValue()));

                    no++;
                    var line = new SubcontractLine();
                    line.lineNo = no;
                    line.productCode = text.split("  ")[0];
                    line.supplyQty = q;
                    line.unitPrice = Codes.SupplyPaid.equals(order.supplyType) ? price : BigDecimal.ZERO;
                    var r = row.cells("Remarks").getValue();
                    line.remarks = r == null ? null : r.toString();
                    order.lines.add(line);
                }
            }

            session.production.saveSubcontract(session.currentUser(), order);
            setDialogResult(DialogResult.OK);
        } catch (BusinessException ex) {
            Ui.warn(this, ex.getMessage());
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }
}
