package kikan.core.models;

/** 明細レベルのエラー。 */
public final class EdiError {
    public int ediErrorId;
    public int fileLogId;
    public int lineNo;
    public String fieldName;
    public String rawValue;
    public String message = "";

    @Override
    public String toString() {
        return lineNo + " 行目" + (fieldName == null ? "" : " [" + fieldName + "]") + " : " + message;
    }
}
