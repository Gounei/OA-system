package com.example.flowoa.dto;

import java.util.ArrayList;
import java.util.List;

/** 各类单据的可选补充信息。录入值以文本保留，便于草稿保存未填完的明细。 */
public class BusinessDetail {
    private String category;
    private String contact;
    private String destination;
    private String transport;
    private String copies;
    private String document;
    private List<Line> lines = new ArrayList<>();

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getContact() { return contact; }
    public void setContact(String contact) { this.contact = contact; }

    public String getDestination() { return destination; }
    public void setDestination(String destination) { this.destination = destination; }

    public String getTransport() { return transport; }
    public void setTransport(String transport) { this.transport = transport; }

    public String getCopies() { return copies; }
    public void setCopies(String copies) { this.copies = copies; }

    public String getDocument() { return document; }
    public void setDocument(String document) { this.document = document; }

    public List<Line> getLines() { return lines; }
    public void setLines(List<Line> lines) { this.lines = lines; }

    public static class Line {
        private String item;
        private String quantity;
        private String price;
        private String invoice;

        public String getItem() { return item; }
        public void setItem(String item) { this.item = item; }

        public String getQuantity() { return quantity; }
        public void setQuantity(String quantity) { this.quantity = quantity; }

        public String getPrice() { return price; }
        public void setPrice(String price) { this.price = price; }

        public String getInvoice() { return invoice; }
        public void setInvoice(String invoice) { this.invoice = invoice; }
    }

    private String estimate;
    private String recipient;

    public String getEstimate() { return estimate; }
    public void setEstimate(String estimate) { this.estimate = estimate; }

    public String getRecipient() { return recipient; }
    public void setRecipient(String recipient) { this.recipient = recipient; }
}
