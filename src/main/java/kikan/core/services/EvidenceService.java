package kikan.core.services;

import kikan.core.Fmt;
import kikan.core.data.AppSettings;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.Row;
import kikan.core.models.Evidence;
import kikan.core.models.EvidenceCheck;
import kikan.core.models.EvidenceSource;
import kikan.core.models.EvidenceStorage;
import kikan.core.models.User;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.DosFileAttributeView;
import java.nio.file.attribute.UserPrincipal;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;

import static kikan.core.data.Database.p;

/**
 * 証憑 (領収書・請求書などの添付ファイル) の登録とフォルダのロック。
 *
 * ・登録時に SHA-256 を記録し、後から差し替え・破損を検知できるようにする
 * ・「フォルダをロック」は、対象フォルダに書き込み・削除の拒否 ACL を設定して
 *   利用者による改ざん・誤削除を防ぐ (解除は経理・管理者のみ)
 */
public final class EvidenceService {
    private final Database db;
    private final AuditService audit;
    private final AppSettings settings;

    public EvidenceService(Database db, AuditService audit, AppSettings settings) {
        this.db = db;
        this.audit = audit;
        this.settings = settings;
    }

    /*================================================================
     * 参照
     *==============================================================*/

    private static final String Select = """

            SELECT e.EvidenceId, e.SourceType, e.SourceId, e.[LineNo], e.FileName, e.FilePath, e.FolderPath,
                   e.FileSize, e.Sha256, e.StorageMode, e.IsFolderLocked, e.LockedAt, e.Remarks,
                   e.RegisteredAt, e.RegisteredByUserId, u.UserName AS RegisteredByName
            FROM dbo.t_evidence e
            LEFT JOIN dbo.m_user u ON u.UserId = e.RegisteredByUserId""";

    private static Evidence map(Row r) throws SQLException {
        var x = new Evidence();
        x.evidenceId = r.getInt("EvidenceId");
        x.sourceType = r.getString("SourceType");
        x.sourceId = r.getInt("SourceId");
        x.lineNo = r.getIntOrNull("LineNo");
        x.fileName = r.getString("FileName");
        x.filePath = r.getString("FilePath");
        x.folderPath = r.getString("FolderPath");
        x.fileSize = r.getLong("FileSize");
        x.sha256 = r.getString("Sha256");
        x.storageMode = r.getString("StorageMode");
        x.isFolderLocked = r.getBool("IsFolderLocked");
        x.lockedAt = r.getDateTimeOrNull("LockedAt");
        x.remarks = r.getStringOrNull("Remarks");
        x.registeredAt = r.getDateTime("RegisteredAt");
        x.registeredByUserId = r.getInt("RegisteredByUserId");
        x.registeredByName = r.getStringOrNull("RegisteredByName");
        return x;
    }

    /** C# の List(sourceType, sourceId)。 */
    public List<Evidence> list(String sourceType, int sourceId) {
        return db.query(Select + """

                WHERE e.SourceType = @T AND e.SourceId = @Id
                ORDER BY e.[LineNo], e.EvidenceId;""", EvidenceService::map, p("@T", sourceType), p("@Id", sourceId));
    }

    public Evidence get(int evidenceId) {
        return db.queryFirst(Select + " WHERE e.EvidenceId = @Id;", EvidenceService::map, p("@Id", evidenceId));
    }

    public int countFor(String sourceType, int sourceId) {
        return Conv.toInt(db.scalar(
                "SELECT COUNT(*) FROM dbo.t_evidence WHERE SourceType = @T AND SourceId = @Id;",
                p("@T", sourceType), p("@Id", sourceId)));
    }

    /*================================================================
     * 登録
     *==============================================================*/

    public Evidence register(User actor, String sourceType, int sourceId, Integer lineNo, String sourceFilePath) {
        return register(actor, sourceType, sourceId, lineNo, sourceFilePath, EvidenceStorage.Copy, null);
    }

    public Evidence register(User actor, String sourceType, int sourceId, Integer lineNo, String sourceFilePath,
                             String storageMode) {
        return register(actor, sourceType, sourceId, lineNo, sourceFilePath, storageMode, null);
    }

    /**
     * ファイルを証憑として登録する。
     *
     * @param storageMode COPY : 証憑保管フォルダへ取り込む (既定)。LINK : 選択されたファイルのパスをそのまま登録する。
     */
    public Evidence register(User actor, String sourceType, int sourceId, Integer lineNo,
                             String sourceFilePath, String storageMode, String remarks) {
        if (!fileExists(sourceFilePath))
            throw new BusinessException("ファイルが見つかりません。\n" + sourceFilePath);

        var info = Path.of(sourceFilePath).toAbsolutePath().normalize();
        long length;
        try {
            length = Files.size(info);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        if (length == 0)
            throw new BusinessException("サイズが 0 バイトのファイルは登録できません。");
        if (length > 50L * 1024 * 1024)
            throw new BusinessException("ファイルサイズが大きすぎます (" + (length / 1024 / 1024) + " MB)。50MB 以内にしてください。");

        var infoName = info.getFileName().toString();
        String finalPath;
        if (EvidenceStorage.Copy.equals(storageMode)) {
            var folder = getStorageFolder(sourceType, sourceId);
            try {
                Files.createDirectories(Path.of(folder));

                var name = Fmt.d(LocalDateTime.now(), "yyyyMMddHHmmssfff") + "_" + sanitizeFileName(infoName);
                finalPath = Path.of(folder, name).toString();
                Files.copy(info, Path.of(finalPath), StandardCopyOption.COPY_ATTRIBUTES);
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }

            // 取り込んだ証憑は読み取り専用にする
            trySetReadOnly(finalPath, true);
        } else {
            finalPath = info.toString();
        }

        var hash = computeSha256(finalPath);
        var parent = Path.of(finalPath).getParent();
        var folderPath = parent == null ? "" : parent.toString();

        var id = db.scalar("""

                INSERT INTO dbo.t_evidence
                 (SourceType, SourceId, [LineNo], FileName, FilePath, FolderPath, FileSize, Sha256,
                  StorageMode, IsFolderLocked, Remarks, RegisteredByUserId)
                OUTPUT INSERTED.EvidenceId
                VALUES (@T, @Sid, @Line, @Name, @Path, @Folder, @Size, @Hash, @Mode, 0, @Remarks, @User);""",
                p("@T", sourceType), p("@Sid", sourceId), p("@Line", lineNo),
                p("@Name", infoName), p("@Path", finalPath), p("@Folder", folderPath),
                p("@Size", length), p("@Hash", hash), p("@Mode", storageMode),
                p("@Remarks", remarks), p("@User", actor.userId));

        audit.log(actor, "EVIDENCE_REGISTERED", sourceType, String.valueOf(sourceId),
                infoName + " (" + storageMode + ") " + finalPath);

        return get(Conv.toInt(id));
    }

    /** 証憑の登録を解除する。取り込んだファイルの実体は削除しない。 */
    public void remove(User actor, int evidenceId) {
        var e = get(evidenceId);
        if (e == null) throw new BusinessException("対象の証憑が見つかりません。");

        if (e.isFolderLocked)
            throw new BusinessException("フォルダがロックされています。先にロックを解除してください。");

        db.execute("DELETE FROM dbo.t_evidence WHERE EvidenceId = @Id;", p("@Id", evidenceId));
        audit.log(actor, "EVIDENCE_REMOVED", e.sourceType, String.valueOf(e.sourceId), e.fileName + " " + e.filePath);
    }

    /** 登録内容と実ファイルを突き合わせる。 */
    public EvidenceCheck verify(Evidence e) {
        if (!fileExists(e.filePath))
            return new EvidenceCheck(e, false, false, "ファイルが見つかりません。移動または削除された可能性があります。");

        try {
            var hash = computeSha256(e.filePath);
            return hash.equalsIgnoreCase(e.sha256)
                    ? new EvidenceCheck(e, true, true, "登録時と同一のファイルです。")
                    : new EvidenceCheck(e, true, false, "登録時からファイルの内容が変わっています。");
        } catch (Exception ex) {
            var msg = ex instanceof UncheckedIOException u && u.getCause() != null ? u.getCause().getMessage() : ex.getMessage();
            return new EvidenceCheck(e, true, false, "検証できませんでした : " + msg);
        }
    }

    public List<EvidenceCheck> verifyAll(String sourceType, int sourceId) {
        return new ArrayList<>(list(sourceType, sourceId).stream().map(this::verify).toList());
    }

    /*================================================================
     * フォルダのロック
     *==============================================================*/

    /** ロックしてはいけないフォルダかどうかを判定する。理由があれば返す。 */
    public static String validateLockTarget(String folderPath) {
        if (folderPath == null || folderPath.isBlank()) return "フォルダが指定されていません。";
        if (!directoryExists(folderPath)) return "フォルダが存在しません。\n" + folderPath;

        var full = trimEndSeparator(Path.of(folderPath).toAbsolutePath().normalize().toString());

        // ドライブ直下は対象外
        var rootPath = Path.of(full).getRoot();
        var root = rootPath == null ? null : trimEndSeparator(rootPath.toString());
        if (full.equalsIgnoreCase(root))
            return "ドライブ直下のフォルダはロックできません。";

        for (var f : forbiddenFolders()) {
            if (f == null || f.isEmpty()) continue;
            var target = trimEndSeparator(Path.of(f).toAbsolutePath().normalize().toString());
            if (full.equalsIgnoreCase(target))
                return "システムまたは個人の標準フォルダはロックできません。\n" + full + "\n\n証憑専用のフォルダを用意してください。";
        }

        return null;
    }

    /**
     * ロックしてはいけない標準フォルダ (C# の Environment.GetFolderPath と同じ並び)。
     * Windows / System / ProgramFiles / ProgramFilesX86 / UserProfile / Desktop / MyDocuments / MyPictures。
     */
    static List<String> forbiddenFolders() {
        var list = new ArrayList<String>();
        var windir = env("SystemRoot", env("windir", null));
        list.add(windir);
        list.add(windir == null ? null : Path.of(windir, "System32").toString());
        list.add(env("ProgramFiles", null));
        list.add(env("ProgramFiles(x86)", null));
        var profile = env("USERPROFILE", System.getProperty("user.home"));
        list.add(profile);
        list.add(shellFolder("Desktop", profile == null ? null : Path.of(profile, "Desktop").toString()));
        list.add(shellFolder("Personal", profile == null ? null : Path.of(profile, "Documents").toString()));
        list.add(shellFolder("My Pictures", profile == null ? null : Path.of(profile, "Pictures").toString()));
        return list;
    }

    private static String env(String name, String fallback) {
        var v = System.getenv(name);
        return v == null || v.isEmpty() ? fallback : v;
    }

    /**
     * シェルフォルダ (OneDrive へ移した Desktop などもある) の実際の場所。
     * レジストリの User Shell Folders を読み、読めなければ既定の場所。
     */
    private static String shellFolder(String valueName, String fallback) {
        try {
            var pb = new ProcessBuilder("reg", "query",
                    "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Explorer\\User Shell Folders", "/v", valueName);
            pb.redirectErrorStream(true);
            var proc = pb.start();
            String out;
            try (InputStream in = proc.getInputStream()) {
                out = new String(in.readAllBytes(), consoleCharset());
            }
            proc.waitFor();
            for (var line : out.split("\\R")) {
                var t = line.strip();
                if (!t.startsWith(valueName)) continue;
                int i = t.indexOf("REG_");
                if (i < 0) continue;
                int j = t.indexOf(' ', i);
                if (j < 0) continue;
                var value = t.substring(j).strip();
                return expandEnv(value);
            }
        } catch (Exception ignored) {
            // 既定の場所を使う
        }
        return fallback;
    }

    private static String expandEnv(String s) {
        var sb = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            int a = s.indexOf('%', i);
            if (a < 0) { sb.append(s.substring(i)); break; }
            int b = s.indexOf('%', a + 1);
            if (b < 0) { sb.append(s.substring(i)); break; }
            sb.append(s, i, a);
            var v = System.getenv(s.substring(a + 1, b));
            sb.append(v != null ? v : s.substring(a, b + 1));
            i = b + 1;
        }
        return sb.toString();
    }

    /**
     * 証憑の格納フォルダに書き込み・削除の拒否 ACL を設定する。
     * 既定では Users グループに対して「削除」「書き込み」「属性の書き込み」を拒否する。
     *
     * ロックは証憑を登録した本人でも実行できる (自分の証憑を保全するため)。
     * 解除は経理・管理者に限る。
     */
    public void lockFolder(User actor, int evidenceId) {
        var e = get(evidenceId);
        if (e == null) throw new BusinessException("対象の証憑が見つかりません。");
        if (e.isFolderLocked) throw new BusinessException("このフォルダは既にロックされています。");

        var error = validateLockTarget(e.folderPath);
        if (error != null) throw new BusinessException(error);

        applyDenyRule(e.folderPath, true);

        db.execute("""

                UPDATE dbo.t_evidence SET IsFolderLocked = 1, LockedAt = SYSDATETIME()
                WHERE FolderPath = @F;""", p("@F", e.folderPath));

        audit.log(actor, "EVIDENCE_FOLDER_LOCKED", e.sourceType, String.valueOf(e.sourceId), e.folderPath);
    }

    /** フォルダのロックを解除する。理由を監査ログに残す。 */
    public void unlockFolder(User actor, int evidenceId, String reason) {
        requireAccounting(actor);
        if (reason == null || reason.isBlank())
            throw new BusinessException("ロック解除の理由を入力してください。");

        var e = get(evidenceId);
        if (e == null) throw new BusinessException("対象の証憑が見つかりません。");
        if (!e.isFolderLocked) throw new BusinessException("このフォルダはロックされていません。");

        applyDenyRule(e.folderPath, false);

        db.execute("""

                UPDATE dbo.t_evidence SET IsFolderLocked = 0, LockedAt = NULL
                WHERE FolderPath = @F;""", p("@F", e.folderPath));

        audit.log(actor, "EVIDENCE_FOLDER_UNLOCKED", e.sourceType, String.valueOf(e.sourceId),
                e.folderPath + " / 理由: " + reason);
    }

    /** BUILTIN\Users の SID (どの言語の Windows でも同じ)。 */
    static final String UsersSid = "S-1-5-32-545";

    /** 実際の ACL からロック状態を確認する。 */
    public static boolean isFolderLockedOnDisk(String folderPath) {
        try {
            if (!directoryExists(folderPath)) return false;

            var view = Files.getFileAttributeView(Path.of(folderPath), AclFileAttributeView.class);
            if (view == null) return false;
            var users = usersPrincipal(Path.of(folderPath));

            for (var rule : view.getAcl()) {
                if (rule.type() == AclEntryType.DENY
                        && isUsers(rule.principal(), users)
                        && rule.permissions().contains(AclEntryPermission.DELETE)) {
                    return true;
                }
            }
            return false;
        } catch (Exception ex) {
            return false;
        }
    }

    private static UserPrincipal usersPrincipal(Path anyPath) {
        var lookup = anyPath.getFileSystem().getUserPrincipalLookupService();
        for (var name : new String[] {"BUILTIN\\Users", "Users"}) {
            try {
                return lookup.lookupPrincipalByGroupName(name);
            } catch (Exception ignored) {
                // 次の名前で探す
            }
        }
        return null;
    }

    private static boolean isUsers(UserPrincipal principal, UserPrincipal users) {
        if (principal == null) return false;
        if (users != null && principal.equals(users)) return true;
        var n = principal.getName();
        return n != null && (n.equalsIgnoreCase("BUILTIN\\Users") || n.equalsIgnoreCase(UsersSid));
    }

    /**
     * 拒否 ACL の付け外し。C# の FileSystemAccessRule (Users / 拒否 / ContainerInherit|ObjectInherit) と同じものを、
     * Windows 標準の icacls で設定する (SetNamedSecurityInfo と同じく、配下のファイルへも継承が伝わる)。
     * 拒否する権利: Delete / DeleteSubdirectoriesAndFiles / WriteData / AppendData / WriteAttributes /
     * WriteExtendedAttributes / ChangePermissions / TakeOwnership。
     */
    private static void applyDenyRule(String folderPath, boolean add) {
        final String DeniedRights = "(OI)(CI)(DE,DC,WD,AD,WA,WEA,WDAC,WO)";

        try {
            var cmd = new ArrayList<String>();
            cmd.add("icacls");
            cmd.add(folderPath);
            if (add) {
                cmd.add("/deny");
                cmd.add("*" + UsersSid + ":" + DeniedRights);
            } else {
                // C# の RemoveAccessRule と同じく、Users の拒否エントリを取り除く
                cmd.add("/remove:d");
                cmd.add("*" + UsersSid);
            }
            var pb = new ProcessBuilder(cmd);
            pb.redirectErrorStream(true);
            var proc = pb.start();
            String out;
            try (InputStream in = proc.getInputStream()) {
                out = new String(in.readAllBytes(), consoleCharset());
            }
            int code = proc.waitFor();
            if (code != 0) {
                var lower = out.toLowerCase(Locale.ROOT);
                if (lower.contains("access is denied") || out.contains("アクセスが拒否されました"))
                    throw new UnauthorizedAccess();
                throw new IllegalStateException(out.strip());
            }
        } catch (UnauthorizedAccess ex) {
            throw new BusinessException(
                    "フォルダのアクセス権を変更する権限がありません。\n" +
                    "アプリケーションを管理者として実行するか、フォルダの所有者に依頼してください。\n\n" + folderPath);
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new BusinessException("フォルダのロック状態を変更できませんでした。\n" + folderPath + "\n\n" + ex.getMessage());
        }
    }

    /** C# の UnauthorizedAccessException にあたる (icacls が「アクセス拒否」で失敗したとき)。 */
    private static final class UnauthorizedAccess extends RuntimeException {
        UnauthorizedAccess() {
            super(null, null, false, false);
        }
    }

    /** コンソールのコードページ (日本語 Windows は 932)。 */
    private static Charset consoleCharset() {
        var enc = System.getProperty("native.encoding");
        try {
            if (enc != null) return Charset.forName(enc);
        } catch (Exception ignored) {
            // 下へ
        }
        try {
            return Charset.forName("windows-31j");
        } catch (Exception ex) {
            return Charset.defaultCharset();
        }
    }

    /*================================================================
     * 補助
     *==============================================================*/

    /** 証憑保管フォルダ (申請単位でサブフォルダを作る)。 */
    public String getStorageFolder(String sourceType, int sourceId) {
        var kind = EvidenceSource.GeneralRequest.equals(sourceType) ? "general" : "expense";
        var baseFolder = settings.receiptFolder == null ? "" : settings.receiptFolder;
        return Path.of(baseFolder, kind, String.format("%08d", sourceId)).toString();
    }

    public static String computeSha256(String path) {
        try (var stream = Files.newInputStream(Path.of(path))) {
            var md = MessageDigest.getInstance("SHA-256");
            var buf = new byte[81920];
            int n;
            while ((n = stream.read(buf)) > 0) md.update(buf, 0, n);
            return HexFormat.of().withUpperCase().formatHex(md.digest());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        } catch (java.security.NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static void trySetReadOnly(String path, boolean readOnly) {
        try {
            var view = Files.getFileAttributeView(Path.of(path), DosFileAttributeView.class);
            if (view != null) view.setReadOnly(readOnly);
            else Path.of(path).toFile().setWritable(!readOnly);
        } catch (Exception ignored) {
            /* 属性の変更に失敗しても登録自体は継続する */
        }
    }

    /** C# の Path.GetInvalidFileNameChars (Windows) : 制御文字と " < > | : * ? \ /。 */
    private static String sanitizeFileName(String name) {
        var sb = new StringBuilder(name.length());
        for (var c : name.toCharArray()) {
            boolean bad = c < 32 || c == '"' || c == '<' || c == '>' || c == '|' || c == ':' || c == '*'
                    || c == '?' || c == '\\' || c == '/';
            sb.append(bad ? '_' : c);
        }
        var s = sb.toString();
        return s.length() > 120 ? s.substring(s.length() - 120) : s;
    }

    private static void requireAccounting(User actor) {
        if (!actor.isAccountingStaff())
            throw new BusinessException("証憑フォルダのロックを操作する権限がありません。経理担当者に依頼してください。");
    }

    private static boolean fileExists(String path) {
        try {
            return path != null && !path.isEmpty() && Files.isRegularFile(Path.of(path));
        } catch (Exception ex) {
            return false; // C# の File.Exists は不正なパスでも false を返す
        }
    }

    private static boolean directoryExists(String path) {
        try {
            return path != null && !path.isEmpty() && Files.isDirectory(Path.of(path));
        } catch (Exception ex) {
            return false;
        }
    }

    private static String trimEndSeparator(String s) {
        while (s.endsWith("\\") || s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }
}
