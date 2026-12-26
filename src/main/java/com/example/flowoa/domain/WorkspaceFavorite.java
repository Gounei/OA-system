package com.example.flowoa.domain;

import jakarta.persistence.*;

@Entity
@Table(name = "workspace_favorites", uniqueConstraints = @UniqueConstraint(
        name = "uk_favorite_owner_path", columnNames = {"owner_id", "path"}))
public class WorkspaceFavorite {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "owner_id", nullable = false)
    private Employee owner;
    @Column(length = 120, nullable = false)
    private String path;

    protected WorkspaceFavorite() {}

    public WorkspaceFavorite(Employee owner, String path) {
        this.owner = owner;
        this.path = path;
    }

    public String getPath() { return path; }

    public void repoint(String path) { this.path = path; }
}
