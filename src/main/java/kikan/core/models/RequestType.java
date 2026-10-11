package kikan.core.models;

import java.util.ArrayList;
import java.util.List;

/** 申請種別 (稟議・購買・出張・押印・休暇など)。 */
public class RequestType {
    public String requestTypeCode = "";
    public String typeName = "";
    public String description;
    public String numberPrefix = "GEN";
    public boolean hasAmount;
    public String amountLabel;
    public String ruleGroup = "SIMPLE";
    public String bodyLabel;
    public int displayOrder;
    public boolean isActive = true;

    public List<RequestField> fields = new ArrayList<>();

    public String amountCaption() {
        return amountLabel != null ? amountLabel : "金額";
    }
    public String bodyCaption() {
        return bodyLabel != null ? bodyLabel : "内容";
    }

    @Override
    public String toString() {
        return typeName;
    }
}
