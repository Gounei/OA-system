package com.example.flowoa.service;

import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.example.flowoa.domain.ApplicationDraft;
import com.example.flowoa.domain.ApplicationFile;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApplicationDraftRepository;
import com.example.flowoa.repository.ApplicationFileRepository.Info;
import com.example.flowoa.repository.ApplicationFileRepository;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 草稿和附件按申请人、提交标识隔离。发布时仅转移所属单据，不复制二进制内容。 */
@Service
public class RequestDocuments {
    private final ApplicationDraftRepository drafts;
    private final ApplicationFileRepository files;
    private final ApprovalApplicationRepository applications;
    private final EmployeeRepository employees;
    private final ObjectMapper json;

    public RequestDocuments(ApplicationDraftRepository drafts, ApplicationFileRepository files,
            ApprovalApplicationRepository applications, EmployeeRepository employees, ObjectMapper json) {
        this.drafts = drafts;
        this.files = files;
        this.applications = applications;
        this.employees = employees;
        this.json = json;
    }

    public String encode(Object data) {
        try {
            return json.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            throw new BusinessException("表单内容无法保存");
        }
    }

    private <T> T read(String data, Class<T> type) {
        try {
            return json.readValue(data, type);
        } catch (JsonProcessingException e) {
            throw new BusinessException("无法读取保存的表单，请联系管理员");
        }
    }

    public BusinessDetail decode(String data) {
        return data == null ? new BusinessDetail() : read(data, BusinessDetail.class);
    }

    public Page<ApplicationDraft> list(Long owner, int page) {
        return drafts.findByOwnerIdOrderBySavedAtDesc(owner, PageRequest.of(Math.max(0, page), 10));
    }

    private ApplicationDraft owned(Long owner, String key) {
        return drafts.findByOwnerIdAndDraftKey(owner, key)
                .orElseThrow(() -> new BusinessException("草稿不存在或已提交"));
    }

    public ApplicationForm resume(Long owner, UUID key) {
        var draft = owned(owner, key.toString());
        var form = read(draft.getPayload(), ApplicationForm.class);
        form.setDraftVersion(draft.getVersion() + 1);
        return form;
    }

    private void lock(Long owner) {
        employees.findByIdForUpdate(owner).filter(e -> e.isEnabled())
                .orElseThrow(() -> new BusinessException("当前账号不可用"));
    }

    private ApplicationDraft checked(Long owner, String key, ApplicationForm form) {
        var draft = drafts.findByOwnerIdAndDraftKey(owner, key).orElse(null);
        if (draft == null ? form.getDraftVersion() != 0
                : draft.getVersion() + 1 != form.getDraftVersion() || draft.getType() != form.getType()) {
            throw new BusinessException("草稿已在其他窗口更改，请返回草稿箱重新打开");
        }
        return draft;
    }

    @Transactional
    public void save(Long owner, ApplicationForm form) {
        lock(owner);
        if (form.getType() == null || form.getSubmissionId() == null) throw new BusinessException("申请表已失效，请重新打开");
        String key = form.getSubmissionId().toString();
        if (applications.findByApplicantIdAndSubmissionId(owner, key).isPresent()) {
            throw new BusinessException("该草稿已经提交");
        }
        var draft = checked(owner, key, form);
        if (draft == null) {
            if (drafts.countByOwnerId(owner) >= 50) throw new BusinessException("草稿箱已满，请先清理旧草稿");
            draft = new ApplicationDraft();
            draft.setOwnerId(owner);
            draft.setDraftKey(key);
            draft.setType(form.getType());
        }
        String data = encode(form);
        if (data.length() > 24000 || form.getDetails().getLines().size() > 30
                || (form.getTitle() != null && form.getTitle().length() > 120)) {
            throw new BusinessException("草稿超出长度限制，请检查标题和明细");
        }
        draft.setTitle(form.getTitle());
        draft.setSavedAt(LocalDateTime.now());
        draft.setPayload(data);
        drafts.save(draft);
        merge(owner, key, form.getRemoved(), uploads(form));
    }

    @Transactional
    public void discard(Long owner, UUID key, long version) {
        lock(owner);
        var draft = owned(owner, key.toString());
        if (draft.getVersion() != version) throw new BusinessException("草稿已更新，请刷新后重试");
        var ids = draftFiles(owner, key).stream().map(Info::getId).toList();
        if (!ids.isEmpty()) files.discard(owner, key.toString(), ids);
        drafts.delete(draft);
    }

    public List<Info> draftFiles(Long owner, UUID key) {
        return key == null ? List.of() : files.findAllByOwnerIdAndDraftKeyOrderById(owner, key.toString());
    }

    public ApplicationFile downloadDraft(Long owner, UUID key, Long id) {
        return files.findByIdAndOwnerIdAndDraftKey(id, owner, key.toString())
                .orElseThrow(() -> new BusinessException("附件不可用"));
    }

    // 在申请人行锁和申请事务内调用。失败时保留草稿和原附件。
    void publish(Long owner, Long appId, ApplicationForm form, List<ApplicationFile> incoming) {
        if (form.getSubmissionId() == null) {
            if (!incoming.isEmpty() || form.getDraftVersion() != 0) throw new BusinessException("请重新打开申请表上传附件");
            return;
        }
        String key = form.getSubmissionId().toString();
        var draft = checked(owner, key, form);
        merge(owner, key, form.getRemoved(), incoming);
        files.publish(owner, key, appId);
        if (draft != null) drafts.delete(draft);
    }

    private void merge(Long owner, String key, List<Long> removed, List<ApplicationFile> incoming) {
        if (!removed.isEmpty()) files.discard(owner, key, removed);
        var existing = files.findAllByOwnerIdAndDraftKeyOrderById(owner, key);
        if (existing.size() + incoming.size() > 5) throw new BusinessException("每份申请最多上传 5 个附件");
        var hashes = new HashSet<String>();
        existing.forEach(file -> hashes.add(file.getDigest()));
        for (var file : incoming) {
            if (!hashes.add(file.getDigest())) throw new BusinessException("附件内容重复，请检查后重试");
            file.setOwnerId(owner);
            file.setDraftKey(key);
            files.save(file);
        }
    }

    List<ApplicationFile> uploads(ApplicationForm form) {
        var output = new ArrayList<ApplicationFile>();
        for (MultipartFile upload : form.getFiles()) {
            if (upload == null || (upload.isEmpty() && Objects.toString(upload.getOriginalFilename(), "").isBlank())) continue;
            if (upload.isEmpty() || upload.getSize() > 5 * 1024 * 1024 || output.size() == 5) {
                throw new BusinessException("请选择 1 至 5 个非空附件，每个不超过 5 MB");
            }
            String name = Objects.toString(upload.getOriginalFilename(), "").strip();
            if (name.length() > 140 || name.matches("(?s).*[\\\\/\\p{Cntrl}\\p{Cf}].*")) {
                throw new BusinessException("附件名称过长或含有非法字符");
            }
            try {
                byte[] bytes = upload.getBytes();
                String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                String magic = HexFormat.of().formatHex(bytes, 0, Math.min(8, bytes.length));
                boolean valid = switch (ext) {
                    case "png" -> magic.equals("89504e470d0a1a0a");
                    case "jpg", "jpeg" -> magic.startsWith("ffd8ff");
                    case "pdf" -> magic.startsWith("255044462d");
                    default -> false;
                };
                if (!valid || !name.contains(".")) throw new BusinessException("仅接受格式与扩展名一致的 PDF、PNG 或 JPG 文件");
                var file = new ApplicationFile();
                file.setFilename(name);
                file.setContent(bytes);
                file.setByteSize(bytes.length);
                file.setDigest(hash(bytes));
                output.add(file);
            } catch (IOException e) {
                throw new BusinessException("读取附件失败，请重新选择");
            }
        }
        return output;
    }

    String fingerprint(ApplicationForm form, List<ApplicationFile> uploads) {
        if (uploads.isEmpty() && form.getRemoved().isEmpty() && form.getDraftVersion() == 0) return null;
        var parts = uploads.stream().map(f -> List.of(f.getFilename(), f.getDigest())).toList();
        return hash(encode(List.of(form.getDraftVersion(), form.getRemoved(), parts))
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
