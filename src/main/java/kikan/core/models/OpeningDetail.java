package kikan.core.models;

import java.util.ArrayList;
import java.util.List;

/** 導入残高をまとめて持つ入れ物 (画面が 1 回で受け取る形)。 */
public final class OpeningDetail {
    public OpeningBatch batch = new OpeningBatch();
    public List<OpeningAccountLine> accounts = new ArrayList<>();
    public List<OpeningPartnerLine> receivables = new ArrayList<>();
    public List<OpeningPartnerLine> payables = new ArrayList<>();
    public List<OpeningStockLine> stocks = new ArrayList<>();
    public List<OpeningNoteLine> notes = new ArrayList<>();
    public List<OpeningProjectLine> projects = new ArrayList<>();
    public List<OpeningLotLine> lots = new ArrayList<>();

    public int totalLineCount() {
        return accounts.size() + receivables.size() + payables.size()
            + stocks.size() + notes.size() + projects.size() + lots.size();
    }
}
