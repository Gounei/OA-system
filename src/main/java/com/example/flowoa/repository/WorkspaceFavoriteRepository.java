package com.example.flowoa.repository;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import com.example.flowoa.domain.WorkspaceFavorite;

public interface WorkspaceFavoriteRepository extends JpaRepository<WorkspaceFavorite, Long> {
    List<WorkspaceFavorite> findByOwnerIdOrderById(Long ownerId);
}
