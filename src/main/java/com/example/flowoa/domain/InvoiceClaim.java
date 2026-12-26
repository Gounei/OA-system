package com.example.flowoa.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "invoice_claims")
public class InvoiceClaim {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false)
    private Long applicationId;
    @Column(length = 48, unique = true, nullable = false)
    private String invoiceNo;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getApplicationId() { return applicationId; }
    public void setApplicationId(Long applicationId) { this.applicationId = applicationId; }

    public String getInvoiceNo() { return invoiceNo; }
    public void setInvoiceNo(String invoiceNo) { this.invoiceNo = invoiceNo; }
}
