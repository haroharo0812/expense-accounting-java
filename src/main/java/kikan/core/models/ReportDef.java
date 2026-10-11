package kikan.core.models;

/** 帳票 1 種類の定義。 */
public class ReportDef {
    public String key = "";
    public String name = "";
    public String category = "";
    public String description = "";
    public String defaultOrientation = "PORTRAIT";
    public ReportColumnDef[] columns = new ReportColumnDef[0];
}
