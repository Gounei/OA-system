package com.example.flowoa.dto;

public class ContactForm {
    private String direction;
    private String company;
    private String name;
    private String position;
    private String phone;
    private String email;
    private String notes;
    private String visibility = "PRIVATE";
    private Long revision;

    public String getDirection() { return direction; }
    public void setDirection(String direction) { this.direction = direction; }

    public String getCompany() { return company; }
    public void setCompany(String company) { this.company = company; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getPosition() { return position; }
    public void setPosition(String position) { this.position = position; }

    public String getPhone() { return phone; }
    public void setPhone(String phone) { this.phone = phone; }

    public String getEmail() { return email; }
    public void setEmail(String email) { this.email = email; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getVisibility() { return visibility; }
    public void setVisibility(String visibility) { this.visibility = visibility; }

    public Long getRevision() { return revision; }
    public void setRevision(Long revision) { this.revision = revision; }
}
