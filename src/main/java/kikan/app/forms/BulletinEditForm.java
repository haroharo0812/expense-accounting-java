package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.TextArea;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.Bulletin;
import kikan.core.models.BulletinTarget;
import kikan.core.models.Codes;

import javax.swing.BorderFactory;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import java.awt.Color;
import java.awt.Container;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/** 掲示の作成・編集。宛先は複数指定できる。 */
public final class BulletinEditForm extends FormBase {
    private final Session session;
    private final Bulletin bulletin;

    private final TextBox title = Ui.text(520);
    private final ComboBox category = Ui.combo(160);
    private final ComboBox importance = Ui.combo(140);
    private final DatePicker from = Ui.datePicker();
    private final DatePicker to = Ui.datePicker();
    private final JCheckBox noEnd = BulletinView.checkBox("期限なし");
    private final JCheckBox pinned = BulletinView.checkBox("先頭に固定");
    private final JCheckBox ack = BulletinView.checkBox("既読の確認を求める");
    private final TextArea body = new TextArea();
    private final DataGridView targets = Ui.grid();

    public BulletinEditForm(Session session, Bulletin bulletin) {
        this.session = session;
        this.bulletin = bulletin;

        setText(bulletin.bulletinId == 0 ? "掲示の作成" : "掲示の編集 - " + bulletin.title);
        size(1040, 760);
        minimumSize(900, 660);
        backColor(Ui.Surface);
        font(Ui.FontBase);

        body.setFont(Ui.FontBase);
        body.setBorder(BorderFactory.createEmptyBorder());
        Win.dock(body, Dock.FILL);

        add(buildBody());
        add(buildBottom());
        add(buildTargets());
        add(buildHeader());
        add(Ui.pageHeader("掲示",
                "宛先は複数指定できます。全社を選ぶと全員に、部門やロールを選ぶとその範囲に届きます。"));

        loadBulletin();
    }

    private WPanel buildHeader() {
        var top = new WPanel().dock(Dock.TOP).height(108).back(Color.WHITE).padding(14, 10, 14, 10);
        top.border(Ui.Border);

        var y = 12;
        add(top, Ui.caption("件名"), 16, y + 4);
        add(top, title, 90, y);
        y += 32;

        add(top, Ui.caption("分類"), 16, y + 4);
        category.addItems(Codes.BoardNotice, Codes.BoardRule, Codes.BoardSystem, Codes.BoardEvent, Codes.BoardOther);
        category.displayMember(o -> Codes.boardCategoryName((String) o));
        add(top, category, 90, y);

        add(top, Ui.caption("重要度"), 270, y + 4);
        importance.addItems(Codes.ImpNormal, Codes.ImpHigh, Codes.ImpUrgent);
        importance.displayMember(o -> Codes.importanceName((String) o));
        add(top, importance, 330, y);

        add(top, pinned, 490, y + 4);
        add(top, ack, 590, y + 4);
        y += 32;

        add(top, Ui.caption("掲載期間"), 16, y + 4);
        add(top, from, 90, y);
        add(top, Ui.value("〜"), 228, y + 4);
        add(top, to, 252, y);
        noEnd.addItemListener(e -> to.setEnabled(!noEnd.isSelected()));
        add(top, noEnd, 396, y + 4);

        return top;
    }

    private WPanel buildTargets() {
        var card = Ui.card("宛先");
        card.dock(Dock.BOTTOM);
        card.height(190);

        var typeCol = GridColumn.combo("Type", "種別", 100).items("全社", "部門", "ロール", "個人");

        // 部門・ロール・利用者をまとめて候補にする (種別で選び分ける)
        var keys = new ArrayList<String>();
        keys.add("");
        for (var d : session.master.listDepartments())
            keys.add("部門:" + d.deptCode + " " + d.deptName);
        for (var role : new String[] {
                Codes.RoleEmployee, Codes.RoleManager, Codes.RoleAccounting, Codes.RoleExecutive, Codes.RoleAdmin,
        }) {
            keys.add("ロール:" + role + " " + Codes.roleName(role));
        }
        for (var u : session.master.listUsers())
            keys.add("個人:" + u.userId + " " + u.userName);
        var keyCol = GridColumn.combo("Key", "宛先", 300).items(keys);

        targets.columns.addRange(typeCol, keyCol, Ui.col("Note", "説明", 380));
        targets.columns.get("Note").readOnly = true;
        // C# 版の不具合を修正: C# 版は Ui.Grid() の ReadOnly = true のままで、宛先の行を追加・編集できなかった。
        // 種別と宛先は編集できるようにする (説明は自動で入るので読み取り専用のまま)。
        targets.setReadOnly(false);
        targets.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        targets.setAllowUserToAddRows(true);
        targets.setAllowUserToDeleteRows(true);
        targets.onDataError(() -> { });
        targets.onCurrentCellDirtyStateChanged(() -> targets.commitEdit());
        targets.onCellValueChanged(e -> { if (e.rowIndex >= 0) updateTargetNote(e.rowIndex); });

        card.add(targets);
        return card;
    }

    private WPanel buildBody() {
        var card = Ui.card("本文");
        card.dock(Dock.FILL);
        card.add(body);
        return card;
    }

    private WPanel buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(56).back(Ui.Surface).padding(12, 10, 12, 0);

        var save = Ui.primaryButton("保存", 110);
        save.addActionListener(e -> save(false));

        var savePublish = Ui.primaryButton("保存して公開", 130);
        savePublish.addActionListener(e -> save(true));

        var close = Ui.normalButton("閉じる", 90);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(save, savePublish, close);
        bottom.add(flow);
        return bottom;
    }

    private static void add(Container parent, JComponent child, int x, int y) {
        Win.add(parent, child, x, y);
    }

    private void loadBulletin() {
        title.setText(bulletin.title);
        body.setText(bulletin.body);
        category.setSelectedItem(bulletin.category);
        if (category.getSelectedIndex() < 0) category.setSelectedIndex(0);
        importance.setSelectedItem(bulletin.importance);
        if (importance.getSelectedIndex() < 0) importance.setSelectedIndex(0);
        from.setValue(bulletin.publishFrom);
        noEnd.setSelected(bulletin.publishTo == null);
        to.setValue(bulletin.publishTo != null ? bulletin.publishTo : LocalDate.now().plusMonths(1));
        to.setEnabled(!noEnd.isSelected());
        pinned.setSelected(bulletin.isPinned);
        ack.setSelected(bulletin.requiresAck);

        targets.rows.clear();
        for (var t : bulletin.targets) {
            var type = Codes.targetTypeName(t.targetType);
            String key;
            if (Codes.TargetAll.equals(t.targetType)) key = "";
            else if (Codes.TargetDept.equals(t.targetType)) key = "部門:" + t.targetKey + " " + nz(t.targetName);
            else if (Codes.TargetRole.equals(t.targetType)) key = "ロール:" + t.targetKey + " " + nz(t.targetName);
            else key = "個人:" + t.targetKey + " " + nz(t.targetName);
            targets.rows.add(type, key, t.displayName());
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private void updateTargetNote(int rowIndex) {
        var row = targets.rows.get(rowIndex);
        if (row.isNewRow()) return;

        var typeValue = row.cells("Type").getValue();
        var keyValue = row.cells("Key").getValue();
        var type = typeValue == null ? null : typeValue.toString();
        var key = keyValue == null ? null : keyValue.toString();
        var blank = key == null || key.isBlank();

        String note;
        if ("全社".equals(type)) note = "全利用者に届きます";
        else if ("部門".equals(type)) note = blank ? "部門を選んでください" : key + " に所属する人";
        else if ("ロール".equals(type)) note = blank ? "ロールを選んでください" : key + " の人";
        else if ("個人".equals(type)) note = blank ? "利用者を選んでください" : key;
        else note = "";

        if (!java.util.Objects.equals(row.cells("Note").getValue(), note)) row.cells("Note").setValue(note);
    }

    private void save(boolean publish) {
        try {
            bulletin.title = title.getText().strip();
            bulletin.body = body.getText().strip();
            bulletin.category = category.getSelectedItem() instanceof String s ? s : Codes.BoardNotice;
            bulletin.importance = importance.getSelectedItem() instanceof String s ? s : Codes.ImpNormal;
            bulletin.publishFrom = from.getValue();
            bulletin.publishTo = noEnd.isSelected() ? null : to.getValue();
            bulletin.isPinned = pinned.isSelected();
            bulletin.requiresAck = ack.isSelected();
            bulletin.targets = collectTargets();

            var issues = session.bulletin.validate(bulletin);
            if (issues.stream().anyMatch(i -> i.isError)) {
                Ui.warn(this, String.join("\n",
                        issues.stream().filter(i -> i.isError).map(i -> "[" + i.target + "] " + i.message).toList()));
                return;
            }

            var warnings = issues.stream().filter(i -> !i.isError).toList();
            if (!warnings.isEmpty() && !Ui.confirm(this,
                    String.join("\n", warnings.stream().map(i -> "[" + i.target + "] " + i.message).toList())
                            + "\n\n" + "このまま保存しますか?")) {
                return;
            }

            Ui.busy(this, () -> {
                var id = session.bulletin.save(session.currentUser(), bulletin);
                if (publish) session.bulletin.publish(session.currentUser(), id);
            });

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    private List<BulletinTarget> collectTargets() {
        var list = new ArrayList<BulletinTarget>();

        for (var r : targets.rows) {
            if (r.isNewRow()) continue;

            var typeValue = r.cells("Type").getValue();
            var type = typeValue == null ? null : typeValue.toString();
            if (type == null || type.isBlank()) continue;

            if ("全社".equals(type)) {
                var t = new BulletinTarget();
                t.targetType = Codes.TargetAll;
                list.add(t);
                continue;
            }

            var displayValue = r.cells("Key").getValue();
            var display = displayValue == null ? null : displayValue.toString();
            if (display == null || display.isBlank() || !display.contains(":")) continue;

            var rest = display.substring(display.indexOf(':') + 1);
            var key = rest.split(" ", -1)[0];

            var t = new BulletinTarget();
            t.targetType = switch (type) {
                case "部門" -> Codes.TargetDept;
                case "ロール" -> Codes.TargetRole;
                default -> Codes.TargetUser;
            };
            t.targetKey = key;
            list.add(t);
        }

        return list;
    }

    /*--- テスト用 ---*/

    /** 入力欄に値を入れる (テスト用)。 */
    void fill(String titleText, String bodyText, String categoryCode, String importanceCode, boolean isPinned) {
        title.setText(titleText);
        body.setText(bodyText);
        category.setSelectedItem(categoryCode);
        importance.setSelectedItem(importanceCode);
        pinned.setSelected(isPinned);
    }

    /** 宛先の表の入力用の空行に、利用者と同じように種別と宛先を入れる (テスト用)。入れられなければ false。 */
    boolean typeTargetRow(String type, String key) {
        var t = targets.table();
        int r = t.getRowCount() - 1;
        int typeCol = targets.columns.indexOf("Type");
        int keyCol = targets.columns.indexOf("Key");
        if (!t.isCellEditable(r, typeCol) || !t.isCellEditable(r, keyCol)) return false;
        t.setValueAt(type, r, typeCol);
        t.setValueAt(key, r, keyCol);
        return true;
    }

    /** 説明の列が書き換えられないこと (テスト用)。 */
    boolean noteEditable() {
        return targets.table().isCellEditable(0, targets.columns.indexOf("Note"));
    }

    String noteOf(int row) {
        var v = targets.rows.get(row).cells("Note").getValue();
        return v == null ? null : v.toString();
    }

    void clearTargets() {
        targets.rows.clear();
    }

    void clickSave(boolean publish) {
        save(publish);
    }
}
