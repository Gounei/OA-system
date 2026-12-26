package com.example.flowoa.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.MeetingMinutes;

public interface MeetingMinutesRepository extends JpaRepository<MeetingMinutes, Long> {
    interface Publication {
        int getEdition();
        String getAuthorName();
        LocalDateTime getUpdatedAt();
    }

    @Query("""
            select m.edition as edition, m.authorName as authorName, m.updatedAt as updatedAt
            from MeetingMinutes m where m.event.id = :eventId and m.published = true order by m.edition desc
            """)
    List<Publication> history(Long eventId);

    boolean existsByEventIdAndPublishedTrue(Long eventId);
    Optional<MeetingMinutes> findFirstByEventIdOrderByEditionDesc(Long eventId);
    Optional<MeetingMinutes> findByEventIdAndEditionAndPublishedTrue(Long eventId, int edition);
}
