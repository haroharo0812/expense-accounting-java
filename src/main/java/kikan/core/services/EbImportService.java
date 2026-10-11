package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.EbCandidate;
import kikan.core.models.EbCodes;
import kikan.core.models.EbField;
import kikan.core.models.EbFormat;
import kikan.core.models.EbImport;
import kikan.core.models.EbImportResult;
import kikan.core.models.EbLine;
import kikan.core.models.Invoice;
import kikan.core.models.PartnerAccount;
import kikan.core.models.Receipt;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

import static kikan.core.data.Database.p;

/**
 * EB データ (銀行の入出金明細) の取り込み。
 *
 * <pre>
 * 流れ
 *   1. 形式 (レイアウト) を選んでファイルを読む         → t_eb_import / t_eb_line
 *   2. 振込依頼人名から取引先を突き止める               → MatchStatus
 *        ・名義 (と分かれば口座) が完全一致 → AUTO
 *        ・一致しない                       → UNKNOWN
 *   3. 不明な行は候補を出し、人が選んで確定する         → CONFIRMED
 *        このとき名義を m_partner_account に覚える (次回から AUTO になる)
 *   4. 相手の決まった行から入金伝票を作る               → t_receipt
 * </pre>
 *
 * 入金伝票の作成は既存の {@link ReceiptService} を通す。
 * 消込のルールを二重に持たないため。
 */
public final class EbImportService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final InvoiceService invoice;
    private final ReceiptService receipt;

    public EbImportService(Database db, AuditService audit, MasterService master,
                           InvoiceService invoice, ReceiptService receipt) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.invoice = invoice;
        this.receipt = receipt;
    }

    private static void requireAccounting(User actor) {
        if (actor == null || !actor.isAccountingStaff())
            throw new BusinessException("この操作は経理または管理者だけが行えます。");
    }

    /*================================================================
     * 形式 (レイアウト)
     *==============================================================*/

    private static final String FormatSelect = """

            SELECT FormatCode, FormatName, Description, FileFormat, FileEncoding, Delimiter, QuoteChar,
                   LengthUnit, HasHeaderLine, SkipLines, SkipFooterLines,
                   RecordTypePos, RecordTypeLen, DataRecordValue, HeaderRecordValue,
                   DateFormat, CenturyPivot, DepositValue, WithdrawValue,
                   DepositAccountCode, IsDefault, IsActive
            FROM dbo.m_eb_format""";

    private static EbFormat mapFormat(Row r) throws SQLException {
        var f = new EbFormat();
        f.formatCode = r.getString("FormatCode");
        f.formatName = r.getString("FormatName");
        f.description = r.getStringOrNull("Description");
        f.fileFormat = r.getString("FileFormat");
        f.fileEncoding = r.getString("FileEncoding");
        f.delimiter = r.getStringOrNull("Delimiter");
        f.quoteChar = r.getStringOrNull("QuoteChar");
        f.lengthUnit = r.getString("LengthUnit");
        f.hasHeaderLine = r.getBool("HasHeaderLine");
        f.skipLines = r.getInt("SkipLines");
        f.skipFooterLines = r.getInt("SkipFooterLines");
        f.recordTypePos = r.getIntOrNull("RecordTypePos");
        f.recordTypeLen = r.getIntOrNull("RecordTypeLen");
        f.dataRecordValue = r.getStringOrNull("DataRecordValue");
        f.headerRecordValue = r.getStringOrNull("HeaderRecordValue");
        f.dateFormat = r.getString("DateFormat");
        f.centuryPivot = r.getInt("CenturyPivot");
        f.depositValue = r.getStringOrNull("DepositValue");
        f.withdrawValue = r.getStringOrNull("WithdrawValue");
        f.depositAccountCode = r.getStringOrNull("DepositAccountCode");
        f.isDefault = r.getBool("IsDefault");
        f.isActive = r.getBool("IsActive");
        return f;
    }

    private static EbField mapField(Row r) throws SQLException {
        var f = new EbField();
        f.formatCode = r.getString("FormatCode");
        f.fieldNo = r.getInt("FieldNo");
        f.recordType = r.getString("RecordType");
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

    public List<EbFormat> listFormats(boolean activeOnly) {
        var list = db.query(FormatSelect + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY CASE WHEN IsDefault = 1 THEN 0 ELSE 1 END, FormatName;""",
                EbImportService::mapFormat, p("@ActiveOnly", activeOnly));

        for (var f : list) f.fields = listFields(f.formatCode);
        return list;
    }

    public List<EbFormat> listFormats() {
        return listFormats(true);
    }

    public List<EbField> listFields(String formatCode) {
        return new ArrayList<>(db.query("""

                SELECT FormatCode, FieldNo, RecordType, FieldName, TargetField, ColumnIndex, StartPos,
                       FieldLength, DataType, FieldFormat, IsRequired, DefaultValue, DisplayOrder
                FROM dbo.m_eb_field
                WHERE FormatCode = @Code
                ORDER BY RecordType DESC, DisplayOrder, FieldNo;""", EbImportService::mapField, p("@Code", formatCode)));
    }

    public EbFormat getFormat(String formatCode) {
        var f = db.queryFirst(FormatSelect + " WHERE FormatCode = @Code;", EbImportService::mapFormat, p("@Code", formatCode));
        if (f != null) f.fields = listFields(formatCode);
        return f;
    }

    /** 既定の形式。無ければ最初のもの。 */
    public EbFormat defaultFormat() {
        return listFormats().stream().findFirst().orElse(null);
    }

    /** 形式の入力チェック。画面にそのまま出せる形で返す。 */
    public List<ValidationIssue> validateFormat(EbFormat format) {
        var issues = new ArrayList<ValidationIssue>();

        java.util.function.BiConsumer<String, String> error = (target, message) ->
                issues.add(new ValidationIssue(true, target, message));

        java.util.function.BiConsumer<String, String> warn = (target, message) ->
                issues.add(new ValidationIssue(false, target, message));

        if (NetParse.isBlank(format.formatCode)) error.accept("形式コード", "入力してください。");
        if (NetParse.isBlank(format.formatName)) error.accept("形式名", "入力してください。");

        if (!Arrays.asList(EbCodes.FileFormats).contains(format.fileFormat)) error.accept("ファイルの形", "不正な値です。");
        if (!Arrays.asList(EbCodes.LengthUnits).contains(format.lengthUnit)) error.accept("桁の数え方", "不正な値です。");

        var data = format.dataFields();
        if (data.isEmpty()) error.accept("項目", "明細の項目が 1 つもありません。");

        if (data.stream().noneMatch(f -> EbCodes.Amount.equals(f.targetField)))
            error.accept("項目", "取引金額 (AMOUNT) の項目が要ります。");

        if (data.stream().noneMatch(f -> EbCodes.ValueDate.equals(f.targetField)))
            error.accept("項目", "勘定日 (VALUE_DATE) の項目が要ります。");

        if (data.stream().noneMatch(f -> EbCodes.PayerName.equals(f.targetField)))
            warn.accept("項目", "振込依頼人名 (PAYER_NAME) がありません。取引先の自動判定ができません。");

        if (data.stream().noneMatch(f -> EbCodes.InOut.equals(f.targetField)))
            warn.accept("項目", "入払区分 (INOUT) がありません。すべての行を入金として扱います。");

        /*--- 同じ受け皿を 2 つの項目に割り付けない ---*/
        var byTarget = new LinkedHashMap<List<String>, Integer>();
        for (var f : format.fields) byTarget.merge(Arrays.asList(f.recordType, f.targetField), 1, Integer::sum);
        for (var group : byTarget.entrySet()) {
            if (group.getValue() > 1)
                error.accept("項目", EbCodes.targetName(group.getKey().get(1)) + " が " + group.getValue() + " 回出てきます。");
        }

        /*--- 位置の指定 ---*/
        for (var f : format.fields) {
            if (format.isFixedLength()) {
                if (f.startPos == null || f.startPos <= 0 || f.fieldLength == null || f.fieldLength <= 0)
                    error.accept(f.fieldName, "開始位置と長さを入れてください。");
            } else if (f.columnIndex == null || f.columnIndex < 0) {
                error.accept(f.fieldName, "列の位置を入れてください。");
            }
        }

        /*--- 固定長は桁の重なりを見る。位置のずれは黙って間違った値を拾うので、必ず知らせる ---*/
        if (format.isFixedLength()) {
            var byRecord = new LinkedHashMap<String, List<EbField>>();
            for (var f : format.fields) byRecord.computeIfAbsent(f.recordType, k -> new ArrayList<>()).add(f);

            for (var group : byRecord.values()) {
                var sorted = group.stream().filter(f -> f.startPos != null && f.startPos > 0 && f.fieldLength != null && f.fieldLength > 0)
                        .sorted(Comparator.comparingInt((EbField f) -> f.startPos)).toList();

                for (var i = 1; i < sorted.size(); i++) {
                    if (sorted.get(i).startPos <= sorted.get(i - 1).endPos()) {
                        warn.accept(sorted.get(i).fieldName,
                                sorted.get(i - 1).fieldName + " (" + sorted.get(i - 1).startPos + "〜" + sorted.get(i - 1).endPos()
                                        + ") と桁が重なっています。");
                    }
                }
            }

            if (format.usesRecordType() && (format.recordTypePos == null || format.recordTypePos <= 0))
                error.accept("レコード区分", "位置を入れてください。");
        }

        return issues;
    }

    public void saveFormat(User actor, EbFormat format) {
        requireAccounting(actor);

        var errors = validateFormat(format).stream().filter(i -> i.isError).toList();
        if (!errors.isEmpty())
            throw new BusinessException(String.join("\n", errors.stream().map(e -> "[" + e.target + "] " + e.message).toList()));

        db.inTransaction((DbTx tx) -> {
            var exists = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.m_eb_format WHERE FormatCode = @Code;",
                    p("@Code", format.formatCode))) > 0;

            var prm = new Database.Param[] {
                p("@Code", format.formatCode),
                p("@Name", format.formatName),
                p("@Desc", blank(format.description)),
                p("@Fmt", format.fileFormat),
                p("@Enc", format.fileEncoding),
                p("@Delim", blank(format.delimiter)),
                p("@Quote", blank(format.quoteChar)),
                p("@Unit", format.lengthUnit),
                p("@Head", format.hasHeaderLine),
                p("@Skip", format.skipLines),
                p("@SkipF", format.skipFooterLines),
                p("@RtPos", format.recordTypePos),
                p("@RtLen", format.recordTypeLen),
                p("@RtData", blank(format.dataRecordValue)),
                p("@RtHead", blank(format.headerRecordValue)),
                p("@DateFmt", format.dateFormat),
                p("@Pivot", format.centuryPivot),
                p("@In", blank(format.depositValue)),
                p("@Out", blank(format.withdrawValue)),
                p("@Acc", blank(format.depositAccountCode)),
                p("@Def", format.isDefault),
                p("@Active", format.isActive),
            };

            if (exists) {
                Database.execute(tx, """

                        UPDATE dbo.m_eb_format
                           SET FormatName = @Name, Description = @Desc, FileFormat = @Fmt, FileEncoding = @Enc,
                               Delimiter = @Delim, QuoteChar = @Quote, LengthUnit = @Unit, HasHeaderLine = @Head,
                               SkipLines = @Skip, SkipFooterLines = @SkipF,
                               RecordTypePos = @RtPos, RecordTypeLen = @RtLen,
                               DataRecordValue = @RtData, HeaderRecordValue = @RtHead,
                               DateFormat = @DateFmt, CenturyPivot = @Pivot,
                               DepositValue = @In, WithdrawValue = @Out, DepositAccountCode = @Acc,
                               IsDefault = @Def, IsActive = @Active, UpdatedAt = SYSDATETIME()
                         WHERE FormatCode = @Code;""", prm);
            } else {
                Database.execute(tx, """

                        INSERT INTO dbo.m_eb_format
                         (FormatCode, FormatName, Description, FileFormat, FileEncoding, Delimiter, QuoteChar,
                          LengthUnit, HasHeaderLine, SkipLines, SkipFooterLines,
                          RecordTypePos, RecordTypeLen, DataRecordValue, HeaderRecordValue,
                          DateFormat, CenturyPivot, DepositValue, WithdrawValue, DepositAccountCode, IsDefault, IsActive)
                        VALUES (@Code, @Name, @Desc, @Fmt, @Enc, @Delim, @Quote,
                                @Unit, @Head, @Skip, @SkipF,
                                @RtPos, @RtLen, @RtData, @RtHead,
                                @DateFmt, @Pivot, @In, @Out, @Acc, @Def, @Active);""", prm);
            }

            if (format.isDefault) {
                Database.execute(tx,
                        "UPDATE dbo.m_eb_format SET IsDefault = 0 WHERE FormatCode <> @Code;",
                        p("@Code", format.formatCode));
            }

            /* 項目は作り直す。数が減ることもあるため、消してから入れ直す */
            Database.execute(tx, "DELETE FROM dbo.m_eb_field WHERE FormatCode = @Code;",
                    p("@Code", format.formatCode));

            var no = 0;
            for (var f : format.fields) {
                no++;
                Database.execute(tx, """

                        INSERT INTO dbo.m_eb_field
                         (FormatCode, FieldNo, RecordType, FieldName, TargetField, ColumnIndex, StartPos, FieldLength,
                          DataType, FieldFormat, IsRequired, DefaultValue, DisplayOrder)
                        VALUES (@Code, @No, @Rec, @Name, @Target, @Col, @Start, @Len, @Type, @Format, @Req, @Default, @Order);""",
                        p("@Code", format.formatCode), p("@No", no), p("@Rec", f.recordType),
                        p("@Name", f.fieldName), p("@Target", f.targetField),
                        p("@Col", f.columnIndex), p("@Start", f.startPos), p("@Len", f.fieldLength),
                        p("@Type", f.dataType), p("@Format", blank(f.fieldFormat)),
                        p("@Req", f.isRequired), p("@Default", blank(f.defaultValue)),
                        p("@Order", f.displayOrder == 0 ? no * 10 : f.displayOrder));
            }

            audit.log(actor, "EB_FORMAT_SAVE", "m_eb_format", format.formatCode,
                    format.formatName + " / 項目 " + format.fields.size());
            return 0;
        });
    }

    public void deleteFormat(User actor, String formatCode) {
        requireAccounting(actor);

        var used = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.t_eb_import WHERE FormatCode = @Code;", p("@Code", formatCode)));

        if (used > 0)
            throw new BusinessException("この形式で取り込んだ記録が " + used + " 件あるため、削除できません。使わないなら「使用しない」にしてください。");

        db.execute("DELETE FROM dbo.m_eb_format WHERE FormatCode = @Code;", p("@Code", formatCode));
        audit.log(actor, "EB_FORMAT_DELETE", "m_eb_format", formatCode);
    }

    private static String blank(String s) {
        return NetParse.isBlank(s) ? null : NetParse.trim(s);
    }

    /*================================================================
     * 取引先の名義 (m_partner_account)
     *==============================================================*/

    private static final String AccountSelect = """

            SELECT a.AccountId, a.PartnerCode, p.PartnerName, a.PayerName, a.NormalizedName,
                   a.BankCode, a.BranchCode, a.AccountType, a.AccountNo,
                   a.Source, a.MatchCount, a.LastMatchedAt, a.IsActive
            FROM dbo.m_partner_account a
            JOIN dbo.m_partner p ON p.PartnerCode = a.PartnerCode""";

    private static PartnerAccount mapAccount(Row r) throws SQLException {
        var a = new PartnerAccount();
        a.accountId = r.getInt("AccountId");
        a.partnerCode = r.getString("PartnerCode");
        a.partnerName = r.getStringOrNull("PartnerName");
        a.payerName = r.getString("PayerName");
        a.normalizedName = r.getString("NormalizedName");
        a.bankCode = r.getStringOrNull("BankCode");
        a.branchCode = r.getStringOrNull("BranchCode");
        a.accountType = r.getStringOrNull("AccountType");
        a.accountNo = r.getStringOrNull("AccountNo");
        a.source = r.getString("Source");
        a.matchCount = r.getInt("MatchCount");
        a.lastMatchedAt = r.getDateTimeOrNull("LastMatchedAt");
        a.isActive = r.getBool("IsActive");
        return a;
    }

    public List<PartnerAccount> listAccounts(String partnerCode, boolean activeOnly) {
        return db.query(AccountSelect + """

                WHERE (@Partner IS NULL OR a.PartnerCode = @Partner)
                  AND (@ActiveOnly = 0 OR a.IsActive = 1)
                ORDER BY p.PartnerName, a.PayerName;""",
                EbImportService::mapAccount, p("@Partner", blank(partnerCode)), p("@ActiveOnly", activeOnly));
    }

    public List<PartnerAccount> listAccounts(String partnerCode) {
        return listAccounts(partnerCode, true);
    }

    public List<PartnerAccount> listAccounts() {
        return listAccounts(null, true);
    }

    /** C# の ListAccounts(activeOnly: x) (名前付き引数での呼び出し)。 */
    public List<PartnerAccount> listAccounts(boolean activeOnly) {
        return listAccounts(null, activeOnly);
    }

    public PartnerAccount getAccount(int accountId) {
        return db.queryFirst(AccountSelect + " WHERE a.AccountId = @Id;", EbImportService::mapAccount, p("@Id", accountId));
    }

    /**
     * 名義を登録する。正規化した形は必ずここで作る
     * (画面から来た値をそのまま入れると、突合できない形のまま入りうるため)。
     */
    public int saveAccount(User actor, PartnerAccount account) {
        requireAccounting(actor);

        if (NetParse.isBlank(account.partnerCode))
            throw new BusinessException("取引先を選んでください。");

        if (NetParse.isBlank(account.payerName))
            throw new BusinessException("振込依頼人名を入れてください。");

        var normalized = PayerNameMatcher.normalize(account.payerName);
        if (normalized.isEmpty())
            throw new BusinessException("振込依頼人名に、突き合わせに使える文字がありません。");

        /* 同じ名義を別の取引先が持っていないか。持っていると、どちらに付けるか決まらない */
        var conflict = db.queryFirst(AccountSelect + """

                WHERE a.NormalizedName = @Norm AND a.IsActive = 1 AND a.AccountId <> @Id
                  AND (@AccountNo IS NULL OR a.AccountNo IS NULL OR a.AccountNo = @AccountNo);""",
                EbImportService::mapAccount,
                p("@Norm", normalized), p("@Id", account.accountId), p("@AccountNo", blank(account.accountNo)));

        if (conflict != null && !conflict.partnerCode.equals(account.partnerCode)) {
            throw new BusinessException(
                    "同じ名義が " + conflict.partnerCode + " " + Objects.toString(conflict.partnerName, "") + " に登録されています。"
                    + "どちらの入金か決まらなくなるため、口座番号まで入れて区別してください。");
        }

        var prm = new Database.Param[] {
            p("@Id", account.accountId),
            p("@Partner", account.partnerCode),
            p("@Name", NetParse.trim(account.payerName)),
            p("@Norm", normalized),
            p("@Bank", blank(account.bankCode)),
            p("@Branch", blank(account.branchCode)),
            p("@Type", blank(account.accountType)),
            p("@No", blank(account.accountNo)),
            p("@Source", account.source),
            p("@Active", account.isActive),
            p("@User", actor.userId),
        };

        if (account.accountId == 0) {
            var id = Conv.toInt(db.scalar("""

                    INSERT INTO dbo.m_partner_account
                     (PartnerCode, PayerName, NormalizedName, BankCode, BranchCode, AccountType, AccountNo,
                      Source, IsActive, CreatedByUserId)
                    OUTPUT INSERTED.AccountId
                    VALUES (@Partner, @Name, @Norm, @Bank, @Branch, @Type, @No, @Source, @Active, @User);""", prm));

            audit.log(actor, "EB_ACCOUNT_SAVE", "m_partner_account", String.valueOf(id),
                    account.partnerCode + " / " + account.payerName);
            return id;
        }

        db.execute("""

                UPDATE dbo.m_partner_account
                   SET PartnerCode = @Partner, PayerName = @Name, NormalizedName = @Norm,
                       BankCode = @Bank, BranchCode = @Branch, AccountType = @Type, AccountNo = @No,
                       Source = @Source, IsActive = @Active
                 WHERE AccountId = @Id;""", prm);

        audit.log(actor, "EB_ACCOUNT_SAVE", "m_partner_account", String.valueOf(account.accountId),
                account.partnerCode + " / " + account.payerName);

        return account.accountId;
    }

    public void deleteAccount(User actor, int accountId) {
        requireAccounting(actor);

        /* 取り込んだ行から参照されている場合は、消さずに使用しないへ倒す */
        var used = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.t_eb_line WHERE MatchedAccountId = @Id;", p("@Id", accountId)));

        if (used > 0) {
            db.execute("UPDATE dbo.m_partner_account SET IsActive = 0 WHERE AccountId = @Id;",
                    p("@Id", accountId));
            audit.log(actor, "EB_ACCOUNT_DISABLE", "m_partner_account", String.valueOf(accountId),
                    "取込 " + used + " 件から参照されているため無効化");
            return;
        }

        db.execute("DELETE FROM dbo.m_partner_account WHERE AccountId = @Id;", p("@Id", accountId));
        audit.log(actor, "EB_ACCOUNT_DELETE", "m_partner_account", String.valueOf(accountId));
    }

    /*================================================================
     * 取り込み
     *==============================================================*/

    /** 読むだけ。取り込む前に中身を見せるために使う。 */
    public EbReadResult preview(String path, EbFormat format) {
        return EbFileReader.readFile(path, format);
    }

    private record Already(String no, LocalDateTime at) { }

    /**
     * ファイルを取り込み、入金の行だけを残して突合まで行う。
     * 出金・0 円・日付の読めない行は取り込まない (理由を Warnings に残す)。
     */
    public EbImportResult importFile(User actor, String path, String formatCode) {
        requireAccounting(actor);

        var format = getFormat(formatCode);
        if (format == null) throw new BusinessException("取込形式 " + formatCode + " が見つかりません。");

        if (!Files.isRegularFile(Path.of(path))) throw new BusinessException("ファイルが見つかりません。\n" + path);

        var hash = fileHash(path);
        var already = db.queryFirst(
                "SELECT ImportNo, ImportedAt FROM dbo.t_eb_import WHERE FileHash = @Hash AND Status <> @Canceled;",
                r -> new Already(r.getString("ImportNo"), r.getDateTime("ImportedAt")),
                p("@Hash", hash), p("@Canceled", EbCodes.ImportCanceled));

        if (already != null && already.no() != null) {
            throw new BusinessException(
                    "同じ内容のファイルが " + Fmt.d(already.at(), "yyyy/MM/dd HH:mm") + " に " + already.no() + " で取り込まれています。");
        }

        var read = EbFileReader.readFile(path, format);
        var result = new EbImportResult();
        result.totalCount = read.records.size();
        result.skippedCount = read.skippedCount;
        result.warnings.addAll(read.warnings);

        /* 取り込む行を選ぶ。ここで落としたものは、あとから見えないので必ず理由を残す */
        var deposits = new ArrayList<EbRecord>();
        for (var rec : read.records) {
            for (var e : rec.errors) result.warnings.add(rec.lineNo + " 行目 : " + e);

            if (!isDeposit(rec, format)) {
                result.skippedCount++;
                continue;
            }

            var amount = rec.money(EbCodes.Amount);
            if (amount.signum() <= 0) {
                result.warnings.add(rec.lineNo + " 行目 : 金額が 0 のため取り込みません。");
                result.skippedCount++;
                continue;
            }

            /* C# 版の不具合を修正: 説明では「日付の読めない行は取り込まない」としているが、C# は取り込んでいた。
               勘定日の無い入金は、入金伝票を作るときに今日の日付で計上されてしまう。理由を残して読み飛ばす。 */
            if (rec.date(EbCodes.ValueDate) == null) {
                result.warnings.add(rec.lineNo + " 行目 : 勘定日を読めないため取り込みません。");
                result.skippedCount++;
                continue;
            }

            deposits.add(rec);
        }

        result.depositCount = deposits.size();
        if (deposits.isEmpty())
            throw new BusinessException("取り込める入金の行がありませんでした。形式の設定を確認してください。");

        var accounts = listAccounts();
        var fileName = Path.of(path).getFileName().toString();
        Function<String, String> header = key -> read.header != null ? read.header.text(key) : null;

        var importId = db.inTransaction((DbTx tx) -> {
            var no = NumberGenerator.nextByPrefix(tx, "EB", LocalDate.now());

            var id = Conv.toInt(Database.scalar(tx, """

                    INSERT INTO dbo.t_eb_import
                     (ImportNo, FormatCode, FileName, FileHash,
                      SelfBankCode, SelfBankName, SelfBranchCode, SelfBranchName,
                      SelfAccountType, SelfAccountNo, SelfAccountName,
                      TotalCount, TotalAmount, Status, ImportedByUserId)
                    OUTPUT INSERTED.ImportId
                    VALUES (@No, @Format, @File, @Hash,
                            @BankCode, @BankName, @BranchCode, @BranchName,
                            @AccType, @AccNo, @AccName,
                            @Count, @Amount, @Status, @User);""",
                    p("@No", no), p("@Format", format.formatCode),
                    p("@File", fileName), p("@Hash", hash),
                    p("@BankCode", header.apply(EbCodes.SelfBankCode)),
                    p("@BankName", header.apply(EbCodes.SelfBankName)),
                    p("@BranchCode", header.apply(EbCodes.SelfBranchCode)),
                    p("@BranchName", header.apply(EbCodes.SelfBranchName)),
                    p("@AccType", header.apply(EbCodes.SelfAccountType)),
                    p("@AccNo", header.apply(EbCodes.SelfAccountNo)),
                    p("@AccName", header.apply(EbCodes.SelfAccountName)),
                    p("@Count", deposits.size()),
                    p("@Amount", Dec.sum(deposits, r -> r.money(EbCodes.Amount))),
                    p("@Status", EbCodes.ImportImported),
                    p("@User", actor.userId)));

            for (var rec : deposits) {
                var line = toLine(rec);
                var match = match(line, accounts);

                Database.execute(tx, """

                        INSERT INTO dbo.t_eb_line
                         (ImportId, [LineNo], RawLine, ValueDate, StartDate, InOut, Amount, TranType,
                          PayerName, NormalizedName, RemitBankName, RemitBranchName, Remarks, RefNo,
                          PayerBankCode, PayerBranchCode, PayerAccountNo,
                          MatchStatus, PartnerCode, MatchedAccountId, MatchReason)
                        VALUES (@Import, @LineNo, @Raw, @ValueDate, @StartDate, @InOut, @Amount, @TranType,
                                @Payer, @Norm, @Bank, @Branch, @Remarks, @Ref,
                                @PBank, @PBranch, @PAcc,
                                @Status, @Partner, @AccountId, @Reason);""",
                        p("@Import", id), p("@LineNo", line.lineNo),
                        p("@Raw", cut(rec.rawLine, 500)),
                        p("@ValueDate", line.valueDate), p("@StartDate", line.startDate),
                        p("@InOut", line.inOut), p("@Amount", line.amount), p("@TranType", line.tranType),
                        p("@Payer", cut(line.payerName, 80)), p("@Norm", cut(line.normalizedName, 80)),
                        p("@Bank", cut(line.remitBankName, 40)), p("@Branch", cut(line.remitBranchName, 40)),
                        p("@Remarks", cut(line.remarks, 200)), p("@Ref", cut(line.refNo, 30)),
                        p("@PBank", cut(line.payerBankCode, 4)), p("@PBranch", cut(line.payerBranchCode, 3)),
                        p("@PAcc", cut(line.payerAccountNo, 10)),
                        p("@Status", match.status()), p("@Partner", match.partnerCode()),
                        p("@AccountId", match.accountId()), p("@Reason", cut(match.reason(), 200)));

                if (EbCodes.MatchAuto.equals(match.status())) {
                    result.autoCount++;
                    Database.execute(tx, """

                            UPDATE dbo.m_partner_account
                               SET MatchCount = MatchCount + 1, LastMatchedAt = SYSDATETIME()
                             WHERE AccountId = @Id;""", p("@Id", match.accountId()));
                } else {
                    result.unknownCount++;
                }
            }

            result.importId = id;
            result.importNo = no;
            result.totalAmount = Dec.sum(deposits, r -> r.money(EbCodes.Amount));

            audit.log(actor, "EB_IMPORT", "t_eb_import", String.valueOf(id),
                    fileName + " / " + deposits.size() + " 件 / 自動一致 " + result.autoCount);

            return id;
        });

        result.importId = importId;
        return result;
    }

    /** 入金の行か。入払区分が無い形式なら、すべて入金として扱う。 */
    private static boolean isDeposit(EbRecord rec, EbFormat format) {
        var value = rec.text(EbCodes.InOut);
        if (value == null || value.isEmpty()) return true;
        if (format.depositValue == null || format.depositValue.isEmpty()) return true;

        return value.equalsIgnoreCase(format.depositValue);
    }

    private static EbLine toLine(EbRecord rec) {
        var payer = rec.text(EbCodes.PayerName);

        var l = new EbLine();
        l.lineNo = rec.lineNo;
        l.rawLine = rec.rawLine;
        l.valueDate = rec.date(EbCodes.ValueDate);
        l.startDate = rec.date(EbCodes.StartDate);
        l.inOut = rec.text(EbCodes.InOut);
        l.amount = rec.money(EbCodes.Amount);
        l.tranType = rec.text(EbCodes.TranType);
        l.payerName = payer;
        l.normalizedName = PayerNameMatcher.normalize(payer);
        l.remitBankName = rec.text(EbCodes.RemitBank);
        l.remitBranchName = rec.text(EbCodes.RemitBranch);
        l.remarks = rec.text(EbCodes.Remarks);
        l.refNo = rec.text(EbCodes.RefNo);
        l.payerBankCode = rec.text(EbCodes.PayerBankCode);
        l.payerBranchCode = rec.text(EbCodes.PayerBranchCode);
        l.payerAccountNo = rec.text(EbCodes.PayerAccountNo);
        return l;
    }

    private static String cut(String s, int length) {
        return s == null || s.isEmpty() ? null : (s.length() > length ? s.substring(0, length) : s);
    }

    /*================================================================
     * 突合
     *==============================================================*/

    /** 突合の結果。 */
    public record MatchResult(String status, String partnerCode, Integer accountId, String reason) { }

    /**
     * 1 行を、登録済みの名義と突き合わせる。
     *
     * <pre>
     *   ・口座 (銀行・支店・口座番号) と名義が完全一致 → 自動で確定
     *   ・名義が完全一致し、その名義を持つ取引先が 1 つだけ → 自動で確定
     *   ・名義が完全一致するが取引先が 2 つ以上 → 不明 (どちらか決められない)
     *   ・それ以外 → 不明
     * </pre>
     */
    public static MatchResult match(EbLine line, List<PartnerAccount> accounts) {
        var normalized = line.normalizedName != null ? line.normalizedName : "";
        if (normalized.isEmpty())
            return new MatchResult(EbCodes.MatchUnknown, null, null, "振込依頼人名がありません。");

        var sameName = accounts.stream().filter(a -> a.isActive && normalized.equals(a.normalizedName)).toList();

        if (sameName.isEmpty())
            return new MatchResult(EbCodes.MatchUnknown, null, null, "登録されている名義と一致しません。");

        /*--- 口座まで一致するものがあれば、それが最も確か ---*/
        if (line.payerAccountNo != null && !line.payerAccountNo.isEmpty()) {
            var byAccount = sameName.stream().filter(a ->
                            same(a.accountNo, line.payerAccountNo)
                            && (a.bankCode == null || a.bankCode.isEmpty() || same(a.bankCode, line.payerBankCode))
                            && (a.branchCode == null || a.branchCode.isEmpty() || same(a.branchCode, line.payerBranchCode)))
                    .toList();

            if (byAccount.size() == 1) {
                return new MatchResult(EbCodes.MatchAuto, byAccount.get(0).partnerCode, byAccount.get(0).accountId,
                        "口座と名義が一致しました。");
            }
        }

        var partners = new ArrayList<>(new LinkedHashSet<>(sameName.stream().map(a -> a.partnerCode).toList()));

        if (partners.size() == 1) {
            var hit = sameName.get(0);
            return new MatchResult(EbCodes.MatchAuto, hit.partnerCode, hit.accountId,
                    "名義が一致しました (" + hit.payerName + ")。");
        }

        return new MatchResult(EbCodes.MatchUnknown, null, null,
                "同じ名義が " + partners.size() + " 社に登録されているため、決められません。");
    }

    private static boolean same(String a, String b) {
        return a != null && !a.isEmpty() && b != null && !b.isEmpty()
                && trimStartZero(a).equalsIgnoreCase(trimStartZero(b));
    }

    private static String trimStartZero(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == '0') i++;
        return s.substring(i);
    }

    /**
     * 不明な行に対して、取引先の候補を出す。
     *
     * <pre>
     * 見るのは 3 つ。
     *   ・登録済みの名義との似ている度合い (過去に覚えたもの)
     *   ・取引先名・カナとの似ている度合い (まだ覚えていない相手)
     *   ・未入金の請求書。金額がぴったり合えば強く推す
     * </pre>
     */
    public List<EbCandidate> candidates(EbLine line, int max) {
        var minScore = configInt("EB_CANDIDATE_MIN_SCORE", 40);
        var normalized = line.normalizedName != null ? line.normalizedName : "";

        var best = new LinkedHashMap<String, EbCandidate>();

        // C# のローカル関数 Consider
        interface Consider {
            void apply(String partnerCode, String partnerName, int score, String reason, String knownName);
        }
        Consider consider = (partnerCode, partnerName, score, reason, knownName) -> {
            if (score <= 0) return;

            var exist = best.get(partnerCode);
            if (exist != null) {
                if (score <= exist.score) return;
                exist.score = score;
                exist.reason = reason;
                exist.knownName = knownName;
                return;
            }

            var c = new EbCandidate();
            c.partnerCode = partnerCode;
            c.partnerName = partnerName;
            c.score = score;
            c.reason = reason;
            c.knownName = knownName;
            best.put(partnerCode, c);
        };

        /*--- 1. 登録済みの名義 ---*/
        for (var a : listAccounts()) {
            var score = PayerNameMatcher.similarity(normalized, a.normalizedName);
            if (score >= minScore)
                consider.apply(a.partnerCode, a.partnerName != null ? a.partnerName : a.partnerCode, score,
                        "登録済みの名義に似ています (" + a.payerName + ")", a.payerName);
        }

        /*--- 2. 取引先名・カナ ---*/
        /* 効くのは実質<b>カナ</b>のほう。銀行の明細はカナしか入らないので、
           漢字の取引先名は正規化すると空になり、何とも一致しない。
           取引先名も見るのは、社名がカナや英字で登録されている場合のため。 */
        for (var p : master.listPartners()) {
            var byName = PayerNameMatcher.similarity(normalized, p.partnerName);
            var byKana = PayerNameMatcher.similarity(normalized, p.partnerKana);
            var score = Math.max(byName, byKana);

            if (score >= minScore) {
                consider.apply(p.partnerCode, p.partnerName, score,
                        byKana >= byName ? "取引先のカナに似ています" : "取引先名に似ています", null);
            }
        }

        /*--- 3. 未入金の請求書 ---*/
        for (var c : new ArrayList<>(best.values())) {
            var open = invoice.listOpenByPartner(c.partnerCode);
            c.openAmount = Dec.sum(open, Invoice::outstandingAmount);
            c.amountMatches = open.stream().anyMatch(i -> i.outstandingAmount().compareTo(line.amount) == 0);

            if (c.amountMatches) {
                /* 金額がぴったり合うのは強い手がかり。ただし名前の一致を置き換えはしない */
                c.score = Math.min(100, c.score + 20);
                c.reason += " / 同じ金額の未入金があります";
            }
        }

        /*--- 名前が似ていなくても、金額がぴったり合う相手は拾う ---*/
        for (var inv : openInvoicesByAmount(line.amount)) {
            if (best.containsKey(inv.partnerCode)) continue;

            consider.apply(inv.partnerCode, inv.partnerName != null ? inv.partnerName : inv.partnerCode, 45,
                    "名義は似ていませんが、同じ金額の未入金があります", null);

            var c = best.get(inv.partnerCode);
            c.amountMatches = true;
            c.openAmount = Dec.sum(invoice.listOpenByPartner(inv.partnerCode), Invoice::outstandingAmount);
        }

        return best.values().stream()
                .sorted(Comparator.comparingInt((EbCandidate c) -> c.score).reversed()
                        .thenComparing((EbCandidate c) -> c.amountMatches, Comparator.reverseOrder()))
                .limit(max)
                .collect(java.util.stream.Collectors.toCollection(ArrayList::new));
    }

    public List<EbCandidate> candidates(EbLine line) {
        return candidates(line, 10);
    }

    /** 残額がその金額とぴったり合う、未入金の請求書。 */
    private List<Invoice> openInvoicesByAmount(BigDecimal amount) {
        return db.query("""

                SELECT i.InvoiceId, i.InvoiceNo, i.PartnerCode, p.PartnerName, i.Amount, i.ReceivedAmount
                FROM dbo.t_invoice i
                JOIN dbo.m_partner p ON p.PartnerCode = i.PartnerCode
                WHERE i.Status IN (@Issued, @Partial)
                  AND i.Amount - i.ReceivedAmount = @Amount;""",
                r -> {
                    var i = new Invoice();
                    i.invoiceId = r.getInt("InvoiceId");
                    i.invoiceNo = r.getString("InvoiceNo");
                    i.partnerCode = r.getString("PartnerCode");
                    i.partnerName = r.getStringOrNull("PartnerName");
                    i.amount = r.getDecimal("Amount");
                    i.receivedAmount = r.getDecimal("ReceivedAmount");
                    return i;
                },
                p("@Issued", Codes.InvIssued), p("@Partial", Codes.InvPartial), p("@Amount", amount));
    }

    private int configInt(String key, int fallback) {
        var value = master.getConfig(key);
        try {
            return value == null ? fallback : Integer.parseInt(NetParse.trim(value));
        } catch (NumberFormatException ex) {
            return fallback;
        }
    }

    /*================================================================
     * 一覧
     *==============================================================*/

    private static final String ImportSelect = """

            SELECT i.ImportId, i.ImportNo, i.FormatCode, f.FormatName, i.FileName, i.FileHash,
                   i.SelfBankCode, i.SelfBankName, i.SelfBranchCode, i.SelfBranchName,
                   i.SelfAccountType, i.SelfAccountNo, i.SelfAccountName,
                   i.TotalCount, i.TotalAmount, i.Status, i.ImportedAt, i.ImportedByUserId,
                   u.UserName AS ImportedByName, i.Remarks
            FROM dbo.t_eb_import i
            JOIN dbo.m_eb_format f ON f.FormatCode = i.FormatCode
            LEFT JOIN dbo.m_user u ON u.UserId = i.ImportedByUserId""";

    private static EbImport mapImport(Row r) throws SQLException {
        var i = new EbImport();
        i.importId = r.getInt("ImportId");
        i.importNo = r.getString("ImportNo");
        i.formatCode = r.getString("FormatCode");
        i.formatName = r.getStringOrNull("FormatName");
        i.fileName = r.getString("FileName");
        i.fileHash = r.getStringOrNull("FileHash");
        i.selfBankCode = r.getStringOrNull("SelfBankCode");
        i.selfBankName = r.getStringOrNull("SelfBankName");
        i.selfBranchCode = r.getStringOrNull("SelfBranchCode");
        i.selfBranchName = r.getStringOrNull("SelfBranchName");
        i.selfAccountType = r.getStringOrNull("SelfAccountType");
        i.selfAccountNo = r.getStringOrNull("SelfAccountNo");
        i.selfAccountName = r.getStringOrNull("SelfAccountName");
        i.totalCount = r.getInt("TotalCount");
        i.totalAmount = r.getDecimal("TotalAmount");
        i.status = r.getString("Status");
        i.importedAt = r.getDateTime("ImportedAt");
        i.importedByUserId = r.getIntOrNull("ImportedByUserId");
        i.importedByName = r.getStringOrNull("ImportedByName");
        i.remarks = r.getStringOrNull("Remarks");
        return i;
    }

    public List<EbImport> listImports(LocalDate from, LocalDate to) {
        var list = db.query(ImportSelect + """

                WHERE (@From IS NULL OR CAST(i.ImportedAt AS DATE) >= @From)
                  AND (@To   IS NULL OR CAST(i.ImportedAt AS DATE) <= @To)
                ORDER BY i.ImportId DESC;""",
                EbImportService::mapImport, p("@From", from), p("@To", to));

        for (var imp : list) fillCounts(imp);
        return list;
    }

    public List<EbImport> listImports() {
        return listImports(null, null);
    }

    public EbImport getImport(int importId, boolean withLines) {
        var imp = db.queryFirst(ImportSelect + " WHERE i.ImportId = @Id;", EbImportService::mapImport, p("@Id", importId));
        if (imp == null) return null;

        fillCounts(imp);
        if (withLines) imp.lines = listLines(importId);
        return imp;
    }

    public EbImport getImport(int importId) {
        return getImport(importId, true);
    }

    private record StatusCount(String status, int count) { }

    private void fillCounts(EbImport imp) {
        for (var sc : db.query("""

                SELECT MatchStatus, COUNT(*) AS Cnt FROM dbo.t_eb_line WHERE ImportId = @Id GROUP BY MatchStatus;""",
                r -> new StatusCount(r.getString("MatchStatus"), r.getInt("Cnt")),
                p("@Id", imp.importId))) {
            switch (sc.status()) {
                case EbCodes.MatchAuto -> imp.autoCount = sc.count();
                case EbCodes.MatchConfirmed -> imp.confirmedCount = sc.count();
                case EbCodes.MatchUnknown -> imp.unknownCount = sc.count();
                case EbCodes.MatchIgnored -> imp.ignoredCount = sc.count();
                case EbCodes.MatchDone -> imp.doneCount = sc.count();
                default -> { }
            }
        }
    }

    private static final String LineSelect = """

            SELECT l.LineId, l.ImportId, l.[LineNo], l.RawLine, l.ValueDate, l.StartDate, l.InOut, l.Amount,
                   l.TranType, l.PayerName, l.NormalizedName, l.RemitBankName, l.RemitBranchName,
                   l.Remarks, l.RefNo, l.PayerBankCode, l.PayerBranchCode, l.PayerAccountNo,
                   l.MatchStatus, l.PartnerCode, p.PartnerName, l.MatchedAccountId, l.MatchReason,
                   l.ReceiptId, rc.ReceiptNo, l.ConfirmedAt, l.ConfirmedByUserId
            FROM dbo.t_eb_line l
            LEFT JOIN dbo.m_partner p ON p.PartnerCode = l.PartnerCode
            LEFT JOIN dbo.t_receipt rc ON rc.ReceiptId = l.ReceiptId""";

    private static EbLine mapLine(Row r) throws SQLException {
        var l = new EbLine();
        l.lineId = r.getInt("LineId");
        l.importId = r.getInt("ImportId");
        l.lineNo = r.getInt("LineNo");
        l.rawLine = r.getStringOrNull("RawLine");
        l.valueDate = r.getDateOrNull("ValueDate");
        l.startDate = r.getDateOrNull("StartDate");
        l.inOut = r.getStringOrNull("InOut");
        l.amount = r.getDecimal("Amount");
        l.tranType = r.getStringOrNull("TranType");
        l.payerName = r.getStringOrNull("PayerName");
        l.normalizedName = r.getStringOrNull("NormalizedName");
        l.remitBankName = r.getStringOrNull("RemitBankName");
        l.remitBranchName = r.getStringOrNull("RemitBranchName");
        l.remarks = r.getStringOrNull("Remarks");
        l.refNo = r.getStringOrNull("RefNo");
        l.payerBankCode = r.getStringOrNull("PayerBankCode");
        l.payerBranchCode = r.getStringOrNull("PayerBranchCode");
        l.payerAccountNo = r.getStringOrNull("PayerAccountNo");
        l.matchStatus = r.getString("MatchStatus");
        l.partnerCode = r.getStringOrNull("PartnerCode");
        l.partnerName = r.getStringOrNull("PartnerName");
        l.matchedAccountId = r.getIntOrNull("MatchedAccountId");
        l.matchReason = r.getStringOrNull("MatchReason");
        l.receiptId = r.getIntOrNull("ReceiptId");
        l.receiptNo = r.getStringOrNull("ReceiptNo");
        l.confirmedAt = r.getDateTimeOrNull("ConfirmedAt");
        l.confirmedByUserId = r.getIntOrNull("ConfirmedByUserId");
        return l;
    }

    public List<EbLine> listLines(int importId, String matchStatus) {
        return new ArrayList<>(db.query(LineSelect + """

                WHERE l.ImportId = @Id AND (@Status IS NULL OR l.MatchStatus = @Status)
                ORDER BY l.[LineNo];""", EbImportService::mapLine, p("@Id", importId), p("@Status", blank(matchStatus))));
    }

    public List<EbLine> listLines(int importId) {
        return listLines(importId, null);
    }

    public EbLine getLine(int lineId) {
        return db.queryFirst(LineSelect + " WHERE l.LineId = @Id;", EbImportService::mapLine, p("@Id", lineId));
    }

    /** 取り込み全体をまたいで、まだ相手の決まっていない行。 */
    public List<EbLine> listUnknown(LocalDate from, LocalDate to) {
        return db.query(LineSelect + """

                WHERE l.MatchStatus = @Unknown
                  AND (@From IS NULL OR l.ValueDate >= @From)
                  AND (@To   IS NULL OR l.ValueDate <= @To)
                ORDER BY l.ValueDate, l.LineId;""",
                EbImportService::mapLine, p("@Unknown", EbCodes.MatchUnknown), p("@From", from), p("@To", to));
    }

    public List<EbLine> listUnknown() {
        return listUnknown(null, null);
    }

    /*================================================================
     * 確定・学習
     *==============================================================*/

    /**
     * 不明な行に取引先を割り当てる。
     *
     * {@code learn} が true のとき、その名義を
     * {@code m_partner_account} に覚える。次回から自動で一致するようになる。
     */
    public void confirm(User actor, int lineId, String partnerCode, boolean learn) {
        requireAccounting(actor);

        var line = getLine(lineId);
        if (line == null) throw new BusinessException("対象の明細が見つかりません。");

        if (line.receiptId != null)
            throw new BusinessException("入金伝票を作成済みのため、取引先を変えられません。");

        if (NetParse.isBlank(partnerCode))
            throw new BusinessException("取引先を選んでください。");

        var partner = master.getPartner(partnerCode);
        if (partner == null) throw new BusinessException("取引先 " + partnerCode + " が見つかりません。");

        Integer accountId = null;

        if (learn && !NetParse.isBlank(line.normalizedName)) {
            accountId = learn(actor, line, partnerCode);
        }

        db.execute("""

                UPDATE dbo.t_eb_line
                   SET MatchStatus = @Status, PartnerCode = @Partner, MatchedAccountId = @AccountId,
                       MatchReason = @Reason, ConfirmedAt = SYSDATETIME(), ConfirmedByUserId = @User
                 WHERE LineId = @Id;""",
                p("@Id", lineId), p("@Status", EbCodes.MatchConfirmed), p("@Partner", partnerCode),
                p("@AccountId", accountId),
                p("@Reason", learn ? "人が確定し、名義を登録しました。" : "人が確定しました (名義は登録していません)。"),
                p("@User", actor.userId));

        audit.log(actor, "EB_CONFIRM", "t_eb_line", String.valueOf(lineId),
                Objects.toString(line.payerName, "") + " → " + partnerCode + " " + partner.partnerName + (learn ? " (名義を登録)" : ""));
    }

    public void confirm(User actor, int lineId, String partnerCode) {
        confirm(actor, lineId, partnerCode, true);
    }

    /**
     * 名義を覚える。既に同じ名義があれば使い回す (同じ行を何度も確定しても増えない)。
     */
    private int learn(User actor, EbLine line, String partnerCode) {
        var existing = db.queryFirst(AccountSelect + """

                WHERE a.NormalizedName = @Norm AND a.PartnerCode = @Partner AND a.IsActive = 1;""",
                EbImportService::mapAccount, p("@Norm", line.normalizedName), p("@Partner", partnerCode));

        if (existing != null) return existing.accountId;

        var a = new PartnerAccount();
        a.partnerCode = partnerCode;
        a.payerName = line.payerName != null ? line.payerName : line.normalizedName != null ? line.normalizedName : "";
        a.bankCode = line.payerBankCode;
        a.branchCode = line.payerBranchCode;
        a.accountNo = line.payerAccountNo;
        a.source = EbCodes.SourceLearned;
        return saveAccount(actor, a);
    }

    /** 取り込まない行にする (自社間の移動・利息など)。 */
    public void ignore(User actor, int lineId, String reason) {
        requireAccounting(actor);

        var line = getLine(lineId);
        if (line == null) throw new BusinessException("対象の明細が見つかりません。");
        if (line.receiptId != null)
            throw new BusinessException("入金伝票を作成済みのため、対象外にできません。");

        db.execute("""

                UPDATE dbo.t_eb_line
                   SET MatchStatus = @Status, PartnerCode = NULL, MatchedAccountId = NULL,
                       MatchReason = @Reason, ConfirmedAt = SYSDATETIME(), ConfirmedByUserId = @User
                 WHERE LineId = @Id;""",
                p("@Id", lineId), p("@Status", EbCodes.MatchIgnored),
                p("@Reason", cut(NetParse.isBlank(reason) ? "対象外にしました。" : reason, 200)),
                p("@User", actor.userId));

        audit.log(actor, "EB_IGNORE", "t_eb_line", String.valueOf(lineId), reason);
    }

    public void ignore(User actor, int lineId) {
        ignore(actor, lineId, null);
    }

    /** 確定を取り消して、不明に戻す。 */
    public void reset(User actor, int lineId) {
        requireAccounting(actor);

        var line = getLine(lineId);
        if (line == null) throw new BusinessException("対象の明細が見つかりません。");
        if (line.receiptId != null)
            throw new BusinessException("入金伝票を作成済みのため、戻せません。先に入金を取り消してください。");

        db.execute("""

                UPDATE dbo.t_eb_line
                   SET MatchStatus = @Status, PartnerCode = NULL, MatchedAccountId = NULL,
                       MatchReason = N'確定を取り消しました。', ConfirmedAt = NULL, ConfirmedByUserId = NULL
                 WHERE LineId = @Id;""", p("@Id", lineId), p("@Status", EbCodes.MatchUnknown));

        audit.log(actor, "EB_RESET", "t_eb_line", String.valueOf(lineId));
    }

    /*================================================================
     * 入金伝票を作る
     *==============================================================*/

    /**
     * 相手の決まった行から入金伝票を作る。
     *
     * 設定 {@code EB_AUTO_APPLY} が 1 のときは、未入金の請求書へ古い順に充当する。
     * 伝票は未確定で作る。仕訳を立てるかどうかは、入金の画面で人が決める。
     */
    public int createReceipt(User actor, int lineId) {
        requireAccounting(actor);

        var line = getLine(lineId);
        if (line == null) throw new BusinessException("対象の明細が見つかりません。");

        if (line.receiptId != null)
            throw new BusinessException("すでに入金 " + line.receiptNo + " を作成しています。");

        if (!line.canCreateReceipt())
            throw new BusinessException("取引先が決まっていないか、金額が 0 のため入金を作れません。");

        var format = getFormat(importFormatOf(line.importId));
        /* 入金先は、形式に指定があればそれ。無ければ設定の普通預金 (ACC_BANK) */
        var account = format != null ? format.depositAccountCode : null;
        /* C# 版の不具合を修正: 設定が無いと GetConfig は "" を返すため、C# の「?? throw」は効かず、
           入金先の科目が空のまま入金伝票を作ろうとしていた。空も「決まっていない」として扱う。 */
        if (NetParse.isBlank(account)) account = master.getConfig(Codes.CfgAccBank);
        if (NetParse.isBlank(account))
            throw new BusinessException("入金先の口座科目が決まっていません。設定 ACC_BANK を確認してください。");

        var rc = new Receipt();
        rc.partnerCode = line.partnerCode;
        rc.receiptDate = line.valueDate != null ? line.valueDate : LocalDate.now();
        rc.depositAccountCode = account;
        rc.amount = line.amount;
        rc.remarks = "EB 取込 : " + Objects.toString(line.payerName, "")
                + (NetParse.isBlank(line.remarks) ? "" : " / " + line.remarks);

        if (configInt("EB_AUTO_APPLY", 1) == 1) {
            /* まとめて入金を作ると、同じ金額の行が 2 つあったときに
               同じ請求書を二重に充当してしまう。未確定の入金が押さえている分を引く */
            rc.details = receipt.buildCandidates(
                    line.partnerCode, line.amount, reservedByDrafts(line.partnerCode));
        }

        var receiptId = receipt.save(actor, rc);

        db.execute("""

                UPDATE dbo.t_eb_line SET ReceiptId = @Receipt, MatchStatus = @Status WHERE LineId = @Id;""",
                p("@Id", lineId), p("@Receipt", receiptId), p("@Status", EbCodes.MatchDone));

        audit.log(actor, "EB_RECEIPT", "t_eb_line", String.valueOf(lineId),
                line.partnerCode + " / " + Fmt.n0(line.amount) + " 円");

        return receiptId;
    }

    /** まとめて入金を作った結果 (C# のタプル (int Created, List&lt;string&gt; Errors))。 */
    public record CreateReceiptsResult(int created, List<String> errors) { }

    /** 取り込み 1 回ぶんの、作れる行をまとめて入金にする。 */
    public CreateReceiptsResult createReceipts(User actor, int importId) {
        requireAccounting(actor);

        var created = 0;
        var errors = new ArrayList<String>();

        for (var line : listLines(importId).stream().filter(EbLine::canCreateReceipt).toList()) {
            try {
                createReceipt(actor, line.lineId);
                created++;
            } catch (BusinessException ex) {
                /* 1 行の失敗で全部を止めない。作れたものは作り、残りを画面に出す */
                errors.add(line.lineNo + " 行目 (" + Objects.toString(line.payerName, "") + ") : " + ex.getMessage());
            }
        }

        if (created > 0) {
            db.execute("""

                    UPDATE dbo.t_eb_import SET Status = @Status
                     WHERE ImportId = @Id
                       AND NOT EXISTS (SELECT 1 FROM dbo.t_eb_line
                                        WHERE ImportId = @Id AND MatchStatus IN (@Unknown, @Auto, @Confirmed));""",
                    p("@Id", importId), p("@Status", EbCodes.ImportDone),
                    p("@Unknown", EbCodes.MatchUnknown), p("@Auto", EbCodes.MatchAuto),
                    p("@Confirmed", EbCodes.MatchConfirmed));
        }

        audit.log(actor, "EB_RECEIPTS", "t_eb_import", String.valueOf(importId),
                "作成 " + created + " 件 / 失敗 " + errors.size() + " 件");

        return new CreateReceiptsResult(created, errors);
    }

    private record Reserved(int id, BigDecimal applied) { }

    /** その取引先に対して、まだ確定していない入金が押さえている額。 */
    private Map<Integer, BigDecimal> reservedByDrafts(String partnerCode) {
        var rows = db.query("""

                SELECT d.InvoiceId, SUM(d.AppliedAmount) AS Applied
                FROM dbo.t_receipt_detail d
                JOIN dbo.t_receipt r ON r.ReceiptId = d.ReceiptId
                WHERE r.PartnerCode = @Partner AND r.Status = @Draft
                GROUP BY d.InvoiceId;""",
                r -> new Reserved(r.getInt("InvoiceId"), r.getDecimal("Applied")),
                p("@Partner", partnerCode), p("@Draft", Codes.RcpDraft));

        var map = new LinkedHashMap<Integer, BigDecimal>();
        for (var x : rows) map.put(x.id(), x.applied());
        return map;
    }

    /**
     * 作った入金伝票を取り消す。行は「確定」に戻り、作り直せる。
     */
    public void cancelReceipt(User actor, int lineId) {
        requireAccounting(actor);

        var line = getLine(lineId);
        if (line == null) throw new BusinessException("対象の明細が見つかりません。");
        if (line.receiptId == null) throw new BusinessException("入金伝票を作成していません。");

        /* 先に結び付きを外す。外部キーは ON DELETE SET NULL にしてあるが、
           状態も戻す必要があるためここで明示的に行う */
        db.execute("""

                UPDATE dbo.t_eb_line SET ReceiptId = NULL, MatchStatus = @Status WHERE LineId = @Id;""",
                p("@Id", lineId), p("@Status", EbCodes.MatchConfirmed));

        receipt.delete(actor, line.receiptId);

        audit.log(actor, "EB_RECEIPT_CANCEL", "t_eb_line", String.valueOf(lineId), line.receiptNo);
    }

    private String importFormatOf(int importId) {
        return db.scalar("SELECT FormatCode FROM dbo.t_eb_import WHERE ImportId = @Id;",
                p("@Id", importId)) instanceof String s ? s : "";
    }

    /** 取り込みを取り消す。入金伝票を作っていない場合だけ。 */
    public void cancelImport(User actor, int importId) {
        requireAccounting(actor);

        var withReceipt = Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.t_eb_line WHERE ImportId = @Id AND ReceiptId IS NOT NULL;",
                p("@Id", importId)));

        if (withReceipt > 0)
            throw new BusinessException("入金伝票を " + withReceipt + " 件作成しているため、取り消せません。");

        db.execute("DELETE FROM dbo.t_eb_import WHERE ImportId = @Id;", p("@Id", importId));
        audit.log(actor, "EB_IMPORT_CANCEL", "t_eb_import", String.valueOf(importId));
    }

    /*================================================================
     * ファイルの見本
     *==============================================================*/

    private record OpenInvoice(String name, String kana, BigDecimal amount) { }

    /**
     * いまの未入金の請求書から、取り込みの見本になるファイルの中身を作る。
     *
     * 銀行のファイルが手元に無くても動きを確かめられるようにするためのもの。
     * <b>実際の入金データではない</b>ことが分かるよう、画面でも断っている。
     */
    public List<String> buildSample(EbFormat format, int maxLines) {
        var lines = new ArrayList<String>();

        var open = db.query("""

                SELECT TOP (@Max) i.PartnerCode, p.PartnerName, p.PartnerKana,
                       i.Amount - i.ReceivedAmount AS Outstanding
                FROM dbo.t_invoice i
                JOIN dbo.m_partner p ON p.PartnerCode = i.PartnerCode
                WHERE i.Status IN (@Issued, @Partial) AND i.Amount - i.ReceivedAmount > 0
                ORDER BY i.InvoiceDate;""",
                r -> new OpenInvoice(r.getString("PartnerName"), r.getStringOrNull("PartnerKana"), r.getDecimal("Outstanding")),
                p("@Max", maxLines), p("@Issued", Codes.InvIssued), p("@Partial", Codes.InvPartial));

        if (open.isEmpty())
            throw new BusinessException("未入金の請求書がないため、見本を作れません。");

        var date = LocalDate.now();

        if (format.isFixedLength()) {
            lines.add(buildFixedHeader(format));
            for (var o : open)
                lines.add(buildFixedData(format, date, o.amount(), o.kana() != null ? o.kana() : o.name()));

            lines.add("8" + "0".repeat(199));   // トレーラ
            lines.add("9" + " ".repeat(199));   // エンド
            return lines;
        }

        var delimiter = format.effectiveDelimiter();
        if (format.hasHeaderLine)
            lines.add(String.join(delimiter, "勘定日", "入出金区分", "金額", "振込依頼人名", "摘要"));

        for (var o : open) {
            lines.add(String.join(delimiter,
                    Fmt.d(date, format.dateFormat),
                    format.depositValue != null ? format.depositValue : "1",
                    String.valueOf(o.amount().longValue()),
                    NetParse.trim(ZenginWriter.toHalfWidthKana(o.kana() != null ? o.kana() : o.name())),
                    "ﾌﾘｺﾐ"));
        }

        return lines;
    }

    public List<String> buildSample(EbFormat format) {
        return buildSample(format, 8);
    }

    private static String buildFixedHeader(EbFormat format) {
        var buffer = new StringBuilder(" ".repeat(200));
        buffer.setCharAt(0, (format.headerRecordValue != null ? format.headerRecordValue : "1").charAt(0));

        java.util.function.BiConsumer<String, String> put = (target, value) -> {
            var f = format.headerFields().stream().filter(x -> target.equals(x.targetField)).findFirst().orElse(null);
            if (f == null || f.startPos == null || f.fieldLength == null) return;

            var text = value.length() > f.fieldLength ? value.substring(0, f.fieldLength) : padRight(value, f.fieldLength);
            for (var i = 0; i < text.length() && f.startPos - 1 + i < buffer.length(); i++)
                buffer.setCharAt(f.startPos - 1 + i, text.charAt(i));
        };

        put.accept(EbCodes.SelfBankCode, "0001");
        put.accept(EbCodes.SelfBankName, "ﾐﾎﾝｷﾞﾝｺｳ");
        put.accept(EbCodes.SelfBranchCode, "001");
        put.accept(EbCodes.SelfBranchName, "ﾎﾝﾃﾝ");
        put.accept(EbCodes.SelfAccountType, "1");
        put.accept(EbCodes.SelfAccountNo, "1234567");
        put.accept(EbCodes.SelfAccountName, "ｻﾝﾌﾟﾙｸｳﾁｮｳｾﾂﾋﾞ(ｶ");

        return buffer.toString();
    }

    private static String buildFixedData(EbFormat format, LocalDate date, BigDecimal amount, String payer) {
        var buffer = new StringBuilder(" ".repeat(200));
        buffer.setCharAt(0, (format.dataRecordValue != null ? format.dataRecordValue : "2").charAt(0));

        java.util.function.BiConsumer<String, Function<EbField, String>> put = (target, build) -> {
            var f = format.dataFields().stream().filter(x -> target.equals(x.targetField)).findFirst().orElse(null);
            if (f == null || f.startPos == null || f.fieldLength == null) return;

            var text = build.apply(f);
            text = text.length() > f.fieldLength ? text.substring(0, f.fieldLength) : text;

            for (var i = 0; i < text.length() && f.startPos - 1 + i < buffer.length(); i++)
                buffer.setCharAt(f.startPos - 1 + i, text.charAt(i));
        };

        put.accept(EbCodes.ValueDate, f -> Fmt.d(date, format.dateFormat));
        put.accept(EbCodes.StartDate, f -> Fmt.d(date, format.dateFormat));
        put.accept(EbCodes.InOut, f -> format.depositValue != null ? format.depositValue : "1");
        put.accept(EbCodes.Amount, f -> padLeft(String.valueOf(amount.longValue()), f.fieldLength, '0'));
        put.accept(EbCodes.TranType, f -> "  ");
        put.accept(EbCodes.PayerName, f -> ZenginWriter.kana(payer, f.fieldLength));
        put.accept(EbCodes.RemitBank, f -> ZenginWriter.kana("ﾐﾎﾝｷﾞﾝｺｳ", f.fieldLength));
        put.accept(EbCodes.RemitBranch, f -> ZenginWriter.kana("ﾎﾝﾃﾝ", f.fieldLength));

        return buffer.toString();
    }

    private static String padRight(String s, int width) {
        return s.length() >= width ? s : s + " ".repeat(width - s.length());
    }

    private static String padLeft(String s, int width, char c) {
        return s.length() >= width ? s : String.valueOf(c).repeat(width - s.length()) + s;
    }

    private static String fileHash(String path) {
        try (InputStream stream = Files.newInputStream(Path.of(path))) {
            var md = MessageDigest.getInstance("SHA-256");
            var buf = new byte[81920];
            int n;
            while ((n = stream.read(buf)) > 0) md.update(buf, 0, n);
            return HexFormat.of().formatHex(md.digest());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
