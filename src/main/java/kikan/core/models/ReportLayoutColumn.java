package kikan.core.models;

import java.math.BigDecimal;

/** 帳票の列 1 つぶんの設定。 */
public final class ReportLayoutColumn {
    public String columnKey = "";

    /** 見出し。空なら帳票の定義にある既定の見出しを使う。 */
    public String caption;

    public int displayOrder;
    public BigDecimal widthMm = new BigDecimal("25");
    public String align = ColumnAligns.Left;
    public String valueFormat = ValueFormats.Text;
    public boolean isVisible = true;

    /** 合計行で足し上げる列か。 */
    public boolean isTotal;

    public String effectiveCaption() { return caption == null || caption.isBlank() ? columnKey : caption; }

    /** C# の MemberwiseClone() と同じく、全フィールドを写した複製を返す。 */
    @Override
    public ReportLayoutColumn clone() {
        var c = new ReportLayoutColumn();
        c.columnKey = columnKey;
        c.caption = caption;
        c.displayOrder = displayOrder;
        c.widthMm = widthMm;
        c.align = align;
        c.valueFormat = valueFormat;
        c.isVisible = isVisible;
        c.isTotal = isTotal;
        return c;
    }
}
