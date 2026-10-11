package kikan.core.models;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import kikan.core.Fmt;

/** 証憑 (領収書・請求書・見積書などの添付ファイル)。 */
public class Evidence {
    public int evidenceId;
    public String sourceType = EvidenceSource.ExpenseRequest;
    public int sourceId;

    /** 経費明細に紐づく場合の明細番号。申請全体に付ける場合は null。 */
    public Integer lineNo;

    public String fileName = "";
    public String filePath = "";
    public String folderPath = "";
    public long fileSize;
    public String sha256 = "";
    public String storageMode = EvidenceStorage.Copy;
    public boolean isFolderLocked;
    public LocalDateTime lockedAt;
    public String remarks;
    public LocalDateTime registeredAt;
    public int registeredByUserId;
    public String registeredByName;

    public String storageModeName() {
        return EvidenceStorage.Copy.equals(storageMode) ? "保管フォルダへ取込" : "元の場所を参照";
    }

    public String sizeText() {
        if (fileSize < 1024) return fileSize + " B";
        if (fileSize < 1024 * 1024) return Fmt.n(fileSize / 1024.0, "0.#") + " KB";
        return Fmt.n(fileSize / 1024.0 / 1024.0, "0.##") + " MB";
    }

    public boolean exists() {
        if (filePath == null || filePath.isEmpty()) return false;
        try {
            return Files.isRegularFile(Path.of(filePath));
        } catch (Exception ex) {
            return false; // C# の File.Exists は不正なパスでも false を返す
        }
    }
}
