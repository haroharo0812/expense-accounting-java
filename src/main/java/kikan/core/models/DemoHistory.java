package kikan.core.models;

import java.time.LocalDateTime;
import kikan.core.Fmt;

/** 切替の記録 1 件。 */
public final class DemoHistory {
    public int historyId;
    public LocalDateTime appliedAt;
    public String action = "";
    public String mode = "";
    public String constTypeCode;
    public String constTypeName;
    public int deletedRows;
    public int insertedRows;
    public String detail;
    public String note;
    public String appliedByName;

    public String actionName() { return Codes.DemoActionClear.equals(action) ? "削除" : "投入"; }
    public String modeName() { return Codes.demoModeName(mode); }

    @Override
    public String toString() { return Fmt.d(appliedAt, "yyyy-MM-dd HH:mm") + " " + actionName() + " " + modeName(); }
}
