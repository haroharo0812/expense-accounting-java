package kikan.core.models;

/** 社員マスタの絞り込み条件。 */
public class EmployeeFilter {
    public String deptCode;
    public String status = Codes.EmpActive;
    public String employmentType;
    public String keyword;
}
