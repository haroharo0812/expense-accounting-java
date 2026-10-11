package kikan.core.models;

/** 分散処理モニタの一覧に出す 1 行。 */
public final class JobFilter {
    public String jobType;
    public String status;
    public String companyCode;
    public int maxRows = 200;
}
