package kikan.core.services;

import kikan.core.Dec;
import kikan.core.Fmt;
import kikan.core.data.Conv;
import kikan.core.data.Database;
import kikan.core.data.DbTx;
import kikan.core.data.Row;
import kikan.core.models.Codes;
import kikan.core.models.Journal;
import kikan.core.models.JournalLine;
import kikan.core.models.Lot;
import kikan.core.models.LotMaterial;
import kikan.core.models.LotProcess;
import kikan.core.models.ManufacturingFilter;
import kikan.core.models.Process;
import kikan.core.models.ProductProcess;
import kikan.core.models.User;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import static kikan.core.data.Database.p;

/**
 * 製造。工程マスタと製造ロットを扱う。
 *
 * <pre>
 *   ロット発行 → 材料の払出 → 工程を順に進める → 完成入庫
 * </pre>
 *
 * 原価は「材料費 + 労務費 + 製造経費」で積み上げる。
 * 労務費と製造経費は、工程マスタの賃率・製造経費率に実績時間を掛けて求める。
 * 工程の出力状態 (仕掛 / 半製品 / 製品) に応じてロットの状態が変わる。
 */
public final class ManufacturingService {
    private final Database db;
    private final AuditService audit;
    private final MasterService master;
    private final ProductService product;

    public ManufacturingService(Database db, AuditService audit, MasterService master, ProductService product) {
        this.db = db;
        this.audit = audit;
        this.master = master;
        this.product = product;
    }

    /*================================================================
     * 工程マスタ
     *==============================================================*/

    private static Process mapProcess(Row r) throws SQLException {
        var x = new Process();
        x.processCode = r.getString("ProcessCode");
        x.processName = r.getString("ProcessName");
        x.deptCode = r.getStringOrNull("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.hourlyRate = r.getDecimal("HourlyRate");
        x.overheadRate = r.getDecimal("OverheadRate");
        x.outputState = r.getString("OutputState");
        x.description = r.getStringOrNull("Description");
        x.displayOrder = r.getInt("DisplayOrder");
        x.isActive = r.getBool("IsActive");
        return x;
    }

    public List<Process> listProcesses(boolean activeOnly) {
        return db.query("""

                SELECT p.ProcessCode, p.ProcessName, p.DeptCode, d.DeptName, p.HourlyRate, p.OverheadRate,
                       p.OutputState, p.Description, p.DisplayOrder, p.IsActive
                FROM dbo.m_process p
                LEFT JOIN dbo.m_department d ON d.DeptCode = p.DeptCode
                WHERE (@ActiveOnly = 0 OR p.IsActive = 1)
                ORDER BY p.DisplayOrder, p.ProcessCode;""", ManufacturingService::mapProcess, p("@ActiveOnly", activeOnly));
    }

    public List<Process> listProcesses() {
        return listProcesses(true);
    }

    public Process getProcess(String processCode) {
        return listProcesses(false).stream()
                .filter(p -> p.processCode != null && p.processCode.equalsIgnoreCase(processCode))
                .findFirst().orElse(null);
    }

    public void saveProcess(User actor, Process p, boolean isNew) {
        requirePermission(actor);

        if (p.processCode == null || p.processCode.isBlank())
            throw new BusinessException("工程コードを入力してください。");
        if (p.processName == null || p.processName.isBlank())
            throw new BusinessException("工程名を入力してください。");
        if (p.hourlyRate.signum() < 0 || p.overheadRate.signum() < 0)
            throw new BusinessException("賃率・製造経費率に負の値は入力できません。");

        var ps = new Database.Param[] {
            p("@Code", p.processCode), p("@Name", p.processName), p("@Dept", nullIfBlank(p.deptCode)),
            p("@Rate", p.hourlyRate), p("@Overhead", p.overheadRate), p("@State", p.outputState),
            p("@Desc", p.description), p("@Order", p.displayOrder), p("@Active", p.isActive),
        };

        if (isNew) {
            if (getProcess(p.processCode) != null)
                throw new BusinessException("工程コード '" + p.processCode + "' は既に登録されています。");

            db.execute("""

                    INSERT INTO dbo.m_process
                     (ProcessCode, ProcessName, DeptCode, HourlyRate, OverheadRate, OutputState, Description, DisplayOrder, IsActive)
                    VALUES (@Code, @Name, @Dept, @Rate, @Overhead, @State, @Desc, @Order, @Active);""", ps);
        } else {
            db.execute("""

                    UPDATE dbo.m_process
                    SET ProcessName = @Name, DeptCode = @Dept, HourlyRate = @Rate, OverheadRate = @Overhead,
                        OutputState = @State, Description = @Desc, DisplayOrder = @Order, IsActive = @Active
                    WHERE ProcessCode = @Code;""", ps);
        }

        audit.log(actor, isNew ? "PROCESS_CREATED" : "PROCESS_UPDATED", "PROCESS",
                p.processCode, p.processName + " 賃率 " + Fmt.n0(p.hourlyRate) + "/時");
    }

    public void deleteProcess(User actor, String processCode) {
        requirePermission(actor);

        var used = Conv.toInt(db.scalar("""

                SELECT (SELECT COUNT(*) FROM dbo.m_product_process WHERE ProcessCode = @C)
                     + (SELECT COUNT(*) FROM dbo.t_lot_process WHERE ProcessCode = @C);""", p("@C", processCode)));

        if (used > 0)
            throw new BusinessException("この工程は " + used + " 件で使われているため削除できません。無効にしてください。");

        db.execute("DELETE FROM dbo.m_process WHERE ProcessCode = @C;", p("@C", processCode));
        audit.log(actor, "PROCESS_DELETED", "PROCESS", processCode, null);
    }

    /*================================================================
     * 標準工順
     *==============================================================*/

    public List<ProductProcess> listProductProcesses(String productCode) {
        return db.query("""

                SELECT pp.ProductProcessId, pp.ProductCode, pp.[LineNo], pp.ProcessCode, p.ProcessName,
                       pp.StandardHours, pp.Remarks
                FROM dbo.m_product_process pp
                INNER JOIN dbo.m_process p ON p.ProcessCode = pp.ProcessCode
                WHERE pp.ProductCode = @C ORDER BY pp.[LineNo];""",
                r -> {
                    var x = new ProductProcess();
                    x.productProcessId = r.getInt("ProductProcessId");
                    x.productCode = r.getString("ProductCode");
                    x.lineNo = r.getInt("LineNo");
                    x.processCode = r.getString("ProcessCode");
                    x.processName = r.getStringOrNull("ProcessName");
                    x.standardHours = r.getDecimal("StandardHours");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@C", productCode));
    }

    public void saveProductProcesses(User actor, String productCode, List<ProductProcess> processes) {
        requirePermission(actor);

        db.inTransaction((DbTx tx) -> {
            Database.execute(tx,
                    "DELETE FROM dbo.m_product_process WHERE ProductCode = @C;", p("@C", productCode));

            var no = 1;
            for (var p : processes) {
                Database.execute(tx, """

                        INSERT INTO dbo.m_product_process (ProductCode, [LineNo], ProcessCode, StandardHours, Remarks)
                        VALUES (@Product, @No, @Process, @Hours, @Remarks);""",
                        p("@Product", productCode), p("@No", no++), p("@Process", p.processCode),
                        p("@Hours", p.standardHours), p("@Remarks", p.remarks));
            }

            AuditService.log(tx, actor, "PRODUCT_PROCESS_SAVED", "PRODUCT", productCode,
                    "標準工順 " + processes.size() + " 工程");
        });
    }

    /*================================================================
     * 製造ロット
     *==============================================================*/

    private static final String LotSelect = """

            SELECT l.LotId, l.LotNo, l.ProductCode, p.ProductName, p.UnitName, l.DeptCode, d.DeptName,
                   l.PlannedQty, l.CompletedQty, l.DefectQty, l.PlanDate, l.StartDate, l.FinishDate, l.Status,
                   l.MaterialCost, l.LaborCost, l.OverheadCost, l.TotalCost, l.UnitCost,
                   l.JournalId, j.JournalNo, l.Remarks,
                   l.CreatedAt, l.CreatedByUserId, l.UpdatedAt, l.UpdatedByUserId, l.RowVer
            FROM dbo.t_lot l
            INNER JOIN dbo.m_product p ON p.ProductCode = l.ProductCode
            INNER JOIN dbo.m_department d ON d.DeptCode = l.DeptCode
            LEFT JOIN dbo.t_journal j ON j.JournalId = l.JournalId""";

    private static Lot mapLot(Row r) throws SQLException {
        var x = new Lot();
        x.lotId = r.getInt("LotId");
        x.lotNo = r.getString("LotNo");
        x.productCode = r.getString("ProductCode");
        x.productName = r.getStringOrNull("ProductName");
        x.unitName = r.getStringOrNull("UnitName");
        x.deptCode = r.getString("DeptCode");
        x.deptName = r.getStringOrNull("DeptName");
        x.plannedQty = r.getDecimal("PlannedQty");
        x.completedQty = r.getDecimal("CompletedQty");
        x.defectQty = r.getDecimal("DefectQty");
        x.planDate = r.getDate("PlanDate");
        x.startDate = r.getDateOrNull("StartDate");
        x.finishDate = r.getDateOrNull("FinishDate");
        x.status = r.getString("Status");
        x.materialCost = r.getDecimal("MaterialCost");
        x.laborCost = r.getDecimal("LaborCost");
        x.overheadCost = r.getDecimal("OverheadCost");
        x.totalCost = r.getDecimal("TotalCost");
        x.unitCost = r.getDecimal("UnitCost");
        x.journalId = r.getIntOrNull("JournalId");
        x.journalNo = r.getStringOrNull("JournalNo");
        x.remarks = r.getStringOrNull("Remarks");
        x.createdAt = r.getDateTime("CreatedAt");
        x.createdByUserId = r.getInt("CreatedByUserId");
        x.updatedAt = r.getDateTime("UpdatedAt");
        x.updatedByUserId = r.getInt("UpdatedByUserId");
        x.rowVer = r.getBytes("RowVer");
        return x;
    }

    public Lot getLot(int lotId, boolean withDetails) {
        var lot = db.queryFirst(LotSelect + " WHERE l.LotId = @Id;", ManufacturingService::mapLot, p("@Id", lotId));
        if (lot == null) return null;

        if (withDetails) {
            lot.processes = listLotProcesses(lotId);
            lot.materials = listLotMaterials(lotId);
        }
        return lot;
    }

    public Lot getLot(int lotId) {
        return getLot(lotId, true);
    }

    public List<Lot> searchLots(ManufacturingFilter f) {
        return db.query(LotSelect + """

                WHERE (@From IS NULL OR l.PlanDate >= @From)
                  AND (@To IS NULL OR l.PlanDate <= @To)
                  AND (@Status IS NULL OR l.Status = @Status)
                  AND (@Product IS NULL OR l.ProductCode = @Product)
                  AND (@Dept IS NULL OR l.DeptCode = @Dept)
                  AND (@Keyword IS NULL OR l.LotNo LIKE @Keyword OR p.ProductName LIKE @Keyword)
                ORDER BY l.PlanDate DESC, l.LotNo DESC;""",
                ManufacturingService::mapLot,
                p("@From", f.from), p("@To", f.to), p("@Status", f.status),
                p("@Product", f.productCode), p("@Dept", f.deptCode),
                p("@Keyword", f.keyword == null || f.keyword.isBlank() ? null : "%" + f.keyword.strip() + "%"));
    }

    public List<LotProcess> listLotProcesses(int lotId) {
        return db.query("""

                SELECT lp.LotProcessId, lp.LotId, lp.[LineNo], lp.ProcessCode, p.ProcessName, lp.Status,
                       lp.PlanHours, lp.ActualHours, lp.UserId, u.UserName, lp.StartAt, lp.FinishAt,
                       lp.LaborCost, lp.OverheadCost, lp.OutputState, lp.Remarks
                FROM dbo.t_lot_process lp
                INNER JOIN dbo.m_process p ON p.ProcessCode = lp.ProcessCode
                LEFT JOIN dbo.m_user u ON u.UserId = lp.UserId
                WHERE lp.LotId = @Id ORDER BY lp.[LineNo];""",
                r -> {
                    var x = new LotProcess();
                    x.lotProcessId = r.getInt("LotProcessId");
                    x.lotId = r.getInt("LotId");
                    x.lineNo = r.getInt("LineNo");
                    x.processCode = r.getString("ProcessCode");
                    x.processName = r.getStringOrNull("ProcessName");
                    x.status = r.getString("Status");
                    x.planHours = r.getDecimal("PlanHours");
                    x.actualHours = r.getDecimal("ActualHours");
                    x.userId = r.getIntOrNull("UserId");
                    x.userName = r.getStringOrNull("UserName");
                    x.startAt = r.getDateTimeOrNull("StartAt");
                    x.finishAt = r.getDateTimeOrNull("FinishAt");
                    x.laborCost = r.getDecimal("LaborCost");
                    x.overheadCost = r.getDecimal("OverheadCost");
                    x.outputState = r.getString("OutputState");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", lotId));
    }

    public List<LotMaterial> listLotMaterials(int lotId) {
        return db.query("""

                SELECT m.LotMaterialId, m.LotId, m.[LineNo], m.ProductCode, p.ProductName, p.UnitName,
                       m.Quantity, m.UnitCost, m.Amount, m.IssuedDate, m.Remarks
                FROM dbo.t_lot_material m
                INNER JOIN dbo.m_product p ON p.ProductCode = m.ProductCode
                WHERE m.LotId = @Id ORDER BY m.[LineNo];""",
                r -> {
                    var x = new LotMaterial();
                    x.lotMaterialId = r.getInt("LotMaterialId");
                    x.lotId = r.getInt("LotId");
                    x.lineNo = r.getInt("LineNo");
                    x.productCode = r.getString("ProductCode");
                    x.productName = r.getStringOrNull("ProductName");
                    x.unitName = r.getStringOrNull("UnitName");
                    x.quantity = r.getDecimal("Quantity");
                    x.unitCost = r.getDecimal("UnitCost");
                    x.amount = r.getDecimal("Amount");
                    x.issuedDate = r.getDateOrNull("IssuedDate");
                    x.remarks = r.getStringOrNull("Remarks");
                    return x;
                }, p("@Id", lotId));
    }

    /*================================================================
     * ロットの作成
     *==============================================================*/

    /**
     * 製品と数量から、標準工順と構成品 (BOM) を写した製造ロットを組み立てる。
     * 商品マスタのセット品・加工品の構成をそのまま材料として使う。
     */
    public Lot buildLot(String productCode, BigDecimal quantity, String deptCode, LocalDate planDate) {
        var prod = product.get(productCode);
        if (prod == null) throw new BusinessException("商品 '" + productCode + "' が見つかりません。");

        if (quantity.signum() <= 0) throw new BusinessException("計画数量は 0 より大きい値にしてください。");

        var lot = new Lot();
        lot.productCode = prod.productCode;
        lot.productName = prod.productName;
        lot.unitName = prod.unitName;
        lot.deptCode = deptCode;
        lot.plannedQty = quantity;
        lot.planDate = planDate;
        lot.status = Codes.LotPlanned;

        var no = 1;
        for (var c : prod.components) {
            var child = product.get(c.childProductCode, false);
            var m = new LotMaterial();
            m.lineNo = no++;
            m.productCode = c.childProductCode;
            m.productName = child == null ? null : child.productName;
            m.unitName = child == null ? null : child.unitName;
            m.quantity = c.quantity.multiply(quantity);
            m.remarks = "構成品から";
            lot.materials.add(m);
        }

        no = 1;
        for (var pp : listProductProcesses(productCode)) {
            var process = getProcess(pp.processCode);
            var lp = new LotProcess();
            lp.lineNo = no++;
            lp.processCode = pp.processCode;
            lp.processName = pp.processName;
            lp.status = Codes.ProcWaiting;
            lp.planHours = pp.standardHours.multiply(quantity);
            lp.outputState = process != null && process.outputState != null ? process.outputState : Codes.StockWip;
            lot.processes.add(lp);
        }

        return lot;
    }

    public int saveLot(User actor, Lot lot) {
        if (lot.plannedQty.signum() <= 0) throw new BusinessException("計画数量は 0 より大きい値にしてください。");
        if (lot.productCode == null || lot.productCode.isBlank()) throw new BusinessException("製品を選択してください。");

        return db.inTransaction((DbTx tx) -> {
            if (lot.lotId == 0) {
                lot.lotNo = NumberGenerator.nextLotNo(tx, lot.planDate);

                var id = Database.scalar(tx, """

                        INSERT INTO dbo.t_lot
                         (LotNo, ProductCode, DeptCode, PlannedQty, PlanDate, Status, Remarks, CreatedByUserId, UpdatedByUserId)
                        OUTPUT INSERTED.LotId
                        VALUES (@No, @Product, @Dept, @Qty, @Date, @Status, @Remarks, @User, @User);""",
                        p("@No", lot.lotNo), p("@Product", lot.productCode), p("@Dept", lot.deptCode),
                        p("@Qty", lot.plannedQty), p("@Date", lot.planDate),
                        p("@Status", Codes.LotPlanned), p("@Remarks", lot.remarks), p("@User", actor.userId));

                lot.lotId = Conv.toInt(id);
                AuditService.log(tx, actor, "LOT_CREATED", "LOT", String.valueOf(lot.lotId),
                        lot.lotNo + " " + lot.productCode + " " + Fmt.n0(lot.plannedQty));
            } else {
                record Cur(String status, byte[] rowVer) { }
                var cur = Database.queryFirst(tx,
                        "SELECT Status, RowVer FROM dbo.t_lot WITH (UPDLOCK) WHERE LotId = @Id;",
                        r -> new Cur(r.getString(0), r.getBytes(1)), p("@Id", lot.lotId));
                if (cur == null) throw new BusinessException("対象のロットが見つかりません。");

                if (!(Codes.LotPlanned.equals(cur.status()) || Codes.LotReleased.equals(cur.status())))
                    throw new BusinessException("ステータスが「" + Codes.lotStatusName(cur.status()) + "」のロットは編集できません。");

                if (lot.rowVer != null && !Arrays.equals(cur.rowVer(), lot.rowVer))
                    throw new BusinessException("他の利用者がこのロットを更新しました。画面を再表示してからやり直してください。");

                Database.execute(tx, """

                        UPDATE dbo.t_lot
                        SET ProductCode = @Product, DeptCode = @Dept, PlannedQty = @Qty, PlanDate = @Date,
                            Remarks = @Remarks, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                        WHERE LotId = @Id;""",
                        p("@Id", lot.lotId), p("@Product", lot.productCode), p("@Dept", lot.deptCode),
                        p("@Qty", lot.plannedQty), p("@Date", lot.planDate),
                        p("@Remarks", lot.remarks), p("@User", actor.userId));

                Database.execute(tx, "DELETE FROM dbo.t_lot_process WHERE LotId = @Id;", p("@Id", lot.lotId));
                Database.execute(tx,
                        "DELETE FROM dbo.t_lot_material WHERE LotId = @Id AND IssuedDate IS NULL;", p("@Id", lot.lotId));

                AuditService.log(tx, actor, "LOT_UPDATED", "LOT", String.valueOf(lot.lotId), lot.lotNo);
            }

            var no = 1;
            for (var p : lot.processes) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_lot_process
                         (LotId, [LineNo], ProcessCode, Status, PlanHours, ActualHours, UserId, LaborCost, OverheadCost, OutputState, Remarks)
                        VALUES (@Lot, @No, @Process, @Status, @Plan, @Actual, @User, @Labor, @Overhead, @State, @Remarks);""",
                        p("@Lot", lot.lotId), p("@No", no++), p("@Process", p.processCode),
                        p("@Status", p.status), p("@Plan", p.planHours), p("@Actual", p.actualHours),
                        p("@User", p.userId), p("@Labor", p.laborCost), p("@Overhead", p.overheadCost),
                        p("@State", p.outputState), p("@Remarks", p.remarks));
            }

            // C# と同じく、払出済みの材料の数はトランザクションの外 (別接続) で数える
            var mno = (int) listLotMaterials(lot.lotId).stream().filter(LotMaterial::isIssued).count() + 1;
            for (var m : lot.materials.stream().filter(m -> !m.isIssued()).toList()) {
                Database.execute(tx, """

                        INSERT INTO dbo.t_lot_material (LotId, [LineNo], ProductCode, Quantity, UnitCost, Amount, Remarks)
                        VALUES (@Lot, @No, @Product, @Qty, @Unit, @Amount, @Remarks);""",
                        p("@Lot", lot.lotId), p("@No", mno++), p("@Product", m.productCode),
                        p("@Qty", m.quantity), p("@Unit", m.unitCost), p("@Amount", m.amount),
                        p("@Remarks", m.remarks));
            }

            return lot.lotId;
        });
    }

    /** 製造指示を出す (計画 → 製造指示済)。 */
    public void releaseLot(User actor, int lotId) {
        db.inTransaction((DbTx tx) -> {
            var lot = loadLot(tx, lotId);

            if (!Codes.LotPlanned.equals(lot.status))
                throw new BusinessException("ステータスが「" + Codes.lotStatusName(lot.status) + "」のロットは指示できません。");

            var processes = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_lot_process WHERE LotId = @Id;", p("@Id", lotId)));

            if (processes == 0)
                throw new BusinessException("工程が登録されていません。製品の標準工順を登録してください。");

            Database.execute(tx, """

                    UPDATE dbo.t_lot SET Status = @Status, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE LotId = @Id;""",
                    p("@Id", lotId), p("@Status", Codes.LotReleased), p("@User", actor.userId));

            AuditService.log(tx, actor, "LOT_RELEASED", "LOT", String.valueOf(lotId), lot.lotNo);
        });
    }

    /*================================================================
     * 材料の払出
     *==============================================================*/

    /** 材料を在庫から払い出し、ロットの材料費に積む。 */
    public void issueMaterials(User actor, int lotId, LocalDate issueDate) {
        db.inTransaction((DbTx tx) -> {
            var lot = loadLot(tx, lotId);

            if (Codes.LotPlanned.equals(lot.status))
                throw new BusinessException("製造指示を出してから材料を払い出してください。");
            if (Codes.LotFinished.equals(lot.status) || Codes.LotCanceled.equals(lot.status))
                throw new BusinessException("ステータスが「" + Codes.lotStatusName(lot.status) + "」のロットには払い出せません。");

            record Pending(int id, String product, BigDecimal qty) { }
            var pending = Database.query(tx, """

                    SELECT LotMaterialId, ProductCode, Quantity FROM dbo.t_lot_material
                    WHERE LotId = @Id AND IssuedDate IS NULL ORDER BY [LineNo];""",
                    r -> new Pending(r.getInt(0), r.getString(1), r.getDecimal(2)),
                    p("@Id", lotId));

            if (pending.isEmpty())
                throw new BusinessException("払い出す材料がありません。");

            var total = BigDecimal.ZERO;

            for (var m : pending) {
                var unitCost = InventoryService.issueInternal(tx, actor, m.product(),
                        Codes.StockMaterial, m.qty(), issueDate, "LOT", lotId,
                        lot.lotNo + " へ払出");

                var amount = Dec.roundHalfUp(m.qty().multiply(unitCost));

                Database.execute(tx, """

                        UPDATE dbo.t_lot_material SET UnitCost = @Unit, Amount = @Amount, IssuedDate = @Date
                        WHERE LotMaterialId = @Id;""",
                        p("@Id", m.id()), p("@Unit", unitCost), p("@Amount", amount), p("@Date", issueDate));

                total = total.add(amount);
            }

            Database.execute(tx, """

                    UPDATE dbo.t_lot
                    SET MaterialCost = MaterialCost + @Amount,
                        Status = CASE WHEN Status = N'RELEASED' THEN N'WIP' ELSE Status END,
                        StartDate = ISNULL(StartDate, @Date),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE LotId = @Id;""",
                    p("@Id", lotId), p("@Amount", total), p("@Date", issueDate), p("@User", actor.userId));

            recalculateCost(tx, lotId);

            AuditService.log(tx, actor, "LOT_MATERIAL_ISSUED", "LOT", String.valueOf(lotId),
                    lot.lotNo + " 材料 " + pending.size() + " 件 / " + Fmt.n0(total) + "円");
        });
    }

    /*================================================================
     * 工程の進行
     *==============================================================*/

    /**
     * 工程を完了する。実績時間から労務費と製造経費を計算し、
     * 工程の出力状態に応じてロットの状態を進める。
     */
    public void completeProcess(User actor, int lotProcessId, BigDecimal actualHours, Integer workerUserId, String remarks) {
        if (actualHours.signum() < 0) throw new BusinessException("実績時間に負の値は入力できません。");

        db.inTransaction((DbTx tx) -> {
            record Lp(int lotId, int lineNo, String processCode, String status, String outputState,
                      String lotNo, String lotStatus) { }
            var lp = Database.queryFirst(tx, """

                    SELECT lp.LotId, lp.[LineNo], lp.ProcessCode, lp.Status, lp.OutputState, l.LotNo, l.Status AS LotStatus
                    FROM dbo.t_lot_process lp
                    INNER JOIN dbo.t_lot l ON l.LotId = lp.LotId
                    WHERE lp.LotProcessId = @Id;""",
                    r -> new Lp(r.getInt(0), r.getInt(1), r.getString(2), r.getString(3), r.getString(4),
                            r.getString(5), r.getString(6)),
                    p("@Id", lotProcessId));
            if (lp == null) throw new BusinessException("対象の工程が見つかりません。");

            if (Codes.ProcDone.equals(lp.status()))
                throw new BusinessException("この工程は既に完了しています。");
            if (Codes.LotPlanned.equals(lp.lotStatus()))
                throw new BusinessException("製造指示を出してから工程を進めてください。");
            if (Codes.LotFinished.equals(lp.lotStatus()) || Codes.LotCanceled.equals(lp.lotStatus()))
                throw new BusinessException("ステータスが「" + Codes.lotStatusName(lp.lotStatus()) + "」のロットは進められません。");

            var process = getProcess(lp.processCode());
            if (process == null) throw new BusinessException("工程 '" + lp.processCode() + "' が見つかりません。");

            var labor = Dec.roundHalfUp(actualHours.multiply(process.hourlyRate));
            var overhead = Dec.roundHalfUp(actualHours.multiply(process.overheadRate));

            Database.execute(tx, """

                    UPDATE dbo.t_lot_process
                    SET Status = @Status, ActualHours = @Hours, UserId = @Worker, FinishAt = SYSDATETIME(),
                        StartAt = ISNULL(StartAt, SYSDATETIME()), LaborCost = @Labor, OverheadCost = @Overhead,
                        Remarks = @Remarks
                    WHERE LotProcessId = @Id;""",
                    p("@Id", lotProcessId), p("@Status", Codes.ProcDone), p("@Hours", actualHours),
                    p("@Worker", workerUserId), p("@Labor", labor), p("@Overhead", overhead),
                    p("@Remarks", remarks));

            // ロットの状態は、完了した工程の出力状態に合わせる
            var newStatus = switch (lp.outputState()) {
                case Codes.StockSemi -> Codes.LotSemi;
                case Codes.StockFinished -> Codes.LotSemi;   // 完成入庫は別操作。ここでは半製品まで
                default -> Codes.LotWip;
            };

            Database.execute(tx, """

                    UPDATE dbo.t_lot
                    SET LaborCost = LaborCost + @Labor, OverheadCost = OverheadCost + @Overhead,
                        Status = @Status, StartDate = ISNULL(StartDate, CAST(SYSDATETIME() AS DATE)),
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE LotId = @Id;""",
                    p("@Id", lp.lotId()), p("@Labor", labor), p("@Overhead", overhead),
                    p("@Status", newStatus), p("@User", actor.userId));

            recalculateCost(tx, lp.lotId());

            AuditService.log(tx, actor, "LOT_PROCESS_DONE", "LOT", String.valueOf(lp.lotId()),
                    lp.lotNo() + " 工程" + lp.lineNo() + " " + process.processName + " " + Fmt.n(actualHours, "0.##")
                            + "h / " + Fmt.n0(labor.add(overhead)) + "円");
        });
    }

    /*================================================================
     * 完成入庫
     *==============================================================*/

    /**
     * ロットを完成させ、製品を在庫に受け入れる。
     * <pre>
     *   借) 製品 / 貸) 仕掛品   (積み上げた原価を振り替える)
     * </pre>
     */
    public int completeLot(User actor, int lotId, BigDecimal completedQty, BigDecimal defectQty,
                           LocalDate finishDate, boolean postJournal) {
        if (completedQty.signum() <= 0) throw new BusinessException("完成数量は 0 より大きい値にしてください。");
        if (defectQty.signum() < 0) throw new BusinessException("不良数量に負の値は入力できません。");

        return db.inTransaction((DbTx tx) -> {
            var lot = loadLot(tx, lotId);

            if (Codes.LotFinished.equals(lot.status))
                throw new BusinessException("このロットは既に完成しています。");
            if (Codes.LotPlanned.equals(lot.status) || Codes.LotCanceled.equals(lot.status))
                throw new BusinessException("ステータスが「" + Codes.lotStatusName(lot.status) + "」のロットは完成できません。");

            var pending = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_lot_process WHERE LotId = @Id AND Status IN (N'WAITING', N'RUNNING');",
                    p("@Id", lotId)));

            if (pending > 0)
                throw new BusinessException("未完了の工程が " + pending + " 件あります。先に工程を完了してください。");

            recalculateCost(tx, lotId);

            record Cost(BigDecimal material, BigDecimal labor, BigDecimal overhead, BigDecimal total) { }
            var cost = Database.queryFirst(tx,
                    "SELECT MaterialCost, LaborCost, OverheadCost, TotalCost FROM dbo.t_lot WHERE LotId = @Id;",
                    r -> new Cost(r.getDecimal(0), r.getDecimal(1), r.getDecimal(2), r.getDecimal(3)),
                    p("@Id", lotId));

            var unitCost = completedQty.signum() > 0
                    ? Dec.roundHalfUp(Dec.div(cost.total(), completedQty), 4)
                    : BigDecimal.ZERO;

            // 製品として在庫へ受け入れる
            InventoryService.receiveInternal(tx, actor, lot.productCode, Codes.StockFinished,
                    completedQty, unitCost, finishDate, "LOT", lotId, lot.lotNo + " 完成入庫");

            // 仕掛品 → 製品 の振替仕訳
            var wip = master.getConfig(Codes.CfgAccWip, "1330");
            var finished = master.getConfig(Codes.CfgAccFinished, "1350");

            var journalId = 0;
            if (cost.total().signum() > 0) {
                var journal = new Journal();
                journal.journalDate = finishDate;
                journal.journalType = Codes.JnlTransfer;
                journal.description = "製造完成 " + lot.lotNo + " " + lot.productCode + " (" + Fmt.n0(completedQty) + ")";
                journal.status = Codes.JnlDraft;

                var l1 = new JournalLine();
                l1.lineNo = 1;
                l1.drCr = Codes.Debit;
                l1.accountCode = finished;
                l1.deptCode = lot.deptCode;
                l1.amount = cost.total();
                l1.description = "製品への振替";
                journal.lines.add(l1);

                var l2 = new JournalLine();
                l2.lineNo = 2;
                l2.drCr = Codes.Credit;
                l2.accountCode = wip;
                l2.deptCode = lot.deptCode;
                l2.amount = cost.total();
                l2.description = "仕掛品の取崩";
                journal.lines.add(l2);
                journal.recalculate();

                journalId = JournalService.createInternal(tx, actor, journal);
                if (postJournal) JournalService.postInternal(tx, actor, journalId);
            }

            Database.execute(tx, """

                    UPDATE dbo.t_lot
                    SET Status = @Status, CompletedQty = @Done, DefectQty = @Ng, FinishDate = @Date,
                        UnitCost = @Unit, JournalId = @Journal, UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User
                    WHERE LotId = @Id;""",
                    p("@Id", lotId), p("@Status", Codes.LotFinished), p("@Done", completedQty),
                    p("@Ng", defectQty), p("@Date", finishDate), p("@Unit", unitCost),
                    p("@Journal", journalId == 0 ? null : journalId), p("@User", actor.userId));

            AuditService.log(tx, actor, "LOT_COMPLETED", "LOT", String.valueOf(lotId),
                    lot.lotNo + " 完成 " + Fmt.n0(completedQty) + " / 原価 " + Fmt.n0(cost.total())
                            + "円 (単価 " + Fmt.n2(unitCost) + ")");

            return journalId;
        });
    }

    public void cancelLot(User actor, int lotId, String reason) {
        if (reason == null || reason.isBlank()) throw new BusinessException("中止の理由を入力してください。");

        db.inTransaction((DbTx tx) -> {
            var lot = loadLot(tx, lotId);

            if (Codes.LotFinished.equals(lot.status))
                throw new BusinessException("完成したロットは中止できません。");

            Database.execute(tx, """

                    UPDATE dbo.t_lot SET Status = @Status, Remarks = @Reason,
                        UpdatedAt = SYSDATETIME(), UpdatedByUserId = @User WHERE LotId = @Id;""",
                    p("@Id", lotId), p("@Status", Codes.LotCanceled), p("@Reason", reason.strip()),
                    p("@User", actor.userId));

            AuditService.log(tx, actor, "LOT_CANCELED", "LOT", String.valueOf(lotId),
                    lot.lotNo + " : " + reason.strip());
        });
    }

    public void deleteLot(User actor, int lotId) {
        db.inTransaction((DbTx tx) -> {
            var lot = loadLot(tx, lotId);

            if (!(Codes.LotPlanned.equals(lot.status) || Codes.LotCanceled.equals(lot.status)))
                throw new BusinessException("計画中か中止したロットだけ削除できます。");

            var issued = Conv.toInt(Database.scalar(tx,
                    "SELECT COUNT(*) FROM dbo.t_lot_material WHERE LotId = @Id AND IssuedDate IS NOT NULL;",
                    p("@Id", lotId)));

            if (issued > 0)
                throw new BusinessException("材料を払い出したロットは削除できません。");

            Database.execute(tx, "DELETE FROM dbo.t_lot WHERE LotId = @Id;", p("@Id", lotId));
            AuditService.log(tx, actor, "LOT_DELETED", "LOT", String.valueOf(lotId), lot.lotNo);
        });
    }

    /*================================================================
     * 補助
     *==============================================================*/

    /** 材料費・労務費・製造経費を実績から集計し直す。 */
    private static void recalculateCost(DbTx tx, int lotId) {
        Database.execute(tx, """

                UPDATE l
                SET MaterialCost = ISNULL(m.Amount, 0),
                    LaborCost = ISNULL(p.Labor, 0),
                    OverheadCost = ISNULL(p.Overhead, 0),
                    TotalCost = ISNULL(m.Amount, 0) + ISNULL(p.Labor, 0) + ISNULL(p.Overhead, 0)
                FROM dbo.t_lot l
                OUTER APPLY (SELECT SUM(Amount) AS Amount FROM dbo.t_lot_material WHERE LotId = l.LotId) m
                OUTER APPLY (SELECT SUM(LaborCost) AS Labor, SUM(OverheadCost) AS Overhead
                             FROM dbo.t_lot_process WHERE LotId = l.LotId) p
                WHERE l.LotId = @Id;""", p("@Id", lotId));
    }

    private static Lot loadLot(DbTx tx, int lotId) {
        var lot = Database.queryFirst(tx, """

                SELECT LotId, LotNo, ProductCode, DeptCode, Status, PlannedQty
                FROM dbo.t_lot WITH (UPDLOCK) WHERE LotId = @Id;""",
                r -> {
                    var x = new Lot();
                    x.lotId = r.getInt(0);
                    x.lotNo = r.getString(1);
                    x.productCode = r.getString(2);
                    x.deptCode = r.getString(3);
                    x.status = r.getString(4);
                    x.plannedQty = r.getDecimal(5);
                    return x;
                }, p("@Id", lotId));
        if (lot == null) throw new BusinessException("対象のロットが見つかりません。");
        return lot;
    }

    private static Object nullIfBlank(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static void requirePermission(User actor) {
        if (!actor.isAccountingStaff() && !Codes.RoleManager.equals(actor.roleCode))
            throw new BusinessException("工程マスタを更新できるのは、部門長・経理・システム管理者だけです。");
    }
}
