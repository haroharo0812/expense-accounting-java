package kikan.core.models;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** いま見えている負荷の全体。 */
public final class DbLoadResult {
    public String databaseName = "";
    public List<TableLoad> tables = new ArrayList<>();
    public List<FeatureLoad> features = new ArrayList<>();

    /** 読み書きの回数がいつから積み上がっているか。 */
    public LocalDateTime statsSinceAt;

    /** 読み書きの回数を読めたか。権限が足りなければ false。 */
    public boolean statsAvailable;

    /** 読めなかったときの理由。画面にそのまま出す。 */
    public String statsNote;

    /** AUTO_CLOSE が有効か。有効だと読み書きの回数がすぐ消える。 */
    public boolean autoClose;

    /** 断片化を調べたか (調べると少し時間がかかるため任意)。 */
    public boolean fragmentChecked;

    public int tableCount() { return tables.size(); }
    public long totalRows() { return tables.stream().mapToLong(t -> t.rowCount).sum(); }
    public long totalKb() { return tables.stream().mapToLong(t -> t.totalKb).sum(); }
    public long totalReads() { return tables.stream().mapToLong(t -> t.reads).sum(); }
    public long totalWrites() { return tables.stream().mapToLong(t -> t.writes).sum(); }
}
