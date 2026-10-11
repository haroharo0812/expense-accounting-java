package kikan.core.services;

import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.ApprovalHistory;
import kikan.core.models.ApprovalInboxItem;
import kikan.core.models.ApprovalTask;
import kikan.core.models.Codes;
import kikan.core.models.EvidenceSource;
import kikan.core.models.FieldTypes;
import kikan.core.models.GeneralRequest;
import kikan.core.models.GeneralRequestFilter;
import kikan.core.models.RequestField;
import kikan.core.models.RequestType;
import kikan.core.models.User;
import kikan.core.models.ValidationIssue;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;

import static kikan.core.data.Database.p;

/**
 * 稟議・購買・出張・押印・休暇などの汎用申請ワークフロー。
 * 入力項目は申請種別マスタで定義し、承認ルートは m_approval_rule の RuleGroup で切り替える。
 */
public final class GeneralRequestService {
    private final Database db;
    private final AuditService audit;

    public GeneralRequestService(Database db, AuditService audit) {
        this.db = db;
        this.audit = audit;
    }

    /*================================================================
     * 申請種別マスタ
     *==============================================================*/

    private static RequestType mapType(Row r) throws SQLException {
        var x = new RequestType();
        x.requestTypeCode = r.getString("RequestTypeCode");
        x.typeName = r.getString("TypeName");
        x.description = r.getStringOrNull("Description");
        x.numberPrefix = r.getString("NumberPrefix");
        x.hasAmount = r.getBool("HasAmount");
        x.amountLabel = r.getStringOrNull("AmountLabel");
        x.ruleGroup = r.getString("RuleGroup");
        x.bodyLabel = r.getStringOrNull("BodyLabel");
        x.displayOrder = r.getInt("DisplayOrder");
        x.isActive = r.getBool("IsActive");
        return x;
    }

    private static final String TypeSelect = """

            SELECT RequestTypeCode, TypeName, Description, NumberPrefix, HasAmount, AmountLabel,
                   RuleGroup, BodyLabel, DisplayOrder, IsActive
            FROM dbo.m_request_type""";

    public List<RequestType> listTypes() {
        return listTypes(true, false);
    }

    public List<RequestType> listTypes(boolean activeOnly) {
        return listTypes(activeOnly, false);
    }

    public List<RequestType> listTypes(boolean activeOnly, boolean withFields) {
        var types = db.query(TypeSelect + """

                WHERE (@ActiveOnly = 0 OR IsActive = 1)
                ORDER BY DisplayOrder, RequestTypeCode;""", GeneralRequestService::mapType, p("@ActiveOnly", activeOnly));

        if (withFields) {
            var fields = listAllFields();
            for (var t : types)
                t.fields = new ArrayList<>(fields.stream().filter(f -> f.requestTypeCode.equals(t.requestTypeCode)).toList());
        }
        return types;
    }

    public RequestType getType(String code) {
        return getType(code, true);
    }

    public RequestType getType(String code, boolean withFields) {
        var t = db.queryFirst(TypeSelect + " WHERE RequestTypeCode = @C;", GeneralRequestService::mapType, p("@C", code));
        if (t == null) return null;
        if (withFields) t.fields = listFields(code);
        return t;
    }

    private static RequestField mapField(Row r) throws SQLException {
        var x = new RequestField();
        x.requestTypeCode = r.getString("RequestTypeCode");
        x.fieldNo = r.getInt("FieldNo");
        x.fieldName = r.getString("FieldName");
        x.fieldType = r.getString("FieldType");
        x.isRequired = r.getBool("IsRequired");
        x.choices = r.getStringOrNull("Choices");
        x.hintText = r.getStringOrNull("HintText");
        x.displayOrder = r.getInt("DisplayOrder");
        return x;
    }

    private static final String FieldSelect = """

            SELECT RequestTypeCode, FieldNo, FieldName, FieldType, IsRequired, Choices, HintText, DisplayOrder
            FROM dbo.m_request_field""";

    public List<RequestField> listFields(String requestTypeCode) {
        return db.query(FieldSelect + " WHERE RequestTypeCode = @C ORDER BY DisplayOrder, FieldNo;",
                GeneralRequestService::mapField, p("@C", requestTypeCode));
    }

    public List<RequestField> listAllFields() {
        return db.query(FieldSelect + " ORDER BY RequestTypeCode, DisplayOrder, FieldNo;", GeneralRequestService::mapField);
    }

    /*================================================================
     * 申請の参照
     *==============================================================*/

    private static final String RequestSelect = """

            SELECT r.RequestId, r.RequestNo, r.RequestTypeCode, t.TypeName, r.ApplicantUserId,
                   u.UserName AS ApplicantName, r.DeptCode, d.DeptName, r.RequestDate, r.Title,
                   r.Amount, r.Body, r.Status, r.CurrentStepNo, r.SubmittedAt, r.CompletedAt, r.Remarks,
                   r.CreatedAt, r.CreatedByUserId, r.UpdatedAt, r.UpdatedByUserId, r.RowVer
            FROM dbo.t_general_request r
            INNER JOIN dbo.m_request_type t ON t.RequestTypeCode = r.RequestTypeCode
            INNER JOIN dbo.m_user u ON u.UserId = r.ApplicantUserId
            INNER JOIN dbo.m_department d ON d.DeptCode = r.DeptCode""";

    private static GeneralRequest mapRequest(Row r) throws SQLException {
        var x = new GeneralRequest();
        x.requestId = r.getInt("RequestId");
        x.requestNo = r.getString("RequestNo");
        x.requestTypeCode = r.getString("RequestTypeCode");
        x.typeName = r.getStringOrNull("TypeName");
        x.applicantUserId = r.getInt("ApplicantUserId");
        x.applicantName = r.getStringOrNull("ApplicantName");
        x.deptCode = r.getString("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.requestDate = r.getDate("RequestDate");
        x.title = r.getString("Title");
        x.amount = r.getDecimal("Amount");
        x.body = r.getStringOrNull("Body");
        x.status = r.getString("Status");
        x.currentStepNo = r.getInt("CurrentStepNo");
        x.submittedAt = r.getDateTimeOrNull("SubmittedAt");
        x.completedAt = r.getDateTimeOrNull("CompletedAt");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        x.updatedAt = r.getDateTime("UpdatedAt");
        x.updatedByUserId = r.getInt("UpdatedByUserId");
        x.rowVer = r.getBytes("RowVer");
        return x;
    }

    private static final String TaskSelect = """

            SELECT t.TaskId, t.RequestId, t.StepNo, t.StepName, t.ApproverType, t.ApproverRole,
                   t.ApproverUserId, au.UserName AS ApproverName, t.Status, t.ActedByUserId,
                   cu.UserName AS ActedByName, t.ActedAt, t.Comment
            FROM dbo.t_general_approval_task t
            LEFT JOIN dbo.m_user au ON au.UserId = t.ApproverUserId
            LEFT JOIN dbo.m_user cu ON cu.UserId = t.ActedByUserId""";

    private static ApprovalTask mapTask(Row r) throws SQLException {
        var x = new ApprovalTask();
        x.taskId = r.getInt("TaskId");
        x.requestId = r.getInt("RequestId");
        x.stepNo = r.getInt("StepNo");
        x.stepName = r.getString("StepName");
        x.approverType = r.getString("ApproverType");
        x.approverRole = r.getStringOrNull("ApproverRole");
        x.approverUserId = r.getIntOrNull("ApproverUserId");
        x.approverName = r.getStringOrNull("ApproverName");
        x.status = r.getString("Status");
        x.actedByUserId = r.getIntOrNull("ActedByUserId");
        x.actedByName = r.getStringOrNull("ActedByName");
        x.actedAt = r.getDateTimeOrNull("ActedAt");
        x.comment = r.getStringOrNull("Comment");
        return x;
    }

    private record FieldValue(int fieldNo, String value) { }

    public GeneralRequest get(int requestId) {
        var req = db.queryFirst(RequestSelect + " WHERE r.RequestId = @Id;", GeneralRequestService::mapRequest, p("@Id", requestId));
        if (req == null) return null;

        req.tasks = db.query(TaskSelect + " WHERE t.RequestId = @Id ORDER BY t.StepNo;", GeneralRequestService::mapTask, p("@Id", requestId));

        for (var fv : db.query(
                "SELECT FieldNo, FieldValue FROM dbo.t_general_request_value WHERE RequestId = @Id;",
                r -> new FieldValue(r.getInt(0), r.isDBNull(1) ? null : r.getString(1)), p("@Id", requestId))) {
            req.values.put(fv.fieldNo(), fv.value());
        }

        return req;
    }

    public List<GeneralRequest> search(GeneralRequestFilter f) {
        return db.query(RequestSelect + """

                WHERE (@From IS NULL OR r.RequestDate >= @From)
                  AND (@To IS NULL OR r.RequestDate <= @To)
                  AND (@Status IS NULL OR r.Status = @Status)
                  AND (@Type IS NULL OR r.RequestTypeCode = @Type)
                  AND (@Applicant IS NULL OR r.ApplicantUserId = @Applicant)
                  AND (@Dept IS NULL OR r.DeptCode = @Dept)
                  AND (@Kw IS NULL OR r.Title LIKE @Kw OR r.RequestNo LIKE @Kw OR r.Body LIKE @Kw)
                ORDER BY r.RequestId DESC;""", GeneralRequestService::mapRequest,
                p("@From", f.from), p("@To", f.to),
                p("@Status", isBlank(f.status) ? null : f.status),
                p("@Type", isBlank(f.requestTypeCode) ? null : f.requestTypeCode),
                p("@Applicant", f.applicantUserId),
                p("@Dept", isBlank(f.deptCode) ? null : f.deptCode),
                p("@Kw", isBlank(f.keyword) ? null : "%" + f.keyword + "%"));
    }

    public List<ApprovalHistory> getHistory(int requestId) {
        return db.query("""

                SELECT h.HistoryId, h.RequestId, h.StepNo, h.ActionCode, h.ActorUserId,
                       u.UserName AS ActorName, h.Comment, h.ActedAt
                FROM dbo.t_general_approval_history h
                INNER JOIN dbo.m_user u ON u.UserId = h.ActorUserId
                WHERE h.RequestId = @Id
                ORDER BY h.HistoryId;""", r -> {
            var x = new ApprovalHistory();
            x.historyId = r.getInt("HistoryId");
            x.requestId = r.getInt("RequestId");
            x.stepNo = r.getInt("StepNo");
            x.actionCode = r.getString("ActionCode");
            x.actorUserId = r.getInt("ActorUserId");
            x.actorName = r.getStringOrNull("ActorName");
            x.comment = r.getStringOrNull("Comment");
            x.actedAt = r.getDateTime("ActedAt");
            return x;
        }, p("@Id", requestId));
    }

    /** 自分が承認すべき汎用申請の一覧。 */
    public List<ApprovalInboxItem> getApprovalInbox(User user) {
        return db.query("""

                SELECT r.RequestId, r.RequestNo, r.RequestDate, u.UserName AS ApplicantName,
                       d.DeptName, t.TypeName + N' : ' + r.Title AS Title, r.Amount, k.StepNo, k.StepName, r.SubmittedAt
                FROM dbo.t_general_approval_task k
                INNER JOIN dbo.t_general_request r ON r.RequestId = k.RequestId
                INNER JOIN dbo.m_request_type t ON t.RequestTypeCode = r.RequestTypeCode
                INNER JOIN dbo.m_user u ON u.UserId = r.ApplicantUserId
                INNER JOIN dbo.m_department d ON d.DeptCode = r.DeptCode
                WHERE k.Status = @Waiting
                  AND r.Status = @Pending
                  AND k.StepNo = r.CurrentStepNo
                  AND r.ApplicantUserId <> @Me
                  AND ( k.ApproverUserId = @Me
                     OR (k.ApproverType = @RoleType AND k.ApproverRole = @MyRole) )
                ORDER BY r.SubmittedAt;""", r -> {
            var x = new ApprovalInboxItem();
            x.requestId = r.getInt("RequestId");
            x.requestNo = r.getString("RequestNo");
            x.requestDate = r.getDate("RequestDate");
            x.applicantName = r.getString("ApplicantName");
            x.deptName = r.getString("DeptName");
            x.title = r.getString("Title");
            x.totalAmount = r.getDecimal("Amount");
            x.stepNo = r.getInt("StepNo");
            x.stepName = r.getString("StepName");
            x.submittedAt = r.getDateTimeOrNull("SubmittedAt");
            return x;
        },
                p("@Waiting", Codes.TaskWaiting), p("@Pending", Codes.ReqPending),
                p("@Me", user.userId), p("@RoleType", Codes.ApproverRole), p("@MyRole", user.roleCode));
    }

    /*================================================================
     * 入力チェック
     *==============================================================*/

    public List<ValidationIssue> validate(GeneralRequest req, RequestType type) {
        var issues = new ArrayList<ValidationIssue>();

        if (isBlank(req.title))
            issues.add(new ValidationIssue(true, "件名", "件名を入力してください。"));

        if (type.hasAmount && req.amount.signum() <= 0)
            issues.add(new ValidationIssue(false, type.amountCaption(), type.amountCaption() + "が 0 円です。金額が不要な申請でなければ入力してください。"));

        if (req.requestDate.isAfter(LocalDate.now()))
            issues.add(new ValidationIssue(true, "申請日", "申請日が未来日です。"));

        var ordered = type.fields.stream().sorted(Comparator.comparingInt(f -> f.displayOrder)).toList();
        for (var field : ordered) {
            var value = req.values.get(field.fieldNo);
            var text = value == null ? "" : value.strip();

            if (field.isRequired && text.isEmpty()) {
                issues.add(new ValidationIssue(true, field.fieldName, "入力してください。"));
                continue;
            }
            if (text.isEmpty()) continue;

            switch (field.fieldType) {
                case FieldTypes.Date -> {
                    if (tryParseDate(text) == null)
                        issues.add(new ValidationIssue(true, field.fieldName, "日付として認識できません (" + text + ")。"));
                }
                case FieldTypes.Number, FieldTypes.Amount -> {
                    if (tryParseDecimal(text.replace(",", "")) == null)
                        issues.add(new ValidationIssue(true, field.fieldName, "数値として認識できません (" + text + ")。"));
                }
                case FieldTypes.Choice -> {
                    var list = field.choiceList();
                    if (list.length > 0 && !Arrays.asList(list).contains(text))
                        issues.add(new ValidationIssue(true, field.fieldName, "選択肢にない値です (" + text + ")。"));
                }
                default -> { }
            }
        }

        // 期間の整合 (開始日と終了日を持つ種別)
        var start = findValue(req, type, "開始日");
        if (start == null) start = findValue(req, type, "出発日");
        var end = findValue(req, type, "終了日");
        if (end == null) end = findValue(req, type, "帰着日");
        var s = tryParseDate(start);
        var e = tryParseDate(end);
        if (s != null && e != null && e.isBefore(s))
            issues.add(new ValidationIssue(true, "期間", "終了日が開始日より前になっています。"));

        return issues;
    }

    private static String findValue(GeneralRequest req, RequestType type, String fieldName) {
        var f = type.fields.stream().filter(x -> x.fieldName.equals(fieldName)).findFirst().orElse(null);
        if (f == null) return null;
        return req.values.get(f.fieldNo);
    }

    private static final Pattern DATE_PATTERN = Pattern.compile(
            "^\\s*(\\d{4})[/\\-.年](\\d{1,2})[/\\-.月](\\d{1,2})日?(?:[ T](\\d{1,2}):(\\d{1,2})(?::(\\d{1,2})(?:\\.\\d+)?)?)?\\s*$");

    /**
     * 日付として読める文字列なら日時を返す。読めなければ null。
     * (C# の DateTime.TryParse を日本語環境で使ったときの主な形 : 2026/10/11, 2026-10-11, 2026年10月11日, 時刻付き)
     */
    public static LocalDateTime tryParseDate(String text) {
        if (text == null) return null;
        var m = DATE_PATTERN.matcher(text);
        if (!m.matches()) return null;
        try {
            var d = LocalDate.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), Integer.parseInt(m.group(3)));
            int hh = m.group(4) == null ? 0 : Integer.parseInt(m.group(4));
            int mm = m.group(5) == null ? 0 : Integer.parseInt(m.group(5));
            int ss = m.group(6) == null ? 0 : Integer.parseInt(m.group(6));
            return d.atTime(hh, mm, ss);
        } catch (Exception ex) {
            return null;
        }
    }

    /** 数値として読める文字列なら値を返す。読めなければ null (C# の decimal.TryParse)。 */
    public static BigDecimal tryParseDecimal(String text) {
        if (text == null) return null;
        var t = text.strip();
        if (t.isEmpty()) return null;
        try {
            return new BigDecimal(t);
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    /*================================================================
     * 登録・更新・削除
     *==============================================================*/

    private record CurVer(String status, byte[] rowVer) { }

    private record CurApplicant(String status, String no, int applicant) { }

    public int save(User actor, GeneralRequest req) {
        if (req.requestId != 0 && !req.isEditable())
            throw new BusinessException("ステータスが「" + req.statusName() + "」の申請は編集できません。");

        if (req.requestId != 0 && req.applicantUserId != actor.userId && !actor.isAdmin())
            throw new BusinessException("他の利用者の申請は編集できません。");

        var type = getType(req.requestTypeCode);
        if (type == null) throw new BusinessException("申請種別 '" + req.requestTypeCode + "' が存在しません。");

        return db.inTransaction(tx -> {
            if (req.requestId == 0) {
                req.requestNo = NumberGenerator.nextGeneralNo(tx, type.numberPrefix, req.requestDate);
                req.status = Codes.ReqDraft;

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_general_request
                         (RequestNo, RequestTypeCode, ApplicantUserId, DeptCode, RequestDate, Title, Amount, Body,
                          Status, CurrentStepNo, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.RequestId
                        VALUES (@No, @Type, @Applicant, @Dept, @Date, @Title, @Amount, @Body, @Status, 0, @Remarks, @User, @User);""",
                        p("@No", req.requestNo), p("@Type", req.requestTypeCode), p("@Applicant", req.applicantUserId),
                        p("@Dept", req.deptCode), p("@Date", req.requestDate), p("@Title", req.title),
                        p("@Amount", req.amount), p("@Body", req.body), p("@Status", req.status),
                        p("@Remarks", req.remarks), p("@User", actor.userId));

                req.requestId = Conv.toInt(id);
                AuditService.log(tx, actor, "GENERAL_CREATED", "GENERAL", String.valueOf(req.requestId),
                        req.requestNo + " " + type.typeName);
            } else {
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_general_request WITH (UPDLOCK) WHERE RequestId = @Id;",
                        r -> new CurVer(r.getString(0), r.getBytes(1)), p("@Id", req.requestId));
                if (cur == null) throw new BusinessException("対象の申請が見つかりません。");

                if (!(Codes.ReqDraft.equals(cur.status()) || Codes.ReqReturned.equals(cur.status())))
                    throw new BusinessException("ステータスが「" + Codes.requestStatusName(cur.status()) + "」に変わっています。画面を再表示してください。");

                if (req.rowVer != null && !Arrays.equals(cur.rowVer(), req.rowVer))
                    throw new BusinessException("他の利用者がこの申請を更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_general_request
                        SET DeptCode = @Dept, RequestDate = @Date, Title = @Title, Amount = @Amount, Body = @Body,
                            Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Id;""",
                        p("@Id", req.requestId), p("@Dept", req.deptCode), p("@Date", req.requestDate),
                        p("@Title", req.title), p("@Amount", req.amount), p("@Body", req.body),
                        p("@Remarks", req.remarks), p("@User", actor.userId));

                Database.execute(tx,
                        "DELETE FROM dbo.t_general_request_value WHERE RequestId = @Id;", p("@Id", req.requestId));

                AuditService.log(tx, actor, "GENERAL_UPDATED", "GENERAL", String.valueOf(req.requestId), req.requestNo);
            }

            for (var entry : req.values.entrySet()) {
                var value = entry.getValue();
                if (isBlank(value)) continue;
                Database.execute(tx, """

                        INSERT INTO dbo.t_general_request_value (RequestId, FieldNo, FieldValue)
                        VALUES (@Id, @No, @Value);""",
                        p("@Id", req.requestId), p("@No", entry.getKey()), p("@Value", value.strip()));
            }

            // C# 版の不具合を修正: 保存後に RowVer を読み直していなかったため、同じ画面で
            // もう一度保存する (申請に失敗して直してから再保存する) と「他の利用者が更新しました」で止まっていた。
            req.rowVer = Database.queryFirst(tx, "SELECT RowVer FROM dbo.t_general_request WHERE RequestId = @Id;",
                    r -> r.getBytes(0), p("@Id", req.requestId));

            return req.requestId;
        });
    }

    public void delete(User actor, int requestId) {
        db.inTransaction(tx -> {
            var cur = Database.queryFirst(tx,
                    "SELECT Status, RequestNo, ApplicantUserId FROM dbo.t_general_request WITH (UPDLOCK) WHERE RequestId = @Id;",
                    r -> new CurApplicant(r.getString(0), r.getString(1), r.getInt(2)), p("@Id", requestId));
            if (cur == null) throw new BusinessException("対象の申請が見つかりません。");

            if (cur.applicant() != actor.userId && !actor.isAdmin())
                throw new BusinessException("他の利用者の申請は削除できません。");

            if (!Codes.ReqDraft.equals(cur.status()))
                throw new BusinessException("下書きの申請のみ削除できます。申請済みのものは取下げてください。");

            // C# 版の不具合を修正: 下書きを削除しても証憑の登録 (t_evidence) が残り、どの申請にも属さない証憑になっていた。
            // 登録だけを消す (ファイルの実体は消さない。証憑の「登録解除」と同じ)。フォルダをロックした証憑があれば削除しない。
            var locked = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id AND IsFolderLocked = 1;",
                    p("@T", EvidenceSource.GeneralRequest), p("@Id", requestId)));
            if (locked > 0)
                throw new BusinessException("フォルダをロックした証憑があるため削除できません。先にロックを解除してください。");
            Database.execute(tx, "DELETE FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id;",
                    p("@T", EvidenceSource.GeneralRequest), p("@Id", requestId));

            Database.execute(tx, "DELETE FROM dbo.t_general_request WHERE RequestId = @Id;", p("@Id", requestId));
            AuditService.log(tx, actor, "GENERAL_DELETED", "GENERAL", String.valueOf(requestId), cur.no());
        });
    }

    /*================================================================
     * ワークフロー
     *==============================================================*/

    public void submit(User actor, int requestId) {
        submit(actor, requestId, null);
    }

    public void submit(User actor, int requestId, String comment) {
        db.inTransaction(tx -> {
            var req = Database.queryFirst(tx, RequestSelect + " WHERE r.RequestId = @Id;",
                    GeneralRequestService::mapRequest, p("@Id", requestId));
            if (req == null) throw new BusinessException("対象の申請が見つかりません。");

            if (req.applicantUserId != actor.userId && !actor.isAdmin())
                throw new BusinessException("他の利用者の申請は提出できません。");

            if (!req.isEditable())
                throw new BusinessException("ステータスが「" + req.statusName() + "」の申請は提出できません。");

            var type = Database.queryFirst(tx, TypeSelect + " WHERE RequestTypeCode = @C;",
                    GeneralRequestService::mapType, p("@C", req.requestTypeCode));
            if (type == null) throw new BusinessException("申請種別が見つかりません。");

            var steps = ApprovalRouteBuilder.build(tx, type.ruleGroup, req.amount,
                    req.deptCode, req.deptName != null ? req.deptName : req.deptCode, req.applicantUserId);

            Database.execute(tx, "DELETE FROM dbo.t_general_approval_task WHERE RequestId = @Id;", p("@Id", requestId));

            for (var s : steps) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_general_approval_task
                         (RequestId, StepNo, StepName, ApproverType, ApproverRole, ApproverUserId, Status, ActedByUserId, ActedAt, Comment)
                        VALUES (@Req, @Step, @Name, @Type, @Role, @User, @Status, @ActedBy, @ActedAt, @Comment);""",
                        p("@Req", requestId), p("@Step", s.stepNo), p("@Name", s.stepName),
                        p("@Type", s.approverType), p("@Role", s.approverRole), p("@User", s.approverUserId),
                        p("@Status", s.status), p("@ActedBy", s.actedByUserId), p("@ActedAt", s.actedAt),
                        p("@Comment", s.comment));
            }

            var firstWaiting = steps.stream().filter(s -> Codes.TaskWaiting.equals(s.status)).findFirst().orElse(null);

            if (firstWaiting == null) {
                Database.execute(tx, """

                        UPDATE dbo.t_general_request
                        SET Status = @Status, CurrentStepNo = 0, SubmittedAt = SYSDATETIME(), CompletedAt = SYSDATETIME(),
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Id;""",
                        p("@Status", Codes.ReqApproved), p("@User", actor.userId), p("@Id", requestId));
            } else {
                Database.execute(tx, """

                        UPDATE dbo.t_general_request
                        SET Status = @Status, CurrentStepNo = @Step, SubmittedAt = SYSDATETIME(), CompletedAt = NULL,
                            UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE RequestId = @Id;""",
                        p("@Status", Codes.ReqPending), p("@Step", firstWaiting.stepNo),
                        p("@User", actor.userId), p("@Id", requestId));
            }

            addHistory(tx, requestId, 0, Codes.ActSubmit, actor.userId, comment);
            AuditService.log(tx, actor, "GENERAL_SUBMITTED", "GENERAL", String.valueOf(requestId),
                    req.requestNo + " " + req.title);
        });
    }

    public void approve(User actor, int requestId, String comment) {
        actOnTask(actor, requestId, comment, Codes.TaskApproved);
    }

    public void reject(User actor, int requestId, String comment) {
        if (isBlank(comment))
            throw new BusinessException("却下する場合は理由を入力してください。");
        actOnTask(actor, requestId, comment, Codes.TaskRejected);
    }

    /** 差戻し。C# の Return (Java の予約語のため returnRequest)。 */
    public void returnRequest(User actor, int requestId, String comment) {
        if (isBlank(comment))
            throw new BusinessException("差戻しの場合は理由を入力してください。");
        actOnTask(actor, requestId, comment, Codes.TaskReturned);
    }

    private record ReqHead(int id, String no, int applicant, String status, int step) { }

    private record TaskHead(int taskId, int stepNo, String stepName, String type, String role, Integer userId, String status) { }

    private void actOnTask(User actor, int requestId, String comment, String action) {
        db.inTransaction(tx -> {
            var req = Database.queryFirst(tx, """

                    SELECT RequestId, RequestNo, ApplicantUserId, Status, CurrentStepNo
                    FROM dbo.t_general_request WITH (UPDLOCK) WHERE RequestId = @Id;""",
                    r -> new ReqHead(r.getInt(0), r.getString(1), r.getInt(2), r.getString(3), r.getInt(4)),
                    p("@Id", requestId));
            if (req == null) throw new BusinessException("対象の申請が見つかりません。");

            if (!Codes.ReqPending.equals(req.status()))
                throw new BusinessException("ステータスが「" + Codes.requestStatusName(req.status()) + "」のため承認操作はできません。画面を再表示してください。");

            if (req.applicant() == actor.userId)
                throw new BusinessException("自分自身の申請は承認できません。");

            var task = Database.queryFirst(tx, """

                    SELECT TaskId, StepNo, StepName, ApproverType, ApproverRole, ApproverUserId, Status
                    FROM dbo.t_general_approval_task WITH (UPDLOCK)
                    WHERE RequestId = @Id AND StepNo = @Step;""",
                    r -> new TaskHead(
                            r.getInt(0),
                            r.getInt(1),
                            r.getString(2),
                            r.getString(3),
                            r.isDBNull(4) ? null : r.getString(4),
                            r.isDBNull(5) ? null : r.getInt(5),
                            r.getString(6)), p("@Id", requestId), p("@Step", req.step()));
            if (task == null) throw new BusinessException("承認タスクが見つかりません。");

            if (!Codes.TaskWaiting.equals(task.status()))
                throw new BusinessException("このステップは既に処理済みです。画面を再表示してください。");

            if (!ApprovalRouteBuilder.canAct(actor, task.type(), task.role(), task.userId()))
                throw new BusinessException("「" + task.stepName() + "」を承認する権限がありません。");

            Database.execute(tx, """

                    UPDATE dbo.t_general_approval_task
                    SET Status = @Status, ActedByUserId = @User, ActedAt = SYSDATETIME(), Comment = @Comment
                    WHERE TaskId = @TaskId;""",
                    p("@Status", action), p("@User", actor.userId), p("@Comment", comment), p("@TaskId", task.taskId()));

            switch (action) {
                case Codes.TaskApproved -> {
                    var next = Database.scalar(tx, """

                            SELECT MIN(StepNo) FROM dbo.t_general_approval_task
                            WHERE RequestId = @Id AND StepNo > @Step AND Status = @Waiting;""",
                            p("@Id", requestId), p("@Step", req.step()), p("@Waiting", Codes.TaskWaiting));

                    if (next == null) {
                        Database.execute(tx, """

                                UPDATE dbo.t_general_request
                                SET Status = @Status, CurrentStepNo = 0, CompletedAt = SYSDATETIME(),
                                    UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                                WHERE RequestId = @Id;""",
                                p("@Status", Codes.ReqApproved), p("@User", actor.userId), p("@Id", requestId));
                    } else {
                        Database.execute(tx, """

                                UPDATE dbo.t_general_request
                                SET CurrentStepNo = @Next, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                                WHERE RequestId = @Id;""",
                                p("@Next", Conv.toInt(next)), p("@User", actor.userId), p("@Id", requestId));
                    }

                    addHistory(tx, requestId, task.stepNo(), Codes.ActApprove, actor.userId, comment);
                    AuditService.log(tx, actor, "GENERAL_APPROVED", "GENERAL", String.valueOf(requestId),
                            req.no() + " step" + task.stepNo() + " " + task.stepName());
                }

                case Codes.TaskRejected -> {
                    Database.execute(tx, """

                            UPDATE dbo.t_general_request
                            SET Status = @Status, CurrentStepNo = 0, CompletedAt = SYSDATETIME(),
                                UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                            WHERE RequestId = @Id;""",
                            p("@Status", Codes.ReqRejected), p("@User", actor.userId), p("@Id", requestId));
                    addHistory(tx, requestId, task.stepNo(), Codes.ActReject, actor.userId, comment);
                    AuditService.log(tx, actor, "GENERAL_REJECTED", "GENERAL", String.valueOf(requestId), req.no());
                }

                case Codes.TaskReturned -> {
                    Database.execute(tx, """

                            UPDATE dbo.t_general_request
                            SET Status = @Status, CurrentStepNo = 0, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                            WHERE RequestId = @Id;""",
                            p("@Status", Codes.ReqReturned), p("@User", actor.userId), p("@Id", requestId));
                    addHistory(tx, requestId, task.stepNo(), Codes.ActReturn, actor.userId, comment);
                    AuditService.log(tx, actor, "GENERAL_RETURNED", "GENERAL", String.valueOf(requestId), req.no());
                }

                default -> { }
            }
        });
    }

    public void cancel(User actor, int requestId, String comment) {
        db.inTransaction(tx -> {
            var cur = Database.queryFirst(tx,
                    "SELECT Status, RequestNo, ApplicantUserId FROM dbo.t_general_request WITH (UPDLOCK) WHERE RequestId = @Id;",
                    r -> new CurApplicant(r.getString(0), r.getString(1), r.getInt(2)), p("@Id", requestId));
            if (cur == null) throw new BusinessException("対象の申請が見つかりません。");

            if (cur.applicant() != actor.userId && !actor.isAdmin())
                throw new BusinessException("他の利用者の申請は取下げできません。");

            if (!(Codes.ReqDraft.equals(cur.status()) || Codes.ReqPending.equals(cur.status()) || Codes.ReqReturned.equals(cur.status())))
                throw new BusinessException("ステータスが「" + Codes.requestStatusName(cur.status()) + "」の申請は取下げできません。");

            Database.execute(tx, """

                    UPDATE dbo.t_general_request
                    SET Status = @Status, CurrentStepNo = 0, CompletedAt = SYSDATETIME(),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE RequestId = @Id;""",
                    p("@Status", Codes.ReqCanceled), p("@User", actor.userId), p("@Id", requestId));

            Database.execute(tx, """

                    UPDATE dbo.t_general_approval_task SET Status = @Skipped
                    WHERE RequestId = @Id AND Status = @Waiting;""",
                    p("@Skipped", Codes.TaskSkipped), p("@Id", requestId), p("@Waiting", Codes.TaskWaiting));

            addHistory(tx, requestId, 0, Codes.ActCancel, actor.userId, comment);
            AuditService.log(tx, actor, "GENERAL_CANCELED", "GENERAL", String.valueOf(requestId), cur.no());
        });
    }

    private static void addHistory(DbTx tx, int requestId, int stepNo,
                                   String action, int actorUserId, String comment) {
        Database.execute(tx, """

                INSERT INTO dbo.t_general_approval_history (RequestId, StepNo, ActionCode, ActorUserId, Comment)
                VALUES (@Req, @Step, @Action, @User, @Comment);""",
                p("@Req", requestId), p("@Step", stepNo), p("@Action", action),
                p("@User", actorUserId), p("@Comment", comment));
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
