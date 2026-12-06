package com.kb.wms.common.documentno;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

interface DocumentNoSequenceRepository extends JpaRepository<DocumentNoSequence, String> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from DocumentNoSequence s where s.sequenceKey = :sequenceKey")
    Optional<DocumentNoSequence> findByKeyForUpdate(@Param("sequenceKey") String sequenceKey);
}
