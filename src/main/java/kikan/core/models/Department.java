package kikan.core.models;

public class Department {
    public String deptCode = "";
    public String deptName = "";
    public String parentDeptCode;
    public Integer managerUserId;
    public int displayOrder;
    public boolean isActive = true;

    @Override
    public String toString() {
        return deptCode + " " + deptName;
    }
}
