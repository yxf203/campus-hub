package edu.campus.reservation.notification;

import java.util.Optional;

/** Provides only email addresses whose ownership has already been verified. */
public interface VerifiedEmailProvider {
    Optional<String> findVerifiedEmail(String username);
}
