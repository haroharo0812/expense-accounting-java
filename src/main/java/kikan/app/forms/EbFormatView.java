package kikan.app.forms;

import kikan.app.Session;
import kikan.app.Ui;
import kikan.app.win.DataGridView;
import kikan.app.win.DialogResult;
import kikan.app.win.Dock;
import kikan.app.win.FlowPanel;
import kikan.app.win.WPanel;
import kikan.app.win.Win;
import kikan.core.models.EbCodes;
import kikan.core.models.EbField;
import kikan.core.models.EbFormat;

import javax.swing.JLabel;
import java.util.ArrayList;
import java.util.List;

/**
 * EB データ形式設定。
 *
 * 銀行ごとにファイルの並びが違うので、<b>位置と長さを画面から決められる</b>ようにする。
 * 既定として全銀 200 バイト固定長と、一般的な CSV の 2 つを入れてある。
 */
public final class EbFormatView extends ViewBase {
    final DataGridView formats = Ui.grid();
    private final JLabel summary = Ui.label("", Ui.FontBase, Ui.TextSub);

    private List<EbFormat> rows = new ArrayList<>();

    public EbFormatView(Session session) {
        super(session);

        var header = Ui.pageHeader("EB データ形式設定",
                "銀行ごとのファイルの並び (固定長の位置・CSV の列) と、日付や入払区分の読み方を決めます。"
                + "ここで決めた形で、EB 入金取込がファイルを読みます。");

        formats.columns.addRange(
                Ui.col("FormatCode", "形式コード", 120),
                Ui.col("FormatName", "形式名", 240),
                Ui.col("FileFormat", "ファイルの形", 100),
                Ui.col("Encoding", "文字コード", 110),
                Ui.col("Unit", "桁の数え方", 90),
                Ui.col("Fields", "項目数", 70, true),
                Ui.col("DateFormat", "日付の書式", 110),
                // 50 だと見出しが折り返して切れるので、2 文字が 1 行で入る幅にする
                Ui.col("IsDefault", "既定", 64),
                Ui.col("IsActive", "使用", 64),
                Ui.col("Description", "説明", 320));
        formats.onCellDoubleClick(e -> {
            if (e.rowIndex >= 0) edit(false);
        });

        var card = Ui.card();
        Win.dock(card, Dock.FILL);
        card.add(formats);

        add(card);
        add(buildBottom());
        add(header);
    }

    private WPanel buildBottom() {
        var panel = new WPanel().dock(Dock.BOTTOM).height(48).back(Ui.Surface).padding(0, 10, 0, 0);

        var addBtn = Ui.primaryButton("新規作成", 100);
        addBtn.addActionListener(e -> edit(true));

        var editBtn = Ui.normalButton("編集", 90);
        editBtn.addActionListener(e -> edit(false));

        var copy = Ui.normalButton("複製", 90);
        copy.addActionListener(e -> copy());

        var del = Ui.normalButton("削除", 90);
        del.addActionListener(e -> delete());

        var flow = new FlowPanel().dock(Dock.LEFT).wrap(false).back(Ui.Surface);
        flow.addAll(addBtn, editBtn, copy, del);

        var right = new WPanel().dock(Dock.RIGHT).width(520).back(Ui.Surface);
        Win.add(right, summary, 0, 16);

        panel.add(flow);
        panel.add(right);
        return panel;
    }

    @Override
    public void reloadData() {
        rows = Ui.busyResult(this, () -> session.ebImport.listFormats(false));

        formats.rows.clear();
        for (var f : rows) {
            Ui.addRow(formats,
                    f.formatCode, f.formatName,
                    EbCodes.fileFormatName(f.fileFormat), f.fileEncoding,
                    f.isFixedLength() ? EbCodes.lengthUnitName(f.lengthUnit) : "—",
                    f.fields.size(), f.dateFormat,
                    f.isDefault ? "○" : "", f.isActive ? "○" : "",
                    f.description);
        }

        var def = rows.stream().filter(f -> f.isDefault).findFirst().orElse(null);
        summary.setText(rows.size() + " 形式　既定 : " + (def != null ? def.formatName : "(未設定)"));
    }

    private EbFormat selected() {
        var row = formats.getCurrentRow();
        return row != null && row.index() >= 0 && row.index() < rows.size() ? rows.get(row.index()) : null;
    }

    private void edit(boolean isNew) {
        EbFormat format;

        if (isNew) {
            format = new EbFormat();
            format.formatName = "新しい形式";
            format.fields = new ArrayList<>(List.of(
                    field(EbCodes.RecordData, "勘定日", EbCodes.ValueDate, EbCodes.TypeDate, 0, 1, 8, 10),
                    field(EbCodes.RecordData, "取引金額", EbCodes.Amount, EbCodes.TypeAmount, 1, 9, 12, 20),
                    field(EbCodes.RecordData, "振込依頼人名", EbCodes.PayerName, EbCodes.TypeKana, 2, 21, 48, 30)));
        } else {
            var sel = selected();
            if (sel == null) {
                Ui.warn(this, "形式を選んでください。");
                return;
            }

            format = sel.clone();
        }

        var form = new EbFormatEditForm(session, format, isNew);
        if (form.showDialog(this) != DialogResult.OK) return;

        reloadData();
    }

    private static EbField field(String recordType, String name, String target, String dataType,
                                 int column, int start, int length, int order) {
        var f = new EbField();
        f.recordType = recordType;
        f.fieldName = name;
        f.targetField = target;
        f.dataType = dataType;
        f.columnIndex = column;
        f.startPos = start;
        f.fieldLength = length;
        f.displayOrder = order;
        return f;
    }

    private void copy() {
        var sel = selected();
        if (sel == null) {
            Ui.warn(this, "形式を選んでください。");
            return;
        }

        var c = sel.clone();
        c.formatCode = "";
        c.formatName = sel.formatName + " の写し";
        c.isDefault = false;

        var form = new EbFormatEditForm(session, c, true);
        if (form.showDialog(this) != DialogResult.OK) return;

        reloadData();
    }

    private void delete() {
        var sel = selected();
        if (sel == null) {
            Ui.warn(this, "形式を選んでください。");
            return;
        }

        if (!Ui.confirm(this, sel.formatName + " を削除します。よろしいですか?")) return;

        try {
            Ui.busy(this, () -> session.ebImport.deleteFormat(session.currentUser(), sel.formatCode));
            reloadData();
        } catch (Exception ex) {
            Ui.showException(this, ex);
        }
    }
}
