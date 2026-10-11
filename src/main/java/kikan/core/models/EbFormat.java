package kikan.core.models;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;

/** 銀行 1 つぶんの取込形式。 */
public final class EbFormat {
    public String formatCode = "";
    public String formatName = "";
    public String description;

    public String fileFormat = EbCodes.FormatFixed;
    public String fileEncoding = "SHIFT_JIS";
    public String delimiter;
    public String quoteChar;
    public String lengthUnit = EbCodes.UnitByte;
    public boolean hasHeaderLine;
    public int skipLines;
    public int skipFooterLines;

    /*--- 行の見分け方 ---*/
    public Integer recordTypePos;
    public Integer recordTypeLen;
    public String dataRecordValue;
    public String headerRecordValue;

    /*--- 値の読み方 ---*/
    public String dateFormat = "yyMMdd";
    public int centuryPivot = 80;
    public String depositValue = "1";
    public String withdrawValue = "2";

    public String depositAccountCode;

    public boolean isDefault;
    public boolean isActive = true;

    public List<EbField> fields = new ArrayList<>();

    public boolean isFixedLength() { return EbCodes.FormatFixed.equals(fileFormat); }
    public boolean isByteLength() { return EbCodes.UnitByte.equals(lengthUnit); }

    public String effectiveDelimiter() {
        return delimiter != null && !delimiter.isEmpty() ? delimiter
            : EbCodes.FormatTsv.equals(fileFormat) ? "\t" : ",";
    }

    public char effectiveQuote() {
        return quoteChar == null || quoteChar.isEmpty() ? '"' : quoteChar.charAt(0);
    }

    /** レコード区分で行を見分けるか。空なら全部の行を明細とみなす。 */
    public boolean usesRecordType() {
        return recordTypePos != null && recordTypePos > 0
            && recordTypeLen != null && recordTypeLen > 0
            && dataRecordValue != null && !dataRecordValue.isEmpty();
    }

    public List<EbField> dataFields() {
        return fields.stream().filter(f -> !f.isHeader())
            .sorted(Comparator.comparingInt((EbField f) -> f.displayOrder).thenComparingInt(f -> f.fieldNo))
            .collect(Collectors.toCollection(ArrayList::new));
    }

    public List<EbField> headerFields() {
        return fields.stream().filter(EbField::isHeader)
            .sorted(Comparator.comparingInt((EbField f) -> f.displayOrder).thenComparingInt(f -> f.fieldNo))
            .collect(Collectors.toCollection(ArrayList::new));
    }

    @Override
    public EbFormat clone() {
        var c = new EbFormat();
        c.formatCode = formatCode;
        c.formatName = formatName;
        c.description = description;
        c.fileFormat = fileFormat;
        c.fileEncoding = fileEncoding;
        c.delimiter = delimiter;
        c.quoteChar = quoteChar;
        c.lengthUnit = lengthUnit;
        c.hasHeaderLine = hasHeaderLine;
        c.skipLines = skipLines;
        c.skipFooterLines = skipFooterLines;
        c.recordTypePos = recordTypePos;
        c.recordTypeLen = recordTypeLen;
        c.dataRecordValue = dataRecordValue;
        c.headerRecordValue = headerRecordValue;
        c.dateFormat = dateFormat;
        c.centuryPivot = centuryPivot;
        c.depositValue = depositValue;
        c.withdrawValue = withdrawValue;
        c.depositAccountCode = depositAccountCode;
        c.isDefault = isDefault;
        c.isActive = isActive;
        c.fields = fields.stream().map(EbField::clone).collect(Collectors.toCollection(ArrayList::new));
        return c;
    }
}
