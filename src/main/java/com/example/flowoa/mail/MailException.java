package com.example.flowoa.mail;

final class MailException extends RuntimeException {
    private final int status;

    MailException(String message) {
        this(502, message);
    }

    MailException(int status, String message) {
        super(message);
        this.status = status;
    }

    int status() { return status; }
}
