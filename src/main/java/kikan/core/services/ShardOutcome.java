package kikan.core.services;

/** 1 シャードを処理した結果。 */
public record ShardOutcome(long rowCount, boolean isEmpty) {

    public ShardOutcome(long rowCount) {
        this(rowCount, false);
    }

    public static ShardOutcome rows(long n) {
        return new ShardOutcome(n);
    }

    public static final ShardOutcome Empty = new ShardOutcome(0, true);
}
