package com.example.flowoa.service;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.example.flowoa.domain.ApplicationStatus;
import com.example.flowoa.domain.ApplicationType;
import com.example.flowoa.domain.ApprovalApplication;
import com.example.flowoa.domain.InvoiceClaim;
import com.example.flowoa.dto.ApplicationForm;
import com.example.flowoa.dto.BusinessDetail;
import com.example.flowoa.exception.BusinessException;
import com.example.flowoa.repository.ApprovalApplicationRepository;
import com.example.flowoa.repository.InvoiceClaimRepository;

@Service
public class RequestRules {
    private final ApprovalApplicationRepository applications;
    private final InvoiceClaimRepository claims;
    private final RequestDocuments documents;

    public RequestRules(ApprovalApplicationRepository applications, InvoiceClaimRepository claims,
            RequestDocuments documents) {
        this.applications = applications;
        this.claims = claims;
        this.documents = documents;
    }

    private static String field(String value, int limit) {
        if (value == null || value.isBlank()) return null;
        if (value.strip().length() > limit) throw new BusinessException("补充信息过长，请检查后重试");
        return value.strip();
    }

    boolean needsExecution(ApprovalApplication app) {
        return ExecutionPlan.read(app, documents, Map.of()).isPresent();
    }

    String normalize(ApplicationForm form) {
        BusinessDetail input = form.getDetails();
        BusinessDetail data = new BusinessDetail();
        switch (form.getType()) {
            case ROOM -> { /* 会议室与参会人快照单独存储，不复用其他单据的业务字段。 */ }
            case LEAVE -> {
                data.setCategory(field(input.getCategory(), 30));
                data.setContact(field(input.getContact(), 80));
            }
            case TRIP -> {
                String estimate = field(input.getEstimate(), 13);
                if (estimate != null) {
                    if (!estimate.matches("[0-9]{1,10}(\\.[0-9]{1,2})?") || new BigDecimal(estimate).signum() <= 0) {
                        throw new BusinessException("请检查出差预估费用");
                    }
                    data.setEstimate(new BigDecimal(estimate).setScale(2).toPlainString());
                }
                data.setDestination(field(input.getDestination(), 100));
                data.setTransport(field(input.getTransport(), 30));
            }
            case SEAL -> {
                data.setCategory(field(input.getCategory(), 30));
                data.setDocument(field(input.getDocument(), 120));
                data.setRecipient(field(input.getRecipient(), 120));
                String copies = field(input.getCopies(), 5);
                if (copies != null) data.setCopies(ExecutionPlan.quantity(copies, "份数"));
            }
            case EXPENSE, PROCUREMENT -> {
                if (form.getType() == ApplicationType.PROCUREMENT) data.setContact(field(input.getContact(), 80));
                normalizeLines(form, input.getLines(), data);
            }
        }
        form.setDetails(data);
        if (form.getType() != ApplicationType.EXPENSE) form.setTripId(null);
        return documents.encode(data);
    }

    private void normalizeLines(ApplicationForm form, List<BusinessDetail.Line> lines, BusinessDetail data) {
        if (lines.size() > 30) throw new BusinessException("每份申请最多填写 30 行明细");
        boolean expense = form.getType() == ApplicationType.EXPENSE;
        BigDecimal total = BigDecimal.ZERO;
        var invoices = new HashSet<String>();
        for (var source : lines) {
            var line = new BusinessDetail.Line();
            if (source == null) throw new BusinessException("明细不能为空");
            line.setItem(field(source.getItem(), 100));
            if (line.getItem() == null) throw new BusinessException("请填写明细项目名称");
            line.setQuantity(expense ? "1" : ExecutionPlan.quantity(source.getQuantity(), "采购数量"));
            String price = field(source.getPrice(), 13);
            if (price == null || !price.matches("[0-9]{1,10}(\\.[0-9]{1,2})?") || new BigDecimal(price).signum() <= 0) {
                throw new BusinessException("明细金额须大于 0，最多保留两位小数");
            }
            line.setPrice(new BigDecimal(price).setScale(2).toPlainString());
            total = total.add(new BigDecimal(line.getPrice()).multiply(new BigDecimal(line.getQuantity())));
            String invoice = expense ? field(source.getInvoice(), 48) : null;
            if (invoice != null) {
                invoice = invoice.toUpperCase(Locale.ROOT);
                if (!invoice.matches("[A-Z0-9-]{4,48}")) throw new BusinessException("票号需要 4 至 48 位字母、数字或短横线");
                if (!invoices.add(invoice)) throw new BusinessException("明细中存在重复票号");
                line.setInvoice(invoice);
            }
            data.getLines().add(line);
        }
        if (!lines.isEmpty()) {
            if (form.getAmount() != null && total.compareTo(form.getAmount()) != 0) {
                throw new BusinessException("明细合计与申请金额不一致，请核对");
            }
            form.setAmount(total);
        }
    }

    private ApprovalApplication revisionSource(Long id, Long owner) {
        var original = applications.findById(id).filter(a -> a.getApplicant().getId().equals(owner))
                .filter(a -> List.of(ApplicationStatus.RETURNED, ApplicationStatus.REJECTED,
                        ApplicationStatus.WITHDRAWN).contains(a.getStatus()))
                .orElseThrow(() -> new BusinessException("该申请不能重新提交"));
        if (applications.findByPreviousId(id).isPresent()) throw new BusinessException("已有新版本，请查看最新单据");
        return original;
    }

    public ApplicationForm revise(Long id, Long owner) {
        var original = revisionSource(id, owner);
        var form = new ApplicationForm();
        form.setSubmissionId(UUID.randomUUID());
        form.setPreviousId(id);
        form.setTitle(original.getTitle());
        form.setReason(original.getReason());
        form.setPriority(original.getPriority());
        form.setType(original.getType());
        form.setAmount(original.getAmount());
        form.setStartDate(original.getStartDate());
        form.setEndDate(original.getEndDate());
        form.setDetails(documents.decode(original.getBusinessData()));
        form.setTripId(original.getTripId());
        return form;
    }

    void checkLinks(ApplicationForm form, Long owner) {
        if (form.getPreviousId() != null && revisionSource(form.getPreviousId(), owner).getType() != form.getType()) {
            throw new BusinessException("补正不能改变申请类型");
        }
        if (form.getTripId() != null) {
            applications.findById(form.getTripId()).filter(a -> a.getApplicant().getId().equals(owner)
                    && a.getStatus() == ApplicationStatus.APPROVED && a.getType() == ApplicationType.TRIP)
                    .orElseThrow(() -> new BusinessException("只能关联本人已通过的出差申请"));
        }
    }

    void reserveInvoices(Long id, ApplicationForm form) {
        for (var line : form.getDetails().getLines()) {
            if (line.getInvoice() == null) continue;
            if (claims.existsByInvoiceNo(line.getInvoice())) throw new BusinessException("该票号已用于其他在审或已通过的报销");
            var claim = new InvoiceClaim();
            claim.setInvoiceNo(line.getInvoice());
            claim.setApplicationId(id);
            claims.save(claim);
        }
        claims.flush();
    }

    void releaseInvoices(Long id) {
        claims.deleteByApplicationId(id);
    }
}
