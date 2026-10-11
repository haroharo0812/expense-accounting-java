package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** 帳票 1 種類ぶんのレイアウト。 */
public final class ReportLayout {
    public int layoutId;
    public String reportKey = "";
    public String layoutName = "既定";
    public Integer ownerUserId;

    /** 表題。空なら帳票の既定の名前を使う。 */
    public String title;

    /*--- 用紙 ---*/
    public String paperSize = "A4";
    public String orientation = "PORTRAIT";
    public int marginTopMm = 15;
    public int marginBottomMm = 15;
    public int marginLeftMm = 12;
    public int marginRightMm = 12;
    public BigDecimal fontSize = new BigDecimal("9");

    /*--- 見出しと脚注 ---*/
    public String headerText;
    public String footerText;
    public boolean showCompanyName = true;
    public boolean showPrintedAt = true;
    public boolean showPageNo = true;
    public boolean repeatHeader = true;
    public boolean zebraStripe;
    public boolean gridLines = true;
    public boolean showTotalRow = true;

    public boolean isDefault;
    public LocalDateTime updatedAt;

    public List<ReportLayoutColumn> columns = new ArrayList<>();

    public boolean isCommon() { return ownerUserId == null; }
    public boolean isLandscape() { return "LANDSCAPE".equals(orientation); }

    /** 実際に出す列。表示するものだけを、並び順で返す。 */
    public List<ReportLayoutColumn> visibleColumns() {
        return columns.stream().filter(c -> c.isVisible)
            .sorted(Comparator.comparingInt((ReportLayoutColumn c) -> c.displayOrder).thenComparing(c -> c.columnKey))
            .collect(Collectors.toCollection(ArrayList::new));
    }

    /** 用紙の内側 (余白を除いた) 幅。ミリ。 */
    public double bodyWidthMm() {
        var paper = PaperSize.find(paperSize);
        var width = isLandscape() ? paper.heightMm : paper.widthMm;
        return Math.max(10, width - marginLeftMm - marginRightMm);
    }

    /** 用紙の内側の高さ。ミリ。 */
    public double bodyHeightMm() {
        var paper = PaperSize.find(paperSize);
        var height = isLandscape() ? paper.widthMm : paper.heightMm;
        return Math.max(10, height - marginTopMm - marginBottomMm);
    }

    /** 出す列の幅の合計。用紙に収まるかの判定に使う。 */
    public double totalWidthMm() {
        double sum = 0;
        for (var c : visibleColumns()) sum += c.widthMm.doubleValue();
        return sum;
    }

    /** 列の幅が用紙に収まらないときに true。 */
    public boolean overflows() { return totalWidthMm() > bodyWidthMm() + 0.5; }

    @Override
    public ReportLayout clone() {
        var c = new ReportLayout();
        c.layoutId = layoutId;
        c.reportKey = reportKey;
        c.layoutName = layoutName;
        c.ownerUserId = ownerUserId;
        c.title = title;
        c.paperSize = paperSize;
        c.orientation = orientation;
        c.marginTopMm = marginTopMm;
        c.marginBottomMm = marginBottomMm;
        c.marginLeftMm = marginLeftMm;
        c.marginRightMm = marginRightMm;
        c.fontSize = fontSize;
        c.headerText = headerText;
        c.footerText = footerText;
        c.showCompanyName = showCompanyName;
        c.showPrintedAt = showPrintedAt;
        c.showPageNo = showPageNo;
        c.repeatHeader = repeatHeader;
        c.zebraStripe = zebraStripe;
        c.gridLines = gridLines;
        c.showTotalRow = showTotalRow;
        c.isDefault = isDefault;
        c.updatedAt = updatedAt;
        c.columns = columns.stream().map(ReportLayoutColumn::clone).collect(Collectors.toCollection(ArrayList::new));
        return c;
    }
}
