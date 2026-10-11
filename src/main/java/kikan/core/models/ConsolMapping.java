package kikan.core.models;

public final class ConsolMapping {
    public int consolMappingId;

    /** null なら「どの会社にも当てはまる既定の対応」。 */
    public String companyCode;

    public String accountCode = "";
    public String consolAccountCode = "";
    public String consolAccountName;
    public String remarks;

    public boolean isDefault() { return companyCode == null || companyCode.isEmpty(); }
}
