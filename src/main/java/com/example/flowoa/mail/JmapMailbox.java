package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;

import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import javax.swing.text.MutableAttributeSet;
import javax.swing.text.html.HTML;
import javax.swing.text.html.HTMLEditorKit;
import javax.swing.text.html.parser.ParserDelegator;

import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 只操作当前员工的主邮箱。目录 ID、身份和邮件所属目录均取自服务端。 */
final class JmapMailbox {
    private static final Logger log = LoggerFactory.getLogger(JmapMailbox.class);
    private static final List<String> ROLES = List.of("inbox", "drafts", "sent");
    private static final List<String> SUMMARY = List.of("id", "mailboxIds", "keywords", "from", "to", "cc",
            "subject", "preview", "receivedAt", "hasAttachment");
    private static final List<String> DETAIL = Stream.concat(SUMMARY.stream(),
            Stream.of("textBody", "bodyValues", "attachments")).toList();
    private final JmapClient client;
    private final Map<String, String> folderIds = new HashMap<>();
    private int unread;
    private int drafts;

    JmapMailbox(JmapClient client) {
        this.client = client;
    }

    private String mailbox(String folder) {
        if (!ROLES.contains(folder)) throw new MailException(400, "请选择有效的邮件目录");
        if (folderIds.isEmpty()) {
            var boxes = client.call("Mailbox/get", Map.of("properties", List.of("id", "role", "totalEmails", "unreadEmails")));
            for (var box : boxes.path("list")) {
                String role = box.path("role").asText("");
                if (!ROLES.contains(role)) continue;
                folderIds.put(role, box.path("id").asText());
                if (role.equals("inbox")) unread = box.path("unreadEmails").asInt();
                if (role.equals("drafts")) drafts = box.path("totalEmails").asInt();
            }
        }
        if (!folderIds.containsKey(folder)) throw new MailException("邮箱缺少必要的邮件目录");
        return folderIds.get(folder);
    }

    Page list(String folder, String q, int offset, int limit) {
        // 写入、收信及标记已读后计数会变化，列表请求重新读取各目录。
        folderIds.clear();
        String box = mailbox(folder);
        String search = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
        // Stalwart 分词索引不能匹配部分中文姓名和短语。只在搜索时分批取摘要，保留当前页。
        int position = search.isEmpty() ? offset : 0;
        int hits = 0;
        var page = new ArrayList<Message>();
        while (true) {
            var result = client.call("Email/query", Map.of("filter", Map.of("inMailbox", box),
                    "sort", List.of(Map.of("property", "receivedAt", "isAscending", false)),
                    "position", position, "limit", search.isEmpty() ? limit : 200, "calculateTotal", true));
            var ids = result.path("ids");
            int total = result.path("total").asInt();
            if (!ids.isEmpty()) {
                var batch = client.call("Email/get", Map.of("ids", ids, "properties", SUMMARY));
                for (var email : batch.path("list")) {
                    if (!email.path("mailboxIds").path(box).asBoolean()) continue;
                    Message row = message(email, folder);
                    if (search.isEmpty()) {
                        page.add(row);
                    } else if (matches(row, search)) {
                        if (hits >= offset && page.size() < limit) page.add(row);
                        hits++;
                    }
                }
            }
            if (search.isEmpty()) return new Page(page, total, unread, drafts);
            position += ids.size();
            if (ids.isEmpty() || position >= total) return new Page(page, hits, unread, drafts);
        }
    }

    private static boolean matches(Message row, String q) {
        if (row.subject().toLowerCase(Locale.ROOT).contains(q) || row.preview().toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        return Stream.of(row.from(), row.to(), row.cc()).flatMap(List::stream)
                .anyMatch(a -> a.email().toLowerCase(Locale.ROOT).contains(q) || a.name().toLowerCase(Locale.ROOT).contains(q));
    }

    Message read(String id) {
        var email = client.call("Email/get", Map.of("ids", List.of(id), "properties", DETAIL,
                "bodyProperties", List.of("partId", "blobId", "name", "type", "size"), "fetchTextBodyValues", true))
                .path("list").path(0);
        if (!id.equals(email.path("id").asText())) throw missing();
        return message(email, folderOf(email));
    }

    private String folderOf(JsonNode email) {
        for (String role : ROLES) {
            if (email.path("mailboxIds").path(mailbox(role)).asBoolean()) return role;
        }
        throw missing();
    }

    private static MailException missing() {
        return new MailException(404, "邮件不存在或已移动，请刷新列表");
    }

    private static Message message(JsonNode email, String folder) {
        var files = new ArrayList<Attachment>();
        for (var part : email.path("attachments")) {
            files.add(new Attachment(part.path("blobId").asText(""), part.path("name").asText("附件"),
                    part.path("type").asText("application/octet-stream"), part.path("size").asLong()));
        }
        var body = new ArrayList<String>();
        for (var part : email.path("textBody")) {
            var value = email.path("bodyValues").path(part.path("partId").asText());
            if (value.path("isTruncated").asBoolean()) throw new MailException("邮件正文过长，请用邮件客户端查看完整内容");
            String text = value.path("value").asText("");
            body.add("text/html".equals(part.path("type").asText()) ? plainText(text) : text);
        }
        return new Message(email.path("id").asText(), folder, addresses(email.path("from")),
                addresses(email.path("to")), addresses(email.path("cc")), email.path("subject").asText(""),
                email.path("preview").asText(""), email.path("receivedAt").asText(""),
                email.path("keywords").path("$seen").asBoolean(), email.path("hasAttachment").asBoolean(),
                String.join("\n", body), files);
    }

    private static List<Address> addresses(JsonNode entries) {
        var result = new ArrayList<Address>();
        for (var entry : entries) {
            String email = entry.path("email").asText("");
            if (!email.isBlank()) result.add(new Address(entry.path("name").asText(""), email));
        }
        return result;
    }

    // 对仅有 HTML 的邮件提取可见文本，不加载外部资源，不将原始 HTML 交给页面执行。
    private static String plainText(String html) {
        var text = new StringBuilder();
        try {
            new ParserDelegator().parse(new StringReader(html), new HTMLEditorKit.ParserCallback() {
                public void handleText(char[] value, int pos) { text.append(value); }
                public void handleSimpleTag(HTML.Tag tag, MutableAttributeSet attrs, int pos) {
                    if (tag == HTML.Tag.BR) text.append('\n');
                }
                public void handleEndTag(HTML.Tag tag, int pos) {
                    if (tag.isBlock() && !text.isEmpty() && text.charAt(text.length() - 1) != '\n') text.append('\n');
                }
            }, true);
            return text.toString().strip();
        } catch (IOException invalid) {
            throw new MailException("无法读取这封邮件的正文");
        }
    }

    void seen(String id, boolean seen) {
        var email = metadata(id).path("list").path(0);
        if (!id.equals(email.path("id").asText())) throw missing();
        folderOf(email);
        if (email.path("keywords").path("$seen").asBoolean() == seen) return;
        update(id, Collections.singletonMap("keywords/$seen", seen ? true : null));
    }

    private void update(String id, Map<String, ?> patch) {
        var result = client.call("Email/set", Map.of("update", Map.of(id, patch)));
        if (!result.path("updated").has(id)) throw new MailException("更新邮件状态失败，请刷新重试");
    }

    private JsonNode metadata(String id) {
        return client.call("Email/get", Map.of("ids", List.of(id), "properties", List.of("id", "mailboxIds", "keywords")));
    }

    private String draftState(String id) {
        var data = metadata(id);
        var email = data.path("list").path(0);
        if (!id.equals(email.path("id").asText()) || !email.path("keywords").path("$draft").asBoolean()
                || email.path("mailboxIds").size() != 1 || !email.path("mailboxIds").path(mailbox("drafts")).asBoolean()) {
            throw new MailException(409, "这份草稿已变更或删除，请重新打开");
        }
        return data.path("state").asText();
    }

    void discard(String id) {
        destroy(id, draftState(id));
    }

    private void destroy(String id, String state) {
        var result = client.call("Email/set", Map.of("ifInState", state, "destroy", List.of(id)));
        if (!id.equals(result.path("destroyed").path(0).asText())) {
            throw new MailException(409, "无法删除草稿，请刷新后重试");
        }
    }

    String save(Letter letter) {
        var created = createDraft(letter);
        String id = created.path("created").path("draft").path("id").asText();
        if (hasDraft(letter)) {
            // JMAP 不支持原地修改正文。确认新版本已创建，再按邮箱版本删除旧稿。
            try {
                destroy(letter.draftId(), created.path("newState").asText());
            } catch (MailException error) {
                // 只有明确的版本冲突才撤销本次写入，网络中断时保留副本以免丢稿。
                if (error.status() == 409) discard(id);
                throw error;
            }
        }
        return id;
    }

    private static boolean hasDraft(Letter letter) {
        return letter.draftId() != null && !letter.draftId().isBlank();
    }

    private JsonNode createDraft(Letter letter) {
        var draft = Map.of("mailboxIds", Map.of(mailbox("drafts"), true),
                "keywords", Map.of("$draft", true, "$seen", true),
                "from", List.of(client.sender()), "to", letter.to(), "cc", letter.cc(), "subject", letter.subject(),
                "textBody", List.of(Map.of("partId", "1", "type", "text/plain")),
                "bodyValues", Map.of("1", Map.of("value", letter.body())),
                "attachments", letter.attachments().stream()
                        .map(a -> Map.of("blobId", a.blobId(), "name", a.name(), "type", a.type())).toList());
        var args = new HashMap<String, Object>();
        if (hasDraft(letter)) args.put("ifInState", draftState(letter.draftId()));
        args.put("create", Map.of("draft", draft));
        var result = client.call("Email/set", args);
        if (result.path("created").path("draft").path("id").asText("").isBlank()) {
            throw new MailException("草稿未保存，请检查附件和邮箱容量");
        }
        return result;
    }

    String send(Letter letter) {
        var identities = client.call("Identity/get", Map.of("properties", List.of("id", "email")));
        for (var identity : identities.path("list")) {
            if (client.sender().email().equalsIgnoreCase(identity.path("email").asText())) {
                return submit(letter, identity.path("id").asText());
            }
        }
        throw new MailException("未找到匹配的发件身份，请联系管理员");
    }

    private String submit(Letter letter, String identity) {
        var move = Map.of("mailboxIds", Map.of(mailbox("sent"), true), "keywords", Map.of("$seen", true));
        // 从已校验的收件人和正文创建全新副本，避免意外带出旧稿的隐藏地址或其他邮件头。
        String id = createDraft(letter).path("created").path("draft").path("id").asText();
        JsonNode result;
        try {
            result = client.call("EmailSubmission/set", Map.of(
                    "create", Map.of("send", Map.of("identityId", identity, "emailId", id)),
                    "onSuccessUpdateEmail", Map.of("#send", move)));
        } catch (MailException unknown) {
            throw new MailException("暂时无法确认发送结果，请先检查已发送和草稿箱，避免重复发送");
        }
        if (!result.path("created").has("send")) {
            if (hasDraft(letter) && result.path("notCreated").has("send")) discard(id);
            throw new MailException("未能发送邮件，请检查收件地址和附件");
        }
        // 服务器已确认接收。归档异常不能当作发送失败，否则客户端重试会重复投递。
        try {
            var email = metadata(id).path("list").path(0);
            if (email.path("keywords").path("$draft").asBoolean()) update(id, move);
            if (hasDraft(letter)) discard(letter.draftId());
        } catch (MailException unavailable) {
            log.warn("邮件已提交，归档或清理旧稿未完成");
        }
        return id;
    }
}
