package com.example.flowoa.repository;

import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.ApplicationDraft;

public interface ApplicationDraftRepository extends JpaRepository<ApplicationDraft, Long> {
    Optional<ApplicationDraft> findByOwnerIdAndDraftKey(Long ownerId, String draftKey);
    Page<ApplicationDraft> findByOwnerIdOrderBySavedAtDesc(Long ownerId, Pageable page);
    long countByOwnerId(Long ownerId);
}
