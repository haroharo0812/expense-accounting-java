package kikan.core.models;

public final class EvidenceStorage {
    private EvidenceStorage() { }

    /** 証憑保管フォルダへ取り込む。 */
    public static final String Copy = "COPY";

    /** 元の場所のパスをそのまま登録する。 */
    public static final String Link = "LINK";
}
