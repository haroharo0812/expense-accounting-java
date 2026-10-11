package kikan.core.models;

/*--------------------------------------------------------------------
 * 形式 (レイアウト)
 *------------------------------------------------------------------*/

/** 取込形式の項目 1 つ。 */
public final class EbField {
    public String formatCode = "";
    public int fieldNo;
    public String recordType = EbCodes.RecordData;
    public String fieldName = "";
    public String targetField = "";

    /** CSV : 0 起点の列位置。 */
    public Integer columnIndex;

    /** 固定長 : 1 起点の開始位置。 */
    public Integer startPos;
    public Integer fieldLength;

    public String dataType = EbCodes.TypeString;

    /** 日付の書式。空なら形式の既定を使う。 */
    public String fieldFormat;

    public boolean isRequired;
    public String defaultValue;
    public int displayOrder;

    public boolean isHeader() { return EbCodes.RecordHeader.equals(recordType); }

    /** 固定長での「次の桁」。位置の重なりを調べるのに使う。 */
    public int endPos() { return (startPos != null ? startPos : 0) + (fieldLength != null ? fieldLength : 0) - 1; }

    /** C# の MemberwiseClone() と同じく、全フィールドを写した複製を返す。 */
    @Override
    public EbField clone() {
        var c = new EbField();
        c.formatCode = formatCode;
        c.fieldNo = fieldNo;
        c.recordType = recordType;
        c.fieldName = fieldName;
        c.targetField = targetField;
        c.columnIndex = columnIndex;
        c.startPos = startPos;
        c.fieldLength = fieldLength;
        c.dataType = dataType;
        c.fieldFormat = fieldFormat;
        c.isRequired = isRequired;
        c.defaultValue = defaultValue;
        c.displayOrder = displayOrder;
        return c;
    }
}
