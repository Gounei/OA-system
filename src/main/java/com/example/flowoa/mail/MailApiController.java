package com.example.flowoa.mail;

import static com.example.flowoa.mail.MailModels.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.example.flowoa.security.OaUserDetails;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.MediaTypeFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/mail")
public class MailApiController {
    private final MailAccounts accounts;
    private final MailService service;
    private final MailEdits edits;
    private final MailDirectory directory;
    // 同一员工在多端更新草稿时串行提交，跨实例冲突由 JMAP ifInState 检查。
    private final Object[] locks = Stream.generate(Object::new).limit(64).toArray();

    MailApiController(MailAccounts accounts, MailService service, MailEdits edits, MailDirectory directory) {
        this.accounts = accounts;
        this.service = service;
        this.edits = edits;
        this.directory = directory;
    }

    private Object lock(OaUserDetails user) { return locks[Math.floorMod(user.getId(), locks.length)]; }

    private JmapClient connect(OaUserDetails user) { return service.connect(accounts.current(user)); }

    @GetMapping("/session")
    public Map<String, Object> session(@AuthenticationPrincipal OaUserDetails user) {
        var current = accounts.current(user);
        return Map.of("mode", service.status().mode(), "self", new Address(current.name(), current.address()));
    }

    @PostMapping("/contacts/search")
    public DirectoryPage search(@AuthenticationPrincipal OaUserDetails user, @RequestBody DirectoryQuery query) {
        accounts.current(user);
        return directory.search(query);
    }

    @PostMapping("/contacts/resolve")
    public List<Contact> resolve(@AuthenticationPrincipal OaUserDetails user, @RequestBody List<String> terms) {
        accounts.current(user);
        return directory.resolve(terms);
    }

    @GetMapping("/contacts/{id}")
    public Contact contact(@AuthenticationPrincipal OaUserDetails user, @PathVariable long id) {
        accounts.current(user);
        return directory.recipient(id);
    }

    @GetMapping("/messages")
    public Page messages(@AuthenticationPrincipal OaUserDetails user, @RequestParam(defaultValue = "inbox") String folder,
                         @RequestParam(defaultValue = "0") int offset, @RequestParam(defaultValue = "") String q,
                         @RequestParam(defaultValue = "30") int limit) {
        if (offset < 0 || q.length() > 100 || limit < 1 || limit > 30) throw new MailException(400, "查询条件无效");
        return new JmapMailbox(connect(user)).list(folder, q, offset, limit);
    }

    @GetMapping("/messages/{id}")
    public Message message(@AuthenticationPrincipal OaUserDetails user, @PathVariable String id) {
        return new JmapMailbox(connect(user)).read(id);
    }

    @PostMapping("/messages/{id}/seen")
    public void seen(@AuthenticationPrincipal OaUserDetails user, @PathVariable String id, @RequestParam boolean seen) {
        synchronized (lock(user)) {
            new JmapMailbox(connect(user)).seen(id, seen);
        }
    }

    @PostMapping("/drafts")
    public MailEdits.Receipt save(@AuthenticationPrincipal OaUserDetails user, @RequestBody MailEdits.Input input) {
        return write(user, input, false);
    }

    @PostMapping("/send")
    public MailEdits.Receipt send(@AuthenticationPrincipal OaUserDetails user, @RequestBody MailEdits.Input input) {
        return write(user, input, true);
    }

    private MailEdits.Receipt write(OaUserDetails user, MailEdits.Input input, boolean send) {
        synchronized (lock(user)) {
            var client = connect(user);
            return edits.write(client.sender().email(), new JmapMailbox(client), directory.forWrite(input), input, send);
        }
    }

    @DeleteMapping("/drafts/{id}")
    public void discard(@AuthenticationPrincipal OaUserDetails user, @PathVariable String id) {
        synchronized (lock(user)) {
            new JmapMailbox(connect(user)).discard(id);
        }
    }

    @PostMapping("/attachments")
    public Attachment upload(@AuthenticationPrincipal OaUserDetails user, @RequestParam MultipartFile file) {
        if (file.isEmpty() || file.getSize() > 5 * 1024 * 1024) throw new MailException(400, "请选择不超过 5 MB 的非空文件");
        String name = filename(file.getOriginalFilename());
        String type = MediaTypeFactory.getMediaType(name).orElse(MediaType.APPLICATION_OCTET_STREAM).toString();
        JmapClient client = connect(user);
        try {
            var uploaded = client.upload(name, type, file.getBytes());
            edits.uploaded(client.sender().email(), uploaded);
            return uploaded;
        } catch (IOException error) {
            throw new MailException(400, "读取附件失败，请重新选择文件");
        }
    }

    @GetMapping("/messages/{id}/attachments/{index}")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal OaUserDetails user, @PathVariable String id,
                                           @PathVariable int index) {
        var client = connect(user);
        var attachments = new JmapMailbox(client).read(id).attachments();
        if (index < 0 || index >= attachments.size()) throw new MailException(404, "找不到该附件");
        var file = attachments.get(index);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(filename(file.name()), StandardCharsets.UTF_8).build().toString())
                .body(client.download(file));
    }

    @PostMapping("/messages/{id}/forward-attachments")
    public List<Attachment> forwardAttachments(@AuthenticationPrincipal OaUserDetails user, @PathVariable String id) {
        var client = connect(user);
        var message = new JmapMailbox(client).read(id);
        if ("drafts".equals(message.folder())) throw new MailException(400, "请直接编辑原草稿");
        var files = message.attachments();
        if (files.size() > 5 || files.stream().anyMatch(file -> file.size() > 5L * 1024 * 1024)
                || files.stream().mapToLong(Attachment::size).sum() > 20L * 1024 * 1024) {
            throw new MailException(413, "原附件超出限制，请下载后另行添加");
        }
        files.forEach(file -> edits.uploaded(client.sender().email(), file));
        return files;
    }

    private static String filename(String value) {
        String name = value == null ? "" : value.replaceAll("[\\\\/\\p{Cntrl}\"]", "_").strip();
        if (name.length() > 180) name = name.substring(name.length() - 180);
        return name.isBlank() || name.equals(".") || name.equals("..") ? "附件" : name;
    }

    @ExceptionHandler(MailException.class)
    ResponseEntity<?> error(MailException exception) {
        return ResponseEntity.status(exception.status()).body(Map.of("error", exception.getMessage()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> invalidInput() {
        return ResponseEntity.badRequest().body(Map.of("error", "邮件内容格式有误，请检查后重试"));
    }
}
