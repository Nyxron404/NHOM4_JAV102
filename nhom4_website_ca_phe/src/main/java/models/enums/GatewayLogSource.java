package models.enums;

/** Nguồn dữ liệu từ cổng thanh toán. IPN/RETURN chỉ còn ở dữ liệu VNPay cũ. */
public enum GatewayLogSource {
    WEBHOOK, API, IPN, RETURN
}
