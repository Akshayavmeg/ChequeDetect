package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.Cheque;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ChequeRepository extends JpaRepository<Cheque, UUID> {

    @Override
    @EntityGraph(attributePaths = "uploadedBy")
    Page<Cheque> findAll(Pageable pageable);

    @Override
    @EntityGraph(attributePaths = "uploadedBy")
    Optional<Cheque> findById(UUID id);

    /**
     * Atomically claims a cheque for OCR: allowed from UPLOADED or OCR_FAILED, or from an OCR_PROCESSING run
     * that started before staleBefore (a crashed worker). One UPDATE, so two concurrent requests cannot both win.
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("""
        update Cheque c set c.status = 'OCR_PROCESSING', c.ocrStartedAt = :now
        where c.id = :id and (c.status in ('UPLOADED', 'OCR_FAILED')
              or (c.status = 'OCR_PROCESSING' and (c.ocrStartedAt is null or c.ocrStartedAt < :staleBefore)))
        """)
    int claimForOcr(@Param("id") UUID id, @Param("now") OffsetDateTime now, @Param("staleBefore") OffsetDateTime staleBefore);

    /** Finishes a run; only the run that still owns OCR_PROCESSING can do so. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Cheque c set c.status = :to where c.id = :id and c.status = 'OCR_PROCESSING'")
    int finishOcr(@Param("id") UUID id, @Param("to") String to);

    /** M5 exact-file duplicate check: other cheques with the same SHA-256 (read-only). */
    @Query("select c.id from Cheque c where c.fileSha256 = :sha and c.id <> :excludeId order by c.uploadedAt")
    java.util.List<UUID> findIdsByFileSha256(@Param("sha") String sha, @Param("excludeId") UUID excludeId, org.springframework.data.domain.Pageable limit);

    /** Global search by file name, uploader or reference (cheque id). Read-only; the pattern is already lower-cased with LIKE wildcards escaped with a backslash. */
    @Query("""
        select c from Cheque c join fetch c.uploadedBy u
        where lower(c.originalFilename) like :pat escape '\\' or lower(u.username) like :pat escape '\\' or lower(cast(c.id as string)) like :pat escape '\\'
        order by c.uploadedAt desc
        """)
    java.util.List<Cheque> search(@Param("pat") String pat, org.springframework.data.domain.Pageable limit);

    @Query("select c from Cheque c join fetch c.uploadedBy where c.id in :ids order by c.uploadedAt desc")
    java.util.List<Cheque> findAllWithUploader(@Param("ids") java.util.Collection<UUID> ids);

    /** Soft delete: one atomic UPDATE (native, so the entity's deleted_at filter does not hide the row). Only a not-yet-deleted cheque can be deleted. */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "update cheques set deleted_at = :at, deleted_by = :by, deletion_reason = :reason where id = :id and deleted_at is null", nativeQuery = true)
    int softDelete(@Param("id") UUID id, @Param("at") OffsetDateTime at, @Param("by") UUID by, @Param("reason") String reason);
}
