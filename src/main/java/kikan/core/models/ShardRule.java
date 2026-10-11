package kikan.core.models;

/** シャード分割の規則。 */
public final class ShardRule {
    public String jobType = "";
    public String jobName = "";
    public String splitBy = Codes.SplitByCompany;
    public int maxShardSize = 1;
    public int defaultParallel = 4;
    public String description;
    public boolean isActive = true;

    public String splitByName() { return Codes.splitByName(splitBy); }
}
