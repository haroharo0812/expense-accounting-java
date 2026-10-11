package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.Fmt;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.Store;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Container;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * 店舗の登録と修正。
 *
 * 閉店した店舗は削除せず、閉店日を入れて残す。
 * 消してしまうと、その店で売った過去の売上がどこのものか分からなくなる。
 */
public final class StoreEditForm extends FormBase {

    private final Session session;
    private final Store store;
    private final boolean isNew;

    private final TextBox code = Ui.text(140);
    private final TextBox name = Ui.text(300);
    private final TextBox kana = Ui.text(300);
    private final ComboBox type = Ui.combo(180);
    private final ComboBox dept = Ui.combo(220);
    private final TextBox area = Ui.text(180);
    private final TextBox floor = Ui.text(120);
    private final DatePicker open = Ui.datePicker();
    private final JCheckBox hasOpen = check("開店日を入れる");
    private final DatePicker close = Ui.datePicker();
    private final JCheckBox hasClose = check("閉店日を入れる");
    private final TextBox remarks = Ui.text(480);
    private final TextBox order = Ui.text(100);
    private final JCheckBox active = check("使う");

    private List<Department> depts = new ArrayList<>();

    public StoreEditForm(Session session, Store store) {
        this.session = session;
        this.isNew = store == null;
        if (store == null) {
            store = new Store();
            store.isActive = true;
        }
        this.store = store;

        setText(isNew ? "店舗の登録" : "店舗の修正");
        size(720, 520);
        minimumSize(680, 480);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        add(buildBody());
        add(buildBottom());
        add(Ui.pageHeader(isNew ? "店舗の登録" : "店舗の修正",
                "売上と粗利を集める部門を決めておくと、部門別の損益にそのまま乗ります。"));

        loadMasters();
        loadStore();
    }

    private static JCheckBox check(String text) {
        var c = new JCheckBox(text);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    private WPanel buildBody() {
        var body = new WPanel().dock(Dock.FILL).back(Color.WHITE).padding(16);

        for (var t : Codes.StoreTypes) type.addItems(t.label() + "\t" + t.value());
        // C# の ComboBox はタブを空白として描く。Java のラベルは描かないので空白に置き換えて見せる
        type.displayMember(x -> x == null ? "" : x.toString().replace("\t", "    "));

        var y = 14;
        add(body, Ui.caption("店舗コード"), 16, y + 4);
        add(body, code, 120, y);
        add(body, Ui.caption("種類"), 300, y + 4);
        add(body, type, 350, y);
        y += 34;

        add(body, Ui.caption("店舗名"), 16, y + 4);
        add(body, name, 120, y);
        y += 34;

        add(body, Ui.caption("店舗名カナ"), 16, y + 4);
        add(body, kana, 120, y);
        y += 34;

        add(body, Ui.caption("部門"), 16, y + 4);
        add(body, dept, 120, y);
        add(body, Ui.caption("エリア"), 370, y + 4);
        add(body, area, 430, y);
        y += 34;

        add(body, Ui.caption("売場面積 (㎡)"), 16, y + 4);
        floor.alignRight();
        add(body, floor, 120, y);
        add(body, Ui.caption("表示順"), 300, y + 4);
        order.alignRight();
        add(body, order, 360, y);
        y += 34;

        add(body, Ui.caption("開店日"), 16, y + 4);
        add(body, hasOpen, 120, y + 4);
        add(body, open, 240, y);
        y += 32;

        add(body, Ui.caption("閉店日"), 16, y + 4);
        add(body, hasClose, 120, y + 4);
        add(body, close, 240, y);
        y += 32;

        add(body, Ui.caption("備考"), 16, y + 4);
        add(body, remarks, 120, y);
        y += 34;

        add(body, active, 120, y);

        hasOpen.addItemListener(e -> open.setEnabled(hasOpen.isSelected()));
        hasClose.addItemListener(e -> close.setEnabled(hasClose.isSelected()));

        return body;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(60).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        save.addActionListener(e -> save());

        var delete = Ui.dangerButton("削除", 90);
        delete.setEnabled(!isNew);
        delete.addActionListener(e -> delete());

        var cancel = Ui.normalButton("閉じる", 90);
        cancel.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(save, delete, cancel);
        bottom.add(flow);

        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    /*================================================================
     * 読み書き
     *==============================================================*/

    private void loadMasters() {
        depts = session.master.listDepartments();
        dept.clearItems();
        dept.addItems("(指定しない)");
        for (var d : depts) dept.addItems(d.deptCode + " " + d.deptName);
        dept.setSelectedIndex(0);
    }

    private void loadStore() {
        code.setText(store.storeCode);
        code.setEnabled(isNew);        // コードを変えると過去の在庫と切れてしまう
        name.setText(store.storeName);
        kana.setText(store.storeKana != null ? store.storeKana : "");
        area.setText(store.areaName != null ? store.areaName : "");
        floor.setText(store.floorSpace == null ? "" : Fmt.n(store.floorSpace, "0.##"));
        order.setText(String.valueOf(store.displayOrder));
        remarks.setText(store.remarks != null ? store.remarks : "");
        active.setSelected(store.isActive);

        var typeIndex = -1;
        for (int i = 0; i < Codes.StoreTypes.size(); i++) {
            if (Codes.StoreTypes.get(i).value().equals(store.storeType)) {
                typeIndex = i;
                break;
            }
        }
        type.setSelectedIndex(typeIndex >= 0 ? typeIndex : 0);

        var deptIndex = -1;
        for (int i = 0; i < depts.size(); i++) {
            if (depts.get(i).deptCode.equals(store.deptCode)) {
                deptIndex = i;
                break;
            }
        }
        dept.setSelectedIndex(deptIndex >= 0 ? deptIndex + 1 : 0);

        hasOpen.setSelected(store.openDate != null);
        if (store.openDate != null) open.setValue(store.openDate);
        open.setEnabled(hasOpen.isSelected());

        hasClose.setSelected(store.closeDate != null);
        if (store.closeDate != null) close.setValue(store.closeDate);
        close.setEnabled(hasClose.isSelected());
    }

    private void save() {
        BigDecimal floorValue = null;
        if (!floor.getText().strip().isEmpty()) {
            var v = ProductionPlanEditForm.tryDecimal(floor.getText());
            if (v == null) {
                Ui.warn(this, "売場面積は数字で入力してください。");
                return;
            }
            floorValue = v;
        }

        store.storeCode = code.getText().strip();
        store.storeName = name.getText().strip();
        store.storeKana = empty(kana.getText());
        store.storeType = Codes.StoreTypes.get(Math.max(0, type.getSelectedIndex())).value();
        store.deptCode = dept.getSelectedIndex() > 0 ? depts.get(dept.getSelectedIndex() - 1).deptCode : null;
        store.areaName = empty(area.getText());
        store.floorSpace = floorValue;
        store.openDate = hasOpen.isSelected() ? open.getValue() : null;
        store.closeDate = hasClose.isSelected() ? close.getValue() : null;
        store.remarks = empty(remarks.getText());
        store.displayOrder = parseInt(order.getText());
        store.isActive = active.isSelected();

        try {
            Ui.busy(this, () -> session.spa.saveStore(session.currentUser(), store, isNew));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    private void delete() {
        if (!Ui.confirm(this, store.storeName + " を削除しますか。")) return;

        try {
            Ui.busy(this, () -> session.spa.deleteStore(session.currentUser(), store.storeCode));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    /** C# の int.TryParse (読めなければ 0)。 */
    private static int parseInt(String s) {
        try {
            return Integer.parseInt(s.strip());
        } catch (NumberFormatException ex) {
            return 0;
        }
    }

    private static String empty(String text) {
        return text.strip().isEmpty() ? null : text.strip();
    }
}
