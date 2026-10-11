package kikan.core.models;

/** 作業依頼の検索条件。 */
public class TaskFilter {
    public String status;
    public String priority;
    public Integer assigneeUserId;
    public Integer requesterUserId;
    public String deptCode;
    public String keyword;
    public String relatedType;
    public Integer relatedId;

    /** 終わっていないものだけに絞る。 */
    public boolean openOnly = true;

    /** 期限を過ぎたものだけに絞る。 */
    public boolean overdueOnly;
}
