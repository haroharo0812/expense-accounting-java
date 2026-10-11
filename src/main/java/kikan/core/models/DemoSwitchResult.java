package kikan.core.models;

import java.util.ArrayList;
import java.util.List;
import kikan.core.Fmt;

/** 切替を実行した結果。 */
public final class DemoSwitchResult {
    public String mode = "";
    public String constTypeName;
    public int deletedRows;
    public int insertedRows;
    public List<DemoTableCount> deleted = new ArrayList<>();
    public List<String> created = new ArrayList<>();
    public List<String> warnings = new ArrayList<>();

    public String summary() {
        return "削除 " + Fmt.n0(deletedRows) + " 行 / 投入 " + Fmt.n0(insertedRows) + " 行";
    }
}
