package kikan.core.models;

/** 機能ごとにまとめた負荷。 */
public final class FeatureLoad {
    public String featureKey = "";
    public String featureName = "";
    public String categoryName = "";
    public int tableCount;
    public long rowCount;
    public long totalKb;
    public long reads;
    public long writes;
    public long access() { return reads + writes; }
}
