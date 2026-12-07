package com.aub.smd.storage.api;

/** The stored file is missing on disk (e.g. deleted by hand). */
public class StoredFileNotFoundException extends StorageException {

    public StoredFileNotFoundException(String storedPath) {
        super("Stored file not found: " + storedPath);
    }
}
