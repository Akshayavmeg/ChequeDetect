package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.AuditLog;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID>, org.springframework.data.jpa.repository.JpaSpecificationExecutor<AuditLog> {
    @org.springframework.data.jpa.repository.Query("select distinct a.action from AuditLog a order by a.action")
    java.util.List<String> distinctActions();

    /** Latest audit row of a cheque among the given actions (used by the experimental enhancement to find its newest stored run). */
    java.util.Optional<com.massmutual.cheque.entity.AuditLog> findFirstByEntityIdAndActionInOrderByCreatedAtDesc(java.util.UUID entityId, java.util.Collection<String> actions);
}
