package kikan.core.models;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** 取り込みの結果。画面に出す要約。 */
public final class EbImportResult {
    public int importId;
    public String importNo = "";
    public int totalCount;
    public int depositCount;
    public int skippedCount;
    public int autoCount;
    public int unknownCount;
    public BigDecimal totalAmount = BigDecimal.ZERO;
    public List<String> warnings = new ArrayList<>();
}
