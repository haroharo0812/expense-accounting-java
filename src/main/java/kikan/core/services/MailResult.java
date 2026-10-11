package kikan.core.services;

/** メール送信の結果。 */
public record MailResult(boolean sent, String errorMessage) {
    public static MailResult ok() {
        return new MailResult(true, null);
    }

    public static MailResult skipped(String reason) {
        return new MailResult(false, reason);
    }

    public static MailResult failed(String message) {
        return new MailResult(false, message);
    }
}
