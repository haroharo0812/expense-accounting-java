package kikan.core.services;

import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import kikan.core.data.AppSettings;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.TreeSet;

/**
 * SMTP によるメール送信。EDI 連携の失敗通知に使う。
 *
 * 設定が未完了の場合や送信に失敗した場合でも例外は投げず、結果を返すだけにしている。
 * 通知が届かないことで取込処理そのものが止まらないようにするため。
 */
public final class MailNotifier {
    private final AppSettings.SmtpSettings settings;

    public MailNotifier(AppSettings settings) {
        this.settings = settings.smtp != null ? settings.smtp : new AppSettings.SmtpSettings();
    }

    public boolean isConfigured() {
        return settings.isConfigured();
    }

    public String configurationProblem() {
        return settings.describe();
    }

    /** 個別の宛先が空のときに使う既定の宛先。 */
    public List<String> defaultRecipients() {
        return split(settings.defaultNotifyTo);
    }

    public static List<String> split(String addresses) {
        return Arrays.stream((addresses == null ? "" : addresses).split("[,;]"))
                .map(String::strip)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    /** メールを送る。設定が未完了なら送信せずにその理由を返す。 */
    public MailResult send(Iterable<String> to, String subject, String body) {
        var recipients = new ArrayList<String>();
        var seen = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        for (var a : to) {
            if (a == null || a.isBlank()) continue;
            if (seen.add(a)) recipients.add(a);
        }

        if (recipients.isEmpty())
            return MailResult.skipped("通知先のメールアドレスが設定されていません。");

        if (!isConfigured())
            return MailResult.skipped(configurationProblem() != null ? configurationProblem() : "メール送信の設定が未完了です。");

        try {
            var timeoutMs = String.valueOf(Math.max(5, settings.timeoutSeconds) * 1000);
            var props = new Properties();
            props.put("mail.transport.protocol", "smtp");
            props.put("mail.smtp.host", settings.host);
            props.put("mail.smtp.port", String.valueOf(settings.port));
            props.put("mail.smtp.connectiontimeout", timeoutMs);
            props.put("mail.smtp.timeout", timeoutMs);
            props.put("mail.smtp.writetimeout", timeoutMs);
            // C# の SmtpClient.EnableSsl は STARTTLS (明示的 TLS)
            if (settings.useSsl) {
                props.put("mail.smtp.starttls.enable", "true");
                props.put("mail.smtp.starttls.required", "true");
            }

            Authenticator auth = null;
            if (settings.userName != null && !settings.userName.isBlank()) {
                props.put("mail.smtp.auth", "true");
                final var user = settings.userName;
                final var pass = settings.password == null ? "" : settings.password;
                auth = new Authenticator() {
                    @Override
                    protected PasswordAuthentication getPasswordAuthentication() {
                        return new PasswordAuthentication(user, pass);
                    }
                };
            }

            var session = Session.getInstance(props, auth);
            var message = new MimeMessage(session);
            message.setFrom(new InternetAddress(settings.fromAddress, settings.fromName, StandardCharsets.UTF_8.name()));
            message.setSubject(subject, StandardCharsets.UTF_8.name());
            message.setText(body, StandardCharsets.UTF_8.name());
            for (var address : recipients) message.addRecipient(Message.RecipientType.TO, new InternetAddress(address));

            Transport.send(message);
            return MailResult.ok();
        } catch (MessagingException ex) {
            return MailResult.failed("SMTP エラー (" + statusCode(ex) + ") : " + ex.getMessage());
        } catch (Exception ex) {
            return MailResult.failed(ex.getClass().getSimpleName() + " : " + ex.getMessage());
        }
    }

    /** C# の SmtpException.StatusCode にあたる表示。SMTP の応答コードがあればそれ、無ければ GeneralFailure。 */
    private static String statusCode(MessagingException ex) {
        Throwable t = ex;
        while (t != null) {
            if (t instanceof org.eclipse.angus.mail.smtp.SMTPSendFailedException s) return String.valueOf(s.getReturnCode());
            if (t instanceof org.eclipse.angus.mail.smtp.SMTPAddressFailedException s) return String.valueOf(s.getReturnCode());
            if (t instanceof org.eclipse.angus.mail.smtp.SMTPSenderFailedException s) return String.valueOf(s.getReturnCode());
            t = t.getCause();
        }
        return "GeneralFailure";
    }
}
