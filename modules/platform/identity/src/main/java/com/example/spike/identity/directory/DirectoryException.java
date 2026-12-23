package com.example.spike.identity.directory;

/** Directory provider failure; IdentityService falls back to local config on this. */
public class DirectoryException extends RuntimeException {
    private final int status;
    public DirectoryException(String message) { this(message, 0, null); }
    public DirectoryException(String message, Throwable cause) { this(message, 0, cause); }
    public DirectoryException(String message, int status) { this(message, status, null); }
    private DirectoryException(String message, int status, Throwable cause) {
        super(message, cause);
        this.status = status;
    }
    /** HTTP status from the IdP, 0 when not an HTTP failure (410 = delta expired). */
    public int status() { return status; }
}
