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
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.Account;
import kikan.core.models.EbCodes;
import kikan.core.models.EbField;
import kikan.core.models.EbFormat;
import kikan.core.services.NetParse;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 取込形式 1 つの編集。
 *
 * 上にファイルの読み方、下に項目の一覧を置く。
 * 固定長なら「開始位置 + 長さ」、CSV なら「列の位置」を入れる。
 */
public final class EbFormatEditForm extends FormBase {
    private final Session session;
    private final EbFormat format;
    private final boolean isNew;

    final TextBox code = Ui.text(160);
    final TextBox name = Ui.text(280);
    /* C# 版は 520 幅で、ダイアログ (1180) の右端からはみ出していた。収まる幅にする */
    final TextBox description = Ui.text(410);
    final ComboBox fileFormat = Ui.combo(140);
    final ComboBox encoding = Ui.combo(140);
    final ComboBox lengthUnit = Ui.combo(120);
    final TextBox delimiter = Ui.text(60);
    final JCheckBox hasHeaderLine = checkBox("見出し行がある", false);
    final NumericUpDown skip = spin(0, 20);
    final NumericUpDown skipFooter = spin(0, 20);

    final NumericUpDown recordPos = spin(0, 500);
    final NumericUpDown recordLen = spin(0, 10);
    final TextBox dataValue = Ui.text(60);
    final TextBox headerValue = Ui.text(60);

    final TextBox dateFormat = Ui.text(120);
    final NumericUpDown pivot = spin(0, 99);
    final TextBox depositValue = Ui.text(60);
    final TextBox withdrawValue = Ui.text(60);
    final ComboBox depositAccount = Ui.combo(260);

    final JCheckBox isDefault = checkBox("既定にする", false);
    final JCheckBox isActive = checkBox("使用する", true);

    final DataGridView fields = new DataGridView();
    private final JLabel note = Ui.label("", Ui.FontBase, Ui.TextMain);

    /*--- 組み立て中の位置 (C# のローカル変数 x / y) ---*/
    private int x;
    private int y;

    public EbFormatEditForm(Session session, EbFormat format, boolean isNew) {
        this.session = session;
        this.format = format;
        this.isNew = isNew;

        setText(isNew ? "取込形式の新規作成" : "取込形式の編集 - " + format.formatName);
        minimumSize(1080, 700);
        size(1180, 760);
        backColor(Ui.Surface);
        font(Ui.FontBase);
        padding(16, 12, 16, 12);

        buildFieldGrid();

        var card = Ui.card("項目の割り付け");
        Win.dock(card, Dock.FILL);
        card.add(fields);
        card.add(buildFieldTools());

        add(card);
        add(buildBottom());
        add(buildSettings());

        loadData();
    }

    private static NumericUpDown spin(int min, int max) {
        var n = new NumericUpDown();
        n.setMinimum(min);
        n.setMaximum(max);
        Win.width(n, 64);
        n.setFont(Ui.FontBase);
        n.setTextAlignRight(true);
        return n;
    }

    private static JCheckBox checkBox(String text, boolean checked) {
        var c = new JCheckBox(text, checked);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    /*================================================================
     * 組み立て
     *==============================================================*/

    private WPanel buildSettings() {
        var panel = new WPanel().dock(Dock.TOP).height(176).back(Color.WHITE).padding(14, 10, 14, 10).border(Ui.Border);

        x = 14;
        y = 10;

        /*--- 1 行目 ---*/
        code.setEnabled(isNew);
        put(panel, "形式コード", code, 170, 90);
        put(panel, "形式名", name, 290, 60);
        put(panel, "説明", description, 410, 50);

        /*--- 2 行目 ---*/
        newLine(32);
        for (var f : EbCodes.FileFormats) fileFormat.addItems(EbCodes.fileFormatName(f));
        fileFormat.onSelectedIndexChanged(this::updateEnabled);
        put(panel, "ファイルの形", fileFormat, 150, 90);

        encoding.addItems("SHIFT_JIS", "UTF-8");
        put(panel, "文字コード", encoding, 150, 80);

        for (var u : EbCodes.LengthUnits) lengthUnit.addItems(EbCodes.lengthUnitName(u));
        put(panel, "桁の数え方", lengthUnit, 130, 80);

        put(panel, "区切り文字", delimiter, 70, 80);

        Win.add(panel, hasHeaderLine, x, y + 4);
        x += 140;


        /*--- 3 行目 : レコード区分 ---*/
        newLine(32);
        put(panel, "レコード区分 位置", recordPos, 74, 116);
        put(panel, "長さ", recordLen, 74, 40);
        put(panel, "明細の値", dataValue, 70, 70);
        put(panel, "ヘッダーの値", headerValue, 70, 90);

        var recordNote = Ui.label("位置を 0 にすると、すべての行を明細として読みます。", Ui.FontSub, Ui.TextSub);
        Win.add(panel, recordNote, x, y + 5);

        /*--- 4 行目 : 値の読み方 ---*/
        newLine(32);
        put(panel, "日付の書式", dateFormat, 130, 90);
        put(panel, "年2桁の基準", pivot, 74, 90);
        put(panel, "入金の値", depositValue, 70, 70);
        put(panel, "出金の値", withdrawValue, 70, 70);
        put(panel, "入金先の科目", depositAccount, 270, 90);

        /*--- 5 行目 ---*/
        newLine(32);
        Win.add(panel, isDefault, 14, y + 4);
        Win.add(panel, isActive, 140, y + 4);

        /* C# 版では 2 行目の右端 (ダイアログの外) に置かれていて見えなかった。空いている 5 行目へ移す */
        x = 300;
        put(panel, "読み飛ばし 先頭", skip, 74, 106);
        put(panel, "末尾", skipFooter, 74, 40);

        Win.add(panel, note, x + 10, y + 4);

        return panel;
    }

    private void put(WPanel panel, String caption, JComponent control, int width, int captionWidth) {
        var c = Ui.caption(caption);
        Win.add(panel, c, x, y + 5);
        Win.add(panel, control, x + captionWidth, y);
        x += captionWidth + width + 16;
    }

    private void newLine(int height) {
        x = 14;
        y += height;
    }

    private void buildFieldGrid() {
        Win.dock(fields, Dock.FILL);
        fields.setReadOnly(false);
        fields.setAllowUserToAddRows(false);
        fields.setAllowUserToDeleteRows(false);
        fields.setSelectionMode(DataGridView.SelectionMode.FULL_ROW_SELECT);
        fields.setMultiSelect(false);
        fields.setBackground(Color.WHITE);
        fields.setBackgroundColor(Color.WHITE);
        fields.columnHeadersDefaultCellStyle.backColor = Ui.Surface;
        fields.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        fields.setRowHeight(26);

        var record = GridColumn.combo("Record", "行", 80);
        record.items(Arrays.stream(EbCodes.RecordTypes).map(EbCodes::recordTypeName).map(s -> (Object) s).toList());

        var nameCol = GridColumn.text("Name", "項目名", 170);

        var target = GridColumn.combo("Target", "取り込み先", 160);
        /* 行の種類で選べるものが変わるので、両方を入れておき、編集時に絞る */
        var all = new ArrayList<Object>();
        for (var t : EbCodes.DataTargets) all.add(t.name());
        for (var t : EbCodes.HeaderTargets) all.add(t.name());
        target.items(all);

        var column = GridColumn.text("Column", "列 (0起点)", 90);
        column.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var start = GridColumn.text("Start", "開始位置", 80);
        start.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var length = GridColumn.text("Length", "長さ", 70);
        length.defaultCellStyle.alignment = CellStyle.Align.RIGHT;

        var type = GridColumn.combo("Type", "型", 80);
        type.items(Arrays.stream(EbCodes.DataTypes).map(EbCodes::dataTypeName).map(s -> (Object) s).toList());

        var fmt = GridColumn.text("Format", "書式", 110);
        var required = GridColumn.check("Required", "必須", 50);

        fields.columns.addRange(record, nameCol, target, column, start, length, type, fmt, required);

        // C# の CurrentCellDirtyStateChanged → CommitEdit は、Java の表では入力の確定と同時に済む
        fields.onDataError(() -> { });
        fields.onCellValueChanged(e -> {
            if (e.rowIndex >= 0) updateNote();
        });

        /* 行の種類に合わせて、取り込み先の候補を入れ替える */
        fields.onCellBeginEdit(e -> {
            if (e.rowIndex < 0 || !"Target".equals(fields.columns.get(e.columnIndex).name)) return;

            var row = fields.rows.get(e.rowIndex);
            var rec = row.cells("Record").getValue();
            var header = rec != null && rec.toString().equals(EbCodes.recordTypeName(EbCodes.RecordHeader));
            var targets = EbCodes.targetsFor(header ? EbCodes.RecordHeader : EbCodes.RecordData);

            if (fields.table().getEditorComponent() instanceof JComboBox<?> combo) {
                @SuppressWarnings("unchecked")
                var c = (JComboBox<Object>) combo;
                var current = row.cells(e.columnIndex).getValue();
                c.removeAllItems();
                for (var t : targets) c.addItem(t.name());
                var names = Arrays.stream(targets).map(EbCodes.Target::name).toList();
                c.setSelectedItem(current != null && names.contains(current.toString()) ? current : null);
            }
        });
    }

    private WPanel buildFieldTools() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(42).back(Color.WHITE);

        var add = Ui.normalButton("行を足す", 100);
        Win.add(panel, add, 0, 6);
        add.addActionListener(e -> addField());

        var remove = Ui.normalButton("行を消す", 100);
        Win.add(panel, remove, 106, 6);
        remove.addActionListener(e -> removeField());

        var up = Ui.normalButton("↑ 上へ", 84);
        Win.add(panel, up, 212, 6);
        up.addActionListener(e -> moveRow(-1));

        var down = Ui.normalButton("↓ 下へ", 84);
        Win.add(panel, down, 302, 6);
        down.addActionListener(e -> moveRow(1));

        var check = Ui.normalButton("確かめる", 100);
        Win.add(panel, check, 400, 6);
        check.addActionListener(e -> check());

        return panel;
    }

    private WPanel buildBottom() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 12, 0, 0);

        var save = Ui.primaryButton("保存", 100);
        Win.add(panel, save, 0, 12);
        save.addActionListener(e -> save());

        var close = Ui.normalButton("閉じる", 100);
        Win.add(panel, close, 110, 12);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        cancelButton(close);
        return panel;
    }

    /*================================================================
     * 読み込み・書き戻し
     *==============================================================*/

    private void loadData() {
        code.setText(format.formatCode);
        name.setText(format.formatName);
        description.setText(format.description != null ? format.description : "");
        fileFormat.setSelectedIndex(Math.max(0, Arrays.asList(EbCodes.FileFormats).indexOf(format.fileFormat)));
        encoding.setSelectedItem(format.fileEncoding);
        if (encoding.getSelectedItem() == null || !encoding.items().contains(format.fileEncoding)) encoding.setSelectedIndex(0);
        lengthUnit.setSelectedIndex(Math.max(0, Arrays.asList(EbCodes.LengthUnits).indexOf(format.lengthUnit)));
        delimiter.setText(format.delimiter != null ? format.delimiter : "");
        hasHeaderLine.setSelected(format.hasHeaderLine);
        skip.setValue(Math.clamp(format.skipLines, 0, 20));
        skipFooter.setValue(Math.clamp(format.skipFooterLines, 0, 20));

        recordPos.setValue(Math.clamp(format.recordTypePos != null ? format.recordTypePos : 0, 0, 500));
        recordLen.setValue(Math.clamp(format.recordTypeLen != null ? format.recordTypeLen : 0, 0, 10));
        dataValue.setText(format.dataRecordValue != null ? format.dataRecordValue : "");
        headerValue.setText(format.headerRecordValue != null ? format.headerRecordValue : "");

        dateFormat.setText(format.dateFormat);
        pivot.setValue(Math.clamp(format.centuryPivot, 0, 99));
        depositValue.setText(format.depositValue != null ? format.depositValue : "");
        withdrawValue.setText(format.withdrawValue != null ? format.withdrawValue : "");

        depositAccount.addItems("(設定の普通預金を使う)");
        for (var a : session.master.listAccounts()) depositAccount.addItems(a);
        depositAccount.setSelectedIndex(0);

        if (format.depositAccountCode != null && !format.depositAccountCode.isEmpty()) {
            for (var it : depositAccount.items()) {
                if (it instanceof Account a && a.accountCode.equals(format.depositAccountCode)) {
                    depositAccount.setSelectedItem(a);
                    break;
                }
            }
        }

        isDefault.setSelected(format.isDefault);
        isActive.setSelected(format.isActive);

        fields.rows.clear();
        var ordered = format.fields.stream()
                .sorted(Comparator.comparing((EbField f) -> f.recordType)
                        .thenComparingInt(f -> f.displayOrder).thenComparingInt(f -> f.fieldNo))
                .toList();
        for (var f : ordered) {
            Ui.addRow(fields,
                    EbCodes.recordTypeName(f.recordType),
                    f.fieldName,
                    EbCodes.targetName(f.targetField),
                    f.columnIndex != null ? f.columnIndex.toString() : "",
                    f.startPos != null ? f.startPos.toString() : "",
                    f.fieldLength != null ? f.fieldLength.toString() : "",
                    EbCodes.dataTypeName(f.dataType),
                    f.fieldFormat != null ? f.fieldFormat : "",
                    f.isRequired);
        }

        updateEnabled();
        updateNote();
    }

    /** ファイルの形に合わせて、関係のない欄を触れないようにする。 */
    private void updateEnabled() {
        var isFixed = fileFormat.getSelectedIndex() == 0;

        lengthUnit.setEnabled(isFixed);
        delimiter.setEnabled(!isFixed);
        hasHeaderLine.setEnabled(!isFixed);
        recordPos.setEnabled(isFixed);
        recordLen.setEnabled(isFixed);
        dataValue.setEnabled(isFixed);
        headerValue.setEnabled(isFixed);

        if (fields.columns.count() > 0) {
            fields.columns.get("Column").setVisible(!isFixed);
            fields.columns.get("Start").setVisible(isFixed);
            fields.columns.get("Length").setVisible(isFixed);
        }
    }

    private void updateNote() {
        var count = fields.rows.count();
        note.setText("項目 " + count + " 件");
        note.setForeground(Ui.TextSub);
    }

    void addField() {
        var index = Ui.addRow(fields,
                EbCodes.recordTypeName(EbCodes.RecordData), "新しい項目",
                EbCodes.targetName(EbCodes.Remarks), "0", "1", "10",
                EbCodes.dataTypeName(EbCodes.TypeString), "", false);

        fields.setCurrentCell(fields.rows.get(index).cells("Name"));
        updateNote();
    }

    private void removeField() {
        var row = fields.getCurrentRow();
        if (row == null || row.index() < 0) return;

        fields.rows.removeAt(row.index());
        updateNote();
    }

    private void moveRow(int delta) {
        var current = fields.getCurrentRow();
        if (current == null || current.index() < 0) return;

        var from = current.index();
        var to = from + delta;
        if (to < 0 || to >= fields.rows.count()) return;

        for (var i = 0; i < fields.columns.count(); i++) {
            var a = fields.rows.get(from).cells(i).getValue();
            var b = fields.rows.get(to).cells(i).getValue();
            fields.rows.get(from).cells(i).setValue(b);
            fields.rows.get(to).cells(i).setValue(a);
        }

        fields.setCurrentCell(fields.rows.get(to).cells(0));
    }

    /** 画面の内容から形式を組み立てる。 */
    EbFormat collect() {
        fields.commitEdit();
        var f = format.clone();

        f.formatCode = NetParse.trim(code.getText());
        f.formatName = NetParse.trim(name.getText());
        f.description = NetParse.trim(description.getText());
        f.fileFormat = EbCodes.FileFormats[Math.max(0, fileFormat.getSelectedIndex())];
        f.fileEncoding = encoding.getSelectedItem() != null ? encoding.getSelectedItem().toString() : "SHIFT_JIS";
        f.lengthUnit = EbCodes.LengthUnits[Math.max(0, lengthUnit.getSelectedIndex())];
        f.delimiter = blank(delimiter.getText());
        f.hasHeaderLine = hasHeaderLine.isSelected();
        f.skipLines = skip.getValue().intValue();
        f.skipFooterLines = skipFooter.getValue().intValue();

        f.recordTypePos = recordPos.getValue().signum() == 0 ? null : recordPos.getValue().intValue();
        f.recordTypeLen = recordLen.getValue().signum() == 0 ? null : recordLen.getValue().intValue();
        f.dataRecordValue = blank(dataValue.getText());
        f.headerRecordValue = blank(headerValue.getText());

        f.dateFormat = NetParse.isBlank(dateFormat.getText()) ? "yyyyMMdd" : NetParse.trim(dateFormat.getText());
        f.centuryPivot = pivot.getValue().intValue();
        f.depositValue = blank(depositValue.getText());
        f.withdrawValue = blank(withdrawValue.getText());
        f.depositAccountCode = depositAccount.getSelectedItem() instanceof Account a ? a.accountCode : null;

        f.isDefault = isDefault.isSelected();
        f.isActive = isActive.isSelected();

        f.fields.clear();
        var no = 0;
        for (var row : fields.rows) {
            no++;
            var recordType = nameToCode(str(row.cells("Record").getValue()),
                    EbCodes.RecordTypes, EbCodes::recordTypeName, EbCodes.RecordData);

            var targets = EbCodes.targetsFor(recordType);
            var targetName = str(row.cells("Target").getValue());
            var target = Arrays.stream(targets).filter(t -> Objects.equals(t.name(), targetName)).map(EbCodes.Target::key)
                    .findFirst().orElse(null);
            if (target == null) target = targets.length > 0 ? targets[0].key() : null;
            if (target == null) target = EbCodes.Remarks;

            var ef = new EbField();
            ef.formatCode = f.formatCode;
            ef.fieldNo = no;
            ef.recordType = recordType;
            var nm = str(row.cells("Name").getValue());
            ef.fieldName = nm != null ? nm : EbCodes.targetName(target);
            ef.targetField = target;
            ef.columnIndex = toInt(row.cells("Column").getValue());
            ef.startPos = toInt(row.cells("Start").getValue());
            ef.fieldLength = toInt(row.cells("Length").getValue());
            ef.dataType = nameToCode(str(row.cells("Type").getValue()),
                    EbCodes.DataTypes, EbCodes::dataTypeName, EbCodes.TypeString);
            ef.fieldFormat = blank(str(row.cells("Format").getValue()));
            ef.isRequired = Boolean.TRUE.equals(row.cells("Required").getValue());
            ef.displayOrder = no * 10;
            f.fields.add(ef);
        }

        return f;
    }

    private static String str(Object v) {
        return v == null ? null : v.toString();
    }

    private static String nameToCode(String name, String[] codes, Function<String, String> nameOf, String fallback) {
        for (var c : codes) if (Objects.equals(nameOf.apply(c), name)) return c;
        return fallback;
    }

    private static Integer toInt(Object value) {
        if (value == null) return null;
        try {
            return Integer.parseInt(NetParse.trim(value.toString()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private static String blank(String s) {
        return NetParse.isBlank(s) ? null : NetParse.trim(s);
    }

    /*================================================================
     * 確かめる・保存
     *==============================================================*/

    /** 保存せずに、設定のおかしいところだけ見る。 */
    void check() {
        try {
            var issues = session.ebImport.validateFormat(collect());

            if (issues.isEmpty()) {
                note.setText("問題は見つかりませんでした。");
                note.setForeground(Ui.Accent);
                Ui.info(this, "問題は見つかりませんでした。");
                return;
            }

            note.setText("エラー " + issues.stream().filter(i -> i.isError).count() + " / 注意 "
                    + issues.stream().filter(i -> !i.isError).count());
            note.setForeground(issues.stream().anyMatch(i -> i.isError) ? Ui.Danger : Ui.TextSub);

            Ui.info(this, issues.stream().map(i -> "[" + i.level() + "] " + i.target + " : " + i.message)
                    .collect(Collectors.joining("\n")));
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }

    void save() {
        try {
            var f = collect();

            /* 注意だけなら、内容を見せたうえで進めるか聞く */
            var issues = session.ebImport.validateFormat(f);
            var warnings = issues.stream().filter(i -> !i.isError).toList();

            if (issues.stream().noneMatch(i -> i.isError) && !warnings.isEmpty()) {
                if (!Ui.confirm(this,
                        "次の点が気になります。このまま保存しますか?\n\n"
                        + warnings.stream().map(w -> "・" + w.target + " : " + w.message).collect(Collectors.joining("\n")))) return;
            }

            Ui.busy(this, () -> session.ebImport.saveFormat(session.currentUser(), f));

            setDialogResult(DialogResult.OK);
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }
}
