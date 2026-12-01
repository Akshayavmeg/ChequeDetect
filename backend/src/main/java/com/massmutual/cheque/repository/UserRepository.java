package com.massmutual.cheque.repository;

import com.massmutual.cheque.entity.User;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {

    // Login accepts an email in the UI but the field is named "username" in the
    // API contract (docs/api-design.md); either identifier resolves a user.
    Optional<User> findByUsernameIgnoreCaseOrEmailIgnoreCase(String username, String email);
}
