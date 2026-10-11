package kikan.core.models;

import java.time.LocalDate;

/*====================================================================
 * 経営事項審査
 *==================================================================*/

/** 建設業の許可業種 (建設業法の 29 業種)。 */
public final class ConstructionType {
    public String constTypeCode = "";
    public String constTypeName = "";
    public String shortName = "";
    public boolean isGeneral;
    public boolean isLicensed;
    public boolean isSpecific;
    public String licenseNo;
    public LocalDate licenseDate;
    public int displayOrder;
    public boolean isActive = true;

    public String licenseText() { return !isLicensed ? "" : isSpecific ? "特定" : "一般"; }
    public String display() { return constTypeCode + " " + constTypeName; }
}
