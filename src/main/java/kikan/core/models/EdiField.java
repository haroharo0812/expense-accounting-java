package kikan.core.models;

/** ファイルレイアウトの 1 項目。 */
public final class EdiField {
    public String interfaceCode = "";
    public int fieldNo;
    public String fieldName = "";
    public String targetField = "";

    /** CSV / TSV での列位置 (0 起点)。 */
    public Integer columnIndex;

    /** 固定長での開始位置 (1 起点の文字数)。 */
    public Integer startPos;

    /** 固定長での文字数。 */
    public Integer fieldLength;

    public String dataType = EdiCodes.TypeString;
    public String fieldFormat;
    public boolean isRequired;
    public String defaultValue;
    public int displayOrder;

    public String positionText() {
        if (columnIndex != null) return (columnIndex + 1) + " 列目";
        return startPos != null && fieldLength != null ? startPos + " 文字目から " + fieldLength + " 文字" : "";
    }

    @Override
    public String toString() { return fieldName + " → " + targetField; }
}
