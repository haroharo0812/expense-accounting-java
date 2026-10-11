package kikan.core.models;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/** 取り込んだファイル 1 件分のログ。 */
public final class EdiFileLog {
    public int fileLogId;
    public int jobLogId;
    public String fileName = "";
    public String filePath = "";
    public long fileSize;
    public String sha256;
    public String status = EdiCodes.StatusSuccess;
    public int recordCount;
    public int successCount;
    public int errorCount;
    public String archivedPath;
    public String message;
    public LocalDateTime processedAt;

    public List<EdiError> errors = new ArrayList<>();

    public String statusName() { return EdiCodes.statusName(status); }
}
