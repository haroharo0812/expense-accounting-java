package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbException;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.DbGrowthResult;
import kikan.core.models.DbGrowthRow;
import kikan.core.models.DbLoadResult;
import kikan.core.models.DbSnapshot;
import kikan.core.models.DbSnapshotTable;
import kikan.core.models.DbStatCodes;
import kikan.core.models.FeatureLoad;
import kikan.core.models.TableCatalog;
import kikan.core.models.TableLoad;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * データベースの負荷と使用状況。
 *
 * 見るもの
 *   ・テーブルごとの行数と大きさ  … sys.tables / sys.partitions / sys.allocation_units
 *   ・テーブルごとの読み書き回数  … sys.dm_db_index_usage_stats
 *   ・索引の断片化                … sys.dm_db_index_physical_stats (任意)
 *   ・ファイルの大きさと空き      … sys.database_files
 *
 * 画面には<b>機能名</b>で出す。テーブル名を並べても、
 * どの業務が重いのかが読み取れないため。対応は TableCatalog が持つ。
 *
 * 読み書きの回数は<b>データベースが開いてからの累計</b>であって、
 * 導入してからの累計ではない。AUTO_CLOSE が有効だと、
 * 最後の接続が切れた時点で 0 に戻る。
 * だから「記録を取って差を見る」形にしてある (t_db_snapshot)。
 */
public final class DbStatService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;

    public DbStatService(Database db, AuditService audit, MasterService master) {
        this.db = db;
        this.audit = audit;
        this.master = master;
    }

    /*================================================================
     * 設定
     *==============================================================*/

    private int configInt(String key, int fallback) {
        var value = master.getConfig(key);
        if (value == null) return fallback;
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    public int warnRows() { return configInt("DBSTAT_WARN_ROWS", 1_000_000); }
    public int warnKb() { return configInt("DBSTAT_WARN_KB", 512_000); }
    public int warnFragment() { return configInt("DBSTAT_WARN_FRAG", 30); }
    public int fragmentMinPages() { return configInt("DBSTAT_FRAG_MIN_PAGES", 64); }
    public int keepMonths() { return configInt("DBSTAT_KEEP_MONTHS", 24); }

    /*================================================================
     * いまの負荷
     *==============================================================*/

    private static final String SizeSql = """

            SELECT t.name AS TableName,
                   SUM(CASE WHEN p.index_id IN (0, 1) THEN p.rows ELSE 0 END)        AS RowCnt,
                   SUM(CASE WHEN p.index_id IN (0, 1) THEN a.used_pages ELSE 0 END)  AS DataPages,
                   SUM(CASE WHEN p.index_id NOT IN (0, 1) THEN a.used_pages ELSE 0 END) AS IndexPages,
                   SUM(a.total_pages)                                                AS TotalPages,
                   COUNT(DISTINCT CASE WHEN i.index_id > 0 THEN i.index_id END)      AS IndexCount
              FROM sys.tables t
              JOIN sys.indexes i      ON i.object_id = t.object_id
              JOIN sys.partitions p   ON p.object_id = i.object_id AND p.index_id = i.index_id
              JOIN sys.allocation_units a ON a.container_id = p.partition_id
             WHERE t.is_ms_shipped = 0
             GROUP BY t.name;""";

    private static final String UsageSql = """

            SELECT OBJECT_NAME(s.object_id) AS TableName,
                   SUM(CAST(s.user_seeks AS bigint) + s.user_scans + s.user_lookups) AS Reads,
                   SUM(CAST(s.user_updates AS bigint))                               AS Writes,
                   MAX(x.LastAt)                                                     AS LastAccessAt
              FROM sys.dm_db_index_usage_stats s
             CROSS APPLY (SELECT MAX(v) AS LastAt FROM (VALUES
                    (s.last_user_seek), (s.last_user_scan), (s.last_user_lookup), (s.last_user_update)) AS t(v)) x
             WHERE s.database_id = DB_ID()
             GROUP BY s.object_id;""";

    private record Usage(String name, long reads, long writes, LocalDateTime last) { }

    public DbLoadResult load() {
        return load(false);
    }

    /**
     * いまの負荷を読む。
     *
     * @param withFragment 索引の断片化も調べるか。調べるとページを数えるぶん時間がかかるので、
     *                     画面からは明示的に指定させる。
     */
    public DbLoadResult load(boolean withFragment) {
        var result = new DbLoadResult();
        var name = db.queryFirst("SELECT DB_NAME() AS Name;", r -> r.getString("Name"));
        result.databaseName = name != null ? name : "";
        result.fragmentChecked = withFragment;

        /*--- 1. 大きさ ---*/
        var tables = db.query(SizeSql, r -> {
            var t = new TableLoad();
            t.tableName = r.getString("TableName");
            t.rowCount = r.getLong("RowCnt");
            t.dataKb = r.getLong("DataPages") * 8;
            t.indexKb = r.getLong("IndexPages") * 8;
            t.totalKb = r.getLong("TotalPages") * 8;
            t.indexCount = r.getInt("IndexCount");
            return t;
        });

        /*--- 2. 読み書き。権限が無ければここで諦める ---*/
        var usage = new TreeMap<String, Usage>(String.CASE_INSENSITIVE_ORDER);
        try {
            for (var row : db.query(UsageSql, r -> new Usage(
                    r.getStringOrNull("TableName") != null ? r.getStringOrNull("TableName") : "",
                    r.getLong("Reads"),
                    r.getLong("Writes"),
                    r.getDateTimeOrNull("LastAccessAt")))) {
                if (!row.name().isEmpty()) usage.put(row.name(), row);
            }

            result.statsAvailable = true;
        } catch (DbException ex) {
            /* VIEW DATABASE STATE が無いと読めない。
               大きさは読めているので、そこだけ出して理由を添える */
            result.statsAvailable = false;
            result.statsNote = "読み書きの回数を読めませんでした。"
                    + "データベースに対する VIEW DATABASE STATE の権限が要ります。"
                    + " (" + ex.getMessage() + ")";
        }

        /*--- 3. いつからの数字か ---*/
        result.statsSinceAt = statsSince();
        result.autoClose = isAutoClose();

        if (result.statsAvailable && result.autoClose && result.statsNote == null) {
            result.statsNote = "このデータベースは AUTO_CLOSE が有効です。"
                    + "最後の接続が切れると読み書きの回数は 0 に戻るため、"
                    + "長い期間の傾向は「使用状況の記録」で見てください。";
        }

        /*--- 4. 断片化 (任意) ---*/
        Map<String, BigDecimal> fragment = withFragment ? fragmentation() : new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

        /*--- 5. 機能を結びつける ---*/
        var features = featureNames();

        for (var t : tables) {
            var u = usage.get(t.tableName);
            if (u != null) {
                t.reads = u.reads();
                t.writes = u.writes();
                t.lastAccessAt = u.last();
            }

            var f = fragment.get(t.tableName);
            if (f != null) t.maxFragmentPercent = f;

            var info = TableCatalog.find(t.tableName);
            t.featureKey = info != null ? info.featureKey : "";
            t.role = info != null ? info.role : "";

            if (info == null) {
                /* 一覧に載っていないテーブル。スキーマを足して対応を書き忘れると
                   ここに出る。隠さずに、そうと分かる形で出す */
                t.featureName = "(未分類)";
                t.categoryName = "未分類";
            } else if (features.containsKey(info.featureKey)) {
                var f2 = features.get(info.featureKey);
                t.featureName = f2.name();
                t.categoryName = f2.category();
            } else {
                var common = TableCatalog.findCommon(info.featureKey);
                t.featureName = common != null ? common.name : info.featureKey;
                t.categoryName = common != null ? common.category : "その他";
            }
        }

        result.tables = new ArrayList<>(tables.stream()
                .sorted(Comparator.comparingLong((TableLoad t) -> t.totalKb).reversed()).toList());
        result.features = summarize(result.tables);
        return result;
    }

    /** 機能ごとにまとめる。 */
    public static List<FeatureLoad> summarize(List<TableLoad> tables) {
        var groups = tables.stream().collect(Collectors.groupingBy(t -> t.featureKey, LinkedHashMap::new, Collectors.toList()));
        var list = new ArrayList<FeatureLoad>();
        for (var e : groups.entrySet()) {
            var g = e.getValue();
            var f = new FeatureLoad();
            f.featureKey = e.getKey();
            f.featureName = g.get(0).featureName;
            f.categoryName = g.get(0).categoryName;
            f.tableCount = g.size();
            f.rowCount = g.stream().mapToLong(t -> t.rowCount).sum();
            f.totalKb = g.stream().mapToLong(t -> t.totalKb).sum();
            f.reads = g.stream().mapToLong(t -> t.reads).sum();
            f.writes = g.stream().mapToLong(t -> t.writes).sum();
            list.add(f);
        }
        list.sort(Comparator.comparingLong((FeatureLoad f) -> f.totalKb).reversed());
        return list;
    }

    /**
     * 読み書きの回数がいつから積み上がっているか。
     *
     * AUTO_CLOSE が無効なら SQL Server の起動時刻。
     * 有効なら最後にデータベースが開いた時刻に近いが、それを直接示す値は無い。
     * そのため<b>どちらであっても起動時刻を返し、画面で AUTO_CLOSE の注記を添える</b>。
     */
    private LocalDateTime statsSince() {
        try {
            return db.queryFirst(
                    "SELECT sqlserver_start_time AS StartedAt FROM sys.dm_os_sys_info;",
                    r -> r.getDateTimeOrNull("StartedAt"));
        } catch (DbException ex) {
            // VIEW SERVER STATE が無い。分からないものは分からないままにする
            return null;
        }
    }

    private boolean isAutoClose() {
        try {
            var v = db.queryFirst(
                    "SELECT is_auto_close_on AS AutoClose FROM sys.databases WHERE database_id = DB_ID();",
                    r -> r.getBool("AutoClose"));
            return v != null && v;
        } catch (DbException ex) {
            return false;
        }
    }

    private record Frag(String name, BigDecimal frag) { }

    /** テーブルごとの、いちばん断片化している索引の率。 */
    private Map<String, BigDecimal> fragmentation() {
        var map = new TreeMap<String, BigDecimal>(String.CASE_INSENSITIVE_ORDER);
        try {
            for (var row : db.query("""

                    SELECT OBJECT_NAME(ps.object_id) AS TableName,
                           MAX(ps.avg_fragmentation_in_percent) AS Frag
                      FROM sys.dm_db_index_physical_stats(DB_ID(), NULL, NULL, NULL, 'LIMITED') ps
                     WHERE ps.page_count >= @MinPages
                       AND ps.index_id > 0
                     GROUP BY ps.object_id;""",
                    r -> new Frag(r.getStringOrNull("TableName") != null ? r.getStringOrNull("TableName") : "",
                            r.getDecimal("Frag")),
                    p("@MinPages", fragmentMinPages()))) {
                if (!row.name().isEmpty()) map.put(row.name(), Dec.round(row.frag(), 1));
            }
        } catch (DbException ex) {
            // 権限が無ければ空のまま。画面には「—」が出る
        }
        return map;
    }

    private record FeatureName(String name, String category) { }

    private Map<String, FeatureName> featureNames() {
        var map = new LinkedHashMap<String, FeatureName>();
        for (var x : db.query("SELECT FeatureKey, FeatureName, CategoryName FROM dbo.m_feature;",
                r -> new String[] {r.getString("FeatureKey"), r.getString("FeatureName"), r.getString("CategoryName")})) {
            if (map.putIfAbsent(x[0], new FeatureName(x[1], x[2])) != null)
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + x[0]);
        }
        return map;
    }

    /*================================================================
     * ファイル
     *==============================================================*/

    public static final class DbFile {
        public String name = "";
        public String typeDesc = "";
        public long sizeKb;
        public long usedKb;
        public long maxSizeKb;
        public boolean unlimited() { return maxSizeKb < 0; }
        public long freeKb() { return Math.max(0, sizeKb - usedKb); }
        public String physicalName = "";
    }

    public List<DbFile> files() {
        return db.query("""

                SELECT name, type_desc, physical_name,
                       CAST(size AS bigint) * 8                                AS SizeKb,
                       CAST(FILEPROPERTY(name, 'SpaceUsed') AS bigint) * 8      AS UsedKb,
                       CASE WHEN max_size < 0 THEN max_size
                            ELSE CAST(max_size AS bigint) * 8 END               AS MaxSizeKb
                  FROM sys.database_files
                 ORDER BY type_desc, name;""",
                r -> {
                    var f = new DbFile();
                    f.name = r.getString("name");
                    f.typeDesc = r.getString("type_desc");
                    f.physicalName = r.getString("physical_name");
                    f.sizeKb = r.getLong("SizeKb");
                    f.usedKb = r.getLong("UsedKb");
                    f.maxSizeKb = r.getLong("MaxSizeKb");
                    return f;
                });
    }

    /*================================================================
     * 記録を取る
     *==============================================================*/

    public DbSnapshot take(User actor) {
        return take(actor, null, DbStatCodes.TakenManual);
    }

    public DbSnapshot take(User actor, String note) {
        return take(actor, note, DbStatCodes.TakenManual);
    }

    /**
     * いまの使用状況を記録する。
     * 読み書きの回数もそのまま残すので、2 つの記録の差で期間中の量が分かる。
     */
    public DbSnapshot take(User actor, String note, String takenBy) {
        requireAdmin(actor);

        var load = load(false);
        var files = files();

        var snapshot = new DbSnapshot();
        snapshot.takenAt = LocalDateTime.now();
        snapshot.databaseName = load.databaseName;
        snapshot.takenBy = takenBy;
        snapshot.dataSizeKb = files.stream().filter(f -> f.typeDesc.equals("ROWS")).mapToLong(f -> f.sizeKb).sum();
        snapshot.dataUsedKb = files.stream().filter(f -> f.typeDesc.equals("ROWS")).mapToLong(f -> f.usedKb).sum();
        snapshot.logSizeKb = files.stream().filter(f -> f.typeDesc.equals("LOG")).mapToLong(f -> f.sizeKb).sum();
        snapshot.logUsedKb = files.stream().filter(f -> f.typeDesc.equals("LOG")).mapToLong(f -> f.usedKb).sum();
        snapshot.dataFileCount = (int) files.stream().filter(f -> f.typeDesc.equals("ROWS")).count();
        snapshot.tableCount = load.tableCount();
        snapshot.totalRows = load.totalRows();
        snapshot.totalKb = load.totalKb();
        snapshot.totalReads = load.totalReads();
        snapshot.totalWrites = load.totalWrites();
        snapshot.statsSinceAt = load.statsSinceAt;
        snapshot.statsAvailable = load.statsAvailable;
        snapshot.note = cut(note, 200);
        snapshot.takenByUserId = actor.userId;

        int id = db.inTransaction((DbTx tx) -> {
            var no = NumberGenerator.nextByPrefix(tx, "DBS", LocalDate.now());

            var snapshotId = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_db_snapshot
                     (SnapshotNo, TakenAt, DatabaseName, TakenBy,
                      DataSizeKb, DataUsedKb, LogSizeKb, LogUsedKb, DataFileCount,
                      TableCount, TotalRows, TotalKb,
                      TotalReads, TotalWrites, StatsSinceAt, StatsAvailable, Note, TakenByUserId)
                    OUTPUT INSERTED.SnapshotId
                    VALUES (@No, @At, @Db, @By,
                            @Dsz, @Dus, @Lsz, @Lus, @Dfc,
                            @Tc, @Tr, @Tk,
                            @Rd, @Wr, @Since, @Sa, @Note, @User);""",
                    p("@No", no), p("@At", snapshot.takenAt), p("@Db", snapshot.databaseName),
                    p("@By", snapshot.takenBy),
                    p("@Dsz", snapshot.dataSizeKb), p("@Dus", snapshot.dataUsedKb),
                    p("@Lsz", snapshot.logSizeKb), p("@Lus", snapshot.logUsedKb),
                    p("@Dfc", snapshot.dataFileCount),
                    p("@Tc", snapshot.tableCount), p("@Tr", snapshot.totalRows), p("@Tk", snapshot.totalKb),
                    p("@Rd", snapshot.totalReads), p("@Wr", snapshot.totalWrites),
                    p("@Since", snapshot.statsSinceAt), p("@Sa", snapshot.statsAvailable),
                    p("@Note", snapshot.note), p("@User", actor.userId)));

            snapshot.snapshotNo = no;

            for (var t : load.tables) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_db_snapshot_table
                         (SnapshotId, TableName, RowCnt, DataKb, IndexKb, TotalKb, Reads, Writes, LastAccessAt)
                        VALUES (@Id, @Table, @Rows, @Data, @Index, @Total, @Reads, @Writes, @Last);""",
                        p("@Id", snapshotId), p("@Table", t.tableName), p("@Rows", t.rowCount),
                        p("@Data", t.dataKb), p("@Index", t.indexKb), p("@Total", t.totalKb),
                        p("@Reads", t.reads), p("@Writes", t.writes), p("@Last", t.lastAccessAt));
            }

            return snapshotId;
        });

        snapshot.snapshotId = id;

        audit.log(actor, "DBSTAT_TAKE", "t_db_snapshot", Integer.toString(id),
                snapshot.snapshotNo + " / " + snapshot.tableCount + " 表 / " + Fmt.n0(snapshot.totalRows) + " 行");

        purge();
        return snapshot;
    }

    /** 古い記録を落とす。0 なら何もしない。 */
    private void purge() {
        var months = keepMonths();
        if (months <= 0) return;

        db.execute("DELETE FROM dbo.t_db_snapshot WHERE TakenAt < DATEADD(MONTH, -@M, SYSDATETIME());",
                p("@M", months));
    }

    /*================================================================
     * 記録を読む
     *==============================================================*/

    private static final String SnapshotSelect = """

            SELECT s.SnapshotId, s.SnapshotNo, s.TakenAt, s.DatabaseName, s.TakenBy,
                   s.DataSizeKb, s.DataUsedKb, s.LogSizeKb, s.LogUsedKb, s.DataFileCount,
                   s.TableCount, s.TotalRows, s.TotalKb,
                   s.TotalReads, s.TotalWrites, s.StatsSinceAt, s.StatsAvailable,
                   s.Note, s.TakenByUserId, u.UserName AS TakenByUserName
              FROM dbo.t_db_snapshot s
              LEFT JOIN dbo.m_user u ON u.UserId = s.TakenByUserId\s""";

    private static DbSnapshot mapSnapshot(Row r) throws SQLException {
        var s = new DbSnapshot();
        s.snapshotId = r.getInt("SnapshotId");
        s.snapshotNo = r.getString("SnapshotNo");
        s.takenAt = r.getDateTime("TakenAt");
        s.databaseName = r.getString("DatabaseName");
        s.takenBy = r.getString("TakenBy");
        s.dataSizeKb = r.getLong("DataSizeKb");
        s.dataUsedKb = r.getLong("DataUsedKb");
        s.logSizeKb = r.getLong("LogSizeKb");
        s.logUsedKb = r.getLong("LogUsedKb");
        s.dataFileCount = r.getInt("DataFileCount");
        s.tableCount = r.getInt("TableCount");
        s.totalRows = r.getLong("TotalRows");
        s.totalKb = r.getLong("TotalKb");
        s.totalReads = r.getLong("TotalReads");
        s.totalWrites = r.getLong("TotalWrites");
        s.statsSinceAt = r.getDateTimeOrNull("StatsSinceAt");
        s.statsAvailable = r.getBool("StatsAvailable");
        s.note = r.getStringOrNull("Note");
        s.takenByUserId = r.getIntOrNull("TakenByUserId");
        s.takenByUserName = r.getStringOrNull("TakenByUserName");
        return s;
    }

    public List<DbSnapshot> listSnapshots() {
        return listSnapshots(200);
    }

    /** 記録の一覧 (新しい順)。 */
    public List<DbSnapshot> listSnapshots(int max) {
        /* 同じ時刻に 2 つ取ることがあるので、番号でも並べる。
           でないと「新しい順」が入れ替わって見える */
        return db.query("SELECT TOP (@Max) * FROM (" + SnapshotSelect + ") x "
                        + "ORDER BY TakenAt DESC, SnapshotId DESC;",
                DbStatService::mapSnapshot, p("@Max", max));
    }

    public DbSnapshot getSnapshot(int snapshotId) {
        return getSnapshot(snapshotId, true);
    }

    public DbSnapshot getSnapshot(int snapshotId, boolean withTables) {
        var snapshot = db.queryFirst(SnapshotSelect + " WHERE s.SnapshotId = @Id;",
                DbStatService::mapSnapshot, p("@Id", snapshotId));
        if (snapshot == null) return null;

        if (withTables) snapshot.tables = listSnapshotTables(snapshotId);
        return snapshot;
    }

    public List<DbSnapshotTable> listSnapshotTables(int snapshotId) {
        return db.query("""

                SELECT SnapshotId, TableName, RowCnt, DataKb, IndexKb, TotalKb, Reads, Writes, LastAccessAt
                  FROM dbo.t_db_snapshot_table
                 WHERE SnapshotId = @Id
                 ORDER BY TotalKb DESC;""",
                r -> {
                    var t = new DbSnapshotTable();
                    t.snapshotId = r.getInt("SnapshotId");
                    t.tableName = r.getString("TableName");
                    t.rowCount = r.getLong("RowCnt");
                    t.dataKb = r.getLong("DataKb");
                    t.indexKb = r.getLong("IndexKb");
                    t.totalKb = r.getLong("TotalKb");
                    t.reads = r.getLong("Reads");
                    t.writes = r.getLong("Writes");
                    t.lastAccessAt = r.getDateTimeOrNull("LastAccessAt");
                    return t;
                }, p("@Id", snapshotId));
    }

    public void deleteSnapshot(User actor, int snapshotId) {
        requireAdmin(actor);

        db.execute("DELETE FROM dbo.t_db_snapshot WHERE SnapshotId = @Id;", p("@Id", snapshotId));
        audit.log(actor, "DBSTAT_DELETE", "t_db_snapshot", Integer.toString(snapshotId));
    }

    /*================================================================
     * 2 つの記録を比べる
     *==============================================================*/

    /**
     * 2 つの記録の差を出す。
     *
     * 読み書きの回数は累計なので、ふつうは「後 − 前」で期間中の量になる。
     * ただし途中でデータベースが閉じると 0 に戻るため、
     * <b>後の値が前より小さければ、後の値をそのまま期間中の量として扱う</b>
     * (そのぶん実際より少なく出る。減ったように見せるよりは正しい)。
     */
    public DbGrowthResult compare(int fromId, int toId) {
        var from = getSnapshot(fromId);
        if (from == null) throw new BusinessException("比べるもとの記録が見つかりません。");
        var to = getSnapshot(toId);
        if (to == null) throw new BusinessException("比べる先の記録が見つかりません。");

        /* C# 版の不具合を修正: 記録の時刻は秒までなので、同じ秒に取った 2 つは前後が決まらず、
           逆の順に比べてしまうことがあった。同じ時刻なら番号の小さいほうを前とする (一覧の並びと同じ) */
        if (from.takenAt.isAfter(to.takenAt)
                || (from.takenAt.isEqual(to.takenAt) && from.snapshotId > to.snapshotId)) {
            var tmp = from;
            from = to;
            to = tmp;
        }

        var features = featureNames();
        var before = new TreeMap<String, DbSnapshotTable>(String.CASE_INSENSITIVE_ORDER);
        for (var t : from.tables) {
            if (before.putIfAbsent(t.tableName, t) != null)
                throw new IllegalArgumentException("同じキーを持つ項目が既に追加されています: " + t.tableName);
        }

        var rows = new ArrayList<DbGrowthRow>();
        for (var t : to.tables) {
            var b = before.get(t.tableName);

            var info = TableCatalog.find(t.tableName);
            var row = new DbGrowthRow();
            row.tableName = t.tableName;
            row.role = info != null ? info.role : "";
            row.fromRows = b != null ? b.rowCount : 0;
            row.toRows = t.rowCount;
            row.fromKb = b != null ? b.totalKb : 0;
            row.toKb = t.totalKb;

            if (info != null && features.containsKey(info.featureKey)) {
                var f = features.get(info.featureKey);
                row.featureName = f.name();
                row.categoryName = f.category();
            } else {
                var common = info == null ? null : TableCatalog.findCommon(info.featureKey);
                row.featureName = common != null ? common.name : "(未分類)";
                row.categoryName = common != null ? common.category : "未分類";
            }

            var r = delta(b != null ? b.reads : 0, t.reads);
            var w = delta(b != null ? b.writes : 0, t.writes);
            row.reads = r.value();
            row.writes = w.value();
            row.counterReset = r.reset() || w.reset();

            rows.add(row);
        }

        /* 前にあって後に無いテーブル (消したもの) も出す */
        final var toTables = to.tables;
        for (var b : from.tables.stream().filter(x -> toTables.stream().noneMatch(
                y -> y.tableName.equalsIgnoreCase(x.tableName))).toList()) {
            var info = TableCatalog.find(b.tableName);
            var row = new DbGrowthRow();
            row.tableName = b.tableName;
            row.role = info != null ? info.role : "";
            row.featureName = "(いまは無い)";
            row.categoryName = "未分類";
            row.fromRows = b.rowCount;
            row.toRows = 0;
            row.fromKb = b.totalKb;
            row.toKb = 0;
            rows.add(row);
        }

        var result = new DbGrowthResult();
        result.from = from;
        result.to = to;
        result.rows = new ArrayList<>(rows.stream()
                .sorted(Comparator.comparingLong(DbGrowthRow::kbDelta).reversed()
                        .thenComparing(Comparator.comparingLong(DbGrowthRow::rowDelta).reversed()))
                .toList());
        return result;
    }

    /** 累計の差の結果 (C# のタプル (Value, Reset))。 */
    public record DeltaResult(long value, boolean reset) { }

    /**
     * 累計の差。後が前より小さければ途中で 0 に戻ったとみなす。
     * 戻り値は (期間中の量, 戻ったか)。
     */
    public static DeltaResult delta(long before, long after) {
        return after >= before ? new DeltaResult(after - before, false) : new DeltaResult(after, true);
    }

    /*================================================================
     * 共通
     *==============================================================*/

    private static void requireAdmin(User actor) {
        if (!actor.isAdmin())
            throw new BusinessException("この操作はシステム管理者だけが行えます。");
    }

    private static String cut(String value, int max) {
        return value == null || value.isBlank() ? null
                : (value.length() <= max ? value : value.substring(0, max));
    }
}
