package kikan.core.models;

import java.math.BigDecimal;
import kikan.core.Fmt;

/** JV (共同企業体) の構成員と出資比率。 */
public final class ProjectJvMember {
    public int projectJvId;
    public int projectId;
    public String partnerCode;
    public String memberName = "";
    public BigDecimal shareRate = BigDecimal.ZERO;
    public boolean isSelf;
    public boolean isSponsor;
    public String remarks;

    public String roleName() { return isSponsor ? "幹事会社" : "構成員"; }

    @Override
    public String toString() { return memberName + " " + Fmt.n(shareRate, "0.##") + "%"; }
}
