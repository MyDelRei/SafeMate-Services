package com.aub.smd.storage.api;

/** A file could not be written or read. Messages contain paths only, never file content. */
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
