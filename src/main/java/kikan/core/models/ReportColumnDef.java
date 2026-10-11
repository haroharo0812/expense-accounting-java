package kikan.core.models;

import java.math.BigDecimal;

/*--------------------------------------------------------------------
 * 帳票
 *------------------------------------------------------------------*/

/** 帳票の列 1 つぶんの既定値。 */
public class ReportColumnDef {
    public String key = "";
    public String caption = "";
    public BigDecimal widthMm = new BigDecimal("25");
    public String align = ColumnAligns.Left;
    public String valueFormat = ValueFormats.Text;
    public boolean isTotal;

    /** 既定で隠しておく列。出したければ設定画面で出せる。 */
    public boolean hiddenByDefault;
}
