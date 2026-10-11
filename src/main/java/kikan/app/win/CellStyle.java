package kikan.app.win;

import java.awt.Color;
import java.awt.Font;
import java.awt.Insets;

/**
 * 表のセルの見た目 (C# の DataGridViewCellStyle)。
 * 指定の無い項目 (null) は、優先順位の低い書式 (行 → 交互行 → 列 → 表全体) から引き継ぐ。
 *
 * <pre>
 * C#: _grid.Rows[i].Cells["Status"].Style.ForeColor = Ui.Danger;
 * Java: grid.rows.get(i).cells("Status").style().foreColor = Ui.Danger;
 * </pre>
 */
public final class CellStyle {

    /** 文字の寄せ (C# の DataGridViewContentAlignment の横方向)。 */
    public enum Align { LEFT, CENTER, RIGHT }

    public Color foreColor;
    public Color backColor;
    public Font font;
    public Align alignment;
    /** 書式 ("#,##0;△#,##0" / "N0" / "yyyy/MM/dd" など C# と同じ文字列)。 */
    public String format;
    public Color selectionBackColor;
    public Color selectionForeColor;
    public Insets padding;
    /** 折り返して表示するか (C# の WrapMode = True)。 */
    public Boolean wrap;

    public CellStyle() { }

    public CellStyle foreColor(Color c) { foreColor = c; return this; }
    public CellStyle backColor(Color c) { backColor = c; return this; }
    public CellStyle font(Font f) { font = f; return this; }
    public CellStyle alignment(Align a) { alignment = a; return this; }
    public CellStyle format(String f) { format = f; return this; }

    /** C# の Padding = new Padding(left, top, right, bottom)。 */
    public CellStyle padding(int left, int top, int right, int bottom) {
        padding = new Insets(top, left, bottom, right);
        return this;
    }

    /** 上から順に、最初に値のある項目を採る。 */
    static CellStyle merge(CellStyle... styles) {
        var r = new CellStyle();
        for (var s : styles) {
            if (s == null) continue;
            if (r.foreColor == null) r.foreColor = s.foreColor;
            if (r.backColor == null) r.backColor = s.backColor;
            if (r.font == null) r.font = s.font;
            if (r.alignment == null) r.alignment = s.alignment;
            if (r.format == null) r.format = s.format;
            if (r.selectionBackColor == null) r.selectionBackColor = s.selectionBackColor;
            if (r.selectionForeColor == null) r.selectionForeColor = s.selectionForeColor;
            if (r.padding == null) r.padding = s.padding;
            if (r.wrap == null) r.wrap = s.wrap;
        }
        return r;
    }
}
