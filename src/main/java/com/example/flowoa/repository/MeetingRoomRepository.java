package com.example.flowoa.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import com.example.flowoa.domain.MeetingRoom;

import jakarta.persistence.LockModeType;

public interface MeetingRoomRepository extends JpaRepository<MeetingRoom, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from MeetingRoom e where e.id = :id")
    Optional<MeetingRoom> lockById(Long id);

    List<MeetingRoom> findByEnabledTrueOrderByName();
    List<MeetingRoom> findAllByOrderByName();
    boolean existsByName(String name);
    boolean existsByNameAndIdNot(String name, Long id);
}
