package com.bookstore.enums;

public enum NotificationType {

    WELCOME(null),
    ORDER_PLACED(ReferenceType.ORDER),
    ORDER_SHIPPED(ReferenceType.ORDER),
    ORDER_DELIVERED(ReferenceType.ORDER),
    ORDER_CANCELLED(ReferenceType.ORDER),
    ORDER_RETURNED(ReferenceType.ORDER),
    PAYMENT_SUCCESS(ReferenceType.PAYMENT),
    PAYMENT_FAILED(ReferenceType.PAYMENT),
    PAYMENT_REFUNDED(ReferenceType.PAYMENT),
    STOCK_AVAILABLE(ReferenceType.PRODUCT),
    SECURITY_ALERT(null);

    private final ReferenceType referenceType;

    NotificationType(ReferenceType referenceType) {
        this.referenceType = referenceType;
    }

    public ReferenceType getReferenceType() {
        return referenceType;
    }


    
}
