package com.massmutual.cheque.service;

import com.massmutual.cheque.config.StorageProperties;
import com.massmutual.cheque.dto.ChequePage;
import com.massmutual.cheque.dto.ChequeResponse;
import com.massmutual.cheque.entity.AuditLog;
import com.massmutual.cheque.entity.Cheque;
import com.massmutual.cheque.entity.User;
import com.massmutual.cheque.exception.InvalidCredentialsException;
import com.massmutual.cheque.exception.InvalidUploadException;
import com.massmutual.cheque.exception.NotFoundException;
import com.massmutual.cheque.repository.AuditLogRepository;
import com.massmutual.cheque.repository.ChequeRepository;
import com.massmutual.cheque.repository.UserRepository;
import com.massmutual.cheque.storage.FileStorageService;
import com.massmutual.cheque.storage.UploadValidator;
import java.io.IOException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

@Service
public class ChequeService {

    private final ChequeRepository chequeRepository;
    private final AuditLogRepository auditLogRepository;
    private final UserRepository userRepository;
    private final UploadValidator validator;
    private final FileStorageService storage;
    private final StorageProperties properties;

    public ChequeService(
            ChequeRepository chequeRepository,
            AuditLogRepository auditLogRepository,
            UserRepository userRepository,
            UploadValidator validator,
            FileStorageService storage,
            StorageProperties properties) {
        this.chequeRepository = chequeRepository;
        this.auditLogRepository = auditLogRepository;
        this.userRepository = userRepository;
        this.validator = validator;
        this.storage = storage;
        this.properties = properties;
    }

    @Transactional
    public ChequeResponse upload(MultipartFile file, String username, String ipAddress) {
        if (file == null || file.isEmpty()) {
            throw new InvalidUploadException("INVALID_FILE", "The file is empty.");
        }
        if (file.getSize() > properties.maxFileBytes()) {
            throw new InvalidUploadException("FILE_TOO_LARGE", "The file exceeds the maximum size of " + (properties.maxFileBytes() / (1024 * 1024)) + " MB.");
        }
        byte[] data;
        try {
            data = file.getBytes();
        } catch (IOException e) {
            throw new InvalidUploadException("INVALID_FILE", "The file could not be read.");
        }
        UploadValidator.Kind kind = validator.validate(data);

        User user =
                userRepository
                        .findByUsernameIgnoreCaseOrEmailIgnoreCase(username, username)
                        .orElseThrow(() -> new InvalidCredentialsException("Unknown user."));

        String path = storage.store(data, kind.extension);
        try {
            Cheque cheque =
                    chequeRepository.saveAndFlush(
                            new Cheque(user, path, sanitizeName(file.getOriginalFilename()), kind.contentType, data.length, sha256(data)));
            auditLogRepository.save(
                    new AuditLog(
                            "CHEQUE",
                            cheque.getId(),
                            "CHEQUE_UPLOADED",
                            user.getId(),
                            "{\"contentType\":\"%s\",\"sizeBytes\":%d}".formatted(kind.contentType, data.length),
                            ipAddress));
            return toResponse(cheque);
        } catch (RuntimeException e) {
            storage.deleteQuietly(path); // don't leave an orphaned file if the DB write fails
            throw e;
        }
    }

    @Transactional(readOnly = true)
    public ChequePage list(int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        Page<Cheque> result =
                chequeRepository.findAll(PageRequest.of(Math.max(page, 0), safeSize, Sort.by(Sort.Direction.DESC, "uploadedAt")));
        return new ChequePage(
                result.getContent().stream().map(ChequeService::toResponse).toList(),
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages());
    }

    @Transactional(readOnly = true)
    public ChequeResponse get(UUID id) {
        return chequeRepository.findById(id).map(ChequeService::toResponse).orElseThrow(() -> new NotFoundException("Cheque not found."));
    }

    private static ChequeResponse toResponse(Cheque c) {
        return new ChequeResponse(
                c.getId(), c.getStatus(), c.getOriginalFilename(), c.getContentType(), c.getFileSizeBytes(), c.getUploadedBy().getUsername(), c.getUploadedAt());
    }

    /** Display-only name: strips any directory part and control chars, caps the length. Never used as a path. */
    static String sanitizeName(String name) {
        if (name == null || name.isBlank()) return "cheque";
        String base = name.replace('\\', '/');
        base = base.substring(base.lastIndexOf('/') + 1).replaceAll("\\p{Cntrl}", "").trim();
        if (base.isEmpty()) return "cheque";
        return base.length() > 200 ? base.substring(0, 200) : base;
    }

    private static String sha256(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
