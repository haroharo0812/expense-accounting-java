package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/** 工数。誰がどの工事に何時間かかったか。 */
public final class ProjectLabor {
    public int laborId;
    public int projectId;
    public String projectCode;
    public String projectName;
    public int userId;
    public String userName;
    public LocalDate workDate = LocalDate.now();
    public BigDecimal hours = BigDecimal.ZERO;
    public BigDecimal hourlyRate = BigDecimal.ZERO;
    public BigDecimal amount = BigDecimal.ZERO;
    public String workType;
    public String description;
    public Integer journalId;
    public LocalDateTime createdAt;
    public int createdByUserId;

    /** 労務費として振替済みか。 */
    public boolean isTransferred() { return journalId != null; }
}
