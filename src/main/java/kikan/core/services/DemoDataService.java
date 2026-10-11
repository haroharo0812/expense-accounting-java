package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.models.Codes;
import kikan.core.models.ConstructionDemoPreset;
import kikan.core.models.ConstructionDemoPresets;
import kikan.core.models.DemoHistory;
import kikan.core.models.DemoState;
import kikan.core.models.DemoSwitchResult;
import kikan.core.models.DemoTableCount;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.Project;
import kikan.core.models.ProjectBudgetLine;
import kikan.core.models.TableCatalog;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static kikan.core.data.Database.p;

/**
 * デモデータの切替。
 *
 *   ・データ無し      伝票データを全部消す。本番として使い始める前の状態にする
 *   ・建設業 29 業種  選んだ業種の工事・実行予算・原価・出来高のデモを作る
 *
 * マスタ (科目・部門・取引先・商品・利用者) は消さない。
 * 消すと、次にデモを入れることも本番を始めることもできなくなる。
 *
 * 消す順番は SQL Server が持っている外部キーの向きから自分で決める。
 * 表を足すたびに順番を書き足すやり方だと、書き忘れたときに
 * 「参照されているので削除できません」で止まる。
 */
public final class DemoDataService {
    private final Database db;
    private final AuditService audit;

    /** 外部キー 1 本 (C# のタプル (string Child, string Parent))。 */
    public record ForeignKey(String child, String parent) { }

    /** 選べる業種 1 つ (C# のタプル (ConstructionDemoPreset Preset, bool HasMaster))。 */
    public record PresetEntry(ConstructionDemoPreset preset, boolean hasMaster) { }

    /**
     * 消さずに残す表。
     *   t_number_sequence  採番。消すのではなく 0 に戻す
     *   t_demo_history     この切替そのものの記録
     *   t_audit_log        監査ログ。誰が何をしたかの記録は業務データではない
     *   t_db_snapshot*     データベース使用状況の記録。デモとは関係がない
     */
    public static final String[] KeepTables = {
        "t_number_sequence", "t_demo_history", "t_audit_log",
        "t_db_snapshot", "t_db_snapshot_table",
    };

    public DemoDataService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 状態
     *==============================================================*/

    private String config(String key, String fallback) {
        var v = db.queryFirst("SELECT ConfigValue FROM dbo.m_system_config WHERE ConfigKey = @Key;",
                r -> r.isDBNull(0) ? "" : r.getString(0), p("@Key", key));
        return v != null && v.length() > 0 ? v : fallback;
    }

    private static void setConfig(DbTx tx, String key, String value) {
        Database.execute(tx, """

                MERGE dbo.m_system_config WITH (HOLDLOCK) AS t
                USING (SELECT @Key AS ConfigKey) AS s ON t.ConfigKey = s.ConfigKey
                WHEN MATCHED THEN UPDATE SET ConfigValue = @Value, UpdatedAt = SYSDATETIME()
                WHEN NOT MATCHED THEN INSERT (ConfigKey, ConfigValue, Description)
                    VALUES (@Key, @Value, N'デモデータの切替が設定する値');""",
                p("@Key", key), p("@Value", value));
    }

    /**
     * 名前は <c>m_</c> で始まるが、中身は業務データなので消す表。
     *
     * 工事 (m_project) はマスタのような名前をしているが、
     * 「この会社が請けた 1 本の工事」であって、科目や部門のような設定ではない。
     * 残すと、デモの工事名が本番の工事一覧に並ぶ。
     */
    public static final String[] ExtraTransactionTables = {"m_project", "m_project_jv"};

    private static boolean containsIgnoreCase(String[] list, String value) {
        return Arrays.stream(list).anyMatch(x -> x.equalsIgnoreCase(value));
    }

    /** 消す対象になる表 (伝票データ)。カタログから拾って、残す表を除く。 */
    public static List<String> transactionTables() {
        return Arrays.stream(TableCatalog.Tables)
                .map(t -> t.table)
                .filter(t -> t.regionMatches(true, 0, "t_", 0, 2) || containsIgnoreCase(ExtraTransactionTables, t))
                .filter(t -> !containsIgnoreCase(KeepTables, t))
                .collect(Collectors.toCollection(ArrayList::new));
    }

    private record LastApplied(LocalDateTime at, String by) { }

    /** いまの状態。件数は 0 の表も含めて返す (何が空なのかが分かるように)。 */
    public DemoState getState() {
        var mode = config(Codes.CfgDemoMode, Codes.DemoStandard);
        var type = config(Codes.CfgDemoConstType, "");

        var state = new DemoState();
        state.mode = mode;
        state.constTypeCode = type == null || type.isBlank() ? null : type;
        state.counts = countRows();

        if (state.constTypeCode != null) {
            state.constTypeName = db.queryFirst(
                    "SELECT ConstTypeName FROM dbo.m_construction_type WHERE ConstTypeCode = @Code;",
                    r -> r.getString(0), p("@Code", state.constTypeCode));
        }

        state.transactionRows = state.counts.stream().mapToInt(c -> c.rowCount).sum();

        var last = db.queryFirst("""

                SELECT TOP 1 h.AppliedAt, u.UserName
                FROM dbo.t_demo_history h
                LEFT JOIN dbo.m_user u ON u.UserId = h.AppliedByUserId
                ORDER BY h.AppliedAt DESC, h.HistoryId DESC;""",
                r -> new LastApplied(r.getDateTime("AppliedAt"), r.getStringOrNull("UserName")));

        if (last != null && last.at() != null) {
            state.lastAppliedAt = last.at();
            state.lastAppliedBy = last.by();
        }

        return state;
    }

    private Set<String> existingTables() {
        var set = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(db.query("SELECT name FROM sys.tables;", r -> r.getString(0)));
        return set;
    }

    /** 表ごとの件数。画面には機能名で出す。 */
    public List<DemoTableCount> countRows() {
        var existing = existingTables();

        var targets = transactionTables().stream().filter(existing::contains).toList();
        if (targets.isEmpty()) return new ArrayList<>();

        /* 1 表ずつ COUNT(*) を投げると 130 回の往復になる。
           UNION ALL で 1 回にまとめる */
        var sql = new StringBuilder("SET NOCOUNT ON;\n");
        sql.append(String.join("\nUNION ALL\n",
                targets.stream().map(t -> "SELECT N'" + t + "' AS TableName, COUNT_BIG(*) AS Cnt FROM dbo.[" + t + "]").toList()));
        sql.append(';');
        /* Java 版の注意: 接続の使い回し (HikariCP) では SET の設定が次の利用者に残る
           (C# の SqlClient は返すときに sp_reset_connection で戻す)。
           NOCOUNT が残ると後の DELETE の件数が 0 になるので、ここで戻しておく */
        sql.append(" SET NOCOUNT OFF;");

        var list = db.query(sql.toString(), r -> {
            var c = new DemoTableCount();
            c.tableName = r.getString(0);
            c.rowCount = (int) Math.min(r.getLong(1), Integer.MAX_VALUE);
            c.featureName = featureNameFor(r.getString(0));
            return c;
        });
        return new ArrayList<>(list.stream()
                .sorted(Comparator.comparingInt((DemoTableCount c) -> c.rowCount).reversed()
                        .thenComparing(c -> c.tableName))
                .toList());
    }

    private final Map<String, String> featureNames = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private String featureNameFor(String table) {
        var info = TableCatalog.find(table);
        if (info == null) return table;

        var common = Arrays.stream(TableCatalog.CommonGroups)
                .filter(g -> g.key.equalsIgnoreCase(info.featureKey))
                .findFirst().orElse(null);
        if (common != null) return common.name;

        synchronized (featureNames) {
            if (featureNames.isEmpty()) {
                for (var kv : db.query(
                        "SELECT FeatureKey, FeatureName FROM dbo.m_feature;",
                        r -> new String[] {r.getString(0), r.getString(1)})) {
                    featureNames.put(kv[0], kv[1]);
                }
            }

            var v = featureNames.get(info.featureKey);
            return v != null ? v : info.featureKey;
        }
    }

    public List<DemoHistory> listHistory() {
        return listHistory(100);
    }

    public List<DemoHistory> listHistory(int max) {
        return db.query("""

                SELECT TOP (@Max) h.HistoryId, h.AppliedAt, h.Action, h.Mode, h.ConstTypeCode, h.ConstTypeName,
                       h.DeletedRows, h.InsertedRows, h.Detail, h.Note, u.UserName AS AppliedByName
                FROM dbo.t_demo_history h
                LEFT JOIN dbo.m_user u ON u.UserId = h.AppliedByUserId
                ORDER BY h.AppliedAt DESC, h.HistoryId DESC;""",
                r -> {
                    var h = new DemoHistory();
                    h.historyId = r.getInt("HistoryId");
                    h.appliedAt = r.getDateTime("AppliedAt");
                    h.action = r.getString("Action");
                    h.mode = r.getString("Mode");
                    h.constTypeCode = r.getStringOrNull("ConstTypeCode");
                    h.constTypeName = r.getStringOrNull("ConstTypeName");
                    h.deletedRows = r.getInt("DeletedRows");
                    h.insertedRows = r.getInt("InsertedRows");
                    h.detail = r.getStringOrNull("Detail");
                    h.note = r.getStringOrNull("Note");
                    h.appliedByName = r.getStringOrNull("AppliedByName");
                    return h;
                }, p("@Max", max));
    }

    /*================================================================
     * 消す順番
     *==============================================================*/

    /**
     * 外部キーの向きから、消してよい順に並べ替える。
     * 参照している側 (子) を先に、参照されている側 (親) を後にする。
     *
     * 環 (お互いに参照し合う組) があると並べきれない。
     * そのときは残りをそのまま後ろに付けて、呼ぶ側で
     * 「制約を外して消す」に切り替えられるようにしてある。
     */
    public static List<String> orderForDelete(Collection<String> tables, Collection<ForeignKey> foreignKeys) {
        var set = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(tables);

        // 子 → 親。対象外の表への参照は無視する (消さないので邪魔にならない)
        var parents = new TreeMap<String, Set<String>>(String.CASE_INSENSITIVE_ORDER);
        for (var t : tables) parents.put(t, new TreeSet<>(String.CASE_INSENSITIVE_ORDER));

        for (var fk : foreignKeys) {
            if (!set.contains(fk.child()) || !set.contains(fk.parent())) continue;
            if (fk.child().equalsIgnoreCase(fk.parent())) continue;  // 自己参照
            parents.get(fk.child()).add(fk.parent());
        }

        var ordered = new ArrayList<String>();
        var done = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);

        // 親がまだ消えていない表を先に消す ＝ 誰からも参照されていない表から消す
        var children = new TreeMap<String, Set<String>>(String.CASE_INSENSITIVE_ORDER);
        for (var t : tables) children.put(t, new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
        for (var e : parents.entrySet())
            for (var parent : e.getValue())
                children.get(parent).add(e.getKey());

        var remaining = new ArrayList<>(tables.stream().sorted(String.CASE_INSENSITIVE_ORDER).toList());
        while (!remaining.isEmpty()) {
            // 子が全部消えた表を消す
            var ready = remaining.stream().filter(t -> done.containsAll(children.get(t))).toList();
            if (ready.isEmpty()) {
                ordered.addAll(remaining);   // 環。並べきれないぶんは末尾へ
                break;
            }

            for (var t : ready) {
                ordered.add(t);
                done.add(t);
                remaining.remove(t);
            }
        }

        return ordered;
    }

    private List<ForeignKey> foreignKeys() {
        return foreignKeyDetails().stream().map(f -> new ForeignKey(f.child(), f.parent())).toList();
    }

    /**
     * 外部キー 1 本の詳しい情報 (名前・参照している列・その列が NULL を許すか)。
     * 環 (お互いに参照し合う組) を、参照の列を NULL にしてほどくために使う。
     */
    public record ForeignKeyDetail(String name, String child, String parent, List<String> columns, boolean nullable) { }

    private List<ForeignKeyDetail> foreignKeyDetails() {
        record Col(String name, String child, String parent, String column, boolean nullable) { }
        var cols = db.query("""

                SELECT f.name AS FkName,
                       OBJECT_NAME(f.parent_object_id) AS ChildTable,
                       OBJECT_NAME(f.referenced_object_id) AS ParentTable,
                       c.name AS ColumnName, c.is_nullable AS IsNullable
                FROM sys.foreign_keys f
                JOIN sys.foreign_key_columns fc ON fc.constraint_object_id = f.object_id
                JOIN sys.columns c ON c.object_id = fc.parent_object_id AND c.column_id = fc.parent_column_id
                ORDER BY f.name, fc.constraint_column_id;""",
                r -> new Col(r.getString(0), r.getString(1), r.getString(2), r.getString(3), r.getBool(4)));

        var map = new java.util.LinkedHashMap<String, List<Col>>();
        for (var c : cols) map.computeIfAbsent(c.name(), k -> new ArrayList<>()).add(c);
        var list = new ArrayList<ForeignKeyDetail>();
        for (var e : map.values()) {
            var first = e.get(0);
            list.add(new ForeignKeyDetail(first.name(), first.child(), first.parent(),
                    e.stream().map(Col::column).toList(), e.stream().allMatch(Col::nullable)));
        }
        return list;
    }

    /** 消す順番と、その前に NULL にする参照 (環をほどくもの)。 */
    public record DeletePlan(List<String> order, List<ForeignKeyDetail> nullFirst) { }

    /**
     * 消す順番を決める。
     *
     * C# 版の不具合を修正: C# 版は環 (m_project.EstimateId → t_estimate と t_estimate.ProjectId → m_project など)
     * があると残りを名前順に並べるだけだったため、「参照されているので削除できません」(FK_es_project) で止まっていた。
     * 環の中の外部キーのうち、列が NULL を許すものを先に NULL にしてからなら、その外部キーは順番から外せる。
     * 環がほどけるまで繰り返す。
     */
    public static DeletePlan planForDelete(Collection<String> tables, Collection<ForeignKeyDetail> foreignKeys) {
        var remainingFks = new ArrayList<>(foreignKeys);
        var nullFirst = new ArrayList<ForeignKeyDetail>();
        while (true) {
            var plain = remainingFks.stream().map(f -> new ForeignKey(f.child(), f.parent())).toList();
            var order = orderForDelete(tables, plain);
            var stuck = stuckTables(tables, plain);
            if (stuck.isEmpty()) return new DeletePlan(order, nullFirst);

            var breakable = remainingFks.stream()
                    .filter(f -> f.nullable() && stuck.contains(f.child()) && stuck.contains(f.parent())
                            && !f.child().equalsIgnoreCase(f.parent()))
                    .toList();
            if (breakable.isEmpty()) return new DeletePlan(order, nullFirst);   // ほどけない。消すときに止まる

            nullFirst.addAll(breakable);
            remainingFks.removeAll(breakable);
        }
    }

    /** orderForDelete で並べきれずに末尾へ回る表 (環に入っている表と、その親)。 */
    static Set<String> stuckTables(Collection<String> tables, Collection<ForeignKey> foreignKeys) {
        var set = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        set.addAll(tables);
        var children = new TreeMap<String, Set<String>>(String.CASE_INSENSITIVE_ORDER);
        for (var t : tables) children.put(t, new TreeSet<>(String.CASE_INSENSITIVE_ORDER));
        for (var fk : foreignKeys) {
            if (!set.contains(fk.child()) || !set.contains(fk.parent())) continue;
            if (fk.child().equalsIgnoreCase(fk.parent())) continue;
            children.get(fk.parent()).add(fk.child());
        }
        var done = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        var remaining = new ArrayList<>(tables);
        while (true) {
            var ready = remaining.stream().filter(t -> done.containsAll(children.get(t))).toList();
            if (ready.isEmpty()) break;
            done.addAll(ready);
            remaining.removeAll(ready);
        }
        var stuck = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        stuck.addAll(remaining);
        return stuck;
    }

    /*================================================================
     * 消す
     *==============================================================*/

    public DemoSwitchResult clear(User actor, String confirmation) {
        return clear(actor, confirmation, null, false);
    }

    public DemoSwitchResult clear(User actor, String confirmation, String note) {
        return clear(actor, confirmation, note, false);
    }

    /**
     * 伝票データを全部消す (デモデータ無しの状態にする)。
     *
     * 押し間違いで消えると取り返しがつかないので、
     * 設定 DEMO_CLEAR_KEYWORD と同じ語を入力させる。
     */
    public DemoSwitchResult clear(User actor, String confirmation, String note, boolean clearAuditLog) {
        requireAdmin(actor);

        var keyword = config(Codes.CfgDemoClearKeyword, "削除");
        if (!keyword.equals(confirmation == null ? null : confirmation.strip()))
            throw new BusinessException("確認のため「" + keyword + "」と入力してください。");

        var result = clearInternal(actor, clearAuditLog);

        recordHistory(actor, Codes.DemoActionClear, Codes.DemoNone, null, null,
                result.deletedRows, 0, result.deleted, note);

        db.inTransaction(tx -> {
            setConfig(tx, Codes.CfgDemoMode, Codes.DemoNone);
            setConfig(tx, Codes.CfgDemoConstType, "");
        });

        result.mode = Codes.DemoNone;
        return result;
    }

    private DemoSwitchResult clearInternal(User actor, boolean clearAuditLog) {
        var existing = existingTables();

        var targets = transactionTables().stream().filter(existing::contains).toList();
        var plan = planForDelete(targets, foreignKeyDetails());
        var order = plan.order();

        var before = countRows().stream().collect(Collectors.toMap(
                c -> c.tableName, c -> c.rowCount, (a, b) -> a, () -> new TreeMap<>(String.CASE_INSENSITIVE_ORDER)));
        var result = new DemoSwitchResult();

        db.inTransaction(tx -> {
            /* 環をほどく: 参照の列を先に NULL にする (どうせ両方とも消す行) */
            for (var fk : plan.nullFirst()) {
                var set = String.join(", ", fk.columns().stream().map(c -> "[" + c + "] = NULL").toList());
                var where = String.join(" OR ", fk.columns().stream().map(c -> "[" + c + "] IS NOT NULL").toList());
                Database.execute(tx, "UPDATE dbo.[" + fk.child() + "] SET " + set + " WHERE " + where + ";");
            }

            for (var table : order) {
                var deleted = Database.execute(tx, "SET NOCOUNT OFF; DELETE FROM dbo.[" + table + "];");
                if (deleted <= 0) continue;

                var c = new DemoTableCount();
                c.tableName = table;
                c.rowCount = deleted;
                c.featureName = featureNameFor(table);
                result.deleted.add(c);
                result.deletedRows += deleted;
            }

            if (clearAuditLog) {
                var deleted = Database.execute(tx, "DELETE FROM dbo.t_audit_log;");
                if (deleted > 0) {
                    var c = new DemoTableCount();
                    c.tableName = "t_audit_log";
                    c.rowCount = deleted;
                    c.featureName = "監査ログ";
                    result.deleted.add(c);
                    result.deletedRows += deleted;
                }
            }

            /* 採番は消さずに 0 へ戻す。
               消すだけだと、次に採る番号が前の続きになってしまう表もある */
            Database.execute(tx, "UPDATE dbo.t_number_sequence SET LastNumber = 0;");
        });

        if (!clearAuditLog)
            result.warnings.add("監査ログとデータベース使用状況の記録は残しています。");

        var stillThere = countRows().stream().filter(c -> c.rowCount > 0).toList();
        for (var c : stillThere)
            result.warnings.add(c.featureName + " (" + c.tableName + ") に " + Fmt.n0(c.rowCount) + " 行が残りました。");

        audit.log(actor, "DEMO_CLEARED", "DEMO", null,
                "伝票データ " + Fmt.n0(result.deletedRows) + " 行を削除 (対象 " + order.size() + " 表)");

        // before は使っていないが、消えた件数の妥当性を見るために残す
        return result;
    }

    /*================================================================
     * 建設業 29 業種のデモ
     *==============================================================*/

    /** 選べる業種の一覧 (m_construction_type と、用意してあるデモの内容)。 */
    public List<PresetEntry> listConstructionTypes() {
        var master = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        master.addAll(db.query("SELECT ConstTypeCode FROM dbo.m_construction_type;", r -> r.getString(0)));

        return new ArrayList<>(ConstructionDemoPresets.All.stream()
                .map(p -> new PresetEntry(p, master.contains(p.constTypeCode)))
                .toList());
    }

    public DemoSwitchResult applyConstruction(User actor, String constTypeCode) {
        return applyConstruction(actor, constTypeCode, null);
    }

    /**
     * 選んだ業種のデモデータを入れる。
     * 先に伝票データを全部消してから作るので、前の業種のデモは残らない。
     */
    public DemoSwitchResult applyConstruction(User actor, String constTypeCode, String note) {
        requireAdmin(actor);

        var preset = ConstructionDemoPresets.find(constTypeCode);
        if (preset == null)
            throw new BusinessException("業種コード '" + constTypeCode + "' のデモは用意されていません。");

        var typeName = db.queryFirst(
                "SELECT ConstTypeName FROM dbo.m_construction_type WHERE ConstTypeCode = @Code;",
                r -> r.getString(0), p("@Code", constTypeCode));
        if (typeName == null)
            throw new BusinessException("業種コード '" + constTypeCode + "' が m_construction_type にありません。");

        var result = clearInternal(actor, false);
        result.mode = Codes.DemoConstruction;
        result.constTypeName = typeName;

        var created = buildConstructionDemo(actor, preset, typeName, result);

        recordHistory(actor, Codes.DemoActionApply, Codes.DemoConstruction,
                constTypeCode, typeName, result.deletedRows, created, result.deleted, note);

        db.inTransaction(tx -> {
            setConfig(tx, Codes.CfgDemoMode, Codes.DemoConstruction);
            setConfig(tx, Codes.CfgDemoConstType, constTypeCode);

            /* 選んだ業種を「許可を受けている業種」にする。
               経営事項審査の画面が許可業種を見るので、揃えておかないと
               デモの工事と審査の対象業種が食い違う */
            Database.execute(tx,
                    "UPDATE dbo.m_construction_type SET IsLicensed = 1 WHERE ConstTypeCode = @Code;",
                    p("@Code", constTypeCode));
        });

        result.insertedRows = created;
        return result;
    }

    /** 実際に工事・実行予算・原価・出来高を作る。作った件数を返す。 */
    private int buildConstructionDemo(User actor, ConstructionDemoPreset preset,
                                      String typeName, DemoSwitchResult result) {
        var master = new MasterService(db, audit);
        var project = new ProjectService(db, audit, master);
        var budget = new ProjectBudgetService(db, audit, master);
        var journal = new JournalService(db, audit);

        var deptCode = firstCode("SELECT TOP 1 DeptCode FROM dbo.m_department WHERE IsActive = 1 ORDER BY DisplayOrder, DeptCode;");
        if (deptCode == null)
            throw new BusinessException("部門が 1 つも登録されていません。02_master_seed.sql を先に実行してください。");

        /* C# 版の不具合を修正: C# 版は m_partner.IsCustomer / IsSupplier を読んでいたが、
           その列はスキーマ (db/01_schema.sql) に無く「列名 'IsCustomer' が無効です」で止まっていた。
           得意先・仕入先の区別は持っていないので、グループ会社ではない有効な取引先から選ぶ */
        var customer = firstCode("""

                SELECT TOP 1 PartnerCode FROM dbo.m_partner
                WHERE IsActive = 1 AND GroupCompanyCode IS NULL ORDER BY PartnerCode;""");
        if (customer == null)
            customer = firstCode("SELECT TOP 1 PartnerCode FROM dbo.m_partner WHERE IsActive = 1 ORDER BY PartnerCode;");
        if (customer == null)
            throw new BusinessException("取引先が 1 つも登録されていません。");

        var supplier = db.queryFirst("""

                SELECT TOP 1 PartnerCode FROM dbo.m_partner
                WHERE IsActive = 1 AND GroupCompanyCode IS NULL AND PartnerCode <> @Customer
                ORDER BY PartnerCode DESC;""", r -> r.getString(0), p("@Customer", customer));
        if (supplier == null) supplier = customer;

        var managerId = Conv.toInt(db.scalar("""

                SELECT TOP 1 UserId FROM dbo.m_user WHERE IsActive = 1 ORDER BY
                    CASE RoleCode WHEN N'MANAGER' THEN 0 WHEN N'ADMIN' THEN 1 ELSE 2 END, UserId;"""));

        // 基準日は「いまの月の 3 か月前の 1 日」。
        // 未来日で作ると、会計期間がまだ開いていない月に仕訳が入って締めで落ちる
        var today = LocalDate.now();
        var baseDate = LocalDate.of(today.getYear(), today.getMonthValue(), 1).plusMonths(-3);

        var created = 0;
        var index = 0;

        for (var p : preset.projects) {
            index++;
            var code = preset.constTypeCode + "-" + Fmt.d(baseDate, "yyyyMM") + "-" + String.format("%02d", index);
            var start = baseDate.plusMonths(index - 1);
            var end = start.plusMonths(4).plusDays(-1);

            var entity = new Project();
            entity.projectCode = code;
            entity.projectName = p.name();
            entity.partnerCode = customer;
            entity.deptCode = deptCode;
            entity.managerUserId = managerId;
            entity.contractAmount = p.contract();
            entity.contractDate = start.plusDays(-14);
            entity.startDate = start;
            entity.endDate = end;
            // 1 件目だけ工事進行基準。出来高の計上まで見せる
            entity.recognitionMethod = index == 1 ? Codes.RecogPercentage : Codes.RecogCompleted;
            entity.status = Codes.PjPlanned;
            // t_project は業種を列で持っていないので、備考に残して後から追えるようにする
            entity.remarks = preset.constTypeCode + " " + typeName + " のデモ";

            int projectId;
            try {
                projectId = project.save(actor, entity, true);
            } catch (BusinessException ex) {
                result.warnings.add(code + " を作れませんでした : " + ex.getMessage());
                continue;
            }

            project.changeStatus(actor, projectId, Codes.PjOrdered, typeName + " のデモ");
            result.created.add("工事 " + code + " " + p.name() + " (" + Fmt.n0(p.contract()) + " 円)");
            created++;

            /*--- 実行予算 ---*/
            var b = budget.createNextVersion(projectId);
            b.lines.clear();
            for (var line : p.budget()) {
                var bl = new ProjectBudgetLine();
                bl.costCategory = line.category();
                bl.itemName = line.item();
                bl.quantity = line.qty();
                bl.unitName = line.unit();
                bl.unitPrice = line.price();
                b.lines.add(bl);
            }

            try {
                var budgetId = budget.saveBudget(actor, b);
                budget.fixBudget(actor, budgetId);
                created += b.lines.size();
            } catch (BusinessException ex) {
                result.warnings.add(code + " の実行予算を作れませんでした : " + ex.getMessage());
            }

            /*--- 原価の発生 (借 未成工事支出金 / 貸 買掛金) ---*/
            // 1 件目は予算の 4 割、2 件目は 2 割、3 件目は計上しない。
            // 進み方の違う工事を並べないと、原価管理の画面が単調になる
            var costRate = switch (index) {
                case 1 -> new BigDecimal("0.40");
                case 2 -> new BigDecimal("0.20");
                default -> BigDecimal.ZERO;
            };
            if (costRate.signum() > 0) {
                var amount = Dec.roundHalfUp(p.budgetTotal().multiply(costRate));
                try {
                    postCost(journal, actor, projectId, deptCode, supplier,
                            start.plusMonths(1), amount, p.name() + " の原価");
                    created++;
                } catch (BusinessException ex) {
                    result.warnings.add(code + " の原価を計上できませんでした : " + ex.getMessage());
                }
            }

            /*--- 出来高 (工事進行基準の 1 件目だけ) ---*/
            if (index == 1) {
                try {
                    var period = start.plusMonths(1);
                    var g = budget.createProgress(projectId, Fmt.d(period, "yyyyMM"));
                    g.assessmentDate = LocalDate.of(period.getYear(), period.getMonthValue(),
                            YearMonth.of(period.getYear(), period.getMonthValue()).lengthOfMonth());
                    g.progressRate = new BigDecimal("35");
                    g.assessedAmount = Dec.roundHalfUp(p.contract().multiply(new BigDecimal("0.35")));

                    var progressId = budget.saveProgress(actor, g);
                    budget.fixProgress(actor, progressId);
                    created++;
                    result.created.add("出来高 " + code + " 35% (" + Fmt.n0(g.assessedAmount) + " 円)");
                } catch (BusinessException ex) {
                    result.warnings.add(code + " の出来高を作れませんでした : " + ex.getMessage());
                }
            }
        }

        return created;
    }

    private String firstCode(String sql) {
        return db.queryFirst(sql, r -> r.getString(0));
    }

    private static void postCost(JournalService journal, User actor, int projectId,
                                 String deptCode, String supplier, LocalDate date, BigDecimal amount, String description) {
        var j = new Journal();
        j.journalDate = date;
        j.journalType = Codes.JnlNormal;
        j.description = description;
        j.status = Codes.JnlDraft;

        var l1 = new JournalLine();
        l1.lineNo = 1;
        l1.drCr = Codes.Debit;
        l1.accountCode = "1310";
        l1.deptCode = deptCode;
        l1.projectId = projectId;
        l1.amount = amount;
        l1.description = description;
        j.lines.add(l1);

        var l2 = new JournalLine();
        l2.lineNo = 2;
        l2.drCr = Codes.Credit;
        l2.accountCode = "2110";
        l2.deptCode = deptCode;
        l2.partnerCode = supplier;
        l2.amount = amount;
        l2.description = description;
        j.lines.add(l2);
        j.recalculate();

        var id = journal.create(actor, j);
        journal.post(actor, id);
    }

    /*================================================================
     * 共通
     *==============================================================*/

    private static void requireAdmin(User actor) {
        if (!Codes.RoleAdmin.equals(actor.roleCode))
            throw new BusinessException("デモデータの切替はシステム管理者だけが行えます。");
    }

    private void recordHistory(User actor, String action, String mode,
                               String constTypeCode, String constTypeName,
                               int deleted, int inserted, List<DemoTableCount> detail, String note) {
        var text = String.join("\n", detail.stream()
                .sorted(Comparator.comparingInt((DemoTableCount d) -> d.rowCount).reversed())
                .map(d -> d.tableName + "\t" + d.featureName + "\t" + d.rowCount)
                .toList());

        db.execute("""

                INSERT INTO dbo.t_demo_history
                 (Action, Mode, ConstTypeCode, ConstTypeName, DeletedRows, InsertedRows, Detail, Note, AppliedByUserId)
                VALUES (@Action, @Mode, @Code, @Name, @Del, @Ins, @Detail, @Note, @User);""",
                p("@Action", action), p("@Mode", mode), p("@Code", constTypeCode), p("@Name", constTypeName),
                p("@Del", deleted), p("@Ins", inserted),
                p("@Detail", text.isEmpty() ? null : text),
                p("@Note", note), p("@User", actor.userId));
    }
}
