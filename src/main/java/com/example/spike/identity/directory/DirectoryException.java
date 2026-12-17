package com.example.spike.identity.directory;

/** Directory provider failure; IdentityService falls back to local config on this. */
public class DirectoryException extends RuntimeException {
    public DirectoryException(String message) { super(message); }
    public DirectoryException(String message, Throwable cause) { super(message, cause); }
}
