package kikan.core.models;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import kikan.core.Dec;

/** 外注加工 (委託生産)。 */
public final class SubcontractOrder {
    public int subcontractId;
    public String subcontractNo = "";
    public String partnerCode = "";
    public String partnerName;
    public String workcenterCode;
    public String workcenterName;
    public String deptCode = "";
    public String deptName;
    public String productCode = "";
    public String productName;
    public String processCode;
    public String processName;
    public Integer lotId;
    public String lotNo;
    public BigDecimal orderQty = BigDecimal.ZERO;
    public BigDecimal receivedQty = BigDecimal.ZERO;
    public BigDecimal defectQty = BigDecimal.ZERO;
    public LocalDate orderDate = LocalDate.now();
    public LocalDate dueDate;
    public LocalDate receivedDate;
    public String supplyType = Codes.SupplyFree;
    public BigDecimal processingFee = BigDecimal.ZERO;
    public BigDecimal supplyAmount = BigDecimal.ZERO;
    public String status = Codes.SbcDraft;
    public Integer purchaseOrderId;
    public String purchaseOrderNo;
    public String remarks;
    public LocalDateTime createdAt;
    public int createdByUserId;
    public LocalDateTime updatedAt;
    public int updatedByUserId;
    public byte[] rowVer;

    public List<SubcontractLine> lines = new ArrayList<>();

    public String statusName() { return Codes.subcontractStatusName(status); }
    public String supplyTypeName() { return Codes.supplyTypeName(supplyType); }

    public boolean isEditable() { return Codes.SbcDraft.equals(status); }
    public boolean canSupply() { return Codes.SbcOrdered.equals(status) && !Codes.SupplyNone.equals(supplyType); }
    public boolean canReceive() { return Codes.SbcOrdered.equals(status) || Codes.SbcSupplied.equals(status); }

    public BigDecimal remainingQty() { return Dec.max(BigDecimal.ZERO, orderQty.subtract(receivedQty).subtract(defectQty)); }
    public BigDecimal goodRate() {
        return orderQty.signum() == 0 ? BigDecimal.ZERO
            : Dec.round(Dec.div(receivedQty.multiply(Dec.HUNDRED), orderQty), 1);
    }

    /** 納期を過ぎても受入が終わっていない。 */
    public boolean isOverdue() {
        return (Codes.SbcOrdered.equals(status) || Codes.SbcSupplied.equals(status))
            && dueDate != null && dueDate.isBefore(LocalDate.now());
    }

    /**
     * 有償支給のときは、支給額を先に売り上げ、加工後に買い戻す。
     * 買戻し額 = 支給額 + 加工賃。
     */
    public BigDecimal buybackAmount() {
        return Codes.SupplyPaid.equals(supplyType) ? supplyAmount.add(processingFee) : processingFee;
    }
}
