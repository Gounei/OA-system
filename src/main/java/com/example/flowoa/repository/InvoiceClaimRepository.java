package com.example.flowoa.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.InvoiceClaim;

public interface InvoiceClaimRepository extends JpaRepository<InvoiceClaim, Long> {
    boolean existsByInvoiceNo(String invoiceNo);
    void deleteByApplicationId(Long applicationId);
}
