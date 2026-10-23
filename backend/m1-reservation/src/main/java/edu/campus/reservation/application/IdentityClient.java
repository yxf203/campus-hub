package edu.campus.reservation.application;

public interface IdentityClient {
    CurrentIdentity authenticate(String sessionCookie);
}
