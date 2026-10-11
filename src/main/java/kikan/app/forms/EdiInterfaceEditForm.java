package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.CellStyle;
import kikan.app.win.ComboBox;
import kikan.app.win.DataGridView;
import kikan.app.win.DatePicker;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FileDialogs;
import kikan.app.win.FlowPanel;
import kikan.app.win.FormBase;
import kikan.app.win.GridColumn;
import kikan.app.win.NumericUpDown;
import kikan.app.win.TextBox;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiField;
import kikan.core.models.EdiInterface;
import kikan.core.models.Partner;
import kikan.core.models.User;
import kikan.core.services.NetParse;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import java.awt.Color;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * EDI 連携インターフェースの設定。
 * ファイル形式・取得方法・スケジュール・通知先と、ファイルレイアウトを 1 画面で編集する。
 */
public final class EdiInterfaceEditForm extends FormBase {
    private final Session session;
    private final EdiInterface def;
    private final boolean isNew;

    /*--- 基本 ---*/
    final TextBox code = Ui.text(140);
    final TextBox name = Ui.text(300);
    final ComboBox dataType = Ui.combo(220);
    final ComboBox partner = Ui.combo(220);
    final TextBox description = Ui.text(560);
    final JCheckBox active = checkBox("有効", true);

    /*--- ファイル形式 ---*/
    final ComboBox format = Ui.combo(140);
    final ComboBox encoding = Ui.combo(140);
    final TextBox delimiter = Ui.text(60);
    final TextBox quote = Ui.text(60);
    final JCheckBox hasHeader = checkBox("1行目は項目名", true);
    final NumericUpDown skipTop = small();
    final NumericUpDown skipBottom = small();

    /*--- 取得方法 ---*/
    final ComboBox sourceType = Ui.combo(220);
    final TextBox sourcePath = Ui.text(420);
    final TextBox filePattern = Ui.text(140);
    final ComboBox afterAction = Ui.combo(220);
    final TextBox archivePath = Ui.text(420);

    /*--- スケジュール ---*/
    final ComboBox scheduleType = Ui.combo(160);
    final NumericUpDown interval = new NumericUpDown();
    final DatePicker dailyTime = new DatePicker("HH:mm");
    final ComboBox runAs = Ui.combo(220);
    final JCheckBox autoPlace = checkBox("取込後に発注確定まで行う", false);
    final JCheckBox autoPost = checkBox("起票した仕訳を転記まで行う", false);

    /*--- 通知 ---*/
    final TextBox notifyEmail = Ui.text(420);
    final JCheckBox notifyOnSuccess = checkBox("成功時も通知する", false);
    private final JLabel mailNote = Ui.label("", Ui.FontSub, Ui.TextSub);

    /*--- レイアウト ---*/
    final DataGridView fields = new DataGridView();
    private final JLabel layoutNote = Ui.label("", Ui.FontSub, Ui.TextSub);

    private boolean loading;

    private static NumericUpDown small() {
        var n = new NumericUpDown();
        Win.width(n, 70);
        n.setFont(Ui.FontBase);
        n.setMinimum(0);
        n.setMaximum(100);
        n.setTextAlignRight(true);
        return n;
    }

    private static JCheckBox checkBox(String text, boolean checked) {
        var c = new JCheckBox(text, checked);
        c.setFont(Ui.FontBase);
        c.setOpaque(false);
        return c;
    }

    public EdiInterfaceEditForm(Session session, EdiInterface def, boolean isNew) {
        this.session = session;
        this.def = def;
        this.isNew = isNew;

        setText(isNew ? "EDI 連携の登録" : "EDI 連携の編集 - " + def.interfaceCode);
        font(Ui.FontBase);
        backColor(Ui.Surface);
        clientSize(1100, 930);
        minimumSize(1000, 780);

        Win.width(interval, 90);
        interval.setFont(Ui.FontBase);
        interval.setMinimum(1);
        interval.setMaximum(10080);
        interval.setValue(60);
        interval.setTextAlignRight(true);

        Win.width(dailyTime, 110);
        dailyTime.setFont(Ui.FontBase);

        // Dock=Fill の領域を最初に登録する
        buildLayoutCard();
        buildBottom();
        buildSettings();

        loadData();
    }

    /*================================================================
     * 設定 (上部)
     *==============================================================*/

    private void buildSettings() {
        var card = Ui.card("連携の設定");
        Win.dock(card, Dock.TOP);
        Win.height(card, 506);

        var y = 42;
        put(card, Ui.caption("連携コード *"), 16, y + 4);
        put(card, code, 110, y);
        put(card, Ui.caption("連携名 *"), 268, y + 4);
        put(card, name, 336, y);
        put(card, active, 660, y + 4);

        y += 34;
        put(card, Ui.caption("データ種別 *"), 16, y + 4);
        put(card, dataType, 110, y);
        put(card, Ui.caption("取引先"), 348, y + 4);
        put(card, partner, 400, y);

        y += 34;
        put(card, Ui.caption("説明"), 16, y + 4);
        put(card, description, 110, y);

        /*--- ファイル形式 ---*/
        y += 36;
        put(card, section("ファイル形式"), 16, y);
        y += 24;
        put(card, Ui.caption("形式 *"), 16, y + 4);
        put(card, format, 110, y);
        put(card, Ui.caption("文字コード *"), 264, y + 4);
        put(card, encoding, 344, y);
        put(card, Ui.caption("区切り"), 498, y + 4);
        put(card, delimiter, 544, y);
        put(card, Ui.caption("囲み"), 616, y + 4);
        put(card, quote, 654, y);

        y += 34;
        put(card, hasHeader, 110, y + 4);
        put(card, Ui.caption("先頭の読み飛ばし"), 232, y + 4);
        put(card, skipTop, 340, y);
        put(card, Ui.caption("行"), 416, y + 4);
        put(card, Ui.caption("末尾の読み飛ばし"), 448, y + 4);
        put(card, skipBottom, 556, y);
        put(card, Ui.caption("行"), 632, y + 4);

        /*--- 取得方法 ---*/
        y += 36;
        put(card, section("取得方法"), 16, y);
        y += 24;
        put(card, Ui.caption("取得方法 *"), 16, y + 4);
        put(card, sourceType, 110, y);
        put(card, Ui.caption("ファイル名 *"), 348, y + 4);
        put(card, filePattern, 424, y);

        y += 34;
        put(card, Ui.caption("取得元 *"), 16, y + 4);
        put(card, sourcePath, 110, y);
        var browse = Ui.normalButton("参照", 70);
        Win.add(card, browse, 540, y - 2);
        browse.addActionListener(e -> browse(sourcePath));

        y += 34;
        put(card, Ui.caption("取得後 *"), 16, y + 4);
        put(card, afterAction, 110, y);
        put(card, Ui.caption("移動先"), 348, y + 4);
        put(card, archivePath, 400, y);
        var browse2 = Ui.normalButton("参照", 70);
        Win.add(card, browse2, 828, y - 2);
        browse2.addActionListener(e -> browse(archivePath));

        /*--- スケジュール・通知 ---*/
        y += 36;
        put(card, section("スケジュールと通知"), 16, y);
        y += 24;
        put(card, Ui.caption("実行 *"), 16, y + 4);
        put(card, scheduleType, 110, y);
        put(card, Ui.caption("間隔"), 282, y + 4);
        put(card, interval, 320, y);
        put(card, Ui.caption("分"), 416, y + 4);
        put(card, Ui.caption("時刻"), 448, y + 4);
        put(card, dailyTime, 488, y);
        put(card, Ui.caption("実行者 *"), 616, y + 4);
        put(card, runAs, 676, y);

        y += 34;
        put(card, autoPlace, 110, y + 2);
        put(card, autoPost, 320, y + 2);

        y += 30;
        put(card, Ui.caption("失敗通知先"), 16, y + 4);
        put(card, notifyEmail, 110, y);
        put(card, notifyOnSuccess, 546, y + 4);

        Win.add(card, mailNote, 110, y + 28);

        format.onSelectedIndexChanged(this::updateEnabled);
        sourceType.onSelectedIndexChanged(this::updateEnabled);
        afterAction.onSelectedIndexChanged(this::updateEnabled);
        scheduleType.onSelectedIndexChanged(this::updateEnabled);
        dataType.onSelectedIndexChanged(() -> {
            if (!loading) rebuildTargets();
            updateEnabled();
        });

        add(card);
    }

    private static void put(WPanel card, JComponent c, int x, int y) {
        Win.add(card, c, x, y);
    }

    private static JLabel section(String t) {
        return Ui.label(t, Ui.FontBold, Ui.Primary);
    }

    private void browse(TextBox target) {
        var initial = !NetParse.isBlank(target.getText()) && Files.isDirectory(Path.of(target.getText())) ? target.getText() : null;
        var dir = FileDialogs.folder(this, "フォルダを選択してください。", initial);
        if (dir != null) target.setText(dir.toString());
    }

    /*================================================================
     * レイアウト (中央)
     *==============================================================*/

    private void buildLayoutCard() {
        var card = Ui.card("ファイルレイアウト");
        Win.dock(card, Dock.FILL);

        Win.dock(fields, Dock.FILL);
        fields.setFont(Ui.FontBase);
        fields.setReadOnly(false);
        fields.setBackgroundColor(Color.WHITE);
        fields.setCellBorderStyle(DataGridView.CellBorder.SINGLE_HORIZONTAL);
        fields.setAllowUserToAddRows(false);
        fields.setAllowUserToDeleteRows(false);
        fields.setSelectionMode(DataGridView.SelectionMode.CELL_SELECT);
        fields.setMultiSelect(false);
        fields.setAutoSizeColumnsMode(DataGridView.AutoSizeColumns.NONE);
        fields.setColumnHeadersHeight(32);
        fields.columnHeadersDefaultCellStyle.backColor = Ui.PrimaryLight;
        fields.columnHeadersDefaultCellStyle.foreColor = Ui.PrimaryDark;
        fields.columnHeadersDefaultCellStyle.font = Ui.FontBold;
        fields.setGridColor(Ui.Border);
        fields.setRowHeight(26);

        var nameCol = GridColumn.text("Name", "項目名 *", 170);
        var target = GridColumn.combo("Target", "取り込み先 *", 220);
        var col = GridColumn.text("Col", "列 (1起点)", 84);
        col.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var start = GridColumn.text("Start", "開始位置", 84);
        start.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var len = GridColumn.text("Len", "文字数", 76);
        len.defaultCellStyle.alignment = CellStyle.Align.RIGHT;
        var type = GridColumn.combo("Type", "型", 96);
        type.items(EdiCodes.TypeString, EdiCodes.TypeNumber, EdiCodes.TypeAmount, EdiCodes.TypeDate);
        var fmt = GridColumn.text("Format", "書式 (日付)", 110);
        var required = GridColumn.check("Required", "必須", 52);
        var dflt = GridColumn.text("Default", "既定値", 110);

        fields.columns.addRange(nameCol, target, col, start, len, type, fmt, required, dflt);
        fields.onDataError(() -> { });

        card.add(fields);

        var bar = new FlowPanel().dock(Dock.BOTTOM).height(42).wrap(false).back(Color.WHITE).padding(0, 6, 0, 0);
        var add = Ui.normalButton("項目を追加", 110);
        add.addActionListener(e -> addField(null));
        var del = Ui.normalButton("項目を削除", 110);
        del.addActionListener(e -> deleteField());
        var up = Ui.normalButton("↑", 44);
        up.addActionListener(e -> moveField(-1));
        var down = Ui.normalButton("↓", 44);
        down.addActionListener(e -> moveField(1));
        var preset = Ui.normalButton("必須項目を自動で追加", 170);
        preset.addActionListener(e -> addRequiredPreset());
        bar.addAll(add, del, up, down, preset);

        Win.margin(layoutNote, 20, 12, 0, 0);
        bar.add(layoutNote);
        card.add(bar);

        add(card);
    }

    private void buildBottom() {
        var bottom = new WPanel().dock(Dock.BOTTOM).height(52).back(Ui.Surface).padding(0, 10, 0, 0);

        var save = Ui.primaryButton("保存", 120);
        save.addActionListener(e -> save());

        var test = Ui.normalButton("設定を検証", 120);
        test.addActionListener(e -> testSettings());

        var close = Ui.normalButton("閉じる", 100);
        close.addActionListener(e -> setDialogResult(DialogResult.CANCEL));

        var flow = new FlowPanel().dock(Dock.RIGHT).wrap(false).back(Ui.Surface);
        flow.addAll(test, save, close);
        bottom.add(flow);
        add(bottom);
    }

    /*================================================================
     * 読み込み
     *==============================================================*/

    private void loadData() {
        loading = true;
        try {
            dataType.addItems(EdiCodes.DataPurchaseOrder, EdiCodes.DataOrderReceipt);
            dataType.displayMember(x -> EdiCodes.dataTypeName((String) x));

            partner.addItems("(すべての取引先)");
            for (var p : session.master.listPartners(false)) partner.addItems(p);

            format.addItems(EdiCodes.FormatCsv, EdiCodes.FormatTsv, EdiCodes.FormatFixed);
            encoding.addItems(EdiCodes.EncodingUtf8, EdiCodes.EncodingShiftJis);

            sourceType.addItems(EdiCodes.SourceLocalFolder, EdiCodes.SourceFtp, EdiCodes.SourceSftp, EdiCodes.SourceHttps);
            sourceType.displayMember(x -> EdiCodes.sourceTypeName((String) x));

            afterAction.addItems(EdiCodes.AfterMove, EdiCodes.AfterDelete, EdiCodes.AfterNone);
            afterAction.displayMember(x -> EdiCodes.afterActionName((String) x));

            scheduleType.addItems(EdiCodes.ScheduleManual, EdiCodes.ScheduleInterval, EdiCodes.ScheduleDaily);
            scheduleType.displayMember(x -> EdiCodes.scheduleTypeName((String) x));

            for (var u : session.master.listUsers()) if (u.isAccountingStaff()) runAs.addItems(u);

            var d = def;
            code.setText(d.interfaceCode);
            code.setReadOnly(!isNew);
            if (!isNew) code.setBackground(Ui.Surface);
            name.setText(d.interfaceName);
            description.setText(d.description != null ? d.description : "");
            active.setSelected(d.isActive);

            selectItem(dataType, d.dataType);
            if (dataType.getSelectedIndex() < 0) dataType.setSelectedIndex(0);

            partner.setSelectedIndex(0);
            if (d.partnerCode != null) {
                for (var it : partner.items()) {
                    if (it instanceof Partner p && p.partnerCode.equals(d.partnerCode)) {
                        partner.setSelectedItem(p);
                        break;
                    }
                }
            }

            selectItem(format, d.fileFormat);
            if (format.getSelectedIndex() < 0) format.setSelectedIndex(0);
            selectItem(encoding, d.fileEncoding);
            if (encoding.getSelectedIndex() < 0) encoding.setSelectedIndex(0);
            delimiter.setText(d.delimiter != null ? d.delimiter : "");
            quote.setText(d.quoteChar != null ? d.quoteChar : "");
            hasHeader.setSelected(d.hasHeaderLine);
            skipTop.setValue(Math.min(skipTop.getMaximum().intValue(), d.skipLines));
            skipBottom.setValue(Math.min(skipBottom.getMaximum().intValue(), d.skipFooterLines));

            selectItem(sourceType, d.sourceType);
            if (sourceType.getSelectedIndex() < 0) sourceType.setSelectedIndex(0);
            sourcePath.setText(d.sourcePath);
            filePattern.setText(NetParse.isBlank(d.filePattern) ? "*.csv" : d.filePattern);
            selectItem(afterAction, d.afterAction);
            if (afterAction.getSelectedIndex() < 0) afterAction.setSelectedIndex(0);
            archivePath.setText(d.archivePath != null ? d.archivePath : "");

            selectItem(scheduleType, d.scheduleType);
            if (scheduleType.getSelectedIndex() < 0) scheduleType.setSelectedIndex(0);
            interval.setValue(d.intervalMinutes != null && d.intervalMinutes > 0
                    ? Math.min(interval.getMaximum().intValue(), d.intervalMinutes) : 60);
            var t = d.dailyTime != null ? d.dailyTime : Duration.ofHours(7);
            dailyTime.setTime(LocalTime.ofNanoOfDay(t.toNanos() % Duration.ofDays(1).toNanos()));

            User selectedRunAs = null;
            for (var it : runAs.items()) if (it instanceof User u && u.userId == d.runAsUserId) { selectedRunAs = u; break; }
            if (selectedRunAs == null)
                for (var it : runAs.items()) if (it instanceof User u && u.userId == session.currentUser().userId) { selectedRunAs = u; break; }
            if (selectedRunAs == null)
                for (var it : runAs.items()) if (it instanceof User u) { selectedRunAs = u; break; }
            if (selectedRunAs != null) runAs.setSelectedItem(selectedRunAs);

            autoPlace.setSelected(d.autoPlaceOrder);
            autoPost.setSelected(d.autoPost);
            notifyEmail.setText(d.notifyEmail != null ? d.notifyEmail : "");
            notifyOnSuccess.setSelected(d.notifyOnSuccess);

            rebuildTargets();
            for (var f : d.fields) addField(f);
        } finally {
            loading = false;
        }

        updateEnabled();
    }

    /** C# の SelectedItem = x (見つからなければ未選択)。 */
    private static void selectItem(ComboBox combo, Object value) {
        for (int i = 0; i < combo.getItemCount(); i++) {
            if (java.util.Objects.equals(combo.getItemAt(i), value)) {
                combo.setSelectedIndex(i);
                return;
            }
        }
        combo.setSelectedIndex(-1);
    }

    private String selectedString(ComboBox combo) {
        return combo.getSelectedItem() instanceof String s ? s : null;
    }

    /** データ種別に合わせて、取り込み先の選択肢を組み直す。 */
    private void rebuildTargets() {
        var dt = selectedString(dataType);
        if (dt == null) dt = EdiCodes.DataPurchaseOrder;
        var col = fields.columns.get("Target");

        var items = new ArrayList<Object>();
        for (var t : EdiCodes.Target.forDataType(dt)) items.add(t.field());
        col.items(items);

        // 選択肢から外れた値は空にする (DataError で例外にしない)
        for (var row : fields.rows) {
            var value = row.cells("Target").getValue();
            if (value != null && !col.items().contains(value.toString())) row.cells("Target").setValue(null);
        }

        layoutNote.setText("取り込み先 : "
                + EdiCodes.Target.forDataType(dt).stream().filter(EdiCodes.Target.Entry::required)
                        .map(EdiCodes.Target.Entry::name).collect(Collectors.joining(" / "))
                + " が必須");
    }

    private void updateEnabled() {
        var fixedLength = EdiCodes.FormatFixed.equals(selectedString(format));
        var schedule = selectedString(scheduleType);

        delimiter.setEnabled(!fixedLength && EdiCodes.FormatCsv.equals(selectedString(format)));
        quote.setEnabled(!fixedLength);
        hasHeader.setEnabled(!fixedLength);

        fields.columns.get("Col").setVisible(!fixedLength);
        fields.columns.get("Start").setVisible(fixedLength);
        fields.columns.get("Len").setVisible(fixedLength);

        interval.setEnabled(EdiCodes.ScheduleInterval.equals(schedule));
        dailyTime.setEnabled(EdiCodes.ScheduleDaily.equals(schedule));

        archivePath.setEnabled(EdiCodes.AfterMove.equals(selectedString(afterAction)));

        autoPost.setEnabled(EdiCodes.DataOrderReceipt.equals(selectedString(dataType)));
        autoPlace.setEnabled(EdiCodes.DataPurchaseOrder.equals(selectedString(dataType)));

        mailNote.setText(session.mail.isConfigured()
                ? "カンマ区切りで複数指定できます。"
                : "※ メール送信が未設定のため、通知は実行ログに残るだけになります (" + session.mail.configurationProblem() + ")");
        mailNote.setForeground(session.mail.isConfigured() ? Ui.TextSub : Ui.Warning);
    }

    /*================================================================
     * レイアウトの編集
     *==============================================================*/

    void addField(EdiField f) {
        var i = fields.rows.add(
                f != null ? f.fieldName : "",
                f != null ? f.targetField : "",
                f != null && f.columnIndex != null ? String.valueOf(f.columnIndex + 1) : "",
                f != null && f.startPos != null ? f.startPos.toString() : "",
                f != null && f.fieldLength != null ? f.fieldLength.toString() : "",
                f != null ? f.dataType : EdiCodes.TypeString,
                f != null && f.fieldFormat != null ? f.fieldFormat : "",
                f != null && f.isRequired,
                f != null && f.defaultValue != null ? f.defaultValue : "");

        // 選択肢にない取り込み先は空にしておく (データ種別を変えた直後など)
        var targetColumn = fields.columns.get("Target");
        var target = fields.rows.get(i).cells("Target").getValue();
        if (target == null || target.toString().isEmpty() || !targetColumn.items().contains(target.toString()))
            fields.rows.get(i).cells("Target").setValue(null);

        if (f == null && fields.rows.count() > 0) {
            // 新しい行は、直前の行の次の列位置を初期値にする
            var prev = fields.rows.count() >= 2 ? fields.rows.get(fields.rows.count() - 2) : null;
            var prevCol = parseInt(prev != null ? prev.cells("Col").getValue() : null);
            if (prevCol != null) fields.rows.get(i).cells("Col").setValue(String.valueOf(prevCol + 1));
            else fields.rows.get(i).cells("Col").setValue(String.valueOf(i + 1));
        }
    }

    private void deleteField() {
        var row = fields.getCurrentRow();
        if (row == null) return;
        fields.rows.remove(row);
    }

    private void moveField(int offset) {
        var row = fields.getCurrentRow();
        if (row == null) return;

        var index = row.index();
        var to = index + offset;
        if (to < 0 || to >= fields.rows.count()) return;

        var values = new Object[fields.columns.count()];
        for (int c = 0; c < values.length; c++) values[c] = row.cells(c).getValue();
        var tag = row.tag;

        fields.rows.removeAt(index);
        fields.rows.insert(to, values);
        fields.rows.get(to).tag = tag;
        fields.setCurrentCell(fields.rows.get(to).cells(0));
    }

    /** データ種別の必須項目を、未設定のものだけ追加する。 */
    void addRequiredPreset() {
        var dt = selectedString(dataType);
        if (dt == null) dt = EdiCodes.DataPurchaseOrder;
        var existing = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var r : fields.rows) {
            var v = r.cells("Target").getValue();
            if (v != null) existing.add(v.toString());
        }

        var added = 0;
        for (var t : EdiCodes.Target.forDataType(dt)) {
            if (!t.required() || existing.contains(t.field())) continue;

            var i = fields.rows.add(t.name(), t.field(), String.valueOf(fields.rows.count() + 1), "", "",
                    guessType(t.field()), guessFormat(t.field()), true, "");
            fields.rows.get(i).cells("Col").setValue(String.valueOf(fields.rows.count()));
            added++;
        }

        if (added == 0) Ui.info(this, "必須の取り込み先はすべて設定済みです。");
    }

    private static String guessType(String target) {
        return switch (target) {
            case EdiCodes.Target.Quantity -> EdiCodes.TypeNumber;
            case EdiCodes.Target.UnitPrice -> EdiCodes.TypeAmount;
            case EdiCodes.Target.OrderDate, EdiCodes.Target.DeliveryDate, EdiCodes.Target.ReceivedDate -> EdiCodes.TypeDate;
            default -> EdiCodes.TypeString;
        };
    }

    private static String guessFormat(String target) {
        return EdiCodes.TypeDate.equals(guessType(target)) ? "yyyyMMdd" : "";
    }

    /*================================================================
     * 保存・検証
     *==============================================================*/

    EdiInterface collect() {
        var d = new EdiInterface();
        d.interfaceCode = NetParse.trim(code.getText());
        d.interfaceName = NetParse.trim(name.getText());
        d.description = blank(description.getText());
        d.direction = EdiCodes.Inbound;
        var dt = selectedString(dataType);
        d.dataType = dt != null ? dt : EdiCodes.DataPurchaseOrder;
        d.partnerCode = partner.getSelectedItem() instanceof Partner p ? p.partnerCode : null;
        var ff = selectedString(format);
        d.fileFormat = ff != null ? ff : EdiCodes.FormatCsv;
        var enc = selectedString(encoding);
        d.fileEncoding = enc != null ? enc : EdiCodes.EncodingUtf8;
        d.delimiter = blank(delimiter.getText());
        d.quoteChar = blank(quote.getText());
        d.hasHeaderLine = hasHeader.isSelected();
        d.skipLines = skipTop.getValue().intValue();
        d.skipFooterLines = skipBottom.getValue().intValue();
        var st = selectedString(sourceType);
        d.sourceType = st != null ? st : EdiCodes.SourceLocalFolder;
        d.sourcePath = NetParse.trim(sourcePath.getText());
        d.filePattern = NetParse.trim(filePattern.getText());
        var aa = selectedString(afterAction);
        d.afterAction = aa != null ? aa : EdiCodes.AfterMove;
        d.archivePath = blank(archivePath.getText());
        var sc = selectedString(scheduleType);
        d.scheduleType = sc != null ? sc : EdiCodes.ScheduleManual;
        d.runAsUserId = runAs.getSelectedItem() instanceof User u ? u.userId : session.currentUser().userId;
        d.autoPlaceOrder = autoPlace.isEnabled() && autoPlace.isSelected();
        d.autoPost = autoPost.isEnabled() && autoPost.isSelected();
        d.notifyEmail = blank(notifyEmail.getText());
        d.notifyOnSuccess = notifyOnSuccess.isSelected();
        d.isActive = active.isSelected();
        d.displayOrder = def.displayOrder;

        if (EdiCodes.ScheduleInterval.equals(d.scheduleType)) d.intervalMinutes = interval.getValue().intValue();
        if (EdiCodes.ScheduleDaily.equals(d.scheduleType)) d.dailyTime = Duration.ofNanos(dailyTime.getTime().toNanoOfDay());

        var fixedLength = d.isFixedLength();
        var no = 1;

        fields.commitEdit();
        for (var row : fields.rows) {
            var nameValue = row.cells("Name").getValue();
            var fieldName = nameValue != null ? NetParse.trim(nameValue.toString()) : "";
            var targetValue = row.cells("Target").getValue();
            var target = targetValue != null ? targetValue.toString() : null;
            if (fieldName.isEmpty() && (target == null || target.isEmpty())) continue;

            var f = new EdiField();
            f.interfaceCode = d.interfaceCode;
            f.fieldNo = no;
            f.fieldName = fieldName;
            f.targetField = target != null ? target : "";
            var colNo = parseInt(row.cells("Col").getValue());
            f.columnIndex = fixedLength ? null : colNo != null ? colNo - 1 : null;
            f.startPos = fixedLength ? parseInt(row.cells("Start").getValue()) : null;
            f.fieldLength = fixedLength ? parseInt(row.cells("Len").getValue()) : null;
            var typeValue = row.cells("Type").getValue();
            f.dataType = typeValue != null ? typeValue.toString() : EdiCodes.TypeString;
            var fmtValue = row.cells("Format").getValue();
            f.fieldFormat = blank(fmtValue != null ? fmtValue.toString() : null);
            f.isRequired = Boolean.TRUE.equals(row.cells("Required").getValue());
            var defValue = row.cells("Default").getValue();
            f.defaultValue = blank(defValue != null ? defValue.toString() : null);
            f.displayOrder = no;
            d.fields.add(f);
            no++;
        }

        return d;
    }

    private void testSettings() {
        var d = collect();
        var issues = session.edi.validate(d);

        if (issues.isEmpty()) {
            Ui.info(this, "設定に問題は見つかりませんでした。");
            return;
        }

        var text = issues.stream().map(i -> "[" + (i.isError ? "エラー" : "注意") + "] " + i.target + " : " + i.message)
                .collect(Collectors.joining("\n"));
        if (issues.stream().anyMatch(i -> i.isError)) Ui.warn(this, text, "設定の検証");
        else Ui.info(this, text, "設定の検証");
    }

    void save() {
        var d = collect();
        var issues = session.edi.validate(d);

        var errors = issues.stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty()) {
            Ui.warn(this, errors.stream().map(e -> "[" + e.target + "] " + e.message).collect(Collectors.joining("\n")),
                    "入力を確認してください");
            return;
        }

        var warnings = issues.stream().filter(i -> !i.isError).toList();
        if (!warnings.isEmpty()
                && !Ui.confirm(this, warnings.stream().map(w -> "[" + w.target + "] " + w.message).collect(Collectors.joining("\n"))
                        + "\n\nこの内容で保存しますか?")) {
            return;
        }

        try {
            Ui.busy(this, () -> session.edi.saveInterface(session.currentUser(), d, isNew));
        } catch (Exception ex) {
            Ui.showException(this, ex);
            return;
        }

        setDialogResult(DialogResult.OK);
    }

    /*================================================================
     * ヘルパー
     *==============================================================*/

    private static String blank(String s) {
        return NetParse.isBlank(s) ? null : NetParse.trim(s);
    }

    private static Integer parseInt(Object value) {
        if (value == null) return null;
        try {
            return Integer.parseInt(NetParse.trim(value.toString()));
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
