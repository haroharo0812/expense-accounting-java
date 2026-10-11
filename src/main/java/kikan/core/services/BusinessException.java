package kikan.core.services;

/**
 * 業務ルール違反。画面には「処理できません」として内容だけを表示する。
 * (C# 版 BusinessException と同じ扱い)
 */
public class BusinessException extends RuntimeException {
    public BusinessException(String message) {
        super(message);
    }

    public BusinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
