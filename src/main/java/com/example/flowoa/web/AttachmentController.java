package com.example.flowoa.web;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import com.example.flowoa.domain.ApplicationFile;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApplicationFileRepository;
import com.example.flowoa.repository.EmployeeRepository;
import com.example.flowoa.security.OaUserDetails;
import com.example.flowoa.service.ApplicationService;
import com.example.flowoa.service.AuditService;
import com.example.flowoa.service.RequestDocuments;

@RestController
@RequestMapping("/applications")
public class AttachmentController {
    private final ApplicationService applications;
    private final RequestDocuments documents;
    private final ApplicationFileRepository files;
    private final AuditService audit;
    private final EmployeeRepository employees;

    public AttachmentController(ApplicationService applications, RequestDocuments documents,
            ApplicationFileRepository files, AuditService audit, EmployeeRepository employees) {
        this.applications = applications;
        this.documents = documents;
        this.files = files;
        this.audit = audit;
        this.employees = employees;
    }

    @GetMapping("/{id}/files/{fileId}")
    public ResponseEntity<byte[]> download(@AuthenticationPrincipal OaUserDetails user,
            @PathVariable Long id, @PathVariable Long fileId) {
        ApplicationFile file;
        try {
            if (!applications.detail(id, user.getId()).isCanReadFiles()) throw new AccessDeniedException("无附件权限");
            file = files.findByIdAndApplicationId(fileId, id).orElseThrow(() -> new AccessDeniedException("无附件权限"));
        } catch (AccessDeniedException | BusinessException denied) {
            audit.record(employees.getReferenceById(user.getId()), "下载附件", "申请", id, "拒绝下载附件 " + fileId);
            throw new AccessDeniedException("无附件权限");
        }
        audit.record(employees.getReferenceById(user.getId()), "下载附件", "申请", id, "附件编号 " + fileId);
        return download(file);
    }

    @GetMapping("/drafts/{key}/files/{fileId}")
    public ResponseEntity<byte[]> draft(@AuthenticationPrincipal OaUserDetails user,
            @PathVariable UUID key, @PathVariable Long fileId) {
        return download(documents.downloadDraft(user.getId(), key, fileId));
    }

    private ResponseEntity<byte[]> download(ApplicationFile file) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.getFilename(), StandardCharsets.UTF_8).build().toString())
                .body(file.getContent());
    }
}
