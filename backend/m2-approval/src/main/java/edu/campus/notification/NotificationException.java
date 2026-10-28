package edu.campus.notification;

public final class NotificationException extends RuntimeException {
    public final int status; public final String code;
    public NotificationException(int status,String code,String message) { super(message);this.status=status;this.code=code; }
}
