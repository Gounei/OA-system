package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.web.context.annotation.SessionScope;
import org.springframework.stereotype.Component;

/** 只在当前登录会话暂存上传凭据及近期写操作回执。正文始终保存在真实邮件服务器。 */
@Component
@SessionScope
class MailEdits implements Serializable {
    record Input(String requestId, String draftId, List<String> to, List<String> cc, String subject,
                 String body, List<String> blobs) {}
    record Receipt(String id, List<Attachment> attachments) implements Serializable {}

    private final Map<String, Attachment> uploads = new LinkedHashMap<>();
    private final Map<String, Receipt> receipts = new LinkedHashMap<>();

    synchronized void uploaded(String account, Attachment attachment) {
        remember(uploads, account + "/" + attachment.blobId(), attachment);
    }

    private static <T> void remember(Map<String, T> map, String key, T value) {
        map.put(key, value);
        if (map.size() > 100) map.remove(map.keySet().iterator().next());
    }

    synchronized Receipt write(String account, JmapMailbox mailbox, List<Contact> contacts, Input input, boolean send) {
        if (input.requestId() == null || !input.requestId().matches("[a-zA-Z0-9-]{8,80}")) {
            throw new MailException(400, "操作未完成，请先保留邮件内容，再刷新重试");
        }
        String key = account + (send ? "/send/" : "/save/") + input.requestId();
        if (receipts.containsKey(key)) return receipts.get(key);
        Letter letter = validate(account, mailbox, contacts, input, send);
        String id = send ? mailbox.send(letter) : mailbox.save(letter);
        // 草稿中的附件由邮件服务器重新编码，下一次编辑使用持久化后的标识。
        List<Attachment> saved = send || letter.attachments().isEmpty() ? List.of() : mailbox.read(id).attachments();
        Receipt receipt = new Receipt(id, saved);
        remember(receipts, key, receipt);
        return receipt;
    }

    private Letter validate(String account, JmapMailbox mailbox, List<Contact> contacts, Input input, boolean send) {
        String subject = input.subject() == null ? "" : input.subject();
        String body = input.body() == null ? "" : input.body();
        if (subject.length() > 200 || subject.codePoints().anyMatch(Character::isISOControl)) {
            throw new MailException(400, "主题请控制在 200 个字符内，不含换行");
        }
        if (body.length() > 100000) throw new MailException(400, "正文不能超过 10 万个字符");
        Map<String, Address> directory = new HashMap<>();
        for (Contact person : contacts) {
            directory.put(person.email(), new Address(person.name(), person.email()));
        }
        Set<String> selected = new HashSet<>();
        var to = addresses(input.to(), selected, directory);
        var cc = addresses(input.cc(), selected, directory);
        if (send && to.isEmpty()) throw new MailException(400, "请选择收件人");
        if (selected.size() > 50) throw new MailException(400, "收件人和抄送人合计不能超过 50 人");
        String draft = input.draftId();
        if (draft != null && !draft.matches("[A-Za-z0-9_-]{1,255}")) throw new MailException(400, "请从草稿箱重新打开邮件");
        var files = attachments(account, mailbox, draft, input.blobs());
        if (send && subject.isBlank() && body.isBlank() && files.isEmpty()) {
            throw new MailException(400, "请填写主题、正文或添加附件");
        }
        return new Letter(draft, to, cc, subject, body, files);
    }

    private static List<Address> addresses(List<String> emails, Set<String> selected, Map<String, Address> directory) {
        List<Address> result = new ArrayList<>();
        if (emails == null) return result;
        for (String email : emails) {
            String key = email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
            if (!directory.containsKey(key)) throw new MailException(400, "收件人未开通邮箱或已停用，请从通讯录重新选择");
            if (selected.add(key)) result.add(directory.get(key));
        }
        return result;
    }

    private List<Attachment> attachments(String account, JmapMailbox mailbox, String draft, List<String> blobs) {
        if (blobs == null || blobs.isEmpty()) return List.of();
        if (blobs.size() > 5) throw new MailException(400, "最多添加 5 个附件");
        Map<String, Attachment> existing = new HashMap<>();
        if (draft != null) {
            Message previous;
            try {
                previous = mailbox.read(draft);
            } catch (MailException ex) {
                if (ex.status() == 404) throw new MailException(409, "这份草稿已变更或删除，请重新打开");
                throw ex;
            }
            if (!"drafts".equals(previous.folder())) throw new MailException(409, "草稿已变更，请刷新后重试");
            for (var file : previous.attachments()) existing.put(file.blobId(), file);
        }
        List<Attachment> files = new ArrayList<>();
        for (String blob : blobs) {
            var file = existing.getOrDefault(blob, uploads.get(account + "/" + blob));
            if (file == null) throw new MailException(400, "附件已失效，请重新上传");
            files.add(file);
        }
        if (files.stream().mapToLong(Attachment::size).sum() > 20L * 1024 * 1024) {
            throw new MailException(400, "附件合计不能超过 20 MB");
        }
        return files;
    }
}
