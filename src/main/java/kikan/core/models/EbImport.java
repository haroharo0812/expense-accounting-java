package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/*--------------------------------------------------------------------
 * 取り込み
 *------------------------------------------------------------------*/

/** 取り込み 1 回ぶん。 */
public final class EbImport {
    public int importId;
    public String importNo = "";
    public String formatCode = "";
    public String formatName;
    public String fileName = "";
    public String fileHash;

    public String selfBankCode;
    public String selfBankName;
    public String selfBranchCode;
    public String selfBranchName;
    public String selfAccountType;
    public String selfAccountNo;
    public String selfAccountName;

    public int totalCount;
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public String status = EbCodes.ImportImported;
    public LocalDateTime importedAt;
    public Integer importedByUserId;
    public String importedByName;
    public String remarks;

    public List<EbLine> lines = new ArrayList<>();

    public String statusName() { return EbCodes.importStatusName(status); }

    public String selfAccountText() {
        return selfAccountNo == null || selfAccountNo.isBlank()
            ? ""
            : Objects.toString(selfBankName, "") + " " + Objects.toString(selfBranchName, "") + " "
              + ("2".equals(selfAccountType) ? "当座" : "普通") + " " + selfAccountNo;
    }

    /*--- 件数の内訳 (画面の見出しに出す) ---*/
    public int autoCount;
    public int confirmedCount;
    public int unknownCount;
    public int ignoredCount;
    public int doneCount;
}
