package kikan.core.data;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * appsettings.json の内容。実行ファイル (JAR) と同じフォルダに置く。
 * 書式は C# 版と同じ。C# 版の設定ファイルをそのまま置いても動く。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public final class AppSettings {

    @JsonProperty("connectionString")
    public String connectionString =
            "Server=.\\SQLEXPRESS;Database=ExpenseAccountingDb;Integrated Security=True;TrustServerCertificate=True;Encrypt=False;";

    /**
     * グループ会社の一覧を持つ統制データベースの名前。
     * 業務データは 1 行も入らず、「どの会社がどのデータベースを使うか」だけを持つ。
     */
    @JsonProperty("controlDatabase")
    public String controlDatabase = "ExpenseAccountingCtlDb";

    /** 起動時に最初に選ぶ会社コード。空ならログイン画面の先頭の会社。 */
    @JsonProperty("defaultCompanyCode")
    public String defaultCompanyCode = "";

    /** 分散処理で、この PC が同時に処理するシャードの数。0 なら CPU の論理コア数から決める。 */
    @JsonProperty("clusterMaxParallel")
    public int clusterMaxParallel;

    /** 領収書画像の保存先フォルダ。空なら実行フォルダ配下の receipts。 */
    @JsonProperty("receiptFolder")
    public String receiptFolder = "";

    /** 帳票 CSV / 全銀データの出力先フォルダ。空なら実行フォルダ配下の export。 */
    @JsonProperty("exportFolder")
    public String exportFolder = "";

    /** Microsoft Entra ID (旧 Azure AD) によるサインインの設定。 */
    @JsonProperty("entraId")
    public EntraSettings entraId = new EntraSettings();

    /** EDI 連携の失敗通知に使うメール送信の設定。 */
    @JsonProperty("smtp")
    public SmtpSettings smtp = new SmtpSettings();

    /** 統制データベースへの接続文字列。接続文字列のデータベース名だけを差し替える。 */
    @JsonIgnore
    public String controlConnectionString() {
        return ConnectionStrings.withDatabase(connectionString, controlDatabase);
    }

    private static final String FILE_NAME = "appsettings.json";

    private static final ObjectMapper MAPPER = new ObjectMapper()
            .enable(SerializationFeature.INDENT_OUTPUT)
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    /** 設定ファイルの場所。 */
    public static Path settingsPath() {
        return AppPaths.baseDirectory().resolve(FILE_NAME);
    }

    public static AppSettings load() {
        var path = settingsPath();
        try {
            if (Files.exists(path)) {
                var json = Files.readString(path, StandardCharsets.UTF_8);
                if (json.startsWith("﻿")) json = json.substring(1);
                var s = MAPPER.readValue(json, AppSettings.class);
                if (s != null) {
                    s.normalize();
                    // 旧い設定ファイルには新しいセクションがないため、キーが見えるように一度だけ書き戻す
                    var lower = json.toLowerCase();
                    if (!lower.contains("\"entraid\"") || !lower.contains("\"smtp\"")) {
                        try { s.save(); } catch (IOException ignored) { /* 書き込めなくても動作に影響しない */ }
                    }
                    return s;
                }
            }
        } catch (Exception ex) {
            throw new IllegalStateException("設定ファイルの読み込みに失敗しました: " + path + "\n" + ex.getMessage(), ex);
        }

        var created = importFromCSharp();
        created.normalize();
        try {
            created.save();
        } catch (IOException ex) {
            throw new IllegalStateException("設定ファイルを作成できません: " + path + "\n" + ex.getMessage(), ex);
        }
        return created;
    }

    /**
     * 初回起動で設定ファイルが無いとき、C# 版 (インストール済み) の設定を引き継ぐ。
     * 同じデータベース・同じ証憑の保管フォルダを使うため。見つからなければ既定値。
     */
    private static AppSettings importFromCSharp() {
        var local = System.getenv("LOCALAPPDATA");
        if (local != null) {
            var cs = Path.of(local, "Programs", "WorkflowKikan", FILE_NAME);
            if (Files.exists(cs)) {
                try {
                    var json = Files.readString(cs, StandardCharsets.UTF_8);
                    if (json.startsWith("﻿")) json = json.substring(1);
                    var s = MAPPER.readValue(json, AppSettings.class);
                    if (s != null) return s;
                } catch (Exception ignored) {
                    // 読めなければ既定値で作る
                }
            }
        }
        return new AppSettings();
    }

    public void save() throws IOException {
        Files.createDirectories(settingsPath().getParent());
        Files.writeString(settingsPath(), MAPPER.writeValueAsString(this), StandardCharsets.UTF_8);
    }

    /** JSON の文字列にする (設定画面のプレビュー等)。 */
    public String toJson() {
        try {
            return MAPPER.writeValueAsString(this);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** 複製 (設定画面で編集してから採用するため)。 */
    public AppSettings copy() {
        try {
            var s = MAPPER.readValue(MAPPER.writeValueAsString(this), AppSettings.class);
            s.normalize();
            return s;
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private void normalize() {
        if (entraId == null) entraId = new EntraSettings();
        if (smtp == null) smtp = new SmtpSettings();

        if (controlDatabase == null || controlDatabase.isBlank()) controlDatabase = "ExpenseAccountingCtlDb";
        if (clusterMaxParallel < 0) clusterMaxParallel = 0;

        if (receiptFolder == null || receiptFolder.isBlank())
            receiptFolder = AppPaths.baseDirectory().resolve("receipts").toString();
        if (exportFolder == null || exportFolder.isBlank())
            exportFolder = AppPaths.baseDirectory().resolve("export").toString();

        try {
            Files.createDirectories(Path.of(receiptFolder));
            Files.createDirectories(Path.of(exportFolder));
        } catch (IOException ignored) {
            // 作れなくても起動は続ける (保存時にエラーを出す)
        }
    }

    /**
     * Microsoft Entra ID によるサインインの設定。
     * 未設定の場合、ログイン画面には従来のパスワード認証だけが表示される。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class EntraSettings {
        @JsonProperty("enabled") public boolean enabled;
        @JsonProperty("tenantId") public String tenantId = "";
        @JsonProperty("clientId") public String clientId = "";
        @JsonProperty("scopes") public String[] scopes = new String[] {"User.Read"};
        @JsonProperty("allowPasswordLogin") public boolean allowPasswordLogin = true;
        @JsonProperty("autoLinkByEmail") public boolean autoLinkByEmail = true;
        @JsonProperty("linkLoginId") public String linkLoginId = "";
        @JsonProperty("linkUserPrincipalName") public String linkUserPrincipalName = "";
        @JsonProperty("linkObjectId") public String linkObjectId = "";

        /** データベース作成時に紐づけを復元できる設定になっているか。 */
        @JsonIgnore
        public boolean hasLinkTarget() {
            return !isBlank(linkLoginId) && (!isBlank(linkUserPrincipalName) || !isBlank(linkObjectId));
        }

        /** サインインに使える状態か。 */
        @JsonIgnore
        public boolean isConfigured() {
            return enabled && !isBlank(tenantId) && !isBlank(clientId);
        }

        /** 設定の不備を説明する文言。問題がなければ null。 */
        public String describe() {
            if (!enabled) return "Entra ID サインインは無効です。";
            if (isBlank(tenantId)) return "テナント ID が設定されていません。";
            if (isBlank(clientId)) return "クライアント ID が設定されていません。";
            return null;
        }
    }

    /**
     * メール送信 (SMTP) の設定。EDI 連携の失敗通知に使う。
     * 未設定の場合、通知は送信せずに「未送信」として実行ログに残す。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public static final class SmtpSettings {
        @JsonProperty("enabled") public boolean enabled;
        @JsonProperty("host") public String host = "";
        @JsonProperty("port") public int port = 25;
        @JsonProperty("useSsl") public boolean useSsl;
        @JsonProperty("fromAddress") public String fromAddress = "";
        @JsonProperty("fromName") public String fromName = "ワークフロー型基幹システム";
        @JsonProperty("userName") public String userName = "";
        @JsonProperty("password") public String password = "";
        @JsonProperty("defaultNotifyTo") public String defaultNotifyTo = "";
        @JsonProperty("timeoutSeconds") public int timeoutSeconds = 30;

        @JsonIgnore
        public boolean isConfigured() {
            return enabled && !isBlank(host) && !isBlank(fromAddress);
        }

        public String describe() {
            if (!enabled) return "メール通知は無効です (通知内容は実行ログに残ります)。";
            if (isBlank(host)) return "SMTP サーバー (host) が設定されていません。";
            if (isBlank(fromAddress)) return "差出人アドレス (fromAddress) が設定されていません。";
            return null;
        }
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
