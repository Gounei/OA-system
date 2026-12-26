package com.example.flowoa.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.example.flowoa.domain.SecuritySettings;

public interface SecuritySettingsRepository extends JpaRepository<SecuritySettings, Long> {}
