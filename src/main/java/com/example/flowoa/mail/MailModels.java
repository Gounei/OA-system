package com.example.flowoa.mail;

import java.util.List;

/** 只暴露邮件业务字段，邮箱凭据和 JMAP 会话不向浏览器传递。 */
final class MailModels {
    private MailModels() {}

    public record Address(String name, String email) {}
    public record Contact(long id, String name, String email, String department, String position) {}
    public record DirectoryQuery(String q, int page) {}
    public record DirectoryPage(List<Contact> contacts, boolean more) {}
    public record Attachment(String blobId, String name, String type, long size) implements java.io.Serializable {}
    public record Message(String id, String folder, List<Address> from, List<Address> to, List<Address> cc,
                          String subject, String preview, String date, boolean seen, boolean hasAttachment,
                          String body, List<Attachment> attachments) {}
    public record Page(List<Message> messages, int total, int unread, int drafts) {}
    public record Letter(String draftId, List<Address> to, List<Address> cc, String subject, String body,
                         List<Attachment> attachments) {}
}
