package kikan.core.models;

import java.math.BigDecimal;

public class PaymentDetail {
    public int paymentDetailId;
    public int paymentId;
    public int lineNo;
    public int payableId;
    public BigDecimal amount = BigDecimal.ZERO;

    public Payable payable;
}
