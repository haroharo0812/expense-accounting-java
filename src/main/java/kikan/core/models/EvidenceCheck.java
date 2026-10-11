package kikan.core.models;

/** 登録済み証憑の検証結果。 */
public class EvidenceCheck {
    public EvidenceCheck(Evidence evidence, boolean exists, boolean hashMatches, String message) {
        this.evidence = evidence;
        this.fileExists = exists;
        this.hashMatches = hashMatches;
        this.message = message;
    }

    public final Evidence evidence;
    public final boolean fileExists;
    public final boolean hashMatches;
    public final String message;

    public boolean isHealthy() {
        return fileExists && hashMatches;
    }
}
