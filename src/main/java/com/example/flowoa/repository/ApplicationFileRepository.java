package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.ApplicationFile;

public interface ApplicationFileRepository extends JpaRepository<ApplicationFile, Long> {
    interface Info {
        Long getId();
        String getFilename();
        int getByteSize();
        String getDigest();
    }

    List<Info> findAllByApplicationIdOrderById(Long applicationId);
    List<Info> findAllByOwnerIdAndDraftKeyOrderById(Long ownerId, String draftKey);
    Optional<ApplicationFile> findByIdAndApplicationId(Long id, Long applicationId);
    Optional<ApplicationFile> findByIdAndOwnerIdAndDraftKey(Long id, Long ownerId, String draftKey);

    @Modifying
    @Query("update ApplicationFile f set f.applicationId = :appId, f.draftKey = null "
            + "where f.ownerId = :owner and f.draftKey = :key")
    void publish(Long owner, String key, Long appId);

    @Modifying
    @Query("delete from ApplicationFile f where f.ownerId = :owner and f.draftKey = :key and f.id in :ids")
    void discard(Long owner, String key, List<Long> ids);
}
