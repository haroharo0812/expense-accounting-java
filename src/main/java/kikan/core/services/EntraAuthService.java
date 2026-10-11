package kikan.core.services;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.microsoft.aad.msal4j.IAccount;
import com.microsoft.aad.msal4j.IAuthenticationResult;
import com.microsoft.aad.msal4j.InteractiveRequestParameters;
import com.microsoft.aad.msal4j.MsalClientException;
import com.microsoft.aad.msal4j.MsalException;
import com.microsoft.aad.msal4j.MsalServiceException;
import com.microsoft.aad.msal4j.MsalInteractionRequiredException;
import com.microsoft.aad.msal4j.Prompt;
import com.microsoft.aad.msal4j.PublicClientApplication;
import com.microsoft.aad.msal4j.SilentParameters;
import kikan.core.data.AppSettings;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * Microsoft Entra ID (旧 Azure AD) によるサインイン。
 *
 * MSAL のパブリック クライアントとして、既定のブラウザーで対話サインインを行う。
 * 取得するのはサインインした本人の識別情報だけで、業務データの参照には使わない。
 * 実際の利用者の判定は {@link AuthService#loginWithEntra} が
 * m_user.EntraObjectId / Email との突き合わせで行う。
 *
 * 設定が未完了の場合は {@link #isConfigured()} が false になり、
 * ログイン画面には Entra ID のボタンを表示しない。
 *
 * Java 版 (msal4j) では、リダイレクト URI は http://localhost (ポートは自動で空きを使う)。
 * アプリ登録の「モバイル アプリケーションとデスクトップ アプリケーション」に
 * http://localhost を登録しておく (C# 版の WithDefaultRedirectUri と同じ登録で動く)。
 */
public final class EntraAuthService {
    private final AppSettings.EntraSettings settings;
    private PublicClientApplication app;

    private static final ObjectMapper JSON = new ObjectMapper();

    public EntraAuthService(AppSettings settings) {
        this.settings = settings.entraId != null ? settings.entraId : new AppSettings.EntraSettings();
    }

    public boolean isConfigured() {
        return settings.isConfigured();
    }

    public boolean allowPasswordLogin() {
        return !settings.isConfigured() || settings.allowPasswordLogin;
    }

    public boolean autoLinkByEmail() {
        return settings.autoLinkByEmail;
    }

    public String configurationProblem() {
        return settings.describe();
    }

    /** 有効にしてあるのに、テナント ID / クライアント ID が足りない状態か。 */
    public boolean isEnabledButIncomplete() {
        return settings.enabled && !settings.isConfigured();
    }

    private synchronized PublicClientApplication app() throws Exception {
        if (app == null) {
            app = PublicClientApplication.builder(settings.clientId)
                    .authority("https://login.microsoftonline.com/" + settings.tenantId + "/")
                    .build();
        }
        return app;
    }

    /**
     * サインインする (非同期)。返した Future を cancel すると「キャンセルされました」になる。
     * C# 版の SignInAsync にあたる。
     */
    public CompletableFuture<EntraSignIn> signInAsync() {
        return CompletableFuture.supplyAsync(this::signIn);
    }

    /**
     * サインインする。すでにキャッシュされたアカウントがあれば無人で更新し、
     * なければ既定のブラウザーを開いて対話サインインを行う。
     * 終わるまで戻らないので、画面のスレッド (EDT) からは呼ばない ({@link #signInAsync()} を使う)。
     */
    public EntraSignIn signIn() {
        if (!isConfigured())
            throw new BusinessException(configurationProblem() != null ? configurationProblem() : "Entra ID サインインの設定が未完了です。");

        IAuthenticationResult result;
        var scopes = new LinkedHashSet<String>();
        if (settings.scopes != null && settings.scopes.length > 0) {
            for (var s : settings.scopes) scopes.add(s);
        } else {
            scopes.add("User.Read");
        }

        try {
            var client = app();
            var accounts = client.getAccounts().get();
            IAccount account = accounts.stream().findFirst().orElse(null);

            if (account != null) {
                try {
                    result = client.acquireTokenSilently(SilentParameters.builder(scopes, account).build()).get();
                    return toSignIn(result);
                } catch (ExecutionException ex) {
                    if (!(ex.getCause() instanceof MsalInteractionRequiredException)) throw ex;
                    // 再サインインが必要 : 対話サインインへ進む
                }
            }

            var parameters = InteractiveRequestParameters.builder(new URI("http://localhost"))
                    .scopes(scopes)
                    .prompt(Prompt.SELECT_ACCOUNT)
                    .build();
            result = client.acquireToken(parameters).get();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new BusinessException("サインインがキャンセルされました。");
        } catch (CancellationException ex) {
            throw new BusinessException("サインインがキャンセルされました。");
        } catch (BusinessException ex) {
            throw ex;
        } catch (Exception ex) {
            throw translate(unwrap(ex));
        }

        return toSignIn(result);
    }

    private static Throwable unwrap(Throwable ex) {
        while ((ex instanceof ExecutionException || ex instanceof CompletionException) && ex.getCause() != null)
            ex = ex.getCause();
        return ex;
    }

    private static RuntimeException translate(Throwable ex) {
        if (ex instanceof MsalClientException client && isCanceled(client)) {
            return new BusinessException("サインインがキャンセルされました。");
        }
        if (ex instanceof MsalServiceException) {
            return new BusinessException(
                    "Entra ID のサインインに失敗しました。\n" + ex.getMessage() + "\n\n"
                    + "アプリケーション登録 (テナント ID・クライアント ID・リダイレクト URI) を確認してください。", ex);
        }
        if (ex instanceof MsalException) {
            return new BusinessException("Entra ID のサインインに失敗しました。\n" + ex.getMessage(), ex);
        }
        if (ex instanceof RuntimeException re) return re;
        return new BusinessException("Entra ID のサインインに失敗しました。\n" + ex.getMessage(), ex);
    }

    /**
     * 利用者がブラウザーを閉じた等で認証コードが返らなかったか。
     * msal4j はキャンセルを区別せず「認証コードが返らない (待ち時間切れ)」として返すため、それをキャンセル扱いにする
     * (C# 版の MsalError.AuthenticationCanceledError にあたる)。
     */
    private static boolean isCanceled(MsalClientException ex) {
        var msg = ex.getMessage() == null ? "" : ex.getMessage();
        return "invalid_authorization_result".equals(ex.errorCode())
                && (msg.contains("No Authorization code") || msg.contains("timed out"));
    }

    /** キャッシュされているアカウントを消し、次回に再サインインを求める。 */
    public void signOut() {
        if (app == null) return;

        try {
            for (var account : app.getAccounts().get()) {
                try {
                    app.removeAccount(account).get();
                } catch (Exception ignored) {
                    /* キャッシュ削除の失敗は業務に影響しない */
                }
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
            /* キャッシュ削除の失敗は業務に影響しない */
        }
    }

    /** C# 版の SignOutAsync にあたる。 */
    public CompletableFuture<Void> signOutAsync() {
        return CompletableFuture.runAsync(this::signOut);
    }

    /**
     * 結果を写す。C# の AuthenticationResult.UniqueId (oid) / ClaimsPrincipal の name / TenantId は
     * msal4j では ID トークンのクレームから読む。
     */
    private static EntraSignIn toSignIn(IAuthenticationResult r) {
        var s = new EntraSignIn();
        var claims = idTokenClaims(r.idToken());
        s.objectId = text(claims, "oid");
        if (s.objectId == null) {
            // ID トークンに oid が無い場合は homeAccountId (oid.tid) の前半を使う
            var home = r.account() != null ? r.account().homeAccountId() : null;
            s.objectId = home != null && home.contains(".") ? home.substring(0, home.indexOf('.')) : "";
        }
        s.userPrincipalName = r.account() != null && r.account().username() != null ? r.account().username() : "";
        s.displayName = text(claims, "name");
        s.tenantId = text(claims, "tid");
        if (s.tenantId == null) {
            var home = r.account() != null ? r.account().homeAccountId() : null;
            if (home != null && home.contains(".")) s.tenantId = home.substring(home.indexOf('.') + 1);
        }
        return s;
    }

    private static JsonNode idTokenClaims(String idToken) {
        if (idToken == null) return null;
        try {
            var parts = idToken.split("\\.");
            if (parts.length < 2) return null;
            var json = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            return JSON.readTree(json);
        } catch (Exception ex) {
            return null;
        }
    }

    private static String text(JsonNode node, String name) {
        if (node == null) return null;
        var v = node.get(name);
        return v == null || v.isNull() ? null : v.asText();
    }
}
