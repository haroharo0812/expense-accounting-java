package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Account;
import kikan.core.models.Codes;
import kikan.core.models.Department;
import kikan.core.models.EdiCodes;
import kikan.core.models.EdiError;
import kikan.core.models.EdiField;
import kikan.core.models.EdiFileLog;
import kikan.core.models.EdiInterface;
import kikan.core.models.EdiJobLog;
import kikan.core.models.EdiLogFilter;
import kikan.core.models.EdiNotification;
import kikan.core.models.Partner;
import kikan.core.models.PurchaseOrder;
import kikan.core.models.PurchaseOrderLine;
import kikan.core.models.TaxClass;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.SQLException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import static kikan.core.data.Database.p;

/**
 * EDI 連携。取引先とのファイル連携を、画面の設定だけで足せるようにした拡張枠。
 *
 * <pre>
 *   設定 (m_edi_interface / m_edi_field)
 *     ├ ファイル形式  : CSV / TSV / 固定長・文字コード・読み飛ばし行
 *     ├ 取得方法      : フォルダ (実装済) / FTP・SFTP・HTTPS (拡張枠)
 *     ├ レイアウト    : 列位置または開始位置+文字数 → 論理項目
 *     └ スケジュール  : 手動 / 一定間隔 / 毎日
 *
 *   実行 : 取得 → 読込 → 取込 (転記) → 後処理 (移動/削除) → ログ → 失敗時に通知
 * </pre>
 *
 * 種別ごとの取込は {@code importPurchaseOrders} / {@code importOrderReceipts}
 * に分かれており、種別を足す場合はここに 1 メソッド追加して分岐に足す。
 */
public final class EdiService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final PurchaseOrderService order;
    private final MailNotifier mail;

    public EdiService(Database db, AuditService audit, MasterService master,
                      PurchaseOrderService order, MailNotifier mail) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.order = order;
        this.mail = mail;
    }

    public MailNotifier mail() {
        return mail;
    }

    /*================================================================
     * インターフェース定義の参照
     *==============================================================*/

    private static final String InterfaceSelect = """

            SELECT i.InterfaceCode, i.InterfaceName, i.Description, i.Direction, i.DataType,
                   i.PartnerCode, p.PartnerName, i.FileFormat, i.FileEncoding, i.Delimiter, i.QuoteChar,
                   i.HasHeaderLine, i.SkipLines, i.SkipFooterLines,
                   i.SourceType, i.SourcePath, i.FilePattern, i.AfterAction, i.ArchivePath,
                   i.ScheduleType, i.IntervalMinutes, i.DailyTime, i.NextRunAt, i.RunningSince,
                   i.AutoPost, i.AutoPlaceOrder, i.RunAsUserId, u.UserName AS RunAsUserName,
                   i.NotifyEmail, i.NotifyOnSuccess, i.IsActive, i.DisplayOrder, i.LastRunAt, i.LastStatus
            FROM dbo.m_edi_interface i
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = i.PartnerCode
            INNER JOIN dbo.m_user u ON u.UserId = i.RunAsUserId""";

    private static EdiInterface mapInterface(Row r) throws SQLException {
        var i = new EdiInterface();
        i.interfaceCode = r.getString("InterfaceCode");
        i.interfaceName = r.getString("InterfaceName");
        i.description = r.getStringOrNull("Description");
        i.direction = r.getString("Direction");
        i.dataType = r.getString("DataType");
        i.partnerCode = r.getStringOrNull("PartnerCode");
        i.partnerName = r.getStringOrNull("PartnerName");
        i.fileFormat = r.getString("FileFormat");
        i.fileEncoding = r.getString("FileEncoding");
        i.delimiter = r.getStringOrNull("Delimiter");
        i.quoteChar = r.getStringOrNull("QuoteChar");
        i.hasHeaderLine = r.getBool("HasHeaderLine");
        i.skipLines = r.getInt("SkipLines");
        i.skipFooterLines = r.getInt("SkipFooterLines");
        i.sourceType = r.getString("SourceType");
        i.sourcePath = r.getString("SourcePath");
        i.filePattern = r.getString("FilePattern");
        i.afterAction = r.getString("AfterAction");
        i.archivePath = r.getStringOrNull("ArchivePath");
        i.scheduleType = r.getString("ScheduleType");
        i.intervalMinutes = r.getIntOrNull("IntervalMinutes");
        i.dailyTime = toDuration(r.getValue("DailyTime"));
        i.nextRunAt = r.getDateTimeOrNull("NextRunAt");
        i.runningSince = r.getDateTimeOrNull("RunningSince");
        i.autoPost = r.getBool("AutoPost");
        i.autoPlaceOrder = r.getBool("AutoPlaceOrder");
        i.runAsUserId = r.getInt("RunAsUserId");
        i.runAsUserName = r.getStringOrNull("RunAsUserName");
        i.notifyEmail = r.getStringOrNull("NotifyEmail");
        i.notifyOnSuccess = r.getBool("NotifyOnSuccess");
        i.isActive = r.getBool("IsActive");
        i.displayOrder = r.getInt("DisplayOrder");
        i.lastRunAt = r.getDateTimeOrNull("LastRunAt");
        i.lastStatus = r.getStringOrNull("LastStatus");
        return i;
    }

    /** TIME 列 → Duration (C# の TimeSpan)。 */
    private static Duration toDuration(Object v) {
        if (v == null) return null;
        if (v instanceof LocalTime t) return Duration.ofNanos(t.toNanoOfDay());
        if (v instanceof Duration d) return d;
        return Duration.ofNanos(LocalTime.parse(v.toString()).toNanoOfDay());
    }

    /** Duration (C# の TimeSpan) → TIME 列に渡す値。 */
    private static LocalTime toTime(Duration d) {
        return d == null ? null : LocalTime.ofNanoOfDay(d.toNanos());
    }

    public List<EdiInterface> listInterfaces(boolean activeOnly, boolean withFields) {
        var list = db.query(InterfaceSelect + """

                WHERE (@ActiveOnly = 0 OR i.IsActive = 1)
                ORDER BY i.DisplayOrder, i.InterfaceCode;""", EdiService::mapInterface, p("@ActiveOnly", activeOnly));

        if (withFields) {
            var fields = listAllFields();
            for (var i : list)
                i.fields = new ArrayList<>(fields.stream().filter(f -> f.interfaceCode.equals(i.interfaceCode)).toList());
        }
        return list;
    }

    public List<EdiInterface> listInterfaces(boolean activeOnly) {
        return listInterfaces(activeOnly, false);
    }

    public List<EdiInterface> listInterfaces() {
        return listInterfaces(false, false);
    }

    public EdiInterface getInterface(String code, boolean withFields) {
        var i = db.queryFirst(InterfaceSelect + " WHERE i.InterfaceCode = @C;", EdiService::mapInterface, p("@C", code));
        if (i == null) return null;
        if (withFields) i.fields = listFields(code);
        return i;
    }

    public EdiInterface getInterface(String code) {
        return getInterface(code, true);
    }

    private static EdiField mapField(Row r) throws SQLException {
        var f = new EdiField();
        f.interfaceCode = r.getString("InterfaceCode");
        f.fieldNo = r.getInt("FieldNo");
        f.fieldName = r.getString("FieldName");
        f.targetField = r.getString("TargetField");
        f.columnIndex = r.getIntOrNull("ColumnIndex");
        f.startPos = r.getIntOrNull("StartPos");
        f.fieldLength = r.getIntOrNull("FieldLength");
        f.dataType = r.getString("DataType");
        f.fieldFormat = r.getStringOrNull("FieldFormat");
        f.isRequired = r.getBool("IsRequired");
        f.defaultValue = r.getStringOrNull("DefaultValue");
        f.displayOrder = r.getInt("DisplayOrder");
        return f;
    }

    private static final String FieldSelect = """

            SELECT InterfaceCode, FieldNo, FieldName, TargetField, ColumnIndex, StartPos, FieldLength,
                   DataType, FieldFormat, IsRequired, DefaultValue, DisplayOrder
            FROM dbo.m_edi_field""";

    public List<EdiField> listFields(String interfaceCode) {
        return new ArrayList<>(db.query(FieldSelect + " WHERE InterfaceCode = @C ORDER BY DisplayOrder, FieldNo;",
                EdiService::mapField, p("@C", interfaceCode)));
    }

    public List<EdiField> listAllFields() {
        return db.query(FieldSelect + " ORDER BY InterfaceCode, DisplayOrder, FieldNo;", EdiService::mapField);
    }

    /*================================================================
     * インターフェース定義の保存
     *==============================================================*/

    public List<ValidationIssue> validate(EdiInterface def) {
        var issues = new ArrayList<ValidationIssue>();

        if (NetParse.isBlank(def.interfaceCode))
            issues.add(new ValidationIssue(true, "連携コード", "連携コードを入力してください。"));
        if (NetParse.isBlank(def.interfaceName))
            issues.add(new ValidationIssue(true, "連携名", "連携名を入力してください。"));
        if (NetParse.isBlank(def.sourcePath))
            issues.add(new ValidationIssue(true, "取得元", "取得元のフォルダを指定してください。"));
        if (NetParse.isBlank(def.filePattern))
            issues.add(new ValidationIssue(true, "ファイル名", "対象のファイル名パターンを入力してください (例 *.csv)。"));

        if (EdiCodes.AfterMove.equals(def.afterAction) && NetParse.isBlank(def.archivePath))
            issues.add(new ValidationIssue(true, "処理済みフォルダ", "移動先のフォルダを指定してください。"));

        if (EdiCodes.ScheduleInterval.equals(def.scheduleType) && (def.intervalMinutes == null || def.intervalMinutes < 1))
            issues.add(new ValidationIssue(true, "実行間隔", "実行間隔 (分) を 1 以上で入力してください。"));
        if (EdiCodes.ScheduleDaily.equals(def.scheduleType) && def.dailyTime == null)
            issues.add(new ValidationIssue(true, "実行時刻", "実行時刻を入力してください。"));

        /*--- レイアウト ---*/
        if (def.fields.isEmpty()) {
            issues.add(new ValidationIssue(true, "レイアウト", "ファイルレイアウトを 1 項目以上定義してください。"));
        }

        for (var f : def.fields) {
            if (NetParse.isBlank(f.fieldName))
                issues.add(new ValidationIssue(true, "項目" + f.fieldNo, "項目名を入力してください。"));
            if (NetParse.isBlank(f.targetField))
                issues.add(new ValidationIssue(true, "項目" + f.fieldNo, "取り込み先を選択してください。"));

            if (def.isFixedLength()) {
                if (f.startPos == null || f.startPos < 1 || f.fieldLength == null || f.fieldLength < 1)
                    issues.add(new ValidationIssue(true, "項目" + f.fieldNo, "固定長では開始位置と文字数が必要です。"));
            } else if (f.columnIndex == null || f.columnIndex < 0) {
                issues.add(new ValidationIssue(true, "項目" + f.fieldNo, "列位置を指定してください。"));
            }
        }

        // GroupBy (OrdinalIgnoreCase) : 最初に出てきた綴りをキーにし、出てきた順に並べる
        var groups = new LinkedHashMap<String, Integer>();
        var keyOf = new TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER);
        for (var f : def.fields) {
            var k = f.targetField;
            if (k == null) k = "";
            var key = keyOf.computeIfAbsent(k, x -> x);
            groups.merge(key, 1, Integer::sum);
        }
        var duplicated = groups.entrySet().stream()
                .filter(g -> !NetParse.isBlank(g.getKey()) && g.getValue() > 1)
                .map(Map.Entry::getKey).toList();
        for (var d : duplicated)
            issues.add(new ValidationIssue(true, "レイアウト", "取り込み先 '" + d + "' が重複しています。"));

        /*--- 種別ごとの必須項目 ---*/
        var mapped = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var f : def.fields) if (f.targetField != null) mapped.add(f.targetField);
        for (var t : EdiCodes.Target.forDataType(def.dataType)) {
            if (t.required() && !mapped.contains(t.field()))
                issues.add(new ValidationIssue(true, "レイアウト", "必須の取り込み先「" + t.name() + "」が割り当てられていません。"));
        }

        /*--- 拡張枠 ---*/
        var reason = def.unsupported();
        if (reason != null)
            issues.add(new ValidationIssue(false, "拡張枠", reason + " 設定は保存できます。"));

        if (!NetParse.isBlank(def.sourcePath) && !directoryExists(def.sourcePath)
                && EdiCodes.SourceLocalFolder.equals(def.sourceType)) {
            issues.add(new ValidationIssue(false, "取得元", "フォルダが見つかりません : " + def.sourcePath));
        }

        return issues;
    }

    private static boolean directoryExists(String path) {
        try {
            return Files.isDirectory(Path.of(path));
        } catch (Exception ex) {
            return false;
        }
    }

    public void saveInterface(User actor, EdiInterface def, boolean isNew) {
        requireAdmin(actor);

        var errors = validate(def).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        db.inTransaction((DbTx tx) -> {
            if (isNew) {
                var exists = Database.scalar(tx,
                        "SELECT 1 FROM dbo.m_edi_interface WHERE InterfaceCode = @C;", p("@C", def.interfaceCode));
                if (exists != null)
                    throw new BusinessException("連携コード '" + def.interfaceCode + "' は既に登録されています。");

                Database.execute(tx, """

                        INSERT INTO dbo.m_edi_interface
                         (InterfaceCode, InterfaceName, Description, Direction, DataType, PartnerCode,
                          FileFormat, FileEncoding, Delimiter, QuoteChar, HasHeaderLine, SkipLines, SkipFooterLines,
                          SourceType, SourcePath, FilePattern, AfterAction, ArchivePath,
                          ScheduleType, IntervalMinutes, DailyTime, AutoPost, AutoPlaceOrder, RunAsUserId,
                          NotifyEmail, NotifyOnSuccess, IsActive, DisplayOrder, UpdatedByUserId)
                        VALUES (@Code, @Name, @Desc, @Dir, @Type, @Partner,
                                @Format, @Enc, @Delim, @Quote, @Header, @Skip, @SkipF,
                                @Src, @Path, @Pattern, @After, @Archive,
                                @Sched, @Interval, @Daily, @Post, @Place, @RunAs,
                                @Notify, @NotifyOk, @Active, @Order, @By);""", interfaceParams(def, actor));

                AuditService.log(tx, actor, "EDI_INTERFACE_CREATED", "EDI", def.interfaceCode, def.interfaceName);
            } else {
                Database.execute(tx, """

                        UPDATE dbo.m_edi_interface
                        SET InterfaceName = @Name, Description = @Desc, Direction = @Dir, DataType = @Type, PartnerCode = @Partner,
                            FileFormat = @Format, FileEncoding = @Enc, Delimiter = @Delim, QuoteChar = @Quote,
                            HasHeaderLine = @Header, SkipLines = @Skip, SkipFooterLines = @SkipF,
                            SourceType = @Src, SourcePath = @Path, FilePattern = @Pattern, AfterAction = @After, ArchivePath = @Archive,
                            ScheduleType = @Sched, IntervalMinutes = @Interval, DailyTime = @Daily,
                            AutoPost = @Post, AutoPlaceOrder = @Place, RunAsUserId = @RunAs,
                            NotifyEmail = @Notify, NotifyOnSuccess = @NotifyOk, IsActive = @Active, DisplayOrder = @Order,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @By
                        WHERE InterfaceCode = @Code;""", interfaceParams(def, actor));

                AuditService.log(tx, actor, "EDI_INTERFACE_UPDATED", "EDI", def.interfaceCode, def.interfaceName);
            }

            Database.execute(tx, "DELETE FROM dbo.m_edi_field WHERE InterfaceCode = @C;", p("@C", def.interfaceCode));

            var no = 1;
            for (var f : def.fields) {
                Database.execute(tx, """

                        INSERT INTO dbo.m_edi_field
                         (InterfaceCode, FieldNo, FieldName, TargetField, ColumnIndex, StartPos, FieldLength,
                          DataType, FieldFormat, IsRequired, DefaultValue, DisplayOrder)
                        VALUES (@C, @No, @Name, @Target, @Col, @Start, @Len, @Type, @Format, @Req, @Default, @Order);""",
                        p("@C", def.interfaceCode), p("@No", no), p("@Name", f.fieldName), p("@Target", f.targetField),
                        p("@Col", def.isFixedLength() ? null : f.columnIndex),
                        p("@Start", def.isFixedLength() ? f.startPos : null),
                        p("@Len", def.isFixedLength() ? f.fieldLength : null),
                        p("@Type", f.dataType), p("@Format", f.fieldFormat), p("@Req", f.isRequired),
                        p("@Default", f.defaultValue), p("@Order", no));
                no++;
            }
        });
    }

    private static Database.Param[] interfaceParams(EdiInterface d, User actor) {
        return new Database.Param[] {
            p("@Code", d.interfaceCode), p("@Name", d.interfaceName), p("@Desc", d.description),
            p("@Dir", d.direction), p("@Type", d.dataType), p("@Partner", d.partnerCode),
            p("@Format", d.fileFormat), p("@Enc", d.fileEncoding), p("@Delim", d.delimiter), p("@Quote", d.quoteChar),
            p("@Header", d.hasHeaderLine), p("@Skip", d.skipLines), p("@SkipF", d.skipFooterLines),
            p("@Src", d.sourceType), p("@Path", d.sourcePath), p("@Pattern", d.filePattern),
            p("@After", d.afterAction), p("@Archive", d.archivePath),
            p("@Sched", d.scheduleType), p("@Interval", d.intervalMinutes), p("@Daily", toTime(d.dailyTime)),
            p("@Post", d.autoPost), p("@Place", d.autoPlaceOrder), p("@RunAs", d.runAsUserId),
            p("@Notify", d.notifyEmail), p("@NotifyOk", d.notifyOnSuccess),
            p("@Active", d.isActive), p("@Order", d.displayOrder), p("@By", actor.userId),
        };
    }

    public void deleteInterface(User actor, String code) {
        requireAdmin(actor);

        db.inTransaction((DbTx tx) -> {
            var used = Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_edi_job_log WHERE InterfaceCode = @C;", p("@C", code));
            if (Conv.toInt(used) > 0)
                throw new BusinessException("実行ログが残っているため削除できません。無効にしてください。");

            Database.execute(tx, "DELETE FROM dbo.m_edi_field WHERE InterfaceCode = @C;", p("@C", code));
            Database.execute(tx, "DELETE FROM dbo.m_edi_interface WHERE InterfaceCode = @C;", p("@C", code));

            AuditService.log(tx, actor, "EDI_INTERFACE_DELETED", "EDI", code);
        });
    }

    /*================================================================
     * 実行
     *==============================================================*/

    /**
     * スケジュールが来ているインターフェースを実行する。
     * 複数のクライアントが同時に動いても二重処理にならないよう、DB 側で 1 件ずつ確保してから実行する。
     */
    public List<EdiJobLog> runDue(LocalDateTime now) {
        var results = new ArrayList<EdiJobLog>();
        var at = now != null ? now : LocalDateTime.now();

        while (true) {
            var code = claimNext(at);
            if (code == null) break;

            var def = getInterface(code);
            if (def == null) continue;

            results.add(execute(def, EdiCodes.TriggerSchedule, null));
        }

        return results;
    }

    public List<EdiJobLog> runDue() {
        return runDue(null);
    }

    /** 実行対象を 1 件だけ確保する。確保できたら次回予定を先に進めておく。 */
    private String claimNext(LocalDateTime at) {
        // 30 分以上「実行中」のままのものは、異常終了したとみなして再度実行できるようにする
        return db.queryFirst("""

                UPDATE TOP (1) dbo.m_edi_interface
                SET RunningSince = SYSDATETIME()
                OUTPUT INSERTED.InterfaceCode
                WHERE IsActive = 1
                  AND Direction = N'INBOUND'
                  AND ScheduleType <> N'MANUAL'
                  AND (NextRunAt IS NULL OR NextRunAt <= @At)
                  AND (RunningSince IS NULL OR RunningSince < DATEADD(MINUTE, -30, SYSDATETIME()));""",
                r -> r.getString(0), p("@At", at));
    }

    /** 1 件のインターフェースを手動で実行する。 */
    public EdiJobLog runNow(User actor, String interfaceCode) {
        requireOperator(actor);

        var def = getInterface(interfaceCode);
        if (def == null) throw new BusinessException("連携 '" + interfaceCode + "' が見つかりません。");

        var reason = def.unsupported();
        if (reason != null)
            throw new BusinessException(reason);

        return execute(def, EdiCodes.TriggerManual, actor);
    }

    /** 取得 → 読込 → 取込 → 後処理 → ログ → 通知。 */
    private EdiJobLog execute(EdiInterface def, String trigger, User runBy) {
        var job = new EdiJobLog();
        job.interfaceCode = def.interfaceCode;
        job.interfaceName = def.interfaceName;
        job.triggeredBy = trigger;
        job.startedAt = LocalDateTime.now();
        job.status = EdiCodes.StatusRunning;
        job.runByUserId = runBy != null ? runBy.userId : null;
        job.runByName = runBy != null ? runBy.userName : null;

        job.jobLogId = Conv.toInt(db.scalar("""

                INSERT INTO dbo.t_edi_job_log (InterfaceCode, TriggeredBy, StartedAt, Status, RunByUserId)
                OUTPUT INSERTED.JobLogId
                VALUES (@C, @T, @S, @Status, @U);""",
                p("@C", def.interfaceCode), p("@T", trigger), p("@S", job.startedAt),
                p("@Status", EdiCodes.StatusRunning), p("@U", runBy != null ? runBy.userId : null)));

        var actor = runBy != null ? runBy : master.getUser(def.runAsUserId);

        try {
            /* C# 版の不具合を修正: C# はジョブログを「実行中」で入れたあと、ここで例外を投げて抜けていた。
               ジョブが実行中のまま残り、連携も 30 分間「実行中」扱いで止まり、予定分のまとめ実行も中断する。
               失敗として記録し、通知まで行う。 */
            if (actor == null) throw new BusinessException("実行する利用者が見つかりません。");

            var reason = def.unsupported();
            if (reason != null)
                throw new BusinessException(reason);

            var files = collectFiles(def);
            job.fileCount = files.size();

            if (files.isEmpty()) {
                job.status = EdiCodes.StatusSuccess;
                job.message = "対象のファイルはありませんでした。";
            } else {
                for (var path : files) {
                    var fileLog = processFile(def, actor, job.jobLogId, path);
                    job.files.add(fileLog);
                    job.recordCount += fileLog.recordCount;
                    job.successCount += fileLog.successCount;
                    job.errorCount += fileLog.errorCount;
                }

                job.status = job.errorCount == 0
                        ? EdiCodes.StatusSuccess
                        : job.successCount > 0 ? EdiCodes.StatusPartial : EdiCodes.StatusFailed;

                job.message = job.fileCount + " ファイル / " + job.recordCount + " 行 : 取込 " + job.successCount
                        + " 件, エラー " + job.errorCount + " 件";
            }
        } catch (Exception ex) {
            job.status = EdiCodes.StatusFailed;
            job.message = typeName(ex) + " : " + messageOf(ex);
        }

        job.finishedAt = LocalDateTime.now();

        db.execute("""

                UPDATE dbo.t_edi_job_log
                SET FinishedAt = @F, Status = @Status, FileCount = @FC, RecordCount = @RC,
                    SuccessCount = @SC, ErrorCount = @EC, Message = @Msg
                WHERE JobLogId = @Id;""",
                p("@Id", job.jobLogId), p("@F", job.finishedAt), p("@Status", job.status),
                p("@FC", job.fileCount), p("@RC", job.recordCount), p("@SC", job.successCount),
                p("@EC", job.errorCount), p("@Msg", shorten(job.message, 1000)));

        db.execute("""

                UPDATE dbo.m_edi_interface
                SET LastRunAt = @At, LastStatus = @Status, RunningSince = NULL, NextRunAt = @Next
                WHERE InterfaceCode = @C;""",
                p("@C", def.interfaceCode), p("@At", job.finishedAt), p("@Status", job.status),
                p("@Next", calculateNextRun(def, job.finishedAt)));

        audit.log(actor, "EDI_RUN", "EDI", def.interfaceCode,
                def.interfaceName + " : " + EdiCodes.statusName(job.status) + " / " + job.message);

        notify(def, job);

        return job;
    }

    /** C# の ex.GetType().Name にあたる名前 (C# 版と同じ表示になるよう、よく出るものは C# の名前にする)。 */
    static String typeName(Throwable ex) {
        if (ex instanceof UncheckedIOException) return "IOException";
        if (ex instanceof IllegalStateException) return "InvalidOperationException";
        if (ex instanceof IllegalArgumentException) return "ArgumentException";
        if (ex instanceof kikan.core.data.DbException) return "SqlException";
        return ex.getClass().getSimpleName();
    }

    /** 次回の実行予定を求める。手動のみの場合は null。 */
    public static LocalDateTime calculateNextRun(EdiInterface def, LocalDateTime from) {
        switch (def.scheduleType == null ? "" : def.scheduleType) {
            case EdiCodes.ScheduleInterval: {
                var minutes = def.intervalMinutes != null && def.intervalMinutes > 0 ? def.intervalMinutes : 60;
                return from.plusMinutes(minutes);
            }

            case EdiCodes.ScheduleDaily: {
                if (def.dailyTime == null) return from.toLocalDate().plusDays(1).atStartOfDay();
                var today = from.toLocalDate().atStartOfDay().plus(def.dailyTime);
                return today.isAfter(from) ? today : today.plusDays(1);
            }

            default:
                return null;
        }
    }

    /*================================================================
     * 取得 (拡張枠 : 現在はフォルダのみ)
     *==============================================================*/

    private static List<String> collectFiles(EdiInterface def) {
        if (!EdiCodes.SourceLocalFolder.equals(def.sourceType))
            throw new BusinessException("取得方法 '" + EdiCodes.sourceTypeName(def.sourceType) + "' は未実装です。");

        if (!directoryExists(def.sourcePath))
            throw new BusinessException("取得元のフォルダが見つかりません : " + def.sourcePath);

        var matcher = wildcard(def.filePattern);
        var files = new ArrayList<String>();
        try (var stream = Files.list(Path.of(def.sourcePath))) {
            stream.filter(Files::isRegularFile)
                  .filter(f -> matcher.matcher(f.getFileName().toString()).matches())
                  .forEach(f -> files.add(f.toString()));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        files.sort(String.CASE_INSENSITIVE_ORDER);
        return files;
    }

    /** C# の Directory.GetFiles の検索パターン (* と ?、大文字小文字を区別しない)。 */
    static Pattern wildcard(String pattern) {
        var sb = new StringBuilder();
        for (var c : (pattern == null ? "*" : pattern).toCharArray()) {
            switch (c) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append(".?");
                default -> sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(sb.toString(), Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.DOTALL);
    }

    /*================================================================
     * ファイル 1 件の処理
     *==============================================================*/

    private EdiFileLog processFile(EdiInterface def, User actor, int jobLogId, String path) {
        var file = Path.of(path);
        var log = new EdiFileLog();
        log.jobLogId = jobLogId;
        log.fileName = file.getFileName().toString();
        log.filePath = path;
        log.fileSize = fileLength(file);
        log.processedAt = LocalDateTime.now();
        log.status = EdiCodes.StatusSuccess;

        try {
            log.sha256 = EvidenceService.computeSha256(path);

            var records = EdiFileReader.read(path, def);
            log.recordCount = records.size();

            ImportResult result = switch (def.dataType == null ? "" : def.dataType) {
                case EdiCodes.DataPurchaseOrder -> importPurchaseOrders(def, actor, records);
                case EdiCodes.DataOrderReceipt -> importOrderReceipts(def, actor, records);
                default -> throw new BusinessException("データ種別 '" + def.dataType + "' に対応する取込処理がありません。");
            };

            log.successCount = result.success();
            log.errors = result.errors();
            log.errorCount = result.errors().size();
            log.status = result.errors().isEmpty()
                    ? EdiCodes.StatusSuccess
                    : result.success() > 0 ? EdiCodes.StatusPartial : EdiCodes.StatusFailed;
        } catch (Exception ex) {
            log.status = EdiCodes.StatusFailed;
            log.message = typeName(ex) + " : " + messageOf(ex);
            log.errorCount = Math.max(1, log.errorCount);
        }

        // 取込に成功したファイルだけを移動・削除する (失敗したファイルは原因調査のため残す)
        if (!EdiCodes.StatusFailed.equals(log.status)) {
            try {
                log.archivedPath = afterProcess(def, path);
            } catch (Exception ex) {
                log.message = join(log.message, "後処理に失敗 : " + messageOf(ex));
            }
        }

        saveFileLog(log);
        return log;
    }

    private static long fileLength(Path file) {
        try {
            return Files.exists(file) ? Files.size(file) : 0;
        } catch (IOException ex) {
            return 0;
        }
    }

    /** 取込の結果 (C# のタプル (int Success, List&lt;EdiError&gt; Errors))。 */
    private record ImportResult(int success, List<EdiError> errors) { }

    private static String afterProcess(EdiInterface def, String path) throws IOException {
        switch (def.afterAction == null ? "" : def.afterAction) {
            case EdiCodes.AfterDelete:
                Files.deleteIfExists(Path.of(path));
                return null;

            case EdiCodes.AfterMove: {
                var dir = def.archivePath;
                Files.createDirectories(Path.of(dir));

                var fileName = Path.of(path).getFileName().toString();
                var dot = fileName.lastIndexOf('.');
                var name = dot > 0 ? fileName.substring(0, dot) : fileName;
                var ext = dot > 0 ? fileName.substring(dot) : "";
                var dest = Path.of(dir, name + "_" + Fmt.d(LocalDateTime.now(), "yyyyMMddHHmmss") + ext).toString();

                Files.move(Path.of(path), Path.of(dest), StandardCopyOption.REPLACE_EXISTING);
                return dest;
            }

            default:
                return null;
        }
    }

    private void saveFileLog(EdiFileLog log) {
        log.fileLogId = Conv.toInt(db.scalar("""

                INSERT INTO dbo.t_edi_file_log
                 (JobLogId, FileName, FilePath, FileSize, Sha256, Status, RecordCount, SuccessCount, ErrorCount,
                  ArchivedPath, Message, ProcessedAt)
                OUTPUT INSERTED.FileLogId
                VALUES (@Job, @Name, @Path, @Size, @Hash, @Status, @RC, @SC, @EC, @Archive, @Msg, @At);""",
                p("@Job", log.jobLogId), p("@Name", shorten(log.fileName, 260)), p("@Path", shorten(log.filePath, 500)),
                p("@Size", log.fileSize), p("@Hash", log.sha256), p("@Status", log.status),
                p("@RC", log.recordCount), p("@SC", log.successCount), p("@EC", log.errorCount),
                p("@Archive", shorten(log.archivedPath, 500)), p("@Msg", shorten(log.message, 1000)),
                p("@At", log.processedAt)));

        for (var e : log.errors.stream().limit(500).toList()) {
            db.execute("""

                    INSERT INTO dbo.t_edi_error (FileLogId, [LineNo], FieldName, RawValue, Message)
                    VALUES (@F, @L, @Field, @Raw, @Msg);""",
                    p("@F", log.fileLogId), p("@L", e.lineNo), p("@Field", shorten(e.fieldName, 60)),
                    p("@Raw", shorten(e.rawValue, 200)), p("@Msg", shorten(e.message, 500)));
        }
    }

    /*================================================================
     * 取込 : 発注データ
     *==============================================================*/

    /**
     * 発注データを取り込む。先方伝票番号 (EXTERNAL_NO) で行をまとめ、1 伝票 = 1 発注にする。
     * 同じ取引先・同じ伝票番号が既に取り込まれている場合は読み飛ばす (再取込の防止)。
     */
    private ImportResult importPurchaseOrders(EdiInterface def, User actor, List<EdiRecord> records) {
        var errors = new ArrayList<EdiError>();
        var success = 0;

        var accounts = new TreeMap<String, Account>(String.CASE_INSENSITIVE_ORDER);
        for (var a : master.listAccounts(false, true)) putUnique(accounts, a.accountCode, a);
        var partners = new TreeMap<String, Partner>(String.CASE_INSENSITIVE_ORDER);
        for (var x : master.listPartners(false)) putUnique(partners, x.partnerCode, x);
        var depts = new TreeMap<String, Department>(String.CASE_INSENSITIVE_ORDER);
        for (var d : master.listDepartments(false, true)) putUnique(depts, d.deptCode, d);
        var taxes = new TreeMap<String, TaxClass>(String.CASE_INSENSITIVE_ORDER);
        for (var t : master.listTaxClasses(false)) putUnique(taxes, t.taxCode, t);

        var defaultAccount = master.getConfig("EDI_DEFAULT_ORDER_ACCOUNT", "6250");
        var defaultTax = "T10";

        // 行の変換に失敗したものは、その時点で除外する
        var usable = new ArrayList<EdiRecord>();
        for (var r : records) {
            if (r.hasError()) {
                errors.addAll(r.errors);
                continue;
            }
            usable.add(r);
        }

        // GroupBy (キーの比較は大文字小文字を区別する。出てきた順)
        var groups = new LinkedHashMap<String, List<EdiRecord>>();
        for (var r : usable) {
            var key = r.text(EdiCodes.Target.ExternalNo);
            groups.computeIfAbsent(key != null ? key : "", k -> new ArrayList<>()).add(r);
        }

        for (var group : groups.entrySet()) {
            var externalNo = group.getKey();
            var first = group.getValue().get(0);

            if (NetParse.isBlank(externalNo)) {
                errors.add(error(first, EdiCodes.Target.ExternalNo, "先方伝票番号が空のため取り込めません。"));
                continue;
            }

            var partnerText = first.text(EdiCodes.Target.PartnerCode);
            var partnerCode = partnerText != null ? partnerText : def.partnerCode != null ? def.partnerCode : "";
            var partner = partners.get(partnerCode);
            if (partner == null) {
                errors.add(error(first, EdiCodes.Target.PartnerCode, "取引先コード '" + partnerCode + "' がマスタにありません。"));
                continue;
            }

            var already = db.queryFirst(
                    "SELECT OrderNo FROM dbo.t_purchase_order WHERE PartnerCode = @P AND ExternalNo = @E;",
                    r -> r.getString(0), p("@P", partner.partnerCode), p("@E", externalNo));
            if (already != null) {
                errors.add(error(first, EdiCodes.Target.ExternalNo,
                        "伝票番号 '" + externalNo + "' は既に " + already + " として取り込まれています。"));
                continue;
            }

            var orderDate = first.date(EdiCodes.Target.OrderDate);
            if (orderDate == null) {
                errors.add(error(first, EdiCodes.Target.OrderDate, "発注日を読み取れません。"));
                continue;
            }

            var deptText = first.text(EdiCodes.Target.DeptCode);
            var deptCode = deptText != null ? deptText : actor.deptCode;
            if (!depts.containsKey(deptCode)) {
                errors.add(error(first, EdiCodes.Target.DeptCode, "部門コード '" + deptCode + "' がマスタにありません。"));
                continue;
            }

            var po = new PurchaseOrder();
            po.partnerCode = partner.partnerCode;
            po.deptCode = deptCode;
            var title = first.text(EdiCodes.Target.Title);
            po.title = title != null ? title : "EDI 取込 " + externalNo;
            po.orderDate = orderDate;
            po.deliveryDate = first.date(EdiCodes.Target.DeliveryDate);
            po.deliveryPlace = first.text(EdiCodes.Target.DeliveryPlace);
            po.remarks = join(first.text(EdiCodes.Target.Remarks), "EDI 連携 " + def.interfaceCode + " / 伝票 " + externalNo);
            po.status = Codes.PoDraft;

            var lineError = false;
            for (var r : group.getValue()) {
                var itemName = r.text(EdiCodes.Target.ItemName);
                if (NetParse.isBlank(itemName)) {
                    errors.add(error(r, EdiCodes.Target.ItemName, "品名が空です。"));
                    lineError = true;
                    continue;
                }

                var qty = r.decimal(EdiCodes.Target.Quantity);
                if (qty.signum() <= 0) {
                    errors.add(error(r, EdiCodes.Target.Quantity, "数量が 0 以下です。"));
                    lineError = true;
                    continue;
                }

                var accountText = r.text(EdiCodes.Target.AccountCode);
                var accountCode = accountText != null ? accountText : defaultAccount;
                var account = accounts.get(accountCode);
                if (account == null || account.isControl) {
                    errors.add(error(r, EdiCodes.Target.AccountCode, "計上科目 '" + accountCode + "' が使えません。"));
                    lineError = true;
                    continue;
                }

                var taxText = r.text(EdiCodes.Target.TaxCode);
                var taxCode = taxText != null ? taxText : defaultTax;
                if (!taxes.containsKey(taxCode)) {
                    errors.add(error(r, EdiCodes.Target.TaxCode, "税区分 '" + taxCode + "' がマスタにありません。"));
                    lineError = true;
                    continue;
                }

                var line = new PurchaseOrderLine();
                line.itemName = itemName;
                line.spec = r.text(EdiCodes.Target.Spec);
                line.quantity = qty;
                line.unitName = r.text(EdiCodes.Target.UnitName);
                line.unitPrice = r.decimal(EdiCodes.Target.UnitPrice);
                line.accountCode = accountCode;
                line.deptCode = deptCode;
                line.taxCode = taxCode;
                po.lines.add(line);
            }

            if (lineError || po.lines.isEmpty()) {
                if (po.lines.isEmpty())
                    errors.add(error(first, null, "伝票 '" + externalNo + "' に有効な明細がありません。"));
                continue;
            }

            try {
                var orderId = order.save(actor, po);

                db.execute("UPDATE dbo.t_purchase_order SET ExternalNo = @E WHERE PurchaseOrderId = @Id;",
                        p("@E", externalNo), p("@Id", orderId));

                if (def.autoPlaceOrder) order.placeOrder(actor, orderId);

                success++;
            } catch (BusinessException ex) {
                errors.add(error(first, null, "伝票 '" + externalNo + "' : " + ex.getMessage()));
            }
        }

        return new ImportResult(success, errors);
    }

    /** C# の ToDictionary と同じく、キーが重なったら例外にする。 */
    private static <V> void putUnique(Map<String, V> map, String key, V value) {
        if (map.containsKey(key)) throw new IllegalArgumentException("An item with the same key has already been added. Key: " + key);
        map.put(key, value);
    }

    /*================================================================
     * 取込 : 検収データ
     *==============================================================*/

    private record FoundOrder(int id, String status) { }

    /** 検収データを取り込み、発注番号で特定した発注を検収する (仕訳と債務が発生する)。 */
    private ImportResult importOrderReceipts(EdiInterface def, User actor, List<EdiRecord> records) {
        var errors = new ArrayList<EdiError>();
        var success = 0;

        for (var r : records) {
            if (r.hasError()) {
                errors.addAll(r.errors);
                continue;
            }

            var orderNo = r.text(EdiCodes.Target.OrderNo);
            if (NetParse.isBlank(orderNo)) {
                errors.add(error(r, EdiCodes.Target.OrderNo, "発注番号が空です。"));
                continue;
            }

            var receivedDate = r.date(EdiCodes.Target.ReceivedDate);
            if (receivedDate == null) {
                errors.add(error(r, EdiCodes.Target.ReceivedDate, "検収日を読み取れません。"));
                continue;
            }

            var found = db.queryFirst(
                    "SELECT PurchaseOrderId, Status FROM dbo.t_purchase_order WHERE OrderNo = @No;",
                    x -> new FoundOrder(x.getInt(0), x.getString(1)), p("@No", orderNo));

            if (found == null) {
                errors.add(error(r, EdiCodes.Target.OrderNo, "発注番号 '" + orderNo + "' が見つかりません。"));
                continue;
            }

            if (!Codes.PoOrdered.equals(found.status())) {
                errors.add(error(r, EdiCodes.Target.OrderNo,
                        orderNo + " : ステータスが「" + Codes.orderStatusName(found.status()) + "」のため検収できません。"));
                continue;
            }

            try {
                order.receive(actor, found.id(), receivedDate,
                        join(r.text(EdiCodes.Target.ReceiptNote), "EDI 連携 " + def.interfaceCode + " により検収"),
                        def.autoPost);
                success++;
            } catch (BusinessException ex) {
                errors.add(error(r, null, orderNo + " : " + ex.getMessage()));
            }
        }

        return new ImportResult(success, errors);
    }

    /*================================================================
     * 失敗通知
     *==============================================================*/

    private void notify(EdiInterface def, EdiJobLog job) {
        var shouldNotify = job.isFailure() || (def.notifyOnSuccess && EdiCodes.StatusSuccess.equals(job.status));
        if (!shouldNotify) return;

        var addresses = new ArrayList<>(def.notifyAddresses());
        if (addresses.isEmpty()) addresses = new ArrayList<>(mail.defaultRecipients());

        var subject = "[" + EdiCodes.statusName(job.status) + "] EDI 連携 " + def.interfaceName + " (" + def.interfaceCode + ")";
        var body = buildNotificationBody(def, job);

        var result = mail.send(addresses, subject, body);

        var status = result.sent() ? EdiCodes.NotifySent
                : result.errorMessage() == null ? EdiCodes.NotifySkipped
                : addresses.isEmpty() || !mail.isConfigured() ? EdiCodes.NotifySkipped
                : EdiCodes.NotifyFailed;

        var to = shorten(String.join(", ", addresses), 400);
        db.execute("""

                INSERT INTO dbo.t_edi_notification (JobLogId, ToAddress, Subject, Body, Status, SentAt, ErrorMessage)
                VALUES (@Job, @To, @Subject, @Body, @Status, @SentAt, @Err);""",
                p("@Job", job.jobLogId), p("@To", to != null ? to : ""),
                p("@Subject", shorten(subject, 200)), p("@Body", body), p("@Status", status),
                p("@SentAt", result.sent() ? LocalDateTime.now() : null), p("@Err", shorten(result.errorMessage(), 1000)));
    }

    /** 通知メールの本文。エラーの中身が分かるように、先頭 20 件を並べる。 */
    public static String buildNotificationBody(EdiInterface def, EdiJobLog job) {
        var nl = "\r\n";
        var sb = new StringBuilder();
        sb.append("EDI 連携の実行結果をお知らせします。").append(nl);
        sb.append(nl);
        sb.append("連携        : ").append(def.interfaceName).append(" (").append(def.interfaceCode).append(")").append(nl);
        sb.append("データ種別  : ").append(nz(def.dataTypeName())).append(nl);
        sb.append("取得元      : ").append(def.sourcePath).append("\\").append(def.filePattern).append(nl);
        sb.append("実行の契機  : ").append(job.triggeredByName()).append(nl);
        sb.append("開始 / 終了 : ").append(Fmt.d(job.startedAt, "yyyy/MM/dd HH:mm:ss"))
          .append(" 〜 ").append(Fmt.d(job.finishedAt, "yyyy/MM/dd HH:mm:ss")).append(nl);
        sb.append("結果        : ").append(nz(EdiCodes.statusName(job.status))).append(nl);
        sb.append("件数        : ファイル ").append(job.fileCount).append(" / 行 ").append(job.recordCount)
          .append(" / 取込 ").append(job.successCount).append(" / エラー ").append(job.errorCount).append(nl);
        if (!NetParse.isBlank(job.message))
            sb.append("メッセージ  : ").append(job.message).append(nl);

        for (var file : job.files) {
            sb.append(nl);
            sb.append("--- ").append(file.fileName).append(" (").append(nz(EdiCodes.statusName(file.status))).append(") ---").append(nl);
            sb.append("  行 ").append(file.recordCount).append(" / 取込 ").append(file.successCount)
              .append(" / エラー ").append(file.errorCount).append(nl);
            if (!NetParse.isBlank(file.message)) sb.append("  ").append(file.message).append(nl);

            for (var e : file.errors.stream().limit(20).toList())
                sb.append("  ").append(e).append(nl);

            if (file.errors.size() > 20)
                sb.append("  ... 他 ").append(file.errors.size() - 20).append(" 件 (詳細はアプリの EDI 実行ログを参照してください)").append(nl);
        }

        sb.append(nl);
        sb.append("※ このメールはシステムが自動送信しています。").append(nl);
        return sb.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    /*================================================================
     * 実行ログの参照
     *==============================================================*/

    private static final String JobSelect = """

            SELECT j.JobLogId, j.InterfaceCode, i.InterfaceName, j.TriggeredBy, j.StartedAt, j.FinishedAt,
                   j.Status, j.FileCount, j.RecordCount, j.SuccessCount, j.ErrorCount, j.Message,
                   j.RunByUserId, u.UserName AS RunByName
            FROM dbo.t_edi_job_log j
            INNER JOIN dbo.m_edi_interface i ON i.InterfaceCode = j.InterfaceCode
            LEFT JOIN dbo.m_user u ON u.UserId = j.RunByUserId""";

    private static EdiJobLog mapJob(Row r) throws SQLException {
        var j = new EdiJobLog();
        j.jobLogId = r.getInt("JobLogId");
        j.interfaceCode = r.getString("InterfaceCode");
        j.interfaceName = r.getStringOrNull("InterfaceName");
        j.triggeredBy = r.getString("TriggeredBy");
        j.startedAt = r.getDateTime("StartedAt");
        j.finishedAt = r.getDateTimeOrNull("FinishedAt");
        j.status = r.getString("Status");
        j.fileCount = r.getInt("FileCount");
        j.recordCount = r.getInt("RecordCount");
        j.successCount = r.getInt("SuccessCount");
        j.errorCount = r.getInt("ErrorCount");
        j.message = r.getStringOrNull("Message");
        j.runByUserId = r.getIntOrNull("RunByUserId");
        j.runByName = r.getStringOrNull("RunByName");
        return j;
    }

    public List<EdiJobLog> searchJobs(EdiLogFilter f) {
        return db.query(JobSelect + """

                WHERE (@From IS NULL OR j.StartedAt >= @From)
                  AND (@To IS NULL OR j.StartedAt < DATEADD(DAY, 1, @To))
                  AND (@Code IS NULL OR j.InterfaceCode = @Code)
                  AND (@Status IS NULL OR j.Status = @Status)
                  AND (@FailureOnly = 0 OR j.Status IN (N'FAILED', N'PARTIAL'))
                ORDER BY j.StartedAt DESC, j.JobLogId DESC;""",
                EdiService::mapJob,
                p("@From", f.from != null ? f.from.atStartOfDay() : null),
                p("@To", f.to != null ? f.to.atStartOfDay() : null),
                p("@Code", f.interfaceCode),
                p("@Status", f.status), p("@FailureOnly", f.failureOnly));
    }

    public EdiJobLog getJob(int jobLogId) {
        var job = db.queryFirst(JobSelect + " WHERE j.JobLogId = @Id;", EdiService::mapJob, p("@Id", jobLogId));
        if (job == null) return null;

        job.files = new ArrayList<>(db.query("""

                SELECT FileLogId, JobLogId, FileName, FilePath, FileSize, Sha256, Status,
                       RecordCount, SuccessCount, ErrorCount, ArchivedPath, Message, ProcessedAt
                FROM dbo.t_edi_file_log WHERE JobLogId = @Id ORDER BY FileLogId;""", r -> {
            var x = new EdiFileLog();
            x.fileLogId = r.getInt("FileLogId");
            x.jobLogId = r.getInt("JobLogId");
            x.fileName = r.getString("FileName");
            x.filePath = r.getString("FilePath");
            x.fileSize = r.getLong("FileSize");
            x.sha256 = r.getStringOrNull("Sha256");
            x.status = r.getString("Status");
            x.recordCount = r.getInt("RecordCount");
            x.successCount = r.getInt("SuccessCount");
            x.errorCount = r.getInt("ErrorCount");
            x.archivedPath = r.getStringOrNull("ArchivedPath");
            x.message = r.getStringOrNull("Message");
            x.processedAt = r.getDateTime("ProcessedAt");
            return x;
        }, p("@Id", jobLogId)));

        for (var file : job.files) {
            file.errors = new ArrayList<>(db.query("""

                    SELECT EdiErrorId, FileLogId, [LineNo], FieldName, RawValue, Message
                    FROM dbo.t_edi_error WHERE FileLogId = @Id ORDER BY [LineNo], EdiErrorId;""", r -> {
                var e = new EdiError();
                e.ediErrorId = r.getInt("EdiErrorId");
                e.fileLogId = r.getInt("FileLogId");
                e.lineNo = r.getInt("LineNo");
                e.fieldName = r.getStringOrNull("FieldName");
                e.rawValue = r.getStringOrNull("RawValue");
                e.message = r.getString("Message");
                return e;
            }, p("@Id", file.fileLogId)));
        }

        return job;
    }

    public List<EdiNotification> listNotifications(int jobLogId) {
        return db.query("""

                SELECT NotificationId, JobLogId, ToAddress, Subject, Body, Status, SentAt, ErrorMessage, CreatedAt
                FROM dbo.t_edi_notification WHERE JobLogId = @Id ORDER BY NotificationId;""", r -> {
            var n = new EdiNotification();
            n.notificationId = r.getInt("NotificationId");
            n.jobLogId = r.getInt("JobLogId");
            n.toAddress = r.getString("ToAddress");
            n.subject = r.getString("Subject");
            n.body = r.getString("Body");
            n.status = r.getString("Status");
            n.sentAt = r.getDateTimeOrNull("SentAt");
            n.errorMessage = r.getStringOrNull("ErrorMessage");
            n.createdAt = r.getDateTime("CreatedAt");
            return n;
        }, p("@Id", jobLogId));
    }

    /** 通知の再送。設定を直したあとに送り直すために使う。 */
    public MailResult resendNotification(User actor, int notificationId) {
        requireOperator(actor);

        var n = db.queryFirst("""

                SELECT NotificationId, JobLogId, ToAddress, Subject, Body, Status, SentAt, ErrorMessage, CreatedAt
                FROM dbo.t_edi_notification WHERE NotificationId = @Id;""", r -> {
            var x = new EdiNotification();
            x.notificationId = r.getInt("NotificationId");
            x.jobLogId = r.getInt("JobLogId");
            x.toAddress = r.getString("ToAddress");
            x.subject = r.getString("Subject");
            x.body = r.getString("Body");
            x.status = r.getString("Status");
            return x;
        }, p("@Id", notificationId));
        if (n == null) throw new BusinessException("対象の通知が見つかりません。");

        var result = mail.send(MailNotifier.split(n.toAddress), n.subject, n.body);

        db.execute("""

                UPDATE dbo.t_edi_notification
                SET Status = @Status, SentAt = @SentAt, ErrorMessage = @Err
                WHERE NotificationId = @Id;""",
                p("@Id", notificationId),
                p("@Status", result.sent() ? EdiCodes.NotifySent : EdiCodes.NotifyFailed),
                p("@SentAt", result.sent() ? LocalDateTime.now() : null),
                p("@Err", shorten(result.errorMessage(), 1000)));

        audit.log(actor, "EDI_NOTIFICATION_RESENT", "EDI", String.valueOf(notificationId),
                result.sent() ? "送信成功" : result.errorMessage() != null ? result.errorMessage() : "送信失敗");

        return result;
    }

    /*================================================================
     * 権限・ヘルパー
     *==============================================================*/

    /** 連携の定義を変更できるのはシステム管理者だけ。 */
    private static void requireAdmin(User actor) {
        if (!actor.isAdmin())
            throw new BusinessException("EDI 連携の設定を変更する権限がありません。");
    }

    /** 手動実行・再送は経理とシステム管理者。 */
    private static void requireOperator(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("EDI 連携を実行する権限がありません。経理担当者に依頼してください。");
    }

    private static EdiError error(EdiRecord record, String field, String message) {
        var e = new EdiError();
        e.lineNo = record.lineNo;
        e.fieldName = field;
        e.rawValue = record.rawLine.length() <= 200 ? record.rawLine : record.rawLine.substring(0, 200);
        e.message = message;
        return e;
    }

    private static String shorten(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }

    private static String join(String a, String b) {
        return NetParse.isBlank(a) ? b : a + " / " + b;
    }

    /** C# の ex.Message (null にならない)。 */
    static String messageOf(Throwable ex) {
        if (ex instanceof UncheckedIOException u && u.getCause() != null) ex = u.getCause();
        return ex.getMessage() != null ? ex.getMessage() : ex.getClass().getName();
    }
}
