package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import kikan.core.Dec;

/**
 * 製造ロット。
 *
 * 材料を投入し、工程を進めながら原価を積む。工程の出力状態に応じて
 * 仕掛 → 半製品 → 製品 と状態が変わり、完成すると製品在庫へ受け入れる。
 */
public final class Lot {
    public int lotId;
    public String lotNo = "";
    public String productCode = "";
    public String productName;
    public String unitName;
    public String deptCode = "";
    public String deptName;

    public BigDecimal plannedQty = BigDecimal.ONE;
    public BigDecimal completedQty = BigDecimal.ZERO;
    public BigDecimal defectQty = BigDecimal.ZERO;

    public LocalDate planDate = LocalDate.now();
    public LocalDate startDate;
    public LocalDate finishDate;
    public String status = Codes.LotPlanned;

    public BigDecimal materialCost = BigDecimal.ZERO;
    public BigDecimal laborCost = BigDecimal.ZERO;
    public BigDecimal overheadCost = BigDecimal.ZERO;
    public BigDecimal totalCost = BigDecimal.ZERO;
    public BigDecimal unitCost = BigDecimal.ZERO;

    public Integer journalId;
    public String journalNo;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<LotProcess> processes = new ArrayList<>();
    public List<LotMaterial> materials = new ArrayList<>();

    public String statusName() { return Codes.lotStatusName(status); }

    /** 編集できる状態か。 */
    public boolean isEditable() { return Codes.LotPlanned.equals(status) || Codes.LotReleased.equals(status); }

    /** 製造を進められる状態か。 */
    public boolean isRunning() {
        return Codes.LotReleased.equals(status) || Codes.LotWip.equals(status) || Codes.LotSemi.equals(status);
    }

    public boolean isFinished() { return Codes.LotFinished.equals(status); }

    /** 良品率 (%)。 */
    public BigDecimal yieldRate() {
        return plannedQty.signum() == 0 ? BigDecimal.ZERO
            : Dec.roundHalfUp(Dec.div(completedQty.multiply(Dec.HUNDRED), plannedQty), 1);
    }

    /** 工程の進捗 (完了した工程数 / 全工程数)。 */
    public String processProgress() {
        if (processes.isEmpty()) return "-";
        var done = processes.stream()
            .filter(p -> Codes.ProcDone.equals(p.status) || Codes.ProcSkipped.equals(p.status)).count();
        return done + " / " + processes.size();
    }

    /** 次に着手する工程。 */
    public LotProcess nextProcess() {
        return processes.stream()
            .sorted(Comparator.comparingInt(p -> p.lineNo))
            .filter(p -> Codes.ProcWaiting.equals(p.status) || Codes.ProcRunning.equals(p.status))
            .findFirst().orElse(null);
    }
}
